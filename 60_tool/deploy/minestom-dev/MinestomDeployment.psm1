#requires -Version 7.2
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$script:files = @('server.jar', 'config/lang/ja.json', 'config/lang/en.json', 'Start-Minestom.ps1',
    'graal-compiler/compiler.jar', 'graal-compiler/collections.jar', 'graal-compiler/word.jar', 'graal-compiler/truffle-compiler.jar',
    'scripts/dist/current.json')
$script:skillTreeFiles = @('config/skilltree-definition.json', 'config/skilltree-runtime.json')
$script:filesWithSkillTree = @($script:files) + @($script:skillTreeFiles)
$script:previousFileSets = @(
    @('server.jar', 'config/lang/ja.json', 'config/lang/en.json', 'Start-Minestom.ps1',
      'graal-compiler/compiler.jar', 'graal-compiler/collections.jar', 'graal-compiler/word.jar', 'graal-compiler/truffle-compiler.jar'),
    @('server.jar', 'config/lang/ja.json', 'config/lang/en.json', 'Start-Minestom.ps1')
)
# 旧版（機能別辞書分割時）の中断記録を復旧するためのファイル順定義。
$script:legacyFiles = @('server.jar', 'config/lang/ja.json', 'config/lang/quest-ja.json', 'Start-Minestom.ps1',
    'config/lang/inventory-ja.json', 'config/lang/login-ja.json', 'config/lang/mail-ja.json',
    'config/lang/user-management-ja.json', 'config/lang/account-ja.json',
    'config/lang/mob-ja.json', 'config/lang/npc-ja.json', 'config/lang/dummy-ja.json', 'config/lang/gathering-ja.json')

function Get-MinestomDeploymentFiles { $script:files }
$script:port = 25574
$script:saveSessionTimeoutSeconds = 90

function Write-MinestomMavenLog([string]$Path, [hashtable]$Tail, [switch]$Complete) {
    try {
        $file = [IO.File]::Open($Path, 'Open', 'Read', 'ReadWrite,Delete')
        try {
            $file.Position = $Tail.Offset
            $file.CopyTo($Tail.Pending)
        } finally {
            $Tail.Offset = $file.Position
            $file.Dispose()
        }
    } catch [IO.IOException], [UnauthorizedAccessException] {
        if ($Complete) { Write-Error -ErrorRecord $_ -ErrorAction Continue }
    }

    $pending = $Tail.Pending
    $length = [int]$pending.Length
    if ($length -eq 0) { return }
    $buffer = $pending.GetBuffer()
    # 末尾が書き込み途中なら UTF-8 のバイト列を改行まで保持する。
    $count = if ($Complete) { $length } else { [Array]::LastIndexOf($buffer, [byte]10, $length - 1, $length) + 1 }
    if ($count -eq 0) { return }

    $message = [Text.Encoding]::UTF8.GetString($buffer, 0, $count)
    if (!$Tail.WroteLog) {
        $message = $message.TrimStart([char]0xFEFF)
        $Tail.WroteLog = $true
    }
    $remaining = $length - $count
    [Buffer]::BlockCopy($buffer, $count, $buffer, 0, $remaining)
    $pending.SetLength($remaining)
    $pending.Position = $remaining

    # 情報ストリームはエディタの実行ログに取り込まれ、通常の CLI では表示されない。
    $reader = [IO.StringReader]::new($message)
    try {
        while ($null -ne ($line = $reader.ReadLine())) { Write-Information $line }
    } finally { $reader.Dispose() }
}

function Invoke-MinestomMaven([string]$Maven, [string[]]$Arguments, [string]$LogPath) {
    # JVM 側でログを UTF-8 のファイルに直接書く。別ランスペースで同じネイティブ呼び出しを行い、
    # 呼び出し元のランスペースで Maven の終了までファイルを追う。
    Set-Content -LiteralPath $LogPath -Value '' -NoNewline -Encoding UTF8
    $runner = [Management.Automation.PowerShell]::Create()
    $tail = @{ Offset = 0L; WroteLog = $false; Pending = [IO.MemoryStream]::new() }
    $waitHandle = $null
    try {
        $invoke = {
            param($MavenPath, $MavenArgs, $LogFile, $Directory, $NativeArgumentPassing)
            $ErrorActionPreference = 'Stop'
            $PSNativeCommandUseErrorActionPreference = $false
            if ($null -ne $NativeArgumentPassing) { $PSNativeCommandArgumentPassing = $NativeArgumentPassing }
            Set-Location -LiteralPath $Directory
            $output = @(& $MavenPath @MavenArgs "--log-file=$LogFile" 2>&1)
            @{ ExitCode = $LASTEXITCODE; LauncherOutput = $output }
        }
        $null = $runner.AddScript($invoke.ToString(), $true).AddParameters(@{
            MavenPath = $Maven
            MavenArgs = $Arguments
            LogFile = $LogPath
            Directory = (Get-Location -PSProvider FileSystem).ProviderPath
            NativeArgumentPassing = (Get-Variable PSNativeCommandArgumentPassing -ValueOnly -ErrorAction Ignore)
        })
        $execution = $runner.BeginInvoke()
        $waitHandle = $execution.AsyncWaitHandle
        do {
            Write-MinestomMavenLog $LogPath $tail
        } until ($waitHandle.WaitOne(200))
        $result = $runner.EndInvoke($execution)[0]
        if ($result.LauncherOutput.Count -gt 0) {
            Write-MinestomMavenLog $LogPath $tail
            if ($tail.Pending.Length -gt 0) { Add-Content -LiteralPath $LogPath -Value '' -Encoding UTF8 }
            Add-Content -LiteralPath $LogPath -Value $result.LauncherOutput -Encoding UTF8
        }
    } finally {
        try {
            $runner.Dispose()
            Write-MinestomMavenLog $LogPath $tail -Complete
        } finally {
            if ($waitHandle) { $waitHandle.Dispose() }
            $tail.Pending.Dispose()
        }
    }
    $global:LASTEXITCODE = $result.ExitCode
    return $result.ExitCode
}

function Build-MinestomProject {
    param([string]$Project, [string]$ToolsRoot, [switch]$Offline)
    $jdk = Join-Path $ToolsRoot 'jdk25'
    if (!(Test-Path -LiteralPath (Join-Path $jdk 'bin/javac.exe') -PathType Leaf)) { $jdk = $env:JAVA_HOME }
    if (!$jdk -or !(Test-Path -LiteralPath (Join-Path $jdk 'bin/javac.exe') -PathType Leaf) -or
        !(Select-String -LiteralPath (Join-Path $jdk 'release') -Pattern '^JAVA_VERSION="25(?:[.+-]|")' -Quiet)) {
        throw 'JDK 25 を Dev の tools/jdk25 または JAVA_HOME に設定してください。'
    }
    $maven = Join-Path $ToolsRoot 'maven/bin/mvn.cmd'
    if (!(Test-Path -LiteralPath $maven -PathType Leaf)) { $maven = (Get-Command mvn.cmd -CommandType Application -ErrorAction Stop).Source }
    $cache = Join-Path $ToolsRoot 'm2'
    if (!(Test-Path -LiteralPath $cache -PathType Container)) { $cache = Join-Path ([Environment]::GetFolderPath('UserProfile')) '.m2/repository' }
    $pom = Join-Path $Project 'pom.xml'
    if (!(Test-Path -LiteralPath $pom -PathType Leaf)) { throw "Minestom の正本が見つかりません ($pom)。" }
    $argsForMaven = @('-B','--no-transfer-progress',"-Dmaven.repo.local=$cache",'-Dmaven.test.skip=false','-DskipTests=false')
    if ($Offline) { $argsForMaven += '--offline' }
    $argsForMaven += @('-f',$pom,'clean','verify')
    $mavenLog = Join-Path $Project 'maven-verify.log'
    $previousJava = $env:JAVA_HOME
    try {
        $env:JAVA_HOME = $jdk
        $mavenExit = Invoke-MinestomMaven $maven $argsForMaven $mavenLog
        if ($mavenExit -ne 0) {
            throw "Maven のビルドまたはテストに失敗しました。終了コード $mavenExit。詳細は $mavenLog を確認してください。"
        }
    } finally { $env:JAVA_HOME = $previousJava }
    $reportDirectory = Join-Path $Project 'target/surefire-reports'
    $tests = 0
    if (Test-Path -LiteralPath $reportDirectory) {
        foreach ($file in (Get-ChildItem -LiteralPath $reportDirectory -Filter 'TEST-*.xml' -File)) {
            $suite = ([xml][IO.File]::ReadAllText($file.FullName)).testsuite
            if ([int]$suite.failures -or [int]$suite.errors) { throw "テストに失敗しました ($($file.Name))。" }
            $tests += [int]$suite.tests - [int]$suite.skipped
        }
        if ($tests -lt 1) { throw '実行済みの Minestom テストがありません。' }
    }
    $depRoot = Join-Path $cache 'net/minestom/minestom/26_3-SNAPSHOT'
    $pinned = '02525ba200825ecd27901b138a368617b24874e47c589d410936fcda243fe0a7'
    $artifacts = @(Join-Path $depRoot 'minestom-26_3-20261204.014159-14.jar')
    $alias = Join-Path $depRoot 'minestom-26_3-SNAPSHOT.jar'
    if (Test-Path -LiteralPath $alias) { $artifacts += $alias }
    foreach ($file in $artifacts) {
        if ((Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash -ine $pinned) { throw 'Minestom 26.3 の固定版ハッシュが一致しません。' }
    }
    $jar = Join-Path $Project 'target/server.jar'
    $zip = [IO.Compression.ZipFile]::OpenRead($jar)
    try {
        if (!$zip.GetEntry('dev/astralrecord/server/Main.class') -or !$zip.GetEntry('net/minestom/server/MinecraftServer.class')) {
            throw '生成された JAR に Dev または Minestom のクラスがありません。'
        }
    } finally { $zip.Dispose() }
    foreach ($compilerJar in $script:files.Where({ $_ -like 'graal-compiler/*.jar' })) {
        $compilerPath = Join-Path $Project "target/$compilerJar"
        if (!(Test-Path -LiteralPath $compilerPath -PathType Leaf)) {
            throw "生成された Graal コンパイラ JAR が見つかりません ($compilerPath)。"
        }
    }
    foreach ($relative in $script:files.Where({ $_ -like 'config/lang/*.json' })) {
        $data = ConvertFrom-Json -AsHashtable -InputObject ([IO.File]::ReadAllText((Join-Path $Project $relative)))
        if ($data -isnot [Collections.IDictionary] -or !$data.Count) { throw "言語辞書の形式が不正です ($relative)。" }
    }
    $parseErrors = $null
    $null = [Management.Automation.Language.Parser]::ParseFile((Join-Path $Project 'Start-Minestom.ps1'), [ref]$null, [ref]$parseErrors)
    if ($parseErrors.Count) { throw "起動スクリプトの構文が不正です ($($parseErrors[0].Message))。" }
    Build-MinestomScripts -Project $Project -Offline:$Offline
    if ($tests -eq 0) {
        Write-Host 'Minestom 26.3 のビルドが成功しました。実行対象のテストはありません。'
    } else {
        Write-Host "Minestom 26.3 のビルドとテスト $tests 件が成功しました。"
    }
}

function Build-MinestomScripts {
    param(
        [Parameter(Mandatory)][string]$Project,
        [switch]$Offline
    )
    $PSNativeCommandUseErrorActionPreference = $false
    $scriptsDir = Join-Path $Project 'scripts'
    $buildScript = Join-Path $scriptsDir 'build.mjs'
    if (!(Test-Path -LiteralPath $buildScript -PathType Leaf)) {
        throw "TypeScript ビルドスクリプトが見つかりません ($buildScript)。"
    }
    $nodeCmd = Get-Command node -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if (!$nodeCmd) {
        throw 'Node.js (node) が見つかりません。TypeScript スキルバンドルのビルドに必要です。'
    }
    $esbuildDir = Join-Path $scriptsDir 'node_modules\esbuild'
    $tsDir = Join-Path $scriptsDir 'node_modules\typescript'
    if (!(Test-Path -LiteralPath $esbuildDir -PathType Container) -or !(Test-Path -LiteralPath $tsDir -PathType Container)) {
        $npmCmd = Get-Command npm.cmd -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
        if (!$npmCmd) { $npmCmd = Get-Command npm -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1 }
        if (!$npmCmd) {
            throw "node_modules が未インストールですが npm が見つかりません ($scriptsDir)。"
        }
        Write-Host "TypeScript 依存パッケージが未インストールのため npm ci --ignore-scripts を実行します ($scriptsDir)。"
        $npmArgs = @('--prefix', $scriptsDir, 'ci', '--ignore-scripts')
        if ($Offline) { $npmArgs += '--offline' }
        $npmOutput = & $npmCmd.Source @npmArgs 2>&1
        if ($LASTEXITCODE -ne 0) {
            throw "TypeScript 依存パッケージのインストールに失敗しました (終了コード $LASTEXITCODE): $($npmOutput -join "`n")"
        }
    }
    $buildOutput = & $nodeCmd.Source $buildScript 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw "TypeScript スキルバンドルのビルドに失敗しました (終了コード $LASTEXITCODE): $($buildOutput -join "`n")"
    }
    $manifestPath = Join-Path $scriptsDir 'dist\current.json'
    $bundlesDir = Join-Path $scriptsDir 'dist\bundles'
    if (!(Test-Path -LiteralPath $manifestPath -PathType Leaf) -or !(Test-Path -LiteralPath $bundlesDir -PathType Container)) {
        throw "TypeScript ビルド成果物 (scripts/dist/current.json または bundles/) が生成されませんでした ($scriptsDir)。"
    }
    $summary = ($buildOutput | Where-Object { $_ } | Select-Object -Last 1)
    Write-Host "TypeScript スキルバンドルのビルドが成功しました ($summary)。"
}

function Publish-MinestomScripts {
    param(
        [Parameter(Mandatory)][string]$Project,
        [Parameter(Mandatory)][string]$Target,
        [switch]$BundlesOnly
    )
    $srcDist = Join-Path $Project 'scripts\dist'
    $srcBundles = Join-Path $srcDist 'bundles'
    $srcCurrent = Join-Path $srcDist 'current.json'
    if (!(Test-Path -LiteralPath $srcCurrent -PathType Leaf) -or !(Test-Path -LiteralPath $srcBundles -PathType Container)) {
        throw "配置元の TypeScript バンドル成果物が見つかりません ($srcDist)。先に Build-MinestomScripts を実行してください。"
    }
    $manifest = ConvertFrom-Json -InputObject ([IO.File]::ReadAllText($srcCurrent, [Text.Encoding]::UTF8))
    if ($null -eq $manifest -or $null -eq $manifest.PSObject.Properties['entries']) {
        throw "TypeScript マニフェストの形式が不正です ($srcCurrent)。"
    }
    $dstDist = Join-Path $Target 'scripts\dist'
    $dstBundles = Join-Path $dstDist 'bundles'
    if (!(Test-Path -LiteralPath $dstBundles -PathType Container)) {
        $null = [IO.Directory]::CreateDirectory($dstBundles)
    }
    $copied = 0
    foreach ($entry in @($manifest.entries)) {
        $relFile = [string]$entry.file
        $expectedHash = [string]$entry.sha256
        if ($relFile -notmatch '^bundles/[a-f0-9]{64}\.js$') {
            throw "マニフェスト内のバンドルパスが不正です ($relFile)。"
        }
        $fileName = [IO.Path]::GetFileName($relFile)
        $srcFile = Join-Path $srcBundles $fileName
        if (!(Test-Path -LiteralPath $srcFile -PathType Leaf)) {
            throw "マニフェストが参照するバンドルが見つかりません ($srcFile)。"
        }
        $dstFile = Join-Path $dstBundles $fileName
        $needsCopy = $true
        if (Test-Path -LiteralPath $dstFile -PathType Leaf) {
            if (![string]::IsNullOrWhiteSpace($expectedHash)) {
                $existingHash = (Get-FileHash -LiteralPath $dstFile -Algorithm SHA256).Hash
                if ($existingHash -ieq $expectedHash) { $needsCopy = $false }
            } else {
                $needsCopy = $false
            }
        }
        if ($needsCopy) {
            $tmp = "$dstFile.$([guid]::NewGuid().ToString('N')).tmp"
            try {
                [IO.File]::Copy($srcFile, $tmp, $true)
                [IO.File]::Move($tmp, $dstFile, $true)
            } finally {
                if (Test-Path -LiteralPath $tmp -PathType Leaf) {
                    Remove-Item -LiteralPath $tmp -Force -ErrorAction SilentlyContinue
                }
            }
            $copied++
        }
    }
    if (!$BundlesOnly) {
        $dstCurrent = Join-Path $dstDist 'current.json'
        $tmpCurrent = "$dstCurrent.$([guid]::NewGuid().ToString('N')).tmp"
        try {
            [IO.File]::Copy($srcCurrent, $tmpCurrent, $true)
            [IO.File]::Move($tmpCurrent, $dstCurrent, $true)
        } finally {
            if (Test-Path -LiteralPath $tmpCurrent -PathType Leaf) {
                Remove-Item -LiteralPath $tmpCurrent -Force -ErrorAction SilentlyContinue
            }
        }
    }
    return [pscustomobject]@{ CopiedBundles = $copied }
}

function Read-StatusInteger([IO.Stream]$Stream) {
    $result = 0
    for ($shift=0; $shift -le 28; $shift+=7) {
        $b = $Stream.ReadByte()
        if ($b -lt 0) { throw 'Minecraft ステータス応答が途中で終了しました。' }
        $result = $result -bor (($b -band 127) -shl $shift)
        if (($b -band 128) -eq 0) { return $result }
    }
    throw 'Minecraft ステータス応答の長さが不正です。'
}

function Get-MinestomStatus([switch]$DuringStartup) {
    $client = [Net.Sockets.TcpClient]::new()
    try {
        try { $client.Connect([Net.IPAddress]::Loopback, $script:port) }
        catch [Net.Sockets.SocketException] {
            if ($_.Exception.SocketErrorCode -eq [Net.Sockets.SocketError]::ConnectionRefused) { return $null }
            throw
        }
        $stream = $client.GetStream()
        $stream.ReadTimeout = 3000
        $stream.WriteTimeout = 3000
        # protocol 777 / 127.0.0.1:25574 / status。接続先はローカルに固定する。
        [byte[]]$request = @(16,0,137,6,9) + [Text.Encoding]::ASCII.GetBytes('127.0.0.1') + @(99,230,1,1,0)
        $stream.Write($request)
        $length = Read-StatusInteger $stream
        if ($length -le 0 -or $length -gt 2097152 -or (Read-StatusInteger $stream) -ne 0) { throw 'Minecraft のステータス応答が不正です。' }
        $size = Read-StatusInteger $stream
        if ($size -lt 1 -or $size -ge $length) { throw 'Minecraft ステータス本文の長さが不正です。' }
        $bytes = [byte[]]::new($size)
        $offset=0
        while ($offset -lt $size) {
            $received=$stream.Read($bytes,$offset,$size-$offset)
            if (!$received) { throw 'Minecraft ステータス本文が途中で終了しました。' }
            $offset+=$received
        }
        $s = ConvertFrom-Json -AsHashtable -InputObject ([Text.Encoding]::UTF8.GetString($bytes))
        $motd = if ($s.description -is [string]) { $s.description } else { $s.description.text }
        $preparing = $motd -imatch '^AstralRecord\s+(?:Dev2?|dev)\s*\|\s*参加受付準備中$' -and $s.players.online -eq 0
        if (($motd -inotmatch '^AstralRecord\s+(?:Dev2?|dev)\s*\|\s*Minestom\b' -and !($DuringStartup -and $preparing)) -or
            $s.version.protocol -ne 777 -or
            $null -eq $s.players.online -or [int]$s.players.online -lt 0) { throw '25574 の応答を対象の Minestom Dev と確認できません。' }
        return [pscustomobject]@{ Online=[int]$s.players.online; Preparing=$preparing }
    } finally { $client.Dispose() }
}

function Get-MinestomControlGateSettings {
    $configPath = Join-Path $PSScriptRoot '../_shared/deploy-dev.local.json'
    if (!(Test-Path -LiteralPath $configPath -PathType Leaf)) {
        throw "Control 連携設定が見つかりません ($configPath)。"
    }
    $config = Get-Content -Raw -Encoding UTF8 -LiteralPath $configPath | ConvertFrom-Json -AsHashtable
    Import-Module (Join-Path $PSScriptRoot '../../dev/control-gate/Control.Gate.psm1') -Force
    if ((Get-ControlGateMode $config) -cne 'Managed') {
        throw 'Minestom Dev の停止・起動には Managed モードの Control gate 設定が必要です。'
    }
    $devLifecycle = Get-ControlDevLifecycleConfiguration -Configuration $config -RuntimeServerIds @('Dev')
    if (!$devLifecycle) {
        throw 'deploy-dev.local.json に devWorkflow.controlDevLifecycle.enabled=true が必要です。'
    }
    return [pscustomobject]@{
        Config = $config
        DevLifecycle = $devLifecycle
    }
}

function New-MinestomGateRunDirectory([string]$Prefix = 'run') {
    $runsRoot = Join-Path $PSScriptRoot 'runs'
    $null = [IO.Directory]::CreateDirectory($runsRoot)
    $dir = Join-Path $runsRoot ("$Prefix-" + [DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss') + '-' + [Guid]::NewGuid().ToString('N').Substring(0, 8))
    $null = [IO.Directory]::CreateDirectory($dir)
    return $dir
}

function Wait-MinestomReady([string]$Target, [switch]$RequireSaveSession) {
    $timer = [Diagnostics.Stopwatch]::StartNew()
    while ($true) {
        if ($timer.Elapsed.TotalSeconds -ge 120) { throw 'Dev の Minecraft 応答を確認できません。Control のライブログを確認してください。' }
        $status = Get-MinestomStatus -DuringStartup
        if ($status -and !$status.Preparing) { break }
        Start-Sleep -Milliseconds 500
    }
    if (!$RequireSaveSession) { return }
    $timer.Restart()
    $lastState = '状態ファイルなし、または無効'
    while ($timer.Elapsed.TotalSeconds -lt $script:saveSessionTimeoutSeconds) {
        $session = Get-MinestomSaveSession $Target
        if ($session) {
            $lastState = $session.State
            if ($lastState -ceq 'LIVE') {
                if ($timer.Elapsed.TotalSeconds -lt $script:saveSessionTimeoutSeconds) { return }
                $lastState = '期限後に確認した LIVE'
            }
        } else { $lastState = '状態ファイルなし、または無効' }
        Start-Sleep -Milliseconds 1000
    }
    throw "Dev は起動しましたが、共有APIへの保存セッション登録を確認できません ($lastState)。Control のライブログを確認してください。"
}

function Invoke-WithMinestomDevStopped {
    param(
        [Parameter(Mandatory)][string]$Target,
        [Parameter(Mandatory)][scriptblock]$Action,
        [switch]$StartIfStopped,
        [switch]$RequireSaveSession,
        [string]$RunPrefix = 'minestom-dev'
    )
    Assert-ProductionTarget $Target
    Assert-MinestomDevUnoccupied
    $gate = Get-MinestomControlGateSettings
    $runDir = New-MinestomGateRunDirectory -Prefix $RunPrefix
    $gateContext = $null
    $completed = $false
    try {
        $gateContext = Enter-ControlGate -Configuration $gate.Config -Operation '01' -RuntimeServerIds @('Dev') `
            -AffectedPaths @() -RequiredState 'Stopped' -RunReference $runDir -InitialStep 'StopForDeploy' `
            -DevLifecycleServerId $gate.DevLifecycle.ServerId
        $stopJournalPath = Join-Path $runDir 'control-dev-stop.json'
        Invoke-ControlDevLifecycle -Context $gateContext -Settings $gate.DevLifecycle -RunDirectory $runDir -Kind Stop
        $stopJournal = if (Test-Path -LiteralPath $stopJournalPath -PathType Leaf) {
            Get-Content -Raw -Encoding UTF8 -LiteralPath $stopJournalPath | ConvertFrom-Json -AsHashtable
        } else { $null }
        $wasRunning = [bool]($stopJournal -and $stopJournal['status'] -cne 'AlreadyStopped')
        Assert-ControlGateStep $gateContext 'Deploy'
        & $Action $wasRunning $gateContext $runDir
        if ($wasRunning -or $StartIfStopped) {
            Assert-ControlGateStep $gateContext 'WaitForStartup'
            Invoke-ControlDevLifecycle -Context $gateContext -Settings $gate.DevLifecycle -RunDirectory $runDir -Kind Start
            Wait-MinestomReady -Target $Target -RequireSaveSession:$RequireSaveSession
        }
        Complete-ControlGate $gateContext $runDir
        $completed = $true
        return $wasRunning
    } finally {
        if ($gateContext -and !$completed) {
            try { Complete-ControlGate $gateContext $runDir -Outcome 'Failed' }
            catch { Write-Warning "Control 予約 $($gateContext.ReservationId) の自動解放に失敗しました: $($_.Exception.Message)" }
        }
    }
}

function Get-MinestomListenerProcess {
    $listening = @(Get-NetTCPConnection -LocalPort $script:port -State Listen -ErrorAction SilentlyContinue | Select-Object -ExpandProperty OwningProcess -Unique)
    if ($listening.Count -ne 1) { return $null }
    $processId = [int]$listening[0]
    $process = Get-Process -Id $processId -ErrorAction SilentlyContinue
    if ($process) {
        try {
            if ($process.StartTime) {
                return [pscustomobject]@{ Id=$processId; StartedAtUtc=$process.StartTime.ToUniversalTime() }
            }
        } catch {
            # Control Runner サービス権限のプロセスは一般ユーザーから StartTime を読めないため CIM へフォールバックする。
        } finally { $process.Dispose() }
    }
    try {
        $cim = Get-CimInstance -ClassName Win32_Process -Filter "ProcessId = $processId" -ErrorAction SilentlyContinue
        if ($cim -and $cim.CreationDate) {
            return [pscustomobject]@{ Id=$processId; StartedAtUtc=$cim.CreationDate.ToUniversalTime() }
        }
    } catch {}
    return $null
}

function Get-MinestomSaveSession([string]$Target) {
    $path = Join-Path $Target '.minestom-save-session.json'
    $entry = Get-Item -Force -LiteralPath $path -ErrorAction SilentlyContinue
    if (!$entry) { return $null }
    if ($entry.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw "保存セッションの状態ファイルにリンクがあります ($path)。" }
    $listener = Get-MinestomListenerProcess
    if (!$listener -or $entry.PSIsContainer -or $entry.LastWriteTimeUtc -lt $listener.StartedAtUtc) { return $null }
    try {
        # 読み取り中も JVM が状態ファイルを原子的に置換できるようにする。
        $stream = [IO.File]::Open($path, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
        try {
            $reader = [IO.StreamReader]::new($stream)
            $session = ConvertFrom-Json -AsHashtable -NoEnumerate -InputObject ($reader.ReadToEnd())
        } finally { $stream.Dispose() }
    } catch { return $null }
    if ($session -isnot [Collections.IDictionary]) { return $null }
    $owner = $session['pid']; $state = $session['state']; $boot = $session['serverSessionId']
    if (($owner -isnot [long] -and $owner -isnot [int]) -or $owner -ne $listener.Id -or
        $state -isnot [string] -or $state -cnotin 'PENDING','LIVE','LOST' -or
        $boot -isnot [string] -or [string]::IsNullOrWhiteSpace($boot)) { return $null }
    if ($state -ceq 'LIVE') {
        # 保存権限の失効予定時刻を過ぎた LIVE、期限のない LIVE は有効と扱わない。
        $expires = $session['expiresAtUtc']
        $until = $null
        if ($expires -is [datetime]) { $until = $expires.ToUniversalTime() }
        elseif ($expires -is [string]) {
            $parsed = [DateTimeOffset]::MinValue
            if ([DateTimeOffset]::TryParse($expires, [Globalization.CultureInfo]::InvariantCulture, [Globalization.DateTimeStyles]::RoundtripKind, [ref]$parsed)) { $until = $parsed.UtcDateTime }
        }
        if ($null -eq $until -or $until -le [DateTime]::UtcNow) { $state = 'EXPIRED' }
    }
    return [pscustomobject]@{ State=$state; ServerSessionId=$boot }
}

function Start-MinestomChecked([string]$Target, [string]$Transaction, [switch]$RequireSaveSession) {
    if (Test-MinestomWrapper) { throw 'Dev は起動または停止処理中です。' }
    $pwshPath = (Get-Process -Id $PID).Path
    $launcher = Join-Path $Target 'Start-Minestom.ps1'
    $logs = Join-Path $Target 'logs'
    $null = [IO.Directory]::CreateDirectory($logs)
    $prefix = Join-Path $logs ('minestom-deploy-'+[DateTime]::Now.ToString('yyyyMMdd-HHmmss-fff'))
    $proc = Start-Process -FilePath $pwshPath -ArgumentList @('-NoProfile','-File',('"{0}"' -f $launcher),'-Action','Start','-Port',"$script:port") -WorkingDirectory $Target -WindowStyle Hidden -RedirectStandardOutput "$prefix.log" -RedirectStandardError "$prefix.err.log" -PassThru
    try {
        if ($Transaction) {
            $identity=@{pid=$proc.Id; started=$proc.StartTime.ToFileTimeUtc()} | ConvertTo-Json -Compress
            [IO.File]::WriteAllText((Join-Path $Transaction 'prepared'),$identity)
            [IO.File]::Move((Join-Path $Transaction 'prepared'),(Join-Path $Transaction 'owner'),$true)
        }
        $timer = [Diagnostics.Stopwatch]::StartNew()
        while ($true) {
            if ($timer.Elapsed.TotalSeconds -ge 120) { throw "Dev の Minecraft 応答を確認できません ($prefix.log)。" }
            if ($proc.HasExited) { throw "Dev の起動処理が終了しました ($prefix.err.log)。" }
            if (Test-MinestomWrapper) {
                $status = Get-MinestomStatus -DuringStartup
                if ($status -and !$status.Preparing) { break }
            }
            Start-Sleep -Milliseconds 500
        }
        if (!$RequireSaveSession) { return }
        $timer.Restart()
        $lastState = '状態ファイルなし、または無効'
        while ($timer.Elapsed.TotalSeconds -lt $script:saveSessionTimeoutSeconds) {
            if ($proc.HasExited) { throw "Dev の起動処理が終了しました ($prefix.err.log)。" }
            $session = Get-MinestomSaveSession $Target
            if ($session) {
                $lastState = $session.State
                if ($lastState -ceq 'LIVE') {
                    # 照会中に期限を過ぎた場合は、期限後に書かれた LIVE を受理しない。
                    if ($timer.Elapsed.TotalSeconds -lt $script:saveSessionTimeoutSeconds) { return }
                    $lastState = '期限後に確認した LIVE'
                }
            } else { $lastState = '状態ファイルなし、または無効' }
            Start-Sleep -Milliseconds 1000
        }
        throw "Dev は起動しましたが、共有APIへの保存セッション登録を確認できません ($lastState / $prefix.log)。"
    } finally { $proc.Dispose() }
}

function Test-OwnedMinestomStart([string]$directory) {
    $file=Join-Path $directory 'owner'
    if (!(Test-Path -LiteralPath $file -PathType Leaf)) { return $false }
    $id=ConvertFrom-Json -AsHashtable -InputObject ([IO.File]::ReadAllText($file))
    $process=Get-Process -Id $id.pid -ErrorAction SilentlyContinue
    if (!$process) { return $false }
    try { return $process.StartTime.ToFileTimeUtc() -eq $id.started } finally { $process.Dispose() }
}

function Assert-ProductionTarget([string]$Target) {
    if ($env:COMPUTERNAME -ine 'DEV-01' -or [IO.Path]::GetFullPath($Target).TrimEnd('\') -ine 'C:\server\AstralRecord-Dev\10_Dev') {
        throw '操作先は DEV-01 上の C:\server\AstralRecord-Dev\10_Dev に限定しています。'
    }
}

function Assert-LocalDeploymentPaths([string]$Target) {
    if (!(Test-Path -LiteralPath $Target -PathType Container)) { throw "Dev のディレクトリが存在しません ($Target)。" }
    $paths = @($Target,(Join-Path $Target 'config'),(Join-Path $Target 'config/lang'),(Join-Path $Target 'graal-compiler'),(Join-Path $Target 'scripts'),(Join-Path $Target 'scripts/dist'),(Join-Path $Target 'scripts/dist/bundles'),(Join-Path $Target 'logs'),(Join-Path $Target '.minestom-deploy'),(Join-Path $Target '.minestom-save-session.json'))
    $paths += @((@($script:filesWithSkillTree) + @($script:legacyFiles) | Select-Object -Unique) | ForEach-Object { Join-Path $Target $_ })
    $parent = [IO.Directory]::GetParent($Target)
    while ($parent) { $paths += $parent.FullName; $parent = $parent.Parent }
    foreach ($path in $paths) {
        $entry = Get-Item -Force -LiteralPath $path -ErrorAction SilentlyContinue
        if ($entry -and ($entry.Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw "配布パスにリンクがあります ($path)。" }
    }
}

function Get-TransactionDirectory([string]$Target) {
    $path = Join-Path $Target '.minestom-deploy'
    if (Test-Path -LiteralPath $path) {
        $maxCount = [Math]::Max($script:filesWithSkillTree.Count, $script:legacyFiles.Count)
        $allowed = @('swap','plan','prepared','owner','committed') + @(
            foreach ($i in 0..($maxCount - 1)) { "new$i"; "old$i" }
        )
        foreach ($entry in Get-ChildItem -LiteralPath $path -Force) {
            if ($entry.PSIsContainer -or ($entry.Attributes -band [IO.FileAttributes]::ReparsePoint) -or
                $entry.Name -notin $allowed) {
                throw "配布処理の退避先に未知のファイルがあります ($($entry.FullName))。"
            }
        }
    }
    return $path
}

function Clear-Transaction([string]$directory) {
    # 確定印は最後に片付けるため、途中で終了しても成功済みの配置を戻さない。
    $maxCount = [Math]::Max($script:filesWithSkillTree.Count, $script:legacyFiles.Count)
    $copies = foreach ($i in 0..($maxCount - 1)) { "new$i"; "old$i" }
    foreach ($name in (@('plan','prepared','swap') + $copies + @('owner','committed'))) {
        [IO.File]::Delete((Join-Path $directory $name))
    }
    [IO.Directory]::Delete($directory)
}

function Write-DeploymentFile([string]$Source, [string]$Destination, [string]$Directory) {
    $parent = Split-Path -Parent $Destination
    if ($parent -and !(Test-Path -LiteralPath $parent -PathType Container)) {
        $null = [IO.Directory]::CreateDirectory($parent)
    }
    $swap = Join-Path $Directory 'swap'
    [IO.File]::Copy($Source,$swap,$true)
    if ((Get-FileHash -LiteralPath $Source).Hash -cne (Get-FileHash -LiteralPath $swap).Hash) {
        throw "配布用コピーのハッシュが一致しません ($Destination)。"
    }
    [IO.File]::Move($swap,$Destination,$true)
}

function Restore-DeploymentCore {
    param([string]$Target, $GateContext = $null, $DevLifecycle = $null, [string]$GateRunDir = '')
    Assert-LocalDeploymentPaths $Target
    $directory = Get-TransactionDirectory $Target
    if (!(Test-Path -LiteralPath $directory)) { return }
    $planPath = Join-Path $directory 'plan'
    if (!(Test-Path -LiteralPath $planPath) -or (Test-Path -LiteralPath (Join-Path $directory 'committed'))) {
        Clear-Transaction $directory
        return
    }
    $plan = ConvertFrom-Json -AsHashtable -InputObject ([IO.File]::ReadAllText($planPath))
    $count = $plan.oldHashes.Count
    if ($plan.ContainsKey('files')) {
        $planFiles = @($plan.files)
        $joined = $planFiles -join "`n"
        $matchesCurrent = (($planFiles.Count -eq $script:files.Count) -and ($joined -ceq ($script:files -join "`n"))) -or
            (($planFiles.Count -eq $script:filesWithSkillTree.Count) -and ($joined -ceq ($script:filesWithSkillTree -join "`n")))
        $matchesPrevious = $false
        foreach ($prevSet in $script:previousFileSets) {
            if (($planFiles.Count -eq $prevSet.Count) -and ($joined -ceq ($prevSet -join "`n"))) {
                $matchesPrevious = $true
                break
            }
        }
        if ($plan.wasRunning -isnot [bool] -or (!$matchesCurrent -and !$matchesPrevious) -or
            $count -ne $planFiles.Count -or $plan.newHashes.Count -ne $count) { throw '配布の復旧記録が不正です。' }
    } else {
        if ($plan.wasRunning -isnot [bool] -or $count -notin @(4, 6, 7, 9, $script:legacyFiles.Count) -or $plan.newHashes.Count -ne $count) { throw '配布の復旧記録が不正です。' }
        $planFiles = @($script:legacyFiles[0..($count - 1)])
    }
    $changed = @()
    for ($i = 0; $i -lt $count; $i++) {
        $old = Join-Path $directory "old$i"
        $hash = $plan.oldHashes[$i]
        if ($hash -and (!(Test-Path -LiteralPath $old -PathType Leaf) -or (Get-FileHash -LiteralPath $old).Hash -cne $hash)) {
            throw "復旧用のバックアップを確認できません ($($planFiles[$i]))。"
        }
        $dest = Join-Path $Target $planFiles[$i]
        $actual = if (Test-Path -LiteralPath $dest -PathType Leaf) { (Get-FileHash -LiteralPath $dest).Hash } else { '' }
        if ($actual -cne $hash) {
            if ($actual -cne $plan.newHashes[$i]) { throw "旧版・配布版のどちらにも一致しない変更を保持します ($($planFiles[$i]))。" }
            $changed += $i
        }
    }
    $restoreFiles = {
        param($wasRunning, $ctx, $runDir)
        foreach ($i in $changed) {
            $dest = Join-Path $Target $planFiles[$i]
            if ($plan.oldHashes[$i]) { Write-DeploymentFile (Join-Path $directory "old$i") $dest $directory }
            else { [IO.File]::Delete($dest) }
        }
    }
    if ($GateContext) {
        $status = Get-MinestomStatus -DuringStartup
        if ($status) {
            throw '配布後の起動状態が残っています。Control 画面で Dev を停止してから -RecoverOnly を実行してください。'
        }
        & $restoreFiles $false $GateContext $GateRunDir
        if ($plan.wasRunning) {
            Assert-ControlGateStep $GateContext 'WaitForStartup'
            Invoke-ControlDevLifecycle -Context $GateContext -Settings $DevLifecycle -RunDirectory $GateRunDir -Kind Start
            try { Wait-MinestomReady -Target $Target -RequireSaveSession }
            catch { Write-Warning "旧版は起動しましたが準備確認が完了しませんでした: $($_.Exception.Message)" }
        }
    } else {
        $null = Invoke-WithMinestomDevStopped -Target $Target -Action $restoreFiles -StartIfStopped:$plan.wasRunning -RunPrefix 'minestom-recover'
    }
    Clear-Transaction $directory
    Write-Host '中断した Dev 配布の前の状態を復元しました。'
}

function Wait-DevHotSwap([string]$Target) {
    $base = Join-Path $Target '.minestom-hotswap'
    $request = Join-Path $base 'request'
    if (![IO.File]::Exists($request)) { return }
    $id = [guid]::ParseExact([IO.File]::ReadAllText($request).Trim(), 'D').ToString('D')
    $folder = Join-Path $base $id
    $result = Join-Path $folder 'result.json'
    if ([IO.File]::Exists($result)) { return }
    $listening = @(Get-NetTCPConnection -LocalPort 25574 -State Listen -ErrorAction SilentlyContinue | Select-Object -ExpandProperty OwningProcess -Unique)
    if ($listening.Count -eq 0 -and !(Test-MinestomWrapper)) { return }
    if ($listening.Count -ne 1) { throw 'Dev の稼働状態を確認できません。' }
    $proc = Get-Process -Id $listening[0] -ErrorAction Stop
    try { $boot = "$($proc.Id):$($proc.StartTime.ToFileTimeUtc())" } finally { $proc.Dispose() }
    if ([IO.File]::ReadAllText((Join-Path $folder 'boot')) -cne $boot) { return }
    $hashes = [IO.File]::ReadAllText((Join-Path $folder 'hashes.json')) | ConvertFrom-Json
    $disk = (Get-FileHash -LiteralPath (Join-Path $Target 'server.jar')).Hash
    if (($disk -notin $hashes.before,$hashes.after) -or
            (Get-FileHash -LiteralPath (Join-Path $folder 'candidate.jar')).Hash -cne $hashes.after) {
        throw "未確定の02番操作のファイルが変更されています ($id)。"
    }
    # 送信前に呼び出し側が落ちた場合も同じJVM・同じ操作・同じ候補にだけ再通知する。
    $signal = [Threading.EventWaitHandle]::OpenExisting('Local\AstralRecord.Minestom.25574.HotSwap')
    try { [void]$signal.Set() } finally { $signal.Dispose() }
    $watch = [Diagnostics.Stopwatch]::StartNew()
    while (![IO.File]::Exists($result)) {
        if ($watch.Elapsed.TotalSeconds -ge 90) { throw "未確定の02番操作が続いています ($id)。" }
        Start-Sleep -Milliseconds 250
    }
    $receipt = [IO.File]::ReadAllText($result) | ConvertFrom-Json
    if ($receipt.operationId -ne $id -or $receipt.status -notin 'APPLIED','UNCHANGED','REJECTED') { throw '02番の結果が不正です。' }
}

function Build-MinestomSkillTreeDefinition {
    param(
        [Parameter(Mandatory)][string]$Project,
        [Parameter(Mandatory)][string]$Repo,
        [Parameter(Mandatory)][string]$ToolsRoot,
        [string]$StructureId = 'astral'
    )
    $jdk = Join-Path $ToolsRoot 'jdk25'
    if (!(Test-Path -LiteralPath (Join-Path $jdk 'bin/java.exe') -PathType Leaf)) { $jdk = $env:JAVA_HOME }
    if (!$jdk -or !(Test-Path -LiteralPath (Join-Path $jdk 'bin/java.exe') -PathType Leaf)) {
        throw 'スキルツリー定義生成に JDK 25 (tools/jdk25 または JAVA_HOME) が必要です。'
    }
    $java = Join-Path $jdk 'bin/java.exe'
    $jar = Join-Path $Project 'target/server.jar'
    $filebase = Join-Path $Repo '40_filebase'
    $outFile = Join-Path $Project 'target/skilltree-definition.json'
    if (!(Test-Path -LiteralPath $jar -PathType Leaf)) { throw "生成済みの server.jar が見つかりません ($jar)。" }
    if (!(Test-Path -LiteralPath $filebase -PathType Container)) { throw "40_filebase が見つかりません ($filebase)。" }
    $output = & $java '-Dfile.encoding=UTF-8' -cp $jar 'dev.astralrecord.server.feature.skill.tree.SkillTreeDefinitionExporter' $filebase $outFile $StructureId 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw "スキルツリー正規化定義の生成に失敗しました (終了コード $LASTEXITCODE): $($output -join "`n")"
    }
    $summaryLine = ($output | Where-Object { $_ } | Select-Object -Last 1)
    $summary = ConvertFrom-Json -InputObject ([string]$summaryLine)
    $actualHash = (Get-FileHash -LiteralPath $outFile -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($actualHash -cne [string]$summary.generation) {
        throw '生成されたスキルツリー定義の SHA-256 ハッシュが一致しません。'
    }
    return [pscustomobject]@{
        Generation = $actualHash
        DefinitionPath = $outFile
        Nodes = [int]$summary.nodes
        Edges = [int]$summary.edges
        Classes = [int]$summary.classes
        Skills = [int]$summary.skills
    }
}

function Get-MinestomSkillTreePlan {
    param(
        [Parameter(Mandatory)][string]$Target,
        [Parameter(Mandatory)]$Exported
    )
    $runtimePath = Join-Path $Target 'config/skilltree-runtime.json'
    $definitionPath = Join-Path $Target 'config/skilltree-definition.json'
    if (!(Test-Path -LiteralPath $runtimePath -PathType Leaf)) {
        return [pscustomobject]@{
            Action = 'Skip'
            Reason = "skilltree-runtime.json がないためスキルツリー定義の自動更新をスキップします ($runtimePath)。"
            Generation = $Exported.Generation
            NewRevision = $null
            RuntimeJsonBytes = $null
            DefinitionPath = $Exported.DefinitionPath
        }
    }
    $runtime = ConvertFrom-Json -AsHashtable -InputObject ([IO.File]::ReadAllText($runtimePath, [Text.Encoding]::UTF8))
    if ($runtime -isnot [Collections.IDictionary] -or !$runtime.ContainsKey('runtime_key') -or [string]::IsNullOrWhiteSpace([string]$runtime['runtime_key'])) {
        throw "skilltree-runtime.json の形式が不正です ($runtimePath)。"
    }
    $currentGeneration = if ($runtime.ContainsKey('generation')) { [string]$runtime['generation'] } else { '' }
    $currentRevision = if ($runtime.ContainsKey('publication_revision')) { [long]$runtime['publication_revision'] } else { 0L }
    $currentFileHash = if (Test-Path -LiteralPath $definitionPath -PathType Leaf) {
        (Get-FileHash -LiteralPath $definitionPath -Algorithm SHA256).Hash.ToLowerInvariant()
    } else { '' }
    if ($currentGeneration -ceq $Exported.Generation -and $currentFileHash -ceq $Exported.Generation -and $currentRevision -ge 1) {
        return [pscustomobject]@{
            Action = 'None'
            Reason = "スキルツリー定義は最新です (revision=$currentRevision, generation=$($Exported.Generation.Substring(0, 12)))。"
            Generation = $Exported.Generation
            NewRevision = $currentRevision
            RuntimeJsonBytes = $null
            DefinitionPath = $Exported.DefinitionPath
        }
    }
    $newRevision = [Math]::Max(1L, $currentRevision + 1L)
    $updated = [ordered]@{}
    foreach ($key in $runtime.Keys) { $updated[$key] = $runtime[$key] }
    $updated['generation'] = $Exported.Generation
    $updated['publication_revision'] = $newRevision
    $json = ($updated | ConvertTo-Json -Depth 10)
    $bytes = [Text.UTF8Encoding]::new($false).GetBytes($json)
    return [pscustomobject]@{
        Action = 'Update'
        Reason = "スキルツリー定義を更新します (revision=$currentRevision -> $newRevision, nodes=$($Exported.Nodes), edges=$($Exported.Edges), generation=$($Exported.Generation.Substring(0, 12)))。"
        Generation = $Exported.Generation
        NewRevision = $newRevision
        RuntimeJsonBytes = $bytes
        DefinitionPath = $Exported.DefinitionPath
    }
}

function Publish-MinestomSkillTreePatch {
    param(
        [Parameter(Mandatory)][string]$Repo,
        [Parameter(Mandatory)][string]$Generation,
        [string]$DevConfigPath
    )
    if ([string]::IsNullOrWhiteSpace($DevConfigPath)) {
        $DevConfigPath = Join-Path $Repo '60_tool/deploy/_shared/deploy-dev.local.json'
    }
    if (!(Test-Path -LiteralPath $DevConfigPath -PathType Leaf)) {
        Write-Warning "deploy-dev.local.json がないためスキルツリーパッチ公開をスキップします ($DevConfigPath)。"
        return $null
    }
    $config = ConvertFrom-Json -AsHashtable -InputObject ([IO.File]::ReadAllText($DevConfigPath, [Text.Encoding]::UTF8))
    if (!$config.ContainsKey('devWorkflow') -or !$config.devWorkflow.ContainsKey('migration')) {
        Write-Warning 'devWorkflow.migration が未設定のためスキルツリーパッチ公開をスキップします。'
        return $null
    }
    . (Join-Path $Repo '60_tool/deploy/maintenance/SkillTreeMigration.ps1')
    $migration = ConvertTo-SkillTreeRuntimeConfig $config.devWorkflow.migration
    if (!$migration.Enabled) {
        Write-Warning 'devWorkflow.migration.enabled が false のためスキルツリーパッチ公開をスキップします。'
        return $null
    }
    $serverId = $migration.ServerIds[0]
    $credentials = Get-SkillTreeMigrationCredentials $migration
    $headers = @{ 'X-Api-Key' = $credentials.ApiKey; 'X-SkillTree-Migration-Key' = $credentials.MigrationKey }
    $runtimeUri = "$($migration.BaseUrl)/api/skilltree/runtime/servers/$([Uri]::EscapeDataString($serverId))"
    $timer = [Diagnostics.Stopwatch]::StartNew()
    $registered = $null
    while ($timer.Elapsed.TotalSeconds -lt 60) {
        try {
            $body = Invoke-SkillTreeMigrationHttp -Method 'GET' -Uri $runtimeUri -Headers $headers -Body $null -ApiBaseUrl $migration.BaseUrl -AllowPrivateApiInsecureTls:$migration.AllowPrivateApiInsecureTls
            if ($body) {
                $gen = [string](Get-SkillTreeMigrationValue $body 'definitionGenerationId')
                $ready = [bool](Get-SkillTreeMigrationValue $body 'ready')
                $sessionId = [string](Get-SkillTreeMigrationValue $body 'serverSessionId')
                if ($ready -and $gen -ceq $Generation -and ![string]::IsNullOrWhiteSpace($sessionId)) {
                    $registered = [pscustomobject]@{ ServerSessionId = $sessionId; Generation = $gen }
                    break
                }
            }
        } catch {
            # 起動直後の接続待ちは上限時間まで再試行する。
        }
        Start-Sleep -Milliseconds 1000
    }
    if (!$registered) {
        throw "共有 API で新スキルツリー世代 ($($Generation.Substring(0, 12))) の登録を確認できませんでした。"
    }
    $publishUri = "$runtimeUri/patches/publish?server_session_id=$([Uri]::EscapeDataString($registered.ServerSessionId))"
    $pubBody = Invoke-SkillTreeMigrationHttp -Method 'POST' -Uri $publishUri -Headers $headers -Body @{ definitionGenerationId = $Generation } -ApiBaseUrl $migration.BaseUrl -AllowPrivateApiInsecureTls:$migration.AllowPrivateApiInsecureTls
    if (!$pubBody) {
        throw 'スキルツリーパッチの公開応答が空です。'
    }
    $publishedGen = [string](Get-SkillTreeMigrationValue $pubBody 'definitionGenerationId')
    $patchVersion = [long](Get-SkillTreeMigrationValue $pubBody 'patchVersion')
    if ($publishedGen -cne $Generation -or $patchVersion -lt 1) {
        throw "スキルツリーパッチの公開応答が不正です (generation=$publishedGen, patchVersion=$patchVersion)。"
    }
    Write-Host "スキルツリー新世代を公開しました (patchVersion=$patchVersion, generation=$($Generation.Substring(0, 12)))。"
    return [pscustomobject]@{ PatchVersion = $patchVersion; Generation = $Generation }
}

function Publish-DeploymentCore {
    param([string]$Project, [string]$Target, [switch]$StartIfStopped, $SkillTreePlan)
    Assert-LocalDeploymentPaths $Target
    $directory = Get-TransactionDirectory $Target
    if (Test-Path -LiteralPath $directory) { throw '未完了の配布があります。先に復旧してください。' }
    Assert-MinestomDevUnoccupied
    $updateSkillTree = ($null -ne $SkillTreePlan) -and ($SkillTreePlan.Action -ceq 'Update')
    $planFiles = if ($updateSkillTree) { @($script:filesWithSkillTree) } else { @($script:files) }
    $repo = (Get-Item -LiteralPath $Project).Parent.FullName
    $gate = Get-MinestomControlGateSettings
    $runDir = New-MinestomGateRunDirectory -Prefix 'minestom-deploy'
    $gateContext = $null
    $gateCompleted = $false
    $null = [IO.Directory]::CreateDirectory($directory)
    try {
        $gateContext = Enter-ControlGate -Configuration $gate.Config -Operation '01' -RuntimeServerIds @('Dev') `
            -AffectedPaths @() -RequiredState 'Stopped' -RunReference $runDir -InitialStep 'StopForDeploy' `
            -DevLifecycleServerId $gate.DevLifecycle.ServerId
        $stopJournalPath = Join-Path $runDir 'control-dev-stop.json'
        Invoke-ControlDevLifecycle -Context $gateContext -Settings $gate.DevLifecycle -RunDirectory $runDir -Kind Stop
        $stopJournal = if (Test-Path -LiteralPath $stopJournalPath -PathType Leaf) {
            Get-Content -Raw -Encoding UTF8 -LiteralPath $stopJournalPath | ConvertFrom-Json -AsHashtable
        } else { $null }
        $wasRunning = [bool]($stopJournal -and $stopJournal['status'] -cne 'AlreadyStopped')
        Assert-ControlGateStep $gateContext 'Deploy'

        $hashes = [Collections.Generic.List[string]]::new()
        $newHashes = [Collections.Generic.List[string]]::new()
        for ($i=0; $i -lt $planFiles.Count; $i++) {
            $rel=$planFiles[$i]
            $stagedPath = Join-Path $directory "new$i"
            if ($rel -ceq 'config/skilltree-definition.json') {
                $src = $SkillTreePlan.DefinitionPath
                [IO.File]::Copy($src, $stagedPath)
                $stagedHash=(Get-FileHash -LiteralPath $stagedPath).Hash
                if ($stagedHash -cne (Get-FileHash -LiteralPath $src).Hash) { throw "配布元が準備中に変化しました ($rel)。" }
            } elseif ($rel -ceq 'config/skilltree-runtime.json') {
                [IO.File]::WriteAllBytes($stagedPath, $SkillTreePlan.RuntimeJsonBytes)
                $stagedHash=(Get-FileHash -LiteralPath $stagedPath).Hash
            } else {
                $src= if ($rel -eq 'server.jar' -or $rel -like 'graal-compiler/*') {Join-Path $Project "target/$rel"} else {Join-Path $Project $rel}
                [IO.File]::Copy($src, $stagedPath)
                $stagedHash=(Get-FileHash -LiteralPath $stagedPath).Hash
                if ($stagedHash -cne (Get-FileHash -LiteralPath $src).Hash) { throw "配布元が準備中に変化しました ($rel)。" }
            }
            $newHashes.Add($stagedHash)
            $dst=Join-Path $Target $rel
            if (Test-Path -LiteralPath $dst -PathType Leaf) {
                $old=Join-Path $directory "old$i"
                [IO.File]::Copy($dst,$old)
                $hash=(Get-FileHash -LiteralPath $dst).Hash
                if ($hash -cne (Get-FileHash -LiteralPath $old).Hash) { throw "バックアップの検証に失敗しました ($rel)。" }
                $hashes.Add($hash)
            } else { $hashes.Add('') }
        }
        $state = @{wasRunning=$wasRunning; files=$planFiles; oldHashes=$hashes.ToArray(); newHashes=$newHashes.ToArray()} | ConvertTo-Json -Compress
        $tmp=Join-Path $directory 'prepared'
        [IO.File]::WriteAllText($tmp,$state)
        [IO.File]::Move($tmp,(Join-Path $directory 'plan'))
        $null = Publish-MinestomScripts -Project $Project -Target $Target -BundlesOnly
        for ($i=0; $i -lt $planFiles.Count; $i++) {
            $dst=Join-Path $Target $planFiles[$i]
            $actual = if (Test-Path -LiteralPath $dst -PathType Leaf) { (Get-FileHash -LiteralPath $dst).Hash } else { '' }
            if ($actual -cne $hashes[$i]) { throw "配布準備後に変更されたファイルを保持します ($dst)。" }
            Write-DeploymentFile (Join-Path $directory "new$i") $dst $directory
        }
        if ($wasRunning -or $StartIfStopped) {
            Assert-ControlGateStep $gateContext 'WaitForStartup'
            Invoke-ControlDevLifecycle -Context $gateContext -Settings $gate.DevLifecycle -RunDirectory $runDir -Kind Start
            Wait-MinestomReady -Target $Target -RequireSaveSession
            if ($updateSkillTree) {
                Assert-ControlGateStep $gateContext 'Publish'
                $null = Publish-MinestomSkillTreePatch -Repo $repo -Generation $SkillTreePlan.Generation
            }
        } elseif ($updateSkillTree) {
            Write-Host 'Dev が停止中のため、スキルツリーパッチ公開は次回起動後（または通常更新時）に行われます。'
        }
        [IO.File]::WriteAllText((Join-Path $directory 'committed'),'ok')
        Complete-ControlGate $gateContext $runDir
        $gateCompleted = $true
    } catch {
        $failure=$_.Exception.Message
        $restored = $false
        if ($gateContext) {
            try {
                Restore-DeploymentCore -Target $Target -GateContext $gateContext -DevLifecycle $gate.DevLifecycle -GateRunDir $runDir
                $restored = $true
            } catch {
                $restoreError = $_.Exception.Message
            }
            if (!$gateCompleted) {
                try { Complete-ControlGate $gateContext $runDir -Outcome 'Failed' }
                catch { Write-Warning "Control 予約 $($gateContext.ReservationId) の自動解放に失敗しました: $($_.Exception.Message)" }
            }
        } else {
            try {
                if (Test-Path -LiteralPath $directory) { Clear-Transaction $directory }
                $restored = $true
            } catch {
                $restoreError = $_.Exception.Message
            }
        }
        if (!$restored) {
            throw "配布が中断しました ($failure)。退避データを保持しました。復旧できなかった理由: $restoreError"
        }
        throw "配布に失敗したため旧版に戻しました ($failure)。"
    }
    Clear-Transaction $directory
    if ($updateSkillTree) {
        Write-Host 'Dev のサーバー JAR、言語辞書、起動スクリプト、Graal コンパイラ JAR、TypeScript スキルバンドル、スキルツリー定義を配布しました。'
    } else {
        Write-Host 'Dev のサーバー JAR、言語辞書、起動スクリプト、Graal コンパイラ JAR、TypeScript スキルバンドルを配布しました。'
    }
}

function Get-DirectoryContentFingerprint {
    param(
        [Parameter(Mandatory)][string]$Root,
        [string[]]$ExcludeDirectories = @()
    )
    if (!(Test-Path -LiteralPath $Root -PathType Container)) { return '' }
    $rootFull = [IO.Path]::GetFullPath($Root).TrimEnd('\', '/')
    $excluded = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
    foreach ($dir in $ExcludeDirectories) { [void]$excluded.Add($dir) }

    $files = [Collections.Generic.List[string]]::new()
    $stack = [Collections.Generic.Stack[string]]::new()
    $stack.Push($rootFull)
    while ($stack.Count -gt 0) {
        $current = $stack.Pop()
        foreach ($sub in [IO.Directory]::EnumerateDirectories($current)) {
            $name = [IO.Path]::GetFileName($sub)
            if (!$excluded.Contains($name)) { $stack.Push($sub) }
        }
        foreach ($file in [IO.Directory]::EnumerateFiles($current)) {
            $files.Add($file)
        }
    }
    $files.Sort([StringComparer]::OrdinalIgnoreCase)

    $hasher = [Security.Cryptography.IncrementalHash]::CreateHash([Security.Cryptography.HashAlgorithmName]::SHA256)
    $buffer = [byte[]]::new(65536)
    try {
        foreach ($file in $files) {
            $relative = $file.Substring($rootFull.Length).TrimStart('\', '/').Replace('\', '/')
            $header = [Text.Encoding]::UTF8.GetBytes("$relative`0")
            $hasher.AppendData($header)
            $stream = [IO.File]::OpenRead($file)
            try {
                while (($read = $stream.Read($buffer, 0, $buffer.Length)) -gt 0) {
                    $hasher.AppendData($buffer, 0, $read)
                }
            } finally { $stream.Dispose() }
            $hasher.AppendData([byte[]]@(10))
        }
        return [Convert]::ToHexString($hasher.GetHashAndReset()).ToLowerInvariant()
    } finally { $hasher.Dispose() }
}

function Get-DevCompanionSyncPlan {
    param(
        [Parameter(Mandatory)][string]$Repo,
        [Parameter(Mandatory)][string]$Target,
        [string]$DevConfigPath
    )
    if ([string]::IsNullOrWhiteSpace($DevConfigPath)) {
        $DevConfigPath = Join-Path $Repo '60_tool/deploy/_shared/deploy-dev.local.json'
    }
    $stateFile = Join-Path $Target '.dev-sync-state.json'
    if (!(Test-Path -LiteralPath $DevConfigPath -PathType Leaf)) {
        return [pscustomobject]@{
            Action = 'Skip'
            Reason = "Dev API 配布設定が見つからないためスキップします ($DevConfigPath)。"
            ApiFingerprint = ''
            ResourcePackFingerprint = ''
            StateFile = $stateFile
            DevConfigPath = $DevConfigPath
        }
    }

    $apiFp = Get-DirectoryContentFingerprint -Root (Join-Path $Repo '20_api') `
        -ExcludeDirectories @('bin', 'obj', 'logs', '.vs', 'publish', 'node_modules', '.git')
    $packFp = Get-DirectoryContentFingerprint -Root (Join-Path $Repo '50_resourcepack') `
        -ExcludeDirectories @('dist', 'node_modules', '.git')

    $prevApi = $null
    $prevPack = $null
    $readStateFile = if (Test-Path -LiteralPath $stateFile -PathType Leaf) {
        $stateFile
    } else {
        $legacyStateFile = Join-Path $Target '.dev2-sync-state.json'
        if (Test-Path -LiteralPath $legacyStateFile -PathType Leaf) { $legacyStateFile } else { $null }
    }
    if ($readStateFile) {
        try {
            $saved = ConvertFrom-Json -InputObject ([IO.File]::ReadAllText($readStateFile, [Text.Encoding]::UTF8))
            if ($saved.PSObject.Properties['apiFingerprint']) { $prevApi = [string]$saved.apiFingerprint }
            if ($saved.PSObject.Properties['resourcePackFingerprint']) { $prevPack = [string]$saved.resourcePackFingerprint }
        } catch {
            $prevApi = $null
            $prevPack = $null
        }
    }

    $manifestMissing = $false
    try {
        $devConfig = ConvertFrom-Json -InputObject ([IO.File]::ReadAllText($DevConfigPath, [Text.Encoding]::UTF8))
        if ($devConfig.PSObject.Properties['api'] -and $devConfig.api) {
            $apiCfg = $devConfig.api
            $manifestName = if ($apiCfg.PSObject.Properties['resourcePackManifestFileName'] -and ![string]::IsNullOrWhiteSpace([string]$apiCfg.resourcePackManifestFileName)) {
                [string]$apiCfg.resourcePackManifestFileName
            } else { 'manifest.json' }
            $packDir = if ($apiCfg.PSObject.Properties['resourcePackSharedDeployPath'] -and ![string]::IsNullOrWhiteSpace([string]$apiCfg.resourcePackSharedDeployPath)) {
                [string]$apiCfg.resourcePackSharedDeployPath
            } elseif ($apiCfg.PSObject.Properties['deployPath'] -and ![string]::IsNullOrWhiteSpace([string]$apiCfg.deployPath)) {
                Join-Path ([string]$apiCfg.deployPath) 'resource-packs'
            } else { $null }
            if ($packDir -and !(Test-Path -LiteralPath (Join-Path $packDir $manifestName) -PathType Leaf)) {
                $manifestMissing = $true
            }
        }
    } catch {
        $manifestMissing = $false
    }

    $hasPreviousState = ($null -ne $prevApi) -and ($null -ne $prevPack)
    $apiChanged = $hasPreviousState -and ($apiFp -cne $prevApi)
    $packChanged = !$hasPreviousState -or ($packFp -cne $prevPack)
    $action = if ($apiChanged) { 'ApiAndResourcePack' }
        elseif ($packChanged -or $manifestMissing) { 'ResourcePackOnly' }
        else { 'None' }
    $reason = switch ($action) {
        'ApiAndResourcePack' { '20_api の変更を検出したため、Dev API とリソースパック（manifest-dev.json）を自動更新します。' }
        'ResourcePackOnly' {
            if (!$hasPreviousState) { '初回同期のため、20_api の基準ハッシュを記録しつつ Dev リソースパック（manifest-dev.json）を更新します。' }
            elseif ($manifestMissing) { 'manifest-dev.json が見つからないため、Dev リソースパックを自動更新します。' }
            else { '50_resourcepack の変更を検出したため、Dev リソースパック（manifest-dev.json）を自動更新します。' }
        }
        default { '20_api・50_resourcepack に変更がないため、Dev API・リソースパック更新をスキップします。' }
    }
    return [pscustomobject]@{
        Action = $action
        Reason = $reason
        ApiFingerprint = $apiFp
        ResourcePackFingerprint = $packFp
        StateFile = $stateFile
        DevConfigPath = $DevConfigPath
    }
}

function Sync-DevCompanionArtifacts {
    param(
        [Parameter(Mandatory)][string]$Repo,
        [Parameter(Mandatory)][string]$Target,
        [string]$DevConfigPath,
        [scriptblock]$Invoker
    )
    $plan = Get-DevCompanionSyncPlan -Repo $Repo -Target $Target -DevConfigPath $DevConfigPath
    Write-Host $plan.Reason
    if ($plan.Action -in @('Skip', 'None')) { return $plan }

    $resourcePackOnly = $plan.Action -ceq 'ResourcePackOnly'
    if ($Invoker) {
        & $Invoker $plan
    } else {
        $deployScript = Join-Path $Repo '60_tool/deploy/api-resourcepack/Deploy-ApiResourcePack.ps1'
        if (!(Test-Path -LiteralPath $deployScript -PathType Leaf)) {
            throw "Dev API・リソースパック配布スクリプトが見つかりません ($deployScript)。"
        }
        $null = & $deployScript -Environment dev -ConfigPath $plan.DevConfigPath -ResourcePackOnly:$resourcePackOnly
    }

    Write-DevCompanionSyncState $plan
    $staleOverlayManifest = Join-Path $Target 'resourcepack\pack-manifest.json'
    if (Test-Path -LiteralPath $staleOverlayManifest -PathType Leaf) {
        Remove-Item -LiteralPath $staleOverlayManifest -Force
        Write-Host "Dev リソースパック更新に伴い、古いオーバーレイマニフェストを削除しました: $staleOverlayManifest"
    }
    return $plan
}

function Write-DevCompanionSyncState($plan) {
    $parent = Split-Path -Parent $plan.StateFile
    if (!(Test-Path -LiteralPath $parent -PathType Container)) {
        $null = [IO.Directory]::CreateDirectory($parent)
    }
    $stateJson = [ordered]@{
        apiFingerprint = $plan.ApiFingerprint
        resourcePackFingerprint = $plan.ResourcePackFingerprint
        updatedAtUtc = [DateTime]::UtcNow.ToString('o')
    } | ConvertTo-Json -Compress
    $tmp = "$($plan.StateFile).tmp.$([guid]::NewGuid().ToString('N'))"
    [IO.File]::WriteAllText($tmp, $stateJson, [Text.UTF8Encoding]::new($false))
    [IO.File]::Move($tmp, $plan.StateFile, $true)
}

function Assert-MinestomDevUnoccupied {
    $status = Get-MinestomStatus
    if ($status -and $status.Online -gt 0) {
        throw "Dev にオンラインプレイヤーが $($status.Online) 人いるため更新できません。"
    }
}

function Restore-MinestomDeployment([string]$Target) {
    Assert-ProductionTarget $Target
    Restore-DeploymentCore -Target $Target
}

function Publish-MinestomDeployment([string]$Project, [string]$Target, [switch]$StartIfStopped, $SkillTreePlan) {
    Assert-ProductionTarget $Target
    $expected = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../../05_minestom'))
    if ([IO.Path]::GetFullPath($Project).TrimEnd('\') -ine $expected) { throw 'このツールと同じ作業ツリーの 05_minestom を指定してください。' }
    Publish-DeploymentCore -Project $Project -Target $Target -StartIfStopped:$StartIfStopped -SkillTreePlan $SkillTreePlan
}

Export-ModuleMember -Function Write-DevCompanionSyncState,Assert-MinestomDevUnoccupied,Build-MinestomProject,Build-MinestomScripts,Build-MinestomSkillTreeDefinition,Get-DevCompanionSyncPlan,Get-MinestomDeploymentFiles,Get-MinestomSkillTreePlan,Invoke-WithMinestomDevStopped,Publish-MinestomDeployment,Publish-MinestomScripts,Publish-MinestomSkillTreePatch,Restore-MinestomDeployment,Sync-DevCompanionArtifacts
