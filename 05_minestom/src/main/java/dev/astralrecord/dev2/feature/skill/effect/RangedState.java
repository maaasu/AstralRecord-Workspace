package dev.astralrecord.dev2.feature.skill.effect;

import dev.astralrecord.dev2.feature.scripting.ArrowRainProgram;
import dev.astralrecord.dev2.feature.scripting.BlastArrowProgram;
import dev.astralrecord.dev2.feature.scripting.CrashArrowProgram;
import dev.astralrecord.dev2.feature.scripting.PiercingLineProgram;
import dev.astralrecord.dev2.feature.scripting.RicochetArrowProgram;
import dev.astralrecord.dev2.feature.scripting.ElementalArrowProgram;
import dev.astralrecord.dev2.feature.scripting.GroundTrapProgram;
import dev.astralrecord.dev2.feature.scripting.SplitElementImpactProgram;
import dev.astralrecord.dev2.feature.scripting.SpreadExplosionProgram;
import dev.astralrecord.dev2.feature.scripting.WraithStepProgram;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Cast;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.tag.Tag;

/** 弓職の効果を、付与元のキャラクターとインスタンスの存命期間に結び付ける。 */
final class RangedState {
    private static final Tag<RangedState> STATE = Tag.Transient("astralrecord.ranged_skill_state");
    private static final int MARK_CAP = 3;
    private static final int MARK_TICKS = 120;

    private final Cast owner;
    private final Map<UUID, Timed<Integer>> marks = new ConcurrentHashMap<>();
    final Map<String, Grant> inheritance = new ConcurrentHashMap<>();
    volatile Timed<Double> rangedPower;
    volatile Timed<Double> evasion;
    volatile Timed<Boolean> healReceived;
    final AtomicReference<WraithStepProgram.Grant> phantomArrow = new AtomicReference<>();
    volatile boolean airShiftUsed;
    volatile long starweaveUntil;
    volatile Object sentry;

    private RangedState(Cast owner) { this.owner = owner; }

    static RangedState of(Cast cast) {
        RangedState current = current(cast.player());
        if (current != null) return current;
        var next = new RangedState(cast);
        cast.player().setTag(STATE, next);
        return next;
    }

    static void clearWraith(Player player) {
        var state = player.getTag(STATE);
        if (state != null) state.phantomArrow.set(null);
    }

    static RangedState current(Player player) {
        RangedState state = player.getTag(STATE);
        return state != null && state.owner.present() ? state : null;
    }

    static final class Grant {
        final Cast source;
        final CrashArrowProgram.Values crashArrowPlan;
        final PiercingLineProgram.InheritedPlan piercingLinePlan;
        final BlastArrowProgram.InheritedPlan blastArrowPlan;
        final ArrowRainProgram.RainPlan arrowRainPlan;
        final RicochetArrowProgram.InheritedPlan ricochetArrowPlan;
        final ElementalArrowProgram.Inherited elementalArrowPlan;
        final GroundTrapProgram.Plan groundTrapPlan;
        final SplitElementImpactProgram.Plan splitElementImpactPlan;
        final SpreadExplosionProgram.Inherited spreadExplosionPlan;
        volatile long expires;

        Grant(Cast source, long expires, CrashArrowProgram.Values crashArrowPlan,
              PiercingLineProgram.InheritedPlan piercingLinePlan) {
            this(source, expires, crashArrowPlan, piercingLinePlan, null);
        }

        Grant(Cast source, long expires, CrashArrowProgram.Values crashArrowPlan,
              PiercingLineProgram.InheritedPlan piercingLinePlan, BlastArrowProgram.InheritedPlan blastArrowPlan) {
            this(source, expires, crashArrowPlan, piercingLinePlan, blastArrowPlan, null);
        }

        Grant(Cast source, long expires, CrashArrowProgram.Values crashArrowPlan,
              PiercingLineProgram.InheritedPlan piercingLinePlan, BlastArrowProgram.InheritedPlan blastArrowPlan,
              ArrowRainProgram.RainPlan arrowRainPlan) {
            this(source, expires, crashArrowPlan, piercingLinePlan, blastArrowPlan, arrowRainPlan, null);
        }

        Grant(Cast source, long expires, CrashArrowProgram.Values crashArrowPlan,
              PiercingLineProgram.InheritedPlan piercingLinePlan, BlastArrowProgram.InheritedPlan blastArrowPlan,
              ArrowRainProgram.RainPlan arrowRainPlan, RicochetArrowProgram.InheritedPlan ricochetArrowPlan) {
            this(source, expires, crashArrowPlan, piercingLinePlan, blastArrowPlan, arrowRainPlan, ricochetArrowPlan, null, null, null, null);
        }

        Grant(Cast source, long expires, ElementalArrowProgram.Inherited elementalArrowPlan) {
            this(source, expires, null, null, null, null, null, elementalArrowPlan, null, null, null);
        }

        Grant(Cast source, long expires, GroundTrapProgram.Plan groundTrapPlan) {
            this(source, expires, null, null, null, null, null, null, groundTrapPlan, null, null);
        }

        Grant(Cast source, long expires, SplitElementImpactProgram.Plan splitElementImpactPlan) {
            this(source, expires, null, null, null, null, null, null, null, splitElementImpactPlan, null);
        }

        Grant(Cast source, long expires, SpreadExplosionProgram.Inherited spreadExplosionPlan) {
            this(source, expires, null, null, null, null, null, null, null, null, spreadExplosionPlan);
        }

        private Grant(Cast source, long expires, CrashArrowProgram.Values crashArrowPlan,
                      PiercingLineProgram.InheritedPlan piercingLinePlan, BlastArrowProgram.InheritedPlan blastArrowPlan,
                      ArrowRainProgram.RainPlan arrowRainPlan, RicochetArrowProgram.InheritedPlan ricochetArrowPlan,
                      ElementalArrowProgram.Inherited elementalArrowPlan, GroundTrapProgram.Plan groundTrapPlan,
                      SplitElementImpactProgram.Plan splitElementImpactPlan, SpreadExplosionProgram.Inherited spreadExplosionPlan) {
            this.source = source;
            this.expires = expires;
            this.crashArrowPlan = crashArrowPlan;
            this.piercingLinePlan = piercingLinePlan;
            this.blastArrowPlan = blastArrowPlan;
            this.arrowRainPlan = arrowRainPlan;
            this.ricochetArrowPlan = ricochetArrowPlan;
            this.elementalArrowPlan = elementalArrowPlan;
            this.groundTrapPlan = groundTrapPlan;
            this.splitElementImpactPlan = splitElementImpactPlan;
            this.spreadExplosionPlan = spreadExplosionPlan;
        }

        boolean active(long now) { return now < expires && source.present(); }
    }

    record Timed<T>(long expires, T value, BooleanSupplier owner) {
        boolean active(long now) { return expires > now && owner.getAsBoolean(); }
    }

    static <T> Timed<T> until(Cast cast, long duration, T value) {
        return new Timed<>(cast.player().getAliveTicks() + duration, value, cast::present);
    }

    static boolean active(Timed<?> state, long now) { return state != null && state.active(now); }

    void mark(Cast cast, LivingEntity target) {
        if (target.isDead()) return;
        long tick = cast.player().getAliveTicks();
        marks.values().removeIf(mark -> !mark.active(tick));
        marks.compute(target.getUuid(), (id, old) ->
                until(cast, MARK_TICKS, Math.min(MARK_CAP, active(old, tick) ? old.value() + 1 : 1)));
    }

    int marks(Cast cast, LivingEntity target) {
        Timed<Integer> mark = marks.get(target.getUuid());
        return active(mark, cast.player().getAliveTicks()) ? mark.value() : 0;
    }

    void consumeMarks(LivingEntity target) { marks.remove(target.getUuid()); }

    boolean hasInheritance(Cast cast) {
        long now = cast.player().getAliveTicks();
        inheritance.values().removeIf(buff -> !buff.active(now));
        return !inheritance.isEmpty();
    }

    boolean inherited(Player player) {
        long now = player.getAliveTicks();
        return inheritance.values().stream().anyMatch(grant -> grant.active(now));
    }

    boolean masteryBound() { return owner.passive(RangedMigrationEffects.MASTERY) != null; }

    static Map<String, Double> modified(Player player, Map<String, Double> base) {
        RangedState state = current(player);
        if (state == null) return base;
        long now = player.getAliveTicks();
        boolean ranged = active(state.rangedPower, now);
        boolean dodge = active(state.evasion, now);
        boolean healing = active(state.healReceived, now);
        if (!ranged && !dodge && !healing) return base;
        var updated = new HashMap<>(base);
        if (ranged) {
            double current = SkillDamage.value(base, "ATTACK", 8) + SkillDamage.value(base, "RANGED_ATTACK", 0);
            updated.merge("RANGED_ATTACK", current * state.rangedPower.value(), Double::sum);
        }
        if (dodge) updated.put("EVASION", SkillDamage.value(base, "EVASION", 0) * state.evasion.value());
        if (healing) updated.merge("HEALING_INCREASE", 1d, Double::sum);
        return Map.copyOf(updated);
    }
}
