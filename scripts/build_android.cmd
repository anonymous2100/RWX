@echo off
setlocal EnableExtensions
chcp 65001 >nul
call "%~dp0env.cmd"

set "VARIANT=debug"
set "NO_PAUSE=0"

:parse_args
if "%~1"=="" goto :args_done
if /I "%~1"=="--no-pause" (
    set "NO_PAUSE=1"
) else if /I "%~1"=="debug" (
    set "VARIANT=debug"
) else if /I "%~1"=="release" (
    set "VARIANT=release"
) else if /I "%~1"=="both" (
    set "VARIANT=both"
)
shift
goto :parse_args
:args_done

echo ==================================================
echo  RWX Android 一键打包 (变体: %VARIANT%)
echo  项目目录: %RWX_DIR%
echo  Android SDK: %ANDROID_HOME%
echo  输出目录: %RELEASES_DIR%\android
echo ==================================================

if not defined ANDROID_HOME (
    echo [错误] 未检测到 ANDROID_HOME，请在 scripts\env.cmd 中指定 Android SDK 路径。
    set "EXIT_CODE=1"
    goto :finish
)
if not exist "%ANDROID_HOME%" (
    echo [错误] Android SDK 目录不存在: %ANDROID_HOME%
    set "EXIT_CODE=1"
    goto :finish
)

set "TASKS="
if /I "%VARIANT%"=="debug" set "TASKS=:android:assembleDebug"
if /I "%VARIANT%"=="release" set "TASKS=:android:assembleRelease"
if /I "%VARIANT%"=="both" set "TASKS=:android:assembleDebug :android:assembleRelease"

pushd "%RWX_DIR%"
call "%GRADLE_BIN%" %TASKS% --console=plain
set "EXIT_CODE=%ERRORLEVEL%"
popd

if not "%EXIT_CODE%"=="0" (
    echo [错误] Android 打包失败，退出码: %EXIT_CODE%
    goto :finish
)

set "APK_OUT=%RELEASES_DIR%\android"
if not exist "%APK_OUT%" mkdir "%APK_OUT%"

set "MOVED_ANY=0"
if /I "%VARIANT%"=="debug" call :move_dir "%RWX_DIR%\android\build\outputs\apk\debug"
if /I "%VARIANT%"=="release" call :move_dir "%RWX_DIR%\android\build\outputs\apk\release"
if /I "%VARIANT%"=="both" (
    call :move_dir "%RWX_DIR%\android\build\outputs\apk\debug"
    call :move_dir "%RWX_DIR%\android\build\outputs\apk\release"
)

if "%MOVED_ANY%"=="0" (
    echo [警告] 未在输出目录中找到 APK 文件。
) else (
    echo.
    echo [成功] Android 打包与归档完成！
)
set "EXIT_CODE=0"
goto :finish

:move_dir
if exist "%~1\*.apk" (
    move /Y "%~1\*.apk" "%APK_OUT%\" >nul
    if not errorlevel 1 (
        echo [完成] 已移动 %~1\*.apk 到: %APK_OUT%\
        set "MOVED_ANY=1"
    )
)
exit /b 0

:finish
if "%NO_PAUSE%"=="0" pause
exit /b %EXIT_CODE%
