import test from 'node:test';
import assert from 'node:assert/strict';
import { createInitialState } from '../build/domain.mjs';
import { assembleDomain, splitDomain } from '../src/wire.mjs';

test('stored entry and expanded blueprint byte limits are independent of iteration order', () => {
  const domain = createInitialState('UTC');
  const blueprint = { schemaVersion: 1, id: 'sample', title: '小屋',
    bounds: { minX: 0, maxX: 0, minY: 0, maxY: 0, minZ: 0, maxZ: 0 },
    voxels: [{ x: 0, y: 0, z: 0, materialId: 'stone', stage: 'foundation', buildOrder: 1 }] };
  domain.buildingBlueprintResources.push({ id: blueprint.id, displayName: blueprint.title, blueprint,
    importedAt: '2026-11-26T08:00:00.000Z' });
  const { entries, assets } = splitDomain(domain);
  entries['@plan'] = '{"automaticEnabled":false,"plan":null}';
  const raw = Object.values(entries).reduce((sum, value) => sum + Buffer.byteLength(value), 0);
  const expanded = raw + Buffer.byteLength(Object.values(assets)[0]);
  const assemble = (rows, maxEntryBytes, maxExpandedBytes) =>
    assembleDomain(Object.fromEntries(rows), digest => assets[digest], { maxEntryBytes, maxExpandedBytes });

  for (const rows of [Object.entries(entries), Object.entries(entries).reverse()]) {
    assert.deepEqual(assemble(rows, raw, expanded).buildingBlueprintResources, domain.buildingBlueprintResources);
    assert.throws(() => assemble(rows, raw - 1, expanded), { code: 'WORKSPACE_TOO_LARGE', status: 413 });
    assert.throws(() => assemble(rows, raw, expanded - 1), { code: 'WORKSPACE_TOO_LARGE', status: 413 });
  }
});
