import { existsSync,unlinkSync,readdirSync } from 'node:fs';
import { join } from 'node:path';
import { projectSandboxEntries } from './settlement-compat.mjs';
import { fail,sha,canonical,hashPattern,assembleDomain,assetKeys,validateExtra,accountDate } from './wire.mjs';

const DAY=86400000;

export class BackupStore {
  constructor(store){this.store=store;this.db=store.db;}
  backupInfo(s){const row=this.db.prepare('SELECT date,at FROM backups WHERE user=?').get(s.user);return row?{date:row.date,createdAt:new Date(row.at).toISOString()}:null;}
  capture(user,date=undefined){
    const entries=this.store.entries(user);if(!Object.keys(entries).length)return null;
    const account=this.store.account(user),day=date??accountDate(this.store.clock(),account.timeZone);
    fail(/^\d{4}-\d{2}-\d{2}$/.test(day));const old=this.db.prepare('SELECT date FROM backups WHERE user=?').get(user);if(old&&old.date>day)return this.backupInfo({user});
    // Validate all referenced bytes before replacing the sole recovery root.
    assembleDomain(entries,key=>this.store.asset(user,key));
    if(entries['@preferences']!=null)validateExtra('@preferences',entries['@preferences']);
    return this.store.transaction(()=>this.writeBackup(user,day,entries));
  }
  // Called when already inside an open BEGIN IMMEDIATE transaction (e.g. conflict rollback point).
  captureInTransaction(user,date=undefined,{force=false}={}){
    const entries=this.store.entries(user);if(!Object.keys(entries).length)return null;
    const account=this.store.account(user),day=date??accountDate(this.store.clock(),account.timeZone);
    fail(/^\d{4}-\d{2}-\d{2}$/.test(day));
    const old=this.db.prepare('SELECT date FROM backups WHERE user=?').get(user);
    if(!force&&old&&old.date>day)return this.backupInfo({user});
    assembleDomain(entries,key=>this.store.asset(user,key));
    if(entries['@preferences']!=null)validateExtra('@preferences',entries['@preferences']);
    return this.writeBackup(user,day,entries);
  }
  writeBackup(user,day,entries){
    const manifest={schema:1,entries:{},assets:[...assetKeys(entries)]};
    for(const [key,wire] of Object.entries(entries)){if(key==='@plan')continue;const digest=sha(wire);manifest.entries[key]=digest;
      this.db.prepare('INSERT OR IGNORE INTO backup_blocks VALUES(?,?,?)').run(user,digest,wire);}
    this.db.prepare('INSERT INTO backups VALUES(?,?,?,?) ON CONFLICT(user) DO UPDATE SET date=excluded.date,at=excluded.at,manifest=excluded.manifest').run(user,day,this.store.clock(),canonical(manifest));
    const referenced=new Set(Object.values(manifest.entries));for(const row of this.db.prepare('SELECT sha FROM backup_blocks WHERE user=?').all(user))if(!referenced.has(row.sha))this.db.prepare('DELETE FROM backup_blocks WHERE user=? AND sha=?').run(user,row.sha);
    return this.backupInfo({user});
  }
  daily(){for(const row of this.db.prepare('SELECT id,zone FROM accounts').all()){
    try{
      const today=accountDate(this.store.clock(),row.zone),date=new Date(Date.parse(today+'T00:00:00Z')-DAY).toISOString().slice(0,10),last=this.db.prepare('SELECT date FROM backups WHERE user=?').get(row.id);
      if(!last||last.date<date)this.capture(row.id,date);
    }catch(error){console.error(`[cloud] daily backup failed for account ${row.id}:`,error?.code??error?.message??error);}
  }this.collect();}
  restore(s,{revision,requestId},{settlements=true,sandbox=true,sharedFocus=false}={}){const backup=this.db.prepare('SELECT manifest FROM backups WHERE user=?').get(s.user);fail(backup,'NO_BACKUP',404);
    const manifest=JSON.parse(backup.manifest),entries={};for(const [key,digest]of Object.entries(manifest.entries)){
      const wire=this.db.prepare('SELECT canonical FROM backup_blocks WHERE user=? AND sha=?').get(s.user,digest)?.canonical;fail(wire&&sha(wire)===digest,'BACKUP_CORRUPT',503);entries[key]=wire;}
    if(!settlements){
      for(const [key,wire] of Object.entries(entries)) {
        if(key==='$/worldSettings' && JSON.parse(wire).villagePlan ||
           key.startsWith('focusHistory/') && JSON.parse(wire).value.nextStep) {
          fail(false,'CLIENT_UPDATE_REQUIRED',409);
        }
      }
    }
    // A restored active session remains a fact, but no local automatic grant
    // or execution permission is resurrected by this snapshot.
    return this.store.replace(s,{revision,entries:projectSandboxEntries(entries,sandbox),requestId},{sandbox,sharedFocus});}
  collect(){const now=this.store.clock();for(const account of this.db.prepare('SELECT id FROM accounts').all()){
    try{
      const used=assetKeys(this.store.entries(account.id)),root=this.db.prepare('SELECT manifest FROM backups WHERE user=?').get(account.id);
      if(root)for(const key of JSON.parse(root.manifest).assets)used.add(key);
      const tracked=new Set();
      for(const asset of this.db.prepare('SELECT sha,created FROM assets WHERE user=?').all(account.id)){
        if(!used.has(asset.sha)&&asset.created<now-DAY){
          const file=this.store.assetPath(account.id,asset.sha);if(existsSync(file))unlinkSync(file);this.db.prepare('DELETE FROM assets WHERE user=? AND sha=?').run(account.id,asset.sha);
        }else tracked.add(asset.sha);
      }
      const dir=join(this.store.directory,'assets',account.id);
      if(existsSync(dir)){
        for(const entry of readdirSync(dir)){
          if((hashPattern.test(entry)&&!tracked.has(entry))||entry.endsWith('.part')){
            const file=join(dir,entry);if(existsSync(file))unlinkSync(file);
          }
        }
      }
      const row=this.db.prepare('SELECT value,expires FROM presence WHERE user=?').get(account.id);
      if(row&&row.expires<=now){
        const observed=JSON.parse(row.value),saved=this.store.sync.live(account.id);
        const keepsLegacyIdle=observed.currentName==null&&!observed.externalState&&['focus','extension'].includes(saved?.phase)&&
          Date.parse(observed.updatedAt)>Date.parse(saved.value.startedAt);
        if((observed.currentName==null||observed.externalState)&&!keepsLegacyIdle){
          this.db.prepare('DELETE FROM presence WHERE user=?').run(account.id);
        }
      }
    }catch(error){console.error(`[cloud] collect failed for account ${account.id}:`,error?.code??error?.message??error);}
  }this.db.prepare('DELETE FROM sessions WHERE expires<?').run(now);
    this.db.prepare('DELETE FROM receipts WHERE created<?').run(now-30*DAY);}
}
