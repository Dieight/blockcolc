import { CloudStore } from '../../../services/cloud/src/store.mjs';
import { createCloudServer } from '../../../services/cloud/src/server.mjs';
import { createInitialState, execute } from '../../../services/cloud/build/domain.mjs';
import { splitDomain } from '../../../services/cloud/src/wire.mjs';
import { randomUUID } from 'node:crypto';

const [directory, key, cert] = process.argv.slice(2);
const dayMs = 86_400_000;
const now = Math.floor(Date.now() / dayMs) * dayMs + dayMs / 2;
const store = new CloudStore(directory, { clock: () => now });

async function account(username, name, daily) {
  const login = await store.register({
    username, name, password: `isolated-${username}-password`,
    deviceId: randomUUID(), deviceName: 'Local Android fixture', timeZone: 'UTC'
  });
  const session = store.authenticate(login.token);
  const profile = store.updateAccount(session, {
    friendsEnabled: true, sharing: { status: true, name: true, time: true, daily }
  });
  return { session, profile };
}

const reader = await account('reader', '读者', false);
const river = await account('river', '小河', true);
const hill = await account('hill', '青山', false);
store.invite(river.session, reader.profile.friendCode);
store.relation(reader.session, river.session.user, 'accept');
store.invite(hill.session, reader.profile.friendCode);

let domain = createInitialState();
function command(value, at) {
  const result = execute(domain, value, { now: () => new Date(at) });
  if (!result.ok) throw new Error(JSON.stringify(result.error));
  domain = result.state;
}
command({ type: 'CreateProject', projectId: 'studio', title: '整理书架', blueprintId: 'builtin-timber-house',
  subtasks: [{ id: 'books', title: '分类图书' }] }, now - 5 * dayMs);
for (const [id, start, minutes] of [
  ['yesterday', now - 2 * dayMs, 25], ['today', now - 20 * 60_000, 7]
]) {
  command({ type: 'StartFocus', projectId: 'studio', subtaskId: 'books', sessionId: id,
    plannedDurationMs: minutes * 60_000 }, start);
  command({ type: 'CompleteFocus' }, start + minutes * 60_000);
}
const { generation } = store.claim(river.session, { generation: 0 });
const { entries } = splitDomain(domain);
store.commit(river.session, {
  requestId: randomUUID(), epoch: store.head(river.session.user).epoch, execution: generation,
  changes: Object.entries(entries).map(([key, canonical]) => ({ key, before: null, canonical }))
});
const history = store.friendHistory(reader.session, river.session.user);
if (history.days.length !== 2 || history.days[0].actualFocusMs !== 420_000 ||
    history.days.reduce((total, day) => total + day.actualFocusMs, 0) !== 1_920_000) {
  throw new Error('Unexpected shared focus history');
}

const server = createCloudServer(store, { tls: { key, cert } });
server.listen(0, '127.0.0.1', () => console.log(server.address().port));
