package io.github.maaasu.astralrecordgeyser;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.zip.ZipFile;
import java.util.zip.ZipEntry;
import org.geysermc.geyser.api.pack.PackCodec;
import org.geysermc.geyser.api.pack.ResourcePack;

/** APIで公開されたBedrockパックを検証し、書き換えないファイルとして保存する。 */
record DamagePack(
    String sha256, Path file, ResourcePack pack, boolean damageNumbers, boolean actionRing,
    boolean combatResult, int combatRewardPlaqueVersion, boolean weaponAttack, boolean weaponAttackProjectiles,
    boolean skillEffectsV2, boolean fishingVisuals,
    boolean gameplaySounds, boolean sunbird, boolean sunbirdMotion, boolean selenea, boolean mossZombie, boolean archmagePhoenix,
    boolean nyxeron,
    Set<Integer> heldWeaponModels,
    Set<ItemModel> itemModels, Set<Integer> actionRingSprites, boolean worldDisplay, boolean itemTooltips, boolean skillTooltips,
    String actionRingHudRevision, boolean questHud, boolean receptionDisplay, boolean dungeonReturnPortal,
    boolean stellaSeedPortal, int stellaMapTableVersion, boolean challengeCountdown,
    boolean dungeonClearSound, boolean levelUpSounds, boolean mobOverhead, boolean decimalDamageNumbers
) {
    private static final String ROOT = "../resource-packs/";
    private static final int MAX_MANIFEST_BYTES = 64 * 1024;
    private static final int MAX_PACK_BYTES = 32 * 1024 * 1024;
    private static final List<String> DAMAGE_NUMBER_ENTRIES = List.of(
        "entity/damage_number.entity.json", "animations/damage_number.animation.json",
        "models/entity/damage_number.geo.json", "render_controllers/damage_number.render_controllers.json",
        "textures/entity/damage_number/normal.png", "textures/entity/damage_number/critical.png",
        "textures/entity/damage_number/shield.png", "textures/entity/damage_number/burning.png",
        "textures/entity/damage_number/shocked.png", "textures/entity/damage_number/poison.png",
        "textures/entity/damage_number/condition.png", "textures/entity/damage_number/pet.png"
    );
    private static final List<String> ACTION_RING_ENTRIES = List.of(
        "entity/action_ring.entity.json", "animations/action_ring.animation.json",
        "models/entity/action_ring.geo.json", "render_controllers/action_ring.render_controllers.json",
        "textures/entity/action_ring.png"
    );
    private static final List<String> ACTION_RING_HUD_ENTRIES = List.of(
        "ui/_ui_defs.json", "ui/hud_screen.json", "ui/astralrecord_hud.json", "ui/astralrecord_action_ring.json"
    );
    private static final List<String> ACTION_RING_PANEL_ENTRIES = List.of(
        "entity/action_ring_panel.entity.json", "animations/action_ring_panel.animation.json",
        "animations/action_ring.animation.json", "models/entity/action_ring_panel.geo.json",
        "render_controllers/action_ring_panel.render_controllers.json",
        "textures/entity/action_ring_rim.png", "textures/entity/action_ring_panel.png"
    );
    private static final String PANEL_SPRITES_PREFIX = "textures/entity/action_ring_icons/";
    private static final List<String> COMBAT_RESULT_ENTRIES = List.of(
        "entity/combat_result.entity.json", "animations/combat_result.animation.json",
        "models/entity/combat_result.geo.json", "render_controllers/combat_result.render_controllers.json",
        "textures/entity/combat_result.png"
    );
    private static final List<String> COMBAT_REWARD_PLAQUE_ENTRIES = List.of(
        "entity/combat_reward_plaque.entity.json", "animations/combat_reward_plaque.animation.json",
        "models/entity/combat_reward_plaque.geo.json", "render_controllers/combat_reward_plaque.render_controllers.json",
        "textures/entity/combat_reward_plaque/normal.png", "textures/entity/combat_reward_plaque/rare.png",
        "font/glyph_E7.png"
    );
    private static final List<String> WEAPON_ATTACK_ENTRIES = List.of(
        "entity/weapon_attack.entity.json", "animations/weapon_attack.animation.json",
        "models/entity/weapon_attack.geo.json", "render_controllers/weapon_attack.render_controllers.json",
        "textures/entity/weapon_attack/sword.png", "textures/entity/weapon_attack/hammer.png",
        "textures/entity/weapon_attack/spear.png", "textures/entity/weapon_attack/bow.png",
        "textures/entity/weapon_attack/wand.png", "textures/entity/weapon_attack/staff.png"
    );
    private static final List<String> WEAPON_ATTACK_PROJECTILE_ENTRIES = List.of(
        "textures/entity/weapon_attack/bow_trail.png", "textures/entity/weapon_attack/wand_trail.png",
        "textures/entity/weapon_attack/staff_trail.png", "textures/entity/weapon_attack/bow_impact.png",
        "textures/entity/weapon_attack/wand_impact.png", "textures/entity/weapon_attack/staff_impact.png"
    );
    private static final List<String> SKILL_EFFECT_V2_ENTRIES = List.of(
        "entity/skill_effect.entity.json", "animations/skill_effect.animation.json",
        "models/entity/skill_effect_v2.geo.json", "render_controllers/skill_effect.render_controllers.json",
        "textures/entity/skill_effect.png"
    );
    private static final List<String> FISHING_VISUAL_ENTRIES = List.of(
        "entity/fishing_visual.entity.json", "animations/fishing_visual.animation.json",
        "models/entity/fishing_visual.geo.json", "render_controllers/fishing_visual.render_controllers.json",
        "textures/entity/fishing_visual.png"
    );
    private static final List<String> SUNBIRD_ENTRIES = List.of(
        "entity/sunbird.entity.json", "animations/sunbird.animation.json",
        "models/entity/sunbird.geo.json", "textures/entity/sunbird.png",
        "entity/sunbird_skill.entity.json", "animations/sunbird_skill.animation.json",
        "models/entity/sunbird_skill.geo.json", "render_controllers/sunbird_skill.render_controllers.json",
        "textures/entity/sunbird_skill.png"
    );
    private static final List<String> ARCHMAGE_PHOENIX_ENTRIES = List.of(
        "entity/archmage_phoenix.entity.json", "animations/archmage_phoenix.animation.json",
        "models/entity/archmage_phoenix.geo.json", "textures/entity/archmage_phoenix.png"
    );
    private static final List<String> MOSS_ZOMBIE_ENTRIES = List.of(
        "entity/midgard_moss_zombie.entity.json",
        "animations/midgard_moss_zombie.animation.json",
        "render_controllers/midgard_moss_zombie.render_controllers.json",
        "models/entity/midgard_moss_zombie.geo.json",
        "textures/entity/midgard_moss_zombie.png",
        "entity/midgard_moss_zombie_skill.entity.json",
        "animations/midgard_moss_zombie_skill.animation.json",
        "render_controllers/midgard_moss_zombie_skill.render_controllers.json",
        "models/entity/midgard_moss_zombie_skill.geo.json",
        "textures/entity/midgard_moss_zombie_skill.png"
    );
    private static final List<String> SELENEA_ENTRIES = List.of(
        "entity/selenea.entity.json", "animations/selenea.animation.json",
        "animation_controllers/selenea.animation_controllers.json", "render_controllers/selenea.render_controllers.json",
        "models/entity/selenea.geo.json", "textures/entity/selenea.png",
        "entity/selenea_skill.entity.json", "animations/selenea_skill.animation.json",
        "models/entity/selenea_skill.geo.json", "render_controllers/selenea_skill.render_controllers.json",
        "textures/entity/selenea_skill.png"
    );
    private static final List<String> NYXERON_ENTRIES = List.of(
        "entity/nyxeron.entity.json", "animations/nyxeron.animation.json",
        "animation_controllers/nyxeron.animation_controllers.json", "render_controllers/nyxeron.render_controllers.json",
        "models/entity/nyxeron.geo.json", "textures/entity/nyxeron.png",
        "entity/nyxeron_skill.entity.json", "animations/nyxeron_skill.animation.json",
        "models/entity/nyxeron_skill.geo.json", "render_controllers/nyxeron_skill.render_controllers.json",
        "textures/entity/nyxeron_skill.png", "sounds/sound_definitions.json",
        "sounds/astralrecord/boss/nyxeron/cue_nova.ogg"
    );
    private static final List<String> WORLD_DISPLAY_ENTRIES = List.of(
        "entity/world_display.entity.json", "models/entity/world_display.geo.json",
        "render_controllers/world_display.render_controllers.json",
        "textures/entity/world/waystone_locked.png", "textures/entity/world/waystone_unlocked.png",
        "textures/entity/world/storage.png", "textures/entity/world/blast_furnace.png"
    );

    private static final List<String> RECEPTION_DISPLAY_ENTRIES = List.of(
        "entity/reception_display.entity.json", "animations/reception_display.animation.json",
        "models/entity/reception_display.geo.json", "render_controllers/reception_display.render_controllers.json",
        "textures/entity/world/boss_reception_altar.png", "textures/entity/world/dungeon_reception_gate.png"
    );
    private static final List<String> DUNGEON_RETURN_PORTAL_ENTRIES = List.of(
        "entity/dungeon_return_portal.entity.json", "animations/dungeon_return_portal.animation.json",
        "models/entity/dungeon_return_portal.geo.json",
        "render_controllers/dungeon_return_portal.render_controllers.json",
        "textures/entity/world/dungeon_return_portal.png"
    );
    private static final List<String> STELLA_SEED_PORTAL_ENTRIES = List.of(
        "entity/stella_seed_portal.entity.json", "animations/stella_seed_portal.animation.json",
        "models/entity/stella_seed_portal.geo.json",
        "render_controllers/stella_seed_portal.render_controllers.json",
        "textures/entity/world/stella_seed_portal.png"
    );

    private static final List<String> STELLA_MAP_TABLE_ENTRIES = List.of(
        "entity/stella_map_table.entity.json", "animations/stella_map_table.animation.json",
        "models/entity/stella_map_table.geo.json",
        "render_controllers/stella_map_table.render_controllers.json",
        "textures/entity/world/stella_map_table.png"
    );

    static int readStellaMapTableVersion(ZipFile zip) throws IOException {
        if (!STELLA_MAP_TABLE_ENTRIES.stream().map(zip::getEntry).allMatch(DamagePack::present)) return 0;
        String marker = "stella-map-table-version.txt";
        if (hasVersion(zip, marker, '3')) return 3;
        if (hasVersion(zip, marker, '2')) return 2;
        return hasVersionOne(zip, marker) ? 1 : 0;
    }

    static boolean hasStellaSeedPortalTextures(ZipFile zip) throws IOException {
        if (!STELLA_SEED_PORTAL_ENTRIES.stream().map(zip::getEntry).allMatch(DamagePack::present)) return false;
        try (var stream = zip.getInputStream(zip.getEntry("entity/stella_seed_portal.entity.json"))) {
            byte[] definition = stream.readNBytes(32_769);
            if (definition.length > 32_768) return false;
            var textures = JsonParser.parseString(new String(definition, StandardCharsets.UTF_8)).getAsJsonObject()
                .getAsJsonObject("minecraft:client_entity").getAsJsonObject("description").getAsJsonObject("textures");
            for (int frame = 0; frame < 32; frame++) {
                String suffix = (frame < 10 ? "0" : "") + frame;
                String name = "textures/entity/world/stella_seed_portal_animation/portal_" + suffix;
                if (!textureAlias(textures, "frame_" + suffix, name) || !present(zip.getEntry(name + ".png"))) {
                    return false;
                }
            }
            return true;
        } catch (RuntimeException invalidDefinition) {
            return false;
        }
    }

    static boolean hasDungeonReturnPortalTextures(ZipFile zip) throws IOException {
        if (!DUNGEON_RETURN_PORTAL_ENTRIES.stream().map(zip::getEntry).allMatch(DamagePack::present)) return false;
        try (var stream = zip.getInputStream(zip.getEntry("entity/dungeon_return_portal.entity.json"))) {
            byte[] definition = stream.readNBytes(32_769);
            if (definition.length > 32_768) return false;
            var textures = JsonParser.parseString(new String(definition, StandardCharsets.UTF_8)).getAsJsonObject()
                .getAsJsonObject("minecraft:client_entity").getAsJsonObject("description").getAsJsonObject("textures");
            for (int frame = 0; frame < 32; frame++) {
                String suffix = (frame < 10 ? "0" : "") + frame;
                String name = "textures/entity/world/dungeon_return_portal_animation/portal_" + suffix;
                if (!textureAlias(textures, "frame_" + suffix, name) || !present(zip.getEntry(name + ".png"))) {
                    return false;
                }
            }
            return true;
        } catch (RuntimeException invalidDefinition) {
            return false;
        }
    }

    static boolean hasReceptionDisplayTextures(ZipFile zip) throws IOException {
        if (!RECEPTION_DISPLAY_ENTRIES.stream().map(zip::getEntry).allMatch(DamagePack::present)) return false;
        try (var stream = zip.getInputStream(zip.getEntry("entity/reception_display.entity.json"))) {
            byte[] definition = stream.readNBytes(32_769);
            if (definition.length > 32_768) return false;
            var textures = JsonParser.parseString(new String(definition, StandardCharsets.UTF_8)).getAsJsonObject()
                .getAsJsonObject("minecraft:client_entity").getAsJsonObject("description").getAsJsonObject("textures");
            if (textures.size() == 2) {
                return textureAlias(textures, "style_0", "textures/entity/world/boss_reception_altar")
                    && textureAlias(textures, "style_1", "textures/entity/world/dungeon_reception_gate");
            }
            for (String type : List.of("boss", "dungeon")) {
                for (int frame = 0; frame < 32; frame++) {
                    String suffix = (frame < 10 ? "0" : "") + frame;
                    String name = "textures/entity/world/reception_animation/" + type + "_" + suffix;
                    String alias = (type.equals("boss") ? "sword_frame_" : "frame_") + suffix;
                    if (!textureAlias(textures, alias, name) || !present(zip.getEntry(name + ".png"))) return false;
                }
            }
            return true;
        } catch (RuntimeException invalidDefinition) {
            return false;
        }
    }

    private static boolean textureAlias(com.google.gson.JsonObject textures, String alias, String name) {
        var entry = textures.get(alias);
        return entry != null && entry.isJsonPrimitive() && name.equals(entry.getAsString());
    }

    static DamagePack refresh(HeadApiConfig config, Path directory, DamagePack current)
        throws IOException, InterruptedException {
        try (HttpClient client = HeadApiClient.newClient(config)) {
            byte[] manifest = get(client, config, config.endpoint.resolve(ROOT + "manifest"), "application/json", MAX_MANIFEST_BYTES);
            var bedrock = JsonParser.parseString(new String(manifest, StandardCharsets.UTF_8))
                .getAsJsonObject().getAsJsonObject("bedrock");
            String sha256 = bedrock.get("sha256").getAsString();
            String rawUuid = bedrock.get("uuid").getAsString();
            UUID uuid = UUID.fromString(rawUuid);
            if (!sha256.matches("[0-9a-f]{64}") || !uuid.toString().equalsIgnoreCase(rawUuid)) {
                throw new IOException("Invalid Bedrock pack manifest");
            }
            if (current != null && sha256.equals(current.sha256)) {
                if (!uuid.equals(current.pack.uuid())) throw new IOException("Bedrock pack UUID mismatch");
                return current;
            }

            byte[] bytes = get(client, config, config.endpoint.resolve(ROOT + "bedrock/" + sha256 + ".mcpack"),
                "application/octet-stream", MAX_PACK_BYTES);
            if (!sha256.equals(sha256(bytes))) throw new IOException("Bedrock pack SHA-256 mismatch");
            return load(directory, bytes, sha256, uuid);
        }
    }

    private static DamagePack load(Path directory, byte[] bytes, String sha256, UUID uuid) throws IOException {
        Files.createDirectories(directory);
        Path file = Files.createTempFile(directory, "damage-", ".mcpack");
        boolean keep = false;
        try {
            Files.write(file, bytes);
            boolean damageNumberAssets;
            boolean decimalDamageNumbers;
            boolean actionRing;
            boolean combatResult;
            int combatRewardPlaqueVersion;
            boolean weaponAttack;
            boolean weaponAttackProjectiles;
            boolean skillEffectsV2;
            boolean fishingVisuals;
            boolean gameplaySounds;
            boolean sunbird;
            boolean sunbirdMotion;
            boolean selenea;
            boolean mossZombie;
            boolean archmagePhoenix;
            boolean nyxeron;
            boolean worldDisplay;
            boolean itemTooltips;
            boolean skillTooltips;
            String actionRingHudRevision;
            boolean questHud;
            boolean receptionDisplay;
            boolean dungeonReturnPortal;
            boolean stellaSeedPortal;
            int stellaMapTableVersion;
            boolean challengeCountdown;
            boolean dungeonClearSound;
            boolean mobOverhead;
            boolean levelUpSounds;
            Set<Integer> heldWeaponModels;
            Set<ItemModel> itemModels;
            Set<Integer> actionRingSprites;
            try (ZipFile zip = new ZipFile(file.toFile())) {
                var manifest = zip.getEntry("manifest.json");
                // Geyser reads entries containing manifest.json. Require only the root manifest and bound its size.
                if (manifest == null || manifest.getSize() > MAX_MANIFEST_BYTES
                    || zip.stream().filter(entry -> entry.getName().contains("manifest.json")).count() != 1) {
                    throw new IOException("Invalid Bedrock pack archive manifest");
                }
                try (var input = zip.getInputStream(manifest)) {
                    if (input.readNBytes(MAX_MANIFEST_BYTES + 1).length > MAX_MANIFEST_BYTES) {
                        throw new IOException("Bedrock pack archive manifest is too large");
                    }
                }
                damageNumberAssets = DAMAGE_NUMBER_ENTRIES.stream().map(zip::getEntry)
                    .allMatch(entry -> entry != null && !entry.isDirectory() && entry.getSize() > 0);
                decimalDamageNumbers = hasVersionOne(zip, "damage-number-decimals-version.txt");
                actionRing = ACTION_RING_ENTRIES.stream().allMatch(entry -> zip.getEntry(entry) != null);
                combatResult = COMBAT_RESULT_ENTRIES.stream().map(zip::getEntry)
                    .allMatch(entry -> entry != null && !entry.isDirectory() && entry.getSize() > 0);
                combatRewardPlaqueVersion = readCombatRewardPlaqueVersion(zip);
                weaponAttack = WEAPON_ATTACK_ENTRIES.stream().map(zip::getEntry).allMatch(DamagePack::present);
                weaponAttackProjectiles = weaponAttack && hasVersionOne(zip, "weapon-attack-projectiles-version.txt")
                    && WEAPON_ATTACK_PROJECTILE_ENTRIES.stream().map(zip::getEntry).allMatch(DamagePack::present);
                skillEffectsV2 = hasVersion(zip, "skill-effects-version.txt", '2')
                    && SKILL_EFFECT_V2_ENTRIES.stream().map(zip::getEntry).allMatch(DamagePack::present);
                fishingVisuals = hasVersionOne(zip, "fishing-visuals-version.txt")
                    && FISHING_VISUAL_ENTRIES.stream().map(zip::getEntry).allMatch(DamagePack::present);
                gameplaySounds = hasGameplaySounds(zip);
                challengeCountdown = hasChallengeCountdown(zip);
                dungeonClearSound = hasDungeonClearSound(zip);
                mobOverhead = hasVersionOne(zip, "mob-overhead-version.txt") && present(zip.getEntry("font/glyph_EA.png"));
                levelUpSounds = hasLevelUpSounds(zip);
                sunbird = SUNBIRD_ENTRIES.stream().map(zip::getEntry).allMatch(DamagePack::present);
                sunbirdMotion = sunbird
                    && present(zip.getEntry("animation_controllers/sunbird.animation_controllers.json"))
                    && present(zip.getEntry("render_controllers/sunbird.render_controllers.json"));
                // 2: 攻撃姿勢と技の演出を含む版。1 の旧パックではバニラのゾンビへ戻す。
                mossZombie = hasVersion(zip, "midgard-moss-zombie-presentation-version.txt", '2')
                    && MOSS_ZOMBIE_ENTRIES.stream().map(zip::getEntry).allMatch(DamagePack::present);
                selenea = hasVersionOne(zip, "selenea-presentation-version.txt")
                    && SELENEA_ENTRIES.stream().map(zip::getEntry).allMatch(DamagePack::present);
                archmagePhoenix = hasVersionOne(zip, "archmage-phoenix-presentation-version.txt")
                    && ARCHMAGE_PHOENIX_ENTRIES.stream().map(zip::getEntry).allMatch(DamagePack::present);
                // 互換版2: 弾幕・衝撃環・光刃・星雨の形状、param、専用効果音を含む。
                nyxeron = hasVersion(zip, "nyxeron-presentation-version.txt", '2')
                    && NYXERON_ENTRIES.stream().map(zip::getEntry).allMatch(DamagePack::present);
                worldDisplay = WORLD_DISPLAY_ENTRIES.stream().map(zip::getEntry).allMatch(DamagePack::present);
                itemTooltips = present(zip.getEntry("font/glyph_E6.png"))
                    && present(zip.getEntry("textures/ui/purpleBorder.png"))
                    && hasVersionOne(zip, "item-tooltips-version.txt");
                skillTooltips = itemTooltips && hasVersionOne(zip, "skill-tooltips-version.txt")
                    && present(zip.getEntry("font/glyph_E8.png"))
                    && present(zip.getEntry("font/glyph_E9.png"));
                actionRingHudRevision = readActionRingHudRevision(zip);
                questHud = hasVersion(zip, "quest-tracking-hud-version.txt", '2')
                    && present(zip.getEntry("ui/astralrecord_quest_hud.json"))
                    && present(zip.getEntry("ui/hud_screen.json"))
                    && present(zip.getEntry("ui/_ui_defs.json"))
                    && present(zip.getEntry("textures/ui/astralrecord/quest_hud_frame.png"))
                    && present(zip.getEntry("textures/ui/astralrecord/quest_hud_frame.json"));
                receptionDisplay = hasVersionOne(zip, "reception-display-version.txt")
                    && hasReceptionDisplayTextures(zip);
                dungeonReturnPortal = hasVersionOne(zip, "dungeon-return-portal-version.txt")
                    && hasDungeonReturnPortalTextures(zip);
                stellaSeedPortal = hasVersionOne(zip, "stella-seed-portal-version.txt")
                    && hasStellaSeedPortalTextures(zip);
                stellaMapTableVersion = readStellaMapTableVersion(zip);
                var catalog = ItemModel.read(zip);
                itemModels = catalog.models();
                heldWeaponModels = ItemModel.verifiedHeldWeaponModels(zip, catalog);
                actionRingSprites = readActionRingSprites(zip);
            }
            var pack = ResourcePack.create(PackCodec.path(file));
            if (!uuid.equals(pack.uuid())) throw new IOException("Bedrock pack UUID mismatch");
            var version = pack.manifest().header().version();
            boolean damageNumbers = damageNumberAssets && version != null
                && (version.major() > 1 || (version.major() == 1 && version.minor() >= 1));
            file.toFile().deleteOnExit();
            keep = true;
            return new DamagePack(sha256, file, pack, damageNumbers, actionRing, combatResult, combatRewardPlaqueVersion,
                weaponAttack, weaponAttackProjectiles, skillEffectsV2, fishingVisuals, gameplaySounds, sunbird, sunbirdMotion, selenea, mossZombie,
                archmagePhoenix, nyxeron, heldWeaponModels, itemModels, actionRingSprites, worldDisplay, itemTooltips, skillTooltips, actionRingHudRevision,
                questHud, receptionDisplay, dungeonReturnPortal, stellaSeedPortal, stellaMapTableVersion, challengeCountdown, dungeonClearSound, levelUpSounds, mobOverhead, damageNumbers && decimalDamageNumbers);
        } finally {
            if (!keep) Files.deleteIfExists(file);
        }
    }

    /**
     * @param zip 配布パックのアーカイブ
     * @return 報酬プレートの互換版。マーカーまたは必須素材が揃わない場合は0
     * @throws IOException マーカーを読み取れない場合
     */
    private static int readCombatRewardPlaqueVersion(ZipFile zip) throws IOException {
        if (!COMBAT_REWARD_PLAQUE_ENTRIES.stream().map(zip::getEntry).allMatch(DamagePack::present)) {
            return 0;
        }
        String marker = "combat-reward-plaque-version.txt";
        if (hasVersion(zip, marker, '3')) return 3;
        if (hasVersion(zip, marker, '2')) return 2;
        return hasVersionOne(zip, marker) ? 1 : 0;
    }

    private static String readActionRingHudRevision(ZipFile zip) throws IOException {
        var marker = zip.getEntry("action-ring-hud.sha256");
        if (!present(marker) || marker.getSize() != 64
            || !ACTION_RING_HUD_ENTRIES.stream().map(zip::getEntry).allMatch(DamagePack::present)) {
            return null;
        }
        try (var input = zip.getInputStream(marker)) {
            String revision = new String(input.readNBytes(65), StandardCharsets.US_ASCII);
            return revision.matches("[0-9a-f]{64}") ? revision : null;
        }
    }

    /** 効果音の定義と、ビルド時に記録した対応バージョンを確認します。 */
    private static boolean hasChallengeCountdown(ZipFile zip) throws IOException {
        if (!hasVersionOne(zip, "challenge-countdown-version.txt")
            || !present(zip.getEntry("ui/hud_screen.json")) || !hasGameplaySounds(zip)) return false;
        for (String kind : List.of("boss", "dungeon")) {
            for (int seconds = 0; seconds <= 10; seconds++) {
                if (!present(zip.getEntry("textures/ui/astralrecord/challenge_countdown/" + kind + "_" + seconds + ".png"))) return false;
            }
        }
        for (String cue : List.of("tick", "three", "two", "one", "start")) {
            if (!present(zip.getEntry("sounds/astralrecord/challenge/countdown/" + cue + ".ogg"))) return false;
        }
        return true;
    }

    /** 効果音の定義と対応バージョンを確認します。 */
    private static boolean hasGameplaySounds(ZipFile zip) throws IOException {
        return present(zip.getEntry("sounds/sound_definitions.json"))
            && hasVersionOne(zip, "gameplay-sounds-version.txt");
    }

    /** 専用マーカー、音源、名前空間付きイベントの参照が揃う場合だけ対応扱いにします。 */
    private static boolean hasDungeonClearSound(ZipFile zip) throws IOException {
        return hasPackSounds(zip, "dungeon-clear-sound-version.txt",
            Map.of("astralrecord:dungeon.clear", "sounds/astralrecord/dungeon/clear"));
    }

    /** 全3種類の専用音が定義・同梱されていることを確認します。 */
    private static boolean hasLevelUpSounds(ZipFile zip) throws IOException {
        return hasPackSounds(zip, "level-up-sounds-version.txt", Map.of(
            "astralrecord:level_up.player", "sounds/astralrecord/level_up/player",
            "astralrecord:level_up.reincarnation", "sounds/astralrecord/level_up/reincarnation",
            "astralrecord:level_up.class", "sounds/astralrecord/level_up/class"));
    }

    /** マーカー、音源ファイル、イベントからの参照を確認します。 */
    private static boolean hasPackSounds(ZipFile zip, String marker, Map<String, String> events) throws IOException {
        if (!hasVersionOne(zip, marker)) return false;
        for (String path : events.values()) {
            if (!present(zip.getEntry(path + ".ogg"))) return false;
        }
        var definition = zip.getEntry("sounds/sound_definitions.json");
        if (!present(definition) || definition.getSize() > 256 * 1024) return false;
        try (var input = zip.getInputStream(definition)) {
            byte[] bytes = input.readNBytes(256 * 1024 + 1);
            if (bytes.length > 256 * 1024) return false;
            var root = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
            var definitions = root.getAsJsonObject("sound_definitions");
            if (definitions == null) return false;
            for (var entry : events.entrySet()) {
                var event = definitions.getAsJsonObject(entry.getKey());
                if (event == null || !event.has("sounds") || !event.get("sounds").isJsonArray()) return false;
                boolean referencesSound = false;
                for (var sound : event.getAsJsonArray("sounds")) {
                    if (sound.isJsonPrimitive() && sound.getAsJsonPrimitive().isString()
                        && entry.getValue().equals(sound.getAsString())) {
                        referencesSound = true;
                        break;
                    }
                }
                if (!referencesSound) return false;
            }
            return true;
        } catch (com.google.gson.JsonParseException | IllegalStateException | ClassCastException failure) {
            return false;
        }
    }

    private static boolean hasVersionOne(ZipFile zip, String path) throws IOException {
        return hasVersion(zip, path, '1');
    }

    /** パックの互換版が指定された1バイトと完全に一致することを確認します。 */
    private static boolean hasVersion(ZipFile zip, String path, char expected) throws IOException {
        var version = zip.getEntry(path);
        if (!present(version) || version.getSize() != 1) {
            return false;
        }
        try (var input = zip.getInputStream(version)) {
            return input.read() == expected && input.read() == -1;
        }
    }

    private static Set<Integer> readActionRingSprites(ZipFile zip) {
        if (ACTION_RING_PANEL_ENTRIES.stream().map(zip::getEntry).anyMatch(entry -> !present(entry))) {
            return Set.of();
        }
        Set<Integer> sprites = new HashSet<>();
        for (int id = 1; id <= 254; id++) {
            if (present(zip.getEntry(PANEL_SPRITES_PREFIX + id + ".png"))) {
                sprites.add(id);
            }
        }
        return Set.copyOf(sprites);
    }

    private static boolean present(ZipEntry entry) {
        return entry != null && !entry.isDirectory() && entry.getSize() > 0;
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private static byte[] get(HttpClient client, HeadApiConfig config, URI uri, String accept, int maxBytes)
        throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(config.timeout)
            .header("X-Api-Key", config.apiKey).header("Accept", accept).GET().build();
        var pending = client.sendAsync(request, info -> new BoundedBody(info.statusCode() == 200 ? maxBytes : 0));
        try {
            HttpResponse<byte[]> response = pending.get(config.timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (response.statusCode() != 200) throw new IOException("Pack API returned HTTP " + response.statusCode());
            return response.body();
        } catch (TimeoutException | ExecutionException exception) {
            throw new IOException("Failed to download Bedrock pack API response", exception);
        } finally {
            pending.cancel(true);
        }
    }

    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> body = HttpResponse.BodySubscribers.ofByteArray();
        private int remaining;
        private Flow.Subscription subscription;

        private BoundedBody(int maxBytes) {
            remaining = maxBytes;
        }

        @Override public CompletionStage<byte[]> getBody() {
            return body.getBody();
        }

        @Override public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            body.onSubscribe(subscription);
        }

        @Override public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (buffer.remaining() > remaining) {
                    subscription.cancel();
                    body.onError(new IOException("Bedrock pack API response is too large"));
                    return;
                }
                remaining -= buffer.remaining();
            }
            body.onNext(buffers);
        }

        @Override public void onError(Throwable error) {
            body.onError(error);
        }

        @Override public void onComplete() {
            body.onComplete();
        }
    }
}
