@echo off
setlocal
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0..\..\invoke-powershell7.ps1" -ScriptPath "%~dp0build-network-plugins.ps1" %*
set "EXIT_CODE=%ERRORLEVEL%"
echo.
if "%EXIT_CODE%"=="0" (
    echo ========================================
    echo Network plugin build succeeded.
    echo ========================================
) else (
    echo ========================================
    echo Network plugin build failed.
    echo Exit code: %EXIT_CODE%
    echo ========================================
)
exit /b %EXIT_CODE%