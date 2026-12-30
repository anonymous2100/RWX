# RW3D-1.4.11 单位模型预览与修改工具（Model Studio）

这是一个专为 **RW3D-1.4.11** 打造的桌面端 3D 单位模型预览、微调、生成与同步工具，采用 **Apache Maven + Java Swing + FlatLaf 现代主题框架 + LWJGL 2** 构建，并拥有完整的中文代码与 `pom.xml` 注释。它直接复用 RW3D 自带的 **嵌入式 Java 13 + `Models` / `Chassis` / `MotorPool` / `Outpost` / `Lighting` / `materials/hull.frag`** 渲染管线，无需打开游戏即可看到与游戏内一致的 3D 模型、PBR 材质、板缝铆钉、阵营涂装、护盾与残骸效果。

---

## 项目目录结构（标准 Maven 布局）

```text
RW3D-ModelStudio/
├── pom.xml                        # Maven 构建配置（含完整中文注释）
├── .gitignore                     # 忽略 target/ 与 IDE 临时文件
├── build.bat                      # Maven 一键构建脚本（支持 --no-pause）
├── 启动模型预览编辑器.bat          # 一键启动脚本（缺失产物时自动调用构建）
├── README.md
└── src/
    └── main/
        └── java/                  # 6 个默认包 Java 源文件（完整中文注释）
            ├── CustomModelRuntime.java
            ├── ModelsClassPatcher.java
            ├── ModelStudioApp.java
            ├── ModelStudioSpec.java
            ├── ObjMeshLoader.java
            └── StudioViewport.java
```

> 说明：所有 Java 类保留在默认包下，以直接访问 `RW3D-1.4.11\runtime\classes` 中包可见的 `Models`、`Chassis`、`MotorPool`、`Outpost`、`Lighting` 等核心类。

---

## 技术栈与 Maven 依赖

- **构建工具**：**Apache Maven**（`pom.xml`，`io.github.rwx:rw3d-model-studio:1.0.0`）
- **界面框架**：Java Swing + **FlatLaf 3.5.4**（`com.formdev:flatlaf:3.5.4`，由 Maven 自动解析并复制到 `target\libs\`）
  - 内置 4 套主题实时切换：`FlatLaf 深色`、`FlatLaf Darcula`、`FlatLaf Mac 深色`、`FlatLaf 浅色`
- **3D 视口**：LWJGL 2 `AWTGLCanvas` + RW3D-1.4.11 原生 `hull.frag` 着色器（编译期通过 `system` 作用域引用 `..\..\RW3D-1.4.11` 下的引擎 JAR 与 `runtime\classes`）
- **目标版本**：Java 13 字节码（`<maven.compiler.release>13</maven.compiler.release>` + `UTF-8`），运行于 `..\..\RW3D-1.4.11\engine\jvm64`

---

## 快速构建与启动

- **方式一：批处理一键构建**：双击 [build.bat](./build.bat)（命令行可传 `--no-pause` 跳过末尾按键等待），自动定位 `mvn` 并执行 `mvn clean package`。
- **方式二：直接使用 Maven 命令**：
  ```bat
  mvn clean package
  ```
- **构建产物（位于 `target\`）**：
  - `target\classes\`：编译后的全部 `.class` 文件（同步补丁时从此目录拷贝 `CustomModelRuntime*`、`ModelStudioSpec*`、`ObjMeshLoader*`）
  - `target\rw3d-model-studio-1.0.0.jar`：包含 `Main-Class: ModelStudioApp` 的主程序 JAR
  - `target\libs\flatlaf-3.5.4.jar`：由 `maven-dependency-plugin` 自动复制的运行时依赖（排除 `system` 作用域的 RW3D 引擎依赖）
- **一键启动**：双击 [启动模型预览编辑器.bat](./启动模型预览编辑器.bat)（若 `target\classes\ModelStudioApp.class` 或 `target\libs\flatlaf-3.5.4.jar` 不存在，会自动调用 `build.bat --no-pause`）。

### 在 IntelliJ IDEA 中打开与运行
1. 在 IDEA 中打开 `RW3D-ModelStudio/` 目录，若首次打开请先运行一次 [build.bat](./build.bat) 生成 `lib\rw3d-runtime-classes-1.4.11.jar`，然后在 Maven 工具窗点击 **Reload All Maven Projects（刷新 Maven）**。
2. 运行时可直接选择项目内置的 **`ModelStudioApp`** 运行配置（位于 `.run/ModelStudioApp.run.xml`，已预设工作目录 `$PROJECT_DIR$/../../RW3D-1.4.11/runtime` 与 `-Djava.library.path=..\engine`）。
3. 即使直接点击 `ModelStudioApp.main()` 旁的绿色运行按钮，程序也会自动检测并切换至 `RW3D-1.4.11/runtime`、补齐 `java.library.path` 后正常启动。

---

## 主要功能与操作

### 3D 视口与工具栏
- **左键拖拽**：绕单位旋转视角（Yaw / Pitch）
- **右键 / 中键拖拽**：平移画面
- **滚轮**：缩放视角
- **双击视口**：重置当前单位视角
- **顶部工具栏**：8 种阵营色、涂装预设（默认/钢灰/沙漠/冷蓝）、LOD（Full/Medium/Far）、自动旋转、线框、残骸、转台、坐标轴、透视/正交、**导出透明背景 PNG**、**导出 `.obj`**、**FlatLaf 主题实时切换**。

### 左侧单位列表
- 搜索单位 ID（带清除按钮与占位提示）或按分类筛选：`车辆坦克`、`空军`、`海军`、`机甲蜘蛛`、`建筑炮塔`、`虫族`、`UEE建筑`、`已修改`。
- 底部显示原版 2D 预览图。
- **`+ 生成模型`**：选用内置 7 种军工模板（重型主战坦克、双联自行火炮、双足机甲、武装直升机、重型驱逐舰、自动防御炮台、空模板）生成 3D 模型。
- **`导入 .obj`**：导入外部 Wavefront `.obj` 模型替换/叠加到当前单位。

### 右侧三栏实时编辑
1. **基础微调**：修改 `models.txt` 的缩放（`scale`）、帧数、贴图路径与 `turnBody`；或启用 `custom_models` 3D 变换覆盖（叠加/完全替换原版模型、XYZ 缩放/偏移/朝向偏角、实时预览炮塔旋转与能量护盾）。
2. **3D 部件拼装/生成**：增删改查任意 3D 部件（`block`/`plate`/`slab`/`cylinder`/`cone`/`dome`/`beam`/`hatch`/`grille`/`optic`/`headlight`/`aerial`/`chimney`/`caution`/`obj`），支持挂接在机身（`body`）或炮塔（`turret`）、调节颜色/阵营色权重/粗糙度/自发光，所有改动实时刷新 3D 预览。
3. **挂点 (`models.txt`)**：可视化增删编辑 `turret`/`arm`/`leg`/`claw` 挂点偏移、炮塔编号、缩放、贴图与关节坐标，实时重建原版 Rig。

---

## 确认并同步到 RW3D-1.4.11

点击右下角 **「确认并同步到 RW3D-1.4.11」** 并确认后会自动执行：

1. 首次自动备份 `RW3D-1.4.11\runtime\models.txt` → `models.txt.bak`。
2. 写入更新后的 `RW3D-1.4.11\runtime\models.txt`。
3. 写入所有自定义/生成的模型定义到 `RW3D-1.4.11\runtime\custom_models\<单位ID>.json`（并自动拷入引用的 `.obj` 文件）。
4. 使用 `ModelsClassPatcher` 在 **`RW3D-1.4.11\custom_classes\`** 下生成带 Hook 的 `Models.class`（**绝不修改原始 `runtime\classes\Models.class`**）并从 `target\classes\` 拷入 `CustomModelRuntime` 等运行时类。
5. 生成启动脚本 **`RW3D-1.4.11\启动自定义模型版.bat`**。

> **重要提示**：同步后请通过 **`RW3D-1.4.11\启动自定义模型版.bat`** 启动游戏以加载修改（原版 `Start.exe` 内含 SHA-256 校验，若用它启动不会读取 `custom_classes` 且可能恢复 `models.txt`）。
> 若需导出给 `RWX` 重建项目使用，可点击底部 **「导出 .obj 到 RWX」**，直接输出到 `RWX\mods\rw3d_models\<单位ID>.obj`。
