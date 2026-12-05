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
            Assert-Equal (Read-Dev2InteractiveCommand $pipe) '?' '1バイト要求'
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
try {
    $mockModule = Join-Path $root 'Dev2InteractiveFixture.psm1'
    $mockSource = @(
        'function Assert-ProductionTarget([string]$Target) { }',
        'function Assert-LocalDeploymentPaths([string]$Target) { }',
        'function Test-MinestomWrapper { [IO.File]::Exists((Join-Path $PSScriptRoot "wrapper")) }',
        'function Start-MinestomChecked([string]$Target) { [IO.File]::WriteAllText((Join-Path $Target "action"), "Started") }',
        'function Request-MinestomStop([string]$Target) { [IO.File]::WriteAllText((Join-Path $Target "action"), "Stopped") }'
    )
    $mockSource | Set-Content -LiteralPath $mockModule -Encoding utf8
    Initialize-Dev2InteractiveWorker $worker $scriptFile $mockModule $root
    [void]$worker.AddScript({
        param($Target)
        $script:FixtureTarget = $Target
        function Test-Dev2InteractiveGame { [IO.File]::Exists((Join-Path $script:FixtureTarget 'game')) }
    }.ToString()).AddArgument($root)
    $worker.Invoke() | Out-Null
    $worker.Commands.Clear()
    foreach ($file in 'server.jar', 'Start-Minestom.ps1') { [IO.File]::WriteAllText((Join-Path $root $file), 'fixture') }

    function Invoke-FixtureCommand([string]$Command, [string]$Expected, [switch]$Deliver) {
        $reply = [Threading.Tasks.TaskCompletionSource[string]]::new()
        $delivery = [Threading.Tasks.TaskCompletionSource[bool]]::new()
        $worker.Commands.Clear()
        [void]$worker.AddScript({
            param($target, $mutex, $command, $reply, $delivery)
            Invoke-Dev2InteractiveRequest $target $script:Dev2Deployment $mutex $command $reply $delivery
        }.ToString()).AddArgument($root).AddArgument($mutex).AddArgument($Command).AddArgument($reply).AddArgument($delivery)
        $invocation = $worker.BeginInvoke()
        try {
            $code = $reply.Task.WaitAsync([TimeSpan]::FromSeconds(3)).GetAwaiter().GetResult()
            Assert-Equal $code $Expected "$Command の応答"
            if ($code -eq 'A' -and $mutex.WaitOne(0)) {
                $mutex.ReleaseMutex()
                throw '受理直後に01・02番の排他ロックが解放されました。'
            }
        } finally { [void]$delivery.TrySetResult($Deliver.IsPresent) }
        $worker.EndInvoke($invocation) | Out-Null
        if ($worker.Streams.Error.Count -gt 0) { throw $worker.Streams.Error[0] }
    }

    Invoke-FixtureCommand '?' '0'
    [void]$mutex.WaitOne(0)
    try { Invoke-FixtureCommand 'S' 'B' } finally { $mutex.ReleaseMutex() }
    $journal = Join-Path $root '.minestom-deploy'
    [void][IO.Directory]::CreateDirectory($journal)
    Invoke-FixtureCommand 'S' 'B'
    [IO.Directory]::Delete($journal)

    Invoke-FixtureCommand 'T' 'C'
    Invoke-FixtureCommand 'S' 'A'
    $actionFile = Join-Path $root 'action'
    Assert-Equal ([IO.File]::Exists($actionFile)) $false '受理の応答を送れなかった場合'
    Invoke-FixtureCommand 'S' 'A' -Deliver
    Assert-Equal ([IO.File]::ReadAllText($actionFile)) 'Started' '既存起動処理'
    [IO.File]::WriteAllText((Join-Path $root 'game'), '')
    Invoke-FixtureCommand '?' 'C'
    [IO.File]::WriteAllText((Join-Path $root 'wrapper'), '')
    Invoke-FixtureCommand '?' '1'
    Invoke-FixtureCommand 'T' 'A' -Deliver
    Assert-Equal ([IO.File]::ReadAllText($actionFile)) 'Stopped' '既存正常停止処理'
    Assert-Equal ([bool](Select-String -LiteralPath (Get-ChildItem (Join-Path $root 'logs') -File).FullName -Pattern 'T Succeeded')) $true '結果ログ'
} finally {
    $worker.Dispose()
    $mutex.Dispose()
    [IO.Directory]::Delete($root, $true)
}
Write-Output 'Dev2 ブローカーのパイプ、受付、排他、結果記録を一時環境で確認しました。'
