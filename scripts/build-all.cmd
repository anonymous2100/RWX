@echo off
setlocal
rem Usage: scripts\build-all.cmd [-Desktop dist^|jar^|compile^|test^|skip] [-Android release^|debug^|skip] [-Clean]
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0build-all.ps1" %*
exit /b %ERRORLEVEL%
