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
Write-Host '判定ロジックのみの検証に成功しました。DB 操作はありません。'
