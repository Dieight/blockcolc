package com.blockcolc.iris.test;

import android.content.Context;
import android.os.Process;
import android.os.SystemClock;
import android.system.Os;
import java.io.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;

/** Exercises the installed feature's actual CDS supervisor in the preview UID.
 * The private, per-test image contains the signed JDK only. No scene or frame is created. */
final class ClassCacheProbe {
    private static final String PACKAGE = "com.blockcolc.iris.android.";

    private static Method method(Class<?> type,String name,Class<?>... args) throws Exception {
        Method m=type.getDeclaredMethod(name,args);
        m.setAccessible(true);
        return m;
    }

    private static String sha(File file) throws Exception {
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        try(InputStream input=new FileInputStream(file)) {
            byte[] b=new byte[65536]; int n;
            while((n=input.read(b))!=-1) digest.update(b,0,n);
        }
        StringBuilder hex=new StringBuilder(64);
        for(byte b:digest.digest()) hex.append(String.format(Locale.ROOT,"%02x",b&255));
        return hex.toString();
    }

    private static String readTail(File file) throws IOException {
        if(!file.isFile()) return "";
        try(RandomAccessFile in=new RandomAccessFile(file,"r")) {
            int count=(int)Math.min(3072,in.length());
            in.seek(in.length()-count);
            byte[] data=new byte[count]; in.readFully(data);
            return new String(data,StandardCharsets.UTF_8);
        } catch(FileNotFoundException moved) { return ""; }
    }

    private static String train(Class<?> type,Object cache,File dir,String corrupt) throws Exception {
        File archive=new File(dir,"classes.jsa"), stamp=new File(dir,"verified");
        method(type,"trainAfterFrame").invoke(cache);
        long deadline=SystemClock.elapsedRealtime()+180000;
        String diag="";
        while(SystemClock.elapsedRealtime()<deadline) {
            File[] builds=dir.listFiles((d,name)->name.startsWith("build-"));
            if(builds!=null) for(File build:builds) {
                String tail=(readTail(new File(build,"dump.log"))+" "+readTail(new File(build,"verify.log"))).trim();
                if(!tail.isEmpty()) diag=tail;
            }
            if(new File(dir,"last-failure").isFile()) {
                if(diag.isEmpty()) {
                    // A very early linker failure can disappear with the staging dir
                    // between polls. Repeat the same bounded helper in the QA dir
                    // so its stdout/stderr remains available for this report.
                    File debug=Files.createTempDirectory(dir.toPath(),"diagnosis-").toFile();
                    Method run=method(type,"run",File.class,File.class,String.class,int.class);
                    File copy=new File(debug,"classes.jsa");
                    try {
                        run.invoke(cache,debug,copy,"dump",120);
                        run.invoke(cache,debug,copy,"verify",45);
                    } catch(InvocationTargetException e) { diag=e.getCause().toString(); }
                    diag += " " + readTail(new File(debug,"dump.log")) + " " + readTail(new File(debug,"verify.log"));
                }
                throw new IOException("Production CDS training failed. Last child output: "+diag);
            }
            if(stamp.isFile() && archive.isFile() && builds!=null && builds.length==0) {
                String metadata=new String(Files.readAllBytes(stamp.toPath()),StandardCharsets.UTF_8);
                String digest=sha(archive);
                if(!digest.equals(corrupt) && metadata.endsWith("\n"+digest)) return digest;
            }
            SystemClock.sleep(75);
        }
        throw new IOException("Timed out waiting for verified production CDS archive. "+diag);
    }

    static String check(Context app) throws Exception {
        if(Process.myUid()!=app.getApplicationInfo().uid) throw new IOException("Unexpected preview UID");
        ClassLoader loader=app.createContextForSplit("blockcolc_iris").getClassLoader();
        Class<?> imageType=Class.forName(PACKAGE+"RuntimeImage",true,loader);
        Class<?> progress=Class.forName(PACKAGE+"RuntimeImage$Progress",true,loader);
        Class<?> graphics=Class.forName(PACKAGE+"RuntimeImage$GraphicsCheck",true,loader);
        Class<?> cacheType=Class.forName(PACKAGE+"JvmClassCache",true,loader);
        Constructor<?> ctor=cacheType.getDeclaredConstructor(Context.class,File.class);
        ctor.setAccessible(true);
        File fixture=Files.createTempDirectory(app.getNoBackupFilesDir().toPath(),"cds-probe-").toFile();
        File marker=new File(fixture,".qa-owned");
        Files.createFile(marker.toPath());
        try {
            File image=(File)method(imageType,"prepare",Context.class,File.class,progress,graphics).invoke(null,app,
                fixture,Proxy.newProxyInstance(loader,new Class<?>[]{progress},(p,m,a)->null),null);
            if(!image.getCanonicalPath().startsWith(fixture.getCanonicalPath()+File.separator)
                    || !new File(image,"complete").isFile()) throw new IOException("Not a complete QA-owned runtime image");
            File dir=new File(image,"jdk-cds-v1"), archive=new File(dir,"classes.jsa");
            Object first=ctor.newInstance(app,image);
            Method options=method(cacheType,"addOptions",List.class);
            List<String> flags=new ArrayList<>();
            options.invoke(first,flags);
            if(!flags.isEmpty()) throw new IOException("Fresh image already selected CDS");
            String initial=train(cacheType,first,dir,"");
            long bytes=archive.length(), mtime=archive.lastModified();
            options.invoke(first,flags);
            if(!flags.contains("-Xshare:auto") || !flags.contains("-XX:SharedArchiveFile="+archive))
                throw new IOException("Verified archive not selected for JVM");
            Os.chmod(archive.toString(),0600);
            try(RandomAccessFile damage=new RandomAccessFile(archive,"rw")) {
                int value=damage.readUnsignedByte();
                damage.seek(0); damage.write(value^0xff);
            }
            if(!archive.setLastModified(mtime)) throw new IOException("Could not restore QA archive timestamp");
            Os.chmod(archive.toString(),0400);
            String corrupted=sha(archive);
            if(initial.equals(corrupted) || archive.length()!=bytes) throw new IOException("Damage fixture failed");
            Object next=ctor.newInstance(app,image);
            String repaired=train(cacheType,next,dir,corrupted);
            method(cacheType,"clear",File.class).invoke(null,image);
            flags.clear(); options.invoke(next,flags);
            if(dir.exists() || !flags.isEmpty()) throw new IOException("Disabling did not remove QA cache");
            return "Production CDS verified in preview UID "+Process.myUid()+"; bytes="+bytes
                +"; initialSha256="+initial+"; repairedSha256="+repaired+"; cleared=true";
        } finally {
            if(marker.isFile()) method(imageType,"remove",File.class).invoke(null,fixture);
        }
    }
}
