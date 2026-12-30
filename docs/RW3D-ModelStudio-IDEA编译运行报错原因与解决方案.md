# RW3D-ModelStudio 在 IntelliJ IDEA 编译与运行报错原因及解决方案

> 整理日期：2026-12-30  
> 适用项目：[RW3D-ModelStudio](../RW3D-ModelStudio/README.md)（Apache Maven + Java Swing + FlatLaf 3.5.4 + LWJGL 2）  
> 目标引擎：`RW3D-1.4.11`（嵌入式 Java 13，ClassFile major 57）  
> 配套 HTML 离线版：[RW3D-ModelStudio-IDEA编译运行报错原因与解决方案.html](./RW3D-ModelStudio-IDEA编译运行报错原因与解决方案.html)

---

## 一、问题现象

将 `RW3D-ModelStudio` 迁移为 Maven 项目并在 **IntelliJ IDEA** 中打开、编译与运行时，依次遇到以下报错：

### 1.1 编译报错：找不到 RW3D 核心类

```text
java: 程序包Models不存在
java: 找不到符号
  符号:   类 Models
  位置: 类 CustomModelRuntime
java: 找不到符号
  符号:   变量 MotorPool / CompositeMesh / Chassis
  位置: 类 CustomModelRuntime
java: 找不到符号
  符号:   变量 Models
  位置: 类 ModelStudioApp
java: 找不到符号
  符号:   变量 Lighting / CompositeMesh / Mechanics / Outpost / Models
  位置: 类 StudioViewport
```

### 1.2 编译通过后的运行期隐患

1. **缺失 `lwjgl_util.jar` / `slick.jar`**：仅配置 `game-lib.jar` 与 `lwjgl.jar` 时，IDEA 运行期可能因缺失工具库触发类加载异常。
2. **工作目录与原生库缺失**：若直接点击 `ModelStudioApp.main()` 旁的绿色运行按钮，IDEA 默认工作目录为 `RW3D-ModelStudio/` 且未设置 `-Djava.library.path`，会导致找不到 `models.txt`、`../materials/hull.frag` 与 `lwjgl64.dll`。
3. **相对类路径导致子进程找不到主类**：自动切换工作目录拉起子进程时，若直接透传相对 `-cp`（如 `target\classes;lib\*`），子进程工作目录切换到 `RW3D-1.4.11\runtime` 后会抛出：
   ```text
   错误: 找不到或无法加载主类 ModelStudioApp
   原因: java.lang.ClassNotFoundException: ModelStudioApp
   ```

---

## 二、根因剖析

### 2.1 Maven `maven-antrun-plugin` 与 IDEA JPS 编译器机制差异

| 阶段 | 此前做法 | 问题本质 |
| --- | --- | --- |
| 初次迁移 Maven | `<systemPath>${rw3d.dir}/runtime/classes</systemPath>` | **Maven 3.9 不支持将未打包的目录作为 `<systemPath>`**，直接报错 `Could not find artifact rw3d:runtime-classes:jar:1.4.11`。 |
| 临时绕过方案 | 移除 `rw3d:runtime-classes` 依赖，在 `compile` 阶段用 `maven-antrun-plugin` 调用 `<javac>` 挂载 `runtime/classes` | 命令行 `mvn clean package` 虽能通过，但 **IntelliJ IDEA 的 JPS 编译器只读取 `pom.xml` 的 `<dependencies>`**，完全忽略 `maven-antrun-plugin` 中的 `<classpath>`，导致所有引用 `Models` / `MotorPool` / `CompositeMesh` / `Chassis` / `Lighting` / `Mechanics` / `Outpost` 的源码全部报错。 |

### 2.2 RW3D 运行时路径与原生库强依赖

通过 `javap -c -p` 反编译 `RW3D-1.4.11\runtime\classes\Lighting.class` 可见：

```java
// Lighting.load(String name) 关键字节码语义
Path.of("..", "materials", name)
```

这说明：
- **工作目录必须为 `RW3D-1.4.11\runtime`**，否则 `models.txt` 与 `../materials/hull.frag` 等着色器资源均无法解析。
- **JVM 参数必须包含 `-Djava.library.path=..\engine`**（或绝对路径 `RW3D-1.4.11\engine`），用于加载 `lwjgl64.dll` 等原生动态库。
- 若使用 `ProcessBuilder` 在子进程中切换工作目录至 `runtime`，**必须先把 `java.class.path` 中的每一项转换为绝对路径**，否则相对路径 `target\classes` 与 `lib\*` 会失效。

### 2.3 `jdeps` 依赖分析与本地 JAR 选型（为何排除 `android.jar`）

使用 JDK 21 的 `jdeps` 对 `rw3d-runtime-classes-1.4.11.jar` 与 `target\classes` 进行静态依赖扫描后得到：

- **需要本地化的非 Maven JAR**：
  - `game-lib.jar`（RW3D 引擎核心类）
  - `lwjgl.jar`（LWJGL 2 OpenGL 绑定）
  - `lwjgl_util.jar`（LWJGL 2 辅助工具库）
  - `slick.jar`（RW3D 运行时模型类引用的图形工具库）
  - `rw3d-runtime-classes-1.4.11.jar`（由 `RW3D-1.4.11\runtime\classes` 打包生成）
- **由 Maven 中央/阿里云仓库管理的依赖**：
  - `com.formdev:flatlaf:3.5.4`（自动复制到 `target\libs\`）
- **刻意排除 `android.jar` 的原因**：
  `jdeps` 明确报告 `android.jar` 与 JDK 自带模块（`java.base`、`java.desktop`、`java.xml`、`java.sql` 等）存在 **44 组重名包冲突（split-package）**，包括 `java.lang`、`java.io`、`java.nio`、`java.util`、`javax.xml.*`、`org.w3c.dom` 等。将其加入类路径会破坏 JDK 13/21 编译与运行环境，因此绝不应复制到 `lib/`。

### 2.4 关于 Maven `systemPath` 警告的说明

将 JAR 放在项目目录内并通过 `<scope>system</scope>` 引用时，Maven 3.9 会打印类似警告：

```text
[WARNING] 'dependencies.dependency.systemPath' for rw3d:game-lib:jar should not point at files within the project directory, ${project.basedir}/game-lib.jar will be unresolvable by dependent projects
```

- **影响评估**：**无害提示，不影响 `mvn clean package` 与 IntelliJ IDEA 编译/运行**。仅在“其他 Maven 项目把本项目当作传递依赖引用”时才无法解析；而 `RW3D-ModelStudio` 是独立桌面工具，不存在被其他模块传递依赖的场景。
- **可选彻底消警方案**：若日后希望零警告，可执行 `mvn install:install-file` 将这 5 个本地 JAR 安装到本地 Maven 仓库（`D:\6_MavenRepository`）或项目内 `<repositories>` 文件仓库，并将 `<scope>system</scope>` 改为默认 `compile`。

---

## 三、完整解决方案

### 3.1 本地化后的 JAR 依赖布局

| 文件路径 | 大小 | 来源 | 作用域 / 管理方式 |
| --- | ---: | --- | --- |
| [game-lib.jar](../RW3D-ModelStudio/game-lib.jar) | `2,639,503 B` | `RW3D-1.4.11\engine\game-lib.jar` | `system`（`${project.basedir}/game-lib.jar`） |
| [lib/lwjgl.jar](../RW3D-ModelStudio/lib/lwjgl.jar) | `1,053,471 B` | `RW3D-1.4.11\engine\libs\lwjgl.jar` | `system`（`${project.basedir}/lib/lwjgl.jar`） |
| [lib/lwjgl_util.jar](../RW3D-ModelStudio/lib/lwjgl_util.jar) | `173,911 B` | `RW3D-1.4.11\engine\libs\lwjgl_util.jar` | `system`（`${project.basedir}/lib/lwjgl_util.jar`） |
| [lib/slick.jar](../RW3D-ModelStudio/lib/slick.jar) | `676,834 B` | `RW3D-1.4.11\engine\libs\slick.jar` | `system`（`${project.basedir}/lib/slick.jar`） |
| [lib/rw3d-runtime-classes-1.4.11.jar](../RW3D-ModelStudio/lib/rw3d-runtime-classes-1.4.11.jar) | `1,710,504 B` | `RW3D-1.4.11\runtime\classes` 打包生成 | `system`（`${project.basedir}/lib/rw3d-runtime-classes-1.4.11.jar`，已在 `.gitignore` 忽略） |
| `target/libs/flatlaf-3.5.4.jar` | `907,663 B` | Maven 仓库（`com.formdev:flatlaf:3.5.4`） | `compile/runtime`（自动复制） |

### 3.2 `pom.xml` 回归纯标准 Maven

修改 [pom.xml](../RW3D-ModelStudio/pom.xml)：
1. 在 `<dependencies>` 中正式声明全部 6 个依赖（`flatlaf`、`game-lib`、`lwjgl`、`lwjgl-util`、`slick`、`rw3d-runtime-classes`），不再引用任何项目目录外的外部 JAR。
2. **彻底移除 `maven-antrun-plugin`**。
3. 恢复标准 `maven-compiler-plugin:3.13.0` 直接编译全部 6 个 Java 源文件，保留 `<release>13</release>` 与 `<encoding>UTF-8</encoding>`，确保 IDEA 与 CLI 行为完全一致。

```xml
<dependency>
    <groupId>rw3d</groupId>
    <artifactId>game-lib</artifactId>
    <version>1.4.11</version>
    <scope>system</scope>
    <systemPath>${project.basedir}/game-lib.jar</systemPath>
</dependency>
<dependency>
    <groupId>rw3d</groupId>
    <artifactId>runtime-classes</artifactId>
    <version>1.4.11</version>
    <scope>system</scope>
    <systemPath>${project.basedir}/lib/rw3d-runtime-classes-1.4.11.jar</systemPath>
</dependency>
```

### 3.3 `build.bat` 自动打包与 `.gitignore`

- 更新 [build.bat](../RW3D-ModelStudio/build.bat)：在执行 `mvn clean package` 前检查 `lib\rw3d-runtime-classes-1.4.11.jar` 是否存在，若缺失则自动用 JDK `jar cf` 从 `RW3D-1.4.11\runtime\classes` 打包生成。
- 更新 [.gitignore](../RW3D-ModelStudio/.gitignore)：忽略自动生成的 `lib/rw3d-runtime-classes-*.jar`。
- 更新 [启动模型预览编辑器.bat](../RW3D-ModelStudio/启动模型预览编辑器.bat)：`-cp` 改为加载项目本地 `game-lib.jar` 与 `lib\*`，同时保留 `classes` 在前以优先加载 `RW3D-1.4.11\runtime\classes`。

### 3.4 IDEA 共享运行配置与 `main()` 自动切换工作目录

1. **共享运行配置** — [.run/ModelStudioApp.run.xml](../RW3D-ModelStudio/.run/ModelStudioApp.run.xml)：
   ```xml
   <option name="MAIN_CLASS_NAME" value="ModelStudioApp" />
   <module name="rw3d-model-studio" />
   <option name="VM_PARAMETERS" value="-Dreview.batch=true -Dsun.java2d.uiScale=1.0 -Xmx1024M -Dfile.encoding=UTF-8 -Djava.library.path=..\engine" />
   <option name="WORKING_DIRECTORY" value="$PROJECT_DIR$/../../RW3D-1.4.11/runtime" />
   ```
   使用该配置可直接支持 **IDEA 断点调试**（同一 JVM 进程内运行，不触发重启）。
2. **零配置兜底** — [ModelStudioApp.java](../RW3D-ModelStudio/src/main/java/ModelStudioApp.java)：
   新增 `maybeRelaunchInRw3dRuntime(String[] args)`：当检测到当前工作目录没有 `models.txt` 且尚未重启时，自动定位 `RW3D-1.4.11\runtime`，**将 `java.class.path` 的所有相对条目转为绝对路径**，补齐 `-Dreview.batch=true`、`-Dsun.java2d.uiScale=1.0`、`-Dfile.encoding=UTF-8`、`-Djava.library.path=<RW3D>\engine` 后重新拉起子进程并透传退出码。

### 3.5 相关改动文件清单

| 文件 | 变更说明 |
| --- | --- |
| [pom.xml](../RW3D-ModelStudio/pom.xml) | 新增 `lwjgl-util` / `slick` / `runtime-classes` 依赖，所有非 Maven JAR 均指向 `${project.basedir}`；移除 `maven-antrun-plugin`，恢复标准 `maven-compiler-plugin` |
| [build.bat](../RW3D-ModelStudio/build.bat) | 新增自动检查/打包 `lib\rw3d-runtime-classes-1.4.11.jar` 步骤 |
| [启动模型预览编辑器.bat](../RW3D-ModelStudio/启动模型预览编辑器.bat) | 类路径切换为本地 `game-lib.jar` 与 `lib\*` |
| [ModelStudioApp.java](../RW3D-ModelStudio/src/main/java/ModelStudioApp.java) | 新增 `maybeRelaunchInRw3dRuntime(args)` 自动切换工作目录并规范化绝对类路径 |
| [.run/ModelStudioApp.run.xml](../RW3D-ModelStudio/.run/ModelStudioApp.run.xml) | 新增 IDEA 共享运行配置，开箱即用且支持断点调试 |
| [.gitignore](../RW3D-ModelStudio/.gitignore) | 忽略自动生成的 `lib/rw3d-runtime-classes-*.jar` |
| [README.md](../RW3D-ModelStudio/README.md) | 补充“在 IntelliJ IDEA 中打开与运行”章节 |

---

## 四、IntelliJ IDEA 使用与注意事项

1. **刷新依赖**：在 IDEA 右侧 **Maven** 工具窗点击 **Reload All Maven Projects**，让 IDEA 重新解析 `pom.xml` 中的全部本地依赖。
2. **推荐运行/调试方式**：在右上角运行配置下拉框中选择 **`ModelStudioApp`**（读取自 `.run/ModelStudioApp.run.xml`），可直接启动和打断点调试。
3. **直接点绿色 ▶ 运行**：在 `ModelStudioApp.main()` 旁直接点运行也能正常打开窗口（会自动切换工作目录并重启子进程）。注意：若需在重启后的子进程打断点，请改用上面的 `ModelStudioApp` 共享配置。
4. **外部运行资源要求**：虽然编译与运行期 JAR 已全部本地化到 `RW3D-ModelStudio`，但运行时仍需保留同级目录的 `RW3D-1.4.11\engine`（提供原生 `lwjgl64.dll` 等 DLL）和 `RW3D-1.4.11\runtime`（提供 `models.txt` 与 `../materials/hull.frag` 等着色器资源）。

---

## 五、验证结果汇总

| 验证场景 | 执行环境与关键参数 | 结果 | 耗时 / 退出码 |
| --- | --- | --- | --- |
| Maven 构建 | `build.bat --no-pause`（`maven-compiler-plugin:3.13.0`，`release 13`） | `BUILD SUCCESS`，6 个源文件直接编译成功，全部依赖均来自本地与 FlatLaf | `5.371 s` / `0` |
| 模拟 IDEA 默认运行（仅本地 JAR） | JDK 21，cwd=`RW3D-ModelStudio`，无 `-Djava.library.path`，`-cp target\classes;target\libs\*;game-lib.jar;lib\*` | 自动切换工作目录并转绝对类路径成功；`SELF-TEST LAF=FlatLaf Dark`；6 张图渲染正常；`SELF-TEST OK` | 正常完成 / `0` |
| 内置 Java 13 运行（仅本地 JAR） | `RW3D-1.4.11\engine\jvm64\bin\java.exe`，cwd=`RW3D-1.4.11\runtime` | `SELF-TEST LAF=FlatLaf Dark`；6 张图渲染正常（含 `tank_gen.png` 298,323 B）；`SELF-TEST OK` | 正常完成 / `0` |
| 原游戏目录未污染检查 | 检查 `RW3D-1.4.11\runtime\custom_models` 与 `RW3D-1.4.11\custom_classes` | 两者均不存在（`False`） | 通过 |
