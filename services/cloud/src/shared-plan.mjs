import { randomUUID } from 'node:crypto';
import { execute } from '../build/domain.mjs';
import { fail } from './wire.mjs';

const iso = ms => new Date(ms).toISOString();
const between = (n, lo, hi) => Number.isSafeInteger(n) && n >= lo && n <= hi;
const categories = ['external-interruption','task-blocked','fatigue','priority-changed','device-or-app','other'];

function fields(value, allowed) {
  fail(value && typeof value === 'object' && !Array.isArray(value));
  fail(Object.keys(value).every(key => allowed.includes(key)));
}

function note(value, max) {
  if (value == null) return null;
  fail(typeof value === 'string' && value.trim().length > 0 && value.trim().length <= max);
  return value.trim();
}

export function planDue(plan) {
  if (!plan) return null;
  if (plan.phaseEndsAt) return Date.parse(plan.phaseEndsAt);
  if (plan.phase === 'READY' && plan.exactEndAt) return Date.parse(plan.exactEndAt);
  return null;
}

const argumentsByAction = {
  start:['spec'], resume:['automatic'], skipRest:[], cancel:['category','note'], interrupt:['category','note'],
  early:[], finishExtension:[],
  report:['progressBasisPoints','entries','habitAllocations','nextStep','partialHabit','allocationOrder'],
  background:['reason'], foreground:[], exempt:[],
};

export function checkCommand(input) {
  fail(input && Object.hasOwn(argumentsByAction,input.action) && typeof input.action === 'string');
  fields(input,['requestId','epoch','version','planId','sessionId','action',...argumentsByAction[input.action]]);
  fail(typeof input.requestId === 'string' && /^[a-zA-Z0-9_:-]{8,128}$/.test(input.requestId));
  fail(typeof input.epoch === 'string' && between(input.version,0,Number.MAX_SAFE_INTEGER));
  for (const id of [input.planId,input.sessionId]) fail(id === null || typeof id === 'string' && id.length <= 512);
}

function startPlan(spec, now) {
  fields(spec,['projectId','subtaskId','mode','rounds','focusMs','restMs','automatic','extendAfterPlan','exactEndAt','offlineStartedAt']);
  fail(['ROUNDS','MINIMAL','MARATHON'].includes(spec.mode));
  fail(typeof spec.projectId === 'string' && (spec.subtaskId === null || typeof spec.subtaskId === 'string'));
  fail(between(spec.rounds,1,24) && between(spec.focusMs,60000,10800000) && between(spec.restMs,0,3600000));
  fail(typeof spec.automatic === 'boolean' && (spec.extendAfterPlan === undefined || typeof spec.extendAfterPlan === 'boolean'));
  const originStart = spec.offlineStartedAt ?? now;
  if (spec.offlineStartedAt !== undefined) {
    fail(between(spec.offlineStartedAt, now - 12*3600000, now), 'INVALID_OFFLINE_START');
    fail(spec.offlineStartedAt + spec.focusMs > now, 'OFFLINE_ROUND_ALREADY_ENDED', 409);
  }
  if (spec.exactEndAt != null) {
    fail(spec.mode !== 'ROUNDS' && between(spec.exactEndAt,originStart+1,originStart+24*(spec.focusMs+spec.restMs)), 'INVALID_DEADLINE');
    const remaining = spec.exactEndAt - originStart;
    // A terminal break gets no extra round. A short final focus still counts.
    fail(Math.ceil(remaining/(spec.focusMs+spec.restMs)) === spec.rounds,'PLAN_ROUNDS_CHANGED',409);
  }
  return {
    plan: {
      id:randomUUID(),projectId:spec.projectId,subtaskId:spec.subtaskId,mode:spec.mode,totalRounds:spec.rounds,
      completedSessionIds:[],phase:'READY',focusDurationMs:spec.focusMs,restDurationMs:spec.restMs,
      currentSessionId:null,phaseEndsAt:null,exactEndAt:spec.exactEndAt == null ? null : iso(spec.exactEndAt),
      terminalRest:false,cancelled:false,cancellationCategory:null,cancellationNote:null,hasStarted:true,
      ...(spec.extendAfterPlan ? {extendAfterPlan:true} : {}),
    },
    startAtMs: originStart,
  };
}

// Owns a single transaction's mutable rows. Every time comes from the service
// clock or an earlier persisted deadline, never the receiving device's clock.
export class SharedPlan {
  constructor(state, extra) {
    this.state = state;
    this.plan = extra?.plan ?? null;
    this.automatic = extra?.automaticEnabled ?? false;
  }

  get extra() { return {plan:this.plan, automaticEnabled:this.plan != null && this.automatic}; }
  get owner() { return this.state.projects.find(p=>p.id === this.plan.projectId); }

  apply(command, at) {
    const result = execute(this.state,command,{now:()=>new Date(at)});
    fail(result.ok,result.error?.code ?? 'DOMAIN_CONFLICT',409);
    this.state = result.state;
  }

  pending() {
    if (!this.plan) return [];
    const ids = new Set(this.plan.completedSessionIds);
    for (let i=1;i<=(this.plan.extensionRounds ?? 0);i++) ids.add(this.extensionId(i));
    for (const report of this.state.progressReports) for (const id of report.focusSessionIds) ids.delete(id);
    for (const building of this.state.habitBuildings) for (const id of building.focusSessionIds) ids.delete(id);
    for (const project of this.state.projects) for (const id of project.habit?.completedFocusSessionIds ?? []) ids.delete(id);
    return this.state.focusHistory.filter(row=>ids.has(row.id) && !row.settledAt).map(row=>row.id);
  }

  phase(phase) {
    Object.assign(this.plan,{phase,currentSessionId:null,phaseEndsAt:null,terminalRest:false});
    delete this.plan.restStartedAt;
  }

  finish() {
    this.automatic = false;
    if (this.pending().length) this.phase('REPORT');
    else this.plan = null;
  }

  extensionId(n) { return ['session',this.plan.id,'extension',this.plan.mode,n].join(':'); }

  startAt(at) {
    const p = this.plan;
    const extending = !!p.extensionStartedAt;
    if (!extending && p.exactEndAt && Date.parse(p.exactEndAt) <= at) return this.finish();
    const deferred = p.mode === 'MINIMAL' || (extending && this.owner?.habit?.awaitingNextBuilding);
    const sessionId = extending ? this.extensionId(p.extensionRounds+1) :
      ['session',p.id,p.completedSessionIds.length+1,randomUUID()].join(':');
    this.apply({type:'StartFocus',sessionId,projectId:p.projectId,subtaskId:p.subtaskId,
      plannedDurationMs:p.focusDurationMs,
      ...(!extending && p.exactEndAt ? {deadlineAt:p.exactEndAt} : {}),
      ...(p.mode !== 'ROUNDS' || deferred ? {marathon:true} : {}),
      ...(deferred ? {deferredSettlement:true} : {})},at);
    this.phase('FOCUS');
    p.currentSessionId = sessionId;
    p.phaseEndsAt = this.state.activeFocusSession.endsAt;
  }

  extend(at) {
    this.automatic = false;
    this.plan.extensionStartedAt = iso(at);
    this.plan.extensionRounds = 0;
    this.startAt(at);
  }

  ready(at) {
    this.phase('READY');
    if (this.automatic) this.startAt(at);
  }

  rest(at) {
    const p = this.plan;
    const end = Math.min(at+p.restDurationMs,p.exactEndAt ? Date.parse(p.exactEndAt) : Infinity);
    if (end <= at) return this.ready(at);
    this.phase('REST');
    p.restStartedAt = iso(at);
    p.phaseEndsAt = iso(end);
    p.terminalRest = p.phaseEndsAt === p.exactEndAt;
    if (p.terminalRest) this.automatic = false;
  }

  complete(at, manual=false) {
    const p = this.plan;
    this.apply(manual ? {type:'CompleteFocusEarly',reportId:randomUUID()} : {type:'CompleteFocus'},at);
    if (p.extensionStartedAt) {
      p.extensionRounds++;
      return this.startAt(at);
    }
    p.completedSessionIds.push(p.currentSessionId);
    if (manual) this.automatic = false;
    const last = p.completedSessionIds.length === p.totalRounds;
    const deadline = p.exactEndAt && Date.parse(p.exactEndAt);
    if (last && !manual && p.extendAfterPlan && (!deadline || deadline <= at)) return this.extend(at);
    if (p.mode === 'ROUNDS' && this.owner.kind !== 'habit') {
      if (manual) return this.finish(); // CompleteFocusEarly already reported this subtask.
      return this.phase('REPORT');
    }
    if (p.mode !== 'MINIMAL' && this.owner.habit?.awaitingNextBuilding) return this.finish();
    if (last && (manual || !deadline || deadline <= at || !p.restDurationMs)) return this.finish();
    this.rest(at);
  }

  advance(now) {
    // Limit work under a single write lock. Planned sessions cap at 24 rounds;
    // 200 steps covers >80 hours of unattended extension rounds cleanly.
    for (let step=0;step<200;step++) {
      const due = planDue(this.plan);
      if (due == null || due > now) return;
      if (this.plan.phase === 'FOCUS') this.complete(due);
      else if (this.plan.phase === 'READY') this.finish();
      else if (!this.plan.terminalRest) this.ready(due);
      else if (this.plan.extendAfterPlan) this.extend(due);
      else this.finish();
    }
  }

  endExtension(at) {
    const p = this.plan;
    const active = this.state.activeFocusSession;
    const elapsed = at-Date.parse(active.startedAt);
    fail(elapsed >= 0 && elapsed < active.plannedDurationMs,'PLAN_CONFLICT',409);
    if (elapsed*2 >= active.plannedDurationMs) {
      active.plannedDurationMs = elapsed;
      active.endsAt = iso(at);
      this.apply({type:'CompleteFocus'},at);
      p.extensionRounds++;
    } else if (elapsed > 0) this.apply({type:'CancelFocus'},at);
    else this.state.activeFocusSession = null;
    if (p.mode === 'ROUNDS' && p.subtaskId === null && this.pending().length) {
      this.apply({type:'ReportMarathonFocus',focusSessionIds:this.pending(),entries:[],habitAllocations:[]},at);
    }
    if (!this.pending().length) this.settleTail(at);
    this.finish();
  }

  // Matches BLOCKCOLC.md and Android FocusCoordinator.stopAfterIntegrity:
  // reaching the excursion limit terminates the plan, keeps completed rounds,
  // and settles pooled unsettled rounds as unassigned.
  stopAfterIntegrity(at) {
    const p = this.plan;
    const unsettled = this.pending();
    if (unsettled.length) {
      if (p.mode !== 'ROUNDS' || p.subtaskId == null) {
        this.apply({type:'ReportMarathonFocus',focusSessionIds:unsettled,entries:[],habitAllocations:[]},at);
      } else if (p.extensionStartedAt) {
        const subtask = this.owner?.subtasks?.find(item => item.id === p.subtaskId);
        if (subtask) {
          this.apply({
            type:'ReportSubtaskProgress',reportId:'integrity:'+p.id,focusSessionIds:unsettled,
            subtaskId:p.subtaskId,progressBasisPoints:subtask.progressBasisPoints,
          },at);
        }
      }
    }
    this.settleTail(at);
    this.automatic = false;
    this.plan = null;
  }

  settleTail(at) {
    if (!this.plan?.extensionStartedAt) return;
    const id = this.extensionId(this.plan.extensionRounds+1);
    const tail = this.state.focusHistory.find(s=>s.id===id && s.status==='interrupted');
    if (tail) tail.settledAt = iso(at);
  }

  orderedPending() {
    // Full rounds precede shortened final rounds (FocusReportTime.orderFullFirst parity).
    const ids = this.pending();
    const byId = new Map(this.state.focusHistory.map(row => [row.id, row]));
    const full = [], short = [];
    for (const id of ids) {
      const row = byId.get(id);
      if (row && row.actualDurationMs < this.plan.focusDurationMs && row.status === 'completed') short.push(id);
      else full.push(id);
    }
    return [...full, ...short];
  }

  report(input, at) {
    const p = this.plan;
    const allPending = this.orderedPending();
    fail(allPending.length > 0, 'PLAN_NOT_READY', 409);
    const notes = [];
    const partialHabit = input.partialHabit === true;
    if (p.mode === 'ROUNDS') {
      fail(!partialHabit && between(input.progressBasisPoints,0,10000) && input.entries == null && input.habitAllocations == null && input.allocationOrder == null);
      this.apply({type:'ReportSubtaskProgress',reportId:randomUUID(),focusSessionIds:allPending,subtaskId:p.subtaskId,
        progressBasisPoints:input.progressBasisPoints},at);
      notes.push([allPending.at(-1),note(input.nextStep,160)]);
    } else {
      fail(Array.isArray(input.entries) && Array.isArray(input.habitAllocations) && input.progressBasisPoints == null && input.nextStep == null);
      if (input.allocationOrder !== undefined) {
        fail(Array.isArray(input.allocationOrder) && input.allocationOrder.every(item => typeof item === 'string' && item.length <= 512));
      }
      const habitAllocations = input.habitAllocations.map(row=>{
        fields(row,['projectId','rounds']);
        fail(typeof row.projectId === 'string' && between(row.rounds,1,allPending.length));
        return row;
      });
      let assigned = habitAllocations.reduce((n,row)=>n+row.rounds,0);
      const entries = input.entries.map(row=>{
        fields(row,['projectId','subtaskId','progressBasisPoints','rounds','nextStep']);
        fail(between(row.rounds,1,allPending.length));
        assigned += row.rounds;
        notes.push([allPending[assigned-1],note(row.nextStep,160)]);
        return {reportId:randomUUID(),projectId:row.projectId,subtaskId:row.subtaskId,
          progressBasisPoints:row.progressBasisPoints,rounds:row.rounds};
      });
      fail(assigned <= allPending.length, 'INVALID_INPUT');
      if (partialHabit) {
        fail(habitAllocations.length > 0 && entries.length === 0 && assigned > 0 && assigned < allPending.length, 'INVALID_INPUT');
        const subset = allPending.slice(0, assigned);
        this.apply({type:'ReportMarathonFocus',focusSessionIds:subset,entries:[],habitAllocations},at);
        // Stay in REPORT phase so remaining unsettled rounds stay assignable after selecting the next habit blueprint.
        return;
      }
      this.apply({type:'ReportMarathonFocus',focusSessionIds:allPending,entries,habitAllocations},at);
    }
    for (const [id,value] of notes) if (value) {
      const target = this.state.focusHistory.find(row=>row.id===id);
      if (target) target.nextStep = value;
    }
    this.settleTail(at);
    if (p.cancelled || p.extensionStartedAt || p.completedSessionIds.length >= p.totalRounds || this.owner.status === 'monument') this.plan = null;
    else this.rest(at);
  }

  command(input, at, isOrigin) {
    const action = input.action;
    if (action === 'start') {
      fail(!this.plan && !this.state.activeFocusSession,'PLAN_IN_PROGRESS',409);
      const created = startPlan(input.spec,at);
      this.plan = created.plan;
      this.automatic = input.spec.automatic && this.plan.totalRounds>1;
      if (this.state.activeProjectId !== this.plan.projectId) this.apply({type:'SwitchActiveProject',projectId:this.plan.projectId},at);
      return this.startAt(created.startAtMs);
    }
    const p = this.plan;
    fail(p,'PLAN_NOT_FOUND',409);
    const requirePhase = expected => fail(p.phase === expected,'PLAN_NOT_READY',409);
    if (action === 'report') { requirePhase('REPORT'); return this.report(input,at); }
    if (action === 'resume') {
      requirePhase('READY');
      fail(typeof input.automatic === 'boolean');
      this.automatic = input.automatic && p.completedSessionIds.length+1 < p.totalRounds;
      return this.startAt(at);
    }
    if (action === 'skipRest') {
      requirePhase('REST');
      if (p.terminalRest) return this.finish();
      return this.ready(at);
    }
    requirePhase('FOCUS');
    if (action === 'finishExtension') {
      fail(p.extensionStartedAt,'PLAN_NOT_EXTENDED',409);
      return this.endExtension(at);
    }
    if (action === 'exempt') {
      fail(isOrigin,'ORIGIN_ONLY',403);
      return this.apply({type:'GrantFocusLifecycleExemption'},at);
    }
    if (action === 'background' || action === 'foreground') {
      fail(isOrigin,'ORIGIN_ONLY',403);
      if (action === 'background') fail(['app-switch','screen-lock','system-exempt','web-visibility'].includes(input.reason));
      const beforeId = this.state.activeFocusSession?.id ?? null;
      this.apply(action==='background' ? {type:'RecordFocusBackgrounded',reason:input.reason} : {type:'RecordFocusForegrounded'},at);
      if (beforeId && !this.state.activeFocusSession) {
        const recorded = this.state.focusHistory.find(row => row.id === beforeId);
        if (recorded?.interruptionReason === 'app-switch-limit') {
          return this.stopAfterIntegrity(at);
        }
        this.automatic = false;
        if (p.totalRounds===1) this.finish();
        else this.phase('READY');
      }
      return;
    }
    fail(!p.extensionStartedAt,'EXTENSION_IN_PROGRESS',409);
    if (action === 'early') return this.complete(at,true);
    const category = input.category ?? null;
    const message = note(input.note,200);
    fail(category === null || categories.includes(category));
    if (action === 'cancel' && p.totalRounds>1) fail(category,'CANCELLATION_REASON_REQUIRED');
    this.apply({type:'CancelFocus',interruptionCategory:category,...(message ? {interruptionNote:message} : {})},at);
    this.automatic = false;
    if (action === 'interrupt' && p.totalRounds>1) return this.phase('READY');
    p.cancelled = true;
    p.cancellationCategory = category;
    p.cancellationNote = message;
    this.finish();
  }
}
