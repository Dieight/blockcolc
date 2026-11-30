package com.blockcolc.iris.android;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.system.Os;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.zip.*;
import org.json.JSONObject;

final class RuntimeImage {
    interface Progress { void update(long written, long total); }

    static File prepare(Context context, File root, Progress progress) throws Exception {
        ApplicationInfo app = context.getPackageManager().getApplicationInfo(context.getPackageName(), 0);
        int index = Arrays.asList(app.splitNames).indexOf("blockcolc_iris");
        if (index < 0) throw new IOException("Iris split missing");
        File apk = new File(app.splitSourceDirs[index]);
        File images = new File(root, "images");
        if (!images.isDirectory() && !images.mkdirs()) throw new IOException("Runtime directory unavailable");
        String key = UUID.nameUUIDFromBytes((apk.getAbsolutePath()+":"+apk.length()+":"+apk.lastModified()).getBytes("UTF-8")).toString();
        File dest = new File(images,key);
        if (new File(dest, "complete").isFile()) return dest;
        File[] stale = images.listFiles();
        if (stale != null) for (File dir : stale) remove(dir);
        File temp = Files.createTempDirectory(images.toPath(),".setup-").toFile();
        try (ZipFile zip = new ZipFile(apk)) {
            String prefix = "assets/blockcolc-iris/";
            String pack;
            try (InputStream input = zip.getInputStream(zip.getEntry(prefix+"pack.json"))) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[2048];
                int n; while ((n=input.read(buf))!=-1) { if(out.size()+n>16384) throw new IOException("Invalid pack metadata"); out.write(buf,0,n); }
                pack = out.toString("UTF-8");
            }
            JSONObject spec = new JSONObject(pack);
            String nativePrefix = "lib/"+spec.getString("abi")+"/";
            long total = spec.getLong("imageBytes") + spec.getLong("nativeBytes") + pack.getBytes("UTF-8").length;
            long written = 0, reported = 0;
            Enumeration<? extends ZipEntry> members = zip.entries();
            while (members.hasMoreElements()) {
                ZipEntry entry = members.nextElement();
                String path = entry.getName(), relative;
                if (entry.isDirectory()) continue;
                if (path.startsWith(prefix)) relative = path.substring(prefix.length());
                else if (path.startsWith(nativePrefix)) relative = "native/" + path.substring(nativePrefix.length());
                else continue;
                File out = new File(temp,relative);
                if (!out.getCanonicalPath().startsWith(temp.getCanonicalPath()+File.separator)) throw new IOException("Invalid pack member");
                Files.createDirectories(out.getParentFile().toPath());
                try (InputStream in=zip.getInputStream(entry); FileOutputStream file=new FileOutputStream(out)) {
                    byte[] buf = new byte[128*1024];
                    int n; long count = 0; CRC32 crc = new CRC32();
                    while ((n=in.read(buf))!=-1) {
                        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                        count += n; written += n;
                        if (count>entry.getSize() || written>total) throw new IOException("Runtime size mismatch");
                        file.write(buf,0,n); crc.update(buf,0,n);
                        if (written-reported >= 1024*1024) { progress.update(written,total); reported=written; }
                    }
                    if (count!=entry.getSize() || crc.getValue()!=entry.getCrc()) throw new IOException("Runtime integrity mismatch");
                }
                Os.chmod(out.getAbsolutePath(), relative.endsWith(".so") ? 0500 : 0400);
            }
            if (written!=total) throw new IOException("Incomplete runtime image");
            Files.createFile(new File(temp,"complete").toPath());
            Files.move(temp.toPath(),dest.toPath(),StandardCopyOption.ATOMIC_MOVE);
            progress.update(total,total);
            return dest;
        } finally { remove(temp); }
    }

    static void remove(File file) throws IOException {
        if (file.isDirectory() && !Files.isSymbolicLink(file.toPath())) {
            File[] children=file.listFiles();
            if (children==null) throw new IOException("Unreadable runtime directory");
            for(File child:children) remove(child);
        }
        Files.deleteIfExists(file.toPath());
    }
}
