import test from 'node:test';
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { mkdirSync, mkdtempSync, realpathSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';
import { CloudStore } from '../src/store.mjs';
import { createCloudHandler, createCloudServer } from '../src/server.mjs';
import { createInitialState, execute } from '../build/domain.mjs';
import { assembleDomain, canonical, sha, splitDomain } from '../src/wire.mjs';
import { focusEntry } from '../src/sync-v2.mjs';
import { worldSettingsKey as W } from '../src/settlement-compat.mjs';

const basic = { sites: [{index: 0, site: {x: 7, z: 9, turns: 1}}], lots: [], plaza: null };
const expanded = { sites: [{index: 0, site: {x: 7, z: 9, turns: 1, elevation: 3}}],
  lots: [], plaza: null, layoutPreset: 'waterfront', roadStyle: 'boardwalk',
  roadNodes: [{x: 16, z: 20, kind: 'junction'}],
  terrainEdits: [{kind: 'raise', x: -6, z: 15, radius: 5, delta: 2}] };

async function fixture(t) {
  const root = mkdtempSync(join(tmpdir(), 'blockcolc-sandbox-compat-'));
  const store = new CloudStore(root);
  const servers = [];
  t.after(async () => {
    for (const server of servers) await new Promise(resolve => server.close(resolve));
    store.close();
    const path = realpathSync(root), prefix = realpathSync(tmpdir()) + sep + 'blockcolc-sandbox-compat-';
    assert.ok(path.toLowerCase().startsWith(prefix.toLowerCase()));
    rmSync(path, {recursive: true, force: true});
  });
  const user = await store.register({username:'sandbox_owner', name:'Synthetic test', password:'synthetic passphrase', timeZone:'UTC',
    deviceId:'sandbox-test-device', deviceName:'synthetic'});
  const session = store.authenticate(user.token);
  store.claim(session, {generation:0});
  async function serve(sandboxSyncEnabled) {
    const handler = createCloudHandler(store, {sandboxSyncEnabled});
    const server = createCloudServer(store,{handler});
    servers.push(server);
    await new Promise(resolve => server.listen(0,'127.0.0.1',resolve));
    return async function call(path, input, {version=1, status=200}={}) {
      const headers = {Authorization:'Bearer '+user.token, 'Content-Type':'application/json', 'X-Blockcolc-Focus-Credits':'1'};
      if(version>=1) headers['X-Blockcolc-Settlement']='1';
      if(version===2) headers['X-Blockcolc-Sandbox']='2';
      const res = await fetch('http://127.0.0.1:'+server.address().port+'/v1/'+path,
        {headers, method:input==null?'GET':'POST', body:input==null?undefined:JSON.stringify(input)});
      const body = await res.json();
      assert.equal(res.status,status,JSON.stringify(body));
      return body;
    };
  }
  const call = await serve(true);
  let domain = createInitialState();
  const at=Date.parse('2026-12-10T14:00:00Z');
  const run=(cmd,when)=>{
    const r=execute(domain,cmd,{now:()=>new Date(when)});
    assert.equal(r.ok,true,JSON.stringify(r.error));domain=r.state;
  };
  run({type:'CreateProject',projectId:'compat-project',title:'Before sandbox',blueprintId:'builtin-small-workshop',
    subtasks:[{id:'compat-subtask',title:'Synthetic'}]},at-1);
  run({type:'StartFocus',projectId:'compat-project',sessionId:'compat-focus',subtaskId:'compat-subtask',plannedDurationMs:60000},at);
  run({type:'CompleteFocus'},at+60000);
  const {entries} = splitDomain(domain);
  const settings = JSON.parse(entries[W]);
  const wire = plan => canonical({...settings,...(plan==null ? {} : {villagePlan:plan})});
  const request = (head, changes, known=head.packages) =>
    ({requestId:randomUUID(),epoch:head.epoch,execution:head.execution.generation,knownEpoch:head.epoch,known,changes});
  const seed = async (version = 16) => {
    const head = await call('sync/head');
    const initial = {...entries,[W]:wire(basic)};
    if (version === 15) {
      initial['$/schemaVersion'] = '15';
      delete initial['$/countdown'];
    }
    return call('sync/commit',request(head,Object.entries(initial)
      .map(([key,canonical])=>({key,canonical,before:null}))));
  };
  const upgrade = async () => {
    const head = await call('sync/head',null,{version:2});
    assert.equal(head.settlementSandboxVersion,2);
    return call('sync/commit',request(head,[{key:W,canonical:wire(expanded),before:sha(wire(basic))}]),{version:2});
  };
  return {root,store,call,serve,wire,seed,upgrade,request,user:session.user};
}
const rows = res => Object.assign({}, ...Object.values(res.delta).map(p=>p.entries));
const layout = entries => JSON.parse(entries[W]).villagePlan;
function verifyPackages(head,entries) {
  for(const [name,p] of Object.entries(head.packages)) {
    const hash=sha(Object.keys(entries).sort().filter(key=>(focusEntry(key)?'focus':'building')===name)
      .map(key=>canonical([key,sha(entries[key])])+'\n').join(''));
    assert.equal(p.hash,hash,name);
  }
}

test('v1 legacy and v2 sandbox views round-trip the same workspace, with view-correct hashes', async t => {
  const {call,seed,upgrade}=await fixture(t);
  const seeded=(await seed()).state;
  const advanced=(await upgrade()).state;
  const legacy=await call('sync/pull',{known:{}});
  const modern=await call('sync/pull',{known:{}},{version:2});
  assert.deepEqual(layout(rows(legacy)),basic);
  assert.deepEqual(layout(rows(modern)),expanded);
  const facts=assembleDomain(rows(legacy),()=>{throw new Error('Unexpected asset');});
  assert.equal(facts.projects[0].id,'compat-project');
  assert.equal(facts.focusHistory[0].id,'compat-focus');
  verifyPackages(legacy,rows(legacy));
  verifyPackages(modern,rows(modern));
  assert.equal(legacy.packages.building.revision,modern.packages.building.revision);
  assert.notEqual(legacy.packages.building.hash,modern.packages.building.hash);
  assert.equal(advanced.packages.focus.hash,seeded.packages.focus.hash);
  const delta=await call('sync/pull',{known:seeded.packages,epoch:seeded.epoch});
  assert.equal(delta.delta.building.snapshot,false);
  assert.deepEqual(layout(rows(delta)),basic);
  assert.deepEqual((await call('sync/pull',{known:legacy.packages,epoch:legacy.epoch})).delta,{});
  assert.deepEqual(layout((await call('workspace')).entries),basic);
});

test('legacy task and plot writes preserve full sandbox, concurrent conflicts and replay stay in legacy shape', async t => {
  const {call,seed,upgrade,wire,request}=await fixture(t);
  await seed(); await upgrade();
  const legacy=await call('sync/pull',{known:{}}), old=rows(legacy);
  const projectKey='projects/compat-project';
  const job=JSON.parse(old[projectKey]);job.value.title='Touched from the old client';
  const moved=structuredClone(basic);moved.sites[0].site.x=11;moved.plaza={x:23,z:19};
  const change=request(legacy,[
    {key:projectKey,canonical:canonical(job),before:sha(old[projectKey])},
    {key:W,canonical:wire(moved),before:sha(old[W])},
  ]);
  const saved=await call('sync/commit',change);
  assert.deepEqual(saved.winners,{});
  assert.equal(layout(rows(saved.state)).sites[0].site.elevation,undefined);
  assert.equal((await call('sync/commit',change)).revision,saved.revision);
  const fresh=rows(await call('sync/pull',{known:{}},{version:2}));
  assert.equal(JSON.parse(fresh[projectKey]).value.title,'Touched from the old client');
  assert.equal(layout(fresh).sites[0].site.x,11);
  assert.equal(layout(fresh).sites[0].site.elevation,3);
  assert.deepEqual(layout(fresh).terrainEdits,expanded.terrainEdits);
  assert.deepEqual(layout(fresh).roadNodes,expanded.roadNodes);
  assert.deepEqual(layout(fresh).plaza,moved.plaza);
  const conflict=request(legacy,[{key:W,canonical:wire({...basic,plaza:{x:25,z:25}}),before:sha(old[W])}]);
  const lost=await call('sync/commit',conflict);
  assert.deepEqual(layout(lost.winners),moved);
  assert.equal(lost.revision,saved.revision);
});

test('legacy devices cannot replace the world or remove an elevated site, and failures do not commit', async t => {
  const {call,seed,upgrade,wire,request}=await fixture(t);
  await seed();await upgrade();
  const head=await call('sync/head');
  const candidate=JSON.parse(wire(basic));candidate.worldSeed='different geometry';
  for (const value of [canonical(candidate),wire({...basic,sites:[]}),wire(null),wire(expanded)]) {
    const denied=await call('sync/commit',request(head,[{key:W,canonical:value,before:sha(wire(basic))}]),{status:409});
    assert.equal(denied.error,'CLIENT_UPDATE_REQUIRED');
    assert.equal((await call('sync/head')).revision,head.revision);
  }
  assert.deepEqual(layout(rows(await call('sync/pull',{known:{}},{version:2}))),expanded);
});

test('older archive restores remain usable; modern backup/restore preserves full sandbox, old restore preserves hidden details', async t => {
  const {call,seed,upgrade,wire,request}=await fixture(t);
  await seed();
  await call('backup/capture',{});
  let old=await call('sync/head');
  await call('backup/restore',{revision:old.revision,requestId:randomUUID()});
  assert.deepEqual(layout(rows(await call('sync/pull',{known:{}}))),basic);
  await upgrade();
  await call('backup/capture',{},{version:2});
  const modern=await call('sync/head',null,{version:2});
  const changed={...expanded,roadStyle:'slate'};
  await call('sync/commit',request(modern,[{key:W,canonical:wire(changed),before:sha(wire(expanded))}]),{version:2});
  old=await call('sync/head');
  await call('backup/restore',{revision:old.revision,requestId:randomUUID()});
  assert.deepEqual(layout(rows(await call('sync/pull',{known:{}},{version:2}))),changed);
  const next=await call('sync/head',null,{version:2});
  await call('backup/restore',{revision:next.revision,requestId:randomUUID()},{version:2});
  assert.deepEqual(layout(rows(await call('sync/pull',{known:{}},{version:2}))),expanded);
});

test('legacy whole-workspace replacement preserves sandbox and the response is idempotent', async t => {
  const {call,seed,upgrade}=await fixture(t);
  await seed();await upgrade();
  const source=await call('workspace');
  const input={revision:source.revision,requestId:randomUUID(),entries:source.entries};
  const replaced=await call('workspace/replace',input);
  assert.deepEqual(replaced,await call('workspace/replace',input));
  assert.deepEqual(layout(replaced.entries),basic);
  assert.deepEqual(layout((await call('workspace',null,{version:2})).entries),expanded);
});

test('rollback freeze serves legacy shape without changing or exposing stored sandbox', async t => {
  const {call,serve,seed,upgrade,wire,request}=await fixture(t);
  await seed();await upgrade();
  const frozen=await serve(false);
  const state=await frozen('sync/head',null,{version:2});
  assert.equal(state.settlementSandboxVersion,0);
  const loaded=await frozen('sync/pull',{known:{}},{version:2});
  assert.deepEqual(layout(rows(loaded)),basic);
  verifyPackages(loaded,rows(loaded));
  assert.equal((await frozen('sync/commit',request(state,[{key:W,canonical:wire(expanded),before:sha(wire(basic))}]),
    {version:2,status:409})).error,'CLIENT_UPDATE_REQUIRED');
  assert.deepEqual(layout(rows(await call('sync/pull',{known:{}},{version:2}))),expanded);
});

test('code-only rollback accepts legacy data but fences old readers if a backup contains a sandbox', async t => {
  const {root,call,seed,upgrade,wire,request}=await fixture(t);
  const target=join(root,'legacy-artifact');
  mkdirSync(join(target,'src'),{recursive:true});
  writeFileSync(join(target,'src/main.mjs'),'// Rollback target marker only\n');
  const manifest=join(target,'src/workspace-formats.json');
  const capabilities={supportedMigrations:[0,2,3],settlementExtensions:1,durationConstruction:1};
  writeFileSync(manifest,JSON.stringify(capabilities));
  const check=()=>spawnSync(process.execPath,
    [fileURLToPath(new URL('../src/check-rollback.mjs',import.meta.url)),join(root,'cloud.db'),target],
    {encoding:'utf8'});
  await seed(15);
  assert.equal(check().status,0);
  await upgrade();
  await call('backup/capture',{},{version:2});
  const h=await call('sync/head',null,{version:2});
  await call('sync/commit',request(h,[{key:W,canonical:wire(basic),before:sha(wire(expanded))}]),{version:2});
  assert.deepEqual(layout(rows(await call('sync/pull',{known:{}},{version:2}))),basic);
  const rejected=check();
  assert.equal(rejected.status,1);
  assert.match(rejected.stderr,/cannot preserve advanced sandbox data/);
  writeFileSync(manifest,JSON.stringify({...capabilities,settlementSandbox:2}));
  assert.equal(check().status,0);
});
