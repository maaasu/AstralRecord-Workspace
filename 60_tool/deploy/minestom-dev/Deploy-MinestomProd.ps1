#requires -Version 7.2
[CmdletBinding()]
param(
    [string]$TargetPath = '\\MC-01\mc-01\10_Prod',
    [string]$ToolsRoot = 'C:\server\AstralRecord-Dev\10_Dev\tools',
    [string]$ProdHost = 'MC-01',
    [int]$ProdPort = 25575,
    [switch]$BuildOnly,
    [switch]$Offline,
    [switch]$Force
)

$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot 'MinestomDeployment.psm1') -Force

$repo = (Get-Item -LiteralPath $PSScriptRoot).Parent.Parent.Parent.FullName
$project = Join-Path $repo '05_minestom'

Build-MinestomProject -Project $project -ToolsRoot $ToolsRoot -Offline:$Offline
if ($BuildOnly) {
    Write-Host '[prod] BuildOnly 指定のため配置をスキップしました。'
    return
}

if (!(Test-Path -LiteralPath $TargetPath -PathType Container)) {
    throw "Prod 配置先が見つかりません: $TargetPath"
}

if (!$Force) {
    $tcp = [System.Net.Sockets.TcpClient]::new()
    try {
        $connect = $tcp.BeginConnect($ProdHost, $ProdPort, $null, $null)
        if ($connect.AsyncWaitHandle.WaitOne(1000) -and $tcp.Connected) {
            throw "Prod サーバー ($ProdHost`:$ProdPort) が稼働中です。Control で停止してから再実行するか、-Force を指定してください。"
        }
    } finally {
        $tcp.Dispose()
    }
}

$jarSource = Join-Path $project 'target\server.jar'
$scriptSource = Join-Path $project 'Start-Minestom.ps1'
$langSource = Join-Path $project 'config\lang'
$compilerSource = Join-Path $project 'target\graal-compiler'

Copy-Item -LiteralPath $jarSource -Destination (Join-Path $TargetPath 'server.jar') -Force
Copy-Item -LiteralPath $scriptSource -Destination (Join-Path $TargetPath 'Start-Minestom.ps1') -Force

$langDest = Join-Path $TargetPath 'config\lang'
New-Item -ItemType Directory -Path $langDest -Force | Out-Null
Get-ChildItem -LiteralPath $langSource -Filter '*.json' -File | ForEach-Object {
    Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $langDest $_.Name) -Force
}

$compilerDest = Join-Path $TargetPath 'graal-compiler'
New-Item -ItemType Directory -Path $compilerDest -Force | Out-Null
Get-ChildItem -LiteralPath $compilerSource -Filter '*.jar' -File | ForEach-Object {
    Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $compilerDest $_.Name) -Force
}

$null = Publish-MinestomScripts -Project $project -Target $TargetPath

Write-Host "[prod] 配置が完了しました: $TargetPath"
