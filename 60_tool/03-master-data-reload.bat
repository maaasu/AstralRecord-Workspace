@echo off
setlocal

rem Compatibility shortcut: Dev master data only, then reload/startup and migration.
call "%~dp0paper-deploy-debug.bat" -MasterDataOnly %*
exit /b %ERRORLEVEL%
