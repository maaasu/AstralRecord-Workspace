#requires -Version 7.0
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot '../Register-ControlPumpkinRuntime.ps1') -PumpkinExecutable unused -ExpectedSha256 ('0' * 64) -JavaExecutable unused

function Assert([bool]$Condition, [string]$Message) { if (!$Condition) { throw $Message } }
function Expect-Failure([scriptblock]$Action, [string]$Message) {
    try { & $Action } catch { return }
    throw $Message
}
function Test-ControlJava25Executable([string]$JavaPath) { Assert (Test-Path -LiteralPath $JavaPath -PathType Leaf) 'Javaの登録パスがありません。' }
function Test-ControlConfiguration([string]$DataRoot, [string]$Component) { }
function Get-ControlRuntimeService([string]$Component) { [pscustomobject]@{ Status=$script:states[$Component] } }
function Start-ControlRuntimeService([string]$Component) {
    if ($Component -eq 'Agent' -and $script:failOnce) { $script:failOnce=$false; throw 'テスト用の起動失敗' }
    $script:states[$Component]='Running'
}
function Stop-ControlRuntimeService([string]$Component) { $script:states[$Component]='Stopped'; $script:stops++ }
function Assert-ControlRunnerUpdateReady([string]$CliPath, [string]$PipeName) {
    Assert (!$script:hold) 'テスト用の保守予約が残っています。'
}

$tempRoot=[IO.Path]::GetFullPath([IO.Path]::GetTempPath())
$leaf='control-pumpkin-test-' + [guid]::NewGuid().ToString('N')
$fixture=Join-Path $tempRoot $leaf
$agentRoot=Join-Path $fixture Agent
$runnerRoot=Join-Path $fixture Runner
$servers=Join-Path $fixture servers
$game=Join-Path $servers '10_Dev'
$jdk=Join-Path $fixture 'jdk25/bin'
$java=Join-Path $jdk 'java.exe'
$native=Join-Path $game 'pumpkin-X64-Windows.exe'
$agentConfig=Join-Path $agentRoot 'config.json'
$runnerConfig=Join-Path $runnerRoot 'config.json'
$script:states=@{ Agent='Running'; Runner='Running' }
$script:failOnce=$false; $script:stops=0; $script:hold=$false
try {
    foreach ($dir in @($game, $agentRoot, $runnerRoot, (Join-Path $jdk server))) { [void][IO.Directory]::CreateDirectory($dir) }
    foreach ($file in @($java, (Join-Path $jdk 'server/jvm.dll'), $native, (Join-Path $game 'pumpkin.toml'))) { [IO.File]::WriteAllText($file, 'fixture') }
    $javaId=[guid]::NewGuid()
    $resources=@{ roots=@(@{ id=[guid]::NewGuid(); path=$servers; displayName='Dev' }); executables=@(@{ id=$javaId; path=$java; displayName='Java 25'; kind='Java' }) }
    $hostId=[guid]::NewGuid()
    @{ hostId=$hostId; localResources=$resources; runnerPipeName='testpipe'; preserve='A' } | ConvertTo-Json -Depth 10 | Set-Content $agentConfig
    @{ hostId=$hostId; localResources=$resources; pipeName='testpipe'; preserve='R' } | ConvertTo-Json -Depth 10 | Set-Content $runnerConfig
    $argsForTest=@{ NativePath=$native; Sha256=(Get-FileHash $native).Hash; JavaPath=$java; NativeId=[guid]::Empty; JavaId=[guid]::Empty; Cli='fixture'; AgentRoot=$agentRoot; RunnerRoot=$runnerRoot }
    $agentBefore=(Get-FileHash $agentConfig).Hash; $runnerBefore=(Get-FileHash $runnerConfig).Hash
    $null=Register-ControlPumpkinRuntime @argsForTest -WhatIf
    Assert ($script:stops -eq 0 -and (Get-FileHash $agentConfig).Hash -eq $agentBefore) 'WhatIfが実環境相当の設定を変更しました。'
    $lock=[IO.File]::Open((Join-Path $runnerRoot 'pumpkin-registration.lock'), 'OpenOrCreate', 'ReadWrite', 'None')
    try {
        Expect-Failure { Register-ControlPumpkinRuntime @argsForTest } '同時登録を許可しました。'
        Assert ($script:stops -eq 0) '同時登録の拒否時にサービスを停止しました。'
    } finally { $lock.Dispose() }
    $script:hold=$true
    Expect-Failure { Register-ControlPumpkinRuntime @argsForTest } '予約中の登録を許可しました。'
    $script:hold=$false; $script:failOnce=$true
    Expect-Failure { Register-ControlPumpkinRuntime @argsForTest } '部分失敗の捕捉に失敗しました。'
    Assert ((Get-FileHash $agentConfig).Hash -eq $agentBefore -and (Get-FileHash $runnerConfig).Hash -eq $runnerBefore) '元の設定を復旧できませんでした。'
    Assert ($script:states.Agent -eq 'Running' -and $script:states.Runner -eq 'Running') '元のサービス状態を復旧できませんでした。'
    $result=Register-ControlPumpkinRuntime @argsForTest
    $r=Read-ControlRuntimeConfig $runnerConfig; $a=Read-ControlRuntimeConfig $agentConfig
    Assert ($result.javaExecutableId -eq $javaId -and $result.executableId -ne $javaId) '別のJava資源または同じ実行IDを割り当てました。'
    Assert ($a.localResources.executables.Count -eq 2 -and $r.localResources.executables.Count -eq 2 -and $r.pumpkinLaunchProfiles.Count -eq 1) '起動設定の登録件数が正しくありません。'
    Assert ($r.pumpkinLaunchProfiles[0].sha256 -ceq $result.sha256 -and !$a.Contains('pumpkinLaunchProfiles') -and $a.preserve -eq 'A' -and $r.preserve -eq 'R') '設定の固定または既存プロパティの維持に失敗しました。'
    $previousStops=$script:stops
    $again=Register-ControlPumpkinRuntime @argsForTest
    Assert ($script:stops -eq $previousStops -and $again.executableId -eq $result.executableId) '再登録でサービスを停止したか、登録IDを変更しました。'
    [IO.File]::AppendAllText($native, 'new')
    Expect-Failure { Register-ControlPumpkinRuntime @argsForTest } '旧ハッシュで差し替え済み実行ファイルを受け入れました。'
    $argsForTest.Sha256=(Get-FileHash $native).Hash
    $updated=Register-ControlPumpkinRuntime @argsForTest
    Assert ($updated.executableId -eq $result.executableId -and $updated.sha256 -cne $result.sha256) '更新時のID維持か再固定に失敗しました。'
    $alternateBin=Join-Path $fixture 'updated-jdk/bin'
    [void][IO.Directory]::CreateDirectory((Join-Path $alternateBin server))
    foreach ($name in @('java.exe','server/jvm.dll')) { Copy-Item -LiteralPath (Join-Path $jdk $name) -Destination (Join-Path $alternateBin $name) }
    $argsForTest.JavaPath=Join-Path $alternateBin java.exe
    $added=Register-ControlPumpkinRuntime @argsForTest
    $after=Read-ControlRuntimeConfig $runnerConfig
    Assert ($added.javaExecutableId -ne $javaId -and $added.executableId -eq $result.executableId -and $after.localResources.executables.Count -eq 3) 'JDK追加時に他の実行資源を上書きしました。'
    Assert ($after.pumpkinLaunchProfiles[0].javaExecutableId -eq $added.javaExecutableId -and $after.localResources.executables[0].id -eq $javaId) '元のJava資源か新しい起動設定を保持できませんでした。'
    Write-Output 'Pumpkinのホスト登録、再登録、ハッシュ照合、予約拒否、部分失敗からの復旧に成功しました。'
} finally {
    $resolved=[IO.Path]::GetFullPath($fixture)
    if ([IO.Path]::GetDirectoryName($resolved) -ieq $tempRoot.TrimEnd('\','/') -and [IO.Path]::GetFileName($resolved) -ceq $leaf -and (Test-Path -LiteralPath $resolved)) {
        Remove-Item -LiteralPath $resolved -Recurse -Force
    }
}
