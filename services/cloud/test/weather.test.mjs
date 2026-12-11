import test from 'node:test';
import assert from 'node:assert/strict';
import {generateKeyPairSync} from 'node:crypto';
import {mkdtempSync,rmSync,writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {fixtureEpoch,fixtureProject,jwtClaims,localWeatherFixture} from './fixtures/weather-local.mjs';
import {openWeatherIssuer,weatherBudget} from '../src/weather.mjs';

const route='/v1/weather/token';
const request=(origin,path,auth,body,method='POST')=>fetch(origin+path,{method,headers:{
  ...(auth?{Authorization:'Bearer '+auth}:{}),...(body===undefined?{}:{'Content-Type':'application/json'})},
  body:body===undefined?undefined:JSON.stringify(body)});
test('only an authenticated bodyless issuer: proper Ed25519 signature and private claims, coordinates only at provider',async t=>{
  const f=await localWeatherFixture();t.after(f.close);
  const a=f.session.token;
  assert.equal((await request(f.address,route,null)).status,401);
  assert.equal((await request(f.address,route+'?kind=current',a)).status,400);
  assert.equal((await request(f.address,route,a,{latitudeTenths:399,longitudeTenths:1164})).status,400);
  assert.equal((await request(f.address,'/v1/weather/current',a)).status,404);
  assert.equal((await request(f.address,'/v1/weather/daily',a)).status,404);
  assert.equal((await request(f.address,'/v1/weather/status',a,undefined,'GET')).status,404);
  const off=await request(f.disabled,route,a);assert.equal(off.status,503);assert.deepEqual(await off.json(),{error:'WEATHER_TOKEN_DISABLED'});
  const result=await request(f.address,route,a);
  assert.equal(result.status,200);assert.equal(result.headers.get('cache-control'),'no-store');
  const value=await result.json();assert.deepEqual(Object.keys(value).sort(),['expiresIn','host','token']);
  assert.equal(value.host,fixtureProject.host);assert.equal(value.expiresIn,270);assert.equal(f.seen.provider.length,0);
  const first=Math.floor(fixtureEpoch/1000);
  assert.deepEqual(jwtClaims(value.token,f.publicKey),{header:{alg:'EdDSA',kid:fixtureProject.kid},
    claims:{iss:fixtureProject.developerId,sub:fixtureProject.projectId,iat:first-30,exp:first+270}});
  const weather=await fetch(f.provider+'/weather/v1/current/39.9/116.4?lang=en',{headers:{
    Authorization:'Bearer '+value.token,'X-Android-Package-Name':'com.example.fixture','X-Android-Cert':'fixture'}});
  assert.equal(weather.status,200);assert.equal((await weather.json()).condition.code,'305');
  assert.deepEqual(f.seen.issuer.at(-1),{path:route,method:'POST',length:'0'});
});
test('one issuer allowance per account, gated by global budget, without signing a bad request',async t=>{
  const f=await localWeatherFixture({dayLimit:2,accountDailyLimit:1});t.after(f.close);
  for(const [username,deviceId]of[['second','acct_device_second1'],['third','acct_device_third2']]){
    const b=await request(f.address,'/v1/register',null,{...f.body,username,deviceId});assert.equal(b.status,200);
    const account=(await b.json()).token;
    if(username==='second'){
      assert.equal((await request(f.address,route,f.session.token)).status,200);
      const limited=await request(f.address,route,f.session.token);
      assert.equal(limited.status,429);assert.equal((await limited.json()).error,'WEATHER_TOKEN_BUDGET');
      assert.equal((await request(f.address,route,account)).status,200);
    }else{const limited=await request(f.address,route,account);assert.equal(limited.status,429);assert.equal((await limited.json()).error,'WEATHER_TOKEN_BUDGET');}
  }
});
test('per-account minute rate limits issuer requests even when daily budget remains',async t=>{
  const f=await localWeatherFixture();t.after(f.close);
  for(let i=0;i<4;i++)assert.equal((await request(f.address,route,f.session.token)).status,200);
  const limited=await request(f.address,route,f.session.token);assert.equal(limited.status,429);assert.equal((await limited.json()).error,'RATE_LIMIT');
  assert.equal(f.seen.provider.length,0);
});
test('daily budgets survive restart and backwards clock corrections',t=>{
  const dir=mkdtempSync(join(tmpdir(),'blockcolc-issuance-'));t.after(()=>rmSync(dir,{recursive:true,force:true}));
  let b=weatherBudget(dir);assert.equal(b.take(fixtureEpoch,'account-a',2,1),true);b.close();
  b=weatherBudget(dir);try{
    assert.equal(b.take(fixtureEpoch,'account-a',2,1),false);assert.equal(b.take(fixtureEpoch,'account-b',2,1),true);
    assert.equal(b.take(fixtureEpoch-86400000,'account-c',2,1),false);assert.equal(b.take(fixtureEpoch+86400000,'account-a',2,1),true);
  }finally{b.close();}
});
test('only an operator configured Ed25519 private key enables the issuer',t=>{
  const dir=mkdtempSync(join(tmpdir(),'blockcolc-sign-test-'));t.after(()=>rmSync(dir,{recursive:true,force:true}));
  assert.equal(openWeatherIssuer({BLOCKCOLC_WEATHER_KEY:'old-not-used'},dir),null);
  const file=join(dir,'synthetic.pem'),key=generateKeyPairSync('ed25519');
  writeFileSync(file,key.privateKey.export({type:'pkcs8',format:'pem'}),{mode:0o600});
  const {host,kid,developerId,projectId}=fixtureProject;
  const env={BLOCKCOLC_QWEATHER_HOST:host,BLOCKCOLC_QWEATHER_KID:kid,BLOCKCOLC_QWEATHER_DEVELOPER_ID:developerId,
    BLOCKCOLC_QWEATHER_PROJECT_ID:projectId,BLOCKCOLC_QWEATHER_PRIVATE_KEY_FILE:file,BLOCKCOLC_QWEATHER_TOKEN_DAILY_LIMIT:'2'};
  const signer=openWeatherIssuer(env,dir);try{assert.ok(jwtClaims(signer.issuer.issue('account').token,key.publicKey));}finally{signer.close();}
  assert.throws(()=>openWeatherIssuer({...env,BLOCKCOLC_QWEATHER_KID:''},dir),/Invalid weather signer configuration/);
});
