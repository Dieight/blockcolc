import { DatabaseSync } from 'node:sqlite';
import { mergeLegacySandbox, projectSandboxEntries, projectSandboxEntry, worldSettingsKey } from './settlement-compat.mjs';
import { randomUUID } from 'node:crypto';
import { mkdirSync } from 'node:fs';
import { join } from 'node:path';
import { ApiError,fail,sha,canonical,hashPattern,validateKey } from './wire.mjs';
import { AuthStore } from './auth.mjs';
import { AssetStore } from './assets.mjs';
import { WorkspaceValidation } from './workspace-validation.mjs';
import { BackupStore } from './backups.mjs';
import { BlueprintQueue } from './blueprint-queue.mjs';
import { Villages } from './villages.mjs';
import { installDurationConstruction } from './duration-construction.mjs';
import { FriendsStore } from './friends.mjs';
import { Integrations } from './integrations.mjs';
import { SharedFocus } from './shared-focus.mjs';
import { SyncV2, focusEffect, focusEntry, hasOverlappingHistory } from './sync-v2.mjs';

const DAY=86400000;

export class CloudStore {
  constructor(directory,{clock=Date.now,quotaBytes=200*1024*1024}={}){
    mkdirSync(directory,{recursive:true,mode:0o700});this.directory=directory;this.clock=clock;this.quota=quotaBytes;
    this.db=new DatabaseSync(join(directory,'cloud.db'));this.db.exec('PRAGMA foreign_keys=ON; PRAGMA journal_mode=WAL; PRAGMA busy_timeout=5000;');
    this.db.exec(`CREATE TABLE IF NOT EXISTS accounts(id TEXT PRIMARY KEY,username TEXT UNIQUE NOT NULL,name TEXT NOT NULL,salt TEXT NOT NULL,password TEXT NOT NULL,code TEXT UNIQUE NOT NULL,zone TEXT NOT NULL,sharing TEXT NOT NULL,friends_enabled INTEGER NOT NULL DEFAULT 0,created INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS devices(user TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,id TEXT NOT NULL,name TEXT NOT NULL,last_seen INTEGER NOT NULL,PRIMARY KEY(user,id));
      CREATE TABLE IF NOT EXISTS sessions(token TEXT PRIMARY KEY,user TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,device TEXT NOT NULL,expires INTEGER NOT NULL);
      CREATE INDEX IF NOT EXISTS sessions_device ON sessions(user,device,expires);
      CREATE TABLE IF NOT EXISTS heads(user TEXT PRIMARY KEY REFERENCES accounts(id) ON DELETE CASCADE,epoch TEXT NOT NULL,revision INTEGER NOT NULL DEFAULT 0,owner TEXT,execution INTEGER NOT NULL DEFAULT 0,changed INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS sync_entries(user TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,key TEXT NOT NULL,canonical TEXT NOT NULL,sha TEXT NOT NULL,
        package TEXT GENERATED ALWAYS AS (CASE WHEN key IN ('$/activeFocusSession','@plan') OR key GLOB 'focusHistory/*' OR key GLOB 'progressReports/*' THEN 'focus' ELSE 'building' END) STORED,
        PRIMARY KEY(user,key));
      CREATE INDEX IF NOT EXISTS sync_entries_package ON sync_entries(user,package,key);
      CREATE TABLE IF NOT EXISTS receipts(user TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,id TEXT NOT NULL,request_sha TEXT NOT NULL,result TEXT NOT NULL,created INTEGER NOT NULL,PRIMARY KEY(user,id));
      CREATE TABLE IF NOT EXISTS assets(user TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,sha TEXT NOT NULL,bytes INTEGER NOT NULL,created INTEGER NOT NULL,PRIMARY KEY(user,sha));
      CREATE TABLE IF NOT EXISTS backup_blocks(user TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,sha TEXT NOT NULL,canonical TEXT NOT NULL,PRIMARY KEY(user,sha));
      CREATE TABLE IF NOT EXISTS backups(user TEXT PRIMARY KEY REFERENCES accounts(id) ON DELETE CASCADE,date TEXT NOT NULL,at INTEGER NOT NULL,manifest TEXT NOT NULL);
      CREATE TABLE IF NOT EXISTS friends(a TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,b TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,status TEXT NOT NULL,sender TEXT NOT NULL,PRIMARY KEY(a,b));
      CREATE TABLE IF NOT EXISTS friend_sharing(user TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,friend TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,value TEXT NOT NULL,PRIMARY KEY(user,friend));
      CREATE TABLE IF NOT EXISTS presence(user TEXT PRIMARY KEY REFERENCES accounts(id) ON DELETE CASCADE,value TEXT NOT NULL,expires INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS external_sources(id TEXT PRIMARY KEY,user TEXT UNIQUE NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,kind TEXT NOT NULL,origin TEXT NOT NULL,remote_account TEXT NOT NULL DEFAULT '',enabled INTEGER NOT NULL DEFAULT 1,projection TEXT,updated INTEGER,expires INTEGER NOT NULL DEFAULT 0,error TEXT);`);
    if(!this.db.prepare('PRAGMA table_info(external_sources)').all().some(c=>c.name==='remote_account'))this.db.exec("ALTER TABLE external_sources ADD COLUMN remote_account TEXT NOT NULL DEFAULT ''");
    installDurationConstruction(this.db);
    this.authInFlight=0;
    this.auth=new AuthStore(this);
    this.assets=new AssetStore(this);
    this.workspaceValidation=new WorkspaceValidation(this.assets);
    this.backups=new BackupStore(this);
    this.social=new FriendsStore(this);
    this.villages=new Villages(this);
    this.submissions=new BlueprintQueue(this.db,clock);
    this.integrations=new Integrations(this);
    this.sync=new SyncV2(this);
    this.sharedFocus=new SharedFocus(this);
  }
  transaction(work){this.db.exec('BEGIN IMMEDIATE');try{const result=work();this.db.exec('COMMIT');return result;}catch(error){try{this.db.exec('ROLLBACK');}catch{}throw error;}}
  close(){this.db.close();}

  account(user){return this.auth.account(user);}
  password(password,salt){return this.auth.password(password,salt);}
  register(input){return this.auth.register(input);}
  createAccount(input){return this.auth.createAccount(input);}
  login(input){return this.auth.login(input);}
  verifyCredentials(input){return this.auth.verifyCredentials(input);}
  session(user,device,name){return this.auth.session(user,device,name);}
  authenticate(token,options){return this.auth.authenticate(token,options);}
  assertSession(s){return this.auth.assertSession(s);}
  logout(s){return this.auth.logout(s);}
  devices(s){return this.auth.devices(s);}
  removeDevice(user,id){return this.auth.removeDevice(user,id);}
  revokeDevice(s,id){return this.auth.revokeDevice(s,id);}
  updateAccount(s,input){return this.auth.updateAccount(s,input);}
  changePassword(session,input){return this.auth.changePassword(session,input);}
  replacePassword(user,input,options){return this.auth.replacePassword(user,input,options);}

  entries(user){return Object.fromEntries(this.db.prepare('SELECT key,canonical FROM sync_entries WHERE user=? ORDER BY key').all(user).map(r=>[r.key,r.canonical]));}
  head(user){const h=this.db.prepare('SELECT * FROM heads WHERE user=?').get(user);fail(h,'UNAUTHORIZED',401);return h;}

  assetPath(user,key){return this.assets.assetPath(user,key);}
  putAsset(s,key,body){return this.assets.putAsset(s,key,body);}
  asset(user,key){return this.assets.asset(user,key);}
  assetStatus(s,keys){return this.assets.assetStatus(s,keys);}

  workspace(s,{sandbox=true}={}){const h=this.head(s.user);return {schema:1,epoch:h.epoch,revision:h.revision,entries:projectSandboxEntries(this.entries(s.user),sandbox),execution:{owner:h.owner,generation:h.execution},devices:this.devices(s),backup:this.backupInfo(s)};}
  claim(s,{generation,takeover=false}){this.assertSession(s);return this.transaction(()=>{this.sharedFocus.requireLegacy(s.user);const h=this.head(s.user);fail(Number.isSafeInteger(generation)&&generation===h.execution,'EXECUTION_CHANGED',409);
    fail(h.owner==null||h.owner===s.device||takeover===true,'EXECUTING_ELSEWHERE',409);
    if(h.owner!==s.device){
      this.db.prepare('UPDATE heads SET owner=?,execution=execution+1,changed=? WHERE user=?').run(s.device,this.clock(),s.user);
      this.integrations.forgetNativeReservations(s.user);
      if(!this.integrations.externalBusy(s.user))this.db.prepare('DELETE FROM presence WHERE user=?').run(s.user);
    }
    const actual=this.head(s.user);return {owner:actual.owner,generation:actual.execution};});}
  release(s,{generation}){this.assertSession(s);return this.transaction(()=>{this.sharedFocus.requireLegacy(s.user);const h=this.head(s.user);fail(h.owner===s.device&&h.execution===generation,'EXECUTION_CHANGED',409);
    this.db.prepare('UPDATE heads SET owner=NULL,execution=execution+1,changed=? WHERE user=?').run(this.clock(),s.user);
    this.integrations.forgetNativeReservations(s.user);
    if(!this.integrations.externalBusy(s.user))this.db.prepare('DELETE FROM presence WHERE user=?').run(s.user);
    return {owner:null,generation:h.execution+1};});}
  commit(s,input,{protocol2=false,sandbox=true,advertiseSandbox=false,sharedFocus=false}={}){this.assertSession(s);fail(input&&typeof input.requestId==='string'&&/^[a-zA-Z0-9_:-]{8,128}$/.test(input.requestId));
    fail(Array.isArray(input.changes)&&input.changes.length<=100000);const requestSha=sha(canonical(input));
    return this.transaction(()=>{
      this.sharedFocus.checkCommit(s.user,sharedFocus&&protocol2,input.changes);
      const response=result=>protocol2?{...result,winners:projectSandboxEntries(result.winners??{},sandbox),
        state:this.sync.pull(s,{epoch:input.knownEpoch,known:input.known??{}},{sandbox,advertiseSandbox})}:result;
      const replay=this.db.prepare('SELECT request_sha,result FROM receipts WHERE user=? AND id=?').get(s.user,input.requestId);
      if(replay){fail(replay.request_sha===requestSha,'REQUEST_ID_REUSED',409);return response(JSON.parse(replay.result));}
      this.integrations.expire(s.user,this.clock());
      const h=this.head(s.user);fail(h.epoch===input.epoch,'WORKSPACE_REPLACED',409);
      const previous=this.entries(s.user),conflicts=[],seen=new Set(),accepted=[];
      for(const change of input.changes){
        fail(change&&typeof change==='object'&&!Array.isArray(change));
        validateKey(change.key);fail(!seen.has(change.key));seen.add(change.key);
        fail(change.before===null||hashPattern.test(change.before));fail(change.canonical===null||typeof change.canonical==='string');
        if(change.canonical!==null)fail(Buffer.byteLength(change.canonical)<=4*1024*1024,'ENTITY_TOO_LARGE',413);
        const raw=previous[change.key]??null;
        const current=projectSandboxEntry(change.key,raw,sandbox);
        if(change.canonical===current&&protocol2)continue;
        const actual=current==null?null:sha(current);
        if(actual!==change.before&&change.canonical!==current)conflicts.push(change.key);
        else accepted.push(!sandbox&&change.key===worldSettingsKey
          ? {...change,canonical:mergeLegacySandbox(raw,change.canonical)} : change);
      }
      if(conflicts.length&&!protocol2)throw new ApiError(409,'SYNC_CONFLICT',{keys:conflicts});
      const isShared=!!this.sharedFocus.account(s.user);
      let protectedChange=!isShared&&(accepted.some(c=>focusEntry(c.key))||conflicts.some(focusEntry));
      let canAcquire=protocol2&&protectedChange&&h.owner==null&&!this.sync.locked(s.user);
      let changes=accepted;
      if(protocol2&&protectedChange&&(conflicts.some(focusEffect)||h.owner!==s.device&&!canAcquire||input.execution!==h.execution||
        this.integrations.externalBusy(s.user)||hasOverlappingHistory(changes,previous))){
        // A focus transition and its dependent effects form one transaction.
        for(const change of accepted)if(focusEffect(change.key))conflicts.push(change.key);
        changes=accepted.filter(change=>!focusEffect(change.key));
        protectedChange=false;
        canAcquire=false;
      }
      if(protectedChange&&changes.length){
        fail((h.owner===s.device||canAcquire)&&input.execution===h.execution,'EXECUTION_CHANGED',409);
        fail(!this.integrations.externalBusy(s.user),'EXTERNAL_FOCUS_IN_PROGRESS',409);
        this.integrations.assertNativeIntervals(s.user,changes);
      }
      const entries={...previous};
      for(const change of changes){
        if(change.canonical==null)delete entries[change.key];
        else{fail(Buffer.byteLength(change.canonical)<=4*1024*1024,'ENTITY_TOO_LARGE',413);JSON.parse(change.canonical);entries[change.key]=change.canonical;}
      }
      this.db.prepare('DELETE FROM receipts WHERE user=? AND created<?').run(s.user,this.clock()-30*DAY);
      if(protocol2&&!changes.length){
        const result={epoch:h.epoch,revision:h.revision,winners:Object.fromEntries(conflicts.map(key=>[key,previous[key]??null]))};
        this.db.prepare('INSERT INTO receipts VALUES(?,?,?,?,?)').run(s.user,input.requestId,requestSha,canonical(result),this.clock());
        return response(result);
      }
      this.workspaceValidation.validate(s.user,entries,changes.every(change=>change.key==='@preferences'));
      if(canAcquire)this.db.prepare('UPDATE heads SET owner=?,execution=execution+1 WHERE user=?').run(s.device,s.user);
      for(const change of changes){if(change.canonical==null)this.db.prepare('DELETE FROM sync_entries WHERE user=? AND key=?').run(s.user,change.key);
        else this.db.prepare('INSERT INTO sync_entries VALUES(?,?,?,?) ON CONFLICT(user,key) DO UPDATE SET canonical=excluded.canonical,sha=excluded.sha').run(s.user,change.key,change.canonical,sha(change.canonical));}
      if(protectedChange&&(JSON.parse(entries['$/activeFocusSession']??'null')||JSON.parse(entries['@plan']??'{}').plan?.hasStarted||changes.some(c=>c.key.startsWith('focusHistory/')))){
        this.integrations.forgetNativeReservations(s.user);
      }
      this.db.prepare('UPDATE heads SET revision=revision+1,changed=? WHERE user=?').run(this.clock(),s.user);
      if(protocol2&&changes.some(c=>c.key==='$/activeFocusSession'||c.key==='@plan')){
        this.db.prepare('DELETE FROM presence WHERE user=?').run(s.user);
      }
      this.sync.record(s.user,changes.map(change=>change.key));
      const result={epoch:h.epoch,revision:h.revision+1};
      if(protocol2)result.winners=Object.fromEntries(conflicts.map(key=>[key,previous[key]??null]));
      this.db.prepare('INSERT INTO receipts VALUES(?,?,?,?,?)').run(s.user,input.requestId,requestSha,canonical(result),this.clock());
      return response(result);
    });
  }
  replace(s,{revision,entries,requestId,execution},{sandbox=true,sharedFocus=false}={}){this.assertSession(s);fail(Number.isSafeInteger(revision)&&entries&&typeof entries==='object'&&!Array.isArray(entries));
    fail(typeof requestId==='string'&&/^[a-zA-Z0-9_:-]{8,128}$/.test(requestId));
    const keepExecution=execution!==undefined;
    const requestSha=sha(canonical(keepExecution?{revision,entries,requestId,execution}:{revision,entries,requestId}));
    // A deliberate whole-workspace choice gets a new epoch. No stale device
    // can silently reapply changes made against the discarded history.
    return this.transaction(()=>{
      const shared=this.sharedFocus.account(s.user);
      if(shared)fail(sharedFocus&&!keepExecution,'SHARED_FOCUS_REQUIRED',409);
      const replay=this.db.prepare('SELECT request_sha,result FROM receipts WHERE user=? AND id=?').get(s.user,requestId);
      if(replay){
        fail(replay.request_sha===requestSha,'REQUEST_ID_REUSED',409);
        const stored=JSON.parse(replay.result);
        if(stored&&stored.compactReplace===true){
          const sortedEntries=Object.fromEntries(Object.keys(entries).sort((a,b)=>a<b?-1:a>b?1:0).map(k=>[k,entries[k]]));
          return {schema:stored.schema,epoch:stored.epoch,revision:stored.revision,entries:projectSandboxEntries(sortedEntries,sandbox),execution:stored.execution,devices:stored.devices,backup:stored.backup};
        }
        return stored?.entries ? {...stored,entries:projectSandboxEntries(stored.entries,sandbox)} : stored;
      }
      this.integrations.expire(s.user,this.clock());
      fail(!this.integrations.externalBusy(s.user),'EXTERNAL_FOCUS_IN_PROGRESS',409);
      const h=this.head(s.user);fail(h.revision===revision,'SYNC_CONFLICT',409);
      if(keepExecution)fail(Number.isSafeInteger(execution)&&h.execution===execution&&h.owner===s.device,'EXECUTION_CHANGED',409);
      const old=this.entries(s.user);
      if(!sandbox) {
        const merged=mergeLegacySandbox(old[worldSettingsKey],entries[worldSettingsKey]);
        if(merged!=null)entries={...entries,[worldSettingsKey]:merged};
      }
      this.workspaceValidation.validate(s.user,entries);
      if(shared)this.sharedFocus.beforeReplace(s.user,old,entries);
      const oldKeys=Object.keys(old);
      this.db.prepare('DELETE FROM sync_entries WHERE user=?').run(s.user);
      for(const [key,value]of Object.entries(entries))this.db.prepare('INSERT INTO sync_entries VALUES(?,?,?,?)').run(s.user,key,value,sha(value));
      this.db.prepare('UPDATE heads SET epoch=?,revision=revision+1,owner=?,execution=execution+1,changed=? WHERE user=?').run(randomUUID(),keepExecution?s.device:null,this.clock(),s.user);
      this.integrations.forgetNativeReservations(s.user);
      this.sync.record(s.user,[...new Set([...oldKeys,...Object.keys(entries)])],{reset:true});
      this.db.prepare('DELETE FROM presence WHERE user=?').run(s.user);
      this.db.prepare('DELETE FROM receipts WHERE user=? AND created<?').run(s.user,this.clock()-30*DAY);
      const result=this.workspace(s,{sandbox});
      const {entries:_omitted,...meta}=result;
      this.db.prepare('INSERT INTO receipts VALUES(?,?,?,?,?)').run(s.user,requestId,requestSha,canonical({compactReplace:true,...meta}),this.clock());
      if(shared)this.sharedFocus.notify(s.user);
      return result;});
  }

  backupInfo(s){return this.backups.backupInfo(s);}
  capture(user,date){return this.backups.capture(user,date);}
  daily(){this.submissions.expire();return this.backups.daily();}
  restore(s,input,options){return this.backups.restore(s,input,options);}
  collect(){return this.backups.collect();}

  pair(a,b){return this.social.pair(a,b);}
  invite(s,code){return this.social.invite(s,code);}
  relation(s,id,action){return this.social.relation(s,id,action);}
  friendPolicy(s,id,value){return this.social.friendPolicy(s,id,value);}
  presence(s,value,execution){return this.social.presence(s,value,execution);}
  liveStatus(user){return this.social.liveStatus(user);}
  dayTotals(user,zone){return this.social.dayTotals(user,zone);}
  calculateDayTotals(user,zone){return this.social.calculateDayTotals(user,zone);}
  visibleFriendPolicy(account,viewer){return this.social.visibleFriendPolicy(account,viewer);}
  friendDayRows(account){return this.social.friendDayRows(account);}
  externalAvailable(source){return this.social.externalAvailable(source);}
  friendHistory(s,id){return this.social.friendHistory(s,id);}
  friends(s,options){return this.social.friends(s,options);}
}
