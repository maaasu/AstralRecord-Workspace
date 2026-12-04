@echo off
setlocal EnableExtensions DisableDelayedExpansion
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0invoke-powershell7.ps1" "%~dp001-deploy-debug\Update-MinestomDev2.ps1" %*
exit /b %ERRORLEVEL%
