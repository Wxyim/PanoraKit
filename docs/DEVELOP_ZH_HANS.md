# 开发指南

[简体中文](DEVELOP_ZH_HANS.md) | [English](DEVELOP.md)

本文档定义环境、构建流程与贡献约束。

## 1. 平台与工具链

本地支持平台：Windows、macOS、Linux。

CI 平台：Ubuntu（GitHub Actions）。

必需工具链：

- JDK 21
- Android SDK（compile/target 37）
- Android NDK 28.2.13676358
- Android SDK CMake 4.4.5
- Android Command-line Tools 24.0
- PATH 中可用 Kotlin 命令（用于 `scripts/native-build.main.kts`）

版本配置来源：[gradle.properties](../gradle.properties)（SDK/NDK）、
[scripts/native-build.main.kts](../scripts/native-build.main.kts)（CMake）

> **AGP 9 内置 Kotlin。** 本项目依赖 AGP 9 的内置 Kotlin 支持：
> Android library/application 模块在 `plugins {}` 中**不再声明**
> `kotlin("android")`（或 `org.jetbrains.kotlin.android`）。
> `com.android.library` / `com.android.application` 会自动启用 Kotlin 编译。
> 仅保留按需 Kotlin 编译器插件（例如 `kotlin("plugin.compose")`、
> `kotlin("plugin.serialization")`）显式声明。升级或降级 AGP 时，
> 请检查全部 `modules/**/build.gradle.kts` 以确保这一假设仍成立。

## 2. 一次性本地初始化

在仓库根目录复制模板：

| 模板文件 | 本地文件 |
| --- | --- |
| `local.properties.example` | `local.properties` |
| `startup-gate.local.properties.example` | `startup-gate.local.properties` |
| `signing.properties.example` | `signing.properties`（仅 release） |

请勿提交本地凭据和机器路径。

## 3. Native + Gradle 构建顺序

APK 打包依赖 native 产物。

Linux/macOS：

```bash
./scripts/sync-kernel.sh alpha
kotlin scripts/native-build.main.kts --all
./gradlew build
```

Windows PowerShell：

```powershell
./scripts/sync-kernel.ps1 alpha
kotlin scripts/native-build.main.kts --all
.\gradlew.bat build
```

必需 native 输出：

- `build/native/cpp/obj/*/libbridge.so`
- `build/native/go/*/libclash.so`

## 4. 校验任务

在仓库根目录执行：

```bash
./gradlew spotlessApply
./gradlew checkUiContracts
./gradlew checkModernizationBaseline
./gradlew check
```

Windows 等价命令：

```powershell
.\gradlew.bat spotlessApply
.\gradlew.bat checkUiContracts
.\gradlew.bat checkModernizationBaseline
.\gradlew.bat check
```

根任务 `check` 已包含 `checkUiContracts` 与 `checkModernizationBaseline`，
并会运行所有模块的单元测试与 Android lint；上方两个契约任务单独列出仅为便于定位。

如需要本地运行 instrumented 测试，请在可用模拟器环境中额外执行：

```powershell
.\gradlew.bat connectedDebugAndroidTest --continue
```

## 5. 模块拓扑

依赖方向：

`app -> modules/feature/* -> shared/data/runtime modules`

| 模块组 | 职责 |
| --- | --- |
| `app/` | 入口、启动编排、主导航、Android 打包 |
| `modules/feature/*` | 面向用户功能 |
| `modules/data/*` | 持久化与仓储层 |
| `modules/runtime/*` | 运行时 API/客户端/服务边界 |
| `modules/ui/`, `modules/locale/`, `modules/platform/`, `modules/core/` | 共享基础能力 |

变更优先限定在单模块内。

## 6. APK 构建产物

| 命令 | 产物目录 |
| --- | --- |
| `./gradlew assembleDebug` | `build/app/outputs/apk/debug/` |
| `./gradlew assembleRelease` | `build/app/outputs/apk/release/` |

## 7. Android 模拟器工作流

需确保 Android SDK 的 `emulator` 与 `adb` 工具已加入 PATH。

- (1) 列出可用 AVD：

```sh
emulator -list-avds
```

- (2) 启动指定模拟器：

```sh
emulator -avd <AVD_NAME>
```

- (3) 等待设备启动完成（脚本场景建议执行）：

```sh
adb devices -l
adb wait-for-device
adb shell getprop sys.boot_completed
```

- (4) 在 POSIX shell 中构建并安装 Debug APK：

```sh
./gradlew :app:installDebug
```

Windows PowerShell：

```powershell
.\gradlew.bat :app:installDebug
```

- (5) 可选：启动应用（替换占位符）：

```sh
adb shell am start -n <applicationId>/<launcherActivity>
```

- (6) 用定向日志验证运行时链路：

```sh
adb logcat -v time | rg -i "clash|runtime|traffic|override"
```

- (7) 验证打包差异时重装 release APK：

```sh
adb install -r "build/app/outputs/apk/release/MonadBox-universal-alpha-<mihomo-short>-release.apk"
```

Release APK 命名格式为 `<app>-<abi>-<内核通道>-<内核版本号>-<buildType>.apk`，
其中 `<内核版本号>` 是 mihomo Prerelease-Alpha 的短 hash（见 `config/kernel.properties`）。

- (8) 回归测试前可选清理安装态：

```sh
adb uninstall <applicationId>
```

## 8. Release 签名

签名来源优先级：

1. Gradle 参数
2. 环境变量
3. `signing.properties`

本地签名配置：

1. 复制 [signing.properties.example](../signing.properties.example) 到 `signing.properties`。
2. 填写配置：

```properties
keystore.path=/absolute/or/relative/path/to/release.jks
keystore.password=
key.alias=
key.password=
```

CI 变量：

- `MONADBOX_KEYSTORE_PATH`
- `MONADBOX_KEYSTORE_PASSWORD`
- `MONADBOX_KEY_ALIAS`
- `MONADBOX_KEY_PASSWORD`

验证命令：

```sh
.\gradlew.bat :app:assembleRelease
```

说明：

- 已签名的 release 构建会自动从当前 release keystore 推导 `startup.gate.releaseFingerprint`。
- 如果你又手动配置了 `startup.gate.releaseFingerprint`，且与签名证书的 SHA-256 不一致，构建会直接失败。
- 已签名的 release 构建必须保持 startup gate strict 模式开启；`startup.gate.strict=false` 只适用于未签名的本地排障场景。

## 9. 常用脚本

| 脚本 | 功能 |
| --- | --- |
| `scripts/sync-kernel.{sh,ps1,bat}` | 同步内核源与频道，并应用 `config/kernel-patches/*.patch` |
| `kotlin scripts/native-build.main.kts --all` | 构建 native 产物 |
| `scripts/repo-health.{sh,ps1}` | 仓库健康检查 |
| `scripts/setup-release-signing.{sh,ps1}` | 初始化 release 签名 |
| `scripts/llm-runtime-fuzz.{sh,ps1}` | 运行时 fuzz 辅助 |
| `kotlin scripts/remove-comments.main.kts` | 一次性注释清理工具（`--dry-run` 可预览） |

## 10. 故障排查

| 现象 | 处理 |
| --- | --- |
| Release 构建在打包前失败 | 检查 native 输出并重跑 native 构建脚本 |
| Gradle daemon 不稳定 | 检查 `gradle.properties` JVM 参数；排查时使用 `--no-configuration-cache` |
| UI 契约校验失败 | 更新 `config/ui-capability-registry.txt` 并与实现对齐 |

## 11. 性能工作流

当前性能工程路径采用测试模块驱动，核心在 `:performance:baselineprofile`。

模块位置：

- Gradle 模块：`modules/performance/baselineprofile`
- Baseline Profile 生成器：`BaselineProfileGenerator.kt`
- 启动 benchmark：`StartupBenchmarks.kt`
- 共享交互路径：`BenchmarkJourneys.kt`

常用命令：

```bash
./gradlew :performance:baselineprofile:connectedCheck \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules=BaselineProfile

./gradlew :performance:baselineprofile:connectedCheck \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules=Macrobenchmark
```

消费与防线：

- `app/build.gradle.kts` 启用了 `baselineProfile { saveInSrc = true; mergeIntoMain = true }`，profile
  落在源码树里，每次 release 构建无需设备即可消费。
- `:app:generateBaselineProfile` 在已连接的设备/模拟器上运行生成器，写出
  `app/src/main/generated/baselineProfiles/baseline-prof.txt` 与 `startup-prof.txt`。生成器把两次
  收集放进两个测试方法：`startup()` 以 `includeInStartupProfile = true` 只跑冷启动路径，
  `journeys()` 以普通方式跑其余导航交互，并自己先拉起应用。这个拆分是必需的：AGP 对每个测试用例
  只记录一份 additional test output，因此同一方法里的两次 `collect` 会互相覆盖，只有最后一个片段
  能进构建；而合并时若拿不到 startup 片段，`startup-prof.txt` 会被删除而不是保留。另外每次
  `collect` 都会先杀掉应用进程，且 harness 不会再拉起，所以不自己启动的那一段，所有 journey 都
  对着一个死进程操作，整个收集最后以 "Process ... never flushed profiles in any process" 失败。
  冷启动那段规则会经 startup 片段进入 baseline 档（合并时也会并入该类型片段），因此 `journeys()`
  不重复冷启动。
  若把全部 journey 都放进 `includeInStartupProfile = true`，`startup-prof.txt` 会变成
  `baseline-prof.txt` 的逐字节副本，而不是启动路径子集。每条 best-effort journey 都会先确认应用
  就是最前窗口：应用已死时，通知、挂件等仍带着应用包名的节点会把"未运行"记成"已覆盖"。journey
  报告按测试方法各写一段到同一个文件，CI 因此能看到两段。
- `:app:verifyBaselineProfile`（`BaselineProfileVerificationTask`，挂在 `check` 上）会拒绝丢失
  或无效的 `baseline-prof.txt`、无法解析的规则行、app 包/launcher 覆盖缺失，以及条目数或类数
  低于已提交 baseline 的 90%。解析器同时识别仅类规则和方法规则，按类/成员身份计数，并将
  baseline 与 `startup-prof.txt` 分开校验。startup 文件必须含 app 与 launcher 的启动规则，且其规则
  必须是 baseline 规则的严格子集；要求 profile 时（`-PbaselineProfile.require=true`）此类退化会失败，
  普通 `check` 对可恢复的问题给出警告。
- 重新生成仅手动触发。`.github/workflows/baseline-profile.yml` 不含 `schedule`：固定周期的模拟器
  任务开销远大于收益；当启动或导航路径变动到已提交 profile 偏离真实 journey 时再手动派发。

## 12. 规范范围

本仓库约束分为三类：

- 静态风格约束
- 架构约束
- 回归防守约束

约束均通过 Gradle 任务自动校验，并作为合并前置条件。

## 13. 代码风格

Kotlin 与 C/C++ 风格通过项目级 IDE 配置统一。

1. 使用 Android Studio 或 IntelliJ IDEA 打开项目。
2. 进入 `File -> Settings -> Editor -> Code Style -> C/C++ and Kotlin`。
3. 选择 `Scheme: Project`。

语言规则：

| 语言 | 缩进 | 通配导入 |
| --- | --- | --- |
| Kotlin / KTS | 4 空格 | 禁止 |
| Go | 制表符 | 不适用 |
| C / C++ | 2 空格 | 不适用 |
| Markdown | 按需保留行尾空格 | 不适用 |

提交前执行：

```sh
.\gradlew.bat spotlessApply
```

## 14. UI 契约校验

任务：`checkUiContracts`

```sh
.\gradlew.bat checkUiContracts
```

校验目标：

- `app/src` 与 `modules/feature` 中的 Destination 声明
- `config/ui-capability-registry.txt` 中的登记完整性
- 导航图中的路由可达性
- `settingsSection` 与 `app/src/screen/settings/SettingPager.kt` 的一致性
- 嵌套导航图 Destination 的显式登记（除 `RootGraph` 外）

注册表格式（管道符分隔，共 8 列）：

```text
# destination|screenFile|capabilityId|ownerModule|uiType|entryMode|settingsSection|implementationFiles
SomeScreen|path/to/SomeScreen.kt|some-id|feature/module|top-level|navigation||path/to/SomeScreen.kt
AnotherScreen|path/to/AnotherScreen.kt|another-id|app|top-level|navigation|ui-settings|path/to/AnotherScreen.kt
```

列定义：`destination`（路由类名）、`screenFile`（文件路径）、`capabilityId`（kebab-case 标识）、`ownerModule`（模块子目录路径）、`uiType`（`system`、`top-level`、`detail`、`editor`）、`entryMode`（`start`、`navigation`、`implicit`）、`settingsSection`（`ui-settings`、`more` 或留空）、`implementationFiles`（分号分隔路径列表）。

`RootGraph` 必须登记恰好一个 `entryMode=start` 的起始目的地，且校验器要求该 `entryMode` 与目的地上的
`@Destination<...>(start = true)` 注解一致。当前 `MainScreen` 为 `RootGraph` 起始目的地。

失败处理：

1. 查看 `build/reports/ui-contracts/` 报告。
2. 补齐缺失登记项。
3. 对齐 `settingsSection` 与 `SettingPager.kt`。

## 15. Compose 生命周期收集

Compose UI 状态必须使用：

```kotlin
val state by viewModel.uiState.collectAsStateWithLifecycle()
```

一次性副作用（导航、Toast、瞬时消息）必须使用：

```kotlin
CollectFlowWithLifecycle(viewModel.navigationEvents) { event ->
    navController.navigate(event.route)
}
```

参考实现：`modules/ui/src/main/kotlin/presentation/component/CollectFlowWithLifecycle.kt`

Compose 页面禁用模式：

- `collectAsState()`
- `LaunchedEffect(Unit) { flow.collect { ... } }`

## 16. Application 启动约束

`app/src/App.kt` 仅承担进程级初始化。延迟与运行时敏感启动逻辑统一放在 `app/src/startup/AppStartupCoordinator.kt`。

```text
App.onCreate()
  -> 进程级初始化（DI、语言）
  -> ensureDeferredStartupInitialized()
       -> AppStartupCoordinator
```

附加门控：`AppTrafficStatisticsCollector` 依赖 `ProxyFacade.isRunning == true`。

贡献规则：

- 不向 `App.kt` 添加延迟启动逻辑
- 新增启动步骤通过协调器接入

导航启动：

- `MainScreen` 为 `RootGraph` 起始目的地（`app/src/main/kotlin/MainActivity.kt` 中
  `@Destination<RootGraph>(start = true)`），冷启动直接组合主屏，无中间起始页，也无启动导航过渡动画。
- 冷启动期间不得在底部导航条之上叠加全屏层（例如不可见对话框预热）——会无效化 liquid 毛玻璃导航条的
  渲染节点采样，导致导航条闪烁。

## 17. 现代化基线

任务：`checkModernizationBaseline`

```sh
.\gradlew.bat checkModernizationBaseline
```

不变式：

| 不变式 | 范围 |
| --- | --- |
| 禁止 `collectAsState()` | app/feature Compose 源码 |
| 禁止裸写 `LaunchedEffect { flow.collect }` | app/feature Compose 源码 |
| `App.kt` 保持精简 | app 模块 |
| 保留 `lifecycle-runtime-compose` 依赖 | 关键 feature 模块 |

该任务为强约束，不接受用于绕过规则的内联豁免。

## 18. 提交检查清单

1. `.\gradlew.bat spotlessApply`
2. `.\gradlew.bat check`
3. `.\gradlew.bat :app:testDebugUnitTest`
4. 如修改了 `androidTest` 或 Compose 语义，启动模拟器后执行 `.\gradlew.bat connectedDebugAndroidTest --continue`。
5. 新增或重命名 Destination 后更新 `config/ui-capability-registry.txt`。

## 19. 许可证

MonadBox 自有代码和 fork 衍生代码采用 [AGPL-3.0-only](https://www.gnu.org/licenses/agpl-3.0.html) 许可。请保留现有许可证头部。

根目录 `LICENSE` 不会把第三方依赖或同步上游源码重授权。新增依赖或发布二进制前，请先查看 [LICENSING_ZH_HANS.md](../docs/LICENSING_ZH_HANS.md)。

## 20. 相关文档

- 文档中心：[README_ZH_HANS.md](README_ZH_HANS.md)
- 许可策略与第三方依赖清单：[LICENSING_ZH_HANS.md](../docs/LICENSING_ZH_HANS.md)
- TUN 会话与 fd 生命周期：[TUN_LIFECYCLE_ZH_HANS.md](../docs/TUN_LIFECYCLE_ZH_HANS.md)
- TUN 全链路性能分析：[TUN_PERFORMANCE_ANALYSIS_ZH_HANS.md](../docs/TUN_PERFORMANCE_ANALYSIS_ZH_HANS.md)
- TUN 电量分析：[TUN_POWER_ANALYSIS_ZH_HANS.md](../docs/TUN_POWER_ANALYSIS_ZH_HANS.md)
