#requires -Version 7.0
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$BuildDirectory,
    [string]$PatchDirectory = (Join-Path $PSScriptRoot 'patches'),
    [string]$UpstreamCheckout,
    [string]$JavaHome = $env:JAVA_HOME,
    [switch]$PrepareOnly
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$upstreamCommit = 'd6b55cfcb4ffbaa0edd3ca06e895aead71ce9c78'
$target = 'x86_64-pc-windows-msvc'
$git = (Get-Command git -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
$upstream = if ($UpstreamCheckout) { (Resolve-Path -LiteralPath $UpstreamCheckout).ProviderPath }
    else { 'https://github.com/Pumpkin-MC/PatchBukkit.git' }

$patches = @(Get-ChildItem -LiteralPath $PatchDirectory -File -Filter '*.patch' | ForEach-Object {
    if ($_.Name -notmatch '^(?<number>[0-9]+)[._-]') { throw "パッチ名の先頭に適用番号が必要です ($($_.Name))。" }
    [pscustomobject]@{ number = [int]$Matches.number; name = $_.Name; path = $_.FullName; sha256 = (Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant() }
} | Sort-Object number)
if (!$patches.Count -or @($patches.number | Select-Object -Unique).Count -ne $patches.Count) { throw '適用番号の異なるパッチを1件以上用意してください。' }

$buildRoot = [IO.Path]::GetFullPath($BuildDirectory, (Get-Location).ProviderPath)
if ($UpstreamCheckout -and ($buildRoot + '\').StartsWith($upstream.TrimEnd('\','/') + '\', [StringComparison]::OrdinalIgnoreCase)) {
    throw 'ビルド先には、コピー元チェックアウトの外にある新しいディレクトリを指定してください。'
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
$source = Join-Path $buildRoot 'source'
$patchInputs = Join-Path $buildRoot 'patch-inputs'
$null = New-Item -ItemType Directory -Path $patchInputs
& $git clone --no-checkout --no-hardlinks --single-branch --branch '0.2.2' -- $upstream $source
if ($LASTEXITCODE -ne 0) { throw 'PatchBukkit 0.2.2 の取得に失敗しました。' }
$tag = & $git -C $source rev-parse 'refs/tags/0.2.2^{commit}'
if ($LASTEXITCODE -ne 0 -or $tag -cne $upstreamCommit) { throw 'タグ 0.2.2 が指定した上流コミットと一致しません。' }
& $git -C $source checkout --detach $upstreamCommit
if ($LASTEXITCODE -ne 0) { throw '上流コミットのチェックアウトに失敗しました。' }
foreach ($patch in $patches) {
    $inputFile = Join-Path $patchInputs $patch.name
    Copy-Item -LiteralPath $patch.path -Destination $inputFile
    if ((Get-FileHash -LiteralPath $inputFile -Algorithm SHA256).Hash -ine $patch.sha256) { throw "コピー中にパッチが変更されました ($($patch.name))。" }
    Write-Host "パッチを適用します $($patch.name)"
    & $git -C $source apply --check --index -- $inputFile
    if ($LASTEXITCODE -ne 0) { throw "適用条件が一致しません ($($patch.name))。" }
    & $git -C $source apply --index -- $inputFile
    if ($LASTEXITCODE -ne 0) { throw "適用に失敗しました ($($patch.name))。" }
}
if ($PrepareOnly) { Write-Output "適用済みのソース $source"; return }

function Set-BuildEnvironment([hashtable]$Values, [object]$Unset) {
    foreach ($key in $Values.Keys) {
        if ([object]::ReferenceEquals($Values[$key], $Unset)) {
            [Environment]::SetEnvironmentVariable($key, [System.Management.Automation.Language.NullString]::Value, 'Process')
        } else {
            [Environment]::SetEnvironmentVariable($key, [string]$Values[$key], 'Process')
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
    Push-Location -LiteralPath (Join-Path $source 'rust')
    try {
        & $cargo +1.99.1 build --release --locked --target $target --target-dir $objectRoot
        if ($LASTEXITCODE -ne 0) { throw 'PatchBukkit の Rust ビルドに失敗しました。' }
    } finally { Pop-Location }
    $output = Join-Path $buildRoot 'output'
    $null = New-Item -ItemType Directory -Path $output
    $dll = Join-Path $output 'patchbukkit-X64-Windows.dll'
    $jar = Join-Path $output 'patchbukkit.jar'
    Copy-Item -LiteralPath (Join-Path $objectRoot "$target/release/patchbukkit.dll") -Destination $dll
    Copy-Item -LiteralPath (Join-Path $source 'java/patchbukkit/build/libs/patchbukkit.jar') -Destination $jar
    $report = [ordered]@{
        upstream = $upstreamCommit
        patches = @($patches | Select-Object name, sha256)
        files = @(Get-FileHash -Algorithm SHA256 -LiteralPath $dll, $jar | ForEach-Object {
            [ordered]@{ name = [IO.Path]::GetFileName($_.Path); sha256 = $_.Hash.ToLowerInvariant() }
        })
    }
    $report | ConvertTo-Json -Depth 5 | Set-Content -Encoding utf8NoBOM -LiteralPath (Join-Path $output 'build.json')
    foreach ($file in $report.files) { Write-Output "$($file.sha256)  $(Join-Path $output $file.name)" }
} finally {
    if ($targetLock) { $targetLock.Dispose() }
    Set-BuildEnvironment $saved $unsetVariable
}
