import test from 'node:test';
import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {mkdtempSync,readFileSync,rmSync,writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import path from 'node:path';
import {spawnSync} from 'node:child_process';
import {pathToFileURL,fileURLToPath} from 'node:url';
import {assertPublishedApkAdvance,inspectDownloadedApk} from './check-published-apk-code.mjs';

const pkg='com.blockcolc.app', sha='a'.repeat(64), other='b'.repeat(64);
const ledger={schema:1, assets:[{package:pkg,sha256:sha,versionCode:144,tag:'v3.2.0-beta.17'}]};
const asset={id:123,name:'app-release.apk',state:'uploaded',digest:'sha256:'+other,size:5};
const release={tag_name:'unfamiliar-channel',draft:false,body:'versionCode 1',assets:[asset]};
const check=(options={})=>assertPublishedApkAdvance({candidate:'146',packageId:pkg,ledger,releases:[release],
  inspect:()=>({package:pkg,versionCode:145}), ...options});
test('reads actual manifests across all published channels; notes, tags or dates cannot lower the floor',()=>{
  assert.deepEqual(check(),{code:145,tag:'unfamiliar-channel'});
  assert.throws(()=>check({candidate:'145'}),/highest published APK/);
  assert.deepEqual(check({releases:[], candidate:'145'}),{code:144,tag:'v3.2.0-beta.17'});
  assert.throws(()=>check({releases:[], candidate:'144'}),/144/);
  assert.throws(()=>check({candidate:'900001'}),/below 900000/);
  assert.throws(()=>check({releases:[{...release,tag_name:'ci-native-rehearsal-42-1'}],inspect:()=>({package:pkg,versionCode:900001})}),/900001/);
  assert.deepEqual(check({releases:[{...release,draft:true}],candidate:'145',inspect:()=>assert.fail()}),{code:144,tag:'v3.2.0-beta.17'});
  assert.deepEqual(check({inspect:()=>({package:'different.app',versionCode:999})}),{code:144,tag:'v3.2.0-beta.17'});
});
test('ledger reuse requires exact asset SHA; malformed input and uninspectable new digests block release',()=>{
  const matching={...asset,digest:'sha256:'+sha};
  assert.deepEqual(check({releases:[{...release,assets:[matching]}],inspect:()=>assert.fail()}),{code:144,tag:'v3.2.0-beta.17'});
  let inspected=0;
  check({releases:[{...release,assets:[asset,{...asset,id:999}]}], inspect:()=>{inspected++;return {package:pkg,versionCode:145};}});
  assert.equal(inspected,1);
  for(const broken of [{digest:null},{size:0},{id:0},{state:'new'}]) {
    assert.throws(()=>check({releases:[{...release,assets:[{...asset,...broken}]}]}));
  }
  assert.throws(()=>check({inspect:()=>{throw Error('could not read APK');}}),/could not read APK/);
  assert.throws(()=>check({releases:[{...release, assets:undefined}]}),/listing/);
  assert.throws(()=>check({ledger:{schema:1,assets:[...ledger.assets,...ledger.assets]}}),/Duplicate/);
});
test('unknown asset is hashed and its package/versionCode are read from aapt2, not release notes',t=>{
  const dir=mkdtempSync(path.join(tmpdir(),'blockcolc-apk-fixture-'));t.after(()=>rmSync(dir,{recursive:true,force:true}));
  const file=path.join(dir,'asset.apk'), bytes=Buffer.from('local fixture');
  writeFileSync(file,bytes);
  const a={size:bytes.length,digest:'sha256:'+createHash('sha256').update(bytes).digest('hex')};
  assert.deepEqual(inspectDownloadedApk(file,a,()=>"package: name='com.blockcolc.app' versionCode='150' versionName='x'"),{package:pkg,versionCode:150});
  assert.throws(()=>inspectDownloadedApk(file,{...a,digest:'sha256:'+other},()=>assert.fail()),/digest/);
  assert.throws(()=>inspectDownloadedApk(file,{...a,size:a.size+1},()=>assert.fail()),/size/);
  assert.throws(()=>inspectDownloadedApk(file,a,()=>'no package'),/Missing manifest package/);
});
test('the actual plan CLI fails an obsolete code and accepts a newer beta using only a local fake GitHub API',t=>{
  const dir=mkdtempSync(path.join(tmpdir(),'blockcolc-plan-fixture-'));t.after(()=>rmSync(dir,{recursive:true,force:true}));
  const sourceSha='b'.repeat(40), out=path.join(dir,'outputs'), preload=path.join(dir,'offline.mjs');
  // Never resolve or contact gh; the candidate script receives only our local fixtures.
  writeFileSync(preload,`import cp from 'node:child_process';import {syncBuiltinESMExports} from 'node:module';
    cp.execFileSync=(exe,args)=>{
      if(exe!=='gh'||args[0]!=='api')throw Error('unexpected child');
      const url=args.find(v=>v.startsWith('repos/fixture/repo/'));
      if(url?.includes('/git/ref/'))return '${sourceSha}';
      if(url?.includes('/contents/version.json?ref=${sourceSha}'))return Buffer.from('{"versionName":"3.1.0","versionCode":127}').toString('base64');
      if(url?.endsWith('/releases?per_page=100')&&args.includes('--paginate')&&args.includes('--slurp')) {
        if(process.env.FIXTURE_SECOND_PAGE==='invalid')return JSON.stringify([[],[{tag_name:'new-channel',draft:false,assets:[{name:'x.apk',state:'new'}]}]]);
        return '[[],[]]';
      }
      throw Error('unexpected API');
    };syncBuiltinESMExports();`);
  const li=JSON.parse(readFileSync(new URL('../../../tools/published-apk-ledger.json',import.meta.url)));
  const floor=Math.max(...li.assets.filter(a=>a.package===pkg).map(a=>a.versionCode));
  const env={...process.env, GITHUB_REPOSITORY:'fixture/repo',GITHUB_EVENT_NAME:'workflow_dispatch',GITHUB_REF_NAME:'main',
    GITHUB_SHA:'c'.repeat(40),GITHUB_RUN_ID:'42',GITHUB_RUN_ATTEMPT:'1',SOURCE_BRANCH:'codex/native-beta',
    RELEASE_BRANCHES:'{"codex/native-beta":"beta"}',GITHUB_OUTPUT:out,REHEARSE:'false',PUBLISH_TEST:'false',BETA_NUMBER:'18',BETA_TARGET:'3.2.0'};
  const run=(code,extra={})=>spawnSync(process.execPath,['--import',pathToFileURL(preload).href,fileURLToPath(new URL('./plan-native-release.mjs',import.meta.url))],
    {env:{...env,VERSION_CODE:String(code),...extra},encoding:'utf8'});
  const stale=run(floor);assert.notEqual(stale.status,0);assert.match(stale.stderr,/must exceed/);
  const badPage=run(floor+1,{FIXTURE_SECOND_PAGE:'invalid'});assert.notEqual(badPage.status,0);assert.match(badPage.stderr,/Incomplete published APK/);
  const next=run(floor+1);assert.equal(next.status,0,next.stderr);assert.ok(readFileSync(out,'utf8').includes('source_sha='+sourceSha));
  const upload=readFileSync(new URL('./verify-native-release-draft.mjs',import.meta.url),'utf8');
  assert.match(upload,/if \(publish\) \{\s*checkPublishedApkCode\(candidate.versionCode, repository\);\s*publishStarted = true;/);
});