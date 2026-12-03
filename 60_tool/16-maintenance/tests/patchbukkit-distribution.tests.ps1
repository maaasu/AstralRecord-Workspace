#requires -Version 7.0
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot '../Distribution.ps1')
. (Join-Path $PSScriptRoot '../DeploymentSelection.ps1')
$fixture = Join-Path ([IO.Path]::GetTempPath()) ('ar-patchbukkit-' + [guid]::NewGuid().ToString('N'))
function Put([string]$Path, [string]$Text) {
    New-Item -ItemType Directory -Path ([IO.Path]::GetDirectoryName($Path)) -Force | Out-Null
    [IO.File]::WriteAllText($Path, $Text)
}
function ExpectFailure([scriptblock]$Action, [string]$Pattern) {
    try { & $Action | Out-Null } catch { if ($_.Exception.Message -match $Pattern) { return }; throw }
    throw "Expected failure matching $Pattern"
}

$dev = Join-Path $fixture '10_Dev'
$paper = Join-Path $fixture '26-paper'
$legacy = Join-Path $fixture '99_Dev'
$unidentified = Join-Path $fixture 'unknown'
$patchPlugins = Join-Path $dev 'plugins/data/patchbukkit/patchbukkit-plugins'
$patchData = Join-Path $dev 'plugins/data/patchbukkit/paper-runtime/plugins'
$pluginJar = Join-Path $patchPlugins 'AstralRecord.jar'
New-Item -ItemType Directory -Path $patchPlugins,$unidentified -Force | Out-Null
Put "$dev/plugins/data/patchbukkit/patchbukkit.config.toml" "[other]`nversion = '1.21.11'`n[paper]`nversion = '26.3' # API"
Put "$paper/version_history.json" '{"currentVersion":"26.3-205-main (MC: 26.3)"}'
Put "$legacy/version_history.json" '{"currentVersion":"1.21.11-2560-main (MC: 1.21.11)"}'
Put "$fixture/resources/plugin.yml" "name: AstralRecord`napi-version: '26.3'"
[IO.Compression.ZipFile]::CreateFromDirectory("$fixture/resources", $pluginJar)
Put "$patchData/AstralRecord/waystones.yml" 'new-waystones'
Put "$paper/plugins/AstralRecord.jar" 'previous-paper'
Put "$legacy/plugins/AstralRecord.jar" 'keep-legacy'
$config = @{
    schemaVersion = 1
    servers = @(@{id='dev';rootPath=$dev;enabled=$true}, @{id='paper';rootPath=$paper;enabled=$true},
        @{id='legacy';rootPath=$legacy;enabled=$true}, @{id='unknown';rootPath=$unidentified;enabled=$true})
    distributions = @(
        @{enabled=$true;kind='Jar';source='dev';relativePath='plugins/AstralRecord.jar';targets=@('paper')},
        @{enabled=$true;kind='Placement';source='dev';relativePath='plugins/AstralRecord/waystones.yml';targets=@('paper')})
}
$plan = @(Get-MaintenancePlan $config)
if ($plan[0].source -ne $pluginJar -or $plan[1].source -ne (Join-Path $patchData 'AstralRecord/waystones.yml')) { throw 'PatchBukkit JAR/data source mixup.' }
$run = Join-Path $fixture 'run'
New-Item -ItemType Directory -Path $run | Out-Null
Invoke-MaintenanceDeploy $config $run
if ((Get-FileHash "$paper/plugins/AstralRecord.jar").Hash -cne (Get-FileHash $pluginJar).Hash) { throw 'Wrong JAR deployed.' }
if ([IO.File]::ReadAllText("$paper/plugins/AstralRecord/waystones.yml") -cne 'new-waystones') { throw 'Wrong plugin data deployed.' }
$config.distributions[0].source = 'paper'
$config.distributions[0].targets = @('dev')
if (@(Get-MaintenancePlan $config)[0].destination -ne $pluginJar) { throw 'PatchBukkit nested JAR destination was lost.' }
$config.distributions[0].targets = @('legacy')
ExpectFailure { Get-MaintenancePlan $config } '1\.21\.11.*26\.3'
if ([IO.File]::ReadAllText("$legacy/plugins/AstralRecord.jar") -cne 'keep-legacy') { throw 'Legacy plugin replaced.' }
$config.distributions[0].targets = @('unknown')
ExpectFailure { Get-MaintenancePlan $config } 'バージョンを確認できません'

# ProtocolLib declares the API only in paper-plugin.yml. A dual descriptor must enforce the higher minimum in either file.
$config.distributions[0].targets = @('legacy')
foreach ($case in @(
    @{name='ProtocolLib';paper='26.3'},
    @{name='DualPaper';paper='26.3';bukkit='1.21'},
    @{name='DualBukkit';paper='1.21';bukkit='26.3'}
)) {
    $resources = Join-Path $fixture $case.name
    Put "$resources/paper-plugin.yml" "api-version: '$($case.paper)'"
    if ($case.ContainsKey('bukkit')) { Put "$resources/plugin.yml" "api-version: '$($case.bukkit)'" }
    $config.distributions[0].relativePath = "plugins/$($case.name).jar"
    [IO.Compression.ZipFile]::CreateFromDirectory($resources, (Join-Path $paper $config.distributions[0].relativePath))
    ExpectFailure { Get-MaintenancePlan $config } '1\.21\.11.*26\.3'
}

$config.distributions = @()
$output = Join-Path $fixture 'output'
New-Item -ItemType Directory -Path $output | Out-Null
Copy-Item -LiteralPath $pluginJar -Destination (Join-Path $output 'AstralRecordLobby.jar')
$config.networkPlugins = @{sourceDirectory=$output;destinations=@(@{artifact='AstralRecordLobby.jar';deployDirectory=$patchPlugins})}
$lobby = @(Get-MaintenancePlan $config)[0]
if ($lobby.root -ne $dev -or $lobby.destination -ne (Join-Path $patchPlugins 'AstralRecordLobby.jar')) { throw 'Nested Lobby must use the server-level lock.' }
ExpectFailure { Assert-MaintenanceNetworkRunBoundary $config (Join-Path $dev 'runs') } 'overlaps'
ExpectFailure { Get-BukkitServerRoot $patchData } 'patchbukkit-plugins'
$config.networkPlugins.destinations[0].deployDirectory = Join-Path $legacy 'plugins'
ExpectFailure { Get-MaintenancePlan $config } '1\.21\.11.*26\.3'
$lock = Enter-MaintenanceServerLock $dev
try { ExpectFailure { Enter-MaintenanceServerLock (Get-BukkitServerRoot $patchPlugins) } 'distribution.lock' }
finally { $lock.Dispose() }
Write-Host "PASS: 26.3 Paper/PatchBukkit JAR・データ配置、旧版/不明版の拒否、Lobbyと排他。$fixture"
