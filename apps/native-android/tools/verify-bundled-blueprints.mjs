import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';

// Release policy runs from protected main. The pinned source manifest selects
// a known catalog generation; candidate code or catalog totals aren't policy.
const LEGACY_CORE = ['builtin-small-workshop', 'builtin-timber-house', 'builtin-village-chapel'];
const HOLIDAYS = [
  'new-year', 'spring-festival', 'valentine', 'lantern', 'women', 'nowruz', 'songkran', 'labour',
  'africa', 'children', 'dragon-boat', 'us-independence', 'france', 'mid-autumn', 'oktoberfest',
  'china-national', 'halloween', 'day-of-dead', 'christmas', 'carnival',
];

export function verifyBundledBlueprints(apk, manifest) {
  assert.equal(manifest.schemaVersion, 1, 'Unsupported source blueprint manifest');
  const revision = Object.hasOwn(manifest, 'nativeCoreRevision') ? manifest.nativeCoreRevision : 1;
  assert.ok(revision === 1 || revision === 2, 'Unsupported native core blueprint revision');
  const expected = new Map();
  function expect(id, category) {
    assert.ok(!expected.has(id), 'Duplicate source blueprint: ' + id);
    expected.set(id, category);
  }
  for (const id of LEGACY_CORE) expect(id, 'native');
  if (revision === 2) expect('builtin-question-mark', 'native');
  for (const id of HOLIDAYS) expect('builtin-holiday-' + id + '-v1', 'holiday');
  expect('builtin-birthday-cake-v1', 'birthday');
  expect('builtin-unknown-placeholder', 'placeholder');
  assert.ok(Array.isArray(manifest.assets), 'Missing supplemental blueprint manifest');
  for (const source of manifest.assets) {
    assert.match(source.id, /^builtin-local-[a-z0-9-]+$/);
    assert.ok(['building', 'daily-reward'].includes(source.category), 'Invalid source blueprint category');
    expect(source.id, source.category === 'building' ? 'supplemental' : 'daily');
  }

  const directory = 'native-blueprints/';
  const catalog = JSON.parse(apk.read(directory + 'catalog.json'));
  assert.equal(catalog.schema, 1, 'Unsupported packaged blueprint catalog');
  for (const source of manifest.assets) {
    const group = source.category === 'building' ? 'buildings' : 'daily-rewards';
    assert.equal(source.asset, `packages/voxel/src/local-blueprints/${group}/${source.id}.json`, 'Invalid source blueprint path');
    assert.match(source.assetSha256, /^[0-9a-f]{64}$/);
    assert.equal(catalog.sourceHashes?.[source.asset], source.assetSha256, 'Wrong source blueprint digest: ' + source.id);
  }
  assert.ok(Array.isArray(catalog.entries), 'APK must include a blueprint catalog');
  assert.equal(catalog.entries.length, expected.size, 'Wrong number of registered blueprints');
  const files = [directory + 'catalog.json'];
  for (const entry of catalog.entries) {
    assert.ok(expected.has(entry.id), 'Unexpected or duplicate packaged blueprint: ' + entry.id);
    assert.equal(entry.category, expected.get(entry.id), 'Wrong category for ' + entry.id);
    expected.delete(entry.id);
    assert.match(entry.sha256, /^[0-9a-f]{64}$/);
    const member = directory + entry.sha256 + '.json';
    const bytes = apk.read(member);
    assert.equal(bytes.length, entry.bytes, 'Wrong blueprint size: ' + entry.id);
    assert.equal(createHash('sha256').update(bytes).digest('hex'), entry.sha256, 'Wrong blueprint digest: ' + entry.id);
    assert.equal(JSON.parse(bytes).id, entry.id, 'Wrong blueprint payload: ' + entry.id);
    files.push(member);
  }
  assert.deepEqual([...expected.keys()], [], 'Missing packaged blueprints');
  assert.deepEqual(apk.names.filter(n => n.startsWith(directory) && !n.endsWith('/')).sort(), files.sort(),
    'Unexpected or missing content-addressed blueprint files');
  return catalog.entries.length;
}
