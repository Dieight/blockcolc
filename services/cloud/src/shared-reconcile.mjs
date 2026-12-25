import { randomUUID } from 'node:crypto';
import { execute, holidaysOnDate } from '../build/domain.mjs';
import { accountDate, fail } from './wire.mjs';

const iso = ms => new Date(ms).toISOString();
const between = (n, lo, hi) => Number.isSafeInteger(n) && n >= lo && n <= hi;
const categories = ['external-interruption','task-blocked','fatigue','priority-changed','device-or-app','other'];

function fields(value, allowed) {
  fail(value && typeof value === 'object' && !Array.isArray(value));
  fail(Object.keys(value).every(key => allowed.includes(key)));
}

function cleanNote(value, max) {
  if (value == null) return null;
  fail(typeof value === 'string' && value.trim().length > 0 && value.trim().length <= max);
  return value.trim();
}

export function validateReconcileInput(input, now) {
  fields(input, ['requestId', 'epoch', 'records', 'resolutions']);
  fail(typeof input.requestId === 'string' && /^[a-zA-Z0-9_:-]{8,128}$/.test(input.requestId));
  fail(typeof input.epoch === 'string' && input.epoch.length > 0 && input.epoch.length <= 128);
  fail(Array.isArray(input.records) && input.records.length <= 64);
  if (input.resolutions !== undefined) {
    fail(Array.isArray(input.resolutions) && input.resolutions.length <= 64);
    for (const item of input.resolutions) {
      fields(item, ['localId', 'choice']);
      fail(typeof item.localId === 'string' && /^[a-zA-Z0-9_:-]{8,128}$/.test(item.localId));
      fail(item.choice === 'keep_remote' || item.choice === 'keep_local');
    }
  }
  const seen = new Set();
  for (const record of input.records) {
    fields(record, [
      'localId', 'deviceName', 'projectId', 'subtaskId', 'mode',
      'startedAt', 'endedAt', 'plannedDurationMs', 'status',
      'interruptionCategory', 'interruptionNote', 'nextStep', 'report',
    ]);
    fail(typeof record.localId === 'string' && /^[a-zA-Z0-9_:-]{8,128}$/.test(record.localId));
    fail(!seen.has(record.localId), 'DUPLICATE_ID');
    seen.add(record.localId);
    fail(typeof record.deviceName === 'string' && record.deviceName.trim().length > 0 && record.deviceName.length <= 64);
    fail(typeof record.projectId === 'string' && record.projectId.length > 0 && record.projectId.length <= 512);
    fail(record.subtaskId === null || (typeof record.subtaskId === 'string' && record.subtaskId.length > 0 && record.subtaskId.length <= 512));
    fail(['ROUNDS', 'MINIMAL', 'MARATHON'].includes(record.mode));
    fail(between(record.startedAt, now - 90 * 86400000, now + 5 * 60000));
    fail(between(record.endedAt, record.startedAt + 1, Math.min(record.startedAt + 12 * 3600000, now + 5 * 60000)));
    fail(between(record.plannedDurationMs, 60000, 10800000));
    fail(['completed', 'completed-early', 'interrupted'].includes(record.status));
    if (record.interruptionCategory != null) fail(categories.includes(record.interruptionCategory));
    cleanNote(record.interruptionNote, 200);
    cleanNote(record.nextStep, 160);
    if (record.report != null) {
      fields(record.report, ['progressBasisPoints', 'entries', 'habitAllocations']);
    }
  }
}

function sessionRange(session) {
  const start = Date.parse(session.startedAt);
  const end = start + Math.max(0, session.actualDurationMs ?? 0);
  return [start, end];
}

// Strict overlap check: touching endpoints (end === otherStart) do NOT overlap.
function overlaps(aStart, aEnd, bStart, bEnd) {
  return aEnd > aStart && bEnd > bStart && aStart < bEnd && bStart < aEnd;
}

function taskSummary(state, projectId, subtaskId) {
  const project = state.projects.find(p => p.id === projectId);
  const subtask = project?.kind === 'finite' ? project.subtasks.find(s => s.id === subtaskId) : null;
  return {
    projectTitle: project?.title ?? null,
    taskTitle: project?.kind === 'habit' ? project.title : (subtask?.title ?? project?.title ?? null),
  };
}

function analyzeImpact(state, overlappingSessions, record) {
  const ids = new Set(overlappingSessions.map(s => s.id));
  const active = state.activeFocusSession;
  const activeStart = active ? Date.parse(active.startedAt) : 0;
  const activeEnd = active ? Date.parse(active.endsAt) : 0;
  const affectsActivePlan = Boolean(active && overlaps(record.startedAt, record.endedAt, activeStart, activeEnd));
  const affectsExternal = overlappingSessions.some(s => s.id.startsWith('external-focus:'));
  const affectsMonument = overlappingSessions.some(s => {
    const project = state.projects.find(p => p.id === s.projectId);
    if (project?.status === 'monument') return true;
    return state.habitBuildings.some(b => b.focusSessionIds.some(id => ids.has(id)));
  });
  const touchedReports = state.progressReports.filter(r => r.focusSessionIds.some(id => ids.has(id)));
  const multiSessionReport = touchedReports.some(r => r.focusSessionIds.some(id => !ids.has(id)));
  const affectsHabitProgress = state.projects.some(p =>
    p.habit?.completedFocusSessionIds?.some(id => ids.has(id))
  );
  const affectedDates = new Set(overlappingSessions.map(s => s.completedLocalDate).filter(Boolean));
  const affectsGoalOrReward = [...affectedDates].some(date =>
    state.dailyGoals.some(g => g.date === date && g.reachedAt != null) ||
    state.decorationRewards.some(r => r.date === date)
  ) || state.holidayRewards.some(r => r.sourceSessionId && ids.has(r.sourceSessionId));
  return {
    affectsActivePlan,
    affectsExternal,
    affectsMonument,
    affectsReport: touchedReports.length > 0,
    multiSessionReport,
    affectsHabitProgress,
    affectsGoalOrReward,
    safeToReplace: !affectsActivePlan && !affectsExternal && !affectsMonument && !multiSessionReport,
  };
}

function recomputeDates(state, affectedDates) {
  if (!affectedDates.size) return;
  for (const date of affectedDates) {
    const completed = state.focusHistory
      .filter(s => (s.status === 'completed' || s.status === 'completed-early') && s.completedLocalDate === date)
      .sort((a, b) => Date.parse(a.completedAt) - Date.parse(b.completedAt));
    const goal = state.dailyGoals.find(g => g.date === date);
    if (goal) {
      if (completed.length === 0 || (goal.enabled && completed.length < goal.targetPomodoros)) {
        goal.reachedAt = null;
        state.decorationRewards = state.decorationRewards.filter(r => r.date !== date);
      } else if (goal.enabled && goal.targetPomodoros > 0) {
        const thresholdAt = completed[goal.targetPomodoros - 1].completedAt;
        if (!goal.reachedAt || Date.parse(goal.reachedAt) < Date.parse(thresholdAt)) {
          goal.reachedAt = thresholdAt;
          const reward = state.decorationRewards.find(r => r.date === date);
          if (reward && Date.parse(reward.awardedAt) < Date.parse(thresholdAt)) {
            reward.awardedAt = thresholdAt;
          }
        }
      }
    } else if (completed.length === 0) {
      state.decorationRewards = state.decorationRewards.filter(r => r.date !== date);
    }
    // Holiday rewards tied to removed sessions are stripped; if another valid
    // completed session still exists for that holiday window, re-award cleanly.
    const validIds = new Set(state.focusHistory.map(s => s.id));
    state.holidayRewards = state.holidayRewards.filter(r => !r.sourceSessionId || validIds.has(r.sourceSessionId));
    if (completed.length > 0) {
      const first = completed[0];
      for (const holiday of holidaysOnDate(date)) {
        const exists = state.holidayRewards.some(r => r.holidayId === holiday.id && r.year === holiday.year);
        if (!exists) {
          state.holidayRewards.push({
            id: `holiday:${holiday.id}:${holiday.year}`,
            holidayId: holiday.id,
            year: holiday.year,
            date,
            awardedAt: first.completedAt,
            sourceSessionId: first.id,
          });
        }
      }
    }
  }
}

function removeOverriddenSessions(state, overlappingSessions) {
  const ids = new Set(overlappingSessions.map(s => s.id));
  const affectedDates = new Set(overlappingSessions.map(s => s.completedLocalDate).filter(Boolean));
  const removedReports = state.progressReports.filter(r => r.focusSessionIds.some(id => ids.has(id)));
  state.progressReports = state.progressReports.filter(r => !r.focusSessionIds.some(id => ids.has(id)));
  state.focusHistory = state.focusHistory.filter(s => !ids.has(s.id));

  for (const project of state.projects) {
    if (project.habit?.completedFocusSessionIds) {
      project.habit.completedFocusSessionIds = project.habit.completedFocusSessionIds.filter(id => !ids.has(id));
    }
  }

  // Revert subtask progress cleanly for removed exclusively-linked reports.
  const touchedSubtasks = new Set(removedReports.map(r => `${r.projectId}::${r.subtaskId}`));
  for (const pair of touchedSubtasks) {
    const [projectId, subtaskId] = pair.split('::');
    const project = state.projects.find(p => p.id === projectId);
    if (!project || project.kind !== 'finite') continue;
    const subtask = project.subtasks.find(s => s.id === subtaskId);
    if (!subtask) continue;
    const remaining = state.progressReports.filter(r => r.projectId === projectId && r.subtaskId === subtaskId);
    subtask.progressBasisPoints = remaining.reduce((max, r) => Math.max(max, r.progressBasisPoints), 0);
    if (!state.progressReports.some(r => r.projectId === projectId)) {
      project.subtaskStructureLocked = false;
    }
  }

  recomputeDates(state, affectedDates);
}

function replayOfflineRecord(state, record, now) {
  const project = state.projects.find(p => p.id === record.projectId);
  const savedActive = state.activeFocusSession;
  const savedActiveProjectId = state.activeProjectId;
  const durationMs = record.endedAt - record.startedAt;
  const canExecuteOnProject = Boolean(
    project && (project.status === 'active' || project.status === 'paused') &&
    (project.kind === 'habit'
      ? (record.subtaskId === null && (!project.habit?.awaitingNextBuilding || record.mode === 'MINIMAL'))
      : (record.mode === 'MINIMAL' || (record.subtaskId != null && project.subtasks.some(s => s.id === record.subtaskId))))
  );

  // If the target project was deleted or already sealed to a monument while offline,
  // still preserve the historical focus fact cleanly without breaking the monument.
  if (!canExecuteOnProject) {
    const zone = state.calendar.timeZone;
    const completedLocalDate = record.status === 'interrupted' ? null : accountDate(record.endedAt, zone);
    const session = {
      id: record.localId,
      projectId: record.projectId,
      subtaskId: record.subtaskId,
      startedAt: iso(record.startedAt),
      plannedDurationMs: record.plannedDurationMs,
      actualDurationMs: durationMs,
      timeZoneAtStart: zone,
      ...(record.mode !== 'ROUNDS' ? { marathon: true } : {}),
      ...(record.mode === 'MINIMAL' ? { deferredSettlement: true } : {}),
      ...(record.status === 'interrupted'
        ? {
            status: 'interrupted',
            interruptedAt: iso(record.endedAt),
            interruptionReason: 'user-cancelled',
            interruptionCategory: record.interruptionCategory ?? null,
            ...(record.interruptionNote ? { interruptionNote: record.interruptionNote.trim() } : {}),
          }
        : {
            status: record.status,
            completedAt: iso(record.endedAt),
            completedLocalDate,
            settledAt: iso(now),
          }),
      ...(record.nextStep ? { nextStep: record.nextStep.trim() } : {}),
    };
    state.focusHistory.push(session);
    if (completedLocalDate) recomputeDates(state, new Set([completedLocalDate]));
    return state;
  }

  // Temporarily clear activeFocusSession only when replaying a non-overlapping
  // historical session through the domain engine, then restore verbatim.
  state.activeFocusSession = null;
  let next = state;
  const run = (cmd, at) => {
    const res = execute(next, cmd, { now: () => new Date(at) });
    fail(res.ok, res.error?.code ?? 'DOMAIN_CONFLICT', 409);
    next = res.state;
  };
  const deferred = record.mode === 'MINIMAL' || (project.kind === 'habit' && project.habit?.awaitingNextBuilding);
  const startPlanned = record.status === 'completed' ? Math.min(record.plannedDurationMs, durationMs) : record.plannedDurationMs;
  run({
    type: 'StartFocus',
    sessionId: record.localId,
    projectId: record.projectId,
    subtaskId: deferred ? null : record.subtaskId,
    plannedDurationMs: Math.max(1, startPlanned),
    ...(record.mode !== 'ROUNDS' || deferred ? { marathon: true } : {}),
    ...(deferred ? { deferredSettlement: true } : {}),
  }, record.startedAt);

  if (record.status === 'completed') {
    run({ type: 'CompleteFocus' }, record.endedAt);
  } else if (record.status === 'completed-early') {
    if (record.endedAt >= Date.parse(next.activeFocusSession.endsAt)) {
      run({ type: 'CompleteFocus' }, record.endedAt);
    } else {
      run({ type: 'CompleteFocusEarly', reportId: randomUUID() }, record.endedAt);
    }
  } else {
    run({
      type: 'CancelFocus',
      interruptionCategory: record.interruptionCategory ?? null,
      ...(record.interruptionNote ? { interruptionNote: record.interruptionNote.trim() } : {}),
    }, record.endedAt);
  }

  // Apply optional offline report draft if the session completed normally and needs reporting.
  if (record.status !== 'interrupted' && record.report != null) {
    if (record.mode === 'ROUNDS' && project.kind === 'finite' && record.status === 'completed' &&
        between(record.report.progressBasisPoints, 0, 10000)) {
      const targetSubtask = next.projects.find(p => p.id === record.projectId)?.subtasks?.find(s => s.id === record.subtaskId);
      if (targetSubtask && record.report.progressBasisPoints >= targetSubtask.progressBasisPoints) {
        const previousActive = next.activeProjectId;
        if (next.activeProjectId !== record.projectId) {
          run({ type: 'SwitchActiveProject', projectId: record.projectId }, record.endedAt);
        }
        run({
          type: 'ReportSubtaskProgress',
          reportId: randomUUID(),
          focusSessionIds: [record.localId],
          subtaskId: record.subtaskId,
          progressBasisPoints: record.report.progressBasisPoints,
        }, record.endedAt);
        if (previousActive && next.activeProjectId !== previousActive &&
            next.projects.some(p => p.id === previousActive && p.status !== 'monument' && p.status !== 'deleted')) {
          run({ type: 'SwitchActiveProject', projectId: previousActive }, record.endedAt);
        }
      }
    } else if (record.mode !== 'ROUNDS') {
      const entries = Array.isArray(record.report.entries) ? record.report.entries : [];
      const habitAllocations = Array.isArray(record.report.habitAllocations) ? record.report.habitAllocations : [];
      const totalAssigned = entries.reduce((n, e) => n + (e.rounds ?? 0), 0) +
        habitAllocations.reduce((n, h) => n + (h.rounds ?? 0), 0);
      if (totalAssigned <= 1) {
        run({
          type: 'ReportMarathonFocus',
          focusSessionIds: [record.localId],
          entries: entries.map(e => ({
            reportId: randomUUID(),
            projectId: e.projectId,
            subtaskId: e.subtaskId,
            progressBasisPoints: e.progressBasisPoints,
            rounds: e.rounds,
          })),
          habitAllocations,
        }, record.endedAt);
      }
    }
  }

  if (record.nextStep) {
    const saved = next.focusHistory.find(row => row.id === record.localId);
    if (saved) saved.nextStep = record.nextStep.trim();
  }
  next.activeFocusSession = savedActive;
  if (savedActiveProjectId && next.projects.some(p => p.id === savedActiveProjectId && p.status === 'active')) {
    next.activeProjectId = savedActiveProjectId;
  }
  return next;
}

export function reconcileOfflineRecords(cloud, user, context, input, now) {
  const resolutions = new Map((input.resolutions ?? []).map(r => [r.localId, r.choice]));
  const mergedIds = [];
  const resolvedIds = [];
  const conflicts = [];
  const unsafeConflicts = [];
  let rollbackCaptured = false;
  let mutated = false;
  let state = context.machine.state;

  const sorted = [...input.records].sort((a, b) => a.startedAt - b.startedAt || (a.localId < b.localId ? -1 : 1));
  for (const record of sorted) {
    // 1. Deduplicate identical session ID or identical (projectId, startedAt, duration).
    const duration = record.endedAt - record.startedAt;
    const duplicate = state.focusHistory.find(s =>
      s.id === record.localId ||
      (s.projectId === record.projectId && Date.parse(s.startedAt) === record.startedAt && s.actualDurationMs === duration)
    );
    if (duplicate) {
      mergedIds.push(record.localId);
      continue;
    }

    // 2. Find any strictly overlapping committed sessions (touching endpoints do not conflict).
    const overlapping = state.focusHistory.filter(s => {
      const [from, to] = sessionRange(s);
      return overlaps(record.startedAt, record.endedAt, from, to);
    });
    const active = state.activeFocusSession;
    const activeOverlaps = Boolean(active && overlaps(
      record.startedAt, record.endedAt, Date.parse(active.startedAt), Date.parse(active.endsAt)
    ));

    if (!overlapping.length && !activeOverlaps) {
      state = replayOfflineRecord(state, record, now);
      mergedIds.push(record.localId);
      mutated = true;
      continue;
    }

    const impact = analyzeImpact(state, overlapping, record);
    const localSummary = {
      localId: record.localId,
      deviceName: record.deviceName,
      projectId: record.projectId,
      subtaskId: record.subtaskId,
      ...taskSummary(state, record.projectId, record.subtaskId),
      startedAt: record.startedAt,
      endedAt: record.endedAt,
      actualDurationMs: duration,
      status: record.status,
    };
    const remoteSummaries = overlapping.map(s => {
      const [from, to] = sessionRange(s);
      return {
        sessionId: s.id,
        projectId: s.projectId,
        subtaskId: s.subtaskId,
        ...taskSummary(state, s.projectId, s.subtaskId),
        startedAt: from,
        endedAt: to,
        actualDurationMs: s.actualDurationMs,
        status: s.status,
      };
    });

    const choice = resolutions.get(record.localId);
    if (!choice) {
      conflicts.push({ localId: record.localId, local: localSummary, remote: remoteSummaries, impact });
      continue;
    }

    if (choice === 'keep_remote') {
      resolvedIds.push(record.localId);
      continue;
    }

    // choice === 'keep_local'
    if (!impact.safeToReplace) {
      unsafeConflicts.push({
        localId: record.localId,
        reason: impact.affectsActivePlan ? 'PLAN_IN_PROGRESS'
          : impact.affectsExternal ? 'EXTERNAL_FOCUS_OVERLAP'
          : impact.affectsMonument ? 'MONUMENT_IMMUTABLE'
          : 'MULTI_SESSION_REPORT',
        local: localSummary,
        remote: remoteSummaries,
        impact,
      });
      continue;
    }

    if (!rollbackCaptured) {
      // Capture an atomic recovery root inside the active transaction before overriding history.
      const today = accountDate(now, cloud.account(user).timeZone);
      cloud.backups.captureInTransaction(user, today, { force: true });
      rollbackCaptured = true;
    }
    removeOverriddenSessions(state, overlapping);
    state = replayOfflineRecord(state, record, now);
    resolvedIds.push(record.localId);
    mutated = true;
  }

  context.machine.state = state;
  return {
    mutated,
    mergedIds,
    resolvedIds,
    conflicts,
    unsafeConflicts,
    rollbackCaptured,
  };
}
