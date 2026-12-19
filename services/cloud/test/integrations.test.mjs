import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { CloudStore } from '../src/store.mjs';
import { createCloudServer } from '../src/server.mjs';
import { assembleDomain, canonical, sha, splitDomain } from '../src/wire.mjs';
import { completedPomodorosOn, createInitialState, execute } from '../build/domain.mjs';

const minute = 60000;
const start = Date.parse('2026-11-15T08:00:00Z');
const prefs = {
  focusMinutes: 45, habitFocusMinutes: 25, habitTargetRounds: 12, breakMinutes: 5, focusGlassTransparency: 80,
  lightingQuality: 'cinematic', constructionOutlineVisibility: 'current', themeMode: 'system', fontStyle: 'pixel', language: 'zh-CN',
  showWorldCoordinates: false, returnToFocusReminders: true, autoContinueFocus: false, autoCheckUpdates: false,
  realWeatherEnabled: false, minimalMode: false, quickNotesEnabled: false,
  worldColorAdjustment: { saturation: 100, brightness: 100, contrast: 100 },
  ambience: { enabled: false, primary: 'forest-birds', rainEnabled: false, volume: 30 },
};
const tokenOptions = { name: 'Partner timer', uploadFocus: true, readFriends: true, days: 30 };
const stamp = offset => new Date(start + offset * minute).toISOString();

async function fixture(t) {
  const directory = mkdtempSync(join(tmpdir(), 'blockcolc-integrations-'));
  let now = start;
  const store = new CloudStore(directory, { clock: () => now });
  t.after(() => { store.close(); rmSync(directory, { recursive: true, force: true }); });
  async function user(name) {
    const credentials = await store.register({ username: name, password: 'test-password-not-production',
      name, deviceId: 'device_' + name + '_12345678', deviceName: 'Test', timeZone: 'UTC' });
    return { token: credentials.token, session: store.authenticate(credentials.token) };
  }
  const { token, session } = await user('alice');
  store.claim(session, { generation: 0 });
  function push(entries) {
    const h = store.head(session.user);
    const current = store.entries(session.user);
    const changes = [...new Set([...Object.keys(current), ...Object.keys(entries)])]
      .filter(key => current[key] !== entries[key])
      .map(key => ({ key, before: current[key] == null ? null : sha(current[key]), canonical: entries[key] ?? null }));
    return store.commit(session, { requestId: crypto.randomUUID(), epoch: h.epoch, execution: h.execution, changes });
  }
  function workspace() {
    return assembleDomain(store.entries(session.user), key => store.asset(session.user, key));
  }
  const partner = store.integrations.issue(session, tokenOptions).token;
  const offline = (id, from, to, taskName) => store.integrations.report(partner, {
    state: 'recorded', sessionId: id, sequence: 1, startedAt: stamp(from), endedAt: stamp(to), taskName,
  });
  return { store, user, session, token, partner, offline, push, workspace, advance: ms => { now += ms; } };
}

test('scope, friendship and opt-in gate the HTTPS-facing integration contract', async t => {
  const f = await fixture(t);
  const buddy = await f.user('bob');
  const api = createCloudServer(f.store);
  await new Promise(resolve => api.listen(0, '127.0.0.1', resolve));
  t.after(() => new Promise(resolve => api.close(resolve)));
  const base = 'http://127.0.0.1:' + api.address().port + '/v1';
  async function request(path, token, method = 'GET', data) {
    const response = await fetch(base + path, { method, headers: { authorization: 'Bearer ' + token },
      ...(data && { body: JSON.stringify(data) }) });
    return [response.status, await response.json()];
  }
  const alice = f.session;
  const bob = buddy.session;
  f.store.updateAccount(alice, { friendsEnabled: true });
  f.store.updateAccount(bob, { friendsEnabled: true, sharing: { status: true, name: false, time: false, daily: false } });
  f.store.invite(alice, f.store.account(bob.user).friendCode);
  f.store.relation(bob, alice.user, 'accept');
  const read = { account: { id: alice.user, name: 'alice' }, friends: [] };
  assert.deepEqual(await request('/integrations/friends', f.partner), [200, read]);
  f.store.integrations.share(bob, { shareWithIntegrations: true });
  const writer = f.store.integrations.issue(bob, { ...tokenOptions, readFriends: false });
  f.store.integrations.report(writer.token, { state: 'focus', sessionId: 'online-bob', sequence: 1, taskName: 'secret' });
  const [status, { friends }] = await request('/integrations/friends', f.partner);
  assert.equal(status, 200);
  assert.equal(friends[0].focusing, true);
  assert.equal(friends[0].source.name, tokenOptions.name);
  assert.equal(friends[0].currentName, undefined);
  assert.equal(friends[0].startedAt, undefined);
  assert.equal((await request('/integrations/friends', writer.token))[0], 403);
  assert.equal((await request('/integrations/friends', f.token))[0], 401);
  assert.equal((await request('/workspace', f.partner))[0], 401);
  assert.equal((await request('/integrations/manage', f.partner))[0], 401);
  f.store.updateAccount(bob, { friendsEnabled: false });
  assert.deepEqual(await request('/integrations/friends', f.partner), [200, read]);
  const issued = f.store.integrations.manage(alice).tokens[0];
  assert(!JSON.stringify(issued).includes(f.partner));
  assert.notEqual(f.store.db.prepare('SELECT digest FROM integration_tokens WHERE id=?').get(issued.id).digest, f.partner);
  f.store.integrations.revoke(alice, issued.id);
  assert.equal((await request('/integrations/friends', f.partner))[0], 401);
  f.advance(30_000);
  assert.equal(f.store.integrations.report(writer.token, { state: 'idle', sessionId: 'online-bob', sequence: 2 }).focusMs, 30_000);
  assert.deepEqual(await request('/workspace', buddy.token), [409, { error: 'CLIENT_UPDATE_REQUIRED' }]);
  const workspace = await fetch(base + '/workspace', { headers:{
    authorization:'Bearer ' + buddy.token, 'x-blockcolc-focus-credits':'1', 'x-blockcolc-sync-protocol':'2',
  }});
  assert.equal(workspace.status,200);
  assert(Object.keys((await workspace.json()).entries).some(key=>key.startsWith('focusHistory/external-focus:')));
});

test('external focus uses synced habit preferences, carries minutes, and uses one durable receipt', async t => {
  const f = await fixture(t);
  const source = createInitialState();
  const created = execute(source, { type: 'CreateHabitProject', projectId: 'writing', title: 'Writing',
    blueprintId: 'builtin-timber-house', targetRounds: 10 }, { now: () => new Date(start - minute) });
  assert.equal(created.ok, true);
  f.push({ ...splitDomain(created.state).entries, '@preferences': canonical(prefs) });
  f.advance(600 * minute);
  assert.equal(f.offline('first', 0, 15, 'Writing').rounds, 0);
  assert.equal(f.offline('next', 15, 30, ' Writing ').rounds, 1);
  const beforeReplay = f.store.head(f.session.user).revision;
  assert.equal(f.offline('next', 15, 30, ' Writing ').focusMs, 15 * minute);
  assert.equal(f.store.head(f.session.user).revision, beforeReplay);
  const both = f.offline('full-window', 5, 275, 'Writing');
  assert.equal(both.rounds, 10);
  assert.equal(both.focusMs, 245 * minute);
  const result = f.workspace();
  assert.equal(result.focusHistory.reduce((sum, row) => sum + row.actualDurationMs, 0), 275 * minute);
  assert.equal(completedPomodorosOn(result, '2026-11-15'), 11);
  assert.equal(result.habitBuildings.length, 1);
  assert.equal(result.habitBuildings[0].focusSessionIds.length, 10);
  assert.equal(result.habitBuildings[0].blueprintId, 'builtin-timber-house');
  assert.equal(result.projects[0].habit.completedFocusSessionIds.length, 1);
  assert.equal(result.projects[0].habit.targetRounds, prefs.habitTargetRounds);
  assert.equal(result.projects[0].blueprintId, result.habitBuildings[0].blueprintId);
  const stagedNative = {
    id: 'offline-native', projectId: 'writing', subtaskId: null, timeZoneAtStart: 'UTC',
    startedAt: stamp(269), endsAt: stamp(294), plannedDurationMs: 25 * minute,
    integrity: { effectiveExcursions: 0, backgroundedAt: null, backgroundReason: null, exemptionPending: false },
  };
  const beforeOverlap = f.store.entries(f.session.user);
  assert.throws(() => f.push({ ...beforeOverlap, '$/activeFocusSession': canonical(stagedNative) }), { code: 'EXTERNAL_FOCUS_OVERLAP' });
  assert.deepEqual(f.store.entries(f.session.user), beforeOverlap);
  f.offline('unmatched', 300, 325, 'Finite task');
  f.offline('unnamed', 325, 350, null);
  const defaults = f.workspace().projects.filter(project => project.title === '外部专注');
  assert.equal(defaults.length, 1);
  assert.equal(defaults[0].habit.targetRounds, prefs.habitTargetRounds);
  assert.equal(defaults[0].habit.completedFocusSessionIds.length, 2);
  assert.equal(f.workspace().activeProjectId, 'writing');
});

test('native reservation, external refresh and idle settlement enforce one active source', async t => {
  const f = await fixture(t);
  const { store, session, partner } = f;
  const generation = store.head(session.user).execution;
  const startFrame = { state: 'focus', sessionId: 'live', sequence: 0, taskName: 'Reading' };
  store.integrations.nativeStart(session, { generation, request: 'starting-native' });
  assert.throws(() => store.integrations.report(partner, startFrame), { code: 'NATIVE_FOCUS_IN_PROGRESS' });
  store.integrations.nativeCancel(session, { request: 'starting-native' });
  const first = store.integrations.report(partner, startFrame);
  assert.deepEqual(store.integrations.report(partner, startFrame), first);
  assert.throws(() => store.integrations.nativeStart(session, { generation, request: 'native-later' }), { code: 'EXTERNAL_FOCUS_IN_PROGRESS' });
  assert.throws(() => store.integrations.report(partner, { ...startFrame, sessionId: 'second' }), { code: 'EXTERNAL_FOCUS_IN_PROGRESS' });
  f.advance(30_000);
  store.integrations.report(partner, { ...startFrame, state: 'rest', sequence: 1 });
  assert.throws(() => store.integrations.report(partner, startFrame), { code: 'STALE_SEQUENCE' });
  f.advance(45_000);
  store.integrations.report(partner, { ...startFrame, sequence: 2 });
  f.advance(30_000);
  assert.equal(store.integrations.report(partner, { ...startFrame, state: 'idle', sequence: 3 }).focusMs, 60_000);
  assert.equal(store.integrations.report(partner, { ...startFrame, state: 'idle', sequence: 3 }).focusMs, 60_000);
  const another = { ...startFrame, sessionId: 'expires' };
  store.integrations.report(partner, another);
  f.advance(30_000);
  store.integrations.report(partner, { ...another, sequence: 1 });
  f.advance(95_000);
  store.integrations.sweep();
  assert.equal(store.integrations.report(partner, { ...another, state: 'idle', sequence: 2 }).focusMs, 30_000);
  store.integrations.nativeStart(session, { generation, request: 'native-after-expiry' });
  assert.equal(f.workspace().focusHistory.reduce((sum, row) => sum + row.actualDurationMs, 0), 90_000);
});

test('cloud backup restores the habit duration and round target with the workspace', async t => {
  const f = await fixture(t);
  f.push({ ...splitDomain(createInitialState()).entries, '@preferences': canonical(prefs) });
  f.store.capture(f.session.user);
  f.push({ ...f.store.entries(f.session.user), '@preferences': canonical({ ...prefs, habitFocusMinutes: 60, habitTargetRounds: 30 }) });
  const current = f.store.workspace(f.session);
  const restored = f.store.restore(f.session, { revision: current.revision, requestId: 'test-restore-prefs' });
  assert.deepEqual(JSON.parse(restored.entries['@preferences']), prefs);
});

test('out-of-order focusHistory never double-counts overlapping external backfill intervals', async t => {
  const f = await fixture(t);
  const created = execute(createInitialState(), {
    type: 'CreateHabitProject', projectId: 'writing', title: 'Writing',
    blueprintId: 'builtin-timber-house', targetRounds: 10,
  }, { now: () => new Date(start - minute) });
  assert.equal(created.ok, true);
  f.push({ ...splitDomain(created.state).entries, '@preferences': canonical(prefs) });
  f.advance(200 * minute);
  // Seed history out of chronological order: later interval first, then earlier interval.
  assert.equal(f.offline('later', 100, 125, 'Writing').focusMs, 25 * minute);
  assert.equal(f.offline('earlier', 0, 25, 'Writing').focusMs, 25 * minute);
  // Backfill spanning both must only accept [25..100] (75m) + [125..130] (5m) = 80m.
  const span = f.offline('spanning', 0, 130, 'Writing');
  assert.equal(span.focusMs, 80 * minute);
  const total = f.workspace().focusHistory.reduce((sum, row) => sum + row.actualDurationMs, 0);
  assert.equal(total, 130 * minute);
});


test('external focus starts the next habit building with a valid decay anchor', async t => {
  const f = await fixture(t);
  const setup = execute(createInitialState('UTC'), { type: 'EnableDecay',
    damagePerMissedPlannedDayBasisPoints: 100, gracePlannedDays: 0 }, { now: () => new Date(start) });
  assert.equal(setup.ok, true);
  f.push({ ...splitDomain(setup.state).entries, '@preferences': canonical({ ...prefs, habitTargetRounds: 10 }) });
  f.advance(400 * minute);
  const first = f.offline('first-building', 100, 350);
  assert.equal(first.rounds, 10);
  assert.equal(f.workspace().projectConditions[0].inactivityAnchorAt, null);
  // Backfilling an earlier round must not date the new building before its predecessor.
  assert.equal(f.offline('next-building', 0, 25).rounds, 1);
  const state = f.workspace();
  assert.equal(state.projects[0].habit.cycleNumber, 2);
  assert.equal(state.projects[0].habit.awaitingNextBuilding, false);
  assert.equal(state.projectConditions[0].inactivityAnchorAt, stamp(350));
  assert.equal(state.projectConditions[0].assessedMissedPlannedDays, 0);
});

test('holiday backfill credits the actual round even with later history and a separate daily threshold', async t => {
  const f = await fixture(t);
  const holiday = Date.parse('2026-11-01T23:25:00.000Z');
  const from = (holiday - start) / minute;
  const configured = execute(createInitialState('UTC'), { type: 'SetDailyGoal',
    date: '2026-11-01', targetPomodoros: 1 }, { now: () => new Date(holiday) });
  assert.equal(configured.ok, true);
  f.push({ ...splitDomain(configured.state).entries, '@preferences': canonical(prefs) });
  // A later, ordinary day already exists; the November 1/2 settlement spans midnight.
  assert.equal(f.offline('later-day', -60, -35).rounds, 1);
  assert.equal(f.offline('holiday-backfill', from, from + 80).rounds, 3);
  const state = f.workspace();
  const first = state.focusHistory.find(row => row.completedLocalDate === '2026-11-01' && row.external.credited);
  assert.ok(first);
  assert.deepEqual(state.holidayRewards.map(reward => reward.holidayId).sort(), ['day-of-dead', 'halloween']);
  assert.ok(state.holidayRewards.every(reward => reward.sourceSessionId === first.id && reward.awardedAt === first.completedAt));
  assert.equal(state.dailyGoals.find(goal => goal.date === '2026-11-01').reachedAt, first.completedAt);
  assert.equal(f.offline('holiday-backfill', from, from + 80).rounds, 3);
  assert.equal(f.workspace().holidayRewards.length, 2);
});

test('idle freezes the final interval, releases native focus and retries credit exactly once', async t => {
  const f = await fixture(t);
  const { store, session, partner } = f;
  f.push(splitDomain(createInitialState('UTC')).entries);
  const frame = { state: 'focus', sessionId: 'reading', sequence: 1 };
  const idle = { ...frame, state: 'idle', sequence: 2 };
  store.integrations.report(partner, frame);
  f.advance(40_000);
  // Exercise ordinary transaction failure in isolation, even after all writes succeeded.
  const record = store.integrations.record.bind(store.integrations);
  t.mock.method(store.integrations, 'record', (...args) => {
    record(...args);
    throw new Error('simulated interrupted credit');
  });
  const before = store.head(session.user).revision;
  assert.throws(() => store.integrations.report(partner, idle), { code: 'FOCUS_SETTLEMENT_PENDING', status: 503 });
  assert.equal(store.head(session.user).revision, before);
  assert.equal(f.workspace().focusHistory.length, 0);
  assert.equal(store.integrations.externalBusy(session.user), false);
  assert.deepEqual(store.integrations.nativeStart(session, { generation: store.head(session.user).execution, request: 'native-focus' }), { ok: true });
  store.integrations.nativeCancel(session, { request: 'native-focus' });
  const note = execute(f.workspace(), { type: 'AddQuickNote', noteId: 'memo', text: 'Still synced' }, { now: () => new Date(start + minute) });
  assert.equal(note.ok, true);
  f.push(splitDomain(note.state).entries);
  assert.throws(() => store.integrations.report(partner, idle), { code: 'FOCUS_SETTLEMENT_PENDING' });
  assert.equal(store.integrations.record.mock.callCount(), 1); // repeated requests respect backoff
  f.advance(minute);
  // A fresh service object can recover from disk without the integration resending times.
  const reopened = new CloudStore(store.directory, { clock: store.clock });
  try {
    reopened.integrations.sweep();
    const settled = reopened.integrations.report(partner, idle);
    assert.equal(settled.settled, true);
    assert.equal(settled.focusMs, 40_000);
    const revision = reopened.head(session.user).revision;
    assert.deepEqual(reopened.integrations.report(partner, idle), settled);
    assert.equal(reopened.head(session.user).revision, revision);
    assert.equal(f.workspace().focusHistory.length, 1);
    assert.equal(f.workspace().quickNotes[0].id, 'memo');
  } finally { reopened.close(); }
});

test('an expired run never blocks restore or applies pending credit to the restored workspace', async t => {
  const f = await fixture(t);
  const { store, session, partner } = f;
  f.push(splitDomain(createInitialState('UTC')).entries);
  store.capture(session.user);
  const frame = { state: 'focus', sessionId: 'before-restore', sequence: 1 };
  store.integrations.report(partner, frame);
  f.advance(25_000);
  store.integrations.report(partner, { ...frame, sequence: 2 });
  f.advance(91_000);
  assert.equal(store.integrations.externalBusy(session.user), false); // independent of the sweeper
  const record = t.mock.method(store.integrations, 'record', () => { throw new Error('credit unavailable'); });
  store.integrations.sweep();
  assert.equal(record.mock.callCount(), 1);
  const head = store.head(session.user);
  const restored = store.restore(session, { revision: head.revision, requestId: 'restore-after-external' });
  assert.notEqual(restored.epoch, head.epoch);
  const next = { ...frame, sessionId: 'after-restore' };
  assert.equal(store.integrations.report(partner, next).accepted, true);
  const old = { ...frame, state: 'idle', sequence: 3 };
  assert.throws(() => store.integrations.report(partner, old), { code: 'WORKSPACE_REPLACED', status: 409 });
  assert.throws(() => store.integrations.report(partner, old), { code: 'WORKSPACE_REPLACED' });
  assert.equal(store.integrations.runFor(session.user).session, 'after-restore');
  assert.equal(f.workspace().focusHistory.length, 0);
  assert.equal(record.mock.callCount(), 1);
});

test('v15 workspaces accept native and external writes until the client commits the v16 upgrade', async t => {
  const f = await fixture(t);
  const original = splitDomain(createInitialState('UTC')).entries;
  const legacy = { ...original, '$/schemaVersion': '15' };
  delete legacy['$/countdown'];
  f.push(legacy);
  assert.equal(f.workspace().countdown, null);
  assert.throws(() => f.push({ ...legacy, '$/countdown': 'null' }), { code: 'DOMAIN_CONFLICT' });
  assert.throws(() => f.push({ ...legacy, '$/schemaVersion': '16' }), { code: 'INCOMPLETE_WORKSPACE' });
  f.advance(31 * minute);
  assert.equal(f.offline('v15-credit', 0, 25, 'Writing').focusMs, 25 * minute);
  const saved = f.store.entries(f.session.user);
  assert.equal(saved['$/schemaVersion'], '15');
  assert.equal(saved['$/countdown'], undefined);
  const countdown = { id: 'first', title: 'Trip', targetDate: '2026-12-22', createdDate: '2026-12-01' };
  f.push({ ...saved, '$/schemaVersion': '16', '$/countdown': canonical(countdown) });
  assert.deepEqual(f.workspace().countdown, countdown);
  assert.ok(f.workspace().focusHistory.length);
});
