import { readFileSync } from 'node:fs';
import { build } from '../../../node_modules/esbuild/lib/main.js';
import { fileURLToPath } from 'node:url';
import assert from 'node:assert/strict';
import { readApk } from '../../../apps/native-android/tools/native-apk-identity.mjs';
import { canonical, sha } from '../src/canonical.mjs';

const root = new URL('../', import.meta.url);
const catalog = JSON.parse(readFileSync(new URL('../../../docs/assets/local-blueprints-manifest.json', import.meta.url), 'utf8'));
// A clean cloud build has the tracked ZIP, not the developer's extracted files.
// Bind the public ID to the *portable* Android snapshot, not the raw ZIP digest.
const archive = fileURLToPath(new URL('../../../apps/native-android/ci-assets/local-blueprints.zip', import.meta.url));
assert.equal(sha(readFileSync(archive)), catalog.ciAssetArchiveSha256);
const zip = readApk(archive);
const publicBlueprints = ['builtin-small-workshop', 'builtin-timber-house', 'builtin-village-chapel',
  'builtin-question-mark'].map(id => [id, null]);
for (const item of catalog.assets.filter(item => item.category === 'building')) {
  const bytes = zip.read(item.asset);
  assert.equal(sha(bytes), item.assetSha256);
  const blueprint = JSON.parse(bytes);
  assert.equal(blueprint.id, item.id);
  // NativeBlueprintLibrary.importedSnapshot
  for (const voxel of blueprint.voxels) {
    const n = voxel.buildOrder;
    voxel.stage = n < 1800 ? 'foundation' : n < 3800 ? 'frame' : n < 6500 ? 'walls' : n < 8800 ? 'roof' : 'details';
  }
  publicBlueprints.push([item.id, sha(canonical(blueprint))]);
}
assert.equal(new Map(publicBlueprints).size, publicBlueprints.length);
await build({footer:{js:'export const publicBlueprints = ' + JSON.stringify(publicBlueprints) + ';'},entryPoints:[fileURLToPath(new URL('../../../packages/domain/src/index.ts',import.meta.url))],
  bundle:true,format:'esm',platform:'node',target:'node24',outfile:fileURLToPath(new URL('build/domain.mjs',root)),
  logLevel:'warning',sourcemap:false});
