[CmdletBinding()]
param(
    [ValidateSet('Start', 'Stop', 'NpcStatus')]
    [string]$Action = 'Start',
    [ValidateRange(1, 65535)]
    [int]$Port = 25574,
    [string]$BindAddress = '0.0.0.0'
)

$ErrorActionPreference = 'Stop'
$stopName = "Local\AstralRecord.Minestom.$Port.Stop"
$statusName = "Local\AstralRecord.Minestom.$Port.NpcStatus"

if ($Action -ne 'Start') {
    $name = if ($Action -eq 'Stop') { $stopName } else { $statusName }
    $signal = [Threading.EventWaitHandle]::OpenExisting($name)
    try { [void]$signal.Set() } finally { $signal.Dispose() }
    return
}

$java = 'C:\Program Files\AstralRecordControl\Java\jdk-25.0.4.1+1\bin\java.exe'
if (!(Test-Path -LiteralPath $java -PathType Leaf)) {
    if (!$env:JAVA_HOME) { throw 'Java 25 の JAVA_HOME を設定してください。' }
    $java = Join-Path $env:JAVA_HOME 'bin\java.exe'
}
$jar = Get-Item -LiteralPath (Join-Path $PSScriptRoot 'server.jar')
$created = $false
$stop = [Threading.EventWaitHandle]::new($false, 'AutoReset', $stopName, [ref]$created)
if (!$created) {
    $stop.Dispose()
    throw "Dev2 の起動処理が既に存在します（ポート $Port）。"
}
$status = [Threading.EventWaitHandle]::new($false, 'AutoReset', $statusName)
$process = [Diagnostics.Process]::new()
try {
    $start = $process.StartInfo
    $start.FileName = $java
    $start.WorkingDirectory = $PSScriptRoot
    $start.UseShellExecute = $false
    $start.CreateNoWindow = $true
    $start.RedirectStandardInput = $true
    $start.Environment['DEV2_BIND'] = $BindAddress
    $start.Environment['DEV2_PORT'] = [string]$Port
    foreach ($argValue in @('-Dfile.encoding=UTF-8', '-Xms256m', '-Xmx2g', '-jar', $jar.FullName)) {
        $start.ArgumentList.Add($argValue)
    }
    [void]$process.Start()
    $signals = [Threading.WaitHandle[]]@($stop, $status)
    while (!$process.HasExited) {
        switch ([Threading.WaitHandle]::WaitAny($signals, 1000)) {
            0 {
                $process.StandardInput.WriteLine('stop')
                $process.StandardInput.Flush()
                $process.WaitForExit()
            }
            1 {
                $process.StandardInput.WriteLine('npcs')
                $process.StandardInput.Flush()
            }
        }
    }
    $code = $process.ExitCode
} finally {
    $process.Dispose()
    $status.Dispose()
    $stop.Dispose()
}
exit $code
