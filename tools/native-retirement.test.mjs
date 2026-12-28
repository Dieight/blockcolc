import { test } from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const root = fileURLToPath(new URL('../', import.meta.url));
const read = name => readFileSync(path.join(root, name), 'utf8');
const json = name => JSON.parse(read(name));
test('native packaging is independent of the retired WebView project', () => {
  assert.equal(existsSync(path.join(root, 'apps/android/package.json')), false);
  assert.equal(existsSync(path.join(root, 'packages/platform-capacitor/package.json')), false);
  for (const name of [
    'gradlew', 'gradlew.bat', 'gradle/wrapper/gradle-wrapper.jar', 'gradle/wrapper/gradle-wrapper.properties',
    'app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml',
    'app/src/main/res/drawable/splash.xml',
    'platform-audio/src/main/java/com/blockcolc/audio/AmbientAudioService.java',
    'platform-weather/src/main/java/com/blockcolc/weather/QWeatherProtocol.java',
    'platform-weather/src/test/java/com/blockcolc/weather/QWeatherProtocolTest.java',
  ]) assert.ok(existsSync(path.join(root, 'apps/native-android', name)), name);
  for (const filename of ['.github/workflows/native-android-ci.yml', '.github/workflows/native-android-release.yml']) {
    const workflow = read(filename);
    assert.match(workflow, /apps\/native-android\/gradlew/);
    assert.doesNotMatch(workflow, /apps\/android\//);
  }
  for (const name of ['app','platform-audio','platform-weather']) {
    assert.doesNotMatch(read(`apps/native-android/${name}/build.gradle`), /\.\.\/android\/android/);
  }
});
test('active npm lock and Web reference contain no real Capacitor runtime', () => {
  assert.ok(!Object.keys(json('package-lock.json').packages).some(key => /capacitor/i.test(key)));
  assert.ok(Object.keys(json('apps/web/package.json').dependencies).includes('@blockcolc/platform-reference'));
  assert.ok(!Object.keys(json('packages/platform-reference/package.json').dependencies).some(key => key.startsWith('@capacitor/')));
});
