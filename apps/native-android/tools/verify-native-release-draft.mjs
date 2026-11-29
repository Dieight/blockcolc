
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';

const directory = resolve(process.argv[2]);
const repository = process.env.GITHUB_REPOSITORY;
const token = process.env.GH_TOKEN;
const rehearsal = process.env.GITHUB_EVENT_NAME === 'push';
const candidate = JSON.parse(readFileSync(resolve(directory, 'candidate.json'), 'utf8'));
const verification = JSON.parse(readFileSync(resolve(directory, 'verification.json'), 'utf8'));
const hash = bytes => createHash('sha256').update(bytes).digest('hex');

assert.match(repository ?? '', /^[a-z0-9_.-]+\/[a-z0-9_.-]+$/i);
assert.ok(token, 'The draft job requires a GitHub token');
assert.match(candidate.commit, /^[0-9a-f]{40}$/);
assert.equal(candidate.commit, process.env.GITHUB_SHA);
assert.match(candidate.version, /^\d+\.\d+\.\d+(?:-beta\.[1-9]\d*)?$/);
assert.match(candidate.versionCode, /^[1-9][0-9]{0,8}$/);
assert.ok(verification.alignedFor16KiB);
assert.equal(verification.rehearsalVerified, rehearsal);
assert.equal(verification.upgradeCandidateVerified, !rehearsal);
assert.equal(candidate.apk, rehearsal ? 'Blockcolc-Actions-Rehearsal.apk' : `Blockcolc-v${candidate.version}.apk`);
const apk = readFileSync(resolve(directory, candidate.apk));
assert.equal(hash(apk), candidate.apkSha256);

const run = process.env.GITHUB_RUN_ID;
const attempt = process.env.GITHUB_RUN_ATTEMPT;
assert.match(run ?? '', /^\d+$/);
assert.match(attempt ?? '', /^\d+$/);
const tag = rehearsal ? `ci-native-rehearsal-${run}-${attempt}` : `v${candidate.version}`;
const base = `https://api.github.com/repos/${repository}`;
const commonHeaders = { Authorization: `Bearer ${token}`, 'X-GitHub-Api-Version': '2022-11-28' };

async function request(url, { method = 'GET', body, contentType = 'application/json', octets = false } = {}) {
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
  if (!response.ok) {
    const failure = await response.json().catch(() => ({}));
    throw new Error(`GitHub ${method} ${new URL(url).pathname}: ${response.status} ${failure.message ?? ''}`);
  }
  if (response.status === 204) return;
  return octets ? Buffer.from(await response.arrayBuffer()) : response.json();
}

let draft;
let completed = false;
try {
  draft = await request(`${base}/releases`, {
    method: 'POST',
    body: JSON.stringify({
      tag_name: tag,
      target_commitish: candidate.commit,
      name: rehearsal ? `Android Actions rehearsal ${run}-${attempt}` : tag,
      body: `Signed candidate for commit ${candidate.commit}. APK SHA-256: ${candidate.apkSha256}`,
      draft: true,
      prerelease: rehearsal || candidate.version.includes('-beta.'),
      make_latest: 'false',
    }),
  });
  assert.ok(Number.isSafeInteger(draft.id) && draft.id > 0);
  assert.equal(draft.draft, true);
  assert.equal(draft.tag_name, tag);
  assert.equal(draft.target_commitish, candidate.commit);

  const assetUrl = new URL(`https://uploads.github.com/repos/${repository}/releases/${draft.id}/assets`);
  assetUrl.searchParams.set('name', candidate.apk);
  const asset = await request(assetUrl, { method: 'POST', body: apk, contentType: 'application/vnd.android.package-archive' });
  assert.equal(asset.name, candidate.apk);
  assert.equal(asset.state, 'uploaded');
  assert.equal(asset.size, apk.length);
  assert.equal(asset.digest, `sha256:${candidate.apkSha256}`);
  assert.ok(Number.isSafeInteger(asset.id) && asset.id > 0);
  const downloaded = await request(`${base}/releases/assets/${asset.id}`, { octets: true });
  assert.equal(hash(downloaded), candidate.apkSha256, 'The downloaded release file differs from the signed candidate');

  const result = {
    tag, releaseId: draft.id, assetId: asset.id, draft: true, rehearsal,
    commit: candidate.commit, apk: candidate.apk, bytes: apk.length, sha256: candidate.apkSha256,
    signerSha256: verification.signerSha256,
  };
  writeFileSync(resolve(directory, 'draft-verification.json'), JSON.stringify(result, null, 2) + '\n');
  console.log(JSON.stringify(result));
  completed = true;
} finally {
  // Delete only the draft created by this run. A verified release candidate stays available for acceptance.
  if ((rehearsal || !completed) && draft?.draft && draft.tag_name === tag && Number.isSafeInteger(draft.id)) {
    await request(`${base}/releases/${draft.id}`, { method: 'DELETE' });
    console.log(`Removed temporary draft ${tag}`);
  }
}
