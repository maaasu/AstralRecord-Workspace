@echo off
setlocal EnableExtensions DisableDelayedExpansion
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0invoke-powershell7.ps1" "%~dp002-deploy-debug-plugin-only\HotSwap-MinestomDev2.ps1" %*
exit /b %ERRORLEVEL%
