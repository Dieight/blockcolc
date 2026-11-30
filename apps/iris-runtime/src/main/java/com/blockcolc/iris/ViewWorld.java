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
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;

/** Applies complete section images to the integrated server. Vanilla sends the changes to the Sodium client. */
final class ViewWorld {
    private static final java.util.regex.Pattern DIGEST=java.util.regex.Pattern.compile("[a-f0-9]{64}");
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
                    int witnessX, int witnessY, int witnessZ, SettlementAnimals.Animal[] animals, String source, String[] resources, boolean snowing, RoomFurnishings.Part[] furnishings, SkyField.State sky) {}
    record Image(String[] palette, short[] indices) {}
    private record Catalog(String digest, Manifest scene, Map<Long,List<Section>> columns) {}
    private record Window(int x,int z,int radius) {
        boolean contains(Tile tile) {
            return Math.abs(tile.x-x)<=radius && Math.abs(tile.z-z)<=radius;
        }
        static Window at(double x,double z,int distance) {
            return new Window(((int)Math.floor(x))>>4,((int)Math.floor(z))>>4,Math.clamp(distance+1,4,33));
        }
    }
    private record Pending(Catalog catalog, Window window, Map<Tile,String> wanted, Map<Tile,Image> changed) {}
    private static long column(int x,int z) { return ((long)x<<32) | (z & 0xffffffffL); }
    private Catalog currentCatalog;
    private Window currentWindow;
    private final Set<Tile> erased = new HashSet<>();
    record Receipt(String revision, BlockPos witness, BlockState state, String source, List<String> resources, RoomFurnishings.Part[] furnishings) {}
    volatile Receipt applied;
    private final Path control;
    private final Gson gson = new Gson();
    private final Map<Tile,String> resident = new HashMap<>();
    private final Set<Tile> owned;
    private CompletableFuture<Pending> reading;
    private FutureTask<Pending> earlyDecode;
    private boolean retryEarlyDistance;
    private Pending applying;
    private Iterator<Tile> tiles;
    private Tile tile;
    private int cursor;
    private BlockState[] palette;
    private final Map<String,BlockState> resolvedStates = new HashMap<>();
    private net.minecraft.world.level.chunk.LevelChunkSection loadedSection;
    private long lastPoll;
    private final Map<Long,Boolean> climate = new HashMap<>();
    private final ArrayDeque<Long> biomeUpdates = new ArrayDeque<>();
    private record Atmosphere(String source,int dayTicks,boolean raining,boolean thundering,boolean snowing,SkyField.State sky) {}
    private Atmosphere lastAtmosphere;
    private boolean snow;
    private long lastAtmospherePoll;

    ViewWorld(Path control, Path save) throws IOException {
        this.control = control;
        owned=ViewOwnership.restore(control.resolve("owned.json"),save.resolve("dimensions/minecraft/overworld/region"));
    }

    // Only content-addressed bridge objects are read here. Registries, chunk
    // ownership and world mutations remain confined to the integrated server.
    synchronized Future<?> startEarlyDecode() {
        cancelEarlyDecode();
        earlyDecode = new FutureTask<>(() -> {
            String digest = currentDigest();
            String options = new String(read(control.resolveSibling("options.txt"), 128 << 10),
                java.nio.charset.StandardCharsets.UTF_8);
            for (String line : options.split("\\R")) {
                if (line.startsWith("renderDistance:")) {
                    int distance = Integer.parseInt(line.substring("renderDistance:".length()));
                    if (distance >= 2 && distance <= 32)
                        return load(digest, null, null, distance, Map.of(), true);
                    break;
                }
            }
            return null;
        });
        Thread.ofPlatform().name("blockcolc-early-scene").daemon(true)
            .priority(Thread.NORM_PRIORITY - 1).start(earlyDecode);
        return earlyDecode;
    }

    synchronized void cancelEarlyDecode() {
        retryEarlyDistance = false;
        if (earlyDecode != null) {
            earlyDecode.cancel(true);
            earlyDecode = null;
        }
    }

    synchronized Pending takeEarlyDecode(String digest, int distance) {
        if (earlyDecode == null) return null;
        boolean reused = false;
        boolean retry = false;
        try {
            if (!earlyDecode.isDone() || currentCatalog != null || !resident.isEmpty()) return null;
            Pending result = earlyDecode.get();
            if (result == null || !result.catalog.digest.equals(digest)) return null;
            Camera camera = result.catalog.scene.camera;
            reused = result.window.equals(Window.at(camera.x, camera.z, distance));
            // At first join the integrated server can still report its default
            // view distance until the end of this tick. Never adopt a partial
            // window. Allow one more tick to confirm the actual server setting.
            if (!reused && !retryEarlyDistance) {
                retry = true;
                retryEarlyDistance = true;
            }
            return reused ? result : null;
        } catch (CancellationException | ExecutionException miss) {
            // Normal loading retries with the current pointer and reports real errors.
            return null;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            if (!retry) {
                cancelEarlyDecode();
                if (Boolean.getBoolean("blockcolc.iris.diagnostics"))
                    System.out.println("Blockcolc early scene decode " + (reused ? "reused" : "missed"));
            }
        }
    }

    synchronized boolean waitingForEarlyDistance() { return retryEarlyDistance; }

    private String currentDigest() throws IOException {
        return new String(read(control.resolve("current"), 80), java.nio.charset.StandardCharsets.US_ASCII).trim();
    }

    private static byte[] read(Path path, int max) throws IOException {
        try (var in = Files.newInputStream(path)) {
            byte[] bytes = in.readNBytes(max + 1);
            if (bytes.length > max) throw new IOException("world data exceeds limit");
            return bytes;
        }
    }

    private byte[] object(String hash, String suffix, int limit) throws Exception {
        if (hash == null || !DIGEST.matcher(hash).matches()) throw new IOException("invalid object id");
        byte[] bytes = read(control.resolve("objects").resolve(hash + suffix), limit);
        if (!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).equals(hash))
            throw new IOException("world object checksum mismatch");
        return bytes;
    }

    private Catalog catalog(String digest, boolean speculative) throws Exception {
        var scene = gson.fromJson(new String(object(digest, ".json", speculative ? 8<<20 : 32<<20), java.nio.charset.StandardCharsets.UTF_8), Manifest.class);
        if (scene.format != 1 || scene.sections == null || scene.sections.length > 131072 || scene.camera == null)
            throw new IOException("unsupported world manifest");
        var c = scene.camera;
        if (!Double.isFinite(c.x) || !Double.isFinite(c.y) || !Double.isFinite(c.z)
            || !Float.isFinite(c.yaw) || !Float.isFinite(c.pitch) || Math.abs(c.x)>32768 || Math.abs(c.z)>32768
            || c.y < -64 || c.y > 1024 || Math.abs(c.pitch)>90) throw new IOException("invalid world camera");
        var columns=new HashMap<Long,List<Section>>();
        var seen=new HashSet<Tile>();
        for (Section section:scene.sections) {
            if (speculative && Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            var key=section.tile();
            key.validate();
            if (section.hash==null || !DIGEST.matcher(section.hash).matches() || !seen.add(key))
                throw new IOException("Invalid or duplicate section");
            columns.computeIfAbsent(column(key.x,key.z),unused->new ArrayList<>()).add(section);
        }
        if (!seen.contains(new Tile(scene.witnessX>>4,scene.witnessY>>4,scene.witnessZ>>4)))
            throw new IOException("Missing visible witness section");
        return new Catalog(digest,scene,columns);
    }

    // The manifest covers the whole settlement. Only decode columns the client can
    // currently see. A camera move pages in new columns without resetting the view.
    private Pending load(String digest, Catalog cached, Window window, int distance, Map<Tile,String> previous,
                         boolean speculative) throws Exception {
        Catalog index=cached!=null && cached.digest.equals(digest) ? cached : catalog(digest, speculative);
        var scene=index.scene;
        boolean newScene=index!=cached;
        if (newScene) window=Window.at(scene.camera.x,scene.camera.z,distance);
        var visible=new ArrayList<Section>();
        for(int x=window.x-window.radius;x<=window.x+window.radius;x++)
            for(int z=window.z-window.radius;z<=window.z+window.radius;z++)
                visible.addAll(index.columns.getOrDefault(column(x,z),List.of()));
        var witness=new Tile(scene.witnessX>>4,scene.witnessY>>4,scene.witnessZ>>4);
        if(newScene && !window.contains(witness))
            visible.addAll(index.columns.get(column(witness.x,witness.z)));
        var wanted = new LinkedHashMap<Tile,String>();
        var changed = new LinkedHashMap<Tile,Image>();
        var images = new HashMap<String,Image>();
        long estimatedImageBytes = 0;
        for (var section : visible) {
            if (speculative && Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            var key=section.tile();
            wanted.put(key,section.hash);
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
                        if (speculative) estimatedImageBytes += 48L + 2L * names[j].length();
                    }
                    if (speculative) {
                        estimatedImageBytes += 4096L * Short.BYTES + 64;
                        if (estimatedImageBytes > (16L << 20)) return null;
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
        return new Pending(index,window,wanted,changed);
    }

    private final HostCamera hostCamera = new HostCamera();
    private final SettlementAnimals animals = new SettlementAnimals();

    void tick(MinecraftServer server) throws Exception {
        var level = server.overworld();
        if (server.getPlayerList().getPlayers().isEmpty()) return;
        animals.tick(level);
        if (applied != null) hostCamera.tick(control.resolve("camera.bin"),applied.source,level,server.getPlayerList().getPlayers().getFirst());
        if (applied != null) {
            long now=System.nanoTime();
            if(now-lastAtmospherePoll>=500_000_000L) {
                lastAtmospherePoll=now;
                updateAtmosphere(server,level);
            }
            if(applying==null && !biomeUpdates.isEmpty()) updateBiomes(level);
        }
        if (applying == null && reading == null) {
            long now = System.nanoTime();
            if (now-lastPoll < 100_000_000L) return;
            lastPoll=now;
            var pointer=control.resolve("current");
            if (!Files.exists(pointer)) { cancelEarlyDecode(); return; }
            String digest = currentDigest();
            var player=server.getPlayerList().getPlayers().getFirst();
            int distance=server.getPlayerList().getViewDistance();
            Window window=Window.at(player.getX(),player.getZ(),distance);
            if (applied!=null && applied.revision.equals(digest) && window.equals(currentWindow)) return;
            applying = takeEarlyDecode(digest, distance);
            if (applying != null) {
                begin();
            } else if (waitingForEarlyDistance()) {
                lastPoll = 0;
                return;
            } else {
                var cached=currentCatalog;
                var previous = Map.copyOf(resident);
                reading = CompletableFuture.supplyAsync(() -> {
                    try { return load(digest,cached,window,distance,previous,false); }
                    catch (Exception e) { throw new java.util.concurrent.CompletionException(e); }
                });
            }
        }
        if (reading != null) {
            if (!reading.isDone()) return;
            applying=reading.get();
            reading=null;
            begin();
        }
        if (!biomeUpdates.isEmpty()) updateBiomes(level);
        // During initial boot the foreground app still presents its interactive classic view.
        // Bound server-thread work per tick, and retain the smaller budget for live updates.
        boolean initial = currentCatalog == null;
        long deadline = System.nanoTime() + (initial ? 12_000_000L : 3_000_000L);
        int budget = initial ? 8192 : 2048;
        while (budget > 0 && System.nanoTime()<deadline) {
            if (tile==null) {
                if (!tiles.hasNext()) {
                    if (biomeUpdates.isEmpty()) finish(server,level);
                    return;
                }
                tile=tiles.next(); cursor=0;
                var chunk=level.getChunk(tile.x,tile.z);
                loadedSection=chunk.getSection(chunk.getSectionIndexFromSectionY(tile.y));
                var image=applying.changed.get(tile);
                palette=image==null ? null : new BlockState[image.palette.length];
                if (image!=null) {
                    var registry=level.registryAccess().lookupOrThrow(Registries.BLOCK);
                    for (int i=0;i<palette.length;i++) {
                        String name=image.palette[i];
                        BlockState known=resolvedStates.get(name);
                        if (known!=null) { palette[i]=known; continue; }
                        int turn=name.lastIndexOf('|');
                        var state=BlockStateParser.parseForBlock(registry,PoplarBlocks.resolve(turn<0 ? name : name.substring(0,turn)),false).blockState();
                        if (turn>=0) state=state.rotate(switch(name.substring(turn+1)) {
                            case "1" -> net.minecraft.world.level.block.Rotation.COUNTERCLOCKWISE_90;
                            case "2" -> net.minecraft.world.level.block.Rotation.CLOCKWISE_180;
                            case "3" -> net.minecraft.world.level.block.Rotation.CLOCKWISE_90;
                            default -> throw new IOException("unknown block rotation");
                        });
                        resolvedStates.put(name,state);
                        palette[i]=state;
                    }
                }
            }
            var image=applying.changed.get(tile);
            int stop=Math.min(cursor+256,4096);
            for (;cursor<stop && budget>0;cursor++) {
                var next=image==null ? Blocks.AIR.defaultBlockState() : palette[image.indices[cursor]];
                if (loadedSection.getBlockState(cursor&15,cursor>>>8,(cursor>>>4)&15)==next) continue;
                level.setBlock(tile.at(cursor),next,Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
                budget--;
            }
            if (cursor==4096) {
                String hash=applying.wanted.get(tile);
                if(hash==null) { resident.remove(tile); erased.add(tile); }
                else { resident.put(tile,hash); erased.remove(tile); }
                tile=null;
            }
        }
    }

    private void begin() throws IOException {
        resolvedStates.clear();
        var changes=new LinkedHashSet<Tile>();
        var window=applying.window;
        for(Tile old:owned) {
            if(window.contains(old) && !applying.wanted.containsKey(old) && !erased.contains(old)) changes.add(old);
        }
        changes.addAll(applying.changed.keySet());
        // Keep the union across regions and revisions. A killed server may have
        // saved any subset of the dirty chunks, including a retired building.
        if (owned.addAll(applying.wanted.keySet())) ViewOwnership.save(control.resolve("owned.json"),owned);
        var ordered=new ArrayList<>(changes);
        ordered.sort(Comparator.comparingDouble(t -> Math.pow(t.x-window.x,2)+Math.pow(t.z-window.z,2)));
        tiles=ordered.iterator();
        var columns=new LinkedHashSet<Long>();
        for (Tile t:applying.wanted.keySet()) columns.add(((long)t.x<<32) | (t.z & 0xffffffffL));
        int cx=window.x, cz=window.z;
        for(int x=cx-1;x<=cx+1;x++) for(int z=cz-1;z<=cz+1;z++) columns.add(((long)x<<32) | (z & 0xffffffffL));
        if(currentCatalog!=applying.catalog) snow=applying.catalog.scene.snowing;
        biomeUpdates.clear();
        for(long key:columns) if(!Objects.equals(climate.get(key),snow)) biomeUpdates.add(key);
        climate.keySet().retainAll(columns);
        if(currentCatalog!=applying.catalog) applied=null;
    }

    private void updateBiomes(ServerLevel level) {
        var biome=level.registryAccess().lookupOrThrow(Registries.BIOME).getOrThrow(snow
            ? net.minecraft.world.level.biome.Biomes.SNOWY_PLAINS : net.minecraft.world.level.biome.Biomes.PLAINS);
        var chunks=new ArrayList<net.minecraft.world.level.chunk.ChunkAccess>();
        for(int i=0;i<4 && !biomeUpdates.isEmpty();i++) {
            long key=biomeUpdates.removeFirst();
            var chunk=level.getChunk((int)(key>>32),(int)key);
            if (!chunk.getNoiseBiome(0,0,0).equals(biome)) {
                chunk.fillBiomesFromNoise((x,y,z,sampler)->biome,level.getChunkSource().randomState().sampler());
                chunk.markUnsaved();
                chunks.add(chunk);
            }
            climate.put(key,snow);
        }
        if(!chunks.isEmpty()) level.getChunkSource().chunkMap.resendBiomesForChunks(chunks);
    }

    private void updateAtmosphere(MinecraftServer server, ServerLevel level) throws IOException {
        Path file=control.resolve("atmosphere.json");
        if(applied.source==null || !Files.isRegularFile(file)) return;
        var next=gson.fromJson(new String(read(file,4096),java.nio.charset.StandardCharsets.UTF_8),Atmosphere.class);
        if(next==null || next.source==null || next.dayTicks<0 || next.dayTicks>=24000
                || !(applied.source.equals(next.source) || applied.source.startsWith(next.source+"/study/"))
                || next.equals(lastAtmosphere)) return;
        var clock=level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK).getOrThrow(WorldClocks.OVERWORLD);
        level.clockManager().setTotalTicks(clock,next.dayTicks+24000L*SkyField.select(next.sky));
        if(lastAtmosphere==null || lastAtmosphere.raining!=next.raining || lastAtmosphere.thundering!=next.thundering)
            server.setWeatherParameters(next.raining?0:12000,next.raining?12000:0,next.raining,next.thundering);
        if(snow!=next.snowing) {
            snow=next.snowing;
            biomeUpdates.clear();
            climate.forEach((key,old)->{ if(old!=snow) biomeUpdates.add(key); });
        }
        lastAtmosphere=next;
    }

    private void finish(MinecraftServer server, ServerLevel level) throws IOException {
        currentWindow=applying.window;
        if (currentCatalog==applying.catalog) { applying=null; return; }
        currentCatalog=applying.catalog;
        var scene=currentCatalog.scene;
        var cam=scene.camera;
        var player=server.getPlayerList().getPlayers().getFirst();
        player.teleportTo(level,cam.x,cam.y,cam.z,Set.of(),cam.yaw,cam.pitch,false);
        hostCamera.reset();
        // The focus workspace supplies the clock and weather. Keep normal entity
        // and server ticks, but prevent the vanilla 20-minute day from drifting
        // between host samples or rolling its own rain during long sessions.
        level.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.ADVANCE_TIME,false,server);
        level.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.ADVANCE_WEATHER,false,server);
        var clock=level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK).getOrThrow(WorldClocks.OVERWORLD);
        level.clockManager().setTotalTicks(clock,scene.dayTicks+24000L*SkyField.select(scene.sky));
        server.setWeatherParameters(scene.raining?0:12000,scene.raining?12000:0,scene.raining,scene.thundering);
        animals.replace(level,scene.animals);
        var witness=new BlockPos(scene.witnessX,scene.witnessY,scene.witnessZ);
        var state=level.getBlockState(witness);
        if (state.isAir()) throw new IOException("empty scene witness");
        var resources=scene.resources==null ? List.<String>of() : List.of(scene.resources);
        if(resources.size()>512 || resources.stream().anyMatch(r -> !r.matches("file/blockcolc-[0-9a-f]{64}\\.zip")))
            throw new IOException("Invalid world resource selection");
        applied=new Receipt(currentCatalog.digest,witness,state,scene.source,resources,scene.furnishings);
        lastAtmosphere=null;
        applying=null;
    }
}
