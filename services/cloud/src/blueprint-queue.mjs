import { gzipSync, gunzipSync } from 'node:zlib';
import { randomUUID } from 'node:crypto';
import { parseImportedBlueprint } from '../build/domain.mjs';
import { ApiError, canonical, fail, sha } from './wire.mjs';

export const submissionBytes = 8 * 1024 * 1024;
const day = 86400000;
const columns = 'id,title,credit,blocks,state,created,release';
const acceptableText = value => typeof value === 'string' && !/[\p{Cc}\p{Cf}]/u.test(value);
const expand = row => gunzipSync(row.payload, { maxOutputLength: submissionBytes });

function cleanDesign(input) {
  fail(input.permission === 'original-apache-2.0-v1', 'SUBMISSION_PERMISSION');
  fail(acceptableText(input.credit) && input.credit.length <= 48);
  fail(acceptableText(input.blueprint?.title) && input.blueprint.title.length <= 80, 'SUBMISSION_TITLE');
  let blueprint;
  try { blueprint = parseImportedBlueprint(input.blueprint); }
  catch { throw new ApiError(400, 'INVALID_BLUEPRINT'); }
  fail(blueprint.voxels.length <= 60000, 'SUBMISSION_TOO_LARGE', 413);
  const bounds = blueprint.bounds;
  const voxels = blueprint.voxels.map(source => {
    const { sign, ...block } = source;
    if (source.sourceBlockId) {
      fail(/^minecraft:[a-z0-9_.-]+(?:\/[a-z0-9_.-]+)*$/.test(source.sourceBlockId)
        && source.sourceBlockId.length <= 128, 'INVALID_BLUEPRINT');
    }
    return { ...block, x: block.x - bounds.minX, y: block.y - bounds.minY, z: block.z - bounds.minZ };
  });
  voxels.sort((a,b) => a.y-b.y || a.x-b.x || a.z-b.z);
  const digest = sha(canonical(voxels));
  const payload = canonical({
    schemaVersion: 1, title: blueprint.title.trim(), id: 'community-' + digest.slice(0,24),
    bounds: { minX: 0, minY: 0, minZ: 0, maxX: bounds.maxX-bounds.minX, maxY: bounds.maxY-bounds.minY, maxZ: bounds.maxZ-bounds.minZ },
    voxels,
  });
  fail(Buffer.byteLength(payload) <= submissionBytes, 'SUBMISSION_TOO_LARGE', 413);
  return { payload: gzipSync(payload, { level: 3 }), digest, title: blueprint.title.trim(), blocks: voxels.length };
}

/** The app can list only its own receipts, never anyone's pending work.
 * There is deliberately no HTTP route for reading or publishing source files. */
export class BlueprintQueue {
  constructor(db, clock = Date.now) {
    this.db = db;
    this.clock = clock;
    db.exec(`CREATE TABLE IF NOT EXISTS blueprint_submissions(
      id TEXT PRIMARY KEY, user TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
      created INTEGER NOT NULL, state TEXT NOT NULL, digest TEXT NOT NULL, permission TEXT NOT NULL,
      title TEXT NOT NULL, credit TEXT NOT NULL, blocks INTEGER NOT NULL, payload BLOB, release TEXT, reviewed INTEGER);
      CREATE INDEX IF NOT EXISTS submissions_owner ON blueprint_submissions(user,created);
      CREATE INDEX IF NOT EXISTS submissions_queue ON blueprint_submissions(state,created);`);
  }
  expire() {
    const now = this.clock();
    this.db.prepare("UPDATE blueprint_submissions SET state='expired',payload=NULL,reviewed=? WHERE state='pending' AND created<=?")
      .run(now, now-90*day);
    this.db.prepare("DELETE FROM blueprint_submissions WHERE state IN ('expired','rejected','withdrawn') AND reviewed<=?")
      .run(now-30*day);
  }
  list(user) {
    this.expire();
    return { items: this.db.prepare(`SELECT ${columns} FROM blueprint_submissions WHERE user=? ORDER BY created DESC LIMIT 40`).all(user) };
  }
  submit(user, input) {
    this.expire();
    const design = cleanDesign(input);
    const existing = this.db.prepare(`SELECT ${columns} FROM blueprint_submissions WHERE user=? AND digest=? AND state IN ('pending','selected')`)
      .get(user, design.digest);
    if (existing) return { item: existing, duplicate: true };
    const now = this.clock();
    const { pending, today } = this.db.prepare(`SELECT SUM(state='pending') AS pending, SUM(created>=?) AS today
      FROM blueprint_submissions WHERE user=?`).get(now-day, user);
    fail(pending < 4 && today < 8, 'SUBMISSION_QUOTA', 429);
    const used = this.db.prepare('SELECT COALESCE(SUM(length(payload)),0) AS bytes FROM blueprint_submissions').get().bytes;
    fail(used + design.payload.length <= 512*1024*1024, 'SUBMISSION_FULL', 503);
    const id = randomUUID();
    this.db.prepare("INSERT INTO blueprint_submissions VALUES(?,?,?,'pending',?,?,?,?,?,?,NULL,NULL)")
      .run(id, user, now, design.digest, input.permission, design.title, input.credit.trim(), design.blocks, design.payload);
    return { item: this.db.prepare(`SELECT ${columns} FROM blueprint_submissions WHERE id=?`).get(id) };
  }
  withdraw(user, id) {
    this.expire();
    fail(typeof id === 'string' && id.length === 36);
    const result = this.db.prepare("UPDATE blueprint_submissions SET state='withdrawn',payload=NULL,reviewed=? WHERE id=? AND user=? AND state='pending'")
      .run(this.clock(), id, user);
    fail(result.changes === 1, 'SUBMISSION_NOT_PENDING', 409);
    return { withdrawn: true };
  }
  // Accessed only by the local reviewer CLI, with direct database access.
  pending() {
    this.expire();
    return this.db.prepare(`SELECT ${columns},digest FROM blueprint_submissions WHERE state='pending' ORDER BY created`).all();
  }
  readForReview(id) {
    this.expire();
    const row = this.db.prepare(`SELECT ${columns},permission,digest,payload FROM blueprint_submissions WHERE id=? AND state IN ('pending','selected')`).get(id);
    fail(row, 'SUBMISSION_NOT_FOUND', 404);
    const { payload, ...receipt } = row;
    const blueprint = parseImportedBlueprint(JSON.parse(expand(row)));
    fail(sha(canonical(blueprint.voxels)) === row.digest, 'SUBMISSION_CORRUPT');
    return { receipt, blueprint };
  }
  decide(id, release) {
    this.expire();
    const selected = release !== null;
    fail(!selected || (typeof release === 'string' && /^v\d+\.\d+\.\d+(?:-beta\.\d+)?$/.test(release)));
    const update = this.db.prepare(`UPDATE blueprint_submissions SET state=?,release=?,reviewed=?,
      payload=CASE WHEN ? THEN payload ELSE NULL END WHERE id=? AND state='pending'`)
      .run(selected ? 'selected' : 'rejected', release, this.clock(), Number(selected), id);
    fail(update.changes === 1, 'SUBMISSION_NOT_PENDING', 409);
    return { id, release };
  }
}
