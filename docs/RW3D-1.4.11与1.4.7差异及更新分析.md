# RW3D-1.4.11 与 RW3D-1.4.7 差异及更新分析

本文档基于对工作区中 [RW3D-1.4.7](../../RW3D-1.4.7) 与 [RW3D-1.4.11](../../RW3D-1.4.11) 两个发行目录的全量文件 SHA-256 哈希比对、`.rml` GUI 文本 diff、`.tmx` 地图解析、`Start.exe` 二进制结构对比以及 `javap` 字节码静态反汇编分析整理而成。文档为纯离线参考资料，不依赖任何外部网络资源。

---

## 1. 版本概览与全量文件统计

根据主菜单 [mainMenu.rml](../../RW3D-1.4.11/runtime/assets/gui/mainMenu.rml) 标识，版本由 `铁锈战争 3D · 正式版 1.4.7` 升级至 **`铁锈战争 3D · 正式版 1.4.11`**，副标题新增 **`· 联机修订`**。

| 统计维度 | RW3D-1.4.7 | RW3D-1.4.11 | 变化量 | 说明 |
| --- | ---: | ---: | ---: | --- |
| 文件总数 | 2,007 | 2,043 | +36 | 全目录 SHA-256 校验 |
| 完全一致文件 | — | — | 1,980 | 零字节差异 |
| 新增文件 | — | 36 | +36 | 2 地图 + 26 RW3D 类 + 8 原版引擎 Hook 类 |
| 删除文件 | — | 0 | 0 | 无移除文件 |
| 修改文件 | — | 27 | ~27 | 3 RML + 20 RW3D 类（含 3 个仅重编译同大小类）+ 3 引擎 Hook 类 + `Start.exe` |
| RW3D 自定义 `.class` | 178 | 204 | +26 | 位于 `runtime/classes/` 默认包等 |
| 原版引擎 Hook `.class` | 18 | 26 | +8 | 位于 `runtime/classes/com/corrodinggames/...` |
| `Start.exe` 体积（字节） | 21,493,760 | 21,650,432 | +156,672 | PE 逻辑未变，仅更新版本、SHA-256 清单与内嵌恢复包 |

> [!NOTE]
> 以下子系统在 1.4.7 与 1.4.11 之间**完全一致（零字节差异）**：
> - `engine/`（嵌入式 JDK 13、`game-lib.jar`、全部第三方 JAR 与原生 DLL）
> - `materials/`（全部 GLSL 1.20 着色器与 `bed.bin` / `strata.bin`）
> - `runtime/models.txt`、`runtime/volumes.dat`、`runtime/portraits/`、`runtime/res/`
> - `mods/`（均为空目录）

### 核心架构演进图

```mermaid
flowchart LR
    subgraph Engine["原版引擎 Hook (com/corrodinggames/* · 18 → 26 类)"]
        H1["UI / 联机 (Multiplayer, j/ad, ar, d/b, e/a, e/a/c)"]
        H2["录像回放 (ba.class)"]
        H3["AI 决策 (game/a/a.class)"]
        H4["单位与甲板 (am, y, custom/j)"]
    end

    subgraph NewSub["RW3D-1.4.11 新增核心子系统 (+26 类)"]
        UEE["UEE 阵营 UI 与世界\nUEELabel · SCWorld · MatchSettings"]
        GLB["GLB + 4096 贴图混合渲染\nArrowSkin/Data/Motion · FleetData/Mesh/Rig · Outpost"]
        FLY["3D 飞行与空域导航\nSCFlight · SkyNav · SkyPath · SCWake"]
        OPS["甲板/射界/矿车/AI\nDeckOps · SCArc · RocRoute · SCAdmiral · SCAction"]
        FX["主力舰超重型特效\nFlightEffects · FusionFX$Design"]
        NET["联机与录像修订\nOnline.replaySnapshot · stockRules"]
    end

    H1 --> UEE
    H2 --> NET
    H3 --> OPS
    H4 --> FLY
    H4 --> OPS
    GLB --> FX
    UEE --> GLB
    FLY --> GLB
```

---

## 2. RW3D-1.4.11 新增的六大功能

### 2.1 星际公民（Star Citizen）UEE 地球联合帝国阵营原生深度支持

1.4.11 在原版菜单、遭遇战/沙盒设置、联机房间、货币显示与世界标记层全面接入 UEE 阵营：

- **遭遇战与沙盒阵营选择面板**（[levelOptions.rml](../../RW3D-1.4.11/runtime/assets/gui/levelOptions.rml)、[sandboxOptions.rml](../../RW3D-1.4.11/runtime/assets/gui/sandboxOptions.rml)）：
  - 新增 `scPanel`（默认阵营 `铁锈阵营` / `UEE`，以及 1–10 号出生位置独立下拉框 `跟随默认` / `铁锈阵营` / `UEE`）。
  - 新增 `scButton`（按钮文本：`初始单位　UEE / 铁锈`）。
- **本地对局阵营应用**（`MatchSettings.class`）：
  - 新增字段 `scMask`、`fleet` 及方法 `initFactions`、`readFactions`、`pane`、`startLocal`。
  - 启用 UEE 模组且勾选对应阵营槽位时，开局自动将对应玩家的初始指挥中心替换为 `sc_hq`（日志输出 `[UEE] local seat ...`）。
- **联机房间与货币单位动态本地化**（`UEELabel.class` + 6 个新增 Hook 类）：
  - 新增 Hook：`com/corrodinggames/librocket/scripts/Multiplayer`、`rts/game/units/ar`、`rts/game/units/custom/d/b`、`rts/game/units/custom/e/a`、`rts/game/units/custom/e/a/c`、`rts/gameFramework/j/ad`。
  - 启用 UEE 模组时，将游戏内货币符号 `$` 动态替换为 `aUEC `。
  - 重构联机房间初始单位下拉框（`startingUnitsWrap`）：置顶 `跟随房间默认阵营`（值 `-99`）、`铁锈阵营 · 指挥中心`（替代原版 `Normal (1 builder)`）以及 `UEE 地球联合帝国`；并记录 `[UEE] default host option ...`。
- **UEE 矿脉与 3D 战术标记**（`SCWorld.class`）：
  - 在 `Landscape.objects` 中以 `SCWorld.pool` 替代原先直接调用 `Scenery.pool`，按帧跟踪 `sc_ore` 资源点及其生长状态。
  - 在 `Scene.health` 中接入 `SCWorld.markers`，为可见的 `sc_*` 单位投影绘制 3D 战术标记。

### 2.2 全新外部 `.glb`（glTF 2.0）3D 模型 + 4096 贴图与程序化骨架混合管线

突破 1.4.7 纯 Java 程序化拼装与 2D 浮雕挤出的限制，1.4.11 新增原生 OpenGL VBO/EBO + **4096×4096** 贴图的 `.glb` 模型加载器，并与继承自 `MotorPool` 的程序化骨架动画结合，统一从 `Foundry7.draw()` 路由调度：

- **独立先锋 Arrow 渲染链**：`ArrowSkin` + `ArrowData` + `ArrowMotion` / `ArrowMotion$Pose`
  - 对应单位 `sc_arrow` / `sc_arrow_landed`，加载模组内 `rw3d/Arrow.glb`，校验匹配并上传 4096 贴图（日志 `[Arrow] mesh=... paint=4096`）。
  - 支持起落架伸收（`gear` / `leg` / `wheel`）、机身俯仰/横滚/机头姿态与 `SCWake` 尾流。
- **舰队与地面载具渲染链**：`FleetData` + `FleetMesh` + `FleetRig`（共 **24** 款载具，加上 Arrow 共 **25** 款载具）
  - `FleetData` 登记每款载具对应的 `rw3d/<key>.glb`、文件字节数、`CRC32` 校验值、缩放比例 `scale`、接地基准 `floor`、子网格布局 `layout`、喷口 `jets` 与炮塔挂点 `guns`。
  - `FleetRig`（继承 `MotorPool`，字节码体积 50,775 B）实现：
    - 炮塔方位/俯仰/后坐力动画（`az` / `el` / `back`）
    - 地形自适应起落架与贴地倾角（`undercarriage`、`contact`、`soleAngle`、`hercules`、`hammer`、`perseusGear`）
    - 机翼折叠/展开（`wings`）
    - 货舱坡道与舱门开合（`ramp`、`door`、`stowDoors`）
    - 伊德里斯（Idris）龙骨磁轨炮电容充能特效状态（`capacitor`、`keel`）
    - 地面载具转向与车轮滚动（`steer`、`wheel`、`axle`）
- **11 类 UEE 建筑程序化 3D 模型**（`Outpost.class`，继承 `MotorPool`）：
  - 覆盖 `sc_ore`（矿脉）、`sc_center`（中心）、`sc_hq`（总部）、`sc_small` / `sc_mid` / `sc_large`（小/中/大型设施）、`sc_shipyard`（船厂）、`sc_capital`（主力舰坞）、`sc_garage`（车库）、`sc_attrition` / `sc_missile`（防御炮台），含旋转风扇、雷达阵列、机库、精炼厂与炮塔细节。

#### 25 款载具完整清单（ArrowSkin + FleetData）

| 分类 | 数量 | 载具 Key | 对应单位 ID | 备注 |
| --- | :---: | --- | --- | --- |
| 主力舰 | 4 | `kraken`, `javelin`, `idris`, `polaris` | `sc_kraken`, `sc_javelin`, `sc_idris`, `sc_polaris` | 已确认校验大小：`kraken` 95,850,428 B、`javelin` 87,330,212 B |
| 大/中型、支援、采矿与寄生舰 | 9 | `hammerhead`, `perseus`, `andromeda`, `paladin`, `m2`, `a1`, `mole`, `golem`, `merlin` | `sc_<key>` | 含炮艇、轰炸机、运输舰、矿船与梅林短程战机 |
| 战斗机 | 6 | `arrow`（独立管线）, `gladius`, `f7a`, `f8c`, `scorpius`, `inferno` | `sc_<key>` | `arrow` 走 `ArrowSkin` 加载 `rw3d/Arrow.glb` |
| 地面装甲与车辆 | 6 | `nova`, `ballista`, `centurion`, `ursa`, `cyclone`, `roc` | `sc_<key>` | 轮式/履带转向、车轮滚动与 `sc_nova` 专属履带印记 |

### 2.3 3D 飞行动力学、多高度层空域导航、3D 航迹与能量尾流系统

所有影响物理/同步的新增核心类均声明 `strictfp`，确保跨平台联机浮点计算确定性：

- **`SCFlight` + `SCFlight$Type`（19 款飞行舰船动力学包络）**：
  - 实现盘旋交战（`orbit`）、速度与转向求解器（`solve`）、磁轨炮充能（`rail` / `recharge`），并通过 `y.g(float)` 挂钩 `SCFlight.networkStep(float)` 进行联机同步步进。
  - 下表列出全部 19 款飞行器在 `SCFlight` 静态初始化块中配置的 6 项核心包络参数（`scm`、`yaw`、`pitch`、`roll`、`g`、`length`）：

| 舰船 Key | SCM 速度 | 偏航 `yaw` | 俯仰 `pitch` | 横滚 `roll` | 加速度 `g` | 长度 `length` |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `merlin` | 275.0 | 50.0 | 58.0 | 200.0 | 23.21 | 46.49 |
| `scorpius` | 230.0 | 34.0 | 42.0 | 145.0 | 16.95 | 91.8 |
| `arrow` | 229.0 | 57.0 | 75.0 | 205.0 | 15.24 | 65.0875 |
| `gladius` | 226.0 | 52.0 | 68.0 | 200.0 | 9.76 | 81.359375 |
| `f7a` | 220.0 | 40.0 | 50.0 | 143.0 | 13.91 | 84.651 |
| `f8c` | 210.0 | 35.0 | 38.0 | 140.0 | 10.55 | 100.73 |
| `inferno` | 205.0 | 36.0 | 36.0 | 105.0 | 8.95 | 112.868 |
| `a1` | 204.0 | 30.0 | 38.0 | 101.0 | 10.61 | 184.03 |
| `andromeda` | 190.0 | 21.0 | 25.0 | 45.0 | 5.87 | 246.01 |
| `paladin` | 175.0 | 19.0 | 23.0 | 45.0 | 3.93 | 201.282 |
| `hammerhead` | 160.0 | 20.0 | 20.0 | 30.0 | 5.63 | 451.474 |
| `m2` | 155.0 | 19.0 | 20.0 | 41.0 | 6.8 | 355.6 |
| `perseus` | 150.0 | 15.0 | 15.0 | 25.0 | 5.71 | 376.228 |
| `golem` | 136.2 | 26.0 | 34.0 | 71.0 | 7.3 | 63.96 |
| `polaris` | 125.0 | 11.0 | 13.0 | 26.0 | 4.4 | 625.0 |
| `mole` | 110.0 | 22.0 | 24.0 | 55.0 | 6.1 | 169.0 |
| `idris` | 95.0 | 7.0 | 8.0 | 17.0 | 3.2 | 911.0 |
| `kraken` | 86.0 | 5.8 | 6.0 | 13.0 | 3.0 | 1015.82 |
| `javelin` | 72.0 | 4.6 | 5.0 | 10.0 | 2.7 | 1787.1 |

- **`SkyNav`（+ `$Pilot` / `$Plan` / `$Sample` / `$Wing`）**：
  - 3D 多高度层空域导航，包含 `CRUISE` / `ENGAGE` / `RETURN` 阶段、分层高度带（`band`）、编队协同（`Plan` / `Wing`）、空间网格防撞与让行（`avoid` / `yieldTo`）、垂直分离（`vertical` / `envelope`）以及航母甲板进近排队（`queue` / `decks`）。
  - 接入 `com/corrodinggames/rts/game/units/y.class`、`Traffic.class`、`Skyline$Flight`（新增 `tracked` 平滑高度追踪）与 `Dynamics.class`（针对 Arrow/SC 飞行器的起降净空曲线与 `sway` 姿态）。
- **`SkyPath.class`**：
  - 在 `Scene.drawWorld()` 绘制 3D 航迹线；并在 `am.p(float)` 中以 `SkyPath.legacy` 替代原版 2D 路径绘制。
- **`SCWake` + `SCWake$Jet`**：
  - 逐帧采样多喷口位置并渲染舰船推进尾流，由 `Propulsion.paint()` 统一调度绘制。

### 2.4 航母甲板作战、3D 射界、ROC 矿车寻路与 UEE 专属战术 AI

- **航母甲板与舰载机联队调度**（`DeckOps.class`，Hook 入 `custom/j.class` 的 `d()`、`C()`、`a()`）：
  - 支持 `sc_kraken`、`sc_javelin`、`sc_polaris`、`sc_idris`、`sc_m2`、`sc_perseus` 等载舰与 `sc_f7a`、`sc_arrow`、`sc_gladius`、`sc_f8c`、`sc_scorpius`、`sc_golem` 及地面车辆的停泊校验（`valid` / `bays`）、登舰回调（`boarded`）、编队起降召回（`squadron` / `deckStep`）、护航巡逻（`patrolTarget`）与远程采矿物流（`remoteRoute`）。
- **3D 炮塔射界与齐射校验**（`SCArc.class`，Hook 入 `y.class` 的 `stock$a` / `stock$b` 与 `SightLine.slot`）：
  - 提供 `range`、`accept`、`linked`、`split`（含 `paladin` 专属判断）实现 3D 炮塔射界与联锁判定。
- **ROC 采矿车可达性检测**（`RocRoute.class`）：
  - 对地形与建筑栅格做洪泛连通域标记（`area` / `source` / `access` / `update`），辅助 `sc_roc` 在 `sc_ore` 与 `sc_hq` / `sc_center` 之间规避不可达矿点。
- **UEE 专属战术 AI 指挥官**（`SCAdmiral` + `$Pilot` 与 `SCAction`，Hook 入 `game/a/a.class` 的 `a(float)`）：
  - `strictfp` 单位角色分类（`FS`、`STRIKE`、`CAP`、`RAIDER`、`BOMBER`）、防空风险评估（`risk`）、战术行为机（`flank`、`raid`、`withdraw`、`muster`、`defend`、`screen`、`regroup`、`focus`、`engage`、`investigate`、`search`）。
  - 通过 `SCAction` 自动触发中文指令按钮：`起飞`、`常规模式`、`狗斗模式`、`放飞编队`、`放飞舰载机`、`放飞梅林`。
  - 新增调试 JVM 参数：`-Drw.aiTrace=true`（输出 `TACTIC` / `ABILITY` 追踪日志）。

### 2.5 主力舰超重型武器与轰炸特效

扩展 `FlightEffects`（+ `$Trail`）与 `FusionFX$Design`：

- **主力舰巨炮光束（`capital` / `lance`）**：S8（`sc_kraken`、`sc_perseus`）、S9（`sc_javelin`）、S10（`sc_idris`）。
- **攻城级鱼雷（`siege`）**：`sc_polaris` 的 `S10missileTorpedo` 与 `sc_javelin` 的 `S9missileTorpedo`。
- **伊德里斯龙骨磁轨炮充能光效**：新增 `chargeKeel`、`showCharge` 与 `capacitors` 数组。
- **A1 轰炸机 `StormburstBomb` 地面冲击波扩散**：新增 `burst`、`expanding` 与 `fronts` 扩散前沿追踪。
- **武器尺寸解析**：`FusionFX$Design.shipSize(String)` 支持识别 `S[1-9].*`、`Attrition`、`cannon`、`S10missileTorpedo` 等命名。

### 2.6 新增 10 人超大型遭遇战地图：`[p10]Arclight Divide (10p)`

- 地图文件：[runtime/assets/maps/skirmish/[p10]Arclight Divide (10p).tmx](../../RW3D-1.4.11/runtime/assets/maps/skirmish/%5Bp10%5DArclight%20Divide%20%2810p%29.tmx)（164,406 B）
- 预览缩略图：[runtime/assets/maps/skirmish/[p10]Arclight Divide (10p)_map.png](../../RW3D-1.4.11/runtime/assets/maps/skirmish/%5Bp10%5DArclight%20Divide%20%2810p%29_map.png)（142,074 B，分辨率 `560×350`）
- 规格：`1400×875` 格（每格 `20×20` px，世界尺寸 `28,000×17,500` px），包含 9 套地形图块集（`Sand`、`Dirt`、`Channel`、`Shoals`、`Mountain`、`Longgrass`、`Steel`、`Deep`、`Snow`）以及 `misc` / `units` 图块集；`MatchSettings.options()` 为该 10 人图增加了专属默认布局处理。
- 遭遇战目录文件总数由 `114` 增至 `116`。

---

## 3. 五项关键改进与 Bug 修复

### 3.1 联机与录像（Replay）稳定性重大修订

对应主菜单副标题 **`· 联机修订`**：

1. **录像自动内嵌本地自定义地图**（`Online.replaySnapshot`，Hook 入 `ba.d(String)`）：
   - 若当前地图来自 `/SD/rusted_warfare_maps/*.tmx`（拒绝包含 `..` 的路径，上限 `16 MiB`）且尚未携带内嵌地图字节流，则在保存快照时临时读取并赋值给 `l.dm`，结束后在 `finally` 中清零，防止跨设备分享录像时丢失地图。
2. **回放时强制启用原版规则判定**（`Online.stockRules` & `Online.prepare`）：
   - `Online.stockRules()` 新增判断 `l.cb != null && l.cb.j()`（回放播放状态），避免本地遭遇战自定义规则干扰录像回放。
   - `Online.prepare()` 改为直接判断 `l.N()`。
3. **录像内 `gamesave` 读取失败安全中止**（`ba.a(String, File)`）：
   - 检查 `gamesave` 读取布尔返回值；失败时将 `N` 置为 `false`、调用 `e()` 安全中止并返回 `false`，避免继续进入损坏的回放状态。
4. **多人同步浮点确定性**：
   - 影响游戏逻辑的新增系统（`SCFlight`、`SkyNav`、`SCArc`、`SCAdmiral`、`RocRoute`）统一采用 `strictfp`，并将 `SCFlight.networkStep(float)` 挂钩到 `y.g(float)`。

### 3.2 模组架（`ModShelf` & `ModShelf$Entry`）大模组校验、配额与扫描优化

- 将原本笼统的 `文件过大或数量过多` 拆分为精细化限额与明确中文提示：
  - 文件数量上限：`24,000` 个
  - 单文件上限：`128 MiB`
  - 解压总容量上限：`1 GiB`（非配套资源上限 `512 MiB`）
  - 通过 `FleetData.required()` 对经核对的 `.glb` 舰体资源单独计入额度
- 强制星际公民模组**单独安装且请勿解压**，逐舰校验 `.glb` 存在性与 CRC（提示 `请换用完整的北极星版`、`模型版本不匹配 ...，请使用配套模组`）。
- `ModShelf.scan` 增加 `Thread.sleep(14L)` 节流与正确的 `Thread.currentThread().interrupt()` 中断状态恢复，并重构抽出 `selection()` 与 `ueeEnabled()`。

### 3.3 原版发射井与飞行导弹 3D 模型升级（`Works.missile`）

- `Works.missile(double, double)`（同时被 `Works.silo` 与 `Works.drawFlight` 调用）字节码由 **367 行扩展至 565 行**，以更精细的程序化法线与几何顶点替换了原有粗颗粒色块。

### 3.4 地面载具履带印记精细化（`Traces.class`）

- 为 `sc_nova` 坦克定制加宽履带参数（`10.0f` / `12.8f` / `3.9f`）。
- UEE 模式下若单位处于被运输状态（`cN != null`），跳过履带印记绘制。
- 调整印记不透明度（`0.55f` → `0.47f`），视觉更自然。

### 3.5 启动器 `Start.exe` 同步升级

- 文件大小 `21,493,760` → `21,650,432` B（`+156,672` B）；首个内嵌 ZIP 偏移 `263,492` → `275,948`（`+12,456` B）。
- PE 代码区 C# 启动逻辑未发生变更（PE 区 UTF-16LE 逻辑字符串零差异），主要更新 1.4.11 版本号元数据、SHA-256 完整性清单与内嵌修复 ZIP 包。

---

## 4. 新增与修改的 11 个原版引擎 Hook 类对照表

| 变更 | 原版类名 (`com.corrodinggames.*`) | 挂钩方法 | 调用的 RW3D 目标 | 作用 |
| --- | --- | --- | --- | --- |
| 新增 | `librocket.scripts.Multiplayer` | `gameOptionsGetOrPush`, `showPlayerConfigNow`, `setupStartingUnitDropDown` | `UEELabel.pre`, `UEELabel.populate` | 联机房间初始单位下拉框改造 |
| 新增 | `rts.game.a.a` | `a(float)` | `SCAdmiral.step` | 接入 UEE 专属战术 AI 指挥官 |
| 新增 | `rts.game.units.ar` | `s()` | `UEELabel.money` | 建筑/单位列表中 `$` → `aUEC ` |
| 新增 | `rts.game.units.custom.d.b` | `b(...)` | `UEELabel.money` | 自定义造价 UI 中 `$` → `aUEC ` |
| 新增 | `rts.game.units.custom.e.a` | `a(double, boolean, boolean)` | `UEELabel.money` | 资源格式化中 `$` → `aUEC ` |
| 新增 | `rts.game.units.custom.e.a.c` | `a(boolean)` | `UEELabel.money` | 资源标签中 `$` → `aUEC ` |
| 新增 | `rts.gameFramework.ba` | `d(String)`, `a(String, File)` | `Online.replaySnapshot` + 回放容错 | 录像自动内嵌地图与损坏保护 |
| 新增 | `rts.gameFramework.j.ad` | `d(int)`, `j()`, `b(boolean)` | `UEELabel.side`, `UEELabel.money`, `UEELabel.newRoom` | 联机房间阵营名/货币与建房重置 |
| 修改 | `rts.game.units.am` | `p(float)` | `SkyPath.legacy` | 替换 2D 路径绘制为 3D 航迹 |
| 修改 | `rts.game.units.custom.j` | `d(...)`, `C(...)`, `a(float)` | `DeckOps.valid`, `DeckOps.boarded`, `DeckOps.step` | 航母甲板停泊、登舰与编队步进 |
| 修改 | `rts.game.units.y` | `a(...)`, `h(...)`, `stock$a`, `stock$b`, `g(float)` | `SkyNav.free`, `SkyNav.controls`, `SCArc.linked`, `SCFlight.networkStep` | 3D 导航、射界联锁与飞行网络步进 |

---

## 5. 全量 63 个变更文件清单

### 5.1 新增文件（36 个）

| # | 相对路径（`RW3D-1.4.11/`） | 大小 (B) | 类别 | 说明 |
| ---: | --- | ---: | --- | --- |
| 1 | `runtime/assets/maps/skirmish/[p10]Arclight Divide (10p).tmx` | 164,406 | 地图 | 10 人超大型遭遇战地图（1400×875） |
| 2 | `runtime/assets/maps/skirmish/[p10]Arclight Divide (10p)_map.png` | 142,074 | 地图 | 地图缩略预览图（560×350） |
| 3 | `runtime/classes/ArrowData.class` | 694 | GLB/渲染 | Arrow 挂点与布局元数据 |
| 4 | `runtime/classes/ArrowMotion$Pose.class` | 5,003 | GLB/渲染 | Arrow 单机姿态、起落架与尾流状态 |
| 5 | `runtime/classes/ArrowMotion.class` | 4,989 | GLB/渲染 | Arrow 起落架/机轮程序化动作 |
| 6 | `runtime/classes/ArrowSkin.class` | 6,993 | GLB/渲染 | Arrow 独立 `.glb` + 4096 贴图渲染器 |
| 7 | `runtime/classes/DeckOps.class` | 11,284 | 甲板/作战 | 航母甲板停泊、登舰与舰载机编队调度 |
| 8 | `runtime/classes/FleetData.class` | 24,809 | GLB/渲染 | 24 款舰船与地面载具 `.glb` 元数据与 CRC 表 |
| 9 | `runtime/classes/FleetMesh.class` | 7,134 | GLB/渲染 | 通用舰队 `.glb` VBO/EBO + 4096 贴图加载器 |
| 10 | `runtime/classes/FleetRig.class` | 50,775 | GLB/渲染 | 舰船与载具程序化骨架/炮塔/起落架/舱门动画 |
| 11 | `runtime/classes/Outpost.class` | 14,475 | 建筑建模 | 11 类 UEE 建筑程序化 3D 模型 |
| 12 | `runtime/classes/RocRoute.class` | 4,499 | 寻路 | `sc_roc` 矿车连通域可达性辅助 |
| 13 | `runtime/classes/SCAction.class` | 389 | UEE AI | 单位动作按钮 ID/标签查找辅助 |
| 14 | `runtime/classes/SCAdmiral$Pilot.class` | 709 | UEE AI | AI 飞行员个体任务状态 |
| 15 | `runtime/classes/SCAdmiral.class` | 17,343 | UEE AI | `strictfp` UEE 战术 AI 指挥官 |
| 16 | `runtime/classes/SCArc.class` | 6,701 | 战斗/射界 | 3D 炮塔射界与联锁校验 |
| 17 | `runtime/classes/SCFlight$Type.class` | 1,172 | 飞行动力学 | 舰船飞行动力学包络参数结构 |
| 18 | `runtime/classes/SCFlight.class` | 22,729 | 飞行动力学 | 19 款飞行器盘旋/转向/磁轨炮与联机步进 |
| 19 | `runtime/classes/SCWake$Jet.class` | 330 | 特效 | 单个喷口尾流采样点结构 |
| 20 | `runtime/classes/SCWake.class` | 3,801 | 特效 | 多喷口推进尾流采样与绘制 |
| 21 | `runtime/classes/SCWorld.class` | 5,208 | UEE 世界 | `sc_ore` 矿脉池追踪与 `sc_*` 3D 战术标记 |
| 22 | `runtime/classes/SkyNav$Pilot.class` | 3,400 | 空域导航 | 3D 导航飞行员状态与避让数据 |
| 23 | `runtime/classes/SkyNav$Plan.class` | 989 | 空域导航 | 编队飞行计划与敌情信号 |
| 24 | `runtime/classes/SkyNav$Sample.class` | 644 | 空域导航 | 空间网格防撞采样单元 |
| 25 | `runtime/classes/SkyNav$Wing.class` | 642 | 空域导航 | 分层编队翼群统计 |
| 26 | `runtime/classes/SkyNav.class` | 21,458 | 空域导航 | `strictfp` 多高度层空域导航、避让与进近排队 |
| 27 | `runtime/classes/SkyPath.class` | 5,721 | 空域导航 | 3D 航迹线绘制并替代原版 2D 路径 |
| 28 | `runtime/classes/UEELabel.class` | 3,447 | UEE UI | `aUEC` 货币替换与联机房间阵营下拉框 |
| 29 | `runtime/classes/com/corrodinggames/librocket/scripts/Multiplayer.class` | 26,383 | 引擎 Hook | 联机房间配置 UI Hook |
| 30 | `runtime/classes/com/corrodinggames/rts/game/a/a.class` | 44,836 | 引擎 Hook | AI 主循环 Hook（调用 `SCAdmiral.step`） |
| 31 | `runtime/classes/com/corrodinggames/rts/game/units/ar.class` | 20,619 | 引擎 Hook | 货币符号 `$` Hook |
| 32 | `runtime/classes/com/corrodinggames/rts/game/units/custom/d/b.class` | 17,253 | 引擎 Hook | 自定义造价显示 Hook |
| 33 | `runtime/classes/com/corrodinggames/rts/game/units/custom/e/a.class` | 8,710 | 引擎 Hook | 资源数值格式化 Hook |
| 34 | `runtime/classes/com/corrodinggames/rts/game/units/custom/e/a/c.class` | 1,227 | 引擎 Hook | 资源名称/符号 Hook |
| 35 | `runtime/classes/com/corrodinggames/rts/gameFramework/ba.class` | 22,822 | 引擎 Hook | 录像保存内嵌地图与加载失败安全中止 |
| 36 | `runtime/classes/com/corrodinggames/rts/gameFramework/j/ad.class` | 104,835 | 引擎 Hook | 联机房间默认阵营、货币与建房重置 Hook |

### 5.2 修改文件（27 个）

| # | 相对路径 | 1.4.7 (B) | 1.4.11 (B) | 增量 (B) | 类别 | 主要变更 |
| ---: | --- | ---: | ---: | ---: | --- | --- |
| 1 | `Start.exe` | 21,493,760 | 21,650,432 | +156,672 | 启动器 | 版本号、SHA-256 清单与内嵌恢复包更新 |
| 2 | `runtime/assets/gui/levelOptions.rml` | 12,439 | 16,014 | +3,575 | GUI | 新增 `scPanel`（1–10 号阵营）与 `scButton` |
| 3 | `runtime/assets/gui/mainMenu.rml` | 2,812 | 2,830 | +18 | GUI | 标题更新为 `1.4.11`，副标题加 `· 联机修订` |
| 4 | `runtime/assets/gui/sandboxOptions.rml` | 12,683 | 16,279 | +3,596 | GUI | 新增 `scPanel`（1–10 号阵营）与 `scButton` |
| 5 | `runtime/classes/Dynamics.class` | 6,987 | 7,425 | +438 | 飞行/姿态 | Arrow/SC 起降净空曲线与 `SCFlight$Type.sway` |
| 6 | `runtime/classes/FlightEffects$Jet.class` | 1,445 | 1,445 | +0 | 仅重编译 | 字节码语义无差异，随 `FlightEffects` 重编译 |
| 7 | `runtime/classes/FlightEffects$Trail.class` | 14,259 | 15,224 | +965 | 特效 | 主力舰巨炮/攻城鱼雷尾迹与尺寸适配 |
| 8 | `runtime/classes/FlightEffects.class` | 21,742 | 28,061 | +6,319 | 特效 | 主力舰光束、鱼雷、龙骨充能与冲击波扩散 |
| 9 | `runtime/classes/Foundry7.class` | 42,930 | 43,670 | +740 | 渲染路由 | 接入 `ArrowSkin`、`FleetData`/`FleetMesh`、`Outpost` |
| 10 | `runtime/classes/FusionFX$Design.class` | 9,585 | 10,370 | +785 | 特效 | 新增 `shipSize(String)` 解析舰船武器尺寸 |
| 11 | `runtime/classes/FusionFX.class` | 27,829 | 27,829 | +0 | 仅重编译 | 字节码语义无差异，随 `FusionFX$Design` 重编译 |
| 12 | `runtime/classes/Landscape.class` | 20,169 | 20,196 | +27 | 世界渲染 | `Scenery.pool` 替换为 `SCWorld.pool` |
| 13 | `runtime/classes/MatchSettings.class` | 8,575 | 11,351 | +2,776 | 对局设置 | 新增 `scMask`/`fleet`/阵营应用与新地图支持 |
| 14 | `runtime/classes/ModShelf$Entry.class` | 6,965 | 9,531 | +2,566 | 模组管理 | 精细限额、单独安装检查与 `.glb` CRC 配额 |
| 15 | `runtime/classes/ModShelf.class` | 16,437 | 17,503 | +1,066 | 模组管理 | 扫描节流、中断恢复、重构 `selection`/`ueeEnabled` |
| 16 | `runtime/classes/Online.class` | 1,325 | 3,483 | +2,158 | 联机/录像 | 新增 `replaySnapshot`，回放强制 `stockRules` |
| 17 | `runtime/classes/Propulsion.class` | 14,440 | 14,957 | +517 | 特效 | 绘制 `ArrowMotion`/`FleetRig` 的 `SCWake` 尾流 |
| 18 | `runtime/classes/Scene.class` | 31,563 | 31,621 | +58 | 世界渲染 | 接入 `SkyPath.draw` 与 `SCWorld.markers` |
| 19 | `runtime/classes/SightLine.class` | 11,419 | 11,677 | +258 | 战斗/射界 | `slot` 接入 `SCArc.accept` 3D 射界判定 |
| 20 | `runtime/classes/Skyline$Flight.class` | 2,037 | 2,548 | +511 | 飞行/姿态 | 新增 `tracked` 读取 `SkyNav$Pilot.z` 平滑高度 |
| 21 | `runtime/classes/Skyline.class` | 4,584 | 4,584 | +0 | 仅重编译 | 字节码语义无差异，随 `Skyline$Flight` 重编译 |
| 22 | `runtime/classes/Traces.class` | 9,696 | 10,167 | +471 | 特效 | `sc_nova` 宽履带印记、运输中跳过、透明度调整 |
| 23 | `runtime/classes/Traffic.class` | 11,218 | 11,579 | +361 | 寻路/导航 | 接入 `SkyNav.free` 与 `SCFlight.step` |
| 24 | `runtime/classes/Works.class` | 31,091 | 32,090 | +999 | 建筑/武器 | `Works.missile` 几何与法线精细化（367→565 行） |
| 25 | `runtime/classes/com/corrodinggames/rts/game/units/am.class` | 44,085 | 44,117 | +32 | 引擎 Hook | `p(float)` 改调 `SkyPath.legacy` |
| 26 | `runtime/classes/com/corrodinggames/rts/game/units/custom/j.class` | 90,920 | 89,256 | -1,664 | 引擎 Hook | 接入 `DeckOps.valid`、`DeckOps.boarded`、`DeckOps.step` |
| 27 | `runtime/classes/com/corrodinggames/rts/game/units/y.class` | 99,068 | 99,383 | +315 | 引擎 Hook | 接入 `SkyNav`、`SCArc.linked`、`SCFlight.networkStep` |

---

## 6. 对本工作区 `RWX` 3D 重建项目的参考建议

1. **引入通用 glTF 2.0 / `.glb` 模型加载管线**：1.4.11 的 `FleetMesh` / `ArrowSkin` 证明了外部 `.glb` + 高分贴图与程序化挂点/骨架混合渲染是可行且高效的；在 `RWX` 的 `:rw3d` 模块中建议扩展现有一键 `.obj` 覆盖机制，增加通用 `.glb` 加载器，但**不要硬编码 `sc_*` 单位 ID 或特定 CRC32 校验值**。
2. **复用录像自动内嵌自定义地图思路**：`Online.replaySnapshot` 与 `ba.a` 损坏保护设计干净且价值高，可在 `RWX` 联机/回放模块中作为通用增强实现。
3. **吸收 3D 航迹可视化与分层空域导航**：`SkyPath`（将 2D 路径线改为 3D 空间轨迹）和 `SkyNav`（高度带 + 避让队列）能明显提升大型空战的观感与可读性。
4. **保持逻辑与渲染严格分离及 `strictfp` 确定性**：1.4.11 将影响联机同步的状态步进全部标记为 `strictfp` 并收敛到 `SCFlight.networkStep`，值得在 `RWX` 后续扩展 3D 战斗/飞行物理时沿用。
