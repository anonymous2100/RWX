@echo off
chcp 65001 >nul

for %%I in ("%~dp0..") do set "RWX_DIR=%%~fI"
set "RELEASES_DIR=%RWX_DIR%\releases"

if defined RWX_JAVA_HOME (
    set "JAVA_HOME=%RWX_JAVA_HOME%"
) else if exist "D:\Java\jdk-25.0.5.1\bin\java.exe" (
    set "JAVA_HOME=D:\Java\jdk-25.0.5.1"
)
if defined RWX_GRADLE_HOME (
    set "GRADLE_HOME=%RWX_GRADLE_HOME%"
) else if exist "D:\gradle-9.9.4\bin\gradle.bat" (
    set "GRADLE_HOME=D:\gradle-9.9.4"
)

if defined JAVA_HOME set "PATH=%JAVA_HOME%\bin;%PATH%"
if defined GRADLE_HOME set "PATH=%GRADLE_HOME%\bin;%PATH%"

if not defined ANDROID_HOME (
    if defined ANDROID_SDK_ROOT (
        set "ANDROID_HOME=%ANDROID_SDK_ROOT%"
    ) else if exist "D:\Android\Sdk" (
        set "ANDROID_HOME=D:\Android\Sdk"
    ) else if exist "%LOCALAPPDATA%\Android\Sdk" (
        set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
    )
)
if defined ANDROID_HOME set "ANDROID_SDK_ROOT=%ANDROID_HOME%"

if exist "%GRADLE_HOME%\bin\gradle.bat" (
    set "GRADLE_BIN=%GRADLE_HOME%\bin\gradle.bat"
) else (
    set "GRADLE_BIN=gradle"
)

if not exist "%JAVA_HOME%\bin\java.exe" (
    echo [警告] 未找到 JAVA_HOME: %JAVA_HOME% ，请修改 scripts\env.cmd 或设置环境变量 JAVA_HOME。
)
exit /b 0
