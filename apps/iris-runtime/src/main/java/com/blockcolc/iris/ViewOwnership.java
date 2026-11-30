package com.blockcolc.iris;

import com.google.gson.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;

/** Tracks sections the dedicated projection world may have saved before its process stopped. */
final class ViewOwnership {
    private static final int LIMIT = 262144;
    private static final Pattern REGION = Pattern.compile("r\\.(-?[0-9]{1,3})\\.(-?[0-9]{1,3})\\.mca");
    private static final Gson GSON = new Gson();

    private static String checksum(String json) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    static void save(Path journal, Set<ViewWorld.Tile> owned) throws IOException {
        if (owned.size()>LIMIT) throw new IOException("Render world ownership exceeds limit");
        var tiles=GSON.toJsonTree(owned);
        var record=new JsonObject();
        record.addProperty("sha256",checksum(tiles.toString()));
        record.add("tiles",tiles);
        BlockcolcView.publish(journal,record.toString());
    }

    static Set<ViewWorld.Tile> restore(Path journal, Path regionDir) throws IOException {
        if (Files.isRegularFile(journal)) {
            try {
                if(Files.size(journal) > 24L<<20) throw new IOException("Oversize ownership index");
                var record=JsonParser.parseString(Files.readString(journal));
                var rows=record.isJsonArray() ? record.getAsJsonArray() : record.getAsJsonObject().getAsJsonArray("tiles");
                if (rows==null || rows.size()>LIMIT) throw new IOException("Invalid ownership index");
                if (!record.isJsonArray() && !checksum(rows.toString()).equals(record.getAsJsonObject().get("sha256").getAsString()))
                    throw new IOException("Ownership index checksum mismatch");
                Set<ViewWorld.Tile> owned=new LinkedHashSet<>();
                for (var row:rows) {
                    var tile=GSON.fromJson(row,ViewWorld.Tile.class);
                    tile.validate();
                    owned.add(tile);
                }
                if (record.isJsonArray()) save(journal,owned);
                return owned;
            } catch (RuntimeException | IOException damaged) {
                System.err.println("Rebuilding the Blockcolc ownership index: "+damaged.getMessage());
            }
        }
        Set<ViewWorld.Tile> owned=new LinkedHashSet<>();
        // Read the actual MC section palettes before the integrated server opens its region files.
        // A partially saved previous revision may have left blocks outside the new manifest.
        if (Files.isDirectory(regionDir)) {
            var info=new RegionStorageInfo("blockcolc-view",Level.OVERWORLD,"chunk");
            try (var files=Files.newDirectoryStream(regionDir,"*.mca")) {
                for (var path:files) {
                    var match=REGION.matcher(path.getFileName().toString());
                    if (!match.matches() || !Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) continue;
                    int left=Integer.parseInt(match.group(1))*32, top=Integer.parseInt(match.group(2))*32;
                    try (var file=new RegionFile(info,path,regionDir,false)) {
                        for (int x=Math.max(-2048,left); x<Math.min(2049,left+32); x++)
                            for (int z=Math.max(-2048,top); z<Math.min(2049,top+32); z++) {
                                var pos=new ChunkPos(x,z);
                                if (!file.hasChunk(pos)) continue;
                                try (var input=file.getChunkDataInputStream(pos)) {
                                    if (input==null) continue;
                                    var chunk=NbtIo.read(input,NbtAccounter.create(16L<<20));
                                    for (var section:chunk.getListOrEmpty("sections").compoundStream().toList()) {
                                        int y=section.getByteOr("Y",(byte)-128);
                                        if (y < -4 || y > 19) continue;
                                        var palette=section.getCompoundOrEmpty("block_states").getListOrEmpty("palette");
                                        if (palette.compoundStream().anyMatch(b->!b.getStringOr("Name","minecraft:air").equals("minecraft:air")))
                                            owned.add(new ViewWorld.Tile(x,y,z));
                                    }
                                    if (owned.size()>LIMIT) throw new IOException("Render world ownership exceeds limit");
                                }
                            }
                    }
                }
            }
        }
        save(journal,owned);
        if (Boolean.getBoolean("blockcolc.iris.diagnostics"))
            BlockcolcView.publish(journal.resolveSibling("recovered-section-count"),Integer.toString(owned.size()));
        return owned;
    }
}
