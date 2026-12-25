package dev.astralrecord.server.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.life.fishing.gui.FishingViewCapabilities;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.server.feature.player.setting.PlayerSettingPresentation;
import dev.astralrecord.server.feature.skill.input.ActionRing;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.ChestGuiTitle;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.hud.HudGlyphs;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.resource.ResourcePackStatus;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerResourcePackStatusEvent;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.feature.life.fishing.FishingBedrockReadiness;

public final class ServerResourcePack {
    private static final Duration APPLY_TIMEOUT = Duration.ofSeconds(60);
    private static final Pattern WORN_HELMET_MODEL_ID = Pattern.compile("[1-9][0-9]{0,7}");
    private static final int MAX_CUSTOM_MODEL_DATA = (1 << 24) - 1;
    private static final Tag<Boolean> PACK_APPLIED = Tag.Boolean("astralrecord:server_pack_applied").defaultValue(false);

    private static final Tag<String> APPLIED_SHA1 = Tag.String("astralrecord:server_pack_applied_sha1").defaultValue("");

    public static boolean isApplied(Player player) { return player.getTag(PACK_APPLIED); }

    public String sha1() { return hash; }

    public Set<Integer> wornHelmetModels() { return wornHelmetModels; }

    public void markApplied(Player player, boolean success) {
        player.setTag(PACK_APPLIED, success);
        player.setTag(APPLIED_SHA1, success ? hash : "");
        PlayerSettingPresentation.wornHelmetModels(player, success ? wornHelmetModels : Set.of());
        ChestGuiTitle.applied(player, success && guiTheme, success && guiTheme && orbRemotePanel,
                success && guiTheme && statusSheetPanel, success && guiTheme && equipmentPanel,
                success && guiTheme && skillAndBestiaryPanels, success && guiTheme && menuLayoutPanels);
    }

    /** 専用スキル演出は、この接続が対応版を適用済みの場合だけ選ぶ。 */
    public static boolean javaSkillEffectsReady(Player player, Features features) {
        return !BedrockInventoryBridge.isBedrock(player) && !features.skillEffectsSha1().isEmpty()
                && features.skillEffectsSha1().equalsIgnoreCase(player.getTag(APPLIED_SHA1));
    }

    public static boolean javaSkillTooltipsReady(Player player, Features features) {
        return javaPackApplied(player, features.skillTooltipsSha1());
    }

    public static boolean javaCampfireRecoveryReady(Player player, Features features) {
        return !BedrockInventoryBridge.isBedrock(player) && !features.campfireRecoverySha1().isEmpty()
                && features.campfireRecoverySha1().equalsIgnoreCase(player.getTag(APPLIED_SHA1));
    }

    public static boolean javaMobOverheadReady(Player player, Features features) {
        return !BedrockInventoryBridge.isBedrock(player) && !features.mobOverheadSha1().isEmpty()
                && features.mobOverheadSha1().equalsIgnoreCase(player.getTag(APPLIED_SHA1));
    }

    /** 細いゲージ・詠唱警告・地面の攻撃予告は、名札の専用字形と同じ配布物にだけ含まれる。 */
    public static boolean javaMobCombatCuesReady(Player player, Features features) {
        return javaMobOverheadReady(player, features) && !features.mobCombatCuesSha1().isEmpty()
                && features.mobCombatCuesSha1().equalsIgnoreCase(player.getTag(APPLIED_SHA1));
    }

    /** 隙間なしリング・扇形・3D立体当たり判定モデルを含む v3 予告パック適用済み接続。 */
    public static boolean javaMobCombatCuesV3Ready(Player player, Features features) {
        return javaMobCombatCuesReady(player, features) && !features.mobCombatCuesV3Sha1().isEmpty()
                && features.mobCombatCuesV3Sha1().equalsIgnoreCase(player.getTag(APPLIED_SHA1));
    }

    /** アクションリング・詠唱時間・発動スキル名の透明度シェーダー適用済み接続。 */
    public static boolean javaHudOpacityReady(Player player, Features features) {
        return javaPackApplied(player, features.hudOpacitySha1());
    }

    /** アクションリングCT中央表示シェーダー（actionRingCooldownHud v3）適用済み接続。 */
    public static boolean javaActionRingCooldownCenterReady(Player player, Features features) {
        return javaPackApplied(player, features.actionRingCooldownCenterSha1());
    }

    public static boolean javaReceptionDisplayReady(Player player, Features features) {
        return !BedrockInventoryBridge.isBedrock(player) && !features.receptionDisplaySha1().isEmpty()
                && features.receptionDisplaySha1().equalsIgnoreCase(player.getTag(APPLIED_SHA1));
    }

    public FishingViewCapabilities fishingCapabilities(Player player, Features features) {
        return fishingCapabilities(player, features, null);
    }

    public FishingViewCapabilities fishingCapabilities(Player player, Features features, FishingBedrockReadiness bedrock) {
        var baseline = FishingViewCapabilities.fallback(player);
        if (baseline.client() != FishingViewCapabilities.Client.JAVA)
            return bedrock == null ? baseline : bedrock.capabilities(player);
        boolean loaded = hash.equalsIgnoreCase(player.getTag(APPLIED_SHA1));
        boolean rodTip = loaded && hash.equalsIgnoreCase(features.fishingRodTipSha1());
        return new FishingViewCapabilities(baseline.client(),rodTip,false,loaded && guiSounds);
    }

    /** 挑戦開始パネルは、同じ配布物を適用した Java 版の接続だけに出す。 */
    public static boolean javaChallengePanelReady(Player player, Features features) {
        return !BedrockInventoryBridge.isBedrock(player) && !features.challengePanelSha1().isEmpty()
                && features.challengePanelSha1().equalsIgnoreCase(player.getTag(APPLIED_SHA1));
    }

    public static boolean javaCombatRewardPlaqueReady(Player player, Features features) {
        return javaPackApplied(player, features.combatRewardPlaqueSha1());
    }

    public static boolean javaDungeonClearSoundReady(Player player, Features features) {
        return javaPackApplied(player, features.dungeonClearSoundSha1());
    }

    public static boolean levelUpSoundsApplied(Player player, Features features) {
        return javaPackApplied(player, features.levelUpSoundsSha1());
    }

    public static boolean javaSkillSoundsReady(Player player, Features features) {
        return javaPackApplied(player, features.skillSoundsSha1());
    }

    public static boolean javaAdventurerSkillSoundsReady(Player player, Features features) {
        return javaPackApplied(player, features.adventurerSkillSoundsSha1());
    }

    public static boolean javaSkillVisualsReady(Player player, Features features) {
        return javaPackApplied(player, features.skillVisualsSha1());
    }

    public static boolean javaAdventurerSkillVisualsReady(Player player, Features features) {
        return javaPackApplied(player, features.adventurerSkillVisualsSha1());
    }

    public static boolean javaHotbarEmptySlotReady(Player player, Features features) {
        return javaPackApplied(player, features.hotbarEmptySlotSha1());
    }

    public static boolean javaDungeonReturnPortalReady(Player player, Features features) {
        return javaPackApplied(player, features.dungeonReturnPortalSha1());
    }

    public static boolean javaStellaSeedPortalReady(Player player, Features features) {
        return javaPackApplied(player, features.stellaSeedPortalSha1());
    }

    public static boolean javaStellaMapTableReady(Player player, Features features) {
        return javaPackApplied(player, features.stellaMapTableSha1());
    }

    public static boolean javaGatheringPresentationReady(Player player, Features features) {
        return javaPackApplied(player, features.gatheringPresentationSha1());
    }

    public static boolean javaSkillCastHudReady(Player player, Features features) {
        return javaPackApplied(player, features.skillCastHudSha1());
    }

    private static boolean javaPackApplied(Player player, String requiredSha1) {
        return !requiredSha1.isEmpty() && !BedrockInventoryBridge.isBedrock(player) && isApplied(player)
                && requiredSha1.equalsIgnoreCase(player.getTag(APPLIED_SHA1));
    }

    public record Features(boolean actionRing, boolean actionRingLabel, boolean actionRingVfx, boolean questTracking,
                    int locationHudVersion,
                    boolean profile, boolean wideCombatMeter, boolean dodgeChargesHud, boolean actionRingCooldown,
                    boolean challengeCountdown, boolean sunbirdPresentation, boolean morgrasPresentation,
                    boolean seleneaPresentation, String fishingRodTipSha1, String skillEffectsSha1,
                    String dungeonClearSoundSha1, String campfireRecoverySha1, String levelUpSoundsSha1,
                    String skillSoundsSha1, String adventurerSkillSoundsSha1, String skillVisualsSha1,
                    String adventurerSkillVisualsSha1, String mobOverheadSha1, String receptionDisplaySha1,
                    String challengePanelSha1, String combatRewardPlaqueSha1, String skillTooltipsSha1,
                    String mobCombatCuesSha1, String mobCombatCuesV3Sha1, String hotbarEmptySlotSha1,
                    String dungeonReturnPortalSha1, String stellaSeedPortalSha1, String skillCastHudSha1,
                    String hudOpacitySha1, String orbRemotePanelSha1, String statusSheetPanelSha1,
                    String stellaMapTableSha1, String gatheringPresentationSha1, String equipmentPanelSha1,
                    String skillAndBestiaryPanelsSha1, String menuLayoutPanelsSha1,
                    String wornHelmetModelsSha1, Set<Integer> wornHelmetModels,
                    String actionRingCooldownCenterSha1) {
        public Features {
            wornHelmetModelsSha1 = wornHelmetModelsSha1 == null ? "" : wornHelmetModelsSha1;
            wornHelmetModels = wornHelmetModels == null ? Set.of() : Set.copyOf(wornHelmetModels);
            actionRingCooldownCenterSha1 = actionRingCooldownCenterSha1 == null ? "" : actionRingCooldownCenterSha1;
        }
        public Features(boolean actionRing, boolean actionRingLabel, boolean actionRingVfx, boolean questTracking,
                 int locationHudVersion, boolean profile, boolean wideCombatMeter, boolean dodgeChargesHud,
                 boolean actionRingCooldown, boolean challengeCountdown, boolean sunbirdPresentation,
                 boolean morgrasPresentation, boolean seleneaPresentation, String fishingRodTipSha1,
                 String skillEffectsSha1, String dungeonClearSoundSha1, String campfireRecoverySha1,
                 String levelUpSoundsSha1, String skillSoundsSha1, String adventurerSkillSoundsSha1,
                 String skillVisualsSha1, String adventurerSkillVisualsSha1, String mobOverheadSha1,
                 String receptionDisplaySha1, String challengePanelSha1, String combatRewardPlaqueSha1,
                 String skillTooltipsSha1, String mobCombatCuesSha1, String mobCombatCuesV3Sha1,
                 String hotbarEmptySlotSha1, String dungeonReturnPortalSha1, String stellaSeedPortalSha1,
                 String skillCastHudSha1, String hudOpacitySha1, String orbRemotePanelSha1,
                 String statusSheetPanelSha1, String stellaMapTableSha1, String gatheringPresentationSha1,
                 String equipmentPanelSha1, String skillAndBestiaryPanelsSha1, String menuLayoutPanelsSha1,
                 String wornHelmetModelsSha1, Set<Integer> wornHelmetModels) {
            this(actionRing, actionRingLabel, actionRingVfx, questTracking, locationHudVersion, profile,
                    wideCombatMeter, dodgeChargesHud, actionRingCooldown, challengeCountdown, sunbirdPresentation,
                    morgrasPresentation, seleneaPresentation, fishingRodTipSha1, skillEffectsSha1,
                    dungeonClearSoundSha1, campfireRecoverySha1, levelUpSoundsSha1, skillSoundsSha1,
                    adventurerSkillSoundsSha1, skillVisualsSha1, adventurerSkillVisualsSha1, mobOverheadSha1,
                    receptionDisplaySha1, challengePanelSha1, combatRewardPlaqueSha1, skillTooltipsSha1,
                    mobCombatCuesSha1, mobCombatCuesV3Sha1, hotbarEmptySlotSha1, dungeonReturnPortalSha1,
                    stellaSeedPortalSha1, skillCastHudSha1, hudOpacitySha1, orbRemotePanelSha1,
                    statusSheetPanelSha1, stellaMapTableSha1, gatheringPresentationSha1, equipmentPanelSha1,
                    skillAndBestiaryPanelsSha1, menuLayoutPanelsSha1, wornHelmetModelsSha1, wornHelmetModels, "");
        }
        public Features(boolean actionRing, boolean actionRingLabel, boolean actionRingVfx, boolean questTracking,
                 int locationHudVersion, boolean profile, boolean wideCombatMeter, boolean dodgeChargesHud,
                 boolean actionRingCooldown, boolean challengeCountdown, boolean sunbirdPresentation,
                 boolean morgrasPresentation, boolean seleneaPresentation, String fishingRodTipSha1,
                 String skillEffectsSha1, String dungeonClearSoundSha1, String campfireRecoverySha1,
                 String levelUpSoundsSha1, String skillSoundsSha1, String adventurerSkillSoundsSha1,
                 String skillVisualsSha1, String adventurerSkillVisualsSha1, String mobOverheadSha1,
                 String receptionDisplaySha1, String challengePanelSha1, String combatRewardPlaqueSha1,
                 String skillTooltipsSha1, String mobCombatCuesSha1, String mobCombatCuesV3Sha1,
                 String hotbarEmptySlotSha1, String dungeonReturnPortalSha1, String stellaSeedPortalSha1,
                 String skillCastHudSha1, String hudOpacitySha1, String orbRemotePanelSha1,
                 String statusSheetPanelSha1, String stellaMapTableSha1, String gatheringPresentationSha1,
                 String equipmentPanelSha1, String skillAndBestiaryPanelsSha1, String menuLayoutPanelsSha1) {
            this(actionRing, actionRingLabel, actionRingVfx, questTracking, locationHudVersion, profile,
                    wideCombatMeter, dodgeChargesHud, actionRingCooldown, challengeCountdown, sunbirdPresentation,
                    morgrasPresentation, seleneaPresentation, fishingRodTipSha1, skillEffectsSha1,
                    dungeonClearSoundSha1, campfireRecoverySha1, levelUpSoundsSha1, skillSoundsSha1,
                    adventurerSkillSoundsSha1, skillVisualsSha1, adventurerSkillVisualsSha1, mobOverheadSha1,
                    receptionDisplaySha1, challengePanelSha1, combatRewardPlaqueSha1, skillTooltipsSha1,
                    mobCombatCuesSha1, mobCombatCuesV3Sha1, hotbarEmptySlotSha1, dungeonReturnPortalSha1,
                    stellaSeedPortalSha1, skillCastHudSha1, hudOpacitySha1, orbRemotePanelSha1,
                    statusSheetPanelSha1, stellaMapTableSha1, gatheringPresentationSha1, equipmentPanelSha1,
                    skillAndBestiaryPanelsSha1, menuLayoutPanelsSha1, "", Set.of());
        }
        public Features(boolean actionRing, boolean actionRingLabel, boolean actionRingVfx, boolean questTracking,
                 int locationHudVersion, boolean profile, boolean wideCombatMeter, boolean dodgeChargesHud,
                 boolean actionRingCooldown, boolean challengeCountdown, boolean sunbirdPresentation,
                 boolean morgrasPresentation, boolean seleneaPresentation, String fishingRodTipSha1,
                 String skillEffectsSha1, String dungeonClearSoundSha1, String campfireRecoverySha1,
                 String levelUpSoundsSha1, String skillSoundsSha1, String adventurerSkillSoundsSha1,
                 String skillVisualsSha1, String adventurerSkillVisualsSha1, String mobOverheadSha1,
                 String receptionDisplaySha1, String challengePanelSha1, String combatRewardPlaqueSha1,
                 String skillTooltipsSha1, String mobCombatCuesSha1, String mobCombatCuesV3Sha1,
                 String hotbarEmptySlotSha1, String dungeonReturnPortalSha1, String stellaSeedPortalSha1,
                 String skillCastHudSha1, String hudOpacitySha1, String orbRemotePanelSha1,
                 String statusSheetPanelSha1, String stellaMapTableSha1, String gatheringPresentationSha1,
                 String equipmentPanelSha1, String skillAndBestiaryPanelsSha1) {
            this(actionRing, actionRingLabel, actionRingVfx, questTracking, locationHudVersion, profile,
                    wideCombatMeter, dodgeChargesHud, actionRingCooldown, challengeCountdown, sunbirdPresentation,
                    morgrasPresentation, seleneaPresentation, fishingRodTipSha1, skillEffectsSha1,
                    dungeonClearSoundSha1, campfireRecoverySha1, levelUpSoundsSha1, skillSoundsSha1,
                    adventurerSkillSoundsSha1, skillVisualsSha1, adventurerSkillVisualsSha1, mobOverheadSha1,
                    receptionDisplaySha1, challengePanelSha1, combatRewardPlaqueSha1, skillTooltipsSha1,
                    mobCombatCuesSha1, mobCombatCuesV3Sha1, hotbarEmptySlotSha1, dungeonReturnPortalSha1,
                    stellaSeedPortalSha1, skillCastHudSha1, hudOpacitySha1, orbRemotePanelSha1,
                    statusSheetPanelSha1, stellaMapTableSha1, gatheringPresentationSha1, equipmentPanelSha1,
                    skillAndBestiaryPanelsSha1, "");
        }
        public Features(boolean actionRing, boolean actionRingLabel, boolean actionRingVfx, boolean questTracking,
                 int locationHudVersion, boolean profile, boolean wideCombatMeter, boolean dodgeChargesHud,
                 boolean actionRingCooldown, boolean challengeCountdown, boolean sunbirdPresentation,
                 boolean morgrasPresentation, boolean seleneaPresentation, String fishingRodTipSha1,
                 String skillEffectsSha1, String dungeonClearSoundSha1, String campfireRecoverySha1,
                 String levelUpSoundsSha1, String skillSoundsSha1, String adventurerSkillSoundsSha1,
                 String skillVisualsSha1, String adventurerSkillVisualsSha1, String mobOverheadSha1,
                 String receptionDisplaySha1, String challengePanelSha1, String combatRewardPlaqueSha1,
                 String skillTooltipsSha1, String mobCombatCuesSha1, String mobCombatCuesV3Sha1,
                 String hotbarEmptySlotSha1, String dungeonReturnPortalSha1, String stellaSeedPortalSha1,
                 String skillCastHudSha1, String hudOpacitySha1, String orbRemotePanelSha1,
                 String statusSheetPanelSha1, String stellaMapTableSha1, String gatheringPresentationSha1) {
            this(actionRing, actionRingLabel, actionRingVfx, questTracking, locationHudVersion, profile,
                    wideCombatMeter, dodgeChargesHud, actionRingCooldown, challengeCountdown, sunbirdPresentation,
                    morgrasPresentation, seleneaPresentation, fishingRodTipSha1, skillEffectsSha1,
                    dungeonClearSoundSha1, campfireRecoverySha1, levelUpSoundsSha1, skillSoundsSha1,
                    adventurerSkillSoundsSha1, skillVisualsSha1, adventurerSkillVisualsSha1, mobOverheadSha1,
                    receptionDisplaySha1, challengePanelSha1, combatRewardPlaqueSha1, skillTooltipsSha1,
                    mobCombatCuesSha1, mobCombatCuesV3Sha1, hotbarEmptySlotSha1, dungeonReturnPortalSha1,
                    stellaSeedPortalSha1, skillCastHudSha1, hudOpacitySha1, orbRemotePanelSha1,
                    statusSheetPanelSha1, stellaMapTableSha1, gatheringPresentationSha1, "", "");
        }
        public Features(boolean actionRing, boolean actionRingLabel, boolean actionRingVfx, boolean questTracking,
                 int locationHudVersion, boolean profile, boolean wideCombatMeter, boolean dodgeChargesHud,
                 boolean actionRingCooldown, boolean challengeCountdown, boolean sunbirdPresentation,
                 boolean morgrasPresentation, boolean seleneaPresentation, String fishingRodTipSha1,
                 String skillEffectsSha1, String dungeonClearSoundSha1, String campfireRecoverySha1,
                 String levelUpSoundsSha1, String skillSoundsSha1, String adventurerSkillSoundsSha1,
                 String skillVisualsSha1, String adventurerSkillVisualsSha1, String mobOverheadSha1,
                 String receptionDisplaySha1, String challengePanelSha1, String combatRewardPlaqueSha1,
                 String skillTooltipsSha1, String mobCombatCuesSha1, String mobCombatCuesV3Sha1,
                 String hotbarEmptySlotSha1, String dungeonReturnPortalSha1, String stellaSeedPortalSha1,
                 String skillCastHudSha1, String hudOpacitySha1, String orbRemotePanelSha1,
                 String statusSheetPanelSha1, String stellaMapTableSha1) {
            this(actionRing, actionRingLabel, actionRingVfx, questTracking, locationHudVersion, profile,
                    wideCombatMeter, dodgeChargesHud, actionRingCooldown, challengeCountdown, sunbirdPresentation,
                    morgrasPresentation, seleneaPresentation, fishingRodTipSha1, skillEffectsSha1,
                    dungeonClearSoundSha1, campfireRecoverySha1, levelUpSoundsSha1, skillSoundsSha1,
                    adventurerSkillSoundsSha1, skillVisualsSha1, adventurerSkillVisualsSha1, mobOverheadSha1,
                    receptionDisplaySha1, challengePanelSha1, combatRewardPlaqueSha1, skillTooltipsSha1,
                    mobCombatCuesSha1, mobCombatCuesV3Sha1, hotbarEmptySlotSha1, dungeonReturnPortalSha1,
                    stellaSeedPortalSha1, skillCastHudSha1, hudOpacitySha1, orbRemotePanelSha1,
                    statusSheetPanelSha1, stellaMapTableSha1, "");
        }
        public Features(boolean actionRing, boolean actionRingLabel, boolean actionRingVfx, boolean questTracking,
                 int locationHudVersion, boolean profile, boolean wideCombatMeter, boolean dodgeChargesHud,
                 boolean actionRingCooldown, boolean challengeCountdown, boolean sunbirdPresentation,
                 boolean morgrasPresentation, boolean seleneaPresentation, String fishingRodTipSha1,
                 String skillEffectsSha1, String dungeonClearSoundSha1, String campfireRecoverySha1,
                 String levelUpSoundsSha1, String skillSoundsSha1, String adventurerSkillSoundsSha1,
                 String skillVisualsSha1, String adventurerSkillVisualsSha1, String mobOverheadSha1,
                 String receptionDisplaySha1, String challengePanelSha1, String combatRewardPlaqueSha1,
                 String skillTooltipsSha1, String mobCombatCuesSha1, String mobCombatCuesV3Sha1,
                 String hotbarEmptySlotSha1, String dungeonReturnPortalSha1, String stellaSeedPortalSha1,
                 String skillCastHudSha1, String hudOpacitySha1, String orbRemotePanelSha1, String statusSheetPanelSha1) {
            this(actionRing, actionRingLabel, actionRingVfx, questTracking, locationHudVersion, profile,
                    wideCombatMeter, dodgeChargesHud, actionRingCooldown, challengeCountdown, sunbirdPresentation,
                    morgrasPresentation, seleneaPresentation, fishingRodTipSha1, skillEffectsSha1,
                    dungeonClearSoundSha1, campfireRecoverySha1, levelUpSoundsSha1, skillSoundsSha1,
                    adventurerSkillSoundsSha1, skillVisualsSha1, adventurerSkillVisualsSha1, mobOverheadSha1,
                    receptionDisplaySha1, challengePanelSha1, combatRewardPlaqueSha1, skillTooltipsSha1,
                    mobCombatCuesSha1, mobCombatCuesV3Sha1, hotbarEmptySlotSha1, dungeonReturnPortalSha1,
                    stellaSeedPortalSha1, skillCastHudSha1, hudOpacitySha1, orbRemotePanelSha1, statusSheetPanelSha1, "");
        }
        public Features(boolean actionRing, boolean actionRingLabel, boolean actionRingVfx, boolean questTracking,
                 int locationHudVersion, boolean profile, boolean wideCombatMeter, boolean dodgeChargesHud,
                 boolean actionRingCooldown, boolean challengeCountdown, boolean sunbirdPresentation,
                 boolean morgrasPresentation, boolean seleneaPresentation, String fishingRodTipSha1,
                 String skillEffectsSha1, String dungeonClearSoundSha1, String campfireRecoverySha1,
                 String levelUpSoundsSha1, String skillSoundsSha1, String adventurerSkillSoundsSha1,
                 String skillVisualsSha1, String adventurerSkillVisualsSha1, String mobOverheadSha1,
                 String receptionDisplaySha1, String challengePanelSha1, String combatRewardPlaqueSha1,
                 String skillTooltipsSha1, String mobCombatCuesSha1, String mobCombatCuesV3Sha1,
                 String hotbarEmptySlotSha1, String dungeonReturnPortalSha1, String stellaSeedPortalSha1,
                 String skillCastHudSha1, String hudOpacitySha1, String orbRemotePanelSha1) {
            this(actionRing, actionRingLabel, actionRingVfx, questTracking, locationHudVersion, profile,
                    wideCombatMeter, dodgeChargesHud, actionRingCooldown, challengeCountdown, sunbirdPresentation,
                    morgrasPresentation, seleneaPresentation, fishingRodTipSha1, skillEffectsSha1,
                    dungeonClearSoundSha1, campfireRecoverySha1, levelUpSoundsSha1, skillSoundsSha1,
                    adventurerSkillSoundsSha1, skillVisualsSha1, adventurerSkillVisualsSha1, mobOverheadSha1,
                    receptionDisplaySha1, challengePanelSha1, combatRewardPlaqueSha1, skillTooltipsSha1,
                    mobCombatCuesSha1, mobCombatCuesV3Sha1, hotbarEmptySlotSha1, dungeonReturnPortalSha1,
                    stellaSeedPortalSha1, skillCastHudSha1, hudOpacitySha1, orbRemotePanelSha1, "");
        }
        public Features(boolean actionRing, boolean actionRingLabel, boolean actionRingVfx, boolean questTracking,
                 int locationHudVersion, boolean profile, boolean wideCombatMeter, boolean dodgeChargesHud,
                 boolean actionRingCooldown, boolean challengeCountdown, boolean sunbirdPresentation,
                 boolean morgrasPresentation, boolean seleneaPresentation, String fishingRodTipSha1,
                 String skillEffectsSha1, String dungeonClearSoundSha1, String campfireRecoverySha1,
                 String levelUpSoundsSha1, String skillSoundsSha1, String adventurerSkillSoundsSha1,
                 String skillVisualsSha1, String adventurerSkillVisualsSha1, String mobOverheadSha1,
                 String receptionDisplaySha1, String challengePanelSha1, String combatRewardPlaqueSha1,
                 String skillTooltipsSha1, String mobCombatCuesSha1, String mobCombatCuesV3Sha1,
                 String hotbarEmptySlotSha1, String dungeonReturnPortalSha1, String stellaSeedPortalSha1,
                 String skillCastHudSha1, String hudOpacitySha1) {
            this(actionRing, actionRingLabel, actionRingVfx, questTracking, locationHudVersion, profile,
                    wideCombatMeter, dodgeChargesHud, actionRingCooldown, challengeCountdown, sunbirdPresentation,
                    morgrasPresentation, seleneaPresentation, fishingRodTipSha1, skillEffectsSha1,
                    dungeonClearSoundSha1, campfireRecoverySha1, levelUpSoundsSha1, skillSoundsSha1,
                    adventurerSkillSoundsSha1, skillVisualsSha1, adventurerSkillVisualsSha1, mobOverheadSha1,
                    receptionDisplaySha1, challengePanelSha1, combatRewardPlaqueSha1, skillTooltipsSha1,
                    mobCombatCuesSha1, mobCombatCuesV3Sha1, hotbarEmptySlotSha1, dungeonReturnPortalSha1,
                    stellaSeedPortalSha1, skillCastHudSha1, hudOpacitySha1, "", "");
        }
        public Features(boolean actionRing, boolean actionRingLabel, boolean questTracking, int locationHudVersion,
                 boolean profile, boolean wideCombatMeter, boolean dodgeChargesHud, boolean actionRingCooldown,
                 boolean challengeCountdown, boolean sunbirdPresentation, boolean morgrasPresentation,
                 boolean seleneaPresentation, String fishingRodTipSha1, String skillEffectsSha1,
                 String dungeonClearSoundSha1, String campfireRecoverySha1, String levelUpSoundsSha1,
                 String mobOverheadSha1, String receptionDisplaySha1, String challengePanelSha1,
                 String combatRewardPlaqueSha1, String skillTooltipsSha1, String mobCombatCuesSha1) {
            this(actionRing, actionRingLabel, false, questTracking, locationHudVersion, profile, wideCombatMeter,
                    dodgeChargesHud, actionRingCooldown, challengeCountdown, sunbirdPresentation, morgrasPresentation,
                    seleneaPresentation, fishingRodTipSha1, skillEffectsSha1, dungeonClearSoundSha1, campfireRecoverySha1,
                    levelUpSoundsSha1, "", "", "", "", mobOverheadSha1, receptionDisplaySha1, challengePanelSha1,
                    combatRewardPlaqueSha1, skillTooltipsSha1, mobCombatCuesSha1, "", "", "", "", "", "", "", "");
        }
        public Features(boolean actionRing, boolean actionRingLabel, boolean questTracking, int locationHudVersion,
                 boolean profile, boolean wideCombatMeter, boolean dodgeChargesHud, boolean actionRingCooldown) {
            this(actionRing, actionRingLabel, false, questTracking, locationHudVersion, profile, wideCombatMeter,
                    dodgeChargesHud, actionRingCooldown, false, false, false, false,
                    "", "", "", "", "", "", "", "", "", "", "", "", "", "", "", "", "", "", "", "", "", "", "");
        }
        public Features(boolean actionRing, boolean actionRingLabel, boolean questTracking, int locationHudVersion,
                 boolean profile, boolean wideCombatMeter) {
            this(actionRing, actionRingLabel, questTracking, locationHudVersion, profile, wideCombatMeter, false, false);
        }
        public static final Features NONE = new Features(false, false, false, 0, false, false);
    }

    private final URI url;
    private final String hash;
    private final boolean force;
    private final boolean guiTheme;
    private final boolean guiSounds;
    private final boolean orbRemotePanel;
    private final boolean statusSheetPanel;
    private final boolean equipmentPanel;
    private final boolean skillAndBestiaryPanels;
    private final boolean menuLayoutPanels;
    private final Set<Integer> wornHelmetModels;

    public ServerResourcePack(JsonObject pack) throws IOException {
        this(pack, null);
    }

    public ServerResourcePack(JsonObject pack, Features features) throws IOException {
        URI uri = URI.create(pack.get("url").getAsString());
        String sha1 = pack.get("sha1").getAsString();
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || uri.getHost() == null
                || !sha1.matches("[0-9a-fA-F]{40}")) {
            throw new IOException("リソースパックの配信設定が不正です。");
        }
        url = uri;
        hash = sha1;
        force = pack.has("force") && pack.get("force").getAsBoolean();
        guiTheme = !pack.has("gui_theme") || pack.get("gui_theme").getAsBoolean();
        guiSounds = pack.has("gameplay_sounds") && pack.get("gameplay_sounds").getAsBoolean();
        orbRemotePanel = features != null
                ? sha1.equalsIgnoreCase(features.orbRemotePanelSha1())
                : pack.get("published_features") instanceof JsonObject published
                        && sha1.equalsIgnoreCase(property(published, "sha1"))
                        && "1".equals(property(published, "orbRemotePanel"));
        statusSheetPanel = features != null
                ? sha1.equalsIgnoreCase(features.statusSheetPanelSha1())
                : pack.get("published_features") instanceof JsonObject published
                        && sha1.equalsIgnoreCase(property(published, "sha1"))
                        && "1".equals(property(published, "statusSheetPanel"));
        equipmentPanel = features != null
                ? sha1.equalsIgnoreCase(features.equipmentPanelSha1())
                : pack.get("published_features") instanceof JsonObject published
                        && sha1.equalsIgnoreCase(property(published, "sha1"))
                        && "1".equals(property(published, "equipmentPanel"));
        skillAndBestiaryPanels = features != null
                ? sha1.equalsIgnoreCase(features.skillAndBestiaryPanelsSha1())
                : pack.get("published_features") instanceof JsonObject published
                        && sha1.equalsIgnoreCase(property(published, "sha1"))
                        && "1".equals(property(published, "skillAndBestiaryPanels"));
        menuLayoutPanels = features != null
                ? sha1.equalsIgnoreCase(features.menuLayoutPanelsSha1())
                : pack.get("published_features") instanceof JsonObject published
                        && sha1.equalsIgnoreCase(property(published, "sha1"))
                        && "1".equals(property(published, "menuLayoutPanels"));
        wornHelmetModels = features != null
                ? (sha1.equalsIgnoreCase(features.wornHelmetModelsSha1()) ? features.wornHelmetModels() : Set.of())
                : pack.get("published_features") instanceof JsonObject published
                        && sha1.equalsIgnoreCase(property(published, "sha1"))
                        ? parseWornHelmetModels(published.get("wornHelmetModels")) : Set.of();
    }

    public void configure(Player player, AstralApi api) {
        configure(player, api, APPLY_TIMEOUT);
    }

    public void configure(Player player, AstralApi api, Duration timeout) {
        // 統合版パックの交渉はGeyser側。任意パックは従来通り入場後に案内する。
        if (!force || !player.isOnline() || BedrockInventoryBridge.isBedrock(player)) return;
        String language = configurationLanguage(api, player);
        UUID requestId = UUID.randomUUID();
        var applying = new AtomicBoolean(true);
        player.sendResourcePacks(request(requestId)
                // 拒否時はMinestom既定の理由ではなく、日本語の再参加案内を返す。
                .required(false)
                .callback((id, status, audience) -> {
                    if (!requestId.equals(id) || status.intermediate()
                            || !applying.compareAndSet(true, false)) return;
                    if (status == ResourcePackStatus.SUCCESSFULLY_LOADED) {
                        markApplied(player, true);
                        GuiSound.applied(player, guiSounds);
                    } else if (player.isOnline()) {
                        if (status == ResourcePackStatus.DECLINED)
                            System.out.printf("Javaリソースパックが辞退されました。%s%n", player.getUsername());
                        else logFailure(player, status);
                        player.kick(notice(api, language, status == ResourcePackStatus.DECLINED
                                ? "pack_required_declined" : "pack_required_failed"));
                    }
                })
                .build());
        var waiting = player.getResourcePackFuture();
        if (waiting == null) return;
        var expiry = MinecraftServer.getSchedulerManager().scheduleTask(() -> {
            if (!applying.compareAndSet(true, false)) return;
            if (player.isOnline()) player.kick(notice(api, language, "pack_required_timeout"));
            waiting.complete(null);
        }, TaskSchedule.duration(timeout), TaskSchedule.stop());
        ServerExceptions.observe("ServerResourcePack#require", waiting);
        waiting.whenComplete((ignored, failure) -> expiry.cancel());
        // 要求発行中に切断した場合も、構成処理内に未完了の待ちを残さない。
        if (!player.isOnline()) waiting.complete(null);
    }

    private static String configurationLanguage(AstralApi api, Player player) {
        try {
            return api.loadPlayerSettings(player.getUuid()).value(PlayerSettingKey.LANGUAGE);
        } catch (IOException unavailable) {
            ServerExceptions.report("ServerResourcePack#configurationLanguage", unavailable);
            return "ja";
        }
    }

    public void disconnected(Player player) {
        if (!force) return;
        var waiting = player.getResourcePackFuture();
        if (waiting != null) waiting.complete(null);
    }

    public static Features publishedFeatures(AstralApi api, JsonObject pack) {
        try {
            String sha1 = pack.get("sha1").getAsString();
            if (pack.has("published_features")) {
                return features(sha1, pack.getAsJsonObject("published_features"));
            }
            // 固定URLモードだけは配布側の同SHA情報を別途参照する。
            return features(sha1, api.resourcePackManifest().getAsJsonObject("java"));
        } catch (IOException | RuntimeException unavailable) {
            ServerExceptions.report("ServerResourcePack#publishedFeatures", unavailable);
            return Features.NONE;
        }
    }

    public static Features features(String sha1, JsonObject published) {
        if (published == null || !sha1.equalsIgnoreCase(property(published, "sha1"))) return Features.NONE;
        boolean pixelGlyphs = HudGlyphs.available();
        String location = property(published, "locationHud");
        int locationVersion = pixelGlyphs && "7".equals(location) ? 7 : pixelGlyphs && "6".equals(location) ? 6 : 0;
        boolean actionRing = ActionRing.javaHudRevision().equals(property(published, "actionRingPanel"));
        String ringLabel = property(published, "actionRingLabel");
        boolean actionRingLabel = actionRing
                && ("1".equals(ringLabel) || "2".equals(ringLabel) || "3".equals(ringLabel) || "4".equals(ringLabel));
        boolean actionRingVfx = actionRing && ("3".equals(ringLabel) || "4".equals(ringLabel));
        String ringCooldownVersion = property(published, "actionRingCooldownHud");
        boolean actionRingCooldown = "2".equals(ringCooldownVersion) || "3".equals(ringCooldownVersion);
        String mobCombatCues = property(published, "mobCombatCues");
        var selenea=published.get("seleneaPresentation");
        var fishing=published.get("fishingRodTip");
        var skillEffects = published.get("skillEffects");
        var wornHelmets = parseWornHelmetModels(published.get("wornHelmetModels"));
        return new Features(
                actionRing,
                actionRingLabel,
                actionRingVfx,
                pixelGlyphs && "4".equals(property(published, "questTrackingHud")),
                locationVersion,
                "6".equals(property(published, "profileHud")),
                "1".equals(property(published, "wideCombatMeter")),
                "2".equals(property(published, "dodgeChargesHud")),
                actionRingCooldown,
                "1".equals(property(published, "challengeCountdown")),
                "2".equals(property(published, "sunbirdPresentation")),
                "3".equals(property(published, "mossZombiePresentation")),
                selenea!=null && selenea.isJsonPrimitive() && selenea.getAsJsonPrimitive().isString()
                        && "1".equals(selenea.getAsString()),
                fishing!=null && fishing.isJsonPrimitive() && fishing.getAsJsonPrimitive().isString()
                        && "1".equals(fishing.getAsString()) ? sha1 : "",
                skillEffects != null && skillEffects.isJsonPrimitive() && skillEffects.getAsJsonPrimitive().isString()
                        && "1".equals(skillEffects.getAsString()) ? sha1 : "",
                versionOneSha1(published, "dungeonClearSound", sha1),
                versionOneSha1(published, "campfireRecovery", sha1),
                versionOneSha1(published, "levelUpSounds", sha1),
                versionOneOrTwoSha1(published, "skillSounds", sha1),
                "2".equals(property(published, "skillSounds")) ? sha1 : "",
                versionOneOrTwoSha1(published, "skillVisuals", sha1),
                "2".equals(property(published, "skillVisuals")) ? sha1 : "",
                versionOneSha1(published, "mobOverhead", sha1),
                versionOneSha1(published, "receptionDisplay", sha1),
                versionOneSha1(published, "challengePanel", sha1),
                "2".equals(property(published, "combatRewardPlaque")) ? sha1 : "",
                versionOneSha1(published, "skillTooltips", sha1),
                "2".equals(mobCombatCues) || "3".equals(mobCombatCues) ? sha1 : "",
                "3".equals(mobCombatCues) ? sha1 : "",
                versionOneSha1(published, "hotbarEmptySlot", sha1),
                versionOneSha1(published, "dungeonReturnPortal", sha1),
                versionOneSha1(published, "stellaSeedPortal", sha1),
                versionOneSha1(published, "skillCastHud", sha1),
                "4".equals(ringLabel) ? sha1 : "",
                versionOneSha1(published, "orbRemotePanel", sha1),
                versionOneSha1(published, "statusSheetPanel", sha1),
                "2".equals(property(published, "stellaMapTable")) ? sha1 : "",
                versionOneSha1(published, "gatheringPresentation", sha1),
                versionOneSha1(published, "equipmentPanel", sha1),
                versionOneSha1(published, "skillAndBestiaryPanels", sha1),
                versionOneSha1(published, "menuLayoutPanels", sha1),
                wornHelmets.isEmpty() ? "" : sha1,
                wornHelmets,
                "3".equals(ringCooldownVersion) ? sha1 : "");
    }

    /** 配布マニフェストの wornHelmetModels（1〜16777215 の重複なし整数配列）を解析する。 */
    public static Set<Integer> parseWornHelmetModels(JsonElement values) {
        if (values == null || !values.isJsonArray()) return Set.of();
        Set<Integer> modelIds = new HashSet<>();
        for (JsonElement value : values.getAsJsonArray()) {
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
                    || !WORN_HELMET_MODEL_ID.matcher(value.getAsString()).matches()) {
                return Set.of();
            }
            int modelId = value.getAsInt();
            if (modelId > MAX_CUSTOM_MODEL_DATA || !modelIds.add(modelId)) return Set.of();
        }
        return Set.copyOf(modelIds);
    }

    private static String versionOneSha1(JsonObject published, String key, String sha1) {
        return published.get(key) instanceof JsonPrimitive version
                && version.isString() && "1".equals(version.getAsString()) ? sha1 : "";
    }

    private static String versionOneOrTwoSha1(JsonObject published, String key, String sha1) {
        return published.get(key) instanceof JsonPrimitive version
                && version.isString() && ("1".equals(version.getAsString()) || "2".equals(version.getAsString())) ? sha1 : "";
    }

    private static String property(JsonObject published, String key) {
        var value = published.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
    }

    public void offer(Player player, Session session) {
        if (force || BedrockInventoryBridge.isBedrock(player)) return;
        UUID requestId = reserve(session);
        if (requestId == null) return;
        player.sendResourcePacks(request(requestId).required(false).build());
    }

    private ResourcePackRequest.Builder request(UUID requestId) {
        return ResourcePackRequest.resourcePackRequest()
                .packs(ResourcePackInfo.resourcePackInfo(requestId, url, hash))
                // サーバー移動時に前サーバーの旧パックが残って多重ロード・削除済みファイル残存が起きないよう置き換える。
                .replace(true);
    }

    private static UUID reserve(Session session) {
        synchronized (session) {
            if (session.packRequestId != null) return null;
            UUID requestId = UUID.randomUUID();
            session.waitingForPack.set(true);
            session.packRequestId = requestId;
            return requestId;
        }
    }

    private static Component notice(AstralApi api, String language, String key) {
        return notice(api, language, key,
                "リソースパックの適用が必要です。サーバーリソースパックを有効にして、もう一度接続してください。");
    }

    private static Component notice(AstralApi api, String language, String key, String fallback) {
        try {
            return Component.text(api.message(language, key));
        } catch (IllegalArgumentException missing) {
            // 辞書が更新前でも、パック応答を処理して結果を案内する。
            return Component.text(fallback);
        }
    }

    public void handle(
            PlayerResourcePackStatusEvent event,
            PlayerSessions sessions,
            InventoryMenus inventories,
            AstralApi api) {
        ResourcePackStatus status = event.getStatus();
        if (force || status.intermediate()) return;
        Player player = event.getPlayer();
        Session session = sessions.get(player);
        if (session == null || !event.getPackUuid().equals(session.packRequestId)
                || BedrockInventoryBridge.isBedrock(player)) return;
        boolean requested = session.waitingForPack.getAndSet(false);
        boolean loaded = status == ResourcePackStatus.SUCCESSFULLY_LOADED;
        if (!requested && (loaded || !isApplied(player))) return;
        markApplied(player, loaded);
        if (!wornHelmetModels.isEmpty() && player.isOnline()) {
            PlayerSettingPresentation.refreshEquipment(player);
        }
        session.guiPackReady = ChestGuiTitle.isApplied(player);
        GuiSound.applied(player, loaded && guiSounds);
        inventories.themeChanged(player);
        if (!loaded && status != ResourcePackStatus.DECLINED) logFailure(player, status);
        switch (status) {
            case SUCCESSFULLY_LOADED -> api.messages().sendSystemOrDefault(
                    player, session.language, "pack_loaded", "&aリソースパックを適用しました。");
            case DECLINED -> api.messages().sendSystemOrDefault(
                    player, session.language, "pack_declined", "&eリソースパックの適用を辞退しました。");
            default -> api.messages().sendSystemOrDefault(
                    player, session.language, "pack_failed", "&cリソースパックを適用できませんでした。");
        }
    }

    private static void logFailure(Player player, ResourcePackStatus status) {
        System.err.printf("Javaリソースパックの適用に失敗しました。%s（%s）%n", player.getUsername(), status);
    }
}
