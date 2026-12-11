[CmdletBinding()]
param(
    [ValidateSet('Start', 'Stop', 'NpcStatus', 'HotSwap')]
    [string]$Action = 'Start',
    [ValidateRange(1, 65535)]
    [int]$Port = 25574,
    [string]$BindAddress = '0.0.0.0',
    [string]$MaxHeap = '2g',
    [string]$Brand = 'AstralRecord'
)

$ErrorActionPreference = 'Stop'
$stopName = "Local\AstralRecord.Minestom.$Port.Stop"
$statusName = "Local\AstralRecord.Minestom.$Port.NpcStatus"
$patchName = "Local\AstralRecord.Minestom.$Port.HotSwap"

if ($Action -ne 'Start') {
    $name = switch ($Action) { 'Stop' { $stopName }; 'NpcStatus' { $statusName }; 'HotSwap' { $patchName } }
    $signal = [Threading.EventWaitHandle]::OpenExisting($name)
    try { [void]$signal.Set() } finally { $signal.Dispose() }
    return
}

$javaCandidates = @(
    (Join-Path $PSScriptRoot 'tools\jdk25\bin\java.exe'),
    'C:\Program Files\AstralRecordControl\Java\jdk-25.0.4.1+1\bin\java.exe'
)
if ($env:JAVA_HOME) { $javaCandidates += (Join-Path $env:JAVA_HOME 'bin\java.exe') }
$java = $javaCandidates | Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } | Select-Object -First 1
if (!$java) { throw 'Java 25 の実行ファイルが見つかりません。tools\jdk25 または JAVA_HOME を設定してください。' }
$jar = Get-Item -LiteralPath (Join-Path $PSScriptRoot 'server.jar')
$created = $false
$stop = [Threading.EventWaitHandle]::new($false, 'AutoReset', $stopName, [ref]$created)
if (!$created) {
    $stop.Dispose()
    throw "Minestom の起動処理が既に存在します（ポート $Port）。"
}
$status = [Threading.EventWaitHandle]::new($false, 'AutoReset', $statusName)
$patch = [Threading.EventWaitHandle]::new($false, 'AutoReset', $patchName)
$runningJar = Join-Path $PSScriptRoot ("server-running-" + [guid]::NewGuid().ToString('N') + ".jar")
$process = [Diagnostics.Process]::new()
try {
    # Windows でも配布用 server.jar を置換できるよう、起動中のJVMは専用のコピーを保持する。
    [IO.File]::Copy($jar.FullName, $runningJar)
    $start = $process.StartInfo
    $start.FileName = $java
    $start.WorkingDirectory = $PSScriptRoot
    $start.UseShellExecute = $false
    $start.CreateNoWindow = $true
    $start.RedirectStandardInput = $true
    $start.Environment['ASTRAL_BIND'] = $BindAddress
    $start.Environment['ASTRAL_PORT'] = [string]$Port
    $start.Environment['ASTRAL_BRAND'] = $Brand
    $start.Environment['DEV2_BIND'] = $BindAddress
    $start.Environment['DEV2_PORT'] = [string]$Port
    if ((Split-Path -Leaf $PSScriptRoot) -ieq '99_Dev' -and !$start.Environment['DEV2_PAPER_DATA']) {
        $paperData = Join-Path (Split-Path -Parent $PSScriptRoot) '10_Dev/plugins/AstralRecord'
        if (Test-Path -LiteralPath $paperData -PathType Container) {
            $start.Environment['DEV2_PAPER_DATA'] = $paperData
        }
    }
    $compilerDir = Join-Path $PSScriptRoot 'graal-compiler'
    foreach ($compilerJar in @('compiler.jar', 'collections.jar', 'word.jar', 'truffle-compiler.jar')) {
        $compilerJarPath = Join-Path $compilerDir $compilerJar
        if (!(Test-Path -LiteralPath $compilerJarPath -PathType Leaf)) {
            [Console]::Error.WriteLine("[警告] Graal コンパイラ JAR が見つからないため JIT 最適化が無効になる可能性があります ($compilerJarPath)。")
        }
    }
    $jvmArgs = @(
        '-Dfile.encoding=UTF-8',
        '-Xms256m',
        "-Xmx$MaxHeap",
        '--enable-native-access=ALL-UNNAMED',
        '-XX:+UnlockExperimentalVMOptions',
        '-XX:+EnableJVMCI',
        "--upgrade-module-path=$compilerDir",
        "-javaagent:$runningJar",
        '-jar',
        $runningJar
    )
    foreach ($argValue in $jvmArgs) {
        $start.ArgumentList.Add($argValue)
    }
    [void]$process.Start()
    $signals = [Threading.WaitHandle[]]@($stop, $status, $patch)
    while (!$process.HasExited) {
        switch ([Threading.WaitHandle]::WaitAny($signals, 1000)) {
            0 {
                $process.StandardInput.WriteLine('stop')
                $process.StandardInput.Flush()
            }
            1 {
                $process.StandardInput.WriteLine('npcs')
                $process.StandardInput.Flush()
            }
            2 {
                try {
                    $file = Join-Path $PSScriptRoot '.minestom-hotswap/request'
                    $operation = [guid]::Empty
                    if ([IO.File]::Exists($file) -and [guid]::TryParseExact([IO.File]::ReadAllText($file).Trim(), 'D', [ref]$operation)) {
                        $process.StandardInput.WriteLine("hotswap $($operation.ToString('D'))")
                        $process.StandardInput.Flush()
                    }
                } catch [IO.IOException] {
                    [Console]::Error.WriteLine('ホットスワップ要求を読み取れません。再通知を待ちます。')
                }
            }
        }
    }
    $code = $process.ExitCode
} finally {
    $process.Dispose()
    $patch.Dispose()
    $status.Dispose()
    $stop.Dispose()
    [IO.File]::Delete($runningJar)
}
exit $code
