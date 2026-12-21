#requires -Version 7.2
# 退避ファイルを想定したローカル検証のみ。実際の接続設定、API、DB は使用しない。
$ErrorActionPreference = 'Stop'
$root = Join-Path ([IO.Path]::GetTempPath()) ('ar-placement-import-' + [guid]::NewGuid().ToString('N'))
$tool = Join-Path $PSScriptRoot 'WorldPlacementDbTool.csproj'
$prod = Join-Path $root '10_Prod/data'
$dev = Join-Path $root '10_Dev/data'
$worlds = Join-Path $root '60.features.world'
$snapshot = Join-Path $root 'original.json'
$preview = Join-Path $root 'preview.json'
foreach ($directory in @($prod,$dev,$worlds)) { $null = [IO.Directory]::CreateDirectory($directory) }
[IO.File]::WriteAllText((Join-Path $worlds 'v1.hub.yml'), "id: hub`nbaseWorldPath: hub")
foreach ($path in @($prod,$dev)) {
    [IO.File]::WriteAllText((Join-Path $path 'gathering_spawners.yml'), 'spawners: [{ id: ore, world: hub, x: 1, y: 2, z: 3 }]')
    [IO.File]::WriteAllText((Join-Path $path 'text_displays.yml'), 'textDisplays: [{ id: greeting, text: ようこそ, world: hub, x: 5, y: 2, z: 3 }]')
    [IO.File]::WriteAllText((Join-Path $path 'server_records.yml'), 'placements: [{ id: board, type: gold, world: hub, x: 7, y: 2, z: 3, yaw: 0, pitch: 0 }]')
}
$original = @{schemaVersion=1; revision='11'; placements=@(@{placementId='npc';kind='npc';worldName='hub';worldId='hub';templateId='guide';x=10;y=2;z=8;yaw=0;pitch=0;enabled=$true})}
[IO.File]::WriteAllText($snapshot, ($original | ConvertTo-Json -Depth 8))
function Test-PlacementCommand([string[]]$Arguments, [string]$ErrorText = '') {
    $result = & dotnet run --no-build --project $tool -- @Arguments 2>&1 | Out-String
    if ($ErrorText) {
        if ($LASTEXITCODE -eq 0 -or !$result.Contains($ErrorText)) { throw "安全条件が満たされていません。 $ErrorText" }
        return
    }
    if ($LASTEXITCODE -ne 0 -or $result -notmatch '確認ハッシュ ([a-f0-9]{64})') { throw $result }
    return $Matches[1]
}
$devArgs = @('--snapshot',$snapshot,'--import',$dev,'--worlds',$worlds)
$prodArgs = @('--snapshot',$snapshot,'--import',$prod,'--worlds',$worlds,'--environment','channels')
$devHash = Test-PlacementCommand $devArgs
$prodHash = Test-PlacementCommand ($prodArgs + @('--output',$preview))
if ($prodHash -ceq $devHash -or (Test-PlacementCommand $prodArgs) -cne $prodHash) { throw '環境別の承認ハッシュが不正です。' }
$after = [IO.File]::ReadAllText($preview) | ConvertFrom-Json
if ($after.revision -ne '12' -or $after.placements.Count -ne 4 -or $after.placements[0].placementId -cne 'npc') {
    throw '既存の配置を保持して 3 種類を追加できません。'
}
$again = Join-Path $root 'again.json'
$prodArgs[1] = $preview
$null = Test-PlacementCommand ($prodArgs + @('--output',$again))
if ((Get-FileHash $preview).Hash -ne (Get-FileHash $again).Hash) { throw '再取り込みで配置または revision が変化しました。' }
Test-PlacementCommand ($prodArgs + @('--output',$preview)) 'IOException'
Test-PlacementCommand ($prodArgs + @('--apply',$prodHash)) '--output'
Test-PlacementCommand ($devArgs + @('--environment','channels')) '10_Prod'
Test-PlacementCommand ($prodArgs[0..5]) '10_Prod'
$settings = Join-Path $root 'AstralRecordApi/appsettings.json'
$null = [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($settings))
[IO.File]::WriteAllText($settings, '{"ConnectionStrings":{"WorldPlacementDev":"Database=WorldPlacementDevDB"}}')
$prodArgs[0] = '--settings'
$prodArgs[1] = $settings
Test-PlacementCommand $prodArgs 'WorldPlacement を明示'
[IO.File]::WriteAllText($settings, '{"ConnectionStrings":{"WorldPlacement":"Database=WorldPlacementDevDB"}}')
Test-PlacementCommand $prodArgs 'WorldPlacementDB に限定'
$partial = Join-Path $root 'partial/10_Prod/data'
$null = [IO.Directory]::CreateDirectory($partial)
$argsWithoutGathering = @('--snapshot',$snapshot,'--import',$partial,'--worlds',$worlds,'--environment','channels')
Test-PlacementCommand $argsWithoutGathering '移行対象がありません'
foreach ($file in @('text_displays.yml','server_records.yml')) {
    [IO.File]::Copy((Join-Path $prod $file), (Join-Path $partial $file))
}
$subset = Join-Path $root 'partial.json'
$null = Test-PlacementCommand ($argsWithoutGathering + @('--output',$subset))
$result = [IO.File]::ReadAllText($subset) | ConvertFrom-Json
if ($result.placements.Count -ne 3 -or $result.placements.kind -contains 'gathering_spawner') { throw '未配置の採集スポナーを 0 件として扱えません。' }
if ($IsWindows) {
    $null = New-Item -ItemType Junction -Path (Join-Path $partial 'gathering_spawners.yml') -Target $worlds
    Test-PlacementCommand $argsWithoutGathering 'リンク'
}
Write-Host '3 種類の追加、採集なし・全件なし、リンク拒否、冪等性、環境別の承認、上書き防止、本番入力制限を確認しました。'
