package com.blockcolc.preview.iris;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Imports only names and digests rooted in the installed, signed feature's recipe.
 * A fully verified generation becomes visible through one atomic pointer replacement. */
@android.annotation.TargetApi(26)
public final class IrisGameImport {
    public interface Progress { void update(long done, long total); }
    private static final String INDEX = "assets/indexes/32.json";
    private record Required(long bytes, String digest, String algorithm) {}
    private IrisGameImport() {}

    public static File current(File imports) throws IOException {
        File file = new File(imports, "current");
        if (!file.isFile()) return null;
        if (file.length() != 36) throw new IOException("Invalid game receipt");
        String id = new String(Files.readAllBytes(file.toPath()), StandardCharsets.US_ASCII);
        if (!UUID.fromString(id).toString().equals(id)) throw new IOException("Invalid game generation");
        File dir = new File(imports, id);
        if (!dir.isDirectory()) throw new IOException("Game files missing");
        return dir;
    }

    public static void install(File imports, String signedRecipe, InputStream input, Progress progress) throws Exception {
        Files.createDirectories(imports.toPath());
        try (FileChannel channel = FileChannel.open(new File(imports, ".import.lock").toPath(),
                     StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             FileLock lock = channel.tryLock()) {
            if (lock == null) throw new IOException("Another game import is active");
            File valid;
            try { valid = current(imports); } catch (IOException | IllegalArgumentException e) { valid = null; }
            final File previous = valid;
            File[] stale = imports.listFiles(f -> f.getName().startsWith(".incoming-") || f.getName().startsWith(".pointer-")
                || (f.isDirectory() && f.getName().matches("[a-f0-9-]{36}") && !f.equals(previous)));
            if (stale != null) for (File dir : stale) deleteTree(dir);
            File staged = Files.createTempDirectory(imports.toPath(), ".incoming-").toFile();
            File pointer = File.createTempFile(".pointer-", ".tmp", imports);
            try {
                unpack(staged, signedRecipe, input, progress);
                String id = UUID.randomUUID().toString();
                File ready = new File(imports, id);
                Files.move(staged.toPath(), ready.toPath(), StandardCopyOption.ATOMIC_MOVE);
                try (FileOutputStream out = new FileOutputStream(pointer)) {
                    out.write(id.getBytes(StandardCharsets.US_ASCII));
                    out.getFD().sync();
                }
                Files.move(pointer.toPath(), new File(imports,"current").toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                if (previous != null) deleteTree(previous);
            } finally {
                deleteTree(staged);
                Files.deleteIfExists(pointer.toPath());
            }
        }
    }

    private static void unpack(File dir, String recipe, InputStream input, Progress progress) throws Exception {
        JSONObject root = new JSONObject(recipe);
        if (root.getInt("schema") != 1 || !root.getString("minecraft").equals("26.2")) throw new IOException("Unknown signed recipe");
        Map<String, Required> remaining = new HashMap<>();
        JSONArray files = root.getJSONArray("files");
        long total = 0;
        for (int i = 0; i < files.length(); i++) {
            JSONObject item = files.getJSONObject(i);
            String name = item.getString("path");
            long bytes = item.getLong("size");
            remaining.put(name, new Required(bytes, item.getString("sha256"), "SHA-256"));
            total += bytes;
        }
        long done = 0, lastReport = 0;
        boolean indexed = false;
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(input, 128*1024))) {
            byte[] buffer = new byte[128*1024];
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                Required rule = remaining.remove(name);
                if (entry.isDirectory() || rule == null || (!indexed && !INDEX.equals(name))) throw new IOException("Unexpected game file: " + name);
                File path = new File(dir, name);
                if (!path.getCanonicalPath().startsWith(dir.getCanonicalPath() + File.separator)) throw new IOException("Invalid game path");
                Files.createDirectories(path.getParentFile().toPath());
                MessageDigest hash = MessageDigest.getInstance(rule.algorithm());
                long written = 0;
                try (FileOutputStream out = new FileOutputStream(path)) {
                    int n;
                    while ((n = zip.read(buffer)) != -1) {
                        written += n;
                        if (written > rule.bytes()) throw new IOException("Excess game bytes: " + name);
                        hash.update(buffer,0,n);
                        out.write(buffer,0,n);
                        done += n;
                        if (done - lastReport >= 1024*1024) { progress.update(done,total); lastReport = done; }
                    }
                }
                if (written != rule.bytes() || !hex(hash.digest()).equals(rule.digest()))
                    throw new IOException("Wrong game file version: " + name);
                if (INDEX.equals(name)) {
                    JSONObject objects = new JSONObject(new String(Files.readAllBytes(path.toPath()), StandardCharsets.UTF_8)).getJSONObject("objects");
                    java.util.Iterator<String> names = objects.keys();
                    while (names.hasNext()) {
                        JSONObject item = objects.getJSONObject(names.next());
                        String sha = item.getString("hash");
                        if (!sha.matches("[0-9a-f]{40}")) throw new IOException("Invalid game index");
                        long bytes = item.getLong("size");
                        String member = "assets/objects/" + sha.substring(0,2) + "/" + sha;
                        if (remaining.put(member,new Required(bytes,sha,"SHA-1")) == null) total += bytes;
                    }
                    indexed = true;
                    if (dir.getUsableSpace() < total - done) throw new IOException("Insufficient space for Minecraft 26.2 files");
                    progress.update(done,total);
                }
            }
        }
        if (!indexed || !remaining.isEmpty()) throw new IOException("Incomplete game archive: " + remaining.size() + " files missing");
        progress.update(done,total);
    }

    private static String hex(byte[] bytes) {
        char[] chars = "0123456789abcdef".toCharArray();
        StringBuilder out = new StringBuilder(bytes.length*2);
        for (byte b:bytes) out.append(chars[(b & 255) >>> 4]).append(chars[b & 15]);
        return out.toString();
    }

    private static void deleteTree(File file) throws IOException {
        if (file.isDirectory() && !Files.isSymbolicLink(file.toPath())) {
            File[] children = file.listFiles();
            if (children == null) throw new IOException("Cannot clear previous game files");
            for (File child : children) deleteTree(child);
        }
        Files.deleteIfExists(file.toPath());
    }
}
