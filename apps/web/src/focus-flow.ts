import type { ApplicationCommand, ApplicationResult } from '@blockcolc/application';
import type { DomainState, FocusInterruptionCategory } from '@blockcolc/domain';
import type { FocusPreferences } from './app-types';
import { marathonEndInstant } from './marathon-end-time';
import { unsettledMarathonSessions } from './marathon-settlement';
import { createAutomaticContinuationSchedule, newAutomaticContinuationAuthorizationId, planRoundsForDuration, reconcileRoundPlan, isUnstartedMarathonPlan, exactPlanEndMs,planRoundDurationMs,finishExactPlan,MAX_MARATHON_ROUNDS,type RoundPlan } from './round-plan';
import { markFocusPerformance } from './focus-performance';
import { t } from './i18n';

interface FocusDispatchOptions { deferRefresh?: boolean }

export interface FocusPlanDraft {
  projectId?: string;
  rounds: number;
  mode: 'rounds' | 'marathon';
  endAt: string;
  selectedId: string | null;
}

export interface FocusFlowPorts {
  snapshot: () => DomainState;
  replacementRevision?: () => number;
  dispatch: (command: ApplicationCommand, options?: FocusDispatchOptions) => Promise<ApplicationResult>;
  refresh?: () => void;
  resume: () => Promise<void>;
  readPlan: () => RoundPlan | null;
  writePlan: (plan: RoundPlan | null) => void;
  preferences: () => FocusPreferences;
  /** Last confirmed choices, also used when starting without a persisted plan. */
  draft: () => FocusPlanDraft;
  /** Editing never changes the choices used by the timer or start action. */
  planDraft?: () => FocusPlanDraft;
  commitDraft?: (draft: FocusPlanDraft) => void;
  nowMs: () => number;
  closeEnding: () => void;
  closePlan: () => void;
  resetDraftMode: () => void;
  constructionFeedback: () => void;
  newAuthorizationId?: () => string;
}

/** Orchestration only: commands still commit through the application's single queue. */
export function createFocusFlow(ports: FocusFlowPorts) {
  let busy = false;
  const breakIntervalFrom = (startMs: number, plan: RoundPlan | null, fallbackMinutes: number) => {
    const durationMs = plan?.automaticContinuation?.breakDurationMs ?? fallbackMinutes * 60_000;
    return {
      breakStartedAt: new Date(startMs).toISOString(),
      breakEndsAt: new Date(startMs + durationMs).toISOString(),
    };
  };
  const context = () => {
    const state = ports.snapshot();
    const preferences = ports.preferences();
    const nowMs = ports.nowMs();
    const active = state.projects.find(project => project.id === state.activeProjectId);
    const saved = ports.readPlan();
    const valid = saved?.automaticContinuation && (saved.automaticContinuation.replacementRevision ?? 0) !== (ports.replacementRevision?.() ?? 0) ? null : saved;
    const plan = reconcileRoundPlan(valid, state, state.activeProjectId ?? '', nowMs, preferences.breakMinutes * 60000, preferences.breakMinutes * 60000);
    return { state, preferences, nowMs, active, plan, draft: ports.draft() };
  };
  // This is a local double-submission guard, not another command queue.
  const submit = async (operation: () => Promise<void>) => {
    if (busy) return;
    busy = true;
    try { await operation(); } finally { busy = false; }
  };
  const finishBreak = (skip: boolean) => {
    const plan = ports.readPlan();
    if (plan?.status !== 'break') return;
    if (!skip && (!plan.breakEndsAt || Date.parse(plan.breakEndsAt) > ports.nowMs())) return;
    if (plan.endAfterBreak) ports.writePlan(exactPlanEndMs(plan)!==null?finishExactPlan(plan,ports.snapshot()):null);
    else {
      const { breakStartedAt: _breakStartedAt, breakEndsAt: _breakEndsAt, ...withoutBreak } = plan;
      const nextRoundStartsAt = new Date(skip ? ports.nowMs() : Date.parse(plan.breakEndsAt!)).toISOString();
      const automaticContinuation = plan.automaticContinuation
        ? { ...plan.automaticContinuation, nextRoundStartsAt, reservation: undefined }
        : undefined;
      ports.writePlan({ ...withoutBreak, status: 'ready',
        ...(automaticContinuation ? { automaticContinuation } : {}) });
    }
  };
  const cancelPlan = async (reason: FocusInterruptionCategory | null = null, note = ''): Promise<boolean> => {
    let { plan } = context();
    if (!plan) {
      if (ports.readPlan()?.cancellationRequested) ports.writePlan(null);
      ports.closePlan();
      ports.closeEnding();
      return true;
    }
    if(isUnstartedMarathonPlan(plan,Boolean(ports.snapshot().activeFocusSession))
      &&unsettledMarathonSessions(ports.snapshot(),plan.projectId).length===0){
      ports.writePlan(null);ports.resetDraftMode();ports.closePlan();ports.closeEnding();return true;
    }
    const cancellationReason = plan.cancellationRequested && reason === null ? plan.cancellationReason ?? null : reason;
    const cancellationNote = plan.cancellationRequested && !note.trim() ? plan.cancellationNote : note.trim();
    if ((cancellationNote?.length ?? 0) > 200) return false;
    if (!plan.cancellationRequested) {
      const { automaticContinuation: _automaticContinuation, ...withoutAuthorization } = plan;
      plan = { ...withoutAuthorization, cancellationRequested: true, cancellationReason,
        ...(cancellationNote ? { cancellationNote } : {}) };
      ports.writePlan(plan);
    }
    const current = ports.snapshot().activeFocusSession;
    if (current) {
      if (Date.parse(current.endsAt) <= ports.nowMs()) await ports.resume();
      else {
        const interrupted = await ports.dispatch({ type: 'CancelFocus', interruptionCategory: cancellationReason,
          ...(cancellationNote ? { interruptionNote: cancellationNote } : {}) });
        if (!interrupted.ok) return false;
      }
    }
    // Read after the interruption/natural completion, never settle a stale UI snapshot.
    const latest = ports.snapshot();
    const host = latest.projects.find(project => project.id === plan.projectId);
    const directHabitSettlement = host?.kind === 'habit' && plan.deferredSettlement !== true;
    const hasCompletedRounds = directHabitSettlement ? false : plan.mode === 'marathon'
      ? unsettledMarathonSessions(latest, plan.projectId).length > 0
      : latest.focusHistory.some(session => session.projectId === plan.projectId
        && session.status === 'completed'
        && !latest.progressReports.some(report => report.focusSessionIds.includes(session.id)));
    if (hasCompletedRounds) {
      const { automaticContinuation: _automaticContinuation, ...withoutAuthorization } = plan;
      const { cancellationRequested: _cancellationRequested, ...reportPlan } = withoutAuthorization;
      ports.writePlan({ ...reportPlan, status: plan.mode === 'marathon' ? 'report' : 'ready', currentSessionId: undefined,
        breakStartedAt: undefined, breakEndsAt: undefined, endAfterBreak: undefined, cancellationReason, cancellationNote });
    } else {
      ports.writePlan(null);
    }
    if (plan.mode === 'marathon') ports.resetDraftMode();
    ports.closePlan();
    ports.closeEnding();
    return true;
  };
  const flow = {
    get busy() { return busy; },
    finishBreak: () => finishBreak(false),
    skipBreak: () => finishBreak(true),
    continueFromBreak: async (): Promise<void> => {
      if (busy) return;
      const plan = ports.readPlan();
      if (!plan || (plan.status !== 'break' && plan.status !== 'ready') || ports.snapshot().activeFocusSession) return;
      // Starting the next round can commit the final `focus` plan directly.
      // The old path first persisted `ready`, published a React render, then
      // persisted `focus`; that duplicate storage/render hop was the visible
      // ready-double-tap delay. If the domain command fails, the untouched
      // break remains recoverable, so this does not trade away truth.
      if (plan.status === 'break' && plan.endAfterBreak) finishBreak(true);
      if (plan.endAfterBreak || plan.completedRounds >= plan.totalRounds) return;
      // Keep the domain commit and the final plan write in one caller task.
      await flow.startFocus();
    },
    cancelPlan: async (reason: FocusInterruptionCategory | null = null, note = ''): Promise<boolean> => {
      if (busy) return false;
      busy = true;
      try { return await cancelPlan(reason, note); } finally { busy = false; }
    },
    confirmPlan: () => submit(async () => {
      let { active, plan, draft: confirmedDraft, preferences, nowMs } = context();
      if (plan) { await cancelPlan(); return; }
      if (!active || ports.snapshot().activeFocusSession) return;
      const draft = { ...(ports.planDraft?.() ?? confirmedDraft) };
      const target=ports.snapshot().projects.find(project=>project.id===(draft.projectId??active!.id)&&(project.status==='active'||project.status==='paused'));
      if(!target||target.kind==='habit'&&target.habit?.awaitingNextBuilding)throw Error(t('任务状态已变化，请重新选择。'));
      if (target.kind !== 'habit') {
        const selected = target.subtasks.find(item => item.id === draft.selectedId && item.progressBasisPoints < 10000)
          ?? (target.id===active.id?target.subtasks.find(item => item.progressBasisPoints < 10000):undefined);
        if (!selected) throw Error(t('任务状态已变化，请重新选择。'));
        draft.selectedId = selected.id;
      }else draft.selectedId=null;
      // Validate all draft choices before changing the durable active project.
      const endMs=draft.mode==='marathon'?marathonEndInstant(draft.endAt,nowMs):null;
      const schedule=endMs===null?null:planRoundsForDuration(endMs-nowMs,preferences.focusMinutes,preferences.breakMinutes,MAX_MARATHON_ROUNDS+1);
      if(draft.mode==='marathon'&&(!schedule||schedule.rounds>MAX_MARATHON_ROUNDS))return;
      let switched=false;
      if(target.id!==active.id){
        const result=await ports.dispatch({type:'SwitchActiveProject',projectId:target.id},{deferRefresh:true});
        if(!result.ok)throw Error(t('任务切换未保存，请重试。'));
        active=ports.snapshot().projects.find(project=>project.id===target.id)!;switched=true;
      }
      try{
      if (draft.mode === 'marathon') {
        const subtaskId = active.kind === 'habit' ? null : active.subtasks.find(item => item.progressBasisPoints < 10000)?.id ?? active.subtasks[0]?.id ?? null;
        if (active.kind !== 'habit' && subtaskId === null) return;
        ports.writePlan({ projectId: active.id, subtaskId, totalRounds: schedule!.rounds, completedRounds: 0, status: 'ready', reportedSessionIds: [], mode: 'marathon', endAt: new Date(endMs!).toISOString(),deadlinePolicy:'exact' });
      }
      draft.projectId=active.id;
      ports.commitDraft?.(draft);
      ports.closePlan();
      }finally{if(switched)ports.refresh?.();}
    }),
    startFocus: (total?: number) => submit(async () => {
      const { state, active, plan, draft, preferences, nowMs } = context();
      if (!active || (active.kind === 'habit' && active.habit?.awaitingNextBuilding && plan?.deferredSettlement !== true)) return;
      const marathonDraft = draft.mode === 'marathon' && !plan;
      const host = plan?.mode === 'marathon' ? state.projects.find(project => project.id === plan.projectId) ?? active : active;
      const isHabit = host.kind === 'habit';
      const marathonRound = plan?.mode === 'marathon' || marathonDraft;
      const focusMinutes = marathonRound ? preferences.focusMinutes : isHabit ? preferences.habitFocusMinutes : preferences.focusMinutes;
      let rounds = total ?? plan?.totalRounds ?? draft.rounds;
      let endAt = plan?.endAt;
      if (marathonDraft) {
        const endMs = marathonEndInstant(draft.endAt, nowMs);
        const schedule = endMs === null ? null : planRoundsForDuration(endMs - nowMs, focusMinutes, preferences.breakMinutes,MAX_MARATHON_ROUNDS+1);
        if (!schedule||schedule.rounds>MAX_MARATHON_ROUNDS) return;
        rounds = schedule.rounds; endAt = new Date(endMs!).toISOString();
      }
      const deferred = plan?.deferredSettlement === true;
      const selected = active.subtasks.find(item => item.id === draft.selectedId) ?? active.subtasks[0];
      const subtaskId = isHabit || deferred ? null : marathonRound
        ? host.subtasks.find(item => item.progressBasisPoints < 10000)?.id ?? host.subtasks[0]?.id ?? null
        : plan?.subtaskId ?? selected?.id ?? null;
      if (!isHabit && !deferred && subtaskId === null) return;
      const next: RoundPlan = plan ? { ...plan } : { projectId: host.id, subtaskId, totalRounds: rounds, completedRounds: 0, status: 'focus', reportedSessionIds: [] };
      if (!isHabit && !deferred) next.subtaskId = subtaskId;
      if (marathonDraft) { next.mode = 'marathon'; next.endAt = endAt; next.deadlinePolicy='exact'; }
      const previousPlan = ports.readPlan();
      const focusDurationMs = preferences.autoContinueFocus && plan?.automaticContinuation
        ? plan.automaticContinuation.focusDurationMs
        : focusMinutes * 60_000;
      const boundedDurationMs=planRoundDurationMs(next,focusDurationMs,nowMs);
      if(boundedDurationMs<=0){ports.writePlan(finishExactPlan(next,state));ports.refresh?.();return;}
      const hasNextRound = next.completedRounds + 1 < next.totalRounds && !next.endAfterBreak && next.status !== 'report';
      if (preferences.autoContinueFocus && hasNextRound) {
        next.automaticContinuation ??= createAutomaticContinuationSchedule(
          ports.newAuthorizationId?.() ?? newAutomaticContinuationAuthorizationId(),
          focusDurationMs,
          preferences.breakMinutes * 60_000,
          ports.replacementRevision?.() ?? 0,
        );
        // A user-started round consumes the current due slot. The next absolute
        // start is derived from this round's end and frozen break duration.
        next.automaticContinuation = { ...next.automaticContinuation, nextRoundStartsAt: undefined, reservation: undefined };
      } else if (next.automaticContinuation) {
        delete next.automaticContinuation;
      }
      const automaticPlanChanged = JSON.stringify(previousPlan?.automaticContinuation ?? null)
        !== JSON.stringify(next.automaticContinuation ?? null);
      if (automaticPlanChanged || !plan) {
        // The plan context is not atomic with domain focus. Persist a ready
        // write-ahead copy when this call is creating the first plan; if the
        // process dies after StartFocus, authoritative active focus reconciles it.
        const writeAhead = { ...next, status: 'ready' as const, currentSessionId: undefined };
        ports.writePlan(writeAhead);
      }
      markFocusPerformance('command-queued');
      const result = await ports.dispatch({ type: 'StartFocus', subtaskId: next.subtaskId, plannedDurationMs: boundedDurationMs,
        ...(exactPlanEndMs(next)!==null?{deadlineAt:next.endAt}:{}),
        ...(deferred ? { deferredSettlement: true } : {}), ...(marathonRound ? { projectId: host.id, marathon: true } : {}) }, { deferRefresh: true });
      if (!result.ok) {
        if ((automaticPlanChanged || !plan) && !ports.snapshot().activeFocusSession) ports.writePlan(previousPlan);
        return;
      }
      markFocusPerformance('command-committed');
      const { breakStartedAt: _breakStartedAt, breakEndsAt: _breakEndsAt, ...withoutBreak } = next;
      const started = result.events.find(event => event.type === 'FocusStarted');
      const firstSession = result.state.activeFocusSession;
      if (next.mode === 'marathon' && next.deadlinePolicy!=='exact' && next.completedRounds === 0 && firstSession && next.endAt) {
        const confirmedEnd = Date.parse(firstSession.startedAt) + next.totalRounds * focusDurationMs
          + Math.max(0, next.totalRounds - 1) * (next.automaticContinuation?.breakDurationMs ?? preferences.breakMinutes * 60_000);
        if (confirmedEnd - Date.parse(next.endAt) <= 60_000)
          next.endAt = new Date(Math.max(Date.parse(next.endAt), confirmedEnd)).toISOString();
      }
      ports.writePlan({ ...withoutBreak, ...(next.endAt ? {endAt:next.endAt} : {}), status: 'focus', hasStarted: true, currentSessionId: started?.sessionId });
      ports.refresh?.();
    }),
    interruptFocus: (interruptionCategory: FocusInterruptionCategory | null) => submit(async () => {
      const { plan } = context();
      const current = ports.snapshot().activeFocusSession;
      if (current && Date.parse(current.endsAt) <= ports.nowMs()) { ports.closeEnding(); await ports.resume(); return; }
      // Remove authorization BEFORE the domain commit notifies the coordinator.
      // Otherwise a zero-break early end can launch another round in that gap.
      const paused = plan ? { ...plan, automaticContinuation: undefined } : null;
      if (paused) ports.writePlan(paused);
      const result = await ports.dispatch({ type: 'CancelFocus', interruptionCategory }, { deferRefresh: true });
      if (!result.ok) { if (paused) ports.writePlan(plan); return; }
      if (plan && plan.totalRounds > 1) {
        const { breakStartedAt: _breakStartedAt, breakEndsAt: _breakEndsAt, endAfterBreak: _endAfterBreak,
          automaticContinuation: _automaticContinuation, ...withoutAuthorization } = plan;
        ports.writePlan({ ...withoutAuthorization, status: 'ready', hasStarted: true, currentSessionId: undefined });
      } else {
        ports.writePlan(null);
        if (plan?.mode === 'marathon') ports.resetDraftMode();
      }
      ports.refresh?.();
      ports.closeEnding();
    }),
    completeEarly: () => submit(async () => {
      const { plan, active } = context();
      const current = ports.snapshot().activeFocusSession;
      if (current && Date.parse(current.endsAt) <= ports.nowMs()) { ports.closeEnding(); await ports.resume(); return; }
      const paused = plan ? { ...plan, automaticContinuation: undefined } : null;
      if (paused) ports.writePlan(paused);
      const result = await ports.dispatch({ type: 'CompleteFocusEarly' }, { deferRefresh: true });
      if (!result.ok) { if (paused) ports.writePlan(plan); return; }
      ports.closeEnding();
      const sealed = result.events.some(event => event.type === 'ProjectSealedAsMonument' || event.type === 'HabitBuildingCompleted');
      const isHabit = plan?.mode === 'marathon'
        ? plan.deferredSettlement !== true && result.state.projects.find(project => project.id === plan.projectId)?.kind === 'habit'
        : active?.kind === 'habit';
      const sessionId = result.events.find(event => event.type === 'FocusCompletedEarly')?.sessionId;
      const reportedSessionIds = plan && sessionId && !plan.reportedSessionIds.includes(sessionId) ? [...plan.reportedSessionIds, sessionId] : plan?.reportedSessionIds ?? [];
      if (plan?.mode === 'marathon') {
        const completedRounds = plan.completedRounds + 1;
        const next = { ...plan, completedRounds, currentSessionId: undefined, reportedSessionIds };
        if (isHabit && (sealed || completedRounds >= plan.totalRounds)) { ports.resetDraftMode(); ports.writePlan(null); }
        else if (completedRounds >= plan.totalRounds) {
          const { automaticContinuation: _automaticContinuation, ...withoutAuthorization } = next;
          ports.writePlan({ ...withoutAuthorization, status: 'report' });
        }
        else {
          ports.writePlan({ ...next, status: 'ready', breakStartedAt: undefined,
            breakEndsAt: undefined, automaticContinuation: undefined });
        }
        ports.refresh?.(); return;
      }
      if (!isHabit || sealed || !plan || plan.completedRounds + 1 >= plan.totalRounds) ports.writePlan(null);
      else ports.writePlan({ ...paused!, completedRounds: plan.completedRounds + 1, status: 'ready',
        breakStartedAt: undefined, breakEndsAt: undefined, currentSessionId: undefined, reportedSessionIds });
      ports.refresh?.();
    }),
    /** The report UI supplies its pre-submit plan, preventing a recovered round from being counted twice. */
    afterReport: (plan: RoundPlan | null, sessionId: string) => {
      if (!plan) return;
      ports.constructionFeedback();
      if (plan.cancellationRequested === true || plan.cancellationReason !== undefined || plan.cancellationNote !== undefined) { ports.writePlan(null); return; }
      const reportedSessionIds = plan.reportedSessionIds.includes(sessionId) ? plan.reportedSessionIds : [...plan.reportedSessionIds, sessionId];
      // The committed-state coordinator can reconcile this report before its
      // receipt finishes. Session identities, not callback count, own rounds.
      const completedRounds = Math.max(plan.completedRounds, reportedSessionIds.length);
      if (completedRounds >= plan.totalRounds) { ports.writePlan(null); return; }
      const breakMinutes = ports.preferences().breakMinutes;
      const reportedAt = ports.snapshot().progressReports.find(report => report.focusSessionIds.includes(sessionId))?.reportedAt;
      const breakStartMs = reportedAt ? Date.parse(reportedAt) : ports.nowMs();
      const interval = breakIntervalFrom(breakStartMs, plan, breakMinutes);
      const durationMs = Date.parse(interval.breakEndsAt) - breakStartMs;
      const automaticContinuation = plan.automaticContinuation
        ? { ...plan.automaticContinuation,
            ...(durationMs === 0 ? { nextRoundStartsAt: interval.breakEndsAt } : { nextRoundStartsAt: undefined }),
            reservation: undefined }
        : undefined;
      if (durationMs === 0) {
        const { breakStartedAt: _breakStartedAt, breakEndsAt: _breakEndsAt, endAfterBreak: _endAfterBreak, ...withoutBreak } = plan;
        ports.writePlan({ ...withoutBreak, completedRounds, status: 'ready', currentSessionId: undefined, reportedSessionIds,
          ...(automaticContinuation ? { automaticContinuation } : {}) });
      } else ports.writePlan({ ...plan, completedRounds, status: 'break', ...interval, currentSessionId: undefined, reportedSessionIds,
        ...(automaticContinuation ? { automaticContinuation } : {}) });
    },
    afterMarathonReport: () => { ports.resetDraftMode(); ports.writePlan(null); ports.constructionFeedback(); },
};
  return flow;
}
