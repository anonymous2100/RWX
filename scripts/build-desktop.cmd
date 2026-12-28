@echo off
setlocal
rem Usage: scripts\build-desktop.cmd [dist^|jar^|compile^|test^|run] [-Clean] [-Version X] [-NoDaemon]
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0build-desktop.ps1" %*
exit /b %ERRORLEVEL%
