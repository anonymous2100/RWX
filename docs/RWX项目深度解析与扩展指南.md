# RWX 项目深度解析与扩展指南

> **文档性质**：离线技术分析报告、源码解读教程与二次开发操作手册  
> **分析基准**：项目版本 `1.2.0`（`gradle.properties`），兼容原版核心版本码 `176`（`AppMetadata.COMPATIBLE_CORE_VERSION_CODE`）  
> **仓库范围**：`d:\001_Codes\RWX`

---

## 目录

- [第一章：项目定位与核心作用](#第一章项目定位与核心作用)
- [第二章：完整技术栈与模块全景](#第二章完整技术栈与模块全景)
  - [2.1 技术栈总表](#21-技术栈总表)
  - [2.2 多模块依赖架构图](#22-多模块依赖架构图)
  - [2.3 模块职责与代码规模统计](#23-模块职责与代码规模统计)
  - [2.4 为什么采用 Kotlin + Java 混合架构与语言分工边界](#24-为什么采用-kotlin--java-混合架构与语言分工边界)
- [第三章：核心工作原理深度剖析](#第三章核心工作原理深度剖析)
  - [3.1 启动流程与 Koin 依赖注入分层](#31-启动流程与-koin-依赖注入分层)
  - [3.2 遗留 Java RTS 引擎与现代 Kotlin 平台的解耦机制](#32-遗留-java-rts-引擎与现代-kotlin-平台的解耦机制)
  - [3.3 多后端渲染管线与 Compose 混合合成](#33-多后端渲染管线与-compose-混合合成)
  - [3.4 单向数据流 UI 架构（MVI / SceneHost 模式）](#34-单向数据流-ui-架构mvi--scenehost-模式)
  - [3.5 P2P WebRTC 联机与模组自动同步原理](#35-p2p-webrtc-联机与模组自动同步原理)
  - [3.6 JVM 模组加载、DSL 单位编译与资产加密金库原理](#36-jvm-模组加载dsl-单位编译与资产加密金库原理)
  - [3.7 构建期代码生成管线（buildSrc）](#37-构建期代码生成管线buildsrc)
  - [3.8 与原版铁锈战争的融合机制与反编译范围](#38-与原版铁锈战争的融合机制与反编译范围)
- [第四章：项目源码解读实战教程](#第四章项目源码解读实战教程)
  - [4.1 五阶段渐进式阅读路线](#41-五阶段渐进式阅读路线)
  - [4.2 典型调用链路追踪示例](#42-典型调用链路追踪示例)
- [第五章：开发环境搭建、运行调试与打包操作步骤](#第五章开发环境搭建运行调试与打包操作步骤)
  - [5.1 前置环境要求](#51-前置环境要求)
  - [5.2 常用 Gradle 命令速查表](#52-常用-gradle-命令速查表)
  - [5.3 桌面端 CLI 调试参数速查表](#53-桌面端-cli-调试参数速查表)
  - [5.4 用户数据目录与配置文件位置](#54-用户数据目录与配置文件位置)
- [第六章：项目扩展与二次修改实战手册](#第六章项目扩展与二次修改实战手册)
  - [场景 1：开发一个新的 JVM 模组（外部 JAR 或内置模组）](#场景-1开发一个新的-jvm-模组外部-jar-或内置模组)
  - [场景 2：新增或修改一个 Compose UI 页面 / 设置项](#场景-2新增或修改一个-compose-ui-页面--设置项)
  - [场景 3：新增文案或扩展新语言（i18n 工作流）](#场景-3新增文案或扩展新语言i18n-工作流)
  - [场景 4：修改 RTS 核心玩法逻辑的红线与规范](#场景-4修改-rts-核心玩法逻辑的红线与规范)
  - [场景 5：自定义 P2P 联机配置或扩展联机特性消息](#场景-5自定义-p2p-联机配置或扩展联机特性消息)
  - [场景 6：调优或扩展渲染后端（Skia / Slick2D / Android）](#场景-6调优或扩展渲染后端skia--slick2d--android)
  - [常见排错与避坑清单（Pitfalls）](#常见排错与避坑清单pitfalls)

---

## 第一章：项目定位与核心作用

**RWX（Rusted Warfare eXtension）** 是一个基于现代 JVM / Kotlin 跨平台技术栈对经典 RTS 游戏 *Rusted Warfare* 进行开源重建与功能扩展的项目（当前版本 `1.2.0`，兼容原版核心版本码 `176`）。

它的核心价值不是重写一套简单的 Demo，而是在**完整保留原版 RTS 游戏模拟内核、地图、单位与遗留 `.ini` 模组兼容性的前提下**，对跨平台架构、UI 交互、联机穿透、模组生态与工程化构建进行了彻底的现代化改造：

1. **跨平台统一内核**
   - 脱离旧版对 Android SDK（`android.graphics.*`、`Context`、`Activity`）的强绑定。根据 `INHERITED-SYMBOLS.md` 记录，已有 **683 个共享核心类** 完成了平台替身迁移（`Paint`、`ArgbColor`、`Rect`/`RectF`、`Point`/`PointF`、`CoreGameView` 等）。
   - 一套核心游戏逻辑同时运行在 **Desktop（Windows / Linux / macOS）**、**Android（`arm64-v8a`）** 以及用于自动化测试/回归的 **桌面无头模式（Headless）**。
2. **现代 UI 重构**
   - 使用 **Compose Multiplatform + Material 3** 构建跨平台响应式 UI 覆盖层，替代原版陈旧的界面系统。
   - 支持主题配色方案、动画开关、透明度调节、实时背景战斗演示，并允许模组动态注入 Compose HUD、独立窗口与设置面板。
3. **P2P 联机与模组自动传输**
   - 完整保留原版 RUDP（`net.rudp`）与直连联机协议。
   - 新增基于 **WebRTC DataChannel 隧道代理** 的 NAT 穿透 P2P 联机，并内置进房前的模组校验、断点续传、事务安装与自动启用机制。
4. **JVM 模组生态与资产保护**
   - 同时支持原版 `.ini` 遗留模组（`LegacyModManifest`）和强类型 **JVM 模组**（`mod-api`）。
   - 提供 Kotlin DSL 编写单位（运行期编译为原生 `.ini` 注入引擎）、自定义 `GameMode`、编辑器动作、Render/Audio/Damage/Projectile 等扩展点。
   - 配套命令行工具 `mod-tools`，提供内嵌密钥、对称密钥（`.rwxkey`）和 PKI 证书链 + CRL 吊销列表（`.rwxauthor` / `.rwxpub` / `.rwxcert` / `.rwxcrl`）三种模组资产加密金库模式。
   - 官方内置示例模组 `builtin-mods/area-control` 演示了如何把“区域控制”玩法拆解为独立 JVM 模组。
5. **生态集成与国际化**
   - 内置资源浏览器（`ResourceBrowserRepository`），支持 **RTSBox 搜索 / 周榜** 以及 **Steam 创意工坊**。
   - 桌面端集成 `steamworks4j`（Steam 游戏时长、叠加层等）。
   - 构建期自动从 `assets/i18n/ui*.properties` 生成强类型多语言代码 `I18n.kt`（内置英语 `en`、简体中文 `zh_CN`、俄语 `ru`）。

---

## 第二章：完整技术栈与模块全景

### 2.1 技术栈总表

以下版本均直接核实自 `gradle/libs.versions.toml` 与各子模块 `build.gradle.kts`：

| 层次 | 技术 / 依赖 | 版本 | 作用说明 |
|---|---|---|---|
| **语言与构建** | Java Toolchain | `25` | 根工程与各子模块统一编译目标 JVM 25（Android 开启 `desugar_jdk_libs 2.1.5`） |
| | Kotlin | `2.4.20` | 主力开发语言（JVM / KMP / Serialization / Compose 插件） |
| | Gradle Kotlin DSL + `buildSrc` | - | 多模块管理、版本集中目录与构建期代码生成（i18n、版本号、资产索引） |
| | Android Gradle Plugin (AGP) | `9.3.3` | Android 构建（`compileSdk=37`, `targetSdk=37`, `minSdk=28`, ABI: `arm64-v8a`） |
| **UI 框架** | Compose Multiplatform | `1.12.1` | 跨平台声明式 UI（`:ui` 的 `commonMain` / `jvmMain` / `androidMain`） |
| | Compose Material 3 | `1.9.0` | Material 3 组件与主题系统 |
| | Skiko | `0.150.1` | 桌面端 Skia 图形库绑定（同时支撑 Compose 渲染与 Skia 游戏后端） |
| | `navigationevent-compose` | `1.1.0` | Compose 导航返回事件支持（用于 `jvmTest`） |
| **DI 与异步** | Koin (`koin-core` / `koin-android`) | `4.2.2` | 轻量级依赖注入（分层为 `coreModule` + `desktopModule`/`androidModule`） |
| | `kotlinx-coroutines` | `1.11.0` | `core` / `swing` / `android` / `test` 协程调度 |
| | `kotlinx-serialization-json` | `1.11.0` | JSON 序列化（P2P 信令、资源浏览器、配置等） |
| | `tomlkt` | `0.5.0` | TOML 解析与序列化（`mod.toml`、`p2p.toml`、桌面端偏好存储） |
| **图形与音频** | Skia（桌面可选后端） | Skiko `0.150.1` | 与 Compose 共用画布的纯 Skia 渲染后端，支持录制层缓冲 |
| | Slick2D-LWJGL3（桌面默认后端） | LWJGL `3.4.3` + `lwjgl3-awt 0.2.5` | 基于 OpenGL / GLFW / OpenAL / JAWT + 内嵌 `jogg-0.0.7` / `jorbis-0.0.15` |
| | Android Canvas / OpenGL ES | 系统原生 | Android 双渲染后端，带崩溃计数自动回退机制 + `AndroidMediaMusic` |
| **网络与 P2P** | `net.rudp` | 内置源码 | 继承自原版的可靠 UDP 游戏帧同步传输层 |
| | `dev.onvoid.webrtc:webrtc-java` | `0.18.0` | 桌面端 WebRTC DataChannel 原生库（按 OS/Arch 匹配 classifier） |
| | `io.github.webrtc-sdk:android` | `150.7871.01` | Android 端 WebRTC SDK |
| | Ktor Client (`core` / `cio`) | `3.6.0` | 现代异步 HTTP 客户端（资源浏览器、更新检查、信令） |
| | Apache HttpClient | `4.5.14` | 兼容原版主服务器 HTTP 接口 |
| | Apache Commons Compress | `1.28.0` | 压缩包处理 |
| **平台与日志** | `steamworks4j` | `1.10.0` | 桌面端 Steamworks API 桥接 |
| | SLF4J + Logback | `2.0.20` / `1.6.4` | 桌面端日志系统（`desktop/src/main/resources/logback.xml`） |
| | Timber | `5.0.1` | Android 端日志系统（`FileLoggingTree`） |
| **测试栈** | JUnit Platform / Vintage | `6.1.3` | 测试执行引擎（`useJUnitPlatform()`） |
| | JUnit 4 | `4.13.2` | Android 单元测试兼容 |
| | Robolectric | `4.17` | Android JVM 侧单元测试 |
| | Compose `ui-test` | `1.12.1` | `:ui` 模块桌面端界面测试 |

### 2.2 多模块依赖架构图

```mermaid
flowchart TD
    buildSrc["buildSrc (构建期代码生成)"] -.->|"生成 I18n.kt / AppVersion.kt / assets.txt"| root["根工程 (RWX 1.2.0)"]

    modApi[":mod-api (JVM 模组契约 & Kotlin DSL)"]
    modTools[":mod-tools (资产加密与 PKI CLI 工具)"]
    areaControl[":builtin-mods:area-control (内置区域控制模组)"]
    core[":core (RTS 核心引擎 + App 总控 + P2P + Mod 加载器)"]
    ui[":ui (Compose Multiplatform 界面层)"]
    slick[":slick2d-lwjgl3 (Slick2D 的 LWJGL3 移植层)"]
    desktop[":desktop (Swing + Skia/Slick/Headless + Steam)"]
    android[":android (Activity + Canvas/GLES + Android WebRTC)"]

    modTools --> modApi
    areaControl -.->|"compileOnly"| modApi
    core -->|"api"| modApi
    ui -->|"api"| core
    desktop --> modApi
    desktop --> core
    desktop --> ui
    desktop --> slick
    desktop -.->|"runtimeOnly"| areaControl
    android --> core
    android --> ui
    android -.->|"runtimeOnly"| areaControl
    root -.->|"stageBuiltinMods 复制到 assets/builtin_mods"| areaControl
```

### 2.3 模块职责与代码规模统计

| 目录 / 模块 | Kotlin 文件 | Java 文件 | 其他文件 | 核心职责 |
|---|---:|---:|---:|---|
| `buildSrc` | 4 | 0 | 1 | `AppVersionSupport`、`AssetListGenerationSupport`、`I18nGenerationSupport`、`I18nFileParsers` |
| `:mod-api` | 47 | 0 | 1 | 纯净的 JVM 模组 API 接口（`Api`、`JvmMod`、`GameMode`、`UnitDsl`、22 个 `*Spec.kt`、资产加密格式 `AssetVaultFormat` 等） |
| `:mod-tools` | 1 | 0 | 1 | 独立 CLI 应用 `ModAssetToolKt`，用于生成密钥/CA/证书/CRL 及加密模组 JAR |
| `:builtin-mods:area-control` | 8 | 0 | 2 | 内置 JVM 模组实现（区域控制模式、沙盒编辑、HUD、独立窗口、设置面板、`mod.toml`） |
| `:core` | 207 | 705 | 1 | **心脏模块**：705 个 Java 文件保留原版 RTS 引擎 + RUDP；207 个 Kotlin 文件承载新架构（`app/`、`session/`、`render/`、`p2p/`、`mod/`、`ui/model/`、`ui/host/`、`net/`、`i18n/`、`di/`） |
| `:ui` | 40 | 0 | 45 | KMP Compose UI（`commonMain` 共享页面、`jvmMain` 桌面覆盖层与键位映射、`androidMain` Android 覆盖层） |
| `:slick2d-lwjgl3` | 0 | 247 | 26 | 去除 AWT AppContainer 等过时入口的 Slick2D LWJGL3 渲染与音频基础库（内含 `jogg`/`jorbis`） |
| `:desktop` | 38 | 37 | 14 | 桌面端宿主：`DesktopMain`、`SwingAppHost`、`SkiaGameSession`、`SlickGameSession`、`HeadlessDesktopRunner`、OpenAL 音频、`DesktopWebRtcTunnelProxy`、`SteamBridge` |
| `:android` | 16 | 125 | 18 | Android 宿主：`MainActivity`、`AndroidGameSession`、`AndroidGraphicsEngine`、`AndroidWebRtcTunnelProxy`、Android 侧 GL/Font/Media 适配层 |
| `assets` | 0 | 0 | 1135 | 静态资源：地图、单位、贴图、音乐、音效、着色器、字体、`i18n/`、`translations/`、`builtin_mods/` |

### 2.4 为什么采用 Kotlin + Java 混合架构与语言分工边界

从全仓源码统计看，RWX 是典型的 **Java 为内核基座、Kotlin 为现代外围** 的混合架构：**Java 源文件 `1,114` 个（约占 `75.5%`）** 承接原版 RTS 引擎、Slick2D 与底层图形/音频栈；**Kotlin 源文件 `361` 个（约占 `24.5%`）** 承接跨平台 UI、应用总控、P2P 联机、模组生态与构建期代码生成。

#### 1. 采用 Kotlin 的 4 大技术动因

1. **Compose Multiplatform 编译器插件强绑定**：`:ui` 以及 `:core`、`:desktop`、`:mod-api`、`:builtin-mods:area-control` 均启用了 `kotlin.compose` 插件。`@Composable` 依赖 Kotlin 编译器在编译期改写函数签名并注入重组追踪状态，`javac` 无法编译或直接调用。
2. **KMP 跨平台 UI 共享**：`:ui` 通过 `commonMain` 编写一套全部页面，仅在 `jvmMain` 与 `androidMain` 处理极少量平台差异（字体、覆盖层挂载、预览图加载）；纯 Java 没有等价的 `commonMain` + `expect/actual` 编译模型。
3. **现代 Kotlin 生态深度嵌入核心架构**：
   - `kotlinx-coroutines` + `StateFlow<AppUiState>` 驱动全套单向数据流 UI；
   - `data class` 的不可变属性与 `copy()` 支撑 `AppUiState`、`SessionLoadState` 等多字段状态快照；
   - `Koin` 依赖注入、`Ktor Client CIO`、`kotlinx-serialization` + `tomlkt`；
   - `:mod-api` 的 `UnitDsl`（`@DslMarker` + 带接收者 Lambda）以及 `OwnedRegistry::class.sealedSubclasses` 密封接口全量反射回收。
4. **与原版 Java 100% 同仓零开销互操作**：原版反编译出的 Java 代码与新编写的 Kotlin 代码在同一个 Gradle 模块内双向直调，实现“老引擎尽量不动大手术、新架构全面用 Kotlin 演进”。

#### 2. “能否全部换成 Java？”客观评估

**结论**：**在保留当前 Compose Multiplatform 技术栈的前提下不能；若推翻现有 UI 与周边依赖库，技术上可行但工程成本极高、得不偿失。**

| 范围 | 文件数 | 能否换成 Java | 真实改造成本 |
|---|---:|---|---|
| **原版 RTS 核心 / Slick2D / 底层渲染音频** | `1,114` `.java` | **本来就是 Java** | 无需改动 |
| **`:ui` 跨平台界面 & 内置模组 Compose UI** | `48` `.kt`（`40 + 8`） | **不换框架不行** | 必须放弃 Compose，退回桌面 Swing/JavaFX + Android XML/View 两套独立 UI，双端维护成本翻倍 |
| **`:core` / `:desktop` / `:android` 业务、P2P 与桥接** | `261` `.kt`（`207 + 38 + 16`） | 技术上可以（Java 25） | 需全面换库重写：`Coroutines/StateFlow` → 虚拟线程 + 自研观察者；`Ktor` → `java.net.http.HttpClient`；`Koin` → Dagger/Guice 或手写工厂；`kotlinx-serialization`/`tomlkt` → Jackson/Gson + TomlJ；多字段 `data class.copy()` 改手写 Builder/Wither |
| **`:mod-api` / `:mod-tools` / `buildSrc`** | `52` `.kt`（`47 + 1 + 4`） | 技术上可以 | `UnitDsl` 需退化为 Java Builder；`api.ui.registerHud/Window` 的 Compose 扩展能力需推翻重设计；现有内置模组 `area-control` 失效 |

#### 3. 开发者语言分工边界建议

- **优先直接写 Java**：修改原版 RTS 玩法、单位属性/AI/寻路/战斗、局内 HUD 逻辑或 RUDP 帧同步（`core/src/main/java/com/corrodinggames/rts/`），以及编写**不带自定义 Compose 界面**的 JVM 模组（JVM 字节码完全互通，可直接用 Java 继承 `JvmMod`、实现 `GameMode`）。
- **必须/建议使用 Kotlin**：新增或修改 `:ui` Compose 页面与主题、应用总控与 `SceneHost`/`ViewModel`、P2P WebRTC 隧道代理、模组 Compose HUD/窗口/设置面板、使用 `UnitDsl` 声明式编写单位，以及 `buildSrc` 构建插件扩展。

---

## 第三章：核心工作原理深度剖析

### 3.1 启动流程与 Koin 依赖注入分层

RWX 采用 **“平台壳注入能力 + 核心层统一编排”** 的双层 Koin DI 架构：

- **通用层**：`coreModule`（`core/src/main/kotlin/io/github/rwx/di/CoreModules.kt`）注册跨平台仓库（`GameSettingsRepository`、`ModRepository`、`ResourceBrowserRepository`、`UpdateRepository`）以及各个页面的 `SceneHost` 工厂和 `ViewModelFactory`。
- **桌面层**：`desktopModule`（`desktop/src/main/kotlin/io/github/rwx/di/DesktopModules.kt`）注册 `DesktopWebRtcTunnelProxy` 工厂、`DesktopPlatformBridge`、`TomlPreferenceStorage`，并根据 `--render-backend` 与偏好设置选择 `SkiaGameSession`、`SlickGameSession` 或 `HeadlessGameSession` 作为 `GameSession` 单例。
- **Android 层**：`androidModule(context)`（`android/src/main/kotlin/io/github/rwx/di/AndroidModules.kt`）注册 `AndroidWebRtcTunnelProxy`、`AndroidPlatformBridge` 和带崩溃回退策略的 `AndroidGameSession`。

```mermaid
flowchart LR
    subgraph Desktop["桌面入口 DesktopMain.kt"]
        D1["解析 AppOptions"] --> D2{"options.headless?"}
        D2 -->|"是"| DH["HeadlessDesktopRunner.run()"]
        D2 -->|"否"| D3["startKoin(coreModule, desktopModule)"]
        D3 --> D4["初始化 SteamBridge / FontMetrics / Settings"]
        D4 --> D5["EDT 创建 SwingAppHost"]
    end

    subgraph Android["Android 入口 MainActivity.kt"]
        A1["onCreate 获取 AndroidGameSession"] --> A2["挂载 FrameLayout + ComposeView"]
        A2 --> A3["创建 AndroidFrameScheduler"]
        A3 --> A4["预热 P2PLobbyService"]
    end

    D5 --> Install["installApp() (core/app/App.kt)"]
    A4 --> Install

    Install --> Boot["createAppBootstrap(): 构建所有 SceneHost 与 Controller"]
    Boot --> Router["ActionRouter.install(): 绑定 9 大类 UI Action 路由"]
    Router --> Loop["FrameLoopInstaller.install(): 启动 FrameDriver + CoreEventDispatcher"]
```

**关键文件**：
- `desktop/src/main/kotlin/io/github/rwx/DesktopMain.kt`
- `desktop/src/main/kotlin/io/github/rwx/headless/HeadlessDesktopRunner.kt`
- `android/src/main/kotlin/io/github/rwx/MainActivity.kt`
- `core/src/main/kotlin/io/github/rwx/app/App.kt`
- `core/src/main/kotlin/io/github/rwx/app/AppBootstrap.kt`
- `core/src/main/kotlin/io/github/rwx/app/ActionRouter.kt`
- `core/src/main/kotlin/io/github/rwx/app/FrameLoopInstaller.kt`

### 3.2 遗留 Java RTS 引擎与现代 Kotlin 平台的解耦机制

原版 *Rusted Warfare* 代码深度耦合了 `android.graphics.*`、`android.content.Context` 和 `android.app.Activity`。RWX 通过三层隔离将其变为纯平台无关内核：

1. **平台替身层（Type Shims）**（详见 `INHERITED-SYMBOLS.md`）：
   - 绘图语义替身：`io.github.rwx.render.canvas` 下的 `Paint`、`Typeface`、`ArgbColor`、`ColorFilter`、`BlendColorFilter`、`MultiplyAddColorFilter`、`CanvasBlendMode`、`GameFontMetrics`。
   - 几何替身：`io.github.rwx.geometry` 下的 `Point`、`PointF`、`Rect`、`RectF`、`Viewport`。
   - 视图与系统替身：`io.github.rwx.platform.CoreGameView` 合并了原有的 `Activity + GameView`；`GameEngine.init()`、`SoundEngine.loadSounds()` 等方法移除了 `Context` 参数；`Log`/`Build`/`Debug` 迁入 `com.corrodinggames.rts.gameFramework.utility`。
2. **平台桥接接口 `PlatformBridge`**（`core/src/main/kotlin/io/github/rwx/PlatformBridge.kt`）：
   - 统一抽象存储（`PlatformStorage` 虚拟路径映射 `/SD/rustedWarfare/`、`/LOCAL/` 等）、偏好存储（`PreferenceStorage`）、音频（`PlatformAudio`）、日志（`AppLogger`）、崩溃上报（`CrashReporter`）、文件选择器（`PlatformFilePickerHost`）、模组隔离类加载器（`createModClassLoader`）与外链打开（`openUrl`）。
3. **`GameSession` 并发安全状态机**（`core/src/main/kotlin/io/github/rwx/session/GameSession.kt`）：
   - 使用 **无锁 CAS 循环** 更新 `AtomicReference<SessionLoadState>`，保证地图加载/切换状态在多线程间读取时始终是一致的不可变快照。
   - `gameLock` **仅保护引擎实例访问**，不保护 UI 读取的加载状态。
   - 引入 `isEngineBusyForUiReads()`：当模组重载、引擎预加载或异步加载地图时，UI 帧循环直接返回缓存快照（`publishedBattleRoom` / `publishedPlayerList` / `publishedChatHistory`），绝不卡死界面线程。
   - 提供可覆写的 `runEngineCommand()` / `postEngineCommand()`：对于拥有独立渲染线程且不持 `gameLock` 的 Slick2D 后端，可把 UI 发起的引擎调用安全投递到渲染线程执行。

### 3.3 多后端渲染管线与 Compose 混合合成

所有后端都实现统一接口 `com.corrodinggames.rts.gameFramework.graphics.GraphicsEngine`，并通过 `GraphicsBackendCapabilities` 声明自身能力（如是否支持固定像素层缓冲、平滑战争迷雾、Shader 后处理、团队着色器等）：

| 后端 | 实现类 | Shader / 团队着色器 | 窗口与 Compose 合成方式 |
|---|---|---|---|
| **Desktop Skia** | `SkiaGraphicsEngine` + `SkiaGameSession` | `false`（走 CPU 团队染色路径） | `SwingAppHost` 中将 `SkiaGameView` 与 `skiaOverlayContent` 合并到同一个 `ComposePanel` 中，共享 Skia `Canvas` 绘制，支持录制层缓冲（`RenderTargetMode.IMMEDIATE`） |
| **Desktop Slick2D**（默认） | `SlickGraphicsEngine` + `SlickGameSession` | `supportsShaderEffects() = true`、`supportsTeamShaders() = true`、`supportsPostProcessing() = false` | `SwingAppHost` 使用 `JLayeredPane` 分层叠加：底层 `SlickAwtGLCanvas`（`EmbeddedSlickGameContainer`）、中间 `SlickSnapshotPanel`（过渡快照）、上层 `ComposeTexturePanel`（离屏 Compose 覆盖层） |
| **Desktop Headless** | `HeadlessGameSession` | 无图形输出 | `java.awt.headless=true`，60 FPS 固定步长 `LockSupport.parkNanos` 驱动 `session.step()`，用于服务端/CI/回放回归 |
| **Android Canvas / OpenGL ES** | `AndroidGraphicsEngine` + `AndroidGameSession` | `OPENGL_ES` 时 `GPU` 目标返回 `true`；`CANVAS` 返回 `false` | `FrameLayout` 叠加原生 `presenter.view` 与 `ComposeView`；`selectedAndroidRenderBackend()` 内置崩溃兜底：仅当 `useOpenGlPreference && incompleteLoadAttempts <= 3 && loadsSinceNormalExit <= 15` 才启用 OpenGL ES，否则自动降级为 `CANVAS` |

### 3.4 单向数据流 UI 架构（MVI / SceneHost 模式）

RWX 把 **状态管理（`:core`）** 与 **视图渲染（`:ui`）** 彻底分离，实现跨平台 100% 复用 UI 逻辑：

```mermaid
flowchart LR
    Action["用户交互 → 派发 AppAction (如 MainMenuAction / BattleRoomAction)"]
    Router["ActionRouter & 各业务 Controller (core/app/)"]
    StateHost["SceneHost / ViewModel (core/ui/host & model)"]
    UiState["不可变快照 AppUiState (StateFlow)"]
    Compose[":ui Compose Multiplatform 页面渲染"]
    GameInput["游戏画布输入转发"]

    Compose -->|"emit action"| Action
    Action --> Router
    Router -->|"调用 GameSession / Repository"| StateHost
    StateHost -->|"汇总生成"| UiState
    UiState -->|"collectAsState"| Compose
    UiState -->|"forwardsInputToGame / inGameOverlay"| GameInput
```

**核心输入与叠加控制规则**（`core/src/main/kotlin/io/github/rwx/ui/AppUiState.kt`）：
- `canInteractWithScreen`：仅当覆盖层可见且没有 `dialog` / `loadingDialog` 时允许页面交互（弹窗拦截底层输入）。
- `forwardsInputToGame`：仅当 `screen == AppScreen.InGame && canInteractWithScreen` 时，未消费的事件才穿透给底层 RTS 画布（确保模组 HUD 在不挡操作时允许正常点选兵力）。
- `inGameOverlay`：告诉原生宿主（Desktop/Android）在局内是否需要显示覆盖层，以及是否因为弹窗/遗留对话框而暂停游戏逻辑。

### 3.5 P2P WebRTC 联机与模组自动同步原理

RWX 的 P2P 联机巧妙采用 **“本地回环端口 ↔ WebRTC DataChannel 隧道代理”** 架构，因此**无需重写原版 `NetworkEngine` 的帧同步与 RUDP 协议**：

```mermaid
sequenceDiagram
    participant Host as 主机 (P2PLobbyService)
    participant Signal as HTTP 大厅/信令服务 (p2p.toml)
    participant Client as 客户端 (P2PLobbyService)
    participant Transfer as ModTransferEngine / TransferClient

    Host->>Signal: publishRoom(P2PRoomAdvertisement, hostKey, services)
    Host->>Host: proxy.startHostSide(gamePort) + startTransferHost()
    Client->>Signal: 拉取房间列表并 preparePeer(roomId)
    Client->>Signal: 轮询/发送 SDP & ICE 信令 (WebRtcSignalExchange)
    Signal-->>Host: 转发 Offer / Candidate
    Host-->>Signal: 返回 Answer / Candidate
    Signal-->>Client: 转发 Answer / Candidate
    Note over Host,Client: WebRTC DataChannel 隧道建立 (STUN/TURN)
    opt 主机开启模组同步且客户端缺失/不一致
        Client->>Transfer: openTransfer(peer)
        Transfer->>Host: 校验必需单位哈希/模组清单
        Host-->>Transfer: 分片断点续传 (ResumableDownload)
        Transfer->>Client: InstallTransaction 原子安装并切换启用列表
    end
    Client->>Client: connectPreparedPeer() 开启本地 127.0.0.1:<port>
    Client->>Client: 原版 NetworkEngine 直连 127.0.0.1:<port>
```

**关键机制**：
- 默认配置位于运行根目录下的 `p2p.toml`（由 `P2PConfigLoader` 自动生成），默认信令端点为 `https://p2p-lobby-services.shuangx339.workers.dev`，默认 STUN 为 `stun:stun.l.google.com:19302` 与 `stun:stun1.l.google.com:19302`。
- 传输侧（`core/src/main/kotlin/io/github/rwx/p2p/transfer/`）包含 `TransferIdentity`（公钥签名身份校验）、`ArtifactCache`、`ResumableDownload` 与 `InstallTransaction`（失败自动回滚模组启用状态）。
- 平台工厂通过 `WebRtcTunnelProxy.registerFactory(...)` 解耦，桌面端使用 `DesktopWebRtcTunnelProxy`，Android 端使用 `AndroidWebRtcTunnelProxy`。

### 3.6 JVM 模组加载、DSL 单位编译与资产加密金库原理

#### 1. 模组发现、拓扑排序与类加载隔离
`JvmModLoader`（`core/src/main/kotlin/io/github/rwx/mod/JvmModLoader.kt`）的执行流程：
1. 读取模组 JAR 内的 `mod.toml`（解析 `id`、`name`、`version`、`author`、`description`、`dependencies`、`priority`、`entrypoint`、`thumbnail`）。
2. 为每个模组构建专属 `ApiImpl` 实例，绑定 `workDir` 与资产金库 `JvmModAssetStore`。
3. **隔离加载**：
   - 内置模组（`builtin`）：共享 `platformClassLoader`；
   - 桌面外部模组：`URLClassLoader` 加载 `.class`；
   - Android 外部模组：`DexClassLoader` 加载 JAR 内的 `classes.dex`（`cleanupModClassLoaderCache` 会自动清理失效的 dex/odex 缓存）。
4. 使用 **Kahn 拓扑排序** 解析 `dependencies`，同入度节点按 `priority` 降序排列，若检测到循环依赖则记录告警并跳过异常节点。
5. 实例化无参构造的 `JvmMod` 子类，注入 `manifest`、`api`、`classLoader`，注册到 `ModRegistry` 后调用 `mod.init()`。

#### 2. 生命周期与一键安全回收（`OwnedRegistry`）
`ModRegistry`（`core/src/main/kotlin/io/github/rwx/mod/registry/ModRegistry.kt`）通过密封接口 `OwnedRegistry` 统一管理所有扩展注册表（如 `AudioRegistry`、`DamageRegistry`、`EditorActionRegistry`、`FeatureRegistry`、`GameModeRegistry`、`ProjectileObserverRegistry`、`RenderRegistry`、`TeamActionRegistry`、`TerrainRegistry`、`TurretFireCycleObserverRegistry`、`UiRegistry` 等）。  
当模组停用或卸载时，`ModRegistry.release(owner)` 会递增 `callbackEpoch` 使旧回调失效，并遍历所有 `OwnedRegistry` 按 `owner: ApiImpl` 一键撤销该模组注册的全部内容、定时任务与事件监听器，防止内存泄漏与热重载残留。

#### 3. Kotlin DSL → 原生 `.ini` 单位编译
- **构建期**：`:mod-api` 的 `generateIniSpecMetadata` 任务扫描 `specs/*Spec.kt` 中的 `// Template:` / `// Directive:` / `// Example:` 注释与属性定义，自动生成 `GeneratedIniSpecKeys.kt`。
- **运行期**：模组使用 `api.units.unit("my_tank") { core { ... }; graphics { ... }; turret("main") { ... } }` 编写强类型定义；`UnitIniCompiler.compile()` 将其编译为标准 `.ini` 文本（若未设置 `copyFrom`，自动补全 `[core]`/`[graphics]`/`[movement]`/`[attack]` 默认值，并冻结 `UnitExtensionBindings`）。
- **激活校验**：`ApiImpl.materializeDeclarations()` 将生成的 `.ini` 注入原版 `ModManager` / `CustomUnitConfig`，随后 `verifyUnitDeclarationsActivated()` 强制校验 `UnitTypeEnum.ae` 注册表、归属权以及 `[canBuild_*]` 建造目标链路是否完整。

#### 4. 资产加密金库（`mod-tools` + `JvmModAssetStore`）
为保护付费或原创模组的美术/音频/配置资产，`mod-tools` 支持三种封装模式，由 `JvmModAssetStore` 在运行期按需校验并流式解密：
- `--embedded-key`：内嵌对称密钥（防随意解包）。
- `--symmetric-key <private.rwxkey>`：独立对称密钥授权（玩家导入 `.rwxkey` 解锁）。
- `--pki-author <authority.rwxauthor> --recipient <recipient.rwxcert>... --crl-url <https-url>`：PKI 证书链加密，结合在线吊销列表（CRL，`.rwxcrl`）实现按用户签发与吊销授权。

### 3.7 构建期代码生成管线（buildSrc）

| Gradle 任务 | 输入 | 输出 | 作用 |
|---|---|---|---|
| `generateI18nSources` | `assets/i18n/ui.properties` 及 `ui_*.properties` | `core/src/main/kotlin/io/github/rwx/i18n/I18n.kt` | 校验多语言键一致性并生成强类型层级调用对象（如 `I18n.common.ok()`） |
| `generateAppVersionSource` | `gradle.properties` 中的 `version` | `AppVersion.kt` + Android `versionCode` | 统一桌面、Android、元数据版本号 |
| `stageBuiltinMods` | `:builtin-mods:area-control` 的 JAR 产物 | `assets/builtin_mods/area-control.jar` | 将内置 JVM 模组打包进运行时资产目录 |
| `generateAssetList` | `assets/` 全目录（排除 `assets.txt`） | `assets/assets.txt` | 生成静态资产索引清单（桌面与 Android 打包前置依赖） |
| `generateIniSpecMetadata`（`:mod-api`） | `mod-api/.../specs/*Spec.kt` | `GeneratedIniSpecKeys.kt` | 为 `UnitIniCompiler` 提供强类型字段到原生 `.ini` 键名的映射表 |

### 3.8 与原版铁锈战争的融合机制与反编译范围

RWX 并非通过外挂 Hook 或黑盒依赖 `game-lib.jar` / 原版 APK 来运行，而是采用 **“核心全量反编译 + 外围按需裁剪 + 深度去混淆 + 源码级精准埋点”** 的方式与原版 *Rusted Warfare* 融合。当前仓库已**不依赖任何原版编译产物**（仅存的 3 个 `.jar` 为 `gradle-wrapper.jar` 与 `jogg`/`jorbis` 音频解码库）。

#### 1. 原版代码反编译范围与裁剪统计（实测口径）

| 模块 | Java 文件总数 | 来自原版 `game-lib.jar` | 来自原版 Android `.dex` | 保留与裁剪情况 |
|---|---:|---:|---:|---|
| `:core` | `705` | `685`（另有 `4` 个含其他 JADX 痕迹） | `0` | **核心全量保留**：`game`（339 文件：单位/AI/地图/弹道/自定义单位 INI 引擎）、`gameFramework`（312 文件：主循环/寻路/特效/音频/存档回放/模组/局内 HUD/网络）、`net.rudp`、`debug`（16 文件） |
| `:android` | `125` | `0` | `114` | **仅保留底层图形与触控**：`appFramework`（25 文件：`GameViewOpenGL`、`GLSurfaceViewShared`、`MultiTouchController`、`AndroidSAF` 等）与 `gameFramework` 渲染/字体层（94 文件）；**裁剪了全部原版 Android 页面 `Activity` UI** |
| `:desktop` | `37` | `37` | `0` | **仅保留 OpenAL 音频栈**（`com.corrodinggames.rts.java.OpenALMusic*` 与 `audio.*`）；**裁剪了原版 PC 启动壳与 LibRocket UI** |

- **去混淆现状**：绝大多数文件名与类名已完成语义化重命名（`:core` 下除 `R.java` 外已无混淆短文件名）；仅部分历史方法与内部字段（如 `GraphicsEngine.a()/b()`）保留了原混淆名。

#### 2. 五大源码级融合机制

1. **同仓联合编译 + 平台替身替换**：  
   反编译 Java 源码（`core/src/main/java/com/corrodinggames/rts/`）与现代 Kotlin 代码（`core/src/main/kotlin/io/github/rwx/`）在同一 Gradle 模块内直接联合编译。全 `:core` 共有 **186 个**原版 Java 文件导入了 `io.github.rwx.*`，其中绝大多数仅是绘图/几何替身（`Paint`、`ArgbColor`、`Rect`/`RectF`、`Point`/`PointF`）及移除 `Context` / `Activity` 参数的平台解耦改造（详见 `INHERITED-SYMBOLS.md`）。
2. **外壳反客为主**：  
   原版引擎不再自行掌管窗口、主循环和平台生命周期，而是由 `GameSession` 子类（`SkiaGameSession` / `SlickGameSession` / `AndroidGameSession` / `HeadlessGameSession`）从外侧驱动 `GameEngine` / `GameLogic`；渲染通过 `GraphicsEngine` 接口落到各后端，偏好设置与文件读写经 `SettingsEngine` → `PreferenceStorage`、`FileHelper`/`FileLoader` → `LegacyAssetBridge` 桥接至平台层。
3. **局外 UI 全面替换 + 局内 UI 双向桥接**：  
   主菜单、选图、联机大厅、房间、设置、模组管理、资源浏览器、回放列表全部由 `:ui`（Compose Multiplatform）重写替代；局内 HUD（小地图、框选、建造栏）沿用原版 `GameInterfaceRenderer` 与 `GameUI`，当局内触发暂停、聊天、保存、投降、玩家列表、返回房间或联机状态更新时，经 `InGameMenuController`、`CoreUiEventQueue`、`BattleRoomUiBridge`、`ServerListUiBridge` 通知 Compose 层弹出覆盖界面。
4. **30 个核心 Java 文件“精准埋点”嫁接 JVM 模组**：  
   剔除纯绘图与几何替身后，整个 `core/src/main/java/com/corrodinggames/rts/` 中**只有 30 个关键 Java 文件**直接引用了 RWX 业务层 Hook，侵入面高度克制（详见下表）。
5. **网络层零破坏隧道融合**：  
   原版 `NetworkEngine` 与 `net.rudp` 帧同步协议保持原样；P2P 联机通过 `P2PLobbyService` + `WebRtcTunnelProxy` 建立 WebRTC DataChannel 隧道后，在客户端本机监听 `127.0.0.1:<port>` 交给原版 `NetworkEngine` “直连”，实现无侵入 NAT 穿透。

#### 3. 30 个核心 Java 文件精准埋点分类清单

| 融合职责 | 涉及的原版 Java 文件（相对 `core/src/main/java/com/corrodinggames/rts/`） | 接入的 RWX 组件 / 桥接 |
|---|---|---|
| **主循环与事件调度** | `game/GameLogic.java` | `ModScheduler`、`UnitEventRuntime`、`CommandQueue`、`UiRegistry`、`CoreGameView`、`InGameMenuController`、`AppMetadataBridge`、`PlatformBridge` |
| **模组系统合并** | `gameFramework/mod/ModManager.java`、`gameFramework/mod/ModInfo.java` | `JvmModLoader`、`JvmMod`、`ModRegistry`、`UnitEventRuntime`、`ModScheduler`、`UiRegistry`、`LegacyModManifest`、`LegacyAssetBridge` |
| **战斗 / 渲染 / 炮塔拦截** | `game/units/custom/CustomUnit.java`、`game/Projectile.java`、`gameFramework/effects/Effect.java` | `DamageRegistry`、`RenderRegistry`、`ProjectileObserverRegistry`、`TurretFireCycleObserverRegistry`、`UnitEventRuntime`、`UnitRenderLayer` |
| **自定义模式 / 编辑器 / 指令** | `gameFramework/mission/MissionEngine.java`、`game/units/EditorOrBuilder.java`、`gameFramework/Command.java`、`gameFramework/CommandController.java` | `MissionHooks`、`EditorHooks`、`TeamActionRegistry`、`CommandQueue` |
| **加密资产透明读取** | `game/units/custom/CustomUnitConfigParser.java`、`gameFramework/graphics/ShaderProgram.java` | `JvmModAssetBridge` |
| **局内 / 引擎 / 联机 UI 桥接** | `gameFramework/GameEngine.java`、`gameFramework/ui/EndGameScreen.java`、`gameFramework/ui/GameInterfaceRenderer.java`、`gameFramework/network/NetworkEngine.java`、`gameFramework/network/NetworkConnection.java`、`gameFramework/network/MasterServerClient.java`、`gameFramework/network/GetOwnInfoRunnable.java`、`gameFramework/network/ServerInfo.java` | `CoreUiEventQueue`、`InGameMenuController`、`BattleRoomUiBridge`、`ServerListUiBridge`、`CoreGameView`、`MapMetadata`、`AppMetadataBridge`、`GlobalLogger` |
| **平台存储 / 设置 / 音频 / 网络基础** | `game/map/TileMap.java`、`gameFramework/GameStateManager.java`、`gameFramework/SettingsEngine.java`、`gameFramework/audio/AndroidSoundFactory.java`、`gameFramework/file/FileHelper.java`、`gameFramework/file/FileLoader.java`、`gameFramework/network/HttpClientManager.java`、`gameFramework/utility/AssetIndex.java`、`gameFramework/utility/ZipHelper.java`、`gameFramework/utility/saf/SafFileLoader.java` | `LegacyAssetBridge`、`SafPlatformBridge`、`PreferenceStorage`、`PlatformBridge`、`PlatformAudio` |

---

## 第四章：项目源码解读实战教程

### 4.1 五阶段渐进式阅读路线

面对超过 1,300 个源文件的混合代码库，建议按 **“外围框架 → 总控调度 → 渲染会话 → UI 层 → 扩展子系统”** 的顺序切入，不要一上来就钻进 `core/src/main/java` 的 705 个遗留文件。

#### 阶段 1：全局构建与双端入口（预计 30 分钟）
- **必读文件**：
  1. `settings.gradle.kts`、`build.gradle.kts`、`gradle/libs.versions.toml`
  2. `desktop/src/main/kotlin/io/github/rwx/DesktopMain.kt`
  3. `desktop/src/main/kotlin/io/github/rwx/di/DesktopModules.kt`
  4. `android/src/main/kotlin/io/github/rwx/MainActivity.kt`、`android/src/main/kotlin/io/github/rwx/di/AndroidModules.kt`
  5. `core/src/main/kotlin/io/github/rwx/di/CoreModules.kt`
- **关注重点**：哪些依赖放 `coreModule`，哪些能力必须下沉到平台模块；`DesktopMain` 如何在 `Skia` / `Slick` / `Headless` 之间分叉。
- **自检题**：如果要在启动时读取一个新命令行参数并在 `:core` 的某个 `Controller` 里使用，应该改哪些文件？（提示：`AppOptions.kt` → `DesktopModules.kt` 已将 `options` 注入 Koin 或通过 `installApp` 参数传入）

#### 阶段 2：应用总控与帧驱动（预计 45 分钟）
- **必读文件**：
  1. `core/src/main/kotlin/io/github/rwx/app/App.kt`
  2. `core/src/main/kotlin/io/github/rwx/app/AppBootstrap.kt`
  3. `core/src/main/kotlin/io/github/rwx/app/ActionRouter.kt`
  4. `core/src/main/kotlin/io/github/rwx/app/FrameLoopInstaller.kt`
- **关注重点**：`installApp()` 如何将所有 `SceneHost`、`Controller`、`ActionRouter` 和 `FrameDriver` 串联成闭环。
- **自检题**：为什么 `ActionHandlers` 里面全是可变的 Lambda 属性？（提示：为了解决 `SceneHost` 构造与 `ActionRouter` 之间的循环依赖，先建 Host 占位，再由 `ActionRouter.install()` 统一赋值）

#### 阶段 3：引擎会话与多后端渲染（预计 1 小时）
- **必读文件**：
  1. `INHERITED-SYMBOLS.md`（建立新旧符号对照认知）
  2. `core/src/main/kotlin/io/github/rwx/session/GameSession.kt`（先读前 250 行）
  3. `core/src/main/kotlin/com/corrodinggames/rts/gameFramework/graphics/GraphicsEngine.kt`
  4. `core/src/main/kotlin/io/github/rwx/render/SkiaGraphicsEngine.kt`（对照 `SlickGraphicsEngine.kt`、`AndroidGraphicsEngine.kt`）
  5. `desktop/src/main/kotlin/io/github/rwx/SwingAppHost.kt`
- **关注重点**：`GameSession` 的锁策略与 `SessionLoadState` 无锁快照；Skia 模式与 Slick2D 模式在 `SwingAppHost` 里的图层结构差异。
- **自检题**：为什么 `SkiaGraphicsEngine` 的 `supportsShaderEffects()` 返回 `false` 而 `SlickGraphicsEngine` 返回 `true`？（提示：Skia 后端不支持 GLSL 着色器特效，引擎据此自动切回 CPU 团队染色路径）

#### 阶段 4：Compose UI 与状态流转（预计 45 分钟）
- **必读文件**：
  1. `core/src/main/kotlin/io/github/rwx/ui/ScreenNavigation.kt`
  2. `core/src/main/kotlin/io/github/rwx/ui/AppUiState.kt`
  3. `core/src/main/kotlin/io/github/rwx/ui/host/MainMenuSceneHost.kt`（任选一个你关心的页面对照其 `*ViewModel.kt`）
  4. `ui/src/commonMain/kotlin/io/github/rwx/ui/screen/MainMenuScreen.kt`
- **关注重点**：理解 `AppUiState.forwardsInputToGame` 与 `inGameOverlay` 是怎么控制局内 HUD 既能点击按钮又能不挡鼠标框选单位的。

#### 阶段 5：扩展子系统二选一深入（预计 1 小时）
- **路线 A — JVM 模组开发**：`mod-api/.../Api.kt` → `mod-api/.../GameModes.kt` → `mod-api/.../UnitDsl.kt` → `core/.../mod/JvmModLoader.kt` → `core/.../mod/registry/ModRegistry.kt` → `builtin-mods/area-control/.../AreaControlMod.kt`（最完整的官方范本）。
- **路线 B — P2P 与资源传输**：`core/.../p2p/P2PConfig.kt` → `core/.../p2p/WebRtcTunnelProxy.kt` → `core/.../p2p/P2PLobbyService.kt` → `core/.../p2p/transfer/ModTransferEngine.kt`。

### 4.2 典型调用链路追踪示例

**示例：玩家在主菜单点击“遭遇战 → 选地图 → 进入游戏”的完整链路**
1. `:ui` 的 `MainMenuScreen` 触发回调 → 派发 `MainMenuAction` 到 `ActionHandlers.menu`。
2. `ActionRouter.handleMenuAction()` 通过 `MainMenuNavigation.outcomeFor(action)` 得到 `NavigateToLevelSelect`，更新 `battleRoomController.selectedMode` 与 `levelSelectSceneHost.updateMaps(mode)`，调用 `navigator.navigateTo(AppScreen.LevelSelect)`。
3. 玩家在 `LevelSelectScreen` 选择地图 → `ActionRouter.handleLevelSelectStartGame()` 调用 `battleRoomController.prepareForMap(map)` 并导航到 `AppScreen.BattleRoom`。
4. 玩家点击开始 → `ActionRouter.handleBattleRoomAction()` 命中 `BattleRoomOutcome.StartGame` → `battleRoomLaunchController.startBattleRoomGame()`。
5. `GameSession` 异步加载地图（期间 `isEngineBusyForUiReads()` 为 `true`，UI 不会阻塞），加载完成后 `FrameDriver` / `GameReadyController` 切换视图到 `AppScreen.InGame`，`SwingAppHost` / `AndroidGameSession` 显示游戏画布并按 `AppUiState.forwardsInputToGame` 放开输入转发。

---

## 第五章：开发环境搭建、运行调试与打包操作步骤

### 5.1 前置环境要求

- **JDK 25**（推荐 Eclipse Temurin 25；CI `.github/workflows/ci.yml` 固定使用 `temurin` `25`）
- **Git**
- **Android SDK**（仅构建 `:android` 时需要）：SDK Platform API `37` 及对应 Build Tools

### 5.2 常用 Gradle 命令速查表

> Windows PowerShell 下请使用 `.\gradlew.bat` 代替 `./gradlew`。

| 操作 | 命令 | 产物 / 说明 |
|---|---|---|
| 运行桌面端（开发调试） | `./gradlew :desktop:run` | 自动依赖资产生成与内置模组打包 |
| 运行桌面端并传参 | `./gradlew :desktop:run --args="--render-backend=skia --no-steam"` | 见下节 CLI 参数表 |
| 无头模式运行指定地图 | `./gradlew :desktop:run --args="--headless --map=<地图路径> --ticks=600"` | 无窗口、60 FPS 跑完指定 tick 后退出 |
| 运行核心与桌面测试 | `./gradlew :core:test :desktop:test` | JUnit Platform 执行 |
| 桌面端系统发行包 | `./gradlew :desktop:packageDistributionForCurrentOS` | 产物在 `desktop/build/compose/binaries`（Win: `.exe`/AppImage，macOS: `.dmg`/AppImage，Linux: `.deb`/AppImage） |
| 桌面端单文件 UberJar | `./gradlew :desktop:packageUberJarForCurrentOS` | 仅包含当前 OS 原生库（LWJGL / WebRTC） |
| Android Release APK | `./gradlew :android:assembleRelease` | 正式签名需配置 `KEYSTORE_FILE`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD` 环境变量（或对应 Gradle 属性） |
| 重新生成多语言代码 | `./gradlew generateI18nSources` | 输出 `core/src/main/kotlin/io/github/rwx/i18n/I18n.kt` |
| 运行模组资产加密工具 | `./gradlew :mod-tools:run --args="--help"` | 查看 `keygen` / `pki` / `encrypt` 全量用法 |

### 5.3 桌面端 CLI 调试参数速查表

直接摘录自 `core/src/main/kotlin/io/github/rwx/app/AppOptions.kt`：

| 参数 | 可选值 / 示例 | 作用 |
|---|---|---|
| `--render-backend=<id>` | `skia` / `slick` / `headless` | 强制指定渲染后端（覆盖用户偏好） |
| `--headless` | 布尔开关 | 启用无头模式（等价 `--render-backend=headless`） |
| `--map=<path>` | 仅 headless | 指定无头加载的地图路径 |
| `--ticks=<N>` | 仅 headless，正整数 | 运行指定 tick 数后自动退出 |
| `--screen=<name>` | `main-menu`, `level-select`, `replay-select`, `settings`, `loading`, `paused`, `in-game`, `multiplayer`, `mods`, `resource-browser`, `battleroom` | 启动后直接跳转的目标页面 |
| `--level-mode=<mode>` | `campaign`, `skirmish`, `challenge`, `survival`, `custom` | 预选关卡模式 |
| `--settings-page=<page>` | `display`, `audio`, `gameplay`, `keys`, `theme` | 直达指定设置子页 |
| `--color-scheme=<id>` | 注册表中的配色 ID | 临时指定 UI 配色方案 |
| `--no-steam` | 布尔开关 | 禁用 Steamworks 初始化 |
| `--join-server=<addr>` | `host:port` | 启动后自动加入指定原版服务器 |
| `--auto-replay=<file>` | 回放文件名 | 启动后自动播放指定回放 |
| `--demo-dialog` | 布尔开关 | 启动时弹出测试对话框 |

### 5.4 用户数据目录与配置文件位置

源自 `desktop/src/main/kotlin/io/github/rwx/DesktopPlatform.kt` 与 `core/src/main/kotlin/io/github/rwx/p2p/P2PConfig.kt`：

| 平台 | 本地数据目录（`defaultLocalBaseDir`） | 关键子目录与文件 |
|---|---|---|
| **Windows** | `%APPDATA%\rwx`（回退 `%USERPROFILE%\rwx`） | `mods/units`、`mods/maps`、`saves`、`replays`、`cache`、`logs`、`p2p.toml`（位于 `rootDir`）、`*.toml` 偏好文件 |
| **macOS** | `~/Library/Application Support/rwx` | 同上（数据目录与本地目录已统一） |
| **Linux** | `$XDG_DATA_HOME/rwx`（默认 `~/.local/share/rwx`） | 同上 |

> **日志环境变量**（桌面端）：可通过 `RWX_LOG_DIR`、`RWX_LOG_LEVEL`（默认 `INFO`）、`RWX_CONSOLE_LOG_LEVEL`、`RWX_THIRD_PARTY_LOG_LEVEL`（默认 `WARN`）、`RWX_ASSETS_DIR` 覆盖默认路径与级别。

---

## 第六章：项目扩展与二次修改实战手册

### 场景 1：开发一个新的 JVM 模组（外部 JAR 或内置模组）

#### 操作步骤

1. **创建模组工程 / 子模块**  
   在 `build.gradle.kts` 中配置 `compileOnly` 依赖（不要把 `mod-api` 打进模组 JAR）：
   ```kotlin
   plugins {
       id("java-library")
       alias(libs.plugins.kotlin.jvm)
       alias(libs.plugins.kotlin.compose) // 若需注册 Compose UI / HUD
   }

   dependencies {
       compileOnly(project(":mod-api"))
       compileOnly(libs.compose.runtime)
       compileOnly(libs.compose.foundation)
       compileOnly(libs.compose.material3)
   }
   ```
2. **编写 `src/main/resources/mod.toml`**（字段参照 `builtin-mods/area-control/src/main/resources/mod.toml`）：
   ```toml
   id = "my-mod"
   name = "My Custom Mod"
   description = "Demo JVM mod for RWX."
   version = "1.0.0"
   author = "YourName"
   dependencies = []
   priority = 0
   entrypoint = "io.github.mods.mymod.MyMod"
   ```
3. **实现 `JvmMod` 入口类**（必须提供**公共无参构造器**）：
   ```kotlin
   package io.github.mods.mymod

   import io.github.rwx.mod.JvmMod
   import io.github.rwx.mod.api.*

   class MyMod : JvmMod() {
       override fun init() {
           // 1) 使用强类型 Kotlin DSL 定义单位（运行期编译为原生 .ini）
           api.units.unit("my_scout") {
               core {
                   price = 250
                   maxHp = 180
                   radius = 12
                   buildSpeed = 12.0
               }
               movement {
                   movementType = "LAND"
                   moveSpeed = 1.6
               }
           }

           // 2) 可选：注册自定义游戏模式、HUD、独立窗口与设置面板
           // api.rules.registerGameMode(GameModeDefinition(...))
           // api.ui.registerHud("my-mod.hud") { ... }
           // api.ui.registerWindow("my-mod.win", LocalizedText.literal("My Mod")) { ... }
           // api.ui.registerSettingsPanel(LocalizedText.literal("My Mod Settings")) { ... }
       }

       override fun dispose() {
           // 清理自己持有的引用；OwnedRegistry 会自动回收已注册的扩展项与定时任务
       }
   }
   ```
4. **运行与加载方式**：
   - **作为外部模组**：打包 JAR 后放入用户数据目录的 `mods/units/`（或在游戏“模组”页面点击导入）。*注意：Android 端加载外部 JVM 模组使用 `DexClassLoader`，JAR 内必须包含 `classes.dex`。*
   - **作为内置模组**（仿照 `:builtin-mods:area-control`）：
     1. 在 `settings.gradle.kts` 加入 `include(":builtin-mods:my-mod")`；
     2. 在根 `build.gradle.kts` 的 `bundledMods` 中加入 `bundledMods(project(":builtin-mods:my-mod"))`；
     3. 在 `desktop/build.gradle.kts` 与 `android/build.gradle.kts` 的 `dependencies` 中加入 `runtimeOnly(project(":builtin-mods:my-mod"))`。
5. **（可选）使用 `mod-tools` 加密模组资产**：
   ```bash
   # 方式 A：内嵌对称密钥
   ./gradlew :mod-tools:run --args="encrypt my-mod.jar my-mod-enc.jar --embedded-key"

   # 方式 B：独立对称密钥授权
   ./gradlew :mod-tools:run --args="keygen symmetric my.rwxkey"
   ./gradlew :mod-tools:run --args="encrypt my-mod.jar my-mod-enc.jar --symmetric-key my.rwxkey"

   # 方式 C：PKI 证书链 + CRL 吊销列表
   ./gradlew :mod-tools:run --args="keygen authority author.rwxauthor author.rwxpub --name MyStudio"
   ./gradlew :mod-tools:run --args="pki issue author.rwxauthor player.rwxcert player.rwxlicense --subject Player1 --days 30"
   ./gradlew :mod-tools:run --args="encrypt my-mod.jar my-mod-enc.jar --pki-author author.rwxauthor --recipient player.rwxcert --crl-url https://example.com/mod.rwxcrl"
   ```

---

### 场景 2：新增或修改一个 Compose UI 页面 / 设置项

遵循项目单向数据流，**不要在 Compose 页面里直接调用 `GameEngine.getInstance()`**，按以下 6 步形成闭环：

1. **定义屏幕与状态**（`:core`）：
   - 若是新页面：在 `core/src/main/kotlin/io/github/rwx/ui/ScreenNavigation.kt` 的 `AppScreen` 枚举与 `AppScreenLayout.visibilityFor()` 中新增分支；
   - 在 `core/src/main/kotlin/io/github/rwx/ui/AppUiState.kt` 增加对应不可变字段，并补充 `showComposeOverlay` 的显示条件。
2. **编写 `ViewModel` 与 `SceneHost`**（`:core`）：
   - 参考 `core/src/main/kotlin/io/github/rwx/ui/host/MainMenuSceneHost.kt` 创建 `XxxSceneHost` 与 `XxxAction` 密封类；
   - 在 `core/src/main/kotlin/io/github/rwx/di/CoreModules.kt` 注册 `factory { parameters -> XxxSceneHost(...) }`。
3. **接入启动与动作路由**（`:core`）：
   - 在 `core/src/main/kotlin/io/github/rwx/app/AppBootstrap.kt` 的 `ActionHandlers` 与 `AppBootstrap` 中挂载；
   - 在 `core/src/main/kotlin/io/github/rwx/app/ActionRouter.kt` 实现 `handleXxxAction`。
4. **编写跨平台 Compose 页面**（`:ui`）：
   - 在 `ui/src/commonMain/kotlin/io/github/rwx/ui/screen/` 新建 `XxxScreen.kt`（接收不可变 UiState 与 `onAction: (XxxAction) -> Unit`）；
   - 在 `DesktopComposeOverlay` / `AndroidComposeOverlay` 的屏幕分发处挂载该页面（桌面端若需直达测试，可同步在 `AppOptions.screensByArgument` 注册 CLI 名）。
5. **验证**：运行 `./gradlew :desktop:run --args="--screen=<你的页面>"` 快速预览，并用 `:core:test` / `:ui:jvmTest` 检查回归。

---

### 场景 3：新增文案或扩展新语言（i18n 工作流）

1. **编辑资源文件**：
   - `assets/i18n/ui.properties`（默认基准语言 `en`）
   - `assets/i18n/ui_zh_CN.properties`（简体中文）
   - `assets/i18n/ui_ru.properties`（俄语）
   - *新增新语言*：按 `assets/i18n/ui_<locale>.properties` 命名创建，并与 `ui.properties` 保持完全一致的 key 集合。
2. **触发自动校验与代码生成**：
   ```bash
   ./gradlew generateI18nSources
   ```
   `I18nGenerationSupport` 会校验缺失/多余的键，并覆盖生成 `core/src/main/kotlin/io/github/rwx/i18n/I18n.kt`。
3. **在代码中调用**：使用强类型路径如 `I18n.common.ok()`、`I18n.mainmenu.about.openLinkFailed(url)`。
4. **验证**：编译 `:core` 确保所有引用键类型安全，并通过设置页切换语言或修改系统区域查看实际文案。

---

### 场景 4：修改 RTS 核心玩法逻辑的红线与规范

改动 `core/src/main/java/com/corrodinggames/rts/` 时务必遵守以下铁律：

1. **严禁引入 `android.*` 依赖**：几何与绘制一律使用 `io.github.rwx.geometry.*` 与 `io.github.rwx.render.canvas.*`（详见 `INHERITED-SYMBOLS.md`）。
2. **不要重新引入 `Context` / `Activity` 参数**：视图与设置通过 `io.github.rwx.platform.CoreGameView`，资源/文件通过 `PlatformStorage` / `LegacyAssetBridge`。
3. **如需新增平台级系统能力**：先在 `core/.../PlatformBridge.kt` 定义接口，再同步在 `DesktopPlatformBridge`（`:desktop`）和 `AndroidPlatformBridge`（`:android`）实现。
4. **跨线程与 UI 交互安全**：核心引擎在独立线程/锁下运行，不要从引擎线程直接操作 Compose 状态，改为投递事件到 `CoreUiEventQueue` 或经由 `GameSession` 的 `runEngineCommand` / `postEngineCommand`。
5. **维护符号账本**：若重命名或迁移了来自原版 `game-lib.jar` 的类或方法签名，按格式追加记录到 `INHERITED-SYMBOLS.md`。
6. **验证**：用无头模式跑回归检查逻辑是否异常：
   ```bash
   ./gradlew :desktop:run --args="--headless --map=<测试地图> --ticks=600"
   ```

---

### 场景 5：自定义 P2P 联机配置或扩展联机特性消息

1. **免改代码快速自建联机环境**：  
   在运行目录 `p2p.toml` 中配置自建 TURN 中继与 HTTP 大厅/信令服务（结构见 `core/src/main/kotlin/io/github/rwx/p2p/P2PConfig.kt`）：
   ```toml
   [webrtc]
   iceServers = [
     "stun:stun.l.google.com:19302",
     "turn:your_user:your_pass@turn.example.com:3478"
   ]

   [discovery.service]
   enable = true
   urls = ["https://your-lobby-service.example.com"]
   signalPollIntervalMs = 2000
   ```
2. **代码级扩展特性消息**：  
   - 在 `core/src/main/kotlin/io/github/rwx/p2p/FeatureMessages.kt` 与 `FeatureMessageFramer.kt` 定义/编码自定义控制消息；
   - 通过 `WebRtcTunnelProxy.broadcastFeatureMessage()` 进行对等端同步；
   - 若仅是单一模组内的自定义联机逻辑，优先使用 `mod-api` 暴露的 `api.network` 通道，无需改动 `:core`。

---

### 场景 6：调优或扩展渲染后端（Skia / Slick2D / Android）

1. **核心抽象**：`core/src/main/kotlin/com/corrodinggames/rts/gameFramework/graphics/GraphicsEngine.kt`。
2. **各后端改动入口**：
   - 桌面 Skia：`core/src/main/kotlin/io/github/rwx/render/SkiaGraphicsEngine.kt`、`SkiaResources.kt`、`SkiaAtlasBatch.kt`、`SkiaRecordedTarget.kt`、`SkiaPaintAdapter.kt`；
   - 桌面 Slick2D：`desktop/src/main/kotlin/io/github/rwx/slick/SlickGraphicsEngine.kt`、`SlickTexture.kt`、`SlickGameSession.kt`；
   - Android：`android/src/main/kotlin/io/github/rwx/AndroidGraphicsEngine.kt`、`AndroidGameSession.kt`。
3. **能力开关协商**：如需针对某后端开启/禁用特定缓冲或过滤行为，优先修改该后端返回的 `GraphicsBackendCapabilities`，不要在 `:core` 游戏逻辑里写 `if (isSkia)` 之类硬编码分支。
4. **性能采样**：Skia 后端已内置 `BenchFrameProbe`（`desktop/src/main/kotlin/io/github/rwx/bench/BenchFrameProbe.kt`），可在 `SkiaGameSession.renderInto` 中采集帧耗时。

---

### 常见排错与避坑清单（Pitfalls）

| 现象 / 风险 | 原因 | 解决方案 |
|---|---|---|
| 编译报错版本不匹配 | 未使用 JDK 25 | 安装并切换到 Temurin / OpenJDK 25，检查 `JAVA_HOME` |
| Android 打包后 `MissingResourceException` | AGP 9.x + Compose Multiplatform 1.12.x 的已知问题（CMP-9547），`:ui` 的 `composeResources` 不会自动打入 APK | 已在 `ui/build.gradle.kts` 与 `android/build.gradle.kts` 通过反射设置 `outputDirectory` 规避，升级 CMP 前**切勿删除该段 workaround** |
| 桌面 UberJar 启动报 `Invalid signature file digest` | 合并了多方已签名 JAR | `desktop/build.gradle.kts` 已自动排除 `META-INF/*.SF|DSA|RSA`，若新增自定义打包任务需同样排除 |
| Linux Wayland 下 OpenGL 窗口异常 | EGL 上下文兼容问题 | `DesktopMain.kt` 与打包 `jvmArgs` 均强制设置 `-Dorg.lwjgl.opengl.contextAPI=native`（使用 GLX） |
| JVM 模组加载失败或报错找不到入口 | `mod.toml` 中 `entrypoint` 类名错误、缺少公共无参构造器，或把 `mod-api` 打进 JAR 造成类型冲突 | 核对 `mod.toml`，对 `:mod-api` 使用 `compileOnly`，确保 `JvmMod` 子类有公共无参构造函数 |
| Android 端无法加载外部 JVM 模组 | Android 使用 `DexClassLoader` | 面向 Android 分发的外部模组 JAR 内需打包 `classes.dex` |
| 模组热重载后行为异常 | 模组在 `dispose()` 外保留了静态强引用 | 仅通过 `api.*` 注册资源与定时任务，依赖 `OwnedRegistry` 自动清理并在 `dispose()` 置空自身字段 |
