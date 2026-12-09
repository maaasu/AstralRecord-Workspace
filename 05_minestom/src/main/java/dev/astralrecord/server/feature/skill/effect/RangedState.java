package dev.astralrecord.server.feature.skill.effect;

import dev.astralrecord.server.feature.skill.scripting.program.ArrowRainProgram;
import dev.astralrecord.server.feature.skill.scripting.program.BlastArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.CrashArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.PiercingLineProgram;
import dev.astralrecord.server.feature.skill.scripting.program.RicochetArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ElementalArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.GroundTrapProgram;
import dev.astralrecord.server.feature.skill.scripting.program.SplitElementImpactProgram;
import dev.astralrecord.server.feature.skill.scripting.program.SpreadExplosionProgram;
import dev.astralrecord.server.feature.skill.scripting.program.WraithStepProgram;
import dev.astralrecord.server.feature.skill.effect.SkillEffects.Cast;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.tag.Tag;
import dev.astralrecord.server.feature.skill.effect.legacy.RangedMigrationEffects;

/** 弓職の効果を、付与元のキャラクターとインスタンスの存命期間に結び付ける。 */
public final class RangedState {
    private static final Tag<RangedState> STATE = Tag.Transient("astralrecord.ranged_skill_state");
    private static final int MARK_CAP = 3;
    private static final int MARK_TICKS = 120;

    private final Cast owner;
    private final Map<UUID, Timed<Integer>> marks = new ConcurrentHashMap<>();
    public final Map<String, Grant> inheritance = new ConcurrentHashMap<>();
    public volatile Timed<Double> rangedPower;
    public volatile Timed<Double> evasion;
    public volatile Timed<Boolean> healReceived;
    public final AtomicReference<WraithStepProgram.Grant> phantomArrow = new AtomicReference<>();
    public volatile boolean airShiftUsed;
    public volatile long starweaveUntil;
    public volatile Object sentry;

    private RangedState(Cast owner) { this.owner = owner; }

    public static RangedState of(Cast cast) {
        RangedState current = current(cast.player());
        if (current != null) return current;
        var next = new RangedState(cast);
        cast.player().setTag(STATE, next);
        return next;
    }

    public static void clearWraith(Player player) {
        var state = player.getTag(STATE);
        if (state != null) state.phantomArrow.set(null);
    }

    public static RangedState current(Player player) {
        RangedState state = player.getTag(STATE);
        return state != null && state.owner.present() ? state : null;
    }

    public static final class Grant {
        public final Cast source;
        public final CrashArrowProgram.Values crashArrowPlan;
        public final PiercingLineProgram.InheritedPlan piercingLinePlan;
        public final BlastArrowProgram.InheritedPlan blastArrowPlan;
        public final ArrowRainProgram.RainPlan arrowRainPlan;
        public final RicochetArrowProgram.InheritedPlan ricochetArrowPlan;
        public final ElementalArrowProgram.Inherited elementalArrowPlan;
        public final GroundTrapProgram.Plan groundTrapPlan;
        public final SplitElementImpactProgram.Plan splitElementImpactPlan;
        public final SpreadExplosionProgram.Inherited spreadExplosionPlan;
        public volatile long expires;

        public Grant(Cast source, long expires, CrashArrowProgram.Values crashArrowPlan,
              PiercingLineProgram.InheritedPlan piercingLinePlan) {
            this(source, expires, crashArrowPlan, piercingLinePlan, null);
        }

        public Grant(Cast source, long expires, CrashArrowProgram.Values crashArrowPlan,
              PiercingLineProgram.InheritedPlan piercingLinePlan, BlastArrowProgram.InheritedPlan blastArrowPlan) {
            this(source, expires, crashArrowPlan, piercingLinePlan, blastArrowPlan, null);
        }

        public Grant(Cast source, long expires, CrashArrowProgram.Values crashArrowPlan,
              PiercingLineProgram.InheritedPlan piercingLinePlan, BlastArrowProgram.InheritedPlan blastArrowPlan,
              ArrowRainProgram.RainPlan arrowRainPlan) {
            this(source, expires, crashArrowPlan, piercingLinePlan, blastArrowPlan, arrowRainPlan, null);
        }

        public Grant(Cast source, long expires, CrashArrowProgram.Values crashArrowPlan,
              PiercingLineProgram.InheritedPlan piercingLinePlan, BlastArrowProgram.InheritedPlan blastArrowPlan,
              ArrowRainProgram.RainPlan arrowRainPlan, RicochetArrowProgram.InheritedPlan ricochetArrowPlan) {
            this(source, expires, crashArrowPlan, piercingLinePlan, blastArrowPlan, arrowRainPlan, ricochetArrowPlan, null, null, null, null);
        }

        public Grant(Cast source, long expires, ElementalArrowProgram.Inherited elementalArrowPlan) {
            this(source, expires, null, null, null, null, null, elementalArrowPlan, null, null, null);
        }

        public Grant(Cast source, long expires, GroundTrapProgram.Plan groundTrapPlan) {
            this(source, expires, null, null, null, null, null, null, groundTrapPlan, null, null);
        }

        public Grant(Cast source, long expires, SplitElementImpactProgram.Plan splitElementImpactPlan) {
            this(source, expires, null, null, null, null, null, null, null, splitElementImpactPlan, null);
        }

        public Grant(Cast source, long expires, SpreadExplosionProgram.Inherited spreadExplosionPlan) {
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

        public boolean active(long now) { return now < expires && source.present(); }
    }

    public record Timed<T>(long expires, T value, BooleanSupplier owner) {
        public boolean active(long now) { return expires > now && owner.getAsBoolean(); }
    }

    public static <T> Timed<T> until(Cast cast, long duration, T value) {
        return new Timed<>(cast.player().getAliveTicks() + duration, value, cast::present);
    }

    public static boolean active(Timed<?> state, long now) { return state != null && state.active(now); }

    public void mark(Cast cast, LivingEntity target) {
        if (target.isDead()) return;
        long tick = cast.player().getAliveTicks();
        marks.values().removeIf(mark -> !mark.active(tick));
        marks.compute(target.getUuid(), (id, old) ->
                until(cast, MARK_TICKS, Math.min(MARK_CAP, active(old, tick) ? old.value() + 1 : 1)));
    }

    public int marks(Cast cast, LivingEntity target) {
        Timed<Integer> mark = marks.get(target.getUuid());
        return active(mark, cast.player().getAliveTicks()) ? mark.value() : 0;
    }

    public void consumeMarks(LivingEntity target) { marks.remove(target.getUuid()); }

    public boolean hasInheritance(Cast cast) {
        long now = cast.player().getAliveTicks();
        inheritance.values().removeIf(buff -> !buff.active(now));
        return !inheritance.isEmpty();
    }

    public boolean inherited(Player player) {
        long now = player.getAliveTicks();
        return inheritance.values().stream().anyMatch(grant -> grant.active(now));
    }

    public boolean masteryBound() { return owner.passive(RangedMigrationEffects.MASTERY) != null; }

    public static Map<String, Double> modified(Player player, Map<String, Double> base) {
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
