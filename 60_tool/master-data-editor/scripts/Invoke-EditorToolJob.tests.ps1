#requires -Version 7.0
# 配布せず、独立したワークスペースで Web の計画要求と再計画だけを検証する。
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$tempRoot = [IO.Path]::TrimEndingDirectorySeparator([IO.Path]::GetFullPath([IO.Path]::GetTempPath()))
$fixtureId = [guid]::NewGuid()
$fixture = Join-Path $tempRoot ('ar-job-plan-' + $fixtureId.ToString('N'))
function Remove-PlanFixture([string]$Path, [guid]$Id) {
    $directory = [IO.DirectoryInfo]::new($Path)
    if (![IO.Path]::IsPathFullyQualified($Path) -or $directory.FullName -cne $Path -or
        $directory.Parent.FullName -ine $tempRoot -or $directory.Name -cne ('ar-job-plan-' + $Id.ToString('N'))) {
        throw '検証用ディレクトリの場所が不正です。'
    }
    $pending = [Collections.Generic.Stack[IO.DirectoryInfo]]::new()
    $pending.Push($directory)
    while ($pending.Count) {
        $current = $pending.Pop()
        if ($current.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw '検証領域にリンクがあります。' }
        foreach ($item in $current.EnumerateFileSystemInfos()) {
            if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw '検証領域にリンクがあります。' }
            if ($item -is [IO.DirectoryInfo]) { $pending.Push($item) }
        }
    }
    Remove-Item -LiteralPath $directory.FullName -Recurse -Force -ErrorAction Stop
}

function Test-EditorWebPlanInputs {
    $workspace = Join-Path $fixture 'workspace'
    $tools = Join-Path $workspace '60_tool'
    $site = Join-Path $fixture 'private-site'
    $settings = Join-Path $site 'appsettings.json'
    $project = Join-Path $workspace 'web/AstralRecordWeb.csproj'
    $config = Join-Path $tools 'deploy/_shared/deploy-debug.local.json'
    $runner = Join-Path $tools 'master-data-editor/scripts/Invoke-EditorToolJob.ps1'
    $source = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
    function Write-PlanFixture([string]$Path, [string]$Content) {
        $null = [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($Path))
        [IO.File]::WriteAllText($Path, $Content)
    }
    $scripts = @('master-data-editor/scripts/Invoke-EditorToolJob.ps1','invoke-powershell7.ps1',
        'deploy/web/Deploy-Web.ps1','deploy/web/WebDeployment.ps1','deploy/_shared/deploy-debug.ps1',
        'deploy/_shared/ReleaseArtifacts.ps1','dev/control-gate/Control.Gate.psm1','dev/control-gate/Control.DevLifecycle.ps1')
    foreach ($path in ($scripts + 'deploy/_shared/DevRunRoot.ps1')) {
        Write-PlanFixture (Join-Path $tools $path) ([IO.File]::ReadAllText((Join-Path $source $path)))
    }
    Write-PlanFixture $project '<Project />'
    Write-PlanFixture $config (@{web=@{enabled=$true;projectPath=$project;buildOutputPath=(Join-Path $workspace 'publish')
        deployPath=$site;backup=@{enabled=$false}}} | ConvertTo-Json -Depth 5)

    function Get-FixturePlan([string]$WebMode = 'Deploy', [switch]$ExpectFailure) {
        $directory = Join-Path $tools ('master-data-editor/.cache/tool-jobs/plan-' + [guid]::NewGuid().ToString('D'))
        Write-PlanFixture (Join-Path $directory 'request.json') (@{options=[ordered]@{toolId='06';webMode=$WebMode}} | ConvertTo-Json)
        & (Join-Path $PSHOME 'pwsh.exe') -NoProfile -NonInteractive -File $runner Plan $directory $workspace *> $null
        if ($ExpectFailure) {
            if ($LASTEXITCODE -eq 0) { throw '読めない配布先設定を含む計画が受理されました。' }
            $errorJson = [IO.File]::ReadAllText((Join-Path $directory 'error.json'))
            if ($errorJson -notmatch 'appsettings.json' -or $errorJson -match 'private-site|fixture-secret|https?:') {
                throw '設定読取エラーの表示が不適切です。'
            }
            return
        }
        if ($LASTEXITCODE -ne 0) { throw 'テスト用 Web 計画の取得に失敗しました。' }
        return [IO.File]::ReadAllText((Join-Path $directory 'plan.json')) | ConvertFrom-Json -AsHashtable
    }

    Get-FixturePlan -ExpectFailure
    $null = Get-FixturePlan BuildOnly
    Write-PlanFixture $settings '{"AstralRecordApi":{"ApiKey":"fixture-secret"}}'
    $locked = [IO.File]::Open($settings,'Open','Read','None')
    try { Get-FixturePlan -ExpectFailure } finally { $locked.Dispose() }
    $first = Get-FixturePlan
    $repeat = Get-FixturePlan
    if ($first.fingerprint -cne $repeat.fingerprint) { throw '変更のない計画の指紋が変わりました。' }
    # 従来の 06 の全体指紋を、比較用データに依存せず同じファイルとオプションから再計算する。
    $files = @($scripts | ForEach-Object { Join-Path $tools $_ }) +
        @((Join-Path $tools 'powershell7.local.json'), (Join-Path $tools 'build-tools.local.json'), $project, $settings, $config)
    $lines = foreach ($path in ($files | Sort-Object -Unique)) {
        if (Test-Path -LiteralPath $path -PathType Leaf) { "$path|$((Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash)" }
        else { "$path|missing" }
    }
    $description = [ordered]@{
        options = [ordered]@{toolId='06';webMode='Deploy'}
        paths = @($first.paths | ForEach-Object { [ordered]@{label=$_.label;source=$_.source;destination=$_.destination} })
        confirmations = @($first.confirmations | ForEach-Object { [ordered]@{id=$_.id;label=$_.label} })
        summary = $first.summary
    } | ConvertTo-Json -Depth 12 -Compress
    $legacy = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes(($lines -join [char]10) + $description)))
    if ($legacy -cne $first.fingerprint) { throw '従来の計画指紋と一致しません。' }
    foreach ($key in $first.inputDigests.Keys) {
        if ($key -cnotmatch '^(設定ファイル|計画内容|実行オプション|配布スクリプト（[a-zA-Z0-9._-]+\.psm?1）)$' -or
            $first.inputDigests[$key] -cnotmatch '^[A-F0-9]{64}$' -or $first.inputDigests[$key] -cne $repeat.inputDigests[$key]) {
            throw '比較用の分類名または指紋が不適切です。'
        }
    }
    function Assert-OnlyChange($Previous, $Next, [string]$Expected) {
        $changed = @($Previous.inputDigests.Keys | Where-Object { $Previous.inputDigests[$_] -cne $Next.inputDigests[$_] })
        if ($Next.fingerprint -ceq $Previous.fingerprint -or $changed.Count -ne 1 -or $changed[0] -cne $Expected) {
            throw "変更箇所を判定できません。 $Expected"
        }
    }
    [IO.File]::AppendAllText((Join-Path $tools 'deploy/_shared/ReleaseArtifacts.ps1'), "`n# fixture")
    $scriptChanged = Get-FixturePlan
    Assert-OnlyChange $first $scriptChanged '配布スクリプト（ReleaseArtifacts.ps1）'
    Write-PlanFixture $settings '{"AstralRecordApi":{"ApiKey":"fixture-secret-2"}}'
    $settingChanged = Get-FixturePlan
    Assert-OnlyChange $scriptChanged $settingChanged '設定ファイル'
    $build = Get-FixturePlan BuildOnly
    foreach ($key in '実行オプション','計画内容') {
        if ($settingChanged.inputDigests[$key] -ceq $build.inputDigests[$key]) { throw "$key の変化を検知できません。" }
    }
    # テスト用の計画だけに同名スクリプトと分類名に使えない名前を追加する。
    $web = Join-Path $tools 'deploy/web/WebDeployment.ps1'
    $duplicate = Join-Path $tools 'deploy/web/ReleaseArtifacts.ps1'
    $unsafe = Join-Path $tools 'deploy/web/private name.ps1'
    Write-PlanFixture $duplicate '# duplicate'
    Write-PlanFixture $unsafe '# other'
    $extra = "ScriptFiles = @(`n            (Join-Path `$PSScriptRoot 'ReleaseArtifacts.ps1')`n            (Join-Path `$PSScriptRoot 'private name.ps1')"
    Write-PlanFixture $web ([IO.File]::ReadAllText($web).Replace('ScriptFiles = @(', $extra))
    $combined = Get-FixturePlan
    if (!$combined.inputDigests.Contains('配布スクリプト') -or $combined.inputDigests.Keys -match 'private') {
        throw '分類名に不適切なファイル名が含まれています。'
    }
    Write-PlanFixture $duplicate '# duplicate changed'
    $duplicateChanged = Get-FixturePlan
    Assert-OnlyChange $combined $duplicateChanged '配布スクリプト（ReleaseArtifacts.ps1）'
    [IO.File]::AppendAllText((Join-Path $tools 'deploy/_shared/ReleaseArtifacts.ps1'), "`n# another")
    Assert-OnlyChange $duplicateChanged (Get-FixturePlan) '配布スクリプト（ReleaseArtifacts.ps1）'
    Write-Host '06 の再計画、スクリプト変更、設定変更・読取不可、実行方法と計画内容の変更を確認しました。'
}

$null = New-Item -Path $fixture -ItemType Directory -ErrorAction Stop
try { Test-EditorWebPlanInputs } finally { Remove-PlanFixture $fixture $fixtureId }
