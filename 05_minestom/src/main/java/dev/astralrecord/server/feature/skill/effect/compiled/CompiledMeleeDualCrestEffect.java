package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.MeleeDualCrestProgram;
import dev.astralrecord.server.feature.skill.SkillDefinition.Resource;
import java.util.List;
import java.util.Map;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.particle.Particle;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** Owner-side state and one delayed settlement. No guest runs on combat or tick threads. */
public final class CompiledMeleeDualCrestEffect {
    private CompiledMeleeDualCrestEffect() {}
    private static final Tag<Series> STATE = Tag.Transient("astralrecord.skill.dual_crest");
    private record Series(Object owner, Instance world, MeleeDualCrestProgram.Published rules,
                          int marks, long expiry, long nextHit, long cooldown, Pending pending) {}
    private record Pending(LivingEntity target, MeleeDualCrestProgram.Plan plan) {}

    public static boolean active(Player player) {
        var state = player.getTag(STATE);
        return state != null && (state.marks != 0 || state.pending != null);
    }

    public static void clearMarks(Player player) {
        var state = player.getTag(STATE);
        if (state != null) player.setTag(STATE,
                new Series(state.owner, player.getInstance(), null, 0, 0, 0, state.cooldown, null));
    }

    public static void forget(Player player) { player.removeTag(STATE); }

    public static void directHit(SkillEffects.Cast cast, LivingEntity target) {
        var events = cast.conditionEvents() == null ? null : cast.conditionEvents().dualCrest();
        if (events == null || !cast.present() || !events.currentGeneration().getAsBoolean()) return;
        var player = cast.player();
        var previous = player.getTag(STATE);
        long now = player.getAliveTicks();
        if (previous != null && previous.owner != events.owner()) previous = null;
        long cooldown = previous == null ? 0 : previous.cooldown;
        if (now < cooldown) return;
        if (previous != null && previous.world != cast.instance()) previous = null;
        if (previous != null && previous.pending != null) return;
        if (previous != null && previous.rules != events.rules()) previous = null;
        if (previous != null && now < previous.nextHit) return;
        var plan = events.plan().get();
        if (plan == null || !eligible(cast, target, plan.range())) return;
        int marks = previous == null || now >= previous.expiry ? 0 : previous.marks;
        long expiry = now + plan.duration();
        long nextHit = now + plan.interval();
        if (marks < plan.threshold() - 1) {
            player.setTag(STATE, new Series(events.owner(), cast.instance(), events.rules(),
                    marks + 1, expiry, nextHit, cooldown, null));
            SkillVisuals.ring(cast.instance(), player.getPosition().asVec().add(0, 0.35, 0), 0.65, 12, Particle.END_ROD);
            return;
        }
        var state = new Series(events.owner(), cast.instance(), events.rules(),
                marks, expiry, nextHit, cooldown, new Pending(target, plan));
        player.setTag(STATE, state);
        // Must retire the pending mark even when the source cast ceased to be valid before the task.
        cast.instance().scheduler().scheduleTask(() -> settle(cast, state, events),
                TaskSchedule.nextTick(), TaskSchedule.stop());
    }

    private static void settle(SkillEffects.Cast cast, Series scheduled, SkillEffects.DualCrestEvents events) {
        var player = cast.player();
        if (player.getTag(STATE) != scheduled) return;
        if (!cast.present() || !events.bound().getAsBoolean()) { clearMarks(player); return; }
        long now = player.getAliveTicks();
        var pending = scheduled.pending;
        int marks = now >= scheduled.expiry ? 0 : scheduled.marks;
        // Remove the reservation first. Failure retains the unexpired prior marks and starts no cooldown.
        player.setTag(STATE, new Series(scheduled.owner, scheduled.world, scheduled.rules, marks,
                scheduled.expiry, scheduled.nextHit, scheduled.cooldown, null));
        if (marks == 0 || !eligible(cast, pending.target, pending.plan.range())) return;
        double energy = pending.plan.energyAfterReduction(events.energyReduction().getAsDouble());
        if (!cast.resources().consume(player, Map.of(Resource.ENERGY, energy))) return;
        player.setTag(STATE, new Series(scheduled.owner, scheduled.world, scheduled.rules, 0,
                0, scheduled.nextHit, now + pending.plan.cooldown(), null));
        var source = cast.player().getPosition().asVec().add(0, cast.player().getEyeHeight(), 0);
        SkillVisuals.line(cast.instance(), source, SkillTargeting.center(pending.target), 0.3, Particle.END_ROD);
        // Keep the ordinary combat report, but skip the direct-hit skillbook and recursion dispatch.
        var hitRatios = Map.of(SkillDamage.Element.NONE, pending.plan.ratio());
        var result = SkillDamage.hit(cast.targeting(), player, pending.target, cast.stats(),
                SkillDamage.Attack.MELEE, hitRatios, cast.resources().targetStats(pending.target));
        if (result.damaged() || result.evaded()) {
            var telemetryMeta = new SkillEffects.TelemetryMeta(0L, MeleeDualCrestProgram.ID, MeleeDualCrestProgram.ID,
                    0, List.of(), 0L, energy > 0 ? Resource.ENERGY.name() : null, energy);
            cast.resources().skillTelemetryHit(player, pending.target, telemetryMeta,
                    SkillDamage.Attack.MELEE, hitRatios, result);
        }
        cast.reportHit(pending.target, result);
    }

    private static boolean eligible(SkillEffects.Cast cast, LivingEntity target, double range) {
        var eye = cast.player().getPosition().asVec().add(0, cast.player().getEyeHeight(), 0);
        return cast.targeting().oneSphereTarget(cast.instance(), target, eye, range);
    }

}
