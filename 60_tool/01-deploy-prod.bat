@echo off
setlocal EnableExtensions DisableDelayedExpansion
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0invoke-powershell7.ps1" "%~dp019-minestom-dev2-deploy\Deploy-MinestomProd.ps1" %*
set "DEPLOY_EXIT_CODE=%ERRORLEVEL%"
set "SHELL_LAUNCH=%COMSPEC% /c ""%~f0" ""
setlocal EnableDelayedExpansion
if /i not "!CMDCMDLINE!"=="!SHELL_LAUNCH!" exit /b %DEPLOY_EXIT_CODE%
chcp 65001 >nul
echo.
if "%DEPLOY_EXIT_CODE%"=="0" (
    echo Prod の配布処理が正常に完了しました。
) else (
    echo Prod の配布処理に失敗しました。終了コード %DEPLOY_EXIT_CODE%。直前のエラーを確認してください。
)
echo キーを押すと閉じます。
pause >nul
exit /b %DEPLOY_EXIT_CODE%
