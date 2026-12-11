// Usage: node check-rollback.mjs <cloud.db> <previous release directory>
// A release without a declaration predates this contract: only a legacy
// database is safe to hand to it. Never run code from the candidate release.
import { readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { DatabaseSync } from 'node:sqlite';

function databaseMigration(path) {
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
    if (error.code === 'ENOENT') return [0];
    throw error;
  }
  const versions = JSON.parse(declaration).supportedMigrations;
  if (!Array.isArray(versions) || !versions.length || !versions.every(n => Number.isSafeInteger(n) && n >= 0))
    throw new Error('Invalid workspace format declaration');
  return versions;
}

try {
  if (process.argv.length !== 4) throw new Error('Expected a database path and a candidate release directory');
  const version = databaseMigration(process.argv[2]);
  if (!supportedMigrations(process.argv[3]).includes(version))
    throw new Error(`Target release does not declare read/write support for workspace migration ${version}`);
} catch (error) {
  console.error('Refusing code-only rollback:', error.message);
  process.exitCode = 1;
}
