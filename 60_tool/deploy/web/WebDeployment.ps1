function Test-WebDeviceName {
    param([string]$Name)

    return $Name.Split('.')[0].TrimEnd() -match '^(?:CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³]|CONIN\$|CONOUT\$)$'
}

function ConvertTo-WebDirectoryPath {
    param([string]$Path, [string]$Label)

    if (![IO.Path]::IsPathFullyQualified($Path) -or $Path -match '^[\\/]{2}[?.][\\/]') {
        throw "$Label には通常のドライブまたは UNC の絶対パスを指定してください。"
    }
    $fullPath = [IO.Path]::GetFullPath($Path).TrimEnd('\','/')
    $root = [IO.Path]::GetPathRoot($fullPath).TrimEnd('\','/')
    if ($fullPath -ieq $root) {
        throw "$Label にドライブや共有のルートは指定できません。"
    }
    foreach ($name in $fullPath.Substring($root.Length + 1).Split('\')) {
        if ($name -match '[. ]$|[<>:"|?*]' -or (Test-WebDeviceName $name)) {
            throw "$Label に使用できない名前が含まれています: $name"
        }
    }
    return $fullPath
}

function Resolve-WebSourcePath {
    param([string]$Path, [string]$Workspace, [string]$Label)

    $fullPath = ConvertTo-WebDirectoryPath $Path $Label
    $repositoryPrefix = 'C:\AstralRecord-Workspace\'
    if ($fullPath.StartsWith($repositoryPrefix, [StringComparison]::OrdinalIgnoreCase)) {
        return Join-Path $Workspace $fullPath.Substring($repositoryPrefix.Length)
    }
    return $fullPath
}

function Test-WebPathOverlap {
    param([string]$First, [string]$Second)

    return $First -ieq $Second -or
        $First.StartsWith($Second + '\', [StringComparison]::OrdinalIgnoreCase) -or
        $Second.StartsWith($First + '\', [StringComparison]::OrdinalIgnoreCase)
}

function Get-WebDeploymentPlan {
    param($Configuration, [string]$ConfigPath, [switch]$BuildOnly)

    $toolRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
    $workspace = Split-Path -Parent $toolRoot
    $web = Get-RequiredPropertyValue $Configuration 'web' 'web'
    $web.projectPath = Resolve-WebSourcePath (Get-RequiredPropertyValue $web 'projectPath' 'web.projectPath') $workspace 'web.projectPath'
    $web.buildOutputPath = Resolve-WebSourcePath (Get-RequiredPropertyValue $web 'buildOutputPath' 'web.buildOutputPath') $workspace 'web.buildOutputPath'
    if (!$web.projectPath.StartsWith($workspace + '\', [StringComparison]::OrdinalIgnoreCase) -or
        [IO.Path]::GetFileName($web.projectPath) -ine 'AstralRecordWeb.csproj' -or
        !(Test-Path -LiteralPath $web.projectPath -PathType Leaf)) {
        throw "作業ツリー内の AstralRecordWeb.csproj が見つかりません: $($web.projectPath)"
    }
    $projectDirectory = Split-Path -Parent $web.projectPath
    $projectBin = Join-Path $projectDirectory 'bin'
    if ($web.buildOutputPath -notmatch '^[A-Za-z]:\\' -or
        [IO.DriveInfo]::new([IO.Path]::GetPathRoot($web.buildOutputPath)).DriveType -eq [IO.DriveType]::Network -or
        ((Test-WebPathOverlap $web.buildOutputPath $projectDirectory) -and
            !$web.buildOutputPath.StartsWith($projectBin + '\', [StringComparison]::OrdinalIgnoreCase))) {
        throw 'web.buildOutputPath にはプロジェクト外または bin 配下のローカル出力先を指定してください。'
    }

    $settingsFiles = @($ConfigPath, $web.projectPath)
    $destinations = @{}
    foreach ($componentName in @('web','api','plugin','fileDatabase')) {
        $component = $Configuration.PSObject.Properties[$componentName]
        if (!$component -or !$component.Value) { continue }
        $pathProperty = $component.Value.PSObject.Properties['deployPath']
        if (!$pathProperty -or ![IO.Path]::IsPathFullyQualified([string]$pathProperty.Value)) { continue }
        $configuredPath = ConvertTo-WebDirectoryPath $pathProperty.Value "$componentName.deployPath"
        if (Test-WebPathOverlap $web.buildOutputPath $configuredPath) {
            throw "Web のビルド出力先は $componentName の配置先から分離してください。"
        }
        $destinations[$componentName] = $configuredPath
    }
    $destination = $destinations['web']
    if (!$BuildOnly) {
        $enabled = Get-RequiredPropertyValue $web 'enabled' 'web.enabled'
        if ($enabled -isnot [bool] -or !$enabled) { throw '06 番の Web 配布には web.enabled=true が必要です。' }
        if (!$destination) { throw 'web.deployPath には絶対パスを指定してください。' }
        if (Test-WebPathOverlap $destination $workspace) {
            throw 'Web 配置先は作業ツリーから分離してください。'
        }
        foreach ($componentName in @('api','plugin','fileDatabase')) {
            if ($destinations[$componentName] -and (Test-WebPathOverlap $destination $destinations[$componentName])) {
                throw "Web 配置先が $componentName の配置先と重複しています。"
            }
        }
        $web.deployPath = $destination
        $settingsFiles += Join-Path $destination 'appsettings.json'
        $backup = Get-RequiredPropertyValue $web 'backup' 'web.backup'
        if ((Get-RequiredPropertyValue $backup 'enabled' 'web.backup.enabled') -isnot [bool]) {
            throw 'web.backup.enabled には true または false を指定してください。'
        }
        if ($backup.enabled) {
            $folderName = Get-RequiredPropertyValue $backup 'folderName' 'web.backup.folderName'
            if ($folderName -notmatch '^[\w-](?:[\w.-]*[\w-])?$' -or (Test-WebDeviceName $folderName) -or
                $folderName -like 'appsettings*.json' -or $folderName -iin @('app_offline.htm','web.config')) {
                throw 'web.backup.folderName にはサイト設定と重複しない配置先直下のフォルダ名を指定してください。'
            }
        }
        foreach ($name in @('preserveDirectories','preserveFilePatterns')) {
            $property = $web.PSObject.Properties[$name]
            if (!$property) { $web | Add-Member -NotePropertyName $name -NotePropertyValue @() }
            elseif ($null -eq $property.Value) { $property.Value = @() }
        }
        $web.preserveDirectories = @(
            foreach ($directory in $web.preserveDirectories) {
                if ([string]::IsNullOrWhiteSpace($directory) -or [IO.Path]::IsPathRooted($directory)) {
                    throw 'web.preserveDirectories には配置先内の相対パスを指定してください。'
                }
                $preserved = ConvertTo-WebDirectoryPath (Join-Path $destination $directory) 'web.preserveDirectories'
                if (!$preserved.StartsWith($destination + '\', [StringComparison]::OrdinalIgnoreCase)) {
                    throw 'web.preserveDirectories には配置先内の相対パスを指定してください。'
                }
                if ($backup.enabled -and (Test-WebPathOverlap $preserved (Join-Path $destination $backup.folderName))) {
                    throw 'Web のバックアップ先と保持ディレクトリを分離してください。'
                }
                [IO.Path]::GetRelativePath($destination, $preserved)
            }
        )
        $backupExclusions = $backup.PSObject.Properties['excludeFilePatterns']
        $filePatterns = @($web.preserveFilePatterns)
        if ($backupExclusions -and $null -ne $backupExclusions.Value) { $filePatterns += @($backupExclusions.Value) }
        foreach ($pattern in $filePatterns) {
            if ([string]::IsNullOrWhiteSpace($pattern) -or $pattern -match '[/\\:]') {
                throw 'Web の保持ファイル・バックアップ除外にはファイル名またはパターンを指定してください。'
            }
        }
    }

    return [pscustomobject]@{
        ConfigPath = $ConfigPath
        ProjectPath = $web.projectPath
        BuildOutputPath = $web.buildOutputPath
        DeployPath = if (!$BuildOnly) { $destination }
        ScriptFiles = @(
            (Join-Path $PSScriptRoot 'Deploy-Web.ps1')
            $PSCommandPath
            (Join-Path $toolRoot 'invoke-powershell7.ps1')
            (Join-Path $toolRoot 'deploy/_shared/deploy-debug.ps1')
            (Join-Path $toolRoot 'deploy/_shared/ReleaseArtifacts.ps1')
            if (!$BuildOnly) {
                (Join-Path $toolRoot 'dev/control-gate/Control.Gate.psm1')
                (Join-Path $toolRoot 'dev/control-gate/Control.DevLifecycle.ps1')
            }
        )
        SettingsFiles = $settingsFiles
    }
}

function Assert-WebDirectory {
    param([string]$Path)

    # /MIR とバックアップの起点を別の場所へ転送するパスは使用しない。
    for ($current = $Path; $current; $current = [IO.Path]::GetDirectoryName($current)) {
        $item = Get-Item -LiteralPath $current -Force -ErrorAction SilentlyContinue
        if ($item -and (!$item.PSIsContainer -or ($item.Attributes -band [IO.FileAttributes]::ReparsePoint))) {
            throw "Web のディレクトリにファイルやリンクを指定できません: $current"
        }
    }
}

# 公開ノートはエディタからも更新される。古い作業ツリーで /MIR を実行して記事を巻き戻さない。
function Assert-WebReleaseNotes([string]$Site,[string]$Output) {
    $live = Join-Path $Site 'release-notes'
    $build = Join-Path $Output 'release-notes'
    if (![IO.Directory]::Exists($live)) { return }
    Assert-ReleasePath $build
    foreach ($name in Get-ReleaseFiles $live) {
        if ($name -notmatch '\.md$' -or [IO.Path]::GetFileName($name) -ieq 'README.md') { continue }
        $current = [IO.File]::ReadAllText((Join-Path $live $name)).ReplaceLineEndings()
        $header = ($current -split '(?m)^---\r?$',3)
        if ($header.Count -eq 3 -and $header[1] -match '(?im)^\s*status:\s*draft\s*$' -and
            ([regex]::Matches($header[1],'(?im)^\s*status\s*:')).Count -eq 1) { continue }
        $next = Join-Path $build $name
        Assert-ReleasePath $next
        if (![IO.File]::Exists($next) -or $current -cne [IO.File]::ReadAllText($next).ReplaceLineEndings()) {
            throw "公開済みノート $name が不足または相違しています。リリースノートの公開内容を配布元の作業ツリーに反映してください。"
        }
    }
}

function Save-WebRelease([string]$Output) {
    $stage = New-ReleaseStage Web
    try {
        # 配置環境の設定・接続情報を保管せず、発行された Web のファイル名とハッシュだけを記録する。
        $assets = [ordered]@{}
        foreach ($name in Get-ReleaseFiles $Output) {
            if ($name -match '(^|/)(appsettings[^/]*\.json|web\.config|token\.txt|\.astralrecord[^/]*)$') { continue }
            $assets[$name] = Get-ReleaseHash (Join-Path $Output $name)
        }
        if (!$assets['AstralRecordWeb.dll']) { throw 'Web の成果物を確認できません。' }
        $dir = Join-Path $stage 'payload'
        $null = [IO.Directory]::CreateDirectory($dir)
        [IO.File]::WriteAllText((Join-Path $dir 'artifacts.json'), ($assets | ConvertTo-Json -Compress))
        $id = Save-ReleaseCandidate Web $stage
        Write-ReleaseDeployment Web $id
    } finally { Remove-ReleaseStage Web $stage }
}

function Invoke-WebDeployment {
    param($Component, [string]$ConfigText, $Plan, [switch]$BuildOnly)

    if (!(Test-CommandExists -Name 'dotnet')) { throw '.NET SDK の dotnet コマンドが見つかりません。' }
    Assert-WebDirectory $Plan.BuildOutputPath
    $buildLock = $null
    $deployLock = $null
    $settingsLock = $null
    $gate = $null
    $runReference = ''
    $recoveryRequired = $false
    $outcome = 'Failed'
    try {
        if (!$BuildOnly) {
            if (!(Test-CommandExists -Name 'robocopy')) { throw 'robocopy コマンドが見つかりません。' }
            Import-Module (Join-Path $PSScriptRoot '../../dev/control-gate/Control.Gate.psm1') -Force
            $gateConfiguration = ConvertFrom-Json -InputObject $ConfigText -AsHashtable
            $mode = Get-ControlGateMode $gateConfiguration
            Assert-WebDirectory $Plan.DeployPath
            if ($Component.backup.enabled) {
                Assert-WebDirectory (Join-Path $Plan.DeployPath $Component.backup.folderName)
            }
            $settingsPath = Join-Path $Plan.DeployPath 'appsettings.json'
            if (!(Test-Path -LiteralPath $settingsPath -PathType Leaf)) {
                throw "配置先に AstralRecord Web 用の appsettings.json が見つかりません: $($Plan.DeployPath)"
            }
            $settingsLock = [IO.File]::Open($settingsPath, 'Open', 'Read', 'Read')
            $settings = Read-JsonFile -Label 'Web 配置先の appsettings.json' -Path $settingsPath
            $null = Get-RequiredPropertyValue $settings 'AstralRecordApi' 'Web 配置先の AstralRecordApi 設定'
            if ($mode -ceq 'Managed') {
                $runReference = New-ControlGateRunReference (Join-Path $env:LOCALAPPDATA 'AstralRecord/WebDeploy')
                $reservation = @{
                    Configuration = $gateConfiguration; Operation = '01'; DirectoriesOnly = $true
                    RuntimeServerIds = @(); AffectedPaths = @($Plan.DeployPath); RequiredState = 'Stopped'
                    RunReference = $runReference
                }
                $gate = Enter-ControlGate @reservation
                Write-Host "Control 予約: $($gate.ReservationId)  実行参照: $runReference"
                Assert-ControlGateStep $gate 'Deploy'
            }
            $deployLock = Enter-DotNetDeploymentLock -Path $Plan.DeployPath -Name 'Web' -LockName $script:webDeploymentLockName
        }
        $buildLock = Enter-DotNetDeploymentLock -Path $Plan.BuildOutputPath -Name 'Web' -LockName $script:webDeploymentLockName -BuildOutput
        Publish-DotNetProject -Component $Component -Name 'Web'
        foreach ($artifact in @('AstralRecordWeb.dll','web.config')) {
            if (!(Test-Path -LiteralPath (Join-Path $Plan.BuildOutputPath $artifact) -PathType Leaf)) {
                throw "Web の発行成果物が見つかりません: $artifact"
            }
        }
        Write-Step "Web のビルドが完了しました。$($Plan.BuildOutputPath)"
        if ($BuildOnly) { return }

        if ($gate) { Assert-ControlGateStep $gate 'Deploy' }
        if ($Component.backup.enabled) {
            $backupName = $Component.backup.folderName
            if (Test-Path -LiteralPath (Join-Path $Plan.BuildOutputPath $backupName)) {
                throw "Web のバックアップ名が発行成果物と重複しています: $backupName"
            }
            Assert-WebDirectory (Join-Path $Plan.DeployPath $backupName)
        }
        if (Test-Path -LiteralPath (Join-Path $Plan.DeployPath 'web.config') -PathType Leaf) {
            $Component.preserveFilePatterns = @($Component.preserveFilePatterns) + 'web.config'
        }
        $deployment = @{
            Component = $Component; Name = 'Web'; RestoreOnFailure = $true; RecoveryRequired = [ref]$recoveryRequired
            DeploymentLockName = $script:webDeploymentLockName; SiteOnly = $true
        }
        Assert-WebReleaseNotes $Plan.DeployPath $Plan.BuildOutputPath
        Deploy-WebArtifact @deployment
        Save-WebRelease $Plan.BuildOutputPath
        $outcome = 'Succeeded'
    } finally {
        if ($buildLock) { $buildLock.Dispose() }
        if ($deployLock) { $deployLock.Dispose() }
        if ($settingsLock) { $settingsLock.Dispose() }
        if ($gate -and $recoveryRequired) {
            Write-Warning "Web の復旧を確認できないため Control 予約 $($gate.ReservationId) を保持します。予約記録: $($gate.LeaseFile)  実行参照: $runReference"
        } elseif ($gate) {
            try { Complete-ControlGate $gate $runReference -Outcome $outcome }
            catch {
                if ($outcome -ceq 'Succeeded') { throw }
                Write-Warning "Control 予約 $($gate.ReservationId) の解放に失敗しました。予約記録: $($gate.LeaseFile)  実行参照: $runReference  $($_.Exception.Message)"
            }
        }
    }
    Write-Step "Web の配置が完了しました。$($Plan.DeployPath)"
}
