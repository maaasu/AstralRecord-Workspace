package dev.astralrecord.server.feature.skill.effect;

import dev.astralrecord.server.feature.skill.scripting.program.InheritanceMasteryProgram;
import dev.astralrecord.server.feature.skill.scripting.program.InheritanceMasteryProgram.ImpactGate;
import dev.astralrecord.server.feature.skill.scripting.program.ArrowRainProgram;
import dev.astralrecord.server.feature.skill.scripting.program.BlastArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.CrashArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.PiercingLineProgram;
import dev.astralrecord.server.feature.skill.scripting.program.RicochetArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.StarweaveFollowupProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ElementalArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.GroundTrapProgram;
import dev.astralrecord.server.feature.skill.scripting.program.SplitElementImpactProgram;
import dev.astralrecord.server.feature.skill.scripting.program.SpreadExplosionProgram;
import dev.astralrecord.server.feature.skill.effect.SkillEffects.Cast;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.tag.Tag;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledArrowRainEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledBlastArrowEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledCrashArrowEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledElementalArrowEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledGroundTrapEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledPiercingLineEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledRicochetArrowEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledSpectralAttunementEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledSplitElementImpactEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledStarweaveFollowupEffect;
import dev.astralrecord.server.feature.skill.effect.legacy.PhantomArcherMigrationEffects;
import dev.astralrecord.server.feature.skill.effect.legacy.RangedMigrationEffects;


/** 一射に属する継承元と、最初の着弾で実行する追撃を保持する。 */
public final class RangedNormalBow {
    private static final Tag<Long> STARWEAVE_COOLDOWN = Tag.Transient("astralrecord.starweave_cooldown");
    private static final String QUICK_SHOT = "adventurer_quick_shot";
    private static final Set<String> SOURCES = Set.of(QUICK_SHOT, ElementalArrowProgram.FIRE_ID, ElementalArrowProgram.ICE_ID, SpreadExplosionProgram.ID,
            BlastArrowProgram.ID, ArrowRainProgram.ID, CrashArrowProgram.ID, "sharpshooter_phantom_shot",
            "sharpshooter_piercing_line", SplitElementImpactProgram.ID, RicochetArrowProgram.ID,
            GroundTrapProgram.ID);

    private record Inheritance(String source, RangedState.Grant grant, int duration, boolean resource, ImpactGate gate) {}
    private final Cast cast;
    private final RangedState state;
    private final List<Inheritance> inherited;
    private final double normalMultiplier;
    private final double inheritedMultiplier;
    private final int extraCount;
    private final int extraInterval;
    private final AtomicBoolean impacted = new AtomicBoolean();
    private final boolean extraVolley;

    private RangedNormalBow(Cast cast, RangedState state, List<Inheritance> inherited,
                            double normalMultiplier, double inheritedMultiplier, int extraCount, int extraInterval, boolean extraVolley) {
        this.cast = cast;
        this.state = state;
        this.inherited = List.copyOf(inherited);
        this.normalMultiplier = normalMultiplier;
        this.inheritedMultiplier = inheritedMultiplier;
        this.extraCount = extraCount;
        this.extraInterval = extraInterval;
        this.extraVolley = extraVolley;
    }

    public static boolean grantsInheritance(String implementationId) {
        return implementationId != null && SOURCES.contains(implementationId);
    }

    public static void grant(String id, Cast cast) {
        grant(id, cast, null);
    }

    public static void grant(String id, Cast cast, CrashArrowProgram.Values crashArrowPlan) {
        if (SpreadExplosionProgram.ID.equals(id) || SplitElementImpactProgram.ID.equals(id) || GroundTrapProgram.ID.equals(id) || ElementalArrowProgram.FIRE_ID.equals(id) || ElementalArrowProgram.ICE_ID.equals(id)
                || BlastArrowProgram.ID.equals(id) || ArrowRainProgram.ID.equals(id) || RicochetArrowProgram.ID.equals(id)
                || CrashArrowProgram.ID.equals(id) != (crashArrowPlan != null)) return;
        if (!SOURCES.contains(id) || cast.passive(RangedMigrationEffects.MASTERY) == null) return;
        int fallback = id.startsWith("sharpshooter_") ? 2980 : 600;
        int duration = cast.positiveInt("inheritanceDurationTicks", fallback);
        var state = RangedState.of(cast);
        state.inheritance.put(id, new RangedState.Grant(cast, cast.player().getAliveTicks() + duration, crashArrowPlan, null));
    }

    /** TS 承認済みホライゾンブレイカーの計画を通常矢の継承へ固定する。 */
    public static void grantPiercingLine(String id, Cast cast, PiercingLineProgram.InheritedPlan plan) {
        if (!PiercingLineProgram.ID.equals(id) || plan == null || !SOURCES.contains(id)
                || cast.passive(RangedMigrationEffects.MASTERY) == null) return;
        int duration = cast.positiveInt("inheritanceDurationTicks", 2980);
        var state = RangedState.of(cast);
        state.inheritance.put(id, new RangedState.Grant(cast, cast.player().getAliveTicks() + duration, null, plan));
    }

    public static void grantBlastArrow(String id, Cast cast, BlastArrowProgram.InheritedPlan plan) {
        if (!BlastArrowProgram.ID.equals(id) || plan == null
                || cast.passive(RangedMigrationEffects.MASTERY) == null) return;
        int duration = cast.positiveInt("inheritanceDurationTicks", 600);
        var state = RangedState.of(cast);
        state.inheritance.put(id, new RangedState.Grant(cast, cast.player().getAliveTicks() + duration,
                null, null, plan));
    }

    public static void grantArrowRain(String id, Cast cast, ArrowRainProgram.RainPlan plan) {
        if (!ArrowRainProgram.ID.equals(id) || plan == null
                || cast.passive(RangedMigrationEffects.MASTERY) == null) return;
        int duration = cast.positiveInt("inheritanceDurationTicks", 600);
        RangedState.of(cast).inheritance.put(id, new RangedState.Grant(cast,
                cast.player().getAliveTicks() + duration, null, null, null, plan));
    }

    public static void grantRicochetArrow(String id, Cast cast, RicochetArrowProgram.InheritedPlan plan) {
        if (!RicochetArrowProgram.ID.equals(id) || plan == null
                || cast.passive(RangedMigrationEffects.MASTERY) == null) return;
        int duration = cast.positiveInt("inheritanceDurationTicks", 2980);
        RangedState.of(cast).inheritance.put(id, new RangedState.Grant(cast, cast.player().getAliveTicks() + duration,
                null, null, null, null, plan));
    }

    public static void grantElementalArrow(String id, Cast cast, ElementalArrowProgram.Inherited plan) {
        if (plan == null || cast.passive(RangedMigrationEffects.MASTERY) == null) return;
        RangedState.of(cast).inheritance.put(id, new RangedState.Grant(cast,
                cast.player().getAliveTicks() + plan.grantTicks(), plan));
    }

    public static void grantGroundTrap(Cast cast, GroundTrapProgram.Plan plan) {
        if (plan == null || cast.passive(RangedMigrationEffects.MASTERY) == null) return;
        RangedState.of(cast).inheritance.put(GroundTrapProgram.ID, new RangedState.Grant(cast,
                cast.player().getAliveTicks() + plan.grantTicks(), plan));
    }

    public static void grantSplitElementImpact(Cast cast, SplitElementImpactProgram.Plan plan) {
        if (plan == null || cast.passive(RangedMigrationEffects.MASTERY) == null) return;
        RangedState.of(cast).inheritance.put(SplitElementImpactProgram.ID, new RangedState.Grant(cast,
                cast.player().getAliveTicks() + plan.grantTicks(), plan));
    }

    public static void grantSpreadExplosion(Cast cast, SpreadExplosionProgram.Inherited plan) {
        if (plan == null || cast.passive(RangedMigrationEffects.MASTERY) == null) return;
        RangedState.of(cast).inheritance.put(SpreadExplosionProgram.ID, new RangedState.Grant(cast,
                cast.player().getAliveTicks() + plan.grantTicks(), plan));
    }

    public static RangedNormalBow prepareCompiled(Cast cast, InheritanceMasteryProgram.Plan plan, boolean extraVolley) {
        var state = RangedState.of(cast);
        if (plan == null || !PhantomArcherMigrationEffects.bow(cast) || cast.passive(RangedMigrationEffects.MASTERY) == null)
            return new RangedNormalBow(cast, state, List.of(), 1, 0.5, 0, 0, extraVolley);
        var impact = new ArrayList<Inheritance>();
        int extraCount = 0;
        int interval = 0;
        long now = cast.player().getAliveTicks();
        state.hasInheritance(cast);
        for (var rule : plan.rules()) {
            var source = rule.sourceSkillId();
            var grant = state.inheritance.get(source);
            if (grant == null || !grant.active(now)) continue;
            int duration = rule.durationConsumptionTicks();
            if (rule.extraCount() > 0) {
                if (!extraVolley && wasAvailable(state, source, grant, now, duration)) {
                    extraCount = rule.extraCount();
                    interval = rule.extraIntervalTicks();
                }
            } else {
                impact.add(new Inheritance(source, grant, duration, rule.consumeSourceSkillResources(), rule.gate()));
            }
        }
        return new RangedNormalBow(cast, state, impact,
                plan.normalBowDamageMultiplier(), plan.inheritedSkillDamageMultiplier(), extraCount, interval, extraVolley);
    }

    private dev.astralrecord.server.feature.skill.scripting.program.SpectralAttunementProgram spectralAttunement;
    private java.util.function.BooleanSupplier spectralMasterStillCurrent;

    /** Pins the approved plan at launch; only replacement of its source master invalidates it. */
    public void spectralAttunement(
            dev.astralrecord.server.feature.skill.scripting.program.SpectralAttunementProgram approved,
            java.util.function.BooleanSupplier sameMaster) {
        if (spectralAttunement != null) throw new IllegalStateException("Spectral Attunement is already pinned");
        spectralMasterStillCurrent = java.util.Objects.requireNonNull(sameMaster);
        spectralAttunement = java.util.Objects.requireNonNull(approved);
    }

    @FunctionalInterface
    public interface SecondaryHit {
        void hit(Player player, LivingEntity target, float applied, double finalDamage, boolean critical, boolean defeated);
    }

    private record Starweave(StarweaveFollowupProgram.Plan plan, BooleanSupplier sameShot, SecondaryHit hits) {}
    private Starweave starweave;

    /** null の計画も、TS 管理下の追矢を発射しないという確定結果として保持する。 */
    public void compiledStarweave(StarweaveFollowupProgram.Plan plan, BooleanSupplier sameShot, SecondaryHit hits) {
        if (starweave != null) throw new IllegalStateException("Starweave is already pinned");
        starweave = new Starweave(plan, Objects.requireNonNull(sameShot), Objects.requireNonNull(hits));
    }

    public static void forgetStarweaveCooldown(Player player) { player.removeTag(STARWEAVE_COOLDOWN); }

    private void launchCompiledStarweave(Starweave approved, LivingEntity target) {
        if (approved.plan() == null) return;
        var player = cast.player();
        Long until = player.getTag(STARWEAVE_COOLDOWN);
        if (until != null && player.getAliveTicks() < until) return;
        if (CompiledStarweaveFollowupEffect.launch(approved.plan(), cast, state, target, approved.sameShot(),
                (mob, hit) -> {
                    if (!hit.killed()) mob.retaliateAgainst(player);
                    approved.hits().hit(player, mob, hit.applied(), hit.finalDamage(), hit.critical(), hit.killed());
                })) player.setTag(STARWEAVE_COOLDOWN, state.starweaveUntil);
    }

    public double damageMultiplier() { return normalMultiplier; }
    public int extraCount() { return extraCount; }
    public int extraInterval() { return extraInterval; }
    public int spreadCount() {
        var spread = captured(SpreadExplosionProgram.ID);
        return spread == null || spread.grant.spreadExplosionPlan == null ? 1 : spread.grant.spreadExplosionPlan.shots();
    }

    public double spreadAngle() {
        var spread = captured(SpreadExplosionProgram.ID);
        var plan = spread == null ? null : spread.grant.spreadExplosionPlan;
        return plan == null || plan.shots() == 1 ? 0d : plan.angle();
    }

    public Set<String> elements() {
        var elements = new HashSet<String>();
        for (var effect : inherited) {
            var plan = effect.grant.elementalArrowPlan;
            if (plan != null) elements.add(plan.palette().name());
        }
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
            if (starweave != null) launchCompiledStarweave(starweave, target);
        }
        if (extraVolley || !impacted.compareAndSet(false, true) || cast.passive(RangedMigrationEffects.MASTERY) == null) return;
        long now = cast.player().getAliveTicks();
        for (var effect : inherited) {
            if (!eligible(effect.gate, target, effective)) continue;
            var grant = effect.grant;
            if (RicochetArrowProgram.ID.equals(effect.source) && grant.ricochetArrowPlan == null) continue;
            // These primitive effects take an entity identity; a script may relax effectiveness, not invent a target.
            if (target == null && (grant.piercingLinePlan != null || grant.ricochetArrowPlan != null
                    || grant.splitElementImpactPlan != null)) continue;
            if (grant.crashArrowPlan != null && !grant.source.targeting().canHit(grant.source.instance(), target)) continue;
            if (!wasAvailable(state, effect.source, grant, now, effect.duration,
                    () -> !effect.resource || pay(grant))) continue;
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
            } else if (grant.groundTrapPlan != null) {
                CompiledGroundTrapEffect.arm(grant.source, point, inheritedMultiplier, grant.groundTrapPlan);
            } else if (grant.elementalArrowPlan != null) {
                CompiledElementalArrowEffect.inherited(grant.source, target, grant.elementalArrowPlan, effective);
            } else if (grant.ricochetArrowPlan != null) {
                CompiledRicochetArrowEffect.inherited(grant.source, target, point, inheritedMultiplier, grant.ricochetArrowPlan);
            } else if (grant.splitElementImpactPlan != null) {
                CompiledSplitElementImpactEffect.inherited(grant.source, target, point, inheritedMultiplier,
                        grant.splitElementImpactPlan);
            }
        }
    }

    private boolean pay(RangedState.Grant grant) {
        var payment = grant.source.deferredPayment();
        if (payment == null) return false;
        return payment.consume(() -> cast.present() && grant.source.present(),
                costs -> cast.resources().consume(cast.player(), costs));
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

    private static boolean eligible(ImpactGate gate, LivingEntity target, boolean effective) {
        return switch (gate) {
            case ANY_IMPACT -> true;
            case LIVE_TARGET -> target != null && !target.isDead();
            case EFFECTIVE_LIVE_TARGET -> target != null && !target.isDead() && effective;
        };
    }
}
