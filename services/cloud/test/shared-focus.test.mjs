import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { randomUUID } from 'node:crypto';
import { Worker } from 'node:worker_threads';
import { once } from 'node:events';
import { CloudStore } from '../src/store.mjs';
import { createCloudServer } from '../src/server.mjs';
import { assembleDomain, splitDomain, sha } from '../src/wire.mjs';
import { createInitialState, execute } from '../build/domain.mjs';

const minute = 60000;
const startAt = Date.parse('2026-12-18T08:00:00Z');
const usual = {projectId:'workshop',subtaskId:'reading',mode:'ROUNDS',rounds:1,
  focusMs:25*minute,restMs:5*minute,automatic:false};
function order(current, action, values = {}) {
  return {requestId:randomUUID(),epoch:current.epoch,version:current.version,planId:current.planId,
    sessionId:current.sessionId,action,...values};
}
async function setup(t,{enabled = true, resources = 0, history = 0, habit=false, integrity=false}={}) {
  const dir = mkdtempSync(join(tmpdir(),'blockcolc-shared-focus-'));
  let now = startAt;
  const open=()=>new CloudStore(dir,{clock:()=>now});
  let store = open(),server;
  t.after(async()=>{
    if(server?.listening) await new Promise(resolve=>server.close(resolve));
    store.close();
    rmSync(dir,{recursive:true,force:true});
  });
  const user = {username:'localtrial',password:randomUUID()};
  const a=await store.register({...user,name:'Local',timeZone:'UTC',deviceId:'device-phone-00001',deviceName:'Phone'});
  const b=await store.login({...user,deviceId:'device-tablet-0002',deviceName:'iPad'});
  const phone=store.authenticate(a.token),pad=store.authenticate(b.token);
  let state=createInitialState('UTC');
  function apply(command,when) {
    const result=execute(state,command,{now:()=>new Date(when)});
    assert.ok(result.ok,JSON.stringify(result.error));
    state=result.state;
  }
  apply({type:'CreateProject',projectId:usual.projectId,title:'海边书屋',blueprintId:'cottage',
    subtasks:[{id:usual.subtaskId,title:'整理读书笔记'},{id:'second',title:'习题'}]},now-(history+1)*30*minute);
  for(let i=history;i>0;i--){
    const from=now-i*30*minute;
    apply({type:'StartFocus',sessionId:'old-'+i,projectId:usual.projectId,subtaskId:usual.subtaskId,plannedDurationMs:25*minute},from);
    apply({type:'CompleteFocus'},from+25*minute);
  }
  for(let index=0;index<resources;index++) {
    const id='import-'+index;
    const voxels=Array.from({length:4096},(_,i)=>({x:i%16,y:Math.floor(i/256),z:Math.floor(i/16)%16,
      materialId:'stone',stage:'foundation',buildOrder:i+1}));
    const blueprint={schemaVersion:1,id,title:id,bounds:{minX:0,maxX:15,minY:0,maxY:15,minZ:0,maxZ:15},voxels};
    state.buildingBlueprintResources.push({id,displayName:id,blueprint,importedAt:'2026-11-15T10:00:00.000Z'});
  }
  if(habit)apply({type:'CreateHabitProject',projectId:'habit',title:'散步',blueprintId:'cottage',targetRounds:10},now);
  if(integrity)apply({type:'ConfigureFocusIntegrity',enabled:true,maxEffectiveExcursions:1,excursionThresholdSeconds:2},now);
  const {entries,assets}=splitDomain(state);
  for(const [key,value] of Object.entries(assets))store.putAsset(phone,key,Buffer.from(value));
  store.replace(phone,{revision:0,entries,requestId:randomUUID()});
  function enable(){
    const base=store.sync.head(phone);
    return store.sharedFocus.enable(phone,{epoch:base.epoch,revision:base.revision});
  }
  if(enabled)enable();
  const current=(s=phone)=>store.sharedFocus.current(s);
  const send=(s,request)=>store.sharedFocus.command(s,request);
  const begin=(s=phone,spec={})=>send(s,order(current(s),'start',{spec:{...usual,...spec}})).current;
  const read=()=>assembleDomain(store.entries(phone.user),key=>store.asset(phone.user,key));
  const http=async()=>{
    server=createCloudServer(store);
    await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
    return async (device,path,body,options={})=>{
      const token=device===phone?a.token:b.token;
      const res=await fetch('http://127.0.0.1:'+server.address().port+'/v1/'+path,{
        method:body?'POST':'GET',headers:{authorization:'Bearer '+token,'content-type':'application/json',
          'x-blockcolc-settlement':'1','x-blockcolc-sandbox':'2','x-blockcolc-shared-focus':'1'},
        ...(body?{body:JSON.stringify(body)}:{}),...options});
      return {status:res.status,value:await res.json()};
    };
  };
  return {get store(){return store},phone,pad,enable,current,begin,read,send,http,
    tick:ms=>{now+=ms},now:()=>now,reopen:()=>{store.close();store=open()}};
}

test('same account on two HTTP clients: cold open, remote cancel, next start and stale retries',async t=>{
  const f=await setup(t);
  const {phone,pad}=f,call=await f.http();
  const get=async device=>(await call(device,'focus/current')).value;
  const send=async(device,body)=>{
    const reply=await call(device,'focus/command',body);
    assert.equal(reply.status,200,JSON.stringify(reply.value));
    return reply.value;
  };
  const idle=await get(pad);
  assert.equal(idle.phase,'idle');
  const action=order(idle,'start',{spec:usual});
  const begun=await send(phone,action);
  assert.equal(begun.outcome,'applied');
  assert.equal(begun.current.phase,'focus');
  f.tick(2*minute);
  const fromPad=await get(pad);
  assert.equal(fromPad.planId,begun.current.planId);
  assert.equal(fromPad.taskTitle,'整理读书笔记');
  assert.equal(fromPad.endsAt-fromPad.serverTime,23*minute);
  assert.equal(fromPad.origin,phone.device);
  const delayed=order(begun.current,'cancel');
  const cancel=order(fromPad,'cancel');
  const cancelled=await send(pad,cancel);
  assert.equal(cancelled.current.phase,'idle');
  assert.equal(f.store.head(phone.user).owner,null);
  assert.equal((await get(phone)).phase,'idle');
  assert.equal(f.read().focusHistory[0].status,'interrupted');
  const next=await send(pad,order(cancelled.current,'start',{spec:usual}));
  assert.notEqual(next.current.planId,fromPad.planId);
  assert.equal(next.current.origin,pad.device);
  for(const [client,request,expected] of [[phone,delayed,'stale'],[pad,cancel,'replayed'],[phone,action,'replayed']]){
    const reply=await send(client,request);
    assert.equal(reply.outcome,expected);
    assert.equal(reply.current.planId,next.current.planId);
  }
  assert.equal(f.read().focusHistory.length,1);
  assert.equal(f.read().activeFocusSession.id,next.current.sessionId);
  assert.equal((await call(phone,'focus/command',{...action,spec:{...usual,rounds:2}})).value.error,'REQUEST_ID_REUSED');
});

test('100 simultaneous starts choose a single plan even when tasks differ',async t=>{
  const f=await setup(t);
  const {phone,pad}=f;
  const workers=[phone,pad].map(device=>new Worker(new URL('./helpers/shared-racer.mjs',import.meta.url),
    {workerData:{directory:f.store.directory,device,now:f.now()}}));
  try {
    await Promise.all(workers.map(worker=>once(worker,'message')));
    for(let i=0;i<100;i++){
      const idle=f.current();
      const attempts=workers.map(async (worker,index)=>{
        const spec=index===0?usual:{...usual,subtaskId:'second'};
        const reply=once(worker,'message');
        worker.postMessage({command:order(idle,'start',{spec}),now:f.now()});
        return (await reply)[0];
      });
      const result=await Promise.all(attempts);
      assert.deepEqual(result.map(r=>r.outcome).sort(),['applied','stale']);
      assert.deepEqual(result[0].current,result[1].current);
      const winner=result.findIndex(r=>r.outcome==='applied');
      const agreed=result[0].current;
      assert.equal(agreed.taskTitle,winner===0?'整理读书笔记':'习题');
      f.tick(1000);
      assert.equal(f.send(winner===0?pad:phone,order(agreed,'cancel')).current.phase,'idle');
    }
  } finally {
    await Promise.all(workers.map(async worker=>{
      if(worker.threadId===-1)return;
      const done=once(worker,'exit');
      worker.postMessage(null);
      await done;
    }));
  }
  assert.equal(f.read().focusHistory.length,100);
});

test('an unenrolled account stays legacy; enrolled accounts fence stale writers, revoked sessions and replaced epochs',async t=>{
  const f=await setup(t,{enabled:false});
  const {store,phone,pad}=f;
  assert.equal(store.sync.head(phone).sharedFocusVersion,undefined);
  assert.throws(()=>f.current(),{code:'SHARED_FOCUS_DISABLED'});
  store.claim(phone,{generation:store.sync.head(phone).execution.generation});
  const old=store.sync.head(phone);
  f.enable();
  const head=store.sync.head(phone);
  assert.equal(head.sharedFocusVersion,1);
  assert.equal(head.claimable,false);
  assert.equal(head.execution.owner,null);
  assert.throws(()=>store.claim(phone,{generation:head.execution.generation,takeover:true}),{code:'SHARED_FOCUS_REQUIRED'});
  const previous=f.current();
  const active=f.begin();
  assert.throws(()=>store.commit(phone,{requestId:randomUUID(),execution:old.execution.generation,epoch:old.epoch,
    changes:[{key:'$/activeFocusSession',canonical:'null',before:sha('null')}]},{protocol2:true}),{code:'SHARED_FOCUS_REQUIRED'});
  const late=order(active,'cancel');
  store.revokeDevice(phone,pad.device);
  assert.throws(()=>f.send(pad,late),{code:'UNAUTHORIZED'});
  assert.throws(()=>f.current(pad),{code:'UNAUTHORIZED'});
  assert.equal(f.current().planId,active.planId);
  f.send(phone,late);
  const entries=store.entries(phone.user);
  store.replace(phone,{revision:store.head(phone.user).revision,entries,requestId:randomUUID()},{sharedFocus:true});
  assert.notEqual(previous.epoch,f.current().epoch);
  assert.throws(()=>f.send(phone,order(previous,'start',{spec:usual})),{code:'WORKSPACE_REPLACED'});
  assert.throws(()=>f.send(phone,late),{code:'WORKSPACE_REPLACED'});
});

test('starting, watching and cancelling do not hydrate any of twelve imported blueprints',async t=>{
  const f=await setup(t,{resources:12,history:100});
  const {store,phone,pad}=f;
  const known=store.sync.head(pad);
  const load=store.assets.asset.bind(store.assets);
  let reads=0;
  store.assets.asset=(...args)=>{reads++;return load(...args)};
  const first=f.begin(phone,{mode:'MINIMAL',subtaskId:null,rounds:3,automatic:true});
  const remote=f.current(pad);
  assert.equal(first.planId,remote.planId);
  assert.ok(Buffer.byteLength(JSON.stringify(remote))<1600);
  assert.equal(remote.taskTitle,null);
  const delta=store.sync.pull(pad,{epoch:known.epoch,known:known.packages});
  assert.deepEqual(Object.keys(delta.delta),['focus']);
  assert.deepEqual(Object.keys(delta.delta.focus.entries).sort(),['$/activeFocusSession','@plan']);
  f.tick(minute);
  f.send(pad,order(remote,'cancel',{category:'other'}));
  assert.equal(reads,0);
  assert.equal(f.read().buildingBlueprintResources.length,12);
});

const pooled = (rounds,extra={}) => ({entries:[{projectId:usual.projectId,subtaskId:usual.subtaskId,
  progressBasisPoints:4000,rounds,...extra}],habitAllocations:[]});

test('an unobserved rest survives restart, crosses midnight and catches up exactly once',async t=>{
  const f=await setup(t);
  f.tick(15*60*minute+45*minute);
  const {phone,pad}=f;
  const first=f.begin(phone,{mode:'MINIMAL',subtaskId:null,rounds:3,automatic:true});
  f.tick(27*minute);
  f.reopen();
  const rest=f.current(pad);
  assert.equal(rest.phase,'rest');
  assert.equal(rest.startedAt,first.endsAt);
  assert.equal(rest.endsAt,f.now()+3*minute);
  assert.equal(rest.round,1);
  f.tick(58*minute);
  f.store.sharedFocus.sweep();
  const report=f.current(pad);
  assert.equal(report.phase,'report');
  assert.equal(report.round,3);
  assert.equal(f.read().focusHistory.length,3);
  assert.deepEqual(f.read().focusHistory.map(r=>Date.parse(r.startedAt)),[0,30,60].map(n=>first.startedAt+n*minute));
  const body=order(report,'report',pooled(3,{nextStep:'看第四章'}));
  assert.equal(f.send(pad,body).current.phase,'idle');
  f.reopen();
  assert.equal(f.send(pad,body).outcome,'replayed');
  assert.equal(f.send(phone,order(report,'report',pooled(2))).outcome,'stale');
  const facts=f.read();
  assert.equal(facts.progressReports.length,1);
  assert.equal(facts.progressReports[0].focusSessionIds.length,3);
  assert.equal(facts.focusHistory.at(-1).nextStep,'看第四章');
  assert.equal(facts.focusHistory.reduce((ms,v)=>ms+v.actualDurationMs,0),75*minute);
});

test('ordinary round reports before continuing; cancellation of a marathon keeps only previously completed rounds',async t=>{
  const f=await setup(t);
  const {phone,pad}=f;
  const start=f.begin(pad,{rounds:2,restMs:0,automatic:true});
  f.tick(25*minute);
  const late=f.send(phone,order(start,'cancel',{category:'other'}));
  assert.equal(late.outcome,'stale');
  assert.equal(late.current.phase,'report');
  const next=f.send(phone,order(late.current,'report',{progressBasisPoints:2000})).current;
  assert.equal(next.round,2);
  assert.equal(next.planId,start.planId);
  assert.equal(next.origin,pad.device);
  assert.equal(f.send(pad,order(start,'interrupt')).outcome,'stale');
  f.tick(25*minute);
  const done=f.send(pad,order(f.current(),'report',{progressBasisPoints:3000})).current;
  assert.equal(done.phase,'idle');
  assert.deepEqual(f.read().progressReports.map(r=>r.focusSessionIds.length),[1,1]);
  const marathon=f.begin(phone,{rounds:3,mode:'MARATHON',automatic:true});
  f.tick(31*minute);
  const second=f.current(pad);
  assert.equal(second.round,2);
  assert.throws(()=>f.send(pad,order(second,'cancel')),{code:'CANCELLATION_REASON_REQUIRED'});
  const cancelled=f.send(pad,order(second,'cancel',{category:'other',note:'临时有事'})).current;
  assert.equal(cancelled.phase,'report');
  assert.equal(cancelled.cancelled,true);
  assert.equal(cancelled.completedRounds,1);
  assert.equal(f.send(phone,order(cancelled,'report',pooled(1))).current.phase,'idle');
  assert.deepEqual(f.read().progressReports.at(-1).focusSessionIds,[marathon.sessionId]);
  assert.equal(f.read().focusHistory.at(-1).interruptionNote,'临时有事');
});

test('manual early finish and interruption never auto-start another round; only the origin counts excursions',async t=>{
  const f=await setup(t,{integrity:true});
  const {phone,pad}=f;
  const first=f.begin(phone,{rounds:3,mode:'MINIMAL',subtaskId:null,automatic:true,restMs:0});
  assert.throws(()=>f.send(pad,order(first,'background',{reason:'app-switch'})),{code:'ORIGIN_ONLY'});
  assert.throws(()=>f.send(pad,order(first,'exempt')),{code:'ORIGIN_ONLY'});
  const away=f.send(phone,order(first,'background',{reason:'screen-lock'})).current;
  f.tick(3000);
  const back=f.send(phone,order(away,'foreground')).current;
  assert.equal(back.effectiveExcursions,0);
  const exempt=f.send(phone,order(back,'exempt')).current;
  const exemptBg=f.send(phone,order(exempt,'background',{reason:'app-switch'})).current;
  f.tick(3000);
  const exemptBack=f.send(phone,order(exemptBg,'foreground')).current;
  assert.equal(exemptBack.effectiveExcursions,0);
  const switched=f.send(phone,order(exemptBack,'background',{reason:'app-switch'})).current;
  f.tick(3000);
  const interrupted=f.send(phone,order(switched,'foreground')).current;
  assert.equal(interrupted.phase,'idle');
  assert.equal(interrupted.automatic,false);
  assert.equal(f.read().focusHistory[0].interruptionReason,'app-switch-limit');
  const again=f.begin(pad,{rounds:3,mode:'MINIMAL',subtaskId:null,automatic:true,restMs:0});
  f.tick(minute);
  const early=f.send(phone,order(again,'early')).current;
  assert.equal(early.phase,'ready');
  assert.equal(early.round,2);
  assert.equal(early.automatic,false);
  f.tick(20*minute);
  const mid=f.send(pad,order(early,'resume',{automatic:true})).current;
  f.tick(minute);
  const waiting=f.send(pad,order(mid,'interrupt')).current;
  assert.equal(waiting.phase,'ready');
  assert.equal(waiting.round,2);
  assert.equal(f.read().activeFocusSession,null);
});

test('time-based plans preserve terminal breaks, short final rounds and manual waiting',async t=>{
  const f=await setup(t);
  const {phone,pad}=f;
  const marathon={mode:'MARATHON',automatic:true};
  const first=f.begin(phone,{...marathon,exactEndAt:f.now()+27*minute});
  f.tick(25*minute);
  const rest=f.current();
  assert.equal(rest.phase,'rest');
  assert.equal(rest.terminalRest,true);
  assert.equal(rest.endsAt,first.exactEndAt);
  f.tick(2*minute);
  assert.equal(f.send(pad,order(f.current(),'report',pooled(1))).current.phase,'idle');
  f.begin(pad,{...marathon,rounds:2,exactEndAt:f.now()+32*minute});
  f.tick(32*minute);
  const report=f.current();
  assert.equal(report.phase,'report');
  assert.equal(f.read().focusHistory.at(-1).actualDurationMs,2*minute);
  assert.equal(f.send(phone,order(report,'report',pooled(2))).current.phase,'idle');
  f.begin(phone,{...marathon,rounds:2,automatic:false,exactEndAt:f.now()+45*minute});
  f.tick(31*minute);
  assert.equal(f.current().phase,'ready');
  f.tick(14*minute);
  assert.equal(f.current().phase,'report');
  assert.equal(f.current().completedRounds,1);
});

test('extra time rounds at half, keeps the unrounded tail and records actual elapsed time',async t=>{
  const f=await setup(t);
  const {phone,pad}=f;
  for(const tail of [0,4,12.5,14,37.5]){
    const before=f.read().focusHistory.length;
    f.begin(phone,{mode:'MINIMAL',subtaskId:null,extendAfterPlan:true});
    f.tick((25+tail)*minute);
    const current=f.current(pad);
    assert.equal(current.phase,'extension');
    const final=f.send(pad,order(current,'finishExtension')).current;
    const rounds=1+Math.round(tail/25);
    assert.equal(final.extensionRounds,rounds-1);
    assert.equal(final.phase,'report');
    assert.equal(f.send(phone,order(final,'report',pooled(rounds))).current.phase,'idle');
    const facts=f.read();
    assert.equal(facts.progressReports.at(-1).focusSessionIds.length,rounds);
    const history=facts.focusHistory.slice(before);
    assert.equal(history.reduce((ms,r)=>ms+r.actualDurationMs,0),(25+tail)*minute);
    assert.ok(history.every(row=>row.settledAt));
  }
});

test('habit rounds build once without reporting when both devices wake at the same deadline',async t=>{
  const f=await setup(t,{habit:true});
  const {phone,pad}=f;
  const begun=f.begin(pad,{projectId:'habit',subtaskId:null,automatic:true,rounds:10,restMs:0,focusMs:minute});
  assert.equal(begun.taskTitle,'散步');
  f.tick(10*minute);
  assert.equal(f.current(phone).phase,'idle');
  assert.equal(f.current(pad).phase,'idle');
  assert.equal(f.read().habitBuildings.length,1);
  assert.equal(f.read().habitBuildings[0].focusSessionIds.length,10);
  assert.equal(f.read().progressReports.length,0);
});

test('external occupancy, rejected direct writes and backup restore respect the shared plan',async t=>{
  const f=await setup(t);
  const {store,phone,pad}=f;
  store.capture(phone.user,'2026-12-17');
  const token=store.integrations.issue(phone,{name:'Test',uploadFocus:true,readFriends:false,days:1}).token;
  const frame={state:'focus',sessionId:'external',sequence:1};
  store.integrations.report(token,frame);
  assert.equal(f.current(pad).phase,'external');
  assert.throws(()=>f.begin(),{code:'EXTERNAL_FOCUS_IN_PROGRESS'});
  f.tick(minute);
  store.integrations.report(token,{...frame,state:'idle',sequence:2});
  const active=f.begin();
  assert.throws(()=>store.integrations.report(token,{...frame,sessionId:'new'}),{code:'NATIVE_FOCUS_IN_PROGRESS'});
  assert.throws(()=>store.commit(phone,{requestId:randomUUID(),epoch:active.epoch,changes:[{key:'@plan',canonical:null,before:null}]},
    {protocol2:true,sharedFocus:true}),{code:'FOCUS_COMMAND_REQUIRED'});
  const restore=()=>store.restore(pad,{revision:store.head(pad.user).revision,requestId:randomUUID()},{sharedFocus:true});
  assert.throws(restore,{code:'PLAN_IN_PROGRESS'});
  f.tick(minute);
  f.send(pad,order(active,'cancel'));
  restore();
  assert.notEqual(f.current().epoch,active.epoch);
  assert.throws(()=>f.send(phone,order(active,'cancel')),{code:'WORKSPACE_REPLACED'});
});

test('HTTP enable/disable, SSE real-time focus events, origin revoke and unrelated project edits',async t=>{
  const f=await setup(t,{enabled:false});
  const {store,phone,pad}=f,call=await f.http();
  const head=store.sync.head(phone);
  const enabled=await call(phone,'focus/enable',{epoch:head.epoch,revision:head.revision});
  assert.equal(enabled.status,200);
  assert.equal(enabled.value.phase,'idle');

  const server=createCloudServer(store);
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
  t.after(async()=>{store.sharedFocus.closeAllStreams();await new Promise(resolve=>server.close(resolve));});
  const freshPad=store.session(pad.user,'device-tablet-sse1','PadSSE');
  const controller=new AbortController();
  const res=await fetch('http://127.0.0.1:'+server.address().port+'/v1/focus/events',{
    headers:{authorization:'Bearer '+freshPad.token,'x-blockcolc-shared-focus':'1'},
    signal:controller.signal,
  });
  assert.equal(res.status,200);
  assert.match(res.headers.get('content-type')??'',/text\/event-stream/);
  const reader=res.body.getReader();
  const decoder=new TextDecoder();
  let buf='';
  const nextEvent=async()=>{
    while(!buf.includes('\n\n')){
      const {value,done}=await reader.read();
      if(done)throw new Error('stream closed early');
      buf+=decoder.decode(value,{stream:true});
    }
    const idx=buf.indexOf('\n\n');
    const frame=buf.slice(0,idx);
    buf=buf.slice(idx+2);
    const dataLine=frame.split('\n').find(l=>l.startsWith('data: '));
    return JSON.parse(dataLine.slice(6));
  };
  const firstEvt=await nextEvent();
  assert.equal(firstEvt.phase,'idle');

  // Create an unrelated paused project before starting focus, then edit it while workshop focuses.
  const preEntries=store.entries(pad.user);
  const preCreated=execute(f.read(),{type:'CreateProject',projectId:'side-task',title:'副线整理',blueprintId:'cottage',
    subtasks:[{id:'s1',title:'第一步'}]},{now:()=>new Date(f.now())});
  assert.equal(preCreated.ok,true);
  const postCreated=splitDomain(preCreated.state).entries;
  const initHead=store.sync.head(pad);
  const initChanges=['projects/side-task','projectConditions/side-task','$/activeProjectId','projects/workshop'].filter(k=>preEntries[k]!==postCreated[k]).map(key=>({
    key,before:preEntries[key]?sha(preEntries[key]):null,canonical:postCreated[key]??null,
  }));
  store.commit(pad,{requestId:randomUUID(),epoch:initHead.epoch,knownEpoch:initHead.epoch,known:initHead.packages,changes:initChanges},{protocol2:true,sharedFocus:true});

  const active=f.begin(phone);
  const startEvt=await nextEvent();
  assert.equal(startEvt.phase,'focus');
  assert.equal(startEvt.planId,active.planId);
  assert.equal(startEvt.projectTitle,'海边书屋');
  assert.equal(startEvt.projectKind,'finite');

  const latestHead=store.sync.head(pad);
  const beforeSide=store.entries(pad.user);
  const sideRow=JSON.parse(beforeSide['projects/side-task']);
  sideRow.value.title='副线整理·已更新';
  const sideCommit=store.commit(pad,{requestId:randomUUID(),epoch:latestHead.epoch,knownEpoch:latestHead.epoch,known:latestHead.packages,
    changes:[{key:'projects/side-task',before:sha(beforeSide['projects/side-task']),canonical:JSON.stringify(sideRow)}]},{protocol2:true,sharedFocus:true});
  assert.equal(Object.keys(sideCommit.winners).length,0);
  assert.throws(()=>store.commit(pad,{requestId:randomUUID(),epoch:latestHead.epoch,knownEpoch:latestHead.epoch,known:latestHead.packages,
    changes:[{key:'projects/workshop',before:null,canonical:'{}'}]},{protocol2:true,sharedFocus:true}),{code:'PLAN_IN_PROGRESS'});

  store.revokeDevice(pad,phone.device);
  const revokedEvt=await nextEvent();
  assert.equal(revokedEvt.origin,null);
  assert.equal(revokedEvt.phase,'focus');
  assert.equal(revokedEvt.planId,active.planId);

  f.tick(minute);
  const cancelled=f.send(pad,order(f.current(pad),'cancel')).current;
  assert.equal(cancelled.phase,'idle');
  const cancelEvt=await nextEvent();
  assert.equal(cancelEvt.phase,'idle');
  controller.abort();

  const idleHead=store.sync.head(pad);
  const disabled=store.sharedFocus.disable(pad,{epoch:idleHead.epoch,revision:idleHead.revision});
  assert.equal(disabled.ok,true);
  assert.equal(store.sync.head(pad).sharedFocusVersion,undefined);
});

test('partial habit report in marathon and idle DeleteMonument purgeHistory work on enrolled accounts',async t=>{
  const f=await setup(t,{habit:true});
  const {store,phone,pad}=f;
  f.begin(phone,{mode:'MARATHON',subtaskId:usual.subtaskId,rounds:12,focusMs:minute,restMs:0,automatic:true});
  f.tick(12*minute);
  const report=f.current(pad);
  assert.equal(report.phase,'report');
  assert.equal(report.unsettledRounds,12);
  const partial=f.send(pad,order(report,'report',{partialHabit:true,entries:[],habitAllocations:[{projectId:'habit',rounds:10}]})).current;
  assert.equal(partial.phase,'report');
  assert.equal(partial.unsettledRounds,2);
  assert.equal(f.read().habitBuildings.length,1);
  const finished=f.send(phone,order(partial,'report',{entries:[{projectId:'workshop',subtaskId:'reading',progressBasisPoints:10000,rounds:1},
    {projectId:'workshop',subtaskId:'second',progressBasisPoints:10000,rounds:1}],habitAllocations:[]})).current;
  assert.equal(finished.phase,'idle');
  assert.equal(f.read().projects.find(p=>p.id==='workshop').status,'monument');

  // First purge the earlier habit building (sessions 0..9), shifting surviving workshop
  // focusHistory/* ordinals from 10..11 down to 0..1 — must commit cleanly without DOMAIN_CONFLICT.
  const habitBuildingId=f.read().habitBuildings[0].id;
  const beforeHabitPurge=store.entries(phone.user);
  const purgedHabit=execute(f.read(),{type:'DeleteMonument',buildingId:habitBuildingId,purgeHistory:true},{now:()=>new Date(f.now())});
  assert.equal(purgedHabit.ok,true);
  const afterHabitPurge=splitDomain(purgedHabit.state).entries;
  const habitPurgeChanges=[];
  for(const key of new Set([...Object.keys(beforeHabitPurge),...Object.keys(afterHabitPurge)])){
    if(key==='@plan'||key==='@preferences')continue;
    if(beforeHabitPurge[key]!==afterHabitPurge[key]){
      habitPurgeChanges.push({key,before:beforeHabitPurge[key]?sha(beforeHabitPurge[key]):null,canonical:afterHabitPurge[key]??null});
    }
  }
  assert.ok(habitPurgeChanges.some(c=>c.key.startsWith('focusHistory/')&&c.canonical!==null),'expected ordinal-shifted focusHistory rows');
  const h0=store.sync.head(phone);
  const habitRes=store.commit(phone,{requestId:randomUUID(),epoch:h0.epoch,knownEpoch:h0.epoch,known:h0.packages,changes:habitPurgeChanges},{protocol2:true,sharedFocus:true});
  assert.equal(Object.keys(habitRes.winners).length,0);
  assert.equal(f.read().habitBuildings.length,0);
  assert.equal(f.read().focusHistory.length,2);

  // Forging a focusHistory value change during a monument purge must still be rejected.
  const forgedHead=store.sync.head(phone);
  const curEntries=store.entries(phone.user);
  const survivingKey=Object.keys(curEntries).find(k=>k.startsWith('focusHistory/'));
  const forgedObj=JSON.parse(curEntries[survivingKey]);
  forgedObj.value.actualDurationMs+=60000;
  assert.throws(()=>store.commit(phone,{requestId:randomUUID(),epoch:forgedHead.epoch,knownEpoch:forgedHead.epoch,known:forgedHead.packages,changes:[
    {key:'projects/workshop',before:sha(curEntries['projects/workshop']),canonical:curEntries['projects/workshop']},
    {key:survivingKey,before:sha(curEntries[survivingKey]),canonical:JSON.stringify(forgedObj)},
  ]},{protocol2:true,sharedFocus:true}),{code:'FOCUS_COMMAND_REQUIRED'});

  // Now purge the remaining finite monument too.
  const beforeEntries=store.entries(phone.user);
  const deleted=execute(f.read(),{type:'DeleteMonument',buildingId:'workshop',purgeHistory:true},{now:()=>new Date(f.now())});
  assert.equal(deleted.ok,true);
  const afterEntries=splitDomain(deleted.state).entries;
  const changes=[];
  for(const key of new Set([...Object.keys(beforeEntries),...Object.keys(afterEntries)])){
    if(key==='@plan'||key==='@preferences')continue;
    if(beforeEntries[key]!==afterEntries[key]){
      changes.push({key,before:beforeEntries[key]?sha(beforeEntries[key]):null,canonical:afterEntries[key]??null});
    }
  }
  const head=store.sync.head(phone);
  const res=store.commit(phone,{requestId:randomUUID(),epoch:head.epoch,knownEpoch:head.epoch,known:head.packages,changes},{protocol2:true,sharedFocus:true});
  assert.equal(Object.keys(res.winners).length,0);
  assert.equal(f.read().projects.find(p=>p.id==='workshop').status,'deleted');
  assert.equal(f.read().focusHistory.length,0);
});

test('offline receipts, touching-endpoint auto-merge, overlap conflicts and rollback recompute',async t=>{
  const f=await setup(t);
  const {store,phone,pad}=f;
  const startReq=order(f.current(phone),'start',{spec:usual});
  const started=f.send(phone,startReq);
  const receiptReply=store.sharedFocus.receipts(phone,{requestIds:[startReq.requestId,'missing-request-01']});
  assert.equal(receiptReply.receipts[startReq.requestId].acceptedVersion,started.acceptedVersion);
  assert.equal(receiptReply.receipts['missing-request-01'],undefined);
  f.tick(25*minute);
  f.send(phone,order(f.current(phone),'report',{progressBasisPoints:3000}));

  const t0=startAt;
  const touching={
    localId:'offline-touch-001',deviceName:'iPad',projectId:'workshop',subtaskId:'reading',mode:'ROUNDS',
    startedAt:t0+25*minute,endedAt:t0+50*minute,plannedDurationMs:25*minute,status:'completed',
    interruptionCategory:null,interruptionNote:null,nextStep:'离线整理完第一章',
    report:{progressBasisPoints:5000},
  };
  f.tick(30*minute);
  const merged=store.sharedFocus.reconcile(pad,{requestId:randomUUID(),epoch:f.current(pad).epoch,records:[touching]});
  assert.equal(merged.outcome,'applied');
  assert.deepEqual(merged.mergedIds,['offline-touch-001']);
  assert.equal(f.read().focusHistory.length,2);
  assert.equal(f.read().focusHistory.find(s=>s.id==='offline-touch-001').nextStep,'离线整理完第一章');

  const overlap={
    localId:'offline-overlap-002',deviceName:'iPad',projectId:'workshop',subtaskId:'second',mode:'ROUNDS',
    startedAt:t0+10*minute,endedAt:t0+35*minute,plannedDurationMs:25*minute,status:'completed',
    interruptionCategory:null,interruptionNote:null,nextStep:null,
    report:{progressBasisPoints:4000},
  };
  const conflict=store.sharedFocus.reconcile(pad,{requestId:randomUUID(),epoch:f.current(pad).epoch,records:[overlap]});
  assert.equal(conflict.outcome,'conflict');
  assert.equal(conflict.conflicts.length,1);
  assert.equal(conflict.conflicts[0].remote.length,2);
  assert.equal(conflict.conflicts[0].impact.safeToReplace,true);
  assert.equal(f.read().focusHistory.length,2);

  const keptRemote=store.sharedFocus.reconcile(pad,{
    requestId:randomUUID(),epoch:f.current(pad).epoch,records:[overlap],
    resolutions:[{localId:'offline-overlap-002',choice:'keep_remote'}],
  });
  assert.equal(keptRemote.outcome,'applied');
  assert.deepEqual(keptRemote.resolvedIds,['offline-overlap-002']);
  assert.equal(f.read().focusHistory.length,2);

  const overlap2={...overlap,localId:'offline-overlap-003'};
  const keptLocal=store.sharedFocus.reconcile(pad,{
    requestId:randomUUID(),epoch:f.current(pad).epoch,records:[overlap2],
    resolutions:[{localId:'offline-overlap-003',choice:'keep_local'}],
  });
  assert.equal(keptLocal.outcome,'applied');
  assert.equal(keptLocal.rollbackCaptured,true);
  assert.ok(store.backupInfo(pad));
  assert.equal(f.read().focusHistory.length,1);
  assert.equal(f.read().focusHistory[0].id,'offline-overlap-003');

  const offlineStart=f.now()-10*minute;
  const adopted=f.send(pad,order(f.current(pad),'start',{spec:{...usual,offlineStartedAt:offlineStart}}));
  assert.equal(adopted.outcome,'applied');
  assert.equal(adopted.current.startedAt,offlineStart);
  assert.equal(adopted.current.endsAt,offlineStart+25*minute);
});
