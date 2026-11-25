function Assert-LocationHudAdventureIcons {
    param($Providers, [IO.Stream] $Atlas, [string] $ExpectedHash)

    $glyphs = [string][char]0xEB00 + [char]0xEB01 + [char]0xEB02
    if ($Providers.Count -ne 2 -or $Providers[1].type -cne 'bitmap' -or
        $Providers[1].file -cne 'astralrecord:font/location_hud_adventure_icons.png' -or
        $Providers[1].height -ne 79 -or $Providers[1].ascent -ne -4096 -or
        @($Providers[1].chars).Count -ne 1 -or $Providers[1].chars[0] -cne $glyphs) {
        throw 'Invalid Location HUD adventure icon font. Run scripts/generate-quest-hud-java.py to regenerate it.'
    }

    $atlasHash = (Get-FileHash -InputStream $Atlas -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($atlasHash -cne $ExpectedHash) {
        throw 'Location HUD adventure icon atlas SHA-256 differs. Run scripts/generate-quest-hud-java.py to regenerate it.'
    }
}
