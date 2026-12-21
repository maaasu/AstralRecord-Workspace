# 移行処理は配布時の dotnet run。候補には入力内容のハッシュだけを残し、設定や接続情報は保管しない。
function Get-ApiMigrationHash($Plan, $Locks = $null) {
    $inputs = [Collections.Generic.SortedDictionary[string,string]]::new([StringComparer]::Ordinal)
    foreach ($name in $Plan.MigrationSources.Keys) {
        $migration = $Plan.MigrationSources[$name]
        $projectRoot = [IO.Path]::GetDirectoryName($migration.projectPath)
        $manifest = Read-ReleaseConfig $migration.configPath
        $sqlRoot = [IO.Path]::GetFullPath($manifest.migrationsRootPath, [IO.Path]::GetDirectoryName($migration.configPath))
        $inputs["$name/config"] = $migration.configPath
        $inputs["$name/project/$([IO.Path]::GetFileName($migration.projectPath))"] = $migration.projectPath
        foreach ($path in Get-ReleaseFiles $projectRoot) {
            if ($path -notmatch '(^|/)(bin|obj|\.git)/' -and $path -match '\.(cs|props|targets)$|(^|/)(launchSettings|packages.lock)\.json$') {
                $inputs["$name/source/$path"] = Join-Path $projectRoot $path
            }
        }
        foreach ($path in Get-ReleaseFiles $sqlRoot) {
            if ($path -match '\.sql$') { $inputs["$name/sql/$path"] = Join-Path $sqlRoot $path }
        }
    }
    $toolRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
    foreach ($rel in @('Directory.Build.props','Directory.Build.targets','Directory.Packages.props','global.json')) {
        $path = Join-Path $toolRoot $rel
        if ([IO.File]::Exists($path)) { $inputs["tool/$rel"] = $path }
    }
    $lines = foreach ($key in $inputs.Keys) {
        $path = $inputs[$key]
        Assert-ReleasePath $path
        if ($null -ne $Locks) { $Locks.Add([IO.File]::Open($path, 'Open', 'Read', 'Read')) }
        "$key|$(Get-ReleaseHash $path)"
    }
    return [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes(($lines -join [char]10)))).ToLowerInvariant()
}

# Dev で作った API と 2 つのパックだけを固定する。配布先固有の設定と旧版は候補に入れない。
function Assert-ApiReleaseDestination($Api, [string]$Environment) {
    $dev = $Environment -eq 'dev'
    $site = if ($dev) { 'AstralRecordApiDev' } else { 'AstralRecordApi' }
    $manifest = if ($Api.PSObject.Properties['resourcePackManifestFileName']) { $Api.resourcePackManifestFileName } else { 'manifest.json' }
    if ([IO.Path]::GetFileName($Api.deployPath) -ine $site -or
        $manifest -cne $(if ($dev) { 'manifest-dev.json' } else { 'manifest.json' })) {
        throw "API 配布先またはパックのマニフェストが $Environment と一致しません。"
    }
    if ($Api.PSObject.Properties['resourcePackSharedDeployPath'] -and $Api.resourcePackSharedDeployPath) {
        $expected = Join-Path ([IO.Path]::GetDirectoryName($Api.deployPath)) 'AstralRecordApi/resource-packs'
        if (!$dev -or [IO.Path]::GetFullPath($Api.resourcePackSharedDeployPath).TrimEnd('\','/') -ine $expected) {
            throw 'Dev パックの共有先を本番 API の resource-packs に設定してください。'
        }
    }
}

# サービスの停止や migration の開始前に、DB 名だけを検査する。接続文字列・例外本文は出力しない。
function Assert-ApiDatabaseTargets([string]$Site,[string]$Environment) {
    $settings = Read-ReleaseConfig (Join-Path $Site 'appsettings.json')
    $suffix = if ($Environment -eq 'dev') { '_Dev' } else { '' }
    $expected = [ordered]@{
        Management = 'ManagementDB'; SqlServer = "AstralRecord$suffix"
        MasterData = "MasterDataDB$suffix"; History = "HistoryDB$suffix"
    }
    $server = $null
    foreach ($key in $expected.Keys) {
        $target = $expected[$key]
        try {
            $builder = [System.Data.Common.DbConnectionStringBuilder]::new()
            $builder.set_ConnectionString([string]$settings['ConnectionStrings'][$key])
            $databases = @(foreach ($name in 'Database','Initial Catalog') { if ($builder.ContainsKey($name)) { $builder[$name] } })
            $hosts = @(foreach ($name in 'Server','Data Source','Addr','Address','Network Address') { if ($builder.ContainsKey($name)) { $builder[$name] } })
            if ($databases.Count -ne 1 -or $databases[0] -ine $target -or $hosts.Count -ne 1 -or
                [string]::IsNullOrWhiteSpace($hosts[0]) -or ($server -and $server -ine $hosts[0])) { throw 'invalid' }
            $server = $hosts[0]
        } catch {
            throw "配布前に $Environment の appsettings.json の ConnectionStrings:$key を同一 SQL インスタンスの $target に合わせてください。共通 ManagementDB の移行・権限確認が必要です。"
        }
    }
}

function Get-ReleasePackNames([string]$Directory,[string]$Manifest) {
    $manifestPath = Join-Path $Directory $Manifest
    Assert-ReleasePath $manifestPath
    $data = [IO.File]::ReadAllText($manifestPath) | ConvertFrom-Json
    if ($data.java.sha1 -cnotmatch '\A[a-f0-9]{40}\z' -or $data.bedrock.sha256 -cnotmatch '\A[a-f0-9]{64}\z') {
        throw "パックのマニフェストが不正です。 $Manifest"
    }
    foreach ($spec in @(@($data.java.sha1,'zip','SHA1'), @($data.bedrock.sha256,'mcpack','SHA256'))) {
        $name = "$($spec[0]).$($spec[1])"
        $path = Join-Path $Directory $name
        Assert-ReleasePath $path
        if ((Get-ReleaseHash $path $spec[2]) -cne $spec[0]) { throw "パックの内容が一致しません。 $name" }
        $name
    }
}

function New-ApiReleasePayload([string]$Source,[string]$Destination) {
    foreach ($path in (Get-ReleaseFiles $Source)) {
        if ($path -match '^resource-packs/|(^|/)(appsettings[^/]*\.json|web\.config|token\.txt|dotnet-tools\.json)$') { continue }
        if ($path -notmatch '\.(dll|exe|pdb|xml|so|dylib|deps\.json|runtimeconfig\.json|staticwebassets\.endpoints\.json)$') {
            throw "API の発行結果に配布対象外のファイルがあります。 $path"
        }
        Copy-ReleaseFile $Source $Destination $path
    }
    if (![IO.File]::Exists((Join-Path $Destination 'AstralRecordApi.dll'))) { throw 'API 本体がありません。' }
    $packs = Join-Path $Source 'resource-packs'
    foreach ($name in @(Get-ReleasePackNames $packs 'manifest-dev.json') + 'manifest-dev.json') {
        Copy-ReleaseFile $Source $Destination "resource-packs/$name"
    }
}

function Copy-ApiReleaseToStage([string]$ReleaseId,[string]$Destination) {
    $source = Resolve-ConfirmedRelease Api $ReleaseId
    New-ApiReleasePayload $source $Destination
    $null = Resolve-ConfirmedRelease Api $ReleaseId
    $a = Get-ReleaseInventory $source
    $b = Get-ReleaseInventory $Destination
    if ($a.Count -ne $b.Count) { throw '確認済み API のファイル数が一致しません。' }
    foreach ($name in $a.Keys) {
        if ($a[$name] -cne $b[$name]) { throw "配布の準備中に API が変化しました。 $name" }
    }
    [IO.File]::Move((Join-Path $Destination 'resource-packs/manifest-dev.json'),
        (Join-Path $Destination 'resource-packs/manifest.json'))
}

function Add-PreviousReleasePacks($Api, [string]$Output, [string]$ManifestName) {
    $previous = Join-Path $Api.deployPath 'resource-packs'
    foreach ($manifest in @('manifest.json', 'manifest-dev.json')) {
        if (![IO.File]::Exists((Join-Path $previous $manifest))) { continue }
        foreach ($name in Get-ReleasePackNames $previous $manifest) {
            if (![IO.File]::Exists((Join-Path $Output $name))) { Copy-ReleaseFile $previous $Output $name }
        }
        if ($manifest -cne $ManifestName) {
            [IO.File]::Copy((Join-Path $previous $manifest),(Join-Path $Output $manifest),$true)
        }
    }
}

function Publish-SharedDevPacks($Api) {
    if (!$Api.PSObject.Properties['resourcePackSharedDeployPath'] -or !$Api.resourcePackSharedDeployPath) { return }
    $from = Join-Path $Api.deployPath 'resource-packs'
    $to = $Api.resourcePackSharedDeployPath
    Assert-ReleasePath $to
    $null = [IO.Directory]::CreateDirectory($to)
    foreach ($name in @(Get-ReleasePackNames $from 'manifest-dev.json') + 'manifest-dev.json') {
        # 読込側には完全なファイルだけを見せ、最後に Dev マニフェストを切り替える。
        $tmp = Join-Path $to ([guid]::NewGuid().ToString('N') + '.tmp')
        try {
            [IO.File]::Copy((Join-Path $from $name), $tmp)
            [IO.File]::Move($tmp,(Join-Path $to $name),$true)
        } finally { [IO.File]::Delete($tmp) }
    }
}

function Enter-SharedPackLock($Api) {
    if ($Api.PSObject.Properties['resourcePackSharedDeployPath'] -and $Api.resourcePackSharedDeployPath) {
        return Enter-ApiDeploymentLock ([IO.Path]::GetDirectoryName($Api.resourcePackSharedDeployPath.TrimEnd('\','/')))
    }
}
