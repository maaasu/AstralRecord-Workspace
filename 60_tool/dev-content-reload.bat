@echo off
setlocal EnableExtensions DisableDelayedExpansion
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0invoke-powershell7.ps1" "%~dp0dev-content-reload\Invoke-DevContentReload.ps1" %*
set "RELOAD_EXIT_CODE=%ERRORLEVEL%"
set "SHELL_LAUNCH=%COMSPEC% /c ""%~f0" ""
setlocal EnableDelayedExpansion
if /i not "!CMDCMDLINE!"=="!SHELL_LAUNCH!" exit /b %RELOAD_EXIT_CODE%
pause
exit /b %RELOAD_EXIT_CODE%
