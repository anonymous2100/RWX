@echo off
setlocal EnableExtensions
chcp 65001 >nul
call "%~dp0env.cmd"

set "NO_PAUSE=0"
if /I "%~1"=="--no-pause" set "NO_PAUSE=1"

echo ==================================================
echo  RWX Windows 一键打包 (AppImage + UberJar)
echo  项目目录: %RWX_DIR%
echo  输出目录: %RELEASES_DIR%\windows
echo ==================================================

if not exist "%RWX_DIR%\settings.gradle.kts" (
    echo [错误] 未找到 RWX 项目目录: %RWX_DIR%
    set "EXIT_CODE=1"
    goto :finish
)

pushd "%RWX_DIR%"
call "%GRADLE_BIN%" :desktop:packageAppImage :desktop:packageUberJarForCurrentOS --console=plain
set "EXIT_CODE=%ERRORLEVEL%"
popd

if not "%EXIT_CODE%"=="0" (
    echo [错误] Windows 打包失败，退出码: %EXIT_CODE%
    goto :finish
)

set "WIN_OUT=%RELEASES_DIR%\windows"
if not exist "%WIN_OUT%" mkdir "%WIN_OUT%"

set "APP_SRC=%RWX_DIR%\desktop\build\compose\binaries\main\app\RWX"
set "APP_DST=%WIN_OUT%\RWX"
if exist "%APP_SRC%\RWX.exe" (
    if exist "%APP_DST%" rmdir /S /Q "%APP_DST%"
    robocopy "%APP_SRC%" "%APP_DST%" /E /MOVE /NFL /NDL /NJH /NJS /NP >nul
    if errorlevel 8 (
        echo [错误] 移动 Windows AppImage 失败！
        set "EXIT_CODE=1"
        goto :finish
    )
    echo [完成] 已移动到: %APP_DST%\RWX.exe
) else (
    echo [警告] 未找到 %APP_SRC%\RWX.exe
)

set "JAR_SRC=%RWX_DIR%\desktop\build\compose\jars"
if exist "%JAR_SRC%\*.jar" (
    move /Y "%JAR_SRC%\*.jar" "%WIN_OUT%\" >nul
    if errorlevel 1 (
        echo [错误] 移动 UberJar 失败！
        set "EXIT_CODE=1"
        goto :finish
    )
    echo [完成] 已移动 UberJar 到: %WIN_OUT%\
)

echo.
echo [成功] Windows 打包与归档完成！
set "EXIT_CODE=0"

:finish
if "%NO_PAUSE%"=="0" pause
exit /b %EXIT_CODE%
