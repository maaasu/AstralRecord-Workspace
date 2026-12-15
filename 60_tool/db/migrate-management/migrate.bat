@echo off
setlocal
set "TOOL_DIR=%~dp0"
set "CONFIG_PATH=%TOOL_DIR%management-db-migrate.config.json"
if exist "%TOOL_DIR%management-db-migrate.local.json" set "CONFIG_PATH=%TOOL_DIR%management-db-migrate.local.json"
dotnet run --project "%TOOL_DIR%ManagementDbMigrateTool.csproj" -- --config "%CONFIG_PATH%" %*
set "EXIT_CODE=%ERRORLEVEL%"
echo.
if "%EXIT_CODE%"=="0" (
    echo ========================================
    echo ManagementDB migration completed successfully.
    echo ========================================
) else (
    echo ========================================
    echo ManagementDB migration failed. Exit code: %EXIT_CODE%
    echo ========================================
)
pause
exit /b %EXIT_CODE%