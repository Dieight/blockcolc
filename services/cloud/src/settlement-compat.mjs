import { canonical, fail } from './wire.mjs';

export const worldSettingsKey = '$/worldSettings';
const details = ['layoutPreset', 'roadStyle', 'roadNodes', 'terrainEdits'];
const worldIdentity = ['worldSeed', 'terrainGenerationVersion', 'environmentStyle'];

export function projectSandboxRow(wire) {
  if (wire == null) return wire;
  const settings = JSON.parse(wire), plan = settings?.villagePlan;
  if (plan == null) return wire;
  let projected = false;
  for (const key of details) {
    if (Object.hasOwn(plan, key)) {
      delete plan[key];
      projected = true;
    }
  }
  if (Array.isArray(plan.sites)) for (const pin of plan.sites) {
    if (pin?.site && Object.hasOwn(pin.site, 'elevation')) {
      delete pin.site.elevation;
      projected = true;
    }
  }
  return projected ? canonical(settings) : wire;
}

export const projectSandboxEntry = (key, wire, sandbox) =>
  !sandbox && key === worldSettingsKey ? projectSandboxRow(wire) : wire;

export function projectSandboxEntries(entries, sandbox) {
  if (sandbox || !Object.hasOwn(entries, worldSettingsKey)) return entries;
  const wire = projectSandboxRow(entries[worldSettingsKey]);
  return wire === entries[worldSettingsKey] ? entries : { ...entries, [worldSettingsKey]: wire };
}

/** Legacy writers can edit their visible layout without replacing hidden fields.
 * Changing the world or removing an elevated site would orphan that geometry;
 * require a client that can show and edit the complete layout for that change. */
export function mergeLegacySandbox(currentWire, requestedWire) {
  fail(projectSandboxRow(requestedWire) === requestedWire, 'CLIENT_UPDATE_REQUIRED', 409);
  if (currentWire == null || projectSandboxRow(currentWire) === currentWire) return requestedWire;
  fail(requestedWire != null, 'CLIENT_UPDATE_REQUIRED', 409);
  const current = JSON.parse(currentWire), requested = JSON.parse(requestedWire);
  const plan = requested?.villagePlan;
  fail(plan && worldIdentity.every(key => current[key] === requested[key]), 'CLIENT_UPDATE_REQUIRED', 409);
  const elevations = new Map(current.villagePlan.sites.filter(pin => Object.hasOwn(pin.site, 'elevation'))
    .map(pin => [pin.index, pin.site.elevation]));
  fail(Array.isArray(plan.sites), 'DOMAIN_CONFLICT', 409);
  for (const pin of plan.sites) {
    if (elevations.has(pin?.index)) {
      fail(pin.site && typeof pin.site === 'object' && !Array.isArray(pin.site), 'DOMAIN_CONFLICT', 409);
      pin.site.elevation = elevations.get(pin.index);
      elevations.delete(pin.index);
    }
  }
  fail(elevations.size === 0, 'CLIENT_UPDATE_REQUIRED', 409);
  for (const key of details) if (Object.hasOwn(current.villagePlan, key)) plan[key] = current.villagePlan[key];
  return canonical(requested);
}
