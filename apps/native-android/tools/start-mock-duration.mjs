// Diagnostic runner. Like start-mock-weather, package only an ephemeral *public*
// test certificate in androidTest. Never use a production store or CA.
import {fileURLToPath} from 'node:url';
import {once} from 'node:events';
import {createServer} from 'node:https';
import {existsSync, mkdtempSync,rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';

await import('../../../services/cloud/tools/build.mjs');
const {fixtureTls}=await import('../../../services/cloud/test/fixtures/weather-local.mjs');
const {CloudStore}=await import('../../../services/cloud/src/store.mjs');
const {createCloudHandler}=await import('../../../services/cloud/src/server.mjs');
const {durationPath,durationEnvelope}=await import('../../../services/cloud/src/duration-construction.mjs');
const {canonical,sha}=await import('../../../services/cloud/src/wire.mjs');
const dest=fileURLToPath(new URL('../app/build/generated/mock-weather-test-assets/',import.meta.url));
if (existsSync(join(dest,'blockcolc-cloud-ca.pem')) || existsSync(join(dest,'qweather-loopback-ca.pem')))
  throw new Error('Another mock TLS fixture owns this test output.');
const tls=fixtureTls(dest);
const dir=mkdtempSync(join(tmpdir(),'duration-native-fixture-'));
const store=new CloudStore(dir);
const handler=createCloudHandler(store);
let served=0;
const server=createServer(tls.cloud.options,(req,res)=>{
  if(req.url===durationPath) res.once('finish',()=>{
    if(res.statusCode!==200) return;
    console.log('Verified authenticated projection read',++served);
    if(served!==1) return;
    // AFTER the first login has completed, simulate a separate operator's
    // settlement on the only fixture user, with no change to workspace heads.
    const rows=store.db.prepare('SELECT user,epoch FROM heads').all();
    if(rows.length!==1) throw new Error('Expected a single fixture user');
    const {user,epoch}=rows[0];
    const projection={traceable:false,totalMs:27001000,rows:1,untrustedMs:0,untrustedRows:0,
      balances:[{roundMs:2700000,targetRounds:10,totalMs:27001000}],
      buildings:[{id:sha('fixture'),asset:null,blueprintId:'builtin-small-workshop',policy:0}]};
    const {digest}=durationEnvelope(user,epoch,1,projection);
    store.db.prepare('INSERT INTO duration_construction_v1(user,epoch,revision,ledger,projection,digest) VALUES(?,?,?,?,?,?)')
      .run(user,epoch,1,'test only',canonical(projection),digest);
  });
  return handler(req,res);
});
try{
  server.listen(17822,'127.0.0.1');await once(server,'listening');
  console.log('Duration fixture ready. Build debug androidTest, adb reverse tcp:17822 tcp:17822, run DurationConstructionLoopbackTest with -e mockDuration true.');
  await new Promise(resolve=>{
    const timer=setTimeout(resolve,15*60*1000);
    const done=()=>{clearTimeout(timer);process.stdin.pause();resolve()};
    for(const event of ['SIGINT','SIGTERM']) process.once(event,done);
    process.stdin.once('data',done);
  });
}finally{
  server.closeAllConnections();server.close();store.close();tls.close();
  rmSync(dir,{recursive:true,force:true});
}
