#requires -Version 7.2
# 実機の設定・サービスは使用しない。成果物と配布先は一時ディレクトリに閉じ込める。
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$testRoot = Join-Path ([IO.Path]::GetTempPath()) ('ar-release-' + [guid]::NewGuid().ToString('N'))
$shared = Join-Path $testRoot '60_tool/deploy/_shared'
$source = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
$tool = Join-Path $testRoot '60_tool'
$apiScript = Join-Path $tool 'deploy/api-resourcepack/Deploy-ApiResourcePack.ps1'
$null = [IO.Directory]::CreateDirectory($shared)
Write-Host "検証用の一時領域 $testRoot"
function Set-Fixture([string]$Path,[string]$Body) {
    $null = [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($Path))
    [IO.File]::WriteAllText($Path,$Body)
}
function Check-Rejected([scriptblock]$Action,[string]$Message) {
    try { & $Action } catch {
        if (!$_.Exception.Message.Contains($Message)) { throw }
        Write-Host "想定通り拒否 $Message"
        return
    }
    throw "拒否されませんでした。 $Message"
}
foreach ($path in @('master-data-editor/scripts/Invoke-EditorToolJob.ps1',
    'deploy/_shared/ReleaseArtifacts.ps1','deploy/web/WebDeployment.ps1','deploy/_shared/deploy-debug.ps1','deploy/_shared/DevRunRoot.ps1',
    'deploy/api-resourcepack/Deploy-ApiResourcePack.ps1','deploy/api-resourcepack/DeploymentPlan.ps1','deploy/api-resourcepack/Release.ps1',
    'deploy/maintenance/Distribution.ps1','deploy/maintenance/Diagnostics.ps1','deploy/maintenance/DeploymentSelection.ps1',
    'deploy/maintenance/WorldPlacementSync.ps1','deploy/maintenance/WorkflowRunRoot.ps1','deploy/maintenance/SkillTreeMigration.ps1','deploy/minestom-dev/Deploy-MinestomProd.ps1')) {
    Set-Fixture (Join-Path $tool $path) ([IO.File]::ReadAllText((Join-Path $source $path)))
}
Set-Fixture (Join-Path $tool 'dev/control-gate/Control.Gate.psm1') "function Get-ControlGateMode { 'Legacy' }"
function git { $global:LASTEXITCODE=0; 'e'*40 }
function dotnet {
    if ($args[0] -cne 'run') { throw '本番配布中に API の再ビルドが要求されました。' }
    $global:LASTEXITCODE=0
}
. (Join-Path $shared 'ReleaseArtifacts.ps1')
. (Join-Path $tool 'deploy/api-resourcepack/Release.ps1')
. (Join-Path $tool 'deploy/api-resourcepack/DeploymentPlan.ps1')
. (Join-Path $tool 'deploy/maintenance/Distribution.ps1')
. (Join-Path $tool 'deploy/maintenance/DeploymentSelection.ps1')
. (Join-Path $tool 'deploy/maintenance/SkillTreeMigration.ps1')
. (Join-Path $tool 'deploy/maintenance/WorldPlacementSync.ps1')
. (Join-Path $tool 'deploy/web/WebDeployment.ps1')
if ($IsWindows) {
    # 実際に Move を拒否するハンドルを保持し、待機の瞬間だけ解放・変更を再現する。
    & {
        function Start-Sleep([int]$Milliseconds) {
            $probe.waits += $Milliseconds
            $manifestFile = Join-Path $probe.path 'release.json'
            $probe.id = Get-ReleaseHash $manifestFile
            if ($scenario -eq 'locked' -or ($scenario -eq 'jar' -and $probe.waits -lt 5700)) { return }
            if ($probe.handle) { $probe.handle.Dispose() }
            [Environment]::CurrentDirectory = $originalDirectory
            switch ($scenario) {
                'changed' { Set-Fixture $probe.item 'changed' }
                'manifest' { Set-Fixture $manifestFile 'changed' }
                'extra' { Set-Fixture (Join-Path $probe.path 'confirmed.txt') 'unexpected' }
                'link' {
                    $null = New-Item -ItemType Junction -Path (Join-Path $probe.path 'payload/link') -Target (Join-Path $tool 'dev')
                }
                'collision' { Set-Fixture (Join-Path $probe.root "$($probe.id)/keep.txt") 'untouched' }
            }
        }
        $originalDirectory = [Environment]::CurrentDirectory
        foreach ($scenario in @('denied','busy','jar','locked','changed','manifest','extra','link','collision')) {
            $kind = if ($scenario -eq 'jar') { 'Minestom' } else { 'Filebase' }
            $probe = @{ path=New-ReleaseStage $kind; root=Get-ReleaseRoot $kind; handle=$null; waits=0; id='' }
            $probe.item = Join-Path $probe.path 'payload/item.yml'
            if ($scenario -eq 'jar') {
                $probe.item = Join-Path $probe.path 'payload/server.jar'
                Set-Fixture (Join-Path $probe.path 'payload/config/skilltree-definition.json') '{}'
            }
            Set-Fixture $probe.item 'tested'
            try {
                if ($scenario -eq 'busy') { [Environment]::CurrentDirectory = $probe.path }
                else { $probe.handle = [IO.File]::Open($probe.item,'Open','Read','Read') }
                if ($scenario -in @('denied','busy','jar')) {
                    $saved = Save-ReleaseCandidate $kind $probe.path
                    $expectedWait = if ($scenario -eq 'jar') { 6200 } else { 80 }
                    if ($probe.waits -ne $expectedWait -or $saved -cne $probe.id) { throw '同じ版の再試行に失敗しました。' }
                    $null = Get-ReleaseRecord $kind $saved -Verify
                } elseif ($scenario -eq 'locked') {
                    try { $null = Save-ReleaseCandidate Filebase $probe.path; throw '恒久ロックを拒否しませんでした。' }
                    catch {
                        if (($_.Exception.GetBaseException().HResult -band 0xffff) -notin @(5,32,33) -or $probe.waits -ne 1200) { throw }
                    }
                } else {
                    $reason = switch ($scenario) { 'collision' { '上書き' } 'link' { 'リンク' } default { '変化' } }
                    Check-Rejected { Save-ReleaseCandidate Filebase $probe.path } $reason
                    if ($probe.waits -ne 80) { throw '変更検知後に再試行しました。' }
                    if ($scenario -eq 'collision' -and [IO.File]::ReadAllText((Join-Path $probe.root "$($probe.id)/keep.txt")) -cne 'untouched') {
                        throw '先に作成された移動先が変更されました。'
                    }
                }
            } finally {
                [Environment]::CurrentDirectory = $originalDirectory
                if ($probe.handle) { $probe.handle.Dispose() }
                if ($scenario -eq 'link') {
                    $link = Join-Path $probe.path 'payload/link'
                    if ([IO.Directory]::Exists($link) -and ([IO.File]::GetAttributes($link) -band [IO.FileAttributes]::ReparsePoint)) {
                        [IO.Directory]::Delete($link)
                    }
                }
            }
        }
        Write-Host '一時ロックの解放、再試行上限、内容・版情報の変更、追加ファイル、リンク、移動先競合を確認しました。'
    }
}
$devSite = Join-Path $testRoot 'AstralRecordApiDev'
$prodSite = Join-Path $testRoot 'AstralRecordApi'
$prodCfg = Join-Path $shared 'deploy-debug.local.json'
$devCfg = Join-Path $shared 'deploy-dev.local.json'
$prodSettings = Join-Path $prodSite 'appsettings.json'
$devSettings = Join-Path $devSite 'appsettings.json'
$prodRoot = Join-Path $testRoot 'workspace/40_filebase'
$devRoot = "$prodRoot-dev"
$api = @{ enabled=$true; projectPath=(Join-Path $testRoot 'dummy.csproj'); deployPath=$prodSite; buildOutputPath=(Join-Path $testRoot 'build')
    preserveFilePatterns=@('appsettings*.json','web.config','token.txt'); preserveDirectories=@('logs')
    backup=@{enabled=$true;folderName='bak'} }
Set-Fixture $api.projectPath 'dummy'
$runConfig = Join-Path $testRoot 'migration.json'
Set-Fixture $runConfig (@{sourceApiAppsettingsPath=$prodSettings;migrationsRootPath='migrations'} | ConvertTo-Json)
$sqlFile = Join-Path $testRoot 'migrations/test.sql'
$runnerFile = Join-Path $testRoot 'Program.cs'
Set-Fixture $sqlFile 'test sql'
Set-Fixture $runnerFile 'test migration runner'
$runner = @{enabled=$true;projectPath=$api.projectPath;configPath=$runConfig}
$cfg = @{api=$api;databaseMigrations=$runner;managementDatabaseMigrations=$runner;historyDatabaseMigrations=$runner
    fileDatabase=@{enabled=$true;deployPath=$prodRoot}}
Set-Fixture $prodCfg ($cfg | ConvertTo-Json -Depth 5)
$settings = @{FileDatabase=@{RootPath=$prodRoot};ApiKey=@{Key='fixture-a'};SkillTreeRuntime=@{Key='fixture-b';MigrationKey='fixture-c'}}
$settings.ConnectionStrings = @{
    SqlServer='Server=mock;Database=AstralRecord'; MasterData='Server=mock;Database=MasterDataDB'
    History='Server=mock;Database=HistoryDB'; Management='Server=mock;Database=ManagementDB'
}
Set-Fixture $prodSettings ($settings|ConvertTo-Json)
Set-Fixture (Join-Path $prodRoot '99.work/local.txt') 'preserve'
Set-Fixture (Join-Path $devRoot 'item.yml') 'dev'
$cfg.api.deployPath=$devSite
Set-Fixture $devCfg ($cfg | ConvertTo-Json -Depth 5)
Check-Rejected { Assert-DevFilebaseIsolation $devCfg } '未分離'
$cfg.fileDatabase.deployPath=$devRoot
Set-Fixture $devCfg ($cfg | ConvertTo-Json -Depth 5)
Set-Fixture $devSettings ($settings|ConvertTo-Json)
Check-Rejected { Assert-DevFilebaseIsolation $devCfg } '一致しません'
$settings.FileDatabase.RootPath=$devRoot
Set-Fixture $devSettings ($settings|ConvertTo-Json)
Assert-DevFilebaseIsolation $devCfg
# エディタと同じ Plan 経路・伏字処理を通し、画面で判断できる情報だけが残ることを確認する。
function Test-EditorDevPlan([string[]]$Expected = @()) {
    $job = Join-Path $tool ('master-data-editor/.cache/tool-jobs/plan-' + [guid]::NewGuid().ToString('D'))
    Set-Fixture (Join-Path $job 'request.json') '{"options":{"toolId":"api-resourcepack-dev","runMinestomAfter05":false}}'
    & (Join-Path $PSHOME 'pwsh.exe') -NoProfile -NonInteractive -File (Join-Path $tool 'master-data-editor/scripts/Invoke-EditorToolJob.ps1') Plan $job $testRoot *> $null
    $failed = $LASTEXITCODE -ne 0
    $file = if ($failed) { 'error.json' } else { 'plan.json' }
    $raw = [IO.File]::ReadAllText((Join-Path $job $file))
    if ($raw -match 'fixture-secret|fixture-user|fixture-host|ManagementDB_Dev|Server=|Password=|User ID=') {
        throw '計画の応答に設定値が混入しました。'
    }
    $result = $raw | ConvertFrom-Json
    if (!$Expected.Count) {
        if ($failed -or !$result.canRun -or $result.configurationPath -ine $devCfg) { throw '正しい Dev 設定の計画を取得できません。' }
        Write-Host 'Dev API のエディタ配布計画を取得しました。'
    } else {
        if (!$failed) { throw 'Dev の誤設定が拒否されませんでした。' }
        foreach ($part in $Expected) {
            if (!$result.message.Contains($part)) { throw "伏字処理後の計画エラーに必要な説明がありません。 $part" }
        }
        Write-Host "エディタの計画で拒否と説明を確認しました。 $($Expected -join ' / ')"
    }
}
$cfg.api.resourcePackManifestFileName = 'manifest-dev.json'
$cfg.databaseMigrations = $cfg.historyDatabaseMigrations = $cfg.managementDatabaseMigrations = @{ enabled=$false }
Set-Fixture $devCfg ($cfg | ConvertTo-Json -Depth 5)
foreach ($name in @('SqlServer','MasterData','History','Management')) { $settings.ConnectionStrings[$name] += '_Dev' }
$settings.ConnectionStrings.Management += ';User ID=fixture-user;Password=fixture-secret'
Set-Fixture $devSettings ($settings|ConvertTo-Json)
Check-Rejected { Assert-ApiDatabaseTargets $devSite dev } '共通 ManagementDB'
Test-EditorDevPlan @('Dev','appsettings.json','Management','共通 ManagementDB','移行','権限')
$settings.ConnectionStrings.Management='fixture-secret'
Set-Fixture $devSettings ($settings|ConvertTo-Json)
Test-EditorDevPlan @('Dev','Management','形式','ManagementDB')
$settings.ConnectionStrings.Management='Server=fixture-host;Database=ManagementDB'
Set-Fixture $devSettings ($settings|ConvertTo-Json)
Test-EditorDevPlan @('Dev','SqlServer','同一','AstralRecord_Dev')
$settings.ConnectionStrings.Management='Server=mock;Initial Catalog=ManagementDB'
$settings.ConnectionStrings.History='Server=mock;Database=fixture-secret'
Set-Fixture $devSettings ($settings|ConvertTo-Json)
Test-EditorDevPlan @('Dev','History','HistoryDB_Dev','一致しません')
$settings.ConnectionStrings.History='Server=mock;Database=HistoryDB_Dev'
Set-Fixture $devSettings '{"ConnectionStrings":{"Management":"fixture-secret"'
Test-EditorDevPlan @('Dev','appsettings.json','JSON','読み取れません')
Set-Fixture $devSettings ($settings|ConvertTo-Json)
Assert-ApiDatabaseTargets $devSite dev
Test-EditorDevPlan
$packRoot = Join-Path $devSite 'resource-packs'
$prodPacks = Join-Path $prodSite 'resource-packs'
function New-PackFixture([string]$Content,[string]$Destination,[string]$ManifestName) {
    $file = Join-Path $testRoot 'temporary'
    Set-Fixture $file $Content
    $java = Get-ReleaseHash $file SHA1
    $bedrock = Get-ReleaseHash $file
    Set-Fixture (Join-Path $Destination "$java.zip") $Content
    Set-Fixture (Join-Path $Destination "$bedrock.mcpack") $Content
    Set-Fixture (Join-Path $Destination $ManifestName) (@{java=@{sha1=$java};bedrock=@{sha256=$bedrock}}|ConvertTo-Json)
}
New-PackFixture 'tested' $packRoot 'manifest-dev.json'
New-PackFixture 'previous' $prodPacks 'manifest.json'
New-PackFixture 'current' $prodPacks 'manifest-dev.json'
$old = @(Get-ReleasePackNames $prodPacks 'manifest.json')
$current = Get-ReleaseHash (Join-Path $prodPacks 'manifest-dev.json')
Set-Fixture (Join-Path $devSite 'AstralRecordApi.dll') 'tested'
Set-Fixture (Join-Path $devSite 'web.config') 'dev'
Set-Fixture (Join-Path $devSite 'token.txt') 'ignored'
Set-Fixture (Join-Path $prodSite 'web.config') 'prod'
$stage = New-ReleaseStage Api
New-ApiReleasePayload $devSite (Join-Path $stage 'payload')
$migrationPlan = Get-ApiResourcePackDeploymentPlan -Configuration (Get-Content -LiteralPath $prodCfg -Raw -Encoding UTF8 | ConvertFrom-Json) -ConfigPath $prodCfg
$id = Save-ReleaseCandidate Api $stage -MigrationHash (Get-ApiMigrationHash $migrationPlan)
$record = Get-ReleaseCandidates Api | Select-Object -First 1
if ($record.ReleaseId -ne $id -or $record.ConfirmedAtUtc -or $record.DeployedAtUtc) { throw '候補の状態が不正です。' }
Check-Rejected { & $apiScript -ConfigPath $prodCfg } '版 ID'
Check-Rejected { & $apiScript -ConfigPath $prodCfg -ReleaseId $id } '未確認'
$null = Confirm-ReleaseCandidate Api $id
foreach ($changed in @($sqlFile,$runnerFile,$api.projectPath,$runConfig)) {
    $before = [IO.File]::ReadAllText($changed)
    Set-Fixture $changed ($before + ' ')
    Check-Rejected { & $apiScript -ConfigPath $prodCfg -ReleaseId $id -Plan } 'DB 移行入力'
    Set-Fixture $changed $before
}
Check-Rejected { & $apiScript -ConfigPath $prodCfg -ResourcePackOnly } 'まとめて配布'
$plan = & $apiScript -ConfigPath $prodCfg -ReleaseId $id -Plan
if (@(Get-ReleaseFiles $plan.ReleasePath).Count -ne 4) { throw '設定が混入しました。' }
$original = Get-ReleaseHash $prodSettings
& $apiScript -ConfigPath $prodCfg -ReleaseId $id
if ((Get-ReleaseHash $prodSettings) -cne $original -or [IO.File]::ReadAllText((Join-Path $prodSite 'web.config')) -cne 'prod' -or
    (Get-ReleaseHash (Join-Path $prodPacks 'manifest-dev.json')) -cne $current -or
    (Get-ReleaseHash (Join-Path $prodPacks 'manifest.json')) -cne (Get-ReleaseHash (Join-Path $packRoot 'manifest-dev.json')) -or
    [IO.File]::ReadAllText((Join-Path $prodSite 'AstralRecordApi.dll')) -cne 'tested' -or !(Get-ReleaseRecord Api $id).DeployedAtUtc) { throw '本番への昇格に失敗しました。' }
foreach ($archive in $old) { if (![IO.File]::Exists((Join-Path $prodPacks $archive))) { throw '旧パックが消えました。' } }
Set-Fixture (Join-Path $plan.ReleasePath 'AstralRecordApi.dll') 'altered'
Check-Rejected { & $apiScript -ConfigPath $prodCfg -ReleaseId $id } '変化'
$stage = New-ReleaseStage Filebase
Set-Fixture (Join-Path $stage 'payload/item.yml') 'tested'
$fid = Save-ReleaseCandidate Filebase $stage
$stage = New-ReleaseStage Minestom
Set-Fixture (Join-Path $stage 'payload/config/lang/ja.json') 'tested'
$oldId = Save-ReleaseCandidate Minestom $stage
Check-Rejected { Confirm-ReleaseCandidate Minestom $oldId } '旧版'
$stage = New-ReleaseStage Minestom
Set-Fixture (Join-Path $stage 'payload/config/lang/ja.json') 'tested'
Set-Fixture (Join-Path $stage 'payload/config/skilltree-definition.json') '{"nodes":[]}'
$mid = Save-ReleaseCandidate Minestom $stage
$prodGame = Join-Path $testRoot 'prod'
$devGame = Join-Path $testRoot 'dev'
Set-Fixture (Join-Path $prodGame 'config/lang/ja.json') 'before'
Set-Fixture (Join-Path $devGame 'config/lang/ja.json') 'not-tested'
$def = Join-Path $prodGame 'config/skilltree-definition.json'
$runtime = Join-Path $prodGame 'config/skilltree-runtime.json'
$prodApi = Join-Path $prodGame 'config/api.json'
$settingsProd = @{api_base='https://localhost:444/api/';placement_base='https://localhost:444/api/'}
Set-Fixture $prodApi ($settingsProd|ConvertTo-Json)
Check-Rejected { Assert-ProdPlacementTarget $prodGame } 'channels'
$settingsProd.placement_environment='dev'
Set-Fixture $prodApi ($settingsProd|ConvertTo-Json)
Check-Rejected { Assert-ProdPlacementTarget $prodGame } 'channels'
$settingsProd.placement_environment='channels'
Set-Fixture $prodApi ($settingsProd|ConvertTo-Json)
Check-Rejected { Assert-ProdPlacementTarget $prodGame } 'server_id'
$settingsProd.server_id='prod'
Set-Fixture $prodApi ($settingsProd|ConvertTo-Json)
Set-Fixture $def '{"nodes":[1]}'
Set-Fixture $runtime (@{generation=(Get-ReleaseHash $def);publication_revision=4;runtime_key='prod-only';other='preserved'}|ConvertTo-Json)
$mc = @{schemaVersion=2;environments=@{dev=@{id='Dev';rootPath=$devGame};prod=@{id='Prod';rootPath=$prodGame}}
    migration=@{apiSettingsPath=$prodSettings};distributions=@(@{id='lang';enabled=$true;kind='Runtime';relativePath='config/lang';label='lang'})}
Check-Rejected { Set-MaintenanceReleaseSources $mc $mid $fid $true } '未確認'
$null = Confirm-ReleaseCandidate Minestom $mid
# 直接配布の入口だけを確認し、メンテナンスの実行先はテスト専用に置換する。
$mc.worldPlacementSync = @{enabled=$false;baseUrl='https://localhost';apiKeyEnvironmentVariable='TEST_API';syncKeyEnvironmentVariable='TEST_SYNC'}
Set-Fixture (Join-Path $tool 'deploy/maintenance/maintenance.local.json') ($mc | ConvertTo-Json -Depth 8)
Set-Fixture (Join-Path $tool 'deploy/minestom-dev/MinestomDeployment.psm1') '# test'
Set-Fixture (Join-Path $tool 'deploy/maintenance/maintenance.ps1') @'
param($WorkflowMode,$ConfigPath,$DistributionSelection,$DistributionConfigurationDigest,$MinestomReleaseId)
if ($WorkflowMode -cne 'DeployOnly' -or $DistributionSelection -cne 'lang' -or $MinestomReleaseId -cne $mid) { throw '直接配布の選択に誤りがあります。' }
$global:LASTEXITCODE = 0
return 'direct-ok'
'@
$direct = & (Join-Path $tool 'deploy/minestom-dev/Deploy-MinestomProd.ps1') -TargetPath $prodGame -MinestomReleaseId $mid
if ($direct -cne 'direct-ok') { throw '本番の直接配布入口を通過できません。' }
Check-Rejected { Set-MaintenanceReleaseSources $mc $mid $fid $true } '未確認'
$null = Confirm-ReleaseCandidate Filebase $fid
Set-MaintenanceReleaseSources $mc $mid $fid $true
$scope = Get-MaintenanceControlGateScope -Config $mc -SelectedConfig $mc
if ($scope.AffectedPaths.Count -ne 1 -or $scope.AffectedPaths[0] -ine $prodRoot) { throw '本番 Filebase が Control の予約対象にありません。' }
$run = Join-Path $testRoot 'run'
$null = [IO.Directory]::CreateDirectory($run)
Invoke-MaintenanceDeploy $mc $run
if ([IO.File]::ReadAllText((Join-Path $prodGame 'config/lang/ja.json')) -cne 'tested' -or
    [IO.File]::ReadAllText((Join-Path $prodRoot 'item.yml')) -cne 'tested' -or
    [IO.File]::ReadAllText((Join-Path $prodRoot '99.work/local.txt')) -cne 'preserve') { throw '選択した版と違います。' }
$rt = Get-ValidatedSkillRuntime $prodGame
if ($rt.publication_revision -ne 5 -or $rt.runtime_key -ne 'prod-only' -or $rt.other -ne 'preserved') { throw 'Prod の設定が失われました。' }
if (Get-ChildItem -LiteralPath $run -Recurse -File | Select-String -Encoding UTF8 -SimpleMatch 'prod-only') { throw '秘密値が実行記録に混入しました。' }
Restore-MaintenanceDeployment $run
if ((Get-ValidatedSkillRuntime $prodGame).publication_revision -ne 4) { throw '世代を復旧できません。' }
if ([IO.File]::ReadAllText((Join-Path $prodGame 'config/lang/ja.json')) -cne 'before' -or
    [IO.File]::Exists((Join-Path $prodRoot 'item.yml'))) { throw '復元に失敗しました。' }
Set-Fixture (Join-Path $mc.releaseFilebase.source 'added.yml') 'modified'
Check-Rejected { Set-MaintenanceReleaseSources $mc $mid $fid $true } '変化'
$world = $mc.Clone()
$world.distributions = @(@{id='land';kind='World';relativePath='worlds/base/hub';enabled=$true;label='hub'},
    @{id='text';kind='Data';relativePath='data/text_displays.yml';enabled=$true;label='text'})
$land = Join-Path $devGame 'worlds/base/hub/level.dat'
Set-Fixture $land 'one'
$wid = New-WorldRelease $world
$null = Confirm-ReleaseCandidate World $wid
Set-MaintenanceReleaseSources -Config $world -WorldReleaseId $wid
if (@(Get-MaintenanceDistributionOptions $world).Count -ne 1) { throw '旧固定テキストが残っています。' }
Set-Fixture $land 'two'
Check-Rejected { Set-MaintenanceReleaseSources -Config $world -WorldReleaseId $wid } 'ワールドと異なります'
Check-Rejected { Invoke-MaintenanceDeploy $world $run } 'ワールドと異なります'
Set-Fixture $land 'one'
$worldRun = Join-Path $testRoot 'world-run'
$null = [IO.Directory]::CreateDirectory($worldRun)
Invoke-MaintenanceDeploy $world $worldRun
if ([IO.File]::ReadAllText((Join-Path $prodGame 'worlds/base/hub/level.dat')) -ne 'one') { throw '地形の配布失敗' }

$sync = $mc.worldPlacementSync.Clone()
$sync.enabled=$true
$sync.apiSettingsPath=Join-Path $testRoot 'mock-sync.json'
Set-Fixture $sync.apiSettingsPath '{"ApiKey":{"Key":"fixture"},"WorldPlacements":{"SyncKey":"fixture"}}'
$transport = {
    param($method,$uri,$headers,$body)
    if ($method -eq 'POST') {
        if ($body.expectedDevRevision -ne '12' -or $body.expectedChannelRevision -ne '5' -or
            $body.expectedDevSha256 -cne ('a'*64) -or $body.expectedChannelSha256 -cne ('b'*64)) { throw '確認した版が送信されていません。' }
        return @{revision=6;placements=@()}
    }
    if ($uri.EndsWith('/dev')) { return @{revision=12;contentSha256='a'*64} }
    return @{revision=5;contentSha256='b'*64}
}
$captured = Invoke-MaintenanceWorldPlacementSync $sync $worldRun $transport -ReadOnly
Assert-WorldPlacementEvidence $captured -Required
foreach ($key in @('placementRevision','placementChannelRevision','placementSha256','placementChannelSha256')) {
    $old = $captured.Clone()
    $old[$key] = if ($key.EndsWith('Revision')) { '1' } else { 'c'*64 }
    Check-Rejected { Invoke-MaintenanceWorldPlacementSync $sync $worldRun $transport -ExpectedPlacement $old } '再作成'
    Check-Rejected { Invoke-MaintenanceWorldPlacementSync $sync $worldRun $transport -ExpectedPlacement $old -ReadOnly } '再作成'
}
Check-Rejected { Invoke-MaintenanceWorldPlacementSync $sync $worldRun { @{revision=12} } -ReadOnly } '配置 API'
$legacyStage = New-ReleaseStage World
Set-Fixture (Join-Path $legacyStage 'payload/world.json') '{"placementRevision":"12","worlds":{}}'
$legacyWorld = Save-ReleaseCandidate World $legacyStage
Check-Rejected { Confirm-ReleaseCandidate World $legacyWorld } '再作成'
. (Join-Path $tool 'deploy/maintenance/WorkflowRunRoot.ps1')
$runName = 'run-20260101T010000Z-' + ('a'*32)
$pendingRoot = Join-Path $testRoot 'pending'
$pendingRun = Join-Path $pendingRoot $runName
$null = [IO.Directory]::CreateDirectory($pendingRun)
Write-MaintenanceJson @{status='Running';relativeRunDirectory=$runName} (Join-Path $pendingRoot 'active-run.json')
$null = Invoke-MaintenanceWorldPlacementSync $sync $pendingRun $transport -ExpectedPlacement $captured -WorldReleaseId $wid
$pendingConfig = @{workflow=@{runRoot=$pendingRoot};releaseWorld=$captured}
$after = Get-PendingPlacementEvidence $pendingConfig $wid
if ($after.placementChannelRevision -cne '6' -or $after.placementChannelSha256 -cne $captured.placementSha256 -or
    $captured.placementChannelRevision -cne '5') { throw '再開時の本番配置照合値が正しくありません。' }
Check-Rejected { Get-PendingPlacementEvidence $pendingConfig ('c'*64) } '中断した配置同期'

$site = Join-Path $testRoot 'web'
$output = Join-Path $testRoot 'web-build'
$note = 'release-notes/2026-02-01-v0.1.0.md'
Set-Fixture (Join-Path $site $note) "status: published"
Check-Rejected { Assert-WebReleaseNotes $site $output } '公開済み'
Set-Fixture (Join-Path $output $note) "status: draft"
Check-Rejected { Assert-WebReleaseNotes $site $output } '公開済み'
Set-Fixture (Join-Path $output $note) "status: published"
Assert-WebReleaseNotes $site $output
Set-Fixture (Join-Path $output 'AstralRecordWeb.dll') 'web'
Set-Fixture (Join-Path $output 'appsettings.json') 'site-setting'
Save-WebRelease $output
$webVersion = Get-ReleaseCandidates Web | Select-Object -First 1
if (!$webVersion.DeployedAtUtc -or $webVersion.ConfirmedAtUtc) { throw 'Web 配布版を記録できません。' }
$null = Confirm-ReleaseCandidate Web $webVersion.ReleaseId
Write-Host '確認済み版の配布、拒否、復旧、設定保持の確認に成功しました。'
