package com.blockcolc.iris.android;

import android.app.ActivityManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.*;
import android.system.Os;
import android.view.Surface;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import net.kdt.pojavlaunch.utils.JREUtils;
import com.oracle.dalvik.VMLauncher;
import org.json.*;
import org.lwjgl.glfw.CallbackBridge;

/** Only the signed split declares this private, bound process. The activity owns
 * the surface, input and standby policy. A VM exit cannot end the focus process. */
public final class IrisRenderService extends Service {
    private final AtomicBoolean started = new AtomicBoolean();
    private volatile Messenger client;
    private volatile boolean nativeReady;
    private int width, height;
    private boolean demoRequested;
    private boolean useClassCache, useQuickJit, useEarlySceneDecode;
    private volatile JvmClassCache classCache;
    private int lastStartupStage;
    private Handler main;
    private Messenger binder;

    @Override public void onCreate() {
        super.onCreate();
        main = new Handler(Looper.getMainLooper());
        binder = new Messenger(new Handler(Looper.getMainLooper(), this::message));
    }

    @Override public IBinder onBind(Intent intent) { return binder.getBinder(); }
    @Override public boolean onUnbind(Intent intent) { exit(); return false; }

    private boolean message(Message msg) {
        if (msg.what == 2) { exit(); return true; }
        if (msg.what == 4) {
            // The foreground view matched the current revision and received a new buffer.
            if (useClassCache && classCache != null) classCache.trainAfterFrame();
            return true;
        }
        if (msg.what == 3) {
            width = msg.arg1; height = msg.arg2;
            if (nativeReady && width>0 && height>0) CallbackBridge.nativeSendScreenSize(width,height);
            return true;
        }
        if (msg.what != 1 || !started.compareAndSet(false,true)) return false;
        client = msg.replyTo;
        Bundle process = new Bundle(); process.putInt("pid",android.os.Process.myPid()); report(16,process);
        Bundle data = msg.getData();
        useClassCache = data.getBoolean("irisClassCache", false);
        useQuickJit = data.getBoolean("irisQuickJit", false);
        useEarlySceneDecode = data.getBoolean("irisEarlySceneDecode", false);
        boolean earlyGraphics = data.getBoolean("irisEarlyGraphics", false);
        Surface surface = data.getParcelable("surface");
        width = msg.arg1; height = msg.arg2;
        Thread worker = new Thread(() -> {
            try {
                if (surface == null || !surface.isValid()) throw new IOException("Display surface unavailable");
                File root = new File(getNoBackupFilesDir(),"iris");
                File image = RuntimeImage.prepare(this,root,(done,total) -> {
                    Bundle b = new Bundle(); b.putLong("bytes",done); b.putLong("total",total); report(10,b);
                }, earlyGraphics ? candidate -> checkGraphics(root,candidate) : null);
                launch(surface,root,image,earlyGraphics);
                throw new IOException("Minecraft renderer exited");
            } catch(Throwable e) {
                android.util.Log.e("BlockcolcIris","Runtime stopped",e);
                Bundle b = new Bundle();
                b.putString("error",e.getClass().getSimpleName()+": "+e.getMessage());
                report(12,b);
                main.postDelayed(this::exit,300);
            }
        },"Iris-render-runtime");
        worker.start();
        return true;
    }

    private void exit() {
        if (started.get()) android.os.Process.killProcess(android.os.Process.myPid());
        else stopSelf();
    }

    private void report(int code, Bundle data) {
        Messenger target = client;
        if (target == null) return;
        Message msg = Message.obtain(null,code); msg.setData(data);
        try { target.send(msg); } catch(RemoteException e) { exit(); }
    }

    private static String read(File path, int max) throws IOException {
        if (!path.isFile() || path.length()>max) throw new IOException("Missing or invalid "+path.getName());
        return new String(Files.readAllBytes(path.toPath()), StandardCharsets.UTF_8);
    }

    private void watch(File bridge, String previous) {
        if (!started.get()) return;
        try {
            File failure = new File(bridge,"failure.txt");
            if (failure.isFile()) throw new IOException(read(failure,8192));
            if (new File(bridge,"jvm-crash.log").isFile()) throw new IOException("Iris graphics runtime crashed");
            if (lastStartupStage < 4) {
                File stage = new File(bridge,"startup-stage");
                if (stage.isFile()) {
                    int next = Integer.parseInt(read(stage,8));
                    if (next > lastStartupStage && next <= 4) {
                        Bundle b = new Bundle();
                        b.putInt("stage",next);
                        report(18,b);
                        lastStartupStage = next;
                    }
                }
            }
            boolean welcome = new File(bridge,"demo-welcome").isFile();
            if (welcome && !demoRequested) report(15,new Bundle());
            demoRequested = welcome;
            File receipt = new File(bridge,"frame.json"), current = new File(bridge,"current");
            if (receipt.isFile() && current.isFile()) {
                String data = read(receipt,8192);
                JSONObject frame=new JSONObject(data);
                boolean currentFrame = frame.getString("revision").equals(read(current,128).trim())
                    && frame.getString("shader").equals(selectedShader(bridge.getParentFile()));
                if (!currentFrame && !previous.isEmpty()) {
                    report(14,new Bundle());
                    previous = "";
                } else if (!data.equals(previous) && currentFrame) {
                    Bundle b = new Bundle(); b.putString("frame",data); report(11,b);
                    previous = data;
                }
            } else if(!previous.isEmpty()) {
                report(14,new Bundle());
                previous="";
            }
            String next = previous;
            main.postDelayed(() -> watch(bridge,next),200);
        } catch(Exception e) {
            Bundle b = new Bundle(); b.putString("error",e.getMessage()); report(12,b);
            main.postDelayed(this::exit,300);
        }
    }

    private static String selectedShader(File game) throws IOException {
        File file=new File(game,"config/iris.properties");
        if(!file.isFile()) return "";
        Properties config=new Properties();
        try(InputStream input=new FileInputStream(file)) { config.load(input); }
        return Boolean.parseBoolean(config.getProperty("enableShaders","true"))
            ? config.getProperty("shaderPack","") : "";
    }

    private void checkGraphics(File root, File image) throws Exception {
        File jre = new File(image,"jre"), jlib = new File(jre,"lib");
        File jvm = new File(jlib,"server"), natives = new File(image,"native");
        File game = new File(root,"game"), temp = new File(root,"tmp");
        Files.createDirectories(temp.toPath());
        String ld=jvm+":"+jlib+":"+natives;
        String[][] env={{"JAVA_HOME",jre.toString()},{"HOME",game.toString()},{"TMPDIR",temp.toString()},
            {"LD_LIBRARY_PATH",ld},{"POJAV_NATIVEDIR",natives.toString()},
            {"AMETHYST_RENDERER","opengles3_desktopgl_zink_kopper"},{"POJAVEXEC_EGL","libEGL_mesa.so"},
            {"FORCE_VSYNC","true"},{"LIBGL_ES","3"},
            {"MESA_LOADER_DRIVER_OVERRIDE","zink"},{"GALLIUM_DRIVER","zink"},{"LIBGL_DRIVERS_PATH",natives.toString()},
            {"MESA_SHADER_CACHE_DIR",temp.toString()},{"AWTSTUB_WIDTH",String.valueOf(width)},{"AWTSTUB_HEIGHT",String.valueOf(height)}};
        for(String[] pair:env) Os.setenv(pair[0],pair[1],true);
        CallbackBridge.densityDpi=getResources().getDisplayMetrics().densityDpi;
        System.load(new File(natives,"libpojavexec.so").getAbsolutePath());
        JREUtils.setLdLibraryPath(ld);
        if (!JREUtils.dlopen(new File(natives,"libglapi.so").getAbsolutePath()))
            throw new IOException("Mesa GL dispatch library unavailable");
        System.load(new File(natives,"libblockcolc_iris_probe.so").getAbsolutePath());
        String capability=probeGraphics(natives.getAbsolutePath());
        if(!capability.startsWith("OK ")) throw new IOException("Iris GL 4.3 · "+capability);
        Bundle graphics=new Bundle(); graphics.putString("device",capability.substring(3)); report(17,graphics);
    }

    private void launch(Surface surface, File root, File image, boolean earlyGraphics) throws Exception {
        File imports = new File(root,"imports");
        String id = read(new File(imports,"current"),36);
        if (!UUID.fromString(id).toString().equals(id)) throw new IOException("Invalid game import");
        File source = new File(imports,id), game = new File(root,"game"), bridge = new File(game,"bridge");
        File jre = new File(image,"jre"), jlib = new File(jre,"lib"), natives = new File(image,"native");
        File jvm = new File(jlib,"server"), temp = new File(root,"tmp");
        File managedMods = new File(root,"empty-mods");
        for (File dir : Arrays.asList(bridge,temp,managedMods)) Files.createDirectories(dir.toPath());
        RuntimeConsole.attach(game);
        Files.deleteIfExists(new File(bridge,"frame.json").toPath());
        Files.deleteIfExists(new File(bridge,"failure.txt").toPath());
        Files.deleteIfExists(new File(bridge,"demo-welcome").toPath());
        Files.deleteIfExists(new File(bridge,"demo-accept").toPath());
        Files.deleteIfExists(new File(bridge,"startup-stage").toPath());
        Files.deleteIfExists(new File(bridge,"jvm-crash.log").toPath());
        JSONObject recipe = new JSONObject(read(new File(image,"game-lock.json"),65536));
        List<String> paths = new ArrayList<>();
        List<String> mods = new ArrayList<>();
        File[] lwjgl = new File(image,"lwjgl").listFiles((dir,name)->name.endsWith(".jar"));
        if (lwjgl==null) throw new IOException("LWJGL missing");
        Arrays.sort(lwjgl);
        for (File file:lwjgl) paths.add(file.getAbsolutePath());
        JSONArray files = recipe.getJSONArray("files");
        for(int i=0;i<files.length();i++) {
            JSONObject entry=files.getJSONObject(i);
            String name=entry.getString("path");
            File file=new File(source,name);
            if(!file.isFile() || file.length()!=entry.getLong("size")) throw new IOException("Damaged game import: "+name);
            if(name.startsWith("libraries/")) paths.add(file.getAbsolutePath());
            if(name.startsWith("mods/")) mods.add(file.getAbsolutePath());
        }
        File clientJar = new File(source,"client.jar");
        paths.add(clientJar.getAbsolutePath());
        mods.add(new File(image,"mods/blockcolc-view.jar").getAbsolutePath());
        File options = new File(game,"options.txt");
        if (!options.exists()) Files.write(options.toPath(),("onboardAccessibility:false\nrenderDistance:4\nsimulationDistance:5\nmaxFps:30\npauseOnLostFocus:false\n").getBytes("UTF-8"));
        File glLibrary = new File(natives,"libglxshim.so");
        if (!earlyGraphics) checkGraphics(root,image);
        else {
            // On first install the earlier probe ran before the JRE directories existed.
            JREUtils.setLdLibraryPath(jvm+":"+jlib+":"+natives);
        }
        JREUtils.setupBridgeWindow(surface);
        CallbackBridge.nativeSendScreenSize(Math.max(1,width),Math.max(1,height));
        nativeReady = true;
        for (File lib : Arrays.asList(new File(jlib,"libjli.so"),new File(jvm,"libjvm.so"),new File(jlib,"libverify.so"),
                new File(jlib,"libjava.so"),new File(jlib,"libnet.so"),new File(jlib,"libnio.so"),
                new File(natives,"libEGL_mesa.so"),glLibrary)) {
            if (!JREUtils.dlopen(lib.getAbsolutePath())) throw new IOException("Could not load "+lib.getName());
        }
        if (JREUtils.chdir(game.getAbsolutePath())!=0) throw new IOException("Could not select game directory");
        ActivityManager.MemoryInfo memory=new ActivityManager.MemoryInfo();
        ((ActivityManager)getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(memory);
        long heap=Math.max(384,Math.min(1800,memory.availMem/(3*1024*1024)));
        String[] args={"java","-Xms64m","-Xmx"+heap+"m","-Dfile.encoding=UTF-8","-Djava.home="+jre,"-Duser.home="+game,
            "-XX:-CreateCoredumpOnCrash","-XX:ErrorFile="+new File(bridge,"jvm-crash.log"),
            "-Djava.io.tmpdir="+temp,"-Djava.library.path="+natives,"-Dorg.lwjgl.librarypath="+natives,
            "-Dorg.lwjgl.opengl.libname="+glLibrary,"-Dorg.lwjgl.freetype.libname="+new File(natives,"libfreetype.so"),
            "-Dglfwstub.windowWidth="+width,"-Dglfwstub.windowHeight="+height,"-Dglfwstub.initEgl=false",
            "-Dorg.lwjgl.spvc.libname=spirv-cross-c-shared","-Dorg.lwjgl.system.allocator=system","-Djna.boot.library.path="+natives,
            "-Djava.awt.headless=true","-Dfabric.noGui=true","--enable-native-access=ALL-UNNAMED",
            "-Dfabric.modsFolder="+managedMods,"-Dfabric.addMods="+android.text.TextUtils.join(":",mods),
            "-Dfabric.gameJarPath="+clientJar,"-Dblockcolc.iris.view=true","-cp",android.text.TextUtils.join(":",paths),
            "net.fabricmc.loader.impl.launch.knot.KnotClient","--demo","--version","26.2","--gameDir",game.toString(),
            "--assetsDir",new File(source,"assets").toString(),"--assetIndex","32","--accessToken","0","--username","Player",
            "--graphicsBackend","opengl","--width",String.valueOf(width),"--height",String.valueOf(height)};
        report(13,new Bundle());
        main.post(() -> watch(bridge,""));
        List<String> launchArgs = new ArrayList<>(Arrays.asList(args));
        List<String> vmOptions = new ArrayList<>();
        if (useQuickJit) vmOptions.add("-XX:TieredStopAtLevel=1");
        if (useEarlySceneDecode) vmOptions.add("-Dblockcolc.earlySceneDecode=true");
        try {
            if (useClassCache) {
                classCache = new JvmClassCache(this, image);
                classCache.addOptions(vmOptions);
            } else JvmClassCache.clear(image);
        } catch (Exception e) {
            android.util.Log.w("BlockcolcIris", "JDK class cache unavailable", e);
        }
        launchArgs.addAll(1, vmOptions);
        int code=VMLauncher.launchJVM(launchArgs.toArray(new String[0]));
        throw new IOException("Minecraft VM exit code "+code);
    }

    private static native String probeGraphics(String nativeDirectory);

}
