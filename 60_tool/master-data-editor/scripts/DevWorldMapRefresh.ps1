function Get-DevWorldMapConfiguredPath([string]$Root, $Value, [string]$Name) {
    if ($Value -isnot [string] -or [string]::IsNullOrWhiteSpace($Value)) {
        throw "地図更新設定の $Name にパスを指定してください。"
    }
    return Get-MaintenanceAbsolutePath ([IO.Path]::GetFullPath($Value, $Root))
}

function Get-DevWorldMapSource($Settings) {
    $PSNativeCommandUseErrorActionPreference = $false
    $probe = @'
import json
import sys
from pathlib import Path

if sys.version_info < (3, 11):
    raise RuntimeError("Python 3.11 or later is required")
sys.path.insert(0, sys.argv[1])
from continent import load_world_master
import terrain_detail

world, fingerprint = load_world_master(Path(sys.argv[2]), sys.argv[3])
print(json.dumps([world["baseWorldPath"], fingerprint]))
'@
    $result = @(& $Settings.Python -B -c $probe $Settings.PlannerRoot $Settings.Filebase $Settings.WorldId 2>$null)
    if ($LASTEXITCODE -ne 0) {
        throw 'ワールドマスターを読み込めません。対象ワールドと Python 3.11 以上、PyYAML・Pillow・NumPy の設定を確認してください。'
    }
    $source = ($result -join "`n") | ConvertFrom-Json -NoEnumerate
    return @{
        Path = Resolve-MaintenanceChild $Settings.DevRoot $source[0]
        Fingerprint = $source[1]
    }
}

function Assert-DevWorldMapPrerequisites($Settings, [string]$SourceWorld) {
    $PSNativeCommandUseErrorActionPreference = $false
    $version = @(& $Settings.Java -version 2>&1) -join "`n"
    if ($LASTEXITCODE -ne 0 -or $version -notmatch '(?m)^(?:openjdk|java) version "(\d+)' -or [int]$Matches[1] -lt 21) {
        throw '地図更新設定の javaPath に Java 21 以上を指定してください。'
    }
    if (!(Test-Path -LiteralPath (Join-Path $PSHOME 'pwsh.exe') -PathType Leaf)) {
        throw '地図のコピーに必要な PowerShell 7 (pwsh) が見つかりません。'
    }
    if (!(Test-Path -LiteralPath (Join-Path $SourceWorld 'region') -PathType Container) -or
        !(Test-Path -LiteralPath (Join-Path $SourceWorld 'level.dat') -PathType Leaf) -or
        !(Test-Path -LiteralPath (Join-Path $SourceWorld 'session.lock') -PathType Leaf)) {
        throw "Dev に対象ワールドの保存データが見つかりません。$SourceWorld"
    }
    $jars = @(Get-ChildItem -LiteralPath $Settings.DevRoot -File -Filter 'purpur-*.jar')
    $eula = Join-Path $Settings.DevRoot 'eula.txt'
    if ($jars.Count -ne 1 -or !(Test-Path -LiteralPath $eula -PathType Leaf) -or
        (Get-Content -Raw -Encoding UTF8 -LiteralPath $eula) -notmatch '(?m)^eula=true\s*$') {
        throw 'Dev の Purpur JAR または EULA 設定を確認してください。'
    }
    if (Get-NetTCPConnection -LocalPort 25579 -State Listen -ErrorAction SilentlyContinue) {
        throw '地形解析用ポート 25579 が使用中です。解析サーバーを確認してください。'
    }
}

function Get-DevWorldMapRefreshPlan([string]$WorkspaceRoot, $Request) {
    $editorRoot = Join-Path $WorkspaceRoot '60_tool/master-data-editor'
    $toolRoot = Join-Path $WorkspaceRoot '60_tool'
    $configPath = Join-Path $editorRoot 'world-map-refresh.local.json'
    $devDeploymentPath = Join-Path $toolRoot 'deploy/_shared/deploy-dev.local.json'
    $debugDeploymentPath = Join-Path $toolRoot 'deploy/_shared/deploy-debug.local.json'
    $deploymentPath = if (Test-Path -LiteralPath $devDeploymentPath -PathType Leaf) { $devDeploymentPath } else { $debugDeploymentPath }
    $workflowScript = Join-Path $toolRoot 'deploy/maintenance/UpdateWorkflow.ps1'
    $gateScript = Join-Path $toolRoot 'dev/control-gate/Control.Gate.psm1'
    $plannerRoot = Join-Path $toolRoot 'dev/spawner-planner'
    $filebase = Join-Path $WorkspaceRoot '40_filebase'
    $plan = @{
        ConfigPath = $configPath
        DeploymentConfigPath = $deploymentPath
        SecureJson = @($configPath, $deploymentPath)
        TokenPath = $null
        Invoke = $null
        Details = @{
            configurationPath = $configPath
            filebaseSource = $filebase
            workspaceMismatch = $false
            canRun = $false
            warnings = @()
            summary = @('Dev を正常停止して対象ワールドをコピーします。コピー後に Dev を再起動し、隔離したコピーから地図を生成します。')
            paths = @()
            confirmations = @(@{ id='restartDev'; label='Dev の停止と再起動を確認しました。' })
            fingerprint = ''
        }
    }
    try {
        $worldId = $Request.options.worldId
        if ($worldId -isnot [string] -or $worldId -cnotmatch '^[a-z0-9_]{1,128}$' -or
            $worldId -cmatch '^(con|prn|aux|nul|com[0-9]|lpt[0-9])$') {
            throw '有効なワールドを選択してください。'
        }
        . $workflowScript
        $gateModule = Import-Module $gateScript -Force -PassThru
        Assert-MaintenanceNoLinks $configPath
        Assert-MaintenanceNoLinks $deploymentPath
        if (!(Test-Path -LiteralPath $configPath -PathType Leaf)) {
            throw '地図更新設定 world-map-refresh.local.json がありません。'
        }
        if (!(Test-Path -LiteralPath $deploymentPath -PathType Leaf)) {
            throw 'Dev の運用設定 deploy-dev.local.json / deploy-debug.local.json がありません。'
        }
        $config = Read-JobJson $configPath
        $deployment = Read-JobJson $deploymentPath
        Add-JobConfigSecrets $deployment
        if ((Get-ControlGateMode $deployment) -cne 'Managed') {
            throw 'Dev の再起動には既存の Control Managed 設定が必要です。'
        }
        $lifecycle = Get-ControlDevLifecycleConfiguration -Configuration $deployment -RuntimeServerIds @('Dev')
        if (!$lifecycle) { throw 'Dev の運用設定で Control による停止・起動を有効にしてください。' }
        $null = & $gateModule { param($Gate) Assert-ControlGateCli $Gate } $deployment.controlGate
        $migration = ConvertTo-SkillTreeRuntimeConfig $deployment.devWorkflow.migration
        if (!$migration.Enabled -or $migration.ServerIds.Count -ne 1 -or $migration.ServerIds[0] -cne 'Dev') {
            throw 'Dev の再起動確認に必要なランタイム API が設定されていません。'
        }
        $credentials = Get-SkillTreeMigrationCredentials $migration
        Add-JobSecret $credentials.ApiKey
        Add-JobSecret $credentials.MigrationKey
        $pluginRoot = Get-MaintenanceAbsolutePath $deployment.plugin.deployPath
        if ([IO.Path]::GetFileName($pluginRoot) -ine 'plugins') {
            throw 'Dev のプラグイン配布先からサーバーの場所を特定できません。'
        }
        $null = & $gateModule {
            param($Gate, $PluginRoot)
            Resolve-ControlGateResources $Gate @('Dev') @($PluginRoot) 'Stopped'
        } $deployment.controlGate $pluginRoot
        $settings = @{
            WorldId = $worldId
            Python = Get-DevWorldMapConfiguredPath $WorkspaceRoot $config['pythonPath'] 'pythonPath'
            Java = Get-DevWorldMapConfiguredPath $WorkspaceRoot $config['javaPath'] 'javaPath'
            ScannerJar = Get-DevWorldMapConfiguredPath $WorkspaceRoot $config['scannerJar'] 'scannerJar'
            SnapshotRoot = Get-DevWorldMapConfiguredPath $WorkspaceRoot $config['snapshotRoot'] 'snapshotRoot'
            Cache = Get-MaintenanceAbsolutePath $Request['spawnerPlanningDataDirectory']
            PlannerRoot = $plannerRoot
            Filebase = $filebase
            DevRoot = [IO.Path]::GetDirectoryName($pluginRoot)
            PluginRoot = $pluginRoot
            DeployLock = Join-Path $toolRoot 'deploy/_shared/dev-workflow.lock'
            Deployment = $deployment
            Lifecycle = $lifecycle
            GateScript = $gateScript
            WorkflowScript = $workflowScript
            Migration = $migration
            Headers = @{ 'X-Api-Key'=$credentials.ApiKey; 'X-SkillTree-Migration-Key'=$credentials.MigrationKey }
        }
        foreach ($file in @($settings.Python, $settings.Java, $settings.ScannerJar)) {
            if (!(Test-Path -LiteralPath $file -PathType Leaf)) { throw "地図更新に必要なファイルがありません。$file" }
        }
        if ((Test-MaintenanceOverlap $settings.DevRoot $settings.SnapshotRoot) -or
            (Test-MaintenanceOverlap $settings.DevRoot $settings.Cache) -or
            (Test-MaintenanceOverlap $settings.Cache $settings.SnapshotRoot)) {
            throw 'Dev、スナップショット先、地図データの保存先に重複があります。'
        }
        $cacheWorld = Join-Path $settings.Cache "worlds/$worldId"
        foreach ($directory in @($settings.SnapshotRoot, $settings.Cache, $cacheWorld)) {
            Assert-MaintenanceNoLinks $directory
            if (Test-Path -LiteralPath $directory -PathType Leaf) { throw "ディレクトリを指定してください。$directory" }
        }
        $source = Get-DevWorldMapSource $settings
        Assert-DevWorldMapPrerequisites $settings $source.Path
        $settings.SourceWorld = $source.Path
        $fingerprintFiles = @(
            $configPath, $deploymentPath, $PSCommandPath, $gateScript, $workflowScript
            (Join-Path $toolRoot 'dev/control-gate/Control.DevLifecycle.ps1')
            (Join-Path $plannerRoot 'refresh_world_map.py')
            (Join-Path $plannerRoot 'prepare-server.ps1')
            (Join-Path $plannerRoot 'continent.py')
            (Join-Path $plannerRoot 'terrain_detail.py')
            (Join-Path $plannerRoot 'scanner/src/main/resources/config.yml')
            $settings.ScannerJar
        )
        if ($worldId -ceq 'eriva_supercontinent') {
            $fingerprintFiles += Join-Path $plannerRoot 'policies/eriva-westroad.json'
        }
        $digests = foreach ($file in $fingerprintFiles) { (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash }
        $descriptor = (@($worldId, $deploymentPath, $settings.Cache, $source.Path, $source.Fingerprint) + $digests) -join [char]10
        $plan.Details.fingerprint = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes($descriptor)))
        $plan.Details.paths = @(@{label='ワールド地図';source=$source.Path;destination=$cacheWorld})
        $plan.Details.canRun = $true
        $plan.Invoke = $settings
    } catch {
        $plan.Details.warnings = @(Protect-JobText $_.Exception.Message)
    }
    return $plan
}

function Invoke-DevWorldMapPython($Settings, [string]$Command, [string]$Snapshot, [string[]]$Arguments) {
    $PSNativeCommandUseErrorActionPreference = $false
    $previousPath = $env:PATH
    try {
        # The desktop bootstrap can find PowerShell 7 via local settings even if it is absent from PATH.
        $env:PATH = $PSHOME + [IO.Path]::PathSeparator + $previousPath
        & $Settings.Python -X utf8 -B (Join-Path $Settings.PlannerRoot 'refresh_world_map.py') $Command `
            --world-id $Settings.WorldId --filebase $Settings.Filebase --snapshot-root $Snapshot @Arguments
        if ($LASTEXITCODE -ne 0) { throw "地図更新の $Command が失敗しました（終了コード $LASTEXITCODE）。" }
    } finally { $env:PATH = $previousPath }
}

function Wait-DevWorldMapRuntime($Settings, [DateTimeOffset]$RequestedAt) {
    $migration = $Settings.Migration
    $http = {
        param($Method, $Uri, $Headers, $Body, $StartupPollDeadlineUtc)
        Invoke-UpdateWorkflowHttp -Method $Method -Uri $Uri -Headers $Headers -Body $Body `
            -ApiBaseUrl $migration.BaseUrl -AllowPrivateApiInsecureTls:$migration.AllowPrivateApiInsecureTls `
            -StartupPollDeadlineUtc $StartupPollDeadlineUtc
    }
    $null = Wait-UpdateWorkflowRuntimes -Migration $migration -BaselineRuntimes @{} -Invoker $http `
        -Headers $Settings.Headers -TimeoutSeconds $Settings.Lifecycle.StartTimeoutSeconds `
        -PollIntervalSeconds $Settings.Lifecycle.PollIntervalSeconds -MinimumServerStartedAtUtc $RequestedAt -RetryTransientReads
}

function Invoke-DevWorldMapLifecycle($Gate, $Lifecycle, [string]$RunDirectory, [string]$Kind) {
    try {
        Invoke-ControlDevLifecycle -Context $Gate -Settings $Lifecycle -RunDirectory $RunDirectory -Kind $Kind
    } catch {
        # The Control helper persists the operation identity before dispatch. Reentering
        # the same run can reconcile an unknown response without issuing a new operation.
        $journal = Join-Path $RunDirectory ("control-dev-{0}.json" -f $Kind.ToLowerInvariant())
        if (Test-Path -LiteralPath $journal) {
            $record = Get-Content -Raw -Encoding UTF8 -LiteralPath $journal | ConvertFrom-Json -AsHashtable
            if ($record['status'] -cnotin @('Pending', 'Prepared', 'Queued', 'Accepted', 'Running', 'Dispatched', 'Succeeded', 'AlreadyStopped')) {
                throw
            }
        }
        $action = if ($Kind -ceq 'Stop') { '停止' } else { '起動' }
        Write-Host "Dev の${action}結果を確認できませんでした。同じ Control 操作をもう一度確認します。"
        Start-Sleep -Seconds $Lifecycle.PollIntervalSeconds
        Invoke-ControlDevLifecycle -Context $Gate -Settings $Lifecycle -RunDirectory $RunDirectory -Kind $Kind
    }
}

function Copy-DevWorldMapSource($Settings, [string]$RunDirectory, [string]$Snapshot) {
    $gate = Enter-ControlGate -Configuration $Settings.Deployment -Operation '02' -RuntimeServerIds @('Dev') `
        -AffectedPaths @($Settings.PluginRoot) -RequiredState 'Stopped' -RunReference $RunDirectory `
        -InitialStep 'StopForDeploy' -DevLifecycleServerId $Settings.Lifecycle.ServerId
    if (!$gate.Owner) { throw '地図更新専用の Control 予約を取得してください。' }
    try {
        Write-MaintenanceJson @{
            schemaVersion=1; workflowId=$gate.WorkflowId; reservationId=$gate.ReservationId; adapterId=$gate.AdapterId
        } (Join-Path $RunDirectory 'control-gate-run.json')
    } catch {
        Complete-ControlGate $gate $RunDirectory -Outcome 'Failed'
        throw
    }
    $stopConfirmed = $false
    $sourceCaptured = $false
    try {
        Write-Host 'Control で Dev を正常停止しています。'
        Invoke-DevWorldMapLifecycle $gate $Settings.Lifecycle $RunDirectory 'Stop'
        $stopConfirmed = $true
        Assert-ControlGateStep $gate 'Deploy'
        Write-Host 'Dev のワールドを隔離先へコピーしています。'
        Invoke-DevWorldMapPython $Settings 'capture' $Snapshot @(
            '--dev-server', $Settings.DevRoot, '--source-world', $Settings.SourceWorld, '--scanner-jar', $Settings.ScannerJar
        )
        $sourceCaptured = $true
    } catch {
        Write-Host $_.Exception.Message
        throw
    } finally {
        try {
            # Revalidate the stopped state before advancing a Stop whose result was unknown.
            if (!$stopConfirmed) { Assert-ControlGateStep $gate 'Deploy' }
            Assert-ControlGateStep $gate 'WaitForStartup'
            Write-Host 'Control で Dev を起動しています。'
            $requestedAt = [DateTimeOffset]::UtcNow
            Invoke-DevWorldMapLifecycle $gate $Settings.Lifecycle $RunDirectory 'Start'
            Assert-ControlGateStep $gate 'Publish'
        } catch {
            Write-Host "Dev の再起動を確認できません。Control の操作履歴と予約を確認してください。記録 $RunDirectory"
            throw
        }
        $outcome = 'Failed'
        try {
            Write-Host 'Dev の起動完了を確認しています。'
            Wait-DevWorldMapRuntime $Settings $requestedAt
            if ($sourceCaptured) { $outcome = 'Succeeded' }
            Write-Host 'Dev の起動を確認しました。'
        } finally {
            # The process is running under the confirmed new session. Do not retain the
            # Dev reservation when the isolated copy or the runtime API check fails.
            try { Complete-ControlGate $gate $RunDirectory -Outcome $outcome }
            catch {
                Write-Host "Control の予約解放を確認できません。記録 $RunDirectory"
                throw
            }
        }
    }
}

function Invoke-DevWorldMapRefresh($Settings, [string]$RunDirectory) {
    . $Settings.WorkflowScript
    Import-Module $Settings.GateScript -Force
    $snapshot = Join-Path $Settings.SnapshotRoot ("{0}-{1}" -f $Settings.WorldId, [IO.Path]::GetFileName($RunDirectory))
    $null = [IO.Directory]::CreateDirectory($Settings.Cache)
    $cacheLockPath = Join-Path $Settings.Cache '.world-map-refresh.lock'
    Assert-MaintenanceNoLinks $cacheLockPath
    try { $cacheLock = [IO.File]::Open($cacheLockPath, 'OpenOrCreate', 'ReadWrite', 'None') }
    catch [IO.IOException] { throw '同じ保存先で地図を更新中です。完了後に実行してください。' }
    try {
        Assert-MaintenanceNoLinks $Settings.DeployLock
        try { $deployLock = [IO.File]::Open($Settings.DeployLock, 'OpenOrCreate', 'ReadWrite', 'None') }
        catch [IO.IOException] { throw '別の Dev 運用ツールが実行中です。完了後に実行してください。' }
        try {
            Assert-MaintenanceNoLinks $snapshot
            if (Test-Path -LiteralPath $snapshot) { throw 'この実行のスナップショット先が既に存在します。' }
            $null = [IO.Directory]::CreateDirectory($snapshot)
            Copy-DevWorldMapSource $Settings $RunDirectory $snapshot
        }
        finally { $deployLock.Dispose() }
        Write-Host '隔離先で地形を解析し、エディタの地図を更新しています。'
        Invoke-DevWorldMapPython $Settings 'publish' $snapshot @('--cache-root', $Settings.Cache, '--java', $Settings.Java)
        Write-Host '地図の更新が完了しました。'
    } finally {
        $cacheLock.Dispose()
    }
}
