package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.ExeptStampProgram;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 状態・タスク・タイトルは既存Flightが所有し、このアダプターは指示と実行補助だけを返す。 */
public final class CompiledExeptStampEffect {
    public enum Action { KEEP, DIVE, LAND, FINISH, SUPERSEDED }
    public record Step(Action action, int elapsed, boolean leftGround, boolean previousSneaking, boolean diving) {}

    private CompiledExeptStampEffect() {}

    public static Step decide(ExeptStampProgram.Plan plan, boolean sameFlight, boolean present, int elapsed,
                       boolean leftGround, boolean previousSneaking, boolean diving,
                       boolean grounded, boolean sneaking, boolean movementBlocked) {
        if (!sameFlight) return new Step(Action.SUPERSEDED, elapsed, leftGround, previousSneaking, diving);
        if (!present) return new Step(Action.FINISH, elapsed, leftGround, previousSneaking, diving);
        // Only this old Flight's owner can advance elapsed. The timeout wins even on a landing tick.
        int incremented = elapsed == Integer.MAX_VALUE ? elapsed : elapsed + 1;
        if (elapsed >= plan.timeout())
            return new Step(Action.FINISH, incremented, leftGround, previousSneaking, diving);
        if (!grounded) {
            if (!diving && sneaking && !previousSneaking && !movementBlocked)
                return new Step(Action.DIVE, incremented, true, sneaking, true);
            return new Step(Action.KEEP, incremented, true, sneaking, diving);
        }
        if (leftGround) return new Step(diving ? Action.LAND : Action.FINISH, incremented, true, previousSneaking, diving);
        return new Step(Action.KEEP, incremented, false, sneaking, diving);
    }

    public static Vec launchVelocity(Vec forward, Vec playerHorizontalDirection, ExeptStampProgram.Plan plan) {
        Vec direction = forward.withY(0);
        if (direction.lengthSquared() <= 1e-8) direction = playerHorizontalDirection;
        return direction.normalize().mul(plan.horizontal()).withY(plan.vertical()).mul(20);
    }

    public static void dive(SkillEffects.Cast cast, ExeptStampProgram.Plan plan) {
        cast.player().setVelocity(new Vec(0, -20 * plan.dive(), 0));
        cast.sound(cast.player().getPosition().asVec(), "entity.player.attack.sweep",
                plan.diveSound().volume(), plan.diveSound().pitch());
    }

    public static void land(SkillEffects.Cast cast, ExeptStampProgram.Plan plan) {
        Vec feet = cast.player().getPosition().asVec();
        var trail = plan.trail();
        var ground = SkillTargeting.blockHit(cast.instance(), feet.add(0, trail.groundRise(), 0), new Vec(0, -trail.groundDrop(), 0));
        Vec impact = ground == null ? feet : ground.position().add(0, trail.floorGap(), 0);
        double radius = plan.radius();
        for (var target : cast.targeting().radius(cast.instance(), impact, radius, radius, Integer.MAX_VALUE, true)) {
            if (cast.hit(target, MELEE, NONE, plan.damage())) cast.slow(target, plan.slow(), plan.slowTicks());
        }
        SkillVisuals.ring(cast.instance(), impact, radius, trail.cloudPoints(), Particle.CLOUD);
        SkillVisuals.ring(cast.instance(), impact, radius * trail.critScale(), trail.critPoints(), Particle.CRIT);
        cast.sound(impact, "entity.generic.explode", plan.impactSound().volume(), plan.impactSound().pitch());
    }
}
