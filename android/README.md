# OpenCode for Android

The OpenCode app for Android, in Kotlin with Jetpack Compose and Material 3
Expressive. The iOS app is the spec: same features, flows, copy and server contract, with
Android-native visuals. Contributor and agent rules are in [AGENTS.md](AGENTS.md); parity with
iOS is tracked file by file in [docs/parity](docs/parity/README.md).

## Contributing

We don't accept pull requests from outside contributors. Open an
[issue](https://github.com/anomalyco/opencode-mobile/issues) instead: our agent triages every
issue automatically and the team picks up the work.

## Try it on Android

**From Google Play (Anomaly team):** open
https://play.google.com/apps/internaltest/4698009188042349382 with your @anoma.ly Google
account, tap **Become a tester**, then install OpenCode from Play. Every release (an `android/v*` GitHub
Release) arrives as a Play update. Details in [docs/releasing.md](docs/releasing.md).

**Sideload instead:** every release has an APK on its
[GitHub release](https://github.com/anomalyco/opencode-mobile/releases/latest). It runs on
Android 13 or newer.

1. On your phone, open
   [opencode-android.apk](https://github.com/anomalyco/opencode-mobile/releases/latest/download/opencode-android.apk).
2. Open the downloaded file. Android asks to allow installing apps from your browser: tap
   **Settings**, turn on **Allow from this source**, then go back and tap **Install**.
3. Open **OpenCode** and pair with your computer: run `opencode pair --remote` there (works from
   any network) or type `/pair` in OpenCode, then scan the code. **Enter a Server Manually**
   works too.

To update, install a newer release's APK over it. The APK and the Google Play build are signed
with different keys, so to switch from one to the other, uninstall first.

To install from a computer instead: `adb install -r opencode-android.apk`.

Every push to `dev` that changes `android/` also publishes a debug build as the rolling
[`android/dev-latest` pre-release](https://github.com/anomalyco/opencode-mobile/releases/tag/android/dev-latest).
It installs beside the release app, and its version (Settings, at the bottom) ends with the
commit it was built from (for example `0.1.0-6be3053`). Each one is signed with a new debug key,
so uninstall the previous debug build before installing the next.

## Build

```sh
scripts/check.sh                 # assemble, lint and unit tests for every module (what CI runs)
./gradlew :app:assembleDebug     # app/build/outputs/apk/debug/app-debug.apk
```

Needs JDK 17 and the Android SDK with platform 37.

## MYOC GitHub cloud builds and update policy

The CI build runs without a local SDK. Use a local Android SDK for emulator checks,
offline signing and verification of the final package.

The cloud flow on the MYOC `main` branch (the push target for this checkout) is:

1. **Merge into `main` before pushing.** All changes must be merged into the `main` branch
   before pushing to `origin`; then push `main`. An ordinary `main` push does not trigger
   `ci.yml` automatically and does not build or release an Android APK.
2. **Full CI quality gate.** Manually dispatch `.github/workflows/ci.yml`
   (`workflow_dispatch`) for the target commit. It runs the full Android gate via
   `scripts/check.sh`: translations, `assembleDebug`, `lintDebug` and `testDebugUnitTest`
   for every module, including `:core:testDebugUnitTest`. A manual `ci.yml` run also checks
   `relay/` and does not publish the `android/dev-latest` pre-release (that runs only for a
   `push` to `dev`).
3. **Unsigned MYOC APK.** After the CI gate passes, manually dispatch
   `.github/workflows/myoc-android.yml` for the same commit with the default
   `publish_release = false` and an empty `version`. It derives
   `0.0.1-dev.<7-character short SHA>` and runs translations, the `settings`, `drawer` and
   `app` unit tests, `settings` lint and `:app:assembleRelease`. It uploads
   `MYOC-V<version>-Android-unsigned.apk` as artifact `MYOC-Android-unsigned` (retained 5
   days). It does **not** run `:core:testDebugUnitTest` and does not publish a release.
4. **Gitea distribution.** For the 0.0.3 reissue and later, dispatch the same workflow
   with the stable version and `publish_release = false`. Sign the APK offline and follow
   [the Gitea release procedure](docs/releasing.md#myoc-gitea-distribution). Settings
   reads `newbie/myoc-android` on `git.qyhhh.top`. Install the reissue over build 9 once.
5. **Legacy GitHub releases.** This is a separate authorization. Dispatch
   `myoc-android.yml` on `refs/heads/main` with `publish_release = true` and an increasing
   `X.Y.Z` version, or push a `vX.Y.Z`, `VX.Y.Z` or `android/vX.Y.Z` tag. The protected
   `myoc-release` environment signs with the existing keystore, verifies the certificate
   SHA-256 fingerprint, and publishes `MYOC-V<version>-Android.apk` with its `.sha256` to
   GitHub Releases for older clients. Do not change the workflows' signing or trigger
   policy without approval.

## License

OpenCode Android is licensed under the [MIT License](../LICENSE).
