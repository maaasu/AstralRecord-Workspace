@echo off
setlocal EnableExtensions DisableDelayedExpansion
chcp 65001 >nul
set "PYTHONIOENCODING=utf-8"
set "ERRORLEVEL="

for %%I in ("%~dp0..\..\..") do set "ASTRAL_CLEANUP_REPO=%%~fI"
set "ASTRAL_CLEANUP_MAIN_REPO="
for /f "tokens=1,*" %%A in ('git -C "%ASTRAL_CLEANUP_REPO%" -c "core.quotePath=false" worktree list --porcelain') do (
    if not defined ASTRAL_CLEANUP_MAIN_REPO if "%%A"=="worktree" set "ASTRAL_CLEANUP_MAIN_REPO=%%B"
)
if not defined ASTRAL_CLEANUP_MAIN_REPO set "ASTRAL_CLEANUP_MAIN_REPO=%ASTRAL_CLEANUP_REPO%"

for %%I in ("%ASTRAL_CLEANUP_MAIN_REPO%\..\AstralRecord-Worktrees\_logs") do set "ASTRAL_CLEANUP_LOG_DIR=%%~fI"
if not exist "%ASTRAL_CLEANUP_LOG_DIR%\." mkdir "%ASTRAL_CLEANUP_LOG_DIR%"
if not exist "%ASTRAL_CLEANUP_LOG_DIR%\." (
    echo ログ用ディレクトリを作成できませんでした。 1>&2
    exit /b 1
)

rem 呼び出し元の作業ツリーを保護できるようにカレントディレクトリを維持する。
python "%ASTRAL_CLEANUP_REPO%\.codex\skills\astralrecord-prune-codex-worktrees\scripts\prune_codex_worktrees.py" --execute --write-management %* >"%ASTRAL_CLEANUP_LOG_DIR%\worktree-cleanup-latest.log" 2>&1
set "ASTRAL_CLEANUP_EXIT=%ERRORLEVEL%"

rem 警告または失敗がある場合のみ非ブロッキング通知を出す。
set "ASTRAL_CLEANUP_LOG=%ASTRAL_CLEANUP_LOG_DIR%\worktree-cleanup-latest.log"
powershell.exe -NoProfile -NonInteractive -WindowStyle Hidden -Command "try { $log = $env:ASTRAL_CLEANUP_LOG; $code = [int]$env:ASTRAL_CLEANUP_EXIT; $warns = @(Select-String -LiteralPath $log -Pattern '^(警告:|エラー:)' -Encoding UTF8 -ErrorAction SilentlyContinue); if ($code -ne 0 -or $warns.Count -gt 0) { Add-Type -AssemblyName System.Windows.Forms,System.Drawing | Out-Null; $n = New-Object System.Windows.Forms.NotifyIcon; $n.Icon = [System.Drawing.SystemIcons]::Warning; $n.BalloonTipTitle = 'AstralRecord Worktree Cleanup'; $msg = if ($code -ne 0) { '削除失敗またはエラーが発生しました。' } else { ($warns[0].Line -replace '^警告:\s*','') }; $n.BalloonTipText = $msg.Substring(0, [Math]::Min(180, $msg.Length)); $n.Visible = $true; $n.ShowBalloonTip(6000); Start-Sleep -Milliseconds 6500; $n.Dispose() } } catch {}"
exit /b %ASTRAL_CLEANUP_EXIT%