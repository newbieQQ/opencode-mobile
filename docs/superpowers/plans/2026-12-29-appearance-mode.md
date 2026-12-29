# MYOC Android Appearance Mode Implementation Plan

**Goal**  Offer Native and Islands side by side in Android Settings → Appearance, independently of the palette and light or dark appearance.

**Architecture**  Use separate shared preferences for `AppearanceMode`, `AppTheme` and `AppearanceColorScheme`. Compose reads the mode at the window root and nested themes inherit it. The drawer and its reducer must agree on the active mode.

**Tech stack**  Kotlin, Jetpack Compose, SharedStore, JUnit and Robolectric.

**Spec**  The requested mobile Appearance screen has two segmented controls, then the existing Theme and Language rows. Keep the blue-grey palette available as MYOC in both modes. Existing Islands users retain that palette and layout. Other saved palettes retain Native. New installations keep Islands and follow the system for light or dark appearance.

## Global constraints

Limit changes to Android. Use `SettingsSegmentedControl` with its 48 dp touch targets, TalkBack selection and existing motion. Keep `appearance-color-scheme` and the language flow unchanged. Preserve all translations and existing palette contrast checks.

## Review focus

- A fresh install can change its palette and restart in Islands.
- A saved legacy palette opens in Native and remains selectable in Islands.
- An explicit mode survives later launches and repeated selections stay quiet.
- Changing the palette keeps the drawer’s project scope. Changing mode clears it through either settings action path.
- Search for `islands`, `孤岛` or `孤島` returns no palettes. The localized mode labels still appear.

### Task 1 — Separate appearance choices across the Android app

Work under `android/`. The package roots are `core/src/main/kotlin/ai/opencode/core/ui`, `app/src/main/kotlin/ai/opencode/app` and `feature/{settings,drawer}/src/main/kotlin/ai/opencode/feature/{settings,drawer}`. Use their matching `src/test` packages.

- [x] Exercise `themesMatching` in settings `ThemePaletteTests.kt` and confirm `assertTrue(themesMatching("islands").isEmpty())` fails on the old picker.
- [x] In the three existing `ThemePaletteTests.kt` suites and `AppFeatureTestsMigrations.kt`, cover the five cases above. Verify both keys after reload using `SharedStore` and the startup migration.
- [x] In `AppTheme.kt`, `BrandPalette.kt`, `OpenCodeColors.kt`, `OpenCodeSurfaces.kt` and `ThemeSharedKeys.kt`, separate `AppearanceMode.Native` and `AppearanceMode.Islands` from `AppTheme.Myoc` (`myoc`). Persist `appearance-mode` and `appearance-palette`. Call `splitLegacyAppearance` from `OpenCodeApplication.startUp()` after storage is available. Widgets and share activities can read the palette before Home opens.
- [x] Update `OpenCodeTheme.kt`, `OpenCodeShapes.kt`, `TestIsolationGuard.kt`, `HomeSettingsFeature.kt` and `AppearanceSettingsView.kt`. Expose `AppearanceModeChanged(mode: AppearanceMode)` and independent mode and scheme controls. Update `core` and `feature/settings` resources across locales.
- [x] Use the new mode in `HomeFeatureDrawer.kt`, `HomeFeatureSettings.kt`, `HomeFeatureComposition.kt` and `style/DrawerStyle.kt`. Keep the system palette and custom palettes available in each mode.
- [x] Check both selectors, theme search, translations and the parity rows in `docs/parity/`. Run `py -3 scripts/translations.py all`, `gradle testDebugUnitTest` and `git diff --check`. Record any unverified device behavior.
- [x] Review the scoped diff and commit the verified change locally as `fix(android): separate interface mode from color themes`.

## Verification

- Serialized and reloaded all 49 legacy values and 294 combinations of the new preferences. All 114 brand colour values stayed the same.
- Checked the actual settings stack under Robolectric API 35 in simplified Chinese on a 390 × 844 dp phone and a 1280 × 800 dp tablet. Both could switch modes, select a dark appearance, search for and change palettes, and return to Appearance. Physical device behavior remains unverified.
- Verified all 62 translations. One existing Danish label for stopping a script remains in English.
- The Android unit suites recorded 4,009 passes, 3 skips and 7 failures. All seven failed on the original commit on this host as well. They concern diagnostics, trace uploads, large file timing, image sharing and voice logs.
- After moving the migration to process startup, 390 checks passed in separate JUnit runs using Gradle's compiled classes and classpaths. These include the app and settings suites, the core palette tests, the drawer palette and list tests, and three temporary Robolectric checks for startup and both screen sizes.
