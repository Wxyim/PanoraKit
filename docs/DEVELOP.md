# Development Guide

[English](DEVELOP.md) | [简体中文](DEVELOP_ZH_HANS.md)

This document defines environment, build procedures, and contribution constraints.

## 1. Platform and Toolchain

Supported local platforms: Windows, macOS, Linux.

CI platform: Ubuntu (GitHub Actions).

Required toolchain:

- JDK 21
- Android SDK (compile/target 37)
- Android NDK 28.2.13676358
- Android SDK CMake 4.4.5
- Android Command-line Tools 24.0
- Kotlin command runner in PATH (for `scripts/native-build.main.kts`)

Version configuration: [gradle.properties](../gradle.properties) (SDK/NDK),
[scripts/native-build.main.kts](../scripts/native-build.main.kts) (CMake)

> **AGP 9 built-in Kotlin.** This project relies on AGP 9's bundled Kotlin
> support: Android library/application modules do **not** declare
> `kotlin("android")` (or `org.jetbrains.kotlin.android`) in their `plugins {}`
> block. The `com.android.library` / `com.android.application` plugins
> activate Kotlin compilation automatically. Only opt-in Kotlin compiler
> plugins (`kotlin("plugin.compose")`, `kotlin("plugin.serialization")`)
> remain explicit. When upgrading or downgrading AGP, audit every
> `modules/**/build.gradle.kts` to keep this assumption consistent.

## 2. One-Time Local Setup

Copy templates at repository root:

| Template | Local file |
| --- | --- |
| `local.properties.example` | `local.properties` |
| `startup-gate.local.properties.example` | `startup-gate.local.properties` |
| `signing.properties.example` | `signing.properties` (release only) |

Do not commit local credentials or machine-specific paths.

## 3. Native + Gradle Build Sequence

Native outputs are preconditions for APK packaging.

Linux/macOS:

```bash
./scripts/sync-kernel.sh alpha
kotlin scripts/native-build.main.kts --all
./gradlew build
```

Windows PowerShell:

```powershell
./scripts/sync-kernel.ps1 alpha
kotlin scripts/native-build.main.kts --all
.\gradlew.bat build
```

Required native outputs:

- `build/native/cpp/obj/*/libbridge.so`
- `build/native/go/*/libclash.so`

## 4. Verification Tasks

Run from repository root:

```bash
./gradlew spotlessApply
./gradlew checkUiContracts
./gradlew checkModernizationBaseline
./gradlew check
```

Windows equivalent:

```powershell
.\gradlew.bat spotlessApply
.\gradlew.bat checkUiContracts
.\gradlew.bat checkModernizationBaseline
.\gradlew.bat check
```

Root `check` includes both `checkUiContracts` and `checkModernizationBaseline`, and runs every
module's unit tests and Android lint; the two contract tasks are listed explicitly for visibility.
Optionally run instrumented tests on an emulator with `.\gradlew.bat connectedDebugAndroidTest --continue`.

## 5. Module Topology

Dependency direction:

`app -> modules/feature/* -> shared/data/runtime modules`

| Module group | Responsibility |
| --- | --- |
| `app/` | entry point, startup wiring, navigation host, Android packaging |
| `modules/feature/*` | user-facing features |
| `modules/data/*` | persistence and repository layer |
| `modules/runtime/*` | runtime API/client/service boundary |
| `modules/ui/`, `modules/locale/`, `modules/platform/`, `modules/core/` | shared foundations |

Prefer module-local changes.

## 6. APK Build Outputs

| Command | Output directory |
| --- | --- |
| `./gradlew assembleDebug` | `build/app/outputs/apk/debug/` |
| `./gradlew assembleRelease` | `build/app/outputs/apk/release/` |

## 7. Android Emulator Workflow

The Android SDK `emulator` and `adb` tools are required in PATH.

- (1) List available AVD definitions:

```sh
emulator -list-avds
```

- (2) Start a target emulator:

```sh
emulator -avd <AVD_NAME>
```

- (3) Wait for boot completion (optional but recommended in scripts):

```sh
adb devices -l
adb wait-for-device
adb shell getprop sys.boot_completed
```

- (4) Build and install the Debug APK to the running emulator (POSIX shell):

```sh
./gradlew :app:installDebug
```

Windows PowerShell:

```powershell
.\gradlew.bat :app:installDebug
```

- (5) Optional launch command (replace placeholders):

```sh
adb shell am start -n <applicationId>/<launcherActivity>
```

- (6) Validate runtime behavior with targeted logs:

```sh
adb logcat -v time | rg -i "clash|runtime|traffic|override"
```

- (7) Reinstall release artifact when validating packaging-specific behavior:

```sh
adb install -r "build/app/outputs/apk/release/MonadBox-universal-alpha-<mihomo-short>-release.apk"
```

Release APKs are named `<app>-<abi>-<kernelChannel>-<kernelRevision>-<buildType>.apk`,
where `<kernelRevision>` is the mihomo Prerelease-Alpha short hash (see `config/kernel.properties`).

- (8) Optional cleanup for deterministic regression runs:

```sh
adb uninstall <applicationId>
```

## 8. Release Signing

Signing source priority:

1. Gradle properties
2. environment variables
3. `signing.properties`

Local signing setup:

1. Copy [signing.properties.example](../signing.properties.example) to `signing.properties`.
2. Fill values:

```properties
keystore.path=/absolute/or/relative/path/to/release.jks
keystore.password=
key.alias=
key.password=
```

CI variables:

- `MONADBOX_KEYSTORE_PATH`
- `MONADBOX_KEYSTORE_PASSWORD`
- `MONADBOX_KEY_ALIAS`
- `MONADBOX_KEY_PASSWORD`

Validation command:

```sh
.\gradlew.bat :app:assembleRelease
```

Notes:

- Signed release builds automatically derive `startup.gate.releaseFingerprint` from the configured release keystore.
- If `startup.gate.releaseFingerprint` is also set manually and does not match the signing certificate SHA-256, the build fails.
- Signed release builds must keep startup gate strict mode enabled; `startup.gate.strict=false` is only valid for unsigned local troubleshooting builds.

## 9. Utility Scripts

| Script | Function |
| --- | --- |
| `scripts/sync-kernel.{sh,ps1,bat}` | kernel source/channel sync, then apply `config/kernel-patches/*.patch` |
| `kotlin scripts/native-build.main.kts --all` | native artifact build |
| `scripts/repo-health.{sh,ps1}` | repository health checks |
| `scripts/setup-release-signing.{sh,ps1}` | release signing bootstrap |
| `scripts/llm-runtime-fuzz.{sh,ps1}` | runtime fuzz helper |
| `kotlin scripts/remove-comments.main.kts` | one-off comment-stripping utility (`--dry-run` previews) |

## 10. Troubleshooting

| Symptom | Action |
| --- | --- |
| Release build fails before packaging | verify native outputs, then rerun native build script |
| Gradle daemon instability | inspect JVM settings in `gradle.properties`, retry with `--no-configuration-cache` for diagnosis |
| UI contract failure | update `config/ui-capability-registry.txt` and align with code |

## 11. Performance Workflow

Current performance engineering path is test-module-driven and centered on
`:performance:baselineprofile`.

Module location:

- Gradle module: `modules/performance/baselineprofile`
- Baseline profile generator: `BaselineProfileGenerator.kt`
- Startup benchmark: `StartupBenchmarks.kt`
- Shared journeys: `BenchmarkJourneys.kt`

Common commands:

```bash
./gradlew :performance:baselineprofile:connectedCheck \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules=BaselineProfile

./gradlew :performance:baselineprofile:connectedCheck \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules=Macrobenchmark
```

Consumption and guardrails:

- `app/build.gradle.kts` enables `baselineProfile { saveInSrc = true; mergeIntoMain = true }`, so the
  profiles live in the source tree and every release build consumes them without a device.
- `:app:generateBaselineProfile` runs the generator on a connected device/emulator and writes
  `app/src/main/generated/baselineProfiles/baseline-prof.txt` and `startup-prof.txt`. The generator
  holds one collection per test method: `startup()` collects the cold-start journey alone with
  `includeInStartupProfile = true`, and `journeys()` collects the navigation journeys with a normal
  collection, launching the app itself first. The split is load-bearing: AGP records the additional
  test output of a test case once per case, so two `collect` calls inside one method overwrite each
  other and only the last fragment reaches the build, and a merge that receives no startup fragment
  *deletes* the committed `startup-prof.txt` instead of leaving it alone.
  `collect` also kills the package before every collection and the harness never starts it again,
  so a pass without a launch of its own leaves each journey pointing at a dead app and aborts the
  collection with "Process ... never flushed profiles in any process". The cold-start rules reach
  the baseline file through the startup-typed fragment (the merge folds that kind in as well), so
  `journeys()` does not repeat the cold start. Collecting every journey under
  `includeInStartupProfile = true` would make `startup-prof.txt` a byte-for-byte copy of
  `baseline-prof.txt` instead of the startup-path subset. Each best-effort journey starts by proving
  the app is the window in front: a node the app owns but another window draws (its notification
  rows, a launcher widget) would otherwise let a dead app report a covered journey. The journey
  report accumulates one block per test method in the same file, so CI sees both leg sets.
- `:app:verifyBaselineProfile` (`BaselineProfileVerificationTask`, wired into `check`) rejects a
  missing or invalid `baseline-prof.txt`, unparsed profile lines, lost app-package/launcher
  coverage, or entry/class counts below 90% of the committed baseline. It parses both class-only
  and method rules, counts rules by class/member identity, and checks the baseline independently
  from `startup-prof.txt`. The startup file must contain app and launcher startup rules and its
  rules must be a strict subset of the baseline file; violations fail the required generation job
  (`-PbaselineProfile.require=true`) and warn on a plain `check` where appropriate.
- Regeneration is manual only. `.github/workflows/baseline-profile.yml` has no `schedule`, because a
  fixed-interval emulator run costs far more than it finds; dispatch it whenever the startup or
  navigation paths change enough that the committed profile drifts away from the real journeys.

## 12. Normative Scope

The repository enforces three classes of constraints:

- static style constraints
- architectural constraints
- regression-prevention constraints

All constraints are machine-checked through Gradle tasks and are treated as merge requirements.

## 13. Code Style

Kotlin and C/C++ style is configured through project IDE profiles.

1. Open the project in Android Studio or IntelliJ IDEA.
2. Navigate to `File -> Settings -> Editor -> Code Style -> C/C++ and Kotlin`.
3. Select `Scheme: Project`.

Language rules:

| Language | Indent | Star imports |
| --- | --- | --- |
| Kotlin / KTS | 4 spaces | forbidden |
| Go | tabs | n/a |
| C / C++ | 2 spaces | n/a |
| Markdown | trailing whitespace preserved where needed | n/a |

Apply formatter before commit:

```sh
.\gradlew.bat spotlessApply
```

## 14. UI Contract Validation

Task: `checkUiContracts`

```sh
.\gradlew.bat checkUiContracts
```

Validation targets:

- Destination declarations under `app/src` and `modules/feature`
- registration completeness in `config/ui-capability-registry.txt`
- route reachability in navigation graphs
- `settingsSection` consistency with `app/src/screen/settings/SettingPager.kt`
- explicit registration of nested-graph Destinations in addition to `RootGraph`

Registry format (pipe-separated, 8 columns):

```text
# destination|screenFile|capabilityId|ownerModule|uiType|entryMode|settingsSection|implementationFiles
SomeScreen|path/to/SomeScreen.kt|some-id|feature/module|top-level|navigation||path/to/SomeScreen.kt
AnotherScreen|path/to/AnotherScreen.kt|another-id|app|top-level|navigation|ui-settings|path/to/AnotherScreen.kt
```

Column definitions: `destination` (route class name), `screenFile`, `capabilityId` (kebab-case), `ownerModule` (module subdirectory path), `uiType` (`system`, `top-level`, `detail`, `editor`), `entryMode` (`start`, `navigation`, `implicit`), `settingsSection` (`ui-settings`, `more`, or empty), `implementationFiles` (semicolon-separated paths).

The `RootGraph` must register exactly one start destination with `entryMode=start`, and the
validator requires that `entryMode` to match the destination's `@Destination<...>(start = true)`
annotation. `MainScreen` is currently the RootGraph start destination.

Failure handling:

1. Inspect report files under `build/reports/ui-contracts/`.
2. Add missing registry entries for Destinations.
3. Align `settingsSection` with `SettingPager.kt`.

## 15. Compose Lifecycle Collection

Mandatory API for UI state in Compose:

```kotlin
val state by viewModel.uiState.collectAsStateWithLifecycle()
```

Mandatory helper for one-shot effects (navigation, toast, transient messages):

```kotlin
CollectFlowWithLifecycle(viewModel.navigationEvents) { event ->
    navController.navigate(event.route)
}
```

Reference implementation: `modules/ui/src/main/kotlin/presentation/component/CollectFlowWithLifecycle.kt`

Disallowed patterns in Compose screens:

- `collectAsState()`
- `LaunchedEffect(Unit) { flow.collect { ... } }`

## 16. Application Startup Constraints

`app/src/App.kt` is limited to process-wide initialization. Deferred and runtime-sensitive startup logic belongs to `app/src/startup/AppStartupCoordinator.kt`.

```text
App.onCreate()
  -> process-wide init (DI, locale)
  -> ensureDeferredStartupInitialized()
       -> AppStartupCoordinator
```

Additional gate: `AppTrafficStatisticsCollector` initialization depends on `ProxyFacade.isRunning == true`.

Contribution rule:

- do not add deferred startup logic to `App.kt`
- register new startup steps via coordinator classes

Navigation startup:

- `MainScreen` is the `RootGraph` start destination (`@Destination<RootGraph>(start = true)` in
  `app/src/main/kotlin/MainActivity.kt`); cold start composes it directly with no intermediate
  start screen and no startup navigation transition.
- Do not overlay full-screen layers (e.g. invisible dialog warm-ups) on top of the bottom
  navigation bar during cold start — they invalidate the liquid-glass bar's render-node capture
  and cause a visible bar flicker.

## 17. Modernization Baseline

Task: `checkModernizationBaseline`

```sh
.\gradlew.bat checkModernizationBaseline
```

Invariants:

| Invariant | Scope |
| --- | --- |
| `collectAsState()` absent | app/feature Compose sources |
| raw `LaunchedEffect { flow.collect }` absent | app/feature Compose sources |
| `App.kt` remains thin | app module |
| `lifecycle-runtime-compose` retained | key feature modules |

This task is normative. Inline suppressions intended to bypass the rule set are not accepted.

## 18. Submission Checklist

1. `.\gradlew.bat spotlessApply`
2. `.\gradlew.bat check`
3. `.\gradlew.bat :app:testDebugUnitTest`
4. If `androidTest` or Compose semantics changed, run `.\gradlew.bat connectedDebugAndroidTest --continue` on an emulator.
5. Update `config/ui-capability-registry.txt` for Destination additions or renames.

## 19. License

Repository-owned and fork-derived MonadBox source files are licensed under [AGPL-3.0-only](https://www.gnu.org/licenses/agpl-3.0.html). Preserve existing license headers.

The root `LICENSE` file does not relicense third-party dependencies or synced upstream source. Review [LICENSING.md](../docs/LICENSING.md) before adding new dependencies or publishing binaries.

## 20. Related Docs

- Documentation hub: [README.md](../README.md)
- Licensing and third-party inventory: [LICENSING.md](../docs/LICENSING.md)
- TUN session & fd lifecycle (ZH): [TUN_LIFECYCLE_ZH_HANS.md](../docs/TUN_LIFECYCLE_ZH_HANS.md)
- TUN end-to-end performance analysis (ZH): [TUN_PERFORMANCE_ANALYSIS_ZH_HANS.md](../docs/TUN_PERFORMANCE_ANALYSIS_ZH_HANS.md)
- TUN power analysis (ZH): [TUN_POWER_ANALYSIS_ZH_HANS.md](../docs/TUN_POWER_ANALYSIS_ZH_HANS.md)
