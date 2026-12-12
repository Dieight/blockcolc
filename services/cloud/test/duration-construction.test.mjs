import test from 'node:test';
import assert from 'node:assert/strict';
import {once} from 'node:events';
import {mkdtempSync,rmSync} from 'node:fs';
import {join} from 'node:path';
import {tmpdir} from 'node:os';
import {CloudStore} from '../src/store.mjs';
import {createCloudServer} from '../src/server.mjs';
import {canonical,sha,splitDomain} from '../src/wire.mjs';
import {createInitialState} from '../build/domain.mjs';
import {durationPath,durationBalance,durationEnvelope,installDurationConstruction,validateDurationProjection}
  from '../src/duration-construction.mjs';

test('duration credit settles cumulatively in original price buckets, never as a real session',()=>{
  const price={roundMs:2700000,targetRounds:10};
  assert.deepEqual(durationBalance({...price,totalMs:1570037000}),
    {rounds:581,buildings:58,remainingRounds:1,remainderMs:1337000});
  assert.equal(durationBalance({...price,totalMs:26999999}).buildings,0);
  assert.equal(durationBalance({...price,totalMs:27000000}).buildings,1);
  assert.equal(durationBalance({...price,totalMs:27000001}).remainderMs,1);
  assert.throws(()=>durationBalance({...price,totalMs:-1}),/BAD_BALANCE/);
  assert.throws(()=>durationBalance({...price,totalMs:0,roundMs:0}),/BAD_BALANCE/);
});

const credit={traceable:false,totalMs:27000000,untrustedMs:0,rows:1,untrustedRows:0,
  balances:[{roundMs:2700000,targetRounds:10,totalMs:27000000}],
  buildings:[{id:sha('proof-building'),asset:null,blueprintId:'builtin-small-workshop',policy:0}]};
test('only a bounded, balanced projection is readable; details never cross the boundary',()=>{
  validateDurationProjection(credit);
  for(const patch of [{traceable:true},{rows:0},{totalMs:100},{debits:[]},{untrustedRows:1},
    {buildings:[]},{buildings:[...credit.buildings,...credit.buildings]},
    {buildings:[{...credit.buildings[0],policy:1}]},{buildings:[{...credit.buildings[0],sessionId:'forbidden'}]}])
    assert.throws(()=>validateDurationProjection({...credit,...patch}),/DURATION_/);
});

test('authenticated owner read; legacy packets and ordinary revisions stay byte-identical; replacement detaches old credit',async t=>{
  const dir=mkdtempSync(join(tmpdir(),'duration-construction-test-'));
  const store=new CloudStore(dir,{clock:()=>1700000000000});
  const server=createCloudServer(store);
  t.after(async()=>{server.closeAllConnections();await new Promise(resolve=>server.close(resolve));store.close();rmSync(dir,{recursive:true,force:true});});
  server.listen(0,'127.0.0.1');await once(server,'listening');
  const register=username=>store.register({username,name:username,password:'only-for-this-test',
    deviceId:'test_device_12345678',deviceName:'fixture',timeZone:'UTC'});
  const owner=await register('alice'),other=await register('bob');
  const s=store.authenticate(owner.token),id=s.user;
  const initial=splitDomain(createInitialState('UTC')).entries;
  store.replace(s,{revision:0,entries:initial,requestId:'initial-fixture-1'});
  const before=canonical(store.sync.pull(s,{known:{}}));
  async function request(token,code=200,path=durationPath,method='GET') {
    const headers=token?{Authorization:'Bearer '+token}:{};
    const result=await fetch('http://127.0.0.1:'+server.address().port+path,{method,headers,signal:AbortSignal.timeout(5000)});
    assert.equal(result.status,code);
    assert.equal(result.headers.get('cache-control'),'no-store');
    return result.json();
  }
  await request(null,401);
  assert.equal((await request(owner.token)).projection,null);
  const {epoch,revision}=store.head(id);
  const item=durationEnvelope(id,epoch,1,credit);
  store.db.prepare('INSERT INTO duration_construction_v1(user,epoch,revision,ledger,projection,digest) VALUES(?,?,?,?,?,?)')
    .run(id,epoch,1,'private ledger never returned',canonical(credit),item.digest);
  installDurationConstruction(store.db);
  assert.deepEqual(await request(owner.token),item);
  assert.equal((await request(other.token)).projection,null);
  await request(other.token,400,durationPath+'?user='+id);
  await request(owner.token,405,durationPath,'POST');
  assert.equal(canonical(store.sync.pull(s,{known:{}})),before);
  assert.equal(store.head(id).revision,revision);
  store.db.prepare('UPDATE duration_construction_v1 SET digest=? WHERE user=?').run(sha('different'),id);
  await request(owner.token,409);
  store.replace(s,{revision,entries:initial,requestId:'replacement-fixture-1'});
  const empty=await request(owner.token);
  assert.notEqual(empty.epoch,epoch);assert.equal(empty.projection,null);
  store.logout(s);await request(owner.token,401);
});
