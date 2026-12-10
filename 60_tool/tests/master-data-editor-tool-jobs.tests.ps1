#requires -Version 7.0
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

function Assert-JobTest([bool]$Condition, [string]$Message) {
    if (!$Condition) { throw $Message }
}

function Write-TestJson($Value, [string]$Path) {
    $Value | ConvertTo-Json -Depth 20 | Set-Content -LiteralPath $Path -Encoding utf8
}

function New-TestJob($Options, [string]$Fingerprint) {
    $id = [Guid]::NewGuid().ToString('D')
    $name = if ($Fingerprint) { $id } else { "plan-$id" }
    $directory = Join-Path $jobRoot $name
    $null = New-Item -ItemType Directory -Path $directory
    Write-TestJson @{options=$Options;fingerprint=$Fingerprint} (Join-Path $directory 'request.json')
    if ($Fingerprint) {
        Write-TestJson @{id=$id;toolId=$Options.toolId;status='starting';startedAtUtc=[DateTimeOffset]::UtcNow.ToString('o')} (Join-Path $directory 'state.json')
    }
    return $directory
}

function Invoke-TestRequest($Options, [string]$Mode, [string]$ResultFile) {
    $job = New-TestJob $Options
    & $windowsPowerShell -NoProfile -NonInteractive -ExecutionPolicy Bypass -File $bootstrap $adapter $Mode $job $workspace
    if ($LASTEXITCODE -ne 0) {
        $errorPath = Join-Path $job 'error.json'
        if (Test-Path -LiteralPath $errorPath) { throw (Get-Content -Raw -Encoding UTF8 -LiteralPath $errorPath) }
        throw "Plan failed with exit code $LASTEXITCODE"
    }
    return Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $job $ResultFile) | ConvertFrom-Json
}

function Invoke-TestPlan($Options) {
    Invoke-TestRequest $Options Plan 'plan.json'
}

function Get-TestMaintenanceOptions {
    Invoke-TestRequest $null MaintenanceOptions 'maintenance-options.json'
}

function Start-TestWorker([string]$Job) {
    $launch = [Diagnostics.ProcessStartInfo]::new($windowsPowerShell)
    $launch.CreateNoWindow = $true
    $launch.UseShellExecute = $false
    foreach ($argument in @('-NoProfile','-NonInteractive','-ExecutionPolicy','Bypass','-File',$bootstrap,$adapter,'Run',$Job,$workspace)) {
        $launch.ArgumentList.Add($argument)
    }
    $process = [Diagnostics.Process]::Start($launch)
    $workers.Add($process)
    return $process
}

function Read-TestState([string]$Job) {
    $stream = [IO.File]::Open((Join-Path $Job 'state.json'), 'Open', 'Read', 'ReadWrite,Delete')
    $reader = [IO.StreamReader]::new($stream)
    try { return $reader.ReadToEnd() | ConvertFrom-Json }
    finally { $reader.Dispose() }
}

function Read-TestLog([string]$Job) {
    $path = Join-Path $Job 'log.jsonl'
    if (!(Test-Path -LiteralPath $path)) { return }
    $stream = [IO.File]::Open($path, 'Open', 'Read', 'ReadWrite')
    $reader = [IO.StreamReader]::new($stream)
    try { $lines = $reader.ReadToEnd().Split("`n") }
    finally { $reader.Dispose() }
    for ($index = 0; $index -lt $lines.Count - 1; $index++) {
        $lines[$index] | ConvertFrom-Json
    }
}

function Wait-TestPrompt([string]$Job, [Diagnostics.Process]$Process) {
    $deadline = [DateTime]::UtcNow.AddSeconds(20)
    do {
        Start-Sleep -Milliseconds 100
        $state = Read-TestState $Job
    } until ($state.status -eq 'waitingForInput' -or $Process.HasExited -or [DateTime]::UtcNow -gt $deadline)
    if ($state.status -ne 'waitingForInput') {
        $logPath = Join-Path $Job 'log.jsonl'
        if (Test-Path -LiteralPath $logPath) { Get-Content -Encoding UTF8 -LiteralPath $logPath | Write-Host }
        throw "Expected durable confirmation for tool $($state.toolId), got $($state.status)."
    }
    return $state.prompt
}

$source = Split-Path -Parent $PSScriptRoot
$workspace = Join-Path ([IO.Path]::GetTempPath()) "Astral tool ジョブ $([Guid]::NewGuid().ToString('D'))"
$jobRoot = Join-Path $workspace '60_tool/05-master-data-editor/.cache/tool-jobs'
$testTool = Join-Path $workspace '60_tool'
$adapter = Join-Path $source '05-master-data-editor/Invoke-EditorToolJob.ps1'
$bootstrap = Join-Path $testTool 'invoke-powershell7.ps1'
$windowsPowerShell = Join-Path ([Environment]::SystemDirectory) 'WindowsPowerShell/v1.0/powershell.exe'
$oldProgramData = $env:ProgramData
$oldKey = $env:ASTRAL_JOB_TEST_API_KEY
$oldPath = $env:PATH
$workers = [Collections.Generic.List[Diagnostics.Process]]::new()
try {
    foreach ($folder in @($jobRoot, (Join-Path $testTool '12-build-network-plugins'), (Join-Path $workspace '40_filebase'),
        (Join-Path $workspace 'source-filebase'), (Join-Path $workspace '10_plugin/AstralRecordLobby'),
        (Join-Path $workspace 'fixture-program-data'), (Join-Path $workspace 'dev/plugins'),
        (Join-Path $workspace 'channel/plugins'), (Join-Path $workspace 'alternate/plugins'),
        (Join-Path $workspace '10_plugin/AstralArchitect'),
        (Join-Path $workspace 'fixture-bin'))) {
        $null = New-Item -ItemType Directory -Path $folder -Force
    }
    foreach ($folder in @('01-deploy-debug','09-astralarchitect-build-deploy','16-maintenance','control-gate')) {
        $null = New-Item -ItemType Directory -Path (Join-Path $testTool $folder)
        Get-ChildItem -LiteralPath (Join-Path $source $folder) -File |
            Where-Object Extension -in @('.ps1','.psm1','.json') |
            Where-Object Name -notmatch '\.local\.' |
            ForEach-Object { Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $testTool $folder) }
    }
    Copy-Item -LiteralPath (Join-Path $source 'invoke-powershell7.ps1') -Destination $bootstrap
    Write-TestJson @{executablePath=(Get-Process -Id $PID).Path} (Join-Path $testTool 'powershell7.local.json')

    $minestomTool = Join-Path $testTool '19-minestom-dev2-deploy'
    $targetTools = Join-Path $workspace 'dev/tools'
    $fixtureMaven = Join-Path $targetTools 'maven/bin'
    $fixtureJdk = Join-Path $targetTools 'jdk25'
    $minestomProject = Join-Path $workspace '05_minestom'
    $null = New-Item -ItemType Directory -Force -Path $minestomTool, $fixtureMaven, (Join-Path $fixtureJdk 'bin'), $minestomProject
    Copy-Item -LiteralPath (Join-Path $source '19-minestom-dev2-deploy/MinestomDeployment.psm1') -Destination $minestomTool
    $deployFixture = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $source '19-minestom-dev2-deploy/Deploy-MinestomDev2.ps1')
    $realTarget = '$target = ''C:\server\AstralRecord-Dev\99_Dev'''
    Assert-JobTest ($deployFixture.Contains($realTarget)) 'The deployment fixture must replace the real Dev2 target.'
    $deployFixture = $deployFixture.Replace($realTarget, '$target = Join-Path $repo ''dev''')
    $realMutex = 'Global\AstralRecord.Minestom.Dev2.Deployment'
    Assert-JobTest ($deployFixture.Contains($realMutex)) 'The deployment fixture must replace the real Dev2 mutex.'
    $deployFixture = $deployFixture.Replace($realMutex, "Local\AstralRecord.ToolJobTest.$([Guid]::NewGuid())")
    Set-Content -LiteralPath (Join-Path $minestomTool 'Deploy-MinestomDev2.ps1') -Encoding UTF8 -Value $deployFixture
    Set-Content -LiteralPath (Join-Path $minestomProject 'pom.xml') -Encoding UTF8 -Value '<project/>'
    Set-Content -LiteralPath (Join-Path $fixtureJdk 'release') -Encoding ascii -Value 'JAVA_VERSION="25"'
    $null = New-Item -ItemType File -Path (Join-Path $fixtureJdk 'bin/javac.exe')
    @'
@echo off
"%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe" -NoProfile -NonInteractive -ExecutionPolicy Bypass -File "%~dp0maven-output.ps1" "%~dp0..\..\..\..\05_minestom\maven-verify.log" || exit /b 90
echo Fixture Maven launcher output 1>&2
exit /b 3
'@ | Set-Content -LiteralPath (Join-Path $fixtureMaven 'mvn.cmd') -Encoding ascii
    @'
param([string]$LogPath)
$ErrorActionPreference = 'Stop'
$stream = [IO.File]::Open($LogPath, 'Open', 'Write', 'ReadWrite')
try {
    $part = [IO.File]::ReadAllBytes((Join-Path $PSScriptRoot 'maven-first.bin'))
    $stream.Write($part, 0, $part.Length)
    $stream.Flush()
    $release = Join-Path $PSScriptRoot 'release-maven'
    $deadline = [DateTime]::UtcNow.AddSeconds(30)
    while (!(Test-Path -LiteralPath $release) -and [DateTime]::UtcNow -lt $deadline) {
        Start-Sleep -Milliseconds 50
    }
    if (!(Test-Path -LiteralPath $release)) { throw 'Timed out waiting for the live log check.' }
    $part = [IO.File]::ReadAllBytes((Join-Path $PSScriptRoot 'maven-last.bin'))
    $stream.Write($part, 0, $part.Length)
} finally { $stream.Dispose() }
'@ | Set-Content -LiteralPath (Join-Path $fixtureMaven 'maven-output.ps1') -Encoding ascii

    $mavenOptions = @{toolId='minestom';minestomUpdateMode='BuildOnly'}
    $mavenPlan = Invoke-TestPlan $mavenOptions
    $mavenInitial = '[INFO] ビルドを開始しました'
    $mavenRelease = Join-Path $fixtureMaven 'release-maven'
    foreach ($mavenDetails in @('[ERROR] 日本語のコンパイル失敗', '[ERROR] 日本語のテスト失敗')) {
        if (Test-Path -LiteralPath $mavenRelease) { Remove-Item -LiteralPath $mavenRelease }
        $mavenBytes = [Text.Encoding]::UTF8.GetBytes("$mavenInitial`r`n$mavenDetails")
        # Leave the last byte of the first Japanese character in the second write.
        $split = [Text.Encoding]::UTF8.GetByteCount("$mavenInitial`r`n[ERROR] 日") - 1
        [IO.File]::WriteAllBytes((Join-Path $fixtureMaven 'maven-first.bin'), $mavenBytes[0..($split - 1)])
        [IO.File]::WriteAllBytes((Join-Path $fixtureMaven 'maven-last.bin'), $mavenBytes[$split..($mavenBytes.Length - 1)])
        $mavenJob = New-TestJob $mavenOptions $mavenPlan.fingerprint
        $mavenWorker = Start-TestWorker $mavenJob
        try {
            $deadline = [DateTime]::UtcNow.AddSeconds(15)
            do {
                $visible = @(Read-TestLog $mavenJob | ForEach-Object text)
                if ($mavenInitial -cin $visible) { break }
                Start-Sleep -Milliseconds 50
            } until ($mavenWorker.HasExited -or [DateTime]::UtcNow -ge $deadline)
            Assert-JobTest (!$mavenWorker.HasExited -and (Read-TestState $mavenJob).status -ceq 'running') 'The worker must still be running during the live log check.'
            Assert-JobTest ($mavenInitial -cin $visible) 'The initial Maven line must appear in the editor log before Maven exits.'
            Assert-JobTest (@($visible -cmatch '^\[ERROR\]').Count -eq 0) 'A partial Maven line must not appear before it is complete.'
        } finally { [IO.File]::WriteAllText($mavenRelease, '') }
        Assert-JobTest ($mavenWorker.WaitForExit(20000) -and $mavenWorker.ExitCode -eq 1) 'The editor worker must fail when Maven fails.'
        $mavenState = Read-TestState $mavenJob
        $mavenLog = @(Read-TestLog $mavenJob)
        Assert-JobTest ($mavenState.status -eq 'failed' -and $mavenState.exitCode -eq 1) 'The durable status must capture Maven failure.'
        Assert-JobTest ($mavenLog[-1].stream -eq 'error' -and $mavenLog[-1].text.Contains('終了コード 3')) 'The failure summary must preserve the Maven exit code.'
        $mavenLines = @($mavenLog.text | Where-Object { $_ -cmatch '^\[(INFO|ERROR)\] ' })
        Assert-JobTest (($mavenLines -join "`n") -ceq "$mavenInitial`n$mavenDetails") 'The run must contain each current Maven line once in UTF-8.'
        Assert-JobTest (@($mavenLog.text -clike '*Fixture Maven launcher output*').Count -eq 1) 'The run must include the Maven launcher output once.'
    }
    $env:ProgramData = Join-Path $workspace 'fixture-program-data'
    $env:ASTRAL_JOB_TEST_API_KEY = 'secret-fixture-api-key'
    $tool05 = Join-Path $testTool '05-deploy-api-resourcepack'
    $null = New-Item -ItemType Directory -Path $tool05
    $config05 = Join-Path $tool05 'fixture.json'
    $api05 = Join-Path $workspace 'fixture-api'
    $marker05 = Join-Path $tool05 'deploy-started'
    $dependency05 = Join-Path $tool05 'fixture-dependency.ps1'
    $null = New-Item -ItemType Directory -Path $api05
    Write-TestJson @{name='api'} $config05
    Write-TestJson @{apiKey='fixture-deployment-secret'} (Join-Path $api05 'appsettings.json')
    Write-TestJson @{ConnectionString='fixture-migration-secret'} (Join-Path $tool05 'migration.json')
    Set-Content -LiteralPath $dependency05 -Value '# original dependency'
    @'
param([switch]$Plan, [string]$ConfigPath)
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$api = Join-Path $root 'fixture-api'
if ($Plan) {
    return @{
        ConfigPath=(Join-Path $PSScriptRoot 'fixture.json')
        ProjectPath=(Join-Path $root 'API.csproj')
        BuildOutputPath=(Join-Path $root 'api-publish')
        DeployPath=$api
        ResourcePackPaths=@((Join-Path $root 'java-pack'), (Join-Path $root 'bedrock-pack'))
        AffectedRuntimeServerIds=@()
        ScriptFiles=@((Join-Path $PSScriptRoot 'fixture-dependency.ps1'))
        SettingsFiles=@((Join-Path $PSScriptRoot 'migration.json'))
    }
}
if ($ConfigPath -cne (Join-Path $PSScriptRoot 'fixture.json')) {
    throw 'The worker must pass the exact configuration from the confirmed 05 plan.'
}
$settings = Get-Content -Raw -LiteralPath (Join-Path $api 'appsettings.json') | ConvertFrom-Json
Write-Output "Fixture deployment output: $($settings.apiKey)"
$migration = Get-Content -Raw -LiteralPath (Join-Path $PSScriptRoot 'migration.json') | ConvertFrom-Json
Write-Output "Fixture migration output: $($migration.ConnectionString)"
New-Item -ItemType File -Path (Join-Path $PSScriptRoot 'deploy-started') | Out-Null
'@ | Set-Content -LiteralPath (Join-Path $tool05 'Deploy-ApiResourcePack.ps1') -Encoding utf8

    $options05 = @{toolId='05'}
    $plan05 = Invoke-TestPlan $options05
    Assert-JobTest ($plan05.canRun -and $plan05.configurationPath -eq $config05 -and $plan05.paths[1].destination -eq $api05) '05 must preview the configured API deployment.'
    Assert-JobTest ($plan05.paths.Count -eq 4 -and $plan05.paths[2].destination -eq (Join-Path $api05 'resource-packs')) '05 must preview both resource packs.'
    Assert-JobTest ('deploy' -in $plan05.confirmations.id -and !(Test-Path -LiteralPath $marker05)) '05 must request confirmation without deploying during planning.'
    Set-Content -LiteralPath $dependency05 -Value '# changed dependency'
    $stale05 = New-TestJob $options05 $plan05.fingerprint
    $worker05 = Start-TestWorker $stale05
    Assert-JobTest ($worker05.WaitForExit(20000) -and $worker05.ExitCode -eq 1 -and !(Test-Path -LiteralPath $marker05)) '05 must refuse execution when a dependency changed after confirmation.'
    $plan05 = Invoke-TestPlan $options05
    $job05 = New-TestJob $options05 $plan05.fingerprint
    $worker05 = Start-TestWorker $job05
    Assert-JobTest ($worker05.WaitForExit(20000) -and $worker05.ExitCode -eq 0 -and (Test-Path -LiteralPath $marker05)) '05 must invoke the deployment entry point after checking the plan.'
    Assert-JobTest ((Read-TestState $job05).status -ceq 'succeeded') '05 completion must be saved in job history.'
    $logs05 = @(Read-TestLog $job05).text -join "`n"
    Assert-JobTest ($logs05.Contains('Fixture deployment output: [伏字]') -and !$logs05.Contains('fixture-deployment-secret')) '05 output must reach the editor log with secrets masked.'
    Assert-JobTest ($logs05.Contains('Fixture migration output: [伏字]') -and !$logs05.Contains('fixture-migration-secret')) '05 must also mask migration configuration secrets.'

    $tool06 = Join-Path $testTool '06-deploy-web'
    $config06 = Join-Path $tool06 'fixture.json'
    $web06 = Join-Path $workspace 'fixture-web'
    $marker06 = Join-Path $tool06 'deploy-started'
    $buildOutput06 = Join-Path $workspace 'web-publish'
    $null = New-Item -ItemType Directory -Path $tool06, $web06
    Write-TestJson @{web='fixture'} $config06
    Write-TestJson @{apiKey='fixture-web-secret'} (Join-Path $web06 'appsettings.json')
    @'
param([switch]$Plan, [switch]$BuildOnly, [string]$ConfigPath)
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$web = Join-Path $root 'fixture-web'
$config = Join-Path $PSScriptRoot 'fixture.json'
$output = Join-Path $root 'web-publish'
$settings = Join-Path $web 'appsettings.json'
if ($Plan) {
    return [pscustomobject]@{
        ConfigPath=$config
        ProjectPath=(Join-Path $root 'Web.csproj')
        BuildOutputPath=$output
        DeployPath=$(if (!$BuildOnly) { $web })
        ScriptFiles=@($PSCommandPath)
        SettingsFiles=@($config; if (!$BuildOnly) { $settings })
    }
}
if ($ConfigPath -cne $config) { throw '06 must use the confirmed configuration.' }
$null = New-Item -ItemType Directory -Path $output -Force
if (!$BuildOnly) {
    $content = Get-Content -Raw -LiteralPath $settings | ConvertFrom-Json
    Write-Output "Fixture Web deployment: $($content.apiKey)"
    $null = New-Item -ItemType File -Path (Join-Path $PSScriptRoot 'deploy-started')
}
'@ | Set-Content -LiteralPath (Join-Path $tool06 'Deploy-Web.ps1') -Encoding utf8

    $options06Build = @{toolId='06';webMode='BuildOnly'}
    $options06Deploy = @{toolId='06';webMode='Deploy'}
    $plan06Build = Invoke-TestPlan $options06Build
    $plan06Deploy = Invoke-TestPlan $options06Deploy
    Assert-JobTest ($plan06Build.canRun -and @($plan06Build.paths).Count -eq 1 -and $plan06Build.paths[0].destination -eq $buildOutput06) '06 build-only must show only the local artifact destination.'
    Assert-JobTest ($plan06Deploy.canRun -and $plan06Deploy.configurationPath -eq $config06 -and $plan06Deploy.paths[1].destination -eq $web06) '06 deploy must show the configured Web site.'
    Assert-JobTest ('deploy' -in $plan06Deploy.confirmations.id -and !(Test-Path -LiteralPath $buildOutput06)) '06 planning must require deployment confirmation without starting the build.'

    $build06Job = New-TestJob $options06Build $plan06Build.fingerprint
    $build06 = Start-TestWorker $build06Job
    Assert-JobTest ($build06.WaitForExit(20000) -and $build06.ExitCode -eq 0 -and (Test-Path -LiteralPath $buildOutput06) -and !(Test-Path -LiteralPath $marker06)) '06 must pass BuildOnly to the Web entry point.'
    Write-TestJson @{apiKey='fixture-web-secret';changed=$true} (Join-Path $web06 'appsettings.json')
    $stale06Job = New-TestJob $options06Deploy $plan06Deploy.fingerprint
    $stale06 = Start-TestWorker $stale06Job
    Assert-JobTest ($stale06.WaitForExit(20000) -and $stale06.ExitCode -eq 1 -and !(Test-Path -LiteralPath $marker06)) '06 must refuse a deployment after its settings changed.'

    $plan06Deploy = Invoke-TestPlan $options06Deploy
    $job06 = New-TestJob $options06Deploy $plan06Deploy.fingerprint
    $worker06 = Start-TestWorker $job06
    Assert-JobTest ($worker06.WaitForExit(20000) -and $worker06.ExitCode -eq 0 -and (Test-Path -LiteralPath $marker06)) '06 must invoke Web deployment with the confirmed settings.'
    Assert-JobTest ((Read-TestState $job06).status -ceq 'succeeded') '06 completion must appear in job history.'
    $log06 = @(Read-TestLog $job06).text -join "`n"
    Assert-JobTest ($log06.Contains('Fixture Web deployment: [伏字]') -and !$log06.Contains('fixture-web-secret')) '06 must mask deployment secrets in the job log.'

    $config = Join-Path $testTool '01-deploy-debug/deploy-debug.local.json'
    $dev = Join-Path $workspace 'dev'
    $channel = Join-Path $workspace 'channel'
    $architectDir = Join-Path $workspace '10_plugin/AstralArchitect'
    $architectDist = Join-Path $architectDir 'dist'
    $architectJar = Join-Path $dev 'plugins/AstralArchitect.jar'
    $architectLocal = Join-Path $testTool '09-astralarchitect-build-deploy/astralarchitect-deploy.local.json'
    $fixtureBin = Join-Path $workspace 'fixture-bin'
    $env:PATH = "$fixtureBin;$oldPath"
    Set-Content -LiteralPath (Join-Path $architectDir 'pom.xml') -Value '<project/>'
    $architectResources = Join-Path $architectDir 'src/main/resources'
    $null = New-Item -ItemType Directory -Path $architectResources -Force
    $architectDescriptor = Join-Path $architectResources 'plugin.yml'
    Set-Content -LiteralPath $architectDescriptor -Value "api-version: '1.21'"
    $architectFixture = Join-Path $architectDir 'fixture.zip'
    Compress-Archive -LiteralPath $architectDescriptor -DestinationPath $architectFixture
    @'
@echo off
if not "%*"=="clean package" exit /b 42
if not exist dist mkdir dist
copy /Y fixture.zip dist\AstralArchitect-test.jar >nul
exit /b %ERRORLEVEL%
'@ | Set-Content -LiteralPath (Join-Path $fixtureBin 'mvn.cmd') -Encoding ascii

    $options09Build = @{toolId='09';architectMode='BuildOnly'}
    $options09Deploy = @{toolId='09';architectMode='Deploy'}
    Write-TestJson @{pluginsDirectory='relative/plugins'} $architectLocal
    $plan09Build = Invoke-TestPlan $options09Build
    Assert-JobTest ($plan09Build.canRun -and !$plan09Build.configurationPath -and $plan09Build.paths.Count -eq 1) '09 build-only must ignore invalid deployment settings.'
    Assert-JobTest (!(Test-Path -LiteralPath $architectDist)) '09 preview must not start the build or create its output directory.'
    $blocked09 = New-TestJob $options09Deploy
    & $windowsPowerShell -NoProfile -NonInteractive -ExecutionPolicy Bypass -File $bootstrap $adapter Plan $blocked09 $workspace
    $blocked09Error = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $blocked09 'error.json')
    Assert-JobTest ($LASTEXITCODE -ne 0 -and $blocked09Error.Contains('absolute drive or UNC path')) '09 must reject invalid deployment paths in the preview.'

    $build09Job = New-TestJob $options09Build $plan09Build.fingerprint
    $build09 = Start-TestWorker $build09Job
    Assert-JobTest ($build09.WaitForExit(20000) -and $build09.ExitCode -eq 0) "09 build-only should run the existing build. $(Get-Content -Raw -LiteralPath (Join-Path $build09Job 'log.jsonl') -ErrorAction SilentlyContinue)"
    Assert-JobTest ((Test-Path -LiteralPath (Join-Path $architectDist 'AstralArchitect-test.jar')) -and !(Test-Path -LiteralPath $architectJar)) '09 build-only must produce only a local artifact.'
    Write-TestJson @{pluginsDirectory=(Join-Path $dev 'plugins')} $architectLocal
    $plan09Deploy = Invoke-TestPlan $options09Deploy
    Assert-JobTest ($plan09Deploy.configurationPath -eq $architectLocal -and $plan09Deploy.paths[1].destination -eq $architectJar) '09 deployment preview must show the actual configured local destination.'
    Assert-JobTest ('deploy' -in $plan09Deploy.confirmations.id -and !(Test-Path -LiteralPath $architectJar)) '09 deployment preview must request confirmation without copying anything.'

    Write-TestJson @{pluginsDirectory=(Join-Path $channel 'plugins')} $architectLocal
    $stale09Job = New-TestJob $options09Deploy $plan09Deploy.fingerprint
    $stale09 = Start-TestWorker $stale09Job
    Assert-JobTest ($stale09.WaitForExit(10000) -and $stale09.ExitCode -eq 1) '09 deployment must reject a plan after its destination changed.'
    $stale09Log = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $stale09Job 'log.jsonl')
    Assert-JobTest ($stale09Log.Contains('変わりました') -and !(Test-Path -LiteralPath (Join-Path $channel 'plugins/AstralArchitect.jar'))) 'A stale deployment must not write to the changed destination.'
    Write-TestJson @{pluginsDirectory=(Join-Path $dev 'plugins')} $architectLocal
    $deploy09Job = New-TestJob $options09Deploy $plan09Deploy.fingerprint
    $deploy09 = Start-TestWorker $deploy09Job
    Assert-JobTest ($deploy09.WaitForExit(20000) -and $deploy09.ExitCode -eq 0) "09 build and deploy should complete. $(Get-Content -Raw -LiteralPath (Join-Path $deploy09Job 'log.jsonl') -ErrorAction SilentlyContinue)"
    Assert-JobTest ((Get-FileHash -LiteralPath $architectJar).Hash -ceq (Get-FileHash -LiteralPath $architectFixture).Hash) '09 must publish AstralArchitect.jar at the confirmed destination.'

    $migration = @{enabled=$true;baseUrl='https://localhost:1';apiKeyEnvironmentVariable='ASTRAL_JOB_TEST_API_KEY';
        migrationKeyEnvironmentVariable='ASTRAL_JOB_TEST_MIGRATION_KEY';serverIds=@('Dev')}
    $deploy = @{
        plugin=@{enabled=$false;deployPath=(Join-Path $dev 'plugins')}
        api=@{enabled=$false};web=@{enabled=$false}
        fileDatabase=@{enabled=$true;sourcePath=(Join-Path $workspace 'source-filebase');deployPath=(Join-Path $dev 'filebase')}
        devWorkflow=@{seedMasterData=$true;migration=$migration}
    }
    Write-TestJson $deploy $config

    $plan03 = Invoke-TestPlan @{toolId='03';recovery='Auto'}
    Assert-JobTest ($plan03.canRun -and $plan03.workspaceMismatch) '03 must disclose the effective source mismatch.'
    Assert-JobTest ($plan03.paths[0].source -eq $deploy.fileDatabase.sourcePath) '03 must show the configured source.'
    Assert-JobTest (($plan03.summary -join ' ').Contains((Join-Path $testTool '03-master-data-reload/runs'))) 'An omitted runRoot must resolve to the 03 output directory.'
    Assert-JobTest ('workspaceMismatch' -in $plan03.confirmations.id) '03 must require a separate mismatch confirmation.'
    $plan01 = Invoke-TestPlan @{toolId='01';pluginTestMode='All';recovery='Auto'}
    Assert-JobTest ($plan01.canRun -and $plan01.paths[0].destination -eq $deploy.fileDatabase.deployPath) '01 plan should use its actual destination.'
    Assert-JobTest (($plan01.summary -join ' ').Contains((Join-Path $testTool '01-deploy-debug/runs'))) '01 and 03 must use separate output directories.'
    $deploy.plugin = @{
        enabled=$true;deployPath=(Join-Path $dev 'plugins');projectPath=(Join-Path $workspace 'missing-plugin')
        buildOutputPath=(Join-Path $workspace 'missing-plugin/dist');artifactPattern='AstralRecord-*.jar'
    }
    Write-TestJson $deploy $config
    $blocked01 = Invoke-TestPlan @{toolId='01';pluginTestMode='All';recovery='Auto'}
    Assert-JobTest (!$blocked01.canRun -and ($blocked01.warnings -join '').Contains('pom.xml')) '01 must fail preflight before Dev can stop for an absent build project.'
    $deploy.plugin.enabled = $false
    $deploy.fileDatabase.sourcePath = Join-Path $workspace 'missing-filebase'
    Write-TestJson $deploy $config
    $blocked03 = Invoke-TestPlan @{toolId='03';recovery='Auto'}
    Assert-JobTest (!$blocked03.canRun -and $blocked03.warnings.Count -ge 1) 'A missing source must prevent execution.'
    Assert-JobTest (!(Test-Path -LiteralPath $deploy.fileDatabase.deployPath)) '01/03 plans must not copy master files.'

    Set-Content -LiteralPath (Join-Path $dev 'plugins/Fixture.jar') -Value 'fixture'
    $networkOutput = Join-Path $testTool '12-build-network-plugins/output'
    New-Item -ItemType Directory -Path $networkOutput | Out-Null
    $lobbyJar = Join-Path $networkOutput 'AstralRecordLobby.jar'
    Set-Content -LiteralPath $lobbyJar -Value 'fixture'
    $maintenance = @{
        schemaVersion=1;workflow=@{seedMasterData=$false};migration=$migration
        servers=@(@{id='Dev';enabled=$true;rootPath=$dev},@{id='Channel';enabled=$true;rootPath=$channel},
            @{id='Alternate';enabled=$true;rootPath=(Join-Path $workspace 'alternate')})
        distributions=@(@{enabled=$true;kind='Jar';source='Dev';relativePath='plugins/Fixture.jar';targets=@('Channel','Alternate')})
        networkPlugins=@{destinations=@(@{artifact='AstralRecordLobby.jar';deployDirectory=(Join-Path $channel 'plugins')})}
    }
    $maintenancePath = Join-Path $testTool '16-maintenance/maintenance.local.json'
    Write-TestJson $maintenance $maintenancePath
    $plan16 = Invoke-TestPlan @{toolId='16';worldCopy='Skip';networkPlugins='Include';recovery='Auto'}
    Assert-JobTest ($plan16.canRun -and $plan16.paths[0].destination -eq (Join-Path $channel 'plugins/Fixture.jar')) '16 preview must use existing selection and distribution paths.'
    Assert-JobTest ($lobbyJar -in $plan16.paths.source) '16 must use the default network output when sourceDirectory is omitted.'
    Assert-JobTest (($plan16.summary -join ' ').Contains((Join-Path $testTool '16-maintenance/runs'))) 'An omitted runRoot must resolve to the 16 output directory.'
    Assert-JobTest (!(Test-Path -LiteralPath (Join-Path $channel 'plugins/Fixture.jar'))) '16 plan must not copy the artifact.'

    $maintenance.distributions += @{enabled=$true;kind='Jar';source='Dev';relativePath='plugins/Missing.jar';targets=@('Channel')}
    Write-TestJson $maintenance $maintenancePath
    $maintenanceOptions = Get-TestMaintenanceOptions
    Assert-JobTest ($maintenanceOptions.options.Count -eq 4 -and $maintenanceOptions.options.id -ccontains 'n1') 'The catalog must list each target and network JAR without checking that all sources exist.'
    Assert-JobTest ($maintenanceOptions.configurationDigest -ceq (Get-FileHash -LiteralPath $maintenancePath).Hash) 'The catalog digest must identify its exact configuration.'
    $options16 = @{toolId='16';distributionSelection=@('d1-t2');distributionConfigurationDigest=$maintenanceOptions.configurationDigest;recovery='Auto'}
    $detailedPlan = Invoke-TestPlan $options16
    Assert-JobTest ($detailedPlan.canRun -and $detailedPlan.paths.Count -eq 1 -and
        $detailedPlan.paths[0].destination -eq (Join-Path $workspace 'alternate/plugins/Fixture.jar')) 'Detailed planning must include exactly the selected server and tolerate unselected missing files.'
    $networkOnlyPlan = Invoke-TestPlan @{toolId='16';distributionSelection=@('n1');distributionConfigurationDigest=$maintenanceOptions.configurationDigest;recovery='Auto'}
    Assert-JobTest ($networkOnlyPlan.canRun -and $networkOnlyPlan.paths.Count -eq 1 -and
        $networkOnlyPlan.paths[0].destination -eq (Join-Path $channel 'plugins/AstralRecordLobby.jar') -and
        ($networkOnlyPlan.summary -join ' ').Contains('チャンネルの起動確認とパッチ公開は行いません') -and
        !($networkOnlyPlan.summary -join ' ').Contains('公開先 API:') -and
        !($networkOnlyPlan.summary -join ' ').Contains('Dev')) 'Network-only planning must omit Dev and API publication from its scope and summary.'
    $maintenance.migration.enabled = $false
    Write-TestJson $maintenance $maintenancePath
    $disabledMigOptions = Get-TestMaintenanceOptions
    $disabledMigNetworkPlan = Invoke-TestPlan @{toolId='16';distributionSelection=@('n1');distributionConfigurationDigest=$disabledMigOptions.configurationDigest;recovery='Auto'}
    Assert-JobTest ($disabledMigNetworkPlan.canRun) 'Network-only planning must succeed even when migration is disabled.'
    $maintenance.migration.enabled = $true
    Write-TestJson $maintenance $maintenancePath
    $maintenanceOptions = Get-TestMaintenanceOptions
    $options16 = @{toolId='16';distributionSelection=@('d1-t2');distributionConfigurationDigest=$maintenanceOptions.configurationDigest;recovery='Auto'}
    try {
        $staleOptions = $options16.Clone()
        $staleOptions.distributionConfigurationDigest = '0' * 64
        $null = Invoke-TestPlan $staleOptions
        throw 'Stale catalog accepted.'
    } catch {
        Assert-JobTest ($_.Exception.Message.Contains('候補取得後に配布設定が変わりました')) 'The worker must reject stale catalog IDs before planning.'
    }

    $runName = 'run-20261123T000000Z-0123456789abcdef0123456789abcdef'
    $runRoot = Join-Path $testTool '16-maintenance/runs'
    $pendingRun = Join-Path $runRoot $runName
    $null = New-Item -ItemType Directory -Path $pendingRun -Force
    Write-TestJson @{status='WaitingForStartup';relativeRunDirectory=$runName} (Join-Path $runRoot 'active-run.json')
    Write-TestJson @{schemaVersion=2;worldCopy='Skip';networkPlugins='Skip';configurationDigest=$maintenanceOptions.configurationDigest;
        distributionIds=@('d1-t2')} (Join-Path $pendingRun 'deployment-selection.json')
    $resumeOptions = Get-TestMaintenanceOptions
    Assert-JobTest ($resumeOptions.savedSelection.Count -eq 1 -and $resumeOptions.savedSelection[0] -ceq 'd1-t2') 'The catalog must expose the saved selection for an unfinished run.'
    $differentSelection = $options16.Clone()
    $differentSelection.distributionSelection = @('n1')
    $blocked16 = Invoke-TestPlan $differentSelection
    Assert-JobTest (!$blocked16.canRun -and ($blocked16.warnings -join ' ').Contains('前回の選択を適用')) 'The editor must not start a plan with a different selection from the unfinished run.'
    Assert-JobTest ((Invoke-TestPlan $options16).canRun) 'The editor must allow the saved targets even when the original CLI run skipped whole groups.'

    Set-Content -LiteralPath (Join-Path $workspace '10_plugin/AstralRecordLobby/pom.xml') -Value '<project/>'
    $fakeBuild = Join-Path $testTool '12-build-network-plugins/build-network-plugins.ps1'
    @'
param([string]$Target,[switch]$SkipTests)
Write-Host "開始 $Target $SkipTests $env:ASTRAL_JOB_TEST_API_KEY"
'スルーパス' | Out-Host
$answer = Read-Host '1: 外部状態を確認済みとして記録を保全し新規実行 / 2: 中止（既定）'
if ($answer -cne '1') { exit 2 }
exit 7
'@ | Set-Content -LiteralPath $fakeBuild -Encoding utf8
    $options12 = @{toolId='12';networkTarget='Lobby';skipTests=$true}
    $plan12 = Invoke-TestPlan $options12
    Assert-JobTest ($plan12.canRun -and $plan12.paths.Count -eq 1 -and $plan12.paths[0].destination.EndsWith('AstralRecordLobby.jar')) '12 should plan only the selected artifact.'
    $job = New-TestJob $options12 $plan12.fingerprint
    $worker = Start-TestWorker $job
    $prompt = Wait-TestPrompt $job $worker
    Assert-JobTest ($prompt.choices.value -contains '1') 'Only predefined values can be confirmed.'

    $fakeMaintenance = Join-Path $testTool '16-maintenance/maintenance.ps1'
    @'
param($Phase, $ConfigPath, $DistributionSelection, $DistributionConfigurationDigest, [switch]$ServersStopped, [switch]$AdmissionClosed)
if ($DistributionSelection -cne 'd1-t2' -or $DistributionConfigurationDigest -cne (Get-FileHash -LiteralPath $ConfigPath).Hash) { exit 9 }
if ($Phase -eq 'Plan') { exit 0 }
Write-Host 'Fixture maintenance'
$answer = Read-Host 'Confirm fixture deployment. Type DEPLOY to continue'
if ($answer -cne 'DEPLOY') { exit 2 }
exit 0
'@ | Set-Content -LiteralPath $fakeMaintenance -Encoding utf8
    $fakePlan16 = Invoke-TestPlan $options16
    $job16 = New-TestJob $options16 $fakePlan16.fingerprint
    $worker16 = Start-TestWorker $job16
    $prompt16 = Wait-TestPrompt $job16 $worker16
    Assert-JobTest ($prompt16.id -ne $prompt.id) 'Parallel jobs have separate prompts.'

    $duplicateJob = New-TestJob $options12 $plan12.fingerprint
    $duplicate = Start-TestWorker $duplicateJob
    Assert-JobTest ($duplicate.WaitForExit(10000) -and $duplicate.ExitCode -eq 1) 'A second worker for the same tool must be rejected.'
    $duplicateLog = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $duplicateJob 'log.jsonl')
    Assert-JobTest ($duplicateLog.Contains('12 は実行中') -and !$duplicateLog.Contains('開始 Lobby')) 'The duplicate guard must run before the build script.'

    Write-TestJson @{promptId=$prompt16.id;value='DEPLOY'} (Join-Path $job16 "input-$($prompt16.id).json")
    Assert-JobTest ($worker16.WaitForExit(10000) -and $worker16.ExitCode -eq 0) 'Maintenance can finish while the build waits.'
    Assert-JobTest ((Read-TestState $job).prompt.id -eq $prompt.id) 'Answering a prompt must not affect the other run.'

    Write-TestJson @{promptId=$prompt.id;value='1'} (Join-Path $job "input-$($prompt.id).json")
    Assert-JobTest ($worker.WaitForExit(10000) -and $worker.ExitCode -eq 7) 'The bootstrap must return the runner exit code.'
    $state = Read-TestState $job
    Assert-JobTest ($state.status -eq 'failed' -and $state.exitCode -eq 7 -and !$state.prompt) 'The durable status must capture failure and clear its prompt.'
    $log = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $job 'log.jsonl')
    Assert-JobTest ($log.Contains('開始 Lobby True') -and $log.Contains('スルーパス') -and !$log.Contains($env:ASTRAL_JOB_TEST_API_KEY)) 'Logs should contain UTF-8 output and redact known secrets.'

    Add-Content -LiteralPath $fakeBuild -Value '# changed after plan'
    $staleJob = New-TestJob $options12 $plan12.fingerprint
    & $windowsPowerShell -NoProfile -NonInteractive -ExecutionPolicy Bypass -File $bootstrap $adapter Run $staleJob $workspace
    $staleLog = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $staleJob 'log.jsonl')
    Assert-JobTest ($LASTEXITCODE -ne 0 -and $staleLog.Contains('変わりました') -and !$staleLog.Contains('開始 Lobby')) 'Run must refuse a stale plan before it executes.'
} finally {
    foreach ($worker in $workers) {
        if (!$worker.HasExited) { $worker.Kill($true); $worker.WaitForExit() }
        $worker.Dispose()
    }
    $env:ProgramData = $oldProgramData
    $env:ASTRAL_JOB_TEST_API_KEY = $oldKey
    $env:PATH = $oldPath
    $temp = [IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\','/') + [IO.Path]::DirectorySeparatorChar
    if ([IO.Path]::GetFullPath($workspace).StartsWith($temp + 'Astral tool ジョブ ', [StringComparison]::OrdinalIgnoreCase) -and (Test-Path -LiteralPath $workspace)) {
        Remove-Item -LiteralPath $workspace -Recurse -Force
    }
}
Write-Host 'Desktop tool plans, concurrent workers, duplicate prevention, isolated prompts and logs passed.'
