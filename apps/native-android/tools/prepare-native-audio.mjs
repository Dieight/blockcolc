import {readFile,mkdir,writeFile,copyFile} from 'node:fs/promises';
import {fileURLToPath} from 'node:url';
import path from 'node:path';
import {createHash} from 'node:crypto';
import assert from 'node:assert/strict';

// Bundle shared approved recordings and fingerprint the maintained native audio implementation.
const root=fileURLToPath(new URL('../../../',import.meta.url)),out=path.resolve(process.argv[2]??'');
const allowed=path.join(root,'apps/native-android/platform-audio/build')+path.sep;
assert(out.toLowerCase().startsWith(allowed.toLowerCase()),'Only the module build directory may be generated');
const assets=path.join(out,'audio/assets');
for(const dir of [path.join(assets,'public/audio'),path.join(assets,'licenses')])await mkdir(dir,{recursive:true});
const sources=[];
async function read(name){const data=await readFile(path.join(root,name));sources.push({file:name,sha256:createHash('sha256').update(data).digest('hex')});return data;}
for(const name of ['AmbientAudioService','AmbientPlaybackControl','AmbientPlaybackTiming','AmbientRainMix','AmbientRecordingLoop','AmbientSources']){
  await read(`apps/native-android/platform-audio/src/main/java/com/blockcolc/audio/${name}.java`);
}
for(const name of ['ic_stat_tomato_outline','ic_ambient_pause','ic_ambient_play','ic_ambient_stop']){
  await read(`apps/native-android/platform-audio/src/main/res/drawable/${name}.xml`);
}
for(const name of ['forest-birds','shore-waves','rain-light','rain-heavy']){
  const relative=`apps/web/public/audio/${name}.ogg`;await read(relative);await copyFile(path.join(root,relative),path.join(assets,'public/audio',name+'.ogg'));
}
const license='apps/web/public/licenses/ambient-audio.txt';await read(license);await copyFile(path.join(root,license),path.join(assets,'licenses/ambient-audio.txt'));
await read('apps/native-android/tools/prepare-native-audio.mjs');
await writeFile(path.join(assets,'native-audio-source.json'),JSON.stringify({schema:1,source:'Maintained native Android media player',sources},null,2));
console.log(JSON.stringify({javaSources:6,recordings:4,sourceFiles:sources.length}));
