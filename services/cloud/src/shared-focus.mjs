import { canonical, fail, sha } from './wire.mjs';
import { focusEffect, focusEntry } from './sync-v2.mjs';
import { checkCommand, planDue } from './shared-plan.mjs';
import { loadPlan, savePlan } from './shared-facts.mjs';
import { reconcileOfflineRecords, validateReconcileInput } from './shared-reconcile.mjs';

const retention = 30*86400000;
const maxStreamsPerUser = 8;
const maxStreamsGlobal = 512;
const heartbeatMs = 25000;
const stamp = value => value == null ? null : Date.parse(value);

function assertIdle(entries) {
  fail(JSON.parse(entries['$/activeFocusSession'] ?? 'null') == null &&
    !JSON.parse(entries['@plan'] ?? '{}').plan,'PLAN_IN_PROGRESS',409);
  fail(entries['$/schemaVersion']==='16','WORKSPACE_UPGRADE_REQUIRED',409);
}

// A shared account has a single authoritative plan, still in @plan and
// $/activeFocusSession. These tables only index its deadline and receipts.
export class SharedFocus {
  constructor(cloud) {
    this.cloud = cloud;
    this.db = cloud.db;
    this.streams = new Map();
    this.totalStreams = 0;
    this.db.exec(`
      CREATE TABLE IF NOT EXISTS shared_focus_accounts(
        user TEXT PRIMARY KEY REFERENCES accounts(id) ON DELETE CASCADE,
        version INTEGER NOT NULL, origin TEXT, due INTEGER);
      CREATE INDEX IF NOT EXISTS shared_focus_due ON shared_focus_accounts(due) WHERE due IS NOT NULL;
      CREATE TABLE IF NOT EXISTS shared_focus_receipts(
        user TEXT NOT NULL REFERENCES shared_focus_accounts(user) ON DELETE CASCADE,
        id TEXT NOT NULL, digest TEXT NOT NULL, accepted INTEGER NOT NULL, created INTEGER NOT NULL,
        PRIMARY KEY(user,id));
      CREATE INDEX IF NOT EXISTS shared_receipt_age ON shared_focus_receipts(user,created);
    `);
  }

  account(user) {
    return this.db.prepare('SELECT version,origin,due FROM shared_focus_accounts WHERE user=?').get(user);
  }

  // An explicit, isolated migration step. Never opt in on login or GET.
  enable(session,{epoch,revision}) {
    const {user,device} = session;
    const snap = this.cloud.transaction(()=>{
      this.cloud.assertSession(session);
      const h = this.cloud.head(user);
      fail(h.epoch===epoch && h.revision===revision,'SYNC_CONFLICT',409);
      if (this.account(user)) return this.snapshot(user);
      fail(!h.owner || h.owner===device,'EXECUTING_ELSEWHERE',409);
      const now = this.cloud.clock();
      this.cloud.integrations.expire(user,now);
      fail(!this.cloud.integrations.externalBusy(user),'EXTERNAL_FOCUS_IN_PROGRESS',409);
      this.cloud.integrations.assertAvailable(user,now);
      const entries = this.cloud.entries(user);
      assertIdle(entries);
      this.cloud.workspaceValidation.validate(user,entries);
      this.db.prepare('UPDATE heads SET owner=NULL,execution=execution+1,changed=? WHERE user=?').run(now,user);
      this.cloud.integrations.forgetNativeReservations(user);
      this.db.prepare('DELETE FROM presence WHERE user=?').run(user);
      this.db.prepare('INSERT INTO shared_focus_accounts(user,version) VALUES(?,0)').run(user);
      return this.snapshot(user);
    });
    this.notify(user, snap);
    return snap;
  }

  // Safe idle-only opt-out for accounts that still need to use a legacy client.
  disable(session,{epoch,revision}) {
    const {user} = session;
    const result = this.cloud.transaction(()=>{
      this.cloud.assertSession(session);
      const h = this.cloud.head(user);
      fail(h.epoch===epoch && h.revision===revision,'SYNC_CONFLICT',409);
      if (!this.account(user)) return { ok: true, sharedFocusVersion: 0 };
      const now = this.cloud.clock();
      this.advance(user, now);
      const entries = this.cloud.entries(user);
      assertIdle(entries);
      this.db.prepare('DELETE FROM shared_focus_accounts WHERE user=?').run(user);
      this.db.prepare('UPDATE heads SET owner=NULL,execution=execution+1,changed=? WHERE user=?').run(now,user);
      return { ok: true, sharedFocusVersion: 0 };
    });
    this.closeUserStreams(user);
    return result;
  }

  requireLegacy(user) {
    fail(!this.account(user),'SHARED_FOCUS_REQUIRED',409);
  }

  clearOrigin(user, deviceId) {
    const row = this.account(user);
    if (!row || row.origin !== deviceId) return;
    this.db.prepare('UPDATE shared_focus_accounts SET origin=NULL,version=version+1 WHERE user=? AND origin=?').run(user, deviceId);
    this.notify(user);
  }

  pruneMissingOrigin(user) {
    const row = this.account(user);
    if (!row || !row.origin) return;
    const active = this.db.prepare('SELECT 1 FROM devices WHERE user=? AND id=?').get(user, row.origin);
    if (!active) {
      this.db.prepare('UPDATE shared_focus_accounts SET origin=NULL,version=version+1 WHERE user=?').run(user);
      this.notify(user);
    }
  }

  checkCommit(user,capable,changes) {
    const shared = this.account(user);
    if (!shared) return;
    fail(capable,'SHARED_FOCUS_REQUIRED',409);
    const planWire = this.db.prepare("SELECT canonical FROM sync_entries WHERE user=? AND key='@plan'").get(user)?.canonical;
    const activePlan = JSON.parse(planWire ?? 'null')?.plan ?? null;
    const activeSessionWire = this.db.prepare("SELECT canonical FROM sync_entries WHERE user=? AND key='$/activeFocusSession'").get(user)?.canonical;
    const hasActive = Boolean(activePlan || JSON.parse(activeSessionWire ?? 'null'));

    // Idle DeleteMonument(purgeHistory=true) may delete focusHistory/* and progressReports/*
    // alongside a monument/habitBuilding change, and re-index surviving ordinals without altering values.
    const isIdleHistoryPurge = !hasActive &&
      changes.some(row => (row?.key?.startsWith('projects/') || row?.key?.startsWith('habitBuildings/'))) &&
      changes.some(row => (row?.key?.startsWith('focusHistory/') || row?.key?.startsWith('progressReports/')) && row.canonical === null) &&
      changes.every(row => {
        if (!focusEntry(row?.key)) return true;
        if (!row.key.startsWith('focusHistory/') && !row.key.startsWith('progressReports/')) return false;
        if (row.canonical === null) return true;
        if (typeof row.canonical !== 'string') return false;
        const prevWire = this.db.prepare('SELECT canonical FROM sync_entries WHERE user=? AND key=?').get(user, row.key)?.canonical;
        if (!prevWire) return false;
        try {
          const nextRow = JSON.parse(row.canonical);
          const prevRow = JSON.parse(prevWire);
          return Number.isSafeInteger(nextRow?.ordinal) && nextRow.ordinal >= 0 &&
            canonical(nextRow.value) === canonical(prevRow.value);
        } catch {
          return false;
        }
      });

    for (const row of changes) {
      fail(typeof row?.key==='string');
      if (focusEntry(row.key)) {
        fail(isIdleHistoryPurge,'FOCUS_COMMAND_REQUIRED',409);
        continue;
      }
      if (hasActive) {
        // Allow creating or editing unrelated projects while another device focuses,
        // but fence the active plan's project and focus-derived records.
        const activeProjectKey = activePlan ? 'projects/' + activePlan.projectId : null;
        const activeCondKey = activePlan ? 'projectConditions/' + activePlan.projectId : null;
        if ((row.key.startsWith('projects/') && row.key !== activeProjectKey) ||
            (row.key.startsWith('projectConditions/') && row.key !== activeCondKey)) continue;
        fail(!focusEffect(row.key) && !['$/calendar','$/focusIntegrityPolicy'].includes(row.key),
          'PLAN_IN_PROGRESS',409);
      }
    }
  }

  beforeReplace(user,previous,incoming) {
    assertIdle(previous);
    assertIdle(incoming);
    this.db.prepare('UPDATE shared_focus_accounts SET version=version+1,origin=NULL,due=NULL WHERE user=?').run(user);
  }

  snapshot(user) {
    const row = this.account(user);
    fail(row,'SHARED_FOCUS_DISABLED',409);
    const head = this.cloud.head(user);
    const read = this.db.prepare('SELECT canonical FROM sync_entries WHERE user=? AND key=?');
    const lookup = key => JSON.parse(read.get(user,key)?.canonical ?? 'null');
    const extra = lookup('@plan'), p = extra?.plan, active = lookup('$/activeFocusSession');
    const phase = !p ? (this.cloud.integrations.externalBusy(user) ? 'external' : 'idle') :
      p.phase==='FOCUS' && p.extensionStartedAt ? 'extension' : p.phase.toLowerCase();
    const project = p ? lookup('projects/'+p.projectId)?.value : null;
    const title = p && p.mode==='ROUNDS'
      ? (project?.kind==='habit' ? project.title : project?.subtasks?.find(t=>t.id===p?.subtaskId)?.title)
      : null;
    let unsettledRounds = 0;
    if (p && p.phase === 'REPORT') {
      const ids = new Set(p.completedSessionIds);
      for (let i=1;i<=(p.extensionRounds ?? 0);i++) ids.add(['session',p.id,'extension',p.mode,i].join(':'));
      for (const id of ids) {
        const hRow = lookup('focusHistory/'+id)?.value;
        if (hRow && !hRow.settledAt) unsettledRounds++;
      }
      // Subtract sessions already linked in progressReports/habitBuildings/habit
      if (unsettledRounds > 0) {
        const used = new Set();
        for (const r of this.db.prepare("SELECT canonical FROM sync_entries WHERE user=? AND key GLOB 'progressReports/*'").all(user)) {
          for (const id of JSON.parse(r.canonical).value.focusSessionIds ?? []) used.add(id);
        }
        for (const b of this.db.prepare("SELECT canonical FROM sync_entries WHERE user=? AND key GLOB 'habitBuildings/*'").all(user)) {
          for (const id of JSON.parse(b.canonical).value.focusSessionIds ?? []) used.add(id);
        }
        for (const pr of this.db.prepare("SELECT canonical FROM sync_entries WHERE user=? AND key GLOB 'projects/*'").all(user)) {
          for (const id of JSON.parse(pr.canonical).value.habit?.completedFocusSessionIds ?? []) used.add(id);
        }
        unsettledRounds = 0;
        for (const id of ids) {
          if (used.has(id)) continue;
          const hRow = lookup('focusHistory/'+id)?.value;
          if (hRow && !hRow.settledAt) unsettledRounds++;
        }
      }
    }
    return {
      schema:1,epoch:head.epoch,version:row.version,serverTime:this.cloud.clock(),phase,
      planId:p?.id ?? null,sessionId:active?.id ?? null,origin:row.origin,
      projectId:p?.projectId ?? null,projectTitle:project?.title ?? null,projectKind:project?.kind ?? null,
      subtaskId:p?.subtaskId ?? null,taskTitle:title ?? null,mode:p?.mode ?? null,
      round:p ? Math.min(p.totalRounds,p.completedSessionIds.length+(['focus','ready'].includes(phase) ? 1 : 0)) : 0,
      totalRounds:p?.totalRounds ?? 0,completedRounds:p?.completedSessionIds.length ?? 0,
      unsettledRounds,
      startedAt:stamp(active?.startedAt ?? p?.restStartedAt),endsAt:stamp(p?.phaseEndsAt),
      exactEndAt:stamp(p?.exactEndAt),extensionStartedAt:stamp(p?.extensionStartedAt),
      extensionRounds:p?.extensionRounds ?? 0,automatic:extra?.automaticEnabled ?? false,
      focusMs:p?.focusDurationMs ?? 0,restMs:p?.restDurationMs ?? 0,terminalRest:p?.terminalRest ?? false,
      cancelled:p?.cancelled ?? false,extendAfterPlan:p?.extendAfterPlan ?? false,
      effectiveExcursions:active?.integrity?.effectiveExcursions ?? 0,
    };
  }

  persist(user,context,origin,now,options={}) {
    if (!savePlan(this.cloud,user,context,now,options)) return false;
    const plan = context.machine.plan;
    this.db.prepare('UPDATE shared_focus_accounts SET version=version+1,origin=?,due=? WHERE user=?')
      .run(plan ? origin : null,planDue(plan),user);
    return true;
  }

  advance(user,now) {
    const row = this.account(user);
    fail(row,'SHARED_FOCUS_DISABLED',409);
    if (row.due == null || row.due>now) return false;
    const context = loadPlan(this.cloud,user);
    context.machine.advance(now);
    return this.persist(user,context,row.origin,now);
  }

  current(session) {
    let advanced = false;
    const snap = this.cloud.transaction(()=>{
      this.cloud.assertSession(session);
      advanced = this.advance(session.user,this.cloud.clock());
      return this.snapshot(session.user);
    });
    if (advanced) this.notify(session.user, snap);
    return snap;
  }

  receipts(session, input) {
    fail(input && typeof input === 'object' && !Array.isArray(input));
    fail(Array.isArray(input.requestIds) && input.requestIds.length >= 1 && input.requestIds.length <= 32);
    for (const id of input.requestIds) {
      fail(typeof id === 'string' && /^[a-zA-Z0-9_:-]{8,128}$/.test(id));
    }
    return this.cloud.transaction(()=>{
      this.cloud.assertSession(session);
      const user = session.user;
      this.advance(user, this.cloud.clock());
      const current = this.snapshot(user);
      const find = this.db.prepare('SELECT id,digest,accepted FROM shared_focus_receipts WHERE user=? AND id=?');
      const found = {};
      for (const id of input.requestIds) {
        const row = find.get(user, id);
        if (row) found[id] = { acceptedVersion: row.accepted, digest: row.digest };
      }
      return { epoch: current.epoch, version: current.version, receipts: found, current };
    });
  }

  command(session,input) {
    checkCommand(input);
    const {user,device} = session;
    const digest = sha(canonical({device,input}));
    let notifySnapshot = null;
    const result = this.cloud.transaction(()=>{
      this.cloud.assertSession(session);
      const now = this.cloud.clock();
      fail(this.cloud.head(user).epoch===input.epoch,'WORKSPACE_REPLACED',409);
      const advanced = this.advance(user,now);
      const current = this.snapshot(user);
      const receipt = this.db.prepare('SELECT digest,accepted FROM shared_focus_receipts WHERE user=? AND id=?')
        .get(user,input.requestId);
      if (receipt) {
        fail(receipt.digest===digest,'REQUEST_ID_REUSED',409);
        if (advanced) notifySnapshot = current;
        return {outcome:'replayed',acceptedVersion:receipt.accepted,current};
      }
      if (current.version!==input.version || current.planId!==input.planId || current.sessionId!==input.sessionId) {
        if (advanced) notifySnapshot = current;
        return {outcome:'stale',current};
      }
      this.cloud.integrations.expire(user,now);
      fail(!this.cloud.integrations.externalBusy(user),'EXTERNAL_FOCUS_IN_PROGRESS',409);
      if (input.action==='start') this.cloud.integrations.assertAvailable(user,now);
      const context = loadPlan(this.cloud,user);
      context.machine.command(input,now,current.origin===device);
      this.persist(user,context,current.origin ?? device,now);
      const updated = this.snapshot(user);
      this.db.prepare('DELETE FROM shared_focus_receipts WHERE user=? AND created<?').run(user,now-retention);
      this.db.prepare('INSERT INTO shared_focus_receipts VALUES(?,?,?,?,?)')
        .run(user,input.requestId,digest,updated.version,now);
      notifySnapshot = updated;
      return {outcome:'applied',acceptedVersion:updated.version,current:updated};
    });
    if (notifySnapshot) this.notify(user, notifySnapshot);
    return result;
  }

  reconcile(session, input) {
    const now = this.cloud.clock();
    validateReconcileInput(input, now);
    const { user, device } = session;
    const digest = sha(canonical({ device, reconcile: input }));
    let notifySnapshot = null;
    const result = this.cloud.transaction(() => {
      this.cloud.assertSession(session);
      fail(this.account(user), 'SHARED_FOCUS_DISABLED', 409);
      fail(this.cloud.head(user).epoch === input.epoch, 'WORKSPACE_REPLACED', 409);
      this.advance(user, now);
      const receipt = this.db.prepare('SELECT digest,accepted FROM shared_focus_receipts WHERE user=? AND id=?')
        .get(user, input.requestId);
      if (receipt) {
        fail(receipt.digest === digest, 'REQUEST_ID_REUSED', 409);
        return {
          outcome: 'replayed',
          acceptedVersion: receipt.accepted,
          mergedIds: input.records.map(r => r.localId),
          resolvedIds: [],
          conflicts: [],
          unsafeConflicts: [],
          rollbackCaptured: false,
          current: this.snapshot(user),
        };
      }
      const context = loadPlan(this.cloud, user);
      const outcome = reconcileOfflineRecords(this.cloud, user, context, input, now);
      if (outcome.mutated) {
        const origin = this.account(user)?.origin ?? null;
        this.persist(user, context, origin, now, { allowDeletes: outcome.rollbackCaptured });
      }
      const updated = this.snapshot(user);
      if (outcome.conflicts.length === 0 && outcome.unsafeConflicts.length === 0) {
        this.db.prepare('DELETE FROM shared_focus_receipts WHERE user=? AND created<?').run(user, now - retention);
        this.db.prepare('INSERT INTO shared_focus_receipts VALUES(?,?,?,?,?)')
          .run(user, input.requestId, digest, updated.version, now);
      }
      if (outcome.mutated) notifySnapshot = updated;
      return {
        outcome: outcome.unsafeConflicts.length > 0 ? 'unsafe_recompute'
          : outcome.conflicts.length > 0 ? 'conflict'
          : 'applied',
        acceptedVersion: updated.version,
        mergedIds: outcome.mergedIds,
        resolvedIds: outcome.resolvedIds,
        conflicts: outcome.conflicts,
        unsafeConflicts: outcome.unsafeConflicts,
        rollbackCaptured: outcome.rollbackCaptured,
        current: updated,
      };
    });
    if (notifySnapshot) this.notify(user, notifySnapshot);
    return result;
  }

  sweep() {
    const now = this.cloud.clock();
    const due = this.db.prepare('SELECT user FROM shared_focus_accounts WHERE due<=? ORDER BY due LIMIT 32').all(now);
    for (const {user} of due) {
      try {
        let changed = false;
        let snap = null;
        this.cloud.transaction(()=>{
          changed = this.advance(user,now);
          if (changed) snap = this.snapshot(user);
        });
        if (changed && snap) this.notify(user, snap);
      }
      catch (error) { console.error('Shared plan advance failed',error.code ?? error.constructor.name); }
    }
  }

  openEventStream(session, req, res) {
    const snap = this.current(session);
    const user = session.user;
    let bucket = this.streams.get(user);
    if (!bucket) { bucket = new Set(); this.streams.set(user, bucket); }
    fail(bucket.size < maxStreamsPerUser && this.totalStreams < maxStreamsGlobal, 'TOO_MANY_STREAMS', 429);

    req.setTimeout?.(0);
    res.setTimeout?.(0);
    res.writeHead(200, {
      'Content-Type': 'text/event-stream; charset=utf-8',
      'Cache-Control': 'no-store',
      'Connection': 'keep-alive',
      'X-Accel-Buffering': 'no',
    });

    const entry = {
      session,
      res,
      closed: false,
      timer: null,
      send: payload => {
        if (entry.closed || res.writableEnded || res.destroyed) return;
        try { res.write(`event: focus\ndata: ${JSON.stringify(payload)}\n\n`); }
        catch { cleanup(); }
      },
      close: () => {
        cleanup();
        try { if (!res.writableEnded) res.end(); } catch {}
      },
    };

    const cleanup = () => {
      if (entry.closed) return;
      entry.closed = true;
      if (entry.timer) clearInterval(entry.timer);
      if (bucket.delete(entry)) this.totalStreams = Math.max(0, this.totalStreams - 1);
      if (bucket.size === 0) this.streams.delete(user);
    };

    bucket.add(entry);
    this.totalStreams++;
    entry.send(snap);

    entry.timer = setInterval(() => {
      if (entry.closed) return;
      try {
        this.cloud.assertSession(session);
        if (!this.account(user)) { entry.close(); return; }
        res.write(': ping\n\n');
      } catch {
        entry.close();
      }
    }, heartbeatMs);
    entry.timer.unref?.();

    req.on('close', cleanup);
    res.on('close', cleanup);
    res.on('error', cleanup);
  }

  notify(user, precomputed = null) {
    const bucket = this.streams.get(user);
    if (!bucket || bucket.size === 0) return;
    let snap = precomputed;
    if (!snap) {
      if (!this.account(user)) { this.closeUserStreams(user); return; }
      try { snap = this.snapshot(user); } catch { return; }
    }
    for (const entry of [...bucket]) entry.send(snap);
  }

  closeUserStreams(user) {
    const bucket = this.streams.get(user);
    if (!bucket) return;
    for (const entry of [...bucket]) entry.close();
  }

  closeAllStreams() {
    for (const user of [...this.streams.keys()]) this.closeUserStreams(user);
  }
}
