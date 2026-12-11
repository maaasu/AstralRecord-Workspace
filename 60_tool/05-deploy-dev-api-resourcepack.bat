@echo off
setlocal EnableExtensions DisableDelayedExpansion
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0invoke-powershell7.ps1" "%~dp005-deploy-api-resourcepack\Deploy-ApiResourcePack.ps1" -Environment dev %*
set "DEPLOY_EXIT_CODE=%ERRORLEVEL%"
set "SHELL_LAUNCH=%COMSPEC% /c ""%~f0" ""
setlocal EnableDelayedExpansion
if /i not "!CMDCMDLINE!"=="!SHELL_LAUNCH!" exit /b %DEPLOY_EXIT_CODE%
pause
exit /b %DEPLOY_EXIT_CODE%
