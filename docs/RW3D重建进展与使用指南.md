# RW3D 重建进展与使用指南（基于 RWX）

本文档记录在开源项目 [RWX](../RWX) 上重建 [RW3D-1.4.7](../RW3D-1.4.7) 3D 版本的 **Phase 0–3 实现进展、模块清单、开发运行与使用说明、外部 `.obj` 模型接入规范及 Phase 4 打包指南**。

关联文档：
- [RW3D技术架构与重建指南.md](./RW3D技术架构与重建指南.md)（原版 RW3D-1.4.7 静态拆解）
- [RWX重建RW3D可行性与移植方案.md](./RWX重建RW3D可行性与移植方案.md)（架构方案与 17 个 Hook 对照表）

---

## 一、当前阶段总览

| 阶段 | 状态 | 主要内容 | 验证结果 |
| --- | --- | --- | --- |
| **Phase 0** | ✅ 已完成 | 验证 JDK 25 (`D:\Java\jdk-25.0.5.1`) + Gradle 9.9.4 (`D:\gradle-9.9.4`) 基线编译 | `BUILD SUCCESSFUL`（退出码 0） |
| **Phase 1** | ✅ 已完成 | 新增 `:rw3d` 子模块、迁入 `materials/` / `models.txt` / `volumes.dat`、建立 `:core` 零 GL 依赖 SPI (`Rw3dBridge`)、最小 3D 闭环与 `SlickGame` 事件接线 | `:rw3d:test` 与多模块编译通过（退出码 0） |
| **Phase 2** | ✅ 已完成 | GLSL 1.20 着色器与 `2048×2048` 太阳方向阴影 FBO、实时 `TileMap` 3D 地形与海洋网格、20-float 交错 VBO 缓存、15 类程序化 3D 单位原型库、3D 选中圈与血条 | `:rw3d:test` 与多模块编译通过（退出码 0） |
| **Phase 3A** | ✅ 已完成 | 倾斜 3D 视角射线拾取重映射（自动跳过侧边栏与小地图）、战争迷雾 `sightMap` 上传、3D 曳光弹道 / 叠加混合爆炸闪光 / 最多 6 盏动态光源 | `:rw3d:test` 与多模块编译通过（退出码 0） |
| **Phase 3B** | ✅ 已完成 | 完整 `SOL3` `volumes.dat` 解析器、Wavefront `.obj` 外部模型加载器与 `mods/rw3d_models/<单位ID>.obj` 自动覆盖、PC 端 Compose 原生 3D 设置卡片与持久化 | `:rw3d:test`、`:ui:compileKotlinJvm` 等全部通过（退出码 0） |
| **Phase 4** | ✅ 已完成 | `:desktop:packageAppImage` 绿色免安装发行包（259.09 MB，含 `RWX.exe` 与精简 JDK 25 运行时）与 `:desktop:packageUberJarForCurrentOS` 单 JAR（130.32 MB）打包通过 | `BUILD SUCCESSFUL`（2m 24s，8/8 核心资源校验通过） |

> 架构亮点：整个 3D 管线严格隔离在 `:rw3d` 子模块内，`:core` 只暴露零 OpenGL 依赖的 `Rw3dRendererHook` / `Rw3dBridge`，因此 **`:android` 保持零污染**。

---

## 二、已实现模块与文件清单

### 1. `:core` 模块（零 GL 依赖 SPI）
- [Rw3dHooks.kt](../RWX/core/src/main/kotlin/io/github/rwx/rw3d/Rw3dHooks.kt)：定义 `Rw3dRendererHook` 接口与 `@JvmStatic` 分发器 `Rw3dBridge`（包含 `mapPointerCoords` 坐标重映射与启动前偏好暂存 `pendingEnabled` / `pendingQuality` / `pendingWireframe`）。
- [GameLogic.java](../RWX/core/src/main/java/com/corrodinggames/rts/game/GameLogic.java#L1861-L1868)：在 `drawGame()` 插入 6 行极薄开关钩子；3D 关闭时直接返回 `false`，对原 2D 渲染零影响。

### 2. `:rw3d` 模块（LWJGL 3 OpenGL 3D 引擎）
- 构建脚本：[rw3d/build.gradle.kts](../RWX/rw3d/build.gradle.kts)（已注册在 [settings.gradle.kts](../RWX/settings.gradle.kts) 与 [desktop/build.gradle.kts](../RWX/desktop/build.gradle.kts)）
- 打包资源：`RWX/rw3d/src/main/resources/rw3d/`
  - `materials/`（原版 GLSL 1.20 全部着色器 + `bed.bin` / `strata.bin` 各 4 MiB）
  - `models.txt`（171 条单位贴图、缩放、炮塔/机械臂/腿部挂点映射）
  - `volumes.dat`（GZIP `SOL3` 预烘焙 3D 碰撞包络）
- 源码文件（位于 `RWX/rw3d/src/main/kotlin/io/github/rwx/rw3d/`）：
  - [Rw3dConfig.kt](../RWX/rw3d/src/main/kotlin/io/github/rwx/rw3d/Rw3dConfig.kt)：开关、线框与画质档位（`0/1/2`）及 `-Drw3d.*` JVM 属性读取。
  - [Rw3dAssetLoader.kt](../RWX/rw3d/src/main/kotlin/io/github/rwx/rw3d/Rw3dAssetLoader.kt)：读取着色器文本、噪声底图、解析全部 171 条 `models.txt` 以及校验 `volumes.dat` `SOL3` 文件头。
  - [Rw3dGlStateGuard.kt](../RWX/rw3d/src/main/kotlin/io/github/rwx/rw3d/Rw3dGlStateGuard.kt)：`try/finally` 保存/还原 Shader Program、FBO、VBO、纹理单元、深度/混合/裁剪/剔除状态、Viewport、PolygonMode 与矩阵栈，确保 Slick 2D 与 Compose UI 不被污染。
  - [Rw3dCamera.kt](../RWX/rw3d/src/main/kotlin/io/github/rwx/rw3d/Rw3dCamera.kt)：与 2D 视口同步的 3D 透视相机、精确 `eyeX/Y/Z` 与逆 MVP 射线求交 `screenToWorldOnGround()`。
  - [Rw3dCompositeMesh.kt](../RWX/rw3d/src/main/kotlin/io/github/rwx/rw3d/Rw3dCompositeMesh.kt)：程序化网格构建器，输出 `positions`、`normals`、`colors`、`props`、`plateUv`、`localPos`，提供 `slopedHull`、`trackPod`、`barrel`、`wing`、`dome` 等军工原语及材质助手（`teamPaint`/`steel`/`darkTrack`/`glass`/`concrete`/`glow`）。
  - [Rw3dGpuMesh.kt](../RWX/rw3d/src/main/kotlin/io/github/rwx/rw3d/Rw3dGpuMesh.kt)：20 floats（80 字节/顶点）交错 OpenGL VBO 上传、绘制与释放。
  - [Rw3dLighting.kt](../RWX/rw3d/src/main/kotlin/io/github/rwx/rw3d/Rw3dLighting.kt)：编译 `common.glsl` + `scene.vert` + `ground.frag` / `seabed.frag` / `hull.frag`，上传 `strata.bin`/`bed.bin`/无缝 RGB 噪声图，维护 `2048×2048` `sunDepth` 阴影 FBO、实时战争迷雾 `sightMap` 以及最多 6 盏动态光源 Uniform。
  - [Rw3dLandscape.kt](../RWX/rw3d/src/main/kotlin/io/github/rwx/rw3d/Rw3dLandscape.kt)：从 RWX `TileMap` / `MapTile` 生成 3D 起伏地形、动态海岸水面、悬崖、熔岩与桥梁，支持双线性 `elevationAt()` 采样。
  - [Rw3dUnitModels.kt](../RWX/rw3d/src/main/kotlin/io/github/rwx/rw3d/Rw3dUnitModels.kt)：15 类程序化 3D 单位原型库（含多炮塔舰船坐标对齐与直升机旋翼）及自定义 `.obj` 模型覆盖注册表。
  - [Rw3dEffects.kt](../RWX/rw3d/src/main/kotlin/io/github/rwx/rw3d/Rw3dEffects.kt)：`DynamicLightBank`（6 盏最亮动态光源）与 3D 曳光弹道 / 叠加混合爆炸闪光绘制。
  - [Rw3dVolumes.kt](../RWX/rw3d/src/main/kotlin/io/github/rwx/rw3d/Rw3dVolumes.kt)：完整解析 `volumes.dat` 中全部 `SolidBody` / `SolidPart` 与量化三角面（`short / 128f`），支持转为 `MeshData`。
  - [Rw3dObjLoader.kt](../RWX/rw3d/src/main/kotlin/io/github/rwx/rw3d/Rw3dObjLoader.kt)：纯 JVM Wavefront `.obj` 解析器（支持 `v`、`vn`、`f`、四边形/多边形扇形三角化、负索引与自动法线计算）。
  - [Rw3dRuntime.kt](../RWX/rw3d/src/main/kotlin/io/github/rwx/rw3d/Rw3dRuntime.kt)：主渲染编排器，串联 `阴影 → 迷雾上传 → 海底 → 地表/海洋 → 单位/多炮塔/旋翼/残骸/护盾 → 3D 弹道与爆炸 → 选中圈与血条`。

### 3. `:desktop` 集成
- [SlickGame.kt](../RWX/desktop/src/main/kotlin/io/github/rwx/slick/SlickGame.kt)：在 `init()` 注册 `Rw3dRuntime`，转发鼠标/滚轮/热键，使用 `mapPointer()` 对 3D 倾斜视角点击进行地面反投，在 `stopRender()` 安全标记清理。

### 4. `:ui` Compose 原生 3D 设置面板（仅 PC 端显示）
- 已更新：[SettingsModels.kt](../RWX/ui/src/commonMain/kotlin/io/github/rwx/ui/model/SettingsModels.kt)、[SettingsCatalog.kt](../RWX/ui/src/commonMain/kotlin/io/github/rwx/ui/data/SettingsCatalog.kt)、[SettingsUiState.kt](../RWX/ui/src/commonMain/kotlin/io/github/rwx/ui/model/SettingsUiState.kt)、[SettingsViewModel.kt](../RWX/ui/src/commonMain/kotlin/io/github/rwx/ui/viewmodel/SettingsViewModel.kt)、[SettingsScreen.kt](../RWX/ui/src/commonMain/kotlin/io/github/rwx/ui/screen/SettingsScreen.kt)、[GameSettingsRepository.kt](../RWX/ui/src/commonMain/kotlin/io/github/rwx/ui/settings/GameSettingsRepository.kt)。
- 在「设置 → 显示」中提供 **RW3D 3D Renderer (F8)** 开关、**Quality (F6): Fast / Shadow / Ultra** 三档选择与 **Wireframe (F7)** 开关，改动即时生效并持久化。

### 5. 单元测试
- [Rw3dFoundationTest.kt](../RWX/rw3d/src/test/kotlin/io/github/rwx/rw3d/Rw3dFoundationTest.kt)：覆盖全部 171 条 `models.txt`、完整 `SOL3` `volumes.dat` 所有包络解析与三角面转换、Wavefront `.obj` 四边形/负索引解析与覆盖注册、`DynamicLightBank` 6 灯淘汰策略、GLSL 拼接与噪声确定性、`TerrainGrid` 高度与法线、16 种单位原型网格构建、以及相机射线反投精度（误差 `< 1.0`）。

---

## 三、开发运行与操作说明

### 启动开发版
```powershell
$env:JAVA_HOME = "D:\Java\jdk-25.0.5.1"
$env:PATH = "D:\gradle-9.9.4\bin;D:\Java\jdk-25.0.5.1\bin;$env:PATH"
Set-Location "D:\3_StudyFiles\RustWarface\RWX"
gradle :desktop:run
```

### 运行单元测试与多模块编译
```powershell
$env:JAVA_HOME = "D:\Java\jdk-25.0.5.1"
$env:PATH = "D:\gradle-9.9.4\bin;D:\Java\jdk-25.0.5.1\bin;$env:PATH"
Set-Location "D:\3_StudyFiles\RustWarface\RWX"
gradle :rw3d:test :core:compileJava :core:compileKotlin :ui:compileKotlinJvm :desktop:compileKotlin --console=plain
```

### 快捷键与鼠标操作（仅 `Slick` / OpenGL 后端）
| 操作 | 作用 |
| --- | --- |
| `F8` | 实时开关 3D 渲染模式 |
| `F6` | 循环切换画质（`0: Fast` 无阴影 / `1: Shadow` 阴影与云影 / `2: Ultra` 软阴影与全效果） |
| `F7` | 切换线框渲染模式 |
| `F9` | 重置 3D 镜头角度与距离 |
| **鼠标中键拖拽** | 旋转镜头偏航角与俯仰角 |
| **鼠标滚轮** | 调整 3D 镜头距离缩放 |

### JVM 启动参数
- `-Drw3d.enabled=true`：启动时默认开启 3D
- `-Drw3d.quality=0|1|2`：指定初始画质档位
- `-Drw3d.wireframe=true`：启动时开启线框模式

---

## 四、如何接入自定义外部 `.obj` 3D 模型

1. 用 Blender 等工具建好模型并导出为 Wavefront `.obj`（默认开启 `yUpToZUp = true`，自动将 Y-up 转换为游戏使用的 Z-up 坐标系，+X 为朝前方向）。
2. 将文件放到游戏运行目录下的 `mods/rw3d_models/<单位ID>.obj`（例如 `mods/rw3d_models/tank.obj` 或 `mods/rw3d_models/heavytank.obj`）。
3. 进入对局后，`Rw3dRuntime` 会自动检测并加载该 `.obj` 文件替换对应单位的默认程序化网格，并自动复用 `hull.frag` 队伍涂装、方向阴影与动态光照。

> 如需在代码中注册或自定义缩放/材质参数，可直接调用 `Rw3dUnitModels.registerObjHull(typeId, objSource, scale)` 或 `Rw3dUnitModels.registerCustomModel(typeId, meshes)`。

---

## 五、Phase 4 打包说明

RWX 已内置 Compose Multiplatform (`jpackage` + `jlink`) 桌面打包配置（见 [desktop/build.gradle.kts](../RWX/desktop/build.gradle.kts)）：

- **绿色免安装应用镜像（推荐，无需 WiX）**：
  ```powershell
  gradle :desktop:packageAppImage --console=plain
  ```
  产物位于 `RWX/desktop/build/compose/binaries/main/app/RWX/`（包含 `RWX.exe`、精简 JDK 25 `runtime/`、`app/` 与全部依赖 JAR）。
- **单文件 Uber JAR（当前平台）**：
  ```powershell
  gradle :desktop:packageUberJarForCurrentOS --console=plain
  ```
  产物位于 `RWX/desktop/build/compose/jars/`。
- **Windows `.exe` 安装程序（可选）**：
  ```powershell
  gradle :desktop:packageDistributionForCurrentOS --console=plain
  ```
  *(注：本机打包过程中 Gradle 已自动下载并解压 WiX Toolset 3.11，可直接执行 `packageDistributionForCurrentOS` 生成安装程序。)*

### 已验证的 Phase 4 打包产物（2026-12-29）
- **命令**：`gradle :desktop:packageAppImage :desktop:packageUberJarForCurrentOS --console=plain` → **`BUILD SUCCESSFUL in 2m 24s`**（退出码 0，49 个任务全部通过）
- **绿色免安装目录**：`RWX/desktop/build/compose/binaries/main/app/RWX/`（总体积 **259.09 MB**）
  - 主程序：`RWX.exe`（587,776 字节）
  - 精简运行时：`runtime/`（由 `jlink` 生成）
  - 3D 模块 JAR：`app/rw3d-1.2.2-b52443aa90a634c44083791fcbcbc.jar`（22,657,442 字节）
  - 核心与 UI JAR：`app/core-1.2.2-*.jar`、`app/ui-jvm-1.2.2-*.jar`、`app/desktop-1.2.2-*.jar`
- **单文件 Uber JAR**：`RWX/desktop/build/compose/jars/RWX-windows-x64-1.2.2.jar`（**130.32 MB**）
  - 已校验内含全部 8/8 核心条目：`rw3d/materials/hull.frag`、`rw3d/materials/ground.frag`、`rw3d/models.txt`、`rw3d/volumes.dat`、`rw3d/materials/bed.bin`、`rw3d/materials/strata.bin`、`io/github/rwx/rw3d/Rw3dRuntime.class`、`io/github/rwx/rw3d/Rw3dBridge.class`。
