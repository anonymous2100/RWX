@echo off
chcp 65001 >nul
setlocal EnableExtensions

set "ROOT=%~dp0"
set "RW3D=%ROOT%..\..\RW3D-1.4.11"
set "LIB_DIR=%ROOT%lib"
set "RUNTIME_JAR=%LIB_DIR%\rw3d-runtime-classes-1.4.11.jar"
set "OUT_CLASSES=%ROOT%target\classes"
set "OUT_JAR=%ROOT%target\rw3d-model-studio-1.0.0.jar"
set "OUT_LIBS=%ROOT%target\libs"

set "NO_PAUSE=0"
if /I "%~1"=="--no-pause" set "NO_PAUSE=1"

set "JAR_BIN=C:\Java\jdk-21.0.12.1\bin\jar.exe"
if not exist "%JAR_BIN%" set "JAR_BIN=jar"

set "MVN_CMD="
for /f "delims=" %%I in ('where mvn.cmd 2^>nul') do if not defined MVN_CMD set "MVN_CMD=%%I"
if not defined MVN_CMD if exist "D:\2_Software\apache-maven-3.9.16\bin\mvn.cmd" set "MVN_CMD=D:\2_Software\apache-maven-3.9.16\bin\mvn.cmd"

echo ==================================================
echo  RW3D-ModelStudio Maven 构建脚本
echo  工具目录: %ROOT%
echo  目标引擎: %RW3D%
echo ==================================================

if "%MVN_CMD%"=="" (
    echo [错误] 未找到 Maven（mvn），请检查 PATH 或安装路径。
    set "EXIT_CODE=1"
    goto :finish
)

if not exist "%RW3D%\runtime\classes\Models.class" (
    echo [错误] 未找到 RW3D-1.4.11 核心类: %RW3D%\runtime\classes\Models.class
    set "EXIT_CODE=1"
    goto :finish
)

echo.
echo [1/3] 检查 RW3D 运行时类依赖 JAR...
if not exist "%LIB_DIR%" mkdir "%LIB_DIR%"
if not exist "%RUNTIME_JAR%" (
    echo [信息] 正在将 runtime\classes 打包为 %RUNTIME_JAR% ...
    "%JAR_BIN%" cf "%RUNTIME_JAR%" -C "%RW3D%\runtime\classes" .
    if errorlevel 1 (
        echo [错误] 打包 rw3d-runtime-classes-1.4.11.jar 失败。
        set "EXIT_CODE=1"
        goto :finish
    )
)
echo [完成] 依赖 JAR 已就绪: %RUNTIME_JAR%

echo [2/3] 检测到 Maven: %MVN_CMD%
echo [3/3] 执行 mvn clean package（--release 13, UTF-8）...
echo.
pushd "%ROOT%"
call "%MVN_CMD%" clean package
set "EXIT_CODE=%ERRORLEVEL%"
popd

if not "%EXIT_CODE%"=="0" (
    echo.
    echo [错误] Maven 构建失败（退出码: %EXIT_CODE%），请检查上方日志。
    goto :finish
)

echo.
echo ==================================================
echo  Maven 构建成功！输出产物：
echo    - 编译类目录: %OUT_CLASSES%
echo    - 主程序 JAR: %OUT_JAR%
echo    - 运行时依赖: %OUT_LIBS%\
echo  可双击「启动模型预览编辑器.bat」运行。
echo ==================================================

:finish
if "%NO_PAUSE%"=="0" pause
exit /b %EXIT_CODE%
