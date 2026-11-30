package com.blockcolc.iris.test;

import android.app.Activity;
import android.app.DownloadManager;
import android.app.Instrumentation;
import android.content.Intent;
import android.net.Uri;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.os.SystemClock;
import com.blockcolc.preview.iris.IrisDownloads;
import java.io.*;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Locale;

/** The self-targeted QA package receives a host-served loopback fixture. The preview and
 * published app keep their HTTPS-only policy. The production transfer, cancel
 * and digest code is used unchanged with Android's real DownloadManager. */
public final class DownloadProbe extends Instrumentation {
    private static final int BYTES=12*1024*1024;
    private static final byte[] PAGE=new byte[65536];
    private int port;
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        port=Integer.parseInt(args.getString("port","0"));
        start();
    }

    private void awaitValidatedWifi() throws IOException {
        var networks=getTargetContext().getSystemService(ConnectivityManager.class);
        long end=SystemClock.elapsedRealtime()+90000;
        Network previous=null;
        long since=0;
        while(SystemClock.elapsedRealtime()<end) {
            var active=networks.getActiveNetwork();
            var caps=networks.getNetworkCapabilities(active);
            if(caps!=null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                if(!active.equals(previous)) { previous=active; since=SystemClock.elapsedRealtime(); }
                if(SystemClock.elapsedRealtime()-since>=8000) return;
            } else previous=null;
            SystemClock.sleep(250);
        }
        throw new IOException("The QA device has no stable validated Wi-Fi network");
    }

    private long await(IrisDownloads downloads,int status,boolean partial) throws Exception {
        long end=SystemClock.elapsedRealtime()+(status==DownloadManager.STATUS_SUCCESSFUL?180000:60000);
        String last="missing";
        while(SystemClock.elapsedRealtime()<end) {
            var state=downloads.state();
            if(state!=null) {
                var manager=getTargetContext().getSystemService(DownloadManager.class);
                try(var c=manager.query(new DownloadManager.Query().setFilterById(downloads.id()))) {
                    if(c!=null && c.moveToFirst()) last="status "+state.status+", reason "+
                        c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))+", bytes "+state.bytes;
                }
            }
            if(state!=null && state.status==status && (!partial || state.bytes>0 && state.bytes<BYTES)) return state.bytes;
            if(state!=null && state.status==DownloadManager.STATUS_FAILED && status!=state.status)
                throw new IOException("System download failed: "+last);
            SystemClock.sleep(65);
        }
        throw new IOException("DownloadManager did not reach state "+status+" ("+last+")");
    }
    @Override public void onStart() {
        Bundle result=new Bundle();
        var app=getTargetContext();
        var downloads=new IrisDownloads(app);
        Activity foreground=null;
        File verified=new File(app.getCacheDir(),"qa-verified");
        try {
            if(!app.getPackageName().equals("com.blockcolc.iris.test")) throw new IOException("Requires the QA package");
            foreground=startActivitySync(new Intent(app,Activity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            for(int i=0;i<PAGE.length;i++) PAGE[i]=(byte)(i*29+7);
            var sha=MessageDigest.getInstance("SHA-256");
            for(int i=0;i<BYTES/PAGE.length;i++) sha.update(PAGE);
            StringBuilder hash=new StringBuilder();
            for(byte b:sha.digest()) hash.append(String.format(Locale.ROOT,"%02x",b&255));
            if (port<1024 || port>65535) throw new IOException("Missing host fixture port");
            String base="http://127.0.0.1:"+port;
            Uri good=Uri.parse(base+"/pack");
            awaitValidatedWifi();
            downloads.start(good,BYTES,hash.toString());
            long partial=await(downloads,DownloadManager.STATUS_RUNNING,true);
            long firstId=downloads.id();
            downloads=new IrisDownloads(app);
            if(downloads.id()!=firstId) throw new IOException("Lost pending transfer after reopening");
            downloads.cancel();
            File[] leftovers=app.getExternalFilesDir("iris-download").listFiles();
            var manager=app.getSystemService(DownloadManager.class);
            try(var cancelled=manager.query(new DownloadManager.Query().setFilterById(firstId))) {
                if(cancelled==null || cancelled.moveToFirst() || downloads.state()!=null)
                    throw new IOException("Cancelled system transfer still exists");
            }
            if(leftovers==null || leftovers.length!=0)
                throw new IOException("Cancelled transfer left files: "+java.util.Arrays.toString(leftovers));
            downloads.start(Uri.parse(base+"/missing"),BYTES,hash.toString());
            await(downloads,DownloadManager.STATUS_FAILED,false);
            downloads.start(good,BYTES,hash.toString());
            long received=await(downloads,DownloadManager.STATUS_SUCCESSFUL,false);
            if(received!=BYTES) throw new IOException("Incorrect byte progress");
            boolean rejected=false;
            try(InputStream input=downloads.completed()) {
                try { IrisDownloads.copyVerified(input,verified,BYTES,"ff",BYTES,()->{}); }
                catch(IOException e) { rejected="Package checksum mismatch".equals(e.getMessage()); }
            }
            if(!rejected) throw new IOException("Corrupt digest accepted");
            try(InputStream input=downloads.completed()) {
                IrisDownloads.copyVerified(input,verified,BYTES,hash.toString(),BYTES,()->{});
            }
            if(verified.length()!=BYTES) throw new IOException("Incomplete verified file");
            result.putString("stream","DownloadManager retry, cancel, cleanup and checksum passed. Partial "+partial+"; complete "+received+" bytes.\n");
        } catch(Exception e) { result.putString("error",e.toString()); result.putString("stream",e+"\n"); }
        finally {
            if(foreground!=null) foreground.finish();
            try { downloads.cancel(); Files.deleteIfExists(verified.toPath()); }
            catch(IOException e) { result.putString("error",e.toString()); }
            finish(result.containsKey("error") ? Activity.RESULT_CANCELED : Activity.RESULT_OK,result);
        }
    }
}
