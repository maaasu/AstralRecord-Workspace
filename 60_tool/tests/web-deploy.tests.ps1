#requires -Version 7.0
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$toolRoot = Split-Path -Parent $PSScriptRoot
$workspace = Split-Path -Parent $toolRoot
$entry = Join-Path $toolRoot '06-deploy-web/Deploy-Web.ps1'
$nativeRobocopy = (Get-Command robocopy -CommandType Application).Source
$fixture = Join-Path ([IO.Path]::GetTempPath()) "ar-web-deploy-$([Guid]::NewGuid().ToString('N'))"
$target = Join-Path $fixture 'site'
$output = Join-Path $fixture 'publish'
$settings = Join-Path $target 'appsettings.json'
$offline = Join-Path $target 'app_offline.htm'
$backup = Join-Path $target 'bak'
$lockName = '.astralrecord-web-deploy.lock'
$configPath = Join-Path $fixture 'deploy.json'
$oldProgramData = $env:ProgramData
$fixtureState = [pscustomobject]@{ Builds = 0; FailCopy = $false }

function Assert($Condition, [string]$Message) {
    if (!$Condition) { throw $Message }
}

function Assert-Throws([scriptblock]$Action, [string]$Expected) {
    try { & $Action }
    catch {
        Assert ($_.Exception.Message -like "*$Expected*") "予期しないエラー: $($_.Exception.Message)"
        return
    }
    throw "エラーが発生しませんでした: $Expected"
}

function dotnet {
    Assert ($args[0] -ceq 'publish' -and $args[-1] -ieq $output) '設定された先への publish 以外が呼ばれました。'
    $fixtureState.Builds++
    $null = New-Item -ItemType Directory -Path (Join-Path $output 'wwwroot') -Force
    Set-Content -LiteralPath (Join-Path $output 'wwwroot/site.css') -Value 'published'
    Set-Content -LiteralPath (Join-Path $output 'AstralRecordWeb.dll') -Value "build-$($fixtureState.Builds)"
    Set-Content -LiteralPath (Join-Path $output 'web.config') -Value '<published />'
    Set-Content -LiteralPath (Join-Path $output 'appsettings.json') -Value '{}'
    $global:LASTEXITCODE = 0
}

function robocopy {
    if ($fixtureState.FailCopy -and $args[0] -ieq $output -and $args[1] -ieq $target) {
        Assert (Test-Path -LiteralPath $offline) '配布はサイト単独の停止後に行ってください。'
        Set-Content -LiteralPath (Join-Path $target 'partial.txt') -Value 'partial'
        Set-Content -LiteralPath (Join-Path $target 'AstralRecordWeb.dll') -Value 'partial'
        $global:LASTEXITCODE = 8
        return
    }
    & $nativeRobocopy @args
    $global:LASTEXITCODE = $LASTEXITCODE
}

try {
    $null = New-Item -ItemType Directory -Path $fixture
    $config = @{
        web = @{
            enabled = $false
            projectPath = 'C:\AstralRecord-Workspace\30_web\AstralRecordWeb\AstralRecordWeb\AstralRecordWeb.csproj'
            buildOutputPath = $output
            deployPath = 'unused-relative-path'
            preserveDirectories = @('logs')
            preserveFilePatterns = @('keep*.txt')
            backup = @{ enabled = $true; folderName = 'bak' }
        }
    }
    $config | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $configPath
    $plans = @(& $entry -ConfigPath $configPath -Plan -BuildOnly)
    Assert ($plans.Count -eq 1 -and !$plans[0].DeployPath) 'ビルドのみの計画に配置先を含めています。'
    Assert ($plans[0].ProjectPath.StartsWith($workspace + '\') -and $plans[0].ConfigPath -eq $configPath) '明示設定と作業ツリーの解決が必要です。'
    Assert (@($plans[0].ScriptFiles | Where-Object { !(Test-Path -LiteralPath $_ -PathType Leaf) }).Count -eq 0) '実際のスクリプトを計画に含めてください。'
    Assert (!(Test-Path -LiteralPath $output) -and $fixtureState.Builds -eq 0) '計画は出力先の作成やビルドを行えません。'
    Assert-Throws { & $entry -ConfigPath $configPath -Plan } 'web.enabled=true'

    $env:ProgramData = Join-Path $fixture 'program-data'
    $markerRoot = Join-Path $env:ProgramData 'AstralRecordControl'
    $null = New-Item -ItemType Directory -Path $markerRoot
    $marker = Join-Path $markerRoot 'managed-operations.enabled'
    Set-Content -LiteralPath $marker -Value '{}'
    & $entry -ConfigPath $configPath -BuildOnly
    Assert ($fixtureState.Builds -eq 1 -and !(Test-Path -LiteralPath $target)) 'ビルドのみでは Control と配布先を使いません。'

    $config.web.enabled = $true
    $config.web.deployPath = $output
    $config | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $configPath
    Assert-Throws { & $entry -ConfigPath $configPath -Plan } 'web の配置先から分離'
    Assert-Throws { & $entry -ConfigPath $configPath -BuildOnly } 'web の配置先から分離'
    $config.web.deployPath = $target
    $config.api = @{ deployPath = Join-Path $output 'api' }
    $config | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $configPath
    Assert-Throws { & $entry -ConfigPath $configPath -BuildOnly } 'api の配置先から分離'
    $config.Remove('api')
    $config | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $configPath
    Assert-Throws { & $entry -ConfigPath $configPath } 'legacy entry points are disabled'
    Remove-Item -LiteralPath $marker
    $plan = & $entry -ConfigPath $configPath -Plan
    Assert ($plan.DeployPath -eq $target -and $settings -in $plan.SettingsFiles) '配布計画に配置先と Web 設定を含めてください。'
    Assert (!(Test-Path -LiteralPath $target)) '配布計画は配置先を作成できません。'

    $null = New-Item -ItemType Directory -Path (Join-Path $target 'logs')
    Set-Content -LiteralPath $settings -NoNewline -Value '{"AstralRecordApi":{}}'
    Set-Content -LiteralPath (Join-Path $target 'AstralRecordWeb.dll') -Value 'old'
    Set-Content -LiteralPath (Join-Path $target 'web.config') -NoNewline -Value '<site />'
    Set-Content -LiteralPath (Join-Path $target 'keep-local.txt') -Value 'keep'
    Set-Content -LiteralPath (Join-Path $target 'logs/site.log') -Value 'keep'
    & $entry -ConfigPath $configPath
    Assert ((Get-Content -LiteralPath (Join-Path $target 'AstralRecordWeb.dll')) -ceq 'build-2') '配置先に発行成果物がありません。'
    Assert ((Get-Content -LiteralPath (Join-Path $backup 'AstralRecordWeb.dll')) -ceq 'old') '配布前の成果物がバックアップされていません。'
    Assert ((Get-Content -Raw -LiteralPath $settings) -ceq '{"AstralRecordApi":{}}' -and
        (Get-Content -Raw -LiteralPath (Join-Path $target 'web.config')) -ceq '<site />' -and
        (Test-Path -LiteralPath (Join-Path $target 'logs/site.log')) -and
        (Test-Path -LiteralPath (Join-Path $target 'keep-local.txt'))) 'サイト設定や保持対象が変更されました。'
    foreach ($name in @('appsettings.json','web.config','logs','keep-local.txt',$lockName)) {
        Assert (!(Test-Path -LiteralPath (Join-Path $backup $name))) "保持対象をバックアップへ複製しました: $name"
    }
    Assert (!(Test-Path -LiteralPath $offline)) '配布成功時にサイトを再開できませんでした。'

    Set-Content -LiteralPath $offline -Value 'existing'
    Assert-Throws { & $entry -ConfigPath $configPath } '既に停止しています'
    Assert ($fixtureState.Builds -eq 2 -and (Get-Content -LiteralPath $offline) -ceq 'existing') '既存の停止状態を変更しました。'
    Remove-Item -LiteralPath $offline
    $buildLock = [IO.File]::Open((Join-Path $output $lockName), 'Open', 'ReadWrite', 'None')
    try { Assert-Throws { & $entry -ConfigPath $configPath -BuildOnly } '排他ロックを取得できません' }
    finally { $buildLock.Dispose() }

    $fixtureState.FailCopy = $true
    Assert-Throws { & $entry -ConfigPath $configPath } 'robocopy failed'
    Assert ((Get-Content -LiteralPath (Join-Path $target 'AstralRecordWeb.dll')) -ceq 'build-2' -and
        !(Test-Path -LiteralPath (Join-Path $target 'partial.txt')) -and
        !(Test-Path -LiteralPath $offline)) '部分配布を復元してサイトを再開できませんでした。'
    $fixtureState.FailCopy = $false
    $config.web.backup.folderName = 'wwwroot'
    $config | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $configPath
    Assert-Throws { & $entry -ConfigPath $configPath } 'バックアップ名が発行成果物と重複'
    Assert ((Get-Content -LiteralPath (Join-Path $target 'wwwroot/site.css')) -ceq 'published' -and
        !(Test-Path -LiteralPath (Join-Path $target 'wwwroot/AstralRecordWeb.dll')) -and
        !(Test-Path -LiteralPath $offline)) '発行成果物と重複するバックアップ先を変更しました。'
    $config.web.backup.folderName = 'NUL.txt'
    $config | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $configPath
    Assert-Throws { & $entry -ConfigPath $configPath -Plan } 'web.backup.folderName'
    Write-Host 'PASS: Web の計画、ビルド、単独配布、設定保持、排他制御、コピー失敗時の復元'
}
finally {
    $env:ProgramData = $oldProgramData
    if (Test-Path -LiteralPath $fixture -PathType Container) {
        $resolved = (Resolve-Path -LiteralPath $fixture).Path
        if ($resolved -ceq $fixture -and (Split-Path -Leaf $resolved) -cmatch '^ar-web-deploy-[a-f0-9]{32}$') {
            Remove-Item -LiteralPath $resolved -Recurse -Force
        }
    }
}
