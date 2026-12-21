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
from anvil import resolve_world_dir
from continent import load_world_master
import terrain_detail

world, fingerprint = load_world_master(Path(sys.argv[2]), sys.argv[3])
source = resolve_world_dir(Path(sys.argv[4]), world.get("baseWorldPath"), sys.argv[3])
print(json.dumps([str(source), fingerprint]))
'@
    $result = @(& $Settings.Python -X utf8 -B -c $probe $Settings.PlannerRoot $Settings.Filebase $Settings.WorldId $Settings.DevRoot 2>&1)
    if ($LASTEXITCODE -ne 0) {
        $detail = ($result | Select-Object -Last 1) -as [string]
        if ($detail -and $detail -match 'World .+ was not found') {
            throw "Minestom Dev に対象ワールドの保存データが見つかりません。$detail"
        }
        throw 'ワールドマスターまたは Minestom Dev のワールドを読み込めません。対象ワールドと Python 3.11 以上、PyYAML・Pillow・NumPy の設定を確認してください。'
    }
    $stdoutLines = @($result | Where-Object { $_ -isnot [Management.Automation.ErrorRecord] })
    $source = ($stdoutLines -join "`n") | ConvertFrom-Json -NoEnumerate
    return @{
        Path = Get-MaintenanceAbsolutePath $source[0]
        Fingerprint = $source[1]
    }
}

function Get-DevWorldMapRefreshPlan([string]$WorkspaceRoot, $Request) {
    $editorRoot = Join-Path $WorkspaceRoot '60_tool/master-data-editor'
    $toolRoot = Join-Path $WorkspaceRoot '60_tool'
    $configPath = Join-Path $editorRoot 'world-map-refresh.local.json'
    $workflowScript = Join-Path $toolRoot 'deploy/maintenance/UpdateWorkflow.ps1'
    $minestomModule = Join-Path $toolRoot 'deploy/minestom-dev/MinestomDeployment.psm1'
    $plannerRoot = Join-Path $toolRoot 'dev/spawner-planner'
    $filebase = Join-Path $WorkspaceRoot '40_filebase'
    $plan = @{
        ConfigPath = $configPath
        DeploymentConfigPath = $null
        SecureJson = @($configPath)
        TokenPath = $null
        Invoke = $null
        Details = @{
            configurationPath = $configPath
            filebaseSource = $filebase
            workspaceMismatch = $false
            canRun = $false
            warnings = @()
            summary = @('Minestom Dev を一時停止して対象ワールドをコピーします。コピー後に Dev を再起動し、隔離したコピーから地図を生成します。')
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
        if ($env:COMPUTERNAME -ine 'DEV-01') {
            throw 'Dev の地図更新は DEV-01 で実行してください。'
        }
        . $workflowScript
        Assert-MaintenanceNoLinks $configPath
        if (!(Test-Path -LiteralPath $configPath -PathType Leaf)) {
            throw '地図更新設定 world-map-refresh.local.json がありません。'
        }
        $config = Read-JobJson $configPath
        $devRootRaw = if ($config['devServerRoot'] -is [string] -and ![string]::IsNullOrWhiteSpace($config['devServerRoot'])) {
            $config['devServerRoot']
        } else {
            'C:\server\AstralRecord-Dev\10_Dev'
        }
        $settings = @{
            WorldId = $worldId
            Python = Get-DevWorldMapConfiguredPath $WorkspaceRoot $config['pythonPath'] 'pythonPath'
            SnapshotRoot = Get-DevWorldMapConfiguredPath $WorkspaceRoot $config['snapshotRoot'] 'snapshotRoot'
            DevRoot = Get-DevWorldMapConfiguredPath $WorkspaceRoot $devRootRaw 'devServerRoot'
            Cache = Get-MaintenanceAbsolutePath $Request['spawnerPlanningDataDirectory']
            PlannerRoot = $plannerRoot
            Filebase = $filebase
            WorkflowScript = $workflowScript
            MinestomModule = $minestomModule
        }
        if (!(Test-Path -LiteralPath $settings.Python -PathType Leaf)) {
            throw "地図更新に必要な Python が見つかりません。$($settings.Python)"
        }
        if ([IO.Path]::GetFullPath($settings.DevRoot).TrimEnd('\') -ine 'C:\server\AstralRecord-Dev\10_Dev') {
            throw 'Dev の地図更新は DEV-01 上の C:\server\AstralRecord-Dev\10_Dev に限定しています。'
        }
        if (!(Test-Path -LiteralPath (Join-Path $settings.DevRoot 'Start-Minestom.ps1') -PathType Leaf)) {
            throw "Minestom Dev サーバー（Start-Minestom.ps1）が見つかりません。$($settings.DevRoot)"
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
        $settings.SourceWorld = $source.Path
        $fingerprintFiles = @(
            $configPath, $PSCommandPath, $workflowScript, $minestomModule
            (Join-Path $plannerRoot 'refresh_world_map.py')
            (Join-Path $plannerRoot 'anvil.py')
            (Join-Path $plannerRoot 'block_properties.json')
            (Join-Path $plannerRoot 'continent.py')
            (Join-Path $plannerRoot 'terrain_detail.py')
        )
        if ($worldId -ceq 'eriva_supercontinent') {
            $fingerprintFiles += Join-Path $plannerRoot 'policies/eriva-westroad.json'
        }
        $digests = foreach ($file in $fingerprintFiles) { (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash }
        $descriptor = (@($worldId, $settings.DevRoot, $settings.Cache, $source.Path, $source.Fingerprint) + $digests) -join [char]10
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
    & $Settings.Python -X utf8 -B (Join-Path $Settings.PlannerRoot 'refresh_world_map.py') $Command `
        --world-id $Settings.WorldId --filebase $Settings.Filebase --snapshot-root $Snapshot @Arguments
    if ($LASTEXITCODE -ne 0) { throw "地図更新の $Command が失敗しました（終了コード $LASTEXITCODE）。" }
}

function Copy-DevWorldMapSource($Settings, [string]$Snapshot) {
    Import-Module $Settings.MinestomModule -Force
    $mutex = [Threading.Mutex]::new($false, 'Global\AstralRecord.Minestom.Dev.Deployment')
    $acquired = $false
    try {
        try {
            $acquired = $mutex.WaitOne(0)
        } catch [Threading.AbandonedMutexException] {
            $acquired = $true
        }
        if (!$acquired) {
            throw '別の Minestom Dev 運用ツールが実行中です。完了後に実行してください。'
        }
        Assert-MinestomDevUnoccupied
        Write-Host 'Minestom Dev を安全に停止しています。'
        $wasRunning = Stop-MinestomDevSafely -Target $Settings.DevRoot
        if ($wasRunning) {
            Write-Host 'Minestom Dev の停止を確認しました。'
        } else {
            Write-Host 'Minestom Dev はすでに停止していました。'
        }
        try {
            Write-Host 'Minestom Dev のワールドを隔離先へコピーしています。'
            Invoke-DevWorldMapPython $Settings 'capture' $Snapshot @(
                '--dev-server', $Settings.DevRoot, '--source-world', $Settings.SourceWorld
            )
        } finally {
            if ($wasRunning) {
                Write-Host 'Minestom Dev を再起動しています。'
                $null = Start-MinestomDevChecked -Target $Settings.DevRoot -RequireSaveSession
                Write-Host 'Minestom Dev の起動を確認しました。'
            }
        }
    } finally {
        if ($acquired) { $mutex.ReleaseMutex() }
        $mutex.Dispose()
    }
}

function Invoke-DevWorldMapRefresh($Settings, [string]$RunDirectory) {
    . $Settings.WorkflowScript
    $snapshot = Join-Path $Settings.SnapshotRoot ("{0}-{1}" -f $Settings.WorldId, [IO.Path]::GetFileName($RunDirectory))
    $null = [IO.Directory]::CreateDirectory($Settings.Cache)
    $cacheLockPath = Join-Path $Settings.Cache '.world-map-refresh.lock'
    Assert-MaintenanceNoLinks $cacheLockPath
    try { $cacheLock = [IO.File]::Open($cacheLockPath, 'OpenOrCreate', 'ReadWrite', 'None') }
    catch [IO.IOException] { throw '同じ保存先で地図を更新中です。完了後に実行してください。' }
    try {
        Assert-MaintenanceNoLinks $snapshot
        if (Test-Path -LiteralPath $snapshot) { throw 'この実行のスナップショット先が既に存在します。' }
        $null = [IO.Directory]::CreateDirectory($snapshot)
        Copy-DevWorldMapSource $Settings $snapshot
        Write-Host '隔離先で地形を解析し、エディタの地図を更新しています。'
        Invoke-DevWorldMapPython $Settings 'publish' $snapshot @('--cache-root', $Settings.Cache)
        Write-Host '地図の更新が完了しました。'
    } finally {
        $cacheLock.Dispose()
    }
}
