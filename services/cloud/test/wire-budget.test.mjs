import test from 'node:test';
import assert from 'node:assert/strict';
import { createInitialState } from '../build/domain.mjs';
import { assembleDomain, splitDomain } from '../src/wire.mjs';
import { createCloudHandler } from '../src/server.mjs';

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

test('shared blueprint assets are parsed and charged once across many buildings without false 413s', () => {
  const domain = createInitialState('UTC');
  const voxels = [];
  for (let i = 0; i < 64; i++) {
    voxels.push({ x: i % 8, y: Math.floor(i / 8), z: 0, materialId: 'stone', stage: 'walls', buildOrder: i * 100 });
  }
  const blueprint = {
    schemaVersion: 1,
    id: 'shared-villa',
    title: 'Shared Villa',
    bounds: { minX: 0, maxX: 7, minY: 0, maxY: 7, minZ: 0, maxZ: 0 },
    voxels,
  };
  domain.buildingBlueprintResources.push({
    id: blueprint.id,
    displayName: blueprint.title,
    blueprint,
    importedAt: '2026-11-26T08:00:00.000Z',
  });
  for (let i = 0; i < 12; i++) {
    domain.projects.push({
      id: `proj-${i}`,
      title: `Project ${i}`,
      kind: 'finite',
      settlementIndex: i,
      blueprintId: blueprint.id,
      importedBlueprint: blueprint,
      createdAt: '2026-11-26T08:00:00.000Z',
      status: 'paused',
      subtaskStructureLocked: false,
      subtasks: [{ id: `sub-${i}`, title: 'Work', order: 0, progressBasisPoints: 0 }],
      habit: null,
    });
    domain.projectConditions.push({
      projectId: `proj-${i}`,
      conditionBasisPoints: 10000,
      inactivityAnchorAt: null,
      assessedMissedPlannedDays: 0,
    });
  }
  const { entries, assets } = splitDomain(domain);
  assert.equal(Object.keys(assets).length, 1);
  const raw = Object.values(entries).reduce((sum, value) => sum + Buffer.byteLength(value), 0);
  const uniqueAssetBytes = Buffer.byteLength(Object.values(assets)[0]);
  let reads = 0;
  const assembled = assembleDomain(
    entries,
    digest => { reads++; return assets[digest]; },
    { maxEntryBytes: raw + 1024, maxExpandedBytes: raw + uniqueAssetBytes },
  );
  assert.equal(reads, 1, 'shared asset should be read and parsed only once');
  assert.equal(assembled.projects.length, 12);
  assert.throws(
    () => assembleDomain(entries, digest => assets[digest], { maxEntryBytes: raw + 1024, maxExpandedBytes: raw + uniqueAssetBytes, maxAssetReferences: 5 }),
    { code: 'WORKSPACE_TOO_LARGE', status: 413 },
  );
});

test('unexpected non-ApiError exceptions return HTTP 500 INTERNAL_ERROR instead of HTTP 400', async () => {
  const seen = [];
  const fakeStore = {
    authenticate() { throw new TypeError('unexpected internal boom'); },
  };
  const handler = createCloudHandler(fakeStore, { onError: name => seen.push(name) });
  let statusCode = 0;
  let body = '';
  const req = {
    method: 'GET',
    url: '/v1/account',
    headers: { authorization: 'Bearer test-token' },
    socket: { remoteAddress: '127.0.0.1' },
  };
  const res = {
    headersSent: false,
    setHeader() {},
    writeHead(code) { statusCode = code; this.headersSent = true; },
    end(payload) { body = payload; },
    destroy() {},
  };
  await handler(req, res, '127.0.0.1');
  assert.equal(statusCode, 500);
  assert.deepEqual(JSON.parse(body), { error: 'INTERNAL_ERROR' });
  assert.deepEqual(seen, ['TypeError']);
});
