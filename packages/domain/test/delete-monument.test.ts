import { describe, expect, it } from 'vitest';
import { createInitialState, execute, parseDomainState, type DomainCommand } from '../src/index.js';

function harness() {
  let now = Date.parse('2026-10-01T08:00:00.000Z');
  let state = createInitialState('UTC');
  const run = (command: DomainCommand) => {
    const result = execute(state, command, { now: () => new Date(now) });
    if (!result.ok) throw new Error(`${command.type}: ${result.code} ${result.message}`);
    state = result.state;
    expect(parseDomainState(state)).toEqual(state);
    return result;
  };
  return {
    run,
    exec: (command: DomainCommand) => execute(state, command, { now: () => new Date(now) }),
    state: () => state,
    advance: (ms: number) => { now += ms; },
    setNow: (iso: string) => { now = Date.parse(iso); },
  };
}

const decoBlueprint = {
  schemaVersion: 1 as const,
  id: 'deco-1',
  title: 'Lantern',
  bounds: { minX: 0, maxX: 0, minY: 0, maxY: 0, minZ: 0, maxZ: 0 },
  voxels: [{ x: 0, y: 0, z: 0, materialId: 'stone' as const, stage: 'foundation' as const, buildOrder: 0 }],
};

describe('DeleteMonument', () => {
  it('tier 1 soft-deletes a completed finite monument while keeping focus history and rewards', () => {
    const h = harness();
    h.run({ type: 'ImportDecorationBlueprint', blueprint: decoBlueprint });
    h.run({ type: 'SetDailyGoal', date: '2026-10-01', targetPomodoros: 1 });
    h.run({ type: 'CreateProject', projectId: 'p1', title: 'Tower', blueprintId: 'cottage', subtasks: [{ id: 's1', title: 'Build' }] });
    h.run({ type: 'StartFocus', sessionId: 'f1', subtaskId: 's1', plannedDurationMs: 60_000 });
    h.advance(60_000);
    h.run({ type: 'CompleteFocus' });
    h.run({ type: 'ReportSubtaskProgress', reportId: 'r1', focusSessionIds: ['f1'], subtaskId: 's1', progressBasisPoints: 10000 });

    h.run({ type: 'DeleteMonument', buildingId: 'p1', purgeHistory: false });
    expect(h.state().projects[0]!.status).toBe('deleted');
    expect(h.state().focusHistory).toHaveLength(1);
    expect(h.state().progressReports).toHaveLength(1);
    expect(h.state().decorationRewards).toHaveLength(1);
  });

  it('tier 2 purges exclusive history, cascades rewards, and retains shared marathon sessions', () => {
    const h = harness();
    h.run({ type: 'ImportDecorationBlueprint', blueprint: decoBlueprint });
    h.run({ type: 'SetDailyGoal', date: '2026-10-01', targetPomodoros: 1 });
    h.run({ type: 'CreateProject', projectId: 'p1', title: 'One', blueprintId: 'cottage', subtasks: [{ id: 's1', title: 'Base' }, { id: 's2', title: 'Roof' }] });
    h.run({ type: 'CreateProject', projectId: 'p2', title: 'Two', blueprintId: 'cottage', subtasks: [{ id: 's3', title: 'Walls' }] });
    h.run({ type: 'SwitchActiveProject', projectId: 'p1' });

    h.run({ type: 'StartFocus', sessionId: 'f1', subtaskId: 's1', plannedDurationMs: 60_000 });
    h.advance(60_000);
    h.run({ type: 'CompleteFocus' });
    h.run({ type: 'ReportSubtaskProgress', reportId: 'r1', focusSessionIds: ['f1'], subtaskId: 's1', progressBasisPoints: 10000 });

    h.setNow('2026-10-02T08:00:00.000Z');
    h.run({ type: 'SetDailyGoal', date: '2026-10-02', targetPomodoros: 1 });
    h.run({ type: 'StartFocus', sessionId: 'f2', subtaskId: null, plannedDurationMs: 60_000, marathon: true, deferredSettlement: true });
    h.advance(60_000);
    h.run({ type: 'CompleteFocus' });
    h.run({ type: 'StartFocus', sessionId: 'f3', subtaskId: null, plannedDurationMs: 60_000, marathon: true, deferredSettlement: true });
    h.advance(60_000);
    h.run({ type: 'CompleteFocus' });
    h.run({
      type: 'ReportMarathonFocus',
      focusSessionIds: ['f2', 'f3'],
      entries: [
        { projectId: 'p2', subtaskId: 's3', reportId: 'r2', progressBasisPoints: 5000, rounds: 1 },
        { projectId: 'p1', subtaskId: 's2', reportId: 'r3', progressBasisPoints: 10000, rounds: 1 },
      ],
      habitAllocations: [],
    });

    h.run({ type: 'DeleteMonument', buildingId: 'p1', purgeHistory: true });
    expect(h.state().projects[0]!.status).toBe('deleted');
    expect(h.state().focusHistory.map((item) => item.id)).toEqual(['f2']);
    expect(h.state().progressReports.map((item) => item.id)).toEqual(['r2']);
    expect(h.state().dailyGoals.find((g) => g.date === '2026-10-01')?.reachedAt).toBeNull();
    expect(h.state().dailyGoals.find((g) => g.date === '2026-10-02')?.reachedAt).not.toBeNull();
    expect(h.state().decorationRewards.some((r) => r.date === '2026-10-01')).toBe(false);
    expect(h.state().holidayRewards.some((r) => r.sourceSessionId === 'f1')).toBe(false);
  });

  it('supports tier 1 soft delete and tier 2 splice purge on completed habit buildings', () => {
    const h = harness();
    h.run({ type: 'CreateHabitProject', projectId: 'h1', title: 'Read', blueprintId: 'cottage', targetRounds: 10 });
    for (let i = 1; i <= 10; i++) {
      h.run({ type: 'StartFocus', sessionId: `hf${i}`, subtaskId: null, plannedDurationMs: 60_000 });
      h.advance(60_000);
      h.run({ type: 'CompleteFocus' });
      h.advance(1000);
    }
    const buildingId = h.state().habitBuildings[0]!.id;

    const snapshot = structuredClone(h.state());
    h.run({ type: 'DeleteMonument', buildingId, purgeHistory: false });
    expect(h.state().habitBuildings[0]!.deleted).toBe(true);
    expect(h.state().focusHistory).toHaveLength(10);
    expect(h.exec({ type: 'DeleteMonument', buildingId, purgeHistory: false }).ok).toBe(false);

    const purged = execute(snapshot, { type: 'DeleteMonument', buildingId, purgeHistory: true }, { now: () => new Date('2026-10-01T10:00:00.000Z') });
    expect(purged.ok).toBe(true);
    if (purged.ok) {
      expect(parseDomainState(purged.state)).toEqual(purged.state);
      expect(purged.state.habitBuildings).toHaveLength(0);
      expect(purged.state.focusHistory).toHaveLength(0);
    }
  });
});
