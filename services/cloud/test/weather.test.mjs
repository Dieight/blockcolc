import test from 'node:test';
import assert from 'node:assert/strict';
import {mkdtempSync,rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {localWeatherFixture} from './fixtures/weather-local.mjs';
import {weatherBudget} from '../src/weather.mjs';
const body={latitudeTenths:399,longitudeTenths:1164,language:'en'};
test('registered and signed-in cloud client: fixed-location capabilities, filtered weather/calendar and shared regional cache',async t=>{
  const f=await localWeatherFixture();t.after(f.close);
  assert.equal((await f.request('/v1/weather/status',null,null)).status,401);
  assert.equal((await f.request('/v1/weather/current',body,null)).status,401);
  assert.deepEqual(await (await f.request('/v1/weather/status')).json(),{enabled:true});
  assert.deepEqual(await (await f.request('/v1/weather/status',null,f.session.token,f.disabled)).json(),{enabled:false});
  assert.equal(f.seen.length,0);
  const results=await Promise.all([1,2,3].map(()=>f.request('/v1/weather/current',body).then(r=>r.json())));
  for(const v of results){assert.deepEqual(v.condition,{code:'305',text:'Fixture rain'});assert.deepEqual(v.metadata,{attributions:['QWeather']});assert.equal(v.privateNote,undefined);}
  assert.deepEqual(f.seen,['/weather/v1/current/39.9/116.4?lang=en']);
  const calendar=await (await f.request('/v1/weather/daily',{latitudeTenths:399,longitudeTenths:1164})).json();
  assert.equal(calendar.days.length,7);assert.deepEqual(calendar.days[0].astro,{moonPhase:'full-moon'});assert.equal(f.seen.length,2);
  f.day(16*60000);f.offline();
  const down=await f.request('/v1/weather/current',body);assert.equal(down.status,503);assert.deepEqual(await down.json(),{error:'WEATHER_PROVIDER_UNAVAILABLE'});
});
test('account pacing and global dispatch budget bound normal retries; over-budget requests do not reach the fixture',async t=>{
  const f=await localWeatherFixture({dayLimit:2});t.after(f.close);
  for(let i=0;i<2;i++)assert.equal((await f.request('/v1/weather/current',{...body,latitudeTenths:i})).status,200);
  const limited=await f.request('/v1/weather/current',body);assert.equal(limited.status,429);assert.equal((await limited.json()).error,'WEATHER_BUDGET');assert.equal(f.seen.length,2);
  let result;for(let i=0;i<12;i++)result=await f.request('/v1/weather/current',{...body,latitudeTenths:0});
  assert.equal(result.status,429);assert.equal((await result.json()).error,'RATE_LIMIT');assert.equal(f.seen.length,2);
});
test('daily budget survives restart and clock rollback without persisting queries',t=>{
  const dir=mkdtempSync(join(tmpdir(),'blockcolc-budget-'));t.after(()=>rmSync(dir,{recursive:true,force:true}));
  let b=weatherBudget(dir),now=1770000000000;assert.equal(b.take(now,1),true);b.close();
  b=weatherBudget(dir);try{assert.equal(b.take(now,1),false);assert.equal(b.take(now-86400000,1),false);assert.equal(b.take(now+86400000,1),true);}finally{b.close();}
});
