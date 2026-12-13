# openwhispr-android

Unofficial Android APK builds of [OpenWhispr Mobile](https://github.com/OpenWhispr/openwhispr/tree/main/openwhispr-mobile). This repo is not affiliated with the OpenWhispr team. The source is MIT-licensed.

## Download

| File | App version | Source | Size | SHA-256 |
|---|---|---|---|---|
| [OpenWhispr-1.4.1-build2-android-arm64-unofficial.apk](dist/OpenWhispr-1.4.1-build2-android-arm64-unofficial.apk) | 1.4.1 (versionCode 2) | tag [`v1.12.6`](https://github.com/OpenWhispr/openwhispr/releases/tag/v1.12.6) (`5f6c3ae`) | 68,513,682 bytes | `d483ba2b3e6dc5781752da9fd1e23343ae6f85367b9a85bd70408396e10c6760` |

Build 1 (versionCode 1) closed immediately after opening. Build 2 adds an on-screen crash reporter to find the cause, and disables OTA updates (see below).

- Android 7.0+ (minSdk 24, targetSdk 36), arm64-v8a only.
- App ID `io.github.manishyadavji14hash.openwhispr`, so it installs alongside any future official app.
- Signing certificate SHA-256: `557e2da9d92859ab78ab10706d1d94a0078ec2d684cc1eb32872ee0b41a20301`

## Limitations

Upstream treats Android as unvalidated (see [issue #459](https://github.com/OpenWhispr/openwhispr/issues/459)). Based on the upstream README:

- The system-wide dictation keyboard is iOS-only.
- Bring Your Own Key (own OpenAI/Groq keys) is not enabled on Android.
- The licensed Yowza brand font isn't included; the app falls back to Space Grotesk.
- Optional integrations (Sentry, AppsFlyer, Superwall, RevenueCat, Google Calendar) have no keys and stay disabled.

## How it was built

From `openwhispr-mobile/` at tag `v1.12.6`, with Node 24, JDK 17 and Android SDK 36:

```bash
cp .env.example .env.local
npm ci
OPENWHISPR_APP_ENV=production OPENWHISPR_ANDROID_PACKAGE=io.github.manishyadavji14hash.openwhispr \
  npx expo prebuild --platform android --no-install --clean
```

Changes made after prebuild so the release build compiles:

1. `android/build.gradle`: set `ext.kotlin_stdlib_version = '2.2.10'`. `react-native-appsflyer` 7.0.2 otherwise pulls `kotlin-stdlib` 2.4.10, which the project's Kotlin 2.2 compiler can't read.
2. `android/app/src/main/AndroidManifest.xml`: add `tools:replace="android:fullBackupContent,android:dataExtractionRules"` to `<application>`, keeping the app's secure-store backup rules over AppsFlyer's.
3. `android/gradle.properties`: `reactNativeArchitectures=arm64-v8a`, `expo.useLegacyPackaging=true` (compresses native libs, 139 MB → 68.5 MB), larger Gradle heap.
4. `android/app/build.gradle`: release builds use a dedicated signing key instead of the debug key. The key is not stored in this repo.
5. Build 2: `expo.modules.updates.ENABLED=false`, so the app never downloads OpenWhispr's official over-the-air JS updates, which target their own native build.
6. Build 2: added `CrashReporter.kt` and `CrashActivity.kt` (running in a separate `:crash` process). Uncaught Kotlin/JS exceptions, and native crashes detected on the next launch via `ApplicationExitInfo`, open a screen with the stack trace, device info and recent app log, plus Copy and Share buttons.

Then `./gradlew assembleRelease`.
