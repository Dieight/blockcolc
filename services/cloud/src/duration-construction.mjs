// The ordinary workspace is intentionally not a transport for this extension.
// This reader never creates schema, accepts an account selector, returns raw
// source rows, or grants a write path to apps / integration tokens.
import {canonical, fail, sha, hashPattern} from './wire.mjs';

export const durationPath = '/v1/duration-construction';
export const durationVersion = 'duration-construction-v1';
const nonnegative = x=>Number.isSafeInteger(x)&&x>=0;
const fields = (object,names) => fail(object && !Array.isArray(object) &&
  canonical(Object.keys(object).sort()) === canonical(names.split(' ').sort()),'DURATION_BAD_PROJECTION',409);

// Only invoked by the normal store bootstrap, not by a GET.
export function installDurationConstruction(db) {
  db.exec('CREATE TABLE IF NOT EXISTS duration_construction_v1('+
    'user TEXT PRIMARY KEY REFERENCES accounts(id) ON DELETE CASCADE,epoch TEXT NOT NULL,'+
    'revision INTEGER NOT NULL CHECK(revision>=1),ledger TEXT NOT NULL,projection TEXT NOT NULL,digest TEXT NOT NULL)');
}

// Carry every millisecond. The policy is frozen when credit is posted; neither
// a changed preference nor a client refresh can reprice a previous bucket.
export function durationBalance({roundMs,targetRounds,totalMs}) {
  fail(nonnegative(roundMs) && roundMs >= 60000 && roundMs <= 10800000 && roundMs%60000 === 0 &&
    nonnegative(targetRounds) && targetRounds >= 10 && targetRounds <= 30 &&
    nonnegative(totalMs) && totalMs <= 864000000000,'DURATION_BAD_BALANCE',409);
  const rounds=Math.floor(totalMs/roundMs);
  return {rounds,buildings:Math.floor(rounds/targetRounds),remainingRounds:rounds%targetRounds,remainderMs:totalMs%roundMs};
}

export function validateDurationProjection(p) {
  if (p === null) return;
  fields(p,'traceable totalMs untrustedMs rows untrustedRows balances buildings');
  fail(p.traceable === false && nonnegative(p.rows) && p.rows > 0 && p.rows <= 10000 &&
    nonnegative(p.totalMs) && p.totalMs > 0 && p.totalMs <= 86400000*p.rows &&
    nonnegative(p.untrustedRows) && p.untrustedRows <= p.rows && nonnegative(p.untrustedMs) &&
    p.untrustedMs <= p.totalMs && p.untrustedMs <= 86400000*p.untrustedRows &&
    p.totalMs-p.untrustedMs <= 86400000*(p.rows-p.untrustedRows) && (p.untrustedRows === 0) === (p.untrustedMs === 0) &&
    Array.isArray(p.balances) && p.balances.length > 0 && p.balances.length <= 32 &&
    Array.isArray(p.buildings) && p.buildings.length <= 128,'DURATION_BAD_PROJECTION',409);
  const counts = p.balances.map(()=>0), ids = new Set(), policies = new Set();
  for (const row of p.buildings) {
    fields(row,'id blueprintId asset policy');
    fail(typeof row.id === 'string' && hashPattern.test(row.id) && !ids.has(row.id) &&
      typeof row.blueprintId === 'string' && /^builtin-[a-z0-9-]{1,128}$/.test(row.blueprintId) &&
      (row.asset === null || (typeof row.asset === 'string' && hashPattern.test(row.asset))) &&
      nonnegative(row.policy) && row.policy < counts.length,'DURATION_BAD_BUILDING',409);
    ids.add(row.id);
    counts[row.policy]++;
  }
  let total=0;
  for (const [i,b] of p.balances.entries()) {
    fields(b,'roundMs targetRounds totalMs');
    const {roundMs:r,targetRounds:t,totalMs:ms} = b;
    const key=r+':'+t;
    fail(durationBalance(b).buildings === counts[i] && ms > 0 && !policies.has(key),'DURATION_BAD_BALANCE',409);
    total+=ms;
    policies.add(key);
  }
  fail(total === p.totalMs,'DURATION_INCONSISTENT_TOTAL',409);
}

export function durationEnvelope(accountId,epoch,revision,projection) {
  fail(nonnegative(revision) && (revision>0 || projection===null),'DURATION_INVALID_REVISION',409);
  validateDurationProjection(projection);
  const document = {kind:durationVersion,accountId,epoch,revision,projection};
  const wire = canonical(document);
  fail(Buffer.byteLength(wire) <= 60*1024,'DURATION_PROJECTION_TOO_LARGE',413);
  return {...document,digest:sha(wire)};
}

export function readDurationConstruction(store,session) {
  store.assertSession(session);
  fail(store.db.prepare("SELECT 1 FROM sqlite_master WHERE type='table' AND name='duration_construction_v1'").get(),
    'NOT_FOUND',404);
  // A replacement account epoch cannot inherit an earlier projection.
  const row=store.db.prepare(
    'SELECT h.epoch,d.revision,d.projection,d.digest FROM heads h LEFT JOIN duration_construction_v1 d '+
    'ON d.user=h.user AND d.epoch=h.epoch WHERE h.user=?'
  ).get(session.user);
  fail(row,'UNAUTHORIZED',401);
  if (row.revision == null) return durationEnvelope(session.user,row.epoch,0,null);
  fail(typeof row.projection==='string' && row.projection.length <= 60*1024,'DURATION_BAD_PROJECTION',409);
  const result=durationEnvelope(session.user,row.epoch,row.revision,JSON.parse(row.projection));
  fail(row.digest===result.digest,'DURATION_INTEGRITY',409);
  return result;
}
