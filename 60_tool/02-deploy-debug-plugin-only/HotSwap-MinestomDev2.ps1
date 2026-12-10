#requires -Version 7.2
[CmdletBinding()]
param([switch]$Offline, [switch]$BuildOnly)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$common = Join-Path $PSScriptRoot '../19-minestom-dev2-deploy'
Import-Module (Join-Path $common 'MinestomDeployment.psm1') -Force
$project = Join-Path (Get-Item -LiteralPath $PSScriptRoot).Parent.Parent.FullName '05_minestom'
$target = 'C:\server\AstralRecord-Dev\99_Dev'
if (!$BuildOnly -and $env:COMPUTERNAME -ine 'DEV-01') { throw 'Dev2 のホットスワップは DEV-01 で実行してください。' }

function Assert-RegularPath([string]$path) {
    $node = [IO.Path]::GetFullPath($path)
    while ($node) {
        if (([IO.File]::Exists($node) -or [IO.Directory]::Exists($node)) -and
            ([IO.File]::GetAttributes($node) -band [IO.FileAttributes]::ReparsePoint)) {
            throw "リンクを含むパスは使用できません ($node)。"
        }
        $node = [IO.Path]::GetDirectoryName($node)
    }
}

$mutex = [Threading.Mutex]::new($false, 'Global\AstralRecord.Minestom.Dev2.Deployment')
$owned = $false
try {
    try { $owned = $mutex.WaitOne(0) } catch [Threading.AbandonedMutexException] { $owned = $true }
    if (!$owned) { throw 'Dev2 のビルドまたは更新が実行中です。' }
    Build-MinestomProject -Project $project -ToolsRoot (Join-Path $target 'tools') -Offline:$Offline
    if ($BuildOnly) { return }
    $base = Join-Path $target '.minestom-hotswap'
    Assert-RegularPath $base
    if (Test-Path -LiteralPath (Join-Path $target '.minestom-deploy')) { throw '01番の配布記録を先に復旧してください。' }
    # JAR 以外の配布物は通常の再起動付き配布で更新する。
    foreach ($relative in @(Get-MinestomDeploymentFiles).Where({ $_ -ne 'server.jar' })) {
        $liveFile = Join-Path $target $relative
        $sourceFile = if ($relative -like 'graal-compiler/*') { Join-Path $project "target/$relative" } else { Join-Path $project $relative }
        Assert-RegularPath $liveFile
        if (!(Test-Path -LiteralPath $liveFile -PathType Leaf) -or
            (Get-FileHash -LiteralPath $liveFile).Hash -cne (Get-FileHash -LiteralPath $sourceFile).Hash) {
            throw "起動スクリプト、辞書、または Graal コンパイラ JAR の変更があります。01番で更新してください ($relative)。"
        }
    }
    try { $signal = [Threading.EventWaitHandle]::OpenExisting('Local\AstralRecord.Minestom.25574.HotSwap') }
    catch { throw 'Dev2 のホットスワップ受付がありません。まず01番で起動してください。' }
    try {
        [void][IO.Directory]::CreateDirectory($base)
        $listeners = @(Get-NetTCPConnection -State Listen -LocalPort 25574 -ErrorAction Stop | Select-Object -ExpandProperty OwningProcess -Unique)
        if ($listeners.Count -ne 1) { throw '稼働中の Dev2 JVM を特定できません。' }
        $java = Get-Process -Id $listeners[0] -ErrorAction Stop
        try { $boot = "$($java.Id):$($java.StartTime.ToFileTimeUtc())" } finally { $java.Dispose() }
        $request = Join-Path $base 'request'
        Assert-RegularPath $request
        if ([IO.File]::Exists($request)) {
            Wait-Dev2HotSwap $target
            $old = [guid]::ParseExact([IO.File]::ReadAllText($request).Trim(), 'D')
            $prior = Join-Path $base "$old/result.json"
            Assert-RegularPath $prior
            if (![IO.File]::Exists($prior)) {
                $owner = Join-Path $base "$old/boot"
                Assert-RegularPath $owner
                if (![IO.File]::Exists($owner) -or [IO.File]::ReadAllText($owner) -eq $boot) {
                    throw "直前の操作の結果待ちです ($old)。結果が出ない場合はログを確認し、01番で再起動してください。"
                }
            } else {
                $last = [IO.File]::ReadAllText($prior) | ConvertFrom-Json
                if ($last.operationId -ne "$old" -or $last.status -notin 'APPLIED','UNCHANGED','REJECTED') {
                    throw '直前のホットスワップの結果を確認できません。'
                }
            }
        }
        $id = [guid]::NewGuid().ToString('D')
        $folder = Join-Path $base $id
        [void][IO.Directory]::CreateDirectory($folder)
        [IO.File]::WriteAllText((Join-Path $folder 'boot'), $boot)
        $candidate = Join-Path $folder 'candidate.jar'
        $artifact = Join-Path $project 'target/server.jar'
        [IO.File]::Copy($artifact, $candidate)
        $hash = (Get-FileHash -LiteralPath $artifact).Hash
        if ((Get-FileHash -LiteralPath $candidate).Hash -cne $hash) { throw '候補 JAR の検証に失敗しました。' }
        $hashes = @{ before = (Get-FileHash -LiteralPath (Join-Path $target 'server.jar')).Hash; after = $hash }
        [IO.File]::WriteAllText((Join-Path $folder 'hashes.json'), ($hashes | ConvertTo-Json -Compress))
        $tmp = Join-Path $folder 'request.tmp'
        [IO.File]::WriteAllText($tmp, $id)
        [IO.File]::Move($tmp, $request, $true)
        [void]$signal.Set()
        $resultPath = Join-Path $folder 'result.json'
        $timeout = [Diagnostics.Stopwatch]::StartNew()
        while (![IO.File]::Exists($resultPath)) {
            if ($timeout.Elapsed.TotalSeconds -ge 90) { throw "応答待ちが時間切れになりました。JVM の結果を確認してください ($resultPath)。" }
            Start-Sleep -Milliseconds 250
        }
        $result = [IO.File]::ReadAllText($resultPath) | ConvertFrom-Json
        if ($result.operationId -eq $id -and $result.status -in 'APPLIED','UNCHANGED','REJECTED') {
            [IO.File]::Delete($candidate)
        }
        if ($result.operationId -ne $id -or $result.status -notin 'APPLIED','UNCHANGED') {
            throw "ホットスワップは適用されませんでした。$($result.message)"
        }
        if ((Get-FileHash -LiteralPath (Join-Path $target 'server.jar')).Hash -cne $hash) { throw '稼働したパッチと次回起動用 JAR の一致を確認できません。' }
        Write-Host "Dev2 のホットスワップを確認しました ($($result.status))。"
    } finally { $signal.Dispose() }
} finally {
    if ($owned) { $mutex.ReleaseMutex() }
    $mutex.Dispose()
}
