#requires -Version 7.2
# DB 接続・sqlcmd 起動なし。NuGet キャッシュの ScriptDom、または指定したローカル DLL で静的に検査する。
param([string]$ScriptDomPath)
$ErrorActionPreference = 'Stop'
if (!$ScriptDomPath) {
    $cached = Join-Path $HOME '.nuget/packages/microsoft.sqlserver.transactsql.scriptdom'
    $ScriptDomPath = Get-ChildItem -Path "$cached/*/lib/net8.0/Microsoft.SqlServer.TransactSql.ScriptDom.dll" -File |
        Sort-Object FullName -Descending | Select-Object -First 1 -ExpandProperty FullName
}
if (!$ScriptDomPath) { throw 'ローカルの ScriptDom DLL を -ScriptDomPath で指定してください。' }
$null = [Reflection.Assembly]::LoadFrom((Resolve-Path -LiteralPath $ScriptDomPath).Path)
$parser = [Microsoft.SqlServer.TransactSql.ScriptDom.TSql160Parser]::new($true)
$check = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $PSScriptRoot 'check-operations.sql')
$verify = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $PSScriptRoot 'verify-operations.sql')
$expanded = $verify.Replace(':on error exit','').Replace(':r .\check-operations.sql', $check).Replace('$(BackupStartLocal)','2026-12-21T00:00:00')
if (!$verify.Contains(':on error exit') -or !$expanded.Contains($check)) { throw '旧構成の事前検査が含まれていません。' }

function Read-Syntax([string]$Text) {
    $issues = $null
    $tree = $parser.Parse([IO.StringReader]::new($Text), [ref]$issues)
    if ($issues.Count) { throw "SQL 構文エラー $($issues.Count) 件、先頭の行 $($issues[0].Line)" }
    return $tree
}

function Assert-ReadOnly($Statement) {
    switch ($Statement.GetType().Name) {
        'InsertStatement' {
            $spec = $Statement.InsertSpecification
            if ($spec.Target.GetType().Name -ne 'VariableTableReference' -or $spec.OutputIntoClause -or
                $spec.OutputClause -or $spec.InsertSource.GetType().Name -notin @('SelectInsertSource','ValuesInsertSource')) {
                throw 'テーブル変数以外への書き込みまたは未許可の入力があります。'
            }
        }
        'SelectStatement' {
            if ($Statement.Into) { throw 'SELECT INTO は使用できません。' }
            foreach ($field in $Statement.QueryExpression.SelectElements) {
                if ($field.GetType().Name -ne 'SelectScalarExpression') { throw '公開してよい集計列を明示してください。' }
                $column = if ($field.ColumnName) { $field.ColumnName.Value }
                    else { $field.Expression.MultiPartIdentifier.Identifiers[-1].Value }
                if ($column -notin @('check_name','differences','published_rows','sent_rows','tickets','revisions',
                    'builder_auth_rows','env','revision','placements','text_displays','server_records',
                    'gathering_spawners','training_dummies','label','failures','initial_database_checks')) {
                    throw '想定外の出力列があります。'
                }
            }
        }
        'IfStatement' {
            Assert-ReadOnly $Statement.ThenStatement
            if ($Statement.ElseStatement) { Assert-ReadOnly $Statement.ElseStatement }
        }
        'UseStatement' { if ($Statement.DatabaseName.Value -cne 'ManagementDB') { throw '対象 DB が違います。' } }
        'ThrowStatement' {}
        'DeclareTableVariableStatement' {}
        'DeclareVariableStatement' {}
        'PredicateSetStatement' {}
        'SetCommandStatement' {}
        default { throw "未許可の SQL ステートメントです。 $($Statement.GetType().Name)" }
    }
}
$parsed = Read-Syntax $expanded
foreach ($statement in $parsed.Batches.Statements) { Assert-ReadOnly $statement }
foreach ($sample in @('DELETE FROM dbo.sample;', 'INSERT INTO dbo.sample VALUES (1);',
    'SELECT * FROM dbo.sample;', 'SELECT 1 AS env INTO dbo.sample;', 'EXEC dbo.sample;')) {
    $example = Read-Syntax $sample
    $rejected = $false
    try { Assert-ReadOnly $example.Batches[0].Statements[0] } catch { $rejected = $true }
    if (!$rejected) { throw '想定外の SQL 文を検査で拒否できませんでした。' }
}
foreach ($item in @('20261221_unify_operations','manual.builder-tickets.sqlite.v1','AR-OPS-001','AR-OPS-003',
    'dbo.network_ban','dbo.network_vip','dbo.release_notification_outbox','WorldPlacementDevDB','WorldPlacementDB',
    'text_display','server_record','gathering_spawner','dummy','is_copy_only=1','has_backup_checksums=1','is_damaged=0')) {
    if (!$expanded.Contains($item)) { throw "検査対象が不足しています。 $item" }
}
foreach ($game in 'AstralRecord','AstralRecord_Dev') {
    foreach ($table in 'defense_channel','defense_run','defense_reward','defense_participant','defense_report') {
        if (!$verify.Contains("JOIN $game.dbo.$table ")) { throw "防衛戦の照合がありません。 $game $table" }
    }
}
foreach ($guard in @('d.key_count=1 AND d.json_type=0', "JSON_MODIFY(p.[value],'lax $.dummy',NULL) ELSE p.[value]",
    "f.[key] COLLATE Latin1_General_100_BIN2=N'dummy'", "DATALENGTH(f.[key])=DATALENGTH(N'dummy')")) {
    if (!$verify.Contains($guard)) { throw '配置互換チェックの条件が変わっています。' }
}

# SQL を実行せず、コンパクト JSON の配列要素でキーの階層と型ごとの比較規則を確認する。
function Get-MockPlacement([string]$Json) {
    $doc = [Text.Json.JsonDocument]::Parse($Json)
    try {
        $properties = @($doc.RootElement.EnumerateObject())
        $dummy = @($properties | Where-Object { $_.Name -ceq 'dummy' })
        if ($dummy.Count -ne 1 -or $dummy[0].Value.ValueKind -ne [Text.Json.JsonValueKind]::Null) { return $Json }
        $other = foreach ($property in $properties) {
            if ($property.Name -cne 'dummy') { $property.ToString() }
        }
        return '{' + ($other -join ',') + '}'
    } finally { $doc.Dispose() }
}
for ($i=0; $i -lt 636; $i++) {
    $prod = '{"placementId":"' + $i + '","kind":"npc","x":1}'
    $dev = '{"placementId":"' + $i + '","kind":"npc","dummy":null,"x":1}'
    if ((Get-MockPlacement $dev) -cne (Get-MockPlacement $prod)) { throw '旧形式の配置が一致しません。' }
}
$baseline = '{"x":1}'
foreach ($sample in @('{"x":2,"dummy":null}', '{"x":1,"dummy":{}}', '{"x":1,"dummy":"null"}',
    '{"x":1,"dummy":false}', '{"x":1,"Dummy":null}', '{"x":1,"dummy ":null}', '{"x":1,"dummy":null,"dummy":null}',
    '{"x":1,"dummy":null,"newField":null}', '{"x":1,"nested":{"dummy":null}}')) {
    if ((Get-MockPlacement $sample) -ceq $baseline) { throw '省略を許可していない配置差分を無視しました。' }
}
Write-Host "SQL 構文・出力列・非更新・対象項目、旧配置636件の互換性と差分9種を検査しました。DB 接続なし。"
