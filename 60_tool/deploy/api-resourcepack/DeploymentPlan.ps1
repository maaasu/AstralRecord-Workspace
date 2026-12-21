function Resolve-ApiResourcePackSourcePath {
    param([string]$Path, [string]$Workspace)

    if (![IO.Path]::IsPathFullyQualified($Path)) {
        throw 'API と migration のプロジェクト・設定・出力先には絶対パスを指定してください。'
    }
    $fullPath = [IO.Path]::GetFullPath($Path)
    # 共有設定のワークスペース内のパスは、05 を呼び出した作業ツリーで解決する。
    $repositoryPrefix = 'C:\AstralRecord-Workspace\'
    if ($fullPath.StartsWith($repositoryPrefix, [StringComparison]::OrdinalIgnoreCase)) {
        return Join-Path $Workspace $fullPath.Substring($repositoryPrefix.Length)
    }
    return $fullPath
}

function Get-ApiResourcePackDeploymentPlan {
    param($Configuration, [string]$ConfigPath, [switch]$AllowOptionalMigrations)

    if (!$Configuration.api.enabled) { throw '05 番の配布には api.enabled=true が必要です。' }
    $toolRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
    $workspace = Split-Path -Parent $toolRoot
    $api = $Configuration.api
    $api.projectPath = Resolve-ApiResourcePackSourcePath $api.projectPath $workspace
    $api.buildOutputPath = Resolve-ApiResourcePackSourcePath $api.buildOutputPath $workspace
    if (![IO.Path]::IsPathFullyQualified([string]$api.deployPath)) {
        throw 'api.deployPath には API サイトの絶対パスを指定してください。'
    }
    $api.deployPath = [IO.Path]::GetFullPath([string]$api.deployPath).TrimEnd('\','/')
    $outputRoot = $api.buildOutputPath.TrimEnd('\','/')
    if ($outputRoot.Equals($api.deployPath, [StringComparison]::OrdinalIgnoreCase) -or
        $outputRoot.StartsWith($api.deployPath + '\', [StringComparison]::OrdinalIgnoreCase) -or
        $api.deployPath.StartsWith($outputRoot + '\', [StringComparison]::OrdinalIgnoreCase)) {
        throw 'API のビルド出力先と配布先は別のディレクトリにしてください。'
    }

    $settingsFiles = @($ConfigPath, (Join-Path $api.deployPath 'appsettings.json'))
    $migrationSources = [ordered]@{}
    foreach ($name in @('databaseMigrations', 'historyDatabaseMigrations', 'managementDatabaseMigrations')) {
        $property = $Configuration.PSObject.Properties[$name]
        if (!$property -or !$property.Value -or !$property.Value.enabled) {
            if ($name -eq 'databaseMigrations' -or $AllowOptionalMigrations) { continue }
            throw "05 番の配布には $name.enabled=true が必要です。"
        }
        $migration = $property.Value
        $migration.projectPath = Resolve-ApiResourcePackSourcePath $migration.projectPath $workspace
        $migration.configPath = Resolve-ApiResourcePackSourcePath $migration.configPath $workspace
        $settingsFiles += $migration.configPath
        $migrationSources[$name] = $migration
    }

    $resourcePackRoot = Join-Path $workspace '50_resourcepack'
    return [pscustomobject]@{
        ConfigPath = $ConfigPath
        ProjectPath = $api.projectPath
        BuildOutputPath = $api.buildOutputPath
        DeployPath = $api.deployPath
        ResourcePackPaths = @(
            $resourcePackRoot
            (Join-Path $workspace '10_plugin/AstralRecordGeyserExtension/src/main/resources/bedrock-pack-validation.properties')
        )
        AffectedRuntimeServerIds = @()
        ScriptFiles = @(
            (Join-Path $PSScriptRoot 'Deploy-ApiResourcePack.ps1')
            $PSCommandPath
            (Join-Path $toolRoot 'invoke-powershell7.ps1')
            (Join-Path $toolRoot 'deploy/_shared/deploy-debug.ps1')
            (Join-Path $toolRoot 'dev/control-gate/Control.Gate.psm1')
            (Join-Path $toolRoot 'dev/control-gate/Control.DevLifecycle.ps1')
            (Join-Path $resourcePackRoot 'scripts/build-resourcepack.ps1')
        )
        SettingsFiles = $settingsFiles
        MigrationSources = $migrationSources
    }
}
