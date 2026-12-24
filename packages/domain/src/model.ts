export type ISODate = string;
export type ISOInstant = string;

export const MAX_BUILDING_BLUEPRINTS = 36;

export interface Clock {
  now(): Date;
}

export interface Subtask {
  id: string;
  title: string;
  order: number;
  progressBasisPoints: number;
}

export type ImportedBlueprintMaterialId = "stone" | "wood" | "plank" | "roof" | "glass" | "accent";
export type ImportedBlueprintStage = "foundation" | "frame" | "walls" | "roof" | "details";
export const SIGN_DYE_COLORS = [
  "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
  "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black",
] as const;
export type SignDyeColor = (typeof SIGN_DYE_COLORS)[number];

export interface ImportedBlueprintSignFace {
  lines: string[];
  dyeColor: SignDyeColor;
  glowing: boolean;
}

export interface ImportedBlueprintSignData {
  front: ImportedBlueprintSignFace;
  back: ImportedBlueprintSignFace;
}

export type ImportedBlueprintCampfireSlotIndex = 0 | 1 | 2 | 3;

export interface ImportedBlueprintCampfireSlot {
  slot: ImportedBlueprintCampfireSlotIndex;
  itemId: string;
  count: number;
}

export interface ImportedBlueprintCampfireData {
  slots: ImportedBlueprintCampfireSlot[];
}

export interface ImportedBlueprintVoxel {
  x: number;
  y: number;
  z: number;
  materialId: ImportedBlueprintMaterialId;
  stage: ImportedBlueprintStage;
  buildOrder: number;
  sourceBlockId?: string;
  sourceBlockState?: Record<string, string>;
  movingPistonMovedState?: {
    blockId: string;
    properties?: Record<string, string>;
  };
  movingPistonPose?: {
    facing: "down" | "up" | "north" | "south" | "west" | "east";
    progress: number;
    extending: boolean;
    source: boolean;
  };
  sign?: ImportedBlueprintSignData;
  campfire?: ImportedBlueprintCampfireData;
  emissiveKind?: string;
  emissiveLevel?: number;
}

export interface ImportedBlueprintV1 {
  schemaVersion: 1;
  id: string;
  title: string;
  bounds: {
    minX: number;
    maxX: number;
    minY: number;
    maxY: number;
    minZ: number;
    maxZ: number;
  };
  voxels: ImportedBlueprintVoxel[];
}

export interface Project {
  id: string;
  title: string;
  kind: "finite" | "habit";
  settlementIndex: number;
  blueprintId: string;
  importedBlueprint: ImportedBlueprintV1 | null;
  createdAt: ISOInstant;
  status: "active" | "paused" | "monument" | "deleted";
  subtaskStructureLocked: boolean;
  subtasks: Subtask[];
  habit: HabitProjectState | null;
}

export interface HabitProjectState {
  cycleNumber: number;
  targetRounds: number;
  completedFocusSessionIds: string[];
  awaitingNextBuilding: boolean;
}

export interface HabitBuildingMonument {
  id: string;
  habitProjectId: string;
  habitTitle: string;
  cycleNumber: number;
  settlementIndex: number;
  blueprintId: string;
  importedBlueprint: ImportedBlueprintV1 | null;
  targetRounds: number;
  focusSessionIds: string[];
  completedAt: ISOInstant;
  deleted?: true;
}

export interface FocusSessionBase {
  id: string;
  projectId: string;
  subtaskId: string | null;
  startedAt: ISOInstant;
  endsAt: ISOInstant;
  plannedDurationMs: number;
  timeZoneAtStart: string;
  /**
   * V22: session belongs to an end-time (marathon) plan. Marathon sessions are
   * reported together by one settlement report and never block switching the
   * active project mid-plan.
   */
  marathon?: boolean;
  /** V27 minimal focus: no subtask and no per-round habit settlement. */
  deferredSettlement?: true;
  /**
   * V23: set when a completed marathon round has been settled by one settlement
   * report — attributed to a habit building, shared by subtask entries, or
   * deliberately discarded (no allocation). A settled round is never offered to
   * a later settlement again.
   */
  settledAt?: ISOInstant;
}

export type FocusBackgroundReason = "app-switch" | "screen-lock" | "system-exempt" | "web-visibility";

export interface ActiveFocusIntegrity {
  effectiveExcursions: number;
  backgroundedAt: ISOInstant | null;
  backgroundReason: FocusBackgroundReason | null;
  exemptionPending: boolean;
}

export interface ActiveFocusSession extends FocusSessionBase {
  integrity: ActiveFocusIntegrity;
}

export type FocusInterruptionReason = "user-cancelled" | "app-switch-limit";
export type FocusInterruptionCategory =
  | "external-interruption"
  | "task-blocked"
  | "fatigue"
  | "priority-changed"
  | "device-or-app"
  | "other";

export interface ExternalFocusFragment {
  source: string;
  roundMs: number;
  credited: boolean;
}

export type FocusSession = FocusSessionBase & { external?: ExternalFocusFragment; nextStep?: string } &
  (
    | { status: "completed"; completedAt: ISOInstant; completedLocalDate: ISODate; actualDurationMs: number }
    | { status: "completed-early"; completedAt: ISOInstant; completedLocalDate: ISODate; actualDurationMs: number }
    | { status: "interrupted"; interruptedAt: ISOInstant; interruptionReason: FocusInterruptionReason; interruptionCategory: FocusInterruptionCategory | null; interruptionNote?: string; actualDurationMs: number }
  );

export function countsAsFocusRound(session: FocusSession): session is Exclude<FocusSession, { status: "interrupted" }> {
  return session.status !== "interrupted" && session.external?.credited !== false;
}

export interface DailyGoal {
  date: ISODate;
  targetPomodoros: number;
  reachedAt: ISOInstant | null;
  enabled: boolean;
}

export interface ProgressReport {
  id: string;
  projectId: string;
  subtaskId: string;
  focusSessionIds: string[];
  progressBasisPoints: number;
  reportedAt: ISOInstant;
  /**
   * V22: marathon settlement reports share one remainder block of sessions across
   * every chosen subtask (possibly on other projects). Shared reports may
   * reference the same sessions as each other and need not match the sessions'
   * own subtask/project ownership; per-subtask monotonic progress still applies.
   */
  shared?: boolean;
  /**
   * F19: an explicit marathon allocation.  Unlike legacy `shared` reports,
   * every session in this report belongs only to this one target.  The field
   * is optional so schema-12 backups and old reports keep their semantics.
   */
  allocation?: "explicit";
}

export interface FocusCalendar {
  timeZone: string;
  restWeekdays: number[];
}

export interface DecayPolicy {
  enabled: boolean;
  gracePlannedDays: number;
  repairMultiplierBasisPoints: number;
  damagePerMissedPlannedDayBasisPoints: number | null;
}

export interface ProjectCondition {
  projectId: string;
  conditionBasisPoints: number;
  inactivityAnchorAt: ISOInstant | null;
  assessedMissedPlannedDays: number;
}

export interface DecorationBlueprintResource {
  id: string;
  blueprint: ImportedBlueprintV1;
  importedAt: ISOInstant;
}

/** Locally stored building template available to future projects only. */
export interface BuildingBlueprintResource {
  id: string;
  displayName: string;
  blueprint: ImportedBlueprintV1;
  importedAt: ISOInstant;
}

export interface DecorationReward {
  date: ISODate;
  projectId: string;
  resourceId: string;
  awardedAt: ISOInstant;
  /** Local X/Z relative to the owning project plot center. Terrain determines Y. */
  position: { x: number; z: number };
  rotationQuarterTurns: 0 | 1 | 2 | 3;
}

export interface HolidayReward {
  holidayId: import('./holidays.js').HolidayId;
  year: number;
  date: ISODate;
  projectId: string;
  settlementIndex: number;
  sourceSessionId: string;
  awardedAt: ISOInstant;
  position: {x:number;z:number};
  rotationQuarterTurns: 0|1|2|3;
}

export interface FocusIntegrityPolicy {
  enabled: boolean;
  maxEffectiveExcursions: number;
  excursionThresholdSeconds: number;
}

export type WorldEnvironmentStyle = "natural-valley" | "classic-island" | "ocean-island" | 'mosaic-coast';

export type VillageLayoutPreset = "spiral" | "waterfront" | "courtyard";
export type VillageRoadStyle = "cobble" | "dirt" | "boardwalk" | "slate";
export type VillageTerrainStampKind = "flatten" | "raise" | "lower" | "water" | "paint" | "clear";
export type VillageTerrainMaterial = "grass" | "stone" | "sand" | "snow" | "terracotta" | "dirt";

export interface VillageRoadNode {
  x: number;
  z: number;
  kind: "plaza" | "junction";
}

export interface VillageTerrainStamp {
  kind: VillageTerrainStampKind;
  x: number;
  z: number;
  radius: number;
  delta?: number;
  material?: VillageTerrainMaterial;
  points?: Array<{ x: number; z: number }>;
}

export interface VillagePlan {
  sites: Array<{ index: number; site: { x: number; z: number; turns: number; elevation?: number } }>;
  lots: Array<{ x: number; z: number; size: number; kind: "any" | "finite" | "habit"; name: string }>;
  plaza: { x: number; z: number } | null;
  layoutPreset?: VillageLayoutPreset;
  roadStyle?: VillageRoadStyle;
  roadNodes?: VillageRoadNode[];
  terrainEdits?: VillageTerrainStamp[];
}

export interface WorldSettings {
  villagePlan?: VillagePlan;
  worldSeed: string;
  terrainGenerationVersion: 4;
  environmentStyle: WorldEnvironmentStyle;
}

export interface QuickNote { id: string; text: string; completed: boolean; createdAt: ISOInstant }

export interface DateCountdown {
  id: string;
  title: string;
  targetDate: ISODate;
  createdDate: ISODate;
}

export type CountdownTrophyTier = "stone" | "bronze" | "silver" | "gold";

export interface CountdownTrophy {
  id: string;
  title: string;
  startDate: ISODate;
  endDate: ISODate;
  settledAt: ISOInstant;
  tier: CountdownTrophyTier;
  durationMs: number;
  completedRounds: number;
  activeDays: number;
  goalDays: number;
  buildingsCount: number;
  habitBuildingsCount: number;
  longestDayDate: ISODate | null;
  longestDayMs: number;
  highlights: string[];
}

export const DISCOVERY_FLAGS = [
  "egg-brand-sprout",
  "egg-monument-chest",
  "egg-stats-clock",
  "egg-countdown-icon",
  "weather-rain-focus",
  "weather-snow-focus",
] as const;
export type DiscoveryFlag = (typeof DISCOVERY_FLAGS)[number];

export interface DomainState {
  schemaVersion: 16;
  birthday: import('./birthday.js').BirthdaySettings;
  birthdayRewards: import('./birthday.js').BirthdayReward[];
  quickNotes: QuickNote[];
  countdown: DateCountdown | null;
  countdownTrophies: CountdownTrophy[];
  discoveryFlags: DiscoveryFlag[];
  projects: Project[];
  habitBuildings: HabitBuildingMonument[];
  activeProjectId: string | null;
  retiredSubtaskIds: string[];
  activeFocusSession: ActiveFocusSession | null;
  focusHistory: FocusSession[];
  progressReports: ProgressReport[];
  dailyGoals: DailyGoal[];
  calendar: FocusCalendar;
  decayPolicy: DecayPolicy;
  projectConditions: ProjectCondition[];
  focusIntegrityPolicy: FocusIntegrityPolicy;
  decorationBlueprintResources: DecorationBlueprintResource[];
  decorationRewards: DecorationReward[];
  holidayRewards: HolidayReward[];
  buildingBlueprintResources: BuildingBlueprintResource[];
  worldSettings: WorldSettings;
}

export type DomainCommand =
  | { type: 'ConfigureBirthday'; enabled: boolean; month: number; day: number }
  | { type: 'ObserveBirthday' }
  | { type: 'ConfigureCountdown'; countdown: DateCountdown | null }
  | { type: 'SettleCountdown'; trophy: CountdownTrophy }
  | { type: 'RecordDiscovery'; flag: DiscoveryFlag }
  | { type: 'AddQuickNote'; noteId: string; text: string }
  | { type: 'SetQuickNoteCompleted'; noteId: string; completed: boolean }
  | { type: 'RenameQuickNote'; noteId: string; text: string }
  | { type: 'DeleteQuickNote'; noteId: string }
  | { type: "CreateProject"; projectId: string; title: string; blueprintId: string; importedBlueprint?: ImportedBlueprintV1 | null; subtasks: Array<{ id: string; title: string }> }
  | { type: "CreateHabitProject"; projectId: string; title: string; blueprintId: string; importedBlueprint?: ImportedBlueprintV1 | null; targetRounds: number }
  | { type: "SelectNextHabitBuilding"; projectId?: string; blueprintId: string; importedBlueprint?: ImportedBlueprintV1 | null; targetRounds: number }
  | { type: "SwitchActiveProject"; projectId: string }
  | { type: "RenameProject"; title: string }
  | { type: "DeleteActiveProject"; projectId: string }
  | { type: "DeleteMonument"; buildingId: string; purgeHistory: boolean }
  | { type: "AddSubtask"; subtaskId: string; title: string }
  | { type: "RemoveSubtask"; subtaskId: string }
  | { type: "RenameSubtask"; subtaskId: string; title: string }
  | { type: "ReorderSubtasks"; orderedSubtaskIds: string[] }
  | { type: "StartFocus"; sessionId: string; subtaskId: string | null; plannedDurationMs: number; projectId?: string; marathon?: boolean; deferredSettlement?: true; deadlineAt?: ISOInstant }
  | { type: "CompleteFocus" }
  | { type: "CompleteFocusEarly"; reportId: string }
  | { type: "CancelFocus"; interruptionCategory?: FocusInterruptionCategory | null; interruptionNote?: string }
  | { type: "ConfigureFocusIntegrity"; enabled: boolean; maxEffectiveExcursions: number; excursionThresholdSeconds?: number }
  | { type: "GrantFocusLifecycleExemption" }
  | { type: "RecordFocusBackgrounded"; reason: FocusBackgroundReason }
  | { type: "RecordFocusForegrounded" }
  | { type: "ReportSubtaskProgress"; reportId: string; subtaskId: string; focusSessionIds: string[]; progressBasisPoints: number }
  | {
      type: "ReportMarathonFocus";
      entries: Array<{ reportId: string; projectId: string; subtaskId: string; progressBasisPoints: number; rounds?: number }>;
      habitAllocations: Array<{ projectId: string; rounds: number }>;
      focusSessionIds: string[];
    }
  | { type: "SetDailyGoal"; date: ISODate; targetPomodoros: number }
  | { type: "DisableDailyGoal"; date: ISODate }
  | { type: "ConfigureCalendar"; timeZone: string; restWeekdays: number[] }
  | { type: "EnableDecay"; damagePerMissedPlannedDayBasisPoints: number; gracePlannedDays: number }
  | { type: "DisableDecay" }
  | { type: "AssessDecay" }
  | { type: "ConfigureWorldEnvironment"; environmentStyle: WorldEnvironmentStyle }
  | { type: "ImportDecorationBlueprint"; blueprint: ImportedBlueprintV1 }
  | { type: "ImportBuildingBlueprint"; blueprint: ImportedBlueprintV1 }
  | { type: "RenameBuildingBlueprint"; blueprintId: string; displayName: string }
  | { type: "DeleteBuildingBlueprint"; blueprintId: string };

export type DomainEvent =
  | { type: 'BirthdayConfigured' }
  | { type: 'BirthdayRewardGranted'; year: number; date: string }
  | { type: 'CountdownConfigured' }
  | { type: 'CountdownSettled'; trophyId: string }
  | { type: 'DiscoveryRecorded'; flag: DiscoveryFlag }
  | { type: 'QuickNotesChanged' }
  | { type: "ProjectCreated"; projectId: string }
  | { type: "HabitBuildingSelected"; projectId: string; cycleNumber: number; targetRounds: number }
  | { type: "HabitBuildingProgressed"; projectId: string; completedRounds: number; targetRounds: number }
  | { type: "HabitBuildingCompleted"; projectId: string; buildingId: string; cycleNumber: number }
  | { type: "ProjectPaused"; projectId: string }
  | { type: "ProjectActivated"; projectId: string }
  | { type: "ProjectRenamed"; projectId: string }
  | { type: "ProjectDeleted"; projectId: string }
  | { type: "MonumentDeleted"; buildingId: string; purgeHistory: boolean }
  | { type: "SubtaskAdded"; subtaskId: string }
  | { type: "SubtaskRemoved"; subtaskId: string }
  | { type: "SubtaskRenamed"; subtaskId: string }
  | { type: "SubtasksReordered" }
  | { type: "FocusStarted"; sessionId: string; endsAt: ISOInstant }
  | { type: "FocusCompleted"; sessionId: string }
  | { type: "FocusCompletedEarly"; sessionId: string; subtaskId: string | null; actualDurationMs: number }
  | { type: "FocusInterrupted"; sessionId: string; reason: FocusInterruptionReason; category: FocusInterruptionCategory | null }
  | { type: "FocusIntegrityConfigured"; enabled: boolean; maxEffectiveExcursions: number; excursionThresholdSeconds: number }
  | { type: "FocusLifecycleExemptionGranted"; sessionId: string }
  | { type: "FocusBackgrounded"; sessionId: string; reason: FocusBackgroundReason; backgroundedAt: ISOInstant }
  | { type: "FocusExcursionRecorded"; sessionId: string; effectiveExcursions: number; maxEffectiveExcursions: number }
  | { type: "SubtaskProgressReported"; subtaskId: string; progressBasisPoints: number }
  | { type: "SubtaskStructureLocked" }
  | { type: "ProjectSealedAsMonument"; projectId: string }
  | { type: "DailyGoalSet"; date: ISODate; targetPomodoros: number }
  | { type: "DailyGoalReached"; date: ISODate }
  | { type: "DailyGoalDisabled"; date: ISODate }
  | { type: "CalendarConfigured" }
  | { type: "DecayEnabled" }
  | { type: "DecayDisabled" }
  | { type: "BuildingConditionDecayed"; projectId: string; conditionBasisPoints: number; newlyMissedPlannedDays: number }
  | { type: "BuildingConditionRepaired"; projectId: string; conditionBasisPoints: number }
  | { type: "DecorationBlueprintImported"; resourceId: string }
  | { type: "BuildingBlueprintImported"; resourceId: string }
  | { type: "BuildingBlueprintRenamed"; resourceId: string; displayName: string }
  | { type: "BuildingBlueprintDeleted"; resourceId: string }
  | { type: "WorldEnvironmentConfigured"; environmentStyle: WorldEnvironmentStyle }
  | { type: "DecorationRewardGranted"; date: ISODate; projectId: string; resourceId: string }
  | { type: 'HolidayRewardGranted'; holidayId: import('./holidays.js').HolidayId; year:number; projectId:string };

export type DomainErrorCode =
  | "PROJECT_ALREADY_EXISTS"
  | "PROJECT_NOT_FOUND"
  | "PROJECT_IS_MONUMENT"
  | "PROJECT_DELETE_TARGET_MISMATCH"
  | "INVALID_INPUT"
  | "DUPLICATE_ID"
  | "SUBTASK_NOT_FOUND"
  | "SUBTASK_IN_USE"
  | "SUBTASK_STRUCTURE_LOCKED"
  | "FOCUS_ALREADY_ACTIVE"
  | "FOCUS_NOT_ACTIVE"
  | "FOCUS_NOT_ELAPSED"
  | "FOCUS_ALREADY_ELAPSED"
  | "FOCUS_DEADLINE_PASSED"
  | "PROGRESS_CANNOT_DECREASE"
  | "PROGRESS_REQUIRES_COMPLETED_FOCUS"
  | "FOCUS_ALREADY_REPORTED"
  | "ACTIVE_FOCUS_PREVENTS_SEALING"
  | "ACTIVE_FOCUS_PREVENTS_PROJECT_DELETION"
  | "ACTIVE_FOCUS_PREVENTS_PROJECT_SWITCH"
  | "UNREPORTED_FOCUS_PREVENTS_PROJECT_SWITCH"
  | "HABIT_BUILDING_SELECTION_REQUIRED"
  | "SUBTASK_HAS_HISTORY"
  | "HABIT_ROUNDS_EXCEED_TARGET"
  | "MARATHON_SPLIT_INVALID"
  | "DECAY_DISABLED";

export const FOCUS_INTEGRITY_GRACE_MS = 3_000;

export type CommandResult =
  | { ok: true; state: DomainState; events: DomainEvent[] }
  | { ok: false; state: DomainState; code: DomainErrorCode; message: string };
