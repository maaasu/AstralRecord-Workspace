#requires -Version 7.2
# 実際の API 発行結果を検査する。サイト、配布設定、DB、リリース履歴には触れない。
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot '../_shared/ReleaseArtifacts.ps1')
. (Join-Path $PSScriptRoot 'Release.ps1')

$project = Join-Path $PSScriptRoot '../../../20_api/AstralRecordApi/AstralRecordApi/AstralRecordApi.csproj'
$temp = [IO.Path]::TrimEndingDirectorySeparator([IO.Path]::GetFullPath([IO.Path]::GetTempPath()))
$name = 'ar-api-publish-' + [guid]::NewGuid().ToString('N')
$root = Join-Path $temp $name
$null = New-Item -ItemType Directory -Path $root
try {
    $published = Join-Path $root 'published'
    $candidate = Join-Path $root 'candidate'
    & dotnet publish $project -c Release -o $published --artifacts-path (Join-Path $root 'build')
    if ($LASTEXITCODE -ne 0) { throw "API の発行に失敗しました（終了コード $LASTEXITCODE）。" }

    $unexpected = @(Get-ReleaseFiles $published | Where-Object { $_ -match '\.a$' })
    if ($unexpected.Count) { throw "発行結果に静的ライブラリが残っています。 $($unexpected -join ', ')" }

    # 最小のテストデータで実際のパック名・マニフェスト照合を通す。
    $packs = [IO.Directory]::CreateDirectory((Join-Path $published 'resource-packs')).FullName
    $sample = Join-Path $root 'sample'
    [IO.File]::WriteAllText($sample, 'test-pack')
    $java = Get-ReleaseHash $sample SHA1
    $bedrock = Get-ReleaseHash $sample SHA256
    [IO.File]::Copy($sample, (Join-Path $packs "$java.zip"))
    [IO.File]::Copy($sample, (Join-Path $packs "$bedrock.mcpack"))
    $manifest = @{ java = @{ sha1 = $java }; bedrock = @{ sha256 = $bedrock } }
    $manifest | ConvertTo-Json -Compress | Set-Content -LiteralPath (Join-Path $packs 'manifest-dev.json') -Encoding utf8
    New-ApiReleasePayload $published $candidate

    foreach ($file in @('AstralRecordApi.dll', 'Microsoft.Data.Sqlite.dll', 'SQLitePCLRaw.core.dll',
            'SQLitePCLRaw.provider.e_sqlite3.dll', 'SQLitePCLRaw.batteries_v2.dll', 'runtimes/win-x64/native/e_sqlite3.dll',
            "resource-packs/$java.zip", "resource-packs/$bedrock.mcpack", 'resource-packs/manifest-dev.json')) {
        if ((Get-ReleaseHash (Join-Path $published $file)) -cne (Get-ReleaseHash (Join-Path $candidate $file))) {
            throw "発行結果と候補の内容が一致しません。 $file"
        }
    }

    $unknown = 'runtimes/browser-wasm/nativeassets/net9.0/unexpected.a'
    $file = Join-Path $published $unknown
    $null = [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($file))
    [IO.File]::Copy($sample, $file)
    try {
        New-ApiReleasePayload $published (Join-Path $root 'rejected')
        throw '未知の静的ライブラリが候補に含まれました。'
    } catch {
        if (!$_.Exception.Message.Contains("配布対象外のファイルがあります。 $unknown")) { throw }
    }
    Write-Host 'API の発行、Windows 用 SQLite の保持、配布候補の生成、未知の .a の拒否を確認しました。'
} finally {
    $full = [IO.Path]::GetFullPath($root)
    if ([IO.Path]::GetDirectoryName($full) -ine $temp -or [IO.Path]::GetFileName($full) -cne $name) {
        throw 'テスト用一時領域の外は削除できません。'
    }
    Assert-ReleasePath $full
    Remove-Item -LiteralPath $full -Recurse -Force
}
