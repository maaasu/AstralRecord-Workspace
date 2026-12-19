#requires -Version 7.0
# Shared workflow; optional Dev-only callbacks use the existing Control reservation.
Set-StrictMode -Version Latest

. (Join-Path $PSScriptRoot 'Distribution.ps1')
. (Join-Path $PSScriptRoot 'SkillTreeMigration.ps1')
. (Join-Path $PSScriptRoot 'WorkflowRecovery.ps1')

function Get-UpdateWorkflowValue {
    param([Parameter(Mandatory)] $Object, [Parameter(Mandatory)][string] $Name)

    if ($Object -is [System.Collections.IDictionary]) { return $Object[$Name] }
    $property = $Object.PSObject.Properties[$Name]
    if ($null -eq $property) { return $null }
    return $property.Value
}

function Save-UpdateWorkflowJson {
    param([Parameter(Mandatory)] $Value, [Parameter(Mandatory)][string] $Path)
    Write-MaintenanceJson $Value $Path
    Write-MaintenanceDiagnostic 'state.saved' @{file=[IO.Path]::GetFileName($Path); status=(Get-UpdateWorkflowValue $Value 'status')}
}

function Get-UpdateWorkflowRunDirectory {
    param([Parameter(Mandatory)][string] $RunRoot, [Parameter(Mandatory)][string] $RelativeRunDirectory)

    # Only a generated leaf name is persisted. Do not permit a state file to select another path.
    if ($RelativeRunDirectory -notmatch '^run-\d{8}T\d{6}Z-[a-f0-9]{32}$') {
        throw 'The active workflow run name is invalid.'
    }
    $path = Get-MaintenanceAbsolutePath (Join-Path $RunRoot $RelativeRunDirectory)
    if (!$path.StartsWith($RunRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
        throw 'The active workflow run escapes runRoot.'
    }
    return $path
}

function New-UpdateWorkflowRunDirectory {
    param([Parameter(Mandatory)][string] $RunRoot, [string]$PreferredRunDirectory='')
    $relative = if ($PreferredRunDirectory) {
        if ([IO.Path]::GetDirectoryName([IO.Path]::GetFullPath($PreferredRunDirectory)) -ine [IO.Path]::GetFullPath($RunRoot).TrimEnd('\','/')) { throw 'Preferred run path is outside runRoot.' }
        [IO.Path]::GetFileName($PreferredRunDirectory)
    } else { 'run-{0}-{1}' -f [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ'), [Guid]::NewGuid().ToString('N') }
    $path = Get-UpdateWorkflowRunDirectory $RunRoot $relative
    New-Item -ItemType Directory -Path $path -ErrorAction Stop | Out-Null
    return [pscustomobject]@{ Relative = $relative; Path = $path }
}

function Assert-UpdateWorkflowInputs {
    param(
        [Parameter(Mandatory)][hashtable] $WorkflowConfig,
        $MigrationConfig,
        [Parameter(Mandatory)][string] $ConfigurationFingerprint,
        [AllowEmptyCollection()][string[]] $ServerRoots = @(),
        [switch] $DeploymentOnly,
        [switch] $SkipServerRootsCheck
    )

    if ($ConfigurationFingerprint -notmatch '^[0-9a-f]{64}$') { throw 'ConfigurationFingerprint must be a lowercase SHA-256 hash.' }
    foreach ($name in @('runRoot','startupTimeoutSeconds','pollIntervalSeconds','seedMasterData')) {
        if (!$WorkflowConfig.ContainsKey($name)) { throw "WorkflowConfig.$name is required." }
    }
    if ($WorkflowConfig.runRoot -isnot [string]) { throw 'WorkflowConfig.runRoot must be a string.' }
    $runRoot = Get-MaintenanceAbsolutePath $WorkflowConfig.runRoot
    if ((Test-Path -LiteralPath $runRoot) -and !(Test-Path -LiteralPath $runRoot -PathType Container)) { throw 'WorkflowConfig.runRoot must be a directory.' }
    if (($WorkflowConfig.startupTimeoutSeconds -isnot [int] -and $WorkflowConfig.startupTimeoutSeconds -isnot [long]) -or $WorkflowConfig.startupTimeoutSeconds -lt 1 -or $WorkflowConfig.startupTimeoutSeconds -gt 86400) {
        throw 'WorkflowConfig.startupTimeoutSeconds must be an integer from 1 through 86400.'
    }
    if (($WorkflowConfig.pollIntervalSeconds -isnot [int] -and $WorkflowConfig.pollIntervalSeconds -isnot [long]) -or $WorkflowConfig.pollIntervalSeconds -lt 1 -or $WorkflowConfig.pollIntervalSeconds -gt 60) {
        throw 'WorkflowConfig.pollIntervalSeconds must be an integer from 1 through 60.'
    }
    if ($WorkflowConfig.seedMasterData -isnot [bool]) { throw 'WorkflowConfig.seedMasterData must be boolean.' }
    if (!$SkipServerRootsCheck) {
        if (!$ServerRoots -or $ServerRoots.Count -eq 0) { throw 'ServerRoots must include every server root and important source directory.' }
        foreach ($serverRootValue in $ServerRoots) {
            $serverRoot = Get-MaintenanceAbsolutePath $serverRootValue
            if (!(Test-Path -LiteralPath $serverRoot -PathType Container)) { throw "Missing server/source root: $serverRoot" }
            if (Test-MaintenanceOverlap $runRoot $serverRoot) { throw 'Workflow runRoot overlaps a server root or source directory.' }
        }
    }

    if ($DeploymentOnly) {
        return [pscustomobject]@{ RunRoot=$runRoot; Migration=$null; ApiKey=''; MigrationKey='' }
    }
    if ($null -eq $MigrationConfig) { throw 'MigrationConfig is required.' }
    $normalizedMigration = ConvertTo-SkillTreeRuntimeConfig $MigrationConfig
    if (!$normalizedMigration.Enabled) { throw 'migration.enabled must be true for patch publication in the update workflow.' }
    $credentials=Get-SkillTreeMigrationCredentials $normalizedMigration
    return [pscustomobject]@{ RunRoot=$runRoot; Migration=$normalizedMigration; ApiKey=$credentials.ApiKey; MigrationKey=$credentials.MigrationKey }
}

function Test-UpdateWorkflowTransientTransportFailure([Exception] $Exception) {
    $retryable = $false
    while ($null -ne $Exception) {
        if ($Exception -is [System.Security.Authentication.AuthenticationException]) { return $false }
        if ($Exception -is [System.Net.Http.HttpRequestException] -or $Exception.GetType().FullName -eq 'System.Net.Http.HttpIOException') {
            if ($null -ne (Get-UpdateWorkflowValue $Exception 'StatusCode')) { return $false }
            $requestError = [string](Get-UpdateWorkflowValue $Exception 'HttpRequestError')
            if ($requestError -in @('ConnectionError', 'ResponseEnded')) { $retryable=$true }
            elseif ($requestError -and $requestError -notin @('Unknown', 'NameResolutionError')) { return $false }
        }
        if ($Exception -is [TimeoutException] -or ($Exception -is [System.Net.Sockets.SocketException] -and
            [string]$Exception.SocketErrorCode -in @('TimedOut', 'ConnectionReset', 'ConnectionAborted', 'ConnectionRefused', 'NetworkDown', 'NetworkUnreachable', 'HostDown', 'HostUnreachable', 'TryAgain'))) {
            $retryable=$true
        }
        $Exception = $Exception.InnerException
    }
    return $retryable
}

function Invoke-UpdateWorkflowStartupRead([string] $Uri, [hashtable] $Headers, [hashtable] $TlsOptions, [datetime] $DeadlineUtc) {
    # WebCmdlet connection and idle timeouts do not bound a response body that keeps sending bytes.
    $handler = [System.Net.Http.HttpClientHandler]::new()
    $client = $request = $timeout = $response = $null
    try {
        $handler.AllowAutoRedirect = $false
        $handler.AutomaticDecompression = [System.Net.DecompressionMethods]'GZip, Deflate, Brotli'
        if ($TlsOptions['NoProxy']) { $handler.UseProxy = $false }
        if ($TlsOptions['SkipCertificateCheck']) {
            $handler.ServerCertificateCustomValidationCallback = [System.Net.Http.HttpClientHandler]::DangerousAcceptAnyServerCertificateValidator
        }
        $client = [System.Net.Http.HttpClient]::new($handler, $false)
        $client.Timeout = [Threading.Timeout]::InfiniteTimeSpan
        $request = [System.Net.Http.HttpRequestMessage]::new([System.Net.Http.HttpMethod]::Get, $Uri)
        foreach ($name in $Headers.Keys) { $request.Headers.Add($name, [string]$Headers[$name]) }

        $remaining = $DeadlineUtc - [DateTime]::UtcNow
        if ($remaining -le [TimeSpan]::Zero) { throw [TimeoutException]::new('The startup readiness deadline elapsed.') }
        $timeout = [Threading.CancellationTokenSource]::new([TimeSpan]::FromMilliseconds([Math]::Min(120000, $remaining.TotalMilliseconds)))
        $response = $client.SendAsync($request, [System.Net.Http.HttpCompletionOption]::ResponseHeadersRead, $timeout.Token).GetAwaiter().GetResult()
        $content = $null
        if ([int]$response.StatusCode -eq 200) {
            # A non-success status is authoritative once its headers arrive. Only buffer a successful runtime body.
            $buffer = [byte[]]::new(256KB + 1)
            $length = 0
            $stream = $response.Content.ReadAsStreamAsync().GetAwaiter().GetResult()
            while ($length -lt $buffer.Length) {
                $read = $stream.ReadAsync($buffer, $length, $buffer.Length - $length, $timeout.Token).GetAwaiter().GetResult()
                if ($read -eq 0) { break }
                $length += $read
            }
            if ($length -gt 256KB) { throw 'The startup readiness response exceeded its size limit.' }
            $buffered = [System.Net.Http.ByteArrayContent]::new($buffer, 0, $length)
            try {
                $buffered.Headers.ContentType = $response.Content.Headers.ContentType
                $content = $buffered.ReadAsStringAsync().GetAwaiter().GetResult()
            } finally { $buffered.Dispose() }
        }
        return [pscustomobject]@{StatusCode=[int]$response.StatusCode;Content=$content}
    } catch {
        if ($timeout -and $timeout.IsCancellationRequested) {
            $failure = $_.Exception
            while ($failure -and $failure -isnot [OperationCanceledException]) { $failure = $failure.InnerException }
            if ($failure) { throw [TimeoutException]::new('The startup readiness request timed out.') }
        }
        throw
    } finally {
        if ($response) { $response.Dispose() }
        if ($timeout) { $timeout.Dispose() }
        if ($request) { $request.Dispose() }
        if ($client) { $client.Dispose() }
        $handler.Dispose()
    }
}

function Invoke-UpdateWorkflowHttp {
    param([Parameter(Mandatory)][string] $Method, [Parameter(Mandatory)][string] $Uri, [Parameter(Mandatory)][hashtable] $Headers, $Body,
        [string] $ApiBaseUrl, [switch] $AllowPrivateApiInsecureTls, [datetime] $StartupPollDeadlineUtc = [DateTime]::MinValue)

    try {
        $parameters = @{ Method=$Method; Uri=$Uri; Headers=$Headers; SkipHttpErrorCheck=$true; MaximumRedirection=0; TimeoutSec=120; ErrorAction='Stop' }
        $tlsOptions=Get-SkillTreeTlsRequestOptions -Uri $Uri -ApiBaseUrl $ApiBaseUrl -AllowPrivateApiInsecureTls:$AllowPrivateApiInsecureTls
        foreach ($key in $tlsOptions.Keys) { $parameters[$key]=$tlsOptions[$key] }
        if ($null -ne $Body) { $parameters.ContentType='application/json'; $parameters.Body=($Body | ConvertTo-Json -Depth 40 -Compress) }
        $startupPoll = $Method -eq 'GET' -and $StartupPollDeadlineUtc -ne [DateTime]::MinValue
        try {
            $response = if ($startupPoll) { Invoke-UpdateWorkflowStartupRead $Uri $Headers $tlsOptions $StartupPollDeadlineUtc }
                else { Invoke-WebRequest @parameters }
        }
        catch {
            if ($startupPoll -and (Test-UpdateWorkflowTransientTransportFailure $_.Exception)) {
                return [pscustomobject]@{ TransientTransportFailure=$true }
            }
            throw
        }
        $content = $response.Content
        $parsed = $null
        if ($response.StatusCode -eq 200 -and ![string]::IsNullOrWhiteSpace($content)) {
            try { $parsed = $content | ConvertFrom-Json -Depth 40 } catch { throw 'The API response JSON was invalid.' }
        }
        return [pscustomobject]@{ StatusCode=[int]$response.StatusCode; Body=$parsed }
    } catch {
        # Do not include HTTP bodies, request headers, URIs, or exception text: they can contain credentials.
        throw 'The update workflow API request failed.'
    }
}

function Invoke-UpdateWorkflowRequest {
    param([Parameter(Mandatory)][scriptblock] $Invoker, [Parameter(Mandatory)][string] $Method, [Parameter(Mandatory)][string] $Uri,
        [Parameter(Mandatory)][hashtable] $Headers, $Body, [datetime] $StartupPollDeadlineUtc = [DateTime]::MinValue)

    $arguments = @{ Method=$Method; Uri=$Uri; Headers=$Headers; Body=$Body }
    $startupPoll = $Method -eq 'GET' -and $StartupPollDeadlineUtc -ne [DateTime]::MinValue
    if ($startupPoll) { $arguments.StartupPollDeadlineUtc=$StartupPollDeadlineUtc }
    try { $result = & $Invoker @arguments }
    catch {
        if ($startupPoll -and (Test-UpdateWorkflowTransientTransportFailure $_.Exception)) {
            return [pscustomobject]@{ TransientTransportFailure=$true }
        }
        throw 'The update workflow API request failed.'
    }
    if ($null -eq $result) { throw 'The update workflow API request returned no result.' }
    if ($startupPoll -and (Get-UpdateWorkflowValue $result 'TransientTransportFailure') -eq $true) { return $result }
    $status = Get-UpdateWorkflowValue $result 'StatusCode'
    if ($null -eq $status) { return [pscustomobject]@{ StatusCode=200; Body=$result } } # test/mock contract
    try { $numericStatus = [int]$status } catch { throw 'The update workflow API response status was invalid.' }
    return [pscustomobject]@{ StatusCode=$numericStatus; Body=(Get-UpdateWorkflowValue $result 'Body') }
}

function ConvertTo-UpdateWorkflowInstant {
    param($Value)
    # ConvertFrom-Json can materialize ISO dates as DateTime; do not stringify away their UTC kind.
    if ($Value -is [DateTimeOffset]) { return $Value.ToUniversalTime() }
    if ($Value -is [DateTime]) { return [DateTimeOffset][DateTime]::SpecifyKind($Value.ToUniversalTime(),[DateTimeKind]::Utc) }
    return [DateTimeOffset]::Parse([string]$Value,[Globalization.CultureInfo]::InvariantCulture,
        ([Globalization.DateTimeStyles]::AssumeUniversal -bor [Globalization.DateTimeStyles]::AdjustToUniversal))
}

function Get-UpdateWorkflowRuntime {
    param([Parameter(Mandatory)] $Migration, [Parameter(Mandatory)][string] $ServerId, [Parameter(Mandatory)][scriptblock] $Invoker,
        [Parameter(Mandatory)][hashtable] $Headers, [datetime] $StartupPollDeadlineUtc = [DateTime]::MinValue)

    $uri = "$($Migration.BaseUrl)/api/skilltree/runtime/servers/$([Uri]::EscapeDataString($ServerId))"
    $response = Invoke-UpdateWorkflowRequest $Invoker 'GET' $uri $Headers $null -StartupPollDeadlineUtc $StartupPollDeadlineUtc
    if ($StartupPollDeadlineUtc -ne [DateTime]::MinValue) {
        $reason = if ((Get-UpdateWorkflowValue $response 'TransientTransportFailure') -eq $true) { 'Transport' }
            elseif ($response.StatusCode -in @(502, 503, 504)) { "HTTP$($response.StatusCode)" }
        if ($reason) {
            Write-MaintenanceDiagnostic 'startup.poll.transient' @{server=$ServerId; reason=$reason}
            return $null
        }
    }
    if ($response.StatusCode -eq 404) { return $null }
    if ($response.StatusCode -ne 200) { throw 'The runtime API did not accept the update workflow request.' }
    $runtime = $response.Body
    if ($null -eq $runtime -or (Get-UpdateWorkflowValue $runtime 'serverId') -ne $ServerId) { throw "Runtime response did not match server '$ServerId'." }
    try { $session = ([Guid](Get-UpdateWorkflowValue $runtime 'serverSessionId')).ToString('D') } catch { throw "Runtime response for '$ServerId' has an invalid session ID." }
    $publicationRevisionValue = Get-UpdateWorkflowValue $runtime 'publicationRevision'
    $publicationRevision = $null
    if ($null -ne $publicationRevisionValue) {
        $parsedRevision = 0L
        if (-not [long]::TryParse([string]$publicationRevisionValue, [Globalization.NumberStyles]::Integer, [Globalization.CultureInfo]::InvariantCulture, [ref]$parsedRevision) -or $parsedRevision -lt 1) {
            throw "Runtime response for '$ServerId' has an invalid publication revision."
        }
        $publicationRevision = $parsedRevision
    }
    $ready = Get-UpdateWorkflowValue $runtime 'ready'
    if ($StartupPollDeadlineUtc -ne [DateTime]::MinValue -and $ready -isnot [bool]) { throw "Runtime response for '$ServerId' has an invalid ready flag." }
    if ($ready -ne $true) {
        return [pscustomobject]@{ ServerId=$ServerId; Ready=$false; ServerSessionId=$session; DefinitionGenerationId=$null; PublicationRevision=$publicationRevision }
    }
    $generation = Get-UpdateWorkflowValue $runtime 'definitionGenerationId'
    if ($generation -isnot [string] -or $generation -notmatch '^[0-9a-f]{64}$') { throw "Runtime response for '$ServerId' has an invalid generation." }
    $lastSeen = Get-UpdateWorkflowValue $runtime 'lastSeenUtc'
    if ($null -ne $lastSeen) {
        try { $seen = [DateTimeOffset]::Parse($lastSeen, [Globalization.CultureInfo]::InvariantCulture, [Globalization.DateTimeStyles]::RoundtripKind) }
        catch { throw "Runtime response for '$ServerId' has an invalid lastSeenUtc." }
        if ($seen.UtcDateTime -gt [DateTime]::UtcNow.AddMinutes(5)) { throw "Runtime response for '$ServerId' has a future lastSeenUtc." }
    }
    $startedValue=Get-UpdateWorkflowValue $runtime 'serverStartedAtUtc'
    $started=$null
    if ($startedValue) {
        try { $started=(ConvertTo-UpdateWorkflowInstant $startedValue).ToString('o') }
        catch { throw "Runtime response for '$ServerId' has an invalid serverStartedAtUtc." }
    }
    return [pscustomobject]@{ ServerId=$ServerId; Ready=$true; ServerSessionId=$session; DefinitionGenerationId=$generation; PublicationRevision=$publicationRevision; ServerStartedAtUtc=$started }
}

function Test-UpdateWorkflowDeploymentEvidence {
    param([Parameter(Mandatory)][string] $RunDirectory, [Parameter(Mandatory)][ValidateSet('Dev','Channels')][string] $Label)
    if ($Label -eq 'Dev') { return Test-Path -LiteralPath (Join-Path $RunDirectory 'deploy-action-success.json') -PathType Leaf }
    $maintenanceJournal = Join-Path $RunDirectory 'deployment.json'
    if (!(Test-Path -LiteralPath $maintenanceJournal -PathType Leaf)) { return $false }
    try { $journal = Get-Content -Raw -Encoding UTF8 -LiteralPath $maintenanceJournal | ConvertFrom-Json -AsHashtable }
    catch { throw 'The maintenance deployment journal is invalid; recovery is required.' }
    if ($journal.status -cne 'Deployed') { return $false }
    $syncRequired = (Test-UpdateWorkflowWorldPlacementSyncRequired $RunDirectory) -or
        (Test-Path -LiteralPath (Join-Path $RunDirectory 'world-placement-sync-started.json') -PathType Leaf)
    if ($syncRequired -and !(Test-UpdateWorkflowWorldPlacementSyncCompleted $RunDirectory)) { return $false }
    return $true
}

function Wait-UpdateWorkflowRuntimes {
    param(
        [Parameter(Mandatory)] $Migration,
        [Parameter(Mandatory)][hashtable] $BaselineRuntimes,
        [switch] $AllowSameSessionPublication,
        [Parameter(Mandatory)][scriptblock] $Invoker,
        [Parameter(Mandatory)][hashtable] $Headers,
        [Parameter(Mandatory)][int] $TimeoutSeconds,
        [Parameter(Mandatory)][int] $PollIntervalSeconds,
        $MinimumServerStartedAtUtc=$null,
        [scriptblock] $SleepAction,
        [switch] $RetryTransientReads
    )

    $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    $pollDeadline = if ($RetryTransientReads) { $deadline } else { [DateTime]::MinValue }
    $previousSignature = $null
    $consecutive = 0
    do {
        $runtimes = @(); $usable = $true
        foreach ($serverId in $Migration.ServerIds) {
            if ($RetryTransientReads -and [DateTime]::UtcNow -ge $deadline) { $usable=$false; break }
            $runtime = Get-UpdateWorkflowRuntime $Migration $serverId $Invoker $Headers -StartupPollDeadlineUtc $pollDeadline
            Write-MaintenanceDiagnostic 'startup.poll' @{server=$serverId; ready=($null -ne $runtime -and $runtime.Ready)}
            if ($null -eq $runtime -or !$runtime.Ready) { $usable=$false; break }
            if ($MinimumServerStartedAtUtc -and (!$runtime.ServerStartedAtUtc -or
                (ConvertTo-UpdateWorkflowInstant $runtime.ServerStartedAtUtc) -lt (ConvertTo-UpdateWorkflowInstant $MinimumServerStartedAtUtc))) { $usable=$false; break }
            $baseline = $BaselineRuntimes[$serverId]
            if ($baseline -and $runtime.ServerSessionId -eq $baseline.ServerSessionId) {
                if (!$baseline.Ready) { $usable=$false; break }
                $generationPublished = $baseline.DefinitionGenerationId -and $runtime.DefinitionGenerationId -ne $baseline.DefinitionGenerationId
                $revisionPublished = $null -ne $baseline.PublicationRevision -and $null -ne $runtime.PublicationRevision -and
                    $runtime.PublicationRevision -gt [long]$baseline.PublicationRevision
                if (!$AllowSameSessionPublication -or (!$generationPublished -and !$revisionPublished)) { $usable=$false; break }
            }
            $runtimes += $runtime
        }
        if ($RetryTransientReads -and [DateTime]::UtcNow -ge $deadline) { break }
        if ($usable -and @($runtimes.DefinitionGenerationId | Select-Object -Unique).Count -eq 1) {
            $signature = @($runtimes | Sort-Object ServerId | ForEach-Object { "$($_.ServerId)|$($_.ServerSessionId)|$($_.DefinitionGenerationId)|$($_.PublicationRevision)" }) -join "`n"
            if ($signature -ceq $previousSignature) { $consecutive++ } else { $previousSignature=$signature; $consecutive=1 }
            if ($consecutive -ge 2) { return $runtimes }
        } else { $previousSignature=$null; $consecutive=0 }
        if ([DateTime]::UtcNow -ge $deadline) { break }
        if ($SleepAction) { & $SleepAction -Seconds $PollIntervalSeconds }
        elseif ($RetryTransientReads) {
            $sleepMilliseconds = [Math]::Min(1000 * $PollIntervalSeconds, ($deadline - [DateTime]::UtcNow).TotalMilliseconds)
            if ($sleepMilliseconds -gt 0) { Start-Sleep -Milliseconds ([int][Math]::Floor($sleepMilliseconds)) }
        }
        else { Start-Sleep -Seconds $PollIntervalSeconds }
    } while ([DateTime]::UtcNow -lt $deadline)
    if ($AllowSameSessionPublication) {
        throw 'Timed out waiting for Dev to start or publish the master reload. Check masterData.autoReload.enabled and the deployed API/Plugin versions, or restart Dev while admission remains closed.'
    }
    throw 'Timed out waiting for all servers to start or reload with matching ready runtimes.'
}

function Assert-UpdateWorkflowExpectedRuntimes {
    param(
        [Parameter(Mandatory)] $Migration,
        [Parameter(Mandatory)] $ExpectedRuntimes,
        [Parameter(Mandatory)][scriptblock] $Invoker,
        [Parameter(Mandatory)][hashtable] $Headers,
        [switch] $AllowRestart
    )

    $expected = @($ExpectedRuntimes)
    if ($expected.Count -ne $Migration.ServerIds.Count) { throw 'Persisted ready runtime set is incomplete.' }
    $current = @()
    foreach ($serverId in $Migration.ServerIds) {
        $saved = @($expected | Where-Object { $_.ServerId -ceq $serverId })
        if ($saved.Count -ne 1) { throw 'Persisted ready runtime set is invalid.' }
        $runtime = Get-UpdateWorkflowRuntime $Migration $serverId $Invoker $Headers
        if ($null -eq $runtime -or !$runtime.Ready) { throw "Server '$serverId' is offline, not ready, or its heartbeat expired. Keep it running and players logged out before retrying." }
        if ($runtime.DefinitionGenerationId -ne $saved[0].DefinitionGenerationId) { throw "Server '$serverId' runtime changed: definition generation differs from the confirmed generation. Automatic resume is blocked." }
        if (!$AllowRestart -and $runtime.ServerSessionId -ne $saved[0].ServerSessionId) { throw "Server '$serverId' restarted after startup readiness was confirmed. Runtime session changed; automatic resume is blocked at this stage." }
        $current += $runtime
    }
    if (@($current.DefinitionGenerationId | Select-Object -Unique).Count -ne 1) { throw 'Server runtime generations no longer match.' }
    return $current
}

function Invoke-UpdateWorkflow {
    [CmdletBinding()]
    param(
        [Parameter(Mandatory)][hashtable] $WorkflowConfig,
        $MigrationConfig,
        [Parameter(Mandatory)][string] $ConfigurationFingerprint,
        [AllowEmptyCollection()][string[]] $ServerRoots = @(),
        [Parameter(Mandatory)][scriptblock] $DeployAction,
        [scriptblock] $PrepareRunAction,
        [scriptblock] $RestoreAction,
        [scriptblock] $StopDevAction,
        [scriptblock] $StartDevAction,
        [ValidateSet('Auto','Restart','Restore')][string] $Recovery = 'Auto',
        [switch] $RecoveryChecked,
        [switch] $ServersStopped,
        [switch] $ServerAlreadyRunning,
        [switch] $AutomaticWritersStopped,
        [switch] $AllowSameSessionPublication,
        [switch] $AdmissionClosed,
        [ValidateSet('Dev','Channels')][string] $Label = 'Dev',
        $GateContext,
        [string] $PreferredRunDirectory='',
        [scriptblock] $HttpInvoker,
        [scriptblock] $SleepAction,
        [switch] $DeploymentOnly,
        [scriptblock] $ResolveScopeAction,
        [switch] $SkipRuntimeWaitAndPublish
    )

    $maintenanceDiagnosticFile = $null
    $automaticDev=[bool]$StopDevAction -and [bool]$StartDevAction
    if ($DeploymentOnly -and ($automaticDev -or $ServerAlreadyRunning -or $AllowSameSessionPublication)) {
        throw 'DeploymentOnly mode cannot be combined with automatic Dev lifecycle or running master reload.'
    }
    if ([bool]$StopDevAction -ne [bool]$StartDevAction -or ($automaticDev -and
        ($Label -cne 'Dev' -or $ServerAlreadyRunning -or !$GateContext -or $GateContext.Mode -cne 'Managed'))) {
        throw 'Automatic Dev stop/start requires both callbacks and a managed Dev workflow in stopped mode.'
    }
    if ($ServersStopped -and $ServerAlreadyRunning) { throw 'Choose ServersStopped or ServerAlreadyRunning, not both.' }
    if ($ServerAlreadyRunning -and !$AllowSameSessionPublication) { throw 'ServerAlreadyRunning is only supported for a master-data-only update.' }
    $deferredScope = [bool]$ResolveScopeAction
    $validated = Assert-UpdateWorkflowInputs $WorkflowConfig $MigrationConfig $ConfigurationFingerprint $ServerRoots -DeploymentOnly:($DeploymentOnly -or $deferredScope) -SkipServerRootsCheck:$deferredScope
    if ($automaticDev -and ($validated.Migration.ServerIds.Count -ne 1 -or $validated.Migration.ServerIds[0] -cne 'Dev')) { throw 'Automatic lifecycle is restricted to runtime Dev.' }
    if (!$DeploymentOnly -and !$deferredScope -and !$HttpInvoker) {
        $workflowTransportBaseUrl=$validated.Migration.BaseUrl
        $workflowTransportPrivateTls=$validated.Migration.AllowPrivateApiInsecureTls
        $HttpInvoker={param($Method,$Uri,$Headers,$Body,$StartupPollDeadlineUtc=[DateTime]::MinValue)
            Invoke-UpdateWorkflowHttp -Method $Method -Uri $Uri -Headers $Headers -Body $Body -ApiBaseUrl $workflowTransportBaseUrl -AllowPrivateApiInsecureTls:$workflowTransportPrivateTls -StartupPollDeadlineUtc $StartupPollDeadlineUtc
        }
    }
    $headers = if ($DeploymentOnly -or $deferredScope) { @{} } else { @{ 'X-Api-Key'=$validated.ApiKey; 'X-SkillTree-Migration-Key'=$validated.MigrationKey } }
    $rootLock = $null
    $runLock = $null
    try {
        New-Item -ItemType Directory -Path $validated.RunRoot -Force | Out-Null
        $rootLock = [IO.File]::Open((Join-Path $validated.RunRoot 'workflow.lock'), 'OpenOrCreate', 'ReadWrite', 'None')
        $activePath = Join-Path $validated.RunRoot 'active-run.json'
        $active = if (Test-Path -LiteralPath $activePath -PathType Leaf) { Get-Content -Raw -Encoding UTF8 -LiteralPath $activePath | ConvertFrom-Json -AsHashtable } else { $null }
        if ($GateContext -and $GateContext.Mode -ceq 'Managed' -and $Recovery -ne 'Auto' -and (!$active -or $active.status -ceq 'Completed')) {
            throw 'Control管理下の明示復旧には、予約の残っている未完了の実行が必要です。'
        }
        $managedRetry=$false
        $managedDatabaseRetry=$false
        if ($active -and $active.status -ne 'Completed') {
            $runDirectory = Get-UpdateWorkflowRunDirectory $validated.RunRoot $active.relativeRunDirectory
            if (!(Test-Path -LiteralPath $runDirectory -PathType Container)) { throw 'The active workflow run directory is missing.' }
            $priorPath=Join-Path $runDirectory 'workflow-state.json'
            $prior=if (Test-Path -LiteralPath $priorPath) { Get-Content -Raw -Encoding UTF8 -LiteralPath $priorPath | ConvertFrom-Json -AsHashtable } else { $null }
            if ($prior -and ($prior.schemaVersion -ne 1 -or $prior.label -cne $Label -or $prior.configurationFingerprint -cne $active.configurationFingerprint)) { throw 'The previous workflow state is inconsistent. Inspect its records before recovery.' }
            $restored=$false
            $journalPath=Join-Path $runDirectory 'deployment.json'
            if ($Label -eq 'Channels' -and (Test-Path -LiteralPath $journalPath)) {
                $previousJournal=Get-Content -Raw -Encoding UTF8 -LiteralPath $journalPath | ConvertFrom-Json -AsHashtable
                $restored=$previousJournal.status -ceq 'Restored'
            }
            $configurationChanged=$active.configurationFingerprint -cne $ConfigurationFingerprint
            if ($GateContext -and $GateContext.Mode -eq 'Managed') {
                $samePreparedDevRun=(!$configurationChanged -and !$restored -and $Label -ceq 'Dev' -and
                    (Get-UpdateWorkflowValue $GateContext 'RemoteStatus') -ceq 'Prepared' -and $PreferredRunDirectory -and
                    [IO.Path]::GetFullPath($runDirectory) -ieq [IO.Path]::GetFullPath($PreferredRunDirectory) -and
                    (Get-UpdateWorkflowValue $GateContext 'RunReference') -ceq $PreferredRunDirectory -and
                    (Test-Path -LiteralPath (Join-Path $runDirectory 'control-gate-run.json') -PathType Leaf))
                $managedDatabaseRetry=($samePreparedDevRun -and $automaticDev -and
                    (Get-UpdateWorkflowValue $GateContext 'Owner') -eq $true -and (Get-UpdateWorkflowValue $GateContext 'AdapterId') -ceq '01' -and
                    $Recovery -ceq 'Restart' -and $RecoveryChecked -and $ServersStopped -and $AdmissionClosed -and
                    (Test-UpdateWorkflowFailedDevRetry $prior $runDirectory $ConfigurationFingerprint -CheckedDatabase))
                $managedRetry=$managedDatabaseRetry -or ($samePreparedDevRun -and $Recovery -ceq 'Auto' -and
                    (Test-UpdateWorkflowFailedDevRetry $prior $runDirectory $ConfigurationFingerprint))
                $unverifiedDeployment=$prior -and ($prior.status -in @('Deploying','DeploymentFailed') -or
                    ($prior.status -ceq 'ReadyToDeploy' -and ($prior.Contains('databaseRecoveryAttempt') -or
                        (Test-Path -LiteralPath (Join-Path $runDirectory 'dev-deployment-progress.json')))))
                if ($configurationChanged -or $restored -or ($Recovery -ne 'Auto' -and !$managedDatabaseRetry) -or
                    ($unverifiedDeployment -and !$managedRetry -and !(Test-UpdateWorkflowDeploymentEvidence $runDirectory $Label))) {
                    throw 'Control-managed recovery requires inspection of the existing reservation and run before starting a new run.'
                }
            }
            if ($configurationChanged -and (Test-UpdateWorkflowUndeployedRun $runDirectory $Label $active.configurationFingerprint)) {
                $archived=Invoke-UpdateWorkflowRecovery -RunDirectory $runDirectory -ActivePath $activePath -Label $Label `
                    -Fingerprint $active.configurationFingerprint -Recovery Auto -ConfigurationChanged
                if ($archived) { $active=$null }
            } elseif ($configurationChanged -and (Test-UpdateWorkflowStartupRestart $runDirectory $Label $active.configurationFingerprint)) {
                if ($ServerAlreadyRunning) { throw '新しい設定で再配布するにはDevを停止し、-ServerAlreadyRunningを外して同じバッチを再実行してください。' }
                $archived=Invoke-UpdateWorkflowRecovery -RunDirectory $runDirectory -ActivePath $activePath -Label $Label `
                    -Fingerprint $active.configurationFingerprint -Recovery $Recovery -RecoveryChecked:$RecoveryChecked `
                    -ServersStopped:$ServersStopped -AdmissionClosed:$AdmissionClosed -ConfigurationChanged
                if ($archived) { $active=$null }
            } elseif (!$managedRetry -and (($prior -and $prior.status -in @('Deploying','DeploymentFailed')) -or $restored -or (!$prior -and $Recovery -ne 'Auto'))) {
                if ($Recovery -ne 'Auto' -or !(Test-UpdateWorkflowDeploymentEvidence $runDirectory $Label)) {
                    $archived=Invoke-UpdateWorkflowRecovery -RunDirectory $runDirectory -ActivePath $activePath -Label $Label `
                        -Fingerprint $active.configurationFingerprint -Recovery $Recovery -RecoveryChecked:$RecoveryChecked `
                        -ServersStopped:$ServersStopped -AdmissionClosed:$AdmissionClosed -RestoreAction $RestoreAction `
                        -ConfigurationChanged:($active.configurationFingerprint -cne $ConfigurationFingerprint)
                    if ($archived) { $active=$null }
                }
            } elseif ($Recovery -ne 'Auto' -and !$configurationChanged -and !$managedRetry) { throw 'この実行は配布失敗状態ではありません。記録を破棄せず、通常の再開を使用してください。' }
            if ($active -and $configurationChanged) {
                Stop-UpdateWorkflowConfigurationChange $active $prior $runDirectory $ConfigurationFingerprint $Label
            }
        }
        if ($active -and $active.status -eq 'Completed' -and $GateContext -and $GateContext.Mode -eq 'Managed' -and $PreferredRunDirectory) {
            $completedRun=Get-UpdateWorkflowRunDirectory $validated.RunRoot $active.relativeRunDirectory
            if ([IO.Path]::GetFullPath($completedRun) -ieq [IO.Path]::GetFullPath($PreferredRunDirectory) -and
                !(Test-Path -LiteralPath (Join-Path $completedRun 'control-gate-released.json') -PathType Leaf)) {
                $completedState=Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $completedRun 'workflow-state.json') | ConvertFrom-Json
                if ($completedState.status -cne 'Completed') { throw 'Completed run state is inconsistent; retain the Control reservation.' }
                return [pscustomobject]@{Status='COMPLETED';RunDirectory=$completedRun;PatchPublicationResult=$null}
            }
        }
        $createdNewRun = $false
        if (!$active -or $active.status -eq 'Completed') {
            $run = New-UpdateWorkflowRunDirectory $validated.RunRoot $PreferredRunDirectory; $runDirectory=$run.Path
            $active = [ordered]@{ schemaVersion=1; relativeRunDirectory=$run.Relative; configurationFingerprint=$ConfigurationFingerprint; status='Created'; createdAtUtc=[DateTime]::UtcNow.ToString('o') }
            $createdNewRun = $true
        } else { Write-Host "Resuming update: $runDirectory" }
        if ($PreferredRunDirectory -and [IO.Path]::GetFullPath($runDirectory) -ine [IO.Path]::GetFullPath($PreferredRunDirectory)) { throw 'Active run differs from the Control reservation run reference.' }
        Write-Host "Run records: $runDirectory"
        try {
            if ($GateContext -and $GateContext.Mode -eq 'Managed') {
                if ($createdNewRun) { Save-UpdateWorkflowJson $active $activePath; $createdNewRun = $false }
                $gateRunPath=Join-Path $runDirectory 'control-gate-run.json'
                $lease=Get-Content -Raw -Encoding UTF8 -LiteralPath $GateContext.LeaseFile | ConvertFrom-Json
                if (Test-Path -LiteralPath $gateRunPath) {
                    $priorGate=Get-Content -Raw -Encoding UTF8 -LiteralPath $gateRunPath | ConvertFrom-Json
                    if ($priorGate.workflowId -cne $lease.workflowId -or $priorGate.reservationId -cne $lease.reservationId) { throw 'The existing run belongs to a different Control reservation.' }
                } else {
                    @{schemaVersion=1;workflowId=$lease.workflowId;reservationId=$lease.reservationId;adapterId=$lease.adapterId} | ConvertTo-Json | Set-Content -Encoding UTF8 -LiteralPath $gateRunPath
                }
            }
            $maintenanceDiagnosticFile = New-MaintenanceDiagnosticLog $runDirectory 'Workflow'
            Write-MaintenanceDiagnostic 'workflow.begin' @{label=$Label; powershell=$PSVersionTable.PSVersion.ToString()}
            $statePath = Join-Path $runDirectory 'workflow-state.json'
            $state = if (Test-Path -LiteralPath $statePath -PathType Leaf) { Get-Content -Raw -Encoding UTF8 -LiteralPath $statePath | ConvertFrom-Json -AsHashtable } else { $null }
            if ($state -and ($state.schemaVersion -ne 1 -or $state.configurationFingerprint -ne $ConfigurationFingerprint -or $state.label -cne $Label)) { throw 'Configuration or workflow label changed within this run.' }
            if ($managedRetry) {
                $state=Restart-UpdateWorkflowFailedDevDeployment $runDirectory $ConfigurationFingerprint $GateContext `
                    -CheckedDatabase:$managedDatabaseRetry -ConfirmStoppedAction $StopDevAction
            }
            # Optional entry-specific choices are fixed under the root lock, before any API/deployment action.
            $preparedFingerprint=$null
            if ($PrepareRunAction) {
                $preparedFingerprint=& $PrepareRunAction $runDirectory
                if ($preparedFingerprint -isnot [string] -or $preparedFingerprint -cnotmatch '^[0-9a-f]{64}$') { throw 'Run preparation must return a SHA-256 fingerprint.' }
                if ($state -and $state.Contains('runPreparationFingerprint') -and $state.runPreparationFingerprint -cne $preparedFingerprint) {
                    throw 'Deployment selections changed within this run.'
                }
            }
            $effectiveDeploymentOnly = [bool]$DeploymentOnly
            if ($ResolveScopeAction) {
                $resolvedScope = & $ResolveScopeAction $runDirectory
                $effectiveDeploymentOnly = [bool](Get-UpdateWorkflowValue $resolvedScope 'DeploymentOnly')
                $resolvedRoots = @(Get-UpdateWorkflowValue $resolvedScope 'ServerRoots')
                $validated = Assert-UpdateWorkflowInputs $WorkflowConfig $MigrationConfig $ConfigurationFingerprint $resolvedRoots -DeploymentOnly:$effectiveDeploymentOnly
                if (!$effectiveDeploymentOnly) {
                    if ($automaticDev -and ($validated.Migration.ServerIds.Count -ne 1 -or $validated.Migration.ServerIds[0] -cne 'Dev')) { throw 'Automatic lifecycle is restricted to runtime Dev.' }
                    if (!$HttpInvoker) {
                        $workflowTransportBaseUrl = $validated.Migration.BaseUrl
                        $workflowTransportPrivateTls = $validated.Migration.AllowPrivateApiInsecureTls
                        $HttpInvoker = { param($Method,$Uri,$Headers,$Body,$StartupPollDeadlineUtc=[DateTime]::MinValue)
                            Invoke-UpdateWorkflowHttp -Method $Method -Uri $Uri -Headers $Headers -Body $Body -ApiBaseUrl $workflowTransportBaseUrl -AllowPrivateApiInsecureTls:$workflowTransportPrivateTls -StartupPollDeadlineUtc $StartupPollDeadlineUtc
                        }
                    }
                    $headers = @{ 'X-Api-Key'=$validated.ApiKey; 'X-SkillTree-Migration-Key'=$validated.MigrationKey }
                } else {
                    $headers = @{}
                }
            }
            if ($state -and (($state.Contains('deploymentOnly') -and [bool]$state.deploymentOnly) -ne $effectiveDeploymentOnly)) { throw 'Deployment mode cannot change within this run.' }
            if ($state -and (($state.Contains('skipRuntimeWaitAndPublish') -and [bool]$state.skipRuntimeWaitAndPublish) -ne [bool]$SkipRuntimeWaitAndPublish)) { throw 'Master reload running/stopped mode cannot change within an incomplete run.' }
            if (!$state) {
                # This happens before the deployment action and establishes the old session baseline.
                $baselineSessions = [ordered]@{}
                $baselineRuntimes = [ordered]@{}
                if (!$effectiveDeploymentOnly) {
                    foreach ($serverId in $validated.Migration.ServerIds) {
                        $runtime = Get-UpdateWorkflowRuntime $validated.Migration $serverId $HttpInvoker $headers
                        $baselineSessions[$serverId] = if ($null -eq $runtime) { $null } else { $runtime.ServerSessionId }
                        $baselineRuntimes[$serverId] = if ($null -eq $runtime) { $null } else { [ordered]@{
                            ServerSessionId=$runtime.ServerSessionId
                            Ready=$runtime.Ready
                            DefinitionGenerationId=$runtime.DefinitionGenerationId
                            PublicationRevision=$runtime.PublicationRevision
                        } }
                    }
                }
                $state = [ordered]@{ schemaVersion=1; configurationFingerprint=$ConfigurationFingerprint; label=$Label; status='AwaitingDeployment'; baselineSessions=$baselineSessions; baselineRuntimes=$baselineRuntimes; deployedRuntimes=@(); seedStatus='PENDING'; createdAtUtc=[DateTime]::UtcNow.ToString('o') }
                if ($effectiveDeploymentOnly) { $state.deploymentOnly = $true }
                if ($SkipRuntimeWaitAndPublish) { $state.skipRuntimeWaitAndPublish = $true }
                if ($PrepareRunAction) { $state.runPreparationFingerprint=$preparedFingerprint }
                if ($createdNewRun) { Save-UpdateWorkflowJson $active $activePath; $createdNewRun = $false }
                Save-UpdateWorkflowJson $state $statePath
            } elseif ($createdNewRun) {
                Save-UpdateWorkflowJson $active $activePath
                $createdNewRun = $false
            }
        } catch {
            if ($createdNewRun) {
                $maintenanceDiagnosticFile = $null
                if ((!$GateContext -or $GateContext.Mode -cne 'Managed') -and (Test-Path -LiteralPath $runDirectory -PathType Container)) {
                    Remove-Item -LiteralPath $runDirectory -Recurse -Force -ErrorAction SilentlyContinue
                }
            }
            throw
        }
        if ($state.status -eq 'Completed') {
            # Recover a crash between the run-state write and the active-pointer write.
            $active.status='Completed'; Save-UpdateWorkflowJson $active $activePath
            $publicationPath=Join-Path $runDirectory 'patch-publication-result.json'
            $publication=if (Test-Path -LiteralPath $publicationPath) { Get-Content -Raw -Encoding UTF8 -LiteralPath $publicationPath | ConvertFrom-Json } else { $null }
            return [pscustomobject]@{ Status='COMPLETED'; RunDirectory=$runDirectory; PatchPublicationResult=$publication }
        }
        if ($state.status -in @('Deploying','DeploymentFailed')) {
            Write-MaintenanceDiagnostic 'deployment.evidence.check' @{status=$state.status}
            if (!(Test-UpdateWorkflowDeploymentEvidence $runDirectory $Label)) { throw 'Deployment was interrupted or failed without verified completion. Recover it before resuming; this workflow will not redeploy automatically.' }
            $state.status='WaitingForStartup'; Save-UpdateWorkflowJson $state $statePath
        }
        if ($state.status -eq 'AwaitingDeployment') {
            $runningModeAvailable = !$effectiveDeploymentOnly -and [bool]$AllowSameSessionPublication
            if ($runningModeAvailable -and !$SkipRuntimeWaitAndPublish) {
                foreach ($serverId in $validated.Migration.ServerIds) {
                    $baseline = if ($state.Contains('baselineRuntimes')) { $state.baselineRuntimes[$serverId] } else { $null }
                    if (!$baseline -or !$baseline.Ready -or $null -eq $baseline.PublicationRevision) {
                        $runningModeAvailable = $false
                        break
                    }
                }
            }
            if ($ServerAlreadyRunning -and !$runningModeAvailable) {
                throw 'A running server can only be used when its pre-update runtime is ready and reports publicationRevision. Deploy the updated API/Plugin first, or run Dev stopped.'
            }
            if ($AllowSameSessionPublication -and !$runningModeAvailable) {
                Write-Host '稼働中Devは使用できません。更新前runtimeがreadyでpublicationRevisionを返すことを確認できないため、Devを停止してから実行してください。'
            }
            $stoppedConfirmed = ($ServersStopped -or $automaticDev) -and $AdmissionClosed
            $runningConfirmed = $ServerAlreadyRunning -and $AutomaticWritersStopped -and $runningModeAvailable -and $AdmissionClosed
            if (!$stoppedConfirmed -and !$runningConfirmed) {
                if ([Console]::IsInputRedirected) { throw 'Non-interactive execution requires -AdmissionClosed and either automatic Dev control or -ServersStopped (running master reload also requires -AutomaticWritersStopped).' }
                $condition = if ($automaticDev -and (Get-UpdateWorkflowValue $GateContext 'DirectoriesOnly')) { 'player admission is closed, players have left, other automatic writers are stopped; Minestom Dev will be stopped and started locally' } elseif ($automaticDev) { 'player admission is closed, players have left, other automatic writers are stopped; Control will normally stop and start Dev only' } elseif ($runningModeAvailable) { "$Label is stopped, or remains running with player admission closed, automatic writers stopped, and no other master reload in progress" } else { "$Label is stopped, player admission remains closed, and automatic writers are stopped" }
                $answer = Read-Host "Confirm $condition. Type DEPLOY to continue"
                if ($answer -cne 'DEPLOY') { throw 'Deployment was not confirmed.' }
            }
            $state.status=if ($automaticDev) { 'StoppingDev' } else { 'ReadyToDeploy' }
            Save-UpdateWorkflowJson $state $statePath
        }
        if ($state.status -eq 'StoppingDev') {
            if (!$automaticDev) { throw 'This run requires its original automatic Dev lifecycle configuration.' }
            if ($GateContext -and !(Get-UpdateWorkflowValue $GateContext 'DirectoriesOnly')) { Assert-ControlGateStep $GateContext 'StopForDeploy' }
            $null=& $StopDevAction $runDirectory
            $state.status='ReadyToDeploy'; Save-UpdateWorkflowJson $state $statePath
        }
        if ($state.status -eq 'ReadyToDeploy') {
            if ($managedDatabaseRetry) {
                Assert-ControlGateStep $GateContext 'Deploy'
                $state.Remove('databaseRecoveryAttempt')
            }
            $state.status='Deploying'; Save-UpdateWorkflowJson $state $statePath
            try {
                if ($GateContext -and !$managedDatabaseRetry) { Assert-ControlGateStep $GateContext 'Deploy' }
                Write-MaintenanceDiagnostic 'deployment.action.begin'
                & $DeployAction $runDirectory
                Write-MaintenanceDiagnostic 'deployment.action.end'
            }
            catch {
                Write-MaintenanceDiagnostic 'deployment.action.failed' -Failure $_
                $state.status='DeploymentFailed'; Save-UpdateWorkflowJson $state $statePath
                $failedStage='Deployment'
                try {
                    $progressPath=Join-Path $runDirectory 'dev-deployment-progress.json'
                    if ($Label -eq 'Dev' -and (Test-Path -LiteralPath $progressPath)) {
                        $progress=Get-Content -Raw -Encoding UTF8 -LiteralPath $progressPath | ConvertFrom-Json -AsHashtable
                        if ($progress.stage -in @('Build','Database','Files')) { $failedStage=$progress.stage }
                    }
                } catch { }
                throw "Deployment action failed ($failedStage). 記録: $runDirectory 。原因を修正後、同じバッチを再実行すると復旧判定・メニューへ進みます。"
            }
            $state.status='WaitingForStartup'; $state.deployedAtUtc=[DateTime]::UtcNow.ToString('o'); Save-UpdateWorkflowJson $state $statePath
        }
        # Child Deploy owns run.lock while copying. Acquire it only after that child exits,
        # and keep it through startup/publication so advanced Restore cannot race this workflow.
        $runLock=[IO.File]::Open((Join-Path $runDirectory 'run.lock'),'OpenOrCreate','ReadWrite','None')
        if (!(Test-UpdateWorkflowDeploymentEvidence $runDirectory $Label)) {
            throw 'Deployment completion evidence is missing or incomplete (including world placement sync). Recovery is required.'
        }
        if ($effectiveDeploymentOnly) {
            $state.deployedRuntimes = @()
            $state.status = 'Completed'
            $state.completedAtUtc = [DateTime]::UtcNow.ToString('o')
            Save-UpdateWorkflowJson $state $statePath
            $active.status = 'Completed'
            $active.completedAtUtc = $state.completedAtUtc
            Save-UpdateWorkflowJson $active $activePath
            Write-Host "$Label update workflow completed. 配布を完了しました。対象サーバーの起動と入場制限の解除は運用者が行ってください。"
            return [pscustomobject]@{ Status='COMPLETED'; RunDirectory=$runDirectory; PatchPublicationResult=$null }
        }
        if ($state.status -eq 'WaitingForStartup') {
            if ($WorkflowConfig.seedMasterData -and $state.seedStatus -ne 'SUCCEEDED') {
                if ($GateContext) { Assert-ControlGateStep $GateContext 'Seed' }
                Write-MaintenanceDiagnostic 'seed.begin'
                $seed = Invoke-UpdateWorkflowRequest $HttpInvoker 'POST' "$($validated.Migration.BaseUrl)/api/master-data/seed?mode=diff" @{ 'X-Api-Key'=$validated.ApiKey } $null
                if ($seed.StatusCode -ne 200 -or (Get-UpdateWorkflowValue $seed.Body 'status') -cne 'SUCCEEDED') { throw 'Master data seed did not succeed; startup waiting and patch publication are stopped.' }
                $state.seedStatus='SUCCEEDED'; $state.seededAtUtc=[DateTime]::UtcNow.ToString('o'); Save-UpdateWorkflowJson $state $statePath
                Write-MaintenanceDiagnostic 'seed.end'
            }
            if ($SkipRuntimeWaitAndPublish) {
                $state.deployedRuntimes=@()
                $state.status='Completed'; $state.completedAtUtc=[DateTime]::UtcNow.ToString('o'); Save-UpdateWorkflowJson $state $statePath
                $active.status='Completed'; $active.completedAtUtc=$state.completedAtUtc; Save-UpdateWorkflowJson $active $activePath
                Write-Host "$Label マスタ反映が完了しました（Filebase 同期・API シード済み）。稼働中の Minestom Dev は30秒以内に自動再読込されます（即時反映は /masterdata reload）。スキルツリー定義を変更した場合は Dev を再起動してパッチを公開してください。"
                return [pscustomobject]@{ Status='COMPLETED'; RunDirectory=$runDirectory; PatchPublicationResult=$null }
            }
            if ($automaticDev) {
                if (Get-UpdateWorkflowValue $GateContext 'DirectoriesOnly') {
                    Write-Host 'Minestom Dev をローカルで起動し、新しいsessionのreadyを確認します。入場制限は維持してください。'
                } else {
                    Write-Host 'ControlでDevを起動し、新しいsessionのreadyを確認します。入場制限は維持してください。'
                }
            } elseif ($AllowSameSessionPublication) {
                Write-Host '対象サーバーを起動するか、稼働中サーバーのマスタ再読込を待ちます。入場制限を維持してください。'
            } else {
                Write-Host '対象サーバーを起動してください。入場制限を維持したまま、起動を自動確認しています。'
            }
            if ($GateContext) { Assert-ControlGateStep $GateContext 'WaitForStartup' }
            if ($automaticDev) {
                if (!$state.Contains('devStartRequestedAtUtc')) {
                    $state.devStartRequestedAtUtc=[DateTimeOffset]::UtcNow.ToString('o')
                    Save-UpdateWorkflowJson $state $statePath
                }
                & $StartDevAction $runDirectory
            }
            Write-MaintenanceDiagnostic 'startup.wait.begin'
            $baselineRuntimes = if ($state.Contains('baselineRuntimes')) { $state.baselineRuntimes } else { $null }
            if ($null -eq $baselineRuntimes) {
                $baselineRuntimes = [ordered]@{}
                foreach ($serverId in $validated.Migration.ServerIds) {
                    $session = $state.baselineSessions[$serverId]
                    $baselineRuntimes[$serverId] = if ($session) { [ordered]@{ServerSessionId=$session; Ready=$false; DefinitionGenerationId=$null; PublicationRevision=$null} } else { $null }
                }
            }
            $runtimes = Wait-UpdateWorkflowRuntimes -Migration $validated.Migration -BaselineRuntimes $baselineRuntimes `
                -AllowSameSessionPublication:$AllowSameSessionPublication -Invoker $HttpInvoker -Headers $headers `
                -TimeoutSeconds $WorkflowConfig.startupTimeoutSeconds -PollIntervalSeconds $WorkflowConfig.pollIntervalSeconds `
                -RetryTransientReads:($Label -eq 'Channels') `
                -MinimumServerStartedAtUtc $(if ($automaticDev) { $state.devStartRequestedAtUtc } else { '' }) `
                -SleepAction $SleepAction
            $state.deployedRuntimes=@($runtimes); $state.status='PublishingPatch'; Save-UpdateWorkflowJson $state $statePath
            Write-MaintenanceDiagnostic 'startup.wait.end'
        }
        # An old workflow may already have sent player changes. Preserve those operation IDs,
        # but complete/retry them only through the dedicated, explicitly invoked bulk tool.
        if ($state.status -in @('ReadyForMigration','Migrating')) {
            if (Test-UpdateWorkflowMigrationEvidence $runDirectory) {
                $legacyResultPath=Join-Path $runDirectory 'skilltree-migration-result.json'
                $legacyResult=if (Test-Path -LiteralPath $legacyResultPath) { Get-Content -Raw -Encoding UTF8 -LiteralPath $legacyResultPath | ConvertFrom-Json } else { $null }
                if (!$legacyResult -or $legacyResult.Status -cne 'APPLIED') {
                    throw "以前のプレイヤー一括更新が未完了です。60_tool/db/player-migration/run.bat に同じ -ConfigPath と -RunDirectory `"$runDirectory`" を指定して確認・再開してください。01/16では一括更新を実行しません。"
                }
            }
            $state.status='PublishingPatch'; Save-UpdateWorkflowJson $state $statePath
        }
        if ($state.status -eq 'PublishingPatch') {
            if ($GateContext) { Assert-ControlGateStep $GateContext 'Publish' }
            # Only publish after every configured server agrees. No account enumeration or
            # player-data write is performed by this workflow, including on a retry.
            $expectedRuntimes = @(Assert-UpdateWorkflowExpectedRuntimes $validated.Migration $state.deployedRuntimes $HttpInvoker $headers -AllowRestart:(!$automaticDev))
            $target=$expectedRuntimes[0]
            $uri="$($validated.Migration.BaseUrl)/api/skilltree/runtime/servers/$([Uri]::EscapeDataString($target.ServerId))/patches/publish?server_session_id=$($target.ServerSessionId)"
            try {
                Write-MaintenanceDiagnostic 'patch.publish.begin'
                $response=Invoke-UpdateWorkflowRequest $HttpInvoker 'POST' $uri $headers @{definitionGenerationId=$target.DefinitionGenerationId}
                if ($response.StatusCode -ne 200) { throw 'Patch publication was rejected.' }
                $publishedGeneration=Get-UpdateWorkflowValue $response.Body 'definitionGenerationId'
                $publishedVersion=Get-UpdateWorkflowValue $response.Body 'patchVersion'
                $patchVersion=0L
                if ($publishedGeneration -cne $target.DefinitionGenerationId -or
                    ![long]::TryParse([string]$publishedVersion,[Globalization.NumberStyles]::Integer,[Globalization.CultureInfo]::InvariantCulture,[ref]$patchVersion) -or $patchVersion -lt 1) {
                    throw 'Patch publication response did not match the requested generation or a valid patch version.'
                }
                $publication=[pscustomobject]@{definitionGenerationId=$publishedGeneration;patchVersion=$patchVersion}
                Save-UpdateWorkflowJson $publication (Join-Path $runDirectory 'patch-publication-result.json')
                Write-MaintenanceDiagnostic 'patch.publish.end' @{patchVersion=$patchVersion}
            }
            catch {
                Write-MaintenanceDiagnostic 'patch.publish.failed' -Failure $_
                throw 'Patch publication did not complete. The active run was retained; retry with the same configuration. No player data was changed by this workflow.'
            }
            $null=Assert-UpdateWorkflowExpectedRuntimes $validated.Migration $expectedRuntimes $HttpInvoker $headers
            $state.deployedRuntimes=@($expectedRuntimes)
            $state.status='Completed'; $state.completedAtUtc=[DateTime]::UtcNow.ToString('o'); Save-UpdateWorkflowJson $state $statePath
            $active.status='Completed'; $active.completedAtUtc=$state.completedAtUtc; Save-UpdateWorkflowJson $active $activePath
            Write-Host "$Label update workflow completed. パッチ $patchVersion を公開しました。各プレイヤーの更新は次回ログイン時に行います。"
            return [pscustomobject]@{ Status='COMPLETED'; RunDirectory=$runDirectory; PatchPublicationResult=$publication }
        }
        throw "Unsupported workflow status '$($state.status)'."
    } catch {
        Write-MaintenanceDiagnostic 'workflow.failed' -Failure $_
        throw
    } finally {
        Write-MaintenanceDiagnostic 'workflow.finally'
        if ($runLock) { $runLock.Dispose() }
        if ($rootLock) { $rootLock.Dispose() }
    }
}
