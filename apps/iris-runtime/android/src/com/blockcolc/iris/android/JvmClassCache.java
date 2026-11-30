package com.blockcolc.iris.android;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Process;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;
import com.oracle.dalvik.VMLauncher;
import net.kdt.pojavlaunch.utils.JREUtils;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Local HotSpot base CDS archive. Only the JDK's shipped classlist is trained.
 * RuntimeImage gives each signed split install (including its ABI) a new directory. */
public final class JvmClassCache {
    private final File image, directory, archive, stamp;
    private final String split;
    private boolean attempted;
    private static final String TAG = "BlockcolcIris";
    private static final String DIRECTORY = "jdk-cds-v1";

    JvmClassCache(Context ctx, File image) throws Exception {
        this.image = image;
        directory = new File(image, DIRECTORY);
        archive = new File(directory, "classes.jsa");
        stamp = new File(directory, "verified");
        ApplicationInfo info = ctx.getPackageManager().getApplicationInfo(ctx.getPackageName(), 0);
        int index = Arrays.asList(info.splitNames).indexOf("blockcolc_iris");
        if (index < 0) throw new IOException("Iris split unavailable");
        split = info.splitSourceDirs[index];
    }

    static void clear(File image) throws IOException {
        RuntimeImage.remove(new File(image, DIRECTORY));
    }

    private String identity(File file) {
        return image.getName() + "\n" + Process.is64Bit() + "\n" + file.length() + "\n" + file.lastModified();
    }

    private String verifiedDigest() {
        try {
            if (!archive.isFile() || archive.length() == 0 || !stamp.isFile() || stamp.length() >= 256) return null;
            String contents = new String(Files.readAllBytes(stamp.toPath()), StandardCharsets.UTF_8);
            String prefix = identity(archive) + "\n";
            if (contents.startsWith(prefix) && contents.length() == prefix.length() + 64) return contents.substring(prefix.length());
        } catch (IOException ignored) {}
        return null;
    }

    private static String digest(File file) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[65536];
            int n;
            while ((n = input.read(buffer)) != -1) sha.update(buffer, 0, n);
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte b : sha.digest()) hex.append(String.format(Locale.ROOT, "%02x", b & 255));
        return hex.toString();
    }

    void addOptions(List<String> args) {
        if (verifiedDigest() != null) {
            args.add("-Xshare:auto");
            args.add("-XX:+VerifySharedSpaces");
            args.add("-XX:SharedArchiveFile=" + archive);
        }
    }

    /** Called only after the renderer has published a live frame. */
    void trainAfterFrame() {
        if (attempted) return;
        attempted = true;
        Thread worker = new Thread(() -> {
            File stage = null;
            File failed = new File(directory, "last-failure");
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                String expected = verifiedDigest();
                if (expected != null && expected.equals(digest(archive))) return;
                Files.createDirectories(directory.toPath());
                Files.deleteIfExists(stamp.toPath());
                long age = System.currentTimeMillis() - failed.lastModified();
                if (failed.isFile() && age >= 0 && age < TimeUnit.HOURS.toMillis(6)) return;
                // A terminated renderer can leave an unpublished staging directory.
                File[] previous = directory.listFiles((d, name) -> name.startsWith("build-"));
                if (previous != null) for (File old : previous) RuntimeImage.remove(old);
                stage = Files.createTempDirectory(directory.toPath(), "build-").toFile();
                File result = new File(stage, "classes.jsa");
                run(stage, result, "dump", 120);
                if (!result.isFile() || result.length() == 0) throw new IOException("Empty CDS archive");
                run(stage, result, "verify", 45);
                Os.chmod(result.toString(), 0400);
                File mark = new File(stage, "verified");
                Files.write(mark.toPath(), (identity(result) + "\n" + digest(result)).getBytes(StandardCharsets.UTF_8));
                Files.move(result.toPath(), archive.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                Files.move(mark.toPath(), stamp.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                Files.deleteIfExists(failed.toPath());
                Log.i(TAG, "Verified JDK class archive bytes=" + archive.length());
            } catch (Exception e) {
                try { Files.write(failed.toPath(), new byte[0]); } catch (IOException ignored) {}
                Log.w(TAG, "JDK class archive unavailable, using ordinary VM startup", e);
            } finally {
                if (stage != null) try { RuntimeImage.remove(stage); } catch (IOException ignored) {}
            }
        }, "Iris-CDS-build");
        worker.setDaemon(true);
        worker.start();
    }

    private void run(File work, File result, String mode, int timeoutSeconds) throws Exception {
        ProcessBuilder pb = new ProcessBuilder("/system/bin/app_process64", "/system/bin",
            JvmClassCache.class.getName(), mode, image.toString(), result.toString(), String.valueOf(Process.myPid()));
        pb.environment().put("CLASSPATH", split);
        // The active renderer exports its Mesa paths. app_process must bind the
        // platform's libcutils before any optional native dependencies load.
        pb.environment().remove("LD_LIBRARY_PATH");
        pb.directory(work).redirectErrorStream(true).redirectOutput(new File(work, mode + ".log"));
        java.lang.Process child = pb.start();
        try {
            if (!child.waitFor(timeoutSeconds, TimeUnit.SECONDS)) throw new IOException("CDS " + mode + " timed out");
            if (child.exitValue() != 0) throw new IOException("CDS " + mode + " exited " + child.exitValue());
        } finally {
            if (child.isAlive()) { child.destroyForcibly(); child.waitFor(); }
        }
    }

    /** Entry point for a separate ART process. No second HotSpot VM in the renderer.
     * This uses the same signed JLI and JDK libraries as IrisRenderService. */
    public static void main(String[] args) throws Exception {
        if (args.length != 4) throw new IllegalArgumentException("mode image archive parentPid");
        int parent = Integer.parseInt(args[3]);
        if (parent > 0) {
            Os.prctl(1 /* PR_SET_PDEATHSIG */, OsConstants.SIGKILL, 0, 0, 0);
            if (Os.getppid() != parent) throw new IOException("Renderer already exited");
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
        }
        String mode = args[0];
        File image = new File(args[1]), result = new File(args[2]);
        File jre = new File(image, "jre"), lib = new File(jre, "lib"), server = new File(lib, "server");
        File natives = new File(image, "native"), work = result.getParentFile();
        String ld = server + ":" + lib;
        Os.setenv("JAVA_HOME", jre.toString(), true);
        Os.setenv("HOME", work.toString(), true);
        Os.setenv("TMPDIR", work.toString(), true);
        Os.setenv("POJAV_NATIVEDIR", natives.toString(), true);
        Os.setenv("LD_LIBRARY_PATH", ld, true);
        System.load(new File(natives, "libpojavexec.so").getAbsolutePath());
        JREUtils.setLdLibraryPath(ld);
        for (File f : Arrays.asList(new File(natives, "libc++_shared.so"), new File(lib, "libjli.so"), new File(server, "libjvm.so"),
                new File(lib, "libverify.so"), new File(lib, "libjava.so"), new File(lib, "libnet.so"), new File(lib, "libnio.so"))) {
            if (!JREUtils.dlopen(f.toString())) throw new IOException("Cannot load " + f.getName());
        }
        List<String> vm = new ArrayList<>(Arrays.asList("java", "-Xms64m", "-Xmx384m",
            "-Djava.home=" + jre, "-Djava.io.tmpdir=" + work, "-XX:-CreateCoredumpOnCrash",
            "-XX:ErrorFile=" + new File(work, "vm-error.log")));
        if ("dump".equals(mode)) {
            vm.add("-Xshare:dump");
        } else if ("verify".equals(mode) || "shared".equals(mode) || "trace".equals(mode)) {
            vm.add("-Xshare:on");
            vm.add("-XX:+VerifySharedSpaces");
        } else if ("auto".equals(mode)) {
            vm.add("-Xshare:auto");
            vm.add("-XX:+VerifySharedSpaces");
        } else if ("plain".equals(mode)) {
            vm.add("-Xshare:off");
        } else throw new IllegalArgumentException("Unknown CDS operation");
        if (!"plain".equals(mode)) vm.add("-XX:SharedArchiveFile=" + result);
        if ("trace".equals(mode)) vm.add("-Xlog:class+load=info");
        if (!"dump".equals(mode)) vm.add("-version");
        System.exit(VMLauncher.launchJVM(vm.toArray(new String[0])));
    }
}
