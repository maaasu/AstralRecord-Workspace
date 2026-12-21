function Resolve-DevServerRoot {
    param(
        [Parameter(Mandatory)]$Configuration
    )

    $workflow = if ($Configuration -is [Collections.IDictionary]) { $Configuration['devWorkflow'] } elseif ($Configuration.PSObject.Properties['devWorkflow']) { $Configuration.PSObject.Properties['devWorkflow'].Value } else { $null }
    $configuredRoot = if ($workflow -is [Collections.IDictionary]) { $workflow['serverRoot'] } elseif ($workflow -and $workflow.PSObject.Properties['serverRoot']) { $workflow.PSObject.Properties['serverRoot'].Value } else { $null }
    if ($configuredRoot -is [string] -and ![string]::IsNullOrWhiteSpace($configuredRoot)) {
        return Get-MaintenanceAbsolutePath $configuredRoot
    }
    $plugin = if ($Configuration -is [Collections.IDictionary]) { $Configuration['plugin'] } elseif ($Configuration.PSObject.Properties['plugin']) { $Configuration.PSObject.Properties['plugin'].Value } else { $null }
    $deployPath = if ($plugin -is [Collections.IDictionary]) { $plugin['deployPath'] } elseif ($plugin -and $plugin.PSObject.Properties['deployPath']) { $plugin.PSObject.Properties['deployPath'].Value } else { $null }
    if ($deployPath -is [string] -and ![string]::IsNullOrWhiteSpace($deployPath)) {
        return Get-BukkitServerRoot $deployPath
    }
    return 'C:\server\AstralRecord-Dev\10_Dev'
}

function Get-DevDeploymentFingerprint {
    param([string]$ConfigPath, [string]$Mode)

    $text = (Get-FileHash -LiteralPath $ConfigPath -Algorithm SHA256).Hash + '|' + $Mode
    $algorithm = [Security.Cryptography.SHA256]::Create()
    try {
        return [BitConverter]::ToString($algorithm.ComputeHash([Text.Encoding]::UTF8.GetBytes($text))).Replace('-', '').ToLowerInvariant()
    }
    finally { $algorithm.Dispose() }
}

function Resolve-DevRunRoot {
    param(
        [Parameter(Mandatory)][string]$ToolRoot,
        [Parameter(Mandatory)][string]$ConfigPath,
        [string]$ConfiguredRunRoot,
        [Parameter(Mandatory)][ValidateSet('MasterDataOnly')][string]$Mode
    )

    $toolDirectories = [ordered]@{
        MasterDataOnly = 'deploy/master-data-reload'
    }
    $runRoots = [ordered]@{}
    if ($ConfiguredRunRoot) {
        $ConfiguredRunRoot = Get-MaintenanceAbsolutePath $ConfiguredRunRoot
        $previousRoots = @($ConfiguredRunRoot)
        foreach ($key in $toolDirectories.Keys) {
            $runRoots[$key] = Join-Path $ConfiguredRunRoot $toolDirectories[$key]
        }
    } else {
        $previousRoots = @(
            (Join-Path (Split-Path -Parent $ConfigPath) 'runs')
        )
        foreach ($key in $toolDirectories.Keys) {
            $runRoots[$key] = Join-Path $ToolRoot (Join-Path $toolDirectories[$key] 'runs')
        }
    }
    $target = Get-MaintenanceAbsolutePath $runRoots[$Mode]
    # A run may still be pinned to its original absolute path by Control or its journal.
    $pending = @($runRoots.Values; $previousRoots) | Select-Object -Unique | ForEach-Object { Get-PendingUpdateRun $_ }
    if (@($pending).Count -gt 1) {
        throw "Multiple Dev update runs require recovery: $($pending.Directory -join ', ')"
    }
    if (!$pending) { return $target }
    $adapter = '03'
    if (($pending.AdapterId -and $pending.AdapterId -cne $adapter) -or
        ($pending.Root -ine $target -and $pending.Root -iin $runRoots.Values)) {
        throw "The previous Dev update must be recovered using its original operation: $($pending.Directory)"
    }
    return $pending.Root
}
