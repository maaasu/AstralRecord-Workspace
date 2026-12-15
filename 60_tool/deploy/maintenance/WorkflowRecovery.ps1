# Invoked only while the guided workflow owns workflow.lock.
function Test-UpdateWorkflowMigrationEvidence([string]$RunDirectory) {
    foreach ($name in @('migration-commit-started.json','skilltree-migration-state.json','skilltree-migration-result.json','skilltree-migration-targets.json')) {
        if (Test-Path -LiteralPath (Join-Path $RunDirectory $name)) { return $true }
    }
    return $false
}

function Test-UpdateWorkflowWorldPlacementSyncRequired([string]$RunDirectory) {
    $selectionPath = Join-Path $RunDirectory 'deployment-selection.json'
    if (!(Test-Path -LiteralPath $selectionPath -PathType Leaf)) { return $false }
    Assert-MaintenanceNoLinks $selectionPath
    $record = Get-Content -Raw -Encoding UTF8 -LiteralPath $selectionPath | ConvertFrom-Json -AsHashtable
    if ($record -isnot [Collections.IDictionary] -or $record['schemaVersion'] -ne 3) { return $false }
    return @($record['distributionIds']) -ccontains 'sync-world-placements'
}

function Test-UpdateWorkflowWorldPlacementSyncCompleted([string]$RunDirectory) {
    $resultPath = Join-Path $RunDirectory 'world-placement-sync-result.json'
    if (!(Test-Path -LiteralPath $resultPath -PathType Leaf)) { return $false }
    Assert-MaintenanceNoLinks $resultPath
    try {
        $record = Get-Content -Raw -Encoding UTF8 -LiteralPath $resultPath | ConvertFrom-Json -AsHashtable
        return ($record -is [Collections.IDictionary] -and [string]$record['newChannelRevision'] -match '^\d+$')
    } catch { return $false }
}

function Test-UpdateWorkflowUndeployedRun([string]$RunDirectory, [string]$Label, [string]$Fingerprint) {
    $path=Join-Path $RunDirectory 'workflow-state.json'
    if (!(Test-Path -LiteralPath $path -PathType Leaf)) { return $false }
    $state=Get-Content -Raw -Encoding UTF8 -LiteralPath $path | ConvertFrom-Json -AsHashtable
    if ($state.schemaVersion -ne 1 -or $state.label -cne $Label -or $state.configurationFingerprint -cne $Fingerprint -or
        $state.status -cne 'AwaitingDeployment' -or $state.seedStatus -cne 'PENDING') { return $false }
    if (Test-UpdateWorkflowMigrationEvidence $RunDirectory) { return $false }
    # Deploying is persisted before invoking any deployment action. Contradictory evidence blocks automatic archival.
    foreach ($name in @('control-dev-stop.json','control-dev-start.json','dev-deployment-progress.json','dev-deploy.log','deploy-action-success.json','deployment.json','world-placement-sync-started.json','world-placement-sync-result.json','patch-publication-result.json')) {
        if (Test-Path -LiteralPath (Join-Path $RunDirectory $name)) { return $false }
    }
    return $true
}

function Test-UpdateWorkflowStartupRestart([string]$RunDirectory, [string]$Label, [string]$Fingerprint) {
    if ($Label -cne 'Dev' -or (Test-UpdateWorkflowMigrationEvidence $RunDirectory)) { return $false }
    foreach ($name in @('patch-publication-result.json','deployment.json')) {
        if (Test-Path -LiteralPath (Join-Path $RunDirectory $name)) { return $false }
    }
    if (!(Test-Path -LiteralPath (Join-Path $RunDirectory 'deploy-action-success.json') -PathType Leaf)) { return $false }
    $path=Join-Path $RunDirectory 'workflow-state.json'
    if (!(Test-Path -LiteralPath $path -PathType Leaf)) { return $false }
    $state=Get-Content -Raw -Encoding UTF8 -LiteralPath $path | ConvertFrom-Json -AsHashtable
    # Publication starts only after persisting PublishingPatch; WaitingForStartup cannot have sent a publication request.
    return ($state.schemaVersion -eq 1 -and $state.label -ceq 'Dev' -and
        $state.configurationFingerprint -ceq $Fingerprint -and $state.status -ceq 'WaitingForStartup')
}

function Get-UpdateWorkflowDatabaseRetryArchive($State, [string]$RunDirectory, [string]$Fingerprint) {
    if (!$State.Contains('databaseRecoveryAttempt') -or $State.databaseRecoveryAttempt -cnotmatch '^attempt-[a-f0-9]{32}$') { return }
    $archive=Join-Path $RunDirectory ('database-retries/'+$State.databaseRecoveryAttempt)
    $receiptPath=Join-Path $archive 'retry.json'
    $gatePath=Join-Path $RunDirectory 'control-gate-run.json'
    if (!(Test-Path -LiteralPath $receiptPath -PathType Leaf) -or !(Test-Path -LiteralPath $gatePath -PathType Leaf)) { return }
    $receipt=Get-Content -Raw -Encoding UTF8 -LiteralPath $receiptPath | ConvertFrom-Json -AsHashtable
    $gate=Get-Content -Raw -Encoding UTF8 -LiteralPath $gatePath | ConvertFrom-Json -AsHashtable
    if ($receipt.schemaVersion -ne 1 -or $receipt.action -cne 'RetryDatabaseInSameRun' -or
        $receipt.configurationFingerprint -cne $Fingerprint -or $receipt.runReference -cne $RunDirectory -or
        $receipt.workflowId -cne $gate.workflowId -or $receipt.reservationId -cne $gate.reservationId) { return }
    foreach ($name in @('workflow-state.json','dev-deployment-progress.json','dev-deploy.log')) {
        $path=Join-Path $archive $name
        if (!(Test-Path -LiteralPath $path -PathType Leaf) -or
            (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -cne $receipt.hashes[$name]) { return }
    }
    $archivedState=Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $archive 'workflow-state.json') | ConvertFrom-Json -AsHashtable
    if ($archivedState.status -ceq 'DeploymentFailed' -and
        (Test-UpdateWorkflowFailedDevRetry $archivedState $archive $Fingerprint -CheckedDatabase)) { return $archive }
}

<#
    同じControl予約で再試行できるDevの配布失敗を判定する。
    Databaseの再試行は外部状態を確認した明示操作からだけ呼ぶ。
#>
function Test-UpdateWorkflowFailedDevRetry($State, [string]$RunDirectory, [string]$Fingerprint, [switch]$CheckedDatabase) {
    if (!$State -or $State.schemaVersion -ne 1 -or $State.label -cne 'Dev' -or
        $State.configurationFingerprint -cne $Fingerprint -or $State.status -cnotin @('DeploymentFailed','ReadyToDeploy') -or
        $State.seedStatus -cne 'PENDING' -or !$State.Contains('deployedRuntimes') -or @($State.deployedRuntimes).Count -ne 0 -or
        $State.Contains('deployedAtUtc') -or $State.Contains('seededAtUtc')) { return $false }
    if (Test-UpdateWorkflowMigrationEvidence $RunDirectory) { return $false }
    foreach ($name in @('deploy-action-success.json','deployment.json','patch-publication-result.json','control-dev-start.json','control-dev-start.request.json')) {
        if (Test-Path -LiteralPath (Join-Path $RunDirectory $name)) { return $false }
    }
    if ($CheckedDatabase -and $State.Contains('devStartRequestedAtUtc')) { return $false }
    $path=Join-Path $RunDirectory 'dev-deployment-progress.json'
    if ($CheckedDatabase -and $State.status -ceq 'ReadyToDeploy') {
        if (!(Get-UpdateWorkflowDatabaseRetryArchive $State $RunDirectory $Fingerprint)) { return $false }
        if (!(Test-Path -LiteralPath $path -PathType Leaf)) { return $true }
    }
    if (!(Test-Path -LiteralPath $path -PathType Leaf)) { return $false }
    $progress=Get-Content -Raw -Encoding UTF8 -LiteralPath $path | ConvertFrom-Json -AsHashtable
    if ($progress.schemaVersion -ne 1 -or $progress.configurationFingerprint -cne $Fingerprint -or $progress.status -cne 'Failed') { return $false }
    if ($CheckedDatabase) {
        return ($progress.stage -ceq 'Database' -and
            (Test-Path -LiteralPath (Join-Path $RunDirectory 'dev-deploy.log') -PathType Leaf))
    }
    return ($progress.stage -ceq 'Build' -and $progress.buildIsolated -is [bool] -and $progress.buildIsolated)
}

function Assert-UpdateWorkflowDatabaseRetryStop($GateContext, [string]$RunDirectory, [scriptblock]$ConfirmStoppedAction) {
    $stopPath=Join-Path $RunDirectory 'control-dev-stop.json'
    if (!(Test-Path -LiteralPath $stopPath -PathType Leaf)) { throw 'Databaseの復旧には同じ実行のDev停止記録が必要です。' }
    $stop=Get-Content -Raw -Encoding UTF8 -LiteralPath $stopPath | ConvertFrom-Json -AsHashtable
    $operationId=[Guid]::Empty
    if ($stop.schemaVersion -ne 1 -or $stop.kind -cne 'Stop' -or
        $stop.workflowId -cne $GateContext.WorkflowId -or $stop.reservationId -cne $GateContext.ReservationId -or
        $stop.status -cnotin @('Succeeded','AlreadyStopped') -or
        ($stop.status -ceq 'Succeeded' -and (![Guid]::TryParse([string]$stop.operationId,[ref]$operationId) -or $operationId -eq [Guid]::Empty)) -or
        ($stop.status -ceq 'AlreadyStopped' -and $stop.operationId)) {
        throw '同じ予約のDev停止結果を確認できないため、Databaseの復旧を中止しました。'
    }
    # 既存の停止確認を再利用する。操作IDのある終端記録とAlreadyStoppedでは新しい停止操作を送らない。
    $null=& $ConfirmStoppedAction $RunDirectory
}

<#
    workflow.lock保持中に、検証済みControl予約のDev配布失敗を同じrunで再試行可能にする。
    run.lockと停止条件を再確認し、旧記録をハッシュ照合して保全してから状態と進行記録を更新する。
#>
function Restart-UpdateWorkflowFailedDevDeployment([string]$RunDirectory, [string]$Fingerprint, $GateContext,
    [switch]$CheckedDatabase, [scriptblock]$ConfirmStoppedAction) {
    $lock=$null
    try {
        try { $lock=[IO.File]::Open((Join-Path $RunDirectory 'run.lock'),'OpenOrCreate','ReadWrite','None') }
        catch [IO.IOException] { throw '前回の処理が実行中、または記録がロックされています。終了を待ってから再実行してください。' }
        $statePath=Join-Path $RunDirectory 'workflow-state.json'
        $state=Get-Content -Raw -Encoding UTF8 -LiteralPath $statePath | ConvertFrom-Json -AsHashtable
        if (!(Test-UpdateWorkflowFailedDevRetry $state $RunDirectory $Fingerprint -CheckedDatabase:$CheckedDatabase)) { throw 'Dev deployment failure changed before retry preparation.' }
        Assert-ControlGateStep $GateContext 'Deploy'
        $progressPath=Join-Path $RunDirectory 'dev-deployment-progress.json'
        if ($CheckedDatabase) {
            Assert-UpdateWorkflowDatabaseRetryStop $GateContext $RunDirectory $ConfirmStoppedAction
            if ($state.status -ceq 'ReadyToDeploy') {
                $archive=Get-UpdateWorkflowDatabaseRetryArchive $state $RunDirectory $Fingerprint
                if (Test-Path -LiteralPath $progressPath -PathType Leaf) {
                    if ((Get-FileHash -LiteralPath $progressPath -Algorithm SHA256).Hash -cne
                        (Get-FileHash -LiteralPath (Join-Path $archive 'dev-deployment-progress.json') -Algorithm SHA256).Hash) {
                        throw '保存済みのDatabase進行記録と一致しないため、復旧を中止しました。'
                    }
                    Remove-Item -LiteralPath $progressPath -ErrorAction Stop
                }
                return $state
            }
        }
        $retryDirectory=if ($CheckedDatabase) { 'database-retries' } else { 'build-retries' }
        $stage=if ($CheckedDatabase) { 'Database' } else { 'Build' }
        $archive=Join-Path $RunDirectory ("$retryDirectory/attempt-"+[Guid]::NewGuid().ToString('N'))
        New-Item -ItemType Directory -Path $archive -Force | Out-Null
        $hashes=@{}
        foreach ($name in @('workflow-state.json','dev-deployment-progress.json','dev-deploy.log')) {
            $source=Join-Path $RunDirectory $name
            if (Test-Path -LiteralPath $source -PathType Leaf) {
                $hash=(Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash
                $destination=Join-Path $archive $name
                Copy-Item -LiteralPath $source -Destination $destination -ErrorAction Stop
                if ((Get-FileHash -LiteralPath $destination -Algorithm SHA256).Hash -cne $hash) { throw 'Dev deployment retry record preservation failed.' }
                $hashes[$name]=$hash
            }
        }
        $receipt=@{schemaVersion=1;action="Retry${stage}InSameRun";configurationFingerprint=$Fingerprint;atUtc=[DateTime]::UtcNow.ToString('o')}
        if ($CheckedDatabase) {
            $receipt.runReference=$RunDirectory
            $receipt.workflowId=$GateContext.WorkflowId
            $receipt.reservationId=$GateContext.ReservationId
            $receipt.hashes=$hashes
        }
        Write-MaintenanceJson $receipt (Join-Path $archive 'retry.json')
        # The saved intent makes a retry safe on either side of the old-progress removal.
        $state.status='ReadyToDeploy'
        if ($CheckedDatabase) { $state.databaseRecoveryAttempt=[IO.Path]::GetFileName($archive) }
        Save-UpdateWorkflowJson $state $statePath
        Remove-Item -LiteralPath $progressPath -ErrorAction Stop
        if ($CheckedDatabase) {
            Write-Host "前回のDatabase失敗記録を保全しました: $archive"
            Write-Host '同じControl予約と実行記録で配布を再試行します。'
        } else {
            Write-Host "前回のビルド失敗記録を保全しました: $archive"
            Write-Host '同じControl予約と実行記録でビルドを再試行します。'
        }
        return $state
    } finally { if ($lock) { $lock.Dispose() } }
}

function Stop-UpdateWorkflowConfigurationChange($Active, $State, [string]$RunDirectory, [string]$Fingerprint, [string]$Label) {
    $status=if ($State) { $State.status } else { '不明（workflow-state.jsonなし）' }
    $seed=if ($State -and $State.Contains('seedStatus')) { $State.seedStatus } else { '不明' }
    $entry=if ($Label -eq 'Dev') { '01/02/03' } else { '16' }
    $guidance=if ($State -and $State.status -in @('WaitingForStartup','PublishingPatch','Completed')) {
        '配置後の実行記録です。設定を元に戻して再開してください。Devでは前回と同じ更新モード・テスト条件も必要です。起動待ちなら対象サーバーを起動してください。-Recovery Restartではやり直せません。'
    } else {
        '配布未着手を確認できません。設定を元に戻して再開するか、前回の配布ログとDB・配置先・子プロセスの終了を確認し、配布失敗時の復旧手順に従ってください。'
    }
    throw @"
Configuration changed while an update workflow run is active.
このエラーは実行中プロセスの検出ではなく、未完了記録と今回の設定識別値の不一致です。
前回の状態: $status / マスタ投入: $seed
前回の記録: $RunDirectory
前回の識別値: $($Active.configurationFingerprint)
今回の識別値: $Fingerprint
$guidance
$entry の入口で再開できます。識別値だけでは変更項目を特定できません。記録の削除やプロセス終了だけでは解消しません。
"@
}

function Get-UpdateWorkflowRecoveryDecision([string]$RunDirectory, [string]$Label, [string]$Fingerprint) {
    if (Test-UpdateWorkflowMigrationEvidence $RunDirectory) { throw '移行記録があります。新規実行へ切り替えず、60_tool/db/player-migration/run.bat に同じ設定と実行記録先を指定して再開してください。' }
    if (Test-UpdateWorkflowUndeployedRun $RunDirectory $Label $Fingerprint) { return @{kind='Fresh';reason='配布未着手の実行記録です。前回の記録を保全して新しい設定で開始します。'} }
    if ($Label -eq 'Dev') {
        if (Test-Path -LiteralPath (Join-Path $RunDirectory 'deploy-action-success.json') -PathType Leaf) { return @{kind='Resume';reason='Dev配置完了済みです。再配布せず再開します。'} }
        $path=Join-Path $RunDirectory 'dev-deployment-progress.json'
        if (Test-Path -LiteralPath $path) {
            $progress=Get-Content -Raw -Encoding UTF8 -LiteralPath $path | ConvertFrom-Json -AsHashtable
            if ($progress.schemaVersion -ne 1 -or $progress.configurationFingerprint -cne $Fingerprint -or
                $progress.stage -cnotin @('Build','Database','Files','Completed') -or $progress.status -cnotin @('Running','Failed','Completed')) {
                throw 'Dev配置の進行記録が不正です。自動復旧せず記録を確認してください。'
            }
            if ($progress.stage -ceq 'Completed' -and $progress.status -ceq 'Completed') { return @{kind='Resume';reason='Dev配置完了を進行記録で確認しました。'} }
            if ($progress.stage -ceq 'Build' -and $progress.buildIsolated -eq $true -and $progress.status -ceq 'Failed') {
                return @{kind='Fresh';reason='DB更新・外部配置より前のビルド失敗が記録されています。'}
            }
            return @{kind='Manual';reason="前回は $($progress.stage) 段階で停止しました。DB更新・配置先の状態確認が必要です。"}
        }
        return @{kind='Manual';reason='旧形式のDev実行記録のため停止位置を自動判定できません。dev-deploy.logとDB・配置先を確認してください。'}
    }
    $syncRequired = Test-UpdateWorkflowWorldPlacementSyncRequired $RunDirectory
    $syncStarted = Test-Path -LiteralPath (Join-Path $RunDirectory 'world-placement-sync-started.json') -PathType Leaf
    $syncCompleted = Test-UpdateWorkflowWorldPlacementSyncCompleted $RunDirectory
    $path=Join-Path $RunDirectory 'deployment.json'
    if (!(Test-Path -LiteralPath $path)) { return @{kind='Manual';reason='配布journalがありません。外部配置と前回の子プロセス終了を確認してください。'} }
    $journal=Get-Content -Raw -Encoding UTF8 -LiteralPath $path | ConvertFrom-Json -AsHashtable
    $opCount = @($journal.operations).Count
    if ($journal.version -ne 1 -or $journal.runId -notmatch '^[a-f0-9]{32}$' -or ($opCount -eq 0 -and !$syncRequired)) { throw '配布journalが不正です。自動復旧できません。' }
    $indices=[Collections.Generic.HashSet[long]]::new()
    foreach ($op in @($journal.operations)) {
        if (($op.index -isnot [int] -and $op.index -isnot [long]) -or $op.index -lt 0 -or !$indices.Add([long]$op.index)) { throw '配布journalの項目番号が不正です。' }
        $root=Get-MaintenanceAbsolutePath $op.root
        $relative=[IO.Path]::GetRelativePath($root,$op.destination)
        if ((Resolve-MaintenanceChild $root $relative) -ne $op.destination -or $relative -match '(^|[\\/])\.astral-maintenance([\\/]|$)') { throw '配布journalの配置先が不正です。' }
        $work=Resolve-MaintenanceChild $root ".astral-maintenance/$($journal.runId)/$($op.index)"
        foreach ($name in @('stage','backup','displaced')) {
            if ($op[$name] -ne (Join-Path $work $name)) { throw '配布journalの退避先が不正です。' }
            Assert-MaintenanceNoLinks $op[$name]
        }
    }
    if ($journal.status -ceq 'Deployed') {
        if ($syncRequired -or $syncStarted) {
            if ($syncCompleted) { return @{kind='Resume';reason='配布とワールド配置DB同期が完了済みです。'} }
            if ($syncStarted) { return @{kind='Manual';reason='ワールド配置DB同期が開始後に完了を確認できませんでした。DB状態とログを確認してください。'} }
            if ($opCount -eq 0) { return @{kind='Fresh';reason='ワールド配置DB同期の開始前に失敗しました。記録を保全してやり直せます。'} }
            return @{kind='Restore';reason='ファイル配布後にワールド配置DB同期が開始前に失敗しました。必要に応じてファイル復旧を行ってから再実行してください。'}
        }
        return @{kind='Resume';reason='配布完了済みです。'}
    }
    $allowed=@('Pending','Prepared','Unchanged','Applying','Applied','Restoring','Restored')
    if (@($journal.operations | Where-Object { $_.status -cnotin $allowed }).Count) { throw '配布項目に不明な状態があります。自動復旧できません。' }
    if ($journal.status -ceq 'Restored' -and !@($journal.operations | Where-Object { $_.status -cin @('Applying','Applied','Restoring') }).Count) {
        return @{kind='Fresh';reason='ファイル復旧が完了しています。'}
    }
    if ($journal.status -cnotin @('Preparing','Applying','Failed')) { throw '配布journalの状態を自動判定できません。' }
    if (!@($journal.operations | Where-Object { $_.status -cnotin @('Pending','Prepared','Unchanged') }).Count) {
        foreach ($op in $journal.operations) {
            foreach ($name in @('backup','displaced')) {
                if (Test-Path -LiteralPath $op[$name]) { throw '未適用記録に退避ファイルがあります。自動で新規実行へ切り替えません。' }
            }
        }
        return @{kind='Fresh';reason='配置先の置換は未着手です。準備データを保全してやり直せます。'}
    }
    return @{kind='Restore';reason='一部の配置先が更新されています。バックアップからの復旧成功後にだけ新規実行へ切り替えます。'}
}

function Invoke-UpdateWorkflowRecovery {
    param([string]$RunDirectory, [string]$ActivePath, [string]$Label, [string]$Fingerprint,
        [ValidateSet('Auto','Restart','Restore')][string]$Recovery='Auto', [switch]$RecoveryChecked,
        [switch]$ServersStopped, [switch]$AdmissionClosed, [scriptblock]$RestoreAction,
        [switch]$ConfigurationChanged)
    $lock=$null
    try {
        try { $lock=[IO.File]::Open((Join-Path $RunDirectory 'run.lock'),'OpenOrCreate','ReadWrite','None') }
        catch [IO.IOException] { throw '前回の処理が実行中、または記録がロックされています。終了を待ってから再実行してください。' }
        $decision=Get-UpdateWorkflowRecoveryDecision $RunDirectory $Label $Fingerprint
        if ($decision.kind -eq 'Resume' -and $ConfigurationChanged -and (Test-UpdateWorkflowStartupRestart $RunDirectory $Label $Fingerprint)) {
            $decision=@{kind='Manual';reason='Dev配置済み・パッチ公開前の起動待ちで設定が変わっています。外部状態を確認して前回記録を保全し、新しい設定で再配布できます。'}
        }
        Write-Host "復旧判定: $($decision.reason)"
        Write-Host "前回の記録: $RunDirectory"
        if ($decision.kind -eq 'Resume') {
            if ($ConfigurationChanged) { throw '配置完了後に設定が変わっています。元の設定に戻して再開してください。' }
            if ($Label -eq 'Dev' -and !(Test-Path -LiteralPath (Join-Path $RunDirectory 'deploy-action-success.json'))) {
                Write-MaintenanceJson @{completedAtUtc=[DateTime]::UtcNow.ToString('o');recoveredFromProgress=$true} (Join-Path $RunDirectory 'deploy-action-success.json')
            }
            return $false
        }
        if ($decision.kind -eq 'Restore') {
            if ($Recovery -eq 'Restart') { throw '部分配布のため直接やり直せません。-Recovery Restoreを使用してください。' }
            if (!$RestoreAction -or $ConfigurationChanged) { throw '元の配布設定を戻し、16の復旧操作でファイルを復元してください。' }
            if ($Recovery -eq 'Auto') {
                if ([Console]::IsInputRedirected -or ($ServersStopped -and $AdmissionClosed)) { throw '復旧が必要です。全対象停止・入場制限後、-Recovery Restore -ServersStopped -AdmissionClosedで実行してください。' }
                $answer=Read-Host '1: バックアップから復旧して新規実行 / 2: 中止（既定）'
                if ($answer -cne '1') { throw '復旧を中止しました。記録は保持しています。' }
            }
            if (!$ServersStopped -or !$AdmissionClosed) {
                if ([Console]::IsInputRedirected) { throw '復旧には-ServersStoppedと-AdmissionClosedが必要です。' }
                if ((Read-Host '全配布元・配布先と自動書込みを停止し入場制限済みなら RESTORE と入力') -cne 'RESTORE') { throw '復旧の停止確認がありません。' }
            }
            foreach ($name in @('deployment.json','workflow-state.json')) {
                $source=Join-Path $RunDirectory $name
                if (Test-Path -LiteralPath $source) { Copy-Item -LiteralPath $source -Destination ($source+'.before-recovery-'+[Guid]::NewGuid().ToString('N')) -ErrorAction Stop }
            }
            # The existing child Restore takes run.lock and all server locks itself.
            $lock.Dispose(); $lock=$null
            & $RestoreAction $RunDirectory | Out-Host
            $lock=[IO.File]::Open((Join-Path $RunDirectory 'run.lock'),'Open','ReadWrite','None')
            $restored=Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $RunDirectory 'deployment.json') | ConvertFrom-Json -AsHashtable
            if ($restored.status -cne 'Restored') { throw '復旧完了を確認できません。前回記録を保持します。' }
            $decision=Get-UpdateWorkflowRecoveryDecision $RunDirectory $Label $Fingerprint
            if ($decision.kind -ne 'Fresh') { throw '復旧後の状態が不正です。前回記録を保持します。' }
        } elseif ($decision.kind -eq 'Manual') {
            if ($Recovery -eq 'Restore') { throw 'この実行には自動ファイル復旧を適用できません。DB・配置先を確認してください。' }
            if (!($Recovery -eq 'Restart' -and $RecoveryChecked -and $ServersStopped -and $AdmissionClosed)) {
                if ([Console]::IsInputRedirected -or ($ServersStopped -and $AdmissionClosed)) { throw 'Deployment will not redeploy automatically. 外部状態を確認した後だけ -Recovery Restart -RecoveryChecked -ServersStopped -AdmissionClosed を指定してください。' }
                Write-Host 'DB更新の適用結果・必要な復旧・配置先・前回の子プロセス終了を確認してください。これはDBや配置ファイルを復元する操作ではありません。'
                if ($Recovery -eq 'Auto' -and (Read-Host '1: 外部状態を確認済みとして記録を保全し新規実行 / 2: 中止（既定）') -cne '1') { throw '復旧を中止しました。記録は保持しています。' }
                if ((Read-Host '上記確認と全対象停止・入場制限が完了している場合のみ RECOVERY-CHECKED と入力') -cne 'RECOVERY-CHECKED') { throw '復旧確認がありません。記録は保持しています。' }
            }
        }
        $active=Get-Content -Raw -Encoding UTF8 -LiteralPath $ActivePath | ConvertFrom-Json -AsHashtable
        if ($active.relativeRunDirectory -cne [IO.Path]::GetFileName($RunDirectory)) { throw '実行記録の参照先が変わりました。中止します。' }
        $archive=Join-Path $RunDirectory ('active-run.before-recovery-'+[Guid]::NewGuid().ToString('N')+'.json')
        Write-MaintenanceJson @{reason=$decision.reason;action='ArchiveForNewRun';atUtc=[DateTime]::UtcNow.ToString('o')} ($archive+'.reason.json')
        $hash=(Get-FileHash -LiteralPath $ActivePath -Algorithm SHA256).Hash
        Move-Item -LiteralPath $ActivePath -Destination $archive -ErrorAction Stop
        if ((Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash -cne $hash) { throw '記録退避の確認に失敗しました。' }
        Write-Host "前回の記録を保全しました: $archive"
        Write-Host '新しい実行を開始します。'
        return $true
    } finally { if ($lock) { $lock.Dispose() } }
}
