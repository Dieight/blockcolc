import { createPrivateKey, sign } from 'node:crypto';
import { constants, closeSync, fstatSync, openSync, readSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';
import { isAbsolute, join } from 'node:path';
import { ApiError } from './wire.mjs';

const DAY=86_400_000, TTL=300, CLOCK_SKEW=30;
const hostPattern=/^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+qweatherapi\.com$/;
const validId=value=>typeof value==='string'&&value===value.trim()&&/^[A-Za-z0-9]{1,64}$/.test(value);
const b64=value=>Buffer.from(JSON.stringify(value)).toString('base64url');
const configError=()=>new Error('Invalid weather signer configuration');

function readPrivateKey(file){
  if(typeof file!=='string'||!isAbsolute(file))throw configError();
  const fd=openSync(file,constants.O_RDONLY|(constants.O_NOFOLLOW??0)|(constants.O_NONBLOCK??0));
  const bytes=Buffer.alloc(4097);
  try{
    const stat=fstatSync(fd);
    if(!stat.isFile()||stat.size<1||stat.size>=bytes.length||(process.platform!=='win32'&&(stat.mode&0o077)!==0))throw configError();
    let n=0;while(n<bytes.length){const amount=readSync(fd,bytes,n,bytes.length-n,null);if(amount===0)break;n+=amount;}
    if(n!==stat.size)throw configError();
    return createPrivateKey(bytes.subarray(0,n));
  }finally{bytes.fill(0);closeSync(fd);}
}

/** Only issue counts persist. A single DB transaction consumes both allowances. Active account
 * rows are bounded by the global budget and replaced on a new UTC day. No tokens/queries/locations. */
export function weatherBudget(directory){
  const db=new DatabaseSync(join(directory,'weather-issuance.sqlite'));
  db.exec(`CREATE TABLE IF NOT EXISTS quota(id INTEGER PRIMARY KEY CHECK(id=1), day INTEGER NOT NULL, issued INTEGER NOT NULL);
    CREATE TABLE IF NOT EXISTS account_quota(account TEXT PRIMARY KEY, issued INTEGER NOT NULL);`);
  const current=db.prepare('SELECT day,issued FROM quota WHERE id=1');
  const count=db.prepare('SELECT issued FROM account_quota WHERE account=?');
  const reset=db.prepare('INSERT INTO quota VALUES(1,?,0) ON CONFLICT(id) DO UPDATE SET day=excluded.day,issued=0');
  const charge=db.prepare('INSERT INTO account_quota VALUES(?,1) ON CONFLICT(account) DO UPDATE SET issued=issued+1');
  const bump=db.prepare('UPDATE quota SET issued=issued+1 WHERE id=1');
  const take=(time,account,total,perAccount)=>{
    const day=Math.floor(time/DAY);
    db.exec('BEGIN IMMEDIATE');
    try{
      const row=current.get();
      if(row&&row.day>day){db.exec('ROLLBACK');return false;}
      if(!row||row.day<day){db.exec('DELETE FROM account_quota');reset.run(day);}
      else if(row.issued>=total||(count.get(account)?.issued??0)>=perAccount){db.exec('ROLLBACK');return false;}
      charge.run(account);bump.run();db.exec('COMMIT');return true;
    }catch(error){db.exec('ROLLBACK');throw error;}
  };
  return {take,close:()=>db.close()};
}

export function createWeatherIssuer({host,kid,developerId,projectId,privateKey,budget,dailyLimit,accountDailyLimit=96,clock=Date.now}){
  if(typeof host!=='string'||host.length>253||host!==host.trim()||!hostPattern.test(host)||
     !validId(kid)||typeof developerId!=='string'||!/^Q[A-Za-z0-9]{9}$/.test(developerId)||!validId(projectId)||
     privateKey?.type!=='private'||privateKey.asymmetricKeyType!=='ed25519'||
     !Number.isSafeInteger(dailyLimit)||dailyLimit<1||dailyLimit>10_000||
     !Number.isSafeInteger(accountDailyLimit)||accountDailyLimit<1||accountDailyLimit>200)
    throw configError();
  const header=b64({alg:'EdDSA',kid});
  return {issue(account){
    const now=clock(),second=Math.floor(now/1000);
    if(!budget.take(now,account,dailyLimit,accountDailyLimit))throw new ApiError(429,'WEATHER_TOKEN_BUDGET');
    const iat=second-CLOCK_SKEW,exp=iat+TTL;
    const unsigned=header+'.'+b64({iss:developerId,sub:projectId,iat,exp});
    const signature=sign(null,Buffer.from(unsigned),privateKey).toString('base64url');
    return {host,token:unsigned+'.'+signature,expiresIn:exp-second};
  }};
}

// A separate, operator-supplied Ed25519 key. No Android APK key or legacy API key is ever loaded.
export function openWeatherIssuer(env,directory){
  const {BLOCKCOLC_QWEATHER_HOST:host,BLOCKCOLC_QWEATHER_KID:kid,BLOCKCOLC_QWEATHER_DEVELOPER_ID:developerId,
    BLOCKCOLC_QWEATHER_PROJECT_ID:projectId,BLOCKCOLC_QWEATHER_PRIVATE_KEY_FILE:file,
    BLOCKCOLC_QWEATHER_TOKEN_DAILY_LIMIT:global,BLOCKCOLC_QWEATHER_ACCOUNT_DAILY_LIMIT:account}=env;
  if(![host,kid,developerId,projectId,file,global,account].some(v=>v!==undefined))return null;
  const privateKey=readPrivateKey(file),budget=weatherBudget(directory);
  try{
    const issuer=createWeatherIssuer({host,kid,developerId,projectId,privateKey,budget,dailyLimit:Number(global),accountDailyLimit:account===undefined?96:Number(account)});
    return {issuer,close:budget.close};
  }catch(error){budget.close();throw error;}
}
