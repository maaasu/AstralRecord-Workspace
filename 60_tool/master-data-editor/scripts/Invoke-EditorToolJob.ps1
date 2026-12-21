#requires -Version 7.0
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidateSet('Plan','Run','MaintenanceOptions','Releases','ConfirmRelease','CaptureWorld')][string]$Mode,
    [Parameter(Mandatory)][string]$JobDirectory,
    [Parameter(Mandatory)][string]$WorkspaceRoot
)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$workspace = [IO.Path]::GetFullPath($WorkspaceRoot)
$toolRoot = Join-Path $workspace '60_tool'
$releaseScript = Join-Path $toolRoot 'deploy/_shared/ReleaseArtifacts.ps1'
$editorJobContext = @{
    Mode = $Mode
    Directory = $null
    StatePath = $null
    Encoding = [Text.UTF8Encoding]::new($false)
    Secrets = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    Run = $null
    Log = $null
}
$toolLock = $null

function Write-JobJson($Value, [string]$Path) {
    $temporary = "$Path.$([Guid]::NewGuid().ToString('N')).tmp"
    try {
        $bytes = $editorJobContext.Encoding.GetBytes((ConvertTo-Json -InputObject $Value -Depth 20 -Compress))
        $stream = [IO.File]::Open($temporary, 'CreateNew', 'Write', 'None')
        try {
            $stream.Write($bytes, 0, $bytes.Length)
            $stream.Flush($true)
        } finally { $stream.Dispose() }
        [IO.File]::Move($temporary, $Path, $true)
    } finally { [IO.File]::Delete($temporary) }
}

function Read-JobJson([string]$Path) {
    # JSON parser errors can contain part of a secret-bearing setting.
    try { return Get-Content -Raw -Encoding UTF8 -LiteralPath $Path | ConvertFrom-Json -AsHashtable }
    catch { throw "JSON 設定を読み取れません: $Path" }
}

function Add-JobSecret($Value) {
    if ($Value -is [string] -and ![string]::IsNullOrWhiteSpace($Value)) {
        foreach ($part in ($Value -split '\r?\n')) {
            if (![string]::IsNullOrWhiteSpace($part)) { $null = $editorJobContext.Secrets.Add($part.Trim()) }
        }
    }
}

function Add-JobConfigSecrets($Value, [bool]$Sensitive = $false) {
    if ($Value -is [Collections.IDictionary]) {
        foreach ($name in $Value.Keys) {
            $sensitiveName = $name -match '(?i)(password|passwd|secret|token|credential|connectionstring|api.?key|migration.?key|sync.?key|write.?key|^key$)'
            $reference = $name -match '(?i)(path|file|filename|variable|environment|name)$'
            Add-JobConfigSecrets $Value[$name] ($Sensitive -or ($sensitiveName -and !$reference))
        }
    } elseif ($Value -is [array]) {
        foreach ($part in $Value) { Add-JobConfigSecrets $part $Sensitive }
    } elseif ($Sensitive) {
        Add-JobSecret $Value
    }
}

function Protect-JobText([string]$Text) {
    foreach ($secret in $editorJobContext.Secrets) {
        $Text = $Text.Replace($secret, '[伏字]', [StringComparison]::Ordinal)
        $encoded = [Uri]::EscapeDataString($secret)
        if ($encoded -cne $secret) { $Text = $Text.Replace($encoded, '[伏字]', [StringComparison]::OrdinalIgnoreCase) }
    }
    $Text = $Text -replace '\x1B\[[0-?]*[ -/]*[@-~]', ''
    $Text = $Text -replace '[\x00-\x08\x0B-\x0C\x0E-\x1F\x7F]', ''
    $Text = $Text -replace '(?i)(https?://)[^/\s@]+@', '$1[伏字]@'
    $Text = $Text -replace '(?i)\b(authorization|x-api-key|x-world-placement-key|password|passwd|access.token|client.secret|connectionstrings?|migrationkey|synckey|writekey)(["'' ]*[:=]).*', '$1$2 [伏字]'
    return $Text
}

function Add-JobLog([string]$Text, [string]$Stream = 'output') {
    if (!$editorJobContext.Log) { return }
    foreach ($line in ((Protect-JobText $Text) -split '\r?\n')) {
        if ($line.Length -gt 12000) { $line = $line.Substring(0, 12000) + ' …' }
        $entry = @{sequence=$editorJobContext.Log.Position + 1; stream=$Stream; text=$line}
        $bytes = $editorJobContext.Encoding.GetBytes(($entry | ConvertTo-Json -Compress) + [char]10)
        $editorJobContext.Log.Write($bytes, 0, $bytes.Length)
        $editorJobContext.Log.Flush()
    }
}

function Add-JobOutput($Item) {
    if ($Item -is [Management.Automation.ErrorRecord]) {
        Add-JobLog $Item.Exception.Message 'error'
    } elseif ($null -ne $Item) {
        Add-JobLog ([string]$Item)
    }
}

function Get-JobMaintenanceConfiguration([string]$ConfigPath) {
    Assert-MaintenanceNoLinks $ConfigPath
    if (!(Test-Path -LiteralPath $ConfigPath -PathType Leaf)) {
        throw '60_tool/deploy/maintenance/maintenance.example.json を maintenance.local.json にコピーし、実行対象を設定してください。'
    }
    try { $configuration = Read-MaintenanceConfiguration -ConfigPath $ConfigPath }
    catch { throw 'メンテナンス配布の設定を読み取れません。maintenance.local.json を確認してください。' }
    Add-JobConfigSecrets $configuration.config
    return $configuration
}

function Get-JobSavedMaintenanceSelection([string]$RunDirectory, $Configuration) {
    try {
        $saved = Get-MaintenanceDeploymentSelectionRecord -RunDirectory $RunDirectory -ConfigurationDigest $Configuration.digest
        if ($saved -and $null -ne $saved.distributionIds) {
            $null = Get-MaintenanceSelectedConfig $Configuration.config -DistributionIds $saved.distributionIds
        }
        return $saved
    } catch {
        throw '前回の配布対象を確認できません。配布設定と未完了の実行記録を確認してください。'
    }
}

function Get-JobMaintenanceOptions {
    . (Join-Path $toolRoot 'deploy/maintenance/Distribution.ps1')
    . (Join-Path $toolRoot 'deploy/maintenance/SkillTreeMigration.ps1')
    . (Join-Path $toolRoot 'deploy/maintenance/WorldPlacementSync.ps1')
    . (Join-Path $toolRoot 'deploy/maintenance/DeploymentSelection.ps1')
    . (Join-Path $toolRoot 'deploy/maintenance/WorkflowRunRoot.ps1')
    $configPath = Join-Path $toolRoot 'deploy/maintenance/maintenance.local.json'
    $configuration = Get-JobMaintenanceConfiguration $configPath
    $options = @(Get-MaintenanceDistributionOptions -Config $configuration.config | ForEach-Object {
        @{
            id=$_.id; kind=$_.kind; label=(Protect-JobText $_.label)
            source=(Protect-JobText $_.source); destination=(Protect-JobText $_.destination)
        }
    })
    $defaultSeed = [bool]($configuration.config['workflow'] -is [Collections.IDictionary] -and $configuration.config['workflow']['seedMasterData'] -eq $true)
    $result = @{
        configurationDigest=$configuration.digest
        options=$options
        defaultSeedMasterData=$defaultSeed
    }
    $runRoot = Resolve-MaintenanceWorkflowRunRoot -ToolRoot $toolRoot -ConfigPath $configPath `
        -ConfiguredRunRoot $configuration.config['workflow']?['runRoot']
    $pending = Get-PendingUpdateRun -RunRoot $runRoot
    if ($pending) {
        $saved = Get-JobSavedMaintenanceSelection $pending.Directory $configuration
        if ($saved -and $null -ne $saved.distributionIds) {
            $result.savedSelection = @($saved.distributionIds)
            $result.savedSeedMasterData = $saved.seedMasterData
            $result.savedWorkflowMode = $saved.workflowMode
        }
    }
    return $result
}

function Get-JobInputDigest([string]$Text) {
    return [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($editorJobContext.Encoding.GetBytes($Text)))
}

function Get-RequiredJobPlan($Options) {
    $scriptFiles = @($PSCommandPath, (Join-Path $toolRoot 'invoke-powershell7.ps1'))
    $settingsFiles = @((Join-Path $toolRoot 'powershell7.local.json'), (Join-Path $toolRoot 'build-tools.local.json'))
    $paths = [Collections.Generic.List[object]]::new()
    $confirmations = [Collections.Generic.List[object]]::new()
    $summary = [Collections.Generic.List[string]]::new()
    $warnings = [Collections.Generic.List[string]]::new()
    $configPath = $null
    $filebaseSource = $null
    $mismatch = $false
    $canRun = $true
    $invoke = @{}
    $secureJson = @()
    $tokenPath = $null
    $maintenanceDigest = $null
    $requiredWebSettings = $null
    $followUpEntry = $null
    $followUpToolId = $null

    if ($Options['toolId'] -cin @('minestom','api-resourcepack-dev','03','05','16')) { $scriptFiles += $releaseScript }
    if ($Options['toolId'] -ceq 'minestom') {
        if ($Options['minestomUpdateMode'] -cin @('Update','KeepStopped')) {
            if ($Options['skipCompanionSync']) {
                $invoke.SkipCompanionSync = $true
                $summary.Add('Dev API とリソースパックの自動同期は省略します。')
            } else {
                $summary.Add('差分がある場合はゲーム更新前に Dev API やパックも更新します。')
                $settingsFiles += Join-Path $toolRoot 'deploy/_shared/deploy-dev.local.json'
            }
        }
        $entry = Join-Path $toolRoot 'deploy/minestom-dev/Update-MinestomDev.ps1'
        $scriptFiles += (Join-Path $toolRoot 'deploy/minestom-dev/Deploy-MinestomDev.ps1'),
            (Join-Path $toolRoot 'deploy/minestom-dev/MinestomDeployment.psm1')
        switch -CaseSensitive ($Options['minestomUpdateMode']) {
            'Update' { $summary.Add('ビルドとテストの後に配布し、Dev を起動または再起動します。') }
            'KeepStopped' {
                $invoke.KeepStopped = $true
                $summary.Add('配布前に停止中なら停止を維持し、無人で稼働中なら再起動します。')
            }
            'BuildOnly' {
                $invoke.BuildOnly = $true
                $summary.Add('選択中のワークスペースでビルドとテストを実行します。')
            }
            'RecoverOnly' {
                $invoke.RecoverOnly = $true
                $summary.Add('中断した Dev 配布を既存の配布記録から復旧します。')
            }
            default { throw 'Minestom Dev の実行方法を選択してください。' }
        }
        if (-not $invoke.BuildOnly -and $env:COMPUTERNAME -ine 'DEV-01') {
            $canRun = $false
            $warnings.Add('Dev の配布・復旧は DEV-01 で実行してください。')
        }
    } elseif ($Options['toolId'] -ceq '02') {
        $entry = Join-Path $toolRoot 'deploy/minestom-hotswap/HotSwap-MinestomDev.ps1'
        $scriptFiles += Join-Path $toolRoot 'deploy/minestom-dev/MinestomDeployment.psm1'
        $summary.Add('ビルドとテストの後、起動中の Dev JVM で互換性のあるメソッド本体を差し替えます。')
        if ($env:COMPUTERNAME -ine 'DEV-01') {
            $canRun = $false
            $warnings.Add('Dev のホットスワップは DEV-01 で実行してください。')
        }
    } elseif ($Options['toolId'] -cin @('05','api-resourcepack-dev')) {
        $devApi = $Options['toolId'] -ceq 'api-resourcepack-dev'
        $entry = Join-Path $toolRoot 'deploy/api-resourcepack/Deploy-ApiResourcePack.ps1'
        if (!(Test-Path -LiteralPath $entry -PathType Leaf)) { throw "既存ツールの起動ファイルがありません: $entry" }
        $invoke.Environment = if ($devApi) { 'dev' } else { 'prod' }
        if (!$devApi) {
            if ($Options['runMinestomAfter05'] -or $Options['apiReleaseId'] -cnotmatch '^[a-f0-9]{64}$') { throw '本番用に動作確認済みの API 版を選択してください。' }
            $invoke.ReleaseId = $Options['apiReleaseId']
        }
        $deployment = & $entry @invoke -Plan
        $configPath = $deployment.ConfigPath
        $invoke.ConfigPath = $configPath
        $scriptFiles += @($deployment.ScriptFiles)
        $settingsFiles += @($deployment.SettingsFiles)
        $secureJson = @($configPath, (Join-Path $deployment.DeployPath 'appsettings.json')) +
            @($deployment.SettingsFiles | Where-Object { [IO.Path]::GetExtension($_) -ieq '.json' }) |
            Sort-Object -Unique
        if ($devApi) {
            $paths.Add(@{label='Dev API ビルド';source=$deployment.ProjectPath;destination=$deployment.BuildOutputPath})
            $paths.Add(@{label='Dev API 配置';source=$deployment.BuildOutputPath;destination=$deployment.DeployPath})
            foreach ($source in $deployment.ResourcePackPaths) {
                $paths.Add(@{label='パック生成の入力';source=$source;destination=(Join-Path $deployment.DeployPath 'resource-packs')})
            }
            $summary.Add('Dev API と Java・Bedrock のパックをビルドして配布し、リリース候補を保存します。')
            $warnings.Add('配布中は Dev API が一時停止します。マスタは別途「マスタ反映」で更新してください。')
            $confirmations.Add(@{id='deploy';label='Dev API と両パックの配布先、DB 設定と Dev API の一時停止の影響を確認した。'})
        } else {
            $summary.Add("Prod API・両パックの版 $($invoke.ReleaseId)")
            $paths.Add(@{label='Prod API と両パック';source=$deployment.ReleasePath;destination=$deployment.DeployPath})
            $summary.Add('保存した確認済みの版を再ビルドせずに本番へ反映します。')
            $warnings.Add('配置中は本番 API が一時停止します。管理・公開 Web や利用中のサービスに影響します。')
            $confirmations.Add(@{id='deploy';label='Prod の選択版、配布先、DB 移行、API 一時停止への影響を確認した。'})
        }
        if ($devApi -and $Options['runMinestomAfter05'] -eq $true) {
            $minestomEntry = Join-Path $toolRoot 'deploy/minestom-dev/Update-MinestomDev.ps1'
            if (!(Test-Path -LiteralPath $minestomEntry -PathType Leaf)) { throw "既存ツールの起動ファイルがありません: $minestomEntry" }
            $followUpEntry = $minestomEntry
            $followUpToolId = 'minestom'
            $scriptFiles += $minestomEntry,
                (Join-Path $toolRoot 'deploy/minestom-dev/Deploy-MinestomDev.ps1'),
                (Join-Path $toolRoot 'deploy/minestom-dev/MinestomDeployment.psm1')
            $summary.Add('Dev API・パックの配布成功後、再同期を省略して Minestom Dev 更新（ビルド・テスト・配布・起動/再起動）を自動実行します。')
            $warnings.Add('Dev の Java パックが固定 URL／SHA-1 方式の場合は、設定の参照先も更新してください。')
            $confirmations.Add(@{id='minestomAfter05';label='Dev API・パックの配布成功後に Dev を停止・配布・再起動すること（無人・DEV-01 での実行）を確認した。'})
            if ($env:COMPUTERNAME -ine 'DEV-01') {
                $canRun = $false
                $warnings.Add('Dev の配布・復旧は DEV-01 で実行してください。')
            }
        } elseif ($devApi) {
            $warnings.Add('Dev がマニフェスト方式なら、配布後のゲーム再起動で新しいパックを読み込みます。固定 URL／SHA-1 方式では設定も更新してください。')
        }
    } elseif ($Options['toolId'] -ceq '06') {
        $entry = Join-Path $toolRoot 'deploy/web/Deploy-Web.ps1'
        if (!(Test-Path -LiteralPath $entry -PathType Leaf)) { throw "既存ツールの起動ファイルがありません: $entry" }
        if ($Options['webMode'] -cnotin @('BuildOnly', 'Deploy')) { throw 'Web サイトの実行方法を選択してください。' }
        if ($Options['webMode'] -ceq 'BuildOnly') { $invoke.BuildOnly = $true }
        $deployment = & $entry @invoke -Plan
        $configPath = $deployment.ConfigPath
        $invoke.ConfigPath = $configPath
        $scriptFiles += @($deployment.ScriptFiles)
        $settingsFiles += @($deployment.SettingsFiles)
        $secureJson = @($configPath) + @($deployment.SettingsFiles | Where-Object { [IO.Path]::GetExtension($_) -ieq '.json' }) |
            Sort-Object -Unique
        $paths.Add(@{label='Web ビルド';source=$deployment.ProjectPath;destination=$deployment.BuildOutputPath})
        $summary.Add('AstralRecord Web の Release 成果物を生成します。')
        if ($invoke.BuildOnly) {
            $confirmations.Add(@{id='build';label='ビルド元と成果物の出力先を確認した。'})
        } else {
            $requiredWebSettings = Join-Path $deployment.DeployPath 'appsettings.json'
            $paths.Add(@{label='Web 配布';source=$deployment.BuildOutputPath;destination=$deployment.DeployPath})
            $summary.Add('ビルドが成功したら、設定された Web サイトへ成果物を配布します。')
            $warnings.Add('配布中は対象の Web サイトが一時停止します。')
            $confirmations.Add(@{id='deploy';label='配布先と対象サイトの一時停止による影響を確認した。'})
        }
    } elseif ($Options['toolId'] -ceq '12') {
        $entry = Join-Path $toolRoot 'deploy/network-plugins/build-network-plugins.ps1'
        if (!(Test-Path -LiteralPath $entry -PathType Leaf)) { throw "既存ツールの起動ファイルがありません: $entry" }
        $networkMode = if ($Options['networkMode']) { [string]$Options['networkMode'] } else { 'BuildOnly' }
        if ($networkMode -cnotin @('BuildOnly', 'Deploy')) { throw 'ネットワークビルドの実行方法を選択してください。' }
        $isDeploy = $networkMode -ceq 'Deploy'
        $planArgs = @{ Target = $Options['networkTarget']; Plan = $true }
        if ($isDeploy) { $planArgs.Deploy = $true }
        $networkPlan = & $entry @planArgs
        $scriptFiles += Join-Path $toolRoot 'deploy/maintenance/Distribution.ps1'
        foreach ($proj in @($networkPlan.Projects)) {
            $settingsFiles += $proj.PomPath
            $paths.Add(@{label="$($proj.ArtifactId) ビルド";source=$proj.PomPath;destination=$proj.OutputJar})
            if ($isDeploy -and $proj.DestinationJar) {
                $paths.Add(@{label="$($proj.ArtifactId) 配置";source=$proj.OutputJar;destination=$proj.DestinationJar})
            }
        }
        if (!$paths.Count) { throw 'ビルド対象を選択してください。' }
        $invoke.Target = $Options['networkTarget']
        if ($Options['skipTests']) { $invoke.SkipTests = $true }
        if ($isDeploy) {
            $configPath = $networkPlan.ConfigPath
            $invoke.Deploy = $true
            $invoke.ConfigPath = $configPath
            $settingsFiles += $configPath
            $secureJson += $configPath
            $summary.Add('選択したネットワークプラグインをビルドし、出力先へ生成後に各サーバーへ配置します。')
            $summary.Add($(if ($Options['skipTests']) { 'Maven テストを省略します。' } else { 'Maven テストを実行します。' }))
            $summary.Add('配置はハッシュ検証・自動ロールバック付きで実行します。サーバーの停止と再起動は手動で行ってください。')
            $warnings.Add('配置対象のサーバー（Lobby / Velocity Proxy）を停止した状態で実行し、完了後に再起動してください。')
            $confirmations.Add(@{id='deploy';label='対象プラグインのビルド条件と配置先を確認し、サーバー停止・再起動を手動で行うことを確認した。'})
        } else {
            $summary.Add('選択した Maven プロジェクトをビルドして JAR を生成します。サーバーへの配置は行いません。')
            $summary.Add($(if ($Options['skipTests']) { 'Maven テストを省略します。' } else { 'Maven テストを実行します。' }))
            $confirmations.Add(@{id='build';label='対象プラグイン、テスト条件、成果物の出力先を確認した。'})
        }
    } elseif ($Options['toolId'] -ceq '09') {
        $entry = Join-Path $toolRoot 'deploy/astralarchitect/astralarchitect-deploy.ps1'
        if (!(Test-Path -LiteralPath $entry -PathType Leaf)) { throw "既存ツールの起動ファイルがありません: $entry" }
        if ($Options['architectMode'] -cnotin @('BuildOnly', 'Deploy')) { throw 'AstralArchitect の実行方法を選択してください。' }
        if ($Options['architectMode'] -ceq 'BuildOnly') { $invoke.BuildOnly = $true }
        $architectPlan = & $entry @invoke -Plan
        $configPath = $architectPlan.ConfigPath
        $settingsFiles += Join-Path $architectPlan.ProjectDirectory 'pom.xml'
        $paths.Add(@{label='JAR ビルド';source=$architectPlan.ProjectDirectory;destination=$architectPlan.ArtifactPattern})
        $summary.Add('Maven で AstralArchitect のテストとビルドを実行します。')
        if ($architectPlan.DestinationJar) {
            $settingsFiles += $configPath
            $secureJson += $configPath
            $invoke.PluginsDirectory = $architectPlan.PluginsDirectory
            $paths.Add(@{label='JAR 配置';source=$architectPlan.ArtifactPattern;destination=$architectPlan.DestinationJar})
            $summary.Add('ビルド成功後に JAR を配置します。サーバーは手動で再起動してください。')
            $confirmations.Add(@{id='deploy';label='AstralArchitect.jar の配置先を確認しました。'})
        }
    } else {
        $distribution = Join-Path $toolRoot 'deploy/maintenance/Distribution.ps1'
        $runtime = Join-Path $toolRoot 'deploy/maintenance/SkillTreeMigration.ps1'
        $placementSyncScript = Join-Path $toolRoot 'deploy/maintenance/WorldPlacementSync.ps1'
        $selection = Join-Path $toolRoot 'deploy/maintenance/DeploymentSelection.ps1'
        $workflow = Join-Path $toolRoot 'deploy/maintenance/UpdateWorkflow.ps1'
        $workflowRunRoot = Join-Path $toolRoot 'deploy/maintenance/WorkflowRunRoot.ps1'
        $devRunRoot = Join-Path $toolRoot 'deploy/_shared/DevRunRoot.ps1'
        $gateScript = Join-Path $toolRoot 'dev/control-gate/Control.Gate.psm1'
        . $distribution
        . $workflowRunRoot
        . $devRunRoot
        . $runtime
        . $placementSyncScript
        $gateModule = Import-Module $gateScript -Force -PassThru
        $scriptFiles += @($distribution,$runtime,$placementSyncScript,$selection,$workflow,$workflowRunRoot,$devRunRoot,$gateScript,
            (Join-Path $toolRoot 'deploy/maintenance/Diagnostics.ps1'),
            (Join-Path $toolRoot 'deploy/maintenance/WorkflowRecovery.ps1'),
            (Join-Path $toolRoot 'dev/control-gate/Control.DevLifecycle.ps1'))
        $settingsFiles += Join-Path $env:ProgramData 'AstralRecordControl/managed-operations.enabled'
        $automatic = $false
        $migration = $null
        $deploymentOnlyWorkflow = $false
        $minestomDevMasterReload = $false

        if ($Options['toolId'] -ceq '16') {
            $entry = Join-Path $toolRoot 'deploy/maintenance/maintenance.ps1'
            $configPath = Join-Path $toolRoot 'deploy/maintenance/maintenance.local.json'
            . $selection
            $configuration = Get-JobMaintenanceConfiguration $configPath
            $config = $configuration.config
            $maintenanceDigest = $configuration.digest
            Assert-MaintenanceV2Configuration $config
            if (!$config['workflow']) {
                throw 'メンテナンス配布を実行するには workflow を設定してください。'
            }
            $modeName = Get-ControlGateMode $config
            if (!$config.ContainsKey('migration') -or $null -eq $config['migration'] -or $config.migration['enabled'] -isnot [bool]) {
                throw 'メンテナンス配布の設定を読み取れません。maintenance.local.json を確認してください。'
            }
            $migrationEnabled = $config.migration['enabled'] -eq $true
            if ($migrationEnabled) {
                $migration = ConvertTo-SkillTreeRuntimeConfig $config.migration
            }
            $distributionIds = $Options['distributionSelection']
            if ($null -eq $distributionIds -or @($distributionIds).Count -eq 0) {
                throw '配布対象を1件以上選択してください。'
            }
            if ($Options['distributionConfigurationDigest'] -cne $maintenanceDigest) {
                throw '候補取得後に配布設定が変わりました。配布対象を再取得してください。'
            }
            $workflowMode = if ($Options['workflowMode']) { [string]$Options['workflowMode'] } else { 'Full' }
            $seedMode = if ($workflowMode -ceq 'DeployOnly') { 'Config' } elseif ($Options['seedMasterData']) { [string]$Options['seedMasterData'] } else { 'Config' }
            $selectedConfig = Get-MaintenanceSelectedConfig $config -DistributionIds $distributionIds
            $effectiveWorkflow = Get-MaintenanceEffectiveWorkflowConfig $config -SeedMasterData $seedMode
            $invoke.DistributionSelection = $distributionIds -join ','
            $invoke.DistributionConfigurationDigest = $maintenanceDigest
            $invoke.SeedMasterData = $seedMode
            $invoke.WorkflowMode = $workflowMode

            . $releaseScript
            $includeFilebase = $workflowMode -ceq 'Full' -and $effectiveWorkflow.seedMasterData
            Set-MaintenanceReleaseSources -Config $selectedConfig -MinestomReleaseId $Options['minestomReleaseId'] -WorldReleaseId $Options['worldReleaseId'] -FilebaseReleaseId $Options['filebaseReleaseId'] -IncludeFilebase:$includeFilebase | Out-Null
            if ($Options['minestomReleaseId']) {
                $invoke.MinestomReleaseId = $Options['minestomReleaseId']
                $summary.Add("Prod Minestom の版 $($invoke.MinestomReleaseId)")
                $summary.Add('確認済みのスキルツリー定義を反映し、Prod 固有の鍵を維持して公開世代を更新します。')
            }
            if ($Options['worldReleaseId']) {
                $invoke.WorldReleaseId = $Options['worldReleaseId']
                $summary.Add("Prod ワールドの確認版 $($invoke.WorldReleaseId)")
                if (Test-MaintenanceHasWorldPlacementSync $selectedConfig) {
                    $summary.Add("配置 DB の確認時 revision $($selectedConfig.releaseWorld.placementRevision)")
                }
            }
            if ($Options['filebaseReleaseId']) {
                $invoke.FilebaseReleaseId = $Options['filebaseReleaseId']
                $summary.Add("Prod Filebase の版 $($invoke.FilebaseReleaseId)")
            }
            $distributionPaths = @(Get-MaintenancePlan $selectedConfig 6>$null)
            $hasSync = Test-MaintenanceHasWorldPlacementSync $selectedConfig
            if (!$distributionPaths.Count -and !$hasSync) {
                $canRun = $false
                $warnings.Add('有効な配布対象がありません。')
            }
            foreach ($op in $distributionPaths) {
                $paths.Add(@{label="$($op.kind): $($op.label)";source=$op.source;destination=$op.destination})
            }
            if ($hasSync) {
                $syncConfig = ConvertTo-MaintenanceWorldPlacementSyncConfig $selectedConfig['worldPlacementSync']
                $paths.Add(@{label='PlacementSync';source='WorldPlacementDevDB';destination="$($syncConfig.BaseUrl)/api/world-placements/sync"})
                if ($syncConfig.ApiSettingsPath) { $secureJson += $syncConfig.ApiSettingsPath }
                foreach ($name in @($syncConfig.ApiKeyEnvironmentVariable, $syncConfig.SyncKeyEnvironmentVariable)) {
                    if ($name) { Add-JobSecret ([Environment]::GetEnvironmentVariable($name)) }
                }
            }
            $migrationIds = if ($migrationEnabled) { @($migration.ServerIds) } else { @() }
            $gateScope = Get-MaintenanceControlGateScope -Config $config -SelectedConfig $selectedConfig `
                -MigrationServerIds $migrationIds -MigrationEnabled:([bool]$migrationEnabled) -GateMode $modeName `
                -WorkflowMode $workflowMode
            $deploymentOnlyWorkflow = $gateScope.DeploymentOnly
            if (($distributionPaths.Count -or $hasSync) -and !$deploymentOnlyWorkflow -and !$migrationEnabled) {
                $canRun = $false
                $warnings.Add('Prod 起動待機・パッチ公開を実行するには maintenance.local.json の migration.enabled を true にしてください（配布のみ行う場合は実行フローで「配布のみ」を選択してください）。')
            }
            $serverList = @($gateScope.DisplayServerNames)
            $gatePaths = @($gateScope.AffectedPaths)
            $runRoot = $effectiveWorkflow['runRoot']
            if ($deploymentOnlyWorkflow) {
                $summary.Add('Dev → Prod 移行のファイル配布・配置同期のみを実行します。Prod の起動確認とパッチ公開は行いません。サーバーの停止と起動は運用者が行います。')
            } else {
                $summary.Add('Dev → Prod の配布からマスタ投入、Prod 起動確認、パッチ公開までをワークフローで一貫実行します。サーバーの停止と起動は運用者が行います。')
                $summary.Add("マスタ投入 (seedMasterData): $(if ($effectiveWorkflow.seedMasterData) { '実行する' } else { '省略する' })")
            }
            if ($hasSync) {
                $summary.Add('ワールド配置 DB 同期 (WorldPlacementDevDB → WorldPlacementDB) を実行します。')
                $warnings.Add('ワールド配置 DB 同期はファイル復旧（Restore）では元に戻りません。')
            }
            $summary.Add('配布済みの処理は既存の記録を使って再開します。再開時は前回と同じ配布対象とオプションを選択してください。')
        } elseif ($Options['toolId'] -ceq '03') {
            $entry = Join-Path $toolRoot 'deploy/_shared/dev-update.ps1'
            $configPath = Join-Path $toolRoot 'deploy/_shared/deploy-dev.local.json'
            . $releaseScript
            Assert-DevFilebaseIsolation -ConfigPath $configPath | Out-Null
            $settingsFiles += $configPath
            $devRunRootScript = Join-Path $toolRoot 'deploy/_shared/DevRunRoot.ps1'
            $scriptFiles += @($devRunRootScript,
                (Join-Path $toolRoot 'deploy/_shared/deploy-debug.ps1'))
            $config = Read-JobJson $configPath
            Add-JobConfigSecrets $config
            $modeName = Get-ControlGateMode $config
            if (!$config['devWorkflow']) { throw 'Dev 更新の設定に devWorkflow がありません。' }
            $migration = ConvertTo-SkillTreeRuntimeConfig $config.devWorkflow.migration
            $masterOnly = $true
            $running = $Options['serverAlreadyRunning'] -eq $true
            $gateOptions = @{Configuration=$config;RuntimeServerIds=$migration.ServerIds;MasterDataOnly=$true;ServerAlreadyRunning=$running}
            $serverList = @(Get-DeploymentGateRuntimeServerIds @gateOptions)
            $devServerRoot = Resolve-DevServerRoot -Configuration $config
            $minestomDevMasterReload = $serverList.Count -eq 1 -and $serverList[0] -ceq 'Dev' -and
                (Test-Path -LiteralPath (Join-Path $devServerRoot 'Start-Minestom.ps1') -PathType Leaf)
            if ($minestomDevMasterReload) {
                $scriptFiles += (Join-Path $toolRoot 'deploy/minestom-dev/MinestomDeployment.psm1')
            }
            $automatic = if ($running) { $false }
                elseif ($minestomDevMasterReload -and $modeName -ceq 'Managed') { $true }
                elseif ($minestomDevMasterReload) { $false }
                else {
                    [bool](Get-ControlDevLifecycleConfiguration -Configuration $config -RuntimeServerIds $migration.ServerIds -ServerAlreadyRunning:$running)
                }
            if ($minestomDevMasterReload -and !$running -and $modeName -ceq 'Managed' -and
                ($env:COMPUTERNAME -ine 'DEV-01' -or [IO.Path]::GetFullPath($devServerRoot).TrimEnd('\') -ine 'C:\server\AstralRecord-Dev\10_Dev')) {
                $canRun = $false
                $warnings.Add('Minestom Dev の自動停止・起動を伴うマスタ反映は DEV-01 上の C:\server\AstralRecord-Dev\10_Dev で実行してください（別 PC から実行する場合は「Dev を稼働したまま反映」を選択してください）。')
            }
            $invoke.MasterDataOnly = $true
            if ($running) { $invoke.ServerAlreadyRunning = $true }
            if ($config.fileDatabase.enabled) {
                $filebaseSource = Get-MaintenanceAbsolutePath $config.fileDatabase.sourcePath
                if (!(Test-Path -LiteralPath $filebaseSource -PathType Container)) {
                    $canRun = $false
                    $warnings.Add("Filebase の同期元が見つかりません: $filebaseSource")
                }
                $target = Get-MaintenanceAbsolutePath $config.fileDatabase.deployPath
                $paths.Add(@{label='Filebase 同期';source=$filebaseSource;destination=$target})
                $editorSource = Get-MaintenanceAbsolutePath (Join-Path $workspace '40_filebase')
                $mismatch = $filebaseSource -ine $editorSource
                if ($mismatch) {
                    $warnings.Add("エディタの保存先 $editorSource と、配布する Filebase の同期元 $filebaseSource が異なります。現在の編集は、このままでは配布に含まれません。")
                    $confirmations.Add(@{id='workspaceMismatch';label='エディタの保存先と Filebase の同期元が異なることを確認し、表示されている同期元で実行する。'})
                }
            }
            $gatePaths = @($paths | Where-Object { $_.label -ceq 'Filebase 同期' } | ForEach-Object { $_.destination })
            if ($filebaseSource) { $gatePaths += $filebaseSource }
            $runRoot = $config.devWorkflow['runRoot']
            $summary.Add($(if ($minestomDevMasterReload -and $running) { '稼働中の Minestom Dev のまま Filebase 同期と Dev API シードを実行します（30秒以内に自動再読込、即時反映は /masterdata reload）。' }
                elseif ($minestomDevMasterReload -and $automatic) { 'Minestom Dev の無人状態を確認してローカル停止・起動を行い、Filebase 同期・API シード・パッチ公開を実行します（Control は Filebase 領域を予約）。' }
                elseif ($running) { '稼働中の Dev のままマスタを更新し、再読込とパッチ公開を確認します。' }
                elseif ($automatic) { 'Control が Dev の正常停止と起動を実行します。' }
                else { 'サーバーの停止と起動は運用者が行います。起動後にパッチを公開します。' }))
        } else { throw '対応する運用ツールを選択してください。' }

        if ($migration) {
            if ($migration.ApiSettingsPath) { $secureJson += $migration.ApiSettingsPath }
            foreach ($name in @($migration.ApiKeyEnvironmentVariable, $migration.MigrationKeyEnvironmentVariable)) {
                if ($name) { Add-JobSecret ([Environment]::GetEnvironmentVariable($name)) }
            }
        }
        $settingsFiles += $configPath
        $invoke.ConfigPath = $configPath
        if ($Options['recovery'] -cne 'Auto') { $invoke.Recovery = $Options['recovery'] }
        if ($Options['recovery'] -ceq 'Restart') { $invoke.RecoveryChecked = $true }

        $requiredState = if ($Options['serverAlreadyRunning']) { 'Running' } else { 'Stopped' }
        $runtimeNames = (@($serverList | Sort-Object -Unique) -join ', ')
        $summary.Add("対象範囲: $runtimeNames / $modeName")
        if ($migration -and !$deploymentOnlyWorkflow) {
            $summary.Add("公開先 API: $($migration.BaseUrl)")
        }
        $runRoot = if ($Options['toolId'] -ceq '16') {
            Resolve-MaintenanceWorkflowRunRoot -ToolRoot $toolRoot -ConfigPath $configPath -ConfiguredRunRoot $runRoot
        } else {
            Resolve-DevRunRoot -ToolRoot $toolRoot -ConfigPath $configPath -ConfiguredRunRoot $runRoot -Mode 'MasterDataOnly'
        }
        $summary.Add("既存フローの実行記録: $runRoot")
        $activePath = Join-Path $runRoot 'active-run.json'
        $settingsFiles += $activePath
        $active = if (Test-Path -LiteralPath $activePath -PathType Leaf) { Read-JobJson $activePath } else { $null }
        $runName = if ($active -and $active['status'] -cne 'Completed') { [string]$active['relativeRunDirectory'] } else { '' }
        if ($runName -match '^[a-zA-Z0-9_-]+$') {
            $summary.Add("前回の未完了記録: $runName。再開できる段階は既存フローが判定します。")
            if ($Options['toolId'] -ceq '16') {
                $previousRun = Join-Path $runRoot $runName
                Assert-MaintenanceNoLinks $previousRun
                $previous = Join-Path $previousRun 'deployment-selection.json'
                $settingsFiles += $previous
                $saved = Get-JobSavedMaintenanceSelection $previousRun $configuration
                if ($saved -and $null -ne $saved['distributionIds']) {
                    $idsChanged = (@($distributionIds | Sort-Object) -join ',') -cne (@($saved['distributionIds'] | Sort-Object) -join ',')
                    $optionsChanged = ($seedMode -cne $saved['seedMasterData']) -or ($workflowMode -cne $saved['workflowMode'])
                    if ($idsChanged -or $optionsChanged) {
                        $canRun = $false
                        $warnings.Add('未完了の実行記録と選択内容が異なります。「前回の選択を適用」を押して同じ配布対象・実行オプションに戻してください。')
                    }
                }
            }
        } elseif ($Options['recovery'] -cne 'Auto') {
            $canRun = $false
            $warnings.Add('未完了の実行記録が見つかりません。既存フローに従う場合は自動判定を選択してください。')
        }

        if ($modeName -ceq 'Managed') {
            $gateServerList = [string[]]@()
            if (!$minestomDevMasterReload) { $gateServerList = @($serverList) }
            $null = & $gateModule {
                param($Gate, $Servers, $Paths, $State)
                $null = Assert-ControlGateCli $Gate
                Resolve-ControlGateResources $Gate $Servers $Paths $State
            } $config.controlGate $gateServerList $gatePaths $requiredState
            $settingsFiles += $config.controlGate.cliPath
        }
        $confirmations.Add(@{id='admission';label='入場を制限し、対象サーバーからプレイヤーが退場したことを確認した。'})
        $confirmations.Add(@{id='writers';label='対象ファイルやマスタを書き込む自動処理を停止し、他の更新処理が実行されていないことを確認した。'})
        if ($Options['serverAlreadyRunning']) {
            $invoke.AutomaticWritersStopped = $true
            $confirmations.Add(@{id='running';label='Dev が稼働中で、マスタの再読込を確認できる状態になっている。'})
        } elseif ($automatic -and $Options['recovery'] -ceq 'Auto') {
            $manual = @($serverList | Where-Object { $_ -cne 'Dev' })
            if ($manual.Count) { $confirmations.Add(@{id='serversStopped';label="自動停止の対象外のサーバーを停止した: $($manual -join ', ')"}) }
            $lifecycleLabel = if ($minestomDevMasterReload) {
                '実行フローに従って Minestom Dev をローカルで停止・起動することを確認した。'
            } else {
                '実行フローに従って Control が Dev を停止・起動することを確認した。'
            }
            $confirmations.Add(@{id='devLifecycle';label=$lifecycleLabel})
        } else {
            $invoke.ServersStopped = $true
            $confirmations.Add(@{id='serversStopped';label="必要な配布元と配布先のサーバーを停止した: $runtimeNames"})
        }
        $invoke.AdmissionClosed = $true
        if ($Options['recovery'] -ceq 'Restart') {
            $confirmations.Add(@{id='recovery';label='前回のプロセス終了、DB 更新と配置先の状態、必要な復旧を確認した。既存の復旧判定に従い記録を保全して再実行する。'})
        } elseif ($Options['recovery'] -ceq 'Restore') {
            $confirmations.Add(@{id='recovery';label='復旧対象の配布記録を確認した。既存の復旧判定に従いバックアップから復元してから再実行する。'})
        }
    }

    if (!(Test-Path -LiteralPath $entry -PathType Leaf)) { throw "既存ツールの起動ファイルがありません: $entry" }
    $scriptFiles += $entry
    $settingsFiles += $secureJson | Where-Object { $_ -and [IO.Path]::IsPathFullyQualified($_) }
    $fingerprintFiles = @($scriptFiles + $settingsFiles | Sort-Object -Unique)
    $groups = [ordered]@{}
    $digest = foreach ($path in $fingerprintFiles) {
        $line = if ($maintenanceDigest -and $path -ieq $configPath) { "$path|$maintenanceDigest" }
        elseif ($requiredWebSettings -and $path -ieq $requiredWebSettings) {
            # Web 配布先では必須。Test-Path が共有の読取障害を「存在しない」と扱う経路を避ける。
            try {
                $hash = (Get-FileHash -LiteralPath $path -Algorithm SHA256 -ErrorAction Stop).Hash
                if (!$hash) { throw 'missing' }
                "$path|$hash"
            } catch {
                throw 'Web 配布先の appsettings.json を読み取れません。ファイルの有無、共有先への接続、読み取り権限、ほかの処理によるロックを確認して計画を再取得してください。'
            }
        }
        elseif (Test-Path -LiteralPath $path -PathType Leaf) { "$path|$((Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash)" }
        else { "$path|missing" }
        if ($editorJobContext.Mode -ceq 'Plan') {
            $group = '設定ファイル'
            if ($path -in $scriptFiles) {
                $name = [IO.Path]::GetFileName($path)
                $group = if ($name.Length -le 96 -and $name -cmatch '\A[A-Za-z0-9._-]+\.[Pp][Ss][Mm]?1\z') {
                    "配布スクリプト（$name）"
                } else { '配布スクリプト' }
            }
            if (!$groups.Contains($group)) { $groups[$group] = [Collections.Generic.List[string]]::new() }
            $groups[$group].Add($line)
        }
        $line
    }
    # Convert each row with stable property order regardless of PowerShell hashtable order.
    $description = [ordered]@{
        options = $Options
        paths = @($paths | ForEach-Object { [ordered]@{label=$_.label;source=$_.source;destination=$_.destination} })
        confirmations = @($confirmations | ForEach-Object { [ordered]@{id=$_.id;label=$_.label} })
        summary = $summary.ToArray()
    }
    $descriptor = $description | ConvertTo-Json -Depth 12 -Compress
    $fingerprint = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($editorJobContext.Encoding.GetBytes(($digest -join [char]10) + $descriptor)))
    $result = @{
        Entry=$entry; Invoke=$invoke; SecureJson=$secureJson; TokenPath=$tokenPath; ConfigPath=$configPath
        FollowUpEntry=$followUpEntry; FollowUpToolId=$followUpToolId
        Details=@{configurationPath=$configPath;filebaseSource=$filebaseSource;workspaceMismatch=$mismatch;
            canRun=$canRun;warnings=$warnings.ToArray();summary=$summary.ToArray();paths=$paths.ToArray();
            confirmations=$confirmations.ToArray();fingerprint=$fingerprint}
    }
    # 診断はサーバーの計画比較専用。実行要求・履歴や既存の指紋には追加しない。
    if ($editorJobContext.Mode -ceq 'Plan') {
        $inputDigests = [ordered]@{}
        foreach ($group in $groups.Keys) {
            $inputDigests[$group] = Get-JobInputDigest ($groups[$group] -join [char]10)
        }
        $inputDigests['実行オプション'] = Get-JobInputDigest ($Options | ConvertTo-Json -Depth 12 -Compress)
        $description.Remove('options')
        $inputDigests['計画内容'] = Get-JobInputDigest ($description | ConvertTo-Json -Depth 12 -Compress)
        $result.Details.inputDigests = $inputDigests
    }
    return $result
}

function Invoke-JobPlan($Plan, [string]$ToolId) {
    if ($ToolId -cin @('05', 'api-resourcepack-dev', '06', '09', '12', 'minestom', '02')) { return }
    $parameters = $Plan.Invoke.Clone()
    foreach ($name in @('ServersStopped','AutomaticWritersStopped','AdmissionClosed','Recovery','RecoveryChecked')) {
        $parameters.Remove($name)
    }
    if ($ToolId -ceq '16') { $parameters.Phase = 'Plan' }
    else { $parameters.Plan = $true }
    $global:LASTEXITCODE = 0
    # The original Plan entry provides the existing validation of options and deployment.
    $planOutput = @(& $Plan.Entry @parameters *>&1)
    if ($LASTEXITCODE -ne 0) {
        $failure = $planOutput | Where-Object { $_ -is [Management.Automation.ErrorRecord] } | Select-Object -Last 1
        if ($failure) { throw "既存の $ToolId 計画検査に失敗しました。$($failure.Exception.Message)" }
        throw "既存の $ToolId 計画検査に失敗しました。配布設定と運用条件を確認してください。"
    }
}

function Read-Host([string]$Prompt) {
    # Normal UI runs use the existing confirmation switches. Only the fixed
    # workflow questions can ask for input if a script takes an interactive branch.
    $choices = switch -Regex ($Prompt) {
        '^Confirm .+\. Type DEPLOY to continue$' {
            @(@{value='DEPLOY';label='確認して続行'},@{value='2';label='中止'}); break
        }
        '^1: バックアップから復旧して新規実行 / 2: 中止（既定）$' {
            @(@{value='1';label='復旧して続行'},@{value='2';label='中止'}); break
        }
        '^全配布元・配布先と自動書込みを停止し入場制限済みなら RESTORE と入力$' {
            @(@{value='RESTORE';label='停止・入場制限を確認し復旧'},@{value='2';label='中止'}); break
        }
        '^1: 外部状態を確認済みとして記録を保全し新規実行 / 2: 中止（既定）$' {
            @(@{value='1';label='確認して続行'},@{value='2';label='中止'}); break
        }
        '^上記確認と全対象停止・入場制限が完了している場合のみ RECOVERY-CHECKED と入力$' {
            @(@{value='RECOVERY-CHECKED';label='外部状態と停止を確認して続行'},@{value='2';label='中止'}); break
        }
        default { throw 'この対話入力はデスクトップ版で使用できません。' }
    }
    if ($editorJobContext.Mode -cne 'Run') { throw '計画の取得中に対話入力が発生しました。' }
    $id = [Guid]::NewGuid().ToString('D')
    $editorJobContext.Run.status = 'waitingForInput'
    $editorJobContext.Run.prompt = @{ id=$id; message=(Protect-JobText $Prompt); choices=@($choices) }
    Write-JobJson $editorJobContext.Run $editorJobContext.StatePath
    $answerPath = Join-Path $editorJobContext.Directory "input-$id.json"
    try {
        while (!(Test-Path -LiteralPath $answerPath -PathType Leaf)) { Start-Sleep -Milliseconds 400 }
        $answer = Read-JobJson $answerPath
        if ($answer.promptId -cne $id -or $answer.value -cnotin $choices.value) { throw '無効な確認応答です。' }
        return $answer.value
    } finally {
        $editorJobContext.Run.status = 'running'
        $editorJobContext.Run.prompt = $null
        Write-JobJson $editorJobContext.Run $editorJobContext.StatePath
    }
}

function Out-Host {
    [CmdletBinding()]
    param([Parameter(ValueFromPipeline)]$InputObject)
    process { if ($editorJobContext.Mode -ceq 'Run') { Add-JobOutput $InputObject } }
}

try {
    $root = [IO.Path]::GetFullPath((Join-Path $toolRoot 'master-data-editor/.cache/tool-jobs'))
    $child = [IO.Path]::GetFullPath($JobDirectory)
    $expectedId = if ($Mode -cne 'Run') { '^plan-[0-9a-f-]{36}$' } else { '^[0-9a-f-]{36}$' }
    if ([IO.Path]::GetDirectoryName($child) -ine $root -or [IO.Path]::GetFileName($child) -cnotmatch $expectedId) {
        throw '実行記録のディレクトリが無効です。'
    }
    $JobDirectory = $child
    $editorJobContext.Directory = $JobDirectory
    $editorJobContext.StatePath = Join-Path $JobDirectory 'state.json'
    foreach ($environmentEntry in (Get-ChildItem Env:)) {
        if ($environmentEntry.Name -match '(?i)(password|passwd|secret|token|credential|connectionstring|api.?key|migration.?key|sync.?key|write.?key|private.?key)') {
            Add-JobSecret $environmentEntry.Value
        }
    }

    if ($Mode -cin @('Releases','ConfirmRelease','CaptureWorld')) {
        . $releaseScript
        $kinds = @('Minestom','Api','Filebase','World','Web')
        if ($Mode -ceq 'CaptureWorld' -or ($Mode -ceq 'ConfirmRelease' -and (Read-JobJson (Join-Path $JobDirectory 'request.json')).kind -ceq 'World')) {
            . (Join-Path $toolRoot 'deploy/maintenance/Distribution.ps1')
            . (Join-Path $toolRoot 'deploy/maintenance/SkillTreeMigration.ps1')
            . (Join-Path $toolRoot 'deploy/maintenance/WorldPlacementSync.ps1')
            . (Join-Path $toolRoot 'deploy/maintenance/DeploymentSelection.ps1')
            $configuration = Get-JobMaintenanceConfiguration (Join-Path $toolRoot 'deploy/maintenance/maintenance.local.json')
            if ($Mode -ceq 'CaptureWorld') { New-WorldRelease $configuration.config | Out-Null }
        }
        if ($Mode -ceq 'ConfirmRelease') {
            $confirmation = Read-JobJson (Join-Path $JobDirectory 'request.json')
            if ($confirmation.kind -cnotin $kinds -or $confirmation.releaseId -cnotmatch '^[a-f0-9]{64}$') { throw 'リリース候補を選び直してください。' }
            if ($confirmation.kind -ceq 'World') {
                $payload = Join-Path (Get-ReleaseRoot World) "$($confirmation.releaseId)/payload/world.json"
                Assert-ReleasePath $payload
                $configuration.config.releaseWorld = Read-ReleaseConfig $payload
                Assert-WorldRelease $configuration.config
            }
            Confirm-ReleaseCandidate -Kind $confirmation.kind -ReleaseId $confirmation.releaseId | Out-Null
        }
        $releases = @(foreach ($kind in $kinds) {
            Get-ReleaseCandidates -Kind $kind | Select-Object Kind,ReleaseId,CreatedAtUtc,Commit,ConfirmedAtUtc,DeployedAtUtc,Legacy
        })
        Write-JobJson $releases (Join-Path $JobDirectory 'releases.json')
        exit 0
    }
    if ($Mode -ceq 'MaintenanceOptions') {
        Write-JobJson (Get-JobMaintenanceOptions) (Join-Path $JobDirectory 'maintenance-options.json')
        exit 0
    }

    if ($Mode -ceq 'Run') {
        $editorJobContext.Run = Read-JobJson $editorJobContext.StatePath
        $process = Get-Process -Id $PID
        Write-JobJson @{pid=$PID;startedAtTicks=$process.StartTime.ToUniversalTime().Ticks} (Join-Path $JobDirectory 'worker.json')
        $editorJobContext.Log = [IO.File]::Open((Join-Path $JobDirectory 'log.jsonl'), 'Append', 'Write', 'Read')
        $toolId = $editorJobContext.Run.toolId
        if ($toolId -cnotin @('03', '05', 'api-resourcepack-dev', '06', '09', '12', '16', 'minestom', '02', 'world-map')) { throw '対応する運用ツールを選択してください。' }
        try { $toolLock = [IO.File]::Open((Join-Path $root "active-$toolId.lock"), 'OpenOrCreate', 'ReadWrite', 'None') }
        catch [IO.IOException] { throw "$toolId は実行中です。完了後に再実行してください。" }
        $editorJobContext.Run.status = 'running'
        Write-JobJson $editorJobContext.Run $editorJobContext.StatePath
        Add-JobLog '計画と設定を再確認しています。'
    }

    $request = Read-JobJson (Join-Path $JobDirectory 'request.json')
    if ($Mode -ceq 'Run' -and $toolId -cne $request.options.toolId) { throw '実行設定と記録のツールが一致しません。' }
    $isWorldMap = $request.options.toolId -ceq 'world-map'
    if ($isWorldMap) { . (Join-Path $toolRoot 'master-data-editor/scripts/DevWorldMapRefresh.ps1') }
    $plan = if ($isWorldMap) { Get-DevWorldMapRefreshPlan $workspace $request }
        else { Get-RequiredJobPlan $request.options }
    if ($Mode -ceq 'Plan') {
        if ($plan.Details.canRun -and !$isWorldMap) { Invoke-JobPlan $plan $request.options.toolId }
        Write-JobJson $plan.Details (Join-Path $JobDirectory 'plan.json')
        exit 0
    }

    if (!$plan.Details.canRun -or $plan.Details.fingerprint -cne $request.fingerprint) {
        throw '計画の確認後に設定または実行ファイルが変わりました。計画を作り直してください。'
    }
    foreach ($path in $plan.SecureJson) {
        if (Test-Path -LiteralPath $path -PathType Leaf) { Add-JobConfigSecrets (Read-JobJson $path) }
    }
    if ($plan.TokenPath -and (Test-Path -LiteralPath $plan.TokenPath -PathType Leaf)) {
        Add-JobSecret (Get-Content -Raw -Encoding UTF8 -LiteralPath $plan.TokenPath)
    }

    # Keep the config stable while the original workflow and its children read it.
    $configLock = $null
    $deploymentConfigLock = $null
    try {
        if ($plan.ConfigPath) { $configLock = [IO.File]::Open($plan.ConfigPath, 'Open', 'Read', 'Read') }
        if ($isWorldMap -and $plan.DeploymentConfigPath) { $deploymentConfigLock = [IO.File]::Open($plan.DeploymentConfigPath, 'Open', 'Read', 'Read') }
        $current = if ($isWorldMap) { Get-DevWorldMapRefreshPlan $workspace $request }
            else { Get-RequiredJobPlan $request.options }
        if (!$current.Details.canRun -or $current.Details.fingerprint -cne $request.fingerprint) {
            throw '実行直前に計画または設定が変わりました。計画を作り直してください。'
        }
        Add-JobLog "$($request.options.toolId) の既存実行フローを開始します。"
        $arguments = $current.Invoke
        $global:LASTEXITCODE = 0
        if ($isWorldMap) {
            Invoke-DevWorldMapRefresh $arguments $JobDirectory *>&1 | ForEach-Object { Add-JobOutput $_ }
            $result = 0
        } else {
            & $current.Entry @arguments *>&1 | ForEach-Object { Add-JobOutput $_ }
            $result = $LASTEXITCODE
            if ($result -eq 0 -and $current.FollowUpEntry) {
                $followUpLock = $null
                try {
                    if ($current.FollowUpToolId) {
                        try { $followUpLock = [IO.File]::Open((Join-Path $root "active-$($current.FollowUpToolId).lock"), 'OpenOrCreate', 'ReadWrite', 'None') }
                        catch [IO.IOException] { throw "$($current.FollowUpToolId) は実行中です。完了後に再実行してください。" }
                    }
                    Add-JobLog 'Dev API・パックの配布が成功しました。続けて Minestom Dev 更新を開始します。'
                    $global:LASTEXITCODE = 0
                    & $current.FollowUpEntry -SkipCompanionSync *>&1 | ForEach-Object { Add-JobOutput $_ }
                    $result = $LASTEXITCODE
                    Add-JobLog "Minestom Dev 更新終了 (exit code $result)"
                } finally {
                    if ($followUpLock) { $followUpLock.Dispose() }
                }
            }
        }
        Add-JobLog "実行終了 (exit code $result)"
    } finally {
        if ($deploymentConfigLock) { $deploymentConfigLock.Dispose() }
        if ($configLock) { $configLock.Dispose() }
    }
} catch {
    $message = Protect-JobText $_.Exception.Message
    if ($Mode -cne 'Run') {
        Write-JobJson @{message=$message} (Join-Path $JobDirectory 'error.json')
    } else { Add-JobLog $message 'error' }
    $result = 1
} finally {
    try {
        if ($toolLock) { $toolLock.Dispose() }
        if ($editorJobContext.Run) {
            $editorJobContext.Run.status = if ($result -eq 0) { 'succeeded' } else { 'failed' }
            $editorJobContext.Run.exitCode = $result
            $editorJobContext.Run.finishedAtUtc = [DateTimeOffset]::UtcNow.ToString('o')
            $editorJobContext.Run.prompt = $null
            Write-JobJson $editorJobContext.Run $editorJobContext.StatePath
        }
    } finally {
        if ($editorJobContext.Log) { $editorJobContext.Log.Dispose() }
    }
}

exit $result
