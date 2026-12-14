import test from 'node:test';
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { readApk } from '../../../apps/native-android/tools/native-apk-identity.mjs';
import { CloudStore } from '../src/store.mjs';
import { createCloudServer } from '../src/server.mjs';
import { createInitialState, execute } from '../build/domain.mjs';
import { canonical, splitDomain, sha } from '../src/wire.mjs';

async function setup(t) {
  let now = Date.parse('2026-12-12T03:00:00.000Z');
  const dir = mkdtempSync(join(tmpdir(),'village-'));
  const store = new CloudStore(dir,{clock:()=>now});
  const server = createCloudServer(store);
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
  t.after(async()=>{
    await new Promise(resolve=>server.close(resolve));
    store.close();
    rmSync(dir,{recursive:true,force:true});
  });
  const origin = 'http://127.0.0.1:'+server.address().port+'/v1/';
  async function call(token,path,input,expected=200,extensions={}) {
    const result = await fetch(origin+path,{method:input?'POST':'GET',
      headers:{Authorization:'Bearer '+token,'Content-Type':'application/json',...extensions},body:input==null?undefined:JSON.stringify(input)});
    const body=await result.json();
    assert.equal(result.status,expected,JSON.stringify(body));
    return body;
  }
  async function user(name){
    const login=await store.register({username:name,name,password:'fictional testing login',timeZone:'UTC',deviceId:'device_'+name+'123456789',deviceName:'test'});
    const s=store.authenticate(login.token);
    store.updateAccount(s,{friendsEnabled:true});
    return {s,id:s.user,api:(...args)=>call(login.token,...args)};
  }
  const a=await user('alpine'),b=await user('ocean');
  store.invite(a.s,store.account(b.id).friendCode);
  store.relation(b.s,a.id,'accept');
  return {dir,store,a,b,call,user,tick:ms=>{now+=ms;}};
}

function putHistory(store,session,start,minutes,secret) {
  let domain=createInitialState();
  const run=(command,at)=>{
    const result=execute(domain,command,{now:()=>new Date(at)});
    assert.equal(result.ok,true,JSON.stringify(result.error));
    domain=result.state;
  };
  run({type:'CreateProject',projectId:'hidden-owner',title:secret,blueprintId:'builtin-small-workshop',
    subtasks:[{id:'hidden-task',title:secret}]},start-10000);
  run({type:'StartFocus',sessionId:'private-id',projectId:'hidden-owner',subtaskId:'hidden-task',plannedDurationMs:minutes*60000},start);
  run({type:'CompleteFocus'},start+minutes*60000);
  domain=structuredClone(domain);
  domain.focusHistory[0].nextStep=secret;
  domain.worldSettings.villagePlan={sites:[{index:domain.projects[0].settlementIndex,site:{x:21,z:37,turns:1}}],
    lots:[{name:secret,x:48,z:48,size:13,kind:'habit'}],plaza:null};
  const {entries}=splitDomain(domain);
  store.claim(session,{generation:0});
  const h=store.head(session.user);
  store.commit(session,{requestId:crypto.randomUUID(),epoch:h.epoch,execution:h.execution,
    changes:Object.entries(entries).map(([key,canonical])=>({key,canonical,before:null}))});
  return domain;
}

test('villages are opt-in, per pair and stripped of personal and imported data',async t=>{
  const {store,a,b,call}=await setup(t);
  const path='friends/village/'+a.id;
  await call('bad',path,null,401);
  await b.api(path,null,403);
  const secret='private text never sent';
  putHistory(store,a.s,store.clock()-60001,1,secret);
  await a.api('friends/village',{id:b.id,visit:true,build:false});
  const snapshot=await b.api(path);
  assert.equal(snapshot.plots[0].blueprint,'builtin-small-workshop');
  assert.deepEqual(snapshot.plots[0].site,{x:21,z:37,turns:1});
  assert.doesNotMatch(JSON.stringify(snapshot),/hidden|private/);
  assert.equal((await b.api('friends/summary')).friends[0].village.canVisit,true);
  assert.equal(store.friends(b.s,{summary:true})[0].village,undefined);
  const row=store.db.prepare("SELECT * FROM sync_entries WHERE key LIKE 'projects/%' AND user=?").get(a.id);
  const imported=JSON.parse(row.canonical);
  imported.value.importedBlueprint={$asset:sha('secret')};
  imported.value.blueprintId='builtin-private-xyz';
  store.db.prepare('UPDATE sync_entries SET canonical=? WHERE key=? AND user=?').run(canonical(imported),row.key,a.id);
  assert.equal((await b.api(path)).plots[0].blueprint,null);
  await a.api('friends/village',{id:b.id,visit:false,build:false});
  await b.api(path,null,403);
  await a.api('friends/village',{id:b.id,visit:true,build:true});
  store.updateAccount(a.s,{friendsEnabled:false});
  await b.api(path,null,404);
  store.updateAccount(a.s,{friendsEnabled:true});
  await b.api(path,null,403);
});

test('a shared village identifies only the exact bundled snapshot, never a custom import with the same id',async t=>{
  const {store,a,b}=await setup(t);
  const id='builtin-local-bottle-sakura-pond';
  const archive=readApk(fileURLToPath(new URL('../../../apps/native-android/ci-assets/local-blueprints.zip',import.meta.url)));
  const portable=JSON.parse(archive.read('packages/voxel/src/local-blueprints/buildings/'+id+'.json'));
  // Mirror the actual Android portable snapshot, not the raw asset file digest.
  for(const v of portable.voxels) v.stage=v.buildOrder<1800?'foundation':v.buildOrder<3800?'frame':
    v.buildOrder<6500?'walls':v.buildOrder<8800?'roof':'details';
  const domain=structuredClone(putHistory(store,a.s,store.clock()-60001,1,'private owner note'));
  const project=domain.projects[0];
  const path='friends/village/'+a.id;
  const save=()=>{
    const {entries,assets}=splitDomain(domain);
    for(const [key,body] of Object.entries(assets)) store.putAsset(a.s,key,Buffer.from(body));
    store.replace(a.s,{revision:store.head(a.id).revision,entries,requestId:crypto.randomUUID()});
  };
  project.blueprintId=id;
  project.importedBlueprint=portable;
  save();
  await b.api(path,null,403);
  await a.api('friends/village',{id:b.id,visit:true,build:false});
  const snapshot=await b.api(path);
  assert.equal(snapshot.plots[0].blueprint,id);
  assert.doesNotMatch(JSON.stringify(snapshot),/private|voxels|asset|title|hidden/);
  project.importedBlueprint.title='private name';
  save();
  assert.equal((await b.api(path)).plots[0].blueprint,null);
  project.importedBlueprint=null;
  save();
  assert.equal((await b.api(path)).plots[0].blueprint,null);
  project.blueprintId='builtin-question-mark';
  save();
  assert.equal((await b.api(path)).plots[0].blueprint,'builtin-question-mark');
  await a.api('friends/village',{id:b.id,visit:false,build:false});
  await b.api(path,null,403);
});

test('extended villagePlan with elevation, roadNodes, presets and terrainEdits commits cleanly',async t=>{
  const {store,a,b}=await setup(t);
  const start=store.clock()-60001;
  const domain=structuredClone(putHistory(store,a.s,start,1,'secret lot name'));
  domain.worldSettings.villagePlan={
    sites:[{index:domain.projects[0].settlementIndex,site:{x:18,z:22,turns:2,elevation:4}}],
    lots:[{name:'secret lot name',x:44,z:-24,size:21,kind:'any'}],
    plaza:{x:0,z:0},
    layoutPreset:'courtyard',
    roadStyle:'boardwalk',
    roadNodes:[{x:20,z:-12,kind:'plaza'},{x:-16,z:18,kind:'junction'}],
    terrainEdits:[
      {kind:'raise',x:14,z:14,radius:8,delta:4},
      {kind:'water',x:-10,z:-10,radius:6,delta:-3,points:[{x:-10,z:-10},{x:4,z:-12}]},
      {kind:'paint',x:0,z:18,radius:6,material:'sand'},
    ],
  };
  const {entries}=splitDomain(domain);
  const h=store.head(a.id);
  store.replace(a.s,{revision:h.revision,entries,requestId:crypto.randomUUID()});
  await a.api('friends/village',{id:b.id,visit:true,build:false});
  const snapshot=await b.api('friends/village/'+a.id);
  assert.deepEqual(snapshot.plots[0].site,{x:18,z:22,turns:2});
  const modern = await b.api('friends/village/'+a.id,null,200,{'X-Blockcolc-Settlement':'1','X-Blockcolc-Sandbox':'2'});
  assert.deepEqual(modern.plots[0].site,{x:18,z:22,turns:2,elevation:4});
  assert.doesNotMatch(JSON.stringify(snapshot),/secret lot name/);
});

test('preview-only client changes a single pair without touching unrelated grants or default sharing',async t=>{
  const {store,a,b,user}=await setup(t);
  const c=await user('coast');
  await a.api('friends/invite',{code:store.account(c.id).friendCode});
  await c.api('friends/respond',{id:a.id,action:'accept'});
  const pair=(x,y,visit,build)=>x.api('friends/village',{id:y.id,visit,build});
  const summary=async (x,y)=>(await x.api('friends/summary')).friends.find(f=>f.id===y.id).village;
  for(const peer of [b,c]){
    await pair(a,peer,true,true);
    await pair(peer,a,true,true);
  }
  const untouched=await summary(a,c);
  assert.deepEqual(untouched,{visit:true,canVisit:true,build:true,invited:true,progress:0});
  const preferences={...store.account(a.id).sharing,status:true};
  store.updateAccount(a.s,{sharing:preferences});
  store.updateAccount(a.s,{sharing:{...preferences,status:false}});
  assert.equal(store.account(a.id).friendsEnabled,true);
  assert.deepEqual(await summary(a,b),untouched);
  assert.deepEqual(await summary(a,c),untouched);
  await b.api('friends/village/'+a.id);
  assert.deepEqual(await summary(a,b),untouched);
  // This is the only write made by a new client when disabling B's preview.
  await pair(a,b,false,false);
  await b.api('friends/village/'+a.id,null,403);
  await a.api('friends/village/'+b.id);
  assert.deepEqual(await summary(a,b),{visit:false,canVisit:true,build:false,invited:true});
  assert.deepEqual(await summary(b,a),{visit:true,canVisit:false,build:true,invited:false});
  assert.deepEqual(await summary(a,c),untouched);
  assert.deepEqual(await summary(c,a),untouched);
  await c.api('friends/village/'+a.id);
  await pair(a,b,true,false);
  await b.api('friends/village/'+a.id);
  assert.deepEqual(await summary(a,b),{visit:true,canVisit:true,build:false,invited:true});
  assert.deepEqual(await summary(a,c),untouched);
  assert.equal(store.account(a.id).sharing.status,false);
});

test('shared building starts on mutual acceptance, credits unique time and resets on revoke',async t=>{
  const {store,a,b,tick}=await setup(t);
  const invite=(x,y,build)=>x.api('friends/village',{id:y.id,visit:false,build});
  const progress=async who=>(await who.api('friends/summary')).friends[0].village.progress;
  await invite(a,b,true);
  assert.equal(await progress(b),undefined);
  tick(10000);
  await invite(b,a,true);
  const start=store.clock();
  tick(151*60000);
  putHistory(store,a.s,start,150,'alpha');
  putHistory(store,b.s,start,150,'beta');
  for(const user of [a,b,a]) assert.equal(await progress(user),10000);
  await invite(a,b,true);
  assert.equal(await progress(a),10000);
  await invite(b,a,false);
  assert.equal(await progress(a),undefined);
  await invite(b,a,true);
  assert.equal(await progress(b),0);
  store.relation(b.s,a.id,'remove');
  assert.equal(store.db.prepare('SELECT count(*) AS n FROM village_grants').get().n,0);
  await a.api('friends/village',{id:b.id,visit:true,build:true},404);
});

const submission = () => ({
  permission:'original-apache-2.0-v1', credit:'artist',
  blueprint:{schemaVersion:1,id:'private/path',title:'Lodge',bounds:{minX:-5,maxX:-5,minY:5,maxY:5,minZ:0,maxZ:0},
    voxels:[{x:-5,y:5,z:0,materialId:'wood',stage:'foundation',buildOrder:0}]},
});
test('moderator-only queue validates, deduplicates, enforces ownership, withdrawal and retention',async t=>{
  const {store,a,b,tick,call}=await setup(t);
  const path='blueprints/submissions';
  await call('bad',path,null,401);
  await a.api(path,{...submission(),permission:''},400);
  const invalid=submission();
  invalid.blueprint.voxels.push({...invalid.blueprint.voxels[0]});
  await a.api(path,invalid,400);
  const {item}=await a.api(path,submission());
  assert.equal(item.state,'pending');
  assert.equal((await a.api(path,submission())).duplicate,true);
  assert.deepEqual((await b.api(path)).items,[]);
  assert.equal((await a.api(path)).items[0].payload,undefined);
  await b.api('blueprints/withdraw',{id:item.id},409);
  await b.api(path+'/'+item.id,null,404);
  const queue=store.submissions;
  assert.equal(queue.pending().length,1);
  const {blueprint}=queue.readForReview(item.id);
  assert.equal(blueprint.bounds.minX,0);
  assert.equal(blueprint.voxels[0].y,0);
  assert.doesNotMatch(JSON.stringify(blueprint),/private/);
  await a.api('blueprints/withdraw',{id:item.id});
  assert.throws(()=>queue.readForReview(item.id));
  const next=await a.api(path,submission());
  queue.decide(next.item.id,'v3.3.0-beta.1');
  await a.api('blueprints/withdraw',{id:next.item.id},409);
  assert.equal((await a.api(path)).items.find(row=>row.id===next.item.id).release,'v3.3.0-beta.1');
  const second=await b.api(path,submission());
  tick(90*86400000-1);
  assert.equal(queue.pending().length,1);
  tick(1);
  const login=await store.login({username:'ocean',password:'fictional testing login',deviceId:'device_ocean123456789',deviceName:'test'});
  assert.equal((await call(login.token,path)).items[0].state,'expired');
  assert.equal(queue.pending().length,0);
  assert.throws(()=>queue.readForReview(second.item.id));
  assert.throws(()=>queue.decide(second.item.id,'v3.3.0-beta.1'));
  const third=await call(login.token,path,submission());
  tick(90*86400000);
  assert.equal(queue.pending().length,0);
  assert.equal(store.db.prepare('SELECT payload FROM blueprint_submissions WHERE id=?').get(third.item.id).payload,null);
  tick(30*86400000);
  assert.deepEqual(queue.list(b.id).items,[]);
});

test('local review CLI exports once, records the chosen version and can reject privately',async t=>{
  const {dir,store,a,b}=await setup(t);
  const path='blueprints/submissions';
  const { item } = await a.api(path,submission());
  const program=fileURLToPath(new URL('../src/review-blueprints.mjs',import.meta.url));
  const run=(...args)=>spawnSync(process.execPath,[program,...args],{
    encoding:'utf8', env:{...process.env,BLOCKCOLC_CLOUD_DATA:dir},timeout:15000,
  });
  function review(...args) {
    const result=run(...args);
    assert.equal(result.status,0,result.stderr);
    return JSON.parse(result.stdout);
  }
  assert.deepEqual(review('list').map(x=>x.id),[item.id]);
  const output=join(dir,'selected blueprint.json');
  assert.equal(review('export',item.id,output).permission,'original-apache-2.0-v1');
  const original=readFileSync(output,'utf8');
  assert.deepEqual(JSON.parse(original),store.submissions.readForReview(item.id).blueprint);
  assert.notEqual(run('export',item.id,output).status,0);
  assert.equal(readFileSync(output,'utf8'),original);
  assert.notEqual(run('select',item.id,'unreviewed').status,0);
  review('select',item.id,'v3.3.0-beta.1');
  assert.equal((await a.api(path)).items[0].release,'v3.3.0-beta.1');
  const other=await b.api(path,submission());
  review('reject',other.item.id);
  assert.equal((await b.api(path)).items[0].state,'rejected');
  assert.equal(store.db.prepare('SELECT payload FROM blueprint_submissions WHERE id=?').get(other.item.id).payload,null);
  assert.deepEqual(review('list'),[]);
});

test('old sync readers remain usable until a settlement extension is actually saved', async t=>{
  const {store,a,b}=await setup(t);
  await a.api('sync/pull',{known:{}});
  putHistory(store,a.s,store.clock()-60001,1,'only visible in the backup');
  const caps={'X-Blockcolc-Settlement':'1'};
  for(const [route,input] of [['sync/pull',{known:{}}],['workspace',null],['workspace/replace',{}],['sync/commit',{}]]) {
    assert.match(JSON.stringify(await a.api(route,input,409)),/CLIENT_UPDATE_REQUIRED/);
  }
  assert.match(JSON.stringify(await a.api('sync/pull',{known:{}},200,caps)),/only visible in the backup/);
  await b.api('sync/pull',{known:{}});
  await a.api('sync/head');
  const h=store.head(a.id);
  store.capture(a.id,'2026-12-12');
  const restore={revision:h.revision,requestId:crypto.randomUUID()};
  assert.throws(()=>store.restore(a.s,restore,{settlements:false}), e=>e.code==='CLIENT_UPDATE_REQUIRED');
  store.restore(a.s,restore,{settlements:true});
  const restored=store.entries(a.id);
  assert.equal(JSON.parse(restored['$/worldSettings']).villagePlan.sites[0].site.turns,1);
  assert.equal(JSON.parse(restored['focusHistory/private-id']).value.nextStep,'only visible in the backup');
});
