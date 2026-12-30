@echo off
setlocal EnableExtensions
chcp 65001 >nul
call "%~dp0env.cmd"

echo ==================================================
echo  RWX 编译与单元测试 (不打包)
echo ==================================================

pushd "%RWX_DIR%"
call "%GRADLE_BIN%" :rw3d:test :core:compileJava :core:compileKotlin :ui:compileKotlinJvm :desktop:compileKotlin --console=plain
set "EXIT_CODE=%ERRORLEVEL%"
popd

if "%EXIT_CODE%"=="0" (
    echo.
    echo [成功] 编译与单元测试全部通过！
) else (
    echo.
    echo [错误] 编译或测试失败，退出码: %EXIT_CODE%
)
pause
exit /b %EXIT_CODE%
