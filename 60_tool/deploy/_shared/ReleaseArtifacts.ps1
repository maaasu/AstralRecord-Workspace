# 成果物と操作履歴は分離する。配布時は manifest の ID と全ファイルを再確認する。
function Get-ReleaseRoot {
    param([ValidateSet('Api','Filebase','Minestom','World','Web')][string]$Kind)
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

function Assert-ReleaseInventory([string]$Kind,[string]$Payload,$Expected) {
    $files = Get-ReleaseInventory $Payload
    if ($files.Count -ne $Expected.Count) { throw "$Kind のファイル構成が変化しています。" }
    foreach ($name in $files.Keys) {
        if ($Expected[$name] -cne $files[$name]) { throw "$Kind のファイルが変化しています。 $name" }
    }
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
    Assert-ReleasePath $file
    [IO.File]::WriteAllText($file, ($manifest | ConvertTo-Json -Compress -Depth 5))
    $id = Get-ReleaseHash $file
    $destination = Join-Path $root $id
    $delays = @(80,160,320,640)
    # DEV-01 では配布直後の JAR が約 5 秒間使用中になる場合がある。
    if ($Kind -eq 'Minestom') { $delays += @(1000,2000,2000,3000,3000,4000) }
    for ($attempt = 0; ; $attempt++) {
        Assert-ReleasePath $destination
        if ([IO.File]::Exists($destination) -or [IO.Directory]::Exists($destination)) {
            throw "$Kind の版 ID $id は既に存在します。上書きせず中止しました。"
        }
        Assert-ReleasePath $file
        if ([IO.Directory]::GetFileSystemEntries($Stage).Length -ne 2) { throw "$Kind の保存領域の構成が変化しています。" }
        if ($attempt) {
            if ((Get-ReleaseHash $file) -cne $id) { throw "$Kind の版情報が変化しています。" }
            Assert-ReleaseInventory $Kind $payload $manifest.Files
        }
        try {
            [IO.Directory]::Move($Stage,$destination)
            break
        } catch {
            # Windows では、子ファイルが削除共有なしで開いている間も ERROR_ACCESS_DENIED になる。
            $failure = $_.Exception.GetBaseException()
            if ($attempt -ge $delays.Count -or
                ($failure -isnot [IO.IOException] -and $failure -isnot [UnauthorizedAccessException]) -or
                ($failure.HResult -band 0xffff) -notin @(5,32,33)) { throw }
        }
        Start-Sleep -Milliseconds $delays[$attempt]
    }
    Write-Host "$Kind の版を保存しました。版 ID $id"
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
    $legacy = $Kind -eq 'Minestom' -and !$m.Files.Contains('config/skilltree-definition.json')
    if ($Verify -or $RequireConfirmed) {
        if ($Kind -eq 'World') {
            $worldPath = Join-Path $dir 'payload/world.json'
            Assert-ReleasePath $worldPath
            Assert-WorldPlacementEvidence (Read-ReleaseConfig $worldPath)
        }
        if ($legacy) { throw 'スキルツリー定義を含まない旧版です。Dev 更新で新しい候補を作成してください。' }
        if ($Kind -eq 'Minestom' -and $m.Files.Contains('config/skilltree-runtime.json')) { throw '環境設定が混入した版です。' }
        Assert-ReleaseInventory $Kind (Join-Path $dir 'payload') $m.Files
    }
    $last = [IO.Directory]::GetFiles($dir,'prod-*.txt') | Sort-Object -Descending | Select-Object -First 1
    $created = if ($m.CreatedAtUtc -is [datetime]) { $m.CreatedAtUtc.ToUniversalTime().ToString('o') } else { [string]$m.CreatedAtUtc }
    return [pscustomobject]@{
        Kind=$Kind; ReleaseId=$ReleaseId; Legacy=$legacy; CreatedAtUtc=$created; Commit=[string]$m.Commit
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
    param([hashtable]$Config,[string]$MinestomReleaseId,[string]$FilebaseReleaseId,[bool]$IncludeFilebase,[string]$WorldReleaseId)
    $Config.Remove('releaseWorld')
    $Config.Remove('releaseRuntime')
    $Config.Remove('releaseFilebase')
    $hasRuntime = @($Config.distributions | Where-Object { $_.enabled -and $_.kind -in @('Runtime','Scripts') }).Count -gt 0
    if ($hasRuntime) {
        $Config.releaseRuntime = Resolve-ConfirmedRelease Minestom $MinestomReleaseId
    } elseif ($MinestomReleaseId) { throw 'Minestom の版を指定する場合は Runtime または Scripts を選択してください。' }
    $prodRoot = (Get-MaintenanceEnvironments $Config).Prod.RootPath
    Assert-ProdPlacementTarget $prodRoot
    if ($hasRuntime) { $null = Get-ValidatedSkillRuntime $prodRoot }
    $world = @($Config.distributions | Where-Object { $_.enabled -and $_.kind -eq 'World' }).Count -gt 0
    if ($world -or (Test-MaintenanceHasWorldPlacementSync $Config)) {
        $payload = Resolve-ConfirmedRelease World $WorldReleaseId
        $Config.releaseWorld = Read-ReleaseConfig (Join-Path $payload 'world.json')
        Assert-WorldRelease $Config -ResumeWorldId $WorldReleaseId
    } elseif ($WorldReleaseId) { throw 'ワールド版を指定する場合は地形または配置 DB を選択してください。' }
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
        $runtime = Get-ValidatedSkillRuntime $Target
        $definition = 'config/skilltree-definition.json'
        Copy-ReleaseFile $Target $payload $definition
        if ((Get-ReleaseHash (Join-Path $payload $definition)) -cne $runtime.generation -or
            (Get-ReleaseHash (Join-Path $Project 'target/skilltree-definition.json')) -cne $runtime.generation) {
            throw 'Dev の定義と今回のビルドの世代が異なります。'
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

function Assert-ProdPlacementTarget([string]$Root) {
    $path = Join-Path $Root 'config/api.json'
    Assert-ReleasePath $path
    $api = Read-ReleaseConfig $path
    $target = $null
    if ($api['server_id'] -ine 'prod' -or $api['placement_environment'] -cne 'channels' -or
        ![uri]::TryCreate([string]$api['placement_base'],[UriKind]::Absolute,[ref]$target) -or
        $target.Scheme -ne 'https' -or $target.Port -ne 444 -or $target.UserInfo -or
        $target.Query -or $target.Fragment -or $target.AbsolutePath.TrimEnd('/') -ne '/api' -or
        $target.AbsoluteUri.TrimEnd('/') -ine ([string]$api['api_base']).TrimEnd('/')) {
        throw 'Prod の config/api.json は server_id=prod、placement_environment=channels、placement_base は本番 api_base（HTTPS 444 /api）と同じ値にしてください。'
    }
}

function Get-ValidatedSkillRuntime([string]$Root) {
    $path = Join-Path $Root 'config/skilltree-runtime.json'
    $definition = Join-Path $Root 'config/skilltree-definition.json'
    Assert-ReleasePath $path
    Assert-ReleasePath $definition
    $runtime = Read-ReleaseConfig $path
    if ([string]::IsNullOrWhiteSpace($runtime['runtime_key']) -or $runtime['generation'] -cne (Get-ReleaseHash $definition) -or
        $runtime['publication_revision'] -notmatch '^[1-9][0-9]*$') {
        throw 'スキルツリーの現行定義・世代・公開番号または環境固有の設定が不整合です。'
    }
    return $runtime
}

function New-WorldRelease([hashtable]$Config) {
    $envs = Get-MaintenanceEnvironments $Config
    $world = @{ worlds = @{}; placementRevision = $null; placementApi = $null }
    foreach ($option in Get-MaintenanceDistributionOptions $Config) {
        if ($option.kind -eq 'World') {
            $entry = $Config.distributions | Where-Object id -CEQ $option.id
            $dir = Resolve-MaintenanceChild $envs.Dev.RootPath $entry.relativePath
            if (![IO.File]::Exists((Join-Path $dir 'level.dat'))) { throw "ワールドに level.dat がありません。 $dir" }
            $world.worlds[$entry.id] = @{
                path = $entry.relativePath
                digest = Get-SkillTreeMigrationSha256 (Get-MaintenanceManifest $dir -World)
            }
        }
    }
    if (Test-MaintenanceHasWorldPlacementSync $Config) {
        $placement = Invoke-MaintenanceWorldPlacementSync $Config.worldPlacementSync -ReadOnly
        foreach ($key in $placement.Keys) { $world[$key] = $placement[$key] }
    }
    if (!$world.worlds.Count -and !$world.placementRevision) { throw 'ワールド地形または配置 DB 同期を有効にしてください。' }
    $stage = New-ReleaseStage World
    try {
        $payload = Join-Path $stage 'payload'
        $null = [IO.Directory]::CreateDirectory($payload)
        Write-MaintenanceJson $world (Join-Path $payload 'world.json')
        Save-ReleaseCandidate World $stage
    } finally { Remove-ReleaseStage World $stage }
}

function Assert-WorldPlacementEvidence($Evidence, [switch]$Required) {
    if (!$Required -and !$Evidence['placementRevision']) { return }
    if (!$Evidence['placementApi'] -or $Evidence['placementRevision'] -cnotmatch '\A[0-9]+\z' -or
        $Evidence['placementChannelRevision'] -cnotmatch '\A[0-9]+\z' -or
        $Evidence['placementSha256'] -cnotmatch '\A[a-f0-9]{64}\z' -or
        $Evidence['placementChannelSha256'] -cnotmatch '\A[a-f0-9]{64}\z') {
        throw '両環境の配置確認情報を含まない版です。配置 API 更新後にワールド版を再作成してください。'
    }
}

# 同期後、起動待機中などに中断した実行は、同期で進んだ本番 revision とコピー済みの内容を確認する。
# 配布処理そのものはこの緩和を使わず、毎回候補の値を要求する。
function Get-PendingPlacementEvidence([hashtable]$Config, [string]$WorldReleaseId) {
    $original = $Config.releaseWorld
    if (!$WorldReleaseId -or !$Config['workflow']) { return $original }
    $root = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
    $runRoot = Resolve-MaintenanceWorkflowRunRoot -ToolRoot $root -ConfiguredRunRoot $Config.workflow['runRoot'] `
        -ConfigPath (Join-Path $root 'deploy/maintenance/maintenance.local.json')
    $pending = Get-PendingUpdateRun $runRoot
    if (!$pending) { return $original }
    $record = Join-Path $pending.Directory 'world-placement-sync-result.json'
    if (![IO.File]::Exists($record)) { return $original }
    Assert-ReleasePath $record
    $saved = Read-ReleaseConfig $record
    if ($saved['worldReleaseId'] -cne $WorldReleaseId -or $saved['baseUrl'] -cne $original.placementApi -or
        $saved['expectedDevRevision'] -cne $original.placementRevision -or
        $saved['expectedChannelRevision'] -cne $original.placementChannelRevision -or
        $saved['newChannelRevision'] -cne [string]([long]$original.placementChannelRevision + 1L)) {
        throw '中断した配置同期の記録と確認版が異なります。元の版と実行記録を確認してください。'
    }
    $after = $original.Clone()
    $after.placementChannelRevision = $saved.newChannelRevision
    $after.placementChannelSha256 = $original.placementSha256
    return $after
}

function Assert-WorldRelease([hashtable]$Config, [string]$ResumeWorldId) {
    $evidence = $Config['releaseWorld']
    $dev = (Get-MaintenanceEnvironments $Config).Dev.RootPath
    foreach ($entry in $Config.distributions) {
        if (!$entry.enabled -or $entry.kind -cne 'World') { continue }
        $dir = Resolve-MaintenanceChild $dev $entry.relativePath
        if (!$evidence -or !$evidence.worlds[$entry.id] -or $evidence.worlds[$entry.id].path -cne $entry.relativePath -or
            $evidence.worlds[$entry.id].digest -cne (Get-SkillTreeMigrationSha256 (Get-MaintenanceManifest $dir -World))) {
            throw "確認したワールドと異なります。 $($entry.id) の候補を再作成してください。"
        }
    }
    if (Test-MaintenanceHasWorldPlacementSync $Config) {
        if (!$evidence) { throw 'ワールド版を再作成してください。' }
        Assert-WorldPlacementEvidence $evidence -Required
        $expected = Get-PendingPlacementEvidence $Config $ResumeWorldId
        Invoke-MaintenanceWorldPlacementSync $Config.worldPlacementSync -ReadOnly -ExpectedPlacement $expected
    }
}
