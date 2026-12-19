import { describe, expect, it } from 'vitest';
import { createInitialState, execute, parseDomainState } from '../src/index.js';

const clock = { now: () => new Date('2026-12-19T00:00:00.000Z') };

describe('countdown, stage trophies and discovery flags', () => {
  it('migrates schema 15 without rewriting existing facts', () => {
    const state = createInitialState('Asia/Shanghai');
    const { countdown: _c, countdownTrophies: _t, discoveryFlags: _d, ...old } = state;
    expect(parseDomainState({ ...old, schemaVersion: 15 })).toEqual(state);
    expect(() => parseDomainState({ ...old, schemaVersion: 15, countdown: null })).toThrow();
  });

  it('configures, settles into a trophy, clears matching countdown and records idempotent discoveries', () => {
    let state = createInitialState('Asia/Shanghai');
    const cd = { id: 'exam-2026', title: ' 考研冲刺 ', targetDate: '2026-12-20', createdDate: '2026-11-01' };
    const configured = execute(state, { type: 'ConfigureCountdown', countdown: cd }, clock);
    expect(configured.ok).toBe(true);
    state = configured.state;
    expect(state.countdown).toEqual({ ...cd, title: '考研冲刺' });
    expect(parseDomainState(state)).toEqual(state);

    const egg = execute(state, { type: 'RecordDiscovery', flag: 'egg-brand-sprout' }, clock);
    expect(egg.ok && egg.events).toEqual([{ type: 'DiscoveryRecorded', flag: 'egg-brand-sprout' }]);
    const repeat = execute(egg.state, { type: 'RecordDiscovery', flag: 'egg-brand-sprout' }, clock);
    expect(repeat.state).toBe(egg.state);
    expect(execute(egg.state, { type: 'RecordDiscovery', flag: 'bad' as any }, clock).ok).toBe(false);
    state = egg.state;

    const trophy = {
      id: 'exam-2026',
      title: '考研冲刺',
      startDate: '2026-11-01',
      endDate: '2026-12-20',
      settledAt: '2026-12-19T00:00:00.000Z',
      tier: 'gold' as const,
      durationMs: 25 * 60 * 60 * 1000,
      completedRounds: 42,
      activeDays: 20,
      goalDays: 12,
      buildingsCount: 2,
      habitBuildingsCount: 1,
      longestDayDate: '2026-12-01',
      longestDayMs: 3 * 60 * 60 * 1000,
      highlights: ['高数笔记', '晨读'],
    };
    const settled = execute(state, { type: 'SettleCountdown', trophy }, clock);
    expect(settled.ok && settled.events).toEqual([{ type: 'CountdownSettled', trophyId: 'exam-2026' }]);
    expect(settled.state.countdown).toBeNull();
    expect(settled.state.countdownTrophies).toEqual([trophy]);
    expect(parseDomainState(settled.state)).toEqual(settled.state);
    expect(execute(settled.state, { type: 'SettleCountdown', trophy }, clock).ok).toBe(false);
  });
});
