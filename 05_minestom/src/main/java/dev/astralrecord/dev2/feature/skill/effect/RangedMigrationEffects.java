package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Cast;
import java.util.Map;
import java.util.function.Predicate;
import net.minestom.server.entity.Player;
import net.minestom.server.particle.Particle;

/** 弓職の発動効果と、通常攻撃や移動入力から始まる効果を結ぶ。 */
public final class RangedMigrationEffects {
    static final String MASTERY = "sharpshooter_inheritance_mastery";

    private static final Map<String, Predicate<Cast>> HANDLERS = Map.ofEntries(
            Map.entry("sharpshooter_fire_arrow", cast -> SharpshooterMigrationEffects.elemental(cast, true)),
            Map.entry("sharpshooter_ice_arrow", cast -> SharpshooterMigrationEffects.elemental(cast, false)),
            Map.entry("sharpshooter_glacial_trap", SharpshooterMigrationEffects::glacialTrap),
            Map.entry("sharpshooter_phantom_shot", SharpshooterMigrationEffects::phantomShot),
            Map.entry("sharpshooter_spreading_ambition", SharpshooterMigrationEffects::ambition),
            Map.entry("sharpshooter_thermal_break", SharpshooterMigrationEffects::thermalBreak),
            Map.entry("phantom_archer_shadow_stitch", PhantomArcherMigrationEffects::shadowStitch),
            Map.entry("phantom_archer_soul_pierce", PhantomArcherMigrationEffects::soulPierce),
            Map.entry("phantom_archer_eclipse_shot", PhantomArcherMigrationEffects::eclipseShot),
            Map.entry("phantom_archer_dread_bloom", PhantomArcherMigrationEffects::dreadBloom),
            Map.entry("phantom_archer_echo_volley", PhantomArcherMigrationEffects::echoVolley),
            Map.entry("phantom_archer_spectral_sentry", PhantomArcherMigrationEffects::spectralSentry),
            Map.entry("phantom_archer_mist_retreat", PhantomArcherMigrationEffects::mistRetreat));

    private RangedMigrationEffects() {}

    public static boolean supports(String id) {
        return id != null && HANDLERS.containsKey(id);
    }

    static boolean execute(String id, Cast cast) {
        var handler = HANDLERS.get(id);
        if (handler == null || !cast.present()) return false;
        if (id.startsWith("phantom_archer_")) {
            if (!PhantomArcherMigrationEffects.bow(cast)) return false;
            RangedState.of(cast);
        }
        return handler.test(cast);
    }

    static void recordAccepted(String id, Cast cast) {
        RangedNormalBow.grant(id, cast);
    }

    /** 待機権を確定消費した後も、以前と同じ位置・音量・粒子で一度だけ演出する。 */
    public static void showSpellStepConsumed(Player player) {
        SkillVisuals.point(player.getInstance(), player.getPosition().asVec().add(0, 0.2, 0), Particle.ELECTRIC_SPARK);
        SkillVisuals.sound(player.getInstance(), player.getPosition().asVec(), "block.beacon.power_select", 0.8f, 1.3f);
    }

    public static Map<String, Double> modifyStats(Player player, Map<String, Double> base) {
        return RangedState.modified(player, base);
    }

    public static double cooldownMultiplier(Player player, String implementationId) {
        var state = RangedState.current(player);
        return "sharpshooter_phantom_shot".equals(implementationId) && state != null && state.masteryBound() && state.inherited(player) ? 2d : 1d;
    }

    static RangedNormalBow prepareNormalBow(Cast cast, Predicate<String> spendInherited) {
        return RangedNormalBow.prepare(cast, spendInherited);
    }

    static double number(JsonObject params, String key, double fallback) {
        var value = params.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return fallback;
        double number = value.getAsDouble();
        return Double.isFinite(number) ? number : fallback;
    }

    public static void landed(Player player) {
        var state = RangedState.current(player);
        if (state != null && player.isOnGround()) state.airShiftUsed = false;
    }
}
