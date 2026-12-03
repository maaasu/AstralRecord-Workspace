#requires -Version 7.0
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidateSet('Dll','Builtin')][string]$Mode,
    [Parameter(Mandatory)][string]$BuildDirectory,
    [string]$PatchDirectory = (Join-Path $PSScriptRoot 'patches'),
    [string]$UpstreamCheckout,
    [string]$HostCheckout,
    [string]$HostPatchDirectory = (Join-Path $PSScriptRoot 'builtin/pumpkin'),
    [string]$BridgeWorkspacePatchDirectory = (Join-Path $PSScriptRoot 'builtin/patchbukkit'),
    [string]$JavaHome = $env:JAVA_HOME,
    [switch]$PrepareOnly
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$upstreamCommit = 'd6b55cfcb4ffbaa0edd3ca06e895aead71ce9c78'
$hostCommit = 'eda69440e6369c5f8a05c3f69fc809c40dab93a6'
$target = 'x86_64-pc-windows-msvc'
$git = (Get-Command git -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
$upstream = if ($UpstreamCheckout) { (Resolve-Path -LiteralPath $UpstreamCheckout).ProviderPath }
    else { 'https://github.com/Pumpkin-MC/PatchBukkit.git' }

function Get-NumberedPatches([string]$Directory) {
    $items = @(Get-ChildItem -LiteralPath $Directory -File -Filter '*.patch' | ForEach-Object {
        if ($_.Name -notmatch '^(?<number>[0-9]+)[._-]') { throw "パッチ名の先頭に適用番号が必要です ($($_.Name))。" }
        [pscustomobject]@{ number = [int]$Matches.number; name = $_.Name; path = $_.FullName; sha256 = (Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant() }
    } | Sort-Object number)
    if (!$items.Count -or @($items.number | Select-Object -Unique).Count -ne $items.Count) { throw "適用番号の異なるパッチを1件以上用意してください ($Directory)。" }
    return $items
}

function New-PinnedCheckout([string]$Repository, [string]$Destination, [string]$Tag, [string]$Commit) {
    & $git clone --no-checkout --no-hardlinks --single-branch --branch $Tag -- $Repository $Destination
    if ($LASTEXITCODE -ne 0) { throw "上流タグの取得に失敗しました ($Tag)。" }
    $actual = & $git -C $Destination rev-parse "refs/tags/${Tag}^{commit}"
    if ($LASTEXITCODE -ne 0 -or $actual -cne $Commit) { throw "タグ $Tag が指定した上流コミットと一致しません。" }
    & $git -c core.autocrlf=false -c core.eol=lf -C $Destination checkout --detach $Commit
    if ($LASTEXITCODE -ne 0) { throw '上流コミットのチェックアウトに失敗しました。' }
}

function Add-Patches([string]$Source, [string]$Snapshot, $Patches) {
    $null = [IO.Directory]::CreateDirectory($Snapshot)
    foreach ($patch in $Patches) {
        $inputFile = Join-Path $Snapshot $patch.name
        Copy-Item -LiteralPath $patch.path -Destination $inputFile
        if ((Get-FileHash -LiteralPath $inputFile -Algorithm SHA256).Hash -ine $patch.sha256) { throw "コピー中にパッチが変更されました ($($patch.name))。" }
        Write-Host "パッチを適用します $($patch.name)"
        & $git -c core.autocrlf=false -c core.eol=lf -C $Source apply --check --index -- $inputFile
        if ($LASTEXITCODE -ne 0) { throw "適用条件が一致しません ($($patch.name))。" }
        & $git -c core.autocrlf=false -c core.eol=lf -C $Source apply --index -- $inputFile
        if ($LASTEXITCODE -ne 0) { throw "適用に失敗しました ($($patch.name))。" }
    }
}

$patches = @(Get-NumberedPatches $PatchDirectory)
if ($Mode -eq 'Builtin') {
    $hostUpstream = if ($HostCheckout) { (Resolve-Path -LiteralPath $HostCheckout).ProviderPath } else { 'https://github.com/Pumpkin-MC/Pumpkin.git' }
    $hostPatches = @(Get-NumberedPatches $HostPatchDirectory)
    $workspacePatches = @(Get-NumberedPatches $BridgeWorkspacePatchDirectory)
}
$buildRoot = [IO.Path]::GetFullPath($BuildDirectory, (Get-Location).ProviderPath)
foreach ($checkout in @($UpstreamCheckout, $HostCheckout)) {
    if ($checkout -and ($buildRoot + '\').StartsWith((Resolve-Path -LiteralPath $checkout).ProviderPath.TrimEnd('\','/') + '\', [StringComparison]::OrdinalIgnoreCase)) {
        throw 'ビルド先には、コピー元チェックアウトの外にある新しいディレクトリを指定してください。'
    }
}
if (Test-Path -LiteralPath $buildRoot) { throw "既存の作業先を保護するため、新しいビルド先を指定してください ($buildRoot)。" }
$java = $null
$cargo = $null
if (!$PrepareOnly) {
    if (!$IsWindows -or ![Environment]::Is64BitProcess) { throw 'Windows x64 の開発者シェルで実行してください。' }
    if (!$JavaHome) { throw 'JDK 25 のインストール先を -JavaHome または JAVA_HOME に指定してください。' }
    $java = (Resolve-Path -LiteralPath $JavaHome).ProviderPath
    $javacVersion = & (Join-Path $java 'bin/javac.exe') -version
    if ($LASTEXITCODE -ne 0 -or "$javacVersion" -notmatch '^javac 25(?:\.|$)') { throw 'JDK 25 の javac が必要です。' }
    foreach ($command in @('cl.exe','link.exe','rc.exe')) { $null = Get-Command $command -CommandType Application -ErrorAction Stop }
    $cargo = (Get-Command cargo.exe -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
    $rustc = (Get-Command rustc.exe -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
    $rustVersion = (& $rustc +1.99.1 -vV) -join "`n"
    if ($LASTEXITCODE -ne 0 -or $rustVersion -notmatch '(?m)^release: 1\.99\.1\s*$' -or
        $rustVersion -notmatch '(?m)^commit-hash: 58cf8f9c3[0-9a-f]+\s*$' -or $rustVersion -notmatch '(?m)^host: x86_64-pc-windows-msvc\s*$') {
        throw 'x86_64-pc-windows-msvc 用の rustc 1.99.1 (58cf8f9c3) が必要です。'
    }
}

$null = New-Item -ItemType Directory -Path $buildRoot
$rootSource = Join-Path $buildRoot 'source'
$patchInputs = Join-Path $buildRoot 'patch-inputs'
if ($Mode -eq 'Builtin') {
    New-PinnedCheckout $hostUpstream $rootSource '0.2.2+26.3-26.60' $hostCommit
    Add-Patches $rootSource (Join-Path $patchInputs 'pumpkin') $hostPatches
    $source = Join-Path $rootSource 'compat/PatchBukkit'
    $null = [IO.Directory]::CreateDirectory((Split-Path -Parent $source))
} else {
    $source = $rootSource
}
New-PinnedCheckout $upstream $source '0.2.2' $upstreamCommit
$bridgeInputs = if ($Mode -eq 'Builtin') { Join-Path $patchInputs 'patchbukkit' } else { $patchInputs }
Add-Patches $source $bridgeInputs $patches
if ($Mode -eq 'Builtin') {
    Add-Patches $source (Join-Path $patchInputs 'workspace') $workspacePatches
}
if ($PrepareOnly) { Write-Output "適用済みのソース $rootSource"; return }

function Set-BuildEnvironment([hashtable]$Values, [object]$Unset) {
    foreach ($key in $Values.Keys) {
        if ([object]::ReferenceEquals($Values[$key], $Unset)) {
            [Environment]::SetEnvironmentVariable($key, [System.Management.Automation.Language.NullString]::Value, 'Process')
        } else {
            [Environment]::SetEnvironmentVariable($key, [string]$Values[$key], 'Process')
        }
    }
}

function Assert-BuiltinWorkspace([string]$HostSource, [string]$BridgeSource) {
    $text = & $cargo +1.99.1 metadata --locked --format-version 1 --filter-platform $target --features 'pumpkin/builtin-patchbukkit' --manifest-path (Join-Path $HostSource 'Cargo.toml')
    if ($LASTEXITCODE -ne 0) { throw '固定した Cargo.lock で組込み版の依存関係を解決できません。' }
    $packages = (($text -join "`n") | ConvertFrom-Json).packages
    $bridge = @($packages | Where-Object name -CEQ 'patchbukkit')
    if ($bridge.Count -ne 1 -or $bridge[0].source -or
        [IO.Path]::GetFullPath($bridge[0].manifest_path) -ine [IO.Path]::GetFullPath((Join-Path $BridgeSource 'rust/Cargo.toml'))) {
        throw '組込み用の PatchBukkit ワークスペースを一意に特定できません。'
    }
    $groups = $packages | Where-Object { $_.name -ceq 'pumpkin' -or $_.name -clike 'pumpkin-*' } | Group-Object name
    $hostPrefix = [IO.Path]::GetFullPath($HostSource).TrimEnd('\','/') + [IO.Path]::DirectorySeparatorChar
    foreach ($group in $groups) {
        if ($group.Count -ne 1 -or $group.Group[0].source -or
            ![IO.Path]::GetFullPath($group.Group[0].manifest_path).StartsWith($hostPrefix, [StringComparison]::OrdinalIgnoreCase)) {
            throw "ホストと互換層が同じワークスペースのクレートを共有していません ($($group.Name))。"
        }
    }
    $dependencies = @($bridge[0].dependencies | Where-Object name -CLike 'pumpkin-*')
    if ('pumpkin-world' -cnotin @($dependencies.name)) { throw 'PatchBukkit からホストの pumpkin-world への依存がありません。' }
    foreach ($dep in $dependencies) {
        $expectedPath = [IO.Path]::GetFullPath((Join-Path $HostSource "crates/$($dep.name)"))
        if ($dep.source -or !$dep.path -or [IO.Path]::GetFullPath($dep.path) -ine $expectedPath) {
            throw "PatchBukkit の依存がホストのローカルパスを参照していません ($($dep.name))。"
        }
    }
}

$unsetVariable = [object]::new()
$environment = @{
    JAVA_HOME = $java
    PATH = (Join-Path $java bin) + [IO.Path]::PathSeparator + $env:PATH
    RUST_MIN_STACK = '33554432'
    RUSTFLAGS = '-Dwarnings -C target-cpu=x86-64-v3'
    CARGO_ENCODED_RUSTFLAGS = $unsetVariable
}
if ($Mode -eq 'Builtin') {
    $environment.CARGO_PROFILE_RELEASE_LTO = 'false'
    $environment.CARGO_PROFILE_RELEASE_CODEGEN_UNITS = '16'
    $environment.CARGO_PROFILE_RELEASE_DEBUG = '1'
    $environment.CARGO_PROFILE_RELEASE_STRIP = 'none'
}
$saved = @{}
foreach ($key in $environment.Keys) {
    $previous = [Environment]::GetEnvironmentVariable($key, 'Process')
    $saved[$key] = if ($null -eq $previous) { $unsetVariable } else { $previous }
}
$objectRoot = if ($env:CARGO_TARGET_DIR) { [IO.Path]::GetFullPath($env:CARGO_TARGET_DIR, (Get-Location).ProviderPath) }
    else { Join-Path $buildRoot 'target' }
$targetLock = $null
try {
    Set-BuildEnvironment $environment $unsetVariable
    if ($null -ne [Environment]::GetEnvironmentVariable('CARGO_ENCODED_RUSTFLAGS', 'Process')) { throw 'Cargo の優先フラグ設定を解除できませんでした。' }
    if ($Mode -eq 'Builtin') { Assert-BuiltinWorkspace $rootSource $source }
    Push-Location -LiteralPath (Join-Path $source 'java')
    try {
        & .\gradlew.bat --no-daemon ':patchbukkit:jar'
        if ($LASTEXITCODE -ne 0) { throw 'PatchBukkit の Java ビルドに失敗しました。' }
    } finally { Pop-Location }
    $null = [IO.Directory]::CreateDirectory($objectRoot)
    $lockFile = Join-Path $objectRoot '.astral-patchbukkit-release.lock'
    # cargo releases its target lock before its caller can copy or hash the DLL.
    while (!$targetLock) {
        try { $targetLock = [IO.File]::Open($lockFile, 'OpenOrCreate', 'ReadWrite', 'None') }
        catch [IO.IOException] {
            if (($_.Exception.HResult -band 65535) -notin @(32,33)) { throw }
            Start-Sleep -Milliseconds 500
        }
    }
    $cargoRoot = if ($Mode -eq 'Builtin') { $rootSource } else { Join-Path $source 'rust' }
    $selection = @()
    if ($Mode -eq 'Builtin') { $selection = @('-p', 'pumpkin', '--bin', 'pumpkin', '--features', 'builtin-patchbukkit') }
    Push-Location -LiteralPath $cargoRoot
    try {
        & $cargo +1.99.1 build --release --locked --target $target --target-dir $objectRoot @selection
        if ($LASTEXITCODE -ne 0) { throw 'Rust ビルドに失敗しました。' }
    } finally { Pop-Location }
    $output = Join-Path $buildRoot 'output'
    $null = New-Item -ItemType Directory -Path $output
    $jar = Join-Path $output 'patchbukkit.jar'
    Copy-Item -LiteralPath (Join-Path $source 'java/patchbukkit/build/libs/patchbukkit.jar') -Destination $jar
    $report = [ordered]@{
        upstream = $upstreamCommit
        patches = @($patches | Select-Object name, sha256)
    }
    if ($Mode -eq 'Builtin') {
        $binary = Join-Path $output 'pumpkin-X64-Windows.exe'
        Copy-Item -LiteralPath (Join-Path $objectRoot "$target/release/pumpkin.exe") -Destination $binary
        $null = [IO.Directory]::CreateDirectory((Join-Path $output 'plugins'))
        $marker = Join-Path $output 'plugins/patchbukkit.builtin'
        [IO.File]::WriteAllBytes($marker, [byte[]]@())
        $report.pumpkinUpstream = $hostCommit
        $report.pumpkinPatches = @($hostPatches | Select-Object name, sha256)
        $report.workspacePatches = @($workspacePatches | Select-Object name, sha256)
        $report.cargoLockSha256 = (Get-FileHash -LiteralPath (Join-Path $rootSource 'Cargo.lock') -Algorithm SHA256).Hash.ToLowerInvariant()
        $files = @($binary, $jar, $marker)
    } else {
        $binary = Join-Path $output 'patchbukkit-X64-Windows.dll'
        Copy-Item -LiteralPath (Join-Path $objectRoot "$target/release/patchbukkit.dll") -Destination $binary
        $files = @($binary, $jar)
    }
    $report.files = @(Get-FileHash -Algorithm SHA256 -LiteralPath $files | ForEach-Object {
        [ordered]@{ name = [IO.Path]::GetRelativePath($output, $_.Path).Replace('\','/'); sha256 = $_.Hash.ToLowerInvariant() }
    })
    $report | ConvertTo-Json -Depth 5 | Set-Content -Encoding utf8NoBOM -LiteralPath (Join-Path $output 'build.json')
    foreach ($file in $report.files) { Write-Output "$($file.sha256)  $(Join-Path $output $file.name)" }
} finally {
    if ($targetLock) { $targetLock.Dispose() }
    Set-BuildEnvironment $saved $unsetVariable
}
