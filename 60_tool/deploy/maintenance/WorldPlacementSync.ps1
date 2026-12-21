#requires -Version 7.0
Set-StrictMode -Version Latest

function ConvertTo-MaintenanceWorldPlacementSyncConfig {
    param([Parameter(Mandatory)] $Config)

    $enabled = Get-SkillTreeMigrationValue $Config 'enabled'
    if ($enabled -isnot [bool]) { throw 'worldPlacementSync.enabled must be boolean.' }

    $baseUrl = Get-SkillTreeMigrationRequiredString (Get-SkillTreeMigrationValue $Config 'baseUrl') 'worldPlacementSync.baseUrl'
    $uri = $null
    if (-not [Uri]::TryCreate($baseUrl, [UriKind]::Absolute, [ref]$uri)) {
        throw 'worldPlacementSync.baseUrl must be an absolute URI.'
    }
    $isLoopbackHttp = $uri.Scheme -eq 'http' -and ($uri.IsLoopback -or $uri.Host -in @('localhost', '127.0.0.1', '::1'))
    if ($uri.Scheme -ne 'https' -and -not $isLoopbackHttp) {
        throw 'worldPlacementSync.baseUrl must use HTTPS or loopback HTTP.'
    }
    if ($uri.UserInfo -or $uri.Query -or $uri.Fragment) {
        throw 'worldPlacementSync.baseUrl must not contain user info, query, or fragment.'
    }

    $allowPrivateTls = Get-SkillTreeMigrationValue $Config 'allowPrivateApiInsecureTls'
    if ($null -eq $allowPrivateTls) { $allowPrivateTls = $false }
    if ($allowPrivateTls -isnot [bool]) { throw 'worldPlacementSync.allowPrivateApiInsecureTls must be boolean.' }
    if ($allowPrivateTls -and !(Test-SkillTreePrivateApiUri $uri)) {
        throw 'worldPlacementSync.allowPrivateApiInsecureTls requires an HTTPS private/loopback literal IP.'
    }

    $apiEnv = Get-SkillTreeMigrationRequiredString (Get-SkillTreeMigrationValue $Config 'apiKeyEnvironmentVariable') 'worldPlacementSync.apiKeyEnvironmentVariable'
    $syncEnv = Get-SkillTreeMigrationRequiredString (Get-SkillTreeMigrationValue $Config 'syncKeyEnvironmentVariable') 'worldPlacementSync.syncKeyEnvironmentVariable'
    if ($apiEnv -notmatch '^[A-Za-z_][A-Za-z0-9_]*$' -or $syncEnv -notmatch '^[A-Za-z_][A-Za-z0-9_]*$') {
        throw 'worldPlacementSync environment variable names are invalid.'
    }

    $apiSettingsPath = Get-SkillTreeMigrationValue $Config 'apiSettingsPath'
    if ($null -ne $apiSettingsPath -and $apiSettingsPath -isnot [string]) {
        throw 'worldPlacementSync.apiSettingsPath must be a string.'
    }
    if (![string]::IsNullOrWhiteSpace($apiSettingsPath) -and ![IO.Path]::IsPathFullyQualified($apiSettingsPath)) {
        throw 'worldPlacementSync.apiSettingsPath must be an absolute path.'
    }

    return [pscustomobject][ordered]@{
        Enabled = $enabled
        BaseUrl = $uri.AbsoluteUri.TrimEnd('/')
        AllowPrivateApiInsecureTls = $allowPrivateTls
        ApiSettingsPath = $apiSettingsPath
        ApiKeyEnvironmentVariable = $apiEnv
        SyncKeyEnvironmentVariable = $syncEnv
    }
}

function Get-MaintenanceWorldPlacementSyncCredentials {
    param([Parameter(Mandatory)] $SyncConfig)

    $apiKey = [Environment]::GetEnvironmentVariable($SyncConfig.ApiKeyEnvironmentVariable)
    $syncKey = [Environment]::GetEnvironmentVariable($SyncConfig.SyncKeyEnvironmentVariable)
    if ((![string]::IsNullOrWhiteSpace($SyncConfig.ApiSettingsPath)) -and
        ([string]::IsNullOrWhiteSpace($apiKey) -or [string]::IsNullOrWhiteSpace($syncKey))) {
        Assert-MaintenanceNoLinks $SyncConfig.ApiSettingsPath
        if (!(Test-Path -LiteralPath $SyncConfig.ApiSettingsPath -PathType Leaf)) {
            throw "API settings file for worldPlacementSync was not found: $($SyncConfig.ApiSettingsPath)"
        }
        try {
            $settings = Get-Content -Raw -Encoding UTF8 -LiteralPath $SyncConfig.ApiSettingsPath | ConvertFrom-Json -AsHashtable
        } catch {
            throw 'worldPlacementSync の apiSettingsPath を読み取れません。appsettings.json の形式を確認してください。'
        }
        if ($settings -isnot [Collections.IDictionary]) {
            throw 'worldPlacementSync の apiSettingsPath は JSON オブジェクトである必要があります。'
        }
        if ([string]::IsNullOrWhiteSpace($apiKey) -and $settings.ContainsKey('ApiKey') -and $settings['ApiKey'] -is [Collections.IDictionary]) {
            $apiKey = [string]$settings['ApiKey']['Key']
        }
        if ([string]::IsNullOrWhiteSpace($syncKey) -and $settings.ContainsKey('WorldPlacements') -and $settings['WorldPlacements'] -is [Collections.IDictionary]) {
            $syncKey = [string]$settings['WorldPlacements']['SyncKey']
        }
    }
    if ([string]::IsNullOrWhiteSpace($apiKey)) {
        throw "World placement sync requires API key ($($SyncConfig.ApiKeyEnvironmentVariable) or ApiKey:Key in apiSettingsPath)."
    }
    if ([string]::IsNullOrWhiteSpace($syncKey)) {
        throw "World placement sync requires SyncKey ($($SyncConfig.SyncKeyEnvironmentVariable) or WorldPlacements:SyncKey in apiSettingsPath)."
    }
    return [pscustomobject]@{
        ApiKey = $apiKey.Trim()
        SyncKey = $syncKey.Trim()
    }
}

function Invoke-MaintenanceWorldPlacementSync {
    param(
        [Parameter(Mandatory)] $SyncConfig,
        [string] $RunDirectory,
        [scriptblock] $HttpInvoker,
        [switch] $ReadOnly,
        [System.Collections.IDictionary] $ExpectedPlacement,
        [string] $WorldReleaseId
    )

    $normalized = ConvertTo-MaintenanceWorldPlacementSyncConfig $SyncConfig
    if (!$normalized.Enabled) {
        throw 'worldPlacementSync is disabled in configuration.'
    }
    $credentials = Get-MaintenanceWorldPlacementSyncCredentials $normalized
    $readHeaders = @{ 'X-Api-Key' = $credentials.ApiKey }
    $syncHeaders = @{
        'X-Api-Key' = $credentials.ApiKey
        'X-World-Placement-Key' = $credentials.SyncKey
    }

    $invoke = if ($HttpInvoker) {
        $HttpInvoker
    } else {
        {
            param([string]$Method, [string]$Uri, [hashtable]$Headers, $Body)
            $tls = Get-SkillTreeTlsRequestOptions -Uri $Uri -ApiBaseUrl $normalized.BaseUrl -AllowPrivateApiInsecureTls:$normalized.AllowPrivateApiInsecureTls
            $params = @{
                Method = $Method
                Uri = $Uri
                Headers = $Headers
                MaximumRedirection = 0
                TimeoutSec = 30
                SkipHttpErrorCheck = $true
                ErrorAction = 'Stop'
            }
            if ($tls['SkipCertificateCheck']) { $params.SkipCertificateCheck = $true }
            if ($tls['NoProxy']) { $params.NoProxy = $true }
            if ($null -ne $Body) {
                $params.ContentType = 'application/json; charset=utf-8'
                $params.Body = ($Body | ConvertTo-Json -Depth 10 -Compress)
            }
            $response = Invoke-WebRequest @params
            $statusCode = [int]$response.StatusCode
            if ($statusCode -ne 200) {
                switch ($statusCode) {
                    401 { throw "WorldPlacement API authentication failed (HTTP 401) for $Method $Uri." }
                    403 { throw "WorldPlacement API access denied (HTTP 403) for $Method $Uri." }
                    404 { throw "WorldPlacement API endpoint not found (HTTP 404) for $Method $Uri." }
                    409 { throw "WorldPlacement revision conflict (HTTP 409) for $Method $Uri. Retry after stopping concurrent edits." }
                    503 { throw "WorldPlacement database is not configured or unavailable (HTTP 503) for $Method $Uri." }
                    default { throw "WorldPlacement API request failed (HTTP $statusCode) for $Method $Uri." }
                }
            }
            try { return ($response.Content | ConvertFrom-Json -AsHashtable) }
            catch { throw "WorldPlacement API returned invalid JSON for $Method $Uri." }
        }
    }

    $devUri = "$($normalized.BaseUrl)/api/world-placements/dev"
    $channelsUri = "$($normalized.BaseUrl)/api/world-placements/channels"
    $syncUri = "$($normalized.BaseUrl)/api/world-placements/sync"

    Write-Host "Reading Dev and Prod world placement revisions from $($normalized.BaseUrl)..."
    $devSnapshot = & $invoke 'GET' $devUri $readHeaders $null
    $channelSnapshot = & $invoke 'GET' $channelsUri $readHeaders $null
    $devRevision = [string](Get-SkillTreeMigrationValue $devSnapshot 'revision')
    $channelRevision = [string](Get-SkillTreeMigrationValue $channelSnapshot 'revision')
    if ($devRevision -notmatch '^\d+$' -or $channelRevision -notmatch '^\d+$') {
        throw 'Failed to read valid dev/channels world placement revisions.'
    }

    $devHash = [string](Get-SkillTreeMigrationValue $devSnapshot 'contentSha256')
    $channelHash = [string](Get-SkillTreeMigrationValue $channelSnapshot 'contentSha256')
    if ($devHash -cnotmatch '\A[a-f0-9]{64}\z' -or $channelHash -cnotmatch '\A[a-f0-9]{64}\z') {
        throw '配置 API が両環境の内容ハッシュを返しません。API を更新してからワールド版を再作成してください。'
    }
    $observed = @{
        placementApi = $normalized.BaseUrl
        placementRevision = $devRevision
        placementSha256 = $devHash
        placementChannelRevision = $channelRevision
        placementChannelSha256 = $channelHash
    }
    if ($ReadOnly -and $null -eq $ExpectedPlacement) { return $observed }
    foreach ($key in $observed.Keys) {
        if (!$ExpectedPlacement -or $observed[$key] -cne $ExpectedPlacement[$key]) {
            throw 'Dev または本番の配置 API・revision・内容ハッシュが確認時と異なります。差分を確認してワールド版を再作成してください。'
        }
    }
    if ($ReadOnly) { return }
    if (!$RunDirectory -or $WorldReleaseId -cnotmatch '\A[a-f0-9]{64}\z') { throw '配置同期の実行記録またはワールド版がありません。' }
    # 最後の照会値を新たな承認値とせず、必ず候補に記録された 4 項目を送信する。
    $request = [ordered]@{
        expectedDevRevision = $ExpectedPlacement.placementRevision
        expectedChannelRevision = $ExpectedPlacement.placementChannelRevision
        expectedDevSha256 = $ExpectedPlacement.placementSha256
        expectedChannelSha256 = $ExpectedPlacement.placementChannelSha256
    }

    $startedPath = Join-Path $RunDirectory 'world-placement-sync-started.json'
    Write-MaintenanceJson ([ordered]@{
        startedAtUtc = [DateTime]::UtcNow.ToString('o')
        baseUrl = $normalized.BaseUrl
        expectedDevRevision = $devRevision
        expectedChannelRevision = $channelRevision
    }) $startedPath

    Write-Host "Syncing WorldPlacementDevDB (rev $devRevision) -> WorldPlacementDB (rev $channelRevision)..."
    $result = & $invoke 'POST' $syncUri $syncHeaders $request
    $newRevision = [string](Get-SkillTreeMigrationValue $result 'revision')
    if ($newRevision -notmatch '^\d+$') {
        throw 'WorldPlacementDB sync returned an invalid revision.'
    }
    $placementsRaw = Get-SkillTreeMigrationValue $result 'placements'
    $placementCount = if ($null -eq $placementsRaw) { 0 }
        elseif ($placementsRaw -is [System.Collections.ICollection]) { $placementsRaw.Count }
        else { @($placementsRaw).Count }
    $resultRecord = [ordered]@{
        worldReleaseId = $WorldReleaseId
        completedAtUtc = [DateTime]::UtcNow.ToString('o')
        baseUrl = $normalized.BaseUrl
        expectedDevRevision = $devRevision
        expectedChannelRevision = $channelRevision
        newChannelRevision = $newRevision
        placementCount = $placementCount
    }
    Write-MaintenanceJson $resultRecord (Join-Path $RunDirectory 'world-placement-sync-result.json')
    Write-Host "WorldPlacementDB sync completed: revision $channelRevision -> $newRevision ($placementCount placements)."
    return $resultRecord
}
