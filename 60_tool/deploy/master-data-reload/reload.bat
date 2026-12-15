@echo off
setlocal EnableExtensions DisableDelayedExpansion
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0..\..\invoke-powershell7.ps1" "%~dp0..\_shared\dev-update.ps1" -MasterDataOnly %*
exit /b %ERRORLEVEL%