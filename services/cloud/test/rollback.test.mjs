import test from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { DatabaseSync } from 'node:sqlite';
import { CloudStore } from '../src/store.mjs';
import { createInitialState, execute } from '../build/domain.mjs';
import { splitDomain } from '../src/wire.mjs';

const currentRelease = fileURLToPath(new URL('../', import.meta.url));
const guard = fileURLToPath(new URL('../src/check-rollback.mjs', import.meta.url));
function fixture(t) {
  const dir = mkdtempSync(join(tmpdir(), 'blockcolc-rollback-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const dbPath = join(dir, 'cloud.db');
  const previous = join(dir, 'previous');
  mkdirSync(join(previous, 'src'), { recursive: true });
  writeFileSync(join(previous, 'src/main.mjs'), 'throw new Error("must not execute the previous binary")');
  const check = (release = previous) => {
    const result = spawnSync(process.execPath, [guard, dbPath, release], { encoding: 'utf8' });
    assert.ifError(result.error);
    return result;
  };
  return { dir, dbPath, previous, check };
}

test('a rollback target must read post-migration writes, including committed WAL frames', async t => {
  const f = fixture(t);
  const store = new CloudStore(f.dir);
  try {
    const login = await store.register({ username: 'reader', password: 'offline-fixture-only', name: 'Reader',
      deviceId: 'rollback-device-01', deviceName: 'Test', timeZone: 'UTC' });
    const s = store.authenticate(login.token);
    const base = createInitialState('UTC');
    store.replace(s, { revision: 0, entries: splitDomain(base).entries, requestId: 'initial-data' });
    store.db.exec('CREATE TABLE entries AS SELECT user,key,canonical,sha FROM sync_entries');
    const added = execute(base, { type: 'AddQuickNote', noteId: 'after', text: 'new write' },
      { now: () => new Date('2026-11-26T01:00:00Z') });
    assert.equal(added.ok, true);
    store.replace(s, { revision: 1, entries: splitDomain(added.state).entries, requestId: 'after-migration' });

    assert.equal(store.db.prepare("SELECT 1 FROM entries WHERE key='quickNotes/after'").get(), undefined);
    const refused = f.check();
    assert.equal(refused.status, 1);
    assert.match(refused.stderr, /does not declare read\/write support for workspace migration 3/);
    const safe = f.check(currentRelease);
    assert.equal(safe.status, 0, safe.stderr);
    assert.ok(store.workspace(s).entries['quickNotes/after']);
  } finally { store.close(); }
});

test('checking a missing or legacy DB does not create or change its schema', t => {
  const f = fixture(t);
  assert.equal(f.check().status, 0);
  assert.equal(existsSync(f.dbPath), false);
  const db = new DatabaseSync(f.dbPath);
  try {
    db.exec('CREATE TABLE accounts(id TEXT); CREATE TABLE entries(key TEXT);');
    const schema = db.prepare('SELECT * FROM sqlite_schema ORDER BY name').all();
    assert.equal(f.check().status, 0);
    assert.deepEqual(db.prepare('SELECT * FROM sqlite_schema ORDER BY name').all(), schema);
  } finally { db.close(); }
});

test('unknown migrations, ambiguous DB state, invalid declarations and unreadable data fail closed', t => {
  const f = fixture(t);
  const db = new DatabaseSync(f.dbPath);
  try {
    db.exec('CREATE TABLE accounts(id TEXT); CREATE TABLE sync_entries(key TEXT); INSERT INTO sync_entries VALUES(1);');
    assert.match(f.check(currentRelease).stderr, /without a migration marker/);
    db.exec('CREATE TABLE sync_v2_migrations(version INTEGER PRIMARY KEY); INSERT INTO sync_v2_migrations VALUES(2),(4);');
    assert.match(f.check(currentRelease).stderr, /migration 4/);
    db.exec('DELETE FROM sync_v2_migrations WHERE version=4');
    assert.equal(f.check(currentRelease).status, 0);
    writeFileSync(join(f.previous, 'src/workspace-formats.json'), '{"supportedMigrations":"anything"}');
    assert.equal(f.check().status, 1);
  } finally { db.close(); }
  writeFileSync(f.dbPath, 'not a SQLite database');
  assert.equal(f.check(currentRelease).status, 1);
});

function legacyEntries(state) {
  const { entries } = splitDomain(state);
  entries['$/schemaVersion'] = '15';
  delete entries['$/countdown'];
  return entries;
}

test('legacy V3 server can roll back before use, but never over new settlement records or their backups', async t => {
  const f = fixture(t);
  const store = new CloudStore(f.dir);
  try {
    writeFileSync(join(f.previous, 'src/workspace-formats.json'), '{"supportedMigrations":[0,2,3]}');
    const login = await store.register({ username:'planner', password:'fictional-local-login', name:'A',
      deviceId:'rollback-device-01',deviceName:'Test',timeZone:'UTC' });
    const s = store.authenticate(login.token);
    const base = createInitialState('UTC');
    const write = (revision, state) => store.replace(s,{revision,entries:legacyEntries(state),requestId:'layout-save-'+revision});
    write(0,base);
    assert.equal(f.check().status,0);
    const planned = structuredClone(base);
    planned.worldSettings.villagePlan = { sites:[], lots:[], plaza:{x:16,z:16} };
    write(1,planned);
    assert.match(f.check().stderr,/cannot preserve settlement/);
    assert.equal(f.check(currentRelease).status,0);
    store.backups.capture(s.user,'2026-12-12');
    write(2,base);
    assert.match(f.check().stderr,/cannot preserve settlement/);
    assert.equal(f.check(currentRelease).status,0);
  } finally { store.close(); }
});

test('spatial settings including false block a 3.2 rollback from live or backup data',async t=>{
  const f=fixture(t);
  const store=new CloudStore(f.dir);
  try {
    const formats=join(f.previous,'src/workspace-formats.json');
    writeFileSync(formats,JSON.stringify({supportedMigrations:[0,2,3]}));
    const login=await store.register({username:'audio',password:'fictional-local-login',name:'A',
      deviceId:'rollback-device-02',deviceName:'Test',timeZone:'UTC'});
    const s=store.authenticate(login.token);
    const prefs = {
      focusMinutes: 45, habitFocusMinutes: 25, habitTargetRounds: 12, breakMinutes: 5, focusGlassTransparency: 80,
      lightingQuality: 'cinematic', constructionOutlineVisibility: 'current', themeMode: 'system', fontStyle: 'pixel', language: 'zh-CN',
      showWorldCoordinates: false, returnToFocusReminders: true, autoContinueFocus: false, autoCheckUpdates: false,
      realWeatherEnabled: false, minimalMode: false, quickNotesEnabled: false,
      worldColorAdjustment: { saturation: 100, brightness: 100, contrast: 100 },
      ambience: { enabled: false, primary: 'forest-birds', rainEnabled: false, volume: 30 },
    };
    const write=revision=>store.replace(s,{revision,requestId:'sound-save-'+revision,
      entries:{...legacyEntries(createInitialState('UTC')),'@preferences':JSON.stringify(prefs)}});
    write(0);
    assert.equal(f.check().status,0);
    prefs.ambience.spatial=false;
    write(1);
    assert.match(f.check().stderr,/cannot preserve settlement/);
    prefs.ambience.spatial=true;
    write(2);
    store.backups.capture(s.user,'2026-12-12');
    delete prefs.ambience.spatial;
    write(3);
    assert.match(f.check().stderr,/cannot preserve settlement/);
    assert.equal(f.check(currentRelease).status,0);
    writeFileSync(formats,JSON.stringify({supportedMigrations:[0,2,3],settlementExtensions:1}));
    assert.equal(f.check().status,0);
  } finally { store.close(); }
});

test('duration-only rows require a declaring reader, independently of settlement support',async t=>{
  const f=fixture(t);
  const store=new CloudStore(f.dir);
  try {
    const formats=join(f.previous,'src/workspace-formats.json');
    writeFileSync(formats,JSON.stringify({supportedMigrations:[0,2,3],settlementExtensions:1}));
    assert.equal(f.check().status,0);
    const login=await store.register({username:'ledger',password:'fictional-local-login',name:'A',
      deviceId:'rollback-device-03',deviceName:'Test',timeZone:'UTC'});
    const {user}=store.authenticate(login.token);
    store.db.prepare('INSERT INTO duration_construction_v1 VALUES(?,?,?,?,?,?)')
      .run(user,store.head(user).epoch,1,'[]','null','tombstone');
    assert.match(f.check().stderr,/duration/);
    assert.equal(f.check(currentRelease).status,0);
  } finally { store.close(); }
});

test('countdown data in a live workspace or its daily backup requires a compatible rollback target', t => {
  const f = fixture(t);
  writeFileSync(join(f.previous, 'src/workspace-formats.json'), JSON.stringify({ supportedMigrations:[0,2,3] }));
  const db = new DatabaseSync(f.dbPath);
  try {
    db.exec("CREATE TABLE sync_v2_migrations(version INTEGER); INSERT INTO sync_v2_migrations VALUES(2),(3);"+
      "CREATE TABLE sync_entries(key TEXT, canonical TEXT); CREATE TABLE backups(manifest TEXT);");
    assert.equal(f.check().status, 0);
    db.exec("INSERT INTO sync_entries VALUES('$/countdown','null')");
    assert.match(f.check().stderr, /cannot read countdown/);
    db.exec('DELETE FROM sync_entries');
    db.prepare('INSERT INTO backups VALUES(?)').run(JSON.stringify({entries:{'$/countdown':'digest'}}));
    assert.match(f.check().stderr, /cannot read countdown/);
    assert.equal(f.check(currentRelease).status, 0);
  } finally { db.close(); }
});

test('shared-focus accounts require a rollback target declaring sharedFocus: 1', async t => {
  const f = fixture(t);
  const store = new CloudStore(f.dir);
  try {
    const formats = join(f.previous, 'src/workspace-formats.json');
    writeFileSync(formats, JSON.stringify({ supportedMigrations:[0,2,3], settlementExtensions:1, durationConstruction:1, settlementSandbox:2, countdown:1 }));
    const login = await store.register({ username:'shared', password:'fictional-local-login', name:'S',
      deviceId:'rollback-device-04', deviceName:'Phone', timeZone:'UTC' });
    const s = store.authenticate(login.token);
    const base = createInitialState('UTC');
    store.replace(s, { revision:0, entries:splitDomain(base).entries, requestId:'init-shared-01' });
    assert.equal(f.check().status, 0);
    const head = store.sync.head(s);
    store.sharedFocus.enable(s, { epoch: head.epoch, revision: head.revision });
    assert.match(f.check().stderr, /shared-focus/);
    assert.equal(f.check(currentRelease).status, 0);
    writeFileSync(formats, JSON.stringify({ supportedMigrations:[0,2,3], settlementExtensions:1, durationConstruction:1, settlementSandbox:2, countdown:1, sharedFocus:1 }));
    assert.equal(f.check().status, 0);
  } finally { store.close(); }
});
