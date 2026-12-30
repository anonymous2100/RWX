@echo off
setlocal EnableExtensions
chcp 65001 >nul
call "%~dp0env.cmd"

set "ANDROID_VARIANT=debug"
if not "%~1"=="" set "ANDROID_VARIANT=%~1"

echo ==================================================
echo  RWX 全平台一键打包 (Windows + Android %ANDROID_VARIANT%)
echo  最终输出目录: %RELEASES_DIR%
echo ==================================================

call "%~dp0build_windows.cmd" --no-pause
if errorlevel 1 (
    echo [错误] Windows 打包失败，已中止全平台打包。
    set "EXIT_CODE=1"
    goto :finish
)

echo.
call "%~dp0build_android.cmd" %ANDROID_VARIANT% --no-pause
if errorlevel 1 (
    echo [错误] Android 打包失败。
    set "EXIT_CODE=1"
    goto :finish
)

echo.
echo ==================================================
echo  全平台打包完成！releases 目录内容如下:
echo ==================================================
if exist "%RELEASES_DIR%\windows" (
    echo [Windows] %RELEASES_DIR%\windows
    dir /B "%RELEASES_DIR%\windows"
)
if exist "%RELEASES_DIR%\android" (
    echo [Android] %RELEASES_DIR%\android
    dir /B "%RELEASES_DIR%\android"
)
set "EXIT_CODE=0"

:finish
pause
exit /b %EXIT_CODE%
