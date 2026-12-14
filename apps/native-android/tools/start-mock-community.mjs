// Test APK only. Start this before assembleDebugAndroidTest, then on the same
// emulator: adb reverse tcp:17823 tcp:17823. Pass -e mockCommunity true to
// CommunityRoundTripTest. For CloudSyncProgressLoopbackTest add --sync-progress
// here and -e mockSyncProgress true to the runner. Keep the server running.
import {once} from 'node:events';
import {existsSync, mkdtempSync, rmSync} from 'node:fs';
import {createServer} from 'node:https';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {fileURLToPath} from 'node:url';
import {withSyncProgressControl} from './sync-progress-loopback.mjs';

await import('../../../services/cloud/tools/build.mjs');
const {fixtureTls} = await import('../../../services/cloud/test/fixtures/weather-local.mjs');
const {CloudStore} = await import('../../../services/cloud/src/store.mjs');
const {createCloudHandler} = await import('../../../services/cloud/src/server.mjs');
const assets = fileURLToPath(new URL('../app/build/generated/mock-weather-test-assets/', import.meta.url));
if (['blockcolc-cloud-ca.pem', 'qweather-loopback-ca.pem'].some(name => existsSync(join(assets, name))))
  throw new Error('Another mock TLS fixture owns this test output.');

const dir = mkdtempSync(join(tmpdir(), 'community-native-fixture-'));
let tls, store, server;
try {
  tls = fixtureTls(assets);
  store = new CloudStore(dir);
  const cloud = createCloudHandler(store);
  const handler = process.argv.includes('--sync-progress') ? withSyncProgressControl(cloud) : cloud;
  server = createServer(tls.cloud.options, (req, res) => {
    if (req.method === 'GET' && req.url === '/v1/test/presence') {
      res.writeHead(200, {'Content-Type':'application/json', 'Cache-Control':'no-store'});
      return res.end(JSON.stringify({localOnly:true, fixture:'community-v1'}));
    }
    // Record the authorization boundary without printing account IDs or credentials.
    if (req.url.startsWith('/v1/friends/village'))
      res.once('finish', () => console.log('Village', req.method, res.statusCode));
    return handler(req, res);
  });
  server.listen(17823, '127.0.0.1');
  await once(server, 'listening');
  console.log('Community fixture ready. Use test-only CA, adb reverse tcp:17823 tcp:17823 and -e mockCommunity true. Press Enter to stop.');
  await new Promise(resolve => {
    const timer = setTimeout(resolve, 30*60*1000);
    const done = () => { clearTimeout(timer); process.stdin.pause(); resolve(); };
    for (const event of ['SIGINT','SIGTERM']) process.once(event, done);
    process.stdin.once('data', done);
  });
} finally {
  server?.closeAllConnections();
  server?.close();
  store?.close();
  tls?.close();
  rmSync(dir, {recursive:true, force:true});
}
