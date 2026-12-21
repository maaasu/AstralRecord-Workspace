#requires -Version 7.2
# SQL 接続、リセットのエントリーポイント、アプリの停止処理はいずれも実行しない。
param([string]$Schema = (Join-Path $PSScriptRoot '../../../00_docs/40_Database設計書/table-definitions/AstralRecord/init.sql'))
$ErrorActionPreference = 'Stop'
$reset = Join-Path $PSScriptRoot '../reset-keep-notes'
$assembly = [Reflection.Assembly]::LoadFrom((Join-Path $reset 'bin/Debug/net10.0/DbResetExceptReleaseNotesTool.dll'))
$guard = $assembly.GetType('OperationsReset', $true)
function Assert-ResetBlocked([scriptblock]$Action) {
    try { & $Action } catch {
        if ($_.Exception.GetBaseException() -is [InvalidOperationException]) { return }
        throw
    }
    throw '拒否すべき操作が許可されました。'
}
$schemaText = [IO.File]::ReadAllText($Schema)
$release = [IO.File]::ReadAllText((Join-Path $reset 'LegacyRelease.sql'))
$method = $guard.GetMethod('GameSchema')
$normal = $method.Invoke($null,@($schemaText,$null))
$old = $method.Invoke($null,@($schemaText,$release))
if ($normal -notmatch 'CREATE VIEW dbo.network_vip' -or $normal -notmatch 'CREATE TABLE dbo.defense_channel' -or
    $normal -match 'CREATE TABLE \[dbo\]\.\[release_note\]' -or $old -match 'CREATE VIEW dbo.network_vip|CREATE TABLE dbo.defense_channel' -or
    $old -notmatch 'CREATE TABLE \[dbo\]\.\[release_note\]' -or $old -notmatch 'CREATE TABLE \[dbo\]\.\[release_notification_outbox\]') {
    throw '通常初期化または統合前復旧の SQL が不正です。'
}
Assert-ResetBlocked { $method.Invoke($null,@($old,$null)) }
Assert-ResetBlocked { $method.Invoke($null,@($schemaText,'')) }
$validate = $guard.GetMethod('ValidateMigration', [Reflection.BindingFlags]'NonPublic, Static')
$validate.Invoke($null,@($true,$true,$false,$false))
$validate.Invoke($null,@($false,$false,$true,$true))
Assert-ResetBlocked { $validate.Invoke($null,@($false,$false,$false,$false)) }
Assert-ResetBlocked { $validate.Invoke($null,@($true,$false,$false,$false)) }
Assert-ResetBlocked { $validate.Invoke($null,@($true,$true,$true,$false)) }
Assert-ResetBlocked { $validate.Invoke($null,@($true,$true,$true,$true)) }
$benefits = $guard.GetMethod('CheckBenefits', [Reflection.BindingFlags]'NonPublic, Static')
$benefits.Invoke($null,@($false,$false))
Assert-ResetBlocked { $benefits.Invoke($null,@($true,$false)) }
$benefits.Invoke($null,@($true,$true))
$markers = $assembly.GetType('MaintenanceFiles', $true)
$id = 'a' * 32
$content = $markers.GetMethod('CreateContent').Invoke($null,@($id))
$check = $markers.GetMethod('ShouldCreate')
if (!$check.Invoke($null,@($false,$content,$null)) -or $check.Invoke($null,@($true,$content,$content))) {
    throw '停止マーカーの新規作成と引継ぎの判定が不正です。'
}
Assert-ResetBlocked { $check.Invoke($null,@($true,$content,$null)) }
Assert-ResetBlocked { $check.Invoke($null,@($true,$content,$content.Replace($id,('b'*32)))) }
Assert-ResetBlocked { $check.Invoke($null,@($false,$content,$content)) }
$nameCheck = $markers.GetMethod('ValidateBackupName')
$prefix = 'AstralRecord_ReleaseNotesBackup_'
$nameCheck.Invoke($null,@($prefix,($prefix+'20261221203000_'+$id)))
Assert-ResetBlocked { $nameCheck.Invoke($null,@($prefix,($prefix+'20260230203000_'+$id))) }
Assert-ResetBlocked { $nameCheck.Invoke($null,@($prefix,($prefix+'other_'+$id))) }

$fixture = [IO.Directory]::CreateTempSubdirectory('reset-marker-')
$files = [string[]]@((Join-Path $fixture.FullName 'api.htm'),(Join-Path $fixture.FullName 'web.htm'))
try {
    foreach ($file in $files) { [IO.File]::WriteAllText($file,$content) }
    $finish = $markers.GetMethod('FinishAsync')
    $null = $finish.Invoke($null,@($files,$content,$true,[Threading.CancellationToken]::None)).GetAwaiter().GetResult()
    foreach ($file in $files) { if ([IO.File]::ReadAllText($file) -cne $content) { throw '旧版復元で停止が解除されました。' } }
    $null = $finish.Invoke($null,@($files,$content,$false,[Threading.CancellationToken]::None)).GetAwaiter().GetResult()
    foreach ($file in $files) { if ([IO.File]::Exists($file)) { throw '通常完了で停止が解除されませんでした。' } }
} finally {
    foreach ($file in $files) { [IO.File]::Delete($file) }
    $fixture.Delete()
}

$preflight = [IO.File]::ReadAllText((Join-Path $PSScriptRoot '../migrate-management/check-operations.sql'))
$unify = [IO.File]::ReadAllText((Join-Path $PSScriptRoot '../migrate-management/unify-operations.sql'))
foreach ($part in @('AstralRecord[_]ReleaseNotesBackup[_]%', 'AR-OPS-001: no Prod web administrator',
    "role_name IN (N'web_admin',N'authorityUsers')", 'Dev-only or different publication', 'Dev-only or different delivery',
    'FROM AstralRecord_Dev.dbo.release_notification_outbox', 'FROM AstralRecord_Dev.dbo.release_note',
    'AR-OPS-003: missing dev channel', 'AR-OPS-003: malformed, missing or duplicate channel',
    'AR-OPS-003: allowedRoles', 'COUNT(DISTINCT c.env)<>2', 'server_id=N''dev'' AND is_game=1')) {
    if (!$preflight.Contains($part)) { throw "統合前検査の不足 $part" }
}
$explicit = $preflight.IndexOf('WHEN roles.[type]=4')
$whitelist = $preflight.IndexOf('$.whitelistEnabled')
$donor = $preflight.IndexOf('WHEN parsed.donor_only')
if ($explicit -lt 0 -or $explicit -ge $whitelist -or $whitelist -ge $donor) {
    throw '参加条件の適用順が明示設定・旧ホワイトリスト・旧VIP限定と一致しません。'
}
if (!$unify.Contains('AstralRecord:DbReset:AstralRecord') -or !$unify.Contains(':r .\check-operations.sql') -or
    $unify.IndexOf(':r .\check-operations.sql') -gt $unify.IndexOf('CREATE TABLE [dbo].[web_login_challenge]')) {
    throw '統合前の排他または事前検査の順序が正しくありません。'
}
foreach ($column in @('[permission]', '[ban_indefinite]', '[ban_date]', '[mcid]', '[web_login_challenge]', '[login_code_hash]')) {
    if (!$old.Contains($column)) { throw "復旧後の旧構成の列またはテーブルが不足しています。$column" }
}
foreach ($table in @('release_note','release_notification_outbox')) {
    $pattern = '(?ms)CREATE TABLE \[dbo\]\.\[' + $table + '\] \((.*?)^\);'
    $legacyDefinition = [regex]::Match($old,$pattern).Groups[1].Value.Trim()
    $newDefinition = [regex]::Match($unify,$pattern).Groups[1].Value.Trim()
    if (!$legacyDefinition -or $legacyDefinition.ReplaceLineEndings() -cne $newDefinition.ReplaceLineEndings()) {
        throw "復旧と運営側のテーブル定義が一致しません。$table"
    }
}
Write-Host '旧退避・マーカーの判定、保持・解除、初期化と統合 SQL の静的検証に成功しました。DB 操作はありません。'
