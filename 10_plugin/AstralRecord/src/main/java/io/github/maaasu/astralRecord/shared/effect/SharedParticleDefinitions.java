package io.github.maaasu.astralRecord.shared.effect;

import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.data.BlockData;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * プラグイン共通のパーティクル定義と解決処理を提供します。
 */
public final class SharedParticleDefinitions {
    /** 初回チュートリアルの進行方向、転送円と対象モブに付ける個人用の光点です。 */
    public static final SharedParticleDefinition TUTORIAL_WAYPOINT =
        new SharedParticleDefinition("tutorial_waypoint", Particle.END_ROD, 1, 0, 0, 0, 0);

    /** 焚き火による実回復を知らせる粒子です。 */
    public static final SharedParticleDefinition CAMPFIRE_RECOVERY_HEART =
        new SharedParticleDefinition("campfire_recovery_heart", Particle.HEART, 3, 0.18, 0.14, 0.18, 0);

    public static final SharedParticleDefinition BEDROCK_WARNING =
        new SharedParticleDefinition("bedrock_warning", Particle.DUST, 1, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(255, 155, 45), 1.0F));
    public static final SharedParticleDefinition BEDROCK_SAFE =
        new SharedParticleDefinition("bedrock_safe", Particle.DUST, 1, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(70, 235, 120), 1.0F));
    public static final SharedParticleDefinition BEDROCK_IMPACT =
        new SharedParticleDefinition("bedrock_impact", Particle.DUST, 1, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(255, 80, 65), 1.0F));
    public static final SharedParticleDefinition BEDROCK_NEUTRAL =
        new SharedParticleDefinition("bedrock_neutral", Particle.DUST, 1, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(210, 235, 255), 0.8F));

    /** 封護の写本守へ通じる水色の転送門です。 */
    public static final SharedParticleDefinition SELENEA_GATE_WARD =
        new SharedParticleDefinition("selenea_gate_ward", Particle.DUST, 2, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(75, 220, 255), 1.0F));
    /** 月癒の写本守へ通じる薄紫の転送門です。 */
    public static final SharedParticleDefinition SELENEA_GATE_LUNAR =
        new SharedParticleDefinition("selenea_gate_lunar", Particle.DUST, 2, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(190, 140, 255), 1.0F));
    /** 烈怒の写本守へ通じる赤い転送門です。 */
    public static final SharedParticleDefinition SELENEA_GATE_WRATH =
        new SharedParticleDefinition("selenea_gate_wrath", Particle.DUST, 2, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(255, 75, 90), 1.0F));
    /** 慈癒の写本守へ通じる緑の転送門です。 */
    public static final SharedParticleDefinition SELENEA_GATE_MERCY =
        new SharedParticleDefinition("selenea_gate_mercy", Particle.DUST, 2, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(95, 240, 140), 1.0F));
    /** 放物線を進む支援回復玉です。 */
    public static final SharedParticleDefinition SELENEA_SUPPORT_ORB =
        new SharedParticleDefinition("selenea_support_orb", Particle.END_ROD, 2, 0, 0, 0, 0);
    /** 回復玉が到着した対象の回復演出です。 */
    public static final SharedParticleDefinition SELENEA_SUPPORT_HEAL =
        new SharedParticleDefinition("selenea_support_heal", Particle.HAPPY_VILLAGER, 12, 0.4, 0.5, 0.4, 0);
    /** 三分後の支援モブ爆発です。地形は変更しません。 */
    public static final SharedParticleDefinition SELENEA_SUPPORT_DETONATION =
        new SharedParticleDefinition("selenea_support_detonation", Particle.EXPLOSION, 2, 0, 0, 0, 0);
    /** 広範囲支援爆発の危険面を示す怒りの粒子です。 */
    public static final SharedParticleDefinition SELENEA_SUPPORT_WARNING =
        new SharedParticleDefinition("selenea_support_warning", Particle.ANGRY_VILLAGER, 2, 0, 0, 0, 0);
    /** 球形60mの爆発を三つの大円で示す光点です。 */
    public static final SharedParticleDefinition SELENEA_SUPPORT_DETONATION_SURFACE =
        new SharedParticleDefinition("selenea_support_detonation_surface", Particle.END_ROD, 2, 0, 0, 0, 0);
    /** 本体と小型分身が放つ三連魔法弾の軌跡です。 */
    public static final SharedParticleDefinition SELENEA_BOLT =
        new SharedParticleDefinition("selenea_bolt", Particle.DUST, 2, 0.025D, 0.025D, 0.025D, 0,
            new Particle.DustOptions(Color.fromRGB(255, 225, 165), 1.0F));
    /** 魔法弾が対象へ着弾した紫の火花です。 */
    public static final SharedParticleDefinition SELENEA_BOLT_IMPACT =
        new SharedParticleDefinition("selenea_bolt_impact", Particle.WITCH, 12, 0.2D, 0.3D, 0.2D, 0);
    /** ジャンプで回避できる床上の低い月蝕波です。 */
    public static final SharedParticleDefinition SELENEA_GROUND_WAVE =
        new SharedParticleDefinition("selenea_ground_wave", Particle.DUST, 4, 0.04D, 0.08D, 0.04D, 0,
            new Particle.DustOptions(Color.fromRGB(255, 230, 150), 0.8F));
    /** 三連弾の発射点へ収束する明るい赤の小粒の予告輪です。 */
    public static final SharedParticleDefinition SELENEA_VOLLEY_RING =
        new SharedParticleDefinition("selenea_volley_ring", Particle.DUST, 4, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(255, 70, 70), 0.8F));
    /** 頭上の発射点で待機する三つの光球です。 */
    public static final SharedParticleDefinition SELENEA_VOLLEY_CHARGE =
        new SharedParticleDefinition("selenea_volley_charge", Particle.DUST, 2, 0.06D, 0.06D, 0.06D, 0,
            new Particle.DustOptions(Color.fromRGB(255, 250, 235), 1.3F));
    /** 予告が完了し、三連弾を解放する瞬間の閃光です。 */
    public static final SharedParticleDefinition SELENEA_VOLLEY_RELEASE =
        new SharedParticleDefinition("selenea_volley_release", Particle.FLASH, 2, 0, 0, 0, 0,
            Color.fromRGB(255, 235, 190));

    /** 攻撃予告の赤と区別した白い会場境界です。 */
    public static final SharedParticleDefinition SELENEA_BOUNDARY =
        new SharedParticleDefinition("selenea_boundary", Particle.DUST, 4, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(245, 245, 255), 1.2F));
    /** 呪文の着弾面を紫から銀への粒子で示します。 */
    public static final SharedParticleDefinition SELENEA_IMPACT =
        new SharedParticleDefinition("selenea_impact", Particle.DUST_COLOR_TRANSITION, 4, 0.05, 0.1, 0.05, 0,
            new Particle.DustTransition(Color.fromRGB(190, 65, 240), Color.fromRGB(235, 235, 255), 1.5F));

    /** 危険領域の縁だけを明るい赤の小粒の輪郭で示します。 */
    public static final SharedParticleDefinition SELENEA_WARNING_EDGE =
        new SharedParticleDefinition("selenea_warning_edge", Particle.DUST, 4, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(255, 100, 100), 0.8F));

    /** スニーク保持が必要な封頁の文字粒子です。 */
    public static final SharedParticleDefinition SELENEA_SNEAK_RING =
        new SharedParticleDefinition("selenea_sneak_ring", Particle.ENCHANT, 2, 0, 0, 0, 0);
    /** 封頁の実際の半径を示す白い輪郭です。 */
    public static final SharedParticleDefinition SELENEA_SNEAK_ACCENT =
        new SharedParticleDefinition("selenea_sneak_accent", Particle.DUST, 4, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(255, 250, 235), 1.6F));
    /** 月影渡りの移動先を予告する白い小輪です。 */
    public static final SharedParticleDefinition SELENEA_TELEPORT_RING =
        new SharedParticleDefinition("selenea_teleport_ring", Particle.DUST, 4, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(255, 250, 235), 1.5F));
    /** 月影渡りの出発点と到着点に一度だけ表示する白い光です。 */
    public static final SharedParticleDefinition SELENEA_TELEPORT_BURST =
        new SharedParticleDefinition("selenea_teleport_burst", Particle.END_ROD, 24, 0.35D, 0.8D, 0.35D, 0.02D);
    /** 解呪成功の反撃窓で、ほつれた頁を示す金色の輪です。 */
    public static final SharedParticleDefinition SELENEA_EXPOSURE_SPARK =
        new SharedParticleDefinition("selenea_exposure_spark", Particle.DUST, 2, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(255, 215, 120), 1.0F));
    /** 命中判定と同時に危険面だけへ出す、地形を変更しない爆発演出です。 */
    public static final SharedParticleDefinition SELENEA_ATTACK_BURST =
        new SharedParticleDefinition("selenea_attack_burst", Particle.EXPLOSION, 2, 0, 0, 0, 0);
    /** 命中した形状を一度だけ明るくなぞる火花です。 */
    public static final SharedParticleDefinition SELENEA_ATTACK_SPARK =
        new SharedParticleDefinition("selenea_attack_spark", Particle.ELECTRIC_SPARK, 2, 0.05D, 0.2D, 0.05D, 0.02D);

    /** 全ボスの攻撃予見。密度に応じて輪郭の点間隔を変え、各地点は一粒だけ表示します。 */
    public static final SharedParticleDefinition BOSS_ATTACK_WARNING =
        new SharedParticleDefinition("boss_attack_warning", Particle.ANGRY_VILLAGER, 4, 0, 0, 0, 0);
    /** ホロロギウムの回転中だけを示す琥珀の装飾線。赤い最終危険線とは区別します。 */
    public static final SharedParticleDefinition HOROLOGIUM_SWEEP =
        new SharedParticleDefinition("horologium_sweep", Particle.DUST, 4, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(245, 170, 65), 1.15F));
    /** 全ボスの安全地帯の輪郭。緑の粒子と白い縦装飾を組み合わせます。 */
    public static final SharedParticleDefinition BOSS_SAFE_AREA =
        new SharedParticleDefinition("boss_safe_area", Particle.HAPPY_VILLAGER, 4, 0, 0, 0, 0);
    /** 安全地帯の輪郭の上に置く白いエンドロッド装飾です。 */
    public static final SharedParticleDefinition BOSS_SAFE_BEACON =
        new SharedParticleDefinition("boss_safe_beacon", Particle.END_ROD, 4, 0, 0, 0, 0);
    /** ニクセロンの次段の予告。赤い危険線と区別する薄紫の装飾線です。 */
    public static final SharedParticleDefinition NYXERON_ACCENT =
        new SharedParticleDefinition("nyxeron_accent", Particle.DUST, 4, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(190, 140, 255), 1.1F));
    /** ニクセロンの調律中の封印板。金の縁と光柱を描きます。 */
    public static final SharedParticleDefinition NYXERON_SEAL =
        new SharedParticleDefinition("nyxeron_seal", Particle.DUST, 4, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(255, 205, 80), 1.25F));
    /** ニクセロンの星痕。継続ダメージ域の紫の縁です。 */
    public static final SharedParticleDefinition NYXERON_SCAR =
        new SharedParticleDefinition("nyxeron_scar", Particle.DUST, 4, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(150, 60, 220), 1.0F));
    /** ニクセロンの星弾。専用表示のない接続へ弾の現在位置を示す金白の粒です。 */
    public static final SharedParticleDefinition NYXERON_BULLET =
        new SharedParticleDefinition("nyxeron_bullet", Particle.DUST, 4, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(255, 235, 150), 1.7F));
    /** ニクセロンの低い衝撃環・光刃。跳んで避ける青です。 */
    public static final SharedParticleDefinition NYXERON_LOW =
        new SharedParticleDefinition("nyxeron_low", Particle.DUST, 4, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(95, 240, 255), 1.4F));
    /** ニクセロンの高い衝撃環・光刃。しゃがんで避けるピンクです。 */
    public static final SharedParticleDefinition NYXERON_HIGH =
        new SharedParticleDefinition("nyxeron_high", Particle.DUST, 4, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(255, 95, 216), 1.4F));
    /** ニクセロンの星片。拾える位置を示す水色の光です。 */
    public static final SharedParticleDefinition NYXERON_FRAGMENT =
        new SharedParticleDefinition("nyxeron_fragment", Particle.DUST, 4, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(190, 247, 255), 1.6F));

    /** 館主の危険面。点間隔で密度を表す幽翠色。 */
    public static final SharedParticleDefinition VESPERALA_WARNING =
        new SharedParticleDefinition("vesperala_warning", Particle.DUST, 4, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(65, 225, 140), 1.15F));
    /** 館主の歩行可能な安全地点と無害な反撃窓。 */
    public static final SharedParticleDefinition VESPERALA_SAFE =
        new SharedParticleDefinition("vesperala_safe", Particle.END_ROD, 4, 0, 0, 0, 0);
    /** 館主の会場16mを示す、攻撃予兆と区別した淡い青灰の境界。 */
    public static final SharedParticleDefinition VESPERALA_BOUNDARY =
        new SharedParticleDefinition("vesperala_boundary", Particle.DUST, 4, 0, 0, 0, 0,
            new Particle.DustOptions(Color.fromRGB(115, 160, 170), 0.9F));
    /** 館主の実際の命中面に表示する枝葉の衝撃。 */
    public static final SharedParticleDefinition VESPERALA_IMPACT =
        new SharedParticleDefinition("vesperala_impact", Particle.DUST_COLOR_TRANSITION, 4, 0.04D, 0.1D, 0.04D, 0,
            new Particle.DustTransition(Color.fromRGB(60, 185, 105), Color.fromRGB(215, 255, 225), 1.4F));

    public static final SharedParticleDefinition KNOCKER_WARNING =
        new SharedParticleDefinition("knocker_warning", Particle.DUST, 4, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 145, 50), 1.15F));
    public static final SharedParticleDefinition KNOCKER_SAFE =
        new SharedParticleDefinition("knocker_safe", Particle.DUST, 4, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(70, 235, 245), 1.10F));
    public static final SharedParticleDefinition KNOCKER_BOUNDARY =
        new SharedParticleDefinition("knocker_boundary", Particle.DUST, 4, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(155, 160, 165), 0.8F));
    public static final SharedParticleDefinition KNOCKER_IMPACT =
        new SharedParticleDefinition("knocker_impact", Particle.CRIT, 3, 0.10D, 0.18D, 0.10D, 0.025D);

    public static final SharedParticleDefinition PHANTOM_ARCHER_TRAIL =
        new SharedParticleDefinition("phantom_archer_trail", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(94, 57, 148), 0.75F));
    public static final SharedParticleDefinition PHANTOM_ARCHER_IMPACT =
        new SharedParticleDefinition("phantom_archer_impact", Particle.SOUL, 5, 0.16D, 0.22D, 0.16D, 0.01D);
    public static final SharedParticleDefinition PHANTOM_ARCHER_SENTRY =
        new SharedParticleDefinition("phantom_archer_sentry", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(135, 185, 210), 0.85F));
    public static final SharedParticleDefinition PHANTOM_ARCHER_BOW_VIOLET =
        new SharedParticleDefinition("phantom_archer_bow_violet", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(172, 95, 245), 1.15F));
    public static final SharedParticleDefinition PHANTOM_ARCHER_ARROW_CYAN =
        new SharedParticleDefinition("phantom_archer_arrow_cyan", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(74, 235, 224), 0.95F));
    public static final SharedParticleDefinition PHANTOM_ARCHER_GHOST_PALE =
        new SharedParticleDefinition("phantom_archer_ghost_pale", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(211, 239, 255), 0.7F));
    public static final SharedParticleDefinition PHANTOM_ARCHER_SHADOW =
        new SharedParticleDefinition("phantom_archer_shadow", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(53, 39, 103), 1.0F));

    public static final SharedParticleDefinition SKILL_ASTRAL_RAY_VIOLET =
        new SharedParticleDefinition("skill_astral_ray_violet", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(170, 110, 255), 0.85F));
    public static final SharedParticleDefinition SKILL_ASTRAL_RAY_CYAN =
        new SharedParticleDefinition("skill_astral_ray_cyan", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(100, 235, 255), 0.8F));
    public static final SharedParticleDefinition SKILL_ASTRAL_RAY_BEAM =
        new SharedParticleDefinition("skill_astral_ray_beam", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(220, 245, 255), 1.1F));
    public static final SharedParticleDefinition SKILL_ASTRAL_RAY_IMPACT =
        new SharedParticleDefinition("skill_astral_ray_impact", Particle.END_ROD, 8, 0.2D, 0.3D, 0.2D, 0.025D);

    public static final SharedParticleDefinition SKILL_ARCHMAGE_CELESTIAL_AZURE =
        new SharedParticleDefinition("skill_archmage_celestial_azure", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(72, 195, 255), 1.15F));
    public static final SharedParticleDefinition SKILL_ARCHMAGE_CELESTIAL_VIOLET =
        new SharedParticleDefinition("skill_archmage_celestial_violet", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(157, 89, 255), 1.10F));
    public static final SharedParticleDefinition SKILL_ARCHMAGE_CELESTIAL_RED =
        new SharedParticleDefinition("skill_archmage_celestial_red", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 44, 68), 1.20F));

    public static final SharedParticleDefinition SKILL_ARCHMAGE_HEAL_CIRCLE_MINT =
        new SharedParticleDefinition("skill_archmage_heal_circle_mint", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(150, 255, 185), 0.8F));
    public static final SharedParticleDefinition SKILL_ARCHMAGE_HEAL_CIRCLE_CYAN =
        new SharedParticleDefinition("skill_archmage_heal_circle_cyan", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(130, 255, 245), 0.75F));
    public static final SharedParticleDefinition SKILL_ARCHMAGE_HEAL_CIRCLE_GOLD =
        new SharedParticleDefinition("skill_archmage_heal_circle_gold", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 215, 135), 0.85F));

    public static final SharedParticleDefinition SKILL_ARCHMAGE_CLEAR_CIRCLE_CYAN =
        new SharedParticleDefinition("skill_archmage_clear_circle_cyan", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(75, 220, 255), 0.8F));
    public static final SharedParticleDefinition SKILL_ARCHMAGE_CLEAR_CIRCLE_WHITE =
        new SharedParticleDefinition("skill_archmage_clear_circle_white", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(220, 250, 255), 0.75F));
    public static final SharedParticleDefinition SKILL_ARCHMAGE_CLEAR_CIRCLE_GOLD =
        new SharedParticleDefinition("skill_archmage_clear_circle_gold", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 190, 85), 0.8F));

    public static final SharedParticleDefinition SKILL_REBORN_PROTECT_BRIGHT =
        new SharedParticleDefinition("skill_reborn_protect_bright", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 240, 166), 1.05F));
    public static final SharedParticleDefinition SKILL_REBORN_PROTECT_GOLD =
        new SharedParticleDefinition("skill_reborn_protect_gold", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 195, 49), 1.05F));
    public static final SharedParticleDefinition SKILL_REBORN_PROTECT_AMBER =
        new SharedParticleDefinition("skill_reborn_protect_amber", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(218, 141, 26), 0.9F));
    public static final SharedParticleDefinition SKILL_REBORN_PROTECT_LIGHT =
        new SharedParticleDefinition("skill_reborn_protect_light", Particle.END_ROD, 18,
            0.55D, 0.8D, 0.55D, 0.04D);

    public static final SharedParticleDefinition SKILL_ARCHMAGE_PHOENIX_GOLD =
        new SharedParticleDefinition("skill_archmage_phoenix_gold", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 205, 48), 1.8F));
    public static final SharedParticleDefinition SKILL_ARCHMAGE_PHOENIX_ORANGE =
        new SharedParticleDefinition("skill_archmage_phoenix_orange", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 105, 22), 1.6F));
    public static final SharedParticleDefinition SKILL_ARCHMAGE_PHOENIX_RED =
        new SharedParticleDefinition("skill_archmage_phoenix_red", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(225, 35, 30), 1.4F));
    public static final SharedParticleDefinition SKILL_ARCHMAGE_PHOENIX_BLUE =
        new SharedParticleDefinition("skill_archmage_phoenix_blue", Particle.SOUL_FIRE_FLAME, 1, 0.0D, 0.0D, 0.0D, 0.0D);
    public static final SharedParticleDefinition SKILL_ARCHMAGE_PHOENIX_FLAME =
        new SharedParticleDefinition("skill_archmage_phoenix_flame", Particle.FLAME, 1, 0.015D, 0.02D, 0.015D, 0.002D);
    public static final SharedParticleDefinition SKILL_ARCHMAGE_PHOENIX_SMALL_FLAME =
        new SharedParticleDefinition("skill_archmage_phoenix_small_flame", Particle.SMALL_FLAME, 1, 0.01D, 0.01D, 0.01D, 0.0D);
    public static final SharedParticleDefinition SKILL_ARCHMAGE_PHOENIX_EMBER =
        new SharedParticleDefinition("skill_archmage_phoenix_ember", Particle.LAVA, 1, 0.02D, 0.02D, 0.02D, 0.0D);

    public static final SharedParticleDefinition DODGE_CLOUD =
        new SharedParticleDefinition("dodge_cloud", Particle.CLOUD, 6, 0.2D, 0.05D, 0.2D, 0.0D);
    public static final SharedParticleDefinition JUST_DODGE_ENERGY_ABSORB_END_ROD =
        new SharedParticleDefinition("just_dodge_energy_absorb_end_rod", Particle.END_ROD, 8, 0.16D, 0.22D, 0.16D, 0.01D);
    public static final SharedParticleDefinition AIR_ACTION_CLOUD =
        new SharedParticleDefinition("air_action_cloud", Particle.CLOUD, 8, 0.18D, 0.05D, 0.18D, 0.0D);
    public static final SharedParticleDefinition MOB_DEATH_POOF =
        new SharedParticleDefinition("mob_death_poof", Particle.POOF, 28, 0.45D, 0.35D, 0.45D, 0.02D);
    public static final SharedParticleDefinition MOB_DEATH_CRIT =
        new SharedParticleDefinition("mob_death_crit", Particle.CRIT, 18, 0.35D, 0.3D, 0.35D, 0.1D);
    public static final SharedParticleDefinition SHIELD_HIT_DUST =
        new SharedParticleDefinition(
            "shield_hit_dust",
            Particle.DUST,
            2,
            0.02D,
            0.02D,
            0.02D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(80, 190, 255), 1.2F)
        );
    public static final SharedParticleDefinition SHIELD_BREAK_DUST =
        new SharedParticleDefinition(
            "shield_break_dust",
            Particle.DUST,
            3,
            0.03D,
            0.03D,
            0.03D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(150, 235, 255), 1.45F)
        );
    public static final SharedParticleDefinition SHIELD_RECHARGE_DUST =
        new SharedParticleDefinition(
            "shield_recharge_dust",
            Particle.DUST,
            1,
            0.02D,
            0.02D,
            0.02D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(90, 220, 255), 0.9F)
        );
    public static final SharedParticleDefinition SHIELD_DRAIN_SLASH_DUST =
        new SharedParticleDefinition(
            "shield_drain_slash_dust",
            Particle.DUST,
            2,
            0.025D,
            0.025D,
            0.025D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(185, 240, 255), 1.15F)
        );
    public static final SharedParticleDefinition SHIELD_DRAIN_ABSORB_END_ROD =
        new SharedParticleDefinition("shield_drain_absorb_end_rod", Particle.END_ROD, 1, 0.03D, 0.03D, 0.03D, 0.015D);
    public static final SharedParticleDefinition SHIELD_DRAIN_RING_DUST =
        new SharedParticleDefinition(
            "shield_drain_ring_dust",
            Particle.DUST,
            1,
            0.015D,
            0.015D,
            0.015D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(115, 210, 255), 0.95F)
        );
    public static final SharedParticleDefinition CHALLENGING_ROAR_WARPED_SPORE =
        new SharedParticleDefinition("challenging_roar_warped_spore", Particle.WARPED_SPORE, 32, 0.70D, 0.90D, 0.70D, 0.015D);
    public static final SharedParticleDefinition BASTION_STRIKE_SOUL_FIRE =
        new SharedParticleDefinition(
            "bastion_strike_soul_fire",
            Particle.SOUL_FIRE_FLAME,
            4,
            0.10D,
            0.16D,
            0.10D,
            0.015D
        );
    public static final SharedParticleDefinition BASTION_STRIKE_RUNE_DUST =
        new SharedParticleDefinition(
            "bastion_strike_rune_dust",
            Particle.DUST,
            2,
            0.035D,
            0.035D,
            0.035D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(72, 104, 255), 1.55F)
        );
    public static final SharedParticleDefinition BASTION_STRIKE_IMPACT_SPARK =
        new SharedParticleDefinition("bastion_strike_impact_spark", Particle.ELECTRIC_SPARK, 10, 0.28D, 0.42D, 0.28D, 0.04D);
    public static final SharedParticleDefinition BASTION_STRIKE_IMPACT_FLASH =
        new SharedParticleDefinition("bastion_strike_impact_flash", Particle.FLASH, 1, 0.0D, 0.0D, 0.0D, 0.0D, Color.WHITE);
    /** ソードマスターのsilver系剣閃。輪郭を保つため一点ずつ描画します。 */
    public static final SharedParticleDefinition SWORDMASTER_SILVER =
        new SharedParticleDefinition("swordmaster_silver", Particle.DUST, 1,
            0.01D, 0.01D, 0.01D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(205, 245, 255), 1.25F));
    /** ソードマスターのgold系剣閃。輪郭を保つため一点ずつ描画します。 */
    public static final SharedParticleDefinition SWORDMASTER_GOLD =
        new SharedParticleDefinition("swordmaster_gold", Particle.DUST, 1,
            0.01D, 0.01D, 0.01D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 211, 72), 1.25F));
    /** ソードマスターのviolet系剣閃。輪郭を保つため一点ずつ描画します。 */
    public static final SharedParticleDefinition SWORDMASTER_VIOLET =
        new SharedParticleDefinition("swordmaster_violet", Particle.DUST, 1,
            0.01D, 0.01D, 0.01D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(172, 116, 255), 1.25F));
    /** ソードマスターのfire系剣閃。輪郭を保つため一点ずつ描画します。 */
    public static final SharedParticleDefinition SWORDMASTER_FIRE =
        new SharedParticleDefinition("swordmaster_fire", Particle.DUST, 1,
            0.01D, 0.01D, 0.01D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 83, 38), 1.25F));
    /** ソードマスターのice系剣閃。輪郭を保つため一点ずつ描画します。 */
    public static final SharedParticleDefinition SWORDMASTER_ICE =
        new SharedParticleDefinition("swordmaster_ice", Particle.DUST, 1,
            0.01D, 0.01D, 0.01D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(92, 220, 255), 1.25F));
    /** ソードマスターのlightning系剣閃。輪郭を保つため一点ずつ描画します。 */
    public static final SharedParticleDefinition SWORDMASTER_LIGHTNING =
        new SharedParticleDefinition("swordmaster_lightning", Particle.DUST, 1,
            0.01D, 0.01D, 0.01D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(221, 182, 255), 1.25F));
    /** ソードマスターのjade系剣閃。輪郭を保つため一点ずつ描画します。 */
    public static final SharedParticleDefinition SWORDMASTER_JADE =
        new SharedParticleDefinition("swordmaster_jade", Particle.DUST, 1,
            0.01D, 0.01D, 0.01D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(98, 255, 182), 1.25F));
    public static final SharedParticleDefinition SEIJAKU_ISSEN_GUARD =
        new SharedParticleDefinition("seijaku_issen_guard", Particle.ENCHANT, 2, 0.08D, 0.12D, 0.08D, 0.01D);
    public static final SharedParticleDefinition SEIJAKU_ISSEN_ENCHANTED_HIT =
        new SharedParticleDefinition("seijaku_issen_enchanted_hit", Particle.ENCHANTED_HIT, 4, 0.12D, 0.18D, 0.12D, 0.05D);
    public static final SharedParticleDefinition SEIJAKU_ISSEN_DASH_CRIT =
        new SharedParticleDefinition("seijaku_issen_dash_crit", Particle.CRIT, 4, 0.12D, 0.16D, 0.12D, 0.04D);
    public static final SharedParticleDefinition SEIJAKU_ISSEN_DASH_SPARK =
        new SharedParticleDefinition("seijaku_issen_dash_spark", Particle.ELECTRIC_SPARK, 3, 0.10D, 0.14D, 0.10D, 0.03D);
    public static final SharedParticleDefinition SEIJAKU_ISSEN_SWEEP_ATTACK =
        new SharedParticleDefinition("seijaku_issen_sweep_attack", Particle.SWEEP_ATTACK, 1, 0.0D, 0.0D, 0.0D, 0.0D);
    public static final SharedParticleDefinition DAMAGE_HIT_INDICATOR =
        new SharedParticleDefinition("damage_hit_indicator", Particle.DAMAGE_INDICATOR, 6, 0.18D, 0.25D, 0.18D, 0.0D);
    public static final SharedParticleDefinition CRITICAL_HIT_CRIT =
        new SharedParticleDefinition("critical_hit_crit", Particle.CRIT, 18, 0.34D, 0.38D, 0.34D, 0.16D);
    /** 連続会心でも残光が重なりにくい、小さな魔法会心の粒です。 */
    public static final SharedParticleDefinition SUPER_STAR_CRITICAL_BURST_ENCHANTED_HIT =
        new SharedParticleDefinition("super_star_critical_burst_enchanted_hit", Particle.ENCHANTED_HIT, 10,
            0.24D, 0.30D, 0.24D, 0.10D);
    public static final SharedParticleDefinition SUPER_STAR_CRITICAL_TRAIL_SPARK =
        new SharedParticleDefinition("super_star_critical_trail_spark", Particle.ELECTRIC_SPARK, 1, 0.04D, 0.04D, 0.04D, 0.0D);
    /** 敵の輪郭を覆う閃光の代わりに、短い火花で命中を強調します。 */
    public static final SharedParticleDefinition SUPER_STAR_CRITICAL_IMPACT =
        new SharedParticleDefinition("super_star_critical_impact", Particle.ELECTRIC_SPARK, 6,
            0.18D, 0.22D, 0.18D, 0.08D);
    public static final SharedParticleDefinition SPAWNER_VISUAL_ENCHANT =
        new SharedParticleDefinition("spawner_visual_enchant", Particle.ENCHANT, 3, 0.35D, 0.35D, 0.35D, 0.0D);
    public static final SharedParticleDefinition NPC_BLOCK_AMBIENT_ENCHANT =
        new SharedParticleDefinition("npc_block_ambient_enchant", Particle.ENCHANT, 5, 0.45D, 0.45D, 0.45D, 0.0D);
    public static final SharedParticleDefinition ITEM_DROP_LAND_CRIT =
        new SharedParticleDefinition("item_drop_land_crit", Particle.CRIT, 10, 0.18D, 0.04D, 0.18D, 0.03D);
    public static final SharedParticleDefinition ITEM_DROP_COLLECT_END_ROD =
        new SharedParticleDefinition("item_drop_collect_end_rod", Particle.END_ROD, 8, 0.16D, 0.22D, 0.16D, 0.01D);
    public static final SharedParticleDefinition BUNDLE_USE_DEFAULT =
        new SharedParticleDefinition("bundle_use_default", Particle.TOTEM_OF_UNDYING, 24, 0.4D, 0.5D, 0.4D, 0.0D);
    public static final SharedParticleDefinition WORLD_SPAWN_RING_END_ROD =
        new SharedParticleDefinition("world_spawn_ring_end_rod", Particle.END_ROD, 1, 0.0D, 0.0D, 0.0D, 0.0D);
    public static final SharedParticleDefinition BOSS_MECHANIC_CRIT =
        new SharedParticleDefinition("boss_mechanic_crit", Particle.CRIT, 1, 0.02D, 0.02D, 0.02D, 0.0D);
    public static final SharedParticleDefinition BOSS_MECHANIC_SPARK =
        new SharedParticleDefinition("boss_mechanic_spark", Particle.ELECTRIC_SPARK, 1, 0.02D, 0.02D, 0.02D, 0.0D);
    public static final SharedParticleDefinition BOSS_MECHANIC_SOUL_FIRE =
        new SharedParticleDefinition("boss_mechanic_soul_fire", Particle.SOUL_FIRE_FLAME, 1, 0.02D, 0.02D, 0.02D, 0.0D);
    public static final SharedParticleDefinition BOSS_MECHANIC_FLAME =
        new SharedParticleDefinition("boss_mechanic_flame", Particle.FLAME, 1, 0.02D, 0.02D, 0.02D, 0.0D);
    public static final SharedParticleDefinition BOSS_MECHANIC_CLOUD =
        new SharedParticleDefinition("boss_mechanic_cloud", Particle.CLOUD, 1, 0.02D, 0.02D, 0.02D, 0.0D);
    public static final SharedParticleDefinition BOSS_MECHANIC_SMOKE =
        new SharedParticleDefinition("boss_mechanic_smoke", Particle.LARGE_SMOKE, 1, 0.02D, 0.02D, 0.02D, 0.0D);
    public static final SharedParticleDefinition BOSS_MECHANIC_PORTAL =
        new SharedParticleDefinition("boss_mechanic_portal", Particle.PORTAL, 1, 0.02D, 0.02D, 0.02D, 0.0D);
    public static final SharedParticleDefinition BOSS_MECHANIC_EXPLOSION =
        new SharedParticleDefinition("boss_mechanic_explosion", Particle.EXPLOSION, 2, 0.18D, 0.18D, 0.18D, 0.0D);
    /** ボス攻撃面の発動時爆発。低い粒子密度でも表示される個数にします。 */
    public static final SharedParticleDefinition BOSS_DAMAGE_AREA_EXPLOSION =
        new SharedParticleDefinition("boss_damage_area_explosion", Particle.EXPLOSION, 4, 0.0D, 0.0D, 0.0D, 0.0D);
    /** カロンの危険範囲を、最低表示密度でも残る怒った村人の粒子で明示します。 */
    public static final SharedParticleDefinition CHARON_DANGER =
        new SharedParticleDefinition("charon_danger", Particle.ANGRY_VILLAGER, 4, 0.0D, 0.0D, 0.0D, 0.0D);
    /** 発射した魂柱ビームと大渡航の河道を明るく表示します。 */
    public static final SharedParticleDefinition CHARON_BEAM =
        new SharedParticleDefinition("charon_beam", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(225, 160, 255), 1.8F));
    /** 魂灯と魂灯裁定の現在有効な安全地帯を、喜ぶ村人の緑色の粒子で示します。 */
    public static final SharedParticleDefinition CHARON_SAFE_LIGHT =
        new SharedParticleDefinition("charon_safe_light", Particle.HAPPY_VILLAGER, 4, 0.0D, 0.0D, 0.0D, 0.0D);
    /** 魂灯裁定の次の安全灯と歩行経路を、白い光で案内します。 */
    public static final SharedParticleDefinition CHARON_SAFE_GUIDE =
        new SharedParticleDefinition("charon_safe_guide", Particle.END_ROD, 4, 0.0D, 0.0D, 0.0D, 0.0D);
    /** 紅炎の危険地表。極低密度でも粒子が消えず、統合版へ変換されるFLAMEを使います。 */
    public static final SharedParticleDefinition EMPUSA_FIRE =
        new SharedParticleDefinition("empusa_fire", Particle.FLAME, 4, 0.01D, 0.01D, 0.01D, 0.0D);
    /** 氷の危険地表。統合版の青い炎で白い安全輪と明確に区別します。 */
    public static final SharedParticleDefinition EMPUSA_ICE =
        new SharedParticleDefinition("empusa_ice", Particle.SOUL_FIRE_FLAME, 4, 0.01D, 0.01D, 0.01D, 0.0D);
    /** 雷の危険地表。CRITは統合版でも認識できる衝撃粒子です。 */
    public static final SharedParticleDefinition EMPUSA_STORM =
        new SharedParticleDefinition("empusa_storm", Particle.CRIT, 4, 0.01D, 0.01D, 0.01D, 0.0D);
    /** 呪術の危険地表。紫のPORTALで他属性との判別を可能にします。 */
    public static final SharedParticleDefinition EMPUSA_HEX =
        new SharedParticleDefinition("empusa_hex", Particle.PORTAL, 4, 0.01D, 0.01D, 0.01D, 0.0D);
    /** 完全に安全な床だけを囲う白い安全輪です。 */
    public static final SharedParticleDefinition EMPUSA_BEACON =
        new SharedParticleDefinition("empusa_beacon", Particle.END_ROD, 4, 0.01D, 0.01D, 0.01D, 0.0D);
    /** 発動瞬間の破片。発動後の表示なので当たり判定には使用しません。 */
    public static final SharedParticleDefinition EMPUSA_IMPACT =
        new SharedParticleDefinition("empusa_impact", Particle.CRIT, 8, 0.08D, 0.12D, 0.08D, 0.02D);
    /** 草原の風技の危険域。極低密度でも残るCRITを統合版にも表示します。 */
    public static final SharedParticleDefinition VENTOS_DANGER =
        new SharedParticleDefinition("ventos_danger", Particle.CRIT, 4, 0.01D, 0.01D, 0.01D, 0.0D);
    /** 立石の風陣で次に通る風道を現在の衝撃粒子と別形状で予告します。 */
    public static final SharedParticleDefinition VENTOS_NEXT =
        new SharedParticleDefinition("ventos_next", Particle.CLOUD, 4, 0.01D, 0.01D, 0.01D, 0.0D);
    /** 風下の安全円。緑の粒子に白い安全標識も併用し、色だけへ依存しません。 */
    public static final SharedParticleDefinition VENTOS_SAFE =
        new SharedParticleDefinition("ventos_safe", Particle.HAPPY_VILLAGER, 4, 0.01D, 0.01D, 0.01D, 0.0D);
    /** 安全地点の白い標識。地表の危険粒子とは形状が異なります。 */
    public static final SharedParticleDefinition VENTOS_BEACON =
        new SharedParticleDefinition("ventos_beacon", Particle.END_ROD, 4, 0.01D, 0.01D, 0.01D, 0.0D);
    /** 風技の発動時だけ表示する破片です。 */
    public static final SharedParticleDefinition VENTOS_IMPACT =
        new SharedParticleDefinition("ventos_impact", Particle.CRIT, 8, 0.08D, 0.12D, 0.08D, 0.02D);
    public static final SharedParticleDefinition SUNBIRD_SOLAR_DUST =
        new SharedParticleDefinition(
            "sunbird_solar_dust",
            Particle.DUST,
            1,
            0.02D,
            0.02D,
            0.02D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 205, 55), 1.2F)
        );
    public static final SharedParticleDefinition SUNBIRD_ARENA_BOUNDARY =
        new SharedParticleDefinition(
            "sunbird_arena_boundary",
            Particle.DUST,
            1,
            0.02D,
            0.02D,
            0.02D,
            0.0D,
            new Particle.DustOptions(Color.RED, 1.2F)
        );
    public static final SharedParticleDefinition SUNBIRD_BIRD_METEOR_SAFE_ZONE =
        new SharedParticleDefinition(
            "sunbird_bird_meteor_safe_zone",
            Particle.END_ROD,
            1,
            0.02D,
            0.02D,
            0.02D,
            0.01D
        );
    public static final SharedParticleDefinition SUNBIRD_SOLAR_FLAME =
        new SharedParticleDefinition("sunbird_solar_flame", Particle.FLAME, 1, 0.03D, 0.03D, 0.03D, 0.01D);
    public static final SharedParticleDefinition SUNBIRD_SOLAR_IMPACT =
        new SharedParticleDefinition("sunbird_solar_impact", Particle.EXPLOSION, 3, 0.20D, 0.20D, 0.20D, 0.0D);
    public static final SharedParticleDefinition SUNBIRD_SOLAR_FLASH =
        new SharedParticleDefinition("sunbird_solar_flash", Particle.FLASH, 1, 0.0D, 0.0D, 0.0D, 0.0D, Color.WHITE);
    public static final SharedParticleDefinition MOB_CLAY_GUARD_LANDING_RING =
        new SharedParticleDefinition(
            "mob_clay_guard_landing_ring",
            Particle.DUST,
            1,
            0.01D,
            0.01D,
            0.01D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(176, 122, 82), 0.9F)
        );
    public static final SharedParticleDefinition MOB_ALDA_LEAP_CORE =
        new SharedParticleDefinition(
            "mob_alda_leap_core",
            Particle.END_ROD,
            2,
            0.08D,
            0.16D,
            0.08D,
            0.02D
        );
    public static final SharedParticleDefinition MOB_ALDA_SHIELD_BREAK =
        new SharedParticleDefinition(
            "mob_alda_shield_break",
            Particle.DUST,
            3,
            0.06D,
            0.10D,
            0.06D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(110, 220, 255), 1.55F)
        );
    public static final SharedParticleDefinition MOB_ALDA_SHOCKWAVE =
        new SharedParticleDefinition(
            "mob_alda_shockwave",
            Particle.DUST,
            2,
            0.04D,
            0.04D,
            0.04D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(100, 180, 255), 1.25F)
        );
    public static final SharedParticleDefinition MOB_ALDA_COLLAPSE =
        new SharedParticleDefinition(
            "mob_alda_collapse",
            Particle.DUST,
            2,
            0.05D,
            0.08D,
            0.05D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(170, 105, 80), 1.35F)
        );
    public static final SharedParticleDefinition MOB_GRANBAL_ROOT =
        new SharedParticleDefinition(
            "mob_granbal_root",
            Particle.DUST,
            2,
            0.04D,
            0.06D,
            0.04D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(80, 145, 72), 1.25F)
        );
    public static final SharedParticleDefinition MOB_GRANBAL_BLOOM =
        new SharedParticleDefinition(
            "mob_granbal_bloom",
            Particle.DUST,
            2,
            0.04D,
            0.08D,
            0.04D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(210, 118, 220), 1.20F)
        );
    public static final SharedParticleDefinition MOB_GRANBAL_IMPACT =
        new SharedParticleDefinition(
            "mob_granbal_impact",
            Particle.EXPLOSION,
            1,
            0.08D,
            0.08D,
            0.08D,
            0.0D
        );
    public static final SharedParticleDefinition MOB_ERIVA_STARHORN_WARNING =
        new SharedParticleDefinition(
            "mob_eriva_starhorn_warning",
            Particle.DUST,
            1,
            0.02D,
            0.02D,
            0.02D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(153, 224, 124), 1.05F)
        );
    public static final SharedParticleDefinition MOB_ERIVA_THORNFANG_TRAIL =
        new SharedParticleDefinition("mob_eriva_thornfang_trail", Particle.DUST, 2,
            0.12D, 0.08D, 0.12D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(125, 162, 89), 0.9F));
    public static final SharedParticleDefinition MOB_ERIVA_THORNFANG_HIT =
        new SharedParticleDefinition("mob_eriva_thornfang_hit", Particle.CRIT, 8,
            0.25D, 0.25D, 0.25D, 0.04D);
    public static final SharedParticleDefinition MOB_ERIVA_ROOT_WARNING =
        new SharedParticleDefinition("mob_eriva_root_warning", Particle.DUST, 1,
            0.02D, 0.02D, 0.02D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(179, 126, 63), 1.15F));
    public static final SharedParticleDefinition MOB_ERIVA_ROOT_IMPACT =
        new SharedParticleDefinition("mob_eriva_root_impact", Particle.BLOCK, 3,
            0.08D, 0.30D, 0.08D, 0.04D, Material.ROOTED_DIRT.createBlockData());
    public static final SharedParticleDefinition MOB_ERIVA_SPORE_WARNING =
        new SharedParticleDefinition("mob_eriva_spore_warning", Particle.DUST, 1,
            0.02D, 0.02D, 0.02D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(202, 224, 101), 1.1F));
    public static final SharedParticleDefinition MOB_ERIVA_SPORE_IMPACT =
        new SharedParticleDefinition("mob_eriva_spore_impact", Particle.SPORE_BLOSSOM_AIR, 3,
            0.15D, 0.45D, 0.15D, 0.0D);
    public static final SharedParticleDefinition MOB_ERIVA_SPORE_CLOUD =
        new SharedParticleDefinition("mob_eriva_spore_cloud", Particle.WARPED_SPORE, 30,
            1.4D, 0.7D, 1.4D, 0.0D);
    /** 苔むしたゾンビの叩きつけ・地鳴りの予告です。ボスでは共通の攻撃予告へ置き換わります。 */
    public static final SharedParticleDefinition MOB_MOSS_ZOMBIE_WARNING =
        new SharedParticleDefinition("mob_moss_zombie_warning", Particle.DUST, 1,
            0.02D, 0.02D, 0.02D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(96, 140, 58), 1.15F));
    /** 苔むしたゾンビの胞子だまりの予告です。ボスでは共通の攻撃予告へ置き換わります。 */
    public static final SharedParticleDefinition MOB_MOSS_ZOMBIE_SPORE_WARNING =
        new SharedParticleDefinition("mob_moss_zombie_spore_warning", Particle.DUST, 1,
            0.02D, 0.02D, 0.02D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(158, 196, 82), 1.1F));
    /** 苔むしたゾンビの叩きつけ・地鳴りで飛び散る苔片です。 */
    public static final SharedParticleDefinition MOB_MOSS_ZOMBIE_IMPACT =
        new SharedParticleDefinition("mob_moss_zombie_impact", Particle.BLOCK, 3,
            0.10D, 0.30D, 0.10D, 0.04D, Material.MOSS_BLOCK.createBlockData());
    /** 苔むしたゾンビの胞子だまりが破裂した時の胞子雲です。 */
    public static final SharedParticleDefinition MOB_MOSS_ZOMBIE_SPORE_CLOUD =
        new SharedParticleDefinition("mob_moss_zombie_spore_cloud", Particle.SPORE_BLOSSOM_AIR, 24,
            1.0D, 0.6D, 1.0D, 0.0D);
    /** 森陰の魔女が放つ黄緑の呪灯弾です。 */
    public static final SharedParticleDefinition MOB_WITCH_FOREST_HEX_BOLT =
        new SharedParticleDefinition("mob_witch_forest_hex_bolt", Particle.DUST, 4,
            0.04D, 0.04D, 0.04D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(165, 225, 75), 1.2F));
    /** 呪灯弾の着弾で散る魔女の火花です。 */
    public static final SharedParticleDefinition MOB_WITCH_FOREST_HEX_IMPACT =
        new SharedParticleDefinition("mob_witch_forest_hex_impact", Particle.WITCH, 12,
            0.2D, 0.25D, 0.2D, 0.0D);
    /** 呪糸輪の外周を示す薄紫の予告です。 */
    public static final SharedParticleDefinition MOB_WITCH_FOREST_WEB_WARNING =
        new SharedParticleDefinition("mob_witch_forest_web_warning", Particle.DUST, 1,
            0.01D, 0.01D, 0.01D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(195, 155, 235), 1.15F));
    /** 呪糸輪の発動で上がる白い糸片です。 */
    public static final SharedParticleDefinition MOB_WITCH_FOREST_WEB_IMPACT =
        new SharedParticleDefinition("mob_witch_forest_web_impact", Particle.ITEM, 2,
            0.05D, 0.25D, 0.05D, 0.02D, new ItemStack(Material.COBWEB));
    /** 前方の三つの茨輪を示す琥珀色の予告です。 */
    public static final SharedParticleDefinition MOB_WITCH_FOREST_BRAMBLE_WARNING =
        new SharedParticleDefinition("mob_witch_forest_bramble_warning", Particle.DUST, 1,
            0.01D, 0.01D, 0.01D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(220, 145, 45), 1.2F));
    /** 茨輪の突き上げで舞う根の破片です。 */
    public static final SharedParticleDefinition MOB_WITCH_FOREST_BRAMBLE_IMPACT =
        new SharedParticleDefinition("mob_witch_forest_bramble_impact", Particle.BLOCK, 3,
            0.06D, 0.35D, 0.06D, 0.04D, Material.ROOTED_DIRT.createBlockData());
    public static final SharedParticleDefinition MOB_PURPLE_TREE_WARNING =
        new SharedParticleDefinition("mob_purple_tree_warning", Particle.DUST, 1,
            0.01D, 0.01D, 0.01D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(176, 65, 238), 1.2F));
    public static final SharedParticleDefinition MOB_PURPLE_TREE_IMPACT =
        new SharedParticleDefinition("mob_purple_tree_impact", Particle.DUST, 3,
            0.12D, 0.22D, 0.12D, 0.03D,
            new Particle.DustOptions(Color.fromRGB(111, 27, 190), 1.7F));
    public static final SharedParticleDefinition MOB_PURPLE_TREE_CHARGE =
        new SharedParticleDefinition("mob_purple_tree_charge", Particle.DUST, 8,
            0.35D, 0.35D, 0.35D, 0.02D,
            new Particle.DustOptions(Color.fromRGB(95, 75, 114), 1.25F));
    public static final SharedParticleDefinition MOB_PURPLE_TREE_BOLT =
        new SharedParticleDefinition("mob_purple_tree_bolt", Particle.DUST, 6,
            0.17D, 0.17D, 0.17D, 0.01D,
            new Particle.DustOptions(Color.fromRGB(191, 110, 255), 1.35F));
    public static final SharedParticleDefinition MOB_PURPLE_TREE_FLASH =
        new SharedParticleDefinition("mob_purple_tree_flash", Particle.FLASH, 1,
            0.0D, 0.0D, 0.0D, 0.0D, Color.WHITE);
    public static final SharedParticleDefinition MOB_ERIVA_STARHORN_BLOOM =
        new SharedParticleDefinition(
            "mob_eriva_starhorn_bloom",
            Particle.DUST,
            2,
            0.07D,
            0.12D,
            0.07D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(242, 220, 128), 1.4F)
        );
    public static final SharedParticleDefinition DUNGEON_ENTRY_PORTAL =
        new SharedParticleDefinition("dungeon_entry_portal", Particle.PORTAL, 8, 0.42D, 0.78D, 0.10D, 0.08D);
    public static final SharedParticleDefinition BASE_RETURN_RING_END_ROD =
        new SharedParticleDefinition("base_return_ring_end_rod", Particle.END_ROD, 1, 0.0D, 0.0D, 0.0D, 0.0D);
    public static final SharedParticleDefinition BASE_RETURN_PORTAL =
        new SharedParticleDefinition("base_return_portal", Particle.PORTAL, 10, 0.30D, 0.45D, 0.30D, 0.10D);
    public static final SharedParticleDefinition POTION_USE_RING_DUST =
        new SharedParticleDefinition(
            "potion_use_ring_dust",
            Particle.DUST,
            1,
            0.01D,
            0.01D,
            0.01D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(120, 255, 190), 0.85F)
        );
    public static final SharedParticleDefinition POTION_USE_ENCHANT =
        new SharedParticleDefinition("potion_use_enchant", Particle.ENCHANT, 3, 0.24D, 0.28D, 0.24D, 0.02D);
    public static final SharedParticleDefinition CONSUMABLE_USE_MOVE_ALLOWANCE_COMPOSTER =
        new SharedParticleDefinition("consumable_use_move_allowance_composter", Particle.COMPOSTER, 1, 0.0D, 0.0D, 0.0D, 0.0D);
    public static final SharedParticleDefinition HOOKSHOT_TRAIL =
        new SharedParticleDefinition("hookshot_trail", Particle.ELECTRIC_SPARK, 1, 0.01D, 0.01D, 0.01D, 0.0D);
    public static final SharedParticleDefinition HOOKSHOT_ANCHOR =
        new SharedParticleDefinition("hookshot_anchor", Particle.CRIT, 8, 0.12D, 0.12D, 0.12D, 0.04D);
    public static final SharedParticleDefinition SKILLTREE_TARGET_ENCHANT =
        new SharedParticleDefinition("skilltree_target_enchant", Particle.ENCHANT, 2, 0.10D, 0.10D, 0.10D, 0.01D);
    public static final SharedParticleDefinition SKILLTREE_TARGET_LOCKED_DUST =
        new SharedParticleDefinition(
            "skilltree_target_locked_dust",
            Particle.DUST,
            2,
            0.03D,
            0.03D,
            0.03D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(180, 235, 255), 0.7F)
        );
    public static final SharedParticleDefinition SKILLTREE_TARGET_UNLOCKED_DUST =
        new SharedParticleDefinition(
            "skilltree_target_unlocked_dust",
            Particle.DUST,
            2,
            0.03D,
            0.03D,
            0.03D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 214, 92), 0.78F)
        );
    public static final SharedParticleDefinition SKILLTREE_TARGET_DENIED_DUST =
        new SharedParticleDefinition(
            "skilltree_target_denied_dust",
            Particle.DUST,
            2,
            0.03D,
            0.03D,
            0.03D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 120, 120), 0.68F)
        );
    public static final SharedParticleDefinition SKILLTREE_EDGE_ADMIN_DUST =
        new SharedParticleDefinition(
            "skilltree_edge_admin_dust",
            Particle.DUST,
            1,
            0.015D,
            0.015D,
            0.015D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 220, 80), 1.1F)
        );
    public static final SharedParticleDefinition SKILLTREE_EDGE_LOCKED_DUST =
        new SharedParticleDefinition(
            "skilltree_edge_locked_dust",
            Particle.DUST,
            1,
            0.015D,
            0.015D,
            0.015D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 95, 95), 1.1F)
        );
    public static final SharedParticleDefinition SKILLTREE_EDGE_CONNECTED_DUST =
        new SharedParticleDefinition(
            "skilltree_edge_connected_dust",
            Particle.DUST,
            1,
            0.015D,
            0.015D,
            0.015D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(95, 175, 255), 1.1F)
        );
    public static final SharedParticleDefinition SKILLTREE_EDGE_UNLOCKED_DUST =
        new SharedParticleDefinition(
            "skilltree_edge_unlocked_dust",
            Particle.DUST,
            1,
            0.015D,
            0.015D,
            0.015D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(120, 255, 135), 1.1F)
        );
    public static final SharedParticleDefinition BEDROCK_WAYSTONE_LOCKED_DUST =
        new SharedParticleDefinition(
            "bedrock_waystone_locked_dust",
            Particle.DUST,
            1,
            0.02D,
            0.02D,
            0.02D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 95, 95), 1.2F)
        );
    public static final SharedParticleDefinition BEDROCK_WAYSTONE_UNLOCKED_DUST =
        new SharedParticleDefinition(
            "bedrock_waystone_unlocked_dust",
            Particle.DUST,
            1,
            0.02D,
            0.02D,
            0.02D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(100, 255, 220), 1.2F)
        );
    public static final SharedParticleDefinition MAGIC_PROJECTILE_CORE_DUST =
        new SharedParticleDefinition(
            "magic_projectile_core_dust",
            Particle.DUST,
            3,
            0.03D,
            0.03D,
            0.03D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(170, 70, 255), 1.2F)
        );
    public static final SharedParticleDefinition MAGIC_IMPACT_ENCHANT =
        new SharedParticleDefinition("magic_impact_enchant", Particle.ENCHANT, 8, 0.12D, 0.12D, 0.12D, 0.05D);
    public static final SharedParticleDefinition MAGIC_IMPACT_DUST =
        new SharedParticleDefinition(
            "magic_impact_dust",
            Particle.DUST,
            8,
            0.08D,
            0.08D,
            0.08D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(170, 70, 255), 1.2F)
        );
    public static final SharedParticleDefinition WEAPON_ATTACK_DEFAULT =
        new SharedParticleDefinition("weapon_attack_default", Particle.CRIT, 10, 0.15D, 0.15D, 0.15D, 0.0D);
    public static final SharedParticleDefinition WEAPON_MAGIC_PROJECTILE_DEFAULT =
        new SharedParticleDefinition("weapon_magic_projectile_default", Particle.ENCHANT, 10, 0.05D, 0.05D, 0.05D, 0.0D);
    public static final SharedParticleDefinition WEAPON_SWORD_DUST =
        new SharedParticleDefinition(
            "weapon_sword_dust",
            Particle.DUST,
            3,
            0.08D,
            0.08D,
            0.08D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(185, 195, 205), 0.85F)
        );
    public static final SharedParticleDefinition WEAPON_HAMMER_DUST =
        new SharedParticleDefinition(
            "weapon_hammer_dust",
            Particle.DUST,
            5,
            0.18D,
            0.14D,
            0.18D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(205, 145, 70), 1.1F)
        );
    public static final SharedParticleDefinition WEAPON_SPEAR_CRIT =
        new SharedParticleDefinition("weapon_spear_crit", Particle.CRIT, 2, 0.025D, 0.025D, 0.025D, 0.02D);
    public static final SharedParticleDefinition WEAPON_LONG_BOW_DUST =
        new SharedParticleDefinition(
            "weapon_long_bow_dust",
            Particle.DUST,
            2,
            0.025D,
            0.025D,
            0.025D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(215, 190, 115), 0.85F)
        );
    public static final SharedParticleDefinition WEAPON_WAND_DUST =
        new SharedParticleDefinition(
            "weapon_wand_dust",
            Particle.DUST,
            2,
            0.018D,
            0.018D,
            0.018D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 225, 75), 0.7F)
        );
    public static final SharedParticleDefinition WEAPON_STAFF_DUST =
        new SharedParticleDefinition(
            "weapon_staff_dust",
            Particle.DUST,
            2,
            0.018D,
            0.018D,
            0.018D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(175, 85, 245), 0.75F)
        );
    public static final SharedParticleDefinition SKILL_SWORD_SWEEP =
        new SharedParticleDefinition("skill_sword_sweep", Particle.SWEEP_ATTACK, 1, 0.0D, 0.0D, 0.0D, 0.0D);
    public static final SharedParticleDefinition SKILL_SWORD_EDGE =
        new SharedParticleDefinition("skill_sword_edge", Particle.CRIT, 2, 0.04D, 0.04D, 0.04D, 0.02D);
    public static final SharedParticleDefinition SWORDSMAN_FLAME_RUSH_HORIZONTAL_DUST =
        new SharedParticleDefinition(
            "swordsman_flame_rush_horizontal_dust",
            Particle.DUST,
            12,
            0.08D,
            0.08D,
            0.08D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 125, 12), 1.8F)
        );
    public static final SharedParticleDefinition SWORDSMAN_FLAME_RUSH_HORIZONTAL_FLAME =
        new SharedParticleDefinition("swordsman_flame_rush_horizontal_flame", Particle.FLAME, 8, 0.08D, 0.08D, 0.08D, 0.025D);
    public static final SharedParticleDefinition SWORDSMAN_FLAME_RUSH_VERTICAL_DUST =
        new SharedParticleDefinition(
            "swordsman_flame_rush_vertical_dust",
            Particle.DUST,
            16,
            0.10D,
            0.14D,
            0.10D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 42, 8), 1.95F)
        );
    public static final SharedParticleDefinition SWORDSMAN_FLAME_RUSH_VERTICAL_FLAME =
        new SharedParticleDefinition("swordsman_flame_rush_vertical_flame", Particle.FLAME, 14, 0.12D, 0.18D, 0.12D, 0.04D);
    public static final SharedParticleDefinition SWORDSMAN_EXEPT_STAMP_CRIT =
        new SharedParticleDefinition("swordsman_exept_stamp_crit", Particle.CRIT, 18, 0.28D, 0.28D, 0.28D, 0.12D);
    public static final SharedParticleDefinition SWORDSMAN_EXEPT_STAMP_DUST =
        new SharedParticleDefinition(
            "swordsman_exept_stamp_dust",
            Particle.DUST,
            4,
            0.18D,
            0.05D,
            0.18D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(139, 90, 43), 1.4F)
        );
    public static final SharedParticleDefinition ADVENTURER_ASTRAL_EDGE_CRIT =
        new SharedParticleDefinition("adventurer_astral_edge_crit", Particle.CRIT, 3, 0.04D, 0.04D, 0.04D, 0.08D);
    public static final SharedParticleDefinition ADVENTURER_ASTRAL_EDGE_SPARK =
        new SharedParticleDefinition("adventurer_astral_edge_spark", Particle.ELECTRIC_SPARK, 2, 0.03D, 0.03D, 0.03D, 0.04D);
    public static final SharedParticleDefinition ADVENTURER_SMASH_CRIT =
        new SharedParticleDefinition("adventurer_smash_crit", Particle.CRIT, 5, 0.08D, 0.12D, 0.08D, 0.12D);
    public static final SharedParticleDefinition ADVENTURER_SMASH_SPARK =
        new SharedParticleDefinition("adventurer_smash_spark", Particle.ELECTRIC_SPARK, 3, 0.06D, 0.08D, 0.06D, 0.08D);
    public static final SharedParticleDefinition ADVENTURER_SMASH_SWEEP =
        new SharedParticleDefinition("adventurer_smash_sweep", Particle.SWEEP_ATTACK, 2, 0.0D, 0.0D, 0.0D, 0.0D);
    public static final SharedParticleDefinition ADVENTURER_MEDITATION_CHARGE =
        new SharedParticleDefinition("adventurer_meditation_charge", Particle.ENCHANT, 2, 0.10D, 0.14D, 0.10D, 0.01D);
    public static final SharedParticleDefinition ADVENTURER_MEDITATION_RING =
        new SharedParticleDefinition(
            "adventurer_meditation_ring",
            Particle.DUST,
            1,
            0.01D,
            0.01D,
            0.01D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(150, 220, 255), 0.9F)
        );
    public static final SharedParticleDefinition ADVENTURER_MEDITATION_AURA =
        new SharedParticleDefinition("adventurer_meditation_aura", Particle.ENCHANT, 1, 0.02D, 0.02D, 0.02D, 0.01D);
    public static final SharedParticleDefinition ADVENTURER_BLAST_ARROW_TRAIL =
        new SharedParticleDefinition("adventurer_blast_arrow_trail", Particle.CRIT, 1, 0.02D, 0.02D, 0.02D, 0.015D);
    public static final SharedParticleDefinition ADVENTURER_BLAST_ARROW_IMPACT =
        new SharedParticleDefinition("adventurer_blast_arrow_impact", Particle.ELECTRIC_SPARK, 10, 0.12D, 0.12D, 0.12D, 0.08D);
    public static final SharedParticleDefinition ADVENTURER_BLAST_ARROW_SHOCKWAVE =
        new SharedParticleDefinition("adventurer_blast_arrow_shockwave", Particle.CLOUD, 2, 0.03D, 0.03D, 0.03D, 0.01D);
    public static final SharedParticleDefinition SKILL_SWORD_GUARD_DUST =
        new SharedParticleDefinition(
            "skill_sword_guard_dust",
            Particle.DUST,
            1,
            0.02D,
            0.02D,
            0.02D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(105, 175, 230), 1.0F)
        );
    public static final SharedParticleDefinition SKILL_HUNTER_ARROW =
        new SharedParticleDefinition("skill_hunter_arrow", Particle.CRIT, 1, 0.02D, 0.02D, 0.02D, 0.01D);
    public static final SharedParticleDefinition SKILL_HUNTER_IMPACT =
        new SharedParticleDefinition("skill_hunter_impact", Particle.END_ROD, 3, 0.08D, 0.08D, 0.08D, 0.01D);
    public static final SharedParticleDefinition MOB_FOREST_SPIDER_WEB_TRAIL =
        new SharedParticleDefinition(
            "mob_forest_spider_web_trail",
            Particle.ITEM,
            1,
            0.0D,
            0.0D,
            0.0D,
            0.0D,
            new ItemStack(Material.COBWEB)
        );
    public static final SharedParticleDefinition MOB_FOREST_SPIDER_WEB_IMPACT =
        new SharedParticleDefinition(
            "mob_forest_spider_web_impact",
            Particle.ITEM,
            8,
            0.16D,
            0.16D,
            0.16D,
            0.0D,
            new ItemStack(Material.COBWEB)
        );
    public static final SharedParticleDefinition HUNTER_FADE_SHOT_STEP =
        new SharedParticleDefinition("hunter_fade_shot_step", Particle.CLOUD, 1, 0.04D, 0.02D, 0.04D, 0.01D);
    public static final SharedParticleDefinition SKILL_HUNTER_CRASH_ARROW_TRAIL =
        new SharedParticleDefinition(
            "skill_hunter_crash_arrow_trail",
            Particle.DUST,
            2,
            0.025D,
            0.025D,
            0.025D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(80, 220, 255), 1.1F)
        );
    public static final SharedParticleDefinition SKILL_HUNTER_CRASH_ARROW_IMPACT =
        new SharedParticleDefinition(
            "skill_hunter_crash_arrow_impact",
            Particle.DUST,
            8,
            0.12D,
            0.12D,
            0.12D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(150, 235, 255), 1.35F)
        );
    public static final SharedParticleDefinition SHARPSHOOTER_FIRE_ARROW_TRAIL =
        new SharedParticleDefinition(
            "sharpshooter_fire_arrow_trail",
            Particle.FLAME,
            5,
            0.10D,
            0.10D,
            0.10D,
            0.015D
        );
    public static final SharedParticleDefinition SHARPSHOOTER_FIRE_ARROW_IMPACT =
        new SharedParticleDefinition(
            "sharpshooter_fire_arrow_impact",
            Particle.FLAME,
            16,
            0.24D,
            0.24D,
            0.24D,
            0.025D
        );
    public static final SharedParticleDefinition SHARPSHOOTER_ICE_ARROW_TRAIL =
        new SharedParticleDefinition(
            "sharpshooter_ice_arrow_trail",
            Particle.DUST,
            5,
            0.10D,
            0.10D,
            0.10D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(105, 220, 255), 1.2F)
        );
    public static final SharedParticleDefinition SHARPSHOOTER_ICE_ARROW_IMPACT =
        new SharedParticleDefinition(
            "sharpshooter_ice_arrow_impact",
            Particle.SNOWFLAKE,
            14,
            0.24D,
            0.24D,
            0.24D,
            0.02D
        );
    public static final SharedParticleDefinition SHARPSHOOTER_SPREADING_AMBITION_TRAIL =
        new SharedParticleDefinition("sharpshooter_spreading_ambition_trail", Particle.DUST,
            7, 0.13D, 0.13D, 0.13D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(78, 205, 76), 1.35F));
    public static final SharedParticleDefinition SHARPSHOOTER_SPREADING_AMBITION_MUZZLE =
        new SharedParticleDefinition("sharpshooter_spreading_ambition_muzzle", Particle.COMPOSTER,
            20, 0.3D, 0.25D, 0.3D, 0.04D);
    public static final SharedParticleDefinition SHARPSHOOTER_SPREADING_AMBITION_IMPACT =
        new SharedParticleDefinition("sharpshooter_spreading_ambition_impact", Particle.HAPPY_VILLAGER,
            12, 0.3D, 0.3D, 0.3D, 0.03D);
    public static final SharedParticleDefinition SHARPSHOOTER_SPREADING_AMBITION_BURST =
        new SharedParticleDefinition("sharpshooter_spreading_ambition_burst", Particle.EXPLOSION,
            3, 0.22D, 0.18D, 0.22D, 0.0D);
    public static final SharedParticleDefinition SHARPSHOOTER_SPREADING_AMBITION_LEAVES =
        new SharedParticleDefinition("sharpshooter_spreading_ambition_leaves", Particle.COMPOSTER,
            36, 0.8D, 0.6D, 0.8D, 0.12D);
    public static final SharedParticleDefinition SHARPSHOOTER_SPREADING_AMBITION_BLOCK =
        new SharedParticleDefinition("sharpshooter_spreading_ambition_block", Particle.BLOCK,
            28, 0.7D, 0.45D, 0.7D, 0.08D, Material.MOSS_BLOCK.createBlockData());
    public static final SharedParticleDefinition SHARPSHOOTER_SPREADING_AMBITION_RING =
        new SharedParticleDefinition("sharpshooter_spreading_ambition_ring", Particle.DUST,
            2, 0.04D, 0.04D, 0.04D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(165, 240, 90), 1.65F));
    public static final SharedParticleDefinition SHARPSHOOTER_PHANTOM_SHOT_TRAIL =
        new SharedParticleDefinition(
            "sharpshooter_phantom_shot_trail", Particle.SOUL,
            7, 0.23D, 0.23D, 0.23D, 0.015D
        );
    public static final SharedParticleDefinition SHARPSHOOTER_PHANTOM_SHOT_IMPACT =
        new SharedParticleDefinition(
            "sharpshooter_phantom_shot_impact", Particle.REVERSE_PORTAL,
            18, 0.48D, 0.48D, 0.48D, 0.04D
        );
    public static final SharedParticleDefinition SHARPSHOOTER_PHANTOM_SHOT_RING =
        new SharedParticleDefinition(
            "sharpshooter_phantom_shot_ring", Particle.SOUL_FIRE_FLAME,
            1, 0.02D, 0.02D, 0.02D, 0.0D
        );

    public static final SharedParticleDefinition SHARPSHOOTER_HORIZON_GOLD =
        new SharedParticleDefinition("sharpshooter_horizon_gold", Particle.DUST,
            1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 206, 101), 1.25F));
    public static final SharedParticleDefinition SHARPSHOOTER_HORIZON_WHITE =
        new SharedParticleDefinition("sharpshooter_horizon_white", Particle.DUST,
            1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(245, 250, 232), 1.0F));
    public static final SharedParticleDefinition SHARPSHOOTER_HORIZON_TRAIL =
        new SharedParticleDefinition("sharpshooter_horizon_trail", Particle.END_ROD,
            2, 0.03D, 0.03D, 0.03D, 0.0D);
    public static final SharedParticleDefinition SHARPSHOOTER_HORIZON_IMPACT =
        new SharedParticleDefinition("sharpshooter_horizon_impact", Particle.CRIT,
            6, 0.15D, 0.15D, 0.15D, 0.04D);

    public static final SharedParticleDefinition SHARPSHOOTER_PARADOX_FIRE =
        new SharedParticleDefinition("sharpshooter_paradox_fire", Particle.DUST,
            1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 97, 39), 1.15F));
    public static final SharedParticleDefinition SHARPSHOOTER_PARADOX_ICE =
        new SharedParticleDefinition("sharpshooter_paradox_ice", Particle.DUST,
            1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(84, 220, 255), 1.15F));
    public static final SharedParticleDefinition SHARPSHOOTER_PARADOX_TRAIL =
        new SharedParticleDefinition("sharpshooter_paradox_trail", Particle.ENCHANT,
            3, 0.09D, 0.09D, 0.09D, 0.0D);
    public static final SharedParticleDefinition SHARPSHOOTER_PARADOX_IMPACT =
        new SharedParticleDefinition("sharpshooter_paradox_impact", Particle.FLASH,
            1, 0.0D, 0.0D, 0.0D, 0.0D, Color.WHITE);

    public static final SharedParticleDefinition SHARPSHOOTER_REFRAIN_GOLD =
        new SharedParticleDefinition("sharpshooter_refrain_gold", Particle.DUST,
            1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 216, 80), 1.15F));
    public static final SharedParticleDefinition SHARPSHOOTER_REFRAIN_GREEN =
        new SharedParticleDefinition("sharpshooter_refrain_green", Particle.DUST,
            1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(123, 239, 125), 1.0F));
    public static final SharedParticleDefinition SHARPSHOOTER_REFRAIN_TRAIL =
        new SharedParticleDefinition("sharpshooter_refrain_trail", Particle.CRIT,
            2, 0.06D, 0.06D, 0.06D, 0.0D);
    public static final SharedParticleDefinition SHARPSHOOTER_REFRAIN_IMPACT =
        new SharedParticleDefinition("sharpshooter_refrain_impact", Particle.ENCHANTED_HIT,
            6, 0.2D, 0.2D, 0.2D, 0.0D);

    public static final SharedParticleDefinition SHARPSHOOTER_FROST_GARDEN_BLUE =
        new SharedParticleDefinition("sharpshooter_frost_garden_blue", Particle.DUST,
            1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(90, 205, 255), 1.1F));
    public static final SharedParticleDefinition SHARPSHOOTER_FROST_GARDEN_WHITE =
        new SharedParticleDefinition("sharpshooter_frost_garden_white", Particle.DUST,
            1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(235, 250, 255), 1.0F));
    public static final SharedParticleDefinition SHARPSHOOTER_FROST_GARDEN_BURST =
        new SharedParticleDefinition("sharpshooter_frost_garden_burst", Particle.SNOWFLAKE,
            12, 0.5D, 0.35D, 0.5D, 0.02D);
    public static final SharedParticleDefinition SHARPSHOOTER_PHANTOM_SHOT_RECOVERY =
        new SharedParticleDefinition(
            "sharpshooter_phantom_shot_recovery", Particle.END_ROD,
            10, 0.28D, 0.35D, 0.28D, 0.01D
        );
    public static final SharedParticleDefinition SKILL_HUNTER_TRAP_DUST =
        new SharedParticleDefinition(
            "skill_hunter_trap_dust",
            Particle.DUST,
            1,
            0.02D,
            0.02D,
            0.02D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(120, 175, 80), 0.9F)
        );
    public static final SharedParticleDefinition HUNTER_HEAL_ARROW_TRAIL =
        new SharedParticleDefinition(
            "hunter_heal_arrow_trail",
            Particle.DUST,
            2,
            0.025D,
            0.025D,
            0.025D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(80, 255, 120), 1.15F)
        );
    public static final SharedParticleDefinition HUNTER_HEAL_ARROW_IMPACT =
        new SharedParticleDefinition(
            "hunter_heal_arrow_impact",
            Particle.DUST,
            10,
            0.16D,
            0.20D,
            0.16D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(70, 245, 105), 1.35F)
        );
    public static final SharedParticleDefinition HUNTER_HEAL_ARROW_AREA =
        new SharedParticleDefinition(
            "hunter_heal_arrow_area",
            Particle.DUST,
            2,
            0.02D,
            0.02D,
            0.02D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(105, 255, 135), 1.0F)
        );
    public static final SharedParticleDefinition HUNTER_HEAL_ARROW_HEAL =
        new SharedParticleDefinition(
            "hunter_heal_arrow_heal",
            Particle.HAPPY_VILLAGER,
            8,
            0.24D,
            0.42D,
            0.24D,
            0.02D
        );
    public static final SharedParticleDefinition MAGE_HEAL_AURA_RING =
        new SharedParticleDefinition(
            "mage_heal_aura_ring",
            Particle.DUST,
            2,
            0.02D,
            0.02D,
            0.02D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(220, 130, 255), 1.1F)
        );
    public static final SharedParticleDefinition MAGE_HEAL_AURA_PULSE =
        new SharedParticleDefinition(
            "mage_heal_aura_pulse",
            Particle.ENCHANT,
            18,
            0.45D,
            0.65D,
            0.45D,
            0.05D
        );
    public static final SharedParticleDefinition MAGE_HEAL_AURA_HEAL =
        new SharedParticleDefinition(
            "mage_heal_aura_heal",
            Particle.HAPPY_VILLAGER,
            6,
            0.20D,
            0.35D,
            0.20D,
            0.02D
        );
    public static final SharedParticleDefinition SKILL_MAGE_FIRE =
        new SharedParticleDefinition("skill_mage_fire", Particle.FLAME, 2, 0.06D, 0.06D, 0.06D, 0.01D);
    public static final SharedParticleDefinition WIZARD_METEOR_SIGIL_RING =
        new SharedParticleDefinition(
            "wizard_meteor_sigil_ring", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 112, 10), 1.35F)
        );
    public static final SharedParticleDefinition WIZARD_SPELL_CORE =
        new SharedParticleDefinition("wizard_spell_core", Particle.END_ROD, 1, 0.025D, 0.025D, 0.025D, 0.0D);
    public static final SharedParticleDefinition WIZARD_ARCANE_BURST =
        new SharedParticleDefinition("wizard_arcane_burst", Particle.ENCHANT, 36, 0.7D, 0.6D, 0.7D, 0.15D);
    public static final SharedParticleDefinition WIZARD_METEOR_SHOCKWAVE =
        new SharedParticleDefinition("wizard_meteor_shockwave", Particle.FLAME, 1, 0.0D, 0.0D, 0.0D, 0.0D);
    public static final SharedParticleDefinition WIZARD_METEOR_SIGIL_RUNE =
        new SharedParticleDefinition(
            "wizard_meteor_sigil_rune", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 45, 12), 1.5F)
        );
    public static final SharedParticleDefinition BIND_CIRCLE_LOCK =
        new SharedParticleDefinition(
            "bind_circle_lock", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(245, 35, 90), 1.35F)
        );
    public static final SharedParticleDefinition BIND_CIRCLE_RED =
        new SharedParticleDefinition(
            "bind_circle_red", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 18, 35), 1.55F)
        );
    public static final SharedParticleDefinition BIND_CIRCLE_WHITE =
        new SharedParticleDefinition(
            "bind_circle_white", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(245, 224, 255), 1.25F)
        );
    public static final SharedParticleDefinition BIND_CIRCLE_MAGENTA =
        new SharedParticleDefinition(
            "bind_circle_magenta", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(225, 38, 220), 1.1F)
        );
    public static final SharedParticleDefinition WIZARD_METEOR_TRAIL_FLAME =
        new SharedParticleDefinition("wizard_meteor_trail_flame", Particle.FLAME, 12, 0.48D, 0.48D, 0.48D, 0.04D);
    public static final SharedParticleDefinition WIZARD_METEOR_TRAIL_SMOKE =
        new SharedParticleDefinition("wizard_meteor_trail_smoke", Particle.LARGE_SMOKE, 6, 0.36D, 0.36D, 0.36D, 0.03D);
    public static final SharedParticleDefinition WIZARD_METEOR_EXPLOSION =
        new SharedParticleDefinition("wizard_meteor_explosion", Particle.EXPLOSION, 8, 2.1D, 1.5D, 2.1D, 0.0D);
    public static final SharedParticleDefinition WIZARD_METEOR_FLAME_BURST =
        new SharedParticleDefinition("wizard_meteor_flame_burst", Particle.FLAME, 72, 2.6D, 1.4D, 2.6D, 0.16D);
    public static final SharedParticleDefinition WIZARD_METEOR_SMOKE_BURST =
        new SharedParticleDefinition("wizard_meteor_smoke_burst", Particle.LARGE_SMOKE, 42, 2.4D, 1.5D, 2.4D, 0.10D);
    public static final SharedParticleDefinition MAGE_FIREBALL_TRAIL =
        new SharedParticleDefinition(
            "mage_fireball_trail",
            Particle.DUST,
            12,
            0.14D,
            0.14D,
            0.14D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 125, 12), 1.35F)
        );
    public static final SharedParticleDefinition MAGE_FIREBALL_IMPACT =
        new SharedParticleDefinition(
            "mage_fireball_impact",
            Particle.DUST,
            18,
            0.22D,
            0.22D,
            0.22D,
            0.03D,
            new Particle.DustOptions(Color.fromRGB(255, 58, 10), 1.65F)
        );
    public static final SharedParticleDefinition MAGE_FROST_BALL_TRAIL =
        new SharedParticleDefinition(
            "mage_frost_ball_trail",
            Particle.DUST,
            12,
            0.14D,
            0.14D,
            0.14D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(105, 205, 255), 1.35F)
        );
    public static final SharedParticleDefinition MAGE_FROST_BALL_IMPACT =
        new SharedParticleDefinition(
            "mage_frost_ball_impact",
            Particle.DUST,
            18,
            0.22D,
            0.22D,
            0.22D,
            0.03D,
            new Particle.DustOptions(Color.fromRGB(190, 240, 255), 1.65F)
        );
    public static final SharedParticleDefinition SKILL_MAGE_ICE =
        new SharedParticleDefinition("skill_mage_ice", Particle.SNOWFLAKE, 2, 0.06D, 0.06D, 0.06D, 0.01D);
    public static final SharedParticleDefinition MAGE_FROST_BLIZZARD =
        new SharedParticleDefinition(
            "mage_frost_blizzard",
            Particle.DUST,
            1,
            0.03D,
            0.03D,
            0.03D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(90, 215, 255), 1.15F)
        );
    public static final SharedParticleDefinition SKILL_MAGE_LIGHTNING =
        new SharedParticleDefinition("skill_mage_lightning", Particle.ELECTRIC_SPARK, 2, 0.06D, 0.06D, 0.06D, 0.02D);
    public static final SharedParticleDefinition WIZARD_STORM_CHAIN_CORE =
        new SharedParticleDefinition(
            "wizard_storm_chain_core", Particle.DUST_COLOR_TRANSITION, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustTransition(Color.fromRGB(255, 255, 245), Color.fromRGB(255, 232, 110), 1.35F)
        );
    public static final SharedParticleDefinition WIZARD_STORM_CHAIN_GLOW =
        new SharedParticleDefinition(
            "wizard_storm_chain_glow", Particle.DUST, 1, 0.025D, 0.025D, 0.025D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 196, 45), 1.65F)
        );
    public static final SharedParticleDefinition WIZARD_STORM_CHAIN_AFTERGLOW =
        new SharedParticleDefinition(
            "wizard_storm_chain_afterglow", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(230, 180, 65), 0.8F)
        );
    public static final SharedParticleDefinition WIZARD_STORM_CHAIN_SPARK =
        new SharedParticleDefinition(
            "wizard_storm_chain_spark", Particle.ELECTRIC_SPARK, 1, 0.025D, 0.025D, 0.025D, 0.025D
        );
    public static final SharedParticleDefinition WIZARD_STORM_CHAIN_IMPACT =
        new SharedParticleDefinition(
            "wizard_storm_chain_impact", Particle.ELECTRIC_SPARK, 24, 0.3D, 0.45D, 0.3D, 0.07D
        );
    public static final SharedParticleDefinition WIZARD_STORM_CHAIN_CHARGE =
        new SharedParticleDefinition(
            "wizard_storm_chain_charge", Particle.DUST_COLOR_TRANSITION, 18, 0.15D, 0.18D, 0.15D, 0.0D,
            new Particle.DustTransition(Color.fromRGB(255, 218, 90), Color.fromRGB(255, 255, 245), 1.25F)
        );
    public static final SharedParticleDefinition WIZARD_LIGHTNING_STRIKE_CORE =
        new SharedParticleDefinition(
            "wizard_lightning_strike_core", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(245, 250, 255), 1.45F)
        );
    public static final SharedParticleDefinition WIZARD_LIGHTNING_STRIKE_GLOW =
        new SharedParticleDefinition(
            "wizard_lightning_strike_glow", Particle.DUST, 1, 0.05D, 0.05D, 0.05D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(75, 185, 255), 1.15F)
        );
    public static final SharedParticleDefinition WIZARD_LIGHTNING_STRIKE_SPARK =
        new SharedParticleDefinition(
            "wizard_lightning_strike_spark", Particle.ELECTRIC_SPARK, 1, 0.04D, 0.04D, 0.04D, 0.02D
        );
    public static final SharedParticleDefinition WIZARD_LIGHTNING_STRIKE_IMPACT =
        new SharedParticleDefinition(
            "wizard_lightning_strike_impact", Particle.ELECTRIC_SPARK, 18, 0.4D, 0.2D, 0.4D, 0.1D
        );
    public static final SharedParticleDefinition WIZARD_EMULATE_SPARK =
        new SharedParticleDefinition("wizard_emulate_spark", Particle.SCULK_CHARGE_POP, 2, 0.08D, 0.08D, 0.08D, 0.0D);
    public static final SharedParticleDefinition WIZARD_EMULATE_SPARK_FIREWORK =
        new SharedParticleDefinition(
            "wizard_emulate_spark_firework", Particle.FIREWORK, 1, 0.0D, 0.0D, 0.0D, 0.0D
        );
    public static final SharedParticleDefinition WIZARD_ELEMENTAL_BALL_TRAIL =
        new SharedParticleDefinition(
            "wizard_elemental_ball_trail", Particle.DUST_COLOR_TRANSITION,
            10, 0.17D, 0.17D, 0.17D, 0.0D,
            new Particle.DustTransition(Color.fromRGB(255, 120, 55), Color.fromRGB(105, 205, 255), 1.45F)
        );
    public static final SharedParticleDefinition WIZARD_ELEMENTAL_BALL_IMPACT =
        new SharedParticleDefinition(
            "wizard_elemental_ball_impact", Particle.DUST_COLOR_TRANSITION,
            18, 0.35D, 0.35D, 0.35D, 0.025D,
            new Particle.DustTransition(Color.fromRGB(255, 215, 95), Color.fromRGB(180, 105, 255), 1.65F)
        );
    public static final SharedParticleDefinition WIZARD_ELEMENTAL_BALL_FLAME =
        new SharedParticleDefinition("wizard_elemental_ball_flame", Particle.FLAME, 8, 0.25D, 0.25D, 0.25D, 0.02D);
    public static final SharedParticleDefinition WIZARD_ELEMENTAL_BALL_FROST =
        new SharedParticleDefinition("wizard_elemental_ball_frost", Particle.SNOWFLAKE, 8, 0.25D, 0.25D, 0.25D, 0.02D);
    public static final SharedParticleDefinition WIZARD_ELEMENTAL_BALL_SPARK =
        new SharedParticleDefinition("wizard_elemental_ball_spark", Particle.ELECTRIC_SPARK, 8, 0.25D, 0.25D, 0.25D, 0.03D);
    public static final SharedParticleDefinition WIZARD_ELEMENTAL_BALL_RING =
        new SharedParticleDefinition(
            "wizard_elemental_ball_ring", Particle.DUST,
            1, 0.01D, 0.01D, 0.01D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(245, 235, 255), 1.05F)
        );
    public static final SharedParticleDefinition SKILL_MAGE_ARCANE_DUST =
        new SharedParticleDefinition(
            "skill_mage_arcane_dust",
            Particle.DUST,
            1,
            0.02D,
            0.02D,
            0.02D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(175, 95, 245), 1.0F)
        );
    public static final SharedParticleDefinition SKILL_MAGE_PORTAL =
        new SharedParticleDefinition("skill_mage_portal", Particle.PORTAL, 5, 0.14D, 0.22D, 0.14D, 0.05D);
    /** アーケインランスの交差する三条。拡散させず軌道の輪郭を保ちます。 */
    public static final SharedParticleDefinition WIZARD_ARCANE_LANCE_VIOLET =
        new SharedParticleDefinition("wizard_arcane_lance_violet", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(185, 85, 255), 1.15F));
    public static final SharedParticleDefinition WIZARD_ARCANE_LANCE_AZURE =
        new SharedParticleDefinition("wizard_arcane_lance_azure", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(115, 145, 255), 1.05F));
    public static final SharedParticleDefinition WIZARD_ARCANE_LANCE_WHITE =
        new SharedParticleDefinition("wizard_arcane_lance_white", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(240, 215, 255), 0.9F));
    public static final SharedParticleDefinition WIZARD_ARCANE_LANCE_SPARK =
        new SharedParticleDefinition("wizard_arcane_lance_spark", Particle.END_ROD, 1, 0.0D, 0.0D, 0.0D, 0.0D);
    public static final SharedParticleDefinition WIZARD_ARCANE_LANCE_BURST =
        new SharedParticleDefinition("wizard_arcane_lance_burst", Particle.END_ROD, 1, 0.0D, 0.0D, 0.0D, 0.0D);
    public static final SharedParticleDefinition WIZARD_PRISM_CORE_DUST =
        new SharedParticleDefinition("wizard_prism_core_dust", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(187, 125, 255), 1.1F));
    /** オーバーロードの収束軌道と爆発の輪郭を描く紫の魔力。 */
    public static final SharedParticleDefinition WIZARD_OVERLOAD_ARC =
        new SharedParticleDefinition("wizard_overload_arc", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(164, 65, 245), 1.45F));
    /** 圧縮した魔力の核と衝撃波を描く明るい紫。 */
    public static final SharedParticleDefinition WIZARD_OVERLOAD_CORE =
        new SharedParticleDefinition("wizard_overload_core", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(234, 205, 255), 1.25F));
    /** 高MP増幅時だけ重ねる白紫の太い輪郭。 */
    public static final SharedParticleDefinition WIZARD_OVERLOAD_EMPOWERED =
        new SharedParticleDefinition("wizard_overload_empowered", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 235, 255), 1.7F));
    public static final SharedParticleDefinition WIZARD_OVERLOAD_BURST =
        new SharedParticleDefinition("wizard_overload_burst", Particle.DUST_COLOR_TRANSITION,
            42, 0.75D, 0.65D, 0.75D, 0.04D,
            new Particle.DustTransition(Color.fromRGB(238, 215, 255), Color.fromRGB(132, 38, 220), 1.65F));
    public static final SharedParticleDefinition WIZARD_OVERLOAD_FLASH =
        new SharedParticleDefinition("wizard_overload_flash", Particle.FLASH, 1,
            0.0D, 0.0D, 0.0D, 0.0D, Color.fromRGB(225, 185, 255));
    public static final SharedParticleDefinition WIZARD_OVERLOAD_MOTE =
        new SharedParticleDefinition("wizard_overload_mote", Particle.END_ROD, 1,
            0.015D, 0.015D, 0.015D, 0.01D);
    public static final SharedParticleDefinition WIZARD_OVERLOAD_RESIDUE =
        new SharedParticleDefinition("wizard_overload_residue", Particle.REVERSE_PORTAL, 12,
            0.35D, 0.5D, 0.35D, 0.02D);
    public static final SharedParticleDefinition WIZARD_PRISM_FIRE_DUST =
        new SharedParticleDefinition("wizard_prism_fire_dust", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 135, 54), 1.1F));
    public static final SharedParticleDefinition WIZARD_PRISM_ICE_DUST =
        new SharedParticleDefinition("wizard_prism_ice_dust", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(107, 217, 255), 1.1F));
    public static final SharedParticleDefinition WIZARD_RIME_SIGIL =
        new SharedParticleDefinition("wizard_rime_sigil", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(220, 250, 255), 1.2F));
    public static final SharedParticleDefinition WIZARD_RIME_WAVE =
        new SharedParticleDefinition("wizard_rime_wave", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(72, 185, 255), 1.6F));
    public static final SharedParticleDefinition WIZARD_RIME_SNOW =
        new SharedParticleDefinition("wizard_rime_snow", Particle.SNOWFLAKE, 2, 0.14D, 0.30D, 0.14D, 0.02D);
    public static final SharedParticleDefinition WIZARD_RIME_BURST =
        new SharedParticleDefinition("wizard_rime_burst", Particle.SNOWFLAKE, 32, 0.75D, 0.45D, 0.75D, 0.06D);
    public static final SharedParticleDefinition WIZARD_RIME_HIT =
        new SharedParticleDefinition("wizard_rime_hit", Particle.BLOCK, 18, 0.35D, 0.55D, 0.35D, 0.12D,
            Material.PACKED_ICE.createBlockData());
    public static final SharedParticleDefinition WIZARD_RIME_SHATTER =
        new SharedParticleDefinition("wizard_rime_shatter", Particle.BLOCK, 16, 0.25D, 0.45D, 0.25D, 0.10D,
            Material.BLUE_ICE.createBlockData());
    public static final SharedParticleDefinition WIZARD_RIME_STEAM =
        new SharedParticleDefinition("wizard_rime_steam", Particle.CLOUD, 12, 0.30D, 0.40D, 0.30D, 0.04D);
    /** マナヴェールの回転する薄い魔力殻。 */
    public static final SharedParticleDefinition WIZARD_MANA_VEIL_SHELL =
        new SharedParticleDefinition("wizard_mana_veil_shell", Particle.DUST, 1, 0.0D, 0.0D, 0.0D, 0.0D,
            new Particle.DustOptions(Color.fromRGB(115, 185, 255), 0.75F));
    /** マナヴェールのMP再生を示す上昇光。 */
    public static final SharedParticleDefinition WIZARD_MANA_VEIL_RECOVERY =
        new SharedParticleDefinition("wizard_mana_veil_recovery", Particle.END_ROD, 1, 0.0D, 0.0D, 0.0D, 0.0D);
    public static final SharedParticleDefinition LEVEL_UP_GOLD =
        levelUpDust("level_up_gold", Color.fromRGB(255, 211, 110), 1.10F);
    public static final SharedParticleDefinition LEVEL_UP_AMBER =
        levelUpDust("level_up_amber", Color.fromRGB(243, 151, 46), 0.78F);
    public static final SharedParticleDefinition LEVEL_UP_BLUE =
        levelUpDust("level_up_blue", Color.fromRGB(90, 156, 248), 0.78F);
    public static final SharedParticleDefinition LEVEL_UP_AQUA =
        levelUpDust("level_up_aqua", Color.fromRGB(137, 225, 255), 0.65F);
    public static final SharedParticleDefinition LEVEL_UP_VIOLET =
        levelUpDust("level_up_violet", Color.fromRGB(205, 154, 255), 0.75F);
    public static final SharedParticleDefinition LEVEL_UP_LAVENDER =
        levelUpDust("level_up_lavender", Color.fromRGB(235, 212, 255), 0.68F);
    /** レベルアップの輪郭を、地点ごとに1粒の色付きダストで描きます。 */
    private static SharedParticleDefinition levelUpDust(String id, Color color, float size) {
        return new SharedParticleDefinition(id, Particle.DUST, 1, 0, 0, 0, 0,
            new Particle.DustOptions(color, size));
    }

    public static final SharedParticleDefinition CLASS_LEVEL_UP_DUST =
        new SharedParticleDefinition(
            "class_level_up_dust",
            Particle.DUST,
            28,
            0.45D,
            0.85D,
            0.45D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(80, 220, 255), 1.25F)
        );
    public static final SharedParticleDefinition CLASS_LEVEL_UP_ENCHANT =
        new SharedParticleDefinition("class_level_up_enchant", Particle.ENCHANT, 24, 0.55D, 0.95D, 0.55D, 0.06D);
    public static final SharedParticleDefinition PLAYER_LEVEL_UP_TOTEM =
        new SharedParticleDefinition("player_level_up_totem", Particle.TOTEM_OF_UNDYING, 54, 0.7D, 1.1D, 0.7D, 0.08D);
    public static final SharedParticleDefinition PLAYER_LEVEL_UP_END_ROD =
        new SharedParticleDefinition("player_level_up_end_rod", Particle.END_ROD, 36, 0.55D, 1.0D, 0.55D, 0.04D);
    public static final SharedParticleDefinition TELEPORTER_UNLOCK_RING_END_ROD =
        new SharedParticleDefinition("teleporter_unlock_ring_end_rod", Particle.END_ROD, 1, 0.0D, 0.0D, 0.0D, 0.0D);
    public static final SharedParticleDefinition TELEPORTER_UNLOCK_ENCHANT =
        new SharedParticleDefinition("teleporter_unlock_enchant", Particle.ENCHANT, 18, 0.34D, 0.42D, 0.34D, 0.04D);
    public static final SharedParticleDefinition TELEPORTER_UNLOCK_DUST =
        new SharedParticleDefinition(
            "teleporter_unlock_dust",
            Particle.DUST,
            14,
            0.24D,
            0.32D,
            0.24D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(110, 240, 255), 0.95F)
        );
    public static final SharedParticleDefinition CONDITION_BURNING_FLAME =
        new SharedParticleDefinition("condition_burning_flame", Particle.FLAME, 4, 0.22D, 0.32D, 0.22D, 0.01D);
    public static final SharedParticleDefinition CONDITION_POISON_DUST =
        new SharedParticleDefinition(
            "condition_poison_dust",
            Particle.DUST,
            8,
            0.24D,
            0.32D,
            0.24D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(100, 235, 70), 1.05F)
        );
    public static final SharedParticleDefinition CONDITION_ICE_DUST =
        new SharedParticleDefinition(
            "condition_ice_dust",
            Particle.DUST,
            4,
            0.20D,
            0.24D,
            0.20D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(125, 220, 255), 0.9F)
        );
    public static final SharedParticleDefinition CONDITION_SHOCKED_SPARK =
        new SharedParticleDefinition("condition_shocked_spark", Particle.ELECTRIC_SPARK, 10, 0.28D, 0.42D, 0.28D, 0.035D);
    public static final SharedParticleDefinition SKILL_PALADIN_HOLY_SMITE_DUST =
        new SharedParticleDefinition(
            "skill_paladin_holy_smite_dust",
            Particle.DUST,
            1,
            0.0D,
            0.0D,
            0.0D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 250, 225), 1.10F)
        );
    public static final SharedParticleDefinition SKILL_PALADIN_HOLY_PILLAR_GOLD =
        new SharedParticleDefinition(
            "skill_paladin_holy_pillar_gold",
            Particle.DUST,
            1,
            0.0D,
            0.0D,
            0.0D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 220, 125), 0.80F)
        );
    public static final SharedParticleDefinition SKILL_PALADIN_HOLY_PILLAR_SPARK =
        new SharedParticleDefinition("skill_paladin_holy_pillar_spark", Particle.END_ROD, 1, 0.0D, 0.0D, 0.0D, 0.0D);
    public static final SharedParticleDefinition SKILL_PALADIN_HOLY_CONTROL_RING =
        new SharedParticleDefinition(
            "skill_paladin_holy_control_ring",
            Particle.DUST,
            1,
            0.0D,
            0.0D,
            0.0D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(255, 210, 45), 1.10F)
        );
    public static final SharedParticleDefinition SKILL_PALADIN_DIVINE_CHASER_DUST =
        new SharedParticleDefinition(
            "skill_paladin_divine_chaser_dust",
            Particle.DUST,
            1,
            0.0D,
            0.0D,
            0.0D,
            0.0D,
            new Particle.DustOptions(Color.WHITE, 1.10F)
        );
    public static final SharedParticleDefinition SKILL_PALADIN_DIVINE_CHASER_END_ROD =
        new SharedParticleDefinition(
            "skill_paladin_divine_chaser_end_rod",
            Particle.END_ROD,
            1,
            0.01D,
            0.01D,
            0.01D,
            0.0D
        );
    public static final SharedParticleDefinition SKILL_PALADIN_HOLY_SMASH_DUST =
        new SharedParticleDefinition(
            "skill_paladin_holy_smash_dust",
            Particle.DUST,
            10,
            0.035D,
            0.035D,
            0.035D,
            0.0D,
            new Particle.DustOptions(Color.WHITE, 1.45F)
        );
    public static final SharedParticleDefinition SKILL_PALADIN_HOLY_SMASH_END_ROD =
        new SharedParticleDefinition("skill_paladin_holy_smash_end_rod", Particle.END_ROD, 3, 0.04D, 0.04D, 0.04D, 0.02D);
    public static final SharedParticleDefinition SKILL_PALADIN_HOLY_SMASH_DEFENSE_DOWN_DUST =
        new SharedParticleDefinition(
            "skill_paladin_holy_smash_defense_down_dust",
            Particle.DUST,
            1,
            0.0D,
            0.0D,
            0.0D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(105, 110, 125), 1.20F)
        );
    public static final SharedParticleDefinition SKILL_PALADIN_SHIELD_BASH_DUST =
        new SharedParticleDefinition(
            "skill_paladin_shield_bash_dust",
            Particle.DUST,
            1,
            0.0D,
            0.0D,
            0.0D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(95, 220, 255), 0.95F)
        );
    public static final SharedParticleDefinition SKILL_PALADIN_SHIELD_BASH_CRIT =
        new SharedParticleDefinition("skill_paladin_shield_bash_crit", Particle.CRIT, 1, 0.01D, 0.01D, 0.01D, 0.0D);
    public static final SharedParticleDefinition SKILL_PALADIN_SHIELD_IMPACT_DUST =
        new SharedParticleDefinition(
            "skill_paladin_shield_impact_dust",
            Particle.DUST,
            1,
            0.01D,
            0.01D,
            0.01D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(80, 195, 255), 1.35F)
        );
    public static final SharedParticleDefinition SKILL_PALADIN_SHIELD_IMPACT_EXPLOSION =
        new SharedParticleDefinition("skill_paladin_shield_impact_explosion", Particle.EXPLOSION, 4, 0.35D, 0.25D, 0.35D, 0.0D);
    public static final SharedParticleDefinition SKILL_PALADIN_SHIELD_IMPACT_SPARK =
        new SharedParticleDefinition("skill_paladin_shield_impact_spark", Particle.ELECTRIC_SPARK, 1, 0.03D, 0.03D, 0.03D, 0.04D);
    public static final SharedParticleDefinition SKILL_PALADIN_SHIELD_IMPACT_FLASH =
        new SharedParticleDefinition("skill_paladin_shield_impact_flash", Particle.FLASH, 1, 0.0D, 0.0D, 0.0D, 0.0D, Color.WHITE);
    public static final SharedParticleDefinition SKILL_PALADIN_SHIELD_IMPACT_DEFENSE_DOWN =
        new SharedParticleDefinition(
            "skill_paladin_shield_impact_defense_down",
            Particle.DUST,
            1,
            0.01D,
            0.01D,
            0.01D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(55, 155, 255), 1.25F)
        );
    public static final SharedParticleDefinition SKILL_PALADIN_FORTRESS_DUST =
        new SharedParticleDefinition(
            "skill_paladin_fortress_dust",
            Particle.DUST,
            1,
            0.01D,
            0.01D,
            0.01D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(45, 125, 175), 1.25F)
        );
    public static final SharedParticleDefinition SKILL_PALADIN_GUARDIAN_PROTECT_END_ROD =
        new SharedParticleDefinition("skill_paladin_guardian_protect_end_rod", Particle.END_ROD, 1, 0.01D, 0.01D, 0.01D, 0.0D);
    public static final SharedParticleDefinition SKILL_PALADIN_GUARDIAN_CHAIN_LINE =
        new SharedParticleDefinition(
            "skill_paladin_guardian_chain_line",
            Particle.DUST,
            1,
            0.0D,
            0.0D,
            0.0D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(35, 45, 55), 0.25F),
            false
        );
    public static final SharedParticleDefinition CONDITION_WEAKNESS_DUST =
        new SharedParticleDefinition(
            "condition_weakness_dust",
            Particle.DUST,
            4,
            0.20D,
            0.24D,
            0.20D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(110, 70, 130), 0.9F)
        );
    public static final SharedParticleDefinition CONDITION_HEALING_INHIBITION_DUST =
        new SharedParticleDefinition(
            "condition_healing_inhibition_dust",
            Particle.DUST,
            4,
            0.22D,
            0.26D,
            0.22D,
            0.0D,
            new Particle.DustOptions(Color.fromRGB(175, 30, 65), 0.95F)
        );
    private static final Map<String, Particle> PARTICLES = buildParticleMap();
    private static final Map<String, SharedParticleDefinition> DEFINITIONS = buildDefinitionMap();

    private SharedParticleDefinitions() {}

    /**
     * 統合版の粒子を小型ダストへ変換する追加データを返します。
     * 既存ダストの色を維持し、危険予告・安全地点・着弾を色で区別します。
     * @param particle Java版の粒子種別
     * @param data Java版の追加データ。不要な場合null
     * @return 統合版用の非nullなダスト追加データ。サイズは最大1です
     */
    public static @NotNull Particle.DustOptions bedrockDust(
        @NotNull Particle particle, @Nullable Object data
    ) {
        if (data instanceof Particle.DustOptions dust) {
            return dust.getSize() <= 1.0F ? dust : new Particle.DustOptions(dust.getColor(), 1.0F);
        }
        SharedParticleDefinition fallback = switch (particle) {
            case ANGRY_VILLAGER -> BEDROCK_WARNING;
            case HAPPY_VILLAGER, HEART -> BEDROCK_SAFE;
            case EXPLOSION, EXPLOSION_EMITTER, FLASH -> BEDROCK_IMPACT;
            default -> BEDROCK_NEUTRAL;
        };
        return (Particle.DustOptions) fallback.data();
    }

    /**
     * ダンジョンの表示ゲートを破壊した際の、ブロック材質に応じた破片パーティクル定義を返します。
     *
     * @param blockData 破壊する表示ゲートのブロックデータ
     * @return 表示ゲートの材質を反映した破片パーティクル定義
     */
    public static @NotNull SharedParticleDefinition dungeonGateReleaseBlock(@NotNull BlockData blockData) {
        return new SharedParticleDefinition(
            "dungeon_gate_release_block",
            Particle.BLOCK,
            18,
            0.32D,
            0.42D,
            0.32D,
            0.04D,
            blockData
        );
    }

    /**
     * 採集オブジェクトを破壊した際の、表示ブロック材質に応じた破片パーティクル定義を返します。
     *
     * @param blockData 破壊する採集オブジェクトの表示ブロックデータ
     * @return 採集オブジェクトの材質を反映した破片パーティクル定義
     */
    public static @NotNull SharedParticleDefinition gatheringBreakBlock(@NotNull BlockData blockData) {
        return new SharedParticleDefinition(
            "gathering_break_block",
            Particle.BLOCK,
            18,
            0.32D,
            0.42D,
            0.32D,
            0.04D,
            blockData
        );
    }

    /**
     * Mob が地面へ衝撃を与えた際に、地面材質の破片として表示する定義を返します。
     *
     * @param blockData 着地地点の地面ブロック材質
     * @return 地面材質を反映した破片パーティクル定義
     */
    public static @NotNull SharedParticleDefinition mobImpactBlock(@NotNull BlockData blockData) {
        return new SharedParticleDefinition(
            "mob_impact_block",
            Particle.BLOCK,
            24,
            0.42D,
            0.26D,
            0.42D,
            0.05D,
            blockData
        );
    }

    /**
     * 共通の正規化ルールでパーティクル種別を解決します。
     *
     * @param raw 入力文字列
     * @return 解決できたパーティクル。無効な場合は {@code null}
     */
    public static @Nullable Particle resolveParticle(@Nullable String raw) {
        String normalized = normalize(raw);
        return normalized == null ? null : PARTICLES.get(normalized);
    }

    /**
     * パーティクル名として有効かを判定します。
     *
     * @param raw 入力文字列
     * @return 有効な場合は {@code true}
     */
    public static boolean isSupportedParticle(@Nullable String raw) {
        return resolveParticle(raw) != null;
    }

    /**
     * パーティクル ID を、追加データを含む共通表示定義へ解決します。
     * <p>
     * 共有カスタム定義を優先し、追加データが不要な Bukkit パーティクルだけを
     * 既定の単一点表示として解決します。DUST など追加データを要求する種類は、
     * 色やサイズを持つ共有カスタム定義の ID で指定してください。
     *
     * @param raw パーティクル ID
     * @return 解決できた表示定義。無効または追加データ不足の場合は {@code null}
     */
    public static @Nullable SharedParticleDefinition resolveDefinition(@Nullable String raw) {
        String normalized = normalize(raw);
        if (normalized == null) {
            return null;
        }

        SharedParticleDefinition definition = DEFINITIONS.get(normalized);
        if (definition != null) {
            return definition;
        }

        Particle particle = PARTICLES.get(normalized);
        if (particle == null || particle.getDataType() != Void.class) {
            return null;
        }
        return new SharedParticleDefinition(normalized, particle, 1, 0.0D, 0.0D, 0.0D, 0.0D);
    }

    /**
     * コマンド入力に利用できるパーティクル ID の一覧を返します。
     *
     * @return 共有カスタム定義と追加データ不要な Bukkit パーティクルのソート済み ID
     */
    public static @NotNull List<String> getDefinitionIds() {
        Map<String, String> ids = new LinkedHashMap<>();
        DEFINITIONS.keySet().forEach(id -> ids.put(id, id));
        PARTICLES.forEach((id, particle) -> {
            if (particle.getDataType() == Void.class) {
                ids.put(id, id);
            }
        });
        return ids.keySet().stream().sorted(Comparator.naturalOrder()).toList();
    }

    private static @NotNull Map<String, Particle> buildParticleMap() {
        Map<String, Particle> resolved = new LinkedHashMap<>();
        for (Particle particle : Particle.values()) {
            resolved.put(normalize(particle.name()), particle);
        }
        return Map.copyOf(resolved);
    }

    private static @NotNull Map<String, SharedParticleDefinition> buildDefinitionMap() {
        Map<String, SharedParticleDefinition> definitions = new LinkedHashMap<>();
        try {
            for (Field field : SharedParticleDefinitions.class.getFields()) {
                if (field.getType() != SharedParticleDefinition.class) {
                    continue;
                }
                SharedParticleDefinition definition = (SharedParticleDefinition) field.get(null);
                definitions.put(normalize(definition.id()), definition);
            }
        } catch (IllegalAccessException exception) {
            throw new ExceptionInInitializerError(exception);
        }
        return Collections.unmodifiableMap(definitions);
    }

    private static @Nullable String normalize(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        String normalized = raw.trim()
            .replace(' ', '_')
            .replace('-', '_')
            .toLowerCase(Locale.ROOT);
        return normalized.isEmpty() ? null : normalized;
    }
}
