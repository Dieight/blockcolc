import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { execFileSync, spawnSync } from 'node:child_process';

const root = new URL('../../../', import.meta.url);
const workflow = readFileSync(new URL('.github/workflows/native-android-release.yml', root), 'utf8').replaceAll('\r\n', '\n');
function step(name) {
  const start = workflow.indexOf('      - name: ' + name + '\n');
  assert.notEqual(start, -1, 'Missing release step: ' + name);
  const rest = workflow.slice(start);
  return rest.slice(0, rest.slice(8).search(/\n      - |\n  [a-z-]+:/) + 8);
}
function script(name) {
  const block = step(name).split('        run: |\n')[1];
  assert.ok(block);
  return block.split('\n').filter(l => l.startsWith('          ')).map(l => l.slice(10)).join('\n');
}
const bash = process.platform === 'win32'
  ? path.resolve(path.dirname(execFileSync('where.exe', ['git'], {encoding:'utf8'}).split(/\r?\n/)[0]), '../bin/bash.exe')
  : 'bash';
function run(body, env) {
  const result = spawnSync(bash, ['-euo', 'pipefail', '-c', body], {encoding:'utf8', env:{...process.env, ...env}});
  if (result.error) throw result.error;
  return result;
}
const sha = 'a'.repeat(40);
test('real non-main dispatch must specify the exact reviewed SHA; parallel ref movement fails closed', () => {
  const body = script('Bind the release to the reviewed commit');
  const env = {REHEARSAL:'false', SOURCE_BRANCH:'codex/native-beta', PLANNED_SHA:sha, EXPECTED_SHA:sha};
  assert.equal(run(body, env).status, 0);
  for (const expected of ['', 'short', 'b'.repeat(40)]) assert.notEqual(run(body,{...env,EXPECTED_SHA:expected}).status,0);
  assert.equal(run(body,{...env,SOURCE_BRANCH:'main',EXPECTED_SHA:''}).status,0);
  assert.equal(run(body,{...env,REHEARSAL:'true',EXPECTED_SHA:''}).status,0);
});
test('wrong commit, failed checkpoint or failed cloud terminates the actual checkpoint shell step', () => {
  const env = { SOURCE_SHA:sha, CHECKOUT:sha, FAIL:'none' };
  const body = 'git(){ echo "$CHECKOUT"; }; npm(){ echo "$*"; [[ "$*" != "$FAIL" ]]; };\n' +
    script('Run checkpoint and cloud tests at the candidate commit');
  assert.equal(run(body, env).status,0);
  assert.notEqual(run(body, {...env,CHECKOUT:'b'.repeat(40)}).status,0);
  for (const fail of ['run test:fast', '--prefix services/cloud test']) assert.notEqual(run(body,{...env,FAIL:fail}).status,0);
});
test('both candidate kinds run the complete Gradle gate and cannot sign after any gate failure', () => {
  const native = script('Build and test the candidate');
  const start = native.indexOf('if [[ "$STOP_ON_TEST_FAILURE"');
  const end = native.indexOf('mkdir -p "$RUNNER_TEMP/unsigned"');
  assert.ok(start >= 0 && end > start);
  const body = 'args=(); bash(){ echo "$*"; return "$EXIT"; };\n' + native.slice(start,end);
  const base = {STOP_ON_TEST_FAILURE:'false',GITHUB_RUN_ATTEMPT:'1',BLOCKCOLC_MATC:'fixture',EXIT:'0'};
  for (const number of ['', '18']) {
    const good = run(body,{...base,BETA_NUMBER:number});
    assert.equal(good.status,0);
    assert.match(good.stdout, /:nativeReleaseHostChecks :app:assembleRelease/);
    assert.notEqual(run(body,{...base,BETA_NUMBER:number,EXIT:'4'}).status,0);
  }
  assert.match(workflow, /  sign:\n[^]*?needs: \[plan, compile\]/);
  assert.match(native, /checks:\{commit:\$commit, checkpoint:true, cloud:true, nativeReleaseHostChecks:true\}/);
  assert.match(script('Sign candidate with the selected environment key'),
    /\.checks == \{commit:\$sha, checkpoint:true, cloud:true, nativeReleaseHostChecks:true\}/);
  const aggregate = readFileSync(new URL('apps/native-android/build.gradle', root), 'utf8');
  for (const essential of [':world-core:test', 'state-store-android', 'testReleaseUnitTest', 'lintRelease', 'checkAndroidJsonAbi'])
    assert.ok(aggregate.includes(essential));
});
// Only protected main has the compatibility lane for historical non-Beta sources.
test('protected Beta build never receives a weather secret and does not pass a credential file', () => {
  const config=step('Build and test the candidate');
  for(const name of ['HOST','KEY']) assert.ok(config.includes("needs.plan.outputs.source_branch != 'codex/native-beta' && secrets.BLOCKCOLC_WEATHER_"+name+" || ''"));
  const full=script('Build and test the candidate');
  const slice=full.slice(full.indexOf('args=(-PnativeUpgradeCandidate'),full.indexOf('if [[ -n "$BETA_NUMBER"'));
  const fixture='RUNNER_TEMP=$(mktemp -d); cleanup(){ rm -f "$RUNNER_TEMP"/blockcolc-weather.*; rmdir "$RUNNER_TEMP"; }; '+
    'trap cleanup EXIT;\n'+slice+'\n echo "${args[@]}"; if [[ -n "${weather_file:-}" ]]; then rm -f "$weather_file"; fi; rmdir "$RUNNER_TEMP"; trap - EXIT';
  const env={SOURCE_BRANCH:'codex/native-beta',REHEARSAL:'false',WEATHER_HOST:'',WEATHER_KEY:''};
  const beta=run(fixture,env);assert.equal(beta.status,0,beta.stderr);assert.doesNotMatch(beta.stdout,/nativeWeatherConfigFile/);
  assert.notEqual(run(fixture,{...env,WEATHER_KEY:'unexpected'}).status,0);
  for(const e of [
    {...env,SOURCE_BRANCH:'main',WEATHER_HOST:'fixture.qweatherapi.com',WEATHER_KEY:'0'.repeat(32)},
    {...env,REHEARSAL:'true'},
  ]){const legacy=run(fixture,e);assert.equal(legacy.status,0,legacy.stderr);assert.match(legacy.stdout,/nativeWeatherConfigFile/);}
});