#requires -Version 7.2
# ScriptDom で SQL の境界を検証する。SQL Server には接続しない。
param([string]$ScriptDomPath)
$ErrorActionPreference = 'Stop'
if (!$ScriptDomPath) {
    $root = Join-Path $HOME '.nuget/packages/microsoft.sqlserver.transactsql.scriptdom'
    $ScriptDomPath = Get-ChildItem -LiteralPath $root -Filter 'Microsoft.SqlServer.TransactSql.ScriptDom.dll' -Recurse |
        Where-Object { $_.Directory.Name -eq 'net8.0' } | Sort-Object FullName -Descending | Select-Object -First 1 -ExpandProperty FullName
}
if (!$ScriptDomPath) { throw 'ローカルの Microsoft.SqlServer.TransactSql.ScriptDom.dll を -ScriptDomPath で指定してください。' }
Add-Type -Path $ScriptDomPath
$parser = [Microsoft.SqlServer.TransactSql.ScriptDom.TSql160Parser]::new($true)
function Read-AlignmentSql([string]$Name) {
    $source = [IO.File]::ReadAllText((Join-Path $PSScriptRoot $Name))
    $errors = $null
    $tree = $parser.Parse([IO.StringReader]::new($source), [ref]$errors)
    if ($errors.Count) { throw "$Name の SQL 構文エラー。行 $($errors[0].Line) $($errors[0].Message)" }
    return $tree
}
function Visit-AlignmentStatement($Node) {
    $Node
    switch ($Node.GetType().Name) {
        'IfStatement' {
            Visit-AlignmentStatement $Node.ThenStatement
            if ($Node.ElseStatement) { Visit-AlignmentStatement $Node.ElseStatement }
        }
        'BeginEndBlockStatement' { foreach ($statement in $Node.StatementList.Statements) { Visit-AlignmentStatement $statement } }
    }
}
$tree = Read-AlignmentSql 'align-roles-to-dev.sql'
if ($tree.Batches.Count -ne 1) { throw '役職の検査・適用は単一バッチである必要があります。' }
$statements = @($tree.Batches[0].Statements | ForEach-Object { Visit-AlignmentStatement $_ })
$guard = @($statements | Where-Object { $_.GetType().Name -eq 'ReturnStatement' })
if ($guard.Count -ne 1) { throw '計画モードの終了条件を確認してください。' }
$writes = foreach ($item in $statements) {
    switch ($item.GetType().Name) {
        'UpdateStatement' {
            if ($item.StartOffset -lt $guard[0].StartOffset) { throw '計画表示前にテーブルを更新しています。' }
            $updates = $item.UpdateSpecification
            $target = $updates.Target.SchemaObject
            if ($updates.FromClause) { $target = $updates.FromClause.TableReferences[0].FirstTableReference.SchemaObject }
            $columns = @($updates.SetClauses | ForEach-Object { $_.Column.MultiPartIdentifier.Identifiers[-1].Value })
            ($target.Identifiers.Value -join '.') + '/' + ($columns -join ',')
        }
        'InsertStatement' {
            $target = $item.InsertSpecification.Target
            if ($target.GetType().Name -ne 'VariableTableReference') {
                if ($item.StartOffset -lt $guard[0].StartOffset) { throw '計画表示前にテーブルへ挿入しています。' }
                'INSERT/' + ($target.SchemaObject.Identifiers.Value -join '.')
            }
        }
        { $_ -match '^(Delete|Merge|Create|Alter|Drop|Truncate|Commit|Rollback|BeginTransaction)' } {
            throw "許可対象外の文です。 $_"
        }
    }
}
$allowed = @(
    'dbo.network_settings/settings_json,revision,updated_at_utc,updated_by',
    'INSERT/dbo.network_management_audit',
    'dbo.player/web_admin,updated_at',
    'AstralRecord.dbo.user/permission',
    'AstralRecord_Dev.dbo.user/permission',
    'INSERT/dbo.network_management_audit'
)
if (($writes -join '|') -cne ($allowed -join '|')) { throw '更新テーブルまたは対象列に差があります。' }
$checks = Read-AlignmentSql 'check-operations.sql'
if ($checks.Batches.Count -lt 1) { throw '既存の統合前検査が見つかりません。' }
Write-Host "構文検査成功。承認前の永続テーブル書込みなし、更新列・監査追加・トランザクションの境界を確認しました。"
