import { holidaysOnDate } from './holidays.js';
import { birthdayOnDate, DEFAULT_BIRTHDAY, isBirthdayDateValid } from './birthday.js';
import { copyDomainState } from './state-copy.js';
import {
  assertISODate,
  assertValidTimeZone,
  countPlannedFocusDaysAfter,
  localDateOf,
} from "./calendar.js";
import { parseDecorationBlueprint, parseImportedBlueprint } from "./validation.js";
import { countsAsFocusRound, DISCOVERY_FLAGS, FOCUS_INTEGRITY_GRACE_MS, MAX_BUILDING_BLUEPRINTS } from "./model.js";
import type {
  Clock,
  CommandResult,
  DailyGoal,
  DomainCommand,
  DomainErrorCode,
  DomainEvent,
  DomainState,
  FocusSession,
  FocusSessionBase,
  ImportedBlueprintV1,
  Project,
  ProjectCondition,
} from "./model.js";

export function createInitialState(timeZone = "UTC", restWeekdays: number[] = [0, 6]): DomainState {
  assertCalendar(timeZone, restWeekdays);
  return {
    schemaVersion: 16,
    birthday: { ...DEFAULT_BIRTHDAY },
    birthdayRewards: [],
    quickNotes: [],
    countdown: null,
    countdownTrophies: [],
    discoveryFlags: [],
    projects: [],
    habitBuildings: [],
    activeProjectId: null,
    retiredSubtaskIds: [],
    activeFocusSession: null,
    focusHistory: [],
    progressReports: [],
    dailyGoals: [],
    calendar: { timeZone, restWeekdays: [...restWeekdays].sort() },
    decayPolicy: {
      enabled: false,
      gracePlannedDays: 2,
      repairMultiplierBasisPoints: 20_000,
      damagePerMissedPlannedDayBasisPoints: null,
    },
    projectConditions: [],
    focusIntegrityPolicy: { enabled: false, maxEffectiveExcursions: 3, excursionThresholdSeconds: FOCUS_INTEGRITY_GRACE_MS / 1000 },
    decorationBlueprintResources: [],
    decorationRewards: [],
    holidayRewards: [],
    buildingBlueprintResources: [],
    worldSettings: { worldSeed: "world-default", terrainGenerationVersion: 4, environmentStyle: "ocean-island" },
  };
}

export function execute(state: DomainState, command: DomainCommand, clock: Clock): CommandResult {
  try {
    // Checking an already-observed birthday must not copy/save the world or
    // advance a revision. The application still serializes the real grant.
    if (command.type === 'ObserveBirthday') {
      const date = localDateOf(validNow(clock), state.calendar.timeZone);
      if (!birthdayOnDate(state.birthday, date) || state.birthdayRewards.some(reward => reward.year === Number(date.slice(0, 4)))) return ok(state, []);
    }
    if (command.type === 'RecordDiscovery') {
      if (DISCOVERY_FLAGS.includes(command.flag) && state.discoveryFlags.includes(command.flag)) return ok(state, []);
    }
    // These exact lifecycle states perform no mutation. Validate the clock
    // even on this path, and complete an elapsed session before deduplicating.
    if (command.type === 'RecordFocusBackgrounded' || command.type === 'RecordFocusForegrounded' || command.type === 'GrantFocusLifecycleExemption') {
      const now = validNow(clock);
      const active = state.activeFocusSession;
      const noop = command.type === 'GrantFocusLifecycleExemption'
        ? !active || active.integrity.exemptionPending
        : !active || (now.getTime() < Date.parse(active.endsAt) && (command.type === 'RecordFocusBackgrounded'
          ? active.integrity.backgroundedAt !== null
          : active.integrity.backgroundedAt === null || active.integrity.backgroundReason === null));
      if (noop) return ok(state, []);
      const result = handle(copyDomainState(state), command, { now: () => now });
      return result.ok ? result : { ...result, state };
    }
    const result = handle(copyDomainState(state), command, clock);
    return result.ok ? result : { ...result, state };
  } catch (error) {
    if (isDomainException(error)) return fail(state, error.domainCode, error.message);
    return fail(state, "INVALID_INPUT", error instanceof Error ? error.message : "Invalid input");
  }
}

export function projectProgressBasisPoints(project: Project): number {
  if (project.kind === "habit") {
    const habit = requireHabit(project);
    if (habit.awaitingNextBuilding) return 10_000;
    return Math.floor((habit.completedFocusSessionIds.length * 10_000) / habit.targetRounds);
  }
  if (project.subtasks.length === 0) return 0;
  return Math.floor(project.subtasks.reduce((sum, item) => sum + item.progressBasisPoints, 0) / project.subtasks.length);
}

export const DEFAULT_DAILY_GOAL_TARGET = 8;

export function dailyGoalForDate(state: DomainState, date: string): DailyGoal {
  assertISODate(date);
  const stored = state.dailyGoals.find((goal) => goal.date === date);
  return stored
    ? { ...stored }
    : { date, targetPomodoros: DEFAULT_DAILY_GOAL_TARGET, reachedAt: null, enabled: true };
}

export function completedPomodorosOn(state: DomainState, date: string): number {
  assertISODate(date);
  return state.focusHistory.filter((session) => countsAsFocusRound(session) && session.completedLocalDate === date).length;
}

export interface ExternalFocusSettlement {
  receipt: string;
  source: string;
  title: string | null;
  roundMs: number;
  targetRounds: number;
  defaultBlueprint: () => string;
  intervals: readonly { from: number; to: number }[];
}

/** The account service supplies verified, non-overlapping focus intervals.
 * A fragment records actual time once. Only the fragment reaching a full
 * round links into the regular habit-building cycle. */
export function settleExternalFocus(previous: DomainState, settlement: ExternalFocusSettlement) {
  const state = copyDomainState(previous);
  const { receipt, source, roundMs, targetRounds, intervals } = settlement;
  if (intervals.length === 0) return { state: previous, rounds: 0, focusMs: 0, projectId: null };
  requireHabitTargetRounds(targetRounds);
  if (!Number.isSafeInteger(roundMs) || roundMs < 60000 || roundMs > 10800000) throw new Error("Invalid external focus round");
  const from = intervals[0]!.from;
  const usable = (project: Project) => project.kind === "habit" && (project.status === "active" || project.status === "paused");
  const title = settlement.title?.trim().normalize("NFC");
  const matching = state.projects.filter(project => usable(project) && Date.parse(project.createdAt) <= from &&
    title && project.title.trim().normalize("NFC") === title);
  const defaultId = "external-focus-habit";
  let project = matching.length === 1 ? matching[0] : state.projects.find(item => usable(item) && item.id.startsWith(defaultId + ":"));
  if (!project) {
    const id = defaultId + ":" + receipt;
    const createdAt = new Date(from).toISOString();
    project = {
      id, title: "外部专注", kind: "habit", settlementIndex: nextSettlementIndex(state), blueprintId: settlement.defaultBlueprint(),
      importedBlueprint: null, createdAt, status: state.activeProjectId === null ? "active" : "paused",
      subtaskStructureLocked: true, subtasks: [], habit: { cycleNumber: 1, targetRounds, completedFocusSessionIds: [], awaitingNextBuilding: false },
    };
    if (state.projects.length === 0 && state.worldSettings.worldSeed === "world-default") state.worldSettings.worldSeed = `world-${id}`;
    if (state.activeProjectId === null) state.activeProjectId = id;
    state.projects.push(project);
    state.projectConditions.push({ projectId: id, conditionBasisPoints: 10000,
      inactivityAnchorAt: state.decayPolicy.enabled ? createdAt : null, assessedMissedPlannedDays: 0 });
  }
  const habit = requireHabit(project);
  const created = Date.parse(project.createdAt);
  // A preference change starts a new tally at its new duration. Previously
  // earned rounds and the original elapsed time stay in history.
  let pending = state.focusHistory.reduce((total, row) => total + (row.projectId === project.id && row.external?.roundMs === roundMs
    ? row.actualDurationMs - (row.external.credited ? roundMs : 0) : 0), 0);
  if (!Number.isSafeInteger(pending) || pending < 0 || pending >= roundMs) throw new Error("Invalid external focus remainder");
  let rounds = 0, focusMs = 0, part = 0;
  const events: DomainEvent[] = [];
  const completedDays = new Set<string>();
  const timeZone = state.calendar.timeZone;
  const prefix = "external-focus:" + receipt + ":";
  if (state.focusHistory.some(item => item.id.startsWith(prefix))) throw new Error("Repeated external focus settlement");
  for (const interval of intervals) {
    // A delayed record can precede the automatic habit's first observation.
    if (interval.from < created) project.createdAt = new Date(Math.min(Date.parse(project.createdAt), interval.from)).toISOString();
    let cursor = interval.from;
    while (cursor < interval.to) {
      const length = Math.min(interval.to - cursor, roundMs - pending);
      pending += length;
      focusMs += length;
      const endedAt = new Date(cursor + length).toISOString();
      const day = localDateOf(endedAt, timeZone);
      const row: FocusSession = {
        id: prefix + part++, projectId: project.id, subtaskId: null, startedAt: new Date(cursor).toISOString(), endsAt: endedAt,
        plannedDurationMs: length, timeZoneAtStart: timeZone, status: "completed", completedAt: endedAt,
        completedLocalDate: day, actualDurationMs: length, external: { source, roundMs, credited: pending === roundMs },
      };
      state.focusHistory.push(row);
      if (pending === roundMs) {
        if (habit.awaitingNextBuilding) {
          if (project.id.startsWith(defaultId + ":")) project.blueprintId = settlement.defaultBlueprint();
          const bankedIds = [...habit.completedFocusSessionIds];
          habit.completedFocusSessionIds = [];
          habit.targetRounds = targetRounds;
          habit.awaitingNextBuilding = false;
          // Delayed records may predate the previous building's completion.
          const previousBuilding = state.habitBuildings.find(building =>
            building.habitProjectId === project.id && building.cycleNumber === habit.cycleNumber - 1);
          const selectedAt = previousBuilding && previousBuilding.completedAt > endedAt ? previousBuilding.completedAt : endedAt;
          resetSelectedBuildingCondition(state, project.id, selectedAt);
          if (bankedIds.length > 0) {
            const byId = new Map(state.focusHistory.map((item) => [item.id, item]));
            for (const bankedId of bankedIds) {
              const banked = byId.get(bankedId);
              if (banked) advanceHabitBuilding(state, project, banked, events);
            }
          }
        }
        advanceHabitBuilding(state, project, row, events);
        if (!completedDays.has(day)) grantHolidayRewards(state, row, events);
        completedDays.add(day);
        rounds++;
        pending = 0;
      }
      cursor += length;
    }
  }
  state.focusHistory.sort((a, b) => a.startedAt.localeCompare(b.startedAt));
  for (const date of completedDays) {
    const completed = state.focusHistory.filter(countsAsFocusRound).filter(row => row.completedLocalDate === date);
    const threshold = completed[dailyGoalForDate(state, date).targetPomodoros - 1];
    if (threshold) reachGoalForDate(state, date, threshold.completedAt, events, threshold.projectId);
  }
  return { state, rounds, focusMs, projectId: project.id };
}

function handle(state: DomainState, command: DomainCommand, clock: Clock): CommandResult {
  const now = validNow(clock).toISOString();
  switch (command.type) {
    case 'ConfigureBirthday': {
      if (typeof command.enabled !== 'boolean' || !isBirthdayDateValid(command.month, command.day)) return fail(state, 'INVALID_INPUT', 'Invalid birthday month/day');
      state.birthday = { enabled: command.enabled, month: command.month, day: command.day };
      return ok(state, [{ type: 'BirthdayConfigured' }]);
    }
    case 'ObserveBirthday': {
      const date = localDateOf(new Date(now), state.calendar.timeZone), year = Number(date.slice(0, 4));
      if (!birthdayOnDate(state.birthday, date) || state.birthdayRewards.some(reward => reward.year === year)) return ok(state, []);
      const owner = state.projects.find(project => project.id === state.activeProjectId && project.status !== 'deleted')
        ?? state.projects.find(project => project.status !== 'deleted');
      state.birthdayRewards.push({ year, date, awardedAt: now, settlementIndex: owner?.settlementIndex ?? null });
      return ok(state, [{ type: 'BirthdayRewardGranted', year, date }]);
    }
    case 'ConfigureCountdown': {
      if (command.countdown === null) {
        if (state.countdown === null) return ok(state, []);
        state.countdown = null;
        return ok(state, [{ type: 'CountdownConfigured' }]);
      }
      const next = command.countdown;
      requireNonBlank(next.id, 'countdown.id');
      if (next.id.length > 128 || typeof next.title !== 'string' || next.title.trim().length > 48) {
        return fail(state, 'INVALID_INPUT', 'Invalid countdown');
      }
      assertISODate(next.targetDate);
      assertISODate(next.createdDate);
      state.countdown = {
        id: next.id,
        title: next.title.trim(),
        targetDate: next.targetDate,
        createdDate: next.createdDate,
      };
      return ok(state, [{ type: 'CountdownConfigured' }]);
    }
    case 'SettleCountdown': {
      const trophy = command.trophy;
      requireNonBlank(trophy.id, 'trophy.id');
      if (trophy.id.length > 128 || typeof trophy.title !== 'string' || trophy.title.trim().length > 48) {
        return fail(state, 'INVALID_INPUT', 'Invalid countdown trophy');
      }
      if (state.countdownTrophies.length >= 200) return fail(state, 'INVALID_INPUT', 'At most 200 trophies');
      if (state.countdownTrophies.some(item => item.id === trophy.id)) return fail(state, 'DUPLICATE_ID', 'Duplicate trophy');
      assertISODate(trophy.startDate);
      assertISODate(trophy.endDate);
      if (trophy.startDate > trophy.endDate) return fail(state, 'INVALID_INPUT', 'Invalid trophy range');
      if (!['stone', 'bronze', 'silver', 'gold'].includes(trophy.tier)) return fail(state, 'INVALID_INPUT', 'Invalid trophy tier');
      const settledAt = trophy.settledAt;
      if (typeof settledAt !== 'string' || !Number.isFinite(Date.parse(settledAt)) || new Date(settledAt).toISOString() !== settledAt) {
        return fail(state, 'INVALID_INPUT', 'Invalid trophy settledAt');
      }
      if (!Number.isSafeInteger(trophy.durationMs) || trophy.durationMs < 0
        || !Number.isSafeInteger(trophy.completedRounds) || trophy.completedRounds < 0
        || !Number.isSafeInteger(trophy.activeDays) || trophy.activeDays < 0
        || !Number.isSafeInteger(trophy.goalDays) || trophy.goalDays < 0
        || !Number.isSafeInteger(trophy.buildingsCount) || trophy.buildingsCount < 0
        || !Number.isSafeInteger(trophy.habitBuildingsCount) || trophy.habitBuildingsCount < 0
        || !Number.isSafeInteger(trophy.longestDayMs) || trophy.longestDayMs < 0) {
        return fail(state, 'INVALID_INPUT', 'Invalid trophy metrics');
      }
      if (trophy.longestDayDate !== null) assertISODate(trophy.longestDayDate);
      if (!Array.isArray(trophy.highlights) || trophy.highlights.length > 4
        || trophy.highlights.some(name => typeof name !== 'string' || name.trim().length === 0 || name.trim().length > 80)) {
        return fail(state, 'INVALID_INPUT', 'Invalid trophy highlights');
      }
      state.countdownTrophies.push({
        id: trophy.id,
        title: trophy.title.trim(),
        startDate: trophy.startDate,
        endDate: trophy.endDate,
        settledAt,
        tier: trophy.tier,
        durationMs: trophy.durationMs,
        completedRounds: trophy.completedRounds,
        activeDays: trophy.activeDays,
        goalDays: trophy.goalDays,
        buildingsCount: trophy.buildingsCount,
        habitBuildingsCount: trophy.habitBuildingsCount,
        longestDayDate: trophy.longestDayDate,
        longestDayMs: trophy.longestDayMs,
        highlights: trophy.highlights.map(name => name.trim()),
      });
      if (state.countdown?.id === trophy.id) state.countdown = null;
      return ok(state, [{ type: 'CountdownSettled', trophyId: trophy.id }]);
    }
    case 'RecordDiscovery': {
      if (!DISCOVERY_FLAGS.includes(command.flag)) return fail(state, 'INVALID_INPUT', 'Unknown discovery flag');
      if (state.discoveryFlags.includes(command.flag)) return ok(state, []);
      if (state.discoveryFlags.length >= 64) return fail(state, 'INVALID_INPUT', 'Too many discovery flags');
      state.discoveryFlags.push(command.flag);
      return ok(state, [{ type: 'DiscoveryRecorded', flag: command.flag }]);
    }
    case 'AddQuickNote': {
      requireNonBlank(command.noteId, 'noteId');
      requireNonBlank(command.text, 'text');
      if (command.noteId.length > 128 || command.text.trim().length > 200 || state.quickNotes.length >= 100) return fail(state, 'INVALID_INPUT', 'At most 100 notes, 200 characters each');
      if (state.quickNotes.some(note => note.id === command.noteId)) return fail(state, 'DUPLICATE_ID', 'Duplicate note');
      state.quickNotes.push({ id: command.noteId, text: command.text.trim(), completed: false, createdAt: now });
      return ok(state, [{type:'QuickNotesChanged'}]);
    }
    case 'SetQuickNoteCompleted': {
      const note = state.quickNotes.find(item => item.id === command.noteId);
      if (!note || typeof command.completed !== 'boolean') return fail(state, 'INVALID_INPUT', 'Note not found');
      note.completed = command.completed;
      return ok(state, [{type:'QuickNotesChanged'}]);
    }
    case 'RenameQuickNote': {
      const note = state.quickNotes.find(item => item.id === command.noteId);
      if (!note || typeof command.text !== 'string' || !command.text.trim() || command.text.trim().length > 200) return fail(state, 'INVALID_INPUT', 'Invalid note text');
      note.text = command.text.trim();
      return ok(state, [{type:'QuickNotesChanged'}]);
    }
    case 'DeleteQuickNote': {
      if (!state.quickNotes.some(note => note.id === command.noteId)) return fail(state, 'INVALID_INPUT', 'Note not found');
      state.quickNotes = state.quickNotes.filter(note => note.id !== command.noteId);
      return ok(state, [{type:'QuickNotesChanged'}]);
    }
    case "CreateProject": {
      if (state.activeFocusSession !== null) return fail(state, "ACTIVE_FOCUS_PREVENTS_PROJECT_SWITCH", "Cancel or complete active focus before creating another project");
      if (activeProjectHasUnreportedFocus(state)) return fail(state, "UNREPORTED_FOCUS_PREVENTS_PROJECT_SWITCH", "Report completed focus progress before creating another project");
      requireNonBlank(command.projectId, "projectId");
      requireNonBlank(command.title, "title");
      requireNonBlank(command.blueprintId, "blueprintId");
      const importedBlueprint = command.importedBlueprint == null ? null : parseImportedBlueprint(command.importedBlueprint, "$.command.importedBlueprint");
      if (importedBlueprint !== null && importedBlueprint.id !== command.blueprintId) throw new Error("Imported blueprint ID must match blueprintId");
      if (state.projects.some((item) => item.id === command.projectId)) return fail(state, "DUPLICATE_ID", "Project ID already exists");
      if (command.subtasks.length === 0) throw new Error("At least one subtask is required");
      const ids = command.subtasks.map((item) => item.id);
      if (new Set(ids).size !== ids.length) return fail(state, "DUPLICATE_ID", "Subtask IDs must be unique");
      const unavailableIds = allKnownSubtaskIds(state);
      for (const item of command.subtasks) {
        requireNonBlank(item.id, "subtaskId");
        requireNonBlank(item.title, "subtask title");
        if (unavailableIds.has(item.id)) return fail(state, "DUPLICATE_ID", "Subtask ID was already used");
      }
      const project: Project = {
        id: command.projectId,
        title: command.title.trim(),
        kind: "finite",
        settlementIndex: nextSettlementIndex(state),
        blueprintId: command.blueprintId,
        importedBlueprint,
        createdAt: now,
        status: "active",
        subtaskStructureLocked: false,
        subtasks: command.subtasks.map((item, order) => ({ id: item.id, title: item.title.trim(), order, progressBasisPoints: 0 })),
        habit: null,
      };
      if (state.projects.length === 0 && state.worldSettings.worldSeed === "world-default") {
        state.worldSettings.worldSeed = `world-${project.id}`;
      }
      state.projects.push(project);
      const events: DomainEvent[] = [];
      if (state.activeProjectId !== null) {
        const previous = activeProject(state);
        previous.status = "paused";
        events.push({ type: "ProjectPaused", projectId: previous.id });
      }
      state.activeProjectId = project.id;
      state.projectConditions.push({
        projectId: project.id,
        conditionBasisPoints: 10_000,
        inactivityAnchorAt: state.decayPolicy.enabled ? now : null,
        assessedMissedPlannedDays: 0,
      });
      events.push({ type: "ProjectCreated", projectId: project.id });
      return ok(state, events);
    }
    case "CreateHabitProject": {
      if (state.activeFocusSession !== null) return fail(state, "ACTIVE_FOCUS_PREVENTS_PROJECT_SWITCH", "Cancel or complete active focus before creating another project");
      if (activeProjectHasUnreportedFocus(state)) return fail(state, "UNREPORTED_FOCUS_PREVENTS_PROJECT_SWITCH", "Report completed focus progress before creating another project");
      requireNonBlank(command.projectId, "projectId");
      requireNonBlank(command.title, "title");
      requireNonBlank(command.blueprintId, "blueprintId");
      requireHabitTargetRounds(command.targetRounds);
      const importedBlueprint = command.importedBlueprint == null ? null : parseImportedBlueprint(command.importedBlueprint, "$.command.importedBlueprint");
      if (importedBlueprint !== null && importedBlueprint.id !== command.blueprintId) throw new Error("Imported blueprint ID must match blueprintId");
      if (state.projects.some((item) => item.id === command.projectId)) return fail(state, "DUPLICATE_ID", "Project ID already exists");
      const project: Project = {
        id: command.projectId,
        title: command.title.trim(),
        kind: "habit",
        settlementIndex: nextSettlementIndex(state),
        blueprintId: command.blueprintId,
        importedBlueprint,
        createdAt: now,
        status: "active",
        subtaskStructureLocked: true,
        subtasks: [],
        habit: { cycleNumber: 1, targetRounds: command.targetRounds, completedFocusSessionIds: [], awaitingNextBuilding: false },
      };
      if (state.projects.length === 0 && state.worldSettings.worldSeed === "world-default") {
        state.worldSettings.worldSeed = `world-${project.id}`;
      }
      state.projects.push(project);
      const events: DomainEvent[] = [];
      if (state.activeProjectId !== null) {
        const previous = activeProject(state);
        previous.status = "paused";
        events.push({ type: "ProjectPaused", projectId: previous.id });
      }
      state.activeProjectId = project.id;
      state.projectConditions.push({
        projectId: project.id,
        conditionBasisPoints: 10_000,
        inactivityAnchorAt: state.decayPolicy.enabled ? now : null,
        assessedMissedPlannedDays: 0,
      });
      events.push({ type: "ProjectCreated", projectId: project.id });
      events.push({ type: "HabitBuildingSelected", projectId: project.id, cycleNumber: 1, targetRounds: command.targetRounds });
      return ok(state, events);
    }
    case "SelectNextHabitBuilding": {
      const project = command.projectId != null
        ? (() => {
            requireNonBlank(command.projectId, "projectId");
            return state.projects.find((candidate) => candidate.id === command.projectId && candidate.status !== "deleted");
          })()
        : activeProject(state);
      if (!project) return fail(state, "PROJECT_NOT_FOUND", "Project does not exist");
      const habit = requireHabit(project);
      if (!habit.awaitingNextBuilding) throw new Error("The current habit building must be completed before selecting another");
      if (state.activeFocusSession !== null) return fail(state, "FOCUS_ALREADY_ACTIVE", "A focus session is already active");
      requireNonBlank(command.blueprintId, "blueprintId");
      requireHabitTargetRounds(command.targetRounds);
      const importedBlueprint = command.importedBlueprint == null ? null : parseImportedBlueprint(command.importedBlueprint, "$.command.importedBlueprint");
      if (importedBlueprint !== null && importedBlueprint.id !== command.blueprintId) throw new Error("Imported blueprint ID must match blueprintId");
      const bankedIds = [...habit.completedFocusSessionIds];
      project.blueprintId = command.blueprintId;
      project.importedBlueprint = importedBlueprint;
      habit.targetRounds = command.targetRounds;
      habit.completedFocusSessionIds = [];
      habit.awaitingNextBuilding = false;
      resetSelectedBuildingCondition(state, project.id, now);
      const events: DomainEvent[] = [{ type: "HabitBuildingSelected", projectId: project.id, cycleNumber: habit.cycleNumber, targetRounds: habit.targetRounds }];
      if (bankedIds.length > 0) {
        const byId = new Map(state.focusHistory.map((item) => [item.id, item]));
        for (const bankedId of bankedIds) {
          const banked = byId.get(bankedId);
          if (!banked) throw new Error("Unknown banked habit focus session");
          advanceHabitBuilding(state, project, banked, events);
        }
      }
      return ok(state, events);
    }
    case "SwitchActiveProject": {
      requireNonBlank(command.projectId, "projectId");
      if (state.activeFocusSession !== null) return fail(state, "ACTIVE_FOCUS_PREVENTS_PROJECT_SWITCH", "Cancel or complete active focus before switching projects");
      if (activeProjectHasUnreportedFocus(state)) return fail(state, "UNREPORTED_FOCUS_PREVENTS_PROJECT_SWITCH", "Report completed focus progress before switching projects");
      const target = state.projects.find((project) => project.id === command.projectId);
      if (!target || target.status === "deleted") return fail(state, "PROJECT_NOT_FOUND", "Project does not exist");
      if (target.status === "monument") return fail(state, "PROJECT_IS_MONUMENT", "Monuments cannot become the active project");
      if (target.status === "active") return ok(state, []);
      const events: DomainEvent[] = [];
      if (state.activeProjectId !== null) {
        const previous = activeProject(state);
        previous.status = "paused";
        events.push({ type: "ProjectPaused", projectId: previous.id });
      }
      target.status = "active";
      state.activeProjectId = target.id;
      events.push({ type: "ProjectActivated", projectId: target.id });
      return ok(state, events);
    }
    case "RenameProject": {
      const project = activeProject(state);
      requireNonBlank(command.title, "title");
      project.title = command.title.trim();
      return ok(state, [{ type: "ProjectRenamed", projectId: project.id }]);
    }
    case "DeleteActiveProject": {
      const project = activeProject(state);
      if (command.projectId !== project.id) {
        return fail(state, "PROJECT_DELETE_TARGET_MISMATCH", "The active project no longer matches the confirmed deletion target");
      }
      if (state.activeFocusSession !== null) {
        return fail(state, "ACTIVE_FOCUS_PREVENTS_PROJECT_DELETION", "Cancel or complete active focus before deleting the project");
      }
      project.status = "deleted";
      state.activeProjectId = null;
      const runtime = projectCondition(state, project.id);
      runtime.inactivityAnchorAt = null;
      runtime.assessedMissedPlannedDays = 0;
      return ok(state, [{ type: "ProjectDeleted", projectId: project.id }]);
    }
    case "DeleteMonument": {
      if (state.activeFocusSession !== null) {
        return fail(state, "ACTIVE_FOCUS_PREVENTS_PROJECT_DELETION", "Cancel or complete active focus before deleting a monument");
      }
      if (activeProjectHasUnreportedFocus(state)) {
        return fail(state, "UNREPORTED_FOCUS_PREVENTS_PROJECT_SWITCH", "Report completed focus before deleting a monument");
      }
      requireNonBlank(command.buildingId, "buildingId");
      const finiteTarget = state.projects.find((item) => item.id === command.buildingId && item.kind === "finite" && item.status === "monument");
      const habitTarget = finiteTarget ? undefined : state.habitBuildings.find((item) => item.id === command.buildingId && !item.deleted);
      if (!finiteTarget && !habitTarget) {
        return fail(state, "PROJECT_NOT_FOUND", "Monument building does not exist");
      }
      const plotIndex = finiteTarget ? finiteTarget.settlementIndex : habitTarget!.settlementIndex;
      if (state.worldSettings.villagePlan?.sites) {
        state.worldSettings.villagePlan.sites = state.worldSettings.villagePlan.sites.filter((entry) => entry.index !== plotIndex);
      }
      if (!command.purgeHistory) {
        if (finiteTarget) {
          finiteTarget.status = "deleted";
          const runtime = projectCondition(state, finiteTarget.id);
          runtime.inactivityAnchorAt = null;
          runtime.assessedMissedPlannedDays = 0;
        } else {
          habitTarget!.deleted = true;
        }
      } else {
        const historyById = new Map(state.focusHistory.map((item) => [item.id, item]));
        const removedSessionIds = new Set<string>();
        let splicedHabit: typeof habitTarget = undefined;
        if (finiteTarget) {
          const targetReportSessions = new Set(
            state.progressReports.filter((r) => r.projectId === finiteTarget.id).flatMap((r) => r.focusSessionIds),
          );
          const protectedSessions = new Set<string>([
            ...state.progressReports.filter((r) => r.projectId !== finiteTarget.id).flatMap((r) => r.focusSessionIds),
            ...state.habitBuildings.flatMap((b) => b.focusSessionIds),
            ...state.projects.filter((p) => p.kind === "habit").flatMap((p) => p.habit!.completedFocusSessionIds),
          ]);
          for (const session of state.focusHistory) {
            if ((session.projectId === finiteTarget.id || targetReportSessions.has(session.id)) && !protectedSessions.has(session.id)) {
              removedSessionIds.add(session.id);
            }
          }
          state.progressReports = state.progressReports.filter((r) => r.projectId !== finiteTarget.id);
          for (const sub of finiteTarget.subtasks) sub.progressBasisPoints = 0;
          finiteTarget.subtaskStructureLocked = false;
          finiteTarget.status = "deleted";
          const runtime = projectCondition(state, finiteTarget.id);
          runtime.inactivityAnchorAt = null;
          runtime.assessedMissedPlannedDays = 0;
        } else if (habitTarget) {
          const reportSessions = new Set(state.progressReports.flatMap((r) => r.focusSessionIds));
          const sharedSurviving = habitTarget.focusSessionIds.filter((id) => reportSessions.has(id));
          const canSplice = sharedSurviving.every((id) => historyById.get(id)?.deferredSettlement === true);
          if (canSplice) {
            for (const id of habitTarget.focusSessionIds) {
              if (!reportSessions.has(id)) removedSessionIds.add(id);
            }
            state.habitBuildings = state.habitBuildings.filter((b) => b !== habitTarget);
            splicedHabit = habitTarget;
          } else {
            habitTarget.deleted = true;
          }
        }
        if (removedSessionIds.size > 0) {
          const affectedDates = new Set<string>();
          for (const session of state.focusHistory) {
            if (removedSessionIds.has(session.id) && countsAsFocusRound(session)) {
              affectedDates.add(session.completedLocalDate);
            }
          }
          state.focusHistory = state.focusHistory.filter((session) => !removedSessionIds.has(session.id));
          if (affectedDates.size > 0) {
            const invalidatedDates = new Set<string>();
            const adjustedReached = new Map<string, string>();
            for (const date of affectedDates) {
              const goal = state.dailyGoals.find((g) => g.date === date);
              if (!goal || goal.reachedAt === null) continue;
              const remainingForDate = state.focusHistory
                .filter((s): s is Exclude<typeof s, { status: "interrupted" }> => countsAsFocusRound(s) && s.completedLocalDate === date)
                .sort((a, b) => a.completedAt.localeCompare(b.completedAt));
              if (remainingForDate.length === 0 || (goal.enabled && remainingForDate.length < goal.targetPomodoros)) {
                goal.reachedAt = null;
                invalidatedDates.add(date);
              } else if (goal.reachedAt < remainingForDate[0]!.completedAt) {
                goal.reachedAt = remainingForDate[0]!.completedAt;
                adjustedReached.set(date, goal.reachedAt);
              }
            }
            if (invalidatedDates.size > 0 || adjustedReached.size > 0) {
              state.decorationRewards = state.decorationRewards.filter((r) => !invalidatedDates.has(r.date));
              for (const reward of state.decorationRewards) {
                const minAt = adjustedReached.get(reward.date);
                if (minAt && reward.awardedAt < minAt) reward.awardedAt = minAt;
              }
            }
          }
        }
        if (removedSessionIds.size > 0 || splicedHabit) {
          state.holidayRewards = state.holidayRewards.filter((r) =>
            !removedSessionIds.has(r.sourceSessionId) &&
            !(splicedHabit && r.projectId === splicedHabit.habitProjectId && r.settlementIndex === splicedHabit.settlementIndex),
          );
        }
      }
      return ok(state, [{ type: "MonumentDeleted", buildingId: command.buildingId, purgeHistory: command.purgeHistory }]);
    }
    case "AddSubtask": {
      const project = activeProject(state);
      if (project.kind !== "finite") return fail(state, "SUBTASK_STRUCTURE_LOCKED", "Habit projects do not have subtasks");
      if (project.subtaskStructureLocked) return fail(state, "SUBTASK_STRUCTURE_LOCKED", "Subtask structure is locked");
      requireNonBlank(command.subtaskId, "subtaskId");
      requireNonBlank(command.title, "title");
      if (allKnownSubtaskIds(state).has(command.subtaskId)) return fail(state, "DUPLICATE_ID", "Subtask ID was already used");
      project.subtasks.push({ id: command.subtaskId, title: command.title.trim(), order: project.subtasks.length, progressBasisPoints: 0 });
      return ok(state, [{ type: "SubtaskAdded", subtaskId: command.subtaskId }]);
    }
    case "RemoveSubtask": {
      const project = activeProject(state);
      if (project.kind !== "finite") return fail(state, "SUBTASK_STRUCTURE_LOCKED", "Habit projects do not have subtasks");
      if (project.subtaskStructureLocked) return fail(state, "SUBTASK_STRUCTURE_LOCKED", "Subtask structure is locked");
      const index = project.subtasks.findIndex((item) => item.id === command.subtaskId);
      if (index < 0) return fail(state, "SUBTASK_NOT_FOUND", "Subtask does not exist");
      if (project.subtasks.length === 1) throw new Error("A project must keep at least one subtask");
      if (state.activeFocusSession?.subtaskId === command.subtaskId) return fail(state, "SUBTASK_IN_USE", "An active focus session uses this subtask");
      if (state.focusHistory.some((item) => item.subtaskId === command.subtaskId) || state.progressReports.some((item) => item.subtaskId === command.subtaskId)) {
        return fail(state, "SUBTASK_HAS_HISTORY", "A subtask with history cannot be deleted");
      }
      project.subtasks.splice(index, 1);
      state.retiredSubtaskIds.push(command.subtaskId);
      normalizeOrder(project);
      return ok(state, [{ type: "SubtaskRemoved", subtaskId: command.subtaskId }]);
    }
    case "RenameSubtask": {
      const project = activeProject(state);
      if (project.kind !== "finite") return fail(state, "SUBTASK_NOT_FOUND", "Habit projects do not have subtasks");
      requireNonBlank(command.title, "title");
      const subtask = project.subtasks.find((item) => item.id === command.subtaskId);
      if (!subtask) return fail(state, "SUBTASK_NOT_FOUND", "Subtask does not exist");
      subtask.title = command.title.trim();
      return ok(state, [{ type: "SubtaskRenamed", subtaskId: subtask.id }]);
    }
    case "ReorderSubtasks": {
      const project = activeProject(state);
      if (project.kind !== "finite") return fail(state, "SUBTASK_STRUCTURE_LOCKED", "Habit projects do not have subtasks");
      const current = new Set(project.subtasks.map((item) => item.id));
      if (command.orderedSubtaskIds.length !== current.size || new Set(command.orderedSubtaskIds).size !== current.size || command.orderedSubtaskIds.some((id) => !current.has(id))) {
        throw new Error("Reorder must contain every subtask ID exactly once");
      }
      const byId = new Map(project.subtasks.map((item) => [item.id, item]));
      project.subtasks = command.orderedSubtaskIds.map((id, order) => ({ ...byId.get(id)!, order }));
      return ok(state, [{ type: "SubtasksReordered" }]);
    }
    case "StartFocus": {
      if (command.deferredSettlement !== undefined && command.deferredSettlement !== true) throw new Error("Invalid deferred settlement mode");
      if (command.deferredSettlement === true && (command.marathon !== true || command.subtaskId !== null)) {
        throw new Error("Deferred settlement requires a marathon with no subtask");
      }
      const project = command.projectId === undefined
        ? activeProject(state)
        : state.projects.find((item) => item.id === command.projectId);
      if (!project) return fail(state, "PROJECT_NOT_FOUND", "Project does not exist");
      if (command.projectId !== undefined) {
        if (project.status === "deleted") return fail(state, "PROJECT_NOT_FOUND", "Project does not exist");
        if (project.status === "monument") return fail(state, "PROJECT_IS_MONUMENT", "Monuments cannot be focused");
      }
      if (state.activeFocusSession) return fail(state, "FOCUS_ALREADY_ACTIVE", "A focus session is already active");
      requireNonBlank(command.sessionId, "sessionId");
      if (state.focusHistory.some((item) => item.id === command.sessionId)) return fail(state, "DUPLICATE_ID", "Session ID already exists");
      if (project.kind === "habit") {
        if (command.subtaskId !== null) return fail(state, "SUBTASK_NOT_FOUND", "Habit focus cannot target a subtask");
        if (requireHabit(project).awaitingNextBuilding && command.deferredSettlement !== true) return fail(state, "HABIT_BUILDING_SELECTION_REQUIRED", "Select the next habit building before focusing");
      } else if (command.deferredSettlement !== true && (command.subtaskId === null || !project.subtasks.some((item) => item.id === command.subtaskId))) {
        return fail(state, "SUBTASK_NOT_FOUND", "Subtask does not exist");
      }
      if (!Number.isInteger(command.plannedDurationMs) || command.plannedDurationMs <= 0) throw new Error("plannedDurationMs must be a positive integer");
      const deadline = command.deadlineAt === undefined ? Infinity : Date.parse(command.deadlineAt);
      if (command.deadlineAt !== undefined && (!Number.isFinite(deadline) || deadline <= Date.parse(now))) return fail(state, "FOCUS_DEADLINE_PASSED", "The chosen end time has passed");
      const plannedDurationMs = Math.min(command.plannedDurationMs, deadline - Date.parse(now));
      const endsAt = new Date(Date.parse(now) + plannedDurationMs).toISOString();
      state.activeFocusSession = {
        id: command.sessionId,
        projectId: project.id,
        subtaskId: command.subtaskId,
        startedAt: now,
        endsAt,
        plannedDurationMs,
        timeZoneAtStart: state.calendar.timeZone,
        ...(command.marathon === true ? { marathon: true } : {}),
        ...(command.deferredSettlement === true ? { deferredSettlement: true as const } : {}),
        integrity: {
          effectiveExcursions: 0,
          backgroundedAt: null,
          backgroundReason: null,
          exemptionPending: false,
        },
      };
      return ok(state, [{ type: "FocusStarted", sessionId: command.sessionId, endsAt }]);
    }
    case "CompleteFocus": {
      const active = state.activeFocusSession;
      if (!active) return fail(state, "FOCUS_NOT_ACTIVE", "No focus session is active");
      if (Date.parse(now) < Date.parse(active.endsAt)) return fail(state, "FOCUS_NOT_ELAPSED", "Focus session has not reached its end time");
      return ok(state, completeActiveFocus(state, active));
    }
    case "CompleteFocusEarly": {
      const active = state.activeFocusSession;
      if (!active) return fail(state, "FOCUS_NOT_ACTIVE", "No focus session is active");
      if (Date.parse(now) >= Date.parse(active.endsAt)) return fail(state, "FOCUS_ALREADY_ELAPSED", "Elapsed focus must be completed normally");
      requireNonBlank(command.reportId, "reportId");
      const project = state.projects.find((candidate) => candidate.id === active.projectId);
      if (!project) return fail(state, "PROJECT_NOT_FOUND", "Focus session project does not exist");
      if (project.kind === "habit" && active.deferredSettlement !== true) {
        const actualDurationMs = Math.max(0, Date.parse(now) - Date.parse(active.startedAt));
        const session: FocusSession = {
          ...focusSessionBase(active), status: "completed-early", completedAt: now,
          completedLocalDate: localDateOf(now, active.timeZoneAtStart), actualDurationMs,
        };
        state.focusHistory.push(session);
        state.activeFocusSession = null;
        const events: DomainEvent[] = [{ type: "FocusCompletedEarly", sessionId: session.id, subtaskId: null, actualDurationMs }];
        applyRepair(state, project.id, now, events);
        advanceHabitBuilding(state, project, session, events);
        creditCompletedDay(state, session, events);
        return ok(state, events);
      }
      if (state.progressReports.some((report) => report.id === command.reportId)) return fail(state, "DUPLICATE_ID", "Progress report ID already exists");
      // Marathon rounds settle on the unified report page: an early-completed
      // round behaves exactly like a normally completed one — record the
      // round, never auto-advance any task. The plan sheet reports on its own.
      if (active.marathon === true) {
        const actualDurationMs = Math.max(0, Date.parse(now) - Date.parse(active.startedAt));
        const session: FocusSession = {
          ...focusSessionBase(active), status: "completed-early", completedAt: now,
          completedLocalDate: localDateOf(now, active.timeZoneAtStart), actualDurationMs,
        };
        state.focusHistory.push(session);
        state.activeFocusSession = null;
        const events: DomainEvent[] = [{ type: "FocusCompletedEarly", sessionId: session.id, subtaskId: null, actualDurationMs }];
        applyRepair(state, session.projectId, now, events);
        creditCompletedDay(state, session, events);
        return ok(state, events);
      }
      const subtask = project.subtasks.find((item) => item.id === active.subtaskId);
      if (!subtask) return fail(state, "SUBTASK_NOT_FOUND", "Subtask does not exist");
      const actualDurationMs = Math.max(0, Date.parse(now) - Date.parse(active.startedAt));
      const session: FocusSession = {
        ...focusSessionBase(active), status: "completed-early", completedAt: now,
        completedLocalDate: localDateOf(now, active.timeZoneAtStart), actualDurationMs,
      };
      state.focusHistory.push(session);
      state.activeFocusSession = null;
      subtask.progressBasisPoints = 10_000;
      state.progressReports.push({
        id: command.reportId, projectId: project.id, subtaskId: subtask.id,
        focusSessionIds: [session.id], progressBasisPoints: 10_000, reportedAt: now,
      });
      const events: DomainEvent[] = [
        { type: "FocusCompletedEarly", sessionId: session.id, subtaskId: subtask.id, actualDurationMs },
        { type: "SubtaskProgressReported", subtaskId: subtask.id, progressBasisPoints: 10_000 },
      ];
      if (!project.subtaskStructureLocked) {
        project.subtaskStructureLocked = true;
        events.push({ type: "SubtaskStructureLocked" });
      }
      applyRepair(state, project.id, now, events);
      if (project.subtasks.every((item) => item.progressBasisPoints === 10_000)) {
        project.status = "monument";
        state.activeProjectId = null;
        events.push({ type: "ProjectSealedAsMonument", projectId: project.id });
      }
      creditCompletedDay(state, session, events);
      return ok(state, events);
    }
    case "CancelFocus": {
      const active = state.activeFocusSession;
      if (!active) return fail(state, "FOCUS_NOT_ACTIVE", "No focus session is active");
      if (Date.parse(now) >= Date.parse(active.endsAt)) return fail(state, "FOCUS_ALREADY_ELAPSED", "Elapsed focus must be completed, not interrupted");
      const interruptionCategory = command.interruptionCategory ?? null;
      if (interruptionCategory !== null && !["external-interruption", "task-blocked", "fatigue", "priority-changed", "device-or-app", "other"].includes(interruptionCategory)) {
        throw new Error("Invalid interruption category");
      }
      const interruptionNote = command.interruptionNote;
      if (interruptionNote !== undefined && (typeof interruptionNote !== "string" || !interruptionNote.trim() || interruptionNote.trim().length > 200)) {
        throw new Error("interruptionNote must contain 1 through 200 characters");
      }
      state.focusHistory.push({
        ...focusSessionBase(active), status: "interrupted", interruptedAt: now,
        interruptionReason: "user-cancelled", interruptionCategory,
        ...(interruptionNote === undefined ? {} : { interruptionNote: interruptionNote.trim() }),
        actualDurationMs: Math.max(0, Date.parse(now) - Date.parse(active.startedAt)),
      });
      state.activeFocusSession = null;
      return ok(state, [{ type: "FocusInterrupted", sessionId: active.id, reason: "user-cancelled", category: interruptionCategory }]);
    }
    case "ConfigureFocusIntegrity": {
      if (typeof command.enabled !== "boolean") throw new Error("enabled must be boolean");
      if (!Number.isInteger(command.maxEffectiveExcursions) || command.maxEffectiveExcursions < 1 || command.maxEffectiveExcursions > 5) {
        throw new Error("maxEffectiveExcursions must be an integer from 1 through 5");
      }
      const excursionThresholdSeconds = command.excursionThresholdSeconds === undefined
        ? state.focusIntegrityPolicy.excursionThresholdSeconds : command.excursionThresholdSeconds;
      if (!Number.isInteger(excursionThresholdSeconds) || excursionThresholdSeconds < 1 || excursionThresholdSeconds > 60) {
        throw new Error("excursionThresholdSeconds must be an integer from 1 through 60");
      }
      state.focusIntegrityPolicy = { enabled: command.enabled, maxEffectiveExcursions: command.maxEffectiveExcursions, excursionThresholdSeconds };
      return ok(state, [{ type: "FocusIntegrityConfigured", ...state.focusIntegrityPolicy }]);
    }
    case "GrantFocusLifecycleExemption": {
      const active = state.activeFocusSession;
      if (!active || active.integrity.exemptionPending) return ok(state, []);
      active.integrity.exemptionPending = true;
      return ok(state, [{ type: "FocusLifecycleExemptionGranted", sessionId: active.id }]);
    }
    case "RecordFocusBackgrounded": {
      const active = state.activeFocusSession;
      if (!active) return ok(state, []);
      if (Date.parse(now) >= Date.parse(active.endsAt)) return ok(state, completeActiveFocus(state, active));
      if (active.integrity.backgroundedAt !== null) return ok(state, []);
      const reason = active.integrity.exemptionPending ? "system-exempt" : command.reason;
      active.integrity.exemptionPending = false;
      active.integrity.backgroundedAt = now;
      active.integrity.backgroundReason = reason;
      return ok(state, [{ type: "FocusBackgrounded", sessionId: active.id, reason, backgroundedAt: now }]);
    }
    case "RecordFocusForegrounded": {
      const active = state.activeFocusSession;
      if (!active) return ok(state, []);
      if (Date.parse(now) >= Date.parse(active.endsAt)) return ok(state, completeActiveFocus(state, active));
      const backgroundedAt = active.integrity.backgroundedAt;
      const reason = active.integrity.backgroundReason;
      if (backgroundedAt === null || reason === null) return ok(state, []);
      active.integrity.backgroundedAt = null;
      active.integrity.backgroundReason = null;
      const elapsedMs = Date.parse(now) - Date.parse(backgroundedAt);
      const counts = state.focusIntegrityPolicy.enabled
        && elapsedMs > state.focusIntegrityPolicy.excursionThresholdSeconds * 1000
        && (reason === "app-switch" || reason === "web-visibility");
      if (!counts) return ok(state, []);
      active.integrity.effectiveExcursions += 1;
      const events: DomainEvent[] = [{
        type: "FocusExcursionRecorded",
        sessionId: active.id,
        effectiveExcursions: active.integrity.effectiveExcursions,
        maxEffectiveExcursions: state.focusIntegrityPolicy.maxEffectiveExcursions,
      }];
      if (active.integrity.effectiveExcursions < state.focusIntegrityPolicy.maxEffectiveExcursions) return ok(state, events);
      state.focusHistory.push({
        ...focusSessionBase(active), status: "interrupted", interruptedAt: now, interruptionReason: "app-switch-limit",
        interruptionCategory: null, actualDurationMs: Math.max(0, Date.parse(now) - Date.parse(active.startedAt)),
      });
      state.activeFocusSession = null;
      events.push({ type: "FocusInterrupted", sessionId: active.id, reason: "app-switch-limit", category: null });
      return ok(state, events);
    }
    case "ReportSubtaskProgress": {
      const project = activeProject(state);
      if (!Number.isInteger(command.progressBasisPoints) || command.progressBasisPoints < 0 || command.progressBasisPoints > 10_000) throw new Error("progressBasisPoints must be an integer from 0 through 10000");
      requireNonBlank(command.reportId, "reportId");
      if (state.progressReports.some((report) => report.id === command.reportId)) return fail(state, "DUPLICATE_ID", "Progress report ID already exists");
      const subtask = project.subtasks.find((item) => item.id === command.subtaskId);
      if (!subtask) return fail(state, "SUBTASK_NOT_FOUND", "Subtask does not exist");
      if (command.progressBasisPoints < subtask.progressBasisPoints) return fail(state, "PROGRESS_CANNOT_DECREASE", "Reported task progress cannot decrease");
      if (command.focusSessionIds.length === 0 || new Set(command.focusSessionIds).size !== command.focusSessionIds.length) return fail(state, "PROGRESS_REQUIRES_COMPLETED_FOCUS", "A progress report needs unique completed focus sessions");
      const sessions = command.focusSessionIds.map((id) => state.focusHistory.find((session) => session.id === id));
      if (sessions.some((session) => !session || session.status !== "completed" || session.projectId !== project.id || session.subtaskId !== subtask.id)) return fail(state, "PROGRESS_REQUIRES_COMPLETED_FOCUS", "Every supporting session must be completed for this project and subtask");
      const reportedSessions = new Set(state.progressReports.flatMap((report) => report.focusSessionIds));
      if (command.focusSessionIds.some((id) => reportedSessions.has(id))) return fail(state, "FOCUS_ALREADY_REPORTED", "A completed focus session can support only one progress report");
      const wouldSeal = command.progressBasisPoints === 10_000 && project.subtasks.every((item) => item.id === subtask.id || item.progressBasisPoints === 10_000);
      if (wouldSeal && state.activeFocusSession) return fail(state, "ACTIVE_FOCUS_PREVENTS_SEALING", "Cancel or complete active focus before sealing the project");
      subtask.progressBasisPoints = command.progressBasisPoints;
      state.progressReports.push({ id: command.reportId, projectId: project.id, subtaskId: subtask.id, focusSessionIds: [...command.focusSessionIds], progressBasisPoints: command.progressBasisPoints, reportedAt: now });
      const events: DomainEvent[] = [{ type: "SubtaskProgressReported", subtaskId: subtask.id, progressBasisPoints: command.progressBasisPoints }];
      if (command.progressBasisPoints > 0 && !project.subtaskStructureLocked) {
        project.subtaskStructureLocked = true;
        events.push({ type: "SubtaskStructureLocked" });
      }
      if (wouldSeal) {
        project.status = "monument";
        state.activeProjectId = null;
        events.push({ type: "ProjectSealedAsMonument", projectId: project.id });
      }
      return ok(state, events);
    }
    case "ReportMarathonFocus": {
      // F19: a new caller supplies `rounds` for every ordinary target.  Those
      // rounds are assigned to one target in deterministic completion order.
      // Calls without the optional field retain the V22 shared-report behavior
      // for compatibility with old UI callers and old backup facts.
      const sessionIds = [...new Set(command.focusSessionIds)];
      if (sessionIds.length === 0 || sessionIds.length !== command.focusSessionIds.length) {
        return fail(state, "PROGRESS_REQUIRES_COMPLETED_FOCUS", "A marathon report needs unique completed focus sessions");
      }
      const sessions = sessionIds.map((id) => state.focusHistory.find((candidate) => candidate.id === id));
      if (sessions.some((session) => !session || (session.status !== "completed" && session.status !== "completed-early") || session.marathon !== true)) {
        return fail(state, "PROGRESS_REQUIRES_COMPLETED_FOCUS", "Every supporting session must be a completed marathon round");
      }
      const hostId = sessions[0]!.projectId;
      if (sessions.some((session) => session!.projectId !== hostId)) {
        return fail(state, "PROGRESS_REQUIRES_COMPLETED_FOCUS", "Every marathon session must belong to the same host project");
      }
      const reportedSessions = new Set(state.progressReports.flatMap((report) => report.focusSessionIds));
      const consumedByHabit = (id: string) => state.habitBuildings.some((building) => building.focusSessionIds.includes(id))
        || state.projects.some((project) => project.kind === "habit" && project.habit !== null && project.habit.completedFocusSessionIds.includes(id));
      // V23: a round settled by an earlier settlement report (habit / shared /
      // discarded) can never support a second one.
      if (sessionIds.some((id, index) => reportedSessions.has(id) || consumedByHabit(id) || sessions[index]!.settledAt !== undefined)) {
        return fail(state, "FOCUS_ALREADY_REPORTED", "A completed marathon session can support only one settlement report");
      }
      const allocations = Array.isArray(command.habitAllocations) ? command.habitAllocations : [];
      if (allocations.some((entry) => !Number.isInteger(entry.rounds) || entry.rounds < 1)) {
        throw new Error("Habit allocation rounds must be positive integers");
      }
      if (new Set(allocations.map((entry) => entry.projectId)).size !== allocations.length) {
        return fail(state, "DUPLICATE_ID", "Habit allocations must reference unique projects");
      }
      const totalRounds = sessionIds.length;
      const habitRounds = allocations.reduce((sum, entry) => sum + entry.rounds, 0);
      if (habitRounds > totalRounds) {
        return fail(state, "HABIT_ROUNDS_EXCEED_TARGET", "Habit allocations exceed the number of completed rounds");
      }
      for (const entry of allocations) {
        const project = state.projects.find((candidate) => candidate.id === entry.projectId);
        if (!project || project.kind !== "habit" || project.status === "deleted") {
          return fail(state, "PROJECT_NOT_FOUND", "Habit allocation must reference an existing habit project");
        }
        requireHabit(project);
      }
      const entries = Array.isArray(command.entries) ? command.entries : [];
      if (habitRounds === totalRounds && entries.length > 0) {
        return fail(state, "MARATHON_SPLIT_INVALID", "All rounds were allocated to habits; no subtask entries are allowed");
      }
      // V23: an empty allocation is valid — the remaining rounds (or all rounds,
      // when habits took none) are deliberately discarded instead of attributed.
      if (new Set(entries.map((entry) => entry.subtaskId)).size !== entries.length) {
        return fail(state, "DUPLICATE_ID", "Marathon report subtasks must be unique");
      }
      const reportIds = entries.map((entry) => entry.reportId);
      if (new Set(reportIds).size !== reportIds.length || reportIds.some((reportId) => state.progressReports.some((report) => report.id === reportId))) {
        return fail(state, "DUPLICATE_ID", "Marathon report ID already exists");
      }
      const entryContexts: Array<{ project: Project; subtask: Project["subtasks"][number] }> = [];
      const explicitRounds = entries.some((entry) => entry.rounds !== undefined);
      if (explicitRounds && entries.some((entry) => entry.rounds === undefined)) {
        return fail(state, "MARATHON_SPLIT_INVALID", "Explicit marathon allocation requires rounds on every ordinary target");
      }
      if (explicitRounds && entries.some((entry) => !Number.isInteger(entry.rounds) || entry.rounds! <= 0)) {
        return fail(state, "MARATHON_SPLIT_INVALID", "Ordinary target rounds must be positive integers");
      }
      const completionTime = (session: typeof sessions[number]) =>
        Date.parse(session!.status === "completed" || session!.status === "completed-early" ? session!.completedAt : session!.endsAt);
      const orderedSessions = [...sessions].sort((left, right) => completionTime(left) - completionTime(right) || left!.id.localeCompare(right!.id));
      for (const entry of entries) {
        requireNonBlank(entry.reportId, "reportId");
        requireNonBlank(entry.projectId, "projectId");
        requireNonBlank(entry.subtaskId, "subtaskId");
        if (!Number.isInteger(entry.progressBasisPoints) || entry.progressBasisPoints < 0 || entry.progressBasisPoints > 10_000) {
          throw new Error("progressBasisPoints must be an integer from 0 through 10000");
        }
        const project = state.projects.find((candidate) => candidate.id === entry.projectId);
        if (!project || project.kind !== "finite" || project.status === "deleted") {
          return fail(state, "SUBTASK_NOT_FOUND", "Entry project does not exist or has no subtasks");
        }
        const subtask = project.subtasks.find((item) => item.id === entry.subtaskId);
        if (!subtask) return fail(state, "SUBTASK_NOT_FOUND", "Subtask does not exist");
        if (entry.progressBasisPoints < subtask.progressBasisPoints) {
          return fail(state, "PROGRESS_CANNOT_DECREASE", "Reported task progress cannot decrease");
        }
        entryContexts.push({ project, subtask });
      }
      const remainder = orderedSessions.slice(habitRounds);
      if (explicitRounds) {
        const requestedRounds = entries.reduce((sum, entry) => sum + (entry.rounds ?? 0), 0);
        if (requestedRounds > remainder.length) {
          return fail(state, "MARATHON_SPLIT_INVALID", "Ordinary target rounds exceed the unallocated session pool");
        }
      }
      const events: DomainEvent[] = [];
      let offset = 0;
      for (const entry of allocations) {
        const project = state.projects.find((candidate) => candidate.id === entry.projectId)!;
        for (let index = 0; index < entry.rounds; index += 1) {
          advanceHabitBuilding(state, project, orderedSessions[offset + index]!, events);
        }
        offset += entry.rounds;
      }
      if (explicitRounds) {
        let entryOffset = 0;
        for (const [index, entry] of entries.entries()) {
          const { project, subtask } = entryContexts[index]!;
          const assigned = remainder.slice(entryOffset, entryOffset + entry.rounds!);
          entryOffset += entry.rounds!;
          subtask.progressBasisPoints = entry.progressBasisPoints;
          state.progressReports.push({
            id: entry.reportId, projectId: project.id, subtaskId: entry.subtaskId,
            focusSessionIds: assigned.map((session) => session!.id), progressBasisPoints: entry.progressBasisPoints,
            reportedAt: now, allocation: "explicit",
          });
          events.push({ type: "SubtaskProgressReported", subtaskId: entry.subtaskId, progressBasisPoints: entry.progressBasisPoints });
          if (entry.progressBasisPoints > 0 && !project.subtaskStructureLocked) {
            project.subtaskStructureLocked = true;
            events.push({ type: "SubtaskStructureLocked" });
          }
        }
      } else {
        for (const [index, entry] of entries.entries()) {
          const { project, subtask } = entryContexts[index]!;
          subtask.progressBasisPoints = entry.progressBasisPoints;
          state.progressReports.push({
            id: entry.reportId, projectId: project.id, subtaskId: entry.subtaskId,
            focusSessionIds: remainder.map((session) => session!.id), progressBasisPoints: entry.progressBasisPoints, reportedAt: now, shared: true,
          });
          events.push({ type: "SubtaskProgressReported", subtaskId: entry.subtaskId, progressBasisPoints: entry.progressBasisPoints });
          if (entry.progressBasisPoints > 0 && !project.subtaskStructureLocked) {
            project.subtaskStructureLocked = true;
            events.push({ type: "SubtaskStructureLocked" });
          }
        }
      }
      for (const entry of entries) {
        const project = state.projects.find((candidate) => candidate.id === entry.projectId)!;
        if (project.status === "monument" || !project.subtasks.every((item) => item.progressBasisPoints === 10_000)) continue;
        if (state.activeFocusSession !== null) return fail(state, "ACTIVE_FOCUS_PREVENTS_SEALING", "Cancel or complete active focus before sealing the project");
        project.status = "monument";
        if (state.activeProjectId === project.id) state.activeProjectId = null;
        events.push({ type: "ProjectSealedAsMonument", projectId: project.id });
      }
      // Every settled round — habit-allocated, shared by entries, or discarded —
      // is marked so a later settlement never offers it again.
      for (const session of sessions) {
        if (session && session.settledAt === undefined) session.settledAt = now;
      }
      return ok(state, events);
    }
    case "SetDailyGoal": {
      assertISODate(command.date);
      if (!Number.isInteger(command.targetPomodoros) || command.targetPomodoros <= 0) throw new Error("targetPomodoros must be a positive integer");
      const prior = state.dailyGoals.find((goal) => goal.date === command.date);
      if (prior) {
        prior.targetPomodoros = command.targetPomodoros;
        prior.enabled = true;
      } else {
        state.dailyGoals.push({ date: command.date, targetPomodoros: command.targetPomodoros, reachedAt: null, enabled: true });
      }
      const events: DomainEvent[] = [{ type: "DailyGoalSet", date: command.date, targetPomodoros: command.targetPomodoros }];
      reachGoalForDate(state, command.date, now, events);
      return ok(state, events);
    }
    case "DisableDailyGoal": {
      assertISODate(command.date);
      const goal = ensureDailyGoalForDate(state, command.date);
      if (!goal.enabled) return ok(state, []);
      goal.enabled = false;
      return ok(state, [{ type: "DailyGoalDisabled", date: command.date }]);
    }
    case "ConfigureCalendar": {
      assertCalendar(command.timeZone, command.restWeekdays);
      state.calendar = { timeZone: command.timeZone, restWeekdays: [...command.restWeekdays].sort() };
      resetActiveDecayAnchors(state, now);
      return ok(state, [{ type: "CalendarConfigured" }]);
    }
    case "ConfigureWorldEnvironment": {
      if (command.environmentStyle !== "natural-valley" && command.environmentStyle !== "classic-island" && command.environmentStyle !== "ocean-island" && command.environmentStyle !== 'mosaic-coast') {
        throw new Error("Invalid world environment style");
      }
      if (state.worldSettings.environmentStyle === command.environmentStyle) return ok(state, []);
      state.worldSettings.environmentStyle = command.environmentStyle;
      return ok(state, [{ type: "WorldEnvironmentConfigured", environmentStyle: command.environmentStyle }]);
    }
    case "EnableDecay": {
      if (!Number.isInteger(command.damagePerMissedPlannedDayBasisPoints) || command.damagePerMissedPlannedDayBasisPoints <= 0 || command.damagePerMissedPlannedDayBasisPoints > 10_000) throw new Error("damagePerMissedPlannedDayBasisPoints must be an integer from 1 through 10000");
      if (!Number.isInteger(command.gracePlannedDays) || command.gracePlannedDays < 0) throw new Error("gracePlannedDays must be a non-negative integer");
      state.decayPolicy.enabled = true;
      state.decayPolicy.damagePerMissedPlannedDayBasisPoints = command.damagePerMissedPlannedDayBasisPoints;
      state.decayPolicy.gracePlannedDays = command.gracePlannedDays;
      resetActiveDecayAnchors(state, now);
      return ok(state, [{ type: "DecayEnabled" }]);
    }
    case "DisableDecay": {
      state.decayPolicy.enabled = false;
      state.decayPolicy.damagePerMissedPlannedDayBasisPoints = null;
      for (const runtime of state.projectConditions) {
        runtime.inactivityAnchorAt = null;
        runtime.assessedMissedPlannedDays = 0;
      }
      return ok(state, [{ type: "DecayDisabled" }]);
    }
    case "AssessDecay": {
      if (!state.decayPolicy.enabled) return fail(state, "DECAY_DISABLED", "Decay is disabled");
      const rate = state.decayPolicy.damagePerMissedPlannedDayBasisPoints;
      if (rate === null) throw new Error("Enabled decay is missing its damage rate");
      const events: DomainEvent[] = [];
      for (const project of state.projects) {
        if (project.status !== "active" && project.status !== "paused") continue;
        if (project.kind === "habit" && requireHabit(project).awaitingNextBuilding) continue;
        const runtime = projectCondition(state, project.id);
        if (!runtime.inactivityAnchorAt) throw new Error("Enabled decay is missing an inactivity anchor");
        const plannedDays = countPlannedFocusDaysAfter(localDateOf(runtime.inactivityAnchorAt, state.calendar.timeZone), localDateOf(now, state.calendar.timeZone), state.calendar);
        const missedDays = Math.max(0, plannedDays - state.decayPolicy.gracePlannedDays);
        const newlyMissed = Math.max(0, missedDays - runtime.assessedMissedPlannedDays);
        runtime.assessedMissedPlannedDays = Math.max(runtime.assessedMissedPlannedDays, missedDays);
        if (newlyMissed === 0) continue;
        runtime.conditionBasisPoints = clampBasisPoints(runtime.conditionBasisPoints - newlyMissed * rate);
        events.push({ type: "BuildingConditionDecayed", projectId: project.id, conditionBasisPoints: runtime.conditionBasisPoints, newlyMissedPlannedDays: newlyMissed });
      }
      return ok(state, events);
    }
    case "ImportDecorationBlueprint": {
      const blueprint = parseDecorationBlueprint(command.blueprint, "$.command.blueprint");
      const existing = state.decorationBlueprintResources.find((resource) => resource.id === blueprint.id);
      if (existing) {
        if (JSON.stringify(existing.blueprint) === JSON.stringify(blueprint)) return ok(state, []);
        if (!isOptionalBlueprintDataEnrichment(existing.blueprint, blueprint)) throw new Error("Decoration blueprint ID conflicts with different content");
        existing.blueprint = blueprint;
        return ok(state, [{ type: "DecorationBlueprintImported", resourceId: blueprint.id }]);
      }
      state.decorationBlueprintResources.push({ id: blueprint.id, blueprint, importedAt: now });
      return ok(state, [{ type: "DecorationBlueprintImported", resourceId: blueprint.id }]);
    }
    case "ImportBuildingBlueprint": {
      const blueprint = parseImportedBlueprint(command.blueprint, "$.command.blueprint");
      const existing = state.buildingBlueprintResources.find((resource) => resource.id === blueprint.id);
      if (existing) {
        if (JSON.stringify(existing.blueprint) === JSON.stringify(blueprint)) return ok(state, []);
        if (!isOptionalBlueprintDataEnrichment(existing.blueprint, blueprint)) throw new Error("Building blueprint ID conflicts with different content");
        existing.blueprint = blueprint;
        return ok(state, [{ type: "BuildingBlueprintImported", resourceId: blueprint.id }]);
      }
      if (state.buildingBlueprintResources.length >= MAX_BUILDING_BLUEPRINTS) throw new Error(`Building blueprint library is limited to ${MAX_BUILDING_BLUEPRINTS} entries`);
      state.buildingBlueprintResources.push({ id: blueprint.id, displayName: blueprint.title, blueprint, importedAt: now });
      return ok(state, [{ type: "BuildingBlueprintImported", resourceId: blueprint.id }]);
    }
    case "RenameBuildingBlueprint": {
      requireNonBlank(command.blueprintId, "blueprintId");
      requireNonBlank(command.displayName, "displayName");
      const displayName = command.displayName.trim();
      if (displayName.length > 80) throw new Error("Building blueprint display name is limited to 80 characters");
      const resource = state.buildingBlueprintResources.find((candidate) => candidate.id === command.blueprintId);
      if (!resource) return fail(state, "INVALID_INPUT", "Building blueprint does not exist");
      if (resource.displayName === displayName) return ok(state, []);
      resource.displayName = displayName;
      return ok(state, [{ type: "BuildingBlueprintRenamed", resourceId: resource.id, displayName }]);
    }
    case "DeleteBuildingBlueprint": {
      requireNonBlank(command.blueprintId, "blueprintId");
      const index = state.buildingBlueprintResources.findIndex((resource) => resource.id === command.blueprintId);
      if (index < 0) return ok(state, []);
      state.buildingBlueprintResources.splice(index, 1);
      return ok(state, [{ type: "BuildingBlueprintDeleted", resourceId: command.blueprintId }]);
    }
  }
}

function isOptionalBlueprintDataEnrichment(existing: ImportedBlueprintV1, incoming: ImportedBlueprintV1): boolean {
  const stripOptionalData = (blueprint: ImportedBlueprintV1) => ({
    ...blueprint,
    voxels: blueprint.voxels.map(({ sourceBlockState: _sourceBlockState, sign: _sign, campfire: _campfire, ...voxel }) => voxel),
  });
  if (JSON.stringify(stripOptionalData(existing)) !== JSON.stringify(stripOptionalData(incoming))) return false;
  let enriched = false;
  for (let index = 0; index < existing.voxels.length; index += 1) {
    const beforeVoxel = existing.voxels[index]!;
    const afterVoxel = incoming.voxels[index]!;
    for (const key of ["sourceBlockState", "sign", "campfire"] as const) {
      const before = beforeVoxel[key];
      const after = afterVoxel[key];
      if (before === undefined) {
        if (after !== undefined) enriched = true;
        continue;
      }
      if (after === undefined || JSON.stringify(before) !== JSON.stringify(after)) return false;
    }
  }
  return enriched;
}

function completeActiveFocus(state: DomainState, active: NonNullable<DomainState["activeFocusSession"]>): DomainEvent[] {
  const session: FocusSession = {
    ...focusSessionBase(active),
    status: "completed",
    completedAt: active.endsAt,
    completedLocalDate: localDateOf(active.endsAt, active.timeZoneAtStart),
    actualDurationMs: active.plannedDurationMs,
  };
  state.focusHistory.push(session);
  state.activeFocusSession = null;
  const events: DomainEvent[] = [{ type: "FocusCompleted", sessionId: session.id }];
  applyRepair(state, session.projectId, session.completedAt, events);
  const project = state.projects.find((candidate) => candidate.id === session.projectId);
  if (!project) throw new Error("Completed focus references a missing project");
  if (project.kind === "habit" && session.deferredSettlement !== true) advanceHabitBuilding(state, project, session, events);
  creditCompletedDay(state, session, events);
  return events;
}

function resetSelectedBuildingCondition(state: DomainState, projectId: string, selectedAt: string): void {
  const runtime = projectCondition(state, projectId);
  runtime.conditionBasisPoints = 10_000;
  runtime.inactivityAnchorAt = state.decayPolicy.enabled ? selectedAt : null;
  runtime.assessedMissedPlannedDays = 0;
}

function advanceHabitBuilding(state: DomainState, project: Project, session: FocusSession, events: DomainEvent[]): void {
  const habit = requireHabit(project);
  if (habit.completedFocusSessionIds.includes(session.id)
    || state.habitBuildings.some((building) => building.focusSessionIds.includes(session.id))) {
    throw new Error("Habit focus session was already applied to a building");
  }
  if (habit.awaitingNextBuilding) {
    habit.completedFocusSessionIds.push(session.id);
    return;
  }
  habit.completedFocusSessionIds.push(session.id);
  events.push({
    type: "HabitBuildingProgressed",
    projectId: project.id,
    completedRounds: habit.completedFocusSessionIds.length,
    targetRounds: habit.targetRounds,
  });
  if (habit.completedFocusSessionIds.length < habit.targetRounds) return;
  if (habit.completedFocusSessionIds.length > habit.targetRounds) throw new Error("Habit building progress exceeded its target");
  const buildingId = `habit-building:${project.id}:${habit.cycleNumber}`;
  if (state.habitBuildings.some((building) => building.id === buildingId)) throw new Error("Habit building ID already exists");
  const completedSettlementIndex = project.settlementIndex;
  project.settlementIndex = nextSettlementIndex(state);
  const completedAt = state.focusHistory.filter((row) => habit.completedFocusSessionIds.includes(row.id))
    .reduce((latest, row) => { const end = row.status === "interrupted" ? row.interruptedAt : row.completedAt; return end > latest ? end : latest; },
      session.status === "interrupted" ? session.interruptedAt : session.completedAt);
  state.habitBuildings.push({
    id: buildingId,
    habitProjectId: project.id,
    habitTitle: project.title,
    cycleNumber: habit.cycleNumber,
    settlementIndex: completedSettlementIndex,
    blueprintId: project.blueprintId,
    importedBlueprint: structuredClone(project.importedBlueprint),
    targetRounds: habit.targetRounds,
    focusSessionIds: [...habit.completedFocusSessionIds],
    completedAt,
  });
  habit.cycleNumber += 1;
  habit.completedFocusSessionIds = [];
  habit.awaitingNextBuilding = true;
  const runtime = projectCondition(state, project.id);
  runtime.conditionBasisPoints = 10_000;
  runtime.inactivityAnchorAt = null;
  runtime.assessedMissedPlannedDays = 0;
  events.push({ type: "HabitBuildingCompleted", projectId: project.id, buildingId, cycleNumber: habit.cycleNumber - 1 });
}

function focusSessionBase(active: NonNullable<DomainState["activeFocusSession"]>): FocusSessionBase {
  const { integrity: _integrity, ...base } = active;
  return base;
}

function applyRepair(state: DomainState, projectId: string, at: string, events: DomainEvent[]): void {
  if (!state.decayPolicy.enabled) return;
  const project = state.projects.find((item) => item.id === projectId);
  if (!project || project.status === "monument") return;
  const rate = state.decayPolicy.damagePerMissedPlannedDayBasisPoints;
  if (rate === null) return;
  const runtime = projectCondition(state, projectId);
  const before = runtime.conditionBasisPoints;
  const repair = Math.floor((rate * state.decayPolicy.repairMultiplierBasisPoints) / 10_000);
  runtime.conditionBasisPoints = clampBasisPoints(before + repair);
  runtime.inactivityAnchorAt = at;
  runtime.assessedMissedPlannedDays = 0;
  if (runtime.conditionBasisPoints !== before) events.push({ type: "BuildingConditionRepaired", projectId, conditionBasisPoints: runtime.conditionBasisPoints });
}

function reachGoalForDate(state: DomainState, date: string, at: string, events: DomainEvent[], completingProjectId?: string): void {
  const goal = ensureDailyGoalForDate(state, date);
  if (!goal.enabled || goal.reachedAt || completedPomodorosOn(state, date) < goal.targetPomodoros) return;
  goal.reachedAt = at;
  events.push({ type: "DailyGoalReached", date });
  grantDecorationReward(state, date, at, events, completingProjectId);
}

type CompletedSession = Exclude<FocusSession, { status: "interrupted" }>;

function creditCompletedDay(state: DomainState, session: CompletedSession, events: DomainEvent[]): void {
  grantHolidayRewards(state, session, events);
  reachGoalForDate(state, session.completedLocalDate, session.completedAt, events, session.projectId);
}

function grantHolidayRewards(state:DomainState,session:CompletedSession,events:DomainEvent[]):void {
  const { completedLocalDate: date, completedAt: at, projectId } = session;
  const project=state.projects.find(p=>p.id===projectId);
  if(!project)return;
  const completedBuilding=state.habitBuildings.find(b=>b.focusSessionIds.includes(session.id));
  const settlementIndex=completedBuilding?.settlementIndex??project.settlementIndex;
  for(const holiday of holidaysOnDate(date)) {
    if(state.holidayRewards.some(r=>r.holidayId===holiday.id&&r.year===holiday.year))continue;
    const ordinal=state.holidayRewards.filter(r=>r.settlementIndex===settlementIndex).length;
    const angle=(ordinal+1)*2.399963229728653;
    const radius=84+Math.sqrt(ordinal)*22;
    state.holidayRewards.push({holidayId:holiday.id,year:holiday.year,date,projectId,settlementIndex,
      sourceSessionId:session.id,awardedAt:at,position:{x:Math.round(Math.cos(angle)*radius),z:Math.round(Math.sin(angle)*radius)},rotationQuarterTurns:ordinal%4 as 0|1|2|3});
    events.push({type:'HolidayRewardGranted',holidayId:holiday.id,year:holiday.year,projectId});
  }
}

function grantDecorationReward(state: DomainState, date: string, at: string, events: DomainEvent[], completingProjectId?: string): void {
  if (state.decorationBlueprintResources.length === 0 || state.decorationRewards.some((reward) => reward.date === date)) return;
  const completions = state.focusHistory
    .filter((session): session is Exclude<FocusSession, { status: "interrupted" }> => session.status !== "interrupted" && session.completedLocalDate === date)
    .sort((left, right) => left.completedAt.localeCompare(right.completedAt));
  const projectId = completingProjectId ?? completions.at(-1)?.projectId;
  if (!projectId) return;
  const resources = [...state.decorationBlueprintResources].sort((left, right) => left.id.localeCompare(right.id));
  const seed = hash32(`decoration-reward:${date}:${projectId}`);
  const resource = resources[seed % resources.length]!;
  const angle = (seed >>> 8) % 4 as 0 | 1 | 2 | 3;
  const side = (seed >>> 10) % 4;
  // Clears a centered 96x96 main blueprint (V21 import range) plus a 12x12 decoration.
  const offset = 58 + ((seed >>> 12) % 8);
  const lateral = ((seed >>> 16) % 13) - 6;
  const position = side === 0 ? { x: offset, z: lateral }
    : side === 1 ? { x: lateral, z: offset }
      : side === 2 ? { x: -offset, z: lateral }
        : { x: lateral, z: -offset };
  state.decorationRewards.push({ date, projectId, resourceId: resource.id, awardedAt: at, position, rotationQuarterTurns: angle });
  events.push({ type: "DecorationRewardGranted", date, projectId, resourceId: resource.id });
}

function ensureDailyGoalForDate(state: DomainState, date: string): DailyGoal {
  const existing = state.dailyGoals.find((item) => item.date === date);
  if (existing) return existing;
  const goal: DailyGoal = { date, targetPomodoros: DEFAULT_DAILY_GOAL_TARGET, reachedAt: null, enabled: true };
  state.dailyGoals.push(goal);
  return goal;
}

function hash32(value: string): number {
  let hash = 0x811c9dc5;
  for (let index = 0; index < value.length; index += 1) {
    hash ^= value.charCodeAt(index);
    hash = Math.imul(hash, 0x01000193);
  }
  return hash >>> 0;
}

function activeProject(state: DomainState): Project {
  if (state.activeProjectId === null) throwDomain("PROJECT_NOT_FOUND", "No active project exists");
  const project = state.projects.find((item) => item.id === state.activeProjectId);
  if (!project) throw new Error("activeProjectId has no matching project");
  if (project.status !== "active") throwDomain("PROJECT_IS_MONUMENT", "Monuments cannot be edited or focused");
  return project;
}

function projectCondition(state: DomainState, projectId: string): ProjectCondition {
  const runtime = state.projectConditions.find((item) => item.projectId === projectId);
  if (!runtime) throw new Error("Project is missing condition runtime");
  return runtime;
}

function allKnownSubtaskIds(state: DomainState): Set<string> {
  return new Set([...state.retiredSubtaskIds, ...state.projects.flatMap((project) => project.subtasks.map((item) => item.id))]);
}

function nextSettlementIndex(state: DomainState): number {
  const indices = [
    ...state.projects.map((project) => project.settlementIndex),
    ...state.habitBuildings.map((building) => building.settlementIndex),
  ];
  return indices.length === 0 ? 0 : Math.max(...indices) + 1;
}

function activeProjectHasUnreportedFocus(state: DomainState): boolean {
  if (state.activeProjectId === null) return false;
  const project = state.projects.find((candidate) => candidate.id === state.activeProjectId);
  if (project?.kind === "habit") return false;
  const reported = new Set(state.progressReports.flatMap((report) => report.focusSessionIds));
  return state.focusHistory.some((session) =>
    session.status === "completed" && session.projectId === state.activeProjectId
      && session.marathon !== true && !reported.has(session.id));
}

function resetActiveDecayAnchors(state: DomainState, at: string): void {
  if (!state.decayPolicy.enabled) return;
  for (const project of state.projects) {
    if (project.status !== "active" && project.status !== "paused") continue;
    if (project.kind === "habit" && requireHabit(project).awaitingNextBuilding) continue;
    const runtime = projectCondition(state, project.id);
    runtime.inactivityAnchorAt = at;
    runtime.assessedMissedPlannedDays = 0;
  }
}

function assertCalendar(timeZone: string, restWeekdays: number[]): void {
  assertValidTimeZone(timeZone);
  if (restWeekdays.some((day) => !Number.isInteger(day) || day < 0 || day > 6)) throw new Error("restWeekdays must contain integers from 0 through 6");
  if (new Set(restWeekdays).size !== restWeekdays.length) throw new Error("restWeekdays cannot contain duplicates");
}

function normalizeOrder(project: Project): void {
  project.subtasks.forEach((item, order) => { item.order = order; });
}

function requireHabit(project: Project) {
  if (project.kind !== "habit" || project.habit === null) throw new Error("Project is not a habit project");
  return project.habit;
}

function requireHabitTargetRounds(value: number): void {
  if (!Number.isInteger(value) || value < 10 || value > 30) throw new Error("Habit target rounds must be an integer from 10 through 30");
}

function requireNonBlank(value: string, name: string): void {
  if (!value.trim()) throw new Error(`${name} cannot be blank`);
}

function validNow(clock: Clock): Date {
  const now = clock.now();
  if (!Number.isFinite(now.getTime())) throw new Error("Clock returned an invalid date");
  return now;
}

function clampBasisPoints(value: number): number {
  return Math.min(10_000, Math.max(0, value));
}

function ok(state: DomainState, events: DomainEvent[]): CommandResult {
  return { ok: true, state, events };
}

function fail(state: DomainState, code: DomainErrorCode, message: string): CommandResult {
  return { ok: false, state, code, message };
}

function throwDomain(code: DomainErrorCode, message: string): never {
  const error = new Error(message) as Error & { domainCode: DomainErrorCode };
  error.domainCode = code;
  throw error;
}

function isDomainException(error: unknown): error is Error & { domainCode: DomainErrorCode } {
  return error instanceof Error && "domainCode" in error;
}
