package com.blockcolc.iris.test;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import org.json.JSONObject;

/** Compare an isolated preview's real business database before and after changes
 * made in Settings. The test never writes to the database. */
public final class WorkspaceProbe extends Instrumentation {
    private String phase, run;
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        phase=args.getString("phase","verify");
        run=args.getString("run","");
        start();
    }

    private JSONObject snapshot(Context app) throws Exception {
        File store=app.getDatabasePath("p2-state.db");
        if(!store.isFile()) throw new IOException("Restore the test backup through the preview UI first");
        JSONObject out=new JSONObject();
        try(SQLiteDatabase db=SQLiteDatabase.openDatabase(store.getPath(),null,SQLiteDatabase.OPEN_READONLY)) {
            // One read transaction for all rows. No timer or command is active in the fixture.
            db.execSQL("BEGIN DEFERRED");
            try {
                for(String table:new String[]{"domain_values","domain_records","blueprint_assets","backup_roots","backup_blocks","backup_links"}) {
                    MessageDigest digest=MessageDigest.getInstance("SHA-256");
                    int rows=0;
                    String order=table.equals("domain_records")?"section, record_key":
                        table.equals("backup_links")?"root_id, sha":"1";
                    try(Cursor c=db.rawQuery("SELECT * FROM "+table+" ORDER BY "+order,null)) {
                        while(c.moveToNext()) {
                            rows++;
                            for(int i=0;i<c.getColumnCount();i++) {
                                byte[] value=c.isNull(i)?null:c.getString(i).getBytes(StandardCharsets.UTF_8);
                                digest.update(java.nio.ByteBuffer.allocate(4).putInt(value==null?-1:value.length).array());
                                if(value!=null) digest.update(value);
                            }
                        }
                    }
                    out.put(table,new JSONObject().put("rows",rows).put("sha256",hex(digest.digest())));
                }
                try(Cursor c=db.rawQuery("SELECT section, count(*) FROM domain_records WHERE section IN ('projects','focusHistory') GROUP BY section",null)) {
                    while(c.moveToNext()) out.put(c.getString(0),c.getInt(1));
                }
            } finally { db.execSQL("ROLLBACK"); }
        }
        if(out.optInt("projects")<1 || out.optInt("focusHistory")<1 || out.getJSONObject("blueprint_assets").getInt("rows")<1
                || out.getJSONObject("backup_roots").getInt("rows")<1)
            throw new IOException("Test needs projects, focus history, an imported blueprint and backups");
        return out;
    }

    private static String hex(byte[] bytes) {
        StringBuilder s=new StringBuilder();
        for(byte b:bytes)s.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
        return s.toString();
    }
    private static long totalBytes(File file) throws IOException {
        if (!file.exists()) return 0;
        if (!file.isDirectory()) return file.length();
        File[] entries=file.listFiles();
        if(entries==null) throw new IOException("Unreadable optional installation");
        long total=0;
        for(File entry:entries) total+=totalBytes(entry);
        return total;
    }
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            Context app=getTargetContext();
            if(!app.getPackageName().equals("com.blockcolc.preview")||!Build.MODEL.contains("sdk_gphone"))
                throw new IOException("Requires the isolated preview AVD");
            if(!run.matches("[A-Za-z0-9_-]{0,32}")) throw new IOException("Invalid test run ID");
            File file=new File(app.getNoBackupFilesDir(),".iris-qa-workspace"+(run.isEmpty()?"":"-"+run)+".json");
            if(phase.equals("baseline")) {
                if(file.exists()) throw new IOException("A baseline already exists");
                JSONObject data=snapshot(app);
                Files.write(file.toPath(),data.toString().getBytes(StandardCharsets.UTF_8));
                result.putString("baseline",data.toString());
            } else {
                if(!file.isFile()) throw new IOException("No test baseline");
                if(phase.equals("fallback")) {
                    startActivitySync(app.getPackageManager().getLaunchIntentForPackage(app.getPackageName()));
                    var prefs=app.getSharedPreferences("iris-renderer",Context.MODE_PRIVATE);
                    long end=SystemClock.elapsedRealtime()+75000;
                    while(SystemClock.elapsedRealtime()<end && (prefs.getBoolean("enabled",false)
                            || !prefs.getString("error","").contains("Iris GL 4.3"))) SystemClock.sleep(100);
                    String reason=prefs.getString("error","");
                    if(prefs.getBoolean("enabled",false)||!reason.contains("Iris GL 4.3")) throw new IOException("No automatic GPU fallback");
                    result.putString("reason",reason);
                } else if (phase.equals("inventory") || phase.equals("purged")) {
                    File root=new File(app.getNoBackupFilesDir(),"iris");
                    File stage=new File(app.getCacheDir(),"iris-install");
                    long optional=totalBytes(root), staging=totalBytes(stage);
                    long split=0;
                    var info=app.getPackageManager().getApplicationInfo(app.getPackageName(),0);
                    if(info.splitNames!=null) for(int i=0;i<info.splitNames.length;i++)
                        if(info.splitNames[i].equals("blockcolc_iris")) split=new File(info.splitSourceDirs[i]).length();
                    result.putString("storage","runtime="+optional+";staging="+staging+";split="+split);
                    if(phase.equals("purged") && (root.exists()||stage.exists()||split!=0))
                        throw new IOException("Optional files remain after uninstall");
                } else if(!phase.equals("verify")) throw new IOException("Unknown phase");
                JSONObject expected=new JSONObject(new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8));
                JSONObject actual=snapshot(app);
                java.util.ArrayList<String> changes=new java.util.ArrayList<>();
                for(java.util.Iterator<String> keys=expected.keys();keys.hasNext();) {
                    String key=keys.next();
                    if(!expected.get(key).toString().equals(actual.get(key).toString())) changes.add(key);
                }
                if(!changes.isEmpty()) {
                    result.putString("baseline",expected.toString());
                    result.putString("observed",actual.toString());
                    throw new IOException("Workspace changed in "+changes);
                }
            }
            result.putString("stream","Workspace "+phase+" passed\n");
        } catch(Exception e) {result.putString("error",e.toString());result.putString("stream",e+"\n");}
        finally {finish(result.containsKey("error")?Activity.RESULT_CANCELED:Activity.RESULT_OK,result);}
    }
}
