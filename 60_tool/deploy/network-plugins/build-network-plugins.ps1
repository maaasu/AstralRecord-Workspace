#requires -Version 7.0
[CmdletBinding()]
param(
    [ValidateSet('All', 'Lobby', 'Proxy', 'Extension')]
    [string]$Target = 'All',
    [switch]$SkipTests,
    [string]$OutputDirectory = '',
    [switch]$Deploy,
    [string]$ConfigPath = '',
    [switch]$Plan
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot '../maintenance/Distribution.ps1')

function Assert-ChildPath {
    param(
        [Parameter(Mandatory = $true)]
        [string]$Root,
        [Parameter(Mandatory = $true)]
        [string]$Path
    )

    $rootPath = [System.IO.Path]::GetFullPath($Root).TrimEnd(
        [System.IO.Path]::DirectorySeparatorChar,
        [System.IO.Path]::AltDirectorySeparatorChar) + [System.IO.Path]::DirectorySeparatorChar
    $childPath = [System.IO.Path]::GetFullPath($Path)
    if (-not $childPath.StartsWith($rootPath, [System.StringComparison]::OrdinalIgnoreCase)) {
        throw "Deployment path is outside its expected root: $childPath"
    }
}

function Assert-RegularFileOrMissing {
    param(
        [Parameter(Mandatory = $true)]
        [string]$Path,
        [Parameter(Mandatory = $true)]
        [string]$Label
    )

    if (-not (Test-Path -LiteralPath $Path)) {
        return
    }

    $item = Get-Item -Force -LiteralPath $Path
    $isReparsePoint = ($item.Attributes -band [System.IO.FileAttributes]::ReparsePoint) -ne 0
    if (-not ($item -is [System.IO.FileInfo]) -or $isReparsePoint) {
        throw "$Label must be a regular non-reparse file or be absent: $Path"
    }
}

function Assert-ReadableRegularFile {
    param(
        [Parameter(Mandatory = $true)]
        [string]$Path,
        [Parameter(Mandatory = $true)]
        [string]$Label
    )

    Assert-RegularFileOrMissing -Path $Path -Label $Label
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) {
        throw "$Label does not exist: $Path"
    }

    $stream = $null
    try {
        $stream = [System.IO.File]::Open(
            $Path,
            [System.IO.FileMode]::Open,
            [System.IO.FileAccess]::Read,
            [System.IO.FileShare]::Read)
    }
    finally {
        if ($null -ne $stream) {
            $stream.Dispose()
        }
    }
}

function Enter-ExclusiveFileLock {
    param(
        [Parameter(Mandatory = $true)]
        [string]$Path,
        [Parameter(Mandatory = $true)]
        [string]$Label
    )

    Assert-RegularFileOrMissing -Path $Path -Label $Label
    try {
        return [System.IO.File]::Open(
            $Path,
            [System.IO.FileMode]::OpenOrCreate,
            [System.IO.FileAccess]::ReadWrite,
            [System.IO.FileShare]::None)
    }
    catch [System.IO.IOException] {
        throw "$Label is already held by another build/deployment process: $Path"
    }
}

function Exit-ExclusiveFileLock {
    param(
        [System.IO.FileStream]$Lock,
        [string]$Path
    )

    if ($null -eq $Lock) {
        return
    }
    $Lock.Dispose()
    if ([string]::IsNullOrWhiteSpace($Path)) {
        return
    }

    try {
        Assert-RegularFileOrMissing -Path $Path -Label 'Lock file'
        if (Test-Path -LiteralPath $Path -PathType Leaf) {
            Remove-Item -LiteralPath $Path -Force
        }
    }
    catch {
        Write-Warning "Lock file could not be removed: $Path"
    }
}

function Resolve-NetworkDeployDirectory {
    param(
        [Parameter(Mandatory = $true)]
        [ValidateSet('Lobby', 'Proxy', 'Extension')]
        [string]$Key,
        [Parameter(Mandatory = $true)]
        [string]$Path
    )

    if ($Path -notmatch '^(?:[A-Za-z]:[\\/]|\\\\)') {
        throw "$Key deployDirectory must be an absolute drive or UNC path: $Path"
    }

    $resolved = Get-MaintenanceAbsolutePath $Path
    if (-not (Test-Path -LiteralPath $resolved -PathType Container)) {
        throw "$Key deployDirectory does not exist: $resolved"
    }

    $serverRoot = $null
    if ($Key -eq 'Lobby') {
        $serverRoot = Get-BukkitServerRoot $resolved
        $expected = Get-BukkitArtifactPath $serverRoot 'plugins/AstralRecordLobby.jar'
        if ([IO.Path]::GetDirectoryName($expected) -ine $resolved) {
            throw "Lobby JAR の配布先は $([IO.Path]::GetDirectoryName($expected)) です。"
        }
    }
    elseif ($Key -eq 'Proxy') {
        if ([IO.Path]::GetFileName($resolved) -ine 'plugins') {
            throw "Proxy deployDirectory must be a plugins directory: $resolved"
        }
        $serverRoot = Get-MaintenanceAbsolutePath ([IO.Path]::GetDirectoryName($resolved))
    }
    elseif ($Key -eq 'Extension') {
        $geyserDir = [IO.Path]::GetDirectoryName($resolved)
        $pluginsDir = if ($geyserDir) { [IO.Path]::GetDirectoryName($geyserDir) } else { '' }
        if ([IO.Path]::GetFileName($resolved) -ine 'extensions' -or
            [IO.Path]::GetFileName($geyserDir) -ine 'Geyser-Velocity' -or
            [IO.Path]::GetFileName($pluginsDir) -ine 'plugins') {
            throw "Extension deployDirectory must be plugins/Geyser-Velocity/extensions: $resolved"
        }
        $serverRoot = Get-MaintenanceAbsolutePath ([IO.Path]::GetDirectoryName($pluginsDir))
    }

    return [PSCustomObject]@{
        Directory = $resolved
        ServerRoot = $serverRoot
    }
}

function Invoke-PluginBuild {
    param(
        [Parameter(Mandatory = $true)]
        [string]$ProjectDirectory,
        [Parameter(Mandatory = $true)]
        [string]$ArtifactId
    )

    $pomPath = Join-Path $ProjectDirectory 'pom.xml'
    if (-not (Test-Path -LiteralPath $pomPath -PathType Leaf)) {
        throw "$ArtifactId pom.xml does not exist: $pomPath"
    }

    $arguments = @('clean', 'package')
    if ($SkipTests) {
        $arguments += '-Dmaven.test.skip=true'
    }

    Write-Host "Building $ArtifactId..."
    Push-Location $ProjectDirectory
    try {
        & mvn @arguments | Out-Host
        $mavenExitCode = $LASTEXITCODE
        if ($mavenExitCode -ne 0) {
            throw "$ArtifactId Maven build failed with exit code $mavenExitCode."
        }
    }
    finally {
        Pop-Location
    }

    $targetDirectory = Join-Path $ProjectDirectory 'target'
    $jars = @(Get-ChildItem -LiteralPath $targetDirectory -Filter "$ArtifactId-*.jar" -File |
        Where-Object { -not $_.Name.StartsWith('original-', [System.StringComparison]::OrdinalIgnoreCase) })
    if ($jars.Count -ne 1) {
        throw "Expected exactly one $ArtifactId JAR in $targetDirectory, found $($jars.Count)."
    }

    Assert-ReadableRegularFile -Path $jars[0].FullName -Label "$ArtifactId built JAR"
    return $jars[0].FullName
}

function Publish-NetworkJar {
    param(
        [Parameter(Mandatory = $true)]
        [string]$SourceJar,
        [Parameter(Mandatory = $true)]
        [string]$DeployDirectory,
        [Parameter(Mandatory = $true)]
        [string]$DestinationJar,
        [string]$Key = '',
        [string]$ServerRoot = ''
    )

    $jarStaging = "$DestinationJar.new"
    $jarBackup = "$DestinationJar.old"

    Assert-ChildPath -Root $DeployDirectory -Path $DestinationJar
    Assert-ChildPath -Root $DeployDirectory -Path $jarStaging
    Assert-ChildPath -Root $DeployDirectory -Path $jarBackup
    Assert-RegularFileOrMissing -Path $DestinationJar -Label 'Deployed JAR'
    Assert-RegularFileOrMissing -Path $jarStaging -Label 'Staged JAR'
    Assert-RegularFileOrMissing -Path $jarBackup -Label 'Backup JAR'

    if ($Key -eq 'Lobby' -and $ServerRoot) {
        $requiredVersion = Get-BukkitJarMinimumVersion $SourceJar
        if ($requiredVersion) {
            Assert-BukkitTargetVersion $requiredVersion $ServerRoot $DeployDirectory
        }
    }

    if (Test-Path -LiteralPath $jarBackup) {
        Assert-ReadableRegularFile -Path $jarBackup -Label 'Backup JAR'
        if (Test-Path -LiteralPath $DestinationJar) {
            Assert-ReadableRegularFile -Path $DestinationJar -Label 'Deployed JAR'
            Remove-Item -LiteralPath $jarBackup -Force
        }
        else {
            Move-Item -LiteralPath $jarBackup -Destination $DestinationJar
        }
    }
    if (Test-Path -LiteralPath $jarStaging) {
        Remove-Item -LiteralPath $jarStaging -Force
    }

    Copy-Item -LiteralPath $SourceJar -Destination $jarStaging
    Assert-ReadableRegularFile -Path $jarStaging -Label 'Staged JAR'
    $builtHash = (Get-FileHash -Algorithm SHA256 -LiteralPath $SourceJar).Hash
    $stagedHash = (Get-FileHash -Algorithm SHA256 -LiteralPath $jarStaging).Hash
    if (-not [string]::Equals($builtHash, $stagedHash, [System.StringComparison]::OrdinalIgnoreCase)) {
        Remove-Item -LiteralPath $jarStaging -Force
        throw "Staged JAR hash does not match the built JAR: $DestinationJar"
    }

    $hadJar = Test-Path -LiteralPath $DestinationJar
    try {
        if ($hadJar) {
            Move-Item -LiteralPath $DestinationJar -Destination $jarBackup
        }
        Move-Item -LiteralPath $jarStaging -Destination $DestinationJar
    }
    catch {
        if (Test-Path -LiteralPath $jarBackup) {
            Assert-ReadableRegularFile -Path $jarBackup -Label 'Backup JAR'
            if (Test-Path -LiteralPath $DestinationJar) {
                Assert-RegularFileOrMissing -Path $DestinationJar -Label 'Partially published JAR'
                Remove-Item -LiteralPath $DestinationJar -Force
            }
            Move-Item -LiteralPath $jarBackup -Destination $DestinationJar
        }
        elseif (-not $hadJar -and (Test-Path -LiteralPath $DestinationJar)) {
            Assert-RegularFileOrMissing -Path $DestinationJar -Label 'Partially published JAR'
            Remove-Item -LiteralPath $DestinationJar -Force
        }
        throw
    }

    if (Test-Path -LiteralPath $jarBackup) {
        try {
            Assert-RegularFileOrMissing -Path $jarBackup -Label 'Backup JAR'
            Remove-Item -LiteralPath $jarBackup -Force
        }
        catch {
            Write-Warning "Old JAR backup could not be removed: $jarBackup"
        }
    }

    Write-Host "Deployed JAR: $DestinationJar"
}

$toolDirectory = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$workspaceRoot = Split-Path -Parent $toolDirectory
if ([string]::IsNullOrWhiteSpace($OutputDirectory)) {
    $resolvedOutputDirectory = Get-MaintenanceAbsolutePath (Join-Path $PSScriptRoot 'output')
}
else {
    $resolvedOutputDirectory = Get-MaintenanceAbsolutePath ([System.IO.Path]::GetFullPath($OutputDirectory))
}

if (Test-Path -LiteralPath $resolvedOutputDirectory -PathType Leaf) {
    throw "OutputDirectory points to a file: $resolvedOutputDirectory"
}

$projects = @()
if ($Target -in @('All', 'Lobby')) {
    $projects += [PSCustomObject]@{
        Key = 'Lobby'
        ArtifactId = 'AstralRecordLobby'
        Directory = Join-Path $workspaceRoot '10_plugin\AstralRecordLobby'
        PomPath = Join-Path $workspaceRoot '10_plugin\AstralRecordLobby\pom.xml'
        OutputName = 'AstralRecordLobby.jar'
        DeployDirectory = $null
        ServerRoot = $null
        DestinationJar = $null
    }
}
if ($Target -in @('All', 'Proxy')) {
    $projects += [PSCustomObject]@{
        Key = 'Proxy'
        ArtifactId = 'AstralRecordProxy'
        Directory = Join-Path $workspaceRoot '10_plugin\AstralRecordProxy'
        PomPath = Join-Path $workspaceRoot '10_plugin\AstralRecordProxy\pom.xml'
        OutputName = 'AstralRecordProxy.jar'
        DeployDirectory = $null
        ServerRoot = $null
        DestinationJar = $null
    }
}
if ($Target -in @('All', 'Extension')) {
    $projects += [PSCustomObject]@{
        Key = 'Extension'
        ArtifactId = 'AstralRecordGeyserExtension'
        Directory = Join-Path $workspaceRoot '10_plugin\AstralRecordGeyserExtension'
        PomPath = Join-Path $workspaceRoot '10_plugin\AstralRecordGeyserExtension\pom.xml'
        OutputName = 'AstralRecordGeyserExtension.jar'
        DeployDirectory = $null
        ServerRoot = $null
        DestinationJar = $null
    }
}

foreach ($project in $projects) {
    if (-not (Test-Path -LiteralPath $project.Directory -PathType Container)) {
        throw "$($project.ArtifactId) project directory does not exist: $($project.Directory)"
    }
    if (-not (Test-Path -LiteralPath $project.PomPath -PathType Leaf)) {
        throw "$($project.ArtifactId) pom.xml does not exist: $($project.PomPath)"
    }
}

$resolvedConfigPath = $null
if ($Deploy) {
    if ([string]::IsNullOrWhiteSpace($ConfigPath)) {
        $localPath = Join-Path $PSScriptRoot 'network-plugins.local.json'
        $defaultPath = Join-Path $PSScriptRoot 'network-plugins.config.json'
        $ConfigPath = if (Test-Path -LiteralPath $localPath -PathType Leaf) { $localPath } else { $defaultPath }
    }
    $ConfigPath = [System.IO.Path]::GetFullPath($ConfigPath)
    Assert-MaintenanceNoLinks $ConfigPath
    if (-not (Test-Path -LiteralPath $ConfigPath -PathType Leaf)) {
        throw "Network plugin deployment config does not exist: $ConfigPath"
    }
    $resolvedConfigPath = (Resolve-Path -LiteralPath $ConfigPath).Path
    try {
        $config = Get-Content -Raw -Encoding UTF8 -LiteralPath $resolvedConfigPath | ConvertFrom-Json -AsHashtable
    }
    catch {
        throw "Network plugin deployment config could not be read: $resolvedConfigPath"
    }
    if ($null -eq $config -or -not $config.ContainsKey('destinations') -or $config['destinations'] -isnot [System.Collections.IDictionary]) {
        throw "Network plugin deployment config requires a destinations object: $resolvedConfigPath"
    }

    $seenDestinations = [System.Collections.Generic.HashSet[string]]::new([System.StringComparer]::OrdinalIgnoreCase)
    foreach ($project in $projects) {
        $rawDestination = [string]$config['destinations'][$project.Key]
        if ([string]::IsNullOrWhiteSpace($rawDestination)) {
            throw "destinations.$($project.Key) is not configured in $resolvedConfigPath."
        }
        $resolvedTarget = Resolve-NetworkDeployDirectory -Key $project.Key -Path $rawDestination
        $destinationJar = Join-Path $resolvedTarget.Directory $project.OutputName
        Assert-ChildPath -Root $resolvedTarget.Directory -Path $destinationJar
        Assert-RegularFileOrMissing -Path $destinationJar -Label "$($project.Key) deployed JAR"
        Assert-RegularFileOrMissing -Path "$destinationJar.new" -Label "$($project.Key) staged JAR"
        Assert-RegularFileOrMissing -Path "$destinationJar.old" -Label "$($project.Key) backup JAR"
        if (-not $seenDestinations.Add($destinationJar)) {
            throw "Duplicate deployment destination: $destinationJar"
        }
        if ((Test-MaintenanceOverlap $resolvedOutputDirectory $resolvedTarget.Directory) -or
            ($resolvedTarget.ServerRoot -and (Test-MaintenanceOverlap $resolvedOutputDirectory $resolvedTarget.ServerRoot))) {
            throw "OutputDirectory must not overlap deployment directory or server root: $resolvedOutputDirectory"
        }
        $project.DeployDirectory = $resolvedTarget.Directory
        $project.ServerRoot = $resolvedTarget.ServerRoot
        $project.DestinationJar = $destinationJar
    }
}

if ($Plan) {
    return @{
        ConfigPath = $resolvedConfigPath
        OutputDirectory = $resolvedOutputDirectory
        Deploy = [bool]$Deploy
        Projects = @($projects | ForEach-Object {
            @{
                Key = $_.Key
                ArtifactId = $_.ArtifactId
                ProjectDirectory = $_.Directory
                PomPath = $_.PomPath
                OutputName = $_.OutputName
                OutputJar = (Join-Path $resolvedOutputDirectory $_.OutputName)
                DeployDirectory = $_.DeployDirectory
                DestinationJar = $_.DestinationJar
            }
        })
    }
}

New-Item -ItemType Directory -Path $resolvedOutputDirectory -Force | Out-Null
$buildLockPath = Join-Path $resolvedOutputDirectory '.network-plugins-build.lock'
$buildLock = $null
$deployLocks = [System.Collections.Generic.List[object]]::new()
try {
    if ($Deploy) {
        $uniqueDeployDirs = @($projects | ForEach-Object { $_.DeployDirectory } | Sort-Object -Unique)
        foreach ($dir in $uniqueDeployDirs) {
            $lockPath = Join-Path $dir '.network-plugins-deploy.lock'
            Assert-ChildPath -Root $dir -Path $lockPath
            $lockHandle = Enter-ExclusiveFileLock -Path $lockPath -Label "Network plugin deployment lock ($dir)"
            $deployLocks.Add([PSCustomObject]@{ Handle = $lockHandle; Path = $lockPath })
        }
    }
    $buildLock = Enter-ExclusiveFileLock -Path $buildLockPath -Label 'Network plugin build lock'

    $builtArtifacts = @()
    foreach ($project in $projects) {
        $builtJar = Invoke-PluginBuild -ProjectDirectory $project.Directory -ArtifactId $project.ArtifactId
        $outputJar = Join-Path $resolvedOutputDirectory $project.OutputName
        Assert-ChildPath -Root $resolvedOutputDirectory -Path $outputJar
        Assert-RegularFileOrMissing -Path $outputJar -Label "$($project.ArtifactId) output JAR"
        Copy-Item -LiteralPath $builtJar -Destination $outputJar -Force
        Assert-ReadableRegularFile -Path $outputJar -Label "$($project.ArtifactId) output JAR"
        Write-Host "Built JAR: $outputJar"
        $builtArtifacts += [PSCustomObject]@{
            Project = $project
            OutputJar = $outputJar
        }
    }

    if ($Deploy) {
        foreach ($artifact in $builtArtifacts) {
            Publish-NetworkJar -SourceJar $artifact.OutputJar `
                -DeployDirectory $artifact.Project.DeployDirectory `
                -DestinationJar $artifact.Project.DestinationJar `
                -Key $artifact.Project.Key `
                -ServerRoot $artifact.Project.ServerRoot
        }
        Write-Host 'Build and deployment completed. Restart the target server (Lobby / Velocity Proxy) to load the updated JARs.'
    }
    else {
        Write-Host 'Build only completed. No server deployment was performed.'
    }
}
finally {
    Exit-ExclusiveFileLock -Lock $buildLock -Path $buildLockPath
    for ($i = $deployLocks.Count - 1; $i -ge 0; $i--) {
        Exit-ExclusiveFileLock -Lock $deployLocks[$i].Handle -Path $deployLocks[$i].Path
    }
}
