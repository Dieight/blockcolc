// Diagnostic fixture only. No production endpoints, real credentials, signing keys, or device location.
import {execFileSync} from 'node:child_process';
import {randomBytes} from 'node:crypto';
import {mkdirSync,mkdtempSync,readFileSync,rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {fileURLToPath} from 'node:url';
await import('../../../services/cloud/tools/build.mjs');
const {localWeatherFixture}=await import('../../../services/cloud/test/fixtures/weather-local.mjs');
const dir=mkdtempSync(join(tmpdir(),'blockcolc-device-weather-'));
const dest=fileURLToPath(new URL('../app/build/generated/mock-weather-test-assets/',import.meta.url));
const cert=join(dest,'blockcolc-cloud-ca.pem'),pfx=join(dir,'fixture.p12'),pass=randomBytes(24).toString('hex');
let fixture;
try{
  mkdirSync(dest,{recursive:true});
  const kt=process.env.JAVA_HOME?join(process.env.JAVA_HOME,'bin',process.platform==='win32'?'keytool.exe':'keytool'):'keytool';
  const quiet={stdio:['ignore','ignore','pipe']};
  execFileSync(kt,['-genkeypair','-alias','mock','-dname','CN=localhost','-keyalg','RSA','-keysize','2048','-validity','2',
    '-ext','SAN=IP:127.0.0.1,DNS:localhost','-ext','BC=ca:true','-storetype','PKCS12','-keystore',pfx,'-storepass',pass],quiet);
  execFileSync(kt,['-exportcert','-rfc','-alias','mock','-keystore',pfx,'-storepass',pass,'-file',cert],quiet);
  fixture=await localWeatherFixture({tls:{pfx:readFileSync(pfx),passphrase:pass,minVersion:'TLSv1.2'},port:17819,offPort:17820});
  console.log('Weather test fixture ready. Forward TCP 17819 and 17820; public test CA is ready for assembleDebugAndroidTest.');
  const wait=Math.min(2*3600000,Math.max(1000,Number(process.argv[2])||90*60000));
  await new Promise(resolve=>{const timer=setTimeout(resolve,wait);for(const event of ['SIGINT','SIGTERM'])process.once(event,()=>{clearTimeout(timer);resolve()})});
}finally{
  await fixture?.close();rmSync(cert,{force:true});rmSync(dir,{recursive:true,force:true});
}
