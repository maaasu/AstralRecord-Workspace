#requires -Version 7.0
[CmdletBinding(SupportsShouldProcess)]
param(
    [Parameter(Mandatory)][string]$PumpkinExecutable,
    [Parameter(Mandatory)][ValidatePattern('^[0-9a-fA-F]{64}$')][string]$ExpectedSha256,
    [Parameter(Mandatory)][string]$JavaExecutable,
    [guid]$ExecutableId = [guid]::Empty,
    [guid]$JavaExecutableId = [guid]::Empty,
    [string]$CliPath = (Join-Path $env:LOCALAPPDATA 'AstralRecordControl\Cli\bin\AstralRecordControl.Cli.exe'),
    [string]$AgentDataRoot = (Join-Path $env:ProgramData 'AstralRecordControl\Agent'),
    [string]$RunnerDataRoot = (Join-Path $env:ProgramData 'AstralRecordControl\Runner')
)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'Control.Deployment.psm1') -Force

function Add-ControlRuntimeExecutable($Config, [string]$Path, [guid]$Id, [string]$Name) {
    $resources = $Config['localResources']
    $existing = @($resources['executables'] | Where-Object { $_['path'] -ieq $Path -and $_['kind'] -ceq 'Java' })
    if ($existing.Count -gt 1) { throw "実行ファイルの登録が重複しています ($Path)。" }
    if ($existing.Count) {
        $registered = [guid]$existing[0]['id']
        if ($registered -eq [guid]::Empty -or ($Id -ne [guid]::Empty -and $Id -ne $registered)) { throw "実行ファイルIDが一致しません ($Name)。" }
        return $registered
    }
    if ($Id -eq [guid]::Empty) { $Id = [guid]::NewGuid() }
    if (@($resources['executables'] | Where-Object { [guid]$_['id'] -eq $Id -or $_['path'] -ieq $Path }).Count) {
        throw "別の実行資源がIDまたはパスを使用中です ($Name)。"
    }
    $resources['executables'] += [ordered]@{ id = $Id.ToString('D'); path = $Path; kind = 'Java'; displayName = $Name }
    return $Id
}

function Register-ControlPumpkinRuntime {
    [CmdletBinding(SupportsShouldProcess)]
    param([string]$NativePath, [string]$Sha256, [string]$JavaPath, [guid]$NativeId, [guid]$JavaId,
        [string]$Cli, [string]$AgentRoot, [string]$RunnerRoot)
    $native = Get-ControlAbsolutePath $NativePath
    $java = Get-ControlAbsolutePath $JavaPath
    $directory = Split-Path -Parent $native
    if ([IO.Path]::GetFileName($native) -notin @('pumpkin.exe','pumpkin-X64-Windows.exe','pumpkin-ARM64-Windows.exe') -or
        !(Test-Path -LiteralPath (Get-ControlAbsolutePath (Join-Path $directory 'pumpkin.toml')) -PathType Leaf)) {
        throw 'Pumpkinの実行ファイルと同じフォルダーにあるpumpkin.tomlを指定してください。'
    }
    $hash = $Sha256.ToLowerInvariant()
    if ((Get-FileHash -LiteralPath $native -Algorithm SHA256).Hash -ine $hash) { throw 'Pumpkin実行ファイルのSHA-256が一致しません。' }
    $bin = Split-Path -Parent $java
    if ([IO.Path]::GetFileName($java) -ine 'java.exe' -or [IO.Path]::GetFileName($bin) -ine 'bin' -or
        !(Test-Path -LiteralPath (Get-ControlAbsolutePath (Join-Path $bin 'server\jvm.dll')) -PathType Leaf)) {
        throw 'PatchBukkitが使用するJDK 25のbin\java.exeおよびbin\server\jvm.dllが必要です。'
    }
    Test-ControlJava25Executable $java
    $agentPath = Get-ControlAbsolutePath (Join-Path $AgentRoot 'config.json')
    $runnerPath = Get-ControlAbsolutePath (Join-Path $RunnerRoot 'config.json')
    $agentHash = (Get-FileHash -LiteralPath $agentPath).Hash
    $runnerHash = (Get-FileHash -LiteralPath $runnerPath).Hash
    $agent = Read-ControlRuntimeConfig $agentPath
    $runner = Read-ControlRuntimeConfig $runnerPath
    $beforeAgent = ConvertTo-Json -Depth 64 -Compress -InputObject $agent
    $beforeRunner = ConvertTo-Json -Depth 64 -Compress -InputObject $runner
    if (!@($runner.localResources.roots | Where-Object {
        !$_['backupOnly'] -and $directory.StartsWith((Get-ControlAbsolutePath $_.path) + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)
    }).Count) { throw 'Pumpkinのディレクトリは登録済みゲーム用ルートの配下に指定してください。' }
    $JavaId = Add-ControlRuntimeExecutable $agent $java $JavaId 'Java 25 (PatchBukkit)'
    $null = Add-ControlRuntimeExecutable $runner $java $JavaId 'Java 25 (PatchBukkit)'
    $NativeId = Add-ControlRuntimeExecutable $agent $native $NativeId 'PumpkinMC (PatchBukkit)'
    $null = Add-ControlRuntimeExecutable $runner $native $NativeId 'PumpkinMC (PatchBukkit)'
    $null = Assert-ControlJavaResourcePair $agent $runner $JavaId
    $profiles = if ($runner.Contains('pumpkinLaunchProfiles')) { $runner['pumpkinLaunchProfiles'] } else { @() }
    $matching = @($profiles | Where-Object { $_ -and [guid]$_['executableId'] -eq $NativeId })
    if ($matching.Count -gt 1) { throw 'Pumpkin起動設定が重複しています。' }
    if ($matching.Count) {
        $matching[0]['javaExecutableId'] = $JavaId.ToString('D')
        $matching[0]['sha256'] = $hash
    } else {
        $runner['pumpkinLaunchProfiles'] = @($runner['pumpkinLaunchProfiles'] | Where-Object { $_ }) +
            @([ordered]@{ executableId=$NativeId.ToString('D'); javaExecutableId=$JavaId.ToString('D'); sha256=$hash })
    }
    $result = [pscustomobject]@{ executableId=$NativeId; javaExecutableId=$JavaId; sha256=$hash; directory=$directory }
    if ($beforeAgent -ceq (ConvertTo-Json -Depth 64 -Compress -InputObject $agent) -and
        $beforeRunner -ceq (ConvertTo-Json -Depth 64 -Compress -InputObject $runner)) { return $result }
    $pipe = if ($runner['pipeName']) { [string]$runner['pipeName'] } else { 'AstralRecordControl.Runner.v1' }
    if ($agent['runnerPipeName'] -and $agent['runnerPipeName'] -cne $pipe) { throw 'AgentとRunnerのパイプ設定が一致しません。' }
    if ((Get-ControlRuntimeService Runner).Status -ne 'Running') { throw 'Runnerを起動して運転状態を確認できるようにしてください。' }
    $agentWasRunning = (Get-ControlRuntimeService Agent).Status -eq 'Running'
    Assert-ControlRunnerUpdateReady $Cli $pipe
    if (!$PSCmdlet.ShouldProcess($directory, 'Pumpkinの起動設定を登録し、管理サービスに反映')) { return $result }
    $lockPath = Get-ControlAbsolutePath (Join-Path $RunnerRoot 'pumpkin-registration.lock')
    $registrationLock = [IO.File]::Open($lockPath, 'OpenOrCreate', 'ReadWrite', 'None')
    $configChanged = $false
    $serviceChangeStarted = $false
    try {
        if ((Get-FileHash -LiteralPath $agentPath).Hash -cne $agentHash -or (Get-FileHash -LiteralPath $runnerPath).Hash -cne $runnerHash) {
            throw '登録準備中にホスト設定が更新されました。もう一度実行してください。'
        }
        $serviceChangeStarted = $true
        if ($agentWasRunning) { Stop-ControlRuntimeService Agent }
        Assert-ControlRunnerUpdateReady $Cli $pipe
        Stop-ControlRuntimeService Runner
        if ((Get-FileHash -LiteralPath $agentPath).Hash -cne $agentHash -or (Get-FileHash -LiteralPath $runnerPath).Hash -cne $runnerHash) {
            throw '登録準備中にホスト設定が更新されました。もう一度実行してください。'
        }
        $agentBackup = Backup-ControlRuntimeConfig $agentPath 'pumpkin-runtime-backups'
        $runnerBackup = Backup-ControlRuntimeConfig $runnerPath 'pumpkin-runtime-backups'
        $configChanged = $true
        Write-ControlRuntimeConfig $agentPath $agent
        Write-ControlRuntimeConfig $runnerPath $runner
        Test-ControlConfiguration $AgentRoot 'Agent'
        Test-ControlConfiguration $RunnerRoot 'Runner'
        Start-ControlRuntimeService Runner
        Assert-ControlRunnerUpdateReady $Cli $pipe
        if ($agentWasRunning) { Start-ControlRuntimeService Agent }
        $result | Add-Member -NotePropertyName agentBackup -NotePropertyValue $agentBackup
        $result | Add-Member -NotePropertyName runnerBackup -NotePropertyValue $runnerBackup
        return $result
    } catch {
        if (!$serviceChangeStarted) { throw }
        $failure = $_
        try {
            if ($configChanged) {
                if ((Get-ControlRuntimeService Agent).Status -eq 'Running') { Stop-ControlRuntimeService Agent }
                if ((Get-ControlRuntimeService Runner).Status -eq 'Running') {
                    Assert-ControlRunnerUpdateReady $Cli $pipe
                    Stop-ControlRuntimeService Runner
                }
                Restore-ControlRuntimeConfig $agentPath $agentBackup
                Restore-ControlRuntimeConfig $runnerPath $runnerBackup
            }
            if ((Get-ControlRuntimeService Runner).Status -eq 'Stopped') { Start-ControlRuntimeService Runner }
            if ($agentWasRunning -and (Get-ControlRuntimeService Agent).Status -eq 'Stopped') { Start-ControlRuntimeService Agent }
        } catch {
            $backups = if ($configChanged) { " 設定の退避先 $agentBackup / $runnerBackup" } else { '' }
            throw "Pumpkin登録後の復旧が必要です。登録エラー $($failure.Exception.Message) 復旧エラー $($_.Exception.Message)$backups"
        }
        throw $failure
    } finally { $registrationLock.Dispose() }
}

if ($MyInvocation.InvocationName -ne '.') {
    if (!$IsWindows) { throw 'Windowsで実行してください。' }
    $principal = [Security.Principal.WindowsPrincipal]::new([Security.Principal.WindowsIdentity]::GetCurrent())
    if (!$principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { throw '管理者のPowerShellで実行してください。' }
    Register-ControlPumpkinRuntime $PumpkinExecutable $ExpectedSha256 $JavaExecutable $ExecutableId $JavaExecutableId $CliPath $AgentDataRoot $RunnerDataRoot
}
