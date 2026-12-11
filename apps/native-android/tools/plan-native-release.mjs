import assert from 'node:assert/strict';
import { checkPublishedApkCode } from './check-published-apk-code.mjs';
import { execFileSync } from 'node:child_process';
import { appendFileSync } from 'node:fs';

const {
  GITHUB_REPOSITORY: repository,
  GITHUB_SHA: workflowSha,
  GITHUB_REF_NAME: workflowBranch,
  GITHUB_EVENT_NAME: event,
  GITHUB_RUN_ID: runId,
  GITHUB_RUN_ATTEMPT: attempt,
  GITHUB_OUTPUT: output,
  SOURCE_BRANCH = '',
  RELEASE_BRANCHES = '',
  REHEARSE,
  PUBLISH_TEST,
} = process.env;

const sourceBranch = SOURCE_BRANCH || workflowBranch;
const rehearsal = event === 'push' || REHEARSE === 'true';
assert.match(sourceBranch, /^[a-zA-Z0-9][a-zA-Z0-9._/-]*$/, 'Specify a branch name');
assert.ok(!sourceBranch.includes('..'), 'Invalid source branch');
assert.ok(event === 'push' ? sourceBranch === workflowBranch : workflowBranch === 'main');
const branches = JSON.parse(RELEASE_BRANCHES || '{}');
assert.ok(branches && typeof branches === 'object' && !Array.isArray(branches));
const channels = Object.entries(branches);
for (const [branch, channel] of channels) {
  assert.match(channel, /^[a-z][a-z0-9]*(?:-[a-z0-9]+)*$/, 'Invalid test channel name');
  assert.ok(channel.length <= 32 && channel !== 'stable');
  assert.ok((branch === 'codex/native-beta') === (channel === 'beta'), 'Reserve beta for codex/native-beta');
}
assert.equal(new Set(channels.map(([, channel]) => channel)).size, channels.length, 'Channel names must be unique');
if (sourceBranch !== workflowBranch) {
  assert.ok(Object.hasOwn(branches, sourceBranch), 'The requested branch is not enabled for signed builds');
}

function readGitHub(relativePath, filter) {
  return execFileSync('gh', ['api', 'repos/' + repository + '/' + relativePath, '--jq', filter], {
    encoding: 'utf8',
    maxBuffer: 512 * 1024,
  }).trim();
}

const sourceSha = sourceBranch === workflowBranch
  ? workflowSha
  : readGitHub('git/ref/heads/' + sourceBranch, '.object.sha');
assert.match(sourceSha, /^[0-9a-f]{40}$/);
const encodedVersion = readGitHub('contents/version.json?ref=' + sourceSha, '.content');
const base = JSON.parse(Buffer.from(encodedVersion, 'base64').toString('utf8'));
const versionPattern = /^(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)$/;
assert.match(base.versionName, versionPattern);
assert.ok(Number.isSafeInteger(base.versionCode) && base.versionCode >= 1);

const versionCode = rehearsal ? '900001' : process.env.VERSION_CODE ?? '';
const betaNumber = rehearsal ? '900001' : process.env.BETA_NUMBER ?? '';
const betaTargetInput = process.env.BETA_TARGET || (event === 'push' ? '3.1.0' : '');
const betaTarget = betaNumber ? betaTargetInput || base.versionName : '';
assert.match(versionCode, /^[1-9][0-9]{0,8}$/, 'Supply an Android versionCode');
assert.ok(Number(versionCode) >= base.versionCode, 'Android versionCode predates the source version');
if (betaNumber) {
  assert.match(betaNumber, /^[1-9][0-9]{0,5}$/, 'Supply a valid Beta number');
  assert.match(betaTarget, versionPattern, 'Use MAJOR.MINOR.PATCH for the Beta version');
  assert.ok(Number(versionCode) > base.versionCode, 'Beta versionCode must advance the source version');
} else {
  assert.equal(sourceBranch, 'main', 'Branches other than main require a Beta number');
  assert.equal(betaTargetInput, '', 'A Beta base version needs a Beta number');
}

if (!rehearsal) checkPublishedApkCode(versionCode, repository);

const version = betaNumber ? betaTarget + '-beta.' + betaNumber : base.versionName;
const publish = PUBLISH_TEST === 'true';
assert.ok(!publish || (betaNumber && !rehearsal), 'Only a real test release can be published');
const channel = sourceBranch === 'main' || sourceBranch === workflowBranch
  ? (betaNumber ? 'beta' : 'stable')
  : branches[sourceBranch];
let tag = 'v' + version;
if (rehearsal) {
  assert.match(runId, /^\d+$/);
  assert.match(attempt, /^\d+$/);
  tag = 'ci-native-rehearsal-' + runId + '-' + attempt;
} else if (channel !== 'stable' && channel !== 'beta') {
  tag = 'test-' + channel + '-v' + version;
}
appendFileSync(output, Object.entries({
  source_branch: sourceBranch, source_sha: sourceSha, version, version_code: versionCode,
  beta_number: betaNumber, beta_target: betaTarget, tag, rehearsal, publish,
}).map(([key, value]) => key + '=' + value + '\n').join(''));
console.log('Selected ' + sourceBranch + ' at ' + sourceSha + ' for ' + tag + '.');
