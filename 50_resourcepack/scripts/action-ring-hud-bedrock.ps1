function Get-RingHudTokenCondition {
    param([string] $Token)

    # JSON UI string subtraction removes a literal substring. Comparing the result
    # with the input lets the popup test one field without splitting the payload.
    '(not ($astralrecord_actionbar_payload = ($astralrecord_actionbar_payload - ''{0}'')))' -f $Token
}

function New-RingHudTextureControl {
    param([string] $Name, [int] $Layer, [array] $Size, [array] $Offset, [string] $Visible, $Choices,
        [string] $DefaultTexture)

    $control = [ordered]@{
        type = 'image'
        anchor_from = 'center'
        anchor_to = 'center'
        size = $Size
        offset = $Offset
        layer = $Layer
        visible = '({0} and $ring_has_texture)' -f $Visible
        texture = '$ring_texture'
        '$ring_texture' = if ($DefaultTexture) { $DefaultTexture } else { 'textures/ui/astralrecord/action_ring/opening_0' }
        '$ring_has_texture' = [bool]$DefaultTexture
        variables = @(
            foreach ($choice in $Choices) {
                [ordered]@{
                    requires = $choice.Condition
                    '$ring_texture' = $choice.Texture
                    '$ring_has_texture' = $true
                }
            }
        )
    }
    [ordered]@{ $Name = $control }
}

function New-RingHudLabelControl {
    param([string] $Name, [string] $Text, [array] $Offset, [array] $Color, [string] $Visible)

    [ordered]@{
        $Name = [ordered]@{
            type = 'label'
            anchor_from = 'center'
            anchor_to = 'center'
            offset = $Offset
            layer = 9
            text = $Text
            color = $Color
            visible = $Visible
            localize = $false
            shadow = $true
        }
    }
}

function Get-RingHudDirection {
    param([int] $Slot, [int] $Count)

    # Share each direction's artwork between layouts that have the same angle.
    if (($Slot * 8) % $Count -eq 0) {
        return [string]($Slot * 8 / $Count)
    }
    $divisor = [int][System.Numerics.BigInteger]::GreatestCommonDivisor($Slot, $Count)
    return 'n{0}_{1}' -f ($Count / $divisor), ($Slot / $divisor)
}

function Get-RingHudOpeningTexture {
    param([int] $Count, [int] $Frame)

    if ($Count -eq 8) { return "opening_$Frame" }
    return "opening_n${Count}_$Frame"
}

function New-RingHudIconControl {
    param([int] $Slot, [array] $Size, [array] $Offset, [string] $IconRoot, [array] $DimmedStates)

    # Geyser may prepend a reset code. Skip the marker and preceding three-digit IDs.
    $ringPayload = "(#ring_payload - '$([char]0x00A7)r')"
    $idOffset = 5 + 3 * $Slot
    $icon = [ordered]@{
        type = 'image'
        anchor_from = 'center'
        anchor_to = 'center'
        size = $Size
        offset = $Offset
        layer = 5
        texture = '#texture'
        bindings = @(
            [ordered]@{
                binding_type = 'view'
                source_control_name = 'ring_payload'
                resolve_sibling_scope = $true
                source_property_name = "('$IconRoot/' + ('%.3s' * ($ringPayload - ('%.${idOffset}s' * $ringPayload))))"
                target_property_name = '#texture'
            }
        )
    }
    if ($DimmedStates) {
        $dimmed = @(foreach ($code in $DimmedStates) { Get-RingHudTokenCondition "|s$Slot$code|" })
        $icon.alpha = '$ring_icon_alpha'
        $icon['$ring_icon_alpha'] = 1
        $icon.variables = @(
            [ordered]@{
                requires = '({0})' -f ($dimmed -join ' or ')
                '$ring_icon_alpha' = 0.64
            }
        )
    }
    [ordered]@{ "icon_$Slot" = $icon }
}

function Add-ActionRingHudBedrockEntries {
    param($Bedrock, $SkillIcons)

    if ($SkillIcons.BedrockHudRevision -cnotmatch '^[a-f0-9]{64}$') {
        throw 'Invalid action ring HUD revision.'
    }
    $Bedrock.Add('action-ring-hud.sha256', $utf8.GetBytes($SkillIcons.BedrockHudRevision))

    $textureRoot = 'textures/ui/astralrecord/action_ring'
    $iconRoot = "$textureRoot/icons"
    # The fixed-width header uses 000 for a slot without an icon.
    $Bedrock.Add("$iconRoot/000.png", [Convert]::FromBase64String('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4nGNgYGBgAAAABQABpfZFQAAAAABJRU5ErkJggg=='))
    foreach ($sprite in $SkillIcons.Ids) {
        $name = '{0:000}' -f $sprite
        $tile = $SkillIcons.Tiles.PSObject.Properties[[string]$sprite].Value
        $Bedrock.Add("$iconRoot/$name.png", [Convert]::FromBase64String($tile))
    }
    $sourceRoot = Join-Path $PSScriptRoot '../action-ring-hud'
    $textureNames = @(
        foreach ($count in 1..8) {
            foreach ($frame in 0..7) { Get-RingHudOpeningTexture $count $frame }
            for ($slot = 0; $slot -lt $count; $slot++) {
                $direction = Get-RingHudDirection $slot $count
                "selected_$direction"
                foreach ($pulse in 0..2) { "selected_${direction}_$pulse" }
                foreach ($status in 'cooldown', 'mana', 'energy', 'blocked') { "${status}_$direction" }
                foreach ($step in 1..10) { "gauge_${direction}_$step" }
            }
        }
        foreach ($frame in 0..7) { "confirmed_$frame" }
        foreach ($step in 0..24) { "timer_$step" }
    )
    foreach ($name in ($textureNames | Sort-Object -Unique)) {
        $Bedrock.Add("$textureRoot/$name.png", [IO.File]::ReadAllBytes((Join-Path $sourceRoot "$name.png")))
    }

    $isRing = Get-RingHudTokenCondition 'arw2|'
    $hidden = Get-RingHudTokenCondition '|p0|'
    $armed = Get-RingHudTokenCondition '|a|'
    $aiming = "(not $armed)"
    $hold = Get-RingHudTokenCondition '|h|'
    $opacity = @(0, 0.2, 0.4, 0.65, 0.84, 1)
    $openingFrames = @(0, 1, 3, 4, 6, 7)
    $focusPulses = @(foreach ($pulse in 0..2) { Get-RingHudTokenCondition "|l$pulse|" })
    $focusSettled = '(not ({0}))' -f ($focusPulses -join ' or ')
    $artSize = @(96, 96)
    $controls = [Collections.Generic.List[object]]::new()
    $payloadControl = @{
        ring_payload = [ordered]@{
            type = 'panel'
            size = @(0, 0)
            property_bag = @{ '#ring_payload' = '$astralrecord_actionbar_payload' }
        }
    }
    $controls.Add($payloadControl)
    $controls.Add((New-RingHudIconControl 8 @(22, 22) @(0, -8) $iconRoot))
    $controls.Add((New-RingHudTextureControl 'confirmed' 1 $artSize @(0, 0) $armed @(
        foreach ($step in 0..7) {
            @{ Condition = Get-RingHudTokenCondition "|q$step|"; Texture = "$textureRoot/confirmed_$step" }
        }
    )))
    $controls.Add((New-RingHudTextureControl 'timer' 3 $artSize @(0, 0) $aiming @(
        foreach ($step in 0..24) {
            @{ Condition = Get-RingHudTokenCondition ('|t{0:00}|' -f $step); Texture = "$textureRoot/timer_$step" }
        }
    )))
    $statusArt = [ordered]@{ c = 'cooldown'; m = 'mana'; e = 'energy'; b = 'blocked'; u = 'blocked' }
    foreach ($count in 1..8) {
        # The ActionBar factory creates only the layout matching this frame.
        $layout = [Collections.Generic.List[object]]::new()
        $layout.Add($payloadControl)
        $layout.Add((New-RingHudTextureControl 'rim' 1 $artSize @(0, 0) $aiming @(
            foreach ($step in 0..5) {
                $opening = Get-RingHudOpeningTexture $count $openingFrames[$step]
                @{ Condition = Get-RingHudTokenCondition "|p$step|"; Texture = "$textureRoot/$opening" }
            }
        )))
        for ($slot = 0; $slot -lt $count; $slot++) {
            $direction = Get-RingHudDirection $slot $count
            $angle = 2 * [Math]::PI * $slot / $count
            $position = @([int][Math]::Round(30 * [Math]::Sin($angle)), [int][Math]::Round(-30 * [Math]::Cos($angle)))
            $layout.Add((New-RingHudIconControl $slot @(18, 18) $position $iconRoot $statusArt.Keys))
            $focus = Get-RingHudTokenCondition "|f$slot|"
            $layout.Add((New-RingHudTextureControl "selected_$slot" 4 $artSize @(0, 0) $aiming @(
                @{ Condition = "($focus and $focusSettled)"; Texture = "$textureRoot/selected_$direction" }
                foreach ($pulse in 0..2) {
                    @{ Condition = "($focus and $($focusPulses[$pulse]))"; Texture = "$textureRoot/selected_${direction}_$pulse" }
                }
            )))
            $layout.Add((New-RingHudTextureControl "status_$slot" 6 $artSize @(0, 0) $aiming @(
                foreach ($code in $statusArt.Keys) {
                    @{ Condition = Get-RingHudTokenCondition "|s$slot$code|"; Texture = "$textureRoot/$($statusArt[$code])_$direction" }
                }
            )))
            $layout.Add((New-RingHudTextureControl "gauge_$slot" 5 $artSize @(0, 0) $aiming @(
                foreach ($step in 1..10) {
                    @{ Condition = Get-RingHudTokenCondition ('|g{0}{1:00}|' -f $slot, $step); Texture = "$textureRoot/gauge_${direction}_$step" }
                }
            )))
        }
        $hasCount = Get-RingHudTokenCondition "|n$count|"
        $controls.Add([ordered]@{
            "layout_$count" = [ordered]@{
                type = 'panel'
                size = $artSize
                ignored = "($armed or (not $hasCount))"
                controls = $layout.ToArray()
            }
        })
    }

    $hintColor = @(0.84, 0.92, 0.98)
    $controls.Add((New-RingHudLabelControl 'aim_hint' '視点で選択' @(0, -54) $hintColor $aiming))
    $controls.Add((New-RingHudLabelControl 'attack_hint' '攻撃で確定' @(0, 54) $hintColor "($aiming and (not $hold))"))
    $controls.Add((New-RingHudLabelControl 'hold_hint' '長押しを離して確定' @(0, 54) $hintColor "($aiming and $hold)"))
    $controls.Add((New-RingHudLabelControl 'cast_hint' '攻撃で発動' @(0, 36) @(1, 0.87, 0.59) $armed))

    $statusLabels = [ordered]@{ m = 'MP不足'; e = 'エネルギー不足'; b = '発動不可'; u = '使用不可' }
    foreach ($code in $statusLabels.Keys) {
        $focusedStatus = @(
            foreach ($slot in 0..7) {
                '({0} and {1})' -f (Get-RingHudTokenCondition "|f$slot|"), (Get-RingHudTokenCondition "|s$slot$code|")
            }
        ) -join ' or '
        $controls.Add((New-RingHudLabelControl "status_label_$code" $statusLabels[$code] @(0, 11) @(1, 0.76, 0.61) "($aiming and ($focusedStatus))"))
    }
    $cooldownColor = @(0.67, 0.84, 1)
    $hasCooldown = @(
        foreach ($digit in 0..9) { Get-RingHudTokenCondition "|d3$digit|" }
    ) -join ' or '
    $controls.Add((New-RingHudLabelControl 'cooldown_decimal' '.' @(2, 11) $cooldownColor "($aiming and ($hasCooldown))"))
    $controls.Add((New-RingHudLabelControl 'cooldown_unit' 's' @(12, 11) $cooldownColor "($aiming and ($hasCooldown))"))
    $largeCooldown = Get-RingHudTokenCondition '|big|'
    $controls.Add((New-RingHudLabelControl 'cooldown_overflow' '+' @(18, 11) $cooldownColor "($aiming and ($hasCooldown) and $largeCooldown)"))
    $digitOffsets = @(-15, -9, -3, 6)
    $hundredsZero = Get-RingHudTokenCondition '|d00|'
    foreach ($position in 0..3) {
        foreach ($digit in 0..9) {
            $showDigit = Get-RingHudTokenCondition "|d$position$digit|"
            if ($position -eq 0 -and $digit -eq 0) { continue }
            if ($position -eq 1 -and $digit -eq 0) {
                $showDigit = "($showDigit and (not $hundredsZero))"
            }
            $controls.Add((New-RingHudLabelControl "cooldown_digit_${position}_$digit" "$digit" @($digitOffsets[$position], 11) $cooldownColor "($aiming and $showDigit)"))
        }
    }
    $popup = [ordered]@{
        type = 'panel'
        size = $artSize
        anchor_from = 'center'
        anchor_to = 'center'
        layer = 28
        visible = "($isRing and (not $hidden))"
        alpha = '$ring_opacity'
        propagate_alpha = $true
        '$ring_opacity' = 0
        variables = @(
            foreach ($step in 0..5) {
                [ordered]@{
                    requires = Get-RingHudTokenCondition "|p$step|"
                    '$ring_opacity' = $opacity[$step]
                }
            }
        )
        controls = $controls.ToArray()
    }
    $ui = [ordered]@{ namespace = 'astralrecord_action_ring'; popup = $popup }
    Add-PackJson $Bedrock 'ui/astralrecord_action_ring.json' $ui
}
