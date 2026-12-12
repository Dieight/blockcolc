import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { verifyBundledBlueprints } from './verify-bundled-blueprints.mjs';

const source = JSON.parse(readFileSync(new URL('../../../docs/assets/local-blueprints-manifest.json', import.meta.url)));
const holidayIds = 'new-year spring-festival valentine lantern women nowruz songkran labour africa children dragon-boat us-independence france mid-autumn oktoberfest china-national halloween day-of-dead christmas carnival'.split(' ');
function fixture(revision = 2) {
  const manifest = { ...source, assets: source.assets.slice() };
  if (revision === 1) delete manifest.nativeCoreRevision;
  else manifest.nativeCoreRevision = revision;
  const files = new Map();
  function entry(id, category) {
    const bytes = Buffer.from(JSON.stringify({id}));
    const sha256 = createHash('sha256').update(bytes).digest('hex');
    files.set('native-blueprints/' + sha256 + '.json', bytes);
    return { id, category, sha256, bytes: bytes.length };
  }
  const entries = [
    ...['builtin-small-workshop', 'builtin-timber-house', 'builtin-village-chapel',
      ...(revision === 2 ? ['builtin-question-mark'] : [])].map(id => entry(id, 'native')),
    ...holidayIds.map(id => entry('builtin-holiday-' + id + '-v1', 'holiday')),
    entry('builtin-birthday-cake-v1', 'birthday'), entry('builtin-unknown-placeholder', 'placeholder'),
    ...source.assets.map(a => entry(a.id, a.category === 'building' ? 'supplemental' : 'daily')),
  ];
  const sourceHashes = Object.fromEntries(source.assets.map(a => [a.asset, a.assetSha256]));
  return { manifest, entries, files, sourceHashes, verify() {
    files.set('native-blueprints/catalog.json', Buffer.from(JSON.stringify({schema: 1, entries, sourceHashes})));
    return verifyBundledBlueprints({names: [...files.keys()], read(name) {
      assert.ok(files.has(name), 'Missing packaged member'); return files.get(name);
    }}, manifest);
  }};
}

test('verifies the exact historical three-core and question-mark four-core catalog by pinned source manifest', () => {
  assert.equal(fixture(1).verify(), 25 + source.assets.length);
  assert.equal(fixture(2).verify(), 26 + source.assets.length);
  const legacyMismatch = fixture(1); legacyMismatch.manifest.nativeCoreRevision = 2;
  assert.throws(() => legacyMismatch.verify(), /number/);
  const future = fixture(3); assert.throws(() => future.verify(), /revision/);
});

test('rejects substitutions or duplicates even when the total and category counts do not change', () => {
  for (const category of ['native', 'holiday', 'birthday', 'placeholder', 'daily', 'supplemental']) {
    const f = fixture();
    f.entries.find(e => e.category === category).id = 'builtin-unregistered';
    assert.throws(() => f.verify(), /Unexpected/);
  }
  const missing = fixture(); missing.entries.splice(missing.entries.findIndex(e => e.id === 'builtin-question-mark'), 1);
  assert.throws(() => missing.verify(), /number/);
  const swap = fixture(); swap.entries.find(e => e.category === 'daily').category = 'supplemental';
  assert.throws(() => swap.verify(), /category/);
  const duplicate = fixture(); duplicate.entries[1] = duplicate.entries[0];
  assert.throws(() => duplicate.verify(), /duplicate/);
});

test('rejects missing, corrupt, extra or wrongly indexed content and invalid source records', () => {
  const missing = fixture(); missing.files.delete([...missing.files.keys()][0]); assert.throws(() => missing.verify(), /Missing/);
  const corrupt = fixture(); const [name, bytes] = [...corrupt.files][0]; corrupt.files.set(name, Buffer.alloc(bytes.length));
  assert.throws(() => corrupt.verify(), /digest/);
  const stale = fixture(); stale.sourceHashes[stale.manifest.assets[0].asset] = '0'.repeat(64);
  assert.throws(() => stale.verify(), /source blueprint digest/);
  const extra = fixture(); extra.files.set('native-blueprints/unlisted.json', Buffer.from('{}'));
  assert.throws(() => extra.verify(), /Unexpected or missing/);
  const dupSource = fixture(); dupSource.manifest.assets.push(dupSource.manifest.assets[0]); assert.throws(() => dupSource.verify(), /Duplicate source/);
  const wrong = fixture(); wrong.manifest.assets[0] = {...wrong.manifest.assets[0], category: 'x'};
  assert.throws(() => wrong.verify(), /Invalid source/);
});