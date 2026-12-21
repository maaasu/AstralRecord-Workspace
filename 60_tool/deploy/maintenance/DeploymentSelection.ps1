#requires -Version 7.0
Set-StrictMode -Version Latest

function Read-MaintenanceConfiguration([string]$ConfigPath) {
    $bytes = [IO.File]::ReadAllBytes($ConfigPath)
    $reader = [IO.StreamReader]::new([IO.MemoryStream]::new($bytes, $false), [Text.Encoding]::UTF8, $true)
    try { $config = $reader.ReadToEnd() | ConvertFrom-Json -AsHashtable }
    finally { $reader.Dispose() }
    return @{
        config = $config
        digest = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($bytes))
    }
}

function Get-MaintenanceDistributionOptions([hashtable]$Config) {
    $envs = Get-MaintenanceEnvironments $Config
    $dev = $envs.Dev
    $prod = $envs.Prod
    $seenIds = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)

    if (!$Config.ContainsKey('distributions') -or $null -eq $Config['distributions'] -or $Config['distributions'] -isnot [System.Collections.IList]) {
        throw 'distributions must be a JSON array.'
    }
    foreach ($entry in @($Config['distributions'])) {
        if ($entry -isnot [Collections.IDictionary]) { throw 'Each distribution entry must be a JSON object.' }
        if ($entry['enabled'] -isnot [bool]) { throw 'Distribution enabled must be boolean.' }
        $id = [string]$entry['id']
        if ($id -cnotmatch '^[a-z0-9][a-z0-9_-]{0,63}$' -or $id -ceq 'sync-world-placements') {
            throw "Invalid distribution id: $id"
        }
        if (!$seenIds.Add($id)) { throw "Duplicate distribution id: $id" }
        if (!$entry['enabled']) { continue }
        $kind = [string]$entry['kind']
        $relative = ([string]$entry['relativePath']).Replace('\', '/').Trim('/')
        if ($kind -ceq 'Data' -and $relative -ceq 'data/text_displays.yml') { continue }
        $null = Get-MaintenanceDistributionRule $kind $relative
        $label = if (![string]::IsNullOrWhiteSpace([string]$entry['label'])) { [string]$entry['label'] } else { $relative }
        @{
            id = $id
            kind = $kind
            label = $label
            source = "$($dev.Id)/$relative"
            destination = "$($prod.Id)/$relative"
        }
    }

    if ($Config.ContainsKey('worldPlacementSync') -and $null -ne $Config['worldPlacementSync']) {
        $sync = ConvertTo-MaintenanceWorldPlacementSyncConfig $Config['worldPlacementSync']
        if ($sync.Enabled) {
            @{
                id = 'sync-world-placements'
                kind = 'PlacementSync'
                label = 'ワールド配置 DB 同期 (WorldPlacementDevDB → WorldPlacementDB)'
                source = 'WorldPlacementDevDB'
                destination = "WorldPlacementDB ($($sync.BaseUrl))"
            }
        }
    }
}

function ConvertTo-MaintenanceDistributionIds([string[]]$Ids) {
    if ($null -eq $Ids -or !$Ids.Count) { throw '配布対象を1件以上選択してください。' }
    $unique = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    foreach ($id in $Ids) {
        if ($id -cnotmatch '^[a-z0-9][a-z0-9_-]{0,63}$' -or !$unique.Add($id)) {
            throw "配布対象IDが無効、または重複しています: $id"
        }
    }
    $unique | Sort-Object -CaseSensitive
}

function Select-MaintenanceDistributionScope([hashtable]$Config, [scriptblock]$PromptAction) {
    $options = @(Get-MaintenanceDistributionOptions $Config)
    if (!$options.Count) { throw '設定済みの配布対象がありません。' }
    while ($true) {
        $answer = if ($PromptAction) { & $PromptAction } else {
            Read-Host '1: 標準移行（ワールド除く） / 2: 全件（ワールド含む、Enter） / 3: 項目を個別に選ぶ / 0: 中止'
        }
        switch (([string]$answer).Trim()) {
            '1' {
                $standard = @($options | Where-Object { $_.kind -cne 'World' } | ForEach-Object { $_.id })
                if (!$standard.Count) { throw '標準移行の対象項目がありません。' }
                return $standard
            }
            { $_ -in @('', '2') } {
                return @($options | ForEach-Object { $_.id })
            }
            '3' { return Select-MaintenanceDistributionDetails $Config $PromptAction }
            '0' { throw '配布を中止しました。' }
            default { Write-Host '0、1、2、3 のいずれかを選択してください。' }
        }
    }
}

function Select-MaintenanceDistributionDetails([hashtable]$Config, [scriptblock]$PromptAction) {
    $options = @(Get-MaintenanceDistributionOptions $Config)
    if (!$options.Count) { throw '設定済みの配布対象がありません。' }
    for ($i = 0; $i -lt $options.Count; $i++) {
        $option = $options[$i]
        Write-Host ('{0}. [{1}] {2}  ({3} → {4})' -f ($i + 1), $option.kind, $option.label, $option.source, $option.destination)
    }
    while ($true) {
        $answer = if ($PromptAction) { & $PromptAction } else { Read-Host 'Enterで全件、番号をカンマ区切りで選択、0で中止' }
        if ([string]::IsNullOrWhiteSpace($answer)) { return @($options | ForEach-Object { $_.id }) }
        if ($answer.Trim() -eq '0') { throw '配布を中止しました。' }
        $ids = [Collections.Generic.List[string]]::new()
        $parts = @($answer -split ',')
        foreach ($number in $parts) {
            $index = 0
            if (![int]::TryParse($number.Trim(), [ref]$index) -or $index -lt 1 -or $index -gt $options.Count) { break }
            $id = $options[$index - 1].id
            if ($ids.Contains($id)) { break }
            $ids.Add($id)
        }
        if ($ids.Count -eq $parts.Count) { return $ids.ToArray() }
        Write-Host '一覧にある番号を重複せずに指定してください。'
    }
}

function Get-MaintenanceEffectiveWorkflowConfig {
    param(
        [Parameter(Mandatory)][hashtable]$Config,
        [ValidateSet('Config','Enable','Disable')][string]$SeedMasterData = 'Config'
    )
    if (!$Config.ContainsKey('workflow') -or $Config['workflow'] -isnot [Collections.IDictionary]) {
        throw 'workflow 設定がメンテナンス設定にありません。'
    }
    $workflow = $Config['workflow'].Clone()
    if (!$workflow.ContainsKey('seedMasterData') -or $workflow['seedMasterData'] -isnot [bool]) {
        throw 'workflow.seedMasterData must be boolean.'
    }
    if ($SeedMasterData -ceq 'Enable') { $workflow['seedMasterData'] = $true }
    elseif ($SeedMasterData -ceq 'Disable') { $workflow['seedMasterData'] = $false }
    return $workflow
}

function Get-MaintenanceDeploymentSelectionRecord {
    param(
        [Parameter(Mandatory)][string]$RunDirectory,
        [ValidatePattern('^[a-fA-F0-9]{64}$')][string]$ConfigurationDigest
    )
    $path = Join-Path $RunDirectory 'deployment-selection.json'
    if (!(Test-Path -LiteralPath $path)) { return }
    Assert-MaintenanceNoLinks $path
    $record = Get-Content -Raw -Encoding UTF8 -LiteralPath $path | ConvertFrom-Json -AsHashtable
    if ($record['schemaVersion'] -ne 3) {
        throw '旧形式の実行記録が残っています。記録を確認・整理してから再実行してください。'
    }
    if ($record['configurationDigest'] -cnotmatch '^[A-F0-9]{64}$') {
        throw 'Invalid deployment selection record.'
    }
    if ($ConfigurationDigest -and $record['configurationDigest'] -cne $ConfigurationDigest.ToUpperInvariant()) {
        throw 'Configuration changed within the selected deployment run.'
    }
    if ($record['distributionIds'] -isnot [array] -or @($record['distributionIds'] | Where-Object { $_ -isnot [string] }).Count) {
        throw 'Invalid deployment selection record.'
    }
    $ids = @(ConvertTo-MaintenanceDistributionIds $record['distributionIds'])
    $seedMode = [string]$record['seedMasterData']
    $workflowMode = [string]$record['workflowMode']
    if ($seedMode -cnotin @('Config','Enable','Disable') -or $workflowMode -cnotin @('Full','DeployOnly')) {
        throw 'Invalid deployment selection record.'
    }
    return @{
        distributionIds = $ids
        seedMasterData = $seedMode
        workflowMode = $workflowMode
    }
}

function Resolve-MaintenanceDeploymentSelection {
    param(
        [Parameter(Mandatory)][string]$RunDirectory,
        [ValidatePattern('^[a-fA-F0-9]{64}$')][string]$ConfigurationDigest,
        [Parameter(Mandatory)][hashtable]$Config,
        [string[]]$DistributionIds = $null,
        [ValidateSet('Config','Enable','Disable')][string]$SeedMasterData = 'Config',
        [ValidateSet('Full','DeployOnly')][string]$WorkflowMode = 'Full',
        [switch]$PromptForScope,
        [scriptblock]$PromptAction,
        [switch]$ValidatePlan,
        [string]$ExpectedFingerprint
    )
    $path = Join-Path $RunDirectory 'deployment-selection.json'
    $choices = if ($ConfigurationDigest) {
        Get-MaintenanceDeploymentSelectionRecord $RunDirectory -ConfigurationDigest $ConfigurationDigest
    } else {
        Get-MaintenanceDeploymentSelectionRecord $RunDirectory
    }
    if ($ExpectedFingerprint -and !$choices) { throw 'The deployment selection record is missing.' }
    if ($null -ne $DistributionIds) { $DistributionIds = @(ConvertTo-MaintenanceDistributionIds $DistributionIds) }

    if (!$choices) {
        if ($null -eq $DistributionIds) {
            if ($PromptForScope -and ($PromptAction -or ![Console]::IsInputRedirected)) {
                $DistributionIds = @(ConvertTo-MaintenanceDistributionIds @(Select-MaintenanceDistributionScope $Config $PromptAction))
            } else {
                $all = @(Get-MaintenanceDistributionOptions $Config | ForEach-Object { $_.id })
                if (!$all.Count) { throw '有効な配布対象がありません。' }
                $DistributionIds = @(ConvertTo-MaintenanceDistributionIds $all)
            }
        }
        $choices = @{
            distributionIds = $DistributionIds
            seedMasterData = $SeedMasterData
            workflowMode = $WorkflowMode
        }
    }

    Assert-MaintenanceSelectionMatches $DistributionIds $SeedMasterData $WorkflowMode $choices
    if ($ExpectedFingerprint -and (Get-MaintenanceSelectionFingerprint $choices) -cne $ExpectedFingerprint) {
        throw 'Deployment selections changed within this run.'
    }
    if (!$ConfigurationDigest) { throw 'Maintenance selection requires a configuration digest.' }

    $selected = Get-MaintenanceSelectedConfig $Config -DistributionIds $choices.distributionIds
    if ($ValidatePlan) { $null = Get-MaintenanceNonemptyPlan $selected }

    if (!(Test-Path -LiteralPath $path)) {
        $record = [ordered]@{
            schemaVersion = 3
            configurationDigest = $ConfigurationDigest.ToUpperInvariant()
            distributionIds = $choices.distributionIds
            seedMasterData = $choices.seedMasterData
            workflowMode = $choices.workflowMode
        }
        Write-MaintenanceJson $record $path
    }

    Write-Host "選択した配布対象 ($($choices.distributionIds.Count) 件): $($choices.distributionIds -join ', ')"
    Write-Host "実行モード: $($choices.workflowMode) / マスタ投入: $($choices.seedMasterData)"
    Write-MaintenanceDiagnostic 'deployment.selection' $choices
    return $choices
}

function Assert-MaintenanceSelectionMatches {
    param(
        [string[]]$RequestedIds,
        [string]$SeedMasterData,
        [string]$WorkflowMode,
        [hashtable]$Choices
    )
    if ($null -eq $Choices) { return }
    if ($null -ne $RequestedIds -and (($RequestedIds -join ',') -cne ($Choices.distributionIds -join ','))) {
        throw 'Deployment selections cannot change within this run.'
    }
    if ($SeedMasterData -and $SeedMasterData -cne $Choices.seedMasterData) {
        throw 'SeedMasterData setting cannot change within this run.'
    }
    if ($WorkflowMode -and $WorkflowMode -cne $Choices.workflowMode) {
        throw 'WorkflowMode setting cannot change within this run.'
    }
}

function Get-MaintenanceSelectionFingerprint($Choices) {
    $value = "$($Choices.workflowMode)|$($Choices.seedMasterData)|$(($Choices.distributionIds -join ','))"
    return [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes($value))).ToLowerInvariant()
}

function Test-MaintenanceHasWorldPlacementSync([hashtable]$Config) {
    return [bool]($Config.ContainsKey('worldPlacementSync') -and $null -ne $Config['worldPlacementSync'] -and $Config['worldPlacementSync']['enabled'] -eq $true)
}

function Get-MaintenanceNonemptyPlan([hashtable]$Config) {
    $plan = @(Get-MaintenancePlan $Config)
    $hasSync = Test-MaintenanceHasWorldPlacementSync $Config
    if (!$plan.Count -and !$hasSync) { throw '配布対象がありません。配布設定と選択を確認してください。' }
    return $plan
}

function Get-MaintenanceSelectedConfig {
    param(
        [Parameter(Mandatory)][hashtable]$Config,
        [string[]]$DistributionIds = $null
    )
    $selected = $Config.Clone()
    if ($null -eq $DistributionIds) { return $selected }

    $options = @(Get-MaintenanceDistributionOptions $Config)
    $byId = @{}
    foreach ($option in $options) { $byId[$option.id] = $option }

    $selectedFileIds = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    $includeSync = $false
    foreach ($id in @(ConvertTo-MaintenanceDistributionIds $DistributionIds)) {
        if (!$byId.ContainsKey($id)) { throw "配布対象IDが見つかりません: $id" }
        if ($id -ceq 'sync-world-placements') { $includeSync = $true }
        else { $null = $selectedFileIds.Add($id) }
    }

    $selected['distributions'] = @($Config['distributions'] | ForEach-Object {
        if ($_ -isnot [Collections.IDictionary]) { throw 'Each distribution entry must be a JSON object.' }
        $copy = $_.Clone()
        if ($copy['enabled'] -and !$selectedFileIds.Contains([string]$copy['id'])) {
            $copy['enabled'] = $false
        }
        $copy
    })
    if ($Config.ContainsKey('worldPlacementSync') -and $null -ne $Config['worldPlacementSync']) {
        $syncCopy = $Config['worldPlacementSync'].Clone()
        $syncCopy['enabled'] = [bool]($syncCopy['enabled'] -and $includeSync)
        $selected['worldPlacementSync'] = $syncCopy
    }
    return $selected
}

function Get-MaintenanceRunSelectedConfig {
    param(
        [Parameter(Mandatory)][hashtable]$Config,
        [string]$RunDirectory = '',
        [string[]]$DistributionIds = $null,
        [string]$ConfigurationDigest = ''
    )
    if ($RunDirectory) {
        $saved = if ($ConfigurationDigest) {
            Get-MaintenanceDeploymentSelectionRecord $RunDirectory -ConfigurationDigest $ConfigurationDigest
        } else {
            Get-MaintenanceDeploymentSelectionRecord $RunDirectory
        }
        if ($saved) {
            return [pscustomobject]@{
                SelectedConfig = (Get-MaintenanceSelectedConfig $Config -DistributionIds $saved.distributionIds)
                Saved = $saved
            }
        }
    }
    return [pscustomobject]@{
        SelectedConfig = (Get-MaintenanceSelectedConfig $Config -DistributionIds $DistributionIds)
        Saved = $null
    }
}

function Get-MaintenanceControlGateScope {
    param(
        [Parameter(Mandatory)][hashtable]$Config,
        [Parameter(Mandatory)][hashtable]$SelectedConfig,
        [string[]]$MigrationServerIds = @(),
        [bool]$MigrationEnabled = $false,
        [ValidateSet('Managed','Legacy')][string]$GateMode = 'Legacy',
        [ValidateSet('Full','DeployOnly')][string]$WorkflowMode = 'Full'
    )
    $envs = Get-MaintenanceEnvironments $Config
    $hasFiles = @($SelectedConfig['distributions'] | Where-Object { $_['enabled'] }).Count -gt 0
    $hasSync = Test-MaintenanceHasWorldPlacementSync $SelectedConfig
    $deploymentOnly = ($WorkflowMode -ceq 'DeployOnly')

    $ordinaryServerIds = [Collections.Generic.List[string]]::new()
    $runtimeServerIds = [Collections.Generic.List[string]]::new()
    $displayServerNames = [Collections.Generic.List[string]]::new()

    if ($hasFiles) {
        $ordinaryServerIds.Add($envs.Dev.Id)
        $runtimeServerIds.Add($envs.Dev.Id)
        $displayServerNames.Add($envs.Dev.Id)
    }
    if ($hasFiles -or $hasSync) {
        $ordinaryServerIds.Add($envs.Prod.Id)
        $runtimeServerIds.Add($envs.Prod.Id)
        $displayServerNames.Add($envs.Prod.Id)
    }
    if (!$deploymentOnly -and $MigrationEnabled) {
        foreach ($migrationServerId in $MigrationServerIds) {
            if (![string]::IsNullOrWhiteSpace($migrationServerId)) {
                $runtimeServerIds.Add([string]$migrationServerId)
                $displayServerNames.Add([string]$migrationServerId)
            }
        }
    }

    $serverRoots = [Collections.Generic.List[string]]::new()
    if ($hasFiles) { $serverRoots.Add($envs.Dev.RootPath) }
    $serverRoots.Add($envs.Prod.RootPath)

    $uniqueOrdinal = {
        param([Collections.Generic.List[string]]$Items)
        $seen = [Collections.Generic.Dictionary[string, string]]::new([StringComparer]::OrdinalIgnoreCase)
        $result = [Collections.Generic.List[string]]::new()
        foreach ($item in $Items) {
            if ($seen.ContainsKey($item)) {
                if ($seen[$item] -cne $item) {
                    throw "サーバーIDの大文字・小文字が一致しません: '$($seen[$item])' と '$item'。environments と migration.serverIds の表記を揃えてください。"
                }
                continue
            }
            $seen[$item] = $item
            $result.Add($item)
        }
        return @($result | Sort-Object -CaseSensitive)
    }

    return [pscustomobject]@{
        DeploymentOnly = $deploymentOnly
        HasFileDistributions = $hasFiles
        HasWorldPlacementSync = $hasSync
        OrdinaryServerIds = (& $uniqueOrdinal $ordinaryServerIds)
        RuntimeServerIds = (& $uniqueOrdinal $runtimeServerIds)
        DisplayServerNames = (& $uniqueOrdinal $displayServerNames)
        AffectedPaths = @(if ($SelectedConfig['releaseFilebase']) { $SelectedConfig.releaseFilebase.destination })
        ServerRoots = @($serverRoots | Sort-Object -Unique)
    }
}
