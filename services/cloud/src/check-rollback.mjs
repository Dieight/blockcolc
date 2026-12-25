// Usage: node check-rollback.mjs <cloud.db> <previous release directory>
// A release without a declaration predates this contract: only a legacy
// database is safe to hand to it. Never run code from the candidate release.
import { readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { DatabaseSync } from 'node:sqlite';

function needsSettlementReader(db, table) {
  // A deployed 3.2 server can use the same tables but rejects new document
  // fields. It also cannot revoke grants on unfriend or expire pending files.
  if (table('village_grants') && db.prepare('SELECT 1 FROM village_grants WHERE visit OR build LIMIT 1').get()) return true;
  if (table('blueprint_submissions') &&
      db.prepare("SELECT 1 FROM blueprint_submissions WHERE state='pending' LIMIT 1").get()) return true;
  return ['sync_entries','backup_blocks'].some(name => table(name) && db.prepare(
    `SELECT 1 FROM ${name} WHERE json_type(canonical,'$.villagePlan') IS NOT NULL
        OR json_type(canonical,'$.ambience.spatial') IS NOT NULL
        OR json_type(canonical,'$.value.nextStep') IS NOT NULL LIMIT 1`).get());
}

function needsSandboxReader(db, table) {
  return ['sync_entries','backup_blocks'].some(name => table(name) && db.prepare(
    'SELECT 1 FROM ' + name + " WHERE json_type(canonical,'$.villagePlan.layoutPreset') IS NOT NULL" +
    " OR json_type(canonical,'$.villagePlan.roadStyle') IS NOT NULL" +
    " OR json_type(canonical,'$.villagePlan.roadNodes') IS NOT NULL" +
    " OR json_type(canonical,'$.villagePlan.terrainEdits') IS NOT NULL" +
    " OR EXISTS (SELECT 1 FROM json_each(canonical,'$.villagePlan.sites') AS pin" +
    " WHERE json_type(pin.value,'$.site.elevation') IS NOT NULL) LIMIT 1").get());
}

function needsCountdownReader(db, table) {
  if (table('sync_entries') && db.prepare("SELECT 1 FROM sync_entries WHERE key='$/countdown' LIMIT 1").get()) return true;
  return table('backups') && db.prepare(
    "SELECT 1 FROM backups, json_each(backups.manifest, '$.entries') AS entry WHERE entry.key='$/countdown' LIMIT 1"
  ).get();
}

function databaseMigration(path, formats) {
  try { statSync(path); } catch (error) {
    if (error.code === 'ENOENT') return 0; // No database to downgrade.
    throw error;
  }
  const db = new DatabaseSync(path, { readOnly: true });
  try {
    db.exec('BEGIN'); // One consistent snapshot, including committed WAL frames.
    const table = name => !!db.prepare("SELECT 1 FROM sqlite_schema WHERE type='table' AND name=?").get(name);
    const versions = table('sync_v2_migrations')
      ? db.prepare('SELECT version FROM sync_v2_migrations ORDER BY version').all().map(r => r.version) : [];
    if (versions.length) {
      if (!versions.every(n => Number.isSafeInteger(n) && n > 0) || !versions.includes(2) || !table('sync_entries'))
        throw new Error('Unrecognized workspace migration state');
      if (formats.versions.includes(versions.at(-1)) && !formats.settlements && needsSettlementReader(db,table))
        throw new Error('Target release cannot preserve settlement data or grants');
      if (formats.versions.includes(versions.at(-1)) && !formats.sandbox && needsSandboxReader(db,table))
        throw new Error('Target release cannot preserve advanced sandbox data; keep a compatible release and freeze new writes');

      // Duration-only credit arrived after settlement extensions. A server that
      // merely supports plans and notes can still lack its read-only endpoint.
      if (formats.versions.includes(versions.at(-1)) && !formats.duration && table('duration_construction_v1') &&
          db.prepare('SELECT 1 FROM duration_construction_v1 LIMIT 1').get())
        throw new Error('Target release cannot serve duration construction data');
      if (formats.versions.includes(versions.at(-1)) && !formats.countdown && needsCountdownReader(db,table))
        throw new Error('Target release cannot read countdown workspaces or backups');
      if (formats.versions.includes(versions.at(-1)) && !formats.sharedFocus && table('shared_focus_accounts') &&
          db.prepare('SELECT 1 FROM shared_focus_accounts LIMIT 1').get())
        throw new Error('Target release cannot serve shared-focus accounts; freeze new writes before rollback');
      return versions.at(-1);
    }
    if (table('sync_entries') && db.prepare('SELECT 1 FROM sync_entries LIMIT 1').get())
      throw new Error('Found migrated workspace records without a migration marker');
    if (db.prepare("SELECT 1 FROM sqlite_schema WHERE type='table' LIMIT 1").get() && !table('accounts'))
      throw new Error('Unrecognized database');
    return 0;
  } finally { db.close(); }
}

function supportedMigrations(release) {
  if (!statSync(join(release, 'src/main.mjs')).isFile()) throw new Error('Incomplete target release');
  let declaration;
  try { declaration = readFileSync(join(release, 'src/workspace-formats.json'), 'utf8'); } catch (error) {
    if (error.code === 'ENOENT') return { versions: [0], settlements: false };
    throw error;
  }
  const { supportedMigrations: versions, countdown, settlementExtensions, durationConstruction, settlementSandbox, sharedFocus } = JSON.parse(declaration);
  if (!Array.isArray(versions) || !versions.length || !versions.every(n => Number.isSafeInteger(n) && n >= 0))
    throw new Error('Invalid workspace format declaration');
  return { versions, countdown: countdown === 1, settlements: settlementExtensions === 1, duration: durationConstruction === 1, sandbox: settlementSandbox === 2, sharedFocus: sharedFocus === 1 };
}

try {
  if (process.argv.length !== 4) throw new Error('Expected a database path and a candidate release directory');
  const formats = supportedMigrations(process.argv[3]);
  const version = databaseMigration(process.argv[2],formats);
  if (!formats.versions.includes(version))
    throw new Error(`Target release does not declare read/write support for workspace migration ${version}`);
} catch (error) {
  console.error('Refusing code-only rollback:', error.message);
  process.exitCode = 1;
}
