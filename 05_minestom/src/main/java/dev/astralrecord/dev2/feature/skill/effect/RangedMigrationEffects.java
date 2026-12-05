package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Cast;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.particle.Particle;

/** 弓職の発動効果と、通常攻撃や移動入力から始まる効果を結ぶ。 */
public final class RangedMigrationEffects {
    static final String MASTERY = "sharpshooter_inheritance_mastery";
    private static final String SPELL_STEP = "hunter_spell_step";
    private static final String AIR_SHIFT = "archer_air_shift";

    private static final Map<String, Predicate<Cast>> HANDLERS = Map.ofEntries(
            Map.entry("archer_heal_arrow_alpha", cast -> HunterMigrationEffects.healArrow(cast, true)),
            Map.entry("hunter_heal_arrow", cast -> HunterMigrationEffects.healArrow(cast, false)),
            Map.entry("hunter_arrow_rain", HunterMigrationEffects::arrowRain),
            Map.entry("hunter_build_up", HunterMigrationEffects::buildUp),
            Map.entry("hunter_crash_arrow", HunterMigrationEffects::crashArrow),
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

    static void recordAccepted(String id, Cast cast, boolean rangedAttack) {
        RangedNormalBow.grant(id, cast);
        if (rangedAttack) afterRangedSkill(cast);
    }

    static void afterRangedSkill(Cast cast) {
        var passive = cast.passive(SPELL_STEP);
        if (passive == null) return;
        var state = RangedState.of(cast);
        long window = (long) number(passive.params(), "windowTicks", 20);
        state.spellStep = RangedState.until(cast, window, true);
    }

    public static boolean consumeSpellStep(Player player) {
        var state = RangedState.current(player);
        if (state == null || !RangedState.active(state.spellStep, player.getAliveTicks()) || !state.spellStepBound()) return false;
        state.spellStep = null;
        SkillVisuals.point(player.getInstance(), player.getPosition().asVec().add(0, 0.2, 0), Particle.ELECTRIC_SPARK);
        SkillVisuals.sound(player.getInstance(), player.getPosition().asVec(), "block.beacon.power_select", 0.8f, 1.3f);
        return true;
    }

    public static boolean hasSpellStep(Player player) {
        var state = RangedState.current(player);
        return state != null && state.spellStepBound() && RangedState.active(state.spellStep, player.getAliveTicks());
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

    static boolean tryAirShift(Cast cast, Vec worldMoveInput, BooleanSupplier spendEnergy, Runnable justDodge) {
        var config = cast.passive(AIR_SHIFT);
        Player player = cast.player();
        if (config == null || !cast.present() || player.isOnGround() || player.isFlying()
                || player.isFlyingWithElytra() || player.getVehicle() != null
                || Boolean.TRUE.equals(player.getTag(SkillEffects.MOVEMENT_BLOCKED))) {
            return false;
        }
        var state = RangedState.of(cast);
        if (state.airShiftUsed) return true;
        if (!spendEnergy.getAsBoolean()) {
            cast.sound(cast.feet(), "block.note_block.bass", 0.5f, 0.7f);
            return true;
        }
        Vec horizontal = worldMoveInput.withY(0);
        if (horizontal.lengthSquared() <= 1e-8) horizontal = player.getPosition().withPitch(0).direction().neg();
        Vec shift = horizontal.normalize().mul(number(config.params(), "horizontalStrength", 1.45))
                .withY(number(config.params(), "verticalStrength", 0.25));
        player.setVelocity(shift.mul(20));
        state.airShiftUsed = true;
        justDodge.run();
        cast.sound(cast.feet(), "entity.wind_charge.wind_burst", 0.85f, 1.15f);
        SkillVisuals.line(cast.instance(), cast.feet(), cast.feet().add(shift), 0.28, Particle.CLOUD);
        return true;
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
