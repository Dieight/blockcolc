# QWeather short-lived tokens: local verification

These checks use temporary Ed25519 and HTTPS keys, synthetic accounts and synthetic grid coordinates. They do **not** validate live QWeather entitlement or deploy to production.

1. From the repository root run `npm ci --ignore-scripts`, then `npm --prefix services/cloud test`. The real issuer endpoint checks Ed25519, exact claims and expiration, logged-out denial, no accepted location/body/parameters, retired proxy routes, per-account and global budgets (including restart) and disabled configuration.
2. Run the native Gradle wrapper with `-p apps/native-android :platform-weather:testReleaseUnitTest`. The JVM contract starts two independent loopback TLS peers with different temporary certificates: a Blockcolc signer and a fake QWeather endpoint that verifies the JWT. It exercises consent, session changes, 0.1° coordinates only at the provider, weather/astronomy decoding, refresh, cancellation and provider failure.
3. Optional Android TLS and Compose integration check on an isolated diagnostic package (`com.blockcolc.preview`):
   - Set `JAVA_HOME` to a JDK containing keytool. In this same checkout run `node apps/native-android/tools/start-mock-weather.mjs` and leave it running while testing (defaults to 90 minutes). It binds three loopback ports and writes two **public test certificates** under the Android test build directory. Private keys are transient and never enter the checkout.
   - Assemble/install a diagnostic app and fresh test APK (`:app:assembleDebug :app:assembleDebugAndroidTest -PnativeDiagnostics=true`). The test APK, not the application APK, contains the temporary public CAs.
   - Run `adb -s SERIAL reverse tcp:17819 tcp:17819`, likewise `17820` and `17821`. Endpoints are configured signer, disabled signer and fake QWeather respectively.
   - Run `adb -s SERIAL shell am instrument -w -e mockWeather true -e class com.blockcolc.preview.WeatherJwtLoopbackTest com.blockcolc.preview.test/androidx.test.runner.AndroidJUnitRunner`.
   - Expect one pass: opt-in button, logged-out denial, authenticated HTTPS signing with no location, separate verified provider HTTPS connection, 0.1° requests, synthetic rain/7 days of calendar, bearer refresh and visible fallback. No real GPS or device account is used.
   - Remove only these three test forwards with `adb -s SERIAL reverse --remove tcp:PORT` and stop the fixture. No trust or routing change is made to the production APK.

For a live rollout, validate dedicated provider credentials, limits and entitlements in a separate authorized environment. A build has no dependency on a live issuer or weather credential.
