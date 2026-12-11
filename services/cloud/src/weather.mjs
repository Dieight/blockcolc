import { DatabaseSync } from 'node:sqlite';
import { join } from 'node:path';
import { ApiError, fail } from './wire.mjs';

const unavailable=()=>new ApiError(503,'WEATHER_PROVIDER_UNAVAILABLE');
const MAX_BYTES=64*1024, MAX_CACHE=256, MAX_IN_FLIGHT=4;
const astroFields='astronomicalDawn nauticalDawn civilDawn sunrise solarNoon sunset civilDusk nauticalDusk astronomicalDusk solarMidnight moonrise moonset moonTransit moonUnderfoot moonPhase'.split(' ');
const bounded=(v,max)=>typeof v==='string'&&v.trim().length>0&&v.length<=max?v.trim():undefined;

// Publish only the visual/weather fields supported by the versioned Android adapter.
// Neither error text, account metadata, provider response headers nor arbitrary records are returned.
function project(kind,raw){
  const a=raw?.metadata?.attributions;
  if(!Array.isArray(a))throw unavailable();
  const attributions=a.slice(0,12).map(v=>bounded(v,256)).filter(Boolean);
  if(!attributions.length)throw unavailable();
  const metadata={attributions};
  if(kind==='daily'){
    if(!Array.isArray(raw.days))throw unavailable();
    const days=raw.days.slice(0,7).filter(d=>bounded(d?.forecastStartTime,48)&&bounded(d?.forecastEndTime,48)).map(d=>({
      forecastStartTime:d.forecastStartTime,forecastEndTime:d.forecastEndTime,
      astro:Object.fromEntries(astroFields.filter(k=>bounded(d.astro?.[k],48)).map(k=>[k,d.astro[k]])),
    }));
    if(!days.length)throw unavailable();
    return {metadata,days};
  }
  const c=raw.current??raw;const code=bounded(typeof c.condition?.code==='number'?String(c.condition.code):c.condition?.code,16),text=bounded(c.condition?.text,120);
  if(!code||!text)throw unavailable();
  const p=c.precipitation,i=p?.intensity;
  return {metadata,condition:{code,text},obsTime:bounded(c.obsTime??c.observedTime,64),
    cloudCover:Number.isFinite(c.cloudCover)?c.cloudCover:undefined,
    precipitation:p?{type:bounded(p.type,16),intensity:Number.isFinite(i?.value)&&bounded(i?.unit,16)?{value:i.value,unit:i.unit}:undefined}:undefined};
}
async function readBounded(response){
  if(!response.ok){void response.body?.cancel().catch(()=>{});throw response.status===429?new ApiError(429,'WEATHER_BUDGET'):unavailable();}
  if(!response.body)throw unavailable();
  const reader=response.body.getReader(),chunks=[];let size=0;
  try{
    for(;;){const {done,value}=await reader.read();if(done)break;size+=value.byteLength;
      if(size>MAX_BYTES)throw unavailable();chunks.push(value);}
    return JSON.parse(Buffer.concat(chunks,size).toString('utf8'));
  }finally{void reader.cancel().catch(()=>{});}
}

// The only persistent record is a single UTC day and number of upstream attempts.
// Charge before dispatch, including failed calls; restarts, parallel requests and clock rollback do not refill today's allowance.
export function weatherBudget(directory){
  const db=new DatabaseSync(join(directory,'weather-budget.sqlite'));
  db.exec('CREATE TABLE IF NOT EXISTS budget(id INTEGER PRIMARY KEY CHECK(id=1), day INTEGER NOT NULL, used INTEGER NOT NULL)');
  const reserve=db.prepare(`INSERT INTO budget VALUES(1,?,1) ON CONFLICT(id) DO UPDATE SET day=excluded.day,
    used=CASE WHEN budget.day<excluded.day THEN 1 ELSE budget.used+1 END
    WHERE budget.day<excluded.day OR (budget.day=excluded.day AND budget.used<?)`);
  return {take:(time,cap)=>reserve.run(Math.floor(time/86400000),cap).changes===1,close:()=>db.close()};
}

export function createWeatherRelay({host,key,dayLimit,budget,request=fetch,clock=Date.now}){
  // Only an operator can set this project host. No port, path, IP, query, redirect or client-selected upstream.
  if(typeof host!=='string'||typeof key!=='string'||host!==host.trim()||key!==key.trim()||!/^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+qweatherapi\.com$/.test(host)||!/^([a-f0-9]{32})$/i.test(key)
      ||!Number.isSafeInteger(dayLimit)||dayLimit<1||dayLimit>10000)throw new Error('Invalid server weather configuration');
  const cache=new Map(),inFlight=new Map();
  async function obtain(kind,body){
    const curr=kind==='current';
    fail(curr||kind==='daily');const fields=Object.keys(body).sort().join(',');
    fail(fields===(curr?'language,latitudeTenths,longitudeTenths':'latitudeTenths,longitudeTenths'));
    const {latitudeTenths:lat,longitudeTenths:lon,language:lang}=body;
    fail(Number.isInteger(lat)&&Math.abs(lat)<=900&&Number.isInteger(lon)&&Math.abs(lon)<=1800&&(!curr||lang==='zh'||lang==='en'));
    const id=[kind,lat,lon,lang??''].join(':');const now=clock(),cached=cache.get(id);
    if(cached&&now>=cached.at&&now-cached.at<(curr?15*60000:6*3600000))return cached.value;
    if(inFlight.has(id))return inFlight.get(id);
    fail(inFlight.size<MAX_IN_FLIGHT,'WEATHER_BUSY',503);fail(budget.take(now,dayLimit),'WEATHER_BUDGET',429);
    const url=`https://${host}/weather/v1/${kind}/${(lat/10).toFixed(1)}/${(lon/10).toFixed(1)}?${curr?'lang='+lang:'days=7&localTime=false'}`;
    const operation=(async()=>{
      try{
        const response=await request(url,{method:'GET',headers:{Accept:'application/json','X-QW-Api-Key':key},redirect:'error',signal:AbortSignal.timeout(8000)});
        const value=project(kind,await readBounded(response));
        if(!cache.has(id)&&cache.size>=MAX_CACHE)cache.delete(cache.keys().next().value);
        cache.set(id,{at:clock(),value});return value;
      }catch(error){if(error instanceof ApiError)throw error;throw unavailable();}
    })();
    inFlight.set(id,operation);
    try{return await operation;}finally{inFlight.delete(id);}
  }
  return {obtain};
}
