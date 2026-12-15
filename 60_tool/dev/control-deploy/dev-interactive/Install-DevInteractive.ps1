#requires -Version 7.2
[CmdletBinding(SupportsShouldProcess)]
param(
    [Parameter(Mandatory)][string]$UserSid,
    [string]$PowerShellPath = (Join-Path $PSHOME 'pwsh.exe')
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Protect-DevInteractiveEntry([string]$Path, [Security.Principal.SecurityIdentifier]$Reader, [switch]$Directory) {
    $administrators = [Security.Principal.SecurityIdentifier]::new('S-1-5-32-544')
    $system = [Security.Principal.SecurityIdentifier]::new('S-1-5-18')
    $acl = if ($Directory) { [Security.AccessControl.DirectorySecurity]::new() }
        else { [Security.AccessControl.FileSecurity]::new() }
    $acl.SetOwner($administrators)
    $acl.SetAccessRuleProtection($true, $false)
    $inheritance = if ($Directory) { 'ContainerInherit, ObjectInherit' } else { 'None' }
    foreach ($principal in @($administrators, $system, $Reader)) {
        $rights = if ($principal -eq $Reader) { 'ReadAndExecute' } else { 'FullControl' }
        $acl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new(
            $principal, $rights, $inheritance, 'None', 'Allow'))
    }
    Set-Acl -LiteralPath $Path -AclObject $acl
}

function New-DevInteractiveTaskDefinition([string]$Account, [string]$PowerShell, [string]$Arguments,
    [string]$Release, [datetime]$Now) {
    $recovery = New-ScheduledTaskTrigger -Once -At ($Now.AddMinutes(1)) -RepetitionInterval ([TimeSpan]::FromMinutes(1))
    $recovery.Repetition.StopAtDurationEnd = $false
    $settings = @{
        ExecutionTimeLimit = [TimeSpan]::Zero
        MultipleInstances = 'IgnoreNew'
        StartWhenAvailable = $true
        AllowStartIfOnBatteries = $true
        DontStopIfGoingOnBatteries = $true
        RestartCount = 3
        RestartInterval = [TimeSpan]::FromMinutes(1)
    }
    $definition = @{
        Action = New-ScheduledTaskAction -Execute $PowerShell -Argument $Arguments -WorkingDirectory $Release
        Trigger = @((New-ScheduledTaskTrigger -AtLogOn -User $Account), $recovery)
        Principal = New-ScheduledTaskPrincipal -UserId $Account -LogonType Interactive -RunLevel Limited
        Settings = New-ScheduledTaskSettingsSet @settings
        Description = 'Dev のローカル運転操作を受け付けます。'
    }
    New-ScheduledTask @definition
}

function Test-DevInteractiveTaskTriggers($Triggers, [string]$Account, [string]$Sid) {
    $logon = @($Triggers | Where-Object { $_.CimClass.CimClassName -eq 'MSFT_TaskLogonTrigger' })
    $recovery = @($Triggers | Where-Object { $_.CimClass.CimClassName -eq 'MSFT_TaskTimeTrigger' })
    return @($Triggers).Count -eq 2 -and $logon.Count -eq 1 -and $recovery.Count -eq 1 -and
        $logon[0].Enabled -and $logon[0].UserId -in @($Account, $Sid) -and
        $recovery[0].Enabled -and $recovery[0].StartBoundary -and !$recovery[0].EndBoundary -and
        $recovery[0].Repetition -and $recovery[0].Repetition.Interval -eq 'PT1M' -and
        !$recovery[0].Repetition.Duration -and !$recovery[0].Repetition.StopAtDurationEnd
}

if ($MyInvocation.InvocationName -eq '.') { return }

if (!$IsWindows -or $env:COMPUTERNAME -ine 'DEV-01') { throw 'Dev ブローカーは DEV-01 に配置してください。' }
$owner = [Security.Principal.SecurityIdentifier]::new($UserSid)
$account = $owner.Translate([Security.Principal.NTAccount]).Value
Import-Module (Join-Path $PSScriptRoot '..\Control.Deployment.psm1') -Force
$pwsh = Get-ControlAbsolutePath $PowerShellPath
if ([IO.Path]::GetFileName($pwsh) -ine 'pwsh.exe' -or !(Test-Path -LiteralPath $pwsh -PathType Leaf)) {
    throw 'ローカルに配置済みの PowerShell 7 の pwsh.exe を指定してください。'
}
$runtime = (Get-Item -LiteralPath $pwsh).VersionInfo
if ($runtime.FileMajorPart -lt 7 -or ($runtime.FileMajorPart -eq 7 -and $runtime.FileMinorPart -lt 2)) {
    throw 'Dev ブローカーには PowerShell 7.2 以降が必要です。'
}

$sources = [ordered]@{
    'Start-DevInteractiveBroker.ps1' = Get-ControlAbsolutePath (Join-Path $PSScriptRoot 'Start-DevInteractiveBroker.ps1')
    'MinestomDeployment.psm1' = Get-ControlAbsolutePath (Join-Path $PSScriptRoot '..\..\..\deploy\minestom-dev\MinestomDeployment.psm1')
}
$hashes = foreach ($source in $sources.Values) {
    if (!(Test-Path -LiteralPath $source -PathType Leaf)) { throw "配布ファイルを確認できません ($source)。" }
    (Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash
}
$releaseId = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData(
    [Text.Encoding]::UTF8.GetBytes($hashes -join ''))).ToLowerInvariant()
$base = Get-ControlAbsolutePath (Join-Path ([Environment]::GetFolderPath('ProgramFiles')) 'AstralRecordControl\DevInteractive')
$release = Get-ControlAbsolutePath (Join-Path $base $releaseId)
$taskName = 'AstralRecordControl-DevInteractive'
$broker = Join-Path $release 'Start-DevInteractiveBroker.ps1'
$arguments = '-NoProfile -NonInteractive -WindowStyle Hidden -ExecutionPolicy RemoteSigned -File "' + $broker + '" -UserSid ' + $owner.Value

if (!$PSCmdlet.ShouldProcess($account, "$release に配置し、対話ログオンのタスク $taskName を登録・開始")) { return }
$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
try {
    if (![Security.Principal.WindowsPrincipal]::new($identity).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
        throw '管理者として起動した PowerShell で実行してください。'
    }
} finally { $identity.Dispose() }

Import-Module ScheduledTasks
$legacyTask = Get-ScheduledTask -TaskPath '\' -TaskName 'AstralRecordControl-Dev2Interactive' -ErrorAction SilentlyContinue
if ($legacyTask) {
    if ($legacyTask.State -eq 'Running') { Stop-ScheduledTask -TaskPath '\' -TaskName 'AstralRecordControl-Dev2Interactive' -ErrorAction SilentlyContinue }
    Unregister-ScheduledTask -TaskPath '\' -TaskName 'AstralRecordControl-Dev2Interactive' -Confirm:$false
}
$existing = Get-ScheduledTask -TaskPath '\' -TaskName $taskName -ErrorAction SilentlyContinue
if ($existing -and $existing.State -eq 'Running') {
    $actions = @($existing.Actions)
    if ($actions.Count -ne 1 -or $actions[0].Execute -ine $pwsh -or $actions[0].Arguments -cne $arguments -or
        ($existing.Principal.UserId -ine $account -and $existing.Principal.UserId -ine $owner.Value) -or
        $existing.Principal.LogonType -ne 'Interactive' -or $existing.Principal.RunLevel -ne 'Limited' -or
        !(Test-DevInteractiveTaskTriggers $existing.Triggers $account $owner.Value)) {
        throw '別の構成の Dev ブローカーが実行中です。運転の切替が可能な時に配置してください。'
    }
    Write-Output "Dev ブローカーは指定の構成で実行中です ($taskName)。"
    return
}

[void][IO.Directory]::CreateDirectory($base)
Protect-DevInteractiveEntry $base $owner -Directory
[void][IO.Directory]::CreateDirectory($release)
Protect-DevInteractiveEntry $release $owner -Directory
$index = 0
foreach ($item in $sources.GetEnumerator()) {
    $destination = Get-ControlAbsolutePath (Join-Path $release $item.Key)
    Copy-Item -LiteralPath $item.Value -Destination $destination -Force
    Protect-DevInteractiveEntry $destination $owner
    if ((Get-FileHash -LiteralPath $destination -Algorithm SHA256).Hash -cne $hashes[$index]) {
        throw "Dev ブローカーの配置ファイルが一致しません ($destination)。"
    }
    $index++
}

$definition = New-DevInteractiveTaskDefinition $account $pwsh $arguments $release ([datetime]::Now)
Register-ScheduledTask -TaskPath '\' -TaskName $taskName -InputObject $definition -Force | Out-Null
try {
    Start-ScheduledTask -TaskPath '\' -TaskName $taskName
    Write-Output "Dev ブローカーの登録と開始要求が完了しました ($taskName)。"
} catch {
    if ($_.Exception.GetBaseException().HResult -notin @(0x80041320, 0x800704DD)) { throw }
    Write-Output "Dev ブローカーを登録しました ($taskName)。$account の次回サインイン時に開始します。"
}
