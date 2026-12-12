// Diagnostic-only throwaway JWT issuer + QWeather verifier, on independent HTTPS loopback peers.
import {fileURLToPath} from 'node:url';
await import('../../../services/cloud/tools/build.mjs');
const {localWeatherFixture,fixtureTls}=await import('../../../services/cloud/test/fixtures/weather-local.mjs');
const dest=fileURLToPath(new URL('../app/build/generated/mock-weather-test-assets/',import.meta.url));
const tls=fixtureTls(dest);
let fixture;
try{
  fixture=await localWeatherFixture({tls,port:17819,offPort:17820,providerPort:17821});
  console.log('Weather JWT fixtures ready. Forward TCP 17819, 17820 and 17821; two public CA files ready for assembleDebugAndroidTest.');
  const wait=Math.min(2*3600000,Math.max(1000,Number(process.argv[2])||90*60000));
  await new Promise(resolve=>{const timer=setTimeout(resolve,wait);for(const event of ['SIGINT','SIGTERM'])process.once(event,()=>{clearTimeout(timer);resolve()})});
}finally{
  await fixture?.close();tls.close();
}
