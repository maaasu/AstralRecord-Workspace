@echo off
setlocal EnableExtensions DisableDelayedExpansion
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0..\..\invoke-powershell7.ps1" "%~dp0Deploy-ApiResourcePack.ps1" -Environment prod %*
set "DEPLOY_EXIT_CODE=%ERRORLEVEL%"
set "SHELL_LAUNCH=%COMSPEC% /c ""%~f0" ""
setlocal EnableDelayedExpansion
if /i not "!CMDCMDLINE!"=="!SHELL_LAUNCH!" exit /b %DEPLOY_EXIT_CODE%
pause
exit /b %DEPLOY_EXIT_CODE%