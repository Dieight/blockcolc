package com.blockcolc.preview.iris;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import org.json.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public final class IrisGameImportTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private static String hash(String kind, byte[] bytes) throws Exception {
        return java.util.HexFormat.of().formatHex(MessageDigest.getInstance(kind).digest(bytes));
    }
    private static byte[] zip(Map<String, byte[]> files) throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(data)) {
            for (var item : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(item.getKey()));
                zip.write(item.getValue()); zip.closeEntry();
            }
        }
        return data.toByteArray();
    }
    @Test public void invalidOrCancelledReplacementRetainsLastCompleteImport() throws Exception {
        byte[] asset = {1,2,3};
        String digest = hash("SHA-1",asset);
        String member = "assets/objects/"+digest.substring(0,2)+"/"+digest;
        byte[] index = new JSONObject().put("objects", new JSONObject().put("test.txt",new JSONObject()
            .put("hash",digest).put("size",3))).toString().getBytes(StandardCharsets.UTF_8);
        String path = "assets/indexes/32.json";
        String recipe = new JSONObject().put("schema",1).put("minecraft","26.2").put("files",new JSONArray().put(
            new JSONObject().put("path",path).put("size",index.length).put("sha256",hash("SHA-256",index)))).toString();
        Map<String,byte[]> entries = new LinkedHashMap<>();
        entries.put(path,index); entries.put(member,asset);
        File dir = temp.newFolder();
        byte[] good = zip(entries);
        IrisGameImport.install(dir,recipe,new ByteArrayInputStream(good),(d,t)->{});
        File first = IrisGameImport.current(dir);
        assertArrayEquals(asset,Files.readAllBytes(new File(first,member).toPath()));
        entries.put(member,new byte[]{3,2,1});
        for (byte[] bad : List.of(zip(entries),zip(Map.of(path,index)),zip(Map.of("../outside",asset)))) {
            assertThrows(IOException.class,()->IrisGameImport.install(dir,recipe,new ByteArrayInputStream(bad),(d,t)->{}));
            assertEquals(first,IrisGameImport.current(dir));
        }
        assertThrows(java.util.concurrent.CancellationException.class,()->IrisGameImport.install(dir,recipe,
            new ByteArrayInputStream(good),(d,t)->{throw new java.util.concurrent.CancellationException();}));
        assertEquals(first,IrisGameImport.current(dir));
        assertFalse(new File(dir.getParentFile(),"outside").exists());
        assertArrayEquals(new String[0],dir.list((p,n)->n.startsWith(".incoming-")||n.startsWith(".pointer-")));
    }
}
