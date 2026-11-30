
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { setTimeout } from 'node:timers/promises';

const directory = resolve(process.argv[2]);
const repository = process.env.GITHUB_REPOSITORY;
const token = process.env.GH_TOKEN;
const sourceBranch = process.env.CANDIDATE_SOURCE_BRANCH;
const sourceSha = process.env.CANDIDATE_SOURCE_SHA;
const tag = process.env.CANDIDATE_RELEASE_TAG;
const rehearsal = process.env.CANDIDATE_REHEARSAL === 'true';
const publish = process.env.CANDIDATE_PUBLISH === 'true';
const candidate = JSON.parse(readFileSync(resolve(directory, 'candidate.json'), 'utf8'));
const verification = JSON.parse(readFileSync(resolve(directory, 'verification.json'), 'utf8'));
const hash = bytes => createHash('sha256').update(bytes).digest('hex');

assert.match(repository ?? '', /^[a-z0-9_.-]+\/[a-z0-9_.-]+$/i);
assert.ok(token, 'The draft job requires a GitHub token');
assert.match(candidate.commit, /^[0-9a-f]{40}$/);
assert.equal(candidate.commit, sourceSha);
assert.match(candidate.version, /^\d+\.\d+\.\d+(?:-beta\.[1-9]\d*)?$/);
assert.match(candidate.versionCode, /^[1-9][0-9]{0,8}$/);
assert.ok(verification.alignedFor16KiB);
assert.equal(verification.rehearsalVerified, rehearsal);
assert.equal(verification.upgradeCandidateVerified, !rehearsal);
assert.equal(candidate.apk, rehearsal ? 'Blockcolc-Actions-Rehearsal.apk' : `Blockcolc-v${candidate.version}.apk`);
const assets = [{ apk: candidate.apk, sha256: candidate.apkSha256 }];
if (process.env.CANDIDATE_HAS_IRIS === 'true') {
  const splits = JSON.parse(readFileSync(resolve(directory, 'iris-verification.json'), 'utf8'));
  assert.deepEqual(splits.map(split => split.abi), ['arm64-v8a', 'x86_64']);
  for (const split of splits) {
    assert.equal(split.apk, `Blockcolc-Iris-${candidate.version}-${split.abi}.apk`);
    assert.match(split.sha256, /^[0-9a-f]{64}$/);
    assert.ok(Number.isSafeInteger(split.bytes) && split.bytes > 0 && split.bytes <= 250_000_000);
    assets.push(split);
  }
}

const prerelease = rehearsal || candidate.version.includes('-beta.');
assert.ok(!publish || (prerelease && !rehearsal));
assert.match(sourceBranch, /^[a-zA-Z0-9][a-zA-Z0-9._/-]*$/);
if (rehearsal) {
  assert.match(tag, /^ci-native-rehearsal-\d+-\d+$/);
} else if (tag !== 'v' + candidate.version) {
  assert.ok(prerelease);
  assert.match(tag, /^test-[a-z][a-z0-9-]*-v\d+\.\d+\.\d+-beta\.[1-9]\d*$/);
  assert.ok(tag.endsWith('-v' + candidate.version));
}
const base = `https://api.github.com/repos/${repository}`;
const commonHeaders = { Authorization: `Bearer ${token}`, 'X-GitHub-Api-Version': '2022-11-28' };

async function request(url, { method = 'GET', body, contentType = 'application/json', octets = false, missingOk = false } = {}) {
  const response = await fetch(url, {
    method,
    headers: {
      ...commonHeaders,
      Accept: octets ? 'application/octet-stream' : 'application/vnd.github+json',
      ...(body ? { 'Content-Type': contentType } : {}),
    },
    body,
    signal: AbortSignal.timeout(180_000),
  });
  if (missingOk && response.status === 404) return null;
  if (!response.ok) {
    const failure = await response.json().catch(() => ({}));
    throw new Error(`GitHub ${method} ${new URL(url).pathname}: ${response.status} ${failure.message ?? ''}`);
  }
  if (response.status === 204) return;
  return octets ? Buffer.from(await response.arrayBuffer()) : response.json();
}

const tagRef = base + '/git/ref/tags/' + encodeURIComponent(tag);
const releaseForTag = base + '/releases/tags/' + encodeURIComponent(tag);
assert.equal(await request(tagRef, { missingOk: true }), null, 'The release tag already exists');
assert.equal(await request(releaseForTag, { missingOk: true }), null, 'A release already uses this version');

let draft;
let completed = false;
let publishStarted = false;
try {
  draft = await request(`${base}/releases`, {
    method: 'POST',
    body: JSON.stringify({
      tag_name: tag,
      target_commitish: candidate.commit,
      name: tag,
      body: `Source branch ${sourceBranch}, commit ${candidate.commit}. APK SHA-256 ${candidate.apkSha256}.`,
      draft: true,
      prerelease,
      make_latest: 'false',
    }),
  });
  assert.ok(Number.isSafeInteger(draft.id) && draft.id > 0);
  assert.equal(draft.draft, true);
  assert.equal(draft.tag_name, tag);
  assert.equal(draft.target_commitish, candidate.commit);

  const verifiedAssets = [];
  for (const expected of assets) {
    const apk = readFileSync(resolve(directory, expected.apk));
    assert.equal(hash(apk), expected.sha256);
    if (expected.bytes !== undefined) assert.equal(apk.length, expected.bytes);
    const assetUrl = new URL(`https://uploads.github.com/repos/${repository}/releases/${draft.id}/assets`);
    assetUrl.searchParams.set('name', expected.apk);
    const asset = await request(assetUrl, { method: 'POST', body: apk, contentType: 'application/vnd.android.package-archive' });
    assert.equal(asset.name, expected.apk);
    assert.equal(asset.state, 'uploaded');
    assert.equal(asset.size, apk.length);
    assert.equal(asset.digest, `sha256:${expected.sha256}`);
    assert.ok(Number.isSafeInteger(asset.id) && asset.id > 0);
    const downloaded = await request(`${base}/releases/assets/${asset.id}`, { octets: true });
    assert.equal(hash(downloaded), expected.sha256, 'The downloaded release file differs from its signed candidate');
    verifiedAssets.push({ name: expected.apk, bytes: apk.length, sha256: expected.sha256, assetId: asset.id });
  }

  if (publish) {
    publishStarted = true;
    draft = await request(`${base}/releases/${draft.id}`, {
      method: 'PATCH',
      body: JSON.stringify({ draft: false, prerelease: true, make_latest: 'false' }),
    });
    assert.equal(draft.draft, false);
    assert.equal(draft.prerelease, true);
    let ref = await request(tagRef, { missingOk: true });
    for (const milliseconds of [1_000, 2_000, 4_000]) {
      if (ref) break;
      await setTimeout(milliseconds);
      ref = await request(tagRef, { missingOk: true });
    }
    assert.equal(ref?.object.sha, sourceSha, 'The published tag must point to the built source');
  }

  const result = {
    tag, releaseId: draft.id, assetId: verifiedAssets[0].assetId, draft: draft.draft, rehearsal,
    sourceBranch, commit: candidate.commit, apk: candidate.apk, bytes: verifiedAssets[0].bytes, sha256: candidate.apkSha256,
    assets: verifiedAssets,
    signerSha256: verification.signerSha256,
  };
  writeFileSync(resolve(directory, 'draft-verification.json'), JSON.stringify(result, null, 2) + '\n');
  console.log(JSON.stringify(result));
  completed = true;
} finally {
  // Delete only the draft created by this run. A verified release candidate stays available for acceptance.
  if ((rehearsal || (!completed && !publishStarted)) && draft?.draft && draft.tag_name === tag && Number.isSafeInteger(draft.id)) {
    await request(`${base}/releases/${draft.id}`, { method: 'DELETE' });
    console.log(`Removed temporary draft ${tag}`);
  }
}
