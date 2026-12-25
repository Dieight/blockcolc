import { isDeepStrictEqual } from 'node:util';
import { arrays, assetSlot, canonical, fail, identity, sha, singletons, storedFocusFacts,
  validateExtra, validateKey, validatePlanDomain } from './wire.mjs';
import { focusEffect, hasOverlappingHistory } from './sync-v2.mjs';
import { SharedPlan } from './shared-plan.mjs';

// Only repository-owned, already validated facts may enter here. No client
// command may supply a row, an asset reference, a timestamp or a report id.
export function loadPlan(cloud, user) {
  const entries = cloud.entries(user);
  const assets = new Map(cloud.db.prepare('SELECT sha,bytes FROM assets WHERE user=?').all(user).map(v=>[v.sha,v.bytes]));
  const limits = cloud.workspaceValidation.limits;
  let entryBytes,expandedBytes;
  const state = storedFocusFacts(entries,key=>{
    fail(assets.has(key),'MISSING_ASSET',409);
    return assets.get(key);
  },{...limits,onSize:(raw,expanded)=>{entryBytes=raw;expandedBytes=expanded;}});
  const machine = new SharedPlan(state,JSON.parse(entries['@plan'] ?? 'null'));
  return {entries,machine,assets,entryBytes,expandedBytes};
}

function changedRows(entries, machine, { allowDeletes = false } = {}) {
  const changes = [];
  const add = (key,value) => {
    const wire = canonical(value);
    if (wire === entries[key]) return;
    validateKey(key);
    fail(focusEffect(key),'UNEXPECTED_FOCUS_EFFECT',409);
    fail(Buffer.byteLength(wire)<=4*1024*1024,'ENTITY_TOO_LARGE',413);
    changes.push({key,canonical:wire});
  };
  const remove = key => {
    if (entries[key] == null) return;
    validateKey(key);
    fail(focusEffect(key),'UNEXPECTED_FOCUS_EFFECT',409);
    changes.push({key,canonical:null});
  };
  const state = machine.state;
  // Preserve existing ordering and the original wire representation of
  // unaffected rows. Different clients may use non-contiguous ordinals.
  for (const name of singletons) {
    const key = '$/'+name;
    if (!isDeepStrictEqual(state[name],JSON.parse(entries[key]))) add(key,state[name]);
  }
  for (const section of arrays) {
    let ordinal = -1;
    const fresh = [];
    const present = new Set();
    for (const value of state[section]) {
      const key = section+'/'+identity(section,value);
      present.add(key);
      if (entries[key] == null) {
        fresh.push({key,value});
        continue;
      }
      const old = JSON.parse(entries[key]);
      ordinal = Math.max(ordinal,old.ordinal);
      if (!isDeepStrictEqual(value,old.value)) add(key,{ordinal:old.ordinal,value});
    }
    for (const {key,value} of fresh) {
      fail(++ordinal<=100000,'WORKSPACE_TOO_LARGE',413);
      add(key,{ordinal,value});
    }
    if (allowDeletes) {
      const prefix = section + '/';
      for (const existingKey of Object.keys(entries)) {
        if (existingKey.startsWith(prefix) && !present.has(existingKey)) {
          remove(existingKey);
        }
      }
    }
  }
  add('@plan',machine.extra);
  return changes;
}

export function savePlan(cloud,user,context,now,{ allowDeletes = false } = {}) {
  const {entries,machine,assets} = context;
  const changes = changedRows(entries,machine,{ allowDeletes });
  if (!changes.length) return false;
  const {maxEntryBytes,maxExpandedBytes} = cloud.workspaceValidation.limits;
  const refs = new Set(machine.state.projects.map(p=>p.importedBlueprint?.$asset));
  let {entryBytes,expandedBytes} = context;
  for (const change of changes) {
    const old = entries[change.key];
    const delta = (change.canonical == null ? 0 : Buffer.byteLength(change.canonical)) - Buffer.byteLength(old ?? '');
    entryBytes += delta;
    expandedBytes += delta;
    const section = change.key.split('/')[0], slot = assetSlot(section);
    if (!slot) continue;
    const before = old && JSON.parse(old).value[slot]?.$asset;
    const after = change.canonical && JSON.parse(change.canonical).value[slot]?.$asset;
    if (before !== after) {
      if (after != null) {
        // The only new reference a focus may create is a filled habit
        // building inheriting its project's already validated blueprint.
        fail(!old && section==='habitBuildings' && refs.has(after) && assets.has(after),'INVALID_ASSET_CHANGE',409);
        expandedBytes += assets.get(after);
      } else if (before != null) {
        expandedBytes -= assets.get(before) ?? 0;
      }
    }
  }
  fail(entryBytes<=maxEntryBytes && expandedBytes<=maxExpandedBytes,'WORKSPACE_TOO_LARGE',413);
  const plan = {'@plan':canonical(machine.extra)};
  validateExtra('@plan',plan['@plan']);
  validatePlanDomain(plan,machine.state);
  const effectivePrevious = allowDeletes
    ? Object.fromEntries(Object.entries(entries).filter(([k]) => !changes.some(c => c.key === k && c.canonical === null)))
    : entries;
  fail(!hasOverlappingHistory(changes,effectivePrevious),'FOCUS_OVERLAP',409);
  cloud.integrations.assertNativeIntervals(user,changes);
  const write = cloud.db.prepare('INSERT INTO sync_entries(user,key,canonical,sha) VALUES(?,?,?,?) '+
    'ON CONFLICT(user,key) DO UPDATE SET canonical=excluded.canonical,sha=excluded.sha');
  const remove = cloud.db.prepare('DELETE FROM sync_entries WHERE user=? AND key=?');
  for (const row of changes) {
    if (row.canonical === null) remove.run(user, row.key);
    else write.run(user,row.key,row.canonical,sha(row.canonical));
  }
  cloud.db.prepare('UPDATE heads SET revision=revision+1,changed=? WHERE user=?').run(now,user);
  cloud.db.prepare('DELETE FROM presence WHERE user=?').run(user);
  cloud.sync.record(user,changes.map(row=>row.key));
  return true;
}
