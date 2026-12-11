# Weather relay: repeatable checks without a provider account

These checks use only synthetic coordinates, throwaway SQLite accounts and a local fake upstream. They do **not** validate live provider entitlement or deploy anything.

1. From the repository root: `npm ci --ignore-scripts`, then `npm --prefix services/cloud test`. The weather HTTP checks cover register/login, guest denial, a disabled gateway, fixed routes, cache/single-flight, rate and persistent daily budgets, and failed-provider fallback.
2. Run the usual native Gradle wrapper with `-p apps/native-android :platform-weather:testReleaseUnitTest`. The Android JVM contract starts a temporary real service and fake provider; no GPS, real accounts or production network. It checks new consent, no-identity and no-coordinates-before-capability rules, weather/astronomy decoding, cancellation, cache and fallback.
3. Optional Android screen + TLS run on an **isolated diagnostic** package (`com.blockcolc.preview`) with its instrumentation APK:
   - Set `JAVA_HOME` to a JDK with keytool. In this same checkout leave `node apps/native-android/tools/start-mock-weather.mjs` running. It binds only loopback and writes a fresh **public test certificate** under the Android test build directory. Default expiration: 90 minutes. Never place a private key there.
   - While the fixture is up, assemble/install the diagnostic app and **fresh** Android test APK using the project's normal settings (`:app:assembleDebug :app:assembleDebugAndroidTest`, with `-PnativeDiagnostics=true` where used locally). The test APK, not the application APK, contains the temporary public CA.
   - `adb -s SERIAL reverse tcp:17819 tcp:17819` and `adb -s SERIAL reverse tcp:17820 tcp:17820`. Run `adb -s SERIAL shell am instrument -w -e mockWeather true -e class com.blockcolc.preview.WeatherRelayLoopbackTest com.blockcolc.preview.test/androidx.test.runner.AndroidJUnitRunner`.
   - Expect one passed test: the Compose opt-in button, guest no-request path, real test login, exact production TLS transport with the test-context trust anchor, disabled no-location probe, synthetic rain and seven-day calendar, and visible offline fallback. No device GPS or device account is used.
   - Remove only the two test forwards (`adb -s SERIAL reverse --remove tcp:17819`, likewise 17820), then stop the fixture. Keep the public certificate in test artifacts only; production TLS and trust roots are not changed.

For a real rollout, configure and validate the server separately before declaring live weather available. The new app should still ship and run without a weather key in its build environment.
