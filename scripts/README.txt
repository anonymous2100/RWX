RWX 一键打包脚本说明（D:\3_StudyFiles\RustWarface\RWX\scripts\）
============================================================

1. build_windows.cmd
   - 仅打包 Windows 桌面端（便携版 AppImage + UberJar）。
   - 构建完成后自动将可执行文件移动到：
       releases\windows\RWX\RWX.exe
       releases\windows\RWX-*.jar

2. build_android.cmd [debug|release|both]
   - 仅打包 Android APK（默认 debug）。
   - 构建完成后自动将 APK 移动到：
       releases\android\*.apk
   - 注：打包 release 签名版时请预先配置 androidKeystoreFile/Password 等环境变量或 Gradle 属性；未配置时会生成未签名 APK。

3. build_all.cmd [debug|release|both]
   - 一键顺序打包 Windows 与 Android（Android 默认 debug），并全部移动到 releases\ 下。

4. run_tests.cmd
   - 仅执行编译与 :rw3d:test 单元测试，不进行打包。

5. env.cmd
   - 公共环境配置脚本：
       JAVA_HOME    优先 D:\Java\jdk-25.0.5.1（可通过 RWX_JAVA_HOME 覆盖）
       GRADLE_HOME  优先 D:\gradle-9.9.4（可通过 RWX_GRADLE_HOME 覆盖）
       ANDROID_HOME 自动检测 D:\Android\Sdk 或 %LOCALAPPDATA%\Android\Sdk
   - 若本机工具链路径变更，只需修改 scripts\env.cmd（或预先设置 RWX_JAVA_HOME / RWX_GRADLE_HOME / ANDROID_HOME）。

提示：
- 所有 .cmd 脚本支持直接双击运行；也可在命令行传入 --no-pause 跳过末尾按键等待。
- 3D 渲染默认保持 100% 无损原版 LOD2 精度；如想手动尝试远景低模，可在启动 JVM 参数中加入 -Drw3d.lod3=true。
