package com.blockcolc.iris.test;

import android.app.*;
import android.content.*;
import android.graphics.SurfaceTexture;
import android.os.*;
import android.view.*;
import android.widget.FrameLayout;
import com.blockcolc.preview.iris.IrisGameImport;
import com.blockcolc.world.iris.IrisShaderLibrary;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.zip.*;
import org.json.JSONObject;

/** Separate, same-signed instrumentation APK. Uses an isolated preview AVD and
 * the local owner's personal game/shader inputs pushed by the host smoke test. */
public final class RenderProbe extends Instrumentation implements ServiceConnection, TextureView.SurfaceTextureListener {
    private final CountDownLatch done=new CountDownLatch(1);
    private volatile boolean bound, finished, received;
    private volatile String error, frame;
    private long startTime;
    private Context app;
    private TextureView view;
    private Surface surface;
    private File root,bridge;
    private Messenger remote,inbox;
    private boolean logsOnly, expectUnsupported, earlyGraphics, freshRuntime, classCacheOnly;
    private long extractedBytes;

    private boolean physical;
    private String fixturePrefix="blockcolc-probe-";
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        physical="true".equals(args.getString("physical"));
        String fixtureId=args.getString("fixtureId","");
        if(fixtureId.matches("[a-f0-9]{32}")) fixturePrefix="blockcolc-probe-"+fixtureId+"-";
        logsOnly="true".equals(args.getString("logsOnly"));
        expectUnsupported="true".equals(args.getString("expectUnsupported"));
        earlyGraphics="true".equals(args.getString("earlyGraphics"));
        freshRuntime="true".equals(args.getString("freshRuntime"));
        classCacheOnly="true".equals(args.getString("classCacheOnly"));
        start();
    }

    private void logs() {
        if(root==null || !new File(root,".render-probe-owned").isFile()) return;
        File game=new File(root,"game");
        for(File file:new File[]{new File(game,"logs/latest.log"),new File(game,"logs/renderer-console.log"),new File(game,"bridge/failure.txt")}) {
            if(!file.isFile()) continue;
            try(RandomAccessFile in=new RandomAccessFile(file,"r")){
                int n=(int)Math.min(8192,in.length());
                in.seek(in.length()-n);
                byte[] data=new byte[n];in.readFully(data);
                stage(file.getName()+"\n"+new String(data,"UTF-8"));
            } catch(IOException ignored) {}
        }
    }

    private void stage(String text) { Bundle b=new Bundle(); b.putString("stream",text+"\n"); sendStatus(1,b); }
    private InputStream fixture(String name) {
        return new ParcelFileDescriptor.AutoCloseInputStream(getUiAutomation().executeShellCommand("cat /data/local/tmp/"+fixturePrefix+name));
    }
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            app=getTargetContext();
            if(!"com.blockcolc.preview".equals(app.getPackageName()) || (!physical && !Build.MODEL.contains("sdk_gphone")))
                throw new IOException("Requires the isolated preview on the named QA device");
            if(classCacheOnly) {
                result.putString("stream",ClassCacheProbe.check(app)+"\n");
                return;
            }
            root=new File(app.getNoBackupFilesDir(),"iris");
            if(logsOnly) { logs(); result.putString("stream","Read the previous isolated runtime logs\n"); return; }
            if (!root.isDirectory() && !root.mkdirs()) throw new IOException("Cannot prepare test directory");
            File marker=new File(root,".render-probe-owned");
            if (!marker.isFile() && root.list().length>0) throw new IOException("Refusing to overwrite existing optional user data");
            if (!marker.isFile()) marker.createNewFile();
            if (freshRuntime) {
                if (physical) throw new IOException("Fresh runtime measurement requires the isolated AVD");
                Path images = new File(root,"images").toPath();
                if (Files.exists(images)) try (java.util.stream.Stream<Path> files = Files.walk(images)) {
                    for (Path file : (Iterable<Path>) files.sorted(java.util.Comparator.reverseOrder())::iterator)
                        Files.delete(file);
                }
            }
            File imports=new File(root,"imports");
            if (IrisGameImport.current(imports)==null) {
                String recipe;
                try(BufferedReader r=new BufferedReader(new InputStreamReader(app.getAssets().open("blockcolc-iris/game-lock.json"),"UTF-8"))) {
                    StringBuilder text=new StringBuilder(); String line; while((line=r.readLine())!=null) text.append(line); recipe=text.toString();
                }
                stage("Importing personal game files through the production verifier");
                try(InputStream in=fixture("game.zip")) { IrisGameImport.install(imports,recipe,in,(d,t)->{}); }
            }
            File game=new File(root,"game");
            bridge=new File(game,"bridge");
            Files.createDirectories(bridge.toPath());
            IrisShaderLibrary library=new IrisShaderLibrary(game);
            try(InputStream shader=fixture("shader.zip")) { library.select(library.install(shader,"probe.zip")); }
            try(ZipInputStream zip=new ZipInputStream(fixture("scene.zip"))) {
                ZipEntry entry;
                while((entry=zip.getNextEntry())!=null) {
                    String name=entry.getName();
                    if(!name.equals("current")&&!name.matches("objects/[0-9a-f]{64}\\.(blocks|json)")) throw new IOException("Unexpected scene member");
                    File out=new File(bridge,name);
                    Files.createDirectories(out.getParentFile().toPath());
                    try(FileOutputStream dest=new FileOutputStream(out)) {
                        byte[] buf=new byte[8192]; int n; long size=0;
                        int limit=name.endsWith(".json") ? 32<<20 : name.endsWith(".blocks") ? 262144 : 80;
                        while((n=zip.read(buf))!=-1){size+=n;if(size>limit)throw new IOException("Oversized scene");dest.write(buf,0,n);}
                    }
                }
            }
            stage("Starting render service on a visible TextureView");
            Activity activity=startActivitySync(app.getPackageManager().getLaunchIntentForPackage(app.getPackageName()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            startTime=SystemClock.elapsedRealtime();
            runOnMainSync(()->{
                inbox=new Messenger(new Handler(Looper.getMainLooper(),this::message));
                view=new TextureView(activity); view.setSurfaceTextureListener(this);
                activity.addContentView(view,new FrameLayout.LayoutParams(640,480));
            });
            if (!done.await(180,TimeUnit.SECONDS)) throw new IOException("Timed out waiting for a presented live frame");
            if(expectUnsupported) {
                if(received || error==null || !error.contains("Iris GL 4.3"))
                    throw new IOException("Expected an explicit GL capability error; received "+error);
                result.putString("stream","GL capability rejected after "+(SystemClock.elapsedRealtime()-startTime)
                    +" ms: "+error+"; extraction progress bytes="+extractedBytes+"; earlyGraphics="+earlyGraphics+"\n");
                return;
            }
            if(error!=null) throw new IOException(error);
            if(!received||frame==null)throw new IOException("Missing live frame");
            result.putString("stream","Presented live frame after "+(SystemClock.elapsedRealtime()-startTime)+" ms: "+frame+"\n");
            result.putString("frame",frame);
        } catch(Throwable e) { logs(); result.putString("error",e.toString()); result.putString("stream",e+"\n"); }
        finally {
            finished=true;
            if (bound) runOnMainSync(()->{
                try { if(remote!=null) remote.send(Message.obtain(null,2)); } catch(RemoteException ignored) {}
                app.unbindService(this); if(surface!=null)surface.release();
            });
            finish(result.containsKey("error")?Activity.RESULT_CANCELED:Activity.RESULT_OK,result);
        }
    }

    private boolean message(Message msg) {
        if(msg.what==10) extractedBytes=msg.getData().getLong("bytes");
        if(msg.what==13) stage("Android runtime prepared; starting embedded JVM");
        if(msg.what==15) {
            try { Files.write(new File(bridge,"demo-accept").toPath(),new byte[]{1}); }
            catch(IOException e) { fail(e.toString()); }
        }
        if(msg.what==12) fail(msg.getData().getString("error"));
        if(msg.what==11) {
            frame=msg.getData().getString("frame");
            try { if(new JSONObject(frame).getString("shader").isEmpty()) throw new IOException("No shader"); }
            catch(Exception e) { fail(e.toString()); return true; }
            received=true;
            view.invalidate();
        }
        return true;
    }
    private void fail(String text){error=text;done.countDown();}
    @Override public void onServiceConnected(ComponentName name, IBinder service) {
        remote=new Messenger(service);
        Message m=Message.obtain(null,1,640,480);m.replyTo=inbox;
        Bundle b=new Bundle();b.putParcelable("surface",surface);b.putBoolean("irisEarlyGraphics",earlyGraphics);m.setData(b);
        try{remote.send(m);}catch(RemoteException e){fail(e.toString());}
    }
    @Override public void onServiceDisconnected(ComponentName name){if(!finished)fail("Render process disconnected");}
    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture,int width,int height) {
        surface=new Surface(texture);
        Intent intent=new Intent().setClassName(app.getPackageName(),"com.blockcolc.iris.android.IrisRenderService");
        bound=app.bindService(intent,this,Context.BIND_AUTO_CREATE);
        if(!bound)fail("Render service unavailable");
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture,int w,int h) {}
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture){return true;}
    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture){if(received)done.countDown();}
}
