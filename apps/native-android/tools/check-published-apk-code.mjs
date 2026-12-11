import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { closeSync, existsSync, mkdtempSync, openSync, readFileSync, readdirSync, readSync, rmdirSync, statSync, unlinkSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const MAX_APK = 512 * 1024 * 1024;
const MAX_CODE = 2_147_483_647;
const shaPattern = /^[a-f0-9]{64}$/;
const ledgerFile = new URL('../../../tools/published-apk-ledger.json', import.meta.url);
const configFile = new URL('../../../tools/release-config.json', import.meta.url);

function checkRecord(record) {
  assert.ok(typeof record.package === 'string' && record.package.length > 0, 'Missing manifest package');
  assert.ok(Number.isSafeInteger(record.versionCode) && record.versionCode > 0 && record.versionCode <= MAX_CODE, 'Invalid APK versionCode');
}

export function assertPublishedApkAdvance({candidate, packageId, ledger, releases, inspect}) {
  const code = Number(candidate);
  assert.ok(Number.isSafeInteger(code) && code > 0 && code < 900_000, 'Candidate must use a real Android versionCode below 900000');
  assert.equal(ledger.schema, 1, 'Unsupported published APK ledger');
  assert.ok(Array.isArray(ledger.assets) && Array.isArray(releases), 'Incomplete release history');
  const known = new Map();
  let highest = {code: 0, tag: null};
  function count(record, tag) {
    checkRecord(record);
    if (record.package === packageId && record.versionCode > highest.code) highest = {code: record.versionCode, tag};
  }
  // This floor survives deletions, replaced attachments and edited release notes.
  for (const record of ledger.assets) {
    assert.ok(typeof record.tag === 'string' && record.tag.length > 0, 'Missing published ledger tag');
    assert.match(record.sha256, shaPattern);
    assert.ok(!known.has(record.sha256), 'Duplicate published APK fingerprint');
    known.set(record.sha256, record);
    count(record, record.tag);
  }
  for (const release of releases) {
    assert.ok(typeof release.draft === 'boolean' && typeof release.tag_name === 'string', 'Incomplete GitHub release');
    if (release.draft) continue;
    assert.ok(Array.isArray(release.assets), 'Missing GitHub asset listing');
    for (const asset of release.assets) {
      assert.ok(asset && typeof asset.name === 'string' && asset.name.length > 0, 'Incomplete GitHub asset metadata');
      if (!/\.apk$/i.test(asset.name) && asset.content_type !== 'application/vnd.android.package-archive') continue;
      assert.equal(asset.state, 'uploaded', 'Incomplete published APK: ' + release.tag_name);
      assert.ok(Number.isSafeInteger(asset.id) && asset.id > 0 && Number.isSafeInteger(asset.size) &&
        asset.size > 0 && asset.size <= MAX_APK, 'Invalid published APK asset: ' + release.tag_name);
      assert.match(asset.digest ?? '', /^sha256:[0-9a-f]{64}$/, 'Missing GitHub APK digest: ' + release.tag_name);
      const digest = asset.digest.slice(7);
      const record = known.get(digest) ?? inspect(asset);
      count(record, release.tag_name);
      known.set(digest, record);
    }
  }
  assert.ok(code > highest.code,
    `Android versionCode ${code} must exceed the highest published APK versionCode (${highest.code} on ${highest.tag})`);
  return highest;
}

export function inspectDownloadedApk(file, asset, badging) {
  assert.equal(statSync(file).size, asset.size, 'Downloaded APK size differs from GitHub');
  const hash = createHash('sha256'), fd = openSync(file, 'r'), buf = Buffer.alloc(256 * 1024);
  try {
    for (let n; (n = readSync(fd, buf)) > 0;) hash.update(buf.subarray(0, n));
  } finally { closeSync(fd); }
  assert.equal('sha256:' + hash.digest('hex'), asset.digest, 'Downloaded APK digest differs from GitHub');
  const packageLine = /^package: .*$/m.exec(badging(file))?.[0] ?? '';
  const record = {package: /\bname='([^']+)'/.exec(packageLine)?.[1], versionCode: Number(/\bversionCode='(\d+)'/.exec(packageLine)?.[1])};
  checkRecord(record);
  return record;
}

function readBadging(file) {
  const sdk = process.env.ANDROID_HOME || process.env.ANDROID_SDK_ROOT ||
    (process.env.LOCALAPPDATA && path.join(process.env.LOCALAPPDATA, 'Android', 'Sdk'));
  assert.ok(sdk, 'Android Build Tools are required to read a previously unseen APK digest');
  const dir = path.join(sdk, 'build-tools');
  const aapt2 = readdirSync(dir).filter(v => /^\d+\.\d+\.\d+$/.test(v))
    .sort((a,b) => b.localeCompare(a, 'en', {numeric:true}))
    .map(v => path.join(dir, v, process.platform === 'win32' ? 'aapt2.exe' : 'aapt2')).find(existsSync);
  assert.ok(aapt2, 'Missing aapt2 for published APK verification');
  return execFileSync(aapt2, ['dump','badging',file], {encoding:'utf8',maxBuffer:4*1024*1024,timeout:60_000});
}

export function checkPublishedApkCode(candidate, repository = process.env.GITHUB_REPOSITORY) {
  assert.match(repository ?? '', /^[\w.-]+\/[\w.-]+$/);
  function pages(endpoint) {
    const raw = JSON.parse(execFileSync('gh', ['api','--paginate','--slurp',`repos/${repository}/${endpoint}?per_page=100`],
      {encoding:'utf8',maxBuffer:32*1024*1024,timeout:90_000}));
    assert.ok(Array.isArray(raw) && raw.length > 0 && raw.every(Array.isArray), 'Incomplete paginated release response');
    return raw.flat();
  }
  const releases = pages('releases');
  for (const release of releases) {
    // Larger embedded lists can hit an API page boundary. Get the full asset
    // endpoint rather than trusting a possibly truncated embedded page.
    if (!release.draft && release.assets?.length >= 30) {
      assert.ok(Number.isSafeInteger(release.id) && release.id > 0, 'Missing release ID for asset pagination');
      release.assets = pages(`releases/${release.id}/assets`);
    }
  }
  const highest = assertPublishedApkAdvance({
    candidate, packageId: JSON.parse(readFileSync(configFile)).packageId,
    ledger: JSON.parse(readFileSync(ledgerFile)), releases,
    inspect(asset) {
      const dir = mkdtempSync(path.join(tmpdir(),'blockcolc-history-')), apk = path.join(dir,'release.apk');
      try {
        const fd = openSync(apk,'wx',0o600);
        try {
          execFileSync('gh',['api','-H','Accept: application/octet-stream',`repos/${repository}/releases/assets/${asset.id}`],
            {stdio:['ignore',fd,'inherit'],timeout:180_000});
        } finally { closeSync(fd); }
        return inspectDownloadedApk(apk, asset, readBadging);
      } finally {
        if (existsSync(apk)) unlinkSync(apk);
        rmdirSync(dir);
      }
    },
  });
  console.log(`Published APK high-water mark: ${highest.code} (${highest.tag ?? 'none'}); candidate ${candidate}.`);
  return highest;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  checkPublishedApkCode(process.argv[2]);
}