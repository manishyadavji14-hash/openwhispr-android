# openwhispr-android

Unofficial Android APK builds of [OpenWhispr Mobile](https://github.com/OpenWhispr/openwhispr/tree/main/openwhispr-mobile). This repo is not affiliated with the OpenWhispr team. The source is MIT-licensed.

## Download

| File | App version | Source | Size | SHA-256 |
|---|---|---|---|---|
| [OpenWhispr-1.4.1-build4-android-arm64-unofficial.apk](dist/OpenWhispr-1.4.1-build4-android-arm64-unofficial.apk) | 1.4.1 (versionCode 4) | tag [`v1.12.6`](https://github.com/OpenWhispr/openwhispr/releases/tag/v1.12.6) (`5f6c3ae`) | 68,518,110 bytes | `90f8e610b5901022158841ae4cb9e21f201806cc40fb29c5ecabf2424eb6154a` |

History:
- Build 1 closed right after opening.
- Build 2 added an on-screen crash reporter, which showed the cause: `ColorValue: None of the paths in the resource_paths array resolved to a color resource` (iOS color `systemGreen` used as an SVG stroke).
- Build 3 fixes that crash (change 7 below).
- Build 4 fixes on-device transcription failing with "Invalid WAV file" (change 8 below).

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
7. Build 3: patched React Native's Android `PlatformColor` ([patches/react-native-android-ios-platformcolor.diff](patches/react-native-android-ios-platformcolor.diff)). The app uses iOS semantic colors (`label`, `systemGreen`, `tertiaryLabel`, ...) directly and through NativeWind's `platformColor()`. Android can only resolve `@color/...` resources or `?attr` theme attributes, so an iOS name throws while drawing and kills the app. The patch returns the app's own hex fallback when one is passed, otherwise the iOS light-mode value, otherwise black. Delete `android/app/build/generated/assets` after applying it so Gradle re-bundles the JS.
8. Build 4: on Android the app records AAC `.m4a`, but whisper.rn only reads 16 kHz mono PCM WAV, and the app's converter (`modules/audio-tools`) is iOS-only. Added an Android implementation of `AudioTools.transcodeToWav` ([patches/audio-tools-android/](patches/audio-tools-android/)) using `MediaExtractor`/`MediaCodec` with mono downmix and 16 kHz resampling, and changed `LocalWhisperService.transcribe` to convert non-WAV files on Android before calling Whisper and delete the temp file afterwards ([patches/local-whisper-android-transcode.diff](patches/local-whisper-android-transcode.diff)).
