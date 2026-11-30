package com.blockcolc.preview.iris;

import android.app.DownloadManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.ArrayList;


/** System-owned transfers survive Activity and process recreation. A verified
 * APK stays private until the package manager has checked the app signature. */
@android.annotation.TargetApi(26)
public final class IrisDownloads {
    public static final class Transfer {
        public final int status;
        public final long bytes,total;
        Transfer(int status,long bytes,long total) { this.status=status; this.bytes=bytes; this.total=total; }
    }
    private static final String TITLE = "Blockcolc · Iris";
    private static final String DESCRIPTION = "Iris 光影渲染可选包 / Optional Iris renderer";
    private final Context app;
    private final SharedPreferences prefs;
    private final DownloadManager manager;

    public IrisDownloads(Context context) {
        app=context.getApplicationContext();
        prefs=app.getSharedPreferences("iris-renderer",Context.MODE_PRIVATE);
        manager=app.getSystemService(DownloadManager.class);
    }
    public long id() { return prefs.getLong("downloadId",-1); }
    public void start(Uri url,long length,String hash) throws IOException {
        cancel();
        // DownloadProvider owns the temporary file and the transfer together.
        // Removing its row also stages cleanup if its writer is still closing.
        var request=new DownloadManager.Request(url).setTitle(TITLE).setDescription(DESCRIPTION)
            .setAllowedOverRoaming(false).setMimeType("application/vnd.android.package-archive");
        long id=manager.enqueue(request);
        if(!prefs.edit().putLong("downloadId",id).putLong("assetBytes",length).putString("assetHash",hash).commit()) {
            manager.remove(id);
            throw new IOException("Could not save download");
        }
    }
    public Transfer state() {
        long id=id();
        if(id<0) return null;
        long expected=prefs.getLong("assetBytes",0);
        try(Cursor c=manager.query(new DownloadManager.Query().setFilterById(id))) {
            if(c!=null && c.moveToFirst()) return new Transfer(c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),expected);
        }
        return new Transfer(DownloadManager.STATUS_FAILED,0,expected);
    }
    public InputStream completed() throws IOException {
        Uri uri=manager.getUriForDownloadedFile(id());
        if(uri==null) throw new IOException("Download incomplete");
        InputStream stream=app.getContentResolver().openInputStream(uri);
        if(stream==null) throw new IOException("Downloaded file unavailable");
        return stream;
    }
    public void cancel() throws IOException {
        long id=id();
        File directory=app.getExternalFilesDir("iris-download");
        var owned=new ArrayList<Long>();
        if(id>=0) owned.add(id);
        // Reclaim jobs even if the process stopped after enqueue but before saving the ID.
        // Other DownloadManager clients in this app may use different directories.
        try(Cursor c=manager.query(new DownloadManager.Query())) {
            while(c!=null && c.moveToNext()) {
                if (TITLE.equals(c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)))
                        && DESCRIPTION.equals(c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_DESCRIPTION)))) {
                    owned.add(c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)));
                    continue;
                }
                // Also recognize this feature's legacy external-file transfers.
                String local=c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI));
                if(local==null) continue;
                Uri uri=Uri.parse(local);
                if(!"file".equals(uri.getScheme()) || uri.getPath()==null) continue;
                File file=new File(uri.getPath());
                if(directory!=null && directory.equals(file.getParentFile()) && isRuntimeFile(file))
                    owned.add(c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)));
            }
        }
        if(!owned.isEmpty()) manager.remove(owned.stream().distinct().mapToLong(Long::longValue).toArray());
        if(!prefs.edit().remove("downloadId").remove("assetHash").remove("assetBytes").commit())
            throw new IOException("Could not clear download");
        File[] files=directory==null ? null : directory.listFiles(IrisDownloads::isRuntimeFile);
        if(files!=null) for(File file:files) java.nio.file.Files.deleteIfExists(file.toPath());
    }
    private static boolean isRuntimeFile(File file) {
        String name=file.getName();
        return name.equals("runtime.apk") || name.matches("runtime-[0-9a-f-]{36}\\.apk");
    }
    public static void copyVerified(InputStream input,File temp,long size,String digest,long limit,Runnable checkpoint) throws IOException {
        if(size!= -1 && (size<=0 || size>limit)) throw new IOException("Invalid package size");
        MessageDigest sha;
        try { sha=MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
        long bytes=0;
        try(FileOutputStream out=new FileOutputStream(temp)) {
            byte[] buf=new byte[128*1024];
            for(;;) {
                checkpoint.run();
                int n=input.read(buf);
                if(n<0) break;
                bytes+=n;
                if(bytes>(size>=0?size:limit)) throw new IOException("Package size exceeded");
                out.write(buf,0,n);
                sha.update(buf,0,n);
            }
            out.getFD().sync();
        }
        if(size>=0 && bytes!=size) throw new IOException("Incomplete package");
        if(digest!=null) {
            StringBuilder hex=new StringBuilder(64);
            for(byte b:sha.digest()) hex.append(String.format(Locale.ROOT,"%02x",b&255));
            if(!digest.contentEquals(hex)) throw new IOException("Package checksum mismatch");
        }
    }
}
