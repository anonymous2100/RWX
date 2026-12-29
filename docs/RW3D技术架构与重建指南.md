# RW3D 1.4.7 技术架构与重建指南

本文档基于对当前工作区（[RW3D-1.4.7](../RW3D-1.4.7)、[RW3D-1.4.7-Android.apk](../RW3D-1.4.7-Android.apk) 以及 [完整单位图册.html](../完整单位图册.html)）的静态拆解与字节码/资源分析整理而成，仅供技术学习、架构研究、二次开发与工程重建参考。

---

## 1. 这个项目是怎么实现的？（整体架构）

**核心本质**：RW3D 并不是从零重写的 RTS 游戏引擎，而是基于原版《铁锈战争（Rusted Warfare）》的 Java 桌面端（[game-lib.jar](../RW3D-1.4.7/engine/game-lib.jar)，底层为 LWJGL 2 + Slick2D + libRocket + 嵌入式 Oracle JDK 13），通过 **JVM Classpath 类遮蔽（Class Shadowing / Hook）** 机制，在不改动原始 `game-lib.jar` 的情况下，把整套 3D 渲染管线、程序化建模器、3D 镜头和 3D 碰撞系统“外挂”接管进来。

### 目录结构与职责

| 路径 | 作用 |
| --- | --- |
| [Start.exe](../RW3D-1.4.7/Start.exe) | 21.5 MB 的 **.NET (C#) 启动器**。除了启动 JVM，还内置了单实例互斥锁、DXGI 独显偏好设置、2,073 条文件 SHA-256 完整性校验清单，以及用于修复受损文件的内嵌 ZIP 恢复包 |
| [engine/](../RW3D-1.4.7/engine) | 嵌入式 64 位 Java 13（[release](../RW3D-1.4.7/engine/jvm64/release)）、原版引擎 [game-lib.jar](../RW3D-1.4.7/engine/game-lib.jar)、[libs/](../RW3D-1.4.7/engine/libs) 第三方库，以及 LWJGL / OpenAL / libRocket 的原生 `.dll` |
| [runtime/classes/](../RW3D-1.4.7/runtime/classes) | **项目最核心的代码所在**：包含 100+ 个**未混淆**的 RW3D 专属 `.class` 文件（编译版本 Java 13，major 57）+ **17 个覆写的原版类**（`com/corrodinggames/...`，Java 8，major 52） |
| [materials/](../RW3D-1.4.7/materials) | 全套 GLSL 1.20 着色器（[common.glsl](../RW3D-1.4.7/materials/common.glsl)、[scene.vert](../RW3D-1.4.7/materials/scene.vert)、[fleet.vert](../RW3D-1.4.7/materials/fleet.vert)、[hull.frag](../RW3D-1.4.7/materials/hull.frag)、[ground.frag](../RW3D-1.4.7/materials/ground.frag)、[post.frag](../RW3D-1.4.7/materials/post.frag) 等）以及两张 4 MB（1024×1024 RGBA）的噪声/地层底图 `bed.bin`、`strata.bin` |
| [runtime/models.txt](../RW3D-1.4.7/runtime/models.txt) | 单位 ID 到贴图、缩放、炮塔/机械臂/腿部挂点坐标的映射表（171 行） |
| [runtime/volumes.dat](../RW3D-1.4.7/runtime/volumes.dat) | GZIP 压缩的 `SOL3` 格式二进制文件（解压约 46.3 MB），存放预烘焙的单位 3D 包络体，供 `Solid` 做 3D 碰撞分离、高度与射线检测 |
| [完整单位图册.html](../完整单位图册.html) | 独立离线 HTML 图鉴，收录原版 2D 单位预览图与单位 ID，适合建模对照参考 |

### 17 个原版类的 Hook 接入点

JVM 启动时把 `runtime/classes` 排在 `game-lib.jar` 前面，因此以下 17 个类会优先加载，将原版游戏循环桥接到 RW3D：

- **渲染接管**：
  - `com.corrodinggames.rts.game.i`：世界主绘制调用 `Scene` / `Camera` / `LanPacer`。
  - `com.corrodinggames.rts.game.units.am`：拦截 2D 单位本体/血条/阴影改为 `Scene.body` / `status` / `shadow`。
  - `com.corrodinggames.rts.gameFramework.d.c`：特效路由到 `Scene.nativeFX`。
  - `com.corrodinggames.rts.game.units.d.k` & `com.corrodinggames.rts.game.units.d.p`：工厂出兵台 `Works` 与激光束 `BeamVolume`。
- **视角与输入**：
  - `com.corrodinggames.rts.java.u`、`com.corrodinggames.rts.gameFramework.l`、`com.corrodinggames.rts.gameFramework.f.a` / `g` / `o`、`com.corrodinggames.rts.game.units.custom.j`：将原版 2D 屏幕坐标与鼠标点击全部经过 `Camera` 做 3D 透视投影/射线反投。
- **3D 物理与战斗扩展**：
  - `com.corrodinggames.rts.game.units.y`：接入 `Solid`（3D 体积分离）、`SightLine`（3D 地形视线遮挡）、`Traffic`（拥堵/寻路）。
  - `com.corrodinggames.rts.game.f`：接入 `TerrainCombat`（弹道掩体曲线）和 `AtomicCloud`（3D 核爆蘑菇云）。
- **UI / Mod / 联机规则**：
  - `com.corrodinggames.librocket.scripts.Root`、`com.corrodinggames.rts.appFramework.i`、`com.corrodinggames.rts.game.n`、`com.corrodinggames.rts.gameFramework.d.a`、`com.corrodinggames.rts.gameFramework.f.g`：接入 `ModShelf`（模组架）、`MatchSettings`（对局设置）、`Blueprint`（3D 建造蓝图）、`District`（城区建筑）、`Portraits`（3D 渲染立绘）和 `Online`。

> **附：Win64 版与 Android APK 版的架构差异**
> [RW3D-1.4.7-Android.apk](../RW3D-1.4.7-Android.apk) 并非在手机上实时跑 Java 建模代码，而是由作者在离线工具中把 3D 模型和地形**预烘焙**为二进制网格（`assets/rw3d/clean/*.bin`、`fast/*.bin`，魔数 `RWM3`，以及 `ground*.bin`/`decor*.bin` 等共 4,832 个资源文件），再通过 `classes3.dex` 里的 `cn.pop.rw3d.NativeView` 用 OpenGL ES 渲染。**学习与二次开发强烈建议从 Win64 PC 版入手**，因为 PC 版保留了完整、未混淆的建模逻辑。

---

## 2. 单位的模型是怎么设计出来的？

**核心设计思想**：PC 版里没有任何 `.obj`、`.fbx` 或 `.gltf` 外部 3D 模型文件。所有单位 3D 模型都是 **“代码即模型 + 着色器即材质”**。

整个建模体系分为 4 层：

### 第一层：底层录制器与 VBO / LOD / 实例化编译器（`CompositeMesh`）

- `CompositeMesh` 在 Java 层自己实现了一套与 OpenGL 1.1 立即模式同名的静态方法（`glNewList`、`glPushMatrix`、`glTranslated`、`glRotated`、`glScaled`、`glBegin`、`glNormal3d`、`glColor3ub`、`glVertex3d` 等）。
- 当建模代码调用这些方法“画几何体”时，`CompositeMesh` 并不会真的逐顶点提交旧版 OpenGL，而是用自己的矩阵栈在 CPU 端完成顶点变换，自动把几何体编译成 **VBO + 索引缓冲**，同时生成 **多级 LOD**（`medium`、`far`、`outline`）和阴影轮廓缓冲。
- 渲染大军群时，通过 [fleet.vert](../RW3D-1.4.7/materials/fleet.vert) 的 `GL_ARB_draw_instanced`（`uniform mat4 pose[48]`）把同类型单位一次性实例化合批绘制，极大降低 Draw Call。

### 第二层：原版单位 —— 纯 Java 程序化拼装（Procedural Kitbashing）

类继承链非常规整：

```text
CompositeMesh  (图元录制、VBO、LOD、阴影轮廓)
  └── Models   (模型注册表、解析 models.txt 挂点、组件组装与渲染)
        └── Chassis    (基础机械几何件：斜装甲 cut、装甲板 slab/band/pad、加强筋 rib、履带壳 treadShell、连杆 legLinks、风扇 fan/duct)
              └── MotorPool  (军工细节件库：螺栓 bolt、散热格栅 grille、舱盖 hatch、挡泥板 fender、裙甲 skirt、观瞄镜 optic、车灯 headlight、拖钩 tow)
                    ├── Airframe    (空军机翼、机身、推进器)
                    ├── Marine      (舰船船体、舰桥、潜艇)
                    ├── Walker      (机甲、蜘蛛躯干；配合 Stride 做步态 IK)
                    ├── Workshop / Works / Foundry / Sites / Town  (工厂、炮台、建筑、出兵台)
                    └── Art7 家族   (大型模组专属精细模型)
```

除此之外还有 `Fauna`（虫族生物建模）、`Attachments` / `Outfit` / `Fittings`（通用挂件与武器）、`Mechanics`（履带/悬挂动态）和 `BarrelPose`（炮管俯仰与后坐力）。

**挂点对齐方式**：[models.txt](../RW3D-1.4.7/runtime/models.txt) 记录了每个单位原本的 2D 贴图、炮塔/机械腿/手臂的相对偏移与层级，`Models` 读取后在运行时把独立的车身、炮塔、炮管、机械腿、螺旋桨/舱门按游戏实时朝向与动画角度动态组装起来。

### 第三层：模组单位的 3 种建模路径

1. **热门大型模组专属手写建模器**：`Pattern7` 维护了《杂交单位 7.1.2》等模组里上百个 `.ini` 路径到型号 ID 的映射，路由给 `Foundry7`、`Armor7`、`Fleet7`、`Wing7`、`Hangar7`、`Brood7`、`Colony7`、`Yards7`、`Titan7`、`Socket7` 以及 `Upgrade*`、`Hybrid` 等专属程序化建模类。
2. **任意第三方 Mod 的自动 2D→3D 浮雕挤出（`Fusion` + `Relief` + `FusionModel`）**：
   - `Fusion` 解析 `.rwmod` 中的单位 `.ini`，自动识别它是不是建筑/空军/海军/履带车/生物/步兵、有几条腿、几个炮塔。
   - `Relief` 直接读取单位的 2D PNG 贴图，根据 Alpha 轮廓做距离场（`distance`），再结合像素亮度生成高度场（`z`）和法线（`nx`, `ny`），自动挤出带顶面、斜边和侧壁的 3D 浮雕网格，并把原图打包到 `unitAtlas` 图集中；`FusionModel` 再为其套上程序化底盘、炮塔和脚部动画。
3. **自定义二进制几何流（`ModGeometry`）**：支持解析外部二进制几何流（包含分段字节码指令 `decode()` 与 `mounts`/`arms`/`fixedPoints`/`aperture` 挂点定义），允许特定模组携带定制 3D 结构。

### 第四层：零 UV 贴图的程序化 GLSL 材质与 3D 体积包络

- **材质着色**：建模代码只输出顶点坐标、法线、顶点色和材质编码属性 `props`（通过 `gl_MultiTexCoord0` 传入），不依赖传统 UV 贴图。所有表面质感——装甲接缝、铆钉、做旧污渍、队伍涂装色、海面动态波浪、水下焦散与深度衰减、能量护盾菲涅尔膜、最多 6 盏动态爆炸点光源（`flashPosition[6]`）、飘动云影和 PCF 软阴影——全部在 [hull.frag](../RW3D-1.4.7/materials/hull.frag)、[ground.frag](../RW3D-1.4.7/materials/ground.frag) 和 [common.glsl](../RW3D-1.4.7/materials/common.glsl) 中由 GPU 实时计算。
- **3D 碰撞包络**：[volumes.dat](../RW3D-1.4.7/runtime/volumes.dat)（GZIP + `SOL3` 头）由 `Solid$Store` 启动时载入，存储每个单位的 3D 分部件多边形包络，用于 3D 空间碰撞分离（`Solid.separation`）、地形起伏贴合（`Solid.elevation`）和射线检测。

---

## 3. 项目是怎么运行的？（启动链路与单帧流程）

### 启动链路

1. 双击 [Start.exe](../RW3D-1.4.7/Start.exe)：
   - 检查单实例互斥锁（`Local\PopWilson.RW3D.Game12`）。
   - 通过 DXGI 枚举显卡，并向注册表 `Software\Microsoft\DirectX\UserGpuPreferences` 写入 `GpuPreference=2`，强制让嵌入的 `java.exe` 走高性能独显。
   - 核对关键文件与 SHA-256 清单（`CheckRequired` / `Digest`），若受损则从内嵌包恢复。
   - **将工作目录切换到 `RW3D-1.4.7\runtime`**，然后拉起 JVM 并把输出重定向到 `offline.log`：

     ```powershell
     ..\engine\jvm64\bin\java.exe `
       -Xmx1800M -XX:+UseG1GC -XX:MaxGCPauseMillis=35 `
       -XX:+ExplicitGCInvokesConcurrent -XX:G1PeriodicGCInterval=45000 `
       -XX:MinHeapFreeRatio=15 -XX:MaxHeapFreeRatio=35 -XX:SoftRefLRUPolicyMSPerMB=250 `
       -Dfile.encoding=UTF-8 `
       -Djava.library.path=..\engine `
       -cp "classes;..\engine\game-lib.jar;..\engine\libs\*" `
       Online
     ```

2. `Online.main` 执行：
   - 确保 `../mods` 和 `runtime/replays` 目录存在。
   - 调用原版桌面入口 `com.corrodinggames.rts.java.Main.main(new String[]{"-lang", "zh_cn", "-nopostprocessing", "-width", "1280", "-height", "800"})`。
   - 同目录还包含 `Offline.class`（继承 `SecurityManager` 禁止网络权限的离线测试启动器）。

### 单帧运行与渲染管线

1. **逻辑更新**：原版游戏引擎仍以 2D 平面坐标运行寻路、经济、AI、联机同步（只在 `y.class`/`f.class` 等处做了局部 3D 碰撞/视线/弹道增强）。
2. **相机投影**：`Camera` 接管鼠标滚轮、右键旋转/俯仰和点选反投，构建 3D 透视投影矩阵。
3. **阴影 Pass**：`Lighting.shadow()` 以太阳光方向渲染深度图 `sunDepth`（带帧间复用缓存 `depthKey`）。
4. **地形与水体 Pass**：`Landscape` 生成 3D 起伏网格，分别经过 `seabed.frag`（海底）、水下潜艇/单位渲染、`ground.frag`（地表 + 海岸 + 动态海浪透射 + 战争迷雾 `sightMap`）。
5. **单位与特效 Pass**：`Scene.drawWorld()` 遍历可见实体，调用 `Models.render()`（普通/实例化合批）绘制 `CompositeMesh`，再渲染 `BattleFX` / `FlightEffects` / `Particles` / `BeamVolume` / `AtomicCloud` / `Membrane`（护盾）。
6. **后处理与 UI**：`Lighting.composite()` 经 [post.frag](../RW3D-1.4.7/materials/post.frag) 输出到屏幕，最后叠加原版 2D 血条/小地图/libRocket 菜单。

---

## 4. 后续怎么继续开发、学习与重建？

因为 [runtime/classes/](../RW3D-1.4.7/runtime/classes) 中的 100+ 个核心类**完全没有混淆**（保留了原始类名、方法名、字段名，局部语义清晰），非常适合反编译重建成源码工程来学习和迭代。

### 推荐的工程重建步骤

1. **第一步：反编译还原源码**
   - 使用 **Vineflower（推荐，对 Java 13 语法和 Lambda 还原最好）** 或 **CFR** 反编译 `RW3D-1.4.7/runtime/classes` 到 `src/` 目录。
   - 将源码拆分为两个源集管理：
     - `src/rw3d/`：所有 RW3D 自身代码（原默认包 + `cn/pop/rw3d/`）。
     - `src/hooks/`：17 个覆写的 `com/corrodinggames/...` 钩子类。
2. **第二步：建立构建工程（Gradle 或 Maven）**
   - 编译器设为 **JDK 13**（或使用本机 JDK 21 配合 `--release 13` 参数编译，确保与嵌入的 `engine/jvm64` Java 13 字节码兼容）。
   - 把 `engine/game-lib.jar` 和 `engine/libs/*.jar` 设为 `compileOnly`（编译期可见，运行期由 `engine/` 提供）。
   - 将编译输出目录指向开发专用的 `build/classes` 排在 `-cp` 最前面，避免直接污染原目录。
3. **第三步：绕过 `Start.exe`，用开发脚本启动**
   - **关键坑点**：**改完代码后不要用原版 `Start.exe` 启动**，因为 `Start.exe` 内嵌了 2,073 条旧版 SHA-256 校验值，检测到 `.class` 变化会判定损坏或覆盖恢复。
   - 开发时直接在 `RW3D-1.4.7\runtime` 目录下用 PowerShell 运行：

     ```powershell
     Set-Location D:\3_StudyFiles\RustWarface\RW3D-1.4.7\runtime
     ..\engine\jvm64\bin\java.exe -Xmx1800M -Dfile.encoding=UTF-8 `
       -Djava.library.path=..\engine `
       -cp "..\build\classes;classes;..\engine\game-lib.jar;..\engine\libs\*" `
       Online
     ```

     把 `..\build\classes` 放最前面，改一个类只需重编译这一个类，几秒即可热启验证。

### 重建时必须注意的 4 个技术坑

1. **默认包（Unnamed Package）编译问题**：RW3D 主体类都在无 `package` 的默认包里，而 Java 语言规范**不允许**带 `package` 的类（如 `com.corrodinggames.rts.game.i`）用 `import` 引用默认包的类。长期重建建议把 RW3D 全部迁入规范包名（例如 `rw3d.*`），只需同步更新 17 个钩子类里的调用前缀即可一劳永逸解决。
2. **17 个覆写类的维护风险**：反编译还原的 `com.corrodinggames.*` 较大（如 `y.class` 99 KB、`j.class` 91 KB），偶尔会有反编译语法瑕疵（泛型擦除、桥接方法、switch 枚举表）。**最佳实践是保持这 17 个钩子类只做极薄的一行转发**，尽量不去改里面的原版逻辑；若想架构更干净，后期可以改用 **Java Agent + ASM/ByteBuddy 运行时字节码注入**，彻底告别整类覆写。
3. **OpenGL 版本约束**：LWJGL 2 跑的是 OpenGL 2.1 兼容上下文，着色器是 `#version 120`（使用了 `gl_ModelViewMatrix`、`gl_MultiTexCoord*`、`texture2D`、`shadow2D`）。写新 Shader 时不要直接写 GLSL 330 core 的 `in/out`/`layout`。
4. **联机同步确定性**：纯渲染/模型/Shader 改动不会破坏多人联机；但一旦改动 `Solid`、`SightLine`、`TerrainCombat` 或 `y.class` 中影响逻辑帧的代码，必须确保双端确定性完全一致，否则联机必定 `Desync`。

---

## 5. 怎么修复发现的 Bug？（调试与排查套路）

### 善用项目内置的隐藏调试 JVM 参数

扫描字节码发现项目预留了大量开发/排查开关，直接在启动命令加 `-D...` 即可开启：

- **性能排查**：`-Drw.profile=true`（输出渲染各阶段耗时）
- **模型破面 / LOD 异常**：`-Drw.fullDetail=true`（强制最高细节，排除 LOD 简化引入的问题）、`-Drw.unbatched=true`（关闭实例化合批，排查合批矩阵/材质串色问题）
- **阴影异常**：`-Drw.exactShadow=true`、`-Drw.groupDepth=...`、`-Drw.fleetDepth=...`
- **画质与帧缓冲兼容性（黑屏/花屏）**：`-Drw.directFrame=true`（跳过离屏 FBO 直接渲染，排查老显卡/核显 FBO 兼容问题）、`-Drw.quality=0|1|2`、`-Drw.sceneSamples=0`（关 MSAA）
- **视角与机械腿/甲板调试**：`-Drw.tilt=...`、`-Drw.perspective=...`、`-Drw.strideAudit=true`（审计蜘蛛/机甲步态）、`-Drw.deckTrace=true`

### IDE 断点调试 + Shader 热修改

- **Java 断点 & HotSwap**：在启动命令加上 `-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=*:5005`，用 IntelliJ IDEA Remote JVM Debug 挂载即可单步调试、观察任意单位的坐标/矩阵/状态，且支持不重启游戏热替换方法体。
- **Shader 快速迭代**：[materials/](../RW3D-1.4.7/materials) 下的 `.glsl`/`.vert`/`.frag` 是明文文本，`Lighting.load()` 运行时直接读取，修改后重启即可立即生效（也可以在 `Lighting` 加一个快捷键触发重新编译 Shader 程序，实现真正的热重载）。
- **按症状定位核心类**：
  - 模型错位、部件飞走、缩放不对 → 查 [models.txt](../RW3D-1.4.7/runtime/models.txt)、`Models.assemble`、`Chassis`/`MotorPool` 对应建造器。
  - 鼠标框选/点击地面偏移 → 查 `Camera.convert` / `commandX` / `groundX`。
  - 单位陷入地下或悬空、斜坡穿模 → 查 `Ground.fit` / `update`、`Solid.elevation`、`Landscape`。
  - Mod 加载报错或贴图挤出畸形 → 查 `ModShelf`、`Fusion`、`Relief`、`FusionModel`。
  - 崩溃堆栈 → 看工作目录下的 `offline.log` 或直接看控制台 stdout/stderr。

---

## 6. 怎么继续增加新功能？

### 方向 A：新增或重构单位 3D 模型（两种路线）

1. **沿用原程序化路线**：
   - 在 `Chassis` / `MotorPool` 子类中新增静态构建方法，用 `slab`/`cut`/`band`/`tube` 等拼出部件；在 `Models` 注册并在 [models.txt](../RW3D-1.4.7/runtime/models.txt) 配置好炮塔/臂/腿挂点。
   - 如需更新单位 3D 头像，利用内置的 `PortraitStudio` 离屏渲染输出到 `runtime/portraits/`。
2. **架构升级（强烈推荐）：接入外部 `.obj` / `.glb (glTF)` 模型加载器**：
   - 写一个轻量 `.obj` 或 `.glb` 解析器，把 Blender 建好的三角形顶点、法线、顶点色直接“喂”给 `CompositeMesh.glBegin(GL_TRIANGLES)` / `glNormal3d` / `glVertex3d`。
   - 好处：**摆脱纯手写坐标建模的高门槛**，同时**免费复用项目现有的 VBO 编译、自动 LOD、48 实例合批、阴影、水下焦散、护盾与 `hull.frag` 材质管线**。
   - 若新增单位需要 3D 碰撞体积，可参照 `Solid$Store` 的 `SOL3` 格式写一个离线烘焙工具重新生成 [volumes.dat](../RW3D-1.4.7/runtime/volumes.dat)（或者改造 `Solid` 在缺失条目时按模型包围盒实时生成回退）。

### 方向 B：新增画面特效与后处理

- 在 [materials/](../RW3D-1.4.7/materials) 中修改 [post.frag](../RW3D-1.4.7/materials/post.frag)（如增加 Bloom 辉光、景深、自定义色调映射）或在 [hull.frag](../RW3D-1.4.7/materials/hull.frag) 扩展材质编码分支。
- 在 `Lighting` 中加载新 uniform/program，并在 `Scene.presets` 中挂载新画质档位。

### 方向 C：新增游戏内菜单 / 设置 / 工具

- 游戏界面由 libRocket 驱动，模板位于 `runtime/assets/gui/*.rml`（类 HTML/CSS 语法）。
- 修改 `.rml` 页面并在 `Root` 钩子中暴露新脚本回调，持久化配置写入 `MatchSettings` 或 [preferences.ini](../RW3D-1.4.7/runtime/preferences.ini)。

---

## 7. 怎么对重建后的项目打包？

### 1. Win64 PC 端打包（推荐主流程）

由于原版 [Start.exe](../RW3D-1.4.7/Start.exe) 写死了旧版 2,073 个文件的 SHA-256 哈希，**重建后必须替换掉旧 `Start.exe`**，按如下流程构建发布包：

1. **构建代码产物**：
   - 将重建后的 `rw3d` 与 `hooks` 源码用 `--release 13` 编译，打包成独立 JAR（如 `runtime/rw3d.jar`），或直接平铺输出到 `runtime/classes/`。
2. **编写新的轻量启动器（替代旧 `Start.exe`）**：
   - **最简单方式**：写一个 `.bat` 或用 **C# (.NET 8 NativeAOT) / Rust / Go / C++** 写一个几百 KB 的新 `Start.exe`，职责如下：
     1. 写入 `Software\Microsoft\DirectX\UserGpuPreferences` 请求独显（可选，防止笔记本核显帧率低）；
     2. 设置工作目录为 `runtime`；
     3. 启动 `..\engine\jvm64\bin\java.exe -Xmx1800M ... -Djava.library.path=..\engine -cp "rw3d.jar;..\engine\game-lib.jar;..\engine\libs\*" Online`（把自定义入口类放最前面）。
   - 如果需要原版那种**防篡改/防缺失校验**，可在构建脚本中用 Python/PowerShell 遍历最终发行目录自动生成新的 `manifest.sha256` 嵌入新启动器。
3. **精简嵌入式 JRE（可选）**：
   - 目前 `engine/jvm64` 打包了完整 JDK 13（包含 `jdk.compiler`、`jdk.javadoc`、`jdk.jshell` 等大量运行期不需要的模块）。用 `jdeps` 分析实际依赖模块后，配合 `jlink --strip-debug --compress=2 --no-header-files --no-man-pages` 可将 JVM 体积大幅裁剪。
4. **整包封装**：
   - 保持标准目录结构（`Start.exe` + `engine/` + `materials/` + `mods/` + `runtime/`），直接压缩为便携版 `.zip`（与原版 [RW3D-1.4.7-Win64.zip](../RW3D-1.4.7-Win64.zip) 一致），或用 **Inno Setup / NSIS** 生成标准 Windows 安装程序。

### 2. Android 端打包（如需同步维护移动版）

Android 端是独立管线：

1. 先通过 PC 端离线工具将新模型烘焙成 `RWM3` 二进制网格（`clean/*.bin`、`fast/*.bin`）放入 `assets/rw3d/`；
2. 调整 `cn.pop.rw3d.*` 的 OpenGL ES 渲染器与 Shader（`bodyVertex.glsl` / `bodyFragment.glsl` 等）并编译打包进 `classes3.dex`；
3. 用 `apktool` / Gradle 重组 APK，再执行 `zipalign -p 4` 对齐和 `apksigner` 签名。
