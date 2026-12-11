// Loopback-only fixture shared by Node HTTP and Android JVM tests. Never reads the machine's
// credentials/preferences/location or uses a public network origin. Synthetic key for the mock only.
import {createServer} from 'node:http';
import {createServer as createTlsServer} from 'node:https';
import {mkdtempSync,rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {pathToFileURL} from 'node:url';
import {CloudStore} from '../../src/store.mjs';
import {createCloudServer,createCloudHandler} from '../../src/server.mjs';
import {createWeatherRelay,weatherBudget} from '../../src/weather.mjs';
const loop=async(s,port=0,scheme='http')=>{await new Promise((ok,no)=>{s.once('error',no);s.listen(port,'127.0.0.1',ok)});return scheme+'://127.0.0.1:'+s.address().port;};
const close=s=>new Promise(ok=>{s.close(ok);s.closeAllConnections();});
export async function localWeatherFixture({dayLimit=10,tls,port=0,offPort=0}={}){
  const dir=mkdtempSync(join(tmpdir(),'blockcolc-weather-test-')),store=new CloudStore(dir);
  const budget=weatherBudget(dir),seen=[];const key='c'.repeat(32),project='fixture.qweatherapi.com';
  let time=Date.UTC(2026,0,1),failure=false;
  const upstream=createServer((req,res)=>{
    if(req.headers['x-qw-api-key']!==key||req.headers.authorization){res.writeHead(403).end();return;}
    seen.push(req.url);if(failure||req.url.includes('/42.1/')){res.writeHead(503).end();return;}
    const metadata={attributions:['QWeather'],privateNote:'not for clients'};
    const current={metadata,condition:{code:'305',text:'Fixture rain'},cloudCover:0.8,privateNote:'not for clients'};
    const days=Array.from({length:7},(_,i)=>({forecastStartTime:new Date(time+i*86400000).toISOString(),
      forecastEndTime:new Date(time+(i+1)*86400000).toISOString(),astro:{moonPhase:'full-moon',ignored:'private fixture'}}));
    res.setHeader('Content-Type','application/json');
    res.end(JSON.stringify(req.url.includes('/daily/')?{metadata,days,privateNote:'not for clients'}:current));
  });
  const mock=await loop(upstream);
  const weather=createWeatherRelay({host:project,key,dayLimit,budget,clock:()=>time,request:(url,init)=>{
    const u=new URL(url);if(u.origin!=='https://'+project||init.redirect!=='error')throw new Error('Only the fixed fake upstream is permitted');
    return fetch(mock+u.pathname+u.search,init);
  }});
  const cloud=createCloudServer(store,{handler:createCloudHandler(store,{weather})});
  const off=createCloudServer(store,{handler:createCloudHandler(store)});
  const address=await loop(cloud),disabled=await loop(off);
  const secure=[],device=[];
  if(tls)for(const [relay,p] of [[weather,port],[null,offPort]]){
    const s=createTlsServer(tls,createCloudHandler(store,{weather:relay}));secure.push(s);device.push(await loop(s,p,'https'));
  }
  const body={username:'weatherfixture',name:'fixture',password:'not-a-real-account-password',deviceId:'fixture_device_123456',deviceName:'fixture',timeZone:'UTC'};
  const auth=async path=>{const r=await fetch(address+path,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)});
    if(!r.ok)throw Error('Local fixture login failed');return r.json();};
  await auth('/v1/register');const session=await auth('/v1/login');
  const request=(path,data,token=session.token,origin=address)=>fetch(origin+path,
    {method:data==null?'GET':'POST',headers:{...(token?{Authorization:'Bearer '+token}:{}),'Content-Type':'application/json'},
      body:data==null?undefined:JSON.stringify(data)});
  return {address,disabled,device,session,seen,request,day:ms=>{time+=ms;},offline:()=>{failure=true;},
    close:async()=>{await Promise.all([cloud,off,upstream,...secure].map(close));budget.close();store.close();rmSync(dir,{recursive:true,force:true});}};
}
if(process.argv[1]&&pathToFileURL(process.argv[1]).href===import.meta.url){
  const f=await localWeatherFixture();
  // Only private pipe to a child of the JVM test; scope dies with stdin. No signed-in developer account involved.
  console.log(JSON.stringify({address:f.address,disabled:f.disabled,token:f.session.token,account:f.session.account.id}));
  process.stdin.resume();process.stdin.on('end',async()=>{await f.close()});
}
