
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { LOCAL_BUILTIN_SOURCES } from '../../../packages/voxel/src/local-blueprint-sources.ts';
import { readApk } from './native-apk-identity.mjs';

const root = fileURLToPath(new URL('../../../', import.meta.url));
const manifest = JSON.parse(readFileSync(resolve(root, 'docs/assets/local-blueprints-manifest.json'), 'utf8'));
const archive = resolve(root, 'apps/native-android/ci-assets/local-blueprints.zip');
const sha256 = bytes => createHash('sha256').update(bytes).digest('hex');

assert.equal(manifest.ciAssetArchive, 'apps/native-android/ci-assets/local-blueprints.zip');
assert.equal(sha256(readFileSync(archive)), manifest.ciAssetArchiveSha256, 'CI blueprint archive digest differs from manifest');
const assets = readApk(archive);
const expected = Object.entries(LOCAL_BUILTIN_SOURCES);
const records = new Map(manifest.assets.map(entry => [entry.id, entry]));
assert.equal(records.size, expected.length, 'Manifest must cover every registered supplemental blueprint');
assert.equal(assets.names.length, expected.length, 'Unexpected files in CI blueprint archive');

const payloads = expected.map(([filename, source]) => {
  assert.match(source.id, /^builtin-local-[a-z0-9-]+$/);
  const group = source.category === 'building' ? 'buildings' : 'daily-rewards';
  const member = `packages/voxel/src/local-blueprints/${group}/${source.id}.json`;
  const record = records.get(source.id);
  assert.ok(record, 'Missing blueprint manifest entry: ' + source.id);
  assert.equal(record.source, filename);
  assert.equal(record.category, source.category);
  assert.equal(record.asset, member);
  const data = assets.read(member);
  assert.equal(data.length, record.assetBytes, 'Invalid size for ' + member);
  assert.equal(sha256(data), record.assetSha256, 'Invalid digest for ' + member);
  const blueprint = JSON.parse(data);
  assert.equal(blueprint.id, source.id);
  assert.equal(blueprint.title, filename.replace(/\.litematic$/u, ''));
  const target = resolve(root, member);
  if (existsSync(target)) assert.ok(readFileSync(target).equals(data), 'Different local blueprint exists: ' + member);
  return { target, data };
});

for (const { target, data } of payloads) {
  if (!existsSync(target)) {
    mkdirSync(dirname(target), { recursive: true });
    writeFileSync(target, data, { flag: 'wx' });
  }
}

console.log(JSON.stringify({
  blueprints: payloads.length,
  supplemental: expected.filter(([, entry]) => entry.category === 'building').length,
  daily: expected.filter(([, entry]) => entry.category === 'daily-reward').length,
}));
