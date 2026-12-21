# 成果物と操作履歴は分離する。配布時は manifest の ID と全ファイルを再確認する。
function Get-ReleaseRoot {
    param([ValidateSet('Api','Filebase','Minestom')][string]$Kind)
    $root = Join-Path $PSScriptRoot "runs/releases/$Kind"
    Assert-ReleasePath $root
    return $root
}

function Assert-ReleasePath([string]$Path) {
    for ($dir = $Path; $dir; $dir = [IO.Path]::GetDirectoryName($dir)) {
        if (([IO.File]::Exists($dir) -or [IO.Directory]::Exists($dir)) -and
            ([IO.File]::GetAttributes($dir) -band [IO.FileAttributes]::ReparsePoint)) {
            throw "リンクを経由する配布元・配布先は使用できません。 $dir"
        }
    }
}

function Get-ReleaseFiles([string]$Root) {
    Assert-ReleasePath $Root
    $pending = [Collections.Generic.Stack[string]]::new()
    $pending.Push($Root)
    while ($pending.Count) {
        foreach ($entry in ([IO.DirectoryInfo]::new($pending.Pop())).EnumerateFileSystemInfos()) {
            if ($entry.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw "リンクは配布できません。 $($entry.Name)" }
            if ($entry -is [IO.DirectoryInfo]) { $pending.Push($entry.FullName) }
            else { [IO.Path]::GetRelativePath($Root, $entry.FullName).Replace('\','/') }
        }
    }
}

function Get-ReleaseHash([string]$Path, [string]$Algorithm = 'SHA256') {
    return (Get-FileHash -LiteralPath $Path -Algorithm $Algorithm -ErrorAction Stop).Hash.ToLowerInvariant()
}

function Copy-ReleaseFile([string]$Root,[string]$Destination,[string]$Relative,[string]$As = $Relative) {
    $source = Join-Path $Root $Relative
    $target = Join-Path $Destination $As
    $null = [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($target))
    [IO.File]::Copy($source,$target,$false)
}

function Get-ReleaseInventory([string]$Root) {
    $paths = [string[]]@(Get-ReleaseFiles $Root)
    if (!$paths.Count) { throw '空の成果物は配布できません。' }
    [Array]::Sort($paths,[StringComparer]::Ordinal)
    $files = [ordered]@{}
    foreach ($path in $paths) { $files.Add($path, (Get-ReleaseHash (Join-Path $Root $path))) }
    return $files
}

function New-ReleaseStage([string]$Kind) {
    $stage = Join-Path (Get-ReleaseRoot $Kind) ('.stage-' + [guid]::NewGuid().ToString('N'))
    $null = [IO.Directory]::CreateDirectory($stage)
    return $stage
}

function Remove-ReleaseStage([string]$Kind,[string]$Stage) {
    if (!$Stage -or ![IO.Directory]::Exists($Stage)) { return }
    $full = [IO.Path]::GetFullPath($Stage)
    if ([IO.Path]::GetDirectoryName($full) -ine (Get-ReleaseRoot $Kind) -or
        [IO.Path]::GetFileName($full) -cnotmatch '^\.stage-[a-f0-9]{32}$') { throw '配布作業領域の外は削除できません。' }
    Assert-ReleasePath $full
    Remove-Item -LiteralPath $full -Recurse -Force -ErrorAction Stop
}

function Save-ReleaseCandidate {
    param([string]$Kind,[string]$Stage,[string]$MigrationHash)
    $root = Get-ReleaseRoot $Kind
    $payload = Join-Path $Stage 'payload'
    $commit = & git --no-optional-locks -C $PSScriptRoot rev-parse --verify HEAD 2>$null
    if ($LASTEXITCODE -ne 0 -or $commit -cnotmatch '^[a-f0-9]{40,64}$') { throw 'リリース元の Git コミットを確認できません。' }
    $manifest = [ordered]@{
        Version = 1; Kind = $Kind; CreatedAtUtc = [datetime]::UtcNow.ToString('o')
        Commit = $commit; Files = Get-ReleaseInventory $payload
    }
    if ($Kind -eq 'Api') {
        if ($MigrationHash -cnotmatch '\A[a-f0-9]{64}\z') { throw 'API の DB 移行入力を確認できません。' }
        $manifest.MigrationHash = $MigrationHash
    }
    $file = Join-Path $Stage 'release.json'
    [IO.File]::WriteAllText($file, ($manifest | ConvertTo-Json -Compress -Depth 5))
    $id = Get-ReleaseHash $file
    [IO.Directory]::Move($Stage,(Join-Path $root $id))
    Write-Host "Dev 配布済み $Kind の確認候補を保存しました。版 ID $id"
    return $id
}

function Get-ReleaseRecord {
    param([string]$Kind,[string]$ReleaseId,[switch]$Verify,[switch]$RequireConfirmed,[string]$MigrationHash)
    if ($ReleaseId -cnotmatch '\A[a-f0-9]{64}\z') { throw "$Kind は Dev 配布済みの版 ID を指定してください。" }
    $dir = Join-Path (Get-ReleaseRoot $Kind) $ReleaseId
    $file = Join-Path $dir 'release.json'
    Assert-ReleasePath $file
    if ((Get-ReleaseHash $file) -cne $ReleaseId) { throw "$Kind の版情報が変化しています。" }
    $m = [IO.File]::ReadAllText($file) | ConvertFrom-Json -AsHashtable
    if ($m.Version -ne 1 -or $m.Kind -cne $Kind -or !$m.Files.Count) { throw '版の種別または内容が一致しません。' }
    $confirmed = Join-Path $dir 'confirmed.txt'
    Assert-ReleasePath $confirmed
    $date = if ([IO.File]::Exists($confirmed)) { [IO.File]::ReadAllText($confirmed) } else { '' }
    $parsed = [datetimeoffset]::MinValue
    if ($date -and ![datetimeoffset]::TryParse($date,[ref]$parsed)) { throw '確認記録の形式が正しくありません。' }
    if ($RequireConfirmed -and !$date) { throw "$Kind は未確認です。Dev でテスト後に確認を登録してください。" }
    if ($MigrationHash -and $m['MigrationHash'] -cne $MigrationHash) {
        throw 'Dev 候補作成時と DB 移行入力が一致しません。移行ツール・設定・SQL を照合し、必要な変更を含む候補を再作成してください。'
    }
    if ($Verify -or $RequireConfirmed) {
        $files = Get-ReleaseInventory (Join-Path $dir 'payload')
        if ($files.Count -ne $m.Files.Count) { throw "$Kind のファイル構成が変化しています。" }
        foreach ($name in $files.Keys) {
            if ($m.Files[$name] -cne $files[$name]) { throw "$Kind のファイルが変化しています。 $name" }
        }
    }
    $last = [IO.Directory]::GetFiles($dir,'prod-*.txt') | Sort-Object -Descending | Select-Object -First 1
    $created = if ($m.CreatedAtUtc -is [datetime]) { $m.CreatedAtUtc.ToUniversalTime().ToString('o') } else { [string]$m.CreatedAtUtc }
    return [pscustomobject]@{
        Kind=$Kind; ReleaseId=$ReleaseId; CreatedAtUtc=$created; Commit=[string]$m.Commit
        ConfirmedAtUtc=$date; DeployedAtUtc=$(if ($last) { Assert-ReleasePath $last; [IO.File]::ReadAllText($last) } else { '' })
    }
}

function Get-ReleaseCandidates([string]$Kind) {
    $root = Get-ReleaseRoot $Kind
    if (![IO.Directory]::Exists($root)) { return }
    Get-ChildItem -LiteralPath $root -Directory | Where-Object Name -CMatch '^[a-f0-9]{64}$' |
        ForEach-Object { Get-ReleaseRecord $Kind $_.Name } | Sort-Object CreatedAtUtc -Descending
}

function Confirm-ReleaseCandidate([string]$Kind,[string]$ReleaseId) {
    $record = Get-ReleaseRecord $Kind $ReleaseId -Verify
    if (!$record.ConfirmedAtUtc) {
        $path = Join-Path (Get-ReleaseRoot $Kind) "$ReleaseId/confirmed.txt"
        $record.ConfirmedAtUtc = [datetime]::UtcNow.ToString('o')
        $stream = [IO.File]::Open($path,'CreateNew','Write','None')
        try { $stream.Write([Text.Encoding]::UTF8.GetBytes($record.ConfirmedAtUtc)) } finally { $stream.Dispose() }
    }
    return $record
}

function Resolve-ConfirmedRelease([string]$Kind,[string]$ReleaseId) {
    $null = Get-ReleaseRecord $Kind $ReleaseId -RequireConfirmed
    return Join-Path (Get-ReleaseRoot $Kind) "$ReleaseId/payload"
}

function Write-ReleaseDeployment([string]$Kind,[string]$ReleaseId) {
    $dir = Join-Path (Get-ReleaseRoot $Kind) $ReleaseId
    $now = [datetime]::UtcNow
    $name = 'prod-' + $now.ToString('yyyyMMddHHmmssfffffff') + '.txt'
    [IO.File]::WriteAllText((Join-Path $dir $name), $now.ToString('o'))
    Write-Host "本番配布の完了を記録しました。$Kind $ReleaseId"
}

# 同じ UNC のホスト名と IP、API サーバー上の絶対パスを区別せず照合する。
function Get-FilebaseIdentity([string]$Path) {
    if (![IO.Path]::IsPathFullyQualified($Path)) { throw 'Filebase は絶対パスで指定してください。' }
    $full = [IO.Path]::GetFullPath($Path).TrimEnd('\','/')
    if ($full -match '^\\\\[^\\]+\\app-01\\(.+)$') { return Join-Path 'C:\app-01' $Matches[1] }
    return $full
}

function Read-ReleaseConfig([string]$Path) {
    try { return [IO.File]::ReadAllText($Path) | ConvertFrom-Json -AsHashtable -ErrorAction Stop }
    catch { throw "配布先の設定ファイルを確認できません。 $Path" }
}

function Get-IsolatedFilebaseTargets([string]$ConfigPath) {
    if (!$ConfigPath) { $ConfigPath = Join-Path $PSScriptRoot 'deploy-dev.local.json' }
    $shared = [IO.Path]::GetDirectoryName([IO.Path]::GetFullPath($ConfigPath))
    $dev = Read-ReleaseConfig $ConfigPath
    $prod = Read-ReleaseConfig (Join-Path $shared 'deploy-debug.local.json')
    $devRoot = Get-FilebaseIdentity $dev.fileDatabase.deployPath
    $prodRoot = Get-FilebaseIdentity $prod.fileDatabase.deployPath
    if ($devRoot -ine "$prodRoot-dev" -or [IO.Path]::GetFileName($prodRoot) -ine '40_filebase') {
        throw 'Dev と Prod の Filebase が未分離です。Dev の配布先と API の FileDatabase.RootPath を 40_filebase-dev に切り替えてください。'
    }
    foreach ($pair in @(@($dev,$devRoot,'AstralRecordApiDev'),@($prod,$prodRoot,'AstralRecordApi'))) {
        $cfg = $pair[0]
        $root = $pair[1]
        $site = [IO.Path]::GetFullPath($cfg.api.deployPath).TrimEnd('\','/')
        if (!$cfg.fileDatabase.enabled -or [IO.Path]::GetFileName($site) -ine $pair[2]) {
            throw '対象の API または Filebase の配布設定が環境と一致しません。'
        }
        $settings = Join-Path $site 'appsettings.json'
        Assert-ReleasePath $settings
        $api = Read-ReleaseConfig $settings
        if ((Get-FilebaseIdentity $api.FileDatabase.RootPath) -ine $root) {
            throw "$($pair[2]) の FileDatabase.RootPath が Filebase の配布先と一致しません。"
        }
        Assert-ReleasePath $cfg.fileDatabase.deployPath
        if (![IO.Directory]::Exists($cfg.fileDatabase.deployPath)) { throw "Filebase の配布先が存在しません。 $root" }
    }
    return @{ Dev=$dev; Prod=$prod }
}

function Assert-DevFilebaseIsolation([string]$ConfigPath) {
    $null = Get-IsolatedFilebaseTargets $ConfigPath
}

function Copy-DevFilebaseSnapshot([string]$Source,[string]$Destination) {
    if ([IO.Path]::GetFileName($Source.TrimEnd('\','/')) -ine '40_filebase') { throw 'マスタの同期元は 40_filebase を指定してください。' }
    foreach ($path in Get-ReleaseFiles $Source) {
        if ($path -match '^99\.work/|(^|/)\.' -or $path -notmatch '\.(ya?ml|json|md)$') { continue }
        if ($path -match '(^|/)(appsettings[^/]*|secrets?|token|credentials?)\.|\.local\.(json|ya?ml)$') {
            throw "Filebase に環境固有のファイルがあります。 $path"
        }
        Copy-ReleaseFile $Source $Destination $path
    }
    if (![IO.Directory]::Exists($Destination)) { throw '空の Filebase は配布できません。' }
}

function Set-MaintenanceReleaseSources {
    param([hashtable]$Config,[string]$MinestomReleaseId,[string]$FilebaseReleaseId,[bool]$IncludeFilebase)
    $Config.Remove('releaseRuntime')
    $Config.Remove('releaseFilebase')
    $hasRuntime = @($Config.distributions | Where-Object { $_.enabled -and $_.kind -in @('Runtime','Scripts') }).Count -gt 0
    if ($hasRuntime) {
        $Config.releaseRuntime = Resolve-ConfirmedRelease Minestom $MinestomReleaseId
    } elseif ($MinestomReleaseId) { throw 'Minestom の版を指定する場合は Runtime または Scripts を選択してください。' }
    if ($IncludeFilebase) {
        $source = Resolve-ConfirmedRelease Filebase $FilebaseReleaseId
        $targets = Get-IsolatedFilebaseTargets
        $prod = $targets.Prod
        if ((Get-FilebaseIdentity $Config.migration.apiSettingsPath) -ine (Get-FilebaseIdentity (Join-Path $prod.api.deployPath 'appsettings.json'))) {
            throw 'メンテナンス配布の API 設定が Prod と一致しません。'
        }
        $Config.releaseFilebase = @{ source=$source; destination=$prod.fileDatabase.deployPath }
    } elseif ($FilebaseReleaseId) { throw 'Filebase の版を指定する場合はフル実行とマスタ投入を有効にしてください。' }
}

function Save-MinestomRelease([string]$Project,[string]$Target) {
    $stage = New-ReleaseStage Minestom
    try {
        $payload = Join-Path $stage 'payload'
        foreach ($file in Get-MinestomDeploymentFiles) {
            $src = if ($file -eq 'server.jar' -or $file -like 'graal-compiler/*') { Join-Path $Project 'target' } else { $Project }
            $dest = Join-Path $Target $file
            Assert-ReleasePath $dest
            Copy-ReleaseFile $src $payload $file
            if ((Get-ReleaseHash $dest) -cne (Get-ReleaseHash (Join-Path $payload $file))) { throw "Dev の配置内容が異なります。 $file" }
        }
        $manifest = Read-ReleaseConfig (Join-Path $payload 'scripts/dist/current.json')
        foreach ($entry in $manifest.entries) {
            if ($entry.file -cnotmatch '\Abundles/[a-f0-9]{64}\.js\z') { throw 'スクリプトの参照先が不正です。' }
            $rel = 'scripts/dist/' + $entry.file
            $src = Join-Path $Target $rel
            Assert-ReleasePath $src
            if (![IO.File]::Exists((Join-Path $payload $rel))) { Copy-ReleaseFile $Target $payload $rel }
            if ((Get-ReleaseHash (Join-Path $payload $rel)) -ine $entry.sha256) { throw "Dev のバンドルが異なります。 $rel" }
        }
        $null = Save-ReleaseCandidate Minestom $stage
    } finally { Remove-ReleaseStage Minestom $stage }
}
