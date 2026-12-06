import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  highestPublishedVersionCode,
  parseReleaseBranches,
  parseReleaseVersionCode,
  planRelease,
} from './plan-native-release.mjs';
import { formatReleaseBody, formatReleaseTitle } from './verify-native-release-draft.mjs';
import { validateUpgradeVersion } from './check-user-preview-package.mjs';

const MAIN_SHA = 'a'.repeat(40);
const BETA_SHA = 'b'.repeat(40);
const IRIS_SHA = 'c'.repeat(40);
const BRANCH_MAP = JSON.stringify({
  'codex/native-beta': 'beta',
  'issue-1-iris-rendering': 'iris-rendering',
});

const PUBLISHED = [
  { tag_name: 'v3.2.0-beta.13', draft: false, body: '构建号 `140`\nSource branch codex/native-beta.' },
  { tag_name: 'v3.1.0', draft: false, body: 'Android versionCode 127' },
  { tag_name: 'v3.2.0-beta.99', draft: true, body: 'versionCode 999' },
  { tag_name: 'ci-native-rehearsal-1-1', draft: false, body: 'versionCode 900001' },
];

test('parseReleaseVersionCode extracts labeled English and Chinese codes and skips rehearsal range', () => {
  assert.equal(parseReleaseVersionCode('Source branch main, commit abc, versionCode 141. APK SHA-256 00.'), 141);
  assert.equal(parseReleaseVersionCode('Android 构建号：140'), 140);
  assert.equal(parseReleaseVersionCode('v3.2.0 Beta 12（build 139）'), 139);
  assert.equal(parseReleaseVersionCode('Released 2026-12-06 on port 8443 without code'), null);
  assert.equal(parseReleaseVersionCode('versionCode 900001'), null);
  assert.deepEqual(highestPublishedVersionCode(PUBLISHED), { code: 140, tag: 'v3.2.0-beta.13' });
});

test('parseReleaseBranches enforces channel reservation and uniqueness', () => {
  assert.deepEqual(parseReleaseBranches(BRANCH_MAP), {
    'codex/native-beta': 'beta',
    'issue-1-iris-rendering': 'iris-rendering',
  });
  assert.throws(() => parseReleaseBranches(JSON.stringify({ 'other/branch': 'beta' })));
  assert.throws(() => parseReleaseBranches(JSON.stringify({ 'codex/native-beta': 'stable' })));
  assert.throws(() => parseReleaseBranches(JSON.stringify({ a: 'dup', b: 'dup' })));
});

test('planRelease plans beta, custom channel, stable, and rehearsal builds', () => {
  const baseArgs = {
    event: 'workflow_dispatch',
    workflowBranch: 'main',
    workflowSha: MAIN_SHA,
    runId: '42',
    attempt: '1',
    releaseBranchesRaw: BRANCH_MAP,
    resolveBranchSha: b => (b === 'codex/native-beta' ? BETA_SHA : IRIS_SHA),
    readSourceVersion: () => ({ versionName: '3.1.0', versionCode: 127 }),
    listReleases: () => PUBLISHED,
  };

  const beta = planRelease({
    ...baseArgs,
    sourceBranchInput: 'codex/native-beta',
    versionCodeInput: '141',
    betaNumberInput: '14',
    betaTargetInput: '3.2.0',
    publishTest: true,
  });
  assert.equal(beta.tag, 'v3.2.0-beta.14');
  assert.equal(beta.source_sha, BETA_SHA);
  assert.equal(beta.publish, true);

  const iris = planRelease({
    ...baseArgs,
    sourceBranchInput: 'issue-1-iris-rendering',
    versionCodeInput: '142',
    betaNumberInput: '1',
    betaTargetInput: '3.2.0',
  });
  assert.equal(iris.tag, 'test-iris-rendering-v3.2.0-beta.1');

  const stable = planRelease({
    ...baseArgs,
    versionCodeInput: '141',
    readSourceVersion: () => ({ versionName: '3.2.0', versionCode: 141 }),
  });
  assert.equal(stable.tag, 'v3.2.0');
  assert.equal(stable.source_sha, MAIN_SHA);

  const rehearsal = planRelease({
    ...baseArgs,
    sourceBranchInput: 'codex/native-beta',
    rehearse: true,
  });
  assert.equal(rehearsal.tag, 'ci-native-rehearsal-42-1');
  assert.equal(rehearsal.version_code, '900001');
});

test('planRelease rejects versionCode regressions, unapproved branches, push triggers, and publishing stable/rehearsal', () => {
  const baseArgs = {
    event: 'workflow_dispatch',
    workflowBranch: 'main',
    workflowSha: MAIN_SHA,
    runId: '42',
    attempt: '1',
    releaseBranchesRaw: BRANCH_MAP,
    resolveBranchSha: () => BETA_SHA,
    readSourceVersion: () => ({ versionName: '3.1.0', versionCode: 127 }),
    listReleases: () => PUBLISHED,
  };

  assert.throws(
    () =>
      planRelease({
        ...baseArgs,
        sourceBranchInput: 'codex/native-beta',
        versionCodeInput: '140',
        betaNumberInput: '14',
        betaTargetInput: '3.2.0',
      }),
    /must exceed the highest published release versionCode \(140/,
  );
  assert.throws(() =>
    planRelease({
      ...baseArgs,
      sourceBranchInput: 'codex/native-beta',
      versionCodeInput: '139',
      betaNumberInput: '14',
      betaTargetInput: '3.2.0',
    }),
  );
  assert.throws(() =>
    planRelease({
      ...baseArgs,
      sourceBranchInput: 'unapproved/branch',
      versionCodeInput: '141',
      betaNumberInput: '1',
    }),
  );
  assert.throws(() =>
    planRelease({
      ...baseArgs,
      event: 'push',
      versionCodeInput: '141',
      betaNumberInput: '14',
    }),
  );
  assert.throws(() =>
    planRelease({
      ...baseArgs,
      sourceBranchInput: 'codex/native-beta',
      rehearse: true,
      publishTest: true,
    }),
  );
  assert.throws(() =>
    planRelease({
      ...baseArgs,
      versionCodeInput: '141',
      publishTest: true,
    }),
  );
  assert.throws(() =>
    planRelease({
      ...baseArgs,
      sourceBranchInput: 'codex/native-beta',
      versionCodeInput: '141',
    }),
  );
});

test('formatReleaseTitle and formatReleaseBody produce clean titles and parseable versionCode metadata', () => {
  assert.equal(formatReleaseTitle('v3.2.0-beta.14', '3.2.0-beta.14', false), 'v3.2.0 Beta 14');
  assert.equal(
    formatReleaseTitle('test-iris-rendering-v3.2.0-beta.2', '3.2.0-beta.2', false),
    'Iris Rendering v3.2.0 Beta 2',
  );
  assert.equal(formatReleaseTitle('v3.2.0', '3.2.0', false), 'v3.2.0');
  assert.equal(formatReleaseTitle('ci-native-rehearsal-1-1', '3.1.0-beta.900001', true), 'ci-native-rehearsal-1-1');

  const body = formatReleaseBody({
    sourceBranch: 'codex/native-beta',
    commit: BETA_SHA,
    versionCode: '141',
    apkSha256: '0'.repeat(64),
  });
  assert.equal(parseReleaseVersionCode(body), 141);
});

test('validateUpgradeVersion enforces version.json baseline for stable and beta candidates', () => {
  const version = { versionName: '3.2.0', versionCode: 141 };
  assert.deepEqual(
    validateUpgradeVersion({
      version,
      beta: undefined,
      releaseCode: '141',
      manifestCode: 141,
      manifestName: '3.2.0',
    }),
    { versionName: '3.2.0', versionCode: 141 },
  );
  assert.deepEqual(
    validateUpgradeVersion({
      version: { versionName: '3.1.0', versionCode: 127 },
      beta: '14',
      betaCode: '141',
      betaTarget: '3.2.0',
      manifestCode: 141,
      manifestName: '3.2.0-beta.14',
    }),
    { versionName: '3.2.0-beta.14', versionCode: 141 },
  );
  assert.throws(() =>
    validateUpgradeVersion({
      version,
      beta: '1',
      betaCode: '141',
      betaTarget: '3.2.0',
      manifestCode: 141,
      manifestName: '3.2.0-beta.1',
    }),
  );
  assert.throws(() =>
    validateUpgradeVersion({
      version,
      beta: undefined,
      releaseCode: '140',
      manifestCode: 140,
      manifestName: '3.2.0',
    }),
  );
});
