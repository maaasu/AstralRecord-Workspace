function Add-ActionRingHudJavaEntries {
    param($Entries, $SkillIcons)

    $source = Join-Path $root 'sources/action-ring-hud/java'
    $manifestPath = Join-Path $source 'skill_tiles.sha256.json'
    $manifest = Get-Content -Raw -Encoding UTF8 -LiteralPath $manifestPath | ConvertFrom-Json
    $regenerate = 'Regenerate the action-ring HUD with scripts/generators/generate-action-ring-hud.py after changing skill sprites.'
    if (@($manifest.PSObject.Properties).Count -ne $SkillIcons.Ids.Count) {
        throw $regenerate
    }

    $sha256 = [Security.Cryptography.SHA256]::Create()
    try {
        foreach ($id in $SkillIcons.Ids) {
            $tile = [Convert]::FromBase64String($SkillIcons.Tiles.PSObject.Properties[[string]$id].Value)
            $digest = [BitConverter]::ToString($sha256.ComputeHash($tile)).Replace('-', '').ToLowerInvariant()
            $property = $manifest.PSObject.Properties[[string]$id]
            if (!$property -or $property.Value -cne $digest) {
                throw "Skill sprite $id changed. $regenerate"
            }
        }
    } finally {
        $sha256.Dispose()
    }

    $texturePrefix = 'assets/astralrecord/textures/font/action_ring_hud'
    $atlases = [Collections.Generic.HashSet[string]]::new()
    foreach ($count in 1..8) {
        $name = if ($count -eq 8) { 'action_ring_hud' } else { "action_ring_hud_$count" }
        $font = [IO.File]::ReadAllText((Join-Path $source "$name.json"), $utf8).Replace("`r`n", "`n")
        foreach ($provider in (ConvertFrom-Json $font).providers) {
            if ($provider.type -eq 'bitmap') {
                $atlas = $provider.file.Split('/')[-1]
                if ($atlases.Add($atlas)) {
                    $Entries.Add("$texturePrefix/$atlas", [IO.File]::ReadAllBytes((Join-Path $source $atlas)))
                }
            }
        }
        $Entries.Add("assets/astralrecord/font/$name.json", $utf8.GetBytes($font))
    }
}
