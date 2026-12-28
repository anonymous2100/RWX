@echo off
setlocal
rem Usage: scripts\build-android.cmd [release^|debug] [-Clean] [-Version X] [-NoDaemon] [-AndroidSdk PATH]
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0build-android.ps1" %*
exit /b %ERRORLEVEL%
