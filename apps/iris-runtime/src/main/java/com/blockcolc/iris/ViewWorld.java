package com.blockcolc.iris;

import com.google.gson.Gson;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Applies complete section images to the integrated server. Vanilla sends the changes to the Sodium client. */
final class ViewWorld {
    record Tile(int x, int y, int z) {
        BlockPos at(int i) { return new BlockPos(x*16+(i&15), y*16+(i>>>8), z*16+((i>>>4)&15)); }
        void validate() throws IOException {
            if (x < -2048 || x > 2048 || z < -2048 || z > 2048 || y < -4 || y > 19)
                throw new IOException("section outside render world bounds");
        }
    }
    record Section(int x,int y,int z,String hash) { Tile tile() { return new Tile(x,y,z); } }
    record Camera(double x,double y,double z,float yaw,float pitch) {}
    record Manifest(int format, Section[] sections, Camera camera, long dayTicks, boolean raining, boolean thundering,
                    int witnessX, int witnessY, int witnessZ) {}
    record Image(String[] palette, short[] indices) {}
    record Pending(String digest, Manifest scene, Map<Tile,String> wanted, Map<Tile,Image> changed) {}
    record Receipt(String revision, BlockPos witness, BlockState state) {}
    volatile Receipt applied;
    private final Path control;
    private final Gson gson = new Gson();
    private final Map<Tile,String> resident = new HashMap<>();
    private final Set<Tile> owned = new LinkedHashSet<>();
    private boolean recovered;
    private CompletableFuture<Pending> reading;
    private Pending applying;
    private Iterator<Tile> tiles;
    private Tile tile;
    private int cursor;
    private BlockState[] palette;
    private long lastPoll;

    ViewWorld(Path control) { this.control = control; }

    private static byte[] read(Path path, int max) throws IOException {
        try (var in = Files.newInputStream(path)) {
            byte[] bytes = in.readNBytes(max + 1);
            if (bytes.length > max) throw new IOException("world data exceeds limit");
            return bytes;
        }
    }

    private byte[] object(String hash, String suffix, int limit) throws Exception {
        if (hash == null || !hash.matches("[a-f0-9]{64}")) throw new IOException("invalid object id");
        byte[] bytes = read(control.resolve("objects").resolve(hash + suffix), limit);
        if (!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).equals(hash))
            throw new IOException("world object checksum mismatch");
        return bytes;
    }

    private Pending load(String digest, Map<Tile,String> previous) throws Exception {
        var scene = gson.fromJson(new String(object(digest, ".json", 2<<20), java.nio.charset.StandardCharsets.UTF_8), Manifest.class);
        if (scene.format != 1 || scene.sections == null || scene.sections.length > 8192 || scene.camera == null)
            throw new IOException("unsupported world manifest");
        var c = scene.camera;
        if (!Double.isFinite(c.x) || !Double.isFinite(c.y) || !Double.isFinite(c.z)
            || !Float.isFinite(c.yaw) || !Float.isFinite(c.pitch) || Math.abs(c.x)>32768 || Math.abs(c.z)>32768
            || c.y < -64 || c.y > 1024 || Math.abs(c.pitch)>90) throw new IOException("invalid world camera");
        var wanted = new LinkedHashMap<Tile,String>();
        var changed = new LinkedHashMap<Tile,Image>();
        var images = new HashMap<String,Image>();
        for (var section : scene.sections) {
            var key = section.tile(); key.validate();
            if (wanted.put(key,section.hash) != null) throw new IOException("duplicate section");
            if (Objects.equals(previous.get(key),section.hash)) continue;
            Image image = images.get(section.hash);
            if (image == null) {
                try (var in = new DataInputStream(new ByteArrayInputStream(object(section.hash,".blocks", 262144)))) {
                    if (in.readInt() != 0x42435331) throw new IOException("invalid section header");
                    int count = in.readUnsignedShort();
                    if (count < 1 || count > 4096) throw new IOException("invalid block palette");
                    var names = new String[count];
                    for (int j=0;j<count;j++) {
                        names[j] = in.readUTF();
                        if (names[j].length() > 512) throw new IOException("invalid block state");
                    }
                    var indices = new short[4096];
                    for (int j=0;j<4096;) {
                        int length=in.readUnsignedShort(), id=in.readUnsignedShort();
                        if (length==0 || length>4096-j || id>=count) throw new IOException("invalid section run");
                        Arrays.fill(indices,j,j+length,(short)id);
                        j+=length;
                    }
                    if (in.read()!=-1) throw new IOException("excess section data");
                    image = new Image(names,indices);
                    images.put(section.hash,image);
                }
            }
            changed.put(key,image);
        }
        var witnessTile = new Tile(scene.witnessX >> 4,scene.witnessY >> 4,scene.witnessZ >> 4);
        if (!wanted.containsKey(witnessTile)) throw new IOException("missing visible witness section");
        return new Pending(digest,scene,wanted,changed);
    }

    private final HostCamera hostCamera = new HostCamera();

    void tick(MinecraftServer server) throws Exception {
        var level = server.overworld();
        if (server.getPlayerList().getPlayers().isEmpty()) return;
        if (applied != null) hostCamera.tick(control.resolve("camera.bin"),level,server.getPlayerList().getPlayers().getFirst());
        if (applying == null && reading == null) {
            long now = System.nanoTime();
            if (now-lastPoll < 100_000_000L) return;
            lastPoll=now;
            var pointer=control.resolve("current");
            if (!Files.exists(pointer)) return;
            String digest = new String(read(pointer, 80),java.nio.charset.StandardCharsets.US_ASCII).trim();
            if (applied != null && applied.revision.equals(digest)) return;
            var previous = Map.copyOf(resident);
            reading = CompletableFuture.supplyAsync(() -> {
                try { return load(digest,previous); }
                catch (Exception e) { throw new java.util.concurrent.CompletionException(e); }
            });
        }
        if (reading != null) {
            if (!reading.isDone()) return;
            applying=reading.get();
            reading=null;
            begin();
        }
        long deadline = System.nanoTime()+3_000_000L;
        int budget=2048;
        while (budget > 0 && System.nanoTime()<deadline) {
            if (tile==null) {
                if (!tiles.hasNext()) { finish(server,level); return; }
                tile=tiles.next(); cursor=0;
                var image=applying.changed.get(tile);
                palette=image==null ? null : new BlockState[image.palette.length];
                if (image!=null) {
                    var registry=level.registryAccess().lookupOrThrow(Registries.BLOCK);
                    for (int i=0;i<palette.length;i++) {
                        String name=image.palette[i];
                        int turn=name.lastIndexOf('|');
                        var state=BlockStateParser.parseForBlock(registry,turn<0 ? name : name.substring(0,turn),false).blockState();
                        if (turn>=0) state=state.rotate(switch(name.substring(turn+1)) {
                            case "1" -> net.minecraft.world.level.block.Rotation.COUNTERCLOCKWISE_90;
                            case "2" -> net.minecraft.world.level.block.Rotation.CLOCKWISE_180;
                            case "3" -> net.minecraft.world.level.block.Rotation.CLOCKWISE_90;
                            default -> throw new IOException("unknown block rotation");
                        });
                        palette[i]=state;
                    }
                }
            }
            var image=applying.changed.get(tile);
            int stop=Math.min(cursor+Math.min(64,budget),4096);
            for (;cursor<stop;cursor++,budget--) {
                var pos=tile.at(cursor);
                var next=image==null ? Blocks.AIR.defaultBlockState() : palette[image.indices[cursor]];
                if (level.getBlockState(pos)!=next) level.setBlock(pos,next,Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
            }
            if (cursor==4096) tile=null;
        }
    }

    private void begin() throws IOException {
        Path journal=control.resolve("owned.json");
        if (!recovered && Files.isRegularFile(journal)) {
            Tile[] stored = gson.fromJson(new String(read(journal,2<<20),java.nio.charset.StandardCharsets.UTF_8),Tile[].class);
            if (stored.length>16384) throw new IOException("invalid owned section journal");
            for (Tile t:stored) { t.validate(); owned.add(t); }
        }
        recovered=true;
        var changes=new LinkedHashSet<>(owned);
        changes.removeAll(applying.wanted.keySet());
        changes.addAll(applying.changed.keySet());
        owned.addAll(applying.wanted.keySet());
        if (owned.size()>16384) throw new IOException("render world too large");
        // A killed VM may have persisted any subset of dirty chunks. Replay the union next launch.
        BlockcolcView.publish(journal,gson.toJson(owned));
        tiles=changes.iterator();
        applied=null;
    }

    private void finish(MinecraftServer server, ServerLevel level) throws IOException {
        var scene=applying.scene;
        var cam=scene.camera;
        var player=server.getPlayerList().getPlayers().getFirst();
        player.teleportTo(level,cam.x,cam.y,cam.z,Set.of(),cam.yaw,cam.pitch,false);
        var clock=level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK).getOrThrow(WorldClocks.OVERWORLD);
        level.clockManager().setTotalTicks(clock,scene.dayTicks);
        server.setWeatherParameters(scene.raining?0:12000,scene.raining?12000:0,scene.raining,scene.thundering);
        var witness=new BlockPos(scene.witnessX,scene.witnessY,scene.witnessZ);
        var state=level.getBlockState(witness);
        if (state.isAir()) throw new IOException("empty scene witness");
        resident.clear(); resident.putAll(applying.wanted);
        applied=new Receipt(applying.digest,witness,state);
        applying=null;
    }
}
