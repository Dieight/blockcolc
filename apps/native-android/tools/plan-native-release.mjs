import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { appendFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const VERSION_PATTERN = /^(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)$/;
const REHEARSAL_CODE_FLOOR = 900_000;
const VERSION_CODE_PATTERNS = [
  /\bversionCode\s*[:=]?\s*`?([1-9]\d{0,8})`?\b/i,
  /(?:Android\s*)?构建号\s*[:：]?\s*`?([1-9]\d{0,8})`?/i,
  /[（(]\s*build\s*[:：]?\s*`?([1-9]\d{0,8})`?\s*[）)]/i,
  /\bbuild\s+([1-9]\d{0,8})\b/i,
];

export function parseReleaseVersionCode(body) {
  if (typeof body !== 'string' || !body) return null;
  for (const pattern of VERSION_CODE_PATTERNS) {
    const match = pattern.exec(body);
    if (!match) continue;
    const value = Number(match[1]);
    if (Number.isSafeInteger(value) && value >= 1 && value < REHEARSAL_CODE_FLOOR) {
      return value;
    }
  }
  return null;
}

export function highestPublishedVersionCode(releases) {
  let highest = { code: 0, tag: null };
  for (const release of releases) {
    if (!release || release.draft) continue;
    const tag = String(release.tag_name ?? '');
    if (tag.startsWith('ci-native-rehearsal-')) continue;
    const code = parseReleaseVersionCode(release.body);
    if (code !== null && code > highest.code) {
      highest = { code, tag };
    }
  }
  return highest;
}

export function parseReleaseBranches(raw) {
  const branches = JSON.parse(raw || '{}');
  assert.ok(branches && typeof branches === 'object' && !Array.isArray(branches), 'RELEASE_BRANCHES must be a JSON object');
  const channels = Object.entries(branches);
  for (const [branch, channel] of channels) {
    assert.match(channel, /^[a-z][a-z0-9]*(?:-[a-z0-9]+)*$/, 'Invalid test channel name');
    assert.ok(channel.length <= 32 && channel !== 'stable', 'Invalid test channel name');
    assert.ok((branch === 'codex/native-beta') === (channel === 'beta'), 'Reserve beta for codex/native-beta');
  }
  assert.equal(new Set(channels.map(([, channel]) => channel)).size, channels.length, 'Channel names must be unique');
  return branches;
}

export function planRelease({
  event,
  workflowBranch,
  workflowSha,
  runId,
  attempt,
  sourceBranchInput = '',
  releaseBranchesRaw = '',
  versionCodeInput = '',
  betaNumberInput = '',
  betaTargetInput = '',
  rehearse = false,
  publishTest = false,
  resolveBranchSha,
  readSourceVersion,
  listReleases = () => [],
}) {
  assert.equal(event, 'workflow_dispatch', 'Signed candidate builds require workflow_dispatch');
  assert.equal(workflowBranch, 'main', 'Signed candidate workflow must run from main');

  const sourceBranch = sourceBranchInput || workflowBranch;
  const rehearsal = Boolean(rehearse);
  assert.match(sourceBranch, /^[a-zA-Z0-9][a-zA-Z0-9._/-]*$/, 'Specify a branch name');
  assert.ok(!sourceBranch.includes('..'), 'Invalid source branch');

  const branches = parseReleaseBranches(releaseBranchesRaw);
  if (sourceBranch !== workflowBranch) {
    assert.ok(Object.hasOwn(branches, sourceBranch), 'The requested branch is not enabled for signed builds');
  }

  const sourceSha = sourceBranch === workflowBranch ? workflowSha : resolveBranchSha(sourceBranch);
  assert.match(sourceSha, /^[0-9a-f]{40}$/, 'Resolved source SHA must be a 40-char hex string');

  const base = readSourceVersion(sourceSha);
  assert.match(base.versionName, VERSION_PATTERN, 'Invalid version.json versionName');
  assert.ok(Number.isSafeInteger(base.versionCode) && base.versionCode >= 1, 'Invalid version.json versionCode');

  const versionCode = rehearsal ? '900001' : versionCodeInput ?? '';
  const betaNumber = rehearsal ? '900001' : betaNumberInput ?? '';
  const betaTarget = betaNumber ? betaTargetInput || base.versionName : '';
  assert.match(versionCode, /^[1-9][0-9]{0,8}$/, 'Supply an Android versionCode');
  const numericCode = Number(versionCode);
  assert.ok(numericCode >= base.versionCode, 'Android versionCode predates the source version');

  if (betaNumber) {
    assert.match(betaNumber, /^[1-9][0-9]{0,5}$/, 'Supply a valid Beta number');
    assert.match(betaTarget, VERSION_PATTERN, 'Use MAJOR.MINOR.PATCH for the Beta version');
    assert.ok(numericCode > base.versionCode, 'Beta versionCode must advance the source version');
  } else {
    assert.equal(sourceBranch, 'main', 'Branches other than main require a Beta number');
    assert.equal(betaTargetInput, '', 'A Beta base version needs a Beta number');
  }

  if (!rehearsal) {
    assert.ok(numericCode < REHEARSAL_CODE_FLOOR, 'Real Android versionCode must stay below the rehearsal range (900000)');
    const highest = highestPublishedVersionCode(listReleases());
    assert.ok(
      numericCode > highest.code,
      `Android versionCode ${numericCode} must exceed the highest published release versionCode (${highest.code} on ${highest.tag})`,
    );
  }

  const version = betaNumber ? `${betaTarget}-beta.${betaNumber}` : base.versionName;
  const publish = Boolean(publishTest);
  assert.ok(!publish || (betaNumber && !rehearsal), 'Only a real test release can be published');
  const channel = sourceBranch === 'main' ? (betaNumber ? 'beta' : 'stable') : branches[sourceBranch];

  let tag = `v${version}`;
  if (rehearsal) {
    assert.match(String(runId ?? ''), /^\d+$/);
    assert.match(String(attempt ?? ''), /^\d+$/);
    tag = `ci-native-rehearsal-${runId}-${attempt}`;
  } else if (channel !== 'stable' && channel !== 'beta') {
    tag = `test-${channel}-v${version}`;
  }

  return {
    source_branch: sourceBranch,
    source_sha: sourceSha,
    version,
    version_code: versionCode,
    beta_number: betaNumber,
    beta_target: betaTarget,
    tag,
    rehearsal,
    publish,
  };
}

function readGitHub(repository, relativePath, filter) {
  return execFileSync('gh', ['api', `repos/${repository}/${relativePath}`, '--jq', filter], {
    encoding: 'utf8',
    maxBuffer: 4 * 1024 * 1024,
  }).trim();
}

function listGitHubReleases(repository) {
  const raw = execFileSync('gh', ['api', '--paginate', '--slurp', `repos/${repository}/releases?per_page=100`], {
    encoding: 'utf8',
    maxBuffer: 16 * 1024 * 1024,
  });
  return JSON.parse(raw).flat();
}

function main() {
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
    VERSION_CODE = '',
    BETA_NUMBER = '',
    BETA_TARGET = '',
    REHEARSE,
    PUBLISH_TEST,
  } = process.env;

  const plan = planRelease({
    event,
    workflowBranch,
    workflowSha,
    runId,
    attempt,
    sourceBranchInput: SOURCE_BRANCH,
    releaseBranchesRaw: RELEASE_BRANCHES,
    versionCodeInput: VERSION_CODE,
    betaNumberInput: BETA_NUMBER,
    betaTargetInput: BETA_TARGET,
    rehearse: REHEARSE === 'true',
    publishTest: PUBLISH_TEST === 'true',
    resolveBranchSha: branch => readGitHub(repository, `git/ref/heads/${branch}`, '.object.sha'),
    readSourceVersion: sha => {
      const encoded = readGitHub(repository, `contents/version.json?ref=${sha}`, '.content');
      return JSON.parse(Buffer.from(encoded, 'base64').toString('utf8'));
    },
    listReleases: () => listGitHubReleases(repository),
  });

  appendFileSync(
    output,
    Object.entries(plan)
      .map(([key, value]) => `${key}=${value}\n`)
      .join(''),
  );
  console.log(`Selected ${plan.source_branch} at ${plan.source_sha} for ${plan.tag} (versionCode ${plan.version_code}).`);
}

if (process.argv[1] && resolve(process.argv[1]) === resolve(fileURLToPath(import.meta.url))) {
  main();
}
