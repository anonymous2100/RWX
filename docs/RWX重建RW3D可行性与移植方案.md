# RWX 重建 RW3D 可行性与移植方案

本文档评估基于开源项目 [RWX](../RWX)（Rusted Warfare eXtension）重建与演化 [RW3D-1.4.7](../RW3D-1.4.7) 3D 版本的完整技术可行性、Hook 对照关系、资产复用度、技术难点及分阶段落地架构。

---

## 一、核心结论与 5 大优势

**结论：完全可行，且 [RWX](../RWX) 是当前重建 RW3D 最理想的开源底座。** 相比直接在原版 `game-lib.jar` 上做 JVM 类遮蔽（Class Shadowing），源码级移植到 RWX 在可维护性、扩展性和打包发布上均有质的提升。

> 注意：不能把 `RW3D-1.4.7/runtime/classes` 的 `.class` 直接拷贝进 RWX 运行，而是需要做**结构化的源码级移植**。

1. **同源血统，核心数据结构高度一致**
   - 从 [INHERITED-SYMBOLS.md](../RWX/INHERITED-SYMBOLS.md) 可确认，RWX 的 `:core` 模块本身就是从同源《铁锈战争》`game-lib.jar` 重建并去混淆而来（共享 683 个核心类）。
   - RW3D 原本覆写的 17 个混淆类在 RWX 里全部已经是**可读源码**（详见第二节对照表）。
   - 游戏世界坐标系、单位 ID、炮塔/机械腿数据、`.ini` 自定义模组解析器都同构，无需重写游戏玩法逻辑。
2. **桌面默认后端依然是 OpenGL（Slick + LWJGL 3）**
   - 从 [DesktopRenderBackend.kt](../RWX/desktop/src/main/kotlin/io/github/rwx/DesktopRenderBackend.kt)、[SlickGraphicsEngine.kt](../RWX/desktop/src/main/kotlin/io/github/rwx/slick/SlickGraphicsEngine.kt) 与 [SwingAppHost.kt](../RWX/desktop/src/main/kotlin/io/github/rwx/SwingAppHost.kt#L292) 可以看到，RWX 桌面端默认就是 **`Slick`（LWJGL 3 OpenGL）后端**，并且 `SlickAwtGLCanvas` 已明确配置了 `GLData(alphaSize = 8, depthSize = 24, stencilSize = 8)`。
   - 这意味着 RW3D 整套 OpenGL 3D 渲染管线（`CompositeMesh`、`Lighting`、`Scene`、`materials/*.glsl`）可以直接挂载到这个 OpenGL 上下文中，无需跨图形 API 重写。
3. **彻底告别“反编译覆写 17 个混淆类 + 默认包冲突”的痛点**
   - 可以在 `:core` 暴露零 OpenGL 依赖的干净 SPI 接口（`Rw3dBridge` / `Rw3dRendererHook`），把 3D 引擎封装在独立 Gradle 子模块 `:rw3d` 中，代码组织和调试体验远超类遮蔽方案。
4. **免费继承现代打包、联机、UI 与跨平台基建**
   - [desktop/build.gradle.kts](../RWX/desktop/build.gradle.kts) 已内置 Compose Multiplatform 打包任务：`packageDistributionForCurrentOS`（Windows `.exe` / AppImage、macOS `.dmg`、Linux `.deb`）和 `packageUberJarForCurrentOS`，彻底省去维护 C# `Start.exe` 启动器和精简 JRE 脚本的工作。
   - 免费获得 P2P 联机（mlDHT + WebRTC）、Steam 好友邀请、无加密 `assets/`、Kotlin JVM 模组系统（[mod-api/](../RWX/mod-api)）以及现代 Compose UI（取代难维护的 C++ `libRocket` DLL）。
5. **Android 端也已有 OpenGL ES 底座**
   - RWX 的 `:android` 模块已完整构建了 `GameViewOpenGL` / `AndroidGLRenderer`，未来若同步重建移动版 3D，同样有现成的源码级入口。

---

## 二、17 个 RW3D 原版 Hook 类 → RWX 源码对照表

| 原版混淆类 (`game-lib.jar`) | RW3D 原作用 | RWX 对应源码文件 | 关键入口 / 备注 |
| --- | --- | --- | --- |
| `com.corrodinggames.rts.game.i` | 世界主绘制、相机与帧控制 | [GameLogic.java](../RWX/core/src/main/java/com/corrodinggames/rts/game/GameLogic.java) | `drawGame` (L1766-1982)、`drawUI` (L1986) |
| `com.corrodinggames.rts.game.f` | 弹道掩体曲线与核爆蘑菇云 | [Projectile.java](../RWX/core/src/main/java/com/corrodinggames/rts/game/Projectile.java) | 后续接入 `TerrainCombat` / `AtomicCloud` |
| `com.corrodinggames.rts.game.n` | 队伍规则与对局设置 | [PlayerTeam.java](../RWX/core/src/main/java/com/corrodinggames/rts/game/PlayerTeam.java) | 队伍色彩与渲染状态读取 |
| `com.corrodinggames.rts.game.units.am` | 单位本体/血条/阴影渲染拦截 | [BaseUnit.java](../RWX/core/src/main/java/com/corrodinggames/rts/game/units/BaseUnit.java) | `drawStatusBars` (L1074)、`drawOverlay` (L1222)、`drawSelectionIndicator` (L1324)、`drawUnit` (L1389) |
| `com.corrodinggames.rts.game.units.y` | 3D 体积分离、视线与拥堵 | [OrderableUnit.java](../RWX/core/src/main/java/com/corrodinggames/rts/game/units/OrderableUnit.java) | 后续接入 `Solid` / `SightLine` / `Traffic` |
| `com.corrodinggames.rts.game.units.custom.j` | 自定义模组单位 3D 化与投影 | [CustomUnit.java](../RWX/core/src/main/java/com/corrodinggames/rts/game/units/custom/CustomUnit.java) | 对接 `Fusion` / `FusionModel` |
| `com.corrodinggames.rts.game.units.d.k` | 工厂出兵台 `Works` | [FactoryQueueManager.java](../RWX/core/src/main/java/com/corrodinggames/rts/game/units/buildings/FactoryQueueManager.java) | 工厂生产队列动画 |
| `com.corrodinggames.rts.game.units.d.p` | 激光束体积光 `BeamVolume` | [LaserDefense.java](../RWX/core/src/main/java/com/corrodinggames/rts/game/units/buildings/LaserDefense.java) | 激光防御塔效果 |
| `com.corrodinggames.rts.gameFramework.l` | 引擎全局视角/输入 | [GameEngine.java](../RWX/core/src/main/java/com/corrodinggames/rts/gameFramework/GameEngine.java) | 全局单例、缩放、视口 |
| `com.corrodinggames.rts.gameFramework.d.a` | 3D 建造蓝图 `Blueprint` | [BuildPreview.java](../RWX/core/src/main/java/com/corrodinggames/rts/gameFramework/effects/BuildPreview.java) | `BuildPreview.drawAll` |
| `com.corrodinggames.rts.gameFramework.d.c` | 粒子与爆炸特效路由 | [EffectManager.java](../RWX/core/src/main/java/com/corrodinggames/rts/gameFramework/effects/EffectManager.java) | 后续接入 `Scene.nativeFX` |
| `com.corrodinggames.rts.gameFramework.f.a` | 界面交互与 3D 头像 | [GameInterfaceRenderer.java](../RWX/core/src/main/java/com/corrodinggames/rts/gameFramework/ui/GameInterfaceRenderer.java) | 单位预览与交互投影 |
| `com.corrodinggames.rts.gameFramework.f.g` | 游戏内 HUD / 蓝图 / 城区 | [GameUI.java](../RWX/core/src/main/java/com/corrodinggames/rts/gameFramework/ui/GameUI.java) | 选中框、指示器与 HUD |
| `com.corrodinggames.rts.gameFramework.f.o` | 小地图视角联动 | [Minimap.java](../RWX/core/src/main/java/com/corrodinggames/rts/gameFramework/ui/Minimap.java) | 相机视口反投 |
| `com.corrodinggames.rts.gameFramework.i.a` | Mod 加载管理 | [ModManager.java](../RWX/core/src/main/java/com/corrodinggames/rts/gameFramework/mod/ModManager.java) | Mod 资产扫描 |
| `com.corrodinggames.rts.java.u` | 桌面主循环与输入转发 | [SlickGame.kt](../RWX/desktop/src/main/kotlin/io/github/rwx/slick/SlickGame.kt) | `init` (L256)、`render` (L349)、鼠标/键盘事件 (L994-1040) |
| `librocket/scripts/Root` & `appFramework/i` | 菜单、模组架与对局设置 | [ui/](../RWX/ui) + [SwingAppHost.kt](../RWX/desktop/src/main/kotlin/io/github/rwx/SwingAppHost.kt) | **无需移植**，直接用 Compose Multiplatform UI 替代 |

---

## 三、RW3D 资产与代码的可复用程度评估

| 模块 / 资产 | 复用难度 | 说明 |
| --- | --- | --- |
| [materials/](../RW3D-1.4.7/materials)（全部 `.glsl`/`.vert`/`.frag` + `bed.bin`/`strata.bin`） | **极低（几乎直接复用）** | 纯 GLSL 1.20 着色器与噪声底图（各 4 MB），只要 OpenGL 兼容上下文可用即可直接加载 |
| [models.txt](../RW3D-1.4.7/runtime/models.txt)、[volumes.dat](../RW3D-1.4.7/runtime/volumes.dat)、`portraits/` | **极低（直接复用）** | 数据格式完全独立于游戏代码，可直接作为 `:rw3d` 模块资源打包 |
| 程序化建模器（`Chassis`、`MotorPool`、`Airframe`、`Marine`、`Walker`、`Workshop`、`Foundry`、`Art7` 家族等） | **低~中** | 代码未混淆，主要依赖 `CompositeMesh` 静态绘图方法和少量单位状态字段；迁入规范包名并对齐单位类引用即可 |
| 底层 3D 引擎（`CompositeMesh`、`Lighting`、`Scene`、`Camera`、`Landscape`、`Ground`、`Solid`） | **中** | 需完成 **LWJGL 2 → LWJGL 3 API 替换**、输入事件改接 `SlickGame`、以及 GL 状态隔离 |
| Mod 自动 3D 化（`Fusion`、`Relief`、`FusionModel`、`ModGeometry`） | **中** | 需把 RW3D 读取原版 `custom.l` 和 `ModManager` 的字段名对齐到 RWX 去混淆后的类名 |
| UI 与启动器（`Start.exe`、`Online`、`Root`、`ModShelf.ui`、`.rml` 菜单） | **无需移植，直接用 RWX 替代** | RWX 已用 Compose Multiplatform + Gradle 打包全面取代 `libRocket` 和 `Start.exe`，只需在 `:ui` 增加 3D 设置项 |

---

## 四、移植时必须攻克的 6 个具体技术难点

1. **LWJGL 2 → LWJGL 3 API 与输入系统适配**
   - RW3D 实际使用的 LWJGL 类非常集中：`GL11/12/13/14/15/20/30`、`ARBDrawInstanced`、`GLContext`、`ContextCapabilities`、`BufferUtils`、`Display`、`Mouse`、`Keyboard`。
   - GL 函数与上下文查询需适配（如 `GLContext.getCapabilities()` → `GL.getCapabilities()`、`glGetInteger` → `glGetIntegerv`、`glLoadMatrix` → `glLoadMatrixf`）。
   - **最大差异是输入流**：RWX 的 `SlickAwtGLCanvas` 走 AWT/Swing 事件队列，不再使用 LWJGL 2 的 `Mouse.getDX()` / `Keyboard.isKeyDown()` 轮询，因此 `Camera` 需改接 `SlickGame.kt` 的事件回调。
2. **OpenGL 兼容上下文与深度缓冲配置**
   - RW3D 的 GLSL 1.20 着色器依赖 `gl_ModelViewMatrix`、`gl_ProjectionMatrix`、`gl_MultiTexCoord*` 等固定管线内置变量。
   - RWX 在 [SwingAppHost.kt](../RWX/desktop/src/main/kotlin/io/github/rwx/SwingAppHost.kt#L292) 已为 `SlickAwtGLCanvas` 配置了 `depthSize = 24; stencilSize = 8; alphaSize = 8`。Windows/Linux 默认兼容上下文可用；若未来需兼顾 macOS，需将着色器升级到 GLSL 330 core。
3. **与 RWX Compose 叠加层（`SlickUiOverlay`）的 GL 状态隔离**
   - 2D HUD 与 Compose UI 共享同一个 OpenGL 上下文。
   - 3D 绘制前后必须通过 `Rw3dGlStateGuard` 在 `try/finally` 中保存并还原 `GL_CURRENT_PROGRAM`、`GL_ACTIVE_TEXTURE`、FBO 绑定、`GL_DEPTH_TEST` / `GL_CULL_FACE` / `GL_BLEND` / `GL_TEXTURE_2D`、`GL_POLYGON_MODE`、`GL_VIEWPORT` 以及 `PROJECTION` / `MODELVIEW` 矩阵栈。
4. **双后端边界（Slick vs Skia）**
   - RWX 桌面端支持 `Slick`（OpenGL）和 `Skia`（Skiko）两种后端。RW3D 依赖原生 OpenGL，初期应明确限定 **3D 模式仅在 `Slick` 后端启用**，不强行兼容 Skia。
5. **去混淆符号映射与平台替身类替换**
   - RW3D 原代码引用了 `android.graphics.*` 和混淆类 `am`/`y`/`i`/`l`；RWX 已替换为 `io.github.rwx.render.canvas.*`、`io.github.rwx.geometry.*` 与 `BaseUnit`/`OrderableUnit`/`GameLogic`/`GameEngine`。按 [INHERITED-SYMBOLS.md](../RWX/INHERITED-SYMBOLS.md) 逐项映射即可。
6. **JDK 25 + Gradle 9.9.4 编译工具链**
   - [build.gradle.kts](../RWX/build.gradle.kts) 要求 `Java 25`（且 `gradle-wrapper.properties` 指向 Gradle `9.9.4`）。本地需使用 JDK 25（`D:\Java\jdk-25.0.5.1`）与对应 Gradle（`D:\gradle-9.9.4`）。

---

## 五、推荐的多模块架构与分阶段路线图

### 目标模块边界（保持 `:android` 零污染）

```text
:core    (零 GL 依赖)
  ├── io.github.rwx.rw3d.Rw3dRendererHook (SPI 接口)
  ├── io.github.rwx.rw3d.Rw3dBridge       (@JvmStatic 注册与分发)
  └── GameLogic.drawGame()                (极薄钩子：若 onDrawWorld 返回 true 则跳过 2D 世界绘制)
         ▲
:rw3d    (依赖 :core + LWJGL 3 OpenGL)
  ├── src/main/resources/rw3d/            (materials/*.glsl, bed.bin, strata.bin, models.txt, volumes.dat)
  └── io.github.rwx.rw3d.*                (Config, AssetLoader, GlStateGuard, Camera, CompositeMesh, Runtime)
         ▲
:desktop (依赖 :rw3d)
  └── SlickGame.kt                        (init 注册 Rw3dRuntime，转发鼠标/滚轮/按键，销毁时 shutdown)
```

### 分阶段推进路线

- **Phase 0：跑通 RWX 基线编译**
  - 使用 JDK 25 + Gradle 9.9.4 验证 `:core:compileJava :core:compileKotlin :desktop:compileKotlin` 全绿。
- **Phase 1：搭建 `:rw3d` 子模块 + 最小 3D 闭环（Vertical Slice）**
  - 建好 `:rw3d` 模块、迁移 `materials/`、`models.txt`、`volumes.dat`。
  - 实现 `Rw3dBridge` / `Rw3dGlStateGuard` / `Rw3dAssetLoader` / `Rw3dCamera` / `Rw3dCompositeMesh` / `Rw3dRuntime`。
  - 接入 `GameLogic.drawGame` 和 `SlickGame.kt`，支持 `F8` 实时切换 3D、`F7` 切换线框、`F9` 重置镜头、中键拖拽旋转视角、滚轮缩放。
- **Phase 2：批量迁移原版程序化模型、材质与特效**
  - 迁入 `Lighting`（加载 GLSL 1.20 着色器）、`Landscape`、`Models`、`Chassis`、`MotorPool`、`Airframe`、`Marine`、`Walker`、`Stride`、`Workshop`、`Foundry`、`Fauna` 等。
  - 迁入 3D 战斗特效（`BattleFX`、`FlightEffects`、`Particles`、`BeamVolume`、`AtomicCloud`、`Membrane`）及 `Ground` / `Solid` / `SightLine` / `TerrainCombat`。
- **Phase 3：Mod 自动 3D 化与现代能力升级**
  - 迁入 `Fusion`、`Relief`、`FusionModel` 和 `Art7` 家族；在 `:ui` 增加 Compose 原生 3D 设置面板。
  - 为 `CompositeMesh` 增加 `.obj` / `.glb (glTF)` 导入器，并把 3D 注册接口暴露给 `:mod-api`。
- **Phase 4：一键打包发行**
  - 执行 `./gradlew :desktop:packageDistributionForCurrentOS`，产物输出到 `desktop/build/compose/binaries`，无需再维护旧版 C# `Start.exe`。

---

## 六、当前实现进度

- **Phase 0–3 已全部完成**并经单元测试与多模块编译验证（退出码 0），详细模块清单、开发运行命令、快捷键、外部 `.obj` 模型导入方式与 Phase 4 打包指南见 [RW3D重建进展与使用指南.md](./RW3D重建进展与使用指南.md)。
