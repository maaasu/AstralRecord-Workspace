#requires -Version 7.2
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Assert-Equal($Actual, $Expected, [string]$Message) {
    if ($Actual -cne $Expected) { throw "$Message 実際=$Actual 期待=$Expected" }
}

$scriptFile = Join-Path $PSScriptRoot '../Start-Dev2InteractiveBroker.ps1'
. $scriptFile

$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
try { $owner = $identity.User } finally { $identity.Dispose() }
$account = $owner.Translate([Security.Principal.NTAccount]).Value
. (Join-Path $PSScriptRoot '../Install-Dev2Interactive.ps1') -UserSid $owner.Value
$fixedTime = [datetime]'2030-01-01T03:00:00'
$definition = New-Dev2InteractiveTaskDefinition $account (Join-Path $PSHOME 'pwsh.exe') '-NoProfile' $PSHOME $fixedTime
Assert-Equal (Test-Dev2InteractiveTaskTriggers $definition.Triggers $account $owner.Value) $true 'ログオンと復帰用のトリガー'
Assert-Equal (Test-Dev2InteractiveTaskTriggers @($definition.Triggers[0]) $account $owner.Value) $false 'ログオンだけの旧定義'
Assert-Equal ([DateTimeOffset]::Parse($definition.Triggers[1].StartBoundary).LocalDateTime) $fixedTime.AddMinutes(1) '対話中の初回復帰時刻'
Assert-Equal $definition.Principal.LogonType 'Interactive' '対話ログオン'
Assert-Equal $definition.Principal.RunLevel 'Limited' '通常の実行権限'
Assert-Equal $definition.Settings.MultipleInstances 'IgnoreNew' '実行中の重複開始を抑止'
Assert-Equal $definition.Settings.RestartCount 3 '失敗時の再試行回数'
Assert-Equal $definition.Settings.RestartInterval 'PT1M' '失敗時の再試行間隔'
Assert-Equal $definition.Settings.ExecutionTimeLimit 'PT0S' '受付に実行時間制限を設けない'

$agent = [Security.Principal.SecurityIdentifier]::new('S-1-5-19')
$pipeName = 'AstralRecordControl.Dev2Interactive.fixture.' + [guid]::NewGuid().ToString('N')
$pipe = New-Dev2InteractivePipe $pipeName $owner $agent
try {
    $acl = [IO.Pipes.PipesAclExtensions]::GetAccessControl($pipe)
    Assert-Equal ($acl.GetOwner([Security.Principal.SecurityIdentifier]).Value) $owner.Value 'パイプ所有者'
    $rules = $acl.GetAccessRules($true, $true, [Security.Principal.SecurityIdentifier])
    Assert-Equal $rules.Count 3 'パイプACLの件数'
    $agentRule = $rules | Where-Object { $_.IdentityReference.Value -eq $agent.Value }
    $agentRights = [IO.Pipes.PipeAccessRights]'ReadData, WriteData, ReadAttributes, ReadPermissions, Synchronize'
    Assert-Equal ($agentRule.PipeAccessRights -band $agentRights) $agentRights 'サービスの接続権限'
    Assert-Equal ([bool]($agentRule.PipeAccessRights -band [IO.Pipes.PipeAccessRights]::CreateNewInstance)) $false '追加パイプの作成権限'
    $networkRule = $rules | Where-Object { $_.IdentityReference.Value -eq 'S-1-5-2' }
    Assert-Equal $networkRule.AccessControlType 'Deny' 'ネットワークログオン'
    Assert-Equal $networkRule.PipeAccessRights 'FullControl' 'NETWORKの拒否範囲'

    $peer = [PowerShell]::Create()
    try {
        foreach ($expected in 'B','C') {
            $accept = $pipe.WaitForConnectionAsync()
            $peer.Commands.Clear()
            [void]$peer.AddScript({
                param($pipeName)
                $client = [IO.Pipes.NamedPipeClientStream]::new('.', $pipeName, [IO.Pipes.PipeDirection]::InOut)
                try {
                    $client.Connect(2000)
                    $client.WriteByte([byte][char]'?')
                    [char]$client.ReadByte()
                } finally { $client.Dispose() }
            }.ToString()).AddArgument($pipeName)
            $connection = $peer.BeginInvoke()
            [void]$accept.WaitAsync([TimeSpan]::FromSeconds(3)).GetAwaiter().GetResult()
            Assert-Equal (Read-Dev2InteractiveCommand $pipe).Command '?' '1バイト要求'
            Assert-Equal (Write-Dev2InteractiveReply $pipe $expected) $true '1バイト応答の受領'
            $pipe.Disconnect()
            Assert-Equal ($peer.EndInvoke($connection)[0]) $expected '同一パイプでの連続応答'
        }
    } finally { $peer.Dispose() }
} finally { $pipe.Dispose() }

$probe = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
$probe.Start()
try {
    $port = $probe.LocalEndpoint.Port
    $server = [PowerShell]::Create()
    try {
        [byte[]]$json = [Text.Encoding]::UTF8.GetBytes('{"description":"AstralRecord Dev2 | Minestom 26.3","version":{"protocol":777}}')
        [byte[]]$packet = @([int]($json.Length + 2), 0, $json.Length) + $json
        [void]$server.AddScript({
            param($listener, $bytes)
            $client = $listener.AcceptTcpClient()
            try {
                $stream = $client.GetStream()
                $stream.ReadTimeout = 2000
                for ($index = 0; $index -lt 19; $index++) {
                    if ($stream.ReadByte() -lt 0) { throw 'ステータス照会が途中で終了しました。' }
                }
                $stream.Write($bytes)
            } finally { $client.Dispose() }
        }.ToString()).AddArgument($probe).AddArgument($packet)
        $pending = $server.BeginInvoke()
        Assert-Equal (Test-Dev2InteractiveGame $port) $true 'ゲーム応答'
        $server.EndInvoke($pending) | Out-Null
    } finally { $server.Dispose() }

    $time = [Diagnostics.Stopwatch]::StartNew()
    $timedOut = $false
    try { [void](Test-Dev2InteractiveGame $port) } catch [OperationCanceledException] { $timedOut = $true }
    Assert-Equal $timedOut $true '無応答の判定'
    if ($time.ElapsedMilliseconds -ge 1400) { throw '無応答ポートの照会が長すぎます。' }
} finally { $probe.Stop() }
Assert-Equal (Test-Dev2InteractiveGame $port) $false '待受のないポートは停止扱い'

$temp = [IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\')
$root = [IO.Path]::GetFullPath((Join-Path $temp ('dev2-interactive-fixture-' + [guid]::NewGuid().ToString('N'))))
if (!$root.StartsWith($temp + '\', [StringComparison]::OrdinalIgnoreCase)) { throw '一時領域の検証に失敗しました。' }
[void][IO.Directory]::CreateDirectory($root)
$mutex = [Threading.Mutex]::new($false)
$worker = [PowerShell]::Create()
$peer = [PowerShell]::Create()
$stopCanFinish = [Threading.ManualResetEventSlim]::new($true)
$pipe = New-Dev2InteractivePipe $pipeName $owner $agent
$pending = [System.Management.Automation.PSReference]::new($null)
$restarts = [Collections.Generic.Dictionary[guid,object]]::new()
try {
    $mockModule = Join-Path $root 'Dev2InteractiveFixture.psm1'
    $mockSource = @'
function Assert-ProductionTarget([string]$Target) { }
function Assert-LocalDeploymentPaths([string]$Target) { }
function Test-MinestomWrapper { [IO.File]::Exists((Join-Path $PSScriptRoot 'wrapper')) }
function Start-MinestomChecked([string]$Target, [switch]$RequireSaveSession) {
    $action = if ($RequireSaveSession) { 'StartedSaved' } else { 'Started' }
    [IO.File]::AppendAllLines((Join-Path $Target 'action'), [string[]]@($action))
}
function Request-MinestomStop([string]$Target) {
    [IO.File]::AppendAllLines((Join-Path $Target 'action'), [string[]]@('Stopped'))
    if ([IO.File]::Exists((Join-Path $Target 'fail-stop'))) { throw 'fixture stop failed' }
    if (!$script:FixtureStopCanFinish.Wait([TimeSpan]::FromSeconds(10))) { throw 'fixture stop was blocked' }
}
'@
    $mockSource | Set-Content -LiteralPath $mockModule -Encoding utf8
    Initialize-Dev2InteractiveWorker $worker $scriptFile $mockModule $root
    [void]$worker.AddScript({
        param($Target, $StopCanFinish)
        $script:FixtureTarget = $Target
        function Test-Dev2InteractiveGame { [IO.File]::Exists((Join-Path $script:FixtureTarget 'game')) }
        & $script:Dev2Deployment { param($event) $script:FixtureStopCanFinish = $event } $StopCanFinish
    }.ToString()).AddArgument($root).AddArgument($stopCanFinish)
    $worker.Invoke() | Out-Null
    $worker.Commands.Clear()
    foreach ($file in 'server.jar', 'Start-Minestom.ps1') { [IO.File]::WriteAllText((Join-Path $root $file), 'fixture') }

    function Invoke-FixtureCommand([string]$Command, [string]$Expected, [guid]$OperationId = [guid]::Empty,
        [switch]$DeclineDelivery, [switch]$Incomplete) {
        [byte[]]$bytes = @([byte][char]$Command)
        if ($Command -cin 'R','Q') { $bytes += $OperationId.ToByteArray() }
        if ($DeclineDelivery) { $bytes += 1 }
        if ($Incomplete) { $bytes = $bytes[0..2] }
        $accept = $pipe.WaitForConnectionAsync()
        $peer.Commands.Clear()
        [void]$peer.AddScript({
            param($name, $bytes, $incomplete)
            $client = [IO.Pipes.NamedPipeClientStream]::new('.', $name, [IO.Pipes.PipeDirection]::InOut)
            try {
                $client.Connect(2000)
                $client.Write($bytes)
                if (!$incomplete) { [char]$client.ReadByte() }
            } finally { $client.Dispose() }
        }.ToString()).AddArgument($pipeName).AddArgument($bytes).AddArgument($Incomplete.IsPresent)
        $connection = $peer.BeginInvoke()
        [void]$accept.WaitAsync([TimeSpan]::FromSeconds(3)).GetAwaiter().GetResult()
        Invoke-Dev2InteractiveConnection $pipe $worker $root $mutex $restarts $pending
        $responses = $peer.EndInvoke($connection)
        if ($Incomplete) { Assert-Equal $responses.Count 0 '途中で切断した要求'; return }
        Assert-Equal $responses[0] $Expected "$Command の応答"
    }

    function Wait-FixtureOperation {
        if (!$pending.Value.AsyncWaitHandle.WaitOne(3000)) { throw '受付の処理が終了しません。' }
        if ($worker.Streams.Error.Count -gt 0) { throw $worker.Streams.Error[0] }
    }

    Invoke-FixtureCommand '?' '0'
    Wait-FixtureOperation
    $stoppedId = [guid]::NewGuid()
    Invoke-FixtureCommand 'R' '0' $stoppedId
    Wait-FixtureOperation
    Invoke-FixtureCommand 'Q' 'M' $stoppedId
    Invoke-FixtureCommand 'R' 'F'
    Invoke-FixtureCommand 'Q' 'F'
    Invoke-FixtureCommand 'R' '' ([guid]::NewGuid()) -Incomplete
    [void]$mutex.WaitOne(0)
    $busyId = [guid]::NewGuid()
    try {
        Invoke-FixtureCommand 'S' 'B'
        Wait-FixtureOperation
        Invoke-FixtureCommand 'R' 'B' $busyId
        Wait-FixtureOperation
    } finally { $mutex.ReleaseMutex() }
    $journal = Join-Path $root '.minestom-deploy'
    [void][IO.Directory]::CreateDirectory($journal)
    Invoke-FixtureCommand 'S' 'B'
    Wait-FixtureOperation
    [IO.Directory]::Delete($journal)

    Invoke-FixtureCommand 'T' 'C'
    Wait-FixtureOperation
    Invoke-FixtureCommand 'S' 'A' -DeclineDelivery
    Wait-FixtureOperation
    $actionFile = Join-Path $root 'action'
    Assert-Equal ([IO.File]::Exists($actionFile)) $false '受理の応答を送れなかった場合'
    Invoke-FixtureCommand 'S' 'A'
    Wait-FixtureOperation
    Assert-Equal ([IO.File]::ReadAllLines($actionFile) -join ' ') 'Started' '既存起動処理'
    [IO.File]::WriteAllText((Join-Path $root 'game'), '')
    Invoke-FixtureCommand '?' 'C'
    Wait-FixtureOperation
    Invoke-FixtureCommand 'R' 'C' ([guid]::NewGuid())
    Wait-FixtureOperation
    [IO.File]::WriteAllText((Join-Path $root 'wrapper'), '')
    Invoke-FixtureCommand '?' '1'
    Wait-FixtureOperation
    Invoke-FixtureCommand 'T' 'A'
    Wait-FixtureOperation
    Assert-Equal ([IO.File]::ReadAllLines($actionFile) -join ' ') 'Started Stopped' '既存正常停止処理'
    Invoke-FixtureCommand 'R' '0' $stoppedId
    Invoke-FixtureCommand 'R' 'B' $busyId
    Assert-Equal ([IO.File]::ReadAllLines($actionFile).Count) 2 '受理しなかった同じ ID を再実行しない'

    $undelivered = [guid]::NewGuid()
    Invoke-FixtureCommand 'R' 'A' $undelivered -DeclineDelivery
    Wait-FixtureOperation
    Invoke-FixtureCommand 'Q' 'F' $undelivered
    Invoke-FixtureCommand 'R' 'A' $undelivered
    Assert-Equal ([IO.File]::ReadAllLines($actionFile).Count) 2 '再起動受理の配送が確認できなければ停止しない'

    $restartId = [guid]::NewGuid()
    $stopCanFinish.Reset()
    try {
        Invoke-FixtureCommand 'R' 'A' $restartId
        Invoke-FixtureCommand 'V' 'V'
        Invoke-FixtureCommand 'Q' 'A' $restartId
        Invoke-FixtureCommand 'Q' 'M' ([guid]::NewGuid())
        Invoke-FixtureCommand 'R' 'A' $restartId
        Invoke-FixtureCommand 'S' 'B'
        if ($mutex.WaitOne(0)) {
            $mutex.ReleaseMutex()
            throw '再起動中に配布との排他ロックが解放されました。'
        }
    } finally { $stopCanFinish.Set() }
    Wait-FixtureOperation
    Invoke-FixtureCommand 'Q' 'D' $restartId
    Invoke-FixtureCommand 'R' 'A' $restartId
    Assert-Equal ([IO.File]::ReadAllLines($actionFile) -join ' ') 'Started Stopped Stopped StartedSaved' '正常停止後に保存登録を待つ起動を一度だけ実行'

    $failedId = [guid]::NewGuid()
    [IO.File]::WriteAllText((Join-Path $root 'fail-stop'), '')
    Invoke-FixtureCommand 'R' 'A' $failedId
    Wait-FixtureOperation
    Invoke-FixtureCommand 'Q' 'F' $failedId
    Assert-Equal ([IO.File]::ReadAllLines($actionFile) -join ' ') 'Started Stopped Stopped StartedSaved Stopped' '停止失敗後は起動しない'
    Assert-Equal (Get-Dev2InteractiveRestartReply $restarts 'Q' $restartId ([DateTimeOffset]::UtcNow.AddDays(2))) 'M' '保持期限を過ぎた結果'
    $logs = (Get-ChildItem (Join-Path $root 'logs') -File).FullName
    Assert-Equal ([bool](Select-String -LiteralPath $logs -Pattern "R Succeeded $restartId")) $true '予約再起動の結果ログ'
    Assert-Equal ([bool](Select-String -LiteralPath $logs -Pattern "R Failed $failedId")) $true '予約再起動失敗の結果ログ'
} finally {
    $stopCanFinish.Set()
    $pipe.Dispose()
    $peer.Dispose()
    $worker.Dispose()
    $stopCanFinish.Dispose()
    $mutex.Dispose()
    [IO.Directory]::Delete($root, $true)
}
Write-Output 'Dev2 の受付タスク定義、パイプ ACL、起動・停止と予約再起動の排他・結果を一時環境で確認しました。'
