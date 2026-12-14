#requires -Version 7.2
[CmdletBinding()]
param([string]$UserSid)

function New-Dev2InteractivePipe([string]$Name, [Security.Principal.SecurityIdentifier]$Owner,
    [Security.Principal.SecurityIdentifier]$Agent) {
    $security = [IO.Pipes.PipeSecurity]::new()
    $security.SetOwner($Owner)
    $security.SetAccessRuleProtection($true, $false)
    $network = [Security.Principal.SecurityIdentifier]::new('S-1-5-2')
    $security.AddAccessRule([IO.Pipes.PipeAccessRule]::new($network, 'FullControl', 'Deny'))
    $security.AddAccessRule([IO.Pipes.PipeAccessRule]::new($Owner, 'FullControl', 'Allow'))
    $agentRights = [IO.Pipes.PipeAccessRights]'ReadWrite, ReadPermissions, Synchronize'
    $security.AddAccessRule([IO.Pipes.PipeAccessRule]::new($Agent, $agentRights, 'Allow'))

    $options = [IO.Pipes.PipeOptions]'Asynchronous, FirstPipeInstance'
    return [IO.Pipes.NamedPipeServerStreamAcl]::Create($Name, 'InOut', 1, 'Byte', $options, 1, 1, $security)
}

function Read-Dev2InteractiveBytes([IO.Stream]$Stream, [byte[]]$Bytes, [Threading.CancellationToken]$Token) {
    $offset = 0
    while ($offset -lt $Bytes.Length) {
        $count = $Stream.ReadAsync($Bytes, $offset, $Bytes.Length - $offset, $Token).GetAwaiter().GetResult()
        if (!$count) { throw [IO.EndOfStreamException]::new('受信データが途中で終了しました。') }
        $offset += $count
    }
}

function Read-Dev2InteractiveVarInt([IO.Stream]$Stream, [Threading.CancellationToken]$Token) {
    $value = 0
    $one = [byte[]]::new(1)
    for ($offset = 0; $offset -le 28; $offset += 7) {
        Read-Dev2InteractiveBytes $Stream $one $Token
        if ($offset -eq 28 -and $one[0] -gt 7) { break }
        $value = $value -bor (($one[0] -band 127) -shl $offset)
        if (($one[0] -band 128) -eq 0) { return $value }
    }
    throw [IO.InvalidDataException]::new('Minecraft の応答の長さが不正です。')
}

# 既存配布スクリプトの起動後検査と同じステータスを、IPC受付用の短い期限で検証する。
function Test-Dev2InteractiveGame([int]$Port = 25574) {
    # Windows can time out before reporting connection refused on an unused port.
    $listeners = [Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners()
    if (!$listeners.Where({ $_.Port -eq $Port }, 'First').Count) { return $false }

    $client = [Net.Sockets.TcpClient]::new([Net.Sockets.AddressFamily]::InterNetwork)
    $timeout = [Threading.CancellationTokenSource]::new(750)
    try {
        try { [void]$client.ConnectAsync([Net.IPAddress]::Loopback, $Port, $timeout.Token).AsTask().GetAwaiter().GetResult() }
        catch [Net.Sockets.SocketException] {
            if ($_.Exception.SocketErrorCode -eq [Net.Sockets.SocketError]::ConnectionRefused) { return $false }
            throw
        }
        $stream = $client.GetStream()
        [byte[]]$request = @(16,0,137,6,9) + [Text.Encoding]::ASCII.GetBytes('127.0.0.1') + @(($Port -shr 8),($Port -band 255),1,1,0)
        [void]$stream.WriteAsync($request, 0, $request.Length, $timeout.Token).GetAwaiter().GetResult()
        $length = Read-Dev2InteractiveVarInt $stream $timeout.Token
        if ($length -lt 2 -or $length -gt 32768) { throw 'Minecraft の応答サイズが不正です。' }

        $packetBytes = [byte[]]::new($length)
        Read-Dev2InteractiveBytes $stream $packetBytes $timeout.Token
        $packet = [IO.MemoryStream]::new($packetBytes, $false)
        try {
            $token = [Threading.CancellationToken]::None
            if ((Read-Dev2InteractiveVarInt $packet $token) -ne 0) { throw 'Minecraft の応答番号が不正です。' }
            $size = Read-Dev2InteractiveVarInt $packet $token
            if ($size -lt 1 -or $size -ne $packet.Length - $packet.Position) { throw 'Minecraft の応答本文の長さが不正です。' }
            $response = [Text.Encoding]::UTF8.GetString($packetBytes, [int]$packet.Position, $size) |
                ConvertFrom-Json -AsHashtable -Depth 16
            $motd = if ($response['description'] -is [string]) { $response['description'] } else { $response['description']['text'] }
            if ($motd -cnotin @('AstralRecord dev | Minestom 26.3', 'AstralRecord Dev2 | Minestom 26.3') -or $response['version']['protocol'] -ne 777) {
                throw '同じポートで別のアプリケーションが応答しています。'
            }
            return $true
        } finally { $packet.Dispose() }
    } finally {
        $client.Dispose()
        $timeout.Dispose()
    }
}

function Get-Dev2InteractiveState([string]$Target, [PSModuleInfo]$Deployment) {
    if (Test-Path -LiteralPath (Join-Path $Target '.minestom-deploy')) { return 'B' }
    & $Deployment { param($p) Assert-LocalDeploymentPaths $p } $Target
    if (!(Test-Path -LiteralPath (Join-Path $Target 'Start-Minestom.ps1') -PathType Leaf)) { return 'C' }

    $wrapper = & $Deployment { Test-MinestomWrapper }
    try { $running = Test-Dev2InteractiveGame } catch { return 'C' }
    if ($running -ne $wrapper) { return 'C' }

    if ($running) {
        # Mutex が放棄されたあとでも、JVM に届いた02番の処理完了を待つ。
        $swapRoot = Join-Path $Target '.minestom-hotswap'
        $swapRequest = Join-Path $swapRoot 'request'
        $requestEntry = Get-Item -LiteralPath $swapRequest -Force -ErrorAction SilentlyContinue
        if ($requestEntry) {
            $rootEntry = Get-Item -LiteralPath $swapRoot -Force
            if ($requestEntry.PSIsContainer -or $requestEntry.Length -gt 128 -or
                (($requestEntry.Attributes -bor $rootEntry.Attributes) -band [IO.FileAttributes]::ReparsePoint)) { return 'C' }
            $requestId = [guid]::Empty
            if (![guid]::TryParseExact([IO.File]::ReadAllText($swapRequest).Trim(), 'D', [ref]$requestId)) { return 'C' }
            if (!(Test-Path -LiteralPath (Join-Path $swapRoot "$requestId/result.json") -PathType Leaf)) { return 'B' }
        }
        return '1'
    }
    if (!(Test-Path -LiteralPath (Join-Path $Target 'server.jar') -PathType Leaf)) { return 'C' }
    return '0'
}

function Write-Dev2InteractiveLog([string]$Target, [string]$Command, [string]$Result, [string]$Detail = '') {
    $logs = Join-Path $Target 'logs'
    [void][IO.Directory]::CreateDirectory($logs)
    $path = Join-Path $logs ('minestom-interactive-' + [DateTimeOffset]::UtcNow.ToString('yyyyMMdd') + '.log')
    $existing = Get-Item -LiteralPath $path -Force -ErrorAction SilentlyContinue
    if ($existing -and ($existing.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw 'Dev2 の操作ログファイルがリンクになっています。'
    }
    $line = '{0:O} {1} {2} {3}' -f [DateTimeOffset]::UtcNow, $Command, $Result, ($Detail -replace '[\r\n]+', ' ')
    [IO.File]::AppendAllText($path, $line + [Environment]::NewLine, [Text.UTF8Encoding]::new($false))
}

function Invoke-Dev2InteractiveRequest(
    [string]$Target, [PSModuleInfo]$Deployment, [Threading.Mutex]$Mutex, [string]$Command,
    [Threading.Tasks.TaskCompletionSource[string]]$Reply, [Threading.Tasks.TaskCompletionSource[bool]]$Delivery,
    [guid]$OperationId, [Threading.Tasks.TaskCompletionSource[string]]$RestartResult) {
    $ErrorActionPreference = 'Stop'
    $owned = $false
    $restart = $Command -ceq 'R'
    $operationDetail = if ($restart) { $OperationId.ToString('D') } else { '' }
    try {
        try { $owned = $Mutex.WaitOne(0) } catch [Threading.AbandonedMutexException] { $owned = $true }
        if (!$owned) { [void]$Reply.TrySetResult('B'); return }
        $state = Get-Dev2InteractiveState $Target $Deployment
        if ($Command -ceq '?') { [void]$Reply.TrySetResult($state); return }
        if ($state -eq 'B') { [void]$Reply.TrySetResult('B'); return }
        if ($restart -and $state -eq '0') { [void]$Reply.TrySetResult('0'); return }
        if (!(($Command -ceq 'S' -and $state -eq '0') -or ($Command -cin 'T','R' -and $state -eq '1')) -or
            ($restart -and !(Test-Path -LiteralPath (Join-Path $Target 'server.jar') -PathType Leaf))) {
            [void]$Reply.TrySetResult('C')
            return
        }

        Write-Dev2InteractiveLog $Target $Command 'Accepted' $operationDetail
        [void]$Reply.TrySetResult('A')
        if (!$Delivery.Task.GetAwaiter().GetResult()) {
            Write-Dev2InteractiveLog $Target $Command 'Cancelled' $operationDetail
            return
        }

        if ($Command -ceq 'S') {
            & $Deployment { param($p) Start-MinestomChecked $p } $Target
        } else {
            & $Deployment { param($p) Request-MinestomStop $p } $Target
            if ($restart) { & $Deployment { param($p) Start-MinestomChecked $p -RequireSaveSession } $Target }
        }
        Write-Dev2InteractiveLog $Target $Command 'Succeeded' $operationDetail
        if ($restart) { [void]$RestartResult.TrySetResult('D') }
    } catch {
        [void]$Reply.TrySetResult('F')
        if ($Command -cne '?' -and $owned) {
            try { Write-Dev2InteractiveLog $Target $Command 'Failed' (($operationDetail, $_.Exception.Message -join ' ').TrimStart()) }
            catch { Write-Error -ErrorRecord $_ -ErrorAction Continue }
        }
    } finally {
        if ($restart) { [void]$RestartResult.TrySetResult('F') }
        if ($owned) { $Mutex.ReleaseMutex() }
    }
}

function Read-Dev2InteractiveCommand([IO.Pipes.NamedPipeServerStream]$Pipe) {
    $timeout = [Threading.CancellationTokenSource]::new(500)
    try {
        $data = [byte[]]::new(1)
        if ($Pipe.ReadAsync($data, 0, 1, $timeout.Token).GetAwaiter().GetResult() -ne 1) { return }
        $command = [string][char]$data[0]
        $operationId = [guid]::Empty
        if ($command -cin 'R','Q') {
            $idBytes = [byte[]]::new(16)
            Read-Dev2InteractiveBytes $Pipe $idBytes $timeout.Token
            $operationId = [guid]::new($idBytes)
        }
        return [pscustomobject]@{ Command = $command; OperationId = $operationId }
    } finally { $timeout.Dispose() }
}

function Write-Dev2InteractiveReply([IO.Pipes.NamedPipeServerStream]$Pipe, [string]$Reply) {
    $timeout = [Threading.CancellationTokenSource]::new(200)
    try {
        $data = [byte[]]@([byte][char]$Reply)
        [void]$Pipe.WriteAsync($data, 0, 1, $timeout.Token).GetAwaiter().GetResult()
        # Disconnect は未読の応答を捨てる。Agent が応答を読み、接続を閉じるまで短時間だけ待つ。
        try { return $Pipe.ReadAsync($data, 0, 1, $timeout.Token).GetAwaiter().GetResult() -eq 0 }
        catch [IO.IOException] { return $true }
        catch [OperationCanceledException] { return $false }
    } finally { $timeout.Dispose() }
}

function Initialize-Dev2InteractiveWorker([PowerShell]$Worker, [string]$ScriptFile, [string]$ModulePath, [string]$Target) {
    [void]$Worker.AddScript({
        param($scriptFile, $module, $target)
        $ErrorActionPreference = 'Stop'
        . $scriptFile
        $script:Dev2Deployment = Import-Module -Name $module -PassThru
        & $script:Dev2Deployment { param($p) Assert-ProductionTarget $p } $target
    }.ToString()).AddArgument($ScriptFile).AddArgument($ModulePath).AddArgument($Target)
    $Worker.Invoke() | Out-Null
    if ($Worker.HadErrors) { throw 'Dev2 の配布モジュールを初期化できません。' }
    $Worker.Commands.Clear()
}

function Get-Dev2InteractiveRestartReply(
    [Collections.Generic.Dictionary[guid,object]]$Restarts, [string]$Command, [guid]$OperationId, [DateTimeOffset]$Now) {
    if ($OperationId -eq [guid]::Empty) { return 'F' }
    foreach ($id in @($Restarts.Keys)) {
        $record = $Restarts[$id]
        if ($record.ExpiresAtUtc -le $Now -and ($record.Reply -cne 'A' -or $record.Completion.IsCompleted)) {
            [void]$Restarts.Remove($id)
        }
    }

    $record = $null
    if ($Restarts.TryGetValue($OperationId, [ref]$record)) {
        if ($Command -ceq 'R') { return $record.Reply }
        if ($record.Reply -cne 'A') { return 'M' }
        if ($record.Completion.IsCompleted) { return $record.Completion.GetAwaiter().GetResult() }
        return 'A'
    }
    if ($Command -ceq 'Q') { return 'M' }
    if ($Restarts.Count -ge 2048) { return 'B' }
}

function Invoke-Dev2InteractiveConnection(
    [IO.Pipes.NamedPipeServerStream]$Pipe, [PowerShell]$Worker, [string]$Target, [Threading.Mutex]$Mutex,
    [Collections.Generic.Dictionary[guid,object]]$Restarts, [ref]$Pending) {
    try {
        $request = Read-Dev2InteractiveCommand $Pipe
        if ($null -eq $request) { return }
        $command = $request.Command
        if ($command -ceq 'V') {
            [void](Write-Dev2InteractiveReply $Pipe 'V')
            return
        }
        if ($command -cnotin '?','S','T','R','Q') {
            [void](Write-Dev2InteractiveReply $Pipe 'F')
            return
        }

        $restart = $command -ceq 'R'
        $now = [DateTimeOffset]::UtcNow
        if ($restart -or $command -ceq 'Q') {
            $prior = Get-Dev2InteractiveRestartReply $Restarts $command $request.OperationId $now
            if ($null -ne $prior) {
                [void](Write-Dev2InteractiveReply $Pipe $prior)
                return
            }
        }

        $response = 'B'
        $delivery = $null
        $restartResult = $null
        $accepted = $false
        try {
            if ($null -eq $Pending.Value -or $Pending.Value.IsCompleted) {
                if ($Pending.Value) {
                    $Worker.EndInvoke($Pending.Value) | Out-Null
                    $Worker.Streams.Error.Clear()
                    $Pending.Value = $null
                }

                $reply = [Threading.Tasks.TaskCompletionSource[string]]::new()
                $delivery = [Threading.Tasks.TaskCompletionSource[bool]]::new()
                if ($restart) { $restartResult = [Threading.Tasks.TaskCompletionSource[string]]::new() }
                $Worker.Commands.Clear()
                [void]$Worker.AddScript({
                    param($target, $mutex, $command, $reply, $delivery, $operationId, $restartResult)
                    Invoke-Dev2InteractiveRequest $target $script:Dev2Deployment $mutex $command $reply $delivery $operationId $restartResult
                }.ToString()).AddArgument($Target).AddArgument($Mutex).AddArgument($command).AddArgument($reply).
                    AddArgument($delivery).AddArgument($request.OperationId).AddArgument($restartResult)
                $Pending.Value = $Worker.BeginInvoke()
                try { $response = $reply.Task.WaitAsync([TimeSpan]::FromMilliseconds(1300)).GetAwaiter().GetResult() }
                catch [TimeoutException] { $response = 'F' }
            }

            if ($restart) {
                $Restarts.Add($request.OperationId, [pscustomobject]@{
                    Reply = $response
                    Completion = if ($response -ceq 'A') { $restartResult.Task }
                    ExpiresAtUtc = $now.AddHours(24)
                })
            }
            $delivered = Write-Dev2InteractiveReply $Pipe $response
            $accepted = $delivered -and $response -ceq 'A'
        } finally {
            if ($delivery) { [void]$delivery.TrySetResult($accepted) }
        }
    } catch [IO.IOException], [OperationCanceledException] {
        # Read/write failures are confined to this connection.
    } finally { $Pipe.Disconnect() }
}

function Start-Dev2InteractiveBroker([string]$ExpectedUserSid) {
    Set-StrictMode -Version Latest
    $ErrorActionPreference = 'Stop'
    if (!$IsWindows -or $env:COMPUTERNAME -ine 'DEV-01') { throw 'Dev2 ブローカーは DEV-01 で実行してください。' }
    $owner = [Security.Principal.SecurityIdentifier]::new($ExpectedUserSid)
    $user = [Security.Principal.WindowsIdentity]::GetCurrent()
    try {
        if ($user.User -ne $owner -or [Diagnostics.Process]::GetCurrentProcess().SessionId -eq 0 -or
            [Security.Principal.WindowsPrincipal]::new($user).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
            throw '指定されたサインイン中のユーザーの通常権限で実行してください。'
        }
    } finally { $user.Dispose() }
    $account = [Security.Principal.NTAccount]::new('NT SERVICE\AstralRecordControl.Agent')
    $agent = $account.Translate([Security.Principal.SecurityIdentifier])
    $target = 'C:\server\AstralRecord-Dev\99_Dev'
    $mutex = [Threading.Mutex]::new($false, 'Global\AstralRecord.Minestom.Dev2.Deployment')
    $worker = [PowerShell]::Create()
    $pipe = $null
    $pending = $null
    $restarts = [Collections.Generic.Dictionary[guid,object]]::new()
    try {
        $module = Join-Path $PSScriptRoot 'MinestomDeployment.psm1'
        Initialize-Dev2InteractiveWorker $worker $PSCommandPath $module $target
        $pipe = New-Dev2InteractivePipe 'AstralRecordControl.Dev2Interactive.v1' $owner $agent
        while ($true) {
            $pipe.WaitForConnection()
            Invoke-Dev2InteractiveConnection $pipe $worker $target $mutex $restarts ([ref]$pending)
        }
    } finally {
        if ($pipe) { $pipe.Dispose() }
        $worker.Dispose()
        $mutex.Dispose()
    }
}

if ($MyInvocation.InvocationName -ne '.') { Start-Dev2InteractiveBroker $UserSid }
