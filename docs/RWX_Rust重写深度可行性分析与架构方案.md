# RWX 用 Rust 重写深度可行性分析与架构方案

> **文档性质**：架构评估报告、量化复杂度分析与演进路线蓝图  
> **分析基准**：`d:\001_Codes\RWX` 当前工作区源码（项目版本 `1.2.0`，兼容原版核心版本码 `176`）  
> **统计口径**：自有业务代码 **`1,228` 个源文件、`228,945` 行（LOC）**；计入 `slick2d-lwjgl3` 后全仓共 **`1,475` 个源文件、`282,637` LOC**。

---

## 目录

- [第一章：执行摘要与决策总览](#第一章执行摘要与决策总览)
  - [1.1 核心结论](#11-核心结论)
  - [1.2 三条演进路线多维度决策矩阵](#12-三条演进路线多维度决策矩阵)
  - [1.3 路线选择准则](#13-路线选择准则)
- [第二章：RWX 现有代码规模与子系统迁移复杂度量化分析](#第二章rwx-现有代码规模与子系统迁移复杂度量化分析)
  - [2.1 全仓各模块代码量实测统计](#21-全仓各模块代码量实测统计)
  - [2.2 核心 Top 20“上帝类”复杂度剖析](#22-核心-top-20上帝类复杂度剖析)
  - [2.3 核心子系统迁移难度与 ROI 评估矩阵](#23-核心子系统迁移难度与-roi-评估矩阵)
- [第三章：Rust 重写的六大核心技术壁垒深度拆解](#第三章rust-重写的六大核心技术壁垒深度拆解)
  - [3.1 壁垒一：Java 深度继承与循环对象图 vs Rust 所有权模型](#31-壁垒一java-深度继承与循环对象图-vs-rust-所有权模型)
  - [3.2 壁垒二：3.3 万行自定义单位 `.ini` 引擎与 `logicBooleans` 解释器](#32-壁垒二33-万行自定义单位-ini-引擎与-logicbooleans-解释器)
  - [3.3 壁垒三：确定性锁步帧同步与原版 176 协议/存档/回放断代](#33-壁垒三确定性锁步帧同步与原版-176-协议存档回放断代)
  - [3.4 壁垒四：JVM 模组生态失效与新一代插件体系选型](#34-壁垒四jvm-模组生态失效与新一代插件体系选型)
  - [3.5 壁垒五：渲染管线红利（`wgpu` 一统 4 端）与跨平台 UI 短板](#35-壁垒五渲染管线红利wgpu-一统-4-端与跨平台-ui-短板)
  - [3.6 壁垒六：音频、P2P 网络、Steamworks 与全平台构建链路重构](#36-壁垒六音频p2p-网络steamworks-与全平台构建链路重构)
- [第四章：三条演进路线的完整架构蓝图与实操方案](#第四章三条演进路线的完整架构蓝图与实操方案)
  - [4.1 路线 A（工程最优选）：JVM 主体 + Rust 局部加速（Java 25 FFM / Android JNI）](#41-路线-a工程最优选jvm-主体--rust-局部加速java-25-ffm--android-jni)
    - [4.1.1 混合架构总览与双端 FFI 分层](#411-混合架构总览与双端-ffi-分层)
    - [4.1.2 四个高 ROI 切入点的源码级改造方案](#412-四个高-roi-切入点的源码级改造方案)
    - [4.1.3 跨语言 ABI 设计规范与内存安全铁律](#413-跨语言-abi-设计规范与内存安全铁律)
    - [4.1.4 推荐目录结构、Gradle + Cargo 联动与 CI/CD 集成](#414-推荐目录结构gradle--cargo-联动与-cicd-集成)
    - [4.1.5 调试、灰度开关（Shadow 模式）与回退机制](#415-调试灰度开关shadow-模式与回退机制)
    - [4.1.6 分阶段落地节奏（6–10 周路线图）](#416-分阶段落地节奏610-周路线图)
  - [4.2 路线 B（长期天花板）：纯 Rust 跨平台 RTS“精神续作”架构蓝图](#42-路线-b长期天花板纯-rust-跨平台-rts精神续作架构蓝图)
  - [4.3 路线 C（规避陷阱）：100% 兼容原版 176 的纯 Rust 复刻](#43-路线-c规避陷阱100-兼容原版-176-的纯-rust-复刻)
- [第五章：RWX 现有技术栈 → Rust 生态逐项替代选型总表](#第五章rwx-现有技术栈--rust-生态逐项替代选型总表)
- [第六章：风险清单与低成本 2 周 PoC 验证操作步骤](#第六章风险清单与低成本-2-周-poc-验证操作步骤)
  - [6.1 Top 6 架构风险与缓解措施](#61-top-6-架构风险与缓解措施)
  - [6.2 2 周最小可行 PoC 验证方案（以寻路内核为切入点）](#62-2-周最小可行-poc-验证方案以寻路内核为切入点)

---

## 第一章：执行摘要与决策总览

### 1.1 核心结论

**“用 Rust 重写 RWX”在工程本质上不是“换一种语言迁移代码”，而是“从零再造一款新 RTS 引擎”。**

与“把 Kotlin 换成 Java”存在根本差异：
- 在 JVM 生态内部改造时，RWX 核心层中 **705 个原版反编译 Java 文件（`150,485` LOC）**、Slick2D（`53,692` LOC）以及底层平台图形/音频代码可以 **100% 原样保留、零成本互调**。
- 一旦切换到 Rust，**全部 `228,945` 行自有代码都必须重写**——其中最沉重的并不是外围 Compose UI（仅 `4,822` LOC），而是原版引擎中充满循环引用、全局单例与十年隐式容错规则的 **15 万行 Java 核心模拟层**。

因此，是否使用 Rust 取决于**你真正要解决的问题是什么**，而不是语言本身的优劣。

### 1.2 三条演进路线多维度决策矩阵

| 评估维度 | 路线 A：JVM 主体 + Rust 局部加速（FFM/JNI） | 路线 B：纯 Rust 跨平台“精神续作”引擎 | 路线 C：100% 兼容原版 176 的纯 Rust 复刻 |
|---|---|---|---|
| **原版 176 联机 / 存档 / 回放兼容** | **100% 保持** | 明确放弃（仅做 `.ini`/地图导入转换器） | 理论目标，但工程上极难长期零 Desync |
| **遗留 `.ini` 模组兼容性** | **100% 保持** | 子集导入 + 转换提示（覆盖主流特性） | 长期无底洞（十年未文档化行为） |
| **现有 JVM 模组生态** | **100% 保持** | 推倒重来（转向 WASM / Luau） | 推倒重来 |
| **大兵团性能与帧时间稳定性** | **显著提升**（热点迁入 Rust 后） | **极高**（纯 ECS / SoA / 零 GC / 定点数） | 高，但被原版对象模型和浮点兼容掣肘 |
| **渲染与平台覆盖** | 保持 Desktop + Android（4 套后端现状） | **`wgpu` 一统 4 端 + 解锁 WebAssembly** | 仍需补齐桌面/移动 UI 与 IME 体验 |
| **分发包体积** | 仍需捆绑 JRE + 新增小型 `cdylib` | **极小**（桌面单文件数 MB～十余 MB） | 极小 |
| **研发周期与人力风险** | **低**（按周渐进落地，可随时回滚） | **高**（从可用原型到完整生态需 **12–24+ 人月**） | **极高**（**24–48+ 人月**且长期填坑） |
| **团队技能门槛** | 中（Kotlin/Java 25 + 少量 Rust） | 高（Rust ECS + `wgpu` + 确定性网络 + WASM） | 极高（兼通原版逆向 + Rust 系统工程） |
| **推荐指数** | **★★★★★（当前最优选）** | **★★★★☆（新项目天花板）** | **★☆☆☆☆（强烈不建议）** |

### 1.3 路线选择准则

- **选路线 A**，如果你的目标是：在不丢失原版玩家、联机互通、存档回放与 `.ini`/JVM 模组生态的前提下，用最低风险解决**寻路/流场性能瓶颈、跨端 WebRTC/QUIC 原生库维护痛点、或加密金库速度与安全性**。
- **选路线 B**，如果你的目标是：立项打造**下一代开源跨平台（桌面 + Android + 浏览器 WebAssembly）高性能 RTS 引擎**，愿意从第一天用 ECS + 定点数 + `wgpu` + WASM 模组重新定义规范。
- **避开路线 C**：它同时背负了原版最沉重的历史兼容包袱和从零重写的全部成本，既吃不到原版生态演进的红利，也发挥不出 Rust 数据导向架构的全部优势。

---

## 第二章：RWX 现有代码规模与子系统迁移复杂度量化分析

### 2.1 全仓各模块代码量实测统计

以下数据均通过直接扫描当前工作区 `.java` / `.kt` 源文件行数统计得出：

| 目录 / 模块 | 文件数 | 代码行数（LOC） | 占自有代码比例 | Rust 化影响 |
|---|---:|---:|---:|---|
| `core/src/main/java` | 705 | 150,485 | **65.7%** | **最大重写体**：原版 RTS 核、自定义单位、AI、网络、局内 UI |
| `core/src/main/kotlin` | 207 | 32,704 | 14.3% | 应用总控、状态机、Skia 适配、P2P 信令与传输、JVM 模组加载器 |
| `android/src/main` | 141 | 17,323 | 7.6% | Android 宿主、Canvas/GLES 适配、WebRTC、音频与文件权限 |
| `desktop/src/main` | 75 | 13,073 | 5.7% | Swing/Skia/Slick/Headless 宿主、OpenAL 音频、Steamworks |
| `mod-api/src/main` | 47 | 8,700 | 3.8% | JVM 模组强类型 API、Kotlin `UnitDsl`、22 个 `*Spec.kt`、加密格式 |
| `ui/src` | 40 | 4,822 | 2.1% | Compose Multiplatform 局外页面（仅占 2.1%，并非最大工作量） |
| `builtin-mods` | 8 | 990 | 0.4% | 内置 `area-control` 区域控制模组（含 Compose HUD/窗口） |
| `buildSrc/src/main` | 4 | 445 | 0.2% | i18n、版本号、资产索引生成脚本 |
| `mod-tools/src/main` | 1 | 403 | 0.2% | 资产加解密与 PKI 证书 CLI 工具 |
| **自有业务代码小计** | **1,228** | **228,945** | **100%** | — |
| `slick2d-lwjgl3/src/main`（参考） | 247 | 53,692 | — | 可被 `wgpu` 整体淘汰，**无需逐行移植** |
| **全仓总计** | **1,475** | **282,637** | — | — |

> **反直觉洞察**：很多人误以为重写最难的是“跨平台 UI”；但实测数据显示 `:ui` 模块仅 `4,822` LOC（占比 **2.1%**），真正决定 Rust 重写成败的是 `core/src/main/java` 这 **`150,485` LOC（占比 65.7%）** 的核心模拟与规则层。

### 2.2 核心 Top 20“上帝类”复杂度剖析

原版反编译核心中存在大量数千行的巨型类，直接决定迁移与重构成本：

| 排名 | 文件路径（相对 `core/src/main/java/com/corrodinggames/rts/`） | 行数 | Rust 重写中的主要障碍 |
|---:|---|---:|---|
| 1 | `game/units/OrderableUnit.java` | **5,470** | 移动/转向/编队/攻击/建造/运输/寻路回调高度耦合，深度依赖继承链与可变 `this` |
| 2 | `gameFramework/network/NetworkEngine.java` | **5,423** | 房间状态机、帧同步指令、校验和、断线重连、旧版本兼容分支交织 |
| 3 | `game/units/custom/CustomUnit.java` | **4,920** | 动态动作、自定义资源、挂点/腿臂动画、炮塔状态机、触发器事件派发 |
| 4 | `gameFramework/ui/GameUI.java` | **4,593** | 局内框选、拖动建楼、多指触控、建造栏、指令目标点选、热键全混在一起 |
| 5 | `game/units/custom/CustomUnitConfigParser.java` | **3,451** | 十年积累的 `.ini` 语法容错、`copyFrom` 模板合并、隐式默认值与告警规则 |
| 6 | `gameFramework/ui/GameInterfaceRenderer.java` | **2,714** | 单位血条、路径线、小地图叠加、选择框等即时模式绘制与逻辑读写耦合 |
| 7 | `game/units/BaseUnit.java` | **2,522** | 含 `unitTarget1`/`unitTarget2`/`unitTarget3` 等直接互指引用及全局状态读写 |
| 8 | `game/units/UnitTypeEnum.java` | **2,458** | 内置单位硬编码注册表与建造/科技层级 |
| 9 | `game/GameLogic.java` | **2,391** | 主循环更新顺序、摄像机、迷雾刷新、特效、RWX 模组调度 Hook |
| 10 | `game/ai/AIController.java` | **2,352** | 经济/扩张/造兵/防守/波次状态机，直接遍历全局单位列表与 `BaseZone` |
| 11 | `game/units/EditorOrBuilder.java` | **2,075** | 沙盒编辑器与单位刷出、触发器编辑、地形修改逻辑 |
| 12 | `game/units/custom/logicBooleans/LogicBooleanGameFunctions.java` | **2,075** | 庞大的自定义单位表达式内置函数库（与全局引擎状态紧耦合） |
| 13 | `gameFramework/GameEngine.java` | **2,071** | **巨型全局单例**，几乎所有子系统都直接 `GameEngine.getInstance()` 反向取值 |
| 14 | `game/PlayerTeam.java` | **2,052** | 阵营资源、联盟、科技、视野、单位计数与 `TeamAction` 互指 |
| 15 | `game/units/custom/CustomUnitConfig.java` | **2,041** | 自定义单位元数据结构、`configHash` 联机一致性校验源头 |
| 16 | `game/Projectile.java` | **1,916** | 抛物线/追踪/溅射/激光/拦截逻辑及伤害/渲染 Hook |
| 17 | `game/map/TileMap.java` | **1,736** | TMX 地图解析、多层瓦片、通行网格、分层缓冲管理 |
| 18 | `game/units/custom/logicBooleans/VariableScope.java` | **1,523** | 动态类型变量作用域与跨单位引用读写 |
| 19 | `game/ai/BaseZone.java` | **1,467** | AI 基地分区与威胁评估，持有单位集合引用 |
| 20 | `gameFramework/Utility.java` | **1,369** | 数学、查表三角函数、随机数、字符串与几何辅助工具（**影响浮点确定性**） |

### 2.3 核心子系统迁移难度与 ROI 评估矩阵

| 子系统（`core/src/main/java`） | 文件数 | LOC | 迁移难度 | 路线 A 局部 Rust 化 ROI | 关键说明 |
|---|---:|---:|---|---|---|
| `gameFramework/pathfinding` | 15 | **3,265** | **低** | **★★★★★（极高）** | `PathSolver` 本就是扁平数组（`byte[]`/`short[]`/`int[][]`）+ 手写对象池，边界最干净 |
| `mod-tools` & `JvmModAssetStore` | ~5 | ~1,000 | **低** | **★★★★☆（高）** | 纯密码学/哈希/流式加解密，Rust 性能与内存清零（`zeroize`）优势显著 |
| `p2p` WebRTC/QUIC 隧道（Kotlin） | ~27 | ~4,000 | **中** | **★★★★★（极高）** | 可统一替换桌面 `webrtc-java` 与 Android `android-webrtc` 两套 JNI 原生库 |
| `game/map`（地形/迷雾网格计算） | 11 | 5,053 | 中 | ★★★☆☆（中） | 纯迷雾/阴影网格计算适合向量化加速；TMX 解析改动收益低 |
| `gameFramework/effects` | 8 | 2,480 | 中 | ★★☆☆☆（低） | 路线 B 中与 `wgpu` Instancing 合并重写收益大，路线 A 下没必要单拆 |
| `game/ai` | 19 | 6,018 | 中高 | ★★☆☆☆（低） | 频繁读取全局单位与建筑状态，跨 FFI 边界开销会吃掉收益 |
| `gameFramework/mission` | 16 | 2,480 | 中高 | ★☆☆☆☆（低） | 与地图触发器、UI 弹窗和引擎状态紧耦合 |
| `gameFramework/ui`（局内 HUD） | 55 | 12,458 | 高 | ★☆☆☆☆（极低） | 交互状态极细碎，只适合在路线 B 中整体重设计 |
| `gameFramework/network` + `net/rudp` | 79 | **13,804** | **极高** | ★☆☆☆☆（路线 A 保持） | 强耦合 `StreamBlock` 二进制序列化与版本码 176 帧同步 |
| `game/units`（非 custom） | 148 | **36,128** | **极高** | 不可局部拆 | 继承树与循环引用核心区，只能随路线 B 彻底改为 ECS |
| `game/units/custom` | 142 | **33,138** | **极高（无底洞）** | 不可局部拆 | 包含完整 DSL/表达式/变量作用域/容错 `.ini` 解释器 |

---

## 第三章：Rust 重写的六大核心技术壁垒深度拆解

### 3.1 壁垒一：Java 深度继承与循环对象图 vs Rust 所有权模型

原版代码是典型的 2010 年代 Java OOP 风格，存在两重与 Rust 借用检查器正面冲突的结构：

1. **深度单继承链**：`GameObject → SizedObject → BaseUnit → OrderableUnit → CustomUnit / LandUnit / AirUnit / WaterUnit / BaseBuilding`（共 290 个单位类文件）。
2. **全局可变循环引用网**：
   - `BaseUnit` 内部直接持有 `unitTarget1` / `unitTarget2` / `unitTarget3`（`BaseUnit.java:53-59`）等其他单位的可变引用；
   - 运输机与乘客、炮塔挂载与父单位、`PlayerTeam` 与单位列表、`BaseZone` 与防守单位形成多对多闭环；
   - 到处直接调用 `GameEngine.getInstance()` 修改全局状态。

在 Rust 中强行用 `Rc<RefCell<...>>` 或 `Arc<Mutex<...>>` 直译会瞬间退化成“运行期 panic + 锁竞争 + 比 Java 还慢”的反模式。**唯一正确的做法是彻底改写为数据导向设计（DOD / ECS）：**

```rust
// ❌ 错误做法：直译 Java 对象图（借用噩梦 + 性能劣化）
// struct Unit { target: Option<Rc<RefCell<Unit>>>, ... }

// ✅ 正确做法：SlotMap 世代句柄 + 组件拆分（SoA）+ 延迟命令缓冲
use slotmap::{new_key_type, SlotMap};

new_key_type! { pub struct UnitId; }
pub type TeamId = u8;

pub struct Transform { pub x: i32, pub y: i32, pub dir: i32 } // 建议定点数 Q16.16 / Q20.12
pub struct Health    { pub hp: i32, pub max_hp: i32, pub shield: i32 }
pub struct Targeting { pub primary: Option<UnitId>, pub move_goal: Option<(i32, i32)> }

pub enum SimCommand {
    ApplyDamage { target: UnitId, amount: i32, source: Option<UnitId> },
    SpawnUnit   { team: TeamId, kind: UnitKindId, x: i32, y: i32 },
    DestroyUnit { target: UnitId },
}

pub struct World {
    pub transforms: SlotMap<UnitId, Transform>, // 或 SparseSet / Archetype ECS
    pub health:     HashMap<UnitId, Health>,    // 生产中用 SparseSet / Vec<Option<T>>
    pub targeting:  HashMap<UnitId, Targeting>,
    pub cmd_buffer: Vec<SimCommand>,            // 避免迭代期间同时可变借用
}
```

> **工程代价**：这不是语法翻译，而是把 `OrderableUnit`（5,470 行）+ `CustomUnit`（4,920 行）+ `BaseUnit`（2,522 行）的每一条行为拆成无副作用的 ECS System 与 Command Buffer 流水线。

### 3.2 壁垒二：3.3 万行自定义单位 `.ini` 引擎与 `logicBooleans` 解释器

`core/src/main/java/com/corrodinggames/rts/game/units/custom/` 单独就占了 **142 个文件、`33,138` LOC**，几乎相当于一个中型编程语言运行时：
- **配置解析与模板继承**：`CustomUnitConfigParser.java`（3,451 行）+ `CustomUnitConfig.java`（2,041 行），支持 `[core]`/`[graphics]`/`[turret_*]`/`[projectile_*]`/`[action_*]`/`[leg_*]`/`[arm_*]`/`[attachment_*]`、`copyFrom` 多级继承、数学宏与大量宽松容错。
- **表达式虚拟机**：`logicBooleans/`（包含 `LogicBooleanGameFunctions.java` `2,075` 行、`VariableScope.java` `1,523` 行）实现了一套能在单位事件、动作条件、显示条件中求值的脚本语言，支持动态类型变量、记忆体、跨单位查询与事件链递归限制。

**“80/20 兼容魔咒”**：  
用 Rust（`winnow` / `chumsky` / `serde`）写一个能跑通 **80% 原版与简单 Mod `.ini`** 的解析器可能只需 3–4 周；但社区头部大型 Mod 大量依赖了原版十年积累的**未文档化行为、隐式类型转换、边界容错和精确执行顺序**——从 80% 追到 99.9% 的工作量往往大于前面全部工作之和。

### 3.3 壁垒三：确定性锁步帧同步与原版 176 协议/存档/回放断代

RWX 当前能兼容原版核心版本码 `176`，依赖三个严苛前提：
1. **二进制流结构逐字节一致**：`GameOutputStream.java` 使用 `DataOutputStream` + `LinkedList outputBlockStack`（嵌套 `StreamBlock` 栈）+ `streamVersion` 序列化存档、回放与联机指令包；
2. **资源校验哈希一致**：联机握手校验 `CustomUnitConfig.configHash` 等摘要；
3. **帧模拟数学结果逐比特一致**：哪怕某一帧某一个单位的坐标只差 `1 ULP`（`0.000001`），几百帧后经过寻路拐角、射程判定与溅射伤害放大，就会演变为彻底的 **Desync（联机不同步）**。

**跨语言/跨架构浮点确定性陷阱**：
- Java `float` / `double` 的运算语义、`Math` / `Utility` 查表三角函数与 Rust 在不同优化级别、不同 CPU 指令集（x86_64 SSE2 vs ARM64 NEON、LLVM 自动启用 `fma` 融合乘加）下的结果**不能保证逐比特一致**。
- `HashMap` 随机种子（Rust 默认 `RandomState` 使用 SipHash 随机化）会导致遍历顺序随机，**必须严禁在模拟层使用默认 `HashMap` 参与状态迭代**。

> **结论**：用 Rust 重写时，**不要执着于与原版 176 帧同步互通**。在纯 Rust 新引擎（路线 B）中，从第一天就应确立确定性铁律：**定点数数学（`fixed` crate，如 `I16F16` / `I32F32`）+ 确定性三角函数查表 + 有序集合（`BTreeMap` / 索引遍历）+ 确定性 PRNG（如 `ChaCha8Rng`）+ 帧状态 CRC/Blake3 校验**。

### 3.4 壁垒四：JVM 模组生态失效与新一代插件体系选型

RWX 现有的 JVM 模组体系（`:mod-api` `8,700` LOC + `JvmModLoader` + `UnitDsl` + `area-control` `990` LOC）建立在 JVM 动态类加载（桌面 `URLClassLoader` / Android `DexClassLoader`）和 Kotlin Compose 编译器插件之上，**在纯 Rust 中 100% 无法沿用**。

新引擎必须从 4 种插件方案中重新选型：

| 方案 | 性能 | 内存安全/沙箱 | 桌面 + Android + Web 跨端 | 热重载 | 自定义 UI 能力 | 学习曲线 | 综合推荐 |
|---|---|---|---|---|---|---|---|
| **WASM（`wasmtime` / Component Model）** | 极高（接近原生） | **极强**（内存隔离 + Fuel 计费防死循环） | 桌面极好；Android 需关注体积与 JIT 策略；Web 原生跑 WASM | 好 | 需通过宿主 UI Schema 描述 | 中（可用 Rust/C/Zig/TS 写 Mod） | **★★★★★（核心逻辑插件首选）** |
| **Luau / Lua（`mlua`）** | 高 | 强（沙箱可控） | **极好**（纯 C/Rust 静态链接，无 JIT 限制） | **极好** | 通过宿主 API 注册面板 | 低（RTS 模组圈最熟） | **★★★★★（玩法脚本首选）** |
| **Rhai** | 中 | 强 | 极好（纯 Rust） | 极好 | 通过宿主 API | 低 | ★★★☆☆（轻量规则/触发器） |
| **原生动态库（`cdylib`）** | 最高 | **无**（崩一个全游戏崩溃 + 极高安全风险） | 差（需为每个 OS/CPU 单独编译，Web 不可用） | 差 | 无限制（但易崩溃） | 高 | ★☆☆☆☆（不建议给社区玩家分发） |

> **最佳实践组合**：**TOML / RON 数据驱动定义单位**（覆盖 90% 内容 Mod）+ **Luau 或 WASM**（覆盖自定义 `GameMode`、AI、技能逻辑）+ **声明式 UI Schema**（宿主统一用 `rwx-ui` 渲染模组 HUD/窗口，避免让 Mod 直接操作底层绘图指针）。

### 3.5 壁垒五：渲染管线红利（`wgpu` 一统 4 端）与跨平台 UI 短板

- **渲染层（Rust 明显占优）**：  
  RWX 当前维护了 **4 套图形后端**（Desktop Skia、Desktop Slick2D-LWJGL3、Android Canvas、Android OpenGL ES），光是 `GraphicsEngine` 的各端适配就有数千行代码，且 Skia 不支持团队 GLSL 着色器。  
  换成 Rust + **`wgpu`** 后，可以用**一套代码**（Instanced 2D Sprite Batching + GPU 团队染色 WGSL Shader + Texture Array / Atlas + 计算着色器或 R8 纹理迷雾）统一运行在 **Vulkan（Win/Linux/Android）、DX12（Win）、Metal（macOS/iOS）、WebGPU/WebGL2（浏览器）**。
- **UI 层（Rust 相对 Compose Multiplatform 明显吃亏）**：  
  RWX 的 `:ui` 虽然代码量只有 `4,822` LOC，但依托 Compose Multiplatform 免费获得了极高的移动端体验基准。Rust 生态各 UI 方案的现实短板如下：
  - **`egui`**：开发效率极高、适合工具/调试面板和轻量游戏菜单，但默认视觉样式偏工具感，**Android 中文 IME 组合输入、多指触控惯性滚动与复杂表单体验弱于 Compose**；
  - **`iced`**：架构类似 Elm/MVI（很契合 RWX 现有 `AppUiState` 思路），桌面美观，但移动端成熟度与生态组件不如 Compose；
  - **`Slint`**：声明式 DSL + 渲染轻量 + 移动端支持相对最好，但需引入独立 `.slint` 语言与商业协议考量（开源项目可用 GPLv3 或 Royalty-Free 许可条款需核对）；
  - **`Bevy UI`**：与 ECS 天然一体，但中俄英混排字体回退、复杂滚动列表与 IME 仍在快速演进中。

### 3.6 壁垒六：音频、P2P 网络、Steamworks 与全平台构建链路重构

- **P2P 网络（Rust 明显更干净）**：RWX 目前桌面端依赖 `dev.onvoid.webrtc:webrtc-java`、Android 端依赖 `io.github.webrtc-sdk:android`，两套 JNI 库版本、ABI 和异常语义各不相同。Rust 可用 **`str0m` / `webrtc-rs`**（WebRTC）或 **`quinn`**（QUIC，如果新引擎允许自带中继）统一全平台协议栈。
- **音频**：桌面端替代 OpenAL + `jogg`/`jorbis` 非常轻松（`kira` 或 `rodio` + `symphonia`），但需专门处理 **Android 前后台切换暂停 BGM 与音频焦点恢复**。
- **Android 生命周期与构建**：Rust 构建 Android 需引入 `cargo-ndk` + `android-activity`（处理 `SurfaceCreated` / `SurfaceDestroyed` 时的 `wgpu::Surface` 重建、屏幕刘海区 `insets` 与文件选择器 SAF 桥接），整体调试链路比纯 Gradle 工程略重。

---

## 第四章：三条演进路线的完整架构蓝图与实操方案

### 4.1 路线 A（工程最优选）：JVM 主体 + Rust 局部加速（Java 25 FFM / Android JNI）

**核心思想**：保留 RWX 全部既有资产（Java/Kotlin 核心、Compose UI、`.ini`/JVM 模组生态与 100% 原版 176 联机兼容性），只在边界清晰、算力密集或跨端原生库维护成本高的模块引入 **“纯 Rust 核心 Crate + 双端薄胶水层”**。

#### 4.1.1 混合架构总览与双端 FFI 分层

由于桌面端已运行在 **Java 25**（支持正式版 Foreign Function & Memory API，`java.lang.foreign`），而 Android ART 不提供 `java.lang.foreign`，最干净的分层是 **一套纯 Rust 业务 Crate + 两层极薄胶水（`rwx-cabi` 给桌面 FFM，`rwx-jni` 给 Android JNI）**：

```mermaid
flowchart TB
    subgraph JVM["RWX 现有 JVM 主体 (Kotlin + Java 25, 100% 原版兼容)"]
        Engine["GameEngine / GameLogic / PathEngine"]
        UI["Compose Multiplatform UI (:ui)"]
        ModSys["JVM Mod API + JvmModAssetStore"]
        P2P["P2PLobbyService + WebRtcTunnelProxy (接口)"]
    end

    subgraph DI["Koin 平台注入与回退层"]
        CoreIf["接口契约 + 纯 JVM 回退实现 (默认保底)"]
        FFM["桌面端: Java 25 FFM (Linker / Arena / MemorySegment)"]
        JNI["Android 端: 极薄 JNI 包装 (cargo-ndk, arm64-v8a)"]
    end

    subgraph Glue["薄胶水层 (零业务逻辑, 统一 catch_unwind)"]
        CABI["rwx-cabi (extern 'C' 稳定 ABI)"]
        RJNI["rwx-jni (jni crate)"]
    end

    subgraph Rust["纯 Rust 核心加速 Crate (可独立 cargo test / bench)"]
        RPath["rwx-path: 扁平网格 A* + 批处理 / 流场"]
        RNet["rwx-p2p: str0m (纯 DataChannel) + tokio 代理"]
        RVault["rwx-vault: aes-gcm + sha2/ed25519 + zeroize"]
        RSpatial["rwx-spatial: 战争迷雾与空间哈希 (可选)"]
    end

    Engine --> CoreIf
    ModSys --> CoreIf
    P2P --> CoreIf
    CoreIf -->|"桌面启用原生"| FFM --> CABI
    CoreIf -->|"Android 启用原生"| JNI --> RJNI
    CABI --> RPath & RNet & RVault & RSpatial
    RJNI --> RPath & RNet & RVault & RSpatial
```

**分层红利**：
- **零侵入上层**：`:core` 只依赖抽象接口，通过 `desktopModule` / `androidModule` 注入对应实现；任何环境加载动态库失败或被开关关闭，均自动回退到现有纯 JVM 实现。
- **桌面零 JNI**：`desktop/build.gradle.kts` 的 `jvmArgs` **已开启 `--enable-native-access=ALL-UNNAMED`**，直接满足 Java 25 对 FFM 的授权要求，无需编写和维护 C/C++ 头文件。
- **Android 产物可控**：仅编译 `arm64-v8a`（与 `android/build.gradle.kts` 的 `abiFilters += listOf("arm64-v8a")` 完全一致），生成单一 `librwx_native.so`。

#### 4.1.2 四个高 ROI 切入点的源码级改造方案

按 **“收益 / 风险比”** 从高到低排序，每个切入点均直接对应当前仓库真实文件与字段：

##### #1 寻路与流场内核 `rwx-path`（优先级最高，风险最低）

- **真实源码锚点**：
  - `core/src/main/java/com/corrodinggames/rts/gameFramework/path/PathEngine.java`：持有 `short widthTiles`、`short heightTiles`、多张 `PathCostMap`（`noneCostMap`、`landCostMap`、`buildingCostMap`、`airCostMap` 统一存于 `PathCostMap[] v`）、求解器线程池 `ArrayList<PathSolver> H` 与任务队列 `LinkedList<Path> I/J`。
  - `core/src/main/java/com/corrodinggames/rts/gameFramework/pathfinding/PathCostMap.java`：底层本来就是一维扁平原生数组——`byte[] d`（地形静态代价）、`byte[] e`（动态净空/建筑阻挡）、`byte[] f`（单位净空）、`short[] g`、`byte[] j`。
  - `core/src/main/java/com/corrodinggames/rts/gameFramework/pathfinding/PathSolver.java`（1,006 行）：运行在独立工作线程（`Runnable`），内部手写对象池 `PathOpenListPool` 仅是为了缓解 JVM GC 分配压力。
- **零拷贝内存策略（避免逐次拷地图）**：
  - 在 `PathCostMap` 绑定一个 **Rust 侧持有的网格句柄 `CostGridHandle(u64)` + 版本号（dirty revision）**；
  - **只有建房/拆楼/地形变动**时，才把脏矩形或变动数组同步到 Rust 侧；
  - 每次寻路请求只传 `(grid_handle, start_x, start_y, goal_x, goal_y, flags, out_pts_ptr, out_cap)`，避免每次寻路复制整张 `width * height` 网格。
- **批量化并行求解**：
  - 改造 `PathEngine` 消费队列 `I/J`，支持一次将同帧积压的多个 `Path` 打包进连续数组调用 `rwx_solve_batch(...)`，Rust 内部利用固定线程池（或 `rayon`）并行求解，将跨 FFI 固定开销摊薄到几乎为零。
- **联机确定性铁律（极其关键！）**：
  - 原版多人联机是锁步帧同步：**如果 Rust 寻路在等代价格子上的 tie-breaking（同代价优先顺序）与原版 `PathSolver` 不一致，就会与未开启 Rust 加速的原版/旧客户端发生 Desync**。
  - 必须采用 **双模式设计**：
    - **兼容模式（默认联机）**：严格复刻原版 `PathSolver` 的 8 邻域遍历顺序、对角线惩罚与整数启发式，并用无头模式采样做 **100% 路径/代价一致性比对**；
    - **增强模式（单人 / 全员 RWX P2P 房间通过 `FeatureMessages` 协商开启）**：启用 JPS / 真流场批处理加速。

##### #2 统一跨平台 P2P 隧道 `rwx-p2p`（架构减负最立竿见影）

- **真实源码锚点**：
  - 抽象接口已经非常干净：`core/src/main/kotlin/io/github/rwx/p2p/WebRtcTunnelProxy.kt`，通过 `WebRtcTunnelProxy.registerFactory { config -> ... }` 在 `DesktopModules.kt` 和 `AndroidModules.kt` 分别注入。
  - 现有痛点：`DesktopWebRtcTunnelProxy.kt` 依赖 `dev.onvoid.webrtc:webrtc-java`（被迫引入 `AudioDeviceModule` 等音视频模块，而 RWX 实际**只用了 3 类 DataChannel**：`rwx-game`、`rwx-feature` 与 `modTransfers`）；Android 端又单独依赖 `io.github.webrtc-sdk:android`。两套 C++ WebRTC 原生包体积庞大、API 与错误语义不统一。
- **Rust 替换方案**：
  - 使用 **`str0m`（纯 Rust Sans-IO WebRTC，仅编译 DataChannel，无音视频/C++ 依赖）+ `tokio` 本地 TCP 回环代理** 实现单一 `RustWebRtcTunnelProxy`；
  - 保留 `P2PLobbyService.kt` 的 HTTP 大厅发现与 `p2p.toml` 配置逻辑不动；
  - Rust 侧暴露极简句柄 API：`start_host`、`start_client`、`handle_signal_json`、`poll_outbound_signals`、`open_transfer`、`stop`，内部直接完成 `127.0.0.1:<port> ↔ rwx-game DataChannel` 双向转发；
  - 同时天然为 README 路线图中的 **“中继 / 兜底连通性改进”** 铺路（可在同一 `rwx-p2p` crate 内平滑接入 TURN / QUIC 中继回退）。

##### #3 模组资产加解密与签名金库 `rwx-vault`

- **真实源码锚点**：
  - `core/src/main/kotlin/io/github/rwx/mod/asset/JvmModAssetStore.kt`：在 `requireAuthorized()` 中逐个调用 `verifyEncryptedBlob` 校验所有加密块，同时检验 `INDEX_ENTRY` 的 SHA-256 摘要与 AES-GCM 16 字节认证标签。
  - `mod-tools/src/main/kotlin/io/github/rwx/mod/tools/ModAssetTool.kt`：负责生成对称密钥/PKI 证书链及加密打包。
- **Rust 替换方案**：
  - 用 `aes-gcm` + `sha2` + `ed25519-dalek` + `zeroize` 统一加解密与验签内核；
  - 收益：利用 CPU 硬件 AES-NI / ARMv8 Crypto 指令显著缩短大型加密模组的启动验签耗时，并在密钥对象 Drop 时由 `zeroize` 主动擦除原生内存，防止 JVM 堆转储泄露密钥。

##### #4 大地图战争迷雾与空间查询 `rwx-spatial`（可选进阶）

- **触发条件**：仅在前 3 项完成且实测 Profiler 证明瓶颈确实转移到 `TileMap` 迷雾刷新或 `game/units/spatial` 邻域查询时才立项。
- **调用模式**：每帧一次性传入紧凑的扁平数组 `UnitSightEntry { x, y, team, sight_radius }[]` → Rust 使用 SIMD 批量更新迷雾字节图 → 写回复用 `MemorySegment` 供渲染后端上传纹理。严禁每只单位单独跨 FFI 查询。

#### 4.1.3 跨语言 ABI 设计规范与内存安全铁律

工程落地必须遵守 **4 条 FFI 铁律**：

1. **严禁 Panic 跨 FFI 边界**：所有 `extern "C"` 函数必须包裹 `std::panic::catch_unwind`，捕获 panic 后返回明确错误码，并把错误信息写入线程局部 `LAST_ERROR` 字符串供 Java 侧读取日志。
2. **句柄化生命周期（Opaque Handle）**：禁止把 Rust 内部复杂结构体裸指针暴露给 JVM；统一使用 `u64` 句柄（内部存于 `Mutex<Slab<...>>` 或 `DashMap`），并在 Java 侧实现 `AutoCloseable` + `java.lang.ref.Cleaner` 双保险释放，防止泄漏或 double-free。
3. **调用方持有缓冲区（消除跨分配器 free）**：所有输入/输出数组均由 JVM `Arena` / `DirectByteBuffer` 分配，Rust 仅借用读写切片，绝不在 Rust 分配后再让 Java 尝试释放。
4. **耗时调用远离 UI 线程**：批量寻路与资产验签均在工作线程调用，严禁在 Swing EDT、Android 主线程或 Compose 渲染回调中同步阻塞等待 Rust。

##### 工程级参考骨架：Rust `rwx-cabi` + Java 25 FFM（概念示意，非仓库既有代码）

**Rust 侧（`native/rwx-cabi/src/lib.rs`）**：
```rust
use std::cell::RefCell;
use std::ffi::c_char;
use std::panic::{catch_unwind, AssertUnwindSafe};

pub const RWX_OK: i32 = 0;
pub const RWX_ERR_INVALID_ARG: i32 = -1;
pub const RWX_ERR_BAD_HANDLE: i32 = -2;
pub const RWX_ERR_PANIC: i32 = -99;

thread_local! {
    static LAST_ERROR: RefCell<Vec<u8>> = const { RefCell::new(Vec::new()) };
}

fn set_last_error(msg: impl Into<String>) {
    LAST_ERROR.with(|slot| {
        let mut buf = slot.borrow_mut();
        buf.clear();
        buf.extend_from_slice(msg.into().as_bytes());
        buf.push(0);
    });
}

fn ffi_guard(f: impl FnOnce() -> i32) -> i32 {
    match catch_unwind(AssertUnwindSafe(f)) {
        Ok(code) => code,
        Err(payload) => {
            let msg = payload
                .downcast_ref::<&str>()
                .map(|s| (*s).to_string())
                .or_else(|| payload.downcast_ref::<String>().cloned())
                .unwrap_or_else(|| "unknown rust panic".to_string());
            set_last_error(msg);
            RWX_ERR_PANIC
        }
    }
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct PathRequest {
    pub start_x: i16,
    pub start_y: i16,
    pub goal_x: i16,
    pub goal_y: i16,
    pub flags: u32,
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct GridPoint {
    pub x: i16,
    pub y: i16,
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct PathResult {
    pub offset: u32, // 在共享 out_points 缓冲中的起始索引
    pub len: u32,    // 写入的航点数（0 表示不可达）
    pub status: i32,
}

/// 创建/注册地图静态代价网格，返回 u64 句柄
#[no_mangle]
pub unsafe extern "C" fn rwx_grid_create(
    width: i32,
    height: i32,
    static_costs: *const u8,
    out_handle: *mut u64,
) -> i32 {
    ffi_guard(|| {
        if width <= 0 || height <= 0 || static_costs.is_null() || out_handle.is_null() {
            set_last_error("invalid grid arguments");
            return RWX_ERR_INVALID_ARG;
        }
        let _costs = std::slice::from_raw_parts(static_costs, (width * height) as usize);
        // 写入全局 Slab/DashMap，输出 u64 handle
        *out_handle = 1;
        RWX_OK
    })
}

/// 批量求解寻路请求（内部可并行）
#[no_mangle]
pub unsafe extern "C" fn rwx_path_solve_batch(
    grid_handle: u64,
    requests: *const PathRequest,
    request_count: u32,
    out_results: *mut PathResult,
    out_points: *mut GridPoint,
    out_points_cap: u32,
) -> i32 {
    ffi_guard(|| {
        if requests.is_null() || out_results.is_null() || out_points.is_null() {
            set_last_error("null buffer passed to solve_batch");
            return RWX_ERR_INVALID_ARG;
        }
        let _reqs = std::slice::from_raw_parts(requests, request_count as usize);
        let _results = std::slice::from_raw_parts_mut(out_results, request_count as usize);
        let _pts = std::slice::from_raw_parts_mut(out_points, out_points_cap as usize);
        let _ = grid_handle;
        RWX_OK
    })
}

#[no_mangle]
pub extern "C" fn rwx_grid_destroy(grid_handle: u64) -> i32 {
    ffi_guard(|| {
        let _ = grid_handle;
        RWX_OK
    })
}

#[no_mangle]
pub extern "C" fn rwx_last_error_ptr() -> *const c_char {
    LAST_ERROR.with(|slot| {
        let buf = slot.borrow();
        if buf.is_empty() { std::ptr::null() } else { buf.as_ptr() as *const c_char }
    })
}
```

**Java 25 FFM 侧（`RustPathEngine.java`，带 `AutoCloseable` 与自动回退）**：
```java
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;

public final class RustPathEngine implements AutoCloseable {
    private static final Linker LINKER = Linker.nativeLinker();
    private static final StructLayout REQ_LAYOUT = MemoryLayout.structLayout(
        ValueLayout.JAVA_SHORT.withName("start_x"),
        ValueLayout.JAVA_SHORT.withName("start_y"),
        ValueLayout.JAVA_SHORT.withName("goal_x"),
        ValueLayout.JAVA_SHORT.withName("goal_y"),
        ValueLayout.JAVA_INT.withName("flags")
    );
    private static final StructLayout POINT_LAYOUT = MemoryLayout.structLayout(
        ValueLayout.JAVA_SHORT.withName("x"),
        ValueLayout.JAVA_SHORT.withName("y")
    );

    private final Arena arena;
    private final MemorySegment reqBuf;
    private final MemorySegment resultBuf;
    private final MemorySegment pointBuf;
    private final MethodHandle solveBatch;
    private final MethodHandle destroyGrid;
    private long gridHandle;

    public static RustPathEngine tryOpen(int width, int height, byte[] costs, int maxBatch) {
        if (!Boolean.parseBoolean(System.getProperty("rwx.native.enabled", "false"))) {
            return null; // 未开启时直接走原 Java PathSolver
        }
        try {
            SymbolLookup lookup = SymbolLookup.libraryLookup("rwx_native", Arena.global());
            // 绑定 MethodHandle、调用 rwx_grid_create 并返回实例；失败返回 null 回退 JVM
            return new RustPathEngine(lookup, maxBatch);
        } catch (Throwable t) {
            return null;
        }
    }

    private RustPathEngine(SymbolLookup lookup, int maxBatch) {
        this.arena = Arena.ofShared(); // 仅在独立工作线程生命周期内复用
        this.reqBuf = arena.allocate(REQ_LAYOUT, maxBatch);
        this.resultBuf = arena.allocate(ValueLayout.JAVA_INT, maxBatch * 3L);
        this.pointBuf = arena.allocate(POINT_LAYOUT, maxBatch * 256L);
        this.solveBatch = LINKER.downcallHandle(
            lookup.find("rwx_path_solve_batch").orElseThrow(),
            FunctionDescriptor.of(
                ValueLayout.JAVA_INT,
                ValueLayout.JAVA_LONG,
                ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT
            )
        );
        this.destroyGrid = LINKER.downcallHandle(
            lookup.find("rwx_grid_destroy").orElseThrow(),
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG)
        );
    }

    @Override
    public void close() {
        try {
            if (gridHandle != 0L) {
                destroyGrid.invokeExact(gridHandle);
                gridHandle = 0L;
            }
        } catch (Throwable ignored) {
        } finally {
            arena.close();
        }
    }
}
```

#### 4.1.4 推荐目录结构、Gradle + Cargo 联动与 CI/CD 集成

在仓库根目录新增独立的 `native/` Cargo Workspace，**不干扰现有 8 个 Gradle 子模块的依赖拓扑**：

```text
RWX/
├── core/                         # 现有核心模块（仅增加接口与薄 Bridge 类）
├── desktop/                      # 打包 native/target/release/rwx_native.{dll,so,dylib}
├── android/
│   └── src/main/jniLibs/
│       └── arm64-v8a/
│           └── librwx_native.so  # 由 cargo-ndk 自动产出
└── native/                       # 新增：Rust Cargo Workspace
    ├── Cargo.toml                # [workspace] members = [...]
    ├── rwx-path/                 # 纯寻路与流场核心（无 FFI 依赖，可独立 bench）
    ├── rwx-p2p/                  # str0m WebRTC DataChannel + tokio 本地代理
    ├── rwx-vault/                # AES-GCM / SHA-256 / Ed25519 / zeroize
    ├── rwx-cabi/                 # 桌面端 cdylib（稳定 extern "C" ABI）
    └── rwx-jni/                  # Android 端 cdylib（基于 jni crate）
```

**Gradle 与 CI/CD 最小联动改造点**：
1. **`buildSrc` 新增 `RustBuildSupport.kt`**：
   - `buildRustDesktopNative`：执行 `cargo build --release -p rwx-cabi`，产物复制进 `desktop/build/generated/native/<os-arch>/` 并由 `desktop/build.gradle.kts` 的 `processResources` 打入运行时 JAR / `compose.desktop` 发行镜像；
   - `buildRustAndroidNative`：执行 `cargo ndk -t arm64-v8a -o android/src/main/jniLibs build --release -p rwx-jni`（挂载在 `preBuild` 之前）。
   - 提供 `-Prwx.skipRust=true` 开关，让只改 UI/文案的贡献者**无需安装 Rust 工具链**也能正常编译运行。
2. **`.github/workflows/ci.yml`**：
   - 在 `build-desktop`（4 平台矩阵：`linux-x64`、`windows-x64`、`macos-x64`、`macos-arm64`）和 `build-android` Job 中加入 `dtolnay/rust-toolchain@stable`（Android 额外添加 `targets: aarch64-linux-android` 与 `cargo-ndk`）；
   - 增加 `Swatinem/rust-cache@v2` 缓存 `native/target`，避免每次 CI 全量重编。

#### 4.1.5 调试、灰度开关（Shadow 模式）与回退机制

为保证生产环境零事故，建议内置三级运行时开关（JVM `-D` 属性优先，环境变量兜底）：

| 开关 | 可选值 | 默认值 | 行为说明 |
|---|---|---|---|
| `rwx.native.enabled` | `true` / `false` | `false`（验证期）→ `true`（稳定后） | 原生加速总开关；置 `false` 时完全不加载动态库 |
| `rwx.native.path` | `off` / `shadow` / `active` | `off` | **`shadow` 影子对比模式**：每次寻路同时跑 Java 与 Rust，**仍采用 Java 结果驱动游戏**，并在后台校验路径终点/代价差异写入日志，实现零风险线上验收 |
| `rwx.native.p2p` | `java` / `rust` | `java` | 控制 `WebRtcTunnelProxy` 工厂选用现有 JNI WebRTC 还是 `RustWebRtcTunnelProxy` |
| `rwx.native.vault` | `java` / `rust` | `java` | 控制 `JvmModAssetStore` 验签与解密后端 |

- **可观测性**：在 `BenchFrameProbe`（`desktop/src/main/kotlin/io/github/rwx/bench/BenchFrameProbe.kt`）中新增 `native_path_us`、`native_batch_size`、`shadow_mismatch_count` 指标；
- **异常降级**：任意一次 `UnsatisfiedLinkError` 或 `RWX_ERR_PANIC` 触发后，记录完整 `rwx_last_error_ptr()` 到 `AppLogger` / `FileCrashReporter`，并**当场熔断切回纯 JVM 实现**，确保玩家绝不闪退。

#### 4.1.6 分阶段落地节奏（6–10 周路线图）

| 阶段 | 周期 | 交付内容 | 验收标准（Go / No-Go） |
|---|---|---|---|
| **Phase 1：脚手架 + `rwx-path` 影子模式** | 第 1–2 周 | 建立 `native/` Workspace、`rwx-path`、`rwx-cabi`、Gradle `-Prwx.skipRust` 开关及桌面 FFM `shadow` 模式 | 5 张典型大地图无头回放 600 tick，`shadow_mismatch_count == 0`（兼容模式） |
| **Phase 2：`rwx-path` 正式切换 + Android 对齐** | 第 3–4 周 | 开启批量寻路、完善 `rwx-jni` 与 `cargo-ndk` 构建，接入 CI 4+1 平台矩阵 | 千单位寻路 P99 耗时显著下降（目标 **≥3x**），JVM 寻路 GC 分配趋近于 0 |
| **Phase 3：`rwx-p2p` 统一双端 WebRTC** | 第 5–8 周 | 用 `str0m` + `tokio` 实现 `RustWebRtcTunnelProxy`，覆盖 `rwx-game`、`rwx-feature`、`modTransfers` | Windows ↔ Android 跨端打洞/模组自动同步连续压测通过，安装包体积显著下降，移除旧 JNI WebRTC 依赖 |
| **Phase 4：`rwx-vault` 加速与清理** | 第 9–10 周 | 替换 `JvmModAssetStore` 核心验签/解密与 `mod-tools` 底层，按需评估 `rwx-spatial` | 大型加密模组启动验签耗时显著缩短，密钥支持 `zeroize` 原生擦除 |

---

### 4.2 路线 B（长期天花板）：纯 Rust 跨平台 RTS“精神续作”架构蓝图

如果你的目标是打造下一代开源 RTS 引擎，建议采用 **10-Crate Cargo Workspace 分层架构**，核心铁律是：**`rwx-sim` 零 IO、零图形、零异步、零浮点数（全部定点数），可在任何平台（含无头服务端与浏览器 WASM）100% 确定性回放**。

```mermaid
flowchart TD
    subgraph Apps["终端宿主层"]
        AppDesktop["rwx-app-desktop (winit + Steamworks)"]
        AppAndroid["rwx-app-android (android-activity + cargo-ndk)"]
        AppWeb["rwx-app-web (wasm32 + WebGPU/WebGL2)"]
    end

    subgraph Presentation["表现与交互层"]
        UI["rwx-ui (Slint / egui / iced)"]
        Render["rwx-render (wgpu 2D Instanced Batch + WGSL)"]
        Audio["rwx-audio (kira / rodio + symphonia)"]
    end

    subgraph Runtime["网络与扩展层"]
        Net["rwx-net (quinn / str0m + Lockstep 帧缓冲)"]
        Mod["rwx-mod-wasm (wasmtime / mlua-Luau)"]
        Importer["rwx-ini-importer (.ini / .tmx 导入转换器)"]
    end

    subgraph Core["纯确定性核心层 (无 IO / 无图形 / 无浮点)"]
        Sim["rwx-sim (ECS World + 确定性 Command 队列 + 校验和)"]
        Path["rwx-path (定点数 A* / 流场 / RVO 避障)"]
        Math["rwx-math (fixed 定点数 + 查表三角函数 + PRNG)"]
    end

    AppDesktop --> UI & Render & Audio & Net & Mod & Importer
    AppAndroid --> UI & Render & Audio & Net & Mod
    AppWeb --> UI & Render & Audio & Net
    UI --> Sim
    Render --> Sim
    Net --> Sim
    Mod --> Sim
    Importer --> Sim
    Sim --> Path --> Math
    Sim --> Math
```

#### 分阶段里程碑与粗略工期评估（单名资深 Rust 工程师全职参考量级）

| 阶段 | 核心交付物 | 验证标准 | 粗略工期 |
|---|---|---|---|
| **M1：最小渲染与模拟闭环** | `rwx-math` + `rwx-sim` 最小 ECS + `rwx-render` (`wgpu` 批量精灵绘制 + 镜头缩放) + `.tmx` 地图加载 | 同屏渲染 5,000 个移动精灵稳定 60+ FPS | 1.5–2 个月 |
| **M2：寻路、流场与基础交互** | `rwx-path`（分层 A* + 流场 + 碰撞/RVO 避障）+ 框选/编队/指令队列 | 1,000 单位集群穿过狭窄桥口不卡死、不重叠抖动 | 1.5–2 个月 |
| **M3：单位数据管线与战斗** | TOML/RON 单位定义 + `.ini` 常用子集导入转换器 + 炮塔/弹道/建造/经济/战争迷雾 | 能直接导入并跑通经典原版单位对战闭环 | 3–4 个月 |
| **M4：确定性锁步联机与回放** | `rwx-net`（`quinn`/`str0m` + 输入缓冲 + 帧哈希校验）+ 二进制确定性回放 + 无头 Fuzz 测试 | Win/Linux/Android 跨平台千局压测零 Desync | 2–3 个月 |
| **M5：模组运行时与地图编辑器** | `rwx-mod-wasm`（或 Luau）+ 声明式 HUD Schema + 区域控制示例 Mod + 沙盒编辑器 | 外部插件安全加载/卸载，死循环被 Fuel/超时拦截 | 2–3 个月 |
| **M6：移动端打磨与 Web 发布** | Android 多指触控/IME/后台暂停 BGM + `wasm32` WebGPU 网页版 + CI 全平台自动发包 | 全平台可游玩、可联机、可下载安装包 | 2–3 个月 |

> 合计约为 **12–17 人月** 才能达到功能丰富的 Beta 阶段；若要补齐 AI、完善 UI、打磨社区生态与 Mod 迁移工具，通常需 **18–24+ 人月**。

---

### 4.3 路线 C（规避陷阱）：100% 兼容原版 176 的纯 Rust 复刻

强烈不建议立项路线 C，核心原因有三：
1. **双倍惩罚**：既要承担路线 B 的全部重构成本，又要额外逆向并逐比特复刻 `GameOutputStream`、`CustomUnitConfig.configHash`、Java 浮点与查表顺序、以及 `units/custom/`（`33,138` LOC）十年积累的全部隐式规则。
2. **长期脆弱性**：哪怕复刻完成，原版或社区 Mod 中任何一个未覆盖的边缘语义都会导致联机直接 Desync，维护成本永无止境。
3. **生态错位**：原版 176 生态本身已经由 RWX 的 Kotlin + Java 25 架构完美承接，再花 2–4 人年做一个同样受限于 176 历史设计（如全局状态与旧同步协议）的 Rust 拷贝没有战略意义。

---

## 第五章：RWX 现有技术栈 → Rust 生态逐项替代选型总表

| 领域 | RWX 当前方案（Kotlin / Java） | Rust 推荐主选 | 备选方案 | 迁移关键注意事项 |
|---|---|---|---|---|
| **语言与构建** | Java 25 + Kotlin `2.4.20` + Gradle | Rust stable + Cargo Workspace | `xtask` 自定义构建脚本 | Android 配合 `cargo-ndk`，CI 用 `cargo-nextest` + `cross` |
| **核心模拟 / ECS** | 原版 OOP 继承树 + `BaseUnit` | `bevy_ecs`（独立使用）或自研 `SlotMap` + `SparseSet` | `hecs`、`legion` | 确定性 RTS 往往“自研紧凑 `SlotMap` + 确定性遍历序”比通用 ECS 更易控 Desync |
| **确定性数学** | IEEE 754 `float` + 查表 | `fixed`（`I16F16` / `I32F32`）+ 自研确定性 `sin/cos/sqrt` | `glam`（仅用于渲染与镜头，**不进模拟核**） | 严格区分“模拟坐标（定点数）”与“渲染插值坐标（`f32`）” |
| **2D / 3D 图形** | Skia / Slick2D-LWJGL3 / Android Canvas & GLES | `wgpu` + `winit` | `macroquad`（仅适合原型） | 2D RTS 必须自写 Instanced Sprite Batch + 纹理图集 + 迷雾 R8 纹理 |
| **跨平台 UI** | Compose Multiplatform `1.12.1` | `Slint`（重体验）或 `egui`（重效率） | `iced`、Tauri/WebView（仅桌面） | 重点提前验证 **Android 中文 IME 组合态** 与中俄英字体回退 |
| **音频** | OpenAL + `jogg`/`jorbis` / `AndroidMediaMusic` | `kira` + `symphonia` | `rodio`、`cpal` | Android 侧需显式处理前后台暂停与焦点抢占 |
| **异步运行时** | `kotlinx-coroutines` `1.11.0` | `tokio`（仅网络/IO 线程，**不进 `rwx-sim`**） | `smol` | 模拟主循环固定步长单独线程驱动，避免 async 调度引入时序抖动 |
| **P2P 与传输** | `net.rudp` + `webrtc-java` / `android-webrtc` | `quinn`（QUIC）+ `str0m`（无 Sans-IO WebRTC） | `webrtc-rs`、`iroh` | `str0m` 无内置运行时、极易测试且跨平台最干净 |
| **HTTP 客户端** | Ktor CIO `3.6.0` + Apache HttpClient `4.5.14` | `reqwest`（`rustls-tls`） | `ureq`（同步轻量） | 用 `rustls` 避免跨平台 OpenSSL 静态链接折磨 |
| **配置与序列化** | `kotlinx-serialization` + `tomlkt` | `serde` + `toml` / `ron` / `bincode`（或 `postcard`） | `bitcode`（联机极小包） | 联机帧包与回放推荐紧凑定长二进制（`postcard`/`bitcode`） |
| **资产加解密** | `mod-tools` + `JvmModAssetStore` | `aes-gcm` / `chacha20poly1305` + `ed25519-dalek` + `blake3` + `zeroize` | `ring` | `zeroize` 可确保密钥从内存及时清零 |
| **模组脚本/插件** | `mod-api`（Kotlin DSL）+ ClassLoader / DexClassLoader | `wasmtime`（Component Model）或 `mlua`（Luau） | `rhai` | 优先评估 Android 与 Web 端限制：Luau 跨端最省心，WASM 沙箱最彻底 |
| **日志与性能分析** | SLF4J + Logback / Timber + `BenchFrameProbe` | `tracing` + `tracing-subscriber` + `tracy-client` | `puffin` | `tracy` 帧时间剖析对 RTS 卡顿定位极强 |
| **Steam 集成** | `steamworks4j` `1.10.0` | `steamworks`（`steamworks-rs`） | 条件编译 `#[cfg(feature = "steam")]` | 仅桌面发行包启用，保持与核心解耦 |
| **国际化（i18n）** | `buildSrc` 生成 `I18n.kt`（`.properties`） | `fluent`（`fluent-bundle`）或 `rust-i18n` | 编译期脚本生成强类型 key | 可直接写小型转换脚本复用现有 `assets/i18n/ui*.properties` |

---

## 第六章：风险清单与低成本 2 周 PoC 验证操作步骤

### 6.1 Top 6 架构风险与缓解措施

| 风险 | 严重度 | 缓解策略 |
|---|---|---|
| **过度工程化：中途烂尾在 15 万行核心重写中** | 极高 | 先跑路线 A 的 2 周 PoC；即使启动路线 B，也严守 M1→M6 纵向切片，每个里程碑都必须有可玩的构建产物 |
| **Android 端中文 IME 与触控体验滑坡** | 高 | 在 M1 阶段就用真实 Android 手机测试目标 UI 框架的中文拼音输入、多指缩放与刘海屏安全区 |
| **跨平台联机出现隐蔽 Desync** | 高 | 模拟核零浮点 + 禁止默认 `HashMap` 参与迭代 + CI 自动跑 **双架构（x86_64 vs ARM64）回放逐帧哈希比对测试** |
| **社区 Mod 作者流失（失去 `.ini` / JVM API）** | 高 | 提供 `.ini` 常见字段批量导入转换器（导出带告警清单的 TOML/RON）+ 选择上手门槛低的 Luau 作为脚本首选 |
| **FFM / JNI 跨边界调用开销反向拖慢（路线 A）** | 中 | 坚持**粗粒度批量调用**（一次传入整张地图或一批寻路请求，禁止每只单位每帧跨边界调小函数） |
| **Android 打包与调试链路复杂度上升** | 中 | 桌面端优先迭代验证逻辑，Android 端通过自动化 CI 脚本统一编译 `arm64-v8a` 的 `.so`（路线 A）或 APK（路线 B） |

### 6.2 2 周最小可行 PoC 验证方案（以寻路内核为切入点）

无论你未来想走路线 A 还是路线 B，都强烈建议先用 **2 周低成本 PoC** 用真实数据验证收益，而不是凭直觉立项：

1. **第 1–3 天：利用 RWX 现有无头模式采集基准样本**
   - 直接使用仓库已有的 Headless 模式跑典型大地图：
     ```bash
     ./gradlew :desktop:run --args="--headless --map=<大地图路径> --ticks=600"
     ```
   - 在 `PathSolver.java` 中临时打点导出：地图通行网格（`width`、`height`、`byte[]` 代价图）以及 1,000～5,000 次典型起终点寻路请求（作为只读基准测试集，不提交进主分支）。
2. **第 4–7 天：独立编写 `rwx-path` Rust 原型**
   - 新建独立目录（如 `native/rwx-path/` 与 `native/rwx-cabi/`）作为 Cargo `cdylib` 项目，实现基础 A* 与简单流场（`FlowField`），导出上文 `rwx_grid_create` / `rwx_path_solve_batch` C ABI。
   - 使用 `criterion` 在 Rust 端跑通离线基准测试，记录单次寻路与 1,000 单位批量流场的 P50 / P95 / P99 耗时。
3. **第 8–11 天：Java 25 FFM 接入与对比测试**
   - 在桌面端用 `java.lang.foreign` 编写 `RustPathBridge`（与原 `PathSolver` 并行运行或开关切换），在同一组采样请求上对比：
     - 吞吐量与 P99 帧时间；
     - JVM 堆内存分配速率与 GC 暂停次数；
     - 路径代价一致性与不可达边界行为。
4. **第 12–14 天：决策关口（Go / No-Go）**
   - 若 Rust FFM 在千单位压测中带来 **≥3x 加速且 GC 明显下降** → 正式固化路线 A，逐步推进 `rwx-p2p` 与 `rwx-vault`；
   - 若发现瓶颈其实不在寻路，而在 `OrderableUnit` / `CustomUnit` 对象更新与渲染合批，且你愿意投入 1–2 年周期放弃旧版 176 联机兼容 → 再立项独立仓库启动路线 B（`wgpu` + ECS + 定点数）。
