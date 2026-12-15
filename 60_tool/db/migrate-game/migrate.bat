@echo off
setlocal
set "TOOL_DIR=%~dp0"
set "CONFIG_PATH=%TOOL_DIR%db-migrate.config.json"
if exist "%TOOL_DIR%db-migrate.local.json" set "CONFIG_PATH=%TOOL_DIR%db-migrate.local.json"
dotnet run --project "%TOOL_DIR%DbMigrateTool.csproj" -- --config "%CONFIG_PATH%" %*
set "EXIT_CODE=%ERRORLEVEL%"
echo.
if "%EXIT_CODE%"=="0" (
    echo ========================================
    echo Database migration completed successfully.
    echo ========================================
) else (
    echo ========================================
    echo Database migration failed. Exit code: %EXIT_CODE%
    echo ========================================
)
pause
exit /b %EXIT_CODE%