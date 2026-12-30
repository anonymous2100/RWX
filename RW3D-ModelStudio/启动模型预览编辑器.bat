@echo off
chcp 65001 >nul
setlocal EnableExtensions
set "STUDIO=%~dp0"
set "RW3D=%STUDIO%..\..\RW3D-1.4.11"

if not exist "%STUDIO%target\classes\ModelStudioApp.class" (
    call "%STUDIO%build.bat" --no-pause
    if errorlevel 1 exit /b 1
)
if not exist "%STUDIO%target\libs\flatlaf-3.5.4.jar" (
    call "%STUDIO%build.bat" --no-pause
    if errorlevel 1 exit /b 1
)

cd /d "%RW3D%\runtime"
"..\engine\jvm64\bin\java.exe" -Dreview.batch=true -Dsun.java2d.uiScale=1.0 -Xmx1024M -Dfile.encoding=UTF-8 -Djava.library.path=..\engine -cp "%STUDIO%target\classes;%STUDIO%target\libs\*;classes;..\engine\game-lib.jar;..\engine\libs\*" ModelStudioApp
