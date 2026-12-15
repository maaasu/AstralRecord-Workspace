@echo off
setlocal EnableExtensions DisableDelayedExpansion
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0..\..\invoke-powershell7.ps1" "%~dp0Invoke-DevContentReload.ps1" %*
exit /b %ERRORLEVEL%