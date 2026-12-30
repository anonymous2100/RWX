# RW3D 单位与地图建模原理及精细度分析

本文档基于对工作区 [RW3D-1.4.11](../../RW3D-1.4.11) 中字节码（`runtime/classes/`）与 GLSL 1.20 着色器源码（`materials/`）的静态拆解整理而成，重点说明 **单位建模的四条实现路线、地图从 2D 到 3D 的实时升维管线，以及相比原版 2D 单位能实现极高精细度的五大核心原因**。本文档为纯离线资料，不依赖任何外部网络资源。

> 关联文档：[RW3D-1.4.11与1.4.7差异及更新分析.md](./RW3D-1.4.11与1.4.7差异及更新分析.md)

---

## 1. 整体技术思路

RW3D 并非靠塞入数千个高精度外部模型与贴图来堆画质，而是采用 **“轻量几何 + 像素级程序化 PBR 着色器 + 物理微动态”** 的混合管线：

- **几何层面**：原版单位用纯 Java 代码拼装真实军工结构，地图从 `.tmx` 实时细分生成 3D 高度场与地表景物；1.4.11 起进一步支持外部 `.glb` + `4096×4096` 贴图模型与程序化骨架混合驱动。
- **材质层面**：在 GLSL 1.20 片元着色器（[hull.frag](../../RW3D-1.4.11/materials/hull.frag)、[ground.frag](../../RW3D-1.4.11/materials/ground.frag)、[common.glsl](../../RW3D-1.4.11/materials/common.glsl)）中实时“雕刻”冲压板缝、铆钉、掉漆磨损、屏幕空间偏导微法线、GGX PBR 高光、清漆反射、海浪波纹与弹坑焦土。
- **动态层面**：通过贴地俯仰、炮管后坐力、履带压痕、草木倒伏、机甲步态 IK 与飞行尾流让静态模型产生真实的物理交互感。

### 建模与渲染总览图

```mermaid
flowchart LR
    subgraph UnitSrc["单位建模 4 条路线"]
        U1["1. 原版单位\nChassis → MotorPool\n纯 Java 程序化军工拼装"]
        U2["2. 热门大型 Mod\nPattern7 → Foundry7 / Outpost\n专属手写程序化建模"]
        U3["3. 任意第三方 Mod\nFusion + Relief\n2D PNG 距离场/高度场浮雕挤出"]
        U4["4. 1.4.11 新路线\nArrowSkin / FleetMesh\n外部 .glb + 4096 贴图 + FleetRig"]
    end

    subgraph MapSrc["地图 2D → 3D 实时升维"]
        M1["Landscape\nTileMap 语义细分高度场\nz/wet/heat/rock/ao/cover"]
        M2["Scenery / District / Viaduct\n树木·岩石·矿井·城区·跨水桥\n支持车辆碾压倒伏"]
    end

    subgraph Core["统一编译与批处理"]
        CM["CompositeMesh\nVBO/IBO · LOD · 阴影轮廓\nfleet.vert (每批最多 48 实例)"]
    end

    subgraph Shade["GLSL 1.20 程序化 PBR 与全局光影"]
        S1["hull.frag\nplateUV 冲压板缝·铆钉·掉漆\ndFdx/dFdy 微法线·GGX·清漆·玻璃/护盾/焦痕"]
        S2["ground.frag + seabed.frag\n三波段海面·焦散·沙纹·岩层·碎石·弹坑"]
        S3["common.glsl\nsunDepth PCF 软阴影·云影\n6 盏动态火光·grade 色调映射"]
    end

    U1 --> CM
    U2 --> CM
    U3 --> CM
    U4 --> S1
    CM --> S1
    M1 --> S2
    M2 --> S1
    S1 --> S3
    S2 --> S3
```

---

## 2. 单位建模是怎么实现的？

### 2.1 底层基石：`CompositeMesh` + 挂点表 + 3D 包络

| 组件 | 位置 | 核心机制 |
| --- | --- | --- |
| 伪立即模式编译器 | [CompositeMesh.class](../../RW3D-1.4.11/runtime/classes/CompositeMesh.class) | 在 Java 端模拟 OpenGL 1.1 绘图指令，在 CPU 端完成矩阵栈变换后自动编译为 VBO + IBO，同时生成 `medium`、`far`、`outline` 多级 LOD 与阴影轮廓缓冲 |
| 实例化合批 | [fleet.vert](../../RW3D-1.4.11/materials/fleet.vert) | 基于 `GL_ARB_draw_instanced`（每批最多 48 个实例）批量绘制同型号单位，大幅压低 Draw Call |
| 动态挂点映射 | [models.txt](../../RW3D-1.4.11/runtime/models.txt) | 记录各单位车身、炮塔、机械臂、腿部的相对坐标与比例，运行时按游戏实时朝向、后坐力与步态动态组装 |
| 3D 碰撞包络 | [volumes.dat](../../RW3D-1.4.11/runtime/volumes.dat) | GZIP 压缩的 `SOL3` 格式二进制文件，存储预烘焙的 3D 分部件多边形包络，用于 3D 体积分离与射线检测 |

### 2.2 四条并行单位建模路线

| 路线 | 适用对象 | 核心类 | 实现方式 |
| --- | --- | --- | --- |
| **路线 1：程序化军工拼装** | 原版单位 | `Chassis`、`MotorPool`、`Airframe`、`Marine`、`Walker`、`Works`、`Fauna` | 继承链 `CompositeMesh → Models → Chassis → MotorPool → 兵种子类`；用代码将斜甲、装甲板、加强筋、履带壳、连杆、风扇与螺栓/格栅/舱盖/观瞄镜/车灯/储物篮/拖缆等军工微件逐个拼装，配合 `Mechanics`（履带悬挂）、`BarrelPose`（俯仰后坐）与 `Stride`（步态 IK） |
| **路线 2：专属手写建模器** | 热门大型 Mod / 建筑 | `Pattern7`、`Foundry7`、`Armor7`、`Fleet7`、`Wing7`、`Titan7`、`Outpost` | 将特定 Mod `.ini` 路径路由给专属 Java 程序化类，按兵种特色手写细节结构（含 1.4.11 新增的 11 类 UEE 建筑 `Outpost`） |
| **路线 3：2D → 3D 浮雕挤出** | 任意第三方 Mod | `Fusion`、`Relief`、`FusionModel` | 解析 `.ini` 推断兵种/腿数/炮塔；读取原版 2D PNG 按 Alpha 轮廓做距离场（`distance`）、按像素亮度生成高度场（`z`）与法线（`nx`/`ny`），自动挤出顶面/倒角/侧壁网格，原图打包至 `2048×2048` 的 `unitAtlas` |
| **路线 4：外部 `.glb` + 动态骨架** | 1.4.11 星际公民 UEE 载具 | `ArrowSkin`、`ArrowMotion`、`FleetData`、`FleetMesh`、`FleetRig`、`SCWake` | 直接加载外部导出的 `.glb`（glTF 2.0）网格与 `4096×4096` 贴图（含字节数与 CRC32 校验），再由继承自 `MotorPool` 的 `FleetRig` 程序化驱动炮塔旋转/后坐、地形自适应起落架、折叠翼、货舱坡道、龙骨充能与喷口尾流 |

#### `Chassis` 与 `MotorPool` 代表性军工零件库

- **[Chassis.class](../../RW3D-1.4.11/runtime/classes/Chassis.class)**（结构大件）：`cut`（斜装甲）、`slab` / `band` / `pad`（装甲板与基座）、`rib`（加强筋）、`treadShell`（履带护壳）、`legLinks` / `legPad` / `linkCover`（机甲腿连杆）、`fan` / `duct`（涵道风扇）、`turret` / `walker` / `flyer`（总成）。
- **[MotorPool.class](../../RW3D-1.4.11/runtime/classes/MotorPool.class)**（微件细节）：`bolt`（螺栓）、`grille`（散热格栅）、`hatch`（舱盖）、`fender`（挡泥板）、`skirt`（侧裙甲）、`cupolaRim`（车长塔环）、`optic`（观瞄镜）、`headlight`（车灯）、`basket`（储物篮）、`hawser`（拖缆）、`bedroll`（卷毯）、`pack`（背负装备）、`mast`（天线杆）、`vent`（通风口）、`number`（编号标识）。

---

## 3. 地图建模是怎么实现的？

原版《铁锈战争》的 `.tmx` 地图仅包含 2D 瓦片网格。RW3D **无需修改原版地图文件**，而是在加载对局时实时把 2D 瓦片升维为 3D 地貌：

### 3.1 细分高度场与多通道地貌语义（[Landscape.class](../../RW3D-1.4.11/runtime/classes/Landscape.class)）

- 识别原版瓦片语义标签：`LAND`、`SEA`、`LAVA`、`HILL`、`ROCK`、`SNOW`、`BRIDGE`、`SAND`、`JUNGLE`、`DEEP`、`SHALLOW`、`SHELF`。
- 按 `SUB` 系数细分网格并按 `PATCH` 切块管理渲染缓冲（`chunks`），支持动态重绘与退役缓冲回收（`retired`）。
- 为地形顶点生成多层连续属性数组：
  - `z[]`（3D 高度）、`wet[]`（湿度）、`heat[]`（熔岩热度）、`rock[]`（岩质裸露度）、`ao[]`（环境光遮蔽）、`climate[]`（气候带）、`cover[]`（植被覆盖度）。
  - 在平滑海岸与悬崖坡度的同时，保持地形边界与原版 2D 寻路一致。

### 3.2 程序化 3D 地表景物、城市与桥梁

| 类名 | 职责 | 关键细节 |
| --- | --- | --- |
| [Scenery.class](../../RW3D-1.4.11/runtime/classes/Scenery.class) | 自然生态与资源点 | 程序化生成松树 `pine`、棕榈 `palm`、树丛 `copse`、蕨类 `fern`、芦苇 `reeds`、草丛 `grass`、灌木 `scrub`、沙袋 `bags`、露头岩石 `outcrop`、矿井 `pool`/`wellBand`/`wellLamp`；内置 `wheelbase`、`pressed`、`sway` 机制，检测车辆轮距实现**草木碾压倒伏与回弹** |
| [District.class](../../RW3D-1.4.11/runtime/classes/District.class) | 城市与据点建筑群 | 在城区地图生成具有真实高度、遮挡掩体（`cover`）与碰撞边界（`blocked`/`contact`/`limit`）的 3D 街区建筑 |
| `Viaduct` | 跨水桥面 | 与 [Ground.class](../../RW3D-1.4.11/runtime/classes/Ground.class) 配合，为行驶在桥上的单位提供准确的桥面承托高度 |

### 3.3 双层水体与程序化 PBR 地表着色（[ground.frag](../../RW3D-1.4.11/materials/ground.frag) + `seabed.frag`）

- **海底与水下合成（两遍渲染）**：先绘制海底与水下潜艇（附带随水深连续衰减的吸收色与动态水底焦散 `caustic`），再叠加半透明海面。
- **动态海面**：在世界空间合成三组风向波浪列车（`w1`、`w2`、`w3`），计算菲涅尔天空反射（`fres`）、太阳碎波高光闪点（`glitter` / `pinprick`）、浅滩色与深海色过渡（`shoal` / `lagoon` / `deep`），以及沿海岸周期推进退去的拍岸白浪（`bore` / `surf` / `foam`）。
- **多尺度地貌质感**：采样两张 `1024×1024` 的离线底图（`strata.bin`、`bed.bin`）做域扭曲，实时算出：
  - 风成沙纹（`ripples`）、悬崖岩层断面（`strataWave` / `escarpment`）、碎石砾石法线（`gravel` / `ridges`）；
  - 潮湿泥地、海滩湿膜反光与积水水洼镜面反射（`puddle` / `film`）；
  - 爆炸弹坑焦土与翻起泥边（`gouge` / `scar` / `charcoal` / `rimBand`）；
  - 城邦石板路、车辙、排水沟与轨道（`paving`）；
  - 实时战争迷雾纹理叠加（`sightMap`）。

---

## 4. 为什么相比原版单位能做到那么精细？

原版《铁锈战争》的单位是 `20×20` ~ `64×64` px 的 2D 俯视贴图，轮廓和光影信息极其有限。RW3D 能做到近看宛如高精度 3D 模型，核心依靠以下 **5 层视觉倍增器**：

### 4.1 几何层重构真实军工比例与微件轮廓

`Chassis` 与 `MotorPool` 并非简单把 2D 贴图拉伸成方块，而是依据真实军工结构搭建斜甲、履带护壳、裙甲、观瞄镜、舱门环、散热格栅、储物篮与拖缆，先在剪影和体块层次上建立压倒性的结构密度。

### 4.2 核心杀手锏：片元着色器“零贴图”实时雕刻板缝、铆钉与微法线

在 [hull.frag](../../RW3D-1.4.11/materials/hull.frag#L295-L393) 中，每块装甲板通过 `plateUV` 传入板面局部坐标与物理尺寸，GPU 逐像素实时合成：

- **冲压检修盖板与凹槽倒角**：`inset`、`reveal`、`groove`、`bevel`、`lip`；
- **四角沉头螺栓与铆钉**：`bolt`、`seat`、`stud`、`inlay`、`halo`；
- **卷边磨漆、划痕、拉丝与下沿积泥**：`nick`、`wear`、`scratches`、`patina`、`dirtTint`、`rust`；
- **像素级微法线重建**：将板缝凹陷（负值）与铆钉凸起（正值）叠加为高度偏移 `heightMM`，再利用屏幕空间偏导 `dFdx(heightMM)` 与 `dFdy(heightMM)` **反算出表面微法线 `litN`**（[hull.frag#L387-L393](../../RW3D-1.4.11/materials/hull.frag#L387-L393)）。
  - **效果**：即使几何体只是一个简单的 2 三角形平面，拉近镜头后板缝与铆钉也会真实承接阳光与动态火光并产生明暗高光。
  - **防闪烁**：配合 `fwidth(plateUV.xy)` 在远视角（`px >= 1.26`）自动渐隐亚像素微结构，既保近景锐度又避免远景摩尔纹闪烁。

### 4.3 手写微表面 PBR 光照与专用材质分支

尽管受限于 LWJGL 2 的 OpenGL 2.1 / GLSL 1.20，[hull.frag](../../RW3D-1.4.11/materials/hull.frag#L394-L535) 仍完整实现了：

- **GGX 微表面高光 BRDF + Smith 几何遮蔽 + Schlick 菲涅尔**；
- **清漆高光层（Clear Coat）** 与天空/地面上下双色环境反射（`coatSun` / `coatSky`）；
- **按 `props` 编码分流的专用物理材质**：
  - 座舱玻璃（无漆噪点、锐利高光条纹与天空反射）；
  - 露头岩石（三向投影世界空间岩层）；
  - 结构混凝土（多孔毛孔、窗台水痕、锈水流挂）；
  - 釉面陶瓷与发光灯组；
  - 植被叶片（阳光背光透射与根部冷阴影）；
  - 能量护盾菲涅尔膜（`coat`）；
  - 水下潜艇（深度吸收、移动焦散、透明覆盖编码 `hullOpacity`）；
  - 击毁残骸（固定在残骸世界坐标的烟熏焦黑与裸露氧化金属 `wrecked`）。

### 4.4 电影级统一全局光影与动态火光（[common.glsl](../../RW3D-1.4.11/materials/common.glsl)）

- **自适应软阴影（`shadeSun`）**：使用 `sunDepth` 阴影贴图与随投影纹素大小动态缩放的防漏光 `bias`；高画质（`skyPass > 1.5`）启用 13 采样各向同性 PCF 柔边，炮塔会在车身上投出柔和自阴影。
- **共享流动云影（`sunBreak`）**：所有单位、建筑、地表与海面采样同一片世界空间飘动云影，光影连贯自然。
- **6 盏动态火光（`flashLight`）**：最多 6 盏世界坐标点光源让炮口焰与爆炸实时照亮周边装甲金属反光。
- **高光肩部色调映射（`grade`）**：压制高光溢出，防止亮部死白，层次感远超原版 2D 混合。

### 4.5 贴地物理与微动态赋予“生命感”

- **地形贴合**：[Ground.class](../../RW3D-1.4.11/runtime/classes/Ground.class)（`fit` / `update`）与 `Dynamics` 让车辆随坡度真实俯仰横滚，区分涉水与桥面承托。
- **运动反馈**：开火有炮管后坐力（`BarrelPose`），行进有地面履带压痕（`Traces`）与草木倒伏（`Scenery`），机甲有步态 IK（`Stride`），舰载机与星际公民舰船有起落架、折叠翼、舱门坡道与喷口尾流（`ArrowMotion`、`FleetRig`、`SCWake`）。

---

## 5. 核心实现文件索引表

| 类别 | 文件 | 说明 |
| --- | --- | --- |
| 网格与批处理 | [CompositeMesh.class](../../RW3D-1.4.11/runtime/classes/CompositeMesh.class) | 伪立即模式录制、VBO/IBO、LOD 与阴影轮廓 |
| 网格与批处理 | [fleet.vert](../../RW3D-1.4.11/materials/fleet.vert) | 48 实例合批绘制顶点着色器 |
| 单位建模 | [Chassis.class](../../RW3D-1.4.11/runtime/classes/Chassis.class) | 基础机械结构件库（斜甲/履带壳/连杆/风扇） |
| 单位建模 | [MotorPool.class](../../RW3D-1.4.11/runtime/classes/MotorPool.class) | 军工微件细节库（螺栓/格栅/舱盖/观瞄/拖缆） |
| 单位建模 | [Relief.class](../../RW3D-1.4.11/runtime/classes/Relief.class) | 第三方 Mod 2D PNG → 3D 浮雕挤出与图集打包 |
| 单位建模 | [FleetMesh.class](../../RW3D-1.4.11/runtime/classes/FleetMesh.class) / [FleetRig.class](../../RW3D-1.4.11/runtime/classes/FleetRig.class) | 1.4.11 外部 `.glb` + 4096 贴图与程序化动态骨架 |
| 挂点与包络 | [models.txt](../../RW3D-1.4.11/runtime/models.txt) / [volumes.dat](../../RW3D-1.4.11/runtime/volumes.dat) | 部件挂点表与 `SOL3` 3D 碰撞包络 |
| 地图建模 | [Landscape.class](../../RW3D-1.4.11/runtime/classes/Landscape.class) | 2D `TileMap` 语义细分 3D 高度场与多通道属性 |
| 地图建模 | [Scenery.class](../../RW3D-1.4.11/runtime/classes/Scenery.class) | 程序化树木/岩石/矿井与车辆碾压倒伏 |
| 地图建模 | [District.class](../../RW3D-1.4.11/runtime/classes/District.class) | 城区建筑掩体高度与碰撞边界 |
| 物理贴合 | [Ground.class](../../RW3D-1.4.11/runtime/classes/Ground.class) | 车辆地形贴合、俯仰角与桥面承托 |
| 着色器 | [common.glsl](../../RW3D-1.4.11/materials/common.glsl) | PCF 软阴影、流动云影、6 动态光源与色调映射 |
| 着色器 | [hull.frag](../../RW3D-1.4.11/materials/hull.frag) | 装甲板缝/铆钉/微法线、GGX PBR、清漆与多材质分支 |
| 着色器 | [ground.frag](../../RW3D-1.4.11/materials/ground.frag) | 地形地貌、碎石/岩层/沙纹/弹坑与动态海面白浪 |
| 光照管线 | [Lighting.class](../../RW3D-1.4.11/runtime/classes/Lighting.class) | Shader 编译、噪声底图、阴影 FBO 与迷雾上传 |
