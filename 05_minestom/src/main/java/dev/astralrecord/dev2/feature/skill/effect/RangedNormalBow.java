package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.scripting.ArrowRainProgram;
import dev.astralrecord.dev2.feature.scripting.BlastArrowProgram;
import dev.astralrecord.dev2.feature.scripting.CrashArrowProgram;
import dev.astralrecord.dev2.feature.scripting.PiercingLineProgram;
import dev.astralrecord.dev2.feature.scripting.RicochetArrowProgram;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.skill.effect.SkillConditions.Type;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Cast;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import java.util.function.BooleanSupplier;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Attack.RANGED;
import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element.NONE;

/** 一射に属する継承元と、最初の着弾で実行する追撃を保持する。 */
public final class RangedNormalBow {
    private static final String FOLLOWUP = "archer_starweave_followup";
    private static final String QUICK_SHOT = "adventurer_quick_shot";
    private static final String FIRE_ARROW = "sharpshooter_fire_arrow";
    private static final String ICE_ARROW = "sharpshooter_ice_arrow";
    private static final String SPREAD = "sharpshooter_spreading_ambition";
    private static final Set<String> SOURCES = Set.of(QUICK_SHOT, FIRE_ARROW, ICE_ARROW, SPREAD,
            BlastArrowProgram.ID, ArrowRainProgram.ID, CrashArrowProgram.ID, "sharpshooter_phantom_shot",
            "sharpshooter_piercing_line", "sharpshooter_thermal_break", RicochetArrowProgram.ID,
            "sharpshooter_glacial_trap");

    private record Inheritance(String source, RangedState.Grant grant, int duration, boolean resource) {}
    private final Cast cast;
    private final RangedState state;
    private final List<Inheritance> inherited;
    private final Predicate<String> spend;
    private final double normalMultiplier;
    private final double inheritedMultiplier;
    private final int extraCount;
    private final int extraInterval;
    private final AtomicBoolean impacted = new AtomicBoolean();

    private RangedNormalBow(Cast cast, RangedState state, List<Inheritance> inherited, Predicate<String> spend,
                            double normalMultiplier, double inheritedMultiplier, int extraCount, int extraInterval) {
        this.cast = cast;
        this.state = state;
        this.inherited = List.copyOf(inherited);
        this.spend = spend;
        this.normalMultiplier = normalMultiplier;
        this.inheritedMultiplier = inheritedMultiplier;
        this.extraCount = extraCount;
        this.extraInterval = extraInterval;
    }

    static void grant(String id, Cast cast) {
        grant(id, cast, null);
    }

    static void grant(String id, Cast cast, CrashArrowProgram.Values crashArrowPlan) {
        if (BlastArrowProgram.ID.equals(id) || ArrowRainProgram.ID.equals(id) || RicochetArrowProgram.ID.equals(id)
                || CrashArrowProgram.ID.equals(id) != (crashArrowPlan != null)) return;
        if (!SOURCES.contains(id) || cast.passive(RangedMigrationEffects.MASTERY) == null) return;
        int fallback = id.startsWith("sharpshooter_") ? 2980 : 600;
        int duration = cast.positiveInt("inheritanceDurationTicks", fallback);
        var state = RangedState.of(cast);
        state.inheritance.put(id, new RangedState.Grant(cast, cast.player().getAliveTicks() + duration, crashArrowPlan, null));
    }

    /** TS 承認済みホライゾンブレイカーの計画を通常矢の継承へ固定する。 */
    static void grantPiercingLine(String id, Cast cast, PiercingLineProgram.InheritedPlan plan) {
        if (!PiercingLineProgram.ID.equals(id) || plan == null || !SOURCES.contains(id)
                || cast.passive(RangedMigrationEffects.MASTERY) == null) return;
        int duration = cast.positiveInt("inheritanceDurationTicks", 2980);
        var state = RangedState.of(cast);
        state.inheritance.put(id, new RangedState.Grant(cast, cast.player().getAliveTicks() + duration, null, plan));
    }

    static void grantBlastArrow(String id, Cast cast, BlastArrowProgram.InheritedPlan plan) {
        if (!BlastArrowProgram.ID.equals(id) || plan == null
                || cast.passive(RangedMigrationEffects.MASTERY) == null) return;
        int duration = cast.positiveInt("inheritanceDurationTicks", 600);
        var state = RangedState.of(cast);
        state.inheritance.put(id, new RangedState.Grant(cast, cast.player().getAliveTicks() + duration,
                null, null, plan));
    }

    static void grantArrowRain(String id, Cast cast, ArrowRainProgram.RainPlan plan) {
        if (!ArrowRainProgram.ID.equals(id) || plan == null
                || cast.passive(RangedMigrationEffects.MASTERY) == null) return;
        int duration = cast.positiveInt("inheritanceDurationTicks", 600);
        RangedState.of(cast).inheritance.put(id, new RangedState.Grant(cast,
                cast.player().getAliveTicks() + duration, null, null, null, plan));
    }

    static void grantRicochetArrow(String id, Cast cast, RicochetArrowProgram.InheritedPlan plan) {
        if (!RicochetArrowProgram.ID.equals(id) || plan == null
                || cast.passive(RangedMigrationEffects.MASTERY) == null) return;
        int duration = cast.positiveInt("inheritanceDurationTicks", 2980);
        RangedState.of(cast).inheritance.put(id, new RangedState.Grant(cast, cast.player().getAliveTicks() + duration,
                null, null, null, null, plan));
    }

    static RangedNormalBow prepare(Cast cast, Predicate<String> spend) {
        var state = RangedState.of(cast);
        var mastery = PhantomArcherMigrationEffects.bow(cast) ? cast.passive(RangedMigrationEffects.MASTERY) : null;
        if (mastery == null) return new RangedNormalBow(cast, state, List.of(), spend, 1, 0.5, 0, 0);
        var impact = new ArrayList<Inheritance>();
        int extraCount = 0;
        int interval = 0;
        long now = cast.player().getAliveTicks();
        state.hasInheritance(cast);
        if (mastery.params().get("inheritanceBuffs") instanceof JsonArray config) {
            for (var row : config) {
                if (!(row instanceof JsonObject entry)) continue;
                String source = SkillDefinition.reference(entry.get("sourceSkillId"));
                var grant = state.inheritance.get(source);
                if (grant == null || !grant.active(now)) continue;
                int duration = intValue(entry, "durationConsumptionTicks", 600);
                int extra = intValue(entry, "normalAttackExtraCount", 0);
                int gap = intValue(entry, "normalAttackExtraIntervalTicks", 0);
                boolean resource = !entry.has("consumeSourceSkillResources")
                        || entry.get("consumeSourceSkillResources").getAsBoolean();
                if (extra > 0) {
                    if (wasAvailable(state, source, grant, now, duration)) {
                        extraCount = extra;
                        interval = gap;
                    }
                } else impact.add(new Inheritance(source, grant, duration, resource));
            }
        }
        return new RangedNormalBow(cast, state, impact, spend,
                RangedMigrationEffects.number(mastery.params(), "normalAttackDamageMultiplier", 0.5),
                RangedMigrationEffects.number(mastery.params(), "inheritedSkillDamageMultiplier", 0.5), extraCount, interval);
    }

    private dev.astralrecord.dev2.feature.scripting.SpectralAttunementProgram spectralAttunement;
    private java.util.function.BooleanSupplier spectralMasterStillCurrent;

    /** Pins the approved plan at launch; only replacement of its source master invalidates it. */
    public void spectralAttunement(
            dev.astralrecord.dev2.feature.scripting.SpectralAttunementProgram approved,
            java.util.function.BooleanSupplier sameMaster) {
        if (spectralAttunement != null) throw new IllegalStateException("Spectral Attunement is already pinned");
        spectralMasterStillCurrent = java.util.Objects.requireNonNull(sameMaster);
        spectralAttunement = java.util.Objects.requireNonNull(approved);
    }

    public double damageMultiplier() { return normalMultiplier; }
    public int extraCount() { return extraCount; }
    public int extraInterval() { return extraInterval; }
    public int spreadCount() { return captured(SPREAD) == null ? 1 : 5; }
    public double spreadAngle() { return spreadCount() == 1 ? 0 : 20; }

    public Set<String> elements() {
        var elements = new HashSet<String>();
        if (captured(FIRE_ARROW) != null) elements.add("FIRE");
        if (captured(ICE_ARROW) != null) elements.add("ICE");
        return Set.copyOf(elements);
    }

    public double criticalRateBonus() {
        var quick = captured(QUICK_SHOT);
        return quick == null ? 0 : quick.grant.source.positive("inheritanceCriticalRate", 10);
    }

    public void hit(LivingEntity target, boolean effective) {
        impact(target, SkillTargeting.center(target), cast.forward(), effective);
    }

    /** 空振りで呼ばず、ブロック着弾では target を null にする。 */
    public void impact(LivingEntity target, Vec point, Vec direction, boolean effective) {
        if (!cast.present()) return;
        if (effective && target != null && PhantomArcherMigrationEffects.bow(cast)) {
            if (spectralAttunement != null && spectralMasterStillCurrent.getAsBoolean()) {
                CompiledSpectralAttunementEffect.hit(spectralAttunement, cast, state, target, true,
                        (owner, center) -> owner.resources().showSpectralAttunementImpact(owner.player(), center));
            }
            followup(target);
        }
        if (!impacted.compareAndSet(false, true) || cast.passive(RangedMigrationEffects.MASTERY) == null) return;
        long now = cast.player().getAliveTicks();
        for (var effect : inherited) {
            if (!eligible(effect.source, target, effective)) continue;
            var grant = effect.grant;
            if (RicochetArrowProgram.ID.equals(effect.source) && grant.ricochetArrowPlan == null) continue;
            if (grant.crashArrowPlan != null && !grant.source.targeting().canHit(grant.source.instance(), target)) continue;
            if (!wasAvailable(state, effect.source, grant, now, effect.duration,
                    () -> !effect.resource || spend.test(effect.source))) continue;
            if (grant.crashArrowPlan != null) {
                CompiledCrashArrowEffect.hit(grant.source, target, grant.crashArrowPlan, inheritedMultiplier);
            } else if (grant.piercingLinePlan != null) {
                var plan = grant.piercingLinePlan;
                CompiledPiercingLineEffect.inherited(grant.source, target, point,
                        direction.lengthSquared() > 1e-8 ? direction.normalize() : cast.forward(),
                        inheritedMultiplier, plan.values(), plan.visual());
            } else if (grant.blastArrowPlan != null) {
                CompiledBlastArrowEffect.inherited(grant.source, point, inheritedMultiplier, grant.blastArrowPlan);
            } else if (grant.arrowRainPlan != null) {
                CompiledArrowRainEffect.rain(grant.source, point, point.y(), inheritedMultiplier, grant.arrowRainPlan);
            } else if (grant.ricochetArrowPlan != null) {
                CompiledRicochetArrowEffect.inherited(grant.source, target, point, inheritedMultiplier, grant.ricochetArrowPlan);
            } else {
                inherit(effect.source, grant.source, target, point, direction, effective);
            }
        }
    }

    private Inheritance captured(String id) {
        return inherited.stream().filter(entry -> entry.source.equals(id)).findFirst().orElse(null);
    }

    private static boolean wasAvailable(RangedState state, String source, RangedState.Grant grant, long now, int duration) {
        return wasAvailable(state, source, grant, now, duration, () -> true);
    }

    private static boolean wasAvailable(RangedState state, String source, RangedState.Grant grant, long now,
                                        int duration, BooleanSupplier payment) {
        synchronized (grant) {
            if (state.inheritance.get(source) != grant || !grant.active(now) || !payment.getAsBoolean()) return false;
            grant.expires -= duration;
            if (!grant.active(now)) state.inheritance.remove(source, grant);
            return true;
        }
    }

    private static boolean eligible(String source, LivingEntity target, boolean effective) {
        return switch (source) {
            case CrashArrowProgram.ID -> target != null && !target.isDead();
            case "sharpshooter_piercing_line", "sharpshooter_thermal_break", RicochetArrowProgram.ID,
                 "sharpshooter_glacial_trap" -> target != null && !target.isDead() && effective;
            default -> true;
        };
    }

    private void inherit(String id, Cast source, LivingEntity target, Vec point, Vec direction, boolean effective) {
        switch (id) {
            case FIRE_ARROW, ICE_ARROW -> {
                if (target == null || !effective) return;
                boolean fire = id.equals(FIRE_ARROW);
                source.condition(target, fire ? Type.BURNING : Type.FROZEN,
                        source.nonnegative("inheritedConditionChance", fire ? 25 : 50),
                        source.positiveInt("conditionDurationTicks", fire ? 100 : 40), 0, RANGED);
            }
            case "sharpshooter_thermal_break" -> SharpshooterMigrationEffects.thermalHit(source, target, point, inheritedMultiplier);
            case "sharpshooter_glacial_trap" -> SharpshooterMigrationEffects.armTrap(source, point, inheritedMultiplier);
            default -> { }
        }
    }

    private void followup(LivingEntity target) {
        var passive = cast.passive(FOLLOWUP);
        if (passive == null || !cast.weaponStillHeld()) return;
        long now = cast.player().getAliveTicks();
        if (now < state.starweaveUntil) return;
        double range = RangedMigrationEffects.number(passive.params(), "range", 30);
        Cast launch = RangedProjectiles.liveAim(cast);
        if (!targetable(launch, target, range)) return;
        double ratio = RangedMigrationEffects.number(passive.params(), "followupRatio", 0.8);
        if (state.marks(cast, target) > 0 || state.hasInheritance(cast)) {
            ratio += RangedMigrationEffects.number(passive.params(), "comboBonusRatio", 0.4);
        }
        double damage = ratio;
        state.starweaveUntil = now + passive.cooldownTicks();
        int frames = Math.max(1, intValue(passive.params(), "flightTicks", 6) / 2);
        Vec[] previous = {launch.eye()};
        boolean[] flight = {true};
        SkillVisuals.point(cast.instance(), launch.eye(), Particle.ENCHANT);
        for (int i = 1; i <= frames; i++) {
            int frame = i;
            cast.later(2 * frame, () -> {
                if (!flight[0]) return;
                if (!cast.weaponStillHeld() || cast.passive(FOLLOWUP) == null || !targetable(launch, target, range)) {
                    flight[0] = false;
                    return;
                }
                Vec end = launch.eye().lerp(SkillTargeting.center(target), frame / (double) frames);
                if (!SkillTargeting.visible(cast.instance(), previous[0], end)) {
                    flight[0] = false;
                    return;
                }
                SkillVisuals.line(cast.instance(), previous[0], end, 0.45, Particle.ENCHANT);
                previous[0] = end;
                if (frame == frames && cast.hit(target, RANGED, NONE, damage)) {
                    SkillVisuals.point(cast.instance(), end, Particle.ENCHANTED_HIT);
                }
            });
        }
    }

    private static boolean targetable(Cast cast, LivingEntity target, double range) {
        return cast.targeting().canHit(cast.instance(), target)
                && cast.player().getPosition().distanceSquared(SkillTargeting.center(target)) <= range * range;
    }

    private static int intValue(JsonObject object, String key, int fallback) {
        double value = RangedMigrationEffects.number(object, key, fallback);
        return value >= 0 && value <= Integer.MAX_VALUE && value == Math.rint(value) ? (int) value : fallback;
    }
}
