package com.blockcolc.iris.android;

import android.os.ParcelFileDescriptor;
import android.system.Os;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** The embedded Java VM and native GL libraries write to POSIX stdout/stderr.
 * Keep two bounded, app-private files so an initialization failure is diagnosable. */
final class RuntimeConsole {
    private static final long LIMIT = 256 * 1024;
    static void attach(File game) throws Exception {
        File dir = new File(game,"logs");
        Files.createDirectories(dir.toPath());
        File current=new File(dir,"renderer-console.log"), previous=new File(dir,"renderer-console.previous.log");
        if(current.isFile()) Files.move(current.toPath(),previous.toPath(),StandardCopyOption.REPLACE_EXISTING);
        ParcelFileDescriptor[] pipe=ParcelFileDescriptor.createPipe();
        try {
            Os.dup2(pipe[1].getFileDescriptor(),1);
            Os.dup2(pipe[1].getFileDescriptor(),2);
        } finally { pipe[1].close(); }
        Thread reader=new Thread(()->{
            try(InputStream input=new ParcelFileDescriptor.AutoCloseInputStream(pipe[0])) {
                byte[] bytes=new byte[8192];
                boolean eof=false;
                while(!eof) {
                    long count=0;
                    try(FileOutputStream log=new FileOutputStream(current)) {
                        while(count<LIMIT) {
                            int n=input.read(bytes);
                            if(n<0) { eof=true; break; }
                            log.write(bytes,0,n); count+=n;
                        }
                    }
                    if(!eof) Files.move(current.toPath(),previous.toPath(),StandardCopyOption.REPLACE_EXISTING);
                }
            } catch(IOException e) { android.util.Log.w("BlockcolcIris","Renderer log unavailable",e); }
        },"Iris-runtime-log");
        reader.setDaemon(true);
        reader.start();
    }
}
