package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.skill.scripting.program.StarweaveFollowupProgram;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;
import net.minestom.server.timer.TaskSchedule;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.RANGED;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.HomingFollowupFlight;
import dev.astralrecord.server.feature.skill.effect.RangedState;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.feature.skill.effect.legacy.PhantomArcherMigrationEffects;

/** 承認済みの追矢を飛ばす。追加の費用や通常攻撃の通知は発生させない。 */
public final class CompiledStarweaveFollowupEffect {
    private CompiledStarweaveFollowupEffect() {}

    public static boolean launch(StarweaveFollowupProgram.Plan plan, SkillEffects.Cast cast, RangedState state,
                          LivingEntity target, BooleanSupplier sameShot, BiConsumer<CombatMob, SkillDamage.Hit> report) {
        Objects.requireNonNull(sameShot);
        Objects.requireNonNull(report);
        if (!(target instanceof CombatMob mob) || plan == null) return false;
        long now = cast.player().getAliveTicks();
        if (now < state.starweaveUntil || !authorized(cast, mob, sameShot, plan.range())) return false;
        Vec eye = eye(cast);
        Vec toTarget = SkillTargeting.center(mob).sub(eye);
        Vec direction = toTarget.lengthSquared() > 1e-8 ? toTarget.normalize() : cast.forward();
        Vec origin = eye.add(direction.mul(plan.launchOffset()));
        var flight = new HomingFollowupFlight(origin, plan.range(),
                plan.ratio(state.marks(cast, mob) > 0, state.hasInheritance(cast)),
                plan.flightTicks() / plan.frameIntervalTicks());
        var hooks = new HomingFollowupFlight.Hooks() {
            @Override public Vec authorizedTarget(double range) {
                return authorized(cast, mob, sameShot, range) ? SkillTargeting.center(mob) : null;
            }
            @Override public boolean visible(Vec previous, Vec next) {
                return SkillTargeting.visible(cast.instance(), previous, next);
            }
            @Override public void trail(Vec previous, Vec next) {
                SkillVisuals.line(cast.instance(), previous, next, .45, Particle.ENCHANT);
            }
            @Override public void impact(double multiplier, Vec point) {
                var hit = SkillDamage.hit(cast.targeting(), cast.player(), mob, cast.stats(), RANGED,
                        Map.of(NONE, multiplier), cast.resources().targetStats(mob));
                if (hit.damaged()) {
                    report.accept(mob, hit);
                    SkillVisuals.point(cast.instance(), point, Particle.ENCHANTED_HIT);
                }
            }
        };
        state.starweaveUntil = now + plan.cooldownTicks();
        SkillVisuals.point(cast.instance(), origin, Particle.ENCHANT);
        cast.instance().scheduler().scheduleTask(
                () -> flight.step(hooks) ? TaskSchedule.tick(plan.frameIntervalTicks()) : TaskSchedule.stop(),
                TaskSchedule.tick(plan.frameIntervalTicks()));
        return true;
    }

    private static boolean authorized(SkillEffects.Cast cast, CombatMob target, BooleanSupplier sameShot, double range) {
        return sameShot.getAsBoolean() && cast.weaponStillHeld() && PhantomArcherMigrationEffects.bow(cast)
                && cast.passive(StarweaveFollowupProgram.ID) != null && target.getInstance() == cast.instance()
                && !target.isDead() && !target.isRemoved() && cast.targeting().canHit(cast.instance(), target)
                && eye(cast).distanceSquared(SkillTargeting.center(target)) <= range * range;
    }

    private static Vec eye(SkillEffects.Cast cast) {
        return cast.player().getPosition().asVec().add(0, cast.player().getEyeHeight(), 0);
    }
}
