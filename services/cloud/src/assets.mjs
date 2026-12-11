import { randomUUID } from 'node:crypto';
import { mkdirSync,writeFileSync,readFileSync,existsSync,renameSync,unlinkSync,openSync,closeSync,fstatSync } from 'node:fs';
import { join } from 'node:path';
import { ApiError,fail,sha,hashPattern } from './wire.mjs';

// Only reuse validation of a regular file with a stable filesystem identity.
// Bind the stamp and bytes to the same open description, not two path lookups.
function fileStamp(fd){
  const s=fstatSync(fd,{bigint:true});
  return s.isFile()&&s.ino!==0n?[s.dev,s.ino,s.size,s.ctimeNs,s.mtimeNs,s.birthtimeNs,s.mode].join(':'):null;
}

export class AssetStore {
  constructor(store){this.store=store;this.db=store.db;}
  assetPath(user,key){fail(hashPattern.test(key));return join(this.store.directory,'assets',user,key);}
  putAsset(s,key,body){this.store.assertSession(s);fail(hashPattern.test(key)&&Buffer.isBuffer(body));fail(body.length<=100*1024*1024,'ASSET_TOO_LARGE',413);fail(sha(body)===key,'ASSET_DIGEST');
    try{new TextDecoder('utf-8',{fatal:true}).decode(body);}catch{throw new ApiError(400,'ASSET_ENCODING');}
    const previous=this.db.prepare('SELECT bytes FROM assets WHERE user=? AND sha=?').get(s.user,key);
    const path=this.assetPath(s.user,key);
    if(previous&&existsSync(path)&&sha(readFileSync(path))===key){
      this.db.prepare('UPDATE assets SET bytes=?,created=? WHERE user=? AND sha=?').run(body.length,this.store.clock(),s.user,key);
      return {present:true};
    }
    const used=this.db.prepare('SELECT coalesce(sum(bytes),0) n FROM assets WHERE user=?').get(s.user).n;fail(used+body.length-(previous?.bytes??0)<=this.store.quota,'STORAGE_QUOTA',413);
    mkdirSync(join(this.store.directory,'assets',s.user),{recursive:true,mode:0o700});
    const staging=path+'.'+randomUUID()+'.part';
    let moved=false;
    try{
      writeFileSync(staging,body,{mode:0o600,flag:'wx'});
      renameSync(staging,path);
      moved=true;
      this.db.prepare('INSERT INTO assets VALUES(?,?,?,?) ON CONFLICT(user,sha) DO UPDATE SET bytes=excluded.bytes,created=excluded.created').run(s.user,key,body.length,this.store.clock());
    }catch(error){
      if(moved&&!previous&&existsSync(path)){try{unlinkSync(path);}catch{}}
      throw error;
    }finally{if(existsSync(staging))unlinkSync(staging);}
    return {present:true};
  }
  #withFile(user,key,work){
    fail(this.db.prepare('SELECT 1 FROM assets WHERE user=? AND sha=?').get(user,key),'MISSING_ASSET',409);
    let fd;try{fd=openSync(this.assetPath(user,key),'r');return work(fd);}
    catch(err){if(err instanceof ApiError)throw err;throw new ApiError(503,'ASSET_UNAVAILABLE');}
    finally{if(fd!==undefined)closeSync(fd);}
  }
  unchanged(user,key,stamp){return this.#withFile(user,key,fd=>fileStamp(fd)===stamp);}
  asset(user,key,onVerified){
    return this.#withFile(user,key,fd=>{
      const before=onVerified&&fileStamp(fd);
      const bytes=readFileSync(fd);fail(sha(bytes)===key,'ASSET_CORRUPT',503);
      if(onVerified)onVerified(before!==null&&before===fileStamp(fd)?before:null);
      return bytes.toString('utf8');
    });
  }
  assetStatus(s,keys){fail(Array.isArray(keys)&&keys.length<=1024&&keys.every(k=>hashPattern.test(k)));return {missing:keys.filter(key=>{
    if(!this.db.prepare('SELECT 1 FROM assets WHERE user=? AND sha=?').get(s.user,key))return true;
    try{return sha(readFileSync(this.assetPath(s.user,key)))!==key;}catch{return true;}
  })};}
}
