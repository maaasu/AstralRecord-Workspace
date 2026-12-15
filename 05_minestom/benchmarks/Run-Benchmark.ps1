[CmdletBinding()]
param(
    [ValidateSet('mob-only', 'tcp-matrix', 'challenge', 'split-combat')]
    [string]$Mode = 'mob-only',
    [string]$JarPath = '',
    [string]$JavaHome = '',
    [string]$Clients = '20',
    [string]$Mobs = '',
    [string]$Instances = '1',
    [ValidateRange(2, 32)]
    [int]$Challenges = 4,
    [ValidateRange(0, 180)]
    [int]$WarmSeconds = 3,
    [ValidateRange(2, 300)]
    [int]$SampleSeconds = 5,
    [ValidateRange(0, 64)]
    [int]$DispatcherThreads = 0,
    [switch]$Jfr,
    [string]$OutDir = '',
    [ValidateRange(15, 1800)]
    [int]$TimeoutSeconds = 180,
    [switch]$CompileOnly
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Resolve-JavaHome([string]$ExplicitJavaHome, [string]$ProjectRoot) {
    if ($ExplicitJavaHome) {
        $javaExe = Join-Path $ExplicitJavaHome 'bin\java.exe'
        $javacExe = Join-Path $ExplicitJavaHome 'bin\javac.exe'
        if ((Test-Path -LiteralPath $javaExe -PathType Leaf) -and (Test-Path -LiteralPath $javacExe -PathType Leaf)) {
            return (Resolve-Path -LiteralPath $ExplicitJavaHome).Path
        }
        throw "指定された -JavaHome に bin\java.exe および bin\javac.exe が見つかりません: $ExplicitJavaHome"
    }

    $candidates = New-Object System.Collections.Generic.List[string]
    $localToolJdk = Join-Path $ProjectRoot 'tools\jdk25'
    if (Test-Path -LiteralPath $localToolJdk -PathType Container) { $candidates.Add($localToolJdk) }
    $defaultControlJdk = 'C:\Program Files\AstralRecordControl\Java\jdk-25.0.4.1+1'
    if (Test-Path -LiteralPath $defaultControlJdk -PathType Container) { $candidates.Add($defaultControlJdk) }
    if ($env:JAVA_HOME) { $candidates.Add($env:JAVA_HOME) }

    foreach ($dir in $candidates) {
        $javaExe = Join-Path $dir 'bin\java.exe'
        $javacExe = Join-Path $dir 'bin\javac.exe'
        if ((Test-Path -LiteralPath $javaExe -PathType Leaf) -and (Test-Path -LiteralPath $javacExe -PathType Leaf)) {
            return (Resolve-Path -LiteralPath $dir).Path
        }
    }

    $javaCmd = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($javaCmd) {
        $binDir = Split-Path -Parent $javaCmd.Source
        $candidateRoot = Split-Path -Parent $binDir
        if (Test-Path -LiteralPath (Join-Path $binDir 'javac.exe') -PathType Leaf) {
            return $candidateRoot
        }
    }

    throw 'Java 25 の JDK が見つかりません。-JavaHome または環境変数 JAVA_HOME を指定してください。'
}

function Format-CommandLineArguments([string[]]$ArgumentList) {
    $escaped = foreach ($arg in $ArgumentList) {
        if ($null -eq $arg -or $arg.Length -eq 0) {
            '""'
        } elseif ($arg -notmatch '[\s"]') {
            $arg
        } else {
            '"' + ($arg -replace '(\\*)"', '$1$1\"' -replace '(\\+)$', '$1$1') + '"'
        }
    }
    return ($escaped -join ' ')
}

function Stop-ProcessSafe([System.Diagnostics.Process]$Process, [bool]$Started) {
    if (-not $Started -or $null -eq $Process) { return }
    try {
        if (-not $Process.HasExited) {
            try { $Process.Kill($true) } catch { try { $Process.Kill() } catch {} }
            try { [void]$Process.WaitForExit(5000) } catch {}
        }
    } catch {}
}

function Read-TaskTextSafe($Task) {
    if ($null -eq $Task) { return '' }
    try {
        if ($Task.Wait(5000)) {
            return $Task.GetAwaiter().GetResult()
        }
    } catch {}
    return ''
}

function Invoke-LoggedProcess([string]$FilePath, [string[]]$ArgumentList, [string]$WorkingDir, [string]$StdOutPath, [string]$StdErrPath, [int]$WaitSeconds) {
    $psi = [System.Diagnostics.ProcessStartInfo]::new()
    $psi.FileName = $FilePath
    $psi.Arguments = Format-CommandLineArguments -ArgumentList $ArgumentList
    $psi.WorkingDirectory = $WorkingDir
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true

    $proc = [System.Diagnostics.Process]::new()
    $proc.StartInfo = $psi
    $started = $false
    $outTask = $null
    $errTask = $null
    $utf8NoBom = [System.Text.UTF8Encoding]::new($false)

    try {
        [void]$proc.Start()
        $started = $true
        $outTask = $proc.StandardOutput.ReadToEndAsync()
        $errTask = $proc.StandardError.ReadToEndAsync()

        $exited = $proc.WaitForExit($WaitSeconds * 1000)
        if (-not $exited) {
            Stop-ProcessSafe -Process $proc -Started $started
            [System.IO.File]::WriteAllText($StdOutPath, (Read-TaskTextSafe $outTask), $utf8NoBom)
            [System.IO.File]::WriteAllText($StdErrPath, (Read-TaskTextSafe $errTask), $utf8NoBom)
            throw "プロセスが ${WaitSeconds} 秒以内に終了しませんでした: $FilePath (ログ: $StdOutPath)"
        }
        $proc.WaitForExit()
        [System.IO.File]::WriteAllText($StdOutPath, (Read-TaskTextSafe $outTask), $utf8NoBom)
        [System.IO.File]::WriteAllText($StdErrPath, (Read-TaskTextSafe $errTask), $utf8NoBom)
        return $proc.ExitCode
    } finally {
        Stop-ProcessSafe -Process $proc -Started $started
        $proc.Dispose()
    }
}

if (-not $Mobs) {
    $Mobs = if ($Mode -eq 'split-combat') { '100' } else { '500' }
}

if ($Mode -eq 'challenge') {
    $clientCount = 0
    if (-not [int]::TryParse($Clients, [ref]$clientCount) -or $clientCount -lt $Challenges -or ($clientCount % $Challenges) -ne 0) {
        throw "challenge モードでは -Clients ($Clients) を -Challenges ($Challenges) 以上の倍数にしてください。"
    }
} elseif ($Mode -eq 'split-combat') {
    $clientCount = 0
    $mobCount = 0
    if (-not [int]::TryParse($Clients, [ref]$clientCount) -or $clientCount -lt 1 -or $clientCount -gt 200) {
        throw "split-combat モードでは -Clients ($Clients) を 1〜200 の整数で指定してください。"
    }
    if (-not [int]::TryParse($Mobs, [ref]$mobCount) -or $mobCount -lt 1 -or $mobCount -gt 300) {
        throw "split-combat モードでは -Mobs ($Mobs) を 1〜300 の整数で指定してください。"
    }
}

$benchRoot = $PSScriptRoot
$projectRoot = Split-Path -Parent $benchRoot
$harnessDir = Join-Path $benchRoot 'harnesses'

if (-not $JarPath) {
    $JarPath = Join-Path $projectRoot 'target\server.jar'
}
if (-not (Test-Path -LiteralPath $JarPath -PathType Leaf)) {
    throw "配布 JAR が見つかりません: $JarPath`n先に 'mvn -f 05_minestom/pom.xml clean verify' または '60_tool\deploy\minestom-dev\deploy-dev.bat -BuildOnly' を実行してください。"
}
$resolvedJar = (Resolve-Path -LiteralPath $JarPath).Path
$resolvedJavaHome = Resolve-JavaHome -ExplicitJavaHome $JavaHome -ProjectRoot $projectRoot
$javaExe = Join-Path $resolvedJavaHome 'bin\java.exe'
$javacExe = Join-Path $resolvedJavaHome 'bin\javac.exe'

if (-not $OutDir) {
    $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
    $OutDir = Join-Path $benchRoot ("results\$stamp-$Mode")
}
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
$resolvedOut = (Resolve-Path -LiteralPath $OutDir).Path
$classesDir = Join-Path $resolvedOut 'classes'
New-Item -ItemType Directory -Force -Path $classesDir | Out-Null

$jarCopy = Join-Path $resolvedOut 'server.jar'
Copy-Item -LiteralPath $resolvedJar -Destination $jarCopy -Force
$graalJvmArgs = @('--enable-native-access=ALL-UNNAMED', '--sun-misc-unsafe-memory-access=allow')
$sourceCompilerDir = Join-Path (Split-Path -Parent $resolvedJar) 'graal-compiler'
if (Test-Path -LiteralPath $sourceCompilerDir -PathType Container) {
    $compilerJars = @(Get-ChildItem -LiteralPath $sourceCompilerDir -Filter '*.jar' -File)
    if ($compilerJars.Count -gt 0) {
        $compilerCopy = Join-Path $resolvedOut 'graal-compiler'
        New-Item -ItemType Directory -Force -Path $compilerCopy | Out-Null
        foreach ($compilerJar in $compilerJars) {
            Copy-Item -LiteralPath $compilerJar.FullName -Destination (Join-Path $compilerCopy $compilerJar.Name) -Force
        }
        $graalJvmArgs += @('-XX:+UnlockExperimentalVMOptions', '-XX:+EnableJVMCI', "--upgrade-module-path=$compilerCopy")
    }
}
$jarHash = (Get-FileHash -LiteralPath $jarCopy -Algorithm SHA256).Hash.ToLowerInvariant()
$cpSep = [System.IO.Path]::PathSeparator
$classpath = "$jarCopy$cpSep$classesDir"

$sources = switch ($Mode) {
    'mob-only'     { @((Join-Path $harnessDir 'MobOnlyBaseline.java')) }
    'tcp-matrix'   { @((Join-Path $harnessDir 'TcpMobMatrix.java')) }
    'challenge'    { @((Join-Path $harnessDir 'ChallengeLoad.java')) }
    'split-combat' { @((Join-Path $harnessDir 'ChallengeLoad.java'), (Join-Path $harnessDir 'SplitCombatLoad.java')) }
}

$envLines = New-Object System.Collections.Generic.List[string]
$envLines.Add("timestamp=$((Get-Date).ToString('o'))")
$envLines.Add("mode=$Mode")
$envLines.Add("javaHome=$resolvedJavaHome")
$envLines.Add("jarPath=$resolvedJar")
$envLines.Add("jarSha256=$jarHash")
$envLines.Add("clients=$Clients mobs=$Mobs instances=$Instances challenges=$Challenges warm=$WarmSeconds sample=$SampleSeconds dispatcherThreads=$DispatcherThreads jfr=$Jfr")
$verOutPath = Join-Path $resolvedOut '.java-version.out'
$verErrPath = Join-Path $resolvedOut '.java-version.err'
$verExit = Invoke-LoggedProcess -FilePath $javaExe -ArgumentList @('-version') -WorkingDir $resolvedOut `
    -StdOutPath $verOutPath -StdErrPath $verErrPath -WaitSeconds 30
if ($verExit -ne 0) {
    throw "java -version の取得に失敗しました (exit=$verExit)"
}
$javaVer = ((Get-Content -Raw -Encoding UTF8 -LiteralPath $verOutPath) + "`n" + (Get-Content -Raw -Encoding UTF8 -LiteralPath $verErrPath)).Trim()
Remove-Item -LiteralPath $verOutPath, $verErrPath -Force -ErrorAction SilentlyContinue
$envLines.Add($javaVer)
[System.IO.File]::WriteAllLines((Join-Path $resolvedOut 'environment.txt'), $envLines, [System.Text.UTF8Encoding]::new($false))

Write-Host "[benchmark] Compiling harness for mode '$Mode'..."
$compileArgs = @('-J-XX:-UsePerfData', '--release', '25', '-cp', $jarCopy, '-d', $classesDir) + $sources
$compileExit = Invoke-LoggedProcess -FilePath $javacExe -ArgumentList $compileArgs -WorkingDir $resolvedOut `
    -StdOutPath (Join-Path $resolvedOut 'compile.out.log') `
    -StdErrPath (Join-Path $resolvedOut 'compile.err.log') `
    -WaitSeconds 120
if ($compileExit -ne 0) {
    $errText = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $resolvedOut 'compile.err.log')
    throw "ハーネスのコンパイルに失敗しました (exit=$compileExit):`n$errText"
}

if ($CompileOnly) {
    Write-Host "[benchmark] Compile check succeeded. Output: $resolvedOut"
    return
}

$extraJvm = New-Object System.Collections.Generic.List[string]
if ($DispatcherThreads -gt 0) {
    $extraJvm.Add("-Dminestom.dispatcher-threads=$DispatcherThreads")
}
if ($Jfr) {
    $jfrFile = Join-Path $resolvedOut 'server.jfr'
    $extraJvm.Add("-XX:StartFlightRecording=settings=profile,filename=$jfrFile,dumponexit=true")
}

if ($Mode -eq 'split-combat') {
    $clientCount = [int]$Clients
    $mobCount = [int]$Mobs
    $controlDir = Join-Path $resolvedOut 'control'
    $graalServer = Join-Path $resolvedOut 'graal-server'
    $graalClient = Join-Path $resolvedOut 'graal-client'
    if (Test-Path -LiteralPath $controlDir) {
        Remove-Item -LiteralPath $controlDir -Recurse -Force
    }
    New-Item -ItemType Directory -Force -Path $controlDir, $graalServer, $graalClient | Out-Null

    $serverArgs = @('-XX:-UsePerfData', '-Xms384m', '-Xmx1024m', "-Dpolyglot.engine.userResourceCache=$graalServer") +
        $graalJvmArgs + $extraJvm.ToArray() +
        @('-cp', $classpath, 'SplitCombatLoad', 'server', $controlDir, "$clientCount", "$mobCount", "$WarmSeconds", "$SampleSeconds")
    $clientArgs = @('-XX:-UsePerfData', '-Xms256m', '-Xmx512m', "-Dpolyglot.engine.userResourceCache=$graalClient",
        '-cp', $classpath, 'SplitCombatLoad', 'client', $controlDir, "$clientCount", "$mobCount", "$WarmSeconds", "$SampleSeconds")

    Write-Host "[benchmark] Running split-combat (clients=$clientCount, mobs=$mobCount, warm=${WarmSeconds}s, sample=${SampleSeconds}s)..."

    $serverPsi = [System.Diagnostics.ProcessStartInfo]::new()
    $serverPsi.FileName = $javaExe
    $serverPsi.Arguments = Format-CommandLineArguments -ArgumentList $serverArgs
    $serverPsi.WorkingDirectory = $resolvedOut
    $serverPsi.UseShellExecute = $false
    $serverPsi.CreateNoWindow = $true
    $serverPsi.RedirectStandardOutput = $true
    $serverPsi.RedirectStandardError = $true

    $clientPsi = [System.Diagnostics.ProcessStartInfo]::new()
    $clientPsi.FileName = $javaExe
    $clientPsi.Arguments = Format-CommandLineArguments -ArgumentList $clientArgs
    $clientPsi.WorkingDirectory = $resolvedOut
    $clientPsi.UseShellExecute = $false
    $clientPsi.CreateNoWindow = $true
    $clientPsi.RedirectStandardOutput = $true
    $clientPsi.RedirectStandardError = $true

    $serverProc = [System.Diagnostics.Process]::new()
    $clientProc = [System.Diagnostics.Process]::new()
    $serverProc.StartInfo = $serverPsi
    $clientProc.StartInfo = $clientPsi
    $serverStarted = $false
    $clientStarted = $false
    $serverOutTask = $null
    $serverErrTask = $null
    $clientOutTask = $null
    $clientErrTask = $null
    $serverLog = Join-Path $resolvedOut 'server.log'
    $clientLog = Join-Path $resolvedOut 'client.log'
    $utf8NoBom = [System.Text.UTF8Encoding]::new($false)

    try {
        [void]$serverProc.Start()
        $serverStarted = $true
        $serverOutTask = $serverProc.StandardOutput.ReadToEndAsync()
        $serverErrTask = $serverProc.StandardError.ReadToEndAsync()

        [void]$clientProc.Start()
        $clientStarted = $true
        $clientOutTask = $clientProc.StandardOutput.ReadToEndAsync()
        $clientErrTask = $clientProc.StandardError.ReadToEndAsync()

        $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
        $failureReason = ''
        $peerGraceDeadline = $null

        while ((-not $serverProc.HasExited) -or (-not $clientProc.HasExited)) {
            $now = [DateTime]::UtcNow
            if ($now -ge $deadline) {
                $failureReason = "split-combat が ${TimeoutSeconds} 秒以内に終了しませんでした。"
                break
            }
            if ($serverProc.HasExited -and $serverProc.ExitCode -ne 0 -and (-not $clientProc.HasExited)) {
                if ($null -eq $peerGraceDeadline) { $peerGraceDeadline = $now.AddSeconds(5) }
                if ($now -ge $peerGraceDeadline) {
                    $failureReason = "server が異常終了したため client を打ち切りました (server=$($serverProc.ExitCode))。"
                    break
                }
            } elseif ($clientProc.HasExited -and $clientProc.ExitCode -ne 0 -and (-not $serverProc.HasExited)) {
                if ($null -eq $peerGraceDeadline) { $peerGraceDeadline = $now.AddSeconds(5) }
                if ($now -ge $peerGraceDeadline) {
                    $failureReason = "client が異常終了したため server を打ち切りました (client=$($clientProc.ExitCode))。"
                    break
                }
            }
            Start-Sleep -Milliseconds 100
        }

        if ($failureReason) {
            Stop-ProcessSafe -Process $serverProc -Started $serverStarted
            Stop-ProcessSafe -Process $clientProc -Started $clientStarted
        } else {
            $serverProc.WaitForExit()
            $clientProc.WaitForExit()
        }

        [System.IO.File]::WriteAllText($serverLog, ((Read-TaskTextSafe $serverOutTask) + "`n" + (Read-TaskTextSafe $serverErrTask)), $utf8NoBom)
        [System.IO.File]::WriteAllText($clientLog, ((Read-TaskTextSafe $clientOutTask) + "`n" + (Read-TaskTextSafe $clientErrTask)), $utf8NoBom)

        if ($failureReason) {
            throw "$failureReason ログ: $resolvedOut"
        }
        if ($serverProc.ExitCode -ne 0 -or $clientProc.ExitCode -ne 0) {
            throw "split-combat が異常終了しました (server=$($serverProc.ExitCode), client=$($clientProc.ExitCode))。ログ: $resolvedOut"
        }

        Select-String -LiteralPath $serverLog, $clientLog -Pattern '^SPLIT_(SERVER|CLIENT)' -Encoding UTF8 | ForEach-Object { $_.Line }
        Write-Host "[benchmark] Completed. Output: $resolvedOut"
    } finally {
        Stop-ProcessSafe -Process $serverProc -Started $serverStarted
        Stop-ProcessSafe -Process $clientProc -Started $clientStarted
        $serverProc.Dispose()
        $clientProc.Dispose()
    }
    return
}

$graalDir = Join-Path $resolvedOut 'graal'
New-Item -ItemType Directory -Force -Path $graalDir | Out-Null

$runArgs = switch ($Mode) {
    'mob-only' {
        @('-XX:-UsePerfData', '-Xms384m', '-Xmx768m') + $extraJvm.ToArray() + @('-cp', $classpath, 'MobOnlyBaseline')
    }
    'tcp-matrix' {
        @('-XX:-UsePerfData', '-Xms384m', '-Xmx1024m') + $extraJvm.ToArray() +
        @('-cp', $classpath, 'TcpMobMatrix', $Clients, $Mobs, $Instances, "$WarmSeconds", "$SampleSeconds")
    }
    'challenge' {
        $clientCount = [int]$Clients
        @('-XX:-UsePerfData', '-Xms384m', '-Xmx1024m', "-Dpolyglot.engine.userResourceCache=$graalDir") + $graalJvmArgs + $extraJvm.ToArray() +
        @('-cp', $classpath, 'ChallengeLoad', "$clientCount", '1', '1', "$WarmSeconds", "$SampleSeconds", "$Challenges")
    }
}

Write-Host "[benchmark] Running '$Mode'..."
$stdoutLog = Join-Path $resolvedOut 'output.log'
$stderrLog = Join-Path $resolvedOut 'error.log'
$exitCode = Invoke-LoggedProcess -FilePath $javaExe -ArgumentList $runArgs -WorkingDir $resolvedOut `
    -StdOutPath $stdoutLog -StdErrPath $stderrLog -WaitSeconds $TimeoutSeconds

$stdoutText = Get-Content -Raw -Encoding UTF8 -LiteralPath $stdoutLog
if ($stdoutText) { Write-Host $stdoutText.TrimEnd() }

if ($exitCode -ne 0) {
    $stderrText = Get-Content -Raw -Encoding UTF8 -LiteralPath $stderrLog
    throw "ベンチマーク '$Mode' が失敗しました (exit=$exitCode)。ログ: $resolvedOut`n$stderrText"
}

Write-Host "[benchmark] Completed. Output: $resolvedOut"
