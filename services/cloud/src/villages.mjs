import { projectProgressBasisPoints, publicBlueprints } from '../build/domain.mjs';
import { fail } from './wire.mjs';

const allowed = new Map(publicBlueprints);
const perBuilder = 150 * 60000;
const noGrant = { visit: 0, build: 0, started: 0 };

/** Per-friend grants live outside backups. A restore cannot resurrect an old
 * invitation. Neither integrations nor public boards call this projection. */
export class Villages {
  constructor(store) {
    this.store = store;
    this.db = store.db;
    this.db.exec(`CREATE TABLE IF NOT EXISTS village_grants(
      user TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
      peer TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
      visit INTEGER NOT NULL, build INTEGER NOT NULL, started INTEGER NOT NULL,
      PRIMARY KEY(user,peer))`);
    this.readGrant = this.db.prepare('SELECT visit,build,started FROM village_grants WHERE user=? AND peer=?');
    this.creditCache = new Map();
    this.extended = new Map();
  }

  // 3.2 validates exact field sets. Only require the newer reader for accounts
  // which actually saved a plan or a note, never just because they tried Beta.
  usesExtensions(user) {
    const { epoch, revision } = this.store.head(user);
    const cached = this.extended.get(user);
    if (cached?.epoch === epoch && cached.revision === revision) return cached.used;
    const used = !!this.db.prepare(`SELECT 1 FROM sync_entries
        WHERE user=? AND key='$/worldSettings' AND json_type(canonical,'$.villagePlan') IS NOT NULL
        UNION ALL SELECT 1 FROM sync_entries
        WHERE user=? AND key GLOB 'focusHistory/*' AND json_type(canonical,'$.value.nextStep') IS NOT NULL
        LIMIT 1`).get(user,user);
    if (this.extended.size >= 512) this.extended.delete(this.extended.keys().next().value);
    this.extended.set(user, { epoch, revision, used });
    return used;
  }

  revoke(user, peer) {
    if (peer) this.db.prepare('DELETE FROM village_grants WHERE (user=? AND peer=?) OR (user=? AND peer=?)')
      .run(user, peer, peer, user);
    else this.db.prepare('DELETE FROM village_grants WHERE user=? OR peer=?').run(user, user);
    this.creditCache.clear();
  }

  authorize(session, peer) {
    this.store.assertSession(session);
    fail(typeof peer === 'string' && /^[a-f0-9-]{36}$/.test(peer) && session.user !== peer);
    const [a, b] = this.store.social.pair(session.user, peer);
    fail(this.db.prepare("SELECT 1 FROM friends WHERE a=? AND b=? AND status='accepted'").get(a, b) &&
      this.store.account(a).friendsEnabled && this.store.account(b).friendsEnabled &&
      !this.db.prepare('SELECT 1 FROM external_sources WHERE user=?').get(peer), 'FRIEND_NOT_FOUND', 404);
  }

  configure(session, input) {
    const { id, visit, build } = input;
    this.authorize(session, id);
    fail(typeof visit === 'boolean' && typeof build === 'boolean');
    const last = this.readGrant.get(session.user, id);
    const started = build ? last?.build ? last.started : this.store.clock() : 0;
    this.db.prepare(`INSERT INTO village_grants VALUES(?,?,?,?,?)
      ON CONFLICT(user,peer) DO UPDATE SET visit=excluded.visit,build=excluded.build,started=excluded.started`)
      .run(session.user, id, Number(visit), Number(build), started);
    return this.summary(session.user, id);
  }

  // Only new completed focus counts. Re-reading an entry, re-reporting it or
  // syncing another device never increments a counter. Cap each side equally.
  contribution(user, since) {
    const revision = this.store.sync.packageHeads(user).focus.hash;
    const key = user + '/' + since;
    const cached = this.creditCache.get(key);
    if (cached?.revision === revision) return cached.value;
    let ms = 0;
    for (const row of this.db.prepare("SELECT canonical FROM sync_entries WHERE user=? AND key GLOB 'focusHistory/*'").iterate(user)) {
      const { value } = JSON.parse(row.canonical);
      if ((value.status === 'completed' || value.status === 'completed-early') && Date.parse(value.startedAt) >= since &&
          Date.parse(value.completedAt) <= this.store.clock() + 60000) {
        ms += value.actualDurationMs;
        if (ms >= perBuilder) break;
      }
    }
    const value = Math.min(5000, Math.floor(ms * 5000 / perBuilder));
    if (this.creditCache.size >= 512) this.creditCache.delete(this.creditCache.keys().next().value);
    this.creditCache.set(key, { revision, value });
    return value;
  }

  summary(user, peer) {
    const mine = this.readGrant.get(user, peer) ?? noGrant;
    const other = this.readGrant.get(peer, user) ?? noGrant;
    const out = { visit: !!mine.visit, canVisit: !!other.visit, build: !!mine.build, invited: !!other.build };
    if (mine.build && other.build) {
      const since = Math.max(mine.started, other.started);
      out.progress = this.contribution(user, since) + this.contribution(peer, since);
    }
    return out;
  }

  snapshot(session, peer, {sandbox = true} = {}) {
    this.authorize(session, peer);
    fail(this.readGrant.get(peer, session.user)?.visit, 'VILLAGE_PRIVATE', 403);
    const settings = this.db.prepare("SELECT canonical FROM sync_entries WHERE user=? AND key='$/worldSettings'").get(peer);
    if (!settings) return { environment: 'ocean-island', plots: [] };
    const world = JSON.parse(settings.canonical);
    const pins = new Map((world.villagePlan?.sites ?? []).map(row => [row.index, row.site]));
    const plots = [];
    const query = this.db.prepare(`SELECT key,canonical FROM sync_entries WHERE user=?
      AND key GLOB 'projects/*'
      UNION ALL SELECT key,canonical FROM sync_entries WHERE user=? AND key GLOB 'habitBuildings/*'`);
    for (const row of query.iterate(peer,peer)) {
      const { value } = JSON.parse(row.canonical);
      if (value.status === 'deleted' || value.deleted === true || value.habit?.awaitingNextBuilding) continue;
      // Send catalog identifiers only. Custom files, unknown IDs, project names,
      // journal, task ids, reservation labels and timestamps never cross accounts.
      const expected = allowed.get(value.blueprintId);
      const blueprint = (expected === null ? value.importedBlueprint == null :
        expected !== undefined && value.importedBlueprint?.$asset === expected) ? value.blueprintId : null;
      const pin = pins.get(value.settlementIndex);
      plots.push({
        index: value.settlementIndex,
        blueprint, progress: row.key.startsWith('habitBuildings/') ? 10000 : projectProgressBasisPoints(value),
        ...(pin ? { site: { x: pin.x, z: pin.z, turns: pin.turns, ...(sandbox && pin.elevation ? { elevation: pin.elevation } : {}) } } : {}),
      });
    }
    plots.sort((a, b) => a.index - b.index);
    return { environment: world.environmentStyle, plots };
  }
}
