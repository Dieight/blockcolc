package com.blockcolc.world.iris;

import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.*;

/** Owns only the optional runtime's private game directory. Iris reads these ZIPs directly. */
public final class IrisShaderLibrary {
    private static final long PACK_LIMIT = 512L << 20;
    private static final long EXPANDED_LIMIT = 2L << 30;
    private static final Pattern OWNED = Pattern.compile(".+--[0-9a-f]{64}\\.zip");
    private static final Pattern PROGRAM = Pattern.compile(
        "(?:[^/]+/)*shaders/(?:[^/]+/)*[^/]+\\.(?:vsh|fsh|gsh|csh|tcs|tes)");
    // Multiple settings sessions in one application must observe a single file transaction.
    private static final Object LOCK = new Object();
    private final File packs;
    private final File config;

    public IrisShaderLibrary(File gameDirectory) {
        packs = new File(gameDirectory, "shaderpacks");
        config = new File(gameDirectory, "config/iris.properties");
    }

    private static void mkdir(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("directory");
    }

    public List<String> installed() throws IOException {
        synchronized (LOCK) {
            if (!packs.exists()) return Collections.emptyList();
            String[] names = packs.list((directory, name) -> OWNED.matcher(name).matches()
                && new File(directory, name).isFile());
            if (names == null) throw new IOException("list shaderpacks");
            Arrays.sort(names);
            return Arrays.asList(names);
        }
    }

    public static String displayName(String file) {
        return OWNED.matcher(file).matches() ? file.substring(0, file.length() - 70) : file;
    }

    /** The caller owns the input stream. A failed import never publishes a partial pack. */
    public String install(InputStream input, String displayName) throws IOException {
        synchronized (LOCK) {
            mkdir(packs);
            File temp = File.createTempFile(".import-", ".part", packs);
            try {
                MessageDigest sha;
                try { sha = MessageDigest.getInstance("SHA-256"); }
                catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
                byte[] buffer = new byte[65536];
                try (FileOutputStream out = new FileOutputStream(temp)) {
                    long total = 0;
                    int n;
                    while ((n = input.read(buffer)) != -1) {
                        if ((total += n) > PACK_LIMIT) throw new IOException("shaderpack too large");
                        sha.update(buffer, 0, n);
                        out.write(buffer, 0, n);
                    }
                    out.getFD().sync();
                }
                verifyArchive(temp, buffer);
                StringBuilder suffix = new StringBuilder("--");
                for (byte b : sha.digest()) suffix.append(String.format(Locale.ROOT, "%02x", b & 255));
                suffix.append(".zip");
                String label = displayName.replaceFirst("(?i)\\.zip$", "")
                    .replaceAll("[^\\p{L}\\p{N} ._+-]", "_").trim();
                if (label.isEmpty()) label = "Shader";
                if (label.length() > 45) label = label.substring(0, 45);
                // Reimporting the same bytes under another name keeps both the identity and its options.
                String tail = suffix.toString();
                String name = label + tail;
                for (String present : installed()) if (present.endsWith(tail)) { name = present; break; }
                publish(temp, new File(packs, name));
                return name;
            } finally {
                if (temp.exists() && !temp.delete()) throw new IOException("remove incomplete shaderpack");
            }
        }
    }

    private static void verifyArchive(File file, byte[] buffer) throws IOException {
        try (ZipFile zip = new ZipFile(file)) {
            if (zip.size() > 65535) throw new IOException("too many shaderpack entries");
            long total = 0;
            boolean found = false;
            Set<String> names = new HashSet<>();
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                String name = e.getName();
                if (name.startsWith("/") || name.contains("\\") || name.contains(":")
                    || Arrays.asList(name.split("/")).contains("..") || !names.add(name))
                    throw new IOException("invalid shaderpack path");
                if (e.isDirectory()) continue;
                if (e.getSize() < 0 || e.getSize() > EXPANDED_LIMIT - total) throw new IOException("shaderpack size");
                CRC32 crc = new CRC32();
                long read = 0;
                try (InputStream in = zip.getInputStream(e)) {
                    int n;
                    while ((n = in.read(buffer)) != -1) {
                        read += n;
                        if (read > e.getSize()) throw new IOException("shaderpack entry size");
                        crc.update(buffer, 0, n);
                    }
                }
                if (read != e.getSize() || crc.getValue() != e.getCrc()) throw new IOException("shaderpack integrity");
                total += read;
                if (read > 0 && PROGRAM.matcher(name).matches()) found = true;
            }
            if (!found) throw new IOException("shaderpack contains no shader stages");
        }
    }

    private Properties readConfig() throws IOException {
        Properties p = new Properties();
        if (config.exists()) try (InputStream in = new FileInputStream(config)) { p.load(in); }
        return p;
    }

    public String selected() throws IOException {
        synchronized (LOCK) {
            Properties p = readConfig();
            return Boolean.parseBoolean(p.getProperty("enableShaders", "true"))
                ? p.getProperty("shaderPack", "") : "";
        }
    }

    public void select(String name) throws IOException {
        synchronized (LOCK) {
            if (!name.isEmpty() && (!OWNED.matcher(name).matches() || !new File(packs, name).isFile()))
                throw new IOException("shaderpack is not installed");
            Properties p = readConfig();
            p.setProperty("shaderPack", name);
            p.setProperty("enableShaders", Boolean.toString(!name.isEmpty()));
            File parent = config.getParentFile();
            mkdir(parent);
            File temp = File.createTempFile(".iris-", ".part", parent);
            try {
                try (FileOutputStream out = new FileOutputStream(temp)) {
                    p.store(out, null);
                    out.getFD().sync();
                }
                publish(temp, config);
            } finally {
                if (temp.exists() && !temp.delete()) throw new IOException("remove pending settings");
            }
        }
    }

    public void remove(String name) throws IOException {
        synchronized (LOCK) {
            if (!OWNED.matcher(name).matches()) throw new IOException("unknown shaderpack");
            if (name.equals(readConfig().getProperty("shaderPack"))) select("");
            for (String item : new String[] { name + ".txt", name }) {
                File file = new File(packs, item);
                if (file.exists() && !file.delete()) throw new IOException("remove shaderpack");
            }
        }
    }

    private static void publish(File stage, File target) throws IOException {
        Files.move(stage.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
}
