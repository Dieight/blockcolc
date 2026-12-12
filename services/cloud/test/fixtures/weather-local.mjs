// Loopback-only synthetic signer + fake QWeather; used by Node, JVM and Android instrumentation.
// No operator configuration, production network, device location or real QWeather keys.
import {createServer} from 'node:http';
import {createServer as createTlsServer} from 'node:https';
import {execFileSync} from 'node:child_process';
import {generateKeyPairSync,randomBytes,verify} from 'node:crypto';
import {mkdirSync,mkdtempSync,readFileSync,rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {pathToFileURL} from 'node:url';
import {CloudStore} from '../../src/store.mjs';
import {createCloudHandler} from '../../src/server.mjs';
import {createWeatherIssuer,weatherBudget} from '../../src/weather.mjs';

export const fixtureProject={host:'fixture.qweatherapi.com',kid:'MOCKKID001',developerId:'QTEST00001',projectId:'MOCKPRJ001'};
export const fixtureEpoch=Date.UTC(2026,0,1);
const loop=async(s,port=0,scheme='http')=>{
  await new Promise((resolve,reject)=>{s.once('error',reject);s.listen(port,'127.0.0.1',resolve)});
  return scheme+'://127.0.0.1:'+s.address().port;
};
const close=s=>new Promise(resolve=>{s.close(resolve);s.closeAllConnections();});
const json=(res,value,status=200)=>{res.writeHead(status,{'Content-Type':'application/json','Cache-Control':'no-store'});res.end(JSON.stringify(value));};

export function fixtureTls(assets){
  const dir=mkdtempSync(join(tmpdir(),'blockcolc-weather-tls-'));
  const certs=assets??dir;mkdirSync(certs,{recursive:true});
  const records={};
  const cleanup=()=>{if(assets)for(const e of Object.values(records))rmSync(e.cert,{force:true});rmSync(dir,{recursive:true,force:true});};
  try{
    const kt=process.env.JAVA_HOME?join(process.env.JAVA_HOME,'bin',process.platform==='win32'?'keytool.exe':'keytool'):'keytool';
    for(const [name,publicFile]of[['cloud','blockcolc-cloud-ca.pem'],['provider','qweather-loopback-ca.pem']]){
      const pass=randomBytes(24).toString('hex'),pfx=join(dir,name+'.p12'),cert=join(certs,publicFile);
      const quiet={stdio:['ignore','ignore','pipe']};
      execFileSync(kt,['-J-Xmx128m','-genkeypair','-alias','mock','-dname','CN=localhost','-keyalg','RSA','-keysize','2048','-validity','2',
        '-ext','SAN=IP:127.0.0.1,DNS:localhost','-ext','BC=ca:true','-storetype','PKCS12','-keystore',pfx,'-storepass',pass],quiet);
      records[name]={cert};
      execFileSync(kt,['-J-Xmx128m','-exportcert','-rfc','-alias','mock','-keystore',pfx,'-storepass',pass,'-file',cert],quiet);
      records[name].options={pfx:readFileSync(pfx),passphrase:pass,minVersion:'TLSv1.2'};
    }
    return {...records,close:cleanup};
  }catch(error){cleanup();throw error;}
}

export function jwtClaims(token,key){
  const parts=token?.split('.')??[];
  if(parts.length!==3||!verify(null,Buffer.from(parts[0]+'.'+parts[1]),key,Buffer.from(parts[2],'base64url')))return null;
  return {header:JSON.parse(Buffer.from(parts[0],'base64url')),claims:JSON.parse(Buffer.from(parts[1],'base64url'))};
}

export async function localWeatherFixture({dayLimit=20,accountDailyLimit=16,tls,port=0,offPort=0,providerPort=0}={}){
  const dir=mkdtempSync(join(tmpdir(),'blockcolc-weather-test-')),store=new CloudStore(dir);
  const budget=weatherBudget(dir),seen={issuer:[],provider:[]};
  const {privateKey,publicKey}=generateKeyPairSync('ed25519');let time=fixtureEpoch,issued=0;
  const instance=createWeatherIssuer({...fixtureProject,privateKey,budget,dailyLimit:dayLimit,accountDailyLimit,
    clock:()=>time+issued*1000});
  const weather={issue(account){const result=instance.issue(account);issued++;return result;}};
  const service=createCloudHandler(store,{weather}),disabled=createCloudHandler(store);
  const server=(handler,kind)=>tls?createTlsServer(tls[kind].options,handler):createServer(handler);
  const cloud=server((req,res)=>{if(req.url.startsWith('/v1/weather'))seen.issuer.push({path:req.url,method:req.method,length:req.headers['content-length']??'0'});
    return service(req,res);},'cloud');
  const off=server(disabled,'cloud');
  const upstream=server((req,res)=>{
    // Bearer verification is sufficient to prove Cloud auth never reaches this side.
    if(req.method!=='GET'||req.headers['x-qw-api-key']||req.headers['x-blockcolc-focus-credits']||req.headers['x-blockcolc-sync-protocol']
      ||!req.headers['x-android-package-name']||!req.headers['x-android-cert'])return json(res,{},403);
    const token=req.headers.authorization?.startsWith('Bearer ')?req.headers.authorization.slice(7):null;
    const jwt=jwtClaims(token,publicKey),second=Math.floor(time/1000)+issued;
    const {header,claims}=jwt??{};
    if(header?.kid!==fixtureProject.kid||header.alg!=='EdDSA'||claims?.iss!==fixtureProject.developerId||claims.sub!==fixtureProject.projectId
       ||claims.exp-claims.iat!==300||second<claims.iat||second>=claims.exp)return json(res,{},401);
    const path=req.url,kind=path.match(/^\/weather\/v1\/(current|daily)\/-?\d{1,2}\.\d\/-?\d{1,3}\.\d\?(?:lang=(zh|en)|days=7&localTime=false)$/)?.[1];
    if(!kind)return json(res,{},400);
    seen.provider.push({path,issuedAt:claims.iat});
    if(path.includes('/42.1/'))return json(res,{},503);
    const metadata={attributions:['QWeather']};
    const days=Array.from({length:7},(_,i)=>({forecastStartTime:new Date(fixtureEpoch+i*86400000).toISOString(),
      forecastEndTime:new Date(fixtureEpoch+(i+1)*86400000).toISOString(),astro:{moonPhase:'full-moon'}}));
    return json(res,kind==='daily'?{metadata,days}:{metadata,condition:{code:'305',text:'Fixture rain'},cloudCover:0.8});
  },'provider');
  const protocol=tls?'https':'http',servers=[cloud,off,upstream];
  const cleanup=async()=>{await Promise.all(servers.filter(s=>s.listening).map(close));budget.close();store.close();rmSync(dir,{recursive:true,force:true});};
  try{
    const [address,offAddress,provider]=await Promise.all([loop(cloud,port,protocol),loop(off,offPort,protocol),loop(upstream,providerPort,protocol)]);
    const body={username:'weatherfixture',name:'fixture',password:'not-a-real-account-password',deviceId:'fixture_device_123456',deviceName:'fixture',timeZone:'UTC'};
    await store.register(body);const session=await store.login(body);
    return {address,disabled:offAddress,provider,session,seen,publicKey,body,
      advance:ms=>{time+=ms;},close:cleanup};
  }catch(error){await cleanup();throw error;}
}

if(process.argv[1]&&pathToFileURL(process.argv[1]).href===import.meta.url){
  const tls=fixtureTls();let f;
  try{
    f=await localWeatherFixture({tls});
    // Only writes to the JVM test's child process pipe, never to GitHub/logs.
    console.log(JSON.stringify({address:f.address,disabled:f.disabled,provider:f.provider,cloudCert:tls.cloud.cert,
      providerCert:tls.provider.cert,token:f.session.token}));
    process.stdin.resume();await new Promise(resolve=>process.stdin.once('end',resolve));
  }finally{await f?.close();tls.close();}
}
