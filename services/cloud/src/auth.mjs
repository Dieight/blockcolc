import { randomBytes,randomUUID,scrypt,timingSafeEqual } from 'node:crypto';
import { promisify } from 'node:util';
import { fail,sha,canonical,sharing,defaultSharing,accountDate } from './wire.mjs';

const derive=promisify(scrypt);
const DAY=86400000;
const random=()=>randomBytes(32).toString('base64url');
const cleanDevice=(id,name)=>{fail(typeof id==='string'&&/^[a-zA-Z0-9_-]{16,80}$/.test(id),'INVALID_DEVICE');fail(typeof name==='string'&&name.length>0&&name.length<=64);};

export class AuthStore {
  constructor(store){this.store=store;this.db=store.db;}
  account(user){const a=this.db.prepare('SELECT id,username,name,code,zone,sharing,friends_enabled FROM accounts WHERE id=?').get(user);fail(a,'UNAUTHORIZED',401);
    return {id:a.id,username:a.username,name:a.name,friendCode:a.code,timeZone:a.zone,sharing:JSON.parse(a.sharing),friendsEnabled:!!a.friends_enabled};}
  async password(password,salt){fail(typeof password==='string'&&password.length>=10&&password.length<=256,'PASSWORD_LENGTH');
    fail(this.store.authInFlight<3,'AUTH_BUSY',429);this.store.authInFlight++;
    try{return Buffer.from(await derive(password,salt,32,{N:16384,r:8,p:1,maxmem:32*1024*1024})).toString('hex');}finally{this.store.authInFlight--;}}
  async register({username,password,name,deviceId,deviceName,timeZone='UTC'}){
    cleanDevice(deviceId,deviceName);
    const {id}=await this.createAccount({username,password,name,timeZone});
    return this.session(id,deviceId,deviceName);
  }
  async createAccount({username,password,name,timeZone='UTC'}){
    fail(typeof username==='string'&&/^[a-zA-Z0-9_]{3,32}$/.test(username),'USERNAME_FORMAT');username=username.toLowerCase();
    fail(typeof name==='string'&&name.trim().length>0&&name.length<=64);accountDate(this.store.clock(),timeZone);
    const salt=random(),digest=await this.password(password,salt),id=randomUUID(),now=this.store.clock();
    this.store.transaction(()=>{fail(!this.db.prepare('SELECT id FROM accounts WHERE username=?').get(username),'USERNAME_TAKEN',409);
      this.db.prepare('INSERT INTO accounts VALUES(?,?,?,?,?,?,?,?,?,?)').run(id,username,name.trim(),salt,digest,randomBytes(9).toString('hex').toUpperCase(),timeZone,canonical(defaultSharing()),0,now);
      this.db.prepare('INSERT INTO heads(user,epoch,changed) VALUES(?,?,?)').run(id,randomUUID(),now);});
    return {id,salt};
  }
  async login({username,password,deviceId,deviceName}){
    cleanDevice(deviceId,deviceName);
    const {id}=await this.verifyCredentials({username,password});
    return this.session(id,deviceId,deviceName);
  }
  async verifyCredentials({username,password}){
    fail(typeof username==='string'&&username.length<=32,'LOGIN_FAILED',401);
    const a=this.db.prepare('SELECT id,salt,password FROM accounts WHERE username=?').get(username.toLowerCase());
    const digest=await this.password(password,a?.salt??'blockcolc-nonexistent-user');
    fail(a&&!this.db.prepare('SELECT 1 FROM external_sources WHERE user=?').get(a.id)&&timingSafeEqual(Buffer.from(a.password,'hex'),Buffer.from(digest,'hex')),'LOGIN_FAILED',401);
    fail(this.db.prepare('SELECT password FROM accounts WHERE id=?').get(a.id)?.password===a.password,'LOGIN_FAILED',401);
    return {id:a.id,salt:a.salt};
  }
  session(user,device,name){const token=random(),now=this.store.clock();this.store.transaction(()=>{
    const active=this.devices({user,device});
    fail(active.some(d=>d.current)||active.length<16,'DEVICE_LIMIT',409);
    this.db.prepare('INSERT INTO devices VALUES(?,?,?,?) ON CONFLICT(user,id) DO UPDATE SET name=excluded.name,last_seen=excluded.last_seen').run(user,device,name,now);
    this.db.prepare('DELETE FROM sessions WHERE user=? AND device=?').run(user,device);
    this.db.prepare('INSERT INTO sessions VALUES(?,?,?,?)').run(sha(token),user,device,now+90*DAY);
  });return {token,account:this.account(user)};}
  authenticate(token,{touch=true}={}){fail(typeof token==='string'&&token.length<=128,'UNAUTHORIZED',401);const now=this.store.clock();
    const s=this.db.prepare('SELECT * FROM sessions WHERE token=? AND expires>?').get(sha(token),now);
    fail(s,'UNAUTHORIZED',401);
    if(touch)this.db.prepare('UPDATE devices SET last_seen=? WHERE user=? AND id=? AND last_seen<?').run(now,s.user,s.device,now-300000);
    return s;}
  assertSession(s){const row=this.db.prepare('SELECT * FROM sessions WHERE token=?').get(s.token);fail(row&&row.user===s.user&&row.device===s.device&&row.expires>this.store.clock(),'UNAUTHORIZED',401);}
  logout(s){this.store.transaction(()=>{this.assertSession(s);this.removeDevice(s.user,s.device);});}
  devices(s){return this.db.prepare(`SELECT d.id,d.name,d.last_seen FROM devices d WHERE d.user=? AND EXISTS
    (SELECT 1 FROM sessions s WHERE s.user=d.user AND s.device=d.id AND s.expires>?) ORDER BY d.last_seen DESC`).all(s.user,this.store.clock()).map(d=>({...d,current:d.id===s.device}));}
  removeDevice(user,id){
    this.db.prepare('DELETE FROM sessions WHERE user=? AND device=?').run(user,id);
    this.db.prepare('DELETE FROM devices WHERE user=? AND id=?').run(user,id);
    if(this.db.prepare('UPDATE heads SET owner=NULL,execution=execution+1 WHERE user=? AND owner=?').run(user,id).changes){
      this.store.integrations.forgetNativeReservations(user);
      if(!this.store.integrations.externalBusy(user))this.db.prepare('DELETE FROM presence WHERE user=?').run(user);
    }
    this.store.sharedFocus?.clearOrigin(user,id);
  }
  revokeDevice(s,id){fail(typeof id==='string');this.store.transaction(()=>{this.assertSession(s);this.removeDevice(s.user,id);});}
  updateAccount(s,input){this.assertSession(s);const current=this.account(s.user),policy=input.sharing==null?current.sharing:sharing(input.sharing);
    const name=input.name??current.name,zone=input.timeZone??current.timeZone,enabled=input.friendsEnabled??current.friendsEnabled;
    fail(typeof enabled==='boolean'&&typeof name==='string'&&name.trim().length>0&&name.length<=64);accountDate(this.store.clock(),zone);
    this.store.transaction(()=>{
      this.db.prepare('UPDATE accounts SET name=?,zone=?,sharing=?,friends_enabled=? WHERE id=?').run(name.trim(),zone,canonical(policy),enabled?1:0,s.user);
      if(!enabled && current.friendsEnabled)this.store.villages.revoke(s.user);
      if(zone!==current.timeZone)this.store.sync.refreshDayTotals(s.user,zone);
    });
    // Filter friends' access on read so permission changes apply immediately.
    return this.account(s.user);}
  async changePassword(session,input){
    await this.replacePassword(session.user,input,{
      authorize:()=>this.assertSession(session),
      keepAppToken:session.token,
    });
  }
  async replacePassword(user,{currentPassword,password},{authorize,keepAppToken=null,renewViewer=()=>{}}){
    authorize();
    const previous=this.db.prepare('SELECT salt,password FROM accounts WHERE id=?').get(user);
    fail(previous,'UNAUTHORIZED',401);
    fail(typeof currentPassword==='string'&&currentPassword.length>=10&&currentPassword.length<=256,'CURRENT_PASSWORD_INVALID');
    const actual=await this.password(currentPassword,previous.salt);
    fail(timingSafeEqual(Buffer.from(actual,'hex'),Buffer.from(previous.password,'hex')),'CURRENT_PASSWORD_INVALID');
    fail(currentPassword!==password,'PASSWORD_UNCHANGED');
    const salt=random(),digest=await this.password(password,salt);
    this.store.transaction(()=>{
      authorize();
      const updated=this.db.prepare('UPDATE accounts SET salt=?,password=? WHERE id=? AND salt=? AND password=?')
        .run(salt,digest,user,previous.salt,previous.password);
      fail(updated.changes===1,'CURRENT_PASSWORD_INVALID',409);
      this.db.prepare('DELETE FROM sessions WHERE user=? AND token IS NOT ?').run(user,keepAppToken);
      this.db.prepare('DELETE FROM devices WHERE user=? AND NOT EXISTS (SELECT 1 FROM sessions s WHERE s.user=devices.user AND s.device=devices.id AND s.expires>?)').run(user,this.store.clock());
      if(keepAppToken!=null){
        const owner=this.db.prepare('SELECT owner FROM heads WHERE user=?').get(user)?.owner;
        if(owner!=null&&!this.db.prepare('SELECT 1 FROM devices WHERE user=? AND id=?').get(user,owner)){
          this.db.prepare('UPDATE heads SET owner=NULL,execution=execution+1 WHERE user=? AND owner=?').run(user,owner);
          this.store.integrations.forgetNativeReservations(user);
          if(!this.store.integrations.externalBusy(user))this.db.prepare('DELETE FROM presence WHERE user=?').run(user);
        }
      }else{
        this.store.integrations.forgetNativeReservations(user);
      }
      this.store.sharedFocus?.pruneMissingOrigin(user);
      renewViewer(salt);
    });
  }
}
