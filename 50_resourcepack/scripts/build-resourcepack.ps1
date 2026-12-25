param(
    [string] $OutputDirectory = (Join-Path (Split-Path -Parent $PSScriptRoot) 'dist')
)

# Pack validators read optional JSON properties as $null, including when invoked by deploy-debug.
Set-StrictMode -Off
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$bedrockRoot = Join-Path $root 'bedrock'
$versionsRoot = Join-Path $root 'versions'
$overlaysRoot = Join-Path $root 'overlays'
$buildScriptsRoot = Join-Path $PSScriptRoot 'builders'
$utf8 = [System.Text.UTF8Encoding]::new($false)

if (-not ('AstralRecordPackZip' -as [type])) {
    Add-Type -Path (Join-Path $buildScriptsRoot 'pack-zip.cs')
}

function Read-PackEntries {
    param([string] $BasePath, [string[]] $Names)

    $entries = [System.Collections.Generic.SortedDictionary[string, byte[]]]::new([StringComparer]::Ordinal)
    Add-PackEntries $entries $BasePath $Names
    return ,$entries
}

function Add-PackEntries {
    param($Entries, [string] $BasePath, [string[]] $Names)

    foreach ($name in $Names) {
        $bytes = [System.IO.File]::ReadAllBytes((Join-Path $BasePath $name))
        if ($name.EndsWith('.json') -or $name.EndsWith('.mcmeta') -or $name.EndsWith('.txt') -or
            $name.EndsWith('.material') -or $name.EndsWith('.vsh') -or $name.EndsWith('.glsl')) {
            # Keep tracked text assets identical across LF and CRLF checkouts.
            $bytes = $utf8.GetBytes($utf8.GetString($bytes).Replace("`r`n", "`n"))
        }
        $entries.Add($name, $bytes)
    }
}

function Get-ContentUuid {
    param([string] $Namespace, [string] $Fingerprint)

    # RFC 9562 UUIDv5 with the namespace bytes in network order.
    $hex = $Namespace.Replace('-', '')
    $namespaceBytes = [byte[]]::new(16)
    for ($i = 0; $i -lt 16; $i++) {
        $namespaceBytes[$i] = [Convert]::ToByte($hex.Substring($i * 2, 2), 16)
    }
    $sha1 = [System.Security.Cryptography.SHA1]::Create()
    try {
        $hash = $sha1.ComputeHash([byte[]] ($namespaceBytes + $utf8.GetBytes($Fingerprint)))
        $hash[6] = ($hash[6] -band 0x0f) -bor 0x50
        $hash[8] = ($hash[8] -band 0x3f) -bor 0x80
        $uuidHex = [BitConverter]::ToString($hash, 0, 16).Replace('-', '').ToLowerInvariant()
        return [Guid]::ParseExact($uuidHex, 'N').ToString('D')
    }
    finally {
        $sha1.Dispose()
    }
}

function Write-Pack {
    param([string] $Path, $Entries)

    [AstralRecordPackZip]::Write($Path, $Entries)
    Write-Host "Created $Path"
}

# Package damage numbers plus the custom items selected by the registry.
. (Join-Path $buildScriptsRoot 'item-models.ps1')
. (Join-Path $buildScriptsRoot 'action-ring-panel.ps1')
. (Join-Path $buildScriptsRoot 'action-ring-hud-java.ps1')
. (Join-Path $buildScriptsRoot 'action-ring-hud-bedrock.ps1')
. (Join-Path $buildScriptsRoot 'buff-hud-java.ps1')
. (Join-Path $PSScriptRoot 'location-hud-adventure-icons.ps1')
. (Join-Path $buildScriptsRoot 'armor-assets.ps1')
. (Join-Path $buildScriptsRoot 'gui-assets.ps1')
$hudOverlayShaders = @(
    'quest_hud_84/assets/minecraft/shaders/core/rendertype_text.vsh'
    'quest_hud_88/assets/minecraft/shaders/core/text.vsh'
    'quest_hud_97/assets/minecraft/shaders/core/text.vsh'
)
$hudTextShaders = @(
    'assets/minecraft/shaders/core/rendertype_text.vsh'
) + $hudOverlayShaders
$java = Read-PackEntries $root @(
    'pack.mcmeta'
    'pack.png'
    'assets/astralrecord/font/action_ring_cooldown.json'
    'assets/astralrecord/textures/font/action_ring_cooldown.png'
    'assets/astralrecord/font/action_ring_label.json'
    'assets/astralrecord/textures/font/action_ring_label.png'
    'assets/astralrecord/textures/font/action_ring_label_icons.png'
    'assets/astralrecord/font/action_ring_vfx.json'
    'assets/astralrecord/textures/font/action_ring_vfx.png'
    'assets/astralrecord/textures/font/action_ring_vfx_icons.png'
    'assets/astralrecord/font/skill_cast.json'
    'assets/astralrecord/textures/font/skill_cast/icon_cast_orb.png'
    'assets/astralrecord/textures/font/skill_cast/icon_wing_left.png'
    'assets/astralrecord/textures/font/skill_cast/icon_wing_right.png'
    'assets/astralrecord/textures/font/skill_cast/icon_timer.png'
    'assets/astralrecord/textures/font/skill_cast/activation_banner.png'
    'assets/astralrecord/font/dodge_charges.json'
    'assets/astralrecord/textures/font/dodge_charges.png'
    'assets/astralrecord/textures/font/location_hud_adventure_icons.png'
    'assets/astralrecord/font/location_hud_icons.json'
    'assets/astralrecord/font/location_hud_text.json'
    'assets/astralrecord/textures/font/location_hud_text.png'
    'licenses/NOTICE-Quest-Pixel.txt'
    'licenses/LICENSE-Unifont-17.0.01.txt'
    'licenses/OFL-NotoSansJP.txt'
    'assets/astralrecord/font/quest_hud.json'
    'assets/astralrecord/font/quest_hud_space.json'
    'assets/astralrecord/textures/font/quest_hud_pixel.png'
    'assets/astralrecord/textures/font/quest_hud_text_hd.png'
    'assets/astralrecord/font/quest_hud_pixel_text.json'
    'assets/astralrecord/textures/font/quest_hud_pixel_text.png'
    'assets/minecraft/shaders/core/rendertype_text.vsh'
    'assets/minecraft/textures/gui/container/inventory.png'
    'assets/minecraft/textures/gui/sprites/hud/hotbar.png'
    'assets/minecraft/textures/gui/sprites/hud/hotbar_selection.png'
    'assets/minecraft/textures/gui/sprites/hud/hotbar_selection.png.mcmeta'
    'assets/minecraft/textures/gui/sprites/hud/hotbar_offhand_left.png'
    'assets/minecraft/textures/gui/sprites/hud/hotbar_offhand_right.png'
    'assets/astralrecord/items/hotbar_empty_slot.json'
    'assets/astralrecord/items/boss_reception_altar.json'
    'assets/astralrecord/items/dungeon_reception_gate.json'
    'assets/astralrecord/models/world/boss_reception_altar.json'
    'assets/astralrecord/models/world/dungeon_reception_gate.json'
    'assets/astralrecord/textures/item/world/boss_reception_altar.png'
    'assets/astralrecord/textures/item/world/dungeon_reception_gate.png'
    'assets/astralrecord/textures/item/world/boss_reception_altar_animation.png'
    'assets/astralrecord/textures/item/world/boss_reception_altar_animation.png.mcmeta'
    'assets/astralrecord/textures/item/world/dungeon_reception_gate_animation.png'
    'assets/astralrecord/textures/item/world/dungeon_reception_gate_animation.png.mcmeta'
    'assets/astralrecord/items/dungeon_return_portal.json'
    'assets/astralrecord/models/world/dungeon_return_portal.json'
    'assets/astralrecord/textures/item/world/dungeon_return_portal.png'
    'assets/astralrecord/textures/item/world/dungeon_return_portal_animation.png'
    'assets/astralrecord/textures/item/world/dungeon_return_portal_animation.png.mcmeta'
    'assets/astralrecord/items/stella_seed_portal.json'
    'assets/astralrecord/textures/item/world/stella_map_table.png'
    'assets/astralrecord/models/world/stella_seed_portal.json'
    'assets/astralrecord/textures/item/world/stella_seed_portal.png'
    'assets/astralrecord/textures/item/world/stella_seed_portal_animation.png'
    'assets/astralrecord/textures/item/world/stella_seed_portal_animation.png.mcmeta'
    'assets/astralrecord/items/skill_astral_edge_slash.json'
    'assets/astralrecord/items/skill_astral_edge_slash_trail.json'
    'assets/astralrecord/items/skill_astral_edge_thrust.json'
    'assets/astralrecord/items/skill_astral_edge_impact.json'
    'assets/astralrecord/models/skill/astral_edge_slash.json'
    'assets/astralrecord/models/skill/astral_edge_slash_trail.json'
    'assets/astralrecord/models/skill/astral_edge_thrust.json'
    'assets/astralrecord/models/skill/astral_edge_impact.json'
    'assets/astralrecord/textures/item/skill/astral_edge_slash.png'
    'assets/astralrecord/textures/item/skill/astral_edge_slash.png.mcmeta'
    'assets/astralrecord/textures/item/skill/astral_edge_slash_trail.png'
    'assets/astralrecord/textures/item/skill/astral_edge_slash_trail.png.mcmeta'
    'assets/astralrecord/textures/item/skill/astral_edge_thrust.png'
    'assets/astralrecord/textures/item/skill/astral_edge_thrust.png.mcmeta'
    'assets/astralrecord/textures/item/skill/astral_edge_impact.png'
    'assets/astralrecord/textures/item/skill/astral_edge_impact.png.mcmeta'
    'assets/astralrecord/items/skill_smash_arc.json'
    'assets/astralrecord/items/skill_smash_shockwave.json'
    'assets/astralrecord/items/skill_quick_shot_bolt.json'
    'assets/astralrecord/items/skill_quick_shot_impact.json'
    'assets/astralrecord/items/skill_blast_arrow_bolt.json'
    'assets/astralrecord/items/skill_blast_arrow_explosion.json'
    'assets/astralrecord/items/skill_mana_burst_wave.json'
    'assets/astralrecord/items/skill_mana_burst_hit.json'
    'assets/astralrecord/items/skill_lightning_bolt_orb.json'
    'assets/astralrecord/items/skill_lightning_bolt_chain.json'
    'assets/astralrecord/items/skill_lightning_bolt_impact.json'
    'assets/astralrecord/models/skill/smash_arc.json'
    'assets/astralrecord/models/skill/smash_shockwave.json'
    'assets/astralrecord/models/skill/quick_shot_bolt.json'
    'assets/astralrecord/models/skill/quick_shot_impact.json'
    'assets/astralrecord/models/skill/blast_arrow_bolt.json'
    'assets/astralrecord/models/skill/blast_arrow_explosion.json'
    'assets/astralrecord/models/skill/mana_burst_wave.json'
    'assets/astralrecord/models/skill/mana_burst_hit.json'
    'assets/astralrecord/models/skill/lightning_bolt_orb.json'
    'assets/astralrecord/models/skill/lightning_bolt_chain.json'
    'assets/astralrecord/models/skill/lightning_bolt_impact.json'
    'assets/astralrecord/textures/item/skill/smash_arc.png'
    'assets/astralrecord/textures/item/skill/smash_arc.png.mcmeta'
    'assets/astralrecord/textures/item/skill/smash_shockwave.png'
    'assets/astralrecord/textures/item/skill/smash_shockwave.png.mcmeta'
    'assets/astralrecord/textures/item/skill/quick_shot_bolt.png'
    'assets/astralrecord/textures/item/skill/quick_shot_bolt.png.mcmeta'
    'assets/astralrecord/textures/item/skill/quick_shot_impact.png'
    'assets/astralrecord/textures/item/skill/quick_shot_impact.png.mcmeta'
    'assets/astralrecord/textures/item/skill/blast_arrow_bolt.png'
    'assets/astralrecord/textures/item/skill/blast_arrow_bolt.png.mcmeta'
    'assets/astralrecord/textures/item/skill/blast_arrow_explosion.png'
    'assets/astralrecord/textures/item/skill/blast_arrow_explosion.png.mcmeta'
    'assets/astralrecord/textures/item/skill/mana_burst_wave.png'
    'assets/astralrecord/textures/item/skill/mana_burst_wave.png.mcmeta'
    'assets/astralrecord/textures/item/skill/mana_burst_hit.png'
    'assets/astralrecord/textures/item/skill/mana_burst_hit.png.mcmeta'
    'assets/astralrecord/textures/item/skill/lightning_bolt_orb.png'
    'assets/astralrecord/textures/item/skill/lightning_bolt_orb.png.mcmeta'
    'assets/astralrecord/textures/item/skill/lightning_bolt_chain.png'
    'assets/astralrecord/textures/item/skill/lightning_bolt_chain.png.mcmeta'
    'assets/astralrecord/textures/item/skill/lightning_bolt_impact.png'
    'assets/astralrecord/textures/item/skill/lightning_bolt_impact.png.mcmeta'
    'assets/astralrecord/font/skill_vfx.json'
    'assets/astralrecord/textures/font/skill_vfx.png'
    'damage-number-motion.json'
    'assets/astralrecord/font/damage_number.json'
    'assets/astralrecord/textures/font/damage_number.png'
    'assets/astralrecord/font/combat_hud.json'
    'assets/astralrecord/textures/font/combat_hud.png'
    'assets/astralrecord/font/mob_overhead.json'
    'assets/astralrecord/textures/font/mob_overhead.png'
    'assets/astralrecord/font/combat_reward_plaque.json'
    'assets/astralrecord/textures/font/combat_reward_plaque_icons.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_divider.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_normal_5.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_normal_6.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_normal_7.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_normal_8.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_normal_9.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_normal_10.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_rare_5.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_rare_6.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_rare_7.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_rare_8.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_rare_9.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_rare_10.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_rare_glint_5.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_rare_glint_6.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_rare_glint_7.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_rare_glint_8.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_rare_glint_9.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_rare_glint_10.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_common_5.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_common_6.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_common_7.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_common_8.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_common_9.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_common_10.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_field_boss_5.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_field_boss_6.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_field_boss_7.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_field_boss_8.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_field_boss_9.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_field_boss_10.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_dungeon_boss_5.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_dungeon_boss_6.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_dungeon_boss_7.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_dungeon_boss_8.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_dungeon_boss_9.png'
    'assets/astralrecord/textures/font/combat_reward_plaque_dungeon_boss_10.png'
    'assets/astralrecord/font/profile_hud_player.json'
    'assets/minecraft/textures/gui/sprites/hud/food_empty.png'
    'assets/minecraft/textures/gui/sprites/hud/food_empty_hunger.png'
    'assets/minecraft/textures/gui/sprites/hud/food_full.png'
    'assets/minecraft/textures/gui/sprites/hud/food_full_hunger.png'
    'assets/minecraft/textures/gui/sprites/hud/food_half.png'
    'assets/minecraft/textures/gui/sprites/hud/food_half_hunger.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/absorbing_full.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/absorbing_full_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/absorbing_half.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/absorbing_half_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/absorbing_hardcore_full.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/absorbing_hardcore_full_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/absorbing_hardcore_half.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/absorbing_hardcore_half_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/container.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/container_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/container_hardcore.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/container_hardcore_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/frozen_full.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/frozen_full_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/frozen_half.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/frozen_half_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/frozen_hardcore_full.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/frozen_hardcore_full_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/frozen_hardcore_half.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/frozen_hardcore_half_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/full.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/full_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/half.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/half_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/hardcore_full.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/hardcore_full_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/hardcore_half.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/hardcore_half_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/poisoned_full.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/poisoned_full_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/poisoned_half.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/poisoned_half_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/poisoned_hardcore_full.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/poisoned_hardcore_full_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/poisoned_hardcore_half.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/poisoned_hardcore_half_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/withered_full.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/withered_full_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/withered_half.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/withered_half_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/withered_hardcore_full.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/withered_hardcore_full_blinking.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/withered_hardcore_half.png'
    'assets/minecraft/textures/gui/sprites/hud/heart/withered_hardcore_half_blinking.png'
    'assets/astralrecord/font/profile_hud_class.json'
    'assets/astralrecord/font/gameplay_hud.json'
    'assets/astralrecord/font/gameplay_hud_details.json'
    'assets/astralrecord/font/profile_hud_class_name.json'
    'assets/astralrecord/textures/font/profile_hud_class_name.png'
    'assets/astralrecord/font/profile_hud_class_name_compact.json'
    'assets/astralrecord/textures/font/profile_hud_class_name_compact.png'
    'assets/astralrecord/font/condition_hud.json'
    'assets/astralrecord/textures/font/condition_hud.png'
    'licenses/OFL-DotGothic16.txt'
    'assets/astralrecord/font/profile_hud_points.json'
    'assets/astralrecord/textures/font/gameplay_hud.png'
    'assets/astralrecord/font/tooltip_icons.json'
    'assets/astralrecord/font/status_icons.json'
    'assets/astralrecord/font/skill_tooltip.json'
    'assets/astralrecord/textures/font/tooltip_icons.png'
    'assets/astralrecord/textures/font/status_icons.png'
    'assets/astralrecord/textures/gui/sprites/tooltip/shared_item_background.png'
    'assets/astralrecord/textures/gui/sprites/tooltip/shared_item_background.png.mcmeta'
    'assets/astralrecord/textures/gui/sprites/tooltip/shared_item_frame.png'
    'assets/astralrecord/textures/gui/sprites/tooltip/shared_item_frame.png.mcmeta'
    'assets/astralrecord/models/world/waystone.json'
    'assets/astralrecord/models/world/waystone_locked.json'
    'assets/astralrecord/models/world/waystone_unlocked.json'
    'assets/astralrecord/models/world/storage.json'
    'assets/astralrecord/models/world/blast_furnace.json'
    'assets/astralrecord/textures/item/world/waystone_locked.png'
    'assets/astralrecord/textures/item/world/waystone_unlocked.png'
    'assets/astralrecord/textures/item/world/storage.png'
    'assets/minecraft/items/black_concrete.json'
    'assets/minecraft/items/tripwire_hook.json'
    'assets/minecraft/items/light_blue_carpet.json'
    'assets/astralrecord/models/item/fishing_line.json'
    'assets/astralrecord/models/item/fishing_hook.json'
    'assets/astralrecord/models/item/fishing_splash.json'
    'assets/astralrecord/models/item/fishing_wake.json'
    'assets/astralrecord/textures/item/fishing_visual.png'
    'assets/astralrecord/textures/item/world/blast_furnace.png'
    'assets/astralrecord/font/weapon_attack.json'
    'assets/astralrecord/font/skill_effect.json'
    'assets/astralrecord/lang/en_us.json'
    'assets/astralrecord/textures/font/weapon_attack.png'
    'assets/astralrecord/textures/font/skill_effect.png'
    'assets/astralrecord/textures/item/action_ring_icons.png'
    'assets/astralrecord/items/midgard_moss_zombie.json'
    'assets/astralrecord/models/item/midgard_moss_zombie.json'
    'assets/astralrecord/models/item/midgard_moss_zombie_walk_a.json'
    'assets/astralrecord/models/item/midgard_moss_zombie_walk_b.json'
    'assets/astralrecord/models/item/midgard_moss_zombie_walk_a_01.json'
    'assets/astralrecord/models/item/midgard_moss_zombie_walk_a_02.json'
    'assets/astralrecord/models/item/midgard_moss_zombie_walk_a_03.json'
    'assets/astralrecord/models/item/midgard_moss_zombie_walk_a_04.json'
    'assets/astralrecord/models/item/midgard_moss_zombie_walk_a_05.json'
    'assets/astralrecord/models/item/midgard_moss_zombie_walk_a_06.json'
    'assets/astralrecord/models/item/midgard_moss_zombie_walk_a_07.json'
    'assets/astralrecord/models/item/midgard_moss_zombie_walk_b_01.json'
    'assets/astralrecord/models/item/midgard_moss_zombie_walk_b_02.json'
    'assets/astralrecord/models/item/midgard_moss_zombie_walk_b_03.json'
    'assets/astralrecord/models/item/midgard_moss_zombie_walk_b_04.json'
    'assets/astralrecord/models/item/midgard_moss_zombie_walk_b_05.json'
    'assets/astralrecord/models/item/midgard_moss_zombie_walk_b_06.json'
    'assets/astralrecord/models/item/midgard_moss_zombie_walk_b_07.json'
    'assets/astralrecord/models/item/midgard_moss_zombie_raise.json'
    'assets/astralrecord/models/item/midgard_moss_zombie_slam.json'
    'assets/astralrecord/models/item/midgard_moss_zombie_roar.json'
    'assets/astralrecord/textures/item/midgard_moss_zombie.png'
    'assets/astralrecord/items/sunbird.json'
    'assets/astralrecord/items/sunbird_warning_circle.json'
    'assets/astralrecord/items/sunbird_warning_line.json'
    'assets/astralrecord/items/sunbird_warning_boundary.json'
    'assets/astralrecord/items/sunbird_impact.json'
    'assets/astralrecord/items/sunbird_warning_safe.json'
    'assets/astralrecord/items/sunbird_impact_line.json'
    'assets/astralrecord/models/item/sunbird.json'
    'assets/astralrecord/models/item/sunbird_wing_up.json'
    'assets/astralrecord/models/item/sunbird_wing_down.json'
    'assets/astralrecord/models/item/sunbird_wing_tuck.json'
    'assets/astralrecord/models/item/sunbird_strike.json'
    'assets/astralrecord/models/item/sunbird_warning_circle.json'
    'assets/astralrecord/models/item/sunbird_warning_line.json'
    'assets/astralrecord/models/item/sunbird_warning_boundary.json'
    'assets/astralrecord/models/item/sunbird_impact.json'
    'assets/astralrecord/models/item/sunbird_warning_safe.json'
    'assets/astralrecord/models/item/sunbird_impact_line.json'
    'assets/astralrecord/models/item/sunbird_warning_circle_frame_1.json'
    'assets/astralrecord/models/item/sunbird_warning_circle_frame_2.json'
    'assets/astralrecord/models/item/sunbird_warning_circle_frame_3.json'
    'assets/astralrecord/models/item/sunbird_warning_line_frame_1.json'
    'assets/astralrecord/models/item/sunbird_warning_line_frame_2.json'
    'assets/astralrecord/models/item/sunbird_warning_line_frame_3.json'
    'assets/astralrecord/models/item/sunbird_warning_boundary_frame_1.json'
    'assets/astralrecord/models/item/sunbird_warning_boundary_frame_2.json'
    'assets/astralrecord/models/item/sunbird_warning_boundary_frame_3.json'
    'assets/astralrecord/models/item/sunbird_impact_frame_1.json'
    'assets/astralrecord/models/item/sunbird_impact_frame_2.json'
    'assets/astralrecord/models/item/sunbird_impact_frame_3.json'
    'assets/astralrecord/models/item/sunbird_warning_safe_frame_1.json'
    'assets/astralrecord/models/item/sunbird_warning_safe_frame_2.json'
    'assets/astralrecord/models/item/sunbird_warning_safe_frame_3.json'
    'assets/astralrecord/models/item/sunbird_impact_line_frame_1.json'
    'assets/astralrecord/models/item/sunbird_impact_line_frame_2.json'
    'assets/astralrecord/models/item/sunbird_impact_line_frame_3.json'
    'assets/astralrecord/textures/item/sunbird.png'
    'assets/astralrecord/textures/item/sunbird_skill.png'
    'assets/astralrecord/items/sunbird_body_v2.json'
    'assets/astralrecord/items/sunbird_wing_left_v2.json'
    'assets/astralrecord/items/sunbird_wing_right_v2.json'
    'assets/astralrecord/items/sunbird_tip_left_v2.json'
    'assets/astralrecord/items/sunbird_tip_right_v2.json'
    'assets/astralrecord/items/sunbird_warning_circle_v2.json'
    'assets/astralrecord/items/sunbird_warning_line_v2.json'
    'assets/astralrecord/items/sunbird_warning_boundary_v2.json'
    'assets/astralrecord/items/sunbird_impact_v2.json'
    'assets/astralrecord/items/sunbird_warning_safe_v2.json'
    'assets/astralrecord/items/sunbird_impact_line_v2.json'
    'assets/astralrecord/models/item/sunbird_body_v2.json'
    'assets/astralrecord/models/item/sunbird_wing_left_v2.json'
    'assets/astralrecord/models/item/sunbird_wing_right_v2.json'
    'assets/astralrecord/models/item/sunbird_tip_left_v2.json'
    'assets/astralrecord/models/item/sunbird_tip_right_v2.json'
    'assets/astralrecord/models/item/sunbird_warning_circle_v2.json'
    'assets/astralrecord/models/item/sunbird_warning_line_v2.json'
    'assets/astralrecord/models/item/sunbird_warning_boundary_v2.json'
    'assets/astralrecord/models/item/sunbird_impact_v2.json'
    'assets/astralrecord/models/item/sunbird_warning_safe_v2.json'
    'assets/astralrecord/models/item/sunbird_impact_line_v2.json'
    'assets/astralrecord/textures/item/sunbird_v2.png'
    'assets/astralrecord/textures/item/sunbird_skill_v2.png'
    'assets/astralrecord/textures/item/sunbird_skill_v2.png.mcmeta'
    'assets/astralrecord/items/selenea.json'
    'assets/astralrecord/models/item/selenea.json'
    'assets/astralrecord/models/item/selenea_stride_left.json'
    'assets/astralrecord/models/item/selenea_stride_right.json'
    'assets/astralrecord/models/item/selenea_cast_low.json'
    'assets/astralrecord/models/item/selenea_cast_high.json'
    'assets/astralrecord/models/item/selenea_release.json'
    'assets/astralrecord/models/item/selenea_recover.json'
    'assets/astralrecord/textures/item/selenea.png'
    'assets/astralrecord/textures/item/selenea_skill.png'
    'assets/astralrecord/items/archmage_phoenix.json'
    'assets/astralrecord/models/item/archmage_phoenix.json'
    'assets/astralrecord/models/item/archmage_phoenix_wing_up.json'
    'assets/astralrecord/models/item/archmage_phoenix_wing_down.json'
    'assets/astralrecord/textures/item/archmage_phoenix.png'
    'assets/astralrecord/textures/item/nyxeron.png'
    'assets/astralrecord/textures/item/nyxeron.png.mcmeta'
    'assets/astralrecord/textures/item/nyxeron_skill.png'
    'assets/astralrecord/textures/item/nyxeron_skill.png.mcmeta'
)
Add-PackEntries $java $overlaysRoot $hudOverlayShaders
Add-PackEntries $java $versionsRoot @(
    'quest-tracking-hud-version.txt'
    'action-ring-cooldown-hud-version.txt'
    'action-ring-label-version.txt'
    'dodge-charges-hud-version.txt'
    'location-hud-version.txt'
    'location-hud-atlas.sha256'
    'location-hud-adventure-icons.sha256'
    'sunbird-presentation-version.txt'
    'midgard-moss-zombie-presentation-version.txt'
    'selenea-presentation-version.txt'
    'archmage-phoenix-presentation-version.txt'
    'nyxeron-presentation-version.txt'
    'combat-reward-plaque-version.txt'
    'fishing-visuals-version.txt'
    'fishing-rod-tip-version.txt'
    'reception-display-version.txt'
    'dungeon-return-portal-version.txt'
    'stella-seed-portal-version.txt'
    'hotbar-empty-slot-version.txt'
    'skill-cast-hud-version.txt'
    'orb-remote-panel-version.txt'
    'status-sheet-panel-version.txt'
    'equipment-panel-version.txt'
    'skill-and-bestiary-panels-version.txt'
    'menu-layout-panels-version.txt'
    'mob-overhead-version.txt'
    'player-progress-hud-version.txt'
    'wide-combat-meter-version.txt'
)
$bedrock = Read-PackEntries $bedrockRoot @(
    'manifest.json'
    'pack_icon.png'
    'quest-tracking-hud-version.txt'
    'ui/astralrecord_quest_hud.json'
    'textures/ui/astralrecord/quest_hud_frame.png'
    'textures/ui/astralrecord/quest_hud_frame.json'
    'font/glyph_E6.png'
    'font/glyph_E7.png'
    'font/glyph_E8.png'
    'font/glyph_E9.png'
    'font/glyph_EA.png'
    'combat-reward-plaque-version.txt'
    'textures/ui/absorption_heart.png'
    'textures/ui/absorption_heart_half.png'
    'textures/ui/freeze_heart.png'
    'textures/ui/freeze_heart_flash.png'
    'textures/ui/freeze_heart_flash_half.png'
    'textures/ui/freeze_heart_half.png'
    'textures/ui/hardcore/absorption_heart.png'
    'textures/ui/hardcore/absorption_heart_half.png'
    'textures/ui/hardcore/freeze_heart.png'
    'textures/ui/hardcore/freeze_heart_flash.png'
    'textures/ui/hardcore/freeze_heart_flash_half.png'
    'textures/ui/hardcore/freeze_heart_half.png'
    'textures/ui/hardcore/heart.png'
    'textures/ui/hardcore/heart_flash.png'
    'textures/ui/hardcore/heart_flash_half.png'
    'textures/ui/hardcore/heart_half.png'
    'textures/ui/hardcore/poison_heart.png'
    'textures/ui/hardcore/poison_heart_flash.png'
    'textures/ui/hardcore/poison_heart_flash_half.png'
    'textures/ui/hardcore/poison_heart_half.png'
    'textures/ui/hardcore/wither_heart.png'
    'textures/ui/hardcore/wither_heart_flash.png'
    'textures/ui/hardcore/wither_heart_flash_half.png'
    'textures/ui/hardcore/wither_heart_half.png'
    'textures/ui/heart.png'
    'textures/ui/heart_background.png'
    'textures/ui/heart_blink.png'
    'textures/ui/heart_flash.png'
    'textures/ui/heart_flash_half.png'
    'textures/ui/heart_half.png'
    'textures/ui/hunger_background.png'
    'textures/ui/hunger_blink.png'
    'textures/ui/hunger_effect_background.png'
    'textures/ui/hunger_effect_flash_full.png'
    'textures/ui/hunger_effect_flash_half.png'
    'textures/ui/hunger_effect_full.png'
    'textures/ui/hunger_effect_half.png'
    'textures/ui/hunger_flash_full.png'
    'textures/ui/hunger_flash_half.png'
    'textures/ui/hunger_full.png'
    'textures/ui/hunger_half.png'
    'textures/ui/poison_heart.png'
    'textures/ui/poison_heart_flash.png'
    'textures/ui/poison_heart_flash_half.png'
    'textures/ui/poison_heart_half.png'
    'textures/ui/wither_heart.png'
    'textures/ui/wither_heart_flash.png'
    'textures/ui/wither_heart_flash_half.png'
    'textures/ui/wither_heart_half.png'
    'textures/ui/purpleBorder.png'
    'entity/damage_number.entity.json'
    'animations/damage_number.animation.json'
    'damage-number-decimals-version.txt'
    'models/entity/damage_number.geo.json'
    'render_controllers/damage_number.render_controllers.json'
    'textures/entity/damage_number/normal.png'
    'textures/entity/damage_number/critical.png'
    'textures/entity/damage_number/shield.png'
    'textures/entity/damage_number/burning.png'
    'textures/entity/damage_number/shocked.png'
    'textures/entity/damage_number/poison.png'
    'textures/entity/damage_number/condition.png'
    'textures/entity/damage_number/pet.png'
    'entity/action_ring.entity.json'
    'animations/action_ring.animation.json'
    'models/entity/action_ring.geo.json'
    'render_controllers/action_ring.render_controllers.json'
    'textures/entity/action_ring.png'
    'textures/entity/action_ring_rim.png'
    'textures/entity/action_ring_panel.png'
    'ui/_ui_defs.json'
    'ui/hud_screen.json'
    'ui/astralrecord_hud.json'
    'textures/ui/astralrecord/hotbar_selection.png'
    'textures/ui/hotbar_0.png'
    'textures/ui/hotbar_1.png'
    'textures/ui/hotbar_2.png'
    'textures/ui/hotbar_3.png'
    'textures/ui/hotbar_4.png'
    'textures/ui/hotbar_5.png'
    'textures/ui/hotbar_6.png'
    'textures/ui/hotbar_7.png'
    'textures/ui/hotbar_8.png'
    'textures/ui/hotbar_start_cap.png'
    'textures/ui/hotbar_end_cap.png'
    'textures/ui/astralrecord/actionbar_plate.png'
    'textures/ui/astralrecord/actionbar_plate.json'
    'textures/ui/astralrecord/actionbar_ornament.png'
    'entity/combat_result.entity.json'
    'animations/combat_result.animation.json'
    'models/entity/combat_result.geo.json'
    'render_controllers/combat_result.render_controllers.json'
    'entity/combat_reward_plaque.entity.json'
    'animations/combat_reward_plaque.animation.json'
    'models/entity/combat_reward_plaque.geo.json'
    'render_controllers/combat_reward_plaque.render_controllers.json'
    'entity/world_display.entity.json'
    'models/entity/world_display.geo.json'
    'render_controllers/world_display.render_controllers.json'
    'textures/entity/world/waystone_locked.png'
    'textures/entity/world/waystone_unlocked.png'
    'textures/entity/world/storage.png'
    'textures/entity/world/blast_furnace.png'
    'entity/reception_display.entity.json'
    'animations/reception_display.animation.json'
    'models/entity/reception_display.geo.json'
    'render_controllers/reception_display.render_controllers.json'
    'textures/entity/world/boss_reception_altar.png'
    'textures/entity/world/dungeon_reception_gate.png'
    'entity/dungeon_return_portal.entity.json'
    'animations/dungeon_return_portal.animation.json'
    'models/entity/dungeon_return_portal.geo.json'
    'render_controllers/dungeon_return_portal.render_controllers.json'
    'textures/entity/world/dungeon_return_portal.png'
    'entity/stella_seed_portal.entity.json'
    'animations/stella_seed_portal.animation.json'
    'models/entity/stella_seed_portal.geo.json'
    'render_controllers/stella_seed_portal.render_controllers.json'
    'textures/entity/world/stella_seed_portal.png'
    'entity/stella_map_table.entity.json'
    'animations/stella_map_table.animation.json'
    'models/entity/stella_map_table.geo.json'
    'render_controllers/stella_map_table.render_controllers.json'
    'textures/entity/world/stella_map_table.png'
    'textures/entity/combat_result.png'
    'textures/entity/combat_reward_plaque/normal.png'
    'textures/entity/combat_reward_plaque/rare.png'
    'entity/skill_effect.entity.json'
    'animations/skill_effect.animation.json'
    'models/entity/skill_effect_v2.geo.json'
    'render_controllers/skill_effect.render_controllers.json'
    'textures/entity/skill_effect.png'
    'entity/weapon_attack.entity.json'
    'animations/weapon_attack.animation.json'
    'models/entity/weapon_attack.geo.json'
    'render_controllers/weapon_attack.render_controllers.json'
    'textures/entity/weapon_attack/sword.png'
    'textures/entity/weapon_attack/hammer.png'
    'textures/entity/weapon_attack/spear.png'
    'textures/entity/weapon_attack/bow.png'
    'textures/entity/weapon_attack/wand.png'
    'textures/entity/weapon_attack/staff.png'
    'textures/entity/weapon_attack/bow_trail.png'
    'textures/entity/weapon_attack/wand_trail.png'
    'textures/entity/weapon_attack/staff_trail.png'
    'textures/entity/weapon_attack/bow_impact.png'
    'textures/entity/weapon_attack/wand_impact.png'
    'textures/entity/weapon_attack/staff_impact.png'
    'entity/midgard_moss_zombie.entity.json'
    'animations/midgard_moss_zombie.animation.json'
    'render_controllers/midgard_moss_zombie.render_controllers.json'
    'models/entity/midgard_moss_zombie.geo.json'
    'textures/entity/midgard_moss_zombie.png'
    'entity/midgard_moss_zombie_skill.entity.json'
    'animations/midgard_moss_zombie_skill.animation.json'
    'render_controllers/midgard_moss_zombie_skill.render_controllers.json'
    'models/entity/midgard_moss_zombie_skill.geo.json'
    'textures/entity/midgard_moss_zombie_skill.png'
    'entity/sunbird.entity.json'
    'animations/sunbird.animation.json'
    'animation_controllers/sunbird.animation_controllers.json'
    'render_controllers/sunbird.render_controllers.json'
    'models/entity/sunbird.geo.json'
    'textures/entity/sunbird.png'
    'entity/sunbird_skill.entity.json'
    'animations/sunbird_skill.animation.json'
    'models/entity/sunbird_skill.geo.json'
    'render_controllers/sunbird_skill.render_controllers.json'
    'textures/entity/sunbird_skill.png'
    'entity/selenea.entity.json'
    'animations/selenea.animation.json'
    'animation_controllers/selenea.animation_controllers.json'
    'render_controllers/selenea.render_controllers.json'
    'models/entity/selenea.geo.json'
    'textures/entity/selenea.png'
    'entity/selenea_skill.entity.json'
    'animations/selenea_skill.animation.json'
    'render_controllers/selenea_skill.render_controllers.json'
    'models/entity/selenea_skill.geo.json'
    'textures/entity/selenea_skill.png'
    'entity/archmage_phoenix.entity.json'
    'animations/archmage_phoenix.animation.json'
    'models/entity/archmage_phoenix.geo.json'
    'textures/entity/archmage_phoenix.png'
    'entity/nyxeron.entity.json'
    'animations/nyxeron.animation.json'
    'animation_controllers/nyxeron.animation_controllers.json'
    'render_controllers/nyxeron.render_controllers.json'
    'models/entity/nyxeron.geo.json'
    'textures/entity/nyxeron.png'
    'entity/nyxeron_skill.entity.json'
    'animations/nyxeron_skill.animation.json'
    'render_controllers/nyxeron_skill.render_controllers.json'
    'models/entity/nyxeron_skill.geo.json'
    'textures/entity/nyxeron_skill.png'
    'entity/fishing_visual.entity.json'
    'animations/fishing_visual.animation.json'
    'models/entity/fishing_visual.geo.json'
    'render_controllers/fishing_visual.render_controllers.json'
    'textures/entity/fishing_visual.png'
)
# Fail closed before packaging either edition's dedicated quest payload assets.
if ($utf8.GetString($java['quest-tracking-hud-version.txt']) -cne '4' -or
    $utf8.GetString($bedrock['quest-tracking-hud-version.txt']) -cne '2') {
    throw 'Unsupported quest tracking HUD version.'
}

$seleneaSkillStyles = @(
    'warning_circle', 'warning_line', 'warning_boundary', 'warning_safe', 'impact', 'impact_line',
    'wave', 'bolt', 'warning_edge', 'warning_grimoire', 'impact_grimoire', 'gate', 'eclipse'
)
foreach ($style in $seleneaSkillStyles) {
    $name = "selenea_$style"
    $paths = @("assets/astralrecord/items/$name.json", "assets/astralrecord/models/item/$name.json")
    if ($style -notin @('warning_boundary', 'warning_edge')) {
        $paths += 1..3 | ForEach-Object { "assets/astralrecord/models/item/${name}_frame_$_.json" }
    }
    Add-PackEntries $java $root $paths
}
# Follow the body item selector so the complete attack timeline and its hurt variants ship together.
$mossBodyItem = $utf8.GetString($java['assets/astralrecord/items/midgard_moss_zombie.json'])
$mossBodyModels = [regex]::Matches($mossBodyItem, '"model"\s*:\s*"astralrecord:item/(midgard_moss_zombie[^"]*)"')
foreach ($model in $mossBodyModels) {
    $path = 'assets/astralrecord/models/item/' + $model.Groups[1].Value + '.json'
    if (-not $java.ContainsKey($path)) { Add-PackEntries $java $root @($path) }
}
Add-PackEntries $java $root @('assets/astralrecord/textures/item/midgard_moss_zombie_hurt.png')
# Moss zombie skill effects (scripts/generate-moss-zombie-effects.py): 4 frames per style.
$mossZombieEffectPaths = @('assets/astralrecord/textures/item/midgard_moss_zombie_skill.png')
foreach ($style in @('warning_ring', 'warning_spore', 'warning_vine', 'impact_spikes', 'impact_spores')) {
    $name = "midgard_moss_zombie_$style"
    $mossZombieEffectPaths += "assets/astralrecord/items/$name.json"
    $mossZombieEffectPaths += "assets/astralrecord/models/item/$name.json"
    $mossZombieEffectPaths += 1..3 | ForEach-Object { "assets/astralrecord/models/item/${name}_frame_$_.json" }
}
Add-PackEntries $java $root $mossZombieEffectPaths
$mossZombieVersionMarker = 'midgard-moss-zombie-presentation-version.txt'
$refugePaths = @(
    'assets/astralrecord/textures/item/morgras_refuge.png'
    'assets/astralrecord/items/morgras_refuge_ward.json'
    'assets/astralrecord/models/item/morgras_refuge_ward.json'
)
foreach ($shape in @('tile', 'lantern')) {
    $name = "morgras_refuge_${shape}"
    $refugePaths += "assets/astralrecord/items/$name.json", "assets/astralrecord/models/item/$name.json"
    $refugePaths += 1..2 | ForEach-Object { "assets/astralrecord/models/item/${name}_$_.json" }
}
Add-PackEntries $java $root $refugePaths
# 3 adds Java-only refuge floor and lantern assets. Bedrock uses ordinary floor blocks.
if ($utf8.GetString($java[$mossZombieVersionMarker]) -cne '3') {
    throw 'Invalid Moss Zombie presentation version marker in resource pack.'
}
$bedrock.Add($mossZombieVersionMarker, $utf8.GetBytes('2'))
$seleneaVersionMarker = 'selenea-presentation-version.txt'
if ($utf8.GetString($java[$seleneaVersionMarker]) -cne '1') {
    throw 'Invalid Selenea presentation version marker in resource pack.'
}
$bedrock.Add($seleneaVersionMarker, $java[$seleneaVersionMarker])
$mobOverheadVersionMarker = 'mob-overhead-version.txt'
if ($utf8.GetString($java[$mobOverheadVersionMarker]) -cne '1') {
    throw 'Invalid mob overhead version marker in resource pack.'
}
$bedrock.Add($mobOverheadVersionMarker, $java[$mobOverheadVersionMarker])
# Java-only thin gauges, cast warning and ground telegraphs (scripts/generate-mob-overhead.py).
# The Bedrock EA page and its mob-overhead marker stay unchanged.
$mobCombatCuesVersionMarker = 'mob-combat-cues-version.txt'
Add-PackEntries $java $versionsRoot @($mobCombatCuesVersionMarker)
$mobCombatCuesPaths = @(
    'assets/astralrecord/textures/font/mob_overhead_warning.png'
    'assets/astralrecord/textures/font/mob_overhead_gauge.png'
    'assets/astralrecord/textures/font/mob_overhead_shield.png'
    'assets/astralrecord/textures/font/mob_overhead_cast.png'
    'assets/astralrecord/textures/item/mob_telegraph_lane.png.mcmeta'
    'assets/astralrecord/textures/item/mob_telegraph_circle.png.mcmeta'
    'assets/astralrecord/textures/item/mob_telegraph_surface.png.mcmeta'
    'assets/astralrecord/textures/item/mob_telegraph_ring_border.png.mcmeta'
    'assets/astralrecord/textures/item/mob_telegraph_wedge.png.mcmeta'
    'assets/astralrecord/textures/item/mob_telegraph_beam_air.png'
    'assets/astralrecord/textures/item/mob_telegraph_beam_air.png.mcmeta'
    'assets/astralrecord/textures/item/mob_telegraph_beam_air_fill.png'
    'assets/astralrecord/textures/item/mob_telegraph_sphere_air.png'
    'assets/astralrecord/textures/item/mob_telegraph_sphere_air.png.mcmeta'
    'assets/astralrecord/textures/item/mob_telegraph_sphere_air_fill.png'
    'assets/astralrecord/textures/item/mob_telegraph_box_face.png'
    'assets/astralrecord/textures/item/mob_telegraph_box_face.png.mcmeta'
    'assets/astralrecord/textures/item/mob_telegraph_box_fill.png'
)
foreach ($name in @('mob_telegraph_lane', 'mob_telegraph_lane_fill', 'mob_telegraph_circle', 'mob_telegraph_circle_fill',
        'mob_telegraph_surface', 'mob_telegraph_surface_fill', 'mob_telegraph_ring_border',
        'mob_telegraph_wedge', 'mob_telegraph_wedge_fill')) {
    $mobCombatCuesPaths += "assets/astralrecord/items/$name.json"
    $mobCombatCuesPaths += "assets/astralrecord/models/item/$name.json"
    $mobCombatCuesPaths += "assets/astralrecord/textures/item/$name.png"
}
foreach ($name in @('mob_telegraph_beam', 'mob_telegraph_beam_fill', 'mob_telegraph_sphere', 'mob_telegraph_sphere_fill',
        'mob_telegraph_cuboid', 'mob_telegraph_cuboid_fill', 'mob_telegraph_cylinder', 'mob_telegraph_cylinder_fill')) {
    $mobCombatCuesPaths += "assets/astralrecord/items/$name.json"
    $mobCombatCuesPaths += "assets/astralrecord/models/item/$name.json"
}
Add-PackEntries $java $root $mobCombatCuesPaths
if ($utf8.GetString($java[$mobCombatCuesVersionMarker]) -cne '3' -or
    $utf8.GetString($java['assets/astralrecord/font/mob_overhead.json']) -notmatch 'mob_overhead_gauge\.png' -or
    $utf8.GetString($java['assets/astralrecord/font/mob_overhead.json']) -notmatch 'mob_overhead_cast\.png') {
    throw 'Invalid mob combat cues version marker or font in resource pack.'
}

# Skill tree overview: class-filtered static base tiles and 3D luminous animated overlay models.
$skillTreeOverviewPaths = @()
$skillTreeManifest = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $root 'skilltree-class-tiles.json') | ConvertFrom-Json
foreach ($setProp in ($skillTreeManifest.sets.PSObject.Properties | Sort-Object Name)) {
    $setName = [string]$setProp.Name
    foreach ($coord in $setProp.Value) {
        $name = "skilltree_tile_${setName}_$($coord[0])_$($coord[1])"
        $skillTreeOverviewPaths += "assets/astralrecord/items/$name.json"
        $skillTreeOverviewPaths += "assets/astralrecord/models/item/$name.json"
        $skillTreeOverviewPaths += "assets/astralrecord/textures/item/$name.png"
    }
}
foreach ($name in @('skilltree_edge_unlocked', 'skilltree_edge_connected',
        'skilltree_node_unlocked', 'skilltree_node_available', 'skilltree_node_skill')) {
    $skillTreeOverviewPaths += "assets/astralrecord/items/$name.json"
    $skillTreeOverviewPaths += "assets/astralrecord/models/item/$name.json"
    $skillTreeOverviewPaths += "assets/astralrecord/textures/item/$name.png"
    $skillTreeOverviewPaths += "assets/astralrecord/textures/item/$name.png.mcmeta"
}
foreach ($staticModel in @('skilltree_edge_locked', 'skilltree_node_locked', 'skilltree_node_skill_locked')) {
    $skillTreeOverviewPaths += "assets/astralrecord/items/$staticModel.json"
    $skillTreeOverviewPaths += "assets/astralrecord/models/item/$staticModel.json"
}
foreach ($staticTex in @('skilltree_edge_locked',
        'skilltree_pedestal_locked', 'skilltree_core_locked',
        'skilltree_pedestal_skill_locked', 'skilltree_core_skill_locked',
        'skilltree_pedestal_available', 'skilltree_pedestal_unlocked', 'skilltree_pedestal_skill')) {
    $skillTreeOverviewPaths += "assets/astralrecord/textures/item/$staticTex.png"
}
foreach ($extraTex in @('skilltree_edge_unlocked_core', 'skilltree_edge_connected_core',
        'skilltree_aura_unlocked', 'skilltree_aura_available', 'skilltree_aura_skill')) {
    $skillTreeOverviewPaths += "assets/astralrecord/textures/item/$extraTex.png"
    $skillTreeOverviewPaths += "assets/astralrecord/textures/item/$extraTex.png.mcmeta"
}
Add-PackEntries $java $root $skillTreeOverviewPaths

# Orrery Heart Nyxeron: body (core poses, rings, petals, cage, motes) and the Java spell shapes.
# The Bedrock-only nova ring has no Java model; Java draws its bullets one by one.
$nyxeronPaths = @()
foreach ($name in @('nyxeron_core', 'nyxeron_ring_outer', 'nyxeron_ring_mid', 'nyxeron_ring_inner',
        'nyxeron_petal', 'nyxeron_cage', 'nyxeron_mote')) {
    $nyxeronPaths += "assets/astralrecord/items/$name.json"
    $nyxeronPaths += "assets/astralrecord/models/item/$name.json"
}
foreach ($pose in @('cast', 'attack', 'guard', 'exposed')) {
    $nyxeronPaths += "assets/astralrecord/models/item/nyxeron_core_$pose.json"
}
$nyxeronSkillStyles = @(
    'disc', 'band_1', 'band_2', 'band_3', 'band_4', 'spoke', 'seal', 'seal_done',
    'scar', 'impact', 'gaze', 'meteor', 'heart',
    'approach', 'fill_bar', 'bullet', 'ring_low', 'ring_high', 'beam_low', 'beam_high',
    'fragment', 'star', 'supernova'
)
foreach ($style in $nyxeronSkillStyles) {
    $name = "nyxeron_$style"
    $nyxeronPaths += "assets/astralrecord/items/$name.json"
    $nyxeronPaths += "assets/astralrecord/models/item/$name.json"
}
Add-PackEntries $java $root $nyxeronPaths
$nyxeronVersionMarker = 'nyxeron-presentation-version.txt'
if ($utf8.GetString($java[$nyxeronVersionMarker]) -cne '2') {
    throw 'Invalid Nyxeron presentation version marker in resource pack.'
}
$bedrock.Add($nyxeronVersionMarker, $java[$nyxeronVersionMarker])

$archmagePhoenixVersionMarker = 'archmage-phoenix-presentation-version.txt'
if ($utf8.GetString($java[$archmagePhoenixVersionMarker]) -cne '1') {
    throw 'Invalid Archmage Phoenix presentation version marker in resource pack.'
}
$bedrock.Add($archmagePhoenixVersionMarker, $java[$archmagePhoenixVersionMarker])

$rewardPlaqueVersionMarker = 'combat-reward-plaque-version.txt'
if ($utf8.GetString($java[$rewardPlaqueVersionMarker]) -cne '2') {
    throw 'Invalid combat reward plaque version marker in resource pack.'
}
if ($utf8.GetString($bedrock[$rewardPlaqueVersionMarker]) -cne '3') {
    throw 'Invalid Bedrock combat reward plaque version marker in resource pack.'
}

$fishingVersionMarker = 'fishing-visuals-version.txt'
if ($utf8.GetString($java[$fishingVersionMarker]) -cne '1') {
    throw 'Invalid fishing visuals version marker in resource pack.'
}
$bedrock.Add($fishingVersionMarker, $java[$fishingVersionMarker])
if ($utf8.GetString($java['fishing-rod-tip-version.txt']) -cne '1') {
    throw 'Invalid Java fishing rod tip version marker in resource pack.'
}

$receptionVersionMarker = 'reception-display-version.txt'
if ($utf8.GetString($java[$receptionVersionMarker]) -cne '1') {
    throw 'Invalid reception display version marker in resource pack.'
}
if ($utf8.GetString($java['hotbar-empty-slot-version.txt']) -cne '1') {
    throw 'Invalid hotbar empty slot version marker in resource pack.'
}
if ($utf8.GetString($java['skill-cast-hud-version.txt']) -cne '1') {
    throw 'Invalid skill cast HUD version marker in resource pack.'
}
$skillCastBarTextures = foreach ($step in 0..24) {
    'assets/astralrecord/textures/font/skill_cast/bar_{0:D2}.png' -f $step
}
Add-PackEntries $java $root $skillCastBarTextures
$bedrock.Add($receptionVersionMarker, $java[$receptionVersionMarker])
$receptionAnimationFrames = foreach ($style in @('boss', 'dungeon')) {
    foreach ($frame in 0..31) {
        'textures/entity/world/reception_animation/{0}_{1:D2}.png' -f $style, $frame
    }
}
Add-PackEntries $bedrock $bedrockRoot $receptionAnimationFrames

$dungeonReturnPortalVersionMarker = 'dungeon-return-portal-version.txt'
if ($utf8.GetString($java[$dungeonReturnPortalVersionMarker]) -cne '1') {
    throw 'Invalid dungeon return portal version marker in resource pack.'
}
$bedrock.Add($dungeonReturnPortalVersionMarker, $java[$dungeonReturnPortalVersionMarker])
$dungeonReturnPortalAnimationFrames = foreach ($frame in 0..31) {
    'textures/entity/world/dungeon_return_portal_animation/portal_{0:D2}.png' -f $frame
}
Add-PackEntries $bedrock $bedrockRoot $dungeonReturnPortalAnimationFrames

$stellaSeedPortalVersionMarker = 'stella-seed-portal-version.txt'
if ($utf8.GetString($java[$stellaSeedPortalVersionMarker]) -cne '1') {
    throw 'Invalid stella seed portal version marker in resource pack.'
}
$bedrock.Add($stellaSeedPortalVersionMarker, $java[$stellaSeedPortalVersionMarker])
$stellaSeedPortalAnimationFrames = foreach ($frame in 0..31) {
    'textures/entity/world/stella_seed_portal_animation/portal_{0:D2}.png' -f $frame
}
Add-PackEntries $bedrock $bedrockRoot $stellaSeedPortalAnimationFrames
$tableModels = @(Get-ChildItem -LiteralPath (Join-Path $root 'assets/astralrecord/models/world') -File -Filter 'stella_map_*.json')
if ($tableModels.Count -ne 37) { throw "Expected 37 Stella Map table models, found $($tableModels.Count)." }
foreach ($model in $tableModels) {
    Add-PackEntries $java $root @("assets/astralrecord/items/$($model.Name)", "assets/astralrecord/models/world/$($model.Name)")
}
$tableVersionMarker = 'stella-map-table-version.txt'
$java.Add($tableVersionMarker, [IO.File]::ReadAllBytes((Join-Path $versionsRoot 'stella-map-table-java-version.txt')))
Add-PackEntries $bedrock $versionsRoot @($tableVersionMarker)
if ($utf8.GetString($java[$tableVersionMarker]) -cne '2' -or $utf8.GetString($bedrock[$tableVersionMarker]) -cne '3') {
    throw 'Invalid stella map table version marker in resource pack.'
}

$skillIcons = Get-ActionRingIcons
Add-ItemModelEntries $java $bedrock $skillIcons
if ($utf8.GetString($java['player-progress-hud-version.txt']) -cne '6') {
    throw 'Invalid profile HUD version marker in resource pack.'
}
Add-BuffHudJavaEntries $java

if ($utf8.GetString($java['location-hud-version.txt']) -cne '7') {
    throw 'Unsupported Location HUD version.'
}
$spaceFont = $utf8.GetString($java['assets/astralrecord/font/quest_hud_space.json']) | ConvertFrom-Json
$spaceProvider = $spaceFont.providers | Where-Object { $_.type -ceq 'space' } | Select-Object -First 1
$iconAdvance = $spaceProvider.advances.PSObject.Properties[[string][char]0xE00B]
if ($null -eq $iconAdvance -or $iconAdvance.Value -isnot [ValueType] -or $iconAdvance.Value -is [bool] -or $iconAdvance.Value -ne -11) {
    throw 'Location HUD requires U+E00B with advance -11 in the Quest HUD spacing font.'
}
$locationAtlas = [IO.MemoryStream]::new($java['assets/astralrecord/textures/font/location_hud_text.png'], $false)
try { $locationAtlasHash = (Get-FileHash -InputStream $locationAtlas -Algorithm SHA256).Hash.ToLowerInvariant() }
finally { $locationAtlas.Dispose() }
if ($locationAtlasHash -cne $utf8.GetString($java['location-hud-atlas.sha256'])) {
    throw 'Location HUD atlas SHA-256 differs. Run scripts/generate-location-hud-text.py to regenerate it.'
}
$locationFont = ($utf8.GetString($java['assets/astralrecord/font/location_hud_text.json']) | ConvertFrom-Json).providers
$locationBitmap = @($locationFont | Where-Object { $_.type -ceq 'bitmap' })
if ($locationBitmap.Count -ne 1 -or $locationBitmap[0].file -cne 'astralrecord:font/location_hud_text.png' -or
    $locationBitmap[0].height -ne 11 -or $locationBitmap[0].ascent -ne -4096) {
    throw 'Invalid Location HUD text font. Run scripts/generate-location-hud-text.py to regenerate it.'
}
$locationIcons = ($utf8.GetString($java['assets/astralrecord/font/location_hud_icons.json']) | ConvertFrom-Json).providers
$buffBitmap = ($utf8.GetString($java['assets/astralrecord/font/buff_hud.json']) | ConvertFrom-Json).providers |
    Where-Object { $_.type -ceq 'bitmap' }
if ($locationIcons.Count -ne 2 -or $locationIcons[0].type -cne 'bitmap' -or
    $locationIcons[0].file -cne $buffBitmap.file -or $locationIcons[0].height -ne $buffBitmap.height -or
    $locationIcons[0].ascent -ne -4096 -or ($locationIcons[0].chars -join [char]10) -cne ($buffBitmap.chars -join [char]10)) {
    throw 'Location HUD icons differ from the buff atlas. Run scripts/generate-quest-hud-java.py to regenerate the font.'
}
$adventureAtlas = [IO.MemoryStream]::new($java['assets/astralrecord/textures/font/location_hud_adventure_icons.png'], $false)
try { Assert-LocationHudAdventureIcons $locationIcons $adventureAtlas ($utf8.GetString($java['location-hud-adventure-icons.sha256'])) }
finally { $adventureAtlas.Dispose() }
if ($utf8.GetString($java['dodge-charges-hud-version.txt']) -cne '2') {
    throw 'Invalid dodge charges HUD version marker in Java resource pack.'
}
foreach ($shader in $hudTextShaders) {
    if (-not $utf8.GetString($java[$shader]).Contains('// BEGIN ASTRALRECORD DODGE CHARGES HUD V2')) {
        throw "Missing dodge charges HUD relocation in Java pack shader: $shader"
    }
    if (-not $utf8.GetString($java[$shader]).Contains('// BEGIN ASTRALRECORD LOCATION HUD V7')) {
        throw "Missing Location HUD version 7 relocation in Java pack shader: $shader"
    }
    if (-not $utf8.GetString($java[$shader]).Contains('// BEGIN ASTRALRECORD MOB TELEGRAPH')) {
        throw "Missing mob telegraph in Java pack shader: $shader"
    }
    if (-not $utf8.GetString($java[$shader]).Contains('// BEGIN ASTRALRECORD SKILL VFX')) {
        throw "Missing world-space skill VFX block in Java pack shader: $shader"
    }
    if (-not $utf8.GetString($java[$shader]).Contains('// BEGIN ASTRALRECORD ACTION RING VFX')) {
        throw "Missing action ring VFX block in Java pack shader: $shader"
    }
    if (-not $utf8.GetString($java[$shader]).Contains('// BEGIN ASTRALRECORD HUD OPACITY')) {
        throw "Missing HUD opacity block in Java pack shader: $shader"
    }
}
if ($utf8.GetString($java['action-ring-label-version.txt']) -cne '4') {
    throw 'Invalid action ring label version marker in Java resource pack.'
}
$java.Add('skill-visuals-version.txt', $utf8.GetBytes('2'))

if ($utf8.GetString($java['wide-combat-meter-version.txt']) -cne '1') {
    throw 'Invalid wide combat meter version marker in Java resource pack.'
}

Add-ActionRingBedrockPanelEntries $bedrock $skillIcons
$java.Add('action-ring-panel.sha256', $utf8.GetBytes($skillIcons.HudRevision))
Add-ActionRingHudJavaEntries $java $skillIcons
$actionRingVfxFont = $utf8.GetString($java['assets/astralrecord/font/action_ring_vfx.json']) | ConvertFrom-Json
$vfxSpriteProvider = $actionRingVfxFont.providers | Where-Object { $_.type -ceq 'bitmap' -and $_.file -ceq 'astralrecord:font/action_ring_vfx.png' } | Select-Object -First 1
if ($null -eq $vfxSpriteProvider -or $vfxSpriteProvider.height -ne 48 -or $vfxSpriteProvider.ascent -ne -3200) {
    throw 'Invalid or missing action_ring_vfx bitmap provider in action_ring_vfx.json. Run scripts/generators/generate-action-ring-vfx.py.'
}
$vfxSpriteChars = [Collections.Generic.HashSet[int]]::new()
foreach ($row in @($vfxSpriteProvider.chars)) {
    foreach ($ch in $row.ToCharArray()) {
        if ([int]$ch -ne 0) { [void]$vfxSpriteChars.Add([int]$ch) }
    }
}
for ($cp = 0xE200; $cp -le 0xE208; $cp++) {
    if (-not $vfxSpriteChars.Contains($cp)) {
        throw ('Missing action_ring_vfx sprite U+{0:X4} in action_ring_vfx.json. Run scripts/generators/generate-action-ring-vfx.py.' -f $cp)
    }
}
$vfxIconProvider = $actionRingVfxFont.providers | Where-Object { $_.type -ceq 'bitmap' -and $_.file -ceq 'astralrecord:font/action_ring_vfx_icons.png' } | Select-Object -First 1
if ($null -eq $vfxIconProvider) {
    throw 'Missing action_ring_vfx_icons bitmap provider in action_ring_vfx.json. Run scripts/generators/generate-action-ring-vfx.py.'
}
$vfxIconChars = [Collections.Generic.HashSet[int]]::new()
foreach ($row in @($vfxIconProvider.chars)) {
    foreach ($ch in $row.ToCharArray()) {
        if ([int]$ch -ne 0) { [void]$vfxIconChars.Add([int]$ch) }
    }
}
foreach ($id in $skillIcons.Ids) {
    if (-not $vfxIconChars.Contains(0xE800 + $id)) {
        throw "Skill sprite $id missing from action_ring_vfx.json. Regenerate with scripts/generators/generate-action-ring-vfx.py."
    }
}
Add-ActionRingHudBedrockEntries $bedrock $skillIcons
Add-ArmorAssetEntries $java $bedrock
Add-GuiThemeEntries $java $bedrock

$tooltipVersion = $utf8.GetBytes('1')
$java.Add('item-tooltips-version.txt', $tooltipVersion)
$bedrock.Add('item-tooltips-version.txt', $tooltipVersion)
$skillTooltipFont = $utf8.GetString($java['assets/astralrecord/font/skill_tooltip.json']) | ConvertFrom-Json
foreach ($provider in $skillTooltipFont.providers) {
    $texture = $provider.file -creplace '^astralrecord:', 'assets/astralrecord/textures/'
    if (!$java.ContainsKey($texture)) { throw "Missing skill tooltip texture: $texture" }
}
$java.Add('skill-tooltips-version.txt', $tooltipVersion)
$bedrock.Add('skill-tooltips-version.txt', $tooltipVersion)

$weaponAttackVersion = $utf8.GetBytes('1')
$java.Add('weapon-attack-projectiles-version.txt', $weaponAttackVersion)
$bedrock.Add('weapon-attack-projectiles-version.txt', $weaponAttackVersion)

$skillEffectSlots = @(Get-Content -LiteralPath (Join-Path $root 'skill-effect-slots.txt') -Encoding UTF8)
$skillEffectProfiles = @(ConvertFrom-Json -InputObject (
    Get-Content -LiteralPath (Join-Path $root 'skill-effects.json') -Encoding UTF8 -Raw))
if ($skillEffectSlots.Count -eq 0 -or $skillEffectSlots.Count -gt 170 -or
    ($skillEffectSlots | Sort-Object -CaseSensitive -Unique).Count -ne $skillEffectSlots.Count -or
    ($skillEffectSlots -join "`n") -cne ($skillEffectProfiles.id -join "`n")) {
    throw 'Skill effect slot list and art catalog must have matching, unique IDs in slot order.'
}

$skillFont = ConvertFrom-Json -InputObject ($utf8.GetString($java['assets/astralrecord/font/skill_effect.json']))
$skillFontProvider = $skillFont.providers[0]
if ($skillFontProvider.type -cne 'bitmap' -or $skillFontProvider.file -cne 'astralrecord:font/skill_effect.png' -or
    $skillFontProvider.height -ne 16 -or $skillFontProvider.ascent -ne 14 -or $skillFontProvider.chars.Count -ne 64) {
    throw 'Invalid skill effect font provider.'
}
for ($row = 0; $row -lt 64; $row++) {
    $glyphs = $skillFontProvider.chars[$row]
    if ($glyphs.Length -ne 64) { throw 'Skill effect glyph row has an invalid length.' }
    for ($column = 0; $column -lt 64; $column++) {
        if ([int][char]$glyphs[$column] -ne (0xe400 + $row * 64 + $column)) {
            throw 'Skill effect glyphs are out of slot order.'
        }
    }
}
foreach ($atlas in @($java['assets/astralrecord/textures/font/skill_effect.png'], $bedrock['textures/entity/skill_effect.png'])) {
    # PNG IHDR stores both 2048px dimensions in network byte order.
    if ($atlas.Length -lt 24 -or [BitConverter]::ToString($atlas, 0, 8) -cne '89-50-4E-47-0D-0A-1A-0A' -or
        [BitConverter]::ToString($atlas, 16, 8) -cne '00-00-08-00-00-00-08-00') {
        throw 'Skill effect atlas must be a 2048x2048 PNG.'
    }
}
$skillEntity = (ConvertFrom-Json -InputObject ($utf8.GetString(
    $bedrock['entity/skill_effect.entity.json']))).'minecraft:client_entity'.description
$skillAnimation = (ConvertFrom-Json -InputObject ($utf8.GetString(
    $bedrock['animations/skill_effect.animation.json']))).animations
$skillGeometries = (ConvertFrom-Json -InputObject ($utf8.GetString(
    $bedrock['models/entity/skill_effect_v2.geo.json']))).'minecraft:geometry'
$skillControllerId = 'controller.render.astralrecord.skill_effect'
$skillController = (ConvertFrom-Json -InputObject ($utf8.GetString(
    $bedrock['render_controllers/skill_effect.render_controllers.json']))).render_controllers.$skillControllerId
$skillStyles = $skillEffectSlots.Count * 4
$skillGeometryRefs = $skillController.arrays.geometries.'Array.styles'
if ($skillEntity.identifier -cne 'astralrecord:skill_effect' -or
    $skillEntity.materials.default -cne 'entity_emissive_alpha' -or
    $skillEntity.textures.default -cne 'textures/entity/skill_effect' -or
    $null -eq $skillAnimation.($skillEntity.animations.motion) -or
    $skillEntity.render_controllers[0].$skillControllerId -cne "variable.style >= 0 && variable.style < $skillStyles" -or
    $skillController.geometry -cne 'Array.styles[variable.style]' -or
    $null -ne $skillController.uv_anim -or $skillController.part_visibility.Count -ne 6 -or
    $skillGeometryRefs.Count -ne $skillStyles -or $skillGeometries.Count -ne $skillStyles) {
    throw 'Invalid Bedrock skill effect entity, geometry array, animation or controller.'
}
for ($frame = 0; $frame -lt 6; $frame++) {
    if ($skillController.part_visibility[$frame].("frame_$frame") -cne "variable.frame == $frame") {
        throw "Invalid Bedrock skill effect frame visibility at frame $frame."
    }
}
for ($style = 0; $style -lt $skillStyles; $style++) {
    $alias = "style_$style"
    $geometry = $skillGeometries[$style]
    if ($skillGeometryRefs[$style] -cne "Geometry.$alias" -or
        $skillEntity.geometry.$alias -cne "geometry.astralrecord.skill_effect.$alias" -or
        $skillEntity.geometry.$alias -cne $geometry.description.identifier -or
        $geometry.description.texture_width -ne 2048 -or $geometry.description.texture_height -ne 2048 -or
        $geometry.bones.Count -ne 8 -or $geometry.bones[0].name -cne 'billboard' -or
        $geometry.bones[1].name -cne 'sprite' -or $geometry.bones[1].parent -cne 'billboard') {
        throw "Invalid Bedrock skill effect geometry at style $style."
    }
    for ($frame = 0; $frame -lt 6; $frame++) {
        $cell = $style * 6 + $frame
        $expectedU = ($cell % 64) * 32
        $expectedV = [Math]::Floor($cell / 64) * 32
        $bone = $geometry.bones[$frame + 2]
        $face = $bone.cubes[0].uv.south
        if ($bone.name -cne "frame_$frame" -or $bone.parent -cne 'sprite' -or $bone.cubes.Count -ne 1 -or
            ($face.uv -join ',') -cne "$expectedU,$expectedV" -or
            ($face.uv_size -join ',') -cne '32,32') {
            throw "Invalid Bedrock skill effect UV at style $style frame $frame."
        }
    }
}
$java.Add('skill-effects-version.txt', $utf8.GetBytes('1'))
$bedrock.Add('skill-effects-version.txt', $utf8.GetBytes('2'))

# Challenge visuals and sounds are one versioned capability; old packs stay on vanilla titles.
Add-PackEntries $java $versionsRoot @('challenge-countdown-version.txt')
Add-PackEntries $java $root @(
    'assets/astralrecord/font/challenge_countdown.json',
    'assets/astralrecord/font/challenge_countdown_name.json',
    'assets/astralrecord/textures/font/challenge_countdown_name.png')
$bedrock.Add('challenge-countdown-version.txt', $java['challenge-countdown-version.txt'])
foreach ($kind in @('boss', 'dungeon')) {
    foreach ($seconds in 0..10) {
        Add-PackEntries $java $root @("assets/astralrecord/textures/gui/challenge_countdown/${kind}_${seconds}.png")
        Add-PackEntries $bedrock $bedrockRoot @("textures/ui/astralrecord/challenge_countdown/${kind}_${seconds}.png")
    }
}

# The Java entry layout also references the existing title and dungeon-map assets.
Add-PackEntries $java $versionsRoot @('challenge-entry-version.txt')
Add-PackEntries $java $root @(
    'assets/astralrecord/font/challenge_entry.json'
    'assets/astralrecord/font/challenge_entry_map.json'
    'assets/astralrecord/textures/font/challenge_entry.png'
)
if ($utf8.GetString($java['challenge-entry-version.txt']) -cne '1') {
    throw 'Invalid challenge entry version marker.'
}

# Dungeon generation uses a Java title font. Bedrock keeps the platform fallback.
Add-PackEntries $java $versionsRoot @('dungeon-generation-version.txt')
Add-PackEntries $java $root @(
    'assets/astralrecord/font/dungeon_generation.json'
    'assets/astralrecord/textures/font/dungeon_generation_board.png'
    'assets/astralrecord/textures/font/dungeon_generation_tiles.png'
)
if ($utf8.GetString($java['dungeon-generation-version.txt']) -cne '1') {
    throw 'Invalid dungeon generation version marker.'
}

# Dungeon and boss start panels draw art glyphs and pinned Noto Sans JP subsets. Bedrock keeps the countdown fallback.
$challengePanelRoot = 'assets/astralrecord/font'
Add-PackEntries $java $versionsRoot @('challenge-panel-version.txt')
$challengePanelEntries = @("$challengePanelRoot/challenge_panel.json")
$challengePanelEntries += @(Get-ChildItem -LiteralPath (Join-Path $root $challengePanelRoot) -Filter 'challenge_panel_*.json' |
    Sort-Object Name | ForEach-Object { "$challengePanelRoot/$($_.Name)" })
$challengePanelEntries += @(Get-ChildItem -LiteralPath (Join-Path $root "$challengePanelRoot/challenge_panel") -Filter '*.ttf' |
    Sort-Object Name | ForEach-Object { "$challengePanelRoot/challenge_panel/$($_.Name)" })
$challengePanelEntries += @(Get-ChildItem -LiteralPath (Join-Path $root 'assets/astralrecord/textures/font/challenge_panel') -Filter '*.png' |
    Sort-Object Name | ForEach-Object { "assets/astralrecord/textures/font/challenge_panel/$($_.Name)" })
if (@($challengePanelEntries | Where-Object { $_.EndsWith('.ttf') }).Count -ne 3) {
    throw 'Challenge panel needs the three pinned Noto Sans JP weights.'
}
Add-PackEntries $java $root $challengePanelEntries
if ($utf8.GetString($java['challenge-panel-version.txt']) -cne '1') {
    throw 'Invalid challenge panel version marker.'
}

# Java-only dark fantasy Tab list assets (Web Cinzel Bold title/text + animated ornaments).
Add-PackEntries $java $versionsRoot @('tab-list-version.txt')
$tabListEntries = @(
    'assets/astralrecord/font/tab_decor.json'
    'assets/astralrecord/font/tab_title.json'
    'assets/astralrecord/font/tab_list/cinzel_bold.ttf'
    'licenses/OFL-Cinzel.txt'
)
$tabListEntries += @(Get-ChildItem -LiteralPath (Join-Path $root 'assets/astralrecord/textures/font/tab_list') -Filter '*.png' |
    Sort-Object Name | ForEach-Object { "assets/astralrecord/textures/font/tab_list/$($_.Name)" })
Add-PackEntries $java $root $tabListEntries
if ($utf8.GetString($java['tab-list-version.txt']) -cne '1') {
    throw 'Invalid tab list version marker.'
}
# Package Java-only recovery assets before deriving the shared sound list.
$javaSoundPath = 'assets/astralrecord/sounds.json'
Add-PackEntries $java $root @($javaSoundPath)
$javaSounds = ConvertFrom-Json -InputObject ($utf8.GetString($java[$javaSoundPath]))
$campfireEvent = 'campfire.recover'
$campfireSounds = $javaSounds.$campfireEvent.sounds
if (@($campfireSounds).Count -ne 1 -or $campfireSounds[0] -cne 'astralrecord:campfire/recover') {
    throw 'Invalid campfire recovery sound event.'
}
Add-PackEntries $java $versionsRoot @('campfire-recovery-version.txt')
Add-PackEntries $java $root @(
    'assets/astralrecord/font/campfire_recovery.json'
    'assets/astralrecord/textures/font/campfire_recovery.png'
    'assets/astralrecord/sounds/campfire/recover.ogg'
)
if ($utf8.GetString($java['campfire-recovery-version.txt']) -cne '1') {
    throw 'Invalid campfire recovery version marker.'
}

$bedrockSounds = [ordered]@{}
foreach ($event in $javaSounds.PSObject.Properties) {
    if ($event.Name -ceq $campfireEvent) {
        continue
    }
    if ($event.Name -cnotmatch '^gui\.[a-z_]+$|^combat\.attack\.[a-z_]+$|^challenge\.countdown\.[a-z_]+$|^boss\.nyxeron\.[a-z_]+$|^dungeon\.clear$|^level_up\.(player|reincarnation|class)$|^skill\.[a-z0-9_]+\.[a-z0-9_]+$|^gathering\.(mining|harvesting)\.(hit|break)$|^gathering\.spawn$' -or !$event.Value.sounds) {
        throw "Invalid gameplay sound event: $($event.Name)"
    }
    $category = if (($event.Name.StartsWith('gui.') -or $event.Name.StartsWith('challenge.') -or $event.Name.StartsWith('level_up.') -or $event.Name -ceq 'dungeon.clear')) { 'ui' } elseif ($event.Name.StartsWith('boss.')) { 'hostile' } elseif ($event.Name.StartsWith('gathering.')) { 'block' } else { 'player' }
    $paths = foreach ($sound in $event.Value.sounds) {
        if ($sound -isnot [string] -or $sound -cnotmatch '^astralrecord:(gui|combat/attack|challenge/countdown|boss/nyxeron)/[a-z0-9_]+$|^astralrecord:dungeon/clear$|^astralrecord:level_up/(player|reincarnation|class)$|^astralrecord:skill/[a-z0-9_]+/[a-z0-9_]+$|^astralrecord:gathering/(mining_hit|mining_break|harvesting_hit|harvesting_break|spawn)$') {
            throw "Invalid gameplay sound asset in event: $($event.Name)"
        }
        $path = $sound.Substring('astralrecord:'.Length)
        $source = "assets/astralrecord/sounds/$path.ogg"
        $destination = "sounds/astralrecord/$path"
        if (!$java.ContainsKey($source)) {
            Add-PackEntries $java $root @($source)
            $bedrock.Add("$destination.ogg", $java[$source])
        }
        $destination
    }
    # Geyser forwards custom sound IDs with their namespace intact.
    $bedrockSounds.Add("astralrecord:$($event.Name)", [ordered]@{
        category = $category
        sounds = @($paths)
    })
}
$bedrockSoundJson = ConvertTo-Json -Depth 5 -Compress -InputObject ([ordered]@{
    format_version = '1.20.20'
    sound_definitions = $bedrockSounds
})
$bedrock.Add('sounds/sound_definitions.json', $utf8.GetBytes($bedrockSoundJson + "`n"))
$soundVersion = $utf8.GetBytes('1')
$java.Add('gameplay-sounds-version.txt', $soundVersion)
$bedrock.Add('gameplay-sounds-version.txt', $soundVersion)

# Advertise the clear cue only when the expected event and approved-format audio are present.
if (@($javaSounds.'dungeon.clear'.sounds).Count -ne 1 -or
    $javaSounds.'dungeon.clear'.sounds[0] -cne 'astralrecord:dungeon/clear') {
    throw 'Invalid dungeon clear sound event.'
}
$clearAudio = $java['assets/astralrecord/sounds/dungeon/clear.ogg']
if ($clearAudio.Length -lt 35 -or $utf8.GetString($clearAudio, 0, 4) -cne 'OggS' -or
    $clearAudio[28] -ne 1 -or $utf8.GetString($clearAudio, 29, 6) -cne 'vorbis') {
    throw 'Dungeon clear sound must be Ogg Vorbis.'
}
$clearSoundVersion = $utf8.GetBytes('1')
$java.Add('dungeon-clear-sound-version.txt', $clearSoundVersion)
$bedrock.Add('dungeon-clear-sound-version.txt', $clearSoundVersion)

# Advertise level-up sound support after all three events and their audio are present.
foreach ($cue in @('player', 'reincarnation', 'class')) {
    $eventId = "level_up.$cue"
    $sounds = $javaSounds.$eventId.sounds
    if (@($sounds).Count -ne 1 -or $sounds[0] -cne "astralrecord:level_up/$cue") {
        throw "Invalid level-up sound event: $eventId"
    }
    $audio = $java["assets/astralrecord/sounds/level_up/$cue.ogg"]
    if ($audio.Length -lt 40 -or $utf8.GetString($audio, 0, 4) -cne 'OggS' -or
        $audio[28] -ne 1 -or $utf8.GetString($audio, 29, 6) -cne 'vorbis' -or $audio[39] -ne 1) {
        throw "Level-up sound must be mono Ogg Vorbis: $eventId"
    }
}
$java.Add('level-up-sounds-version.txt', $soundVersion)
$bedrock.Add('level-up-sounds-version.txt', $soundVersion)

foreach ($tier1SkillVisual in @(
    'hunter_arrow_rain_shaft',
    'hunter_build_up_crest',
    'hunter_crash_arrow_bolt',
    'hunter_crash_arrow_shatter',
    'hunter_fade_shot_pellet',
    'hunter_heal_arrow_bolt',
    'hunter_heal_arrow_zone',
    'mage_blink_rift',
    'mage_fireball_orb',
    'mage_fireball_explosion',
    'mage_frost_ball_orb',
    'mage_frost_ball_shatter',
    'mage_frost_blizzard_vortex',
    'mage_heal_aura_ring',
    'mage_sparking_orb',
    'mage_sparking_arc',
    'swordsman_bastion_aegis',
    'swordsman_bastion_counter',
    'swordsman_roar_wave',
    'swordsman_exept_stamp_crater',
    'swordsman_flame_rush_sweep',
    'swordsman_flame_rush_cleave',
    'swordsman_shield_drain_arc',
    'swordsman_shield_drain_siphon')) {
    Add-PackEntries $java $root @(
        "assets/astralrecord/items/skill_$tier1SkillVisual.json"
        "assets/astralrecord/models/skill/$tier1SkillVisual.json"
        "assets/astralrecord/textures/item/skill/$tier1SkillVisual.png"
        "assets/astralrecord/textures/item/skill/$tier1SkillVisual.png.mcmeta"
    )
}

# Advertise skill sound support after all registered skill events and mono audio are present.
foreach ($entry in @(
    'adventurer_astral_edge/sweep', 'adventurer_astral_edge/hit', 'adventurer_astral_edge/thrust',
    'adventurer_smash/swing', 'adventurer_smash/impact',
    'adventurer_quick_shot/shoot', 'adventurer_quick_shot/hit',
    'adventurer_blast_arrow/shoot', 'adventurer_blast_arrow/explode',
    'adventurer_mana_burst/cast',
    'adventurer_lightning_bolt/cast', 'adventurer_lightning_bolt/impact', 'adventurer_lightning_bolt/chain',
    'hunter_arrow_rain/shoot', 'hunter_arrow_rain/volley', 'hunter_arrow_rain/impact',
    'hunter_build_up/activate',
    'hunter_crash_arrow/shoot', 'hunter_crash_arrow/shatter',
    'hunter_fade_shot/burst',
    'hunter_heal_arrow/shoot', 'hunter_heal_arrow/bloom',
    'mage_blink/warp',
    'mage_fireball/cast', 'mage_fireball/explode',
    'mage_frost_ball/cast', 'mage_frost_ball/shatter',
    'mage_frost_blizzard/cast', 'mage_frost_blizzard/swirl',
    'mage_heal_aura/cast',
    'mage_sparking/cast', 'mage_sparking/burst', 'mage_sparking/zap',
    'swordsman_bastion_strike/parry', 'swordsman_bastion_strike/counter',
    'swordsman_challenging_roar/roar',
    'swordsman_exept_stamp/leap', 'swordsman_exept_stamp/dive', 'swordsman_exept_stamp/impact',
    'swordsman_flame_rush/sweep', 'swordsman_flame_rush/cleave',
    'swordsman_shield_drain/slash', 'swordsman_shield_drain/absorb')) {
    $parts = $entry -split '/'
    $eventId = "skill.$($parts[0]).$($parts[1])"
    $sounds = $javaSounds.$eventId.sounds
    if (@($sounds).Count -ne 1 -or $sounds[0] -cne "astralrecord:skill/$entry") {
        throw "Invalid skill sound event: $eventId"
    }
    $audio = $java["assets/astralrecord/sounds/skill/$entry.ogg"]
    if ($audio.Length -lt 40 -or $utf8.GetString($audio, 0, 4) -cne 'OggS' -or
        $audio[28] -ne 1 -or $utf8.GetString($audio, 29, 6) -cne 'vorbis' -or $audio[39] -ne 1) {
        throw "Skill sound must be mono Ogg Vorbis: $eventId"
    }
}
$skillSoundsVersion = $utf8.GetBytes('2')
$java.Add('skill-sounds-version.txt', $skillSoundsVersion)
$bedrock.Add('skill-sounds-version.txt', $skillSoundsVersion)

# Advertise gathering visuals and Foley sound support after all assets are validated.
foreach ($gatheringVisual in @('gathering_node_mining', 'gathering_node_harvesting')) {
    Add-PackEntries $java $root @(
        "assets/astralrecord/items/$gatheringVisual.json"
        "assets/astralrecord/models/gathering/$gatheringVisual.json"
        "assets/astralrecord/textures/item/gathering/$gatheringVisual.png"
        "assets/astralrecord/textures/item/gathering/$gatheringVisual.png.mcmeta"
        "assets/astralrecord/textures/item/gathering/${gatheringVisual}_ring.png"
        "assets/astralrecord/textures/item/gathering/${gatheringVisual}_ring.png.mcmeta"
    )
}
foreach ($entry in @(
    @{ Event = 'gathering.mining.hit'; File = 'mining_hit' }
    @{ Event = 'gathering.mining.break'; File = 'mining_break' }
    @{ Event = 'gathering.harvesting.hit'; File = 'harvesting_hit' }
    @{ Event = 'gathering.harvesting.break'; File = 'harvesting_break' }
    @{ Event = 'gathering.spawn'; File = 'spawn' })) {
    $sounds = $javaSounds.($entry.Event).sounds
    if (@($sounds).Count -ne 1 -or $sounds[0] -cne "astralrecord:gathering/$($entry.File)") {
        throw "Invalid gathering sound event: $($entry.Event)"
    }
    $audio = $java["assets/astralrecord/sounds/gathering/$($entry.File).ogg"]
    if ($audio.Length -lt 40 -or $utf8.GetString($audio, 0, 4) -cne 'OggS' -or
        $audio[28] -ne 1 -or $utf8.GetString($audio, 29, 6) -cne 'vorbis' -or $audio[39] -ne 1) {
        throw "Gathering sound must be mono Ogg Vorbis: $($entry.Event)"
    }
}
$gatheringPresentationVersion = $utf8.GetBytes('1')
$java.Add('gathering-presentation-version.txt', $gatheringPresentationVersion)
$bedrock.Add('gathering-presentation-version.txt', $gatheringPresentationVersion)

$validationLimitsPath = Join-Path $root '../10_plugin/AstralRecordGeyserExtension/src/main/resources/bedrock-pack-validation.properties'
if (-not (Test-Path -LiteralPath $validationLimitsPath -PathType Leaf)) {
    throw "Missing Geyser resource pack validation limits: $validationLimitsPath"
}
$limitsEncoding = [System.Text.UTF8Encoding]::new($false, $true)
try {
    $validationLimits = $limitsEncoding.GetString([IO.File]::ReadAllBytes($validationLimitsPath))
}
catch {
    throw "Cannot read Geyser resource pack validation limits as UTF-8 from ${validationLimitsPath}: $($_.Exception.Message)"
}
if ($validationLimits.StartsWith([string][char] 0xFEFF, [StringComparison]::Ordinal)) {
    $validationLimits = $validationLimits.Substring(1)
}
$atlasLimitLines = @($validationLimits -split '\r\n?|\n' |
    Where-Object { $_ -cmatch '^[ \t\f]*itemTextureAtlasMaxBytes(?:[ \t\f=:]|$)' })
$atlasMaxBytes = 0
if ($atlasLimitLines.Count -ne 1 -or $atlasLimitLines[0] -cnotmatch '^[ \t\f]*itemTextureAtlasMaxBytes[ \t\f]*=[ \t\f]*([0-9]+)[ \t\f]*$' -or
    -not [int]::TryParse($Matches[1], [ref] $atlasMaxBytes) -or $atlasMaxBytes -le 0 -or $atlasMaxBytes -eq [int]::MaxValue) {
    throw "Expected one itemTextureAtlasMaxBytes value between 1 and $([int]::MaxValue - 1) in $validationLimitsPath"
}
$atlasPath = 'textures/item_texture.json'
$atlasSize = $bedrock[$atlasPath].Length
if ($atlasSize -eq 0) {
    throw "Missing or empty Bedrock pack entry: $atlasPath"
}
if ($atlasSize -gt $atlasMaxBytes) {
    throw "Bedrock pack entry ${atlasPath} is $atlasSize bytes, exceeding the Geyser validation limit of $atlasMaxBytes bytes."
}

# Include the template and file names in the fingerprint. Any distributed
# Bedrock asset change results in a new pack ID, bypassing client pack caching.
$sha256 = [System.Security.Cryptography.SHA256]::Create()
try {
    $fingerprint = ($bedrock.GetEnumerator() | ForEach-Object {
        $_.Key + ':' + [BitConverter]::ToString($sha256.ComputeHash($_.Value)).Replace('-', '')
    }) -join "`n"
}
finally {
    $sha256.Dispose()
}
$template = $utf8.GetString($bedrock['manifest.json'])
$manifest = ConvertFrom-Json -InputObject $template
$headerUuid = $manifest.header.uuid
$moduleUuid = $manifest.modules[0].uuid
$bedrock['manifest.json'] = $utf8.GetBytes($template.Replace(
    $headerUuid, (Get-ContentUuid $headerUuid $fingerprint)
).Replace(
    $moduleUuid, (Get-ContentUuid $moduleUuid $fingerprint)
))

# World displays use a string selector. Preserve the generated item and GUI
# mappings (including format-specific overlays) as the unmarked fallback.
$worldModelsByItem = [ordered] @{
    lodestone = @('waystone_locked', 'waystone_unlocked')
    chest = @('storage')
    blast_furnace = @('blast_furnace')
}
foreach ($base in $worldModelsByItem.Keys) {
    $itemPath = "assets/minecraft/items/$base.json"
    $overlays = @($java.Keys | Where-Object { $_.EndsWith("/$itemPath", [StringComparison]::Ordinal) })
    foreach ($path in (@($itemPath) + $overlays)) {
        $definition = if ($java.ContainsKey($path)) {
            ConvertFrom-Json -InputObject ($utf8.GetString($java[$path]))
        } else {
            Get-PackJson (Join-Path $root "fallbacks/java-items/$base.json")
        }
        $definition.model = [ordered] @{
            type = 'minecraft:select'
            property = 'minecraft:custom_model_data'
            index = 0
            cases = @($worldModelsByItem[$base] | ForEach-Object {
                [ordered] @{ when = "astralrecord:world/$_"; model = New-JavaModelReference "astralrecord:world/$_" }
            })
            fallback = $definition.model
        }
        [void] $java.Remove($path)
        Add-PackJson $java $path $definition
    }
}

# Every challenge panel font file must resolve inside the Java pack, including the shared GUI mob heads.
foreach ($fontPath in @($java.Keys | Where-Object { $_ -cmatch '^assets/astralrecord/font/challenge_panel(_[a-z0-9_]+)?\.json$' })) {
    $panelFont = ConvertFrom-Json -InputObject ($utf8.GetString($java[$fontPath]))
    foreach ($provider in @($panelFont.providers)) {
        $reference = switch ($provider.type) {
            'bitmap' { $provider.file -creplace '^astralrecord:', 'assets/astralrecord/textures/' }
            'ttf' { $provider.file -creplace '^astralrecord:', 'assets/astralrecord/font/' }
            default { $null }
        }
        if ($reference -and !$java.ContainsKey($reference)) {
            throw "Challenge panel font $fontPath references a missing file: $($provider.file)"
        }
    }
}

$destination = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputDirectory)
[System.IO.Directory]::CreateDirectory($destination) | Out-Null
Write-Pack (Join-Path $destination 'AstralRecordResourcePack.zip') $java
Write-Pack (Join-Path $destination 'AstralRecordResourcePack.mcpack') $bedrock
