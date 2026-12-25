[CmdletBinding()]
param(
    [switch]$MasterDataOnly,
    [switch]$ServerAlreadyRunning,
    [switch]$ApiResourcePackOnly,
    [ValidateSet('dev','prod')][string]$ApiEnvironment = 'prod',
    [string]$ReleaseId,
    [switch]$ApiResourcePackPlan,
    [switch]$ResourcePackOnly,
    [switch]$AllowOptionalMigrations,
    [switch]$WebOnly,
    [switch]$WebBuildOnly,
    [switch]$WebPlan,
    [string]$ConfigPath,
    [string]$WorkflowRunDirectory,
    [string]$WorkflowFingerprint
)

$ErrorActionPreference = "Stop"
Set-StrictMode -Version Latest

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
. (Join-Path $scriptDir 'DevRunRoot.ps1')
if ([string]::IsNullOrWhiteSpace($ConfigPath)) {
    $ConfigPath = Join-Path $scriptDir "deploy-debug.config.json"
}
$script:iisResetCommand = $null
$script:apiDeploymentLockName = '.astralrecord-api-deploy.lock'
$script:webDeploymentLockName = '.astralrecord-web-deploy.lock'

if ($ServerAlreadyRunning -and !$MasterDataOnly) {
    throw "-ServerAlreadyRunning is only supported with -MasterDataOnly."
}
if ((($ApiResourcePackPlan -or $ResourcePackOnly -or $AllowOptionalMigrations) -and !$ApiResourcePackOnly) -or
    ($ApiResourcePackPlan -and $ResourcePackOnly) -or
    ($ApiResourcePackOnly -and ($MasterDataOnly -or $WorkflowRunDirectory -or $WorkflowFingerprint))) {
    throw 'API とリソースパックの配布モードは他の配布モードと併用できません。'
}
if ((($WebBuildOnly -or $WebPlan) -and !$WebOnly) -or
    ($WebOnly -and ($MasterDataOnly -or $ApiResourcePackOnly -or $WorkflowRunDirectory -or $WorkflowFingerprint))) {
    throw 'Web 単独配布モードは他の配布モードと併用できません。'
}
if ([bool]$WorkflowRunDirectory -ne [bool]$WorkflowFingerprint) {
    throw 'Workflow progress parameters must be supplied together for a Dev deployment.'
}

function Write-Step {
    param([string]$Message)
    Write-Host ""
    Write-Host "==> $Message" -ForegroundColor Cyan
}

function Write-DevDeploymentProgress {
    param([string]$Stage, [string]$Status)
    if (!$WorkflowRunDirectory) { return }
    $path=Join-Path $WorkflowRunDirectory 'dev-deployment-progress.json'
    $temporary="$path.tmp"
    @{schemaVersion=1;configurationFingerprint=$WorkflowFingerprint;stage=$Stage;status=$Status;
        buildIsolated=$script:devBuildIsolated;updatedAtUtc=[DateTime]::UtcNow.ToString('o')} |
        ConvertTo-Json | Set-Content -LiteralPath $temporary -Encoding UTF8
    Move-Item -LiteralPath $temporary -Destination $path -Force
}

function Test-DevBuildIsolation {
    param($Configuration)
    $outputs=@()
    foreach ($name in @('api','web')) {
        $prop=$Configuration.PSObject.Properties[$name]
        $component=if ($prop) { $prop.Value } else { $null }
        if ($component -and $component.enabled) {
            foreach ($value in @($component.projectPath,$component.buildOutputPath)) {
                if (![IO.Path]::IsPathRooted($value) -or $value.StartsWith('\\')) { return $false }
                $full=[IO.Path]::GetFullPath($value).TrimEnd('\','/')
                $cursor=$full
                while ($cursor) {
                    if ((Test-Path -LiteralPath $cursor) -and ((Get-Item -LiteralPath $cursor -Force).Attributes -band [IO.FileAttributes]::ReparsePoint)) { return $false }
                    $cursor=[IO.Path]::GetDirectoryName($cursor)
                }
                $outputs += $full
            }
        }
    }
    foreach ($name in @('api','web','fileDatabase')) {
        $prop=$Configuration.PSObject.Properties[$name]
        $component=if ($prop) { $prop.Value } else { $null }
        if (!$component -or !$component.enabled) { continue }
        $destination=[IO.Path]::GetFullPath($component.deployPath).TrimEnd('\','/')
        foreach ($output in $outputs) {
            if ($output.Equals($destination,[StringComparison]::OrdinalIgnoreCase) -or
                $output.StartsWith($destination+'\',[StringComparison]::OrdinalIgnoreCase) -or
                $destination.StartsWith($output+'\',[StringComparison]::OrdinalIgnoreCase)) { return $false }
        }
    }
    return $true
}

function Test-CommandExists {
    param([string]$Name)
    return [bool](Get-Command $Name -ErrorAction SilentlyContinue)
}

function Resolve-IisResetCommand {
    param($IisConfig)

    if ($null -eq $IisConfig -or -not $IisConfig.enabled) {
        return $null
    }

    if (-not [string]::IsNullOrWhiteSpace($IisConfig.executablePath)) {
        if (-not (Test-Path -LiteralPath $IisConfig.executablePath)) {
            throw "Configured iisreset executable was not found: $($IisConfig.executablePath)"
        }

        return $IisConfig.executablePath
    }

    $command = Get-Command "iisreset" -ErrorAction SilentlyContinue
    if ($null -ne $command) {
        return $command.Source
    }

    $wellKnownPaths = @(
        "C:\Windows\System32\iisreset.exe",
        "C:\Windows\SysWOW64\iisreset.exe"
    )

    foreach ($path in $wellKnownPaths) {
        if (Test-Path -LiteralPath $path) {
            return $path
        }
    }

    throw "iisreset.exe was not found. Disable IIS control in deploy-debug.config.json or set iis.executablePath."
}

function Assert-PathExists {
    param(
        [string]$Label,
        [string]$Path
    )

    if (-not (Test-Path -LiteralPath $Path)) {
        throw "$Label not found: $Path"
    }
}

function Invoke-RobocopyMirror {
    param(
        [string]$Source,
        [string]$Destination,
        [string[]]$ExcludeDirectories = @(),
        [string[]]$ExcludeFiles = @(),
        [switch]$ExcludeJunctions
    )

    Assert-PathExists -Label "Source path" -Path $Source

    if (-not (Test-Path -LiteralPath $Destination)) {
        New-Item -ItemType Directory -Path $Destination | Out-Null
    }

    $arguments = @(
        $Source,
        $Destination,
        "/MIR",
        "/R:2",
        "/W:2",
        "/NFL",
        "/NDL",
        "/NP",
        "/NJH",
        "/NJS"
    )

    if ($ExcludeDirectories.Count -gt 0) {
        $arguments += "/XD"
        $arguments += $ExcludeDirectories
    }

    if ($ExcludeFiles.Count -gt 0) {
        $arguments += "/XF"
        $arguments += $ExcludeFiles
    }
    if ($ExcludeJunctions) { $arguments += '/XJ' }

    # Robocopy uses exit codes 1–7 for successful copy results as well as 0.
    $PSNativeCommandUseErrorActionPreference = $false
    & robocopy @arguments
    $exitCode = $LASTEXITCODE

    if ($exitCode -lt 0 -or $exitCode -ge 8) {
        throw "robocopy failed with exit code $exitCode. Source=$Source Destination=$Destination"
    }
    $global:LASTEXITCODE = 0
}

function Enter-ApiDeploymentLock {
    param([string]$Path, [switch]$BuildOutput)

    Enter-DotNetDeploymentLock -Path $Path -Name 'API' -LockName $script:apiDeploymentLockName -BuildOutput:$BuildOutput
}

function Enter-DotNetDeploymentLock {
    param([string]$Path, [string]$Name, [string]$LockName, [switch]$BuildOutput, [switch]$AllowOffline)

    if ($BuildOutput) {
        $null = [IO.Directory]::CreateDirectory($Path)
    } elseif (!(Test-Path -LiteralPath $Path -PathType Container)) {
        throw "$Name 配置先が見つかりません: $Path"
    }
    $lockPath = Join-Path $Path $LockName
    try { $lock = [IO.File]::Open($lockPath, 'OpenOrCreate', 'ReadWrite', 'None') }
    catch { throw "$Name の排他ロックを取得できません: $lockPath。$($_.Exception.Message)" }
    try {
        if (!$BuildOutput -and !$AllowOffline -and (Test-Path -LiteralPath (Join-Path $Path 'app_offline.htm'))) {
            throw "$Name は app_offline.htm により既に停止しています。配布前に停止の理由と配置状態を確認してください。"
        }
        return $lock
    }
    catch {
        $lock.Dispose()
        throw
    }
}

function Backup-DeployTarget {
    param(
        $Component,
        [string[]]$AdditionalExcludedFiles = @(),
        [string[]]$AdditionalExcludedDirectories = @(),
        [switch]$ExcludeJunctions
    )

    if (-not $Component.backup.enabled) {
        return
    }

    $deployPath = $Component.deployPath
    $backupPath = Join-Path $deployPath $Component.backup.folderName

    Assert-PathExists -Label "Deploy path" -Path $deployPath

    if (-not (Test-Path -LiteralPath $backupPath)) {
        New-Item -ItemType Directory -Path $backupPath | Out-Null
    }

    $excludeFiles = @($AdditionalExcludedFiles)
    $excludeFileProperty = $Component.backup.PSObject.Properties['excludeFilePatterns']
    if ($null -ne $excludeFileProperty -and $null -ne $excludeFileProperty.Value) {
        $excludeFiles += @($excludeFileProperty.Value)
    }

    Write-Step "Backing up $deployPath to $backupPath"
    Invoke-RobocopyMirror -Source $deployPath -Destination $backupPath `
        -ExcludeDirectories (@($backupPath) + $AdditionalExcludedDirectories) -ExcludeFiles $excludeFiles -ExcludeJunctions:$ExcludeJunctions
}

function Assert-TokenFileReady {
    param($Component)

    $tokenFileName = [string]$Component.tokenFileName
    if ([string]::IsNullOrWhiteSpace($tokenFileName) -or [IO.Path]::IsPathRooted($tokenFileName) -or $tokenFileName.Contains("..")) {
        throw "API tokenFileName must be a non-empty relative file name."
    }

    $tokenPath = Join-Path $Component.deployPath $tokenFileName
    Assert-PathExists -Label "Discord token file" -Path $tokenPath
    $token = Get-Content -LiteralPath $tokenPath -Raw -Encoding UTF8 -ErrorAction Stop
    if ([string]::IsNullOrWhiteSpace($token)) {
        throw "Discord token file is empty: $tokenFileName"
    }
}

function Get-RequiredPropertyValue {
    param(
        [object]$Object,
        [string]$PropertyName,
        [string]$Label
    )

    if ($null -eq $Object) {
        throw "$Label is missing."
    }

    $property = $Object.PSObject.Properties[$PropertyName]
    if ($null -eq $property -or $null -eq $property.Value) {
        throw "$Label is missing."
    }

    return $property.Value
}

function Read-JsonFile {
    param(
        [string]$Label,
        [string]$Path
    )

    Assert-PathExists -Label $Label -Path $Path

    try {
        return Get-Content -LiteralPath $Path -Raw -Encoding UTF8 -ErrorAction Stop | ConvertFrom-Json -ErrorAction Stop
    }
    catch {
        throw "$Label is not valid JSON: $Path"
    }
}

function ConvertTo-AbsoluteHttpsUri {
    param(
        [string]$Value,
        [string]$Label
    )

    [Uri]$uri = $null
    if ([string]::IsNullOrWhiteSpace($Value) -or
        -not [Uri]::TryCreate($Value, [UriKind]::Absolute, [ref]$uri) -or
        $uri.Scheme -ne [Uri]::UriSchemeHttps) {
        throw "$Label must be an absolute HTTPS URL."
    }

    return $uri
}

function Assert-SkillTreeMigrationKeyReady {
    param([object]$ApiComponent)

    Write-Step "Validating skill tree migration credential"
    $apiSettingsPath = Join-Path $ApiComponent.deployPath "appsettings.json"
    $apiSettings = Read-JsonFile -Label "API production appsettings.json" -Path $apiSettingsPath
    $apiKeySection = Get-RequiredPropertyValue -Object $apiSettings -PropertyName "ApiKey" -Label "API ApiKey section"
    $apiKey = [string](Get-RequiredPropertyValue -Object $apiKeySection -PropertyName "Key" -Label "API ApiKey:Key")
    $runtimeSection = Get-RequiredPropertyValue -Object $apiSettings -PropertyName "SkillTreeRuntime" -Label "API SkillTreeRuntime section"
    $runtimeKey = [string](Get-RequiredPropertyValue -Object $runtimeSection -PropertyName "Key" -Label "API SkillTreeRuntime:Key")
    $migrationKey = [string](Get-RequiredPropertyValue -Object $runtimeSection -PropertyName "MigrationKey" -Label "API SkillTreeRuntime:MigrationKey")
    if ([string]::IsNullOrWhiteSpace($migrationKey)) {
        throw "API SkillTreeRuntime:MigrationKey must not be empty."
    }
    if ($migrationKey -ceq $runtimeKey -or $migrationKey -ceq $apiKey) {
        throw "API SkillTreeRuntime:MigrationKey must differ from the runtime key and shared API key."
    }

    Write-Step "Skill tree migration credential is ready"
}

function Assert-ReleaseManagementReady {
    param(
        [object]$ApiComponent,
        [object]$WebComponent
    )

    Write-Step "Validating release management production settings"
    Assert-TokenFileReady -Component $ApiComponent

    $expectedBaseUrl = [string](Get-RequiredPropertyValue -Object $WebComponent -PropertyName "expectedApiBaseUrl" -Label "web.expectedApiBaseUrl")
    $expectedBaseUri = ConvertTo-AbsoluteHttpsUri -Value $expectedBaseUrl -Label "web.expectedApiBaseUrl"

    $apiSettingsPath = Join-Path $ApiComponent.deployPath "appsettings.json"
    $webSettingsPath = Join-Path $WebComponent.deployPath "appsettings.json"
    $apiSettings = Read-JsonFile -Label "API production appsettings.json" -Path $apiSettingsPath
    $webSettings = Read-JsonFile -Label "WEB production appsettings.json" -Path $webSettingsPath

    $apiKeySection = Get-RequiredPropertyValue -Object $apiSettings -PropertyName "ApiKey" -Label "API ApiKey section"
    $apiKey = [string](Get-RequiredPropertyValue -Object $apiKeySection -PropertyName "Key" -Label "API ApiKey:Key")
    if ([string]::IsNullOrWhiteSpace($apiKey)) {
        throw "API ApiKey:Key must not be empty."
    }

    $webApiSection = Get-RequiredPropertyValue -Object $webSettings -PropertyName "AstralRecordApi" -Label "WEB AstralRecordApi section"
    $actualBaseUrl = [string](Get-RequiredPropertyValue -Object $webApiSection -PropertyName "BaseUrl" -Label "WEB AstralRecordApi:BaseUrl")
    $actualBaseUri = ConvertTo-AbsoluteHttpsUri -Value $actualBaseUrl -Label "WEB AstralRecordApi:BaseUrl"
    if (-not [string]::Equals(
            $actualBaseUri.AbsoluteUri.TrimEnd('/'),
            $expectedBaseUri.AbsoluteUri.TrimEnd('/'),
            [StringComparison]::OrdinalIgnoreCase)) {
        throw "WEB AstralRecordApi:BaseUrl does not match the configured production API URL. Expected=$($expectedBaseUri.AbsoluteUri.TrimEnd('/')) Actual=$($actualBaseUri.AbsoluteUri.TrimEnd('/'))"
    }

    $webApiKey = [string](Get-RequiredPropertyValue -Object $webApiSection -PropertyName "ApiKey" -Label "WEB AstralRecordApi:ApiKey")
    if ([string]::IsNullOrWhiteSpace($webApiKey)) {
        throw "WEB AstralRecordApi:ApiKey must not be empty."
    }

    if ($apiKey -cne $webApiKey) {
        throw "API ApiKey:Key and WEB AstralRecordApi:ApiKey do not match."
    }

    $releaseNotesSection = Get-RequiredPropertyValue -Object $webSettings -PropertyName "ReleaseNotes" -Label "WEB ReleaseNotes section"
    $syncOnStartup = Get-RequiredPropertyValue -Object $releaseNotesSection -PropertyName "SyncOnStartup" -Label "WEB ReleaseNotes:SyncOnStartup"
    if ($syncOnStartup -isnot [bool] -or -not $syncOnStartup) {
        throw "WEB ReleaseNotes:SyncOnStartup must be true."
    }

    Write-Step "Release management production settings are ready"
}

function Enter-AppOffline {
    param($Component, [string]$Name, [switch]$NewOnly, [ref]$RecoveryRequired)

    $offlinePath = Join-Path $Component.deployPath "app_offline.htm"
    $content = @"
<html>
<head><title>$Name deploying</title></head>
<body>$Name is being deployed.</body>
</html>
"@

    Write-Step "Putting $Name offline"
    if ($NewOnly) {
        try { $offlineFile = [IO.File]::Open($offlinePath, 'CreateNew', 'Write', 'Read') }
        catch [IO.IOException] {
            if (Test-Path -LiteralPath $offlinePath) { throw "$Name の app_offline.htm が既に存在します。" }
            throw
        }
        try {
            if ($RecoveryRequired) { $RecoveryRequired.Value = $true }
            $offlineFile.Write([Text.Encoding]::UTF8.GetBytes($content))
        } finally { $offlineFile.Dispose() }
    } else {
        Set-Content -LiteralPath $offlinePath -Value $content -Encoding UTF8
    }
    Start-Sleep -Seconds 5

    return $offlinePath
}

function Exit-AppOffline {
    param([string]$Path)

    if (-not [string]::IsNullOrWhiteSpace($Path) -and (Test-Path -LiteralPath $Path)) {
        Remove-Item -LiteralPath $Path -Force
    }
}

function Publish-DotNetProject {
    param($Component, [string]$Name)

    Assert-PathExists -Label "$Name project" -Path $Component.projectPath

    Write-Step "Publishing $Name"
    & dotnet publish $Component.projectPath --configuration Release --output $Component.buildOutputPath
    if ($LASTEXITCODE -ne 0) {
        throw "dotnet publish failed for $Name."
    }
}

function Publish-ResourcePacks {
    param($Component)

    Write-Step "Building Minecraft resource packs for API"
    $buildScript = Join-Path $scriptDir '../../../50_resourcepack/scripts/build-resourcepack.ps1'
    $output = Join-Path $Component.buildOutputPath 'resource-packs'
    $archiveNamePattern = '^([a-f0-9]{40}\.zip|[a-f0-9]{64}\.mcpack)$'
    New-Item -ItemType Directory -Path $output -Force | Out-Null
    & $buildScript -OutputDirectory $output

    $java = Join-Path $output 'AstralRecordResourcePack.zip'
    $bedrock = Join-Path $output 'AstralRecordResourcePack.mcpack'
    $archive = [IO.Compression.ZipFile]::OpenRead($bedrock)
    try {
        $reader = [IO.StreamReader]::new($archive.GetEntry('manifest.json').Open())
        try {
            $bedrockManifest = $reader.ReadToEnd() | ConvertFrom-Json
        }
        finally {
            $reader.Dispose()
        }
    }
    finally {
        $archive.Dispose()
    }

    $sha1 = (Get-FileHash -LiteralPath $java -Algorithm SHA1).Hash.ToLowerInvariant()
    $sha256 = (Get-FileHash -LiteralPath $bedrock -Algorithm SHA256).Hash.ToLowerInvariant()
    $uuid = ([guid]::Parse($bedrockManifest.header.uuid)).ToString()
    $sunbirdPresentation = $null
    $mossZombiePresentation = $null
    $seleneaPresentation = $null
    $archmagePhoenixPresentation = $null
    $nyxeronPresentation = $null
    $itemTooltips = $null
    $skillTooltips = $null
    $weaponAttackProjectiles = $null
    $skillEffects = $null
    $combatRewardPlaque = $null
    $receptionDisplay = $null
    $hotbarEmptySlot = $null
    $skillCastHud = $null
    $orbRemotePanel = $null
    $statusSheetPanel = $null
    $equipmentPanel = $null
    $skillAndBestiaryPanels = $null
    $menuLayoutPanels = $null
    $dungeonReturnPortal = $null
    $stellaSeedPortal = $null
    $stellaMapTable = $null
    $challengeCountdown = $null
    $challengeEntry = $null
    $challengePanel = $null
    $menuPanel = $null
    $dungeonGeneration = $null
    $dungeonClearSound = $null
    $levelUpSounds = $null
    $skillSounds = $null
    $skillVisuals = $null
    $gatheringPresentation = $null
    $campfireRecovery = $null
    $mobOverhead = $null
    $mobCombatCues = $null
    $profileHud = $null
    $questTrackingHud = $null
    $actionRingCooldownHud = $null
    $actionRingLabel = $null
    $dodgeChargesHud = $null
    $locationHud = $null
    $fishingRodTip = $null
    $wideCombatMeter = $null
    $wornHelmetModels = $null
    $archive = [IO.Compression.ZipFile]::OpenRead($java)
    try {
        $panelEntry = $archive.GetEntry('action-ring-panel.sha256')
        if ($null -eq $panelEntry -or $panelEntry.Length -ne 64) { throw 'Missing action ring panel revision in Java pack.' }
        $reader = [IO.StreamReader]::new($panelEntry.Open())
        try { $panelRevision = $reader.ReadToEnd() }
        finally { $reader.Dispose() }
        if ($panelRevision -cnotmatch '^[a-f0-9]{64}$') { throw 'Invalid action ring panel revision.' }
        $ringLabelEntry = $archive.GetEntry('action-ring-label-version.txt')
        if ($null -ne $ringLabelEntry) {
            $reader = [IO.StreamReader]::new($ringLabelEntry.Open())
            try { $actionRingLabel = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($actionRingLabel -cnotin @('1', '2', '3', '4')) { throw 'Invalid action ring label version marker.' }
            $ringLabelAssets = @(
                'assets/astralrecord/font/action_ring_label.json'
                'assets/astralrecord/textures/font/action_ring_label.png'
            )
            if ($actionRingLabel -cin @('2', '3', '4')) {
                $ringLabelAssets += @(
                    'assets/astralrecord/textures/font/action_ring_label_icons.png'
                    'assets/astralrecord/font/action_ring_vfx.json'
                    'assets/astralrecord/textures/font/action_ring_vfx.png'
                    'assets/astralrecord/textures/font/action_ring_vfx_icons.png'
                )
            }
            foreach ($asset in $ringLabelAssets) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing action ring label asset: $asset" }
            }
            if ($actionRingLabel -cin @('2', '3', '4')) {
                if ($actionRingLabel -cin @('3', '4')) {
                    $vfxFontEntry = $archive.GetEntry('assets/astralrecord/font/action_ring_vfx.json')
                    $vfxFontReader = [IO.StreamReader]::new($vfxFontEntry.Open())
                    try { $vfxFontJson = $vfxFontReader.ReadToEnd() }
                    finally { $vfxFontReader.Dispose() }
                    if (!$vfxFontJson.ToLowerInvariant().Contains('\ue208')) {
                        throw 'Missing v3 retract sprite U+E208 in action_ring_vfx.json.'
                    }
                }
                foreach ($shaderAsset in @(
                    'assets/minecraft/shaders/core/rendertype_text.vsh'
                    'quest_hud_84/assets/minecraft/shaders/core/rendertype_text.vsh'
                    'quest_hud_88/assets/minecraft/shaders/core/text.vsh'
                    'quest_hud_97/assets/minecraft/shaders/core/text.vsh'
                )) {
                    $shaderEntry = $archive.GetEntry($shaderAsset)
                    if ($null -eq $shaderEntry) { throw "Missing action ring VFX shader: $shaderAsset" }
                    $shaderReader = [IO.StreamReader]::new($shaderEntry.Open())
                    try { $shaderSource = $shaderReader.ReadToEnd() }
                    finally { $shaderReader.Dispose() }
                    if (!$shaderSource.Contains('// BEGIN ASTRALRECORD ACTION RING VFX')) {
                        throw "Missing action ring VFX shader block: $shaderAsset"
                    }
                    if ($actionRingLabel -cin @('3', '4')) {
                        if (!$shaderSource.Contains('arAlphaDriven')) {
                            throw "Missing v3 continuous confirm VFX logic in shader: $shaderAsset"
                        }
                        if ($shaderAsset -ceq 'quest_hud_97/assets/minecraft/shaders/core/text.vsh' -and !$shaderSource.Contains('minecraft:globals.glsl')) {
                            throw "Missing globals.glsl GameTime include in 26.3 shader: $shaderAsset"
                        }
                    }
                    if ($actionRingLabel -ceq '4' -and !$shaderSource.Contains('// BEGIN ASTRALRECORD HUD OPACITY')) {
                        throw "Missing v4 HUD opacity block in shader: $shaderAsset"
                    }
                }
            }
        }
        $guiEntry = $archive.GetEntry('gui-theme-version.txt')
        if ($null -eq $guiEntry -or $guiEntry.Length -ne 1) { throw 'Missing GUI theme version in Java pack.' }
        $reader = [IO.StreamReader]::new($guiEntry.Open())
        try { $guiTheme = $reader.ReadToEnd() }
        finally { $reader.Dispose() }
        if ($guiTheme -cne '1') { throw 'Unsupported GUI theme version.' }
        $soundsEntry = $archive.GetEntry('gameplay-sounds-version.txt')
        if ($null -eq $soundsEntry -or $soundsEntry.Length -ne 1) { throw 'Missing gameplay sounds version in Java pack.' }
        $reader = [IO.StreamReader]::new($soundsEntry.Open())
        try { $gameplaySounds = $reader.ReadToEnd() }
        finally { $reader.Dispose() }
        if ($gameplaySounds -cne '1') { throw 'Unsupported gameplay sounds version.' }
        $combatRewardPlaqueEntry = $archive.GetEntry('combat-reward-plaque-version.txt')
        if ($null -ne $combatRewardPlaqueEntry) {
            if ($combatRewardPlaqueEntry.Length -ne 1) { throw 'Invalid combat reward plaque version marker.' }
            $reader = [IO.StreamReader]::new($combatRewardPlaqueEntry.Open())
            try { $combatRewardPlaque = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($combatRewardPlaque -cne '2') { throw 'Unsupported combat reward plaque version.' }
            $plaqueAssets = @(
                'assets/astralrecord/font/combat_reward_plaque.json'
                'assets/astralrecord/textures/font/combat_reward_plaque_icons.png'
                'assets/astralrecord/textures/font/combat_reward_plaque_divider.png'
                foreach ($style in @('normal', 'rare', 'rare_glint', 'common', 'field_boss', 'dungeon_boss')) {
                    foreach ($lineCount in 5..10) {
                        "assets/astralrecord/textures/font/combat_reward_plaque_${style}_$lineCount.png"
                    }
                }
            )
            foreach ($asset in $plaqueAssets) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing combat reward plaque asset in Java pack: $asset" }
            }
        }

        $generationEntry = $archive.GetEntry('dungeon-generation-version.txt')
        if ($null -ne $generationEntry) {
            if ($generationEntry.Length -ne 1) { throw 'Invalid dungeon generation version marker.' }
            $reader = [IO.StreamReader]::new($generationEntry.Open())
            try { $dungeonGeneration = $reader.ReadToEnd() } finally { $reader.Dispose() }
            if ($dungeonGeneration -cne '1') { throw 'Unsupported dungeon generation version.' }
            foreach ($path in @(
                'assets/astralrecord/font/dungeon_generation.json'
                'assets/astralrecord/textures/font/dungeon_generation_board.png'
                'assets/astralrecord/textures/font/dungeon_generation_tiles.png'
            )) {
                $entry = $archive.GetEntry($path)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing dungeon generation asset in Java pack: $path" }
            }
        }
        $countdownEntry = $archive.GetEntry('challenge-countdown-version.txt')
        $dungeonClearEntry = $archive.GetEntry('dungeon-clear-sound-version.txt')
        if ($null -ne $dungeonClearEntry) {
            if ($dungeonClearEntry.Length -ne 1) { throw 'Invalid dungeon clear sound version marker.' }
            $reader = [IO.StreamReader]::new($dungeonClearEntry.Open())
            try { $dungeonClearSound = $reader.ReadToEnd() } finally { $reader.Dispose() }
            if ($dungeonClearSound -cne '1') { throw 'Unsupported dungeon clear sound version.' }
            $dungeonClearOgg = $archive.GetEntry('assets/astralrecord/sounds/dungeon/clear.ogg')
            if ($null -eq $dungeonClearOgg -or $dungeonClearOgg.Length -eq 0) {
                throw 'Missing dungeon clear sound in Java pack.'
            }
        }
        $levelUpEntry = $archive.GetEntry('level-up-sounds-version.txt')
        if ($null -ne $levelUpEntry) {
            if ($levelUpEntry.Length -ne 1) { throw 'Invalid level-up sounds version marker.' }
            $reader = [IO.StreamReader]::new($levelUpEntry.Open())
            try { $levelUpSounds = $reader.ReadToEnd() } finally { $reader.Dispose() }
            if ($levelUpSounds -cne '1') { throw 'Unsupported level-up sounds version.' }
            foreach ($cue in @('player', 'reincarnation', 'class')) {
                $entry = $archive.GetEntry("assets/astralrecord/sounds/level_up/$cue.ogg")
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing level-up sound in Java pack: $cue" }
            }
        }
        $skillSoundsEntry = $archive.GetEntry('skill-sounds-version.txt')
        if ($null -ne $skillSoundsEntry) {
            if ($skillSoundsEntry.Length -ne 1) { throw 'Invalid skill sounds version marker.' }
            $reader = [IO.StreamReader]::new($skillSoundsEntry.Open())
            try { $skillSounds = $reader.ReadToEnd() } finally { $reader.Dispose() }
            if ($skillSounds -cnotin @('1', '2')) { throw 'Unsupported skill sounds version.' }
            $requiredSounds = @('adventurer_astral_edge/sweep', 'adventurer_astral_edge/hit', 'adventurer_astral_edge/thrust')
            if ($skillSounds -ceq '2') {
                $requiredSounds += @(
                    'adventurer_smash/swing', 'adventurer_smash/impact',
                    'adventurer_quick_shot/shoot', 'adventurer_quick_shot/hit',
                    'adventurer_blast_arrow/shoot', 'adventurer_blast_arrow/explode',
                    'adventurer_mana_burst/cast',
                    'adventurer_lightning_bolt/cast', 'adventurer_lightning_bolt/impact', 'adventurer_lightning_bolt/chain')
            }
            foreach ($cue in $requiredSounds) {
                $entry = $archive.GetEntry("assets/astralrecord/sounds/skill/$cue.ogg")
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing skill sound in Java pack: $cue" }
            }
        }
        $gatheringEntry = $archive.GetEntry('gathering-presentation-version.txt')
        if ($null -ne $gatheringEntry) {
            if ($gatheringEntry.Length -ne 1) { throw 'Invalid gathering presentation version marker.' }
            $reader = [IO.StreamReader]::new($gatheringEntry.Open())
            try { $gatheringPresentation = $reader.ReadToEnd() } finally { $reader.Dispose() }
            if ($gatheringPresentation -cne '1') { throw 'Unsupported gathering presentation version.' }
            foreach ($cue in @('mining_hit', 'mining_break', 'harvesting_hit', 'harvesting_break', 'spawn')) {
                $entry = $archive.GetEntry("assets/astralrecord/sounds/gathering/$cue.ogg")
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing gathering sound in Java pack: $cue" }
            }
            foreach ($visual in @('gathering_node_mining', 'gathering_node_harvesting')) {
                foreach ($asset in @(
                    "assets/astralrecord/items/$visual.json",
                    "assets/astralrecord/models/gathering/$visual.json",
                    "assets/astralrecord/textures/item/gathering/$visual.png",
                    "assets/astralrecord/textures/item/gathering/$visual.png.mcmeta",
                    "assets/astralrecord/textures/item/gathering/${visual}_ring.png",
                    "assets/astralrecord/textures/item/gathering/${visual}_ring.png.mcmeta")) {
                    $entry = $archive.GetEntry($asset)
                    if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing gathering visual asset in Java pack: $asset" }
                }
            }
        }
        $skillVisualsEntry = $archive.GetEntry('skill-visuals-version.txt')
        if ($null -ne $skillVisualsEntry) {
            if ($skillVisualsEntry.Length -ne 1) { throw 'Invalid skill visuals version marker.' }
            $reader = [IO.StreamReader]::new($skillVisualsEntry.Open())
            try { $skillVisuals = $reader.ReadToEnd() } finally { $reader.Dispose() }
            if ($skillVisuals -cnotin @('1', '2')) { throw 'Unsupported skill visuals version.' }
            $requiredVisuals = @(
                'assets/astralrecord/items/skill_astral_edge_slash.json',
                'assets/astralrecord/items/skill_astral_edge_slash_trail.json',
                'assets/astralrecord/items/skill_astral_edge_thrust.json',
                'assets/astralrecord/items/skill_astral_edge_impact.json',
                'assets/astralrecord/font/skill_vfx.json',
                'assets/astralrecord/textures/font/skill_vfx.png')
            if ($skillVisuals -ceq '2') {
                $requiredVisuals += @(
                    'assets/astralrecord/items/skill_smash_arc.json',
                    'assets/astralrecord/items/skill_smash_shockwave.json',
                    'assets/astralrecord/items/skill_quick_shot_bolt.json',
                    'assets/astralrecord/items/skill_quick_shot_impact.json',
                    'assets/astralrecord/items/skill_blast_arrow_bolt.json',
                    'assets/astralrecord/items/skill_blast_arrow_explosion.json',
                    'assets/astralrecord/items/skill_mana_burst_wave.json',
                    'assets/astralrecord/items/skill_mana_burst_hit.json',
                    'assets/astralrecord/items/skill_lightning_bolt_orb.json',
                    'assets/astralrecord/items/skill_lightning_bolt_chain.json',
                    'assets/astralrecord/items/skill_lightning_bolt_impact.json')
            }
            foreach ($path in $requiredVisuals) {
                $asset = $archive.GetEntry($path)
                if ($null -eq $asset -or $asset.Length -eq 0) { throw "Missing skill visual asset in Java pack: $path" }
            }
        }
        $mobOverheadEntry = $archive.GetEntry('mob-overhead-version.txt')
        if ($null -ne $mobOverheadEntry) {
            if ($mobOverheadEntry.Length -ne 1) { throw 'Invalid mob overhead version marker.' }
            $reader = [IO.StreamReader]::new($mobOverheadEntry.Open())
            try { $mobOverhead = $reader.ReadToEnd() } finally { $reader.Dispose() }
            if ($mobOverhead -cne '1') { throw 'Unsupported mob overhead version.' }
            foreach ($path in @('assets/astralrecord/font/mob_overhead.json',
                'assets/astralrecord/textures/font/mob_overhead.png')) {
                $asset = $archive.GetEntry($path)
                if ($null -eq $asset -or $asset.Length -eq 0) { throw "Missing mob overhead asset in Java pack: $path" }
            }
        }
        # Thin gauges, the cast warning and ground telegraphs extend the mob overhead font (Java only).
        $mobCombatCuesEntry = $archive.GetEntry('mob-combat-cues-version.txt')
        if ($null -ne $mobCombatCuesEntry) {
            if ($null -eq $mobOverhead) { throw 'Mob combat cues require the mob overhead assets.' }
            if ($mobCombatCuesEntry.Length -ne 1) { throw 'Invalid mob combat cues version marker.' }
            $reader = [IO.StreamReader]::new($mobCombatCuesEntry.Open())
            try { $mobCombatCues = $reader.ReadToEnd() } finally { $reader.Dispose() }
            if ($mobCombatCues -cnotin @('2', '3')) { throw 'Unsupported mob combat cues version.' }
            $mobCombatCuesAssets = @('assets/astralrecord/textures/font/mob_overhead_warning.png',
                'assets/astralrecord/textures/font/mob_overhead_gauge.png',
                'assets/astralrecord/textures/font/mob_overhead_shield.png',
                'assets/astralrecord/textures/font/mob_overhead_cast.png')
            foreach ($name in @('mob_telegraph_lane', 'mob_telegraph_lane_fill', 'mob_telegraph_circle', 'mob_telegraph_circle_fill')) {
                $mobCombatCuesAssets += "assets/astralrecord/items/$name.json", "assets/astralrecord/models/item/$name.json",
                    "assets/astralrecord/textures/item/$name.png"
            }
            if ($mobCombatCues -ceq '3') {
                foreach ($name in @('mob_telegraph_surface', 'mob_telegraph_surface_fill', 'mob_telegraph_ring_border',
                        'mob_telegraph_wedge', 'mob_telegraph_wedge_fill')) {
                    $mobCombatCuesAssets += "assets/astralrecord/items/$name.json", "assets/astralrecord/models/item/$name.json",
                        "assets/astralrecord/textures/item/$name.png"
                }
                foreach ($name in @('mob_telegraph_beam', 'mob_telegraph_beam_fill', 'mob_telegraph_sphere', 'mob_telegraph_sphere_fill',
                        'mob_telegraph_cuboid', 'mob_telegraph_cuboid_fill', 'mob_telegraph_cylinder', 'mob_telegraph_cylinder_fill')) {
                    $mobCombatCuesAssets += "assets/astralrecord/items/$name.json", "assets/astralrecord/models/item/$name.json"
                }
                $mobCombatCuesAssets += 'assets/astralrecord/textures/item/mob_telegraph_box_face.png',
                    'assets/astralrecord/textures/item/mob_telegraph_box_fill.png'
            }
            foreach ($path in $mobCombatCuesAssets) {
                $asset = $archive.GetEntry($path)
                if ($null -eq $asset -or $asset.Length -eq 0) { throw "Missing mob combat cues asset in Java pack: $path" }
            }
        }
        $campfireEntry = $archive.GetEntry('campfire-recovery-version.txt')
        if ($null -ne $campfireEntry) {
            if ($campfireEntry.Length -ne 1) { throw 'Invalid campfire recovery version marker.' }
            $reader = [IO.StreamReader]::new($campfireEntry.Open())
            try { $campfireRecovery = $reader.ReadToEnd() } finally { $reader.Dispose() }
            if ($campfireRecovery -cne '1') { throw 'Unsupported campfire recovery version.' }
            foreach ($path in @('assets/astralrecord/font/campfire_recovery.json',
                'assets/astralrecord/textures/font/campfire_recovery.png',
                'assets/astralrecord/sounds/campfire/recover.ogg')) {
                $asset = $archive.GetEntry($path)
                if ($null -eq $asset -or $asset.Length -eq 0) { throw "Missing campfire recovery asset in Java pack: $path" }
            }
        }
        if ($null -ne $countdownEntry) {
            if ($countdownEntry.Length -ne 1) { throw 'Invalid countdown version marker.' }
            $reader = [IO.StreamReader]::new($countdownEntry.Open())
            try { $challengeCountdown = $reader.ReadToEnd() } finally { $reader.Dispose() }
            if ($challengeCountdown -cne '1') { throw 'Unsupported countdown version.' }
            $countdownAssets = @('assets/astralrecord/font/challenge_countdown.json',
                'assets/astralrecord/font/challenge_countdown_name.json',
                'assets/astralrecord/textures/font/challenge_countdown_name.png')
            foreach ($kind in @('boss', 'dungeon')) {
                foreach ($seconds in 0..10) { $countdownAssets += "assets/astralrecord/textures/gui/challenge_countdown/${kind}_${seconds}.png" }
            }
            foreach ($cue in @('tick', 'three', 'two', 'one', 'start')) {
                $countdownAssets += "assets/astralrecord/sounds/challenge/countdown/$cue.ogg"
            }
            foreach ($asset in $countdownAssets) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing countdown asset: $asset" }
            }
        }
        $challengeEntryMarker = $archive.GetEntry('challenge-entry-version.txt')
        if ($null -ne $challengeEntryMarker) {
            if ($null -eq $challengeCountdown -or $null -eq $dungeonGeneration) {
                throw 'The challenge entry presentation requires the countdown and dungeon generation assets.'
            }
            if ($challengeEntryMarker.Length -ne 1) { throw 'Invalid challenge entry version marker.' }
            $reader = [IO.StreamReader]::new($challengeEntryMarker.Open())
            try { $challengeEntry = $reader.ReadToEnd() } finally { $reader.Dispose() }
            if ($challengeEntry -cne '1') { throw 'Unsupported challenge entry version.' }
            foreach ($path in @('assets/astralrecord/font/challenge_entry.json',
                    'assets/astralrecord/font/challenge_entry_map.json',
                    'assets/astralrecord/textures/font/challenge_entry.png')) {
                $entry = $archive.GetEntry($path)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing challenge entry asset in Java pack: $path" }
            }
        }
        $challengePanelMarker = $archive.GetEntry('challenge-panel-version.txt')
        if ($null -ne $challengePanelMarker) {
            if ($challengePanelMarker.Length -ne 1) { throw 'Invalid challenge panel version marker.' }
            $reader = [IO.StreamReader]::new($challengePanelMarker.Open())
            try { $challengePanel = $reader.ReadToEnd() } finally { $reader.Dispose() }
            if ($challengePanel -cne '1') { throw 'Unsupported challenge panel version.' }
            foreach ($path in @('assets/astralrecord/font/challenge_panel.json',
                    'assets/astralrecord/font/challenge_panel_d_name.json',
                    'assets/astralrecord/font/challenge_panel_b_name.json',
                    'assets/astralrecord/font/challenge_panel/noto_sans_jp_500.ttf',
                    'assets/astralrecord/font/challenge_panel/noto_sans_jp_700.ttf',
                    'assets/astralrecord/font/challenge_panel/noto_sans_jp_800.ttf',
                    'assets/astralrecord/textures/font/challenge_panel/panel_dungeon_0.png',
                    'assets/astralrecord/textures/font/challenge_panel/panel_boss_0.png')) {
                $entry = $archive.GetEntry($path)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing challenge panel asset in Java pack: $path" }
            }
        }
        $menuPanelMarker = $archive.GetEntry('menu-panel-version.txt')
        if ($null -ne $menuPanelMarker) {
            if ($challengePanel -cne '1' -or $menuPanelMarker.Length -ne 1) { throw 'Invalid menu panel version marker.' }
            $reader = [IO.StreamReader]::new($menuPanelMarker.Open())
            try { $menuPanel = $reader.ReadToEnd() } finally { $reader.Dispose() }
            if ($menuPanel -cne '1') { throw 'Unsupported menu panel version.' }
            foreach ($path in @('assets/astralrecord/font/menu_panel.json',
                    'assets/astralrecord/font/menu_panel_title.json',
                    'assets/astralrecord/font/menu_panel_row0.json',
                    'assets/astralrecord/textures/font/menu_panel/bg_menu_0.png',
                    'assets/astralrecord/textures/font/menu_panel/bg_settings_0.png')) {
                $entry = $archive.GetEntry($path)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing menu panel asset in Java pack: $path" }
            }
        }

        $receptionEntry = $archive.GetEntry('reception-display-version.txt')
        if ($null -ne $receptionEntry) {
            if ($receptionEntry.Length -ne 1) { throw 'Invalid reception display version marker.' }
            $reader = [IO.StreamReader]::new($receptionEntry.Open())
            try { $receptionDisplay = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($receptionDisplay -cne '1') { throw 'Unsupported reception display version.' }
            foreach ($name in @('boss_reception_altar', 'dungeon_reception_gate')) {
                foreach ($asset in @(
                    "assets/astralrecord/items/$name.json"
                    "assets/astralrecord/models/world/$name.json"
                    "assets/astralrecord/textures/item/world/$name.png"
                )) {
                    $entry = $archive.GetEntry($asset)
                    if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing reception display asset in Java pack: $asset" }
                }
            }
        }

        $hotbarEmptySlotEntry = $archive.GetEntry('hotbar-empty-slot-version.txt')
        if ($null -ne $hotbarEmptySlotEntry) {
            if ($hotbarEmptySlotEntry.Length -ne 1) { throw 'Invalid hotbar empty slot version marker.' }
            $reader = [IO.StreamReader]::new($hotbarEmptySlotEntry.Open())
            try { $hotbarEmptySlot = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($hotbarEmptySlot -cne '1') { throw 'Unsupported hotbar empty slot version.' }
            $hotbarEmptySlotAsset = 'assets/astralrecord/items/hotbar_empty_slot.json'
            $entry = $archive.GetEntry($hotbarEmptySlotAsset)
            if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing hotbar empty slot asset in Java pack: $hotbarEmptySlotAsset" }
        }

        $skillCastHudEntry = $archive.GetEntry('skill-cast-hud-version.txt')
        if ($null -ne $skillCastHudEntry) {
            if ($skillCastHudEntry.Length -ne 1) { throw 'Invalid skill cast HUD version marker.' }
            $reader = [IO.StreamReader]::new($skillCastHudEntry.Open())
            try { $skillCastHud = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($skillCastHud -cne '1') { throw 'Unsupported skill cast HUD version.' }
            foreach ($skillCastAsset in @(
                'assets/astralrecord/font/skill_cast.json'
                'assets/astralrecord/textures/font/skill_cast/activation_banner.png'
                'assets/astralrecord/textures/font/skill_cast/bar_00.png'
                'assets/astralrecord/textures/font/skill_cast/bar_24.png'
            )) {
                $entry = $archive.GetEntry($skillCastAsset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing skill cast HUD asset in Java pack: $skillCastAsset" }
            }
        }

        $orbRemotePanelEntry = $archive.GetEntry('orb-remote-panel-version.txt')
        if ($null -ne $orbRemotePanelEntry) {
            if ($orbRemotePanelEntry.Length -ne 1) { throw 'Invalid orb remote panel version marker.' }
            $reader = [IO.StreamReader]::new($orbRemotePanelEntry.Open())
            try { $orbRemotePanel = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($orbRemotePanel -cne '1') { throw 'Unsupported orb remote panel version.' }
            foreach ($orbRemoteAsset in @(
                'assets/astralrecord/font/gui.json'
                'assets/astralrecord/textures/gui/panel_orb_remote.png'
            )) {
                $entry = $archive.GetEntry($orbRemoteAsset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing orb remote panel asset in Java pack: $orbRemoteAsset" }
            }
        }

        $statusSheetPanelEntry = $archive.GetEntry('status-sheet-panel-version.txt')
        if ($null -ne $statusSheetPanelEntry) {
            if ($statusSheetPanelEntry.Length -ne 1) { throw 'Invalid status sheet panel version marker.' }
            $reader = [IO.StreamReader]::new($statusSheetPanelEntry.Open())
            try { $statusSheetPanel = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($statusSheetPanel -cne '1') { throw 'Unsupported status sheet panel version.' }
            $statusSheetAssets = @(
                'assets/astralrecord/font/gui.json'
                'assets/astralrecord/font/status_icons.json'
                'assets/astralrecord/textures/font/status_icons.png'
            )
            foreach ($kind in @('player', 'adventure')) {
                for ($tab = 0; $tab -lt 7; $tab++) {
                    $statusSheetAssets += "assets/astralrecord/textures/gui/panel_status_${kind}_${tab}.png"
                }
            }
            foreach ($statusSheetAsset in $statusSheetAssets) {
                $entry = $archive.GetEntry($statusSheetAsset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing status sheet panel asset in Java pack: $statusSheetAsset" }
            }
        }

        $equipmentPanelEntry = $archive.GetEntry('equipment-panel-version.txt')
        if ($null -ne $equipmentPanelEntry) {
            if ($equipmentPanelEntry.Length -ne 1) { throw 'Invalid equipment panel version marker.' }
            $reader = [IO.StreamReader]::new($equipmentPanelEntry.Open())
            try { $equipmentPanel = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($equipmentPanel -cne '1') { throw 'Unsupported equipment panel version.' }
            foreach ($equipmentAsset in @(
                'assets/astralrecord/font/gui.json'
                'assets/astralrecord/textures/gui/panel_equipment.png'
            )) {
                $entry = $archive.GetEntry($equipmentAsset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing equipment panel asset in Java pack: $equipmentAsset" }
            }
        }

        $skillAndBestiaryPanelsEntry = $archive.GetEntry('skill-and-bestiary-panels-version.txt')
        if ($null -ne $skillAndBestiaryPanelsEntry) {
            if ($skillAndBestiaryPanelsEntry.Length -ne 1) { throw 'Invalid skill and bestiary panels version marker.' }
            $reader = [IO.StreamReader]::new($skillAndBestiaryPanelsEntry.Open())
            try { $skillAndBestiaryPanels = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($skillAndBestiaryPanels -cne '1') { throw 'Unsupported skill and bestiary panels version.' }
            foreach ($panelAsset in @(
                'assets/astralrecord/font/gui.json'
                'assets/astralrecord/textures/gui/panel_skill_manager.png'
                'assets/astralrecord/textures/gui/panel_bestiary.png'
            )) {
                $entry = $archive.GetEntry($panelAsset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing skill and bestiary panels asset in Java pack: $panelAsset" }
            }
        }

        $menuLayoutPanelsEntry = $archive.GetEntry('menu-layout-panels-version.txt')
        if ($null -ne $menuLayoutPanelsEntry) {
            if ($menuLayoutPanelsEntry.Length -ne 1) { throw 'Invalid menu layout panels version marker.' }
            $reader = [IO.StreamReader]::new($menuLayoutPanelsEntry.Open())
            try { $menuLayoutPanels = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($menuLayoutPanels -cne '1') { throw 'Unsupported menu layout panels version.' }
            foreach ($panelAsset in @(
                'assets/astralrecord/font/gui.json'
                'assets/astralrecord/textures/gui/panel_list_action.png'
                'assets/astralrecord/textures/gui/panel_trash.png'
                'assets/astralrecord/textures/gui/panel_quest_board.png'
                'assets/astralrecord/textures/gui/panel_quest_detail.png'
                'assets/astralrecord/textures/gui/panel_guide_list.png'
                'assets/astralrecord/textures/gui/panel_guide_chapter.png'
                'assets/astralrecord/textures/gui/panel_mail_detail.png'
                'assets/astralrecord/textures/gui/panel_list_paged.png'
            )) {
                $entry = $archive.GetEntry($panelAsset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing menu layout panels asset in Java pack: $panelAsset" }
            }
        }

        $dungeonReturnPortalEntry = $archive.GetEntry('dungeon-return-portal-version.txt')
        if ($null -ne $dungeonReturnPortalEntry) {
            if ($dungeonReturnPortalEntry.Length -ne 1) { throw 'Invalid dungeon return portal version marker.' }
            $reader = [IO.StreamReader]::new($dungeonReturnPortalEntry.Open())
            try { $dungeonReturnPortal = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($dungeonReturnPortal -cne '1') { throw 'Unsupported dungeon return portal version.' }
            foreach ($asset in @(
                'assets/astralrecord/items/dungeon_return_portal.json'
                'assets/astralrecord/models/world/dungeon_return_portal.json'
                'assets/astralrecord/textures/item/world/dungeon_return_portal.png'
                'assets/astralrecord/textures/item/world/dungeon_return_portal_animation.png'
                'assets/astralrecord/textures/item/world/dungeon_return_portal_animation.png.mcmeta'
            )) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing dungeon return portal asset in Java pack: $asset" }
            }
        }

        $stellaSeedPortalEntry = $archive.GetEntry('stella-seed-portal-version.txt')
        if ($null -ne $stellaSeedPortalEntry) {
            if ($stellaSeedPortalEntry.Length -ne 1) { throw 'Invalid Stella Seed portal version marker.' }
            $reader = [IO.StreamReader]::new($stellaSeedPortalEntry.Open())
            try { $stellaSeedPortal = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($stellaSeedPortal -cne '1') { throw 'Unsupported Stella Seed portal version.' }
            foreach ($asset in @(
                'assets/astralrecord/items/stella_seed_portal.json'
                'assets/astralrecord/models/world/stella_seed_portal.json'
                'assets/astralrecord/textures/item/world/stella_seed_portal.png'
                'assets/astralrecord/textures/item/world/stella_seed_portal_animation.png'
                'assets/astralrecord/textures/item/world/stella_seed_portal_animation.png.mcmeta'
            )) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing Stella Seed portal asset in Java pack: $asset" }
            }
        }

        $tableEntry = $archive.GetEntry('stella-map-table-version.txt')
        if ($null -ne $tableEntry) {
            if ($tableEntry.Length -ne 1) { throw 'Invalid Stella Map table version marker.' }
            $reader = [IO.StreamReader]::new($tableEntry.Open())
            try { $stellaMapTable = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($stellaMapTable -cne '1' -and $stellaMapTable -cne '2') { throw 'Unsupported Stella Map table version.' }
            $assets = @('assets/astralrecord/textures/item/world/stella_map_table.png')
            $models = @('table', 'hub')
            foreach ($area in @('plains', 'forest', 'desert', 'snow', 'ruins', 'crystal_cave')) {
                $models += @($area, "${area}_cleared")
                if ($stellaMapTable -ceq '2') {
                    $models += @("${area}_lod", "${area}_lod_cleared")
                }
            }
            if ($stellaMapTable -ceq '2') {
                $models += @('marker_player', 'marker_selected', 'marker_frontier',
                    'ctrl_north', 'ctrl_south', 'ctrl_east', 'ctrl_west',
                    'ctrl_zoom_in', 'ctrl_zoom_out', 'ctrl_fit_all', 'ctrl_home')
            }
            foreach ($model in $models) {
                $assets += "assets/astralrecord/items/stella_map_$model.json"
                $assets += "assets/astralrecord/models/world/stella_map_$model.json"
            }
            foreach ($asset in $assets) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing Stella Map table asset in Java pack: $asset" }
            }
        }

        $seleneaEntry = $archive.GetEntry('selenea-presentation-version.txt')
        if ($null -ne $seleneaEntry) {
            if ($seleneaEntry.Length -ne 1) { throw 'Invalid Selenea presentation version marker.' }
            $reader = [IO.StreamReader]::new($seleneaEntry.Open())
            try { $seleneaPresentation = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($seleneaPresentation -cne '1') { throw 'Unsupported Selenea presentation version.' }
        }

        $phoenixEntry = $archive.GetEntry('archmage-phoenix-presentation-version.txt')
        if ($null -ne $phoenixEntry) {
            if ($phoenixEntry.Length -ne 1) { throw 'Invalid Archmage Phoenix presentation version marker.' }
            $reader = [IO.StreamReader]::new($phoenixEntry.Open())
            try { $archmagePhoenixPresentation = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($archmagePhoenixPresentation -cne '1') { throw 'Unsupported Archmage Phoenix presentation version.' }
            foreach ($asset in @(
                'assets/astralrecord/items/archmage_phoenix.json'
                'assets/astralrecord/models/item/archmage_phoenix.json'
                'assets/astralrecord/models/item/archmage_phoenix_wing_up.json'
                'assets/astralrecord/models/item/archmage_phoenix_wing_down.json'
                'assets/astralrecord/textures/item/archmage_phoenix.png'
            )) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing Archmage Phoenix asset in Java pack: $asset" }
            }
        }

        $nyxeronEntry = $archive.GetEntry('nyxeron-presentation-version.txt')
        if ($null -ne $nyxeronEntry) {
            if ($nyxeronEntry.Length -ne 1) { throw 'Invalid Nyxeron presentation version marker.' }
            $reader = [IO.StreamReader]::new($nyxeronEntry.Open())
            try { $nyxeronPresentation = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($nyxeronPresentation -cne '2') { throw 'Unsupported Nyxeron presentation version.' }
            foreach ($asset in @(
                'assets/astralrecord/items/nyxeron_core.json'
                'assets/astralrecord/items/nyxeron_ring_outer.json'
                'assets/astralrecord/items/nyxeron_petal.json'
                'assets/astralrecord/items/nyxeron_disc.json'
                'assets/astralrecord/items/nyxeron_bullet.json'
                'assets/astralrecord/items/nyxeron_ring_low.json'
                'assets/astralrecord/items/nyxeron_beam_high.json'
                'assets/astralrecord/textures/item/nyxeron.png'
                'assets/astralrecord/textures/item/nyxeron_skill.png'
                'assets/astralrecord/textures/item/nyxeron_skill.png.mcmeta'
                'assets/astralrecord/sounds/boss/nyxeron/cue_nova.ogg'
            )) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing Nyxeron asset in Java pack: $asset" }
            }
        }

        $mossZombieEntry = $archive.GetEntry('midgard-moss-zombie-presentation-version.txt')
        if ($null -ne $mossZombieEntry) {
            if ($mossZombieEntry.Length -ne 1) { throw 'Invalid Moss Zombie version marker.' }
            $reader = [IO.StreamReader]::new($mossZombieEntry.Open())
            try { $mossZombiePresentation = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($mossZombiePresentation -cnotin @('2', '3')) { throw 'Unsupported Moss Zombie presentation version.' }
            foreach ($asset in @(
                'assets/astralrecord/items/midgard_moss_zombie.json'
                'assets/astralrecord/models/item/midgard_moss_zombie.json'
                'assets/astralrecord/models/item/midgard_moss_zombie_walk_a.json'
                'assets/astralrecord/models/item/midgard_moss_zombie_walk_b.json'
                'assets/astralrecord/models/item/midgard_moss_zombie_raise.json'
                'assets/astralrecord/models/item/midgard_moss_zombie_slam.json'
                'assets/astralrecord/models/item/midgard_moss_zombie_roar.json'
                'assets/astralrecord/textures/item/midgard_moss_zombie.png'
                'assets/astralrecord/items/midgard_moss_zombie_warning_ring.json'
                'assets/astralrecord/items/midgard_moss_zombie_warning_spore.json'
                'assets/astralrecord/items/midgard_moss_zombie_warning_vine.json'
                'assets/astralrecord/items/midgard_moss_zombie_impact_spikes.json'
                'assets/astralrecord/items/midgard_moss_zombie_impact_spores.json'
                'assets/astralrecord/textures/item/midgard_moss_zombie_skill.png'
            )) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing Moss Zombie asset in Java pack: $asset" }
            }
            if ($mossZombiePresentation -ceq '3') {
                $refugeAssets = @(
                    'assets/astralrecord/textures/item/morgras_refuge.png'
                    'assets/astralrecord/items/morgras_refuge_ward.json'
                    'assets/astralrecord/models/item/morgras_refuge_ward.json'
                )
                foreach ($shape in @('tile', 'lantern')) {
                    $name = "morgras_refuge_$shape"
                    $refugeAssets += "assets/astralrecord/items/$name.json", "assets/astralrecord/models/item/$name.json"
                    $refugeAssets += 1..2 | ForEach-Object { "assets/astralrecord/models/item/${name}_$_.json" }
                }
                foreach ($asset in $refugeAssets) {
                    $entry = $archive.GetEntry($asset)
                    if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing Morgras refuge asset: $asset" }
                }
            }
        }
        $sunbirdEntry = $archive.GetEntry('sunbird-presentation-version.txt')
        if ($null -ne $sunbirdEntry) {
            if ($sunbirdEntry.Length -ne 1) { throw 'Invalid Sunbird presentation version marker.' }
            $reader = [IO.StreamReader]::new($sunbirdEntry.Open())
            try { $sunbirdPresentation = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($sunbirdPresentation -cnotin @('1', '2')) { throw 'Unsupported Sunbird presentation version.' }
            if ($sunbirdPresentation -ceq '2') {
                foreach ($asset in @(
                    'assets/astralrecord/items/sunbird_body_v2.json'
                    'assets/astralrecord/items/sunbird_wing_left_v2.json'
                    'assets/astralrecord/items/sunbird_wing_right_v2.json'
                    'assets/astralrecord/items/sunbird_tip_left_v2.json'
                    'assets/astralrecord/items/sunbird_tip_right_v2.json'
                    'assets/astralrecord/items/sunbird_warning_circle_v2.json'
                    'assets/astralrecord/items/sunbird_warning_line_v2.json'
                    'assets/astralrecord/items/sunbird_warning_boundary_v2.json'
                    'assets/astralrecord/items/sunbird_impact_v2.json'
                    'assets/astralrecord/items/sunbird_warning_safe_v2.json'
                    'assets/astralrecord/items/sunbird_impact_line_v2.json'
                    'assets/astralrecord/models/item/sunbird_body_v2.json'
                    'assets/astralrecord/models/item/sunbird_wing_left_v2.json'
                    'assets/astralrecord/models/item/sunbird_wing_right_v2.json'
                    'assets/astralrecord/models/item/sunbird_tip_left_v2.json'
                    'assets/astralrecord/models/item/sunbird_tip_right_v2.json'
                    'assets/astralrecord/models/item/sunbird_warning_circle_v2.json'
                    'assets/astralrecord/models/item/sunbird_warning_line_v2.json'
                    'assets/astralrecord/models/item/sunbird_warning_boundary_v2.json'
                    'assets/astralrecord/models/item/sunbird_impact_v2.json'
                    'assets/astralrecord/models/item/sunbird_warning_safe_v2.json'
                    'assets/astralrecord/models/item/sunbird_impact_line_v2.json'
                    'assets/astralrecord/textures/item/sunbird_v2.png'
                    'assets/astralrecord/textures/item/sunbird_skill_v2.png'
                    'assets/astralrecord/textures/item/sunbird_skill_v2.png.mcmeta'
                )) {
                    $entry = $archive.GetEntry($asset)
                    if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing Sunbird V2 asset in Java pack: $asset" }
                }
            }
        }
        $questEntry = $archive.GetEntry('quest-tracking-hud-version.txt')
        if ($null -ne $questEntry) {
            if ($questEntry.Length -ne 1) { throw 'Invalid quest tracking HUD version marker.' }
            $reader = [IO.StreamReader]::new($questEntry.Open())
            try { $questTrackingHud = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($questTrackingHud -cnotin @('1', '2', '3', '4')) { throw 'Unsupported quest tracking HUD version.' }
            $questShaders = @(
                'assets/minecraft/shaders/core/rendertype_text.vsh'
                'quest_hud_84/assets/minecraft/shaders/core/rendertype_text.vsh'
                'quest_hud_88/assets/minecraft/shaders/core/text.vsh'
                'quest_hud_97/assets/minecraft/shaders/core/text.vsh'
            )
            $questAssets = @(
                'pack.mcmeta'
                'assets/astralrecord/font/quest_hud.json'
                'assets/astralrecord/font/quest_hud_space.json'
                'assets/astralrecord/textures/font/profile_hud_class_name_compact.png'
                $questShaders
            )
            if ($questTrackingHud -cin @('2', '3', '4')) {
                $questAssets += 'assets/astralrecord/textures/font/quest_hud_pixel.png'
            }
            if ($questTrackingHud -ceq '4') {
                $pixelFont = $archive.GetEntry('assets/astralrecord/font/quest_hud_pixel_text.json')
                if ($null -eq $pixelFont) { throw 'Missing pixel text font in Java quest HUD pack.' }
                $reader = [IO.StreamReader]::new($pixelFont.Open())
                try { $pixelProviders = ($reader.ReadToEnd() | ConvertFrom-Json -AsHashtable)['providers'] }
                finally { $reader.Dispose() }
                foreach ($sheet in @('minecraft:font/ascii.png', 'astralrecord:font/quest_hud_pixel_text.png')) {
                    if (-not ($pixelProviders | Where-Object {
                        $_['type'] -ceq 'bitmap' -and $_['file'] -ceq $sheet -and $_['height'] -eq 8 -and $_['ascent'] -eq -3840
                    })) {
                        throw "Missing or invalid pixel text font provider in Java quest HUD pack: $sheet"
                    }
                }
                $questAssets += 'assets/astralrecord/textures/font/quest_hud_pixel_text.png'
            }
            $questFont = $archive.GetEntry('assets/astralrecord/font/quest_hud.json')
            if ($null -ne $questFont) {
                $reader = [IO.StreamReader]::new($questFont.Open())
                try { $questFontData = $reader.ReadToEnd() | ConvertFrom-Json -AsHashtable }
                finally { $reader.Dispose() }
                $hdBitmap = @($questFontData['providers'] | Where-Object {
                    $_['type'] -ceq 'bitmap' -and $_['file'] -ceq 'astralrecord:font/quest_hud_text_hd.png'
                })
                if ($hdBitmap.Count -gt 0) {
                    $questAssets += 'assets/astralrecord/textures/font/quest_hud_text_hd.png'
                }
            }
            foreach ($asset in $questAssets) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing quest tracking HUD asset in Java pack: $asset" }
            }
            $reader = [IO.StreamReader]::new($archive.GetEntry('pack.mcmeta').Open())
            try { $questMetadata = $reader.ReadToEnd() | ConvertFrom-Json }
            finally { $reader.Dispose() }
            foreach ($overlaySpec in @(
                @{ directory = 'quest_hud_84'; min = '84,0'; max = '87,99' }
                @{ directory = 'quest_hud_88'; min = '88,0'; max = '97,0' }
                @{ directory = 'quest_hud_97'; min = '97,1'; max = '97,1' }
            )) {
                $matches = @($questMetadata.overlays.entries | Where-Object {
                    $_.directory -ceq $overlaySpec.directory -and
                    ($_.min_format -join ',') -ceq $overlaySpec.min -and
                    ($_.max_format -join ',') -ceq $overlaySpec.max
                })
                if ($matches.Count -ne 1) { throw "Missing quest tracking HUD shader overlay: $($overlaySpec.directory)" }
            }
        }
        $ringHudEntry = $archive.GetEntry('action-ring-cooldown-hud-version.txt')
        if ($null -ne $ringHudEntry) {
            $reader = [IO.StreamReader]::new($ringHudEntry.Open())
            try { $actionRingCooldownHud = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($actionRingCooldownHud -cnotin @('1', '2', '3')) { throw 'Invalid action ring cooldown HUD version marker.' }
            foreach ($asset in @(
                'assets/astralrecord/font/action_ring_cooldown.json'
                'assets/astralrecord/textures/font/action_ring_cooldown.png'
            )) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing action ring cooldown HUD asset: $asset" }
            }
            foreach ($asset in @(
                'assets/minecraft/shaders/core/rendertype_text.vsh'
                'quest_hud_84/assets/minecraft/shaders/core/rendertype_text.vsh'
                'quest_hud_88/assets/minecraft/shaders/core/text.vsh'
                'quest_hud_97/assets/minecraft/shaders/core/text.vsh'
            )) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry) { throw "Missing action ring cooldown HUD shader: $asset" }
                $reader = [IO.StreamReader]::new($entry.Open())
                try { $shader = $reader.ReadToEnd() }
                finally { $reader.Dispose() }
                if (!$shader.Contains('// BEGIN ASTRALRECORD ACTION RING COOLDOWN HUD')) {
                    throw "Missing action ring cooldown HUD shader block: $asset"
                }
                if ($actionRingCooldownHud -eq '3' -and !$shader.Contains('// BEGIN ASTRALRECORD ACTION RING COOLDOWN CENTER HUD')) {
                    throw "Missing action ring cooldown center HUD shader block: $asset"
                }
            }
        }
        $dodgeHudEntry = $archive.GetEntry('dodge-charges-hud-version.txt')
        if ($null -ne $dodgeHudEntry) {
            if ($dodgeHudEntry.Length -ne 1) { throw 'Invalid dodge charges HUD version marker.' }
            $reader = [IO.StreamReader]::new($dodgeHudEntry.Open())
            try { $dodgeChargesHud = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($dodgeChargesHud -cnotin @('1', '2')) { throw 'Unsupported dodge charges HUD version.' }
            foreach ($asset in @(
                'assets/astralrecord/font/dodge_charges.json'
                'assets/astralrecord/textures/font/dodge_charges.png'
            )) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing dodge charges HUD asset: $asset" }
            }
            foreach ($asset in @(
                'assets/minecraft/shaders/core/rendertype_text.vsh'
                'quest_hud_84/assets/minecraft/shaders/core/rendertype_text.vsh'
                'quest_hud_88/assets/minecraft/shaders/core/text.vsh'
                'quest_hud_97/assets/minecraft/shaders/core/text.vsh'
            )) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry) { throw "Missing dodge charges HUD shader: $asset" }
                $reader = [IO.StreamReader]::new($entry.Open())
                try { $shader = $reader.ReadToEnd() }
                finally { $reader.Dispose() }
                if (!$shader.Contains("// BEGIN ASTRALRECORD DODGE CHARGES HUD V$dodgeChargesHud")) {
                    throw "Missing dodge charges HUD shader block: $asset"
                }
            }
        }
        $locationEntry = $archive.GetEntry('location-hud-version.txt')
        if ($null -ne $locationEntry) {
            if ($locationEntry.Length -ne 1) { throw 'Invalid Location HUD version marker.' }
            $reader = [IO.StreamReader]::new($locationEntry.Open())
            try { $locationHud = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($locationHud -cnotin @('1', '2', '3', '4', '5', '6', '7') -or $questTrackingHud -cnotin @('2', '3', '4')) {
                throw 'Location HUD requires version 1 through 7 and Quest HUD assets version 2 through 4.'
            }
            if ($locationHud -cin @('6', '7') -and $questTrackingHud -cne '4') {
                throw "Location HUD version $locationHud requires Quest HUD assets version 4."
            }
            $reader = [IO.StreamReader]::new($archive.GetEntry('assets/astralrecord/font/quest_hud_space.json').Open())
            try { $spaceFont = $reader.ReadToEnd() | ConvertFrom-Json }
            finally { $reader.Dispose() }
            $spaceProvider = $spaceFont.providers | Where-Object { $_.type -ceq 'space' } | Select-Object -First 1
            $advances = if ($null -ne $spaceProvider) { $spaceProvider.PSObject.Properties['advances'] }
            $iconAdvance = if ($null -ne $advances -and $null -ne $advances.Value) {
                $advances.Value.PSObject.Properties[[string][char]0xE00B]
            }
            if ($null -eq $iconAdvance -or $iconAdvance.Value -isnot [ValueType] -or $iconAdvance.Value -is [bool] -or $iconAdvance.Value -ne -11) {
                throw 'Location HUD requires U+E00B with advance -11 in the Quest HUD spacing font.'
            }
            $locationAssets = @(
                'assets/astralrecord/font/location_hud_icons.json'
                'assets/astralrecord/textures/font/buff_hud.png'
            )
            if ($locationHud -cin @('2', '3', '4', '5', '6', '7')) {
                $locationAssets += @(
                    'assets/astralrecord/font/location_hud_text.json'
                    'assets/astralrecord/textures/font/location_hud_text.png'
                    'licenses/OFL-NotoSansJP.txt'
                )
                foreach ($shader in $questShaders) {
                    $reader = [IO.StreamReader]::new($archive.GetEntry($shader).Open())
                    try { $shaderSource = $reader.ReadToEnd() }
                    finally { $reader.Dispose() }
                    if (-not $shaderSource.Contains("// BEGIN ASTRALRECORD LOCATION HUD V$locationHud")) {
                        throw "Missing Location HUD version $locationHud relocation in Java pack shader: $shader"
                    }
                }
            }
            if ($locationHud -cin @('3', '4', '5', '6', '7')) {
                $locationAssets += 'location-hud-atlas.sha256'
            }
            if ($locationHud -ceq '7') {
                $locationAssets += @(
                    'location-hud-adventure-icons.sha256'
                    'assets/astralrecord/textures/font/location_hud_adventure_icons.png'
                )
            }
            foreach ($asset in $locationAssets) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing Location HUD asset in Java pack: $asset" }
            }
            if ($locationHud -cin @('3', '4', '5', '6', '7')) {
                $reader = [IO.StreamReader]::new($archive.GetEntry('location-hud-atlas.sha256').Open())
                try { $locationAtlasRevision = $reader.ReadToEnd() }
                finally { $reader.Dispose() }
                $atlasStream = $archive.GetEntry('assets/astralrecord/textures/font/location_hud_text.png').Open()
                try { $locationAtlasHash = (Get-FileHash -InputStream $atlasStream -Algorithm SHA256).Hash.ToLowerInvariant() }
                finally { $atlasStream.Dispose() }
                if ($locationAtlasHash -cne $locationAtlasRevision) {
                    throw 'Location HUD atlas SHA-256 differs in Java pack.'
                }
            }
            if ($locationHud -ceq '7') {
                . (Join-Path $scriptDir '../../../50_resourcepack/scripts/location-hud-adventure-icons.ps1')
                $reader = [IO.StreamReader]::new($archive.GetEntry('assets/astralrecord/font/location_hud_icons.json').Open())
                try { $adventureIconFont = $reader.ReadToEnd() | ConvertFrom-Json }
                finally { $reader.Dispose() }
                $reader = [IO.StreamReader]::new($archive.GetEntry('location-hud-adventure-icons.sha256').Open())
                try { $adventureIconHash = $reader.ReadToEnd() }
                finally { $reader.Dispose() }
                $adventureAtlas = $archive.GetEntry('assets/astralrecord/textures/font/location_hud_adventure_icons.png').Open()
                try { Assert-LocationHudAdventureIcons $adventureIconFont.providers $adventureAtlas $adventureIconHash }
                finally { $adventureAtlas.Dispose() }
            }
        }
        $helmetEntry = $archive.GetEntry('worn-helmet-models.json')
        if ($null -ne $helmetEntry) {
            $reader = [IO.StreamReader]::new($helmetEntry.Open())
            try { $wornHelmetModels = ConvertFrom-Json -InputObject ($reader.ReadToEnd()) -NoEnumerate }
            finally { $reader.Dispose() }
            if ($wornHelmetModels -isnot [array] -or $wornHelmetModels.Count -eq 0) {
                throw 'Java worn helmet model list must be a non-empty JSON array.'
            }
            $previousModel = 0
            foreach ($model in $wornHelmetModels) {
                if (($model -isnot [int] -and $model -isnot [long]) -or
                    $model -le $previousModel -or $model -gt 16777215) {
                    throw 'Java worn helmet model numbers must be unique, ascending positive integers up to 16777215.'
                }
                $previousModel = $model
            }
        }
        $profileEntry = $archive.GetEntry('player-progress-hud-version.txt')
        if ($null -ne $profileEntry) {
            if ($profileEntry.Length -ne 1) { throw 'Invalid profile HUD version marker.' }
            $reader = [IO.StreamReader]::new($profileEntry.Open())
            try { $profileHud = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($profileHud -cnotin @('1', '2', '3', '4', '5', '6')) { throw 'Unsupported profile HUD version.' }
            $profileAssets = @(
                'assets/astralrecord/font/profile_hud_player.json'
                'assets/astralrecord/font/profile_hud_class.json'
            )
            if ($profileHud -cin @('2', '3', '4', '5', '6')) {
                $profileAssets += @(
                    'assets/astralrecord/font/gameplay_hud.json'
                    'assets/astralrecord/textures/font/gameplay_hud.png'
                )
            } else {
                $profileAssets += 'assets/astralrecord/textures/font/profile_hud.png'
            }
            if ($profileHud -cin @('3', '4', '5', '6')) {
                $profileAssets += @(
                    'assets/astralrecord/font/gameplay_hud_details.json'
                    'assets/astralrecord/font/profile_hud_points.json'
                )
            }
            if ($profileHud -cin @('4', '5', '6')) {
                $profileAssets += @(
                    'assets/astralrecord/font/profile_hud_class_name.json'
                    'assets/astralrecord/textures/font/profile_hud_class_name.png'
                    'assets/astralrecord/font/condition_hud.json'
                    'assets/astralrecord/textures/font/condition_hud.png'
                    'licenses/OFL-DotGothic16.txt'
                )
            }
            if ($profileHud -cin @('5', '6')) {
                $profileAssets += @(
                    'assets/astralrecord/font/buff_hud.json'
                    'assets/astralrecord/textures/font/buff_hud.png'
                )
            }
            if ($profileHud -ceq '6') {
                $profileAssets += @(
                    'assets/astralrecord/font/profile_hud_class_name_compact.json'
                    'assets/astralrecord/textures/font/profile_hud_class_name_compact.png'
                )
            }
            foreach ($asset in $profileAssets) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing profile HUD asset in Java pack: $asset" }
            }
        }
        $rodTipEntry = $archive.GetEntry('fishing-rod-tip-version.txt')
        if ($null -ne $rodTipEntry) {
            if ($rodTipEntry.Length -ne 1) { throw 'Invalid Java fishing rod tip version marker.' }
            $reader = [IO.StreamReader]::new($rodTipEntry.Open())
            try { $fishingRodTip = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($fishingRodTip -cne '1') { throw 'Unsupported Java fishing rod tip version.' }
        }
        $meterEntry = $archive.GetEntry('wide-combat-meter-version.txt')
        if ($null -ne $meterEntry) {
            if ($profileHud -cnotin @('2', '3', '4', '5', '6') -or $meterEntry.Length -ne 1) {
                throw 'Invalid wide combat meter version marker.'
            }
            $reader = [IO.StreamReader]::new($meterEntry.Open())
            try { $wideCombatMeter = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($wideCombatMeter -cne '1') { throw 'Unsupported wide combat meter version.' }
        }
        $tooltipsEntry = $archive.GetEntry('item-tooltips-version.txt')
        if ($null -ne $tooltipsEntry) {
            if ($tooltipsEntry.Length -ne 1) { throw 'Invalid item tooltips version marker.' }
            $reader = [IO.StreamReader]::new($tooltipsEntry.Open())
            try { $itemTooltips = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($itemTooltips -cne '1') { throw 'Unsupported item tooltips version.' }
            foreach ($asset in @(
                'assets/astralrecord/font/tooltip_icons.json'
                'assets/astralrecord/textures/font/tooltip_icons.png'
                'assets/astralrecord/textures/gui/sprites/tooltip/shared_item_background.png'
                'assets/astralrecord/textures/gui/sprites/tooltip/shared_item_background.png.mcmeta'
                'assets/astralrecord/textures/gui/sprites/tooltip/shared_item_frame.png'
                'assets/astralrecord/textures/gui/sprites/tooltip/shared_item_frame.png.mcmeta'
            )) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing item tooltip asset in Java pack: $asset" }
            }
        }
        $skillTooltipsEntry = $archive.GetEntry('skill-tooltips-version.txt')
        if ($null -ne $skillTooltipsEntry) {
            if ($itemTooltips -cne '1' -or $skillTooltipsEntry.Length -ne 1) {
                throw 'Invalid skill tooltips version marker.'
            }
            $reader = [IO.StreamReader]::new($skillTooltipsEntry.Open())
            try { $skillTooltips = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($skillTooltips -cne '1') { throw 'Unsupported skill tooltips version.' }
            foreach ($asset in @(
                'assets/astralrecord/font/skill_tooltip.json'
                'assets/astralrecord/textures/item/action_ring_icons.png'
                'assets/astralrecord/textures/item/custom/skill_gem_raw.png'
            )) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing skill tooltip asset in Java pack: $asset" }
            }
        }
        $skillEffectsEntry = $archive.GetEntry('skill-effects-version.txt')
        if ($null -ne $skillEffectsEntry) {
            if ($skillEffectsEntry.Length -ne 1) { throw 'Invalid skill effects version marker.' }
            $reader = [IO.StreamReader]::new($skillEffectsEntry.Open())
            try { $skillEffects = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($skillEffects -cne '1') { throw 'Unsupported skill effects version.' }
            foreach ($asset in @(
                'assets/astralrecord/lang/en_us.json'
                'assets/astralrecord/font/skill_effect.json'
                'assets/astralrecord/textures/font/skill_effect.png'
            )) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry -or $entry.Length -le 0) { throw "Missing Java skill effect asset: $asset" }
            }
        }
        $projectilesEntry = $archive.GetEntry('weapon-attack-projectiles-version.txt')
        if ($null -ne $projectilesEntry) {
            if ($projectilesEntry.Length -ne 1) { throw 'Invalid weapon attack projectiles version marker.' }
            $reader = [IO.StreamReader]::new($projectilesEntry.Open())
            try { $weaponAttackProjectiles = $reader.ReadToEnd() }
            finally { $reader.Dispose() }
            if ($weaponAttackProjectiles -cne '1') { throw 'Unsupported weapon attack projectiles version.' }
            foreach ($asset in @(
                'assets/astralrecord/lang/en_us.json'
                'assets/astralrecord/font/weapon_attack.json'
                'assets/astralrecord/textures/font/weapon_attack.png'
            )) {
                $entry = $archive.GetEntry($asset)
                if ($null -eq $entry -or $entry.Length -eq 0) { throw "Missing weapon attack projectile asset in Java pack: $asset" }
            }
            $reader = [IO.StreamReader]::new($archive.GetEntry('assets/astralrecord/lang/en_us.json').Open())
            try { $language = $reader.ReadToEnd() | ConvertFrom-Json }
            finally { $reader.Dispose() }
            if ($language.'astralrecord.weapon_attack.projectile' -cne '%s') {
                throw 'Missing weapon attack projectile translation in Java pack.'
            }
            $reader = [IO.StreamReader]::new($archive.GetEntry('assets/astralrecord/font/weapon_attack.json').Open())
            try { $font = $reader.ReadToEnd() | ConvertFrom-Json }
            finally { $reader.Dispose() }
            $atlas = @($font.providers | Where-Object {
                $_.type -ceq 'bitmap' -and $_.file -ceq 'astralrecord:font/weapon_attack.png'
            })
            $expectedGlyphs = (0xe100..0xe14d | ForEach-Object { [char] $_ }) -join ''
            if ($atlas.Count -ne 1 -or @($atlas[0].chars).Count -ne 13 -or
                @($atlas[0].chars | Where-Object { $_.Length -ne 6 }).Count -ne 0 -or
                ($atlas[0].chars -join '') -cne $expectedGlyphs) {
                throw 'Invalid weapon attack projectile glyphs in Java pack.'
            }
            $reader = [IO.BinaryReader]::new($archive.GetEntry('assets/astralrecord/textures/font/weapon_attack.png').Open())
            try { $header = $reader.ReadBytes(24) }
            finally { $reader.Dispose() }
            # PNG signature, IHDR chunk, and 6 by 13 cells of 32 px.
            if ([BitConverter]::ToString($header) -cne '89-50-4E-47-0D-0A-1A-0A-00-00-00-0D-49-48-44-52-00-00-00-C0-00-00-01-A0') {
                throw 'Invalid weapon attack projectile atlas dimensions in Java pack.'
            }
        }
    }
    finally {
        $archive.Dispose()
    }
    $javaName = "$sha1.zip"
    $bedrockName = "$sha256.mcpack"
    Move-Item -LiteralPath $java -Destination (Join-Path $output $javaName) -Force
    Move-Item -LiteralPath $bedrock -Destination (Join-Path $output $bedrockName) -Force

    $javaManifest = [ordered]@{
        sha1 = $sha1
        actionRingPanel = $panelRevision
        guiTheme = $guiTheme
        gameplaySounds = $gameplaySounds
    }
    if ($null -ne $combatRewardPlaque) {
        $javaManifest.combatRewardPlaque = $combatRewardPlaque
    }
    if ($null -ne $challengeCountdown) { $javaManifest.challengeCountdown = $challengeCountdown }
    if ($null -ne $challengeEntry) { $javaManifest.challengeEntry = $challengeEntry }
    if ($null -ne $challengePanel) { $javaManifest.challengePanel = $challengePanel }
    if ($null -ne $menuPanel) { $javaManifest.menuPanel = $menuPanel }
    if ($null -ne $dungeonGeneration) { $javaManifest.dungeonGeneration = $dungeonGeneration }
    if ($null -ne $dungeonClearSound) { $javaManifest.dungeonClearSound = $dungeonClearSound }
    if ($null -ne $levelUpSounds) { $javaManifest.levelUpSounds = $levelUpSounds }
    if ($null -ne $skillSounds) { $javaManifest.skillSounds = $skillSounds }
    if ($null -ne $skillVisuals) { $javaManifest.skillVisuals = $skillVisuals }
    if ($null -ne $gatheringPresentation) { $javaManifest.gatheringPresentation = $gatheringPresentation }
    if ($null -ne $campfireRecovery) { $javaManifest.campfireRecovery = $campfireRecovery }
    if ($null -ne $mobOverhead) { $javaManifest.mobOverhead = $mobOverhead }
    if ($null -ne $mobCombatCues) { $javaManifest.mobCombatCues = $mobCombatCues }
    if ($null -ne $receptionDisplay) {
        $javaManifest.receptionDisplay = $receptionDisplay
    }
    if ($null -ne $hotbarEmptySlot) {
        $javaManifest.hotbarEmptySlot = $hotbarEmptySlot
    }
    if ($null -ne $skillCastHud) {
        $javaManifest.skillCastHud = $skillCastHud
    }
    if ($null -ne $orbRemotePanel) {
        $javaManifest.orbRemotePanel = $orbRemotePanel
    }
    if ($null -ne $statusSheetPanel) {
        $javaManifest.statusSheetPanel = $statusSheetPanel
    }
    if ($null -ne $equipmentPanel) {
        $javaManifest.equipmentPanel = $equipmentPanel
    }
    if ($null -ne $skillAndBestiaryPanels) {
        $javaManifest.skillAndBestiaryPanels = $skillAndBestiaryPanels
    }
    if ($null -ne $menuLayoutPanels) {
        $javaManifest.menuLayoutPanels = $menuLayoutPanels
    }
    if ($null -ne $dungeonReturnPortal) {
        $javaManifest.dungeonReturnPortal = $dungeonReturnPortal
    }
    if ($null -ne $stellaSeedPortal) {
        $javaManifest.stellaSeedPortal = $stellaSeedPortal
    }
    if ($null -ne $stellaMapTable) {
        $javaManifest.stellaMapTable = $stellaMapTable
    }
    if ($null -ne $seleneaPresentation) {
        $javaManifest.seleneaPresentation = $seleneaPresentation
    }
    if ($null -ne $archmagePhoenixPresentation) {
        $javaManifest.archmagePhoenixPresentation = $archmagePhoenixPresentation
    }
    if ($null -ne $nyxeronPresentation) {
        $javaManifest.nyxeronPresentation = $nyxeronPresentation
    }
    if ($null -ne $mossZombiePresentation) {
        $javaManifest.mossZombiePresentation = $mossZombiePresentation
    }
    if ($null -ne $sunbirdPresentation) {
        $javaManifest.sunbirdPresentation = $sunbirdPresentation
    }
    if ($null -ne $itemTooltips) {
        $javaManifest.itemTooltips = $itemTooltips
    }
    if ($null -ne $skillTooltips) {
        $javaManifest.skillTooltips = $skillTooltips
    }
    if ($null -ne $weaponAttackProjectiles) {
        $javaManifest.weaponAttackProjectiles = $weaponAttackProjectiles
    }
    if ($null -ne $skillEffects) {
        $javaManifest.skillEffects = $skillEffects
    }
    if ($null -ne $questTrackingHud) {
        $javaManifest.questTrackingHud = $questTrackingHud
    }
    if ($null -ne $locationHud) {
        $javaManifest.locationHud = $locationHud
    }
    if ($null -ne $actionRingCooldownHud) {
        $javaManifest.actionRingCooldownHud = $actionRingCooldownHud
    }
    if ($null -ne $actionRingLabel) {
        $javaManifest.actionRingLabel = $actionRingLabel
    }
    if ($null -ne $dodgeChargesHud) {
        $javaManifest.dodgeChargesHud = $dodgeChargesHud
    }
    if ($null -ne $fishingRodTip) {
        $javaManifest.fishingRodTip = $fishingRodTip
    }
    if ($null -ne $profileHud) {
        $javaManifest.profileHud = $profileHud
    }
    if ($null -ne $wideCombatMeter) {
        $javaManifest.wideCombatMeter = $wideCombatMeter
    }
    if ($null -ne $wornHelmetModels) {
        $javaManifest.wornHelmetModels = $wornHelmetModels
    }
    $manifestFileName = if ($Component.PSObject.Properties['resourcePackManifestFileName'] -and -not [string]::IsNullOrWhiteSpace([string]$Component.resourcePackManifestFileName)) {
        [string]$Component.resourcePackManifestFileName
    }
    else {
        'manifest.json'
    }
    [ordered]@{
        java = $javaManifest
        bedrock = [ordered]@{
            sha256 = $sha256
            uuid = $uuid
        }
    } | ConvertTo-Json -Compress | Set-Content -LiteralPath (Join-Path $output $manifestFileName) -Encoding UTF8

    Get-ChildItem -LiteralPath $output -File |
        Where-Object { $_.Name -cmatch $archiveNamePattern -and $_.Name -cnotin @($javaName, $bedrockName) } |
        Remove-Item -Force

    Add-PreviousReleasePacks $Component $output $manifestFileName
    return [pscustomobject]@{
        OutputDirectory = $output
        JavaArchiveName = $javaName
        BedrockArchiveName = $bedrockName
        ManifestFileName = $manifestFileName
    }
}

function Invoke-ResourcePackOnlyDeployment {
    param($Configuration, $Plan)

    Assert-PathExists -Label 'API 配置先' -Path $Plan.DeployPath
    $apiDeploymentLock = $null
    $apiBuildLock = $null
    $sharedLock = $null
    try {
        $sharedLock = Enter-SharedPackLock $Configuration.api
        $apiDeploymentLock = Enter-ApiDeploymentLock $Plan.DeployPath
        $apiBuildLock = Enter-ApiDeploymentLock $Plan.BuildOutputPath -BuildOutput
        $published = Publish-ResourcePacks -Component $Configuration.api
        $targetPackDir = Join-Path $Plan.DeployPath 'resource-packs'
        New-Item -ItemType Directory -Path $targetPackDir -Force | Out-Null
        Copy-Item -LiteralPath (Join-Path $published.OutputDirectory $published.JavaArchiveName) `
            -Destination (Join-Path $targetPackDir $published.JavaArchiveName) -Force
        Copy-Item -LiteralPath (Join-Path $published.OutputDirectory $published.BedrockArchiveName) `
            -Destination (Join-Path $targetPackDir $published.BedrockArchiveName) -Force
        Copy-Item -LiteralPath (Join-Path $published.OutputDirectory $published.ManifestFileName) `
            -Destination (Join-Path $targetPackDir $published.ManifestFileName) -Force
        Publish-SharedDevPacks $Configuration.api
    }
    finally {
        if ($sharedLock) { $sharedLock.Dispose() }
        if ($apiBuildLock) { $apiBuildLock.Dispose() }
        if ($apiDeploymentLock) { $apiDeploymentLock.Dispose() }
    }
    Write-Step "Java・Bedrock リソースパック（$($published.ManifestFileName)）の更新が完了しました。"
}

function Invoke-DatabaseMigrations {
    param($MigrationConfig)

    if ($null -eq $MigrationConfig -or -not $MigrationConfig.enabled) {
        return
    }

    Assert-PathExists -Label "Database migration project" -Path $MigrationConfig.projectPath
    Assert-PathExists -Label "Database migration config" -Path $MigrationConfig.configPath

    Write-Step "Applying and validating database migrations"
    & dotnet run --project $MigrationConfig.projectPath -- --config $MigrationConfig.configPath
    if ($LASTEXITCODE -ne 0) {
        throw "Database migration failed. API deployment was not started."
    }
}

function Invoke-ManagementDatabaseMigrations {
    param($MigrationConfig, [switch]$AllowOptional)

    if ($null -eq $MigrationConfig -or -not $MigrationConfig.enabled) {
        if ($AllowOptional) { return }
        throw "ManagementDB migration must be enabled when API deployment is enabled."
    }

    Assert-PathExists -Label "ManagementDB migration project" -Path $MigrationConfig.projectPath
    Assert-PathExists -Label "ManagementDB migration config" -Path $MigrationConfig.configPath

    Write-Step "Applying and validating ManagementDB migrations"
    & dotnet run --project $MigrationConfig.projectPath -- --config $MigrationConfig.configPath
    if ($LASTEXITCODE -ne 0) {
        throw "ManagementDB migration failed. API and WEB deployment were not started."
    }
}

function Invoke-HistoryDatabaseMigrations {
    param($MigrationConfig, [switch]$AllowOptional)

    if ($null -eq $MigrationConfig -or -not $MigrationConfig.enabled) {
        if ($AllowOptional) { return }
        throw "HistoryDB migration must be enabled when API deployment is enabled."
    }

    Assert-PathExists -Label "HistoryDB migration project" -Path $MigrationConfig.projectPath
    Assert-PathExists -Label "HistoryDB migration config" -Path $MigrationConfig.configPath

    Write-Step "Applying and validating HistoryDB migrations"
    & dotnet run --project $MigrationConfig.projectPath -- --config $MigrationConfig.configPath
    if ($LASTEXITCODE -ne 0) {
        throw "HistoryDB migration failed. API and WEB deployment were not started."
    }
}

function Deploy-WebArtifact {
    param(
        $Component,
        [string]$Name,
        [switch]$RestoreOnFailure,
        [ref]$RecoveryRequired,
        [string]$DeploymentLockName,
        [switch]$SiteOnly
    )

    Assert-PathExists -Label "$Name build output" -Path $Component.buildOutputPath
    Assert-PathExists -Label "$Name deploy path" -Path $Component.deployPath

    $deploymentLockExclusion = @(if ($Name -ceq 'API') { $script:apiDeploymentLockName }
        elseif ($DeploymentLockName) { $DeploymentLockName })
    $backupOptions = @{}
    $mirrorOptions = @{}
    $offlineOptions = @{}
    $backupExcludedFiles = $deploymentLockExclusion
    if ($SiteOnly) {
        $siteDirectories = @($Component.preserveDirectories | ForEach-Object { Join-Path $Component.deployPath $_ })
        $backupOptions = @{ AdditionalExcludedDirectories = $siteDirectories; ExcludeJunctions = $true }
        $backupExcludedFiles += @('app_offline.htm', 'appsettings*.json') + @($Component.preserveFilePatterns)
        $mirrorOptions.ExcludeJunctions = $true
        $offlineOptions = @{ NewOnly = $true; RecoveryRequired = $RecoveryRequired }
    }
    Backup-DeployTarget -Component $Component -AdditionalExcludedFiles $backupExcludedFiles @backupOptions
    if (!$SiteOnly -and $RecoveryRequired) { $RecoveryRequired.Value = $true }
    $offlinePath = Enter-AppOffline -Component $Component -Name $Name @offlineOptions
    $canStart = $true

    try {
        $excludeDirectories = @()
        if ($Component.backup.enabled) {
            $excludeDirectories += (Join-Path $Component.deployPath $Component.backup.folderName)
        }

        if ($null -ne $Component.preserveDirectories) {
            foreach ($directoryName in @($Component.preserveDirectories)) {
                $excludeDirectories += (Join-Path $Component.deployPath $directoryName)
                if ($SiteOnly) {
                    $excludeDirectories += (Join-Path $Component.buildOutputPath $directoryName)
                }
            }
        }

        $excludeFiles = @("app_offline.htm") + $deploymentLockExclusion
        if ($null -ne $Component.preserveFilePatterns) {
            $excludeFiles += @($Component.preserveFilePatterns)
        }
        if ($RestoreOnFailure) {
            # バックアップに含まれない運用ファイルは配布・復元の両方で保持する。
            $excludeFiles += @('appsettings*.json','web.config','token.txt')
            $backupExclusions = $Component.backup.PSObject.Properties['excludeFilePatterns']
            if ($Component.backup.enabled -and $backupExclusions -and $backupExclusions.Value) {
                $excludeFiles += @($backupExclusions.Value)
            }
        }

        Write-Step "Deploying $Name to $($Component.deployPath)"
        Invoke-RobocopyMirror -Source $Component.buildOutputPath -Destination $Component.deployPath -ExcludeDirectories $excludeDirectories -ExcludeFiles $excludeFiles @mirrorOptions
    }
    catch {
        if ($RestoreOnFailure) {
            $canStart = $false
            if ($Component.backup.enabled) {
                $backupPath = Join-Path $Component.deployPath $Component.backup.folderName
                try {
                    Write-Step "配布前の $Name をバックアップから復元"
                    Invoke-RobocopyMirror -Source $backupPath -Destination $Component.deployPath -ExcludeDirectories $excludeDirectories -ExcludeFiles $excludeFiles @mirrorOptions
                    $canStart = $true
                }
                catch { Write-Warning "$Name の復元に失敗しました。バックアップと app_offline.htm を保持します。$($_.Exception.Message)" }
            } else {
                Write-Warning "$Name のバックアップが無効です。app_offline.htm を保持します。"
            }
        }
        throw
    }
    finally {
        if ($canStart) {
            Exit-AppOffline -Path $offlinePath
            if ($RecoveryRequired) { $RecoveryRequired.Value = $false }
        }
    }
}

function Assert-ApiResourcePackMigrationTarget {
    param([string]$MigrationName, [string]$MigrationConfigPath, [string]$ApiSettingsPath)

    $manifest = Read-JsonFile -Label "$MigrationName 設定" -Path $MigrationConfigPath
    $source = $manifest.PSObject.Properties['sourceApiAppsettingsPath']
    if (!$source -or [string]::IsNullOrWhiteSpace([string]$source.Value)) {
        throw "$MigrationName の sourceApiAppsettingsPath に配布先の appsettings.json を指定してください。"
    }
    $sourcePath = [IO.Path]::GetFullPath([IO.Path]::Combine((Split-Path -Parent $MigrationConfigPath), [string]$source.Value))
    if ($sourcePath -ine $ApiSettingsPath) {
        throw "$MigrationName の sourceApiAppsettingsPath が API 配布先の appsettings.json と一致しません。"
    }

    $selected = $manifest.PSObject.Properties['connectionStringName']
    $connectionName = if ($MigrationName -ceq 'managementDatabaseMigrations') { 'Management' }
        elseif ($selected -and ![string]::IsNullOrWhiteSpace([string]$selected.Value)) { ([string]$selected.Value).Trim() }
        else { 'SqlServer' }
    if ($MigrationName -cne 'managementDatabaseMigrations' -and $connectionName -cnotin @('SqlServer','History')) {
        throw "$MigrationName の connectionStringName は既存の migration runner が対応する名前を指定してください。"
    }
    $connections = $manifest.PSObject.Properties['connectionStrings']
    if ($connections -and $connections.Value) {
        $explicit = $connections.Value.PSObject.Properties[$connectionName]
        if ($explicit -and ![string]::IsNullOrWhiteSpace([string]$explicit.Value)) {
            throw "$MigrationName は明示の接続文字列で API 配布先の接続設定を上書きできません。"
        }
    }
}

function Invoke-ApiResourcePackDeployment {
    param($Configuration, $GateConfiguration, $Plan)

    $mode = Get-ControlGateMode $GateConfiguration
    foreach ($command in @('dotnet', 'robocopy')) {
        if (!(Test-CommandExists -Name $command)) { throw "$command が見つかりません。" }
    }
    Assert-PathExists -Label 'API 配置先' -Path $Plan.DeployPath
    Assert-PathExists -Label 'API プロジェクト' -Path $Plan.ProjectPath
    $runReference = ''
    $gate = $null
    $apiDeploymentLock = $null
    $apiBuildLock = $null
    $settingsLocks = [Collections.Generic.List[IO.FileStream]]::new()
    $sharedLock = $null
    $stage = $null
    $apiStage = $null
    $recoveryRequired = $false
    $outcome = 'Failed'
    try {
        if ($mode -ceq 'Managed') {
            $runReference = New-ControlGateRunReference (Join-Path $env:LOCALAPPDATA 'AstralRecord/ApiResourcePackDeploy')
            $gate = Enter-ControlGate -Configuration $GateConfiguration -Operation '01' -DirectoriesOnly `
                -RuntimeServerIds @() -AffectedPaths @($Plan.DeployPath) -RequiredState 'Stopped' -RunReference $runReference
            Write-Host "Control 予約: $($gate.ReservationId)  実行参照: $runReference"
            Assert-ControlGateStep $gate 'Deploy'
        }

        $apiDeploymentLock = Enter-ApiDeploymentLock $Plan.DeployPath
        $apiBuildLock = Enter-ApiDeploymentLock $Plan.BuildOutputPath -BuildOutput
        $sharedLock = Enter-SharedPackLock $Configuration.api
        $apiSettingsPath = Join-Path $Plan.DeployPath 'appsettings.json'
        $settingsLocks.Add([IO.File]::Open($apiSettingsPath, 'Open', 'Read', 'Read'))
        Assert-ApiDatabaseTargets $Plan.DeployPath $ApiEnvironment
        Assert-SkillTreeMigrationKeyReady -ApiComponent $Configuration.api
        foreach ($name in @('databaseMigrations', 'historyDatabaseMigrations', 'managementDatabaseMigrations')) {
            $migration = $Configuration.PSObject.Properties[$name]
            if ($migration -and $migration.Value -and $migration.Value.enabled) {
                Assert-PathExists -Label "$name プロジェクト" -Path $migration.Value.projectPath
                $migrationPath = $migration.Value.configPath
                Assert-PathExists -Label "$name 設定" -Path $migrationPath
                $settingsLocks.Add([IO.File]::Open($migrationPath, 'Open', 'Read', 'Read'))
                Assert-ApiResourcePackMigrationTarget $name $migrationPath $apiSettingsPath
            }
        }
        $offlinePath = Join-Path $Plan.DeployPath 'app_offline.htm'
        # 共用の bin/publish は別の実行で上書きされるため、毎回空の作業領域を使う。
        $stage = New-ReleaseStage Api
        $Configuration.api.buildOutputPath = $stage
        $syncPlan = $null
        if ($ApiEnvironment -eq 'dev') {
            # 手動の全体配布時も、次回の Dev 更新が同じ入力をビルドし直さないよう基準を揃える。
            if ($env:COMPUTERNAME -ieq 'DEV-01' -and $Plan.ConfigPath -ieq (Join-Path $PSScriptRoot 'deploy-dev.local.json')) {
                Import-Module (Join-Path $PSScriptRoot '../minestom-dev/MinestomDeployment.psm1')
                $repoPath = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../..'))
                $syncPlan = Get-DevCompanionSyncPlan -Repo $repoPath -Target 'C:\server\AstralRecord-Dev\10_Dev' -DevConfigPath $Plan.ConfigPath
            }
            Publish-DotNetProject -Component $Configuration.api -Name 'API'
            $null = Publish-ResourcePacks -Component $Configuration.api
            $apiStage = New-ReleaseStage Api
            New-ApiReleasePayload $stage (Join-Path $apiStage 'payload')
        } else {
            Copy-ApiReleaseToStage $ReleaseId $stage
            Add-PreviousReleasePacks $Configuration.api (Join-Path $stage 'resource-packs') 'manifest.json'
        }

        if ($gate) { Assert-ControlGateStep $gate 'Deploy' }
        if ($ApiEnvironment -eq 'prod') {
            $currentHash = Get-ApiMigrationHash $Plan $settingsLocks
            $null = Get-ReleaseRecord Api $ReleaseId -RequireConfirmed -MigrationHash $currentHash
        }
        $gameMigration = $Configuration.PSObject.Properties['databaseMigrations']
        Invoke-DatabaseMigrations -MigrationConfig $(if ($gameMigration) { $gameMigration.Value })
        Invoke-HistoryDatabaseMigrations -MigrationConfig $Configuration.historyDatabaseMigrations -AllowOptional:$AllowOptionalMigrations
        Invoke-ManagementDatabaseMigrations -MigrationConfig $Configuration.managementDatabaseMigrations -AllowOptional:$AllowOptionalMigrations

        if ($gate) { Assert-ControlGateStep $gate 'Deploy' }
        if (Test-Path -LiteralPath $offlinePath) {
            throw '配布準備中に API が別の操作で停止しました。配置作業を中止します。'
        }
        Deploy-WebArtifact -Component $Configuration.api -Name 'API' -RestoreOnFailure -RecoveryRequired ([ref]$recoveryRequired)
        if ($ApiEnvironment -eq 'dev') {
            Publish-SharedDevPacks $Configuration.api
            $null = Save-ReleaseCandidate Api $apiStage -MigrationHash $Plan.MigrationHash
            if ($syncPlan) { Write-DevCompanionSyncState $syncPlan }
        } else {
            Write-ReleaseDeployment Api $ReleaseId
        }
        $outcome = 'Succeeded'
    }
    finally {
        if ($sharedLock) { $sharedLock.Dispose() }
        foreach ($settingsLock in $settingsLocks) { $settingsLock.Dispose() }
        if ($apiBuildLock) { $apiBuildLock.Dispose() }
        if ($apiDeploymentLock) { $apiDeploymentLock.Dispose() }
        if ($gate -and $recoveryRequired) {
            Write-Warning "API の復旧を確認できないため Control 予約 $($gate.ReservationId) を保持します。予約記録: $($gate.LeaseFile)  実行参照: $runReference"
        } elseif ($gate) {
            try { Complete-ControlGate $gate $runReference -Outcome $outcome }
            catch {
                if ($outcome -ceq 'Succeeded') { throw }
                Write-Warning "Control 予約 $($gate.ReservationId) の解放に失敗しました。予約記録: $($gate.LeaseFile)  実行参照: $runReference  $($_.Exception.Message)"
            }
        }
        Remove-ReleaseStage Api $stage
        Remove-ReleaseStage Api $apiStage
    }
    Write-Step 'API と Java・Bedrock リソースパックの配布が完了しました。'
}

function Deploy-FolderArtifact {
    param($Component, [string]$Name)

    Assert-PathExists -Label "$Name source path" -Path $Component.sourcePath
    Assert-PathExists -Label "$Name deploy path" -Path $Component.deployPath

    Backup-DeployTarget -Component $Component

    $excludeDirectories = @()
    if ($Component.backup.enabled) {
        $excludeDirectories += (Join-Path $Component.deployPath $Component.backup.folderName)
    }

    if ($null -ne $Component.preserveDirectories) {
        foreach ($directoryName in @($Component.preserveDirectories)) {
            $excludeDirectories += (Join-Path $Component.deployPath $directoryName)
        }
    }

    $excludeFiles = @()
    if ($null -ne $Component.preserveFilePatterns) {
        $excludeFiles += @($Component.preserveFilePatterns)
    }

    Write-Step "Deploying $Name to $($Component.deployPath)"
    Invoke-RobocopyMirror -Source $Component.sourcePath -Destination $Component.deployPath -ExcludeDirectories $excludeDirectories -ExcludeFiles $excludeFiles
}

function Invoke-IisReset {
    param(
        [string]$ComputerName,
        [ValidateSet("start", "stop", "restart")]
        [string]$Action
    )

    Write-Step "IIS $Action on $ComputerName"
    & $script:iisResetCommand $ComputerName "/$Action"
    if ($LASTEXITCODE -ne 0) {
        throw "iisreset /$Action failed for $ComputerName."
    }
}

if (-not (Test-Path -LiteralPath $ConfigPath)) {
    throw "Config file not found: $ConfigPath"
}

$configText = Get-Content -LiteralPath $ConfigPath -Raw -Encoding UTF8
try { $config = $configText | ConvertFrom-Json }
catch { throw "配布設定の JSON を読み取れません: $ConfigPath" }
if ($WebOnly) {
    . (Join-Path $PSScriptRoot 'ReleaseArtifacts.ps1')
    . (Join-Path $PSScriptRoot '../web/WebDeployment.ps1')
    $plan = Get-WebDeploymentPlan -Configuration $config -ConfigPath (Resolve-Path -LiteralPath $ConfigPath).Path -BuildOnly:$WebBuildOnly
    if ($WebPlan) { return $plan }
    Invoke-WebDeployment -Component $config.web -ConfigText $configText -Plan $plan -BuildOnly:$WebBuildOnly
    return
}
# Keep older local settings usable while an existing run still references its original config bytes.
function Resolve-LegacyMigrationPaths($config) {
$toolRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
foreach ($migration in @(
    @{ Name='databaseMigrations'; LegacyDirectories=@('db-migrate', '13-db-migrate'); RunnerDirectory='db/migrate-game'; ConfigDirectory='db/migrate-game'; ConfigName='db-migrate'; Project='DbMigrateTool.csproj' },
    @{ Name='historyDatabaseMigrations'; LegacyDirectories=@('db-migrate', '13-db-migrate', '15-history-db-migrate'); RunnerDirectory='db/migrate-game'; ConfigDirectory='db/migrate-history'; ConfigName='history-db-migrate'; Project='DbMigrateTool.csproj' },
    @{ Name='managementDatabaseMigrations'; LegacyDirectories=@('management-db-migrate', '14-management-db-migrate'); RunnerDirectory='db/migrate-management'; ConfigDirectory='db/migrate-management'; ConfigName='management-db-migrate'; Project='ManagementDbMigrateTool.csproj' }
)) {
    $migrationProperty = $config.PSObject.Properties[$migration.Name]
    if (!$migrationProperty -or !$migrationProperty.Value) { continue }
    $migrationConfig = $migrationProperty.Value
    foreach ($path in @(
        @{ Property='projectPath'; Directory=$migration.RunnerDirectory; File=$migration.Project },
        @{ Property='configPath'; Directory=$migration.ConfigDirectory; File="$($migration.ConfigName).config.json" },
        @{ Property='configPath'; Directory=$migration.ConfigDirectory; File="$($migration.ConfigName).local.json" }
    )) {
        $property = $migrationConfig.PSObject.Properties[$path.Property]
        if (!$property) { continue }
        foreach ($legacyDir in $migration.LegacyDirectories) {
            $legacy = Join-Path $toolRoot (Join-Path $legacyDir $path.File)
            if (([string]$property.Value).Replace('/', '\') -ieq $legacy -and !(Test-Path -LiteralPath $legacy -PathType Leaf)) {
                $property.Value = Join-Path $toolRoot (Join-Path $path.Directory $path.File)
                break
            }
        }
    }
}
}
Resolve-LegacyMigrationPaths $config
. (Join-Path $PSScriptRoot 'ReleaseArtifacts.ps1')
if ($ApiResourcePackOnly) {
    . (Join-Path $PSScriptRoot '../api-resourcepack/DeploymentPlan.ps1')
    . (Join-Path $PSScriptRoot '../api-resourcepack/Release.ps1')
    if ($ApiEnvironment -eq 'prod' -and ($ResourcePackOnly -or $AllowOptionalMigrations)) {
        throw '本番は確認済み API とパックをまとめて配布します。'
    }
    if ($ApiEnvironment -eq 'dev' -and $ReleaseId) { throw 'Dev ビルドへ本番配布の版は指定できません。' }
    $releasePath = ''
    $plan = Get-ApiResourcePackDeploymentPlan -Configuration $config -ConfigPath (Resolve-Path -LiteralPath $ConfigPath).Path `
        -AllowOptionalMigrations:($AllowOptionalMigrations -or $ResourcePackOnly)
    Assert-ApiReleaseDestination $config.api $ApiEnvironment
    if (!$ResourcePackOnly) { Assert-ApiDatabaseTargets $plan.DeployPath $ApiEnvironment }
    if ($ApiEnvironment -eq 'prod') {
        $releasePath = Resolve-ConfirmedRelease Api $ReleaseId
        $null = Get-ReleaseRecord Api $ReleaseId -MigrationHash (Get-ApiMigrationHash $plan)
    } elseif (!$ResourcePackOnly) {
        $prodPath = Join-Path $PSScriptRoot 'deploy-debug.local.json'
        if (![IO.File]::Exists($prodPath)) { $prodPath = Join-Path $PSScriptRoot 'deploy-debug.config.json' }
        $prodConfig = Read-JsonFile '本番 DB 移行設定' $prodPath
        Resolve-LegacyMigrationPaths $prodConfig
        $prodPlan = Get-ApiResourcePackDeploymentPlan -Configuration $prodConfig -ConfigPath $prodPath
        $plan | Add-Member NoteProperty MigrationHash (Get-ApiMigrationHash $prodPlan)
    }
    $plan | Add-Member NoteProperty ReleasePath $releasePath
    $plan.ScriptFiles += @((Join-Path $PSScriptRoot 'ReleaseArtifacts.ps1'),(Join-Path $PSScriptRoot '../api-resourcepack/Release.ps1'))
    if ($ApiResourcePackPlan) { return $plan }

    if ($ResourcePackOnly) {
        Invoke-ResourcePackOnlyDeployment -Configuration $config -Plan $plan
        return
    }
    Import-Module (Join-Path $PSScriptRoot '../../dev/control-gate/Control.Gate.psm1') -Force
    Invoke-ApiResourcePackDeployment -Configuration $config -GateConfiguration (ConvertFrom-Json -InputObject $configText -AsHashtable) -Plan $plan
    return
}
if (!$MasterDataOnly) {
    throw 'deploy-debug.ps1 は現在 -MasterDataOnly / -ApiResourcePackOnly / -WebOnly 専用です。'
}
Import-Module (Join-Path $PSScriptRoot '../../dev/control-gate/Control.Gate.psm1') -Force
Assert-DevFilebaseIsolation -ConfigPath $ConfigPath
if (!$WorkflowRunDirectory) { throw 'マスタ反映は master-data-reload/reload.bat から実行してください。' }
$gateConfiguration=Get-Content -LiteralPath $ConfigPath -Raw -Encoding UTF8 | ConvertFrom-Json -AsHashtable
$gateMode=Get-ControlGateMode $gateConfiguration
if ($gateMode -eq 'Managed') {
    $lease=[Environment]::GetEnvironmentVariable('ASTRALRECORD_CONTROL_GATE_LEASE','Process')
    if (!$WorkflowRunDirectory -or !$lease -or !(Test-Path -LiteralPath $lease -PathType Leaf)) {
        throw 'Managed direct deployment requires the guided 03 workflow and inherited Control gate lease.'
    }
    $backendPaths=@()
    if ($config.fileDatabase.enabled) {
        $backendPaths+=[IO.Path]::GetFullPath([string]$config.fileDatabase.deployPath)
        $backendPaths+=[IO.Path]::GetFullPath([string]$config.fileDatabase.sourcePath)
    }
    $backendServerIds=@(Get-DeploymentGateRuntimeServerIds -Configuration $gateConfiguration `
        -RuntimeServerIds @($gateConfiguration.devWorkflow.migration.serverIds) -MasterDataOnly -ServerAlreadyRunning:$ServerAlreadyRunning)
    $backendRequiredState=if ($ServerAlreadyRunning) { 'Running' } else { 'Stopped' }
    $backendMinestomDevMasterReload=$false
    if ($backendServerIds.Count -eq 1 -and $backendServerIds[0] -ceq 'Dev') {
        . (Join-Path $PSScriptRoot '../maintenance/Distribution.ps1')
        $devServerRoot = Resolve-DevServerRoot -Configuration $gateConfiguration
        $backendMinestomDevMasterReload=Test-Path -LiteralPath (Join-Path $devServerRoot 'Start-Minestom.ps1') -PathType Leaf
    }
    $backendGate=if ($backendMinestomDevMasterReload) {
        Enter-ControlGate -Configuration $gateConfiguration -Operation '03' `
            -RuntimeServerIds @() -AffectedPaths $backendPaths `
            -RequiredState $backendRequiredState -RunReference $WorkflowRunDirectory -DirectoriesOnly
    } else {
        Enter-ControlGate -Configuration $gateConfiguration -Operation '03' `
            -RuntimeServerIds $backendServerIds -AffectedPaths $backendPaths `
            -RequiredState $backendRequiredState -RunReference $WorkflowRunDirectory
    }
}

if ($config.PSObject.Properties['api'] -and $config.api) { $config.api.enabled = $false }
if ($config.PSObject.Properties['web'] -and $config.web) { $config.web.enabled = $false }

if (-not (Test-CommandExists -Name "robocopy")) {
    throw "robocopy command was not found."
}

$script:iisResetCommand = Resolve-IisResetCommand -IisConfig $config.iis

$iisStopped = $false
$progressLock=$null
$apiDeploymentLock=$null
$apiBuildLock=$null
$webDeploymentLock=$null
$webBuildLock=$null
$progressStage='Build'
$script:devBuildIsolated=if ($WorkflowRunDirectory) { Test-DevBuildIsolation $config } else { $false }

try {
    if ($WorkflowRunDirectory) {
        if (![IO.Path]::IsPathRooted($WorkflowRunDirectory) -or !(Test-Path -LiteralPath $WorkflowRunDirectory -PathType Container) -or
            $WorkflowFingerprint -notmatch '^[a-f0-9]{64}$') { throw 'Invalid workflow progress location or fingerprint.' }
        $progressLock=[IO.File]::Open((Join-Path $WorkflowRunDirectory 'run.lock'),'OpenOrCreate','ReadWrite','None')
        if ((Test-Path -LiteralPath (Join-Path $WorkflowRunDirectory 'dev-deployment-progress.json')) -or
            (Test-Path -LiteralPath (Join-Path $WorkflowRunDirectory 'deploy-action-success.json'))) {
            throw 'This run already has deployment evidence. Use the guided recovery workflow.'
        }
        $workflowState=Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $WorkflowRunDirectory 'workflow-state.json') | ConvertFrom-Json
        if ($workflowState.status -cne 'Deploying' -or $workflowState.label -cne 'Dev' -or $workflowState.configurationFingerprint -cne $WorkflowFingerprint) {
            throw 'Dev workflow state does not match this deployment.'
        }
        $actualFingerprint=Get-DevDeploymentFingerprint -ConfigPath $ConfigPath -Mode 'MasterDataOnly'
        if ($actualFingerprint -cne $WorkflowFingerprint) { throw 'Deployment configuration changed before the backend started.' }
    }
    Write-DevDeploymentProgress $progressStage 'Running'
    try {
    $progressStage='Files'; Write-DevDeploymentProgress $progressStage 'Running'

    if ($config.fileDatabase.enabled) {
        $fileStage = New-ReleaseStage Filebase
        try {
            $copy = Join-Path $fileStage 'payload'
            Copy-DevFilebaseSnapshot $config.fileDatabase.sourcePath $copy
            $config.fileDatabase.sourcePath = $copy
            Deploy-FolderArtifact -Component $config.fileDatabase -Name 'FileDatabase'
            [IO.File]::WriteAllText((Join-Path $WorkflowRunDirectory 'filebase-stage.txt'), [IO.Path]::GetFileName($fileStage))
        } catch {
            Remove-ReleaseStage Filebase $fileStage
            throw
        }
    }
}
catch {
    Write-DevDeploymentProgress $progressStage 'Failed'
    throw
}
finally {
    if ($iisStopped) {
        try {
            Invoke-IisReset -ComputerName $config.iis.host -Action "start"
        }
        catch {
            Write-DevDeploymentProgress $progressStage 'Failed'
            Write-Error $_
            throw
        }
    }
}

Write-DevDeploymentProgress 'Completed' 'Completed'
Write-Step "Deployment completed successfully"
} finally {
    if ($webBuildLock) { $webBuildLock.Dispose() }
    if ($webDeploymentLock) { $webDeploymentLock.Dispose() }
    if ($apiBuildLock) { $apiBuildLock.Dispose() }
    if ($apiDeploymentLock) { $apiDeploymentLock.Dispose() }
    if ($progressLock) { $progressLock.Dispose() }
}
