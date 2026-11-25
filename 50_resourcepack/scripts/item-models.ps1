. (Join-Path $PSScriptRoot 'item-model-grips.ps1')
. (Join-Path $PSScriptRoot 'item-models-generated.ps1')

function Get-PackJson {
    param([string] $Path)

    return ConvertFrom-Json -InputObject ([System.IO.File]::ReadAllText($Path, $utf8))
}

function Add-PackJson {
    param($Entries, [string] $Name, $Value)

    $json = ConvertTo-Json -InputObject $Value -Depth 32 -Compress
    # Windows PowerShell escapes HTML characters in JSON strings, including Molang operators.
    $json = [regex]::Replace($json, '(?<!\\)((?:\\\\)*)\\u00(26|27|3c|3e)', {
        param($match)
        $match.Groups[1].Value + [char] [Convert]::ToInt32($match.Groups[2].Value, 16)
    })
    $Entries.Add($Name, $utf8.GetBytes($json + "`n"))
}

function New-JavaModelReference {
    param([string] $Model)

    return [ordered] @{
        type = 'minecraft:model'
        model = $Model
    }
}

function New-JavaItemContextSelection {
    param($Cases, $Fallback)

    return [ordered] @{
        type = 'minecraft:select'
        property = 'minecraft:display_context'
        cases = $Cases
        fallback = $Fallback
    }
}

function Get-ItemModelRegistry {
    $registry = Get-PackJson (Join-Path $root 'item-models.json')
    $version = $registry.format_version
    if (($version -isnot [int] -and $version -isnot [long]) -or $version -ne 1 -or $registry.items -isnot [array] -or
        ($registry.PSObject.Properties.Name | Where-Object { $_ -cnotin @('format_version', 'items') })) {
        throw 'item-models.json must declare integer format_version 1 and an items array.'
    }

    $ids = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    $models = [System.Collections.Generic.SortedDictionary[int, object]]::new()
    foreach ($item in $registry.items) {
        $properties = @('id', 'base_item', 'custom_model_data', 'java_virtual_trident', 'grip', 'render_mode', 'max_stack_size', 'java_gui_sprite')
        $unknown = @($item.PSObject.Properties.Name | Where-Object { $_ -cnotin $properties })
        if ($unknown.Count -gt 0) {
            throw "Unrecognized item model fields: $($unknown -join ', ')"
        }
        if ($item.id -isnot [string] -or $item.id -cnotmatch '^[a-z0-9]+(?:_[a-z0-9]+)*\z') {
            throw "Invalid item model id: $($item.id)"
        }
        if (!$ids.Add($item.id)) {
            throw "Duplicate item model id: $($item.id)"
        }
        if ($item.base_item -isnot [string] -or $item.base_item -cnotmatch '^minecraft:[a-z0-9]+(?:_[a-z0-9]+)*\z') {
            throw "Invalid base_item for $($item.id): $($item.base_item)"
        }
        $modelData = $item.custom_model_data
        # The model ID and its reset threshold must be representable in the float component.
        if (($modelData -isnot [int] -and $modelData -isnot [long]) -or $modelData -lt 1 -or $modelData -gt 16777215) {
            throw "custom_model_data for $($item.id) must be an integer from 1 through 16777215."
        }
        if ($models.ContainsKey($modelData)) {
            throw "Duplicate custom_model_data: $modelData"
        }
        if ($item.java_virtual_trident -isnot [bool]) {
            throw "java_virtual_trident for $($item.id) is required and must be a boolean."
        }
        if (($item.java_virtual_trident -or $item.PSObject.Properties.Name -ccontains 'grip') -and
            !(Test-ItemGripVector $item.grip)) {
            throw "grip for $($item.id) must contain three model coordinates."
        }
        $generated = Test-GeneratedItemModel $item
        if ($item.PSObject.Properties.Name -ccontains 'java_gui_sprite' -and
            ($item.java_gui_sprite -isnot [bool] -or ($item.java_gui_sprite -and $generated))) {
            throw "java_gui_sprite for $($item.id) must be a boolean and requires a 3D model when enabled."
        }
        if ($item.PSObject.Properties.Name -ccontains 'max_stack_size') {
            $stack = $item.max_stack_size
            if (!$generated -or ($stack -isnot [int] -and $stack -isnot [long]) -or $stack -lt 1 -or $stack -gt 64) {
                throw "max_stack_size for $($item.id) requires a generated item and an integer from 1 through 64."
            }
        }
        $models.Add($modelData, $item)
    }
    return ,$models
}

function Add-JavaItemAssets {
    param($Entries, [string] $Id, [bool] $Bow, [bool] $Shield, $Grip, $GripTargets,
        [string[]] $FirstPersonVariants = @())

    $texture = "assets/astralrecord/textures/item/custom/$Id.png"
    Add-PackEntries $Entries $root @($texture)

    $modelNames = @($Id) + $FirstPersonVariants
    if ($Bow) {
        $modelNames += @("${Id}_pull_0", "${Id}_pull_1", "${Id}_pull_2")
    }
    foreach ($modelName in $modelNames) {
        $path = "assets/astralrecord/models/item/custom/$modelName.json"
        Add-PackEntries $Entries $root @($path)
        $model = ConvertFrom-Json -InputObject ($utf8.GetString($Entries[$path]))
        $textures = $model.textures.PSObject.Properties
        $expected = "astralrecord:item/custom/$Id"
        if (!$model.elements -or $textures.Value -cnotcontains $expected) {
            throw "$path must contain 3D elements and use $expected."
        }
        if ($modelName -cin $FirstPersonVariants) {
            if (!(Test-JavaItemGripGeometry $model.elements $Grip)) {
                throw "$path must contain the registered grip point inside a cuboid."
            }
            Confirm-JavaFirstPersonDisplay $model $path
        } elseif ($Grip) {
            $poseTargets = $GripTargets
            if ($Bow -and $modelName -cne $Id -and $null -ne $GripTargets.draw) {
                $poseTargets = @{
                    thirdperson_righthand = $GripTargets.thirdperson_righthand
                    thirdperson_lefthand = $GripTargets.thirdperson_lefthand
                    firstperson_righthand = $GripTargets.draw.firstperson_righthand
                    firstperson_lefthand = $GripTargets.draw.firstperson_lefthand
                }
            }
            Confirm-JavaItemGrip $model $Grip $poseTargets $path
        }
        if ($Shield) {
            $blockingPath = "assets/astralrecord/models/item/custom/${Id}_blocking.json"
            Add-PackEntries $Entries $root @($blockingPath)
            $blocking = ConvertFrom-Json -InputObject ($utf8.GetString($Entries[$blockingPath]))
            if ($blocking.parent -cne "astralrecord:item/custom/$Id" -or
                ($blocking.PSObject.Properties.Name | Where-Object { $_ -cnotin @('parent', 'display') })) {
                throw "$blockingPath must inherit the shield model and override only display poses."
            }
            Confirm-JavaItemGrip ([pscustomobject] @{ elements = $model.elements; display = $blocking.display }) `
                $Grip $GripTargets.blocking $blockingPath
        }
        foreach ($reference in $textures.Value) {
            if ($reference -ceq $expected -or $reference -cmatch '^minecraft:[a-z0-9_/]+\z') {
                continue
            }
            if ($reference -cmatch '^#(.+)\z' -and $textures.Name -ccontains $Matches[1]) {
                continue
            }
            throw "Unresolved texture $reference in $path."
        }
        foreach ($element in $model.elements) {
            foreach ($face in $element.faces.PSObject.Properties) {
                if ($face.Value.texture -cnotmatch '^#(.+)\z' -or $textures.Name -cnotcontains $Matches[1]) {
                    throw "Unresolved face texture $($face.Value.texture) in $path."
                }
            }
        }
    }
}

function Confirm-JavaFirstPersonDisplay {
    param($Model, [string] $Path)

    foreach ($context in @('firstperson_righthand', 'firstperson_lefthand')) {
        $pose = $Model.display.$context
        if (!(Test-ItemGripVector $pose.rotation) -or !(Test-ItemGripVector $pose.translation) -or
            !(Test-ItemGripVector $pose.scale)) {
            throw "$Path must define rotation, translation, and scale for $context."
        }
    }
}

function Add-JavaFirstPersonPose {
    param($Entries, [string] $Id, [string] $Path)

    Add-PackEntries $Entries $root @($Path)
    $model = ConvertFrom-Json -InputObject ($utf8.GetString($Entries[$Path]))
    $contexts = @('firstperson_righthand', 'firstperson_lefthand')
    if ($model.parent -cne "astralrecord:item/custom/$Id" -or
        ($model.PSObject.Properties.Name | Where-Object { $_ -cnotin @('parent', 'display') }) -or
        ($model.display.PSObject.Properties.Name | Where-Object { $_ -cnotin $contexts })) {
        throw "$Path must inherit the $Id model and override only first-person display poses."
    }
    Confirm-JavaFirstPersonDisplay $model $Path
}

function Add-BedrockItemAssets {
    param($Entries, [string] $Id, [string] $GripStyle, [bool] $ArmorItem = $false)

    $attachablePath = "attachables/$Id.json"
    $geometryPath = "models/entity/items/$Id.geo.json"
    $animationPath = "animations/$Id.animation.json"
    $texture = "textures/entity/items/$Id"
    Add-PackEntries $Entries $bedrockRoot @(
        $attachablePath
        $geometryPath
        $animationPath
        "$texture.png"
        "textures/items/$Id.png"
    )

    $attachable = ConvertFrom-Json -InputObject ($utf8.GetString($Entries[$attachablePath]))
    $geometry = ConvertFrom-Json -InputObject ($utf8.GetString($Entries[$geometryPath]))
    $animation = ConvertFrom-Json -InputObject ($utf8.GetString($Entries[$animationPath]))
    $description = $attachable.'minecraft:attachable'.description
    if ($description.identifier -cne "astralrecord:$Id" -or $description.textures.default -cne $texture) {
        throw "$attachablePath must identify astralrecord:$Id and reference $texture."
    }
    $geometryIds = @($geometry.'minecraft:geometry' | ForEach-Object { $_.description.identifier })
    if (!$description.geometry.default -or $description.geometry.default -cnotin $geometryIds) {
        throw "$attachablePath must reference a geometry from $geometryPath."
    }
    $animationIds = $animation.animations.PSObject.Properties.Name
    $animationReferences = $description.animations.PSObject.Properties.Value
    if (!$animationReferences -or ($animationReferences | Where-Object { $_ -cnotin $animationIds })) {
        throw "$attachablePath must reference animations from $animationPath."
    }
    if ($ArmorItem) {
        Confirm-BedrockArmorRenderers $description $Id
    } elseif (@($description.render_controllers).Count -ne 1 -or
        $description.render_controllers[0] -isnot [string] -or
        $description.render_controllers[0] -cne 'controller.render.item_default') {
        throw "$attachablePath must use only the standard item render controller."
    }
    if ($GripStyle) { Confirm-BedrockItemGrip $geometry.'minecraft:geometry' $description $animation.animations $Id $GripStyle }
    return $description
}

function Add-BedrockHeldWeaponEntries {
    param($Entries, $Weapons)

    if (!$Weapons.Count) { return }
    $attachable = Get-PackJson (Join-Path $root 'bedrock-attachable-fallbacks/trident.entity.json')
    $description = $attachable.'minecraft:attachable'.description
    $controllers = [ordered] @{}
    $model = 'variable.astralrecord_held_weapon_model'
    $selected = 'variable.astralrecord_rendered_weapon'
    $property = 'astralrecord:held_weapon_model'
    $preAnimation = @($description.scripts.pre_animation) + @(
        "$model = context.item_slot == 'main_hand' && ((context.owning_entity->query.has_property('$property')) ?? 0.0) ? ((context.owning_entity->query.property('$property')) ?? 0.0) : 0.0;"
        "$selected = 0.0;"
    )
    # Leave the vanilla trident active for zero, unrecognized numbers and other hands.
    $animate = @([ordered] @{ wield = "$selected == 0.0" })
    $render = @([ordered] @{ 'controller.render.item_default' = "$selected == 0.0" })

    foreach ($weapon in $Weapons.GetEnumerator()) {
        $number = $weapon.Key
        $source = $weapon.Value
        $id = $source.identifier.Substring('astralrecord:'.Length)
        $alias = "weapon_$id"
        $enchanted = "enchanted_weapon_$id"
        $controller = "controller.render.astralrecord.held_$id"
        $condition = "$selected == $number"
        $preAnimation += "$selected = $model == $number ? $number : $selected;"

        if (!$source.materials.default -or !$source.materials.enchanted -or !$source.textures.enchanted) {
            throw "Held weapon attachable $id must define its default and enchanted render materials and textures."
        }
        Add-Member -InputObject $description.geometry -NotePropertyName $alias -NotePropertyValue $source.geometry.default
        Add-Member -InputObject $description.textures -NotePropertyName $alias -NotePropertyValue $source.textures.default
        Add-Member -InputObject $description.materials -NotePropertyName $alias -NotePropertyValue $source.materials.default
        Add-Member -InputObject $description.materials -NotePropertyName $enchanted -NotePropertyValue $source.materials.enchanted
        Add-Member -InputObject $description.textures -NotePropertyName $enchanted -NotePropertyValue $source.textures.enchanted
        $controllers.Add($controller, [ordered] @{
            geometry = "geometry.$alias"
            materials = @([ordered] @{ '*' = "variable.is_enchanted ? material.$enchanted : material.$alias" })
            textures = @("texture.$alias", "texture.$enchanted")
        })
        $render += [ordered] @{ $controller = $condition }

        foreach ($line in $source.scripts.pre_animation) {
            # Run only the selected model's assignments, including when several models use the same variable.
            if ($line -cnotmatch '^((?:variable|v)\.[a-z_][a-z0-9_]*)\s*=\s*([^;]+);\s*\z') {
                throw "Invalid pre_animation for $id. Each line must assign one Molang variable."
            }
            $variable = $Matches[1]
            $value = $Matches[2]
            $preAnimation += "$variable = $condition ? ($value) : ($variable ?? 0.0);"
        }

        foreach ($aliasName in @('first_person', 'third_person', 'attack')) {
            $animation = $source.animations.PSObject.Properties[$aliasName]
            if (!$animation) { continue }
            $name = "${alias}_$aliasName"
            Add-Member -InputObject $description.animations -NotePropertyName $name -NotePropertyValue $animation.Value
            foreach ($trigger in $source.scripts.animate) {
                if ($trigger -is [string]) {
                    if ($trigger -ceq $aliasName) {
                        $animate += [ordered] @{ $name = $condition }
                    }
                } else {
                    $predicate = $trigger.PSObject.Properties[$aliasName]
                    if ($predicate) {
                        $animate += [ordered] @{ $name = "$condition && ($($predicate.Value))" }
                    }
                }
            }
        }
    }

    $description.scripts.pre_animation = $preAnimation
    $description.scripts.animate = $animate
    $description.render_controllers = $render
    Add-PackJson $Entries 'attachables/trident.entity.json' $attachable
    Add-PackJson $Entries 'render_controllers/held_weapon.render_controllers.json' ([ordered] @{
        format_version = '1.10'
        render_controllers = $controllers
    })
}

function Add-JavaItemDispatch {
    param($Entries, [string] $Base, $Mappings, [string] $Overlay = '')

    $prefix = if ($Overlay) { "$Overlay/" } else { '' }
    $path = "${prefix}assets/minecraft/items/$Base.json"
    $template = "java-item-fallbacks/$prefix$Base.json"
    $definition = if ($Entries.ContainsKey($path)) {
        # The fishing hook already has a selector for the string component.
        ConvertFrom-Json -InputObject ($utf8.GetString($Entries[$path]))
    } else {
        Get-PackJson (Join-Path $root $template)
    }
    $fallback = $definition.model
    if (!$fallback.type) {
        throw "Missing fallback model for $path."
    }
    $dispatch = [System.Collections.Generic.SortedDictionary[double, object]]::new()
    foreach ($mapping in $Mappings.GetEnumerator()) {
        $number = [int] $mapping.Key
        $dispatch[[double] $number] = [ordered] @{ threshold = $number; model = $mapping.Value }

        # The very next float resets the range, including for non-integral component values.
        $bits = [BitConverter]::ToInt32([BitConverter]::GetBytes([single] $number), 0)
        $next = [double] [BitConverter]::ToSingle([BitConverter]::GetBytes($bits + 1), 0)
        if ($next -ne [Math]::Truncate($next) -or !$Mappings.Contains([string] [int] $next)) {
            # Decimal serialization is stable across PowerShell versions and round-trips to this float.
            $threshold = if ($next -eq [Math]::Truncate($next)) { [int] $next } else { [decimal] $next }
            $dispatch[$next] = [ordered] @{ threshold = $threshold; model = $fallback }
        }
    }
    $definition.model = [ordered] @{
        type = 'minecraft:range_dispatch'
        property = 'minecraft:custom_model_data'
        index = 0
        fallback = $fallback
        entries = @($dispatch.Values)
    }
    [void] $Entries.Remove($path)
    Add-PackJson $Entries $path $definition
}

function Add-ItemModelEntries {
    param($JavaEntries, $BedrockEntries, $SkillIcons)

    # Chest item models render an entity. Extract their front panels as inline item sprites.
    $chestTextures = [ordered]@{ chest='normal'; ender_chest='ender'; copper_chest='copper'
        exposed_copper_chest='copper_exposed'; weathered_copper_chest='copper_weathered'
        oxidized_copper_chest='copper_oxidized' }
    $sources = foreach ($name in $chestTextures.Keys) {
        [ordered]@{ type='minecraft:unstitch'; resource="minecraft:entity/chest/$($chestTextures[$name])"
            divisor_x=64; divisor_y=64; regions=@([ordered]@{ sprite="astralrecord:item/lore/$name"; x=14; y=33; width=14; height=10 }) }
    }
    Add-PackJson $JavaEntries 'assets/minecraft/atlases/items.json' ([ordered]@{ sources=@($sources) })
    $models = Get-ItemModelRegistry
    $armorItems = @{}
    foreach ($armor in (Get-ArmorAssetRegistry)) { $armorItems.Add($armor.id, $armor) }
    $gripTargets = Get-PackJson (Join-Path $root 'item-model-grip-targets.json')
    $bedrockItems = @()
    $heldWeapons = [System.Collections.Generic.SortedDictionary[int, object]]::new()
    $wornHelmetModels = [System.Collections.Generic.List[int]]::new()
    $iconTextures = [ordered] @{}
    $byBase = @{}
    foreach ($item in $models.Values) {
        if (Test-GeneratedItemModel $item) {
            $bedrockItems += Add-GeneratedItemAssets $JavaEntries $BedrockEntries $item $iconTextures $byBase
            continue
        }
        $id = $item.id
        $isArmor = $armorItems.ContainsKey($id)
        $base = $item.base_item.Substring('minecraft:'.Length)
        $isBow = $base -ceq 'bow'
        $isShield = $base -ceq 'shield'
        $isLapisCrossbow = $base -ceq 'crossbow' -and $id -ceq 'lapis_longbow'
        $grip = $item.grip
        if ($isArmor -and !(Test-ItemGripVector $grip)) { throw "Armor $id must declare its held grip point." }
        $gripStyle = if ($isShield) { 'shield' }
            elseif ($item.java_virtual_trident -or $isArmor) { 'weapon' }
            elseif ($grip) { 'utility' }
        # Keep first-person weapon placement separate from tools that share its base material.
        $gripTarget = $gripTargets."astralrecord:$id"
        if (!$gripTarget) { $gripTarget = $gripTargets.($item.base_item) }
        $firstPersonVariants = @()
        if ($isLapisCrossbow) {
            $firstPersonVariants = @("${id}_charging", "${id}_ready")
        }
        Add-JavaItemAssets $JavaEntries $id $isBow $isShield $grip $gripTarget $firstPersonVariants
        $description = Add-BedrockItemAssets $BedrockEntries $id $gripStyle $isArmor
        if ($item.java_virtual_trident) {
            $heldWeapons.Add($item.custom_model_data, $description)
        }
        $iconTextures.Add("astralrecord.$id", [ordered] @{ textures = "textures/items/$id" })
        $bedrockItems += [ordered] @{
            id = $id
            base_item = $item.base_item
            custom_model_data = $item.custom_model_data
            held_weapon = $item.java_virtual_trident
        }

        $rest = New-JavaModelReference "astralrecord:item/custom/$id"
        $model = $rest
        $virtualModel = $rest
        if ($isBow) {
            # Match the vanilla bow's using_item, scale, and draw thresholds.
            $model = [ordered] @{
                type = 'minecraft:condition'
                property = 'minecraft:using_item'
                on_false = $rest
                on_true = [ordered] @{
                    type = 'minecraft:range_dispatch'
                    property = 'minecraft:use_duration'
                    scale = 0.05
                    fallback = New-JavaModelReference "astralrecord:item/custom/${id}_pull_0"
                    entries = @(
                        [ordered] @{ threshold = 0.65; model = New-JavaModelReference "astralrecord:item/custom/${id}_pull_1" }
                        [ordered] @{ threshold = 0.9; model = New-JavaModelReference "astralrecord:item/custom/${id}_pull_2" }
                    )
                }
            }
        } elseif ($isLapisCrossbow) {
            $charging = New-JavaModelReference "astralrecord:item/custom/${id}_charging"
            # Vanilla applies the charged centering offset only to the main hand.
            $firstpersonCases = @(foreach ($hand in @('right', 'left')) {
                $ready = [ordered] @{
                    type = 'minecraft:select'
                    property = 'minecraft:main_hand'
                    cases = @(
                        [ordered] @{
                            when = $hand
                            model = New-JavaModelReference "astralrecord:item/custom/${id}_ready"
                        }
                    )
                    fallback = $rest
                }
                [ordered] @{
                    when = "firstperson_${hand}hand"
                    model = [ordered] @{
                        type = 'minecraft:condition'
                        property = 'minecraft:using_item'
                        on_true = $charging
                        on_false = [ordered] @{
                            type = 'minecraft:select'
                            property = 'minecraft:charge_type'
                            cases = @([ordered] @{ when = @('arrow', 'rocket'); model = $ready })
                            fallback = $rest
                        }
                    }
                }
            })
            $model = New-JavaItemContextSelection $firstpersonCases $rest
        } elseif ($isShield) {
            $model = [ordered] @{
                type = 'minecraft:condition'
                property = 'minecraft:using_item'
                on_false = $rest
                on_true = New-JavaModelReference "astralrecord:item/custom/${id}_blocking"
            }
        }
        $virtualUsePath = "assets/astralrecord/models/item/custom/${id}_virtual_use.json"
        if ($item.java_virtual_trident -and $base -cne 'trident' -and
            (Test-Path -LiteralPath (Join-Path $root $virtualUsePath) -PathType Leaf)) {
            Add-JavaFirstPersonPose $JavaEntries $id $virtualUsePath
            $virtualModel = [ordered] @{
                type = 'minecraft:condition'
                property = 'minecraft:using_item'
                on_false = $rest
                on_true = New-JavaModelReference "astralrecord:item/custom/${id}_virtual_use"
            }
            if ($base.EndsWith('_spear', [StringComparison]::Ordinal)) {
                # Native spear use also needs its own first-person pose.
                $model = $virtualModel
            }
        }
        $displayCases = @()
        if ($item.java_gui_sprite) {
            # Both editions use the same inventory sprite.
            $gui = "${id}_gui"
            $JavaEntries.Add("assets/astralrecord/textures/item/custom/$gui.png", $BedrockEntries["textures/items/$id.png"])
            Add-PackJson $JavaEntries "assets/astralrecord/models/item/custom/$gui.json" ([ordered] @{
                parent = 'minecraft:item/generated'
                textures = [ordered] @{ layer0 = "astralrecord:item/custom/$gui" }
            })
            $guiModel = New-JavaModelReference "astralrecord:item/custom/$gui"
            $displayCases += [ordered] @{ when = 'gui'; model = $guiModel }
        }
        if ($isArmor -and $armorItems[$id].slot -ceq 'HEAD') {
            # A helmet without EQUIPPABLE falls through to the head item renderer.
            $head = [ordered] @{ type = 'minecraft:empty' }
            if ($base -ceq 'leather_helmet') {
                $worn = "${id}_worn"
                Add-JavaItemAssets $JavaEntries $worn $false $false $null $null
                $head = [ordered] @{
                    type = 'minecraft:condition'
                    property = 'minecraft:has_component'
                    component = 'minecraft:equippable'
                    on_true = New-JavaModelReference "astralrecord:item/custom/$worn"
                    on_false = $head
                }
                $wornHelmetModels.Add($item.custom_model_data)
            }
            $displayCases += [ordered] @{ when = 'head'; model = $head }
        }
        if ($displayCases.Count -gt 0) {
            $model = New-JavaItemContextSelection $displayCases $model
            $virtualModel = New-JavaItemContextSelection $displayCases $virtualModel
        }
        if (!$byBase.ContainsKey($base)) {
            $byBase[$base] = [ordered] @{}
        }
        $byBase[$base].Add([string] $item.custom_model_data, $model)
        if ($item.java_virtual_trident -and $base -cne 'trident') {
            if (!$byBase.ContainsKey('trident')) {
                $byBase.trident = [ordered] @{}
            }
            # Action-ring input uses the held weapon and its optional GUI sprite.
            $byBase.trident.Add([string] $item.custom_model_data, $virtualModel)
        }
    }

    $bedrockItems += Add-GuiIconModelEntries $JavaEntries $BedrockEntries $iconTextures $byBase $models
    $bedrockItems += Add-SkillIconModelEntries $JavaEntries $BedrockEntries $iconTextures $byBase $models $SkillIcons
    foreach ($base in $byBase.Keys) {
        Add-JavaItemDispatch $JavaEntries $base $byBase[$base]
        Add-GeneratedItemOverlayDispatch $JavaEntries $base $byBase[$base]
        Add-GuiIconOverlayDispatch $JavaEntries $base $byBase[$base]
    }
    if ($byBase.ContainsKey('trident')) {
        # Format 83 moved the native trident transform from the renderer into the item model.
        Add-JavaItemDispatch $JavaEntries 'trident' $byBase.trident 'transformed_item_models'
    }
    if ($wornHelmetModels.Count -gt 0) {
        $wornHelmetModels.Sort()
        Add-PackJson $JavaEntries 'worn-helmet-models.json' ($wornHelmetModels.ToArray())
    }

    Add-BedrockHeldWeaponEntries $BedrockEntries $heldWeapons
    Add-PackJson $BedrockEntries 'textures/item_texture.json' ([ordered] @{
        resource_pack_name = 'astralrecord'
        texture_name = 'atlas.items'
        texture_data = $iconTextures
    })
    Add-PackJson $BedrockEntries 'astralrecord_item_models.json' ([ordered] @{
        format_version = 1
        items = $bedrockItems
    })
}
