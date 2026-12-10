# Release Build, Sleek Pill Bar, Typography Hierarchy & Persistent Gemma Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Eliminate UI lag via an R8-minified signed release build, shrink the bottom pill bar, establish distinct title vs. light/small/muted subheading typography, and auto-detect a persistent sideloaded Gemma `.litertlm` model across app updates and reinstalls.

**Architecture:** Enable R8 minification (`isMinifyEnabled = true`, `isShrinkResources = true`) and local gitignored keystore signing in `app/build.gradle.kts`, refine `AnimatedPillBar` dimensions and `MoneflectTypography` + `onSurfaceVariant` subheading hierarchy across screens, and extend `Part2Coordinator` to scan a persistent device folder (`Download/Moneflect/*.litertlm`) and import into `filesDir/local-ai-models` on `Dispatchers.IO` if no active model is installed.

**Tech Stack:** Kotlin, Jetpack Compose Material 3, Android Gradle Plugin R8, `part2:local-ai` (`ModelArtifactManager`), `adb` (`CPH2753`).

**Spec:** Approved inline short design in conversation (`2026-12-10`).

## Global Constraints
- Never commit keystores (`*.jks`, `*.keystore`), `local.properties`, or `google-services.json` to git.
- Keep `AnimatedPillBar` reduced-motion fallback intact and GPU-only indicator motion (`graphicsLayer`).
- Subheadings use a single light weight (`FontWeight.Light` / `FontWeight.Normal`), smallest readable size (`11.sp`–`12.sp`), and lightest muted text color (`onSurfaceVariant` with muted alpha); titles/headings use distinct heavier weights (`SemiBold` / `Bold`).
- Gemma auto-detection runs on `Dispatchers.IO` without blocking app startup or modifying existing `ModelArtifactManager` SHA-256/deletion invariants.
- No changes to accounting rules, Room schema, or Firebase rules.

## Review Focus
- Unsigned/broken release signing config failing `:app:assembleRelease` or `adb install -r` signature mismatch against debug install.
- R8 stripping reflection-loaded classes (`DebugAppCheckProviderFactory` or SQLCipher/Room/Firebase classes) in `app-release.apk`.
- Bottom pill bar clipping labels or touch targets below 48dp when shrunk.
- Subheading text becoming unreadable in Light or Dark mode if alpha/color is too faint.
- Missing or unreadable `Download/Moneflect/` folder (or Scoped Storage permission absence on Android 17) throwing an unhandled exception on startup instead of degrading gracefully to `NotInstalled`.

---

### Task 1: R8 Minification & Local Release Signing Config

**Files:**
- Modify: `app/build.gradle.kts:25-34`
- Modify: `hardening/proguard-rules.pro` (only if R8 needs a keep rule for reflection/Room/SQLCipher)
- Local (gitignored): `local.properties` + `release-personal.jks` (never tracked in git)

**Interfaces:**
- Produces: Signed, R8-minified `app/build/outputs/apk/release/app-release.apk` installable on `CPH2753`.

- [ ] **Step 1: Generate a local gitignored personal release keystore if missing**
  Run `keytool` from `C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe` to create `app/release-personal.jks` (already gitignored via `*.jks`) and store `MONEFLECT_RELEASE_STORE_FILE`, `MONEFLECT_RELEASE_STORE_PASSWORD`, `MONEFLECT_RELEASE_KEY_ALIAS`, `MONEFLECT_RELEASE_KEY_PASSWORD` in gitignored `local.properties`.

- [ ] **Step 2: Configure `signingConfigs.release` and enable R8 in `app/build.gradle.kts`**
  Read `local.properties` safely in `app/build.gradle.kts`, wire `signingConfig = signingConfigs.getByName("release")` when present, and set `isMinifyEnabled = true` and `isShrinkResources = true` under `buildTypes.release`.

- [ ] **Step 3: Build release APK and verify R8 + signing**
  Run: `$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"; .\gradlew.bat --no-daemon --console=plain :app:assembleRelease`
  Expected: `BUILD SUCCESSFUL` and `app/build/outputs/apk/release/app-release.apk` exists.

- [ ] **Step 4: Commit**
  ```bash
  git add app/build.gradle.kts hardening/proguard-rules.pro
  git commit -m "build: enable R8 minification and local release signing config"
  ```

---

### Task 2: Sleek Smaller Pill Bar & Title/Subheading Typography Hierarchy

**Files:**
- Modify: `app/src/main/java/com/moneflect/app/ui/navigation/AnimatedPillBar.kt:101-185`
- Modify: `app/src/main/java/com/moneflect/app/ui/theme/Type.kt:9-96`
- Modify: `app/src/main/java/com/moneflect/app/ui/theme/Color.kt` (verify lightest muted subheading token contrast in Light/Dark)
- Modify: `app/src/main/java/com/moneflect/app/ui/components/SectionCard.kt` (apply title `SemiBold` vs. single light/small/lightest-color subheading style)
- Test: `app/src/test/java/com/moneflect/app/ScaffoldSmokeTest.kt`

**Interfaces:**
- Preserves: `AnimatedPillBar(destinations, selectedDestination, onSelect, modifier)` and `MoneflectTypography`.

- [ ] **Step 1: Add unit assertion for typography hierarchy in `ScaffoldSmokeTest.kt`**
  Assert `MoneflectTypography.headlineSmall.fontWeight == FontWeight.Bold`, `MoneflectTypography.titleMedium.fontWeight == FontWeight.SemiBold`, and `MoneflectTypography.bodySmall.fontWeight == FontWeight.Light` with `MoneflectTypography.bodySmall.fontSize == 11.sp`.

- [ ] **Step 2: Run test to verify it fails**
  Run: `.\gradlew.bat --no-daemon --console=plain :app:testDebugUnitTest --tests "com.moneflect.app.ScaffoldSmokeTest"`
  Expected: FAIL on weight/size assertions.

- [ ] **Step 3: Shrink `AnimatedPillBar` and update `MoneflectTypography` + `SectionCard`**
  - In `AnimatedPillBar.kt`: reduce container `height` from `64.dp` to `52.dp`, horizontal padding from `16.dp` to `24.dp`, vertical padding from `12.dp` to `8.dp`, icon size from `22.dp` to `18.dp`, and label style to `labelSmall` (`10.sp`–`11.sp`).
  - In `Type.kt`: set `displaySmall` / `headlineMedium` / `headlineSmall` to `FontWeight.Bold`, `titleLarge` / `titleMedium` to `FontWeight.SemiBold`, and `bodySmall` (used for subheadings) to `FontWeight.Light`, `11.sp`, `lineHeight = 15.sp`.
  - In `SectionCard.kt` (and any inline subheadings in `HomeScreen` / `SettingsScreen`): style subheadings consistently with `MaterialTheme.typography.bodySmall` and `MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)`.

- [ ] **Step 4: Run test to verify it passes**
  Run: `.\gradlew.bat --no-daemon --console=plain :app:testDebugUnitTest --tests "com.moneflect.app.ScaffoldSmokeTest"`
  Expected: PASS.

- [ ] **Step 5: Commit**
  ```bash
  git add app/src/main/java/com/moneflect/app/ui/navigation/AnimatedPillBar.kt app/src/main/java/com/moneflect/app/ui/theme/Type.kt app/src/main/java/com/moneflect/app/ui/components/SectionCard.kt app/src/test/java/com/moneflect/app/ScaffoldSmokeTest.kt
  git commit -m "ui: shrink pill bar and sharpen title vs light subheading hierarchy"
  ```

---

### Task 3: Persistent Gemma Model Auto-Detection Across Updates

**Files:**
- Modify: `app/src/main/java/com/moneflect/app/integration/part2/Part2Coordinator.kt`
- Test: `app/src/test/java/com/moneflect/app/integration/part2/Part2IntegrationBridgeTest.kt`

**Interfaces:**
- Produces: `Part2Coordinator.detectAndImportPersistentModelIfNeeded(persistentDirs: List<Path>): Boolean` (called on `Dispatchers.IO` during warm-up if `modelArtifactManager.state.value !is ModelDownloadState.Ready`).

- [ ] **Step 1: Write failing test in `Part2IntegrationBridgeTest.kt`**
  Add `persistentGemmaModelIsAutoImportedWhenPresentInExternalDir`: create a temp `.litertlm` file in a mock persistent directory, invoke `detectAndImportPersistentModelIfNeeded(listOf(persistentDir))`, and assert `coordinator.aiModelState.value is ModelDownloadState.Ready` and a second call is a no-op; also assert missing/empty directory returns `false` without throwing.

- [ ] **Step 2: Run test to verify it fails**
  Run: `.\gradlew.bat --no-daemon --console=plain :app:testDebugUnitTest --tests "com.moneflect.app.integration.part2.Part2IntegrationBridgeTest"`
  Expected: FAIL (`Unresolved reference: detectAndImportPersistentModelIfNeeded`).

- [ ] **Step 3: Implement `detectAndImportPersistentModelIfNeeded` in `Part2Coordinator.kt`**
  Scan candidate `.litertlm` files in `persistentDirs` (defaulting in `create()` to `Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)/Moneflect` + `appContext.getExternalFilesDir("local-ai-models")`), safely catch `SecurityException`/IO errors, and import via `modelArtifactManager.installLocalFile(...)` (or copy to `modelsDir` + register active record) when `aiModelState.value !is ModelDownloadState.Ready`. Call it from `MoneflectApp.kt` inside `appScope.launch(Dispatchers.IO)` after `container.part2Coordinator`.

- [ ] **Step 4: Run test to verify it passes**
  Run: `.\gradlew.bat --no-daemon --console=plain :app:testDebugUnitTest --tests "com.moneflect.app.integration.part2.Part2IntegrationBridgeTest"`
  Expected: PASS.

- [ ] **Step 5: Commit**
  ```bash
  git add app/src/main/java/com/moneflect/app/integration/part2/Part2Coordinator.kt app/src/main/java/com/moneflect/app/MoneflectApp.kt app/src/test/java/com/moneflect/app/integration/part2/Part2IntegrationBridgeTest.kt
  git commit -m "feat(local-ai): auto-detect persistent Gemma model across updates"
  ```

---

### Task 4: Full Verification & Install Signed Release APK on `CPH2753`

**Files:**
- Verify only (no source edits).

- [ ] **Step 1: Run full 9-module test suite, lint, and signed release build**
  Run: `$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"; .\gradlew.bat --no-daemon --console=plain test :app:testDebugUnitTest :app:lintDebug :app:assembleRelease`
  Expected: `BUILD SUCCESSFUL`, `0` test failures, `0` lint errors, `app/build/outputs/apk/release/app-release.apk` produced.

- [ ] **Step 2: Install signed release APK onto `EI8XK7XKEQVGXWCY` (`CPH2753`)**
  Uninstall debug-signed `com.moneflect.app` first if signature differs (`adb -s EI8XK7XKEQVGXWCY uninstall com.moneflect.app`), then `adb -s EI8XK7XKEQVGXWCY install -r app/build/outputs/apk/release/app-release.apk`, launch `com.moneflect.app/.launcher.GrowthLauncherAlias`, and verify `pidof com.moneflect.app` + empty `AndroidRuntime:E` logcat.
