#requires -Version 7.0
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot '../Distribution.ps1')
$fixture = Join-Path ([IO.Path]::GetTempPath()) ('ar-world-distribution-' + [guid]::NewGuid().ToString('N'))
function Put([string]$Path, [string]$Text) {
    [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($Path)) | Out-Null
    [IO.File]::WriteAllText($Path, $Text)
}
function Check([bool]$Value, [string]$Message) { if (!$Value) { throw $Message } }
function Reject([scriptblock]$Action, [string]$Pattern) {
    try { & $Action | Out-Null } catch { if ($_.Exception.Message -match $Pattern) { return }; throw }
    throw "Expected failure matching $Pattern"
}
function New-Run([string]$Name) { return [IO.Directory]::CreateDirectory((Join-Path $fixture $Name)).FullName }
function Journal([string]$Run) { return Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $Run 'deployment.json') | ConvertFrom-Json -AsHashtable }

$src = Join-Path $fixture 'Build'
$dst = Join-Path $fixture 'Dev'
$paper = Join-Path $fixture 'Paper'
$path = 'plugins/AstralRecord/worlds/hub/example'
$configPath = 'plugins/data/patchbukkit/patchbukkit.config.toml'
$terrain = 'dimensions/minecraft/overworld/region/r.-2.4.mca'
$relativePaper = 'plugins/data/patchbukkit/paper-runtime/' + $path
$srcNative = Join-Path $src ('maps/main/' + $path)
$srcPaper = Join-Path $src $relativePaper
$dstNative = Join-Path $dst ('world/' + $path)
$dstPaper = Join-Path $dst $relativePaper
$paperWorld = Join-Path $paper $path
Put "$src/$configPath" "[paper]`nversion = '26.3'"
Put "$dst/$configPath" "[paper]`nversion = '26.3'"
Put "$src/pumpkin.toml" "default_level_name = 'maps/main' # active`n[world]`ndefault_level_name = 'unused'"
Put "$dst/pumpkin.toml" "[logging]`ndefault_level_name = 'unused'"
Put "$paper/version_history.json" '{"currentVersion":"1.21.11-2560-main (MC: 1.21.11)"}'
$config = @{
    schemaVersion=1
    servers=@(@{id='src';enabled=$true;rootPath=$src}, @{id='dst';enabled=$true;rootPath=$dst}, @{id='paper';enabled=$true;rootPath=$paper})
    distributions=@(@{enabled=$true;kind='World';source='src';relativePath=$path;targets=@('dst')})
}
$locations = [ordered]@{'source-native'=$srcNative; 'source-template'=$srcPaper; 'native'=$dstNative; 'template'=$dstPaper; 'paper'=$paperWorld}
foreach ($pair in $locations.GetEnumerator()) {
    Put "$($pair.Value)/level.dat" ("level-" + $pair.Key)
    Put "$($pair.Value)/$terrain" ("terrain-" + $pair.Key)
    foreach ($private in @('uid.dat','session.lock','players/data/me.dat','playerdata/me.dat','stats/me.json','advancements/me.json')) {
        Put (Join-Path $pair.Value $private) $pair.Key
    }
}
$plan = @(Get-MaintenancePlan $config)
Check ($plan.Count -eq 2 -and $plan[0].destination -eq $dstNative -and $plan[1].destination -eq $dstPaper) 'Missing native or template world in Plan'
Check (@($plan | Where-Object { $_.source -ne $srcNative -or $_.root -ne $dst }).Count -eq 0) 'Source must be native and both operations must share the server lock'

$run = New-Run dual
Invoke-MaintenanceDeploy $config $run
$journal = Journal $run
Check ($journal.status -eq 'Deployed' -and @($journal.operations | Where-Object status -eq 'Applied').Count -eq 2) 'Both worlds must be journalled'
foreach ($name in @('native','template')) {
    $world = $locations[$name]
    Check ([IO.File]::ReadAllText("$world/$terrain") -ceq 'terrain-source-native') 'Latest game edits must reach each world'
    foreach ($private in @('uid.dat','players/data/me.dat','playerdata/me.dat','stats/me.json','advancements/me.json')) {
        Check ([IO.File]::ReadAllText((Join-Path $world $private)) -ceq $name) 'Destination identity or player data mixed'
    }
    Check (!(Test-Path -LiteralPath "$world/session.lock")) 'Session lock was cloned'
}
$repeat = New-Run unchanged
Invoke-MaintenanceDeploy $config $repeat
Check (@((Journal $repeat).operations | Where-Object status -eq 'Unchanged').Count -eq 2) 'Identical shared world data must remain unchanged'
Restore-MaintenanceDeployment $run
foreach ($name in @('native','template')) {
    Check ([IO.File]::ReadAllText((Join-Path $locations[$name] $terrain)) -ceq "terrain-$name") 'Restore failed to recover the original world'
}

# Interrupt the second atomic swap after its backup was moved. Restore must recover both.
$failedRun = New-Run interrupted
function Move-Item([string]$LiteralPath, [string]$Destination, [switch]$Force) {
    if ($Destination -eq $dstPaper -and [IO.Path]::GetFileName($LiteralPath) -eq 'stage') { throw 'fixture-interrupted' }
    Microsoft.PowerShell.Management\Move-Item @PSBoundParameters
}
try { Reject { Invoke-MaintenanceDeploy $config $failedRun } 'fixture-interrupted' }
finally { Remove-Item -LiteralPath Function:Move-Item }
$journal = Journal $failedRun
Check ($journal.status -eq 'Failed' -and $journal.operations[0].status -eq 'Applied' -and $journal.operations[1].status -eq 'Applying') 'Partial application must be recoverable'
Restore-MaintenanceDeployment $failedRun
foreach ($name in @('native','template')) {
    $world = $locations[$name]
    Check ([IO.File]::ReadAllText("$world/$terrain") -ceq "terrain-$name" -and [IO.File]::ReadAllText("$world/uid.dat") -ceq $name) 'Partial restore mixed up world ownership'
}

$fresh = Join-Path $fixture 'New-Dev'
Put "$fresh/$configPath" "[paper]`nversion = '26.3'"
Put "$fresh/pumpkin.toml" '"default_level_name" = "seed-world"'
$config.servers[1].rootPath=$fresh
$first = New-Run new-world
Invoke-MaintenanceDeploy $config $first
foreach ($world in @((Join-Path $fresh ('seed-world/' + $path)), (Join-Path $fresh $relativePaper))) {
    Check ([IO.File]::ReadAllText("$world/$terrain") -ceq 'terrain-source-native') 'New world missing'
    Check (!(Test-Path -LiteralPath "$world/uid.dat") -and !(Test-Path -LiteralPath "$world/players")) 'New world cloned private data'
}
$config.servers[1].rootPath=$dst
$config.distributions[0].source='paper'
foreach ($legacy in @('region/r.0.0.mca','DIM-1/entities/r.-1.2.mca','DIM1/poi/r.3.-4.mca')) {
    $old = Join-Path $paperWorld $legacy
    Put $old 'old layout'
    Reject { Get-MaintenancePlan $config } '旧階層.*26\.3.*変換'
    Put "$dst/$configPath" "[paper]`nversion = '1.21.11'"
    Check (@(Get-MaintenancePlan $config).Count -eq 2) 'Matching legacy format must remain distributable'
    Put "$dst/$configPath" "[paper]`nversion = '26.3'"
    [IO.File]::Delete($old)
}
# Empty legacy directories can remain after a genuine conversion.
Check (@(Get-MaintenancePlan $config).Count -eq 2) 'Converted world was rejected due to an empty legacy directory'
$legacyWorld = Join-Path $paper 'world'
Put "$legacyWorld/level.dat" 'ordinary world'
Put "$legacyWorld/region/r.0.0.mca" 'ordinary world stays on its original path'
$config.distributions[0].relativePath = 'world'
Check (@(Get-MaintenancePlan $config)[0].destination -eq (Join-Path $dst 'world')) 'Ordinary world paths were remapped'

$config.distributions[0].relativePath = $path
$config.distributions[0].source = 'src'
$config.distributions[0].targets = @('paper')
Put "$srcNative/region/r.0.0.mca" 'legacy'
Check (@(Get-MaintenancePlan $config)[0].destination -eq $paperWorld) 'Existing standalone Paper distribution was rejected'
$config.distributions[0].relativePath = $path + '_template'
Put "${srcPaper}_template/level.dat" 'unloaded template'
Put "${srcNative}_template/uid.dat" 'placeholder'
$templatePlan = @(Get-MaintenancePlan $config)
Check ($templatePlan.Count -eq 1 -and $templatePlan[0].source -eq "${srcPaper}_template") 'Unloaded template must resolve from the Paper data folder'
New-Item -ItemType Directory -Path "${srcNative}_template/dimensions" | Out-Null
Reject { Get-MaintenancePlan $config } 'level.dat'
Put "$src/pumpkin.toml" "default_level_name = '../outside'"
Reject { Get-MaintenancePlan $config } 'Invalid relative artifact path'
Write-Host "PASS: native source, dual deployment and recovery, private state, templates, same-format and legacy layout. $fixture"
