import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import {fileURLToPath} from 'node:url';

const root=path.resolve(path.dirname(fileURLToPath(import.meta.url)),'..');
const output=path.resolve(process.argv[2]??'');
const generated=path.join(root,'platform-weather','build','generated');
if(output!==generated&&!output.startsWith(generated+path.sep))throw new Error('Weather output must stay in its generated directory');
const repo=path.resolve(root,'../..');
const sources=[];
function load(relative){const data=fs.readFileSync(path.join(repo,relative));sources.push({path:relative,sha256:crypto.createHash('sha256').update(data).digest('hex')});return data.toString('utf8').replace(/\r\n/g,'\n');}
// The verified Java protocol/calendar and their tests now live in this module.
for(const name of ['QWeatherProtocol','QWeatherAstronomy']){
  load(`apps/native-android/platform-weather/src/main/java/com/blockcolc/weather/${name}.java`);
  load(`apps/native-android/platform-weather/src/test/java/com/blockcolc/weather/${name}Test.java`);
}
load('apps/native-android/tools/prepare-native-weather.mjs');
const receipt=path.join(output,'weather/assets/native-weather-source.json');
fs.mkdirSync(path.dirname(receipt),{recursive:true});
fs.writeFileSync(receipt,JSON.stringify({schema:1,kind:'Native Java protocol and calendar; no bridge runtime or credentials',sources},null,2)+'\n');
