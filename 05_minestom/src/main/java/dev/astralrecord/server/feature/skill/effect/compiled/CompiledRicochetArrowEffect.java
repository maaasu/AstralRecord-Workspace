package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.RicochetArrowProgram;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.RANGED;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 直射、継承それぞれの反跳条件を、同じ所有者・UUID順の命中処理へ渡す。 */
public final class CompiledRicochetArrowEffect {
    private CompiledRicochetArrowEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, RicochetArrowProgram.DirectPlan plan) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var shot = plan.flight();
        var bounce = plan.bounce();
        cast.sound(cast.eye(), "entity.arrow.shoot", shot.volume(), shot.pitch());
        SkillEffects.projectile(cast, shot.range(), shot.speed(), shot.padding(),
                Particle.ELECTRIC_SPARK, Particle.ENCHANTED_HIT,
                (target, impact) -> begin(cast, target, impact, bounce, bounce.ratio()), null);
        return SkillEffects.Execution.ACCEPTED;
    }

    public static void inherited(SkillEffects.Cast cast, LivingEntity first, Vec impact, double multiplier,
                          RicochetArrowProgram.InheritedPlan plan) {
        if (!cast.present()) return;
        var bounce = plan.bounce();
        begin(cast, first, impact, bounce, bounce.ratio() * multiplier);
    }

    private static void begin(SkillEffects.Cast cast, LivingEntity target, Vec impact,
                              RicochetArrowProgram.Bounce plan, double ratio) {
        var visited = new HashSet<UUID>();
        visited.add(target.getUuid());
        // 実被弾の成否にかかわらず、衝突した対象から反跳を始める。
        cast.hit(target, RANGED, NONE, ratio);
        bounce(cast, impact, visited, plan, ratio * plan.decay(), plan.count(), 1);
    }

    private static void bounce(SkillEffects.Cast cast, Vec from, Set<UUID> visited, RicochetArrowProgram.Bounce plan,
                               double ratio, int remaining, int index) {
        if (remaining <= 0) return;
        var route = plan.route();
        cast.later(route.delay(), () -> cast.targeting().sphere(cast.instance(), from, plan.radius(), route.candidates()).stream()
                .filter(target -> !visited.contains(target.getUuid()))
                .filter(target -> {
                    if (route.visibility() == RicochetArrowProgram.Visibility.SPHERE) return true;
                    Vec destination = destination(target, route.anchor());
                    return from.distanceSquared(destination) > 1.0e-8
                            && SkillTargeting.visible(cast.instance(), from, destination);
                })
                .findFirst().ifPresent(target -> {
                    visited.add(target.getUuid());
                    Vec destination = destination(target, route.anchor());
                    SkillVisuals.line(cast.instance(), from, destination, route.spacing(), Particle.ELECTRIC_SPARK);
                    var impact = route.impact();
                    if (impact != null) {
                        SkillVisuals.point(cast.instance(), destination, Particle.ENCHANTED_HIT);
                        cast.sound(destination, "entity.arrow.hit", impact.volume(), 1 + impact.pitchStep() * index);
                    }
                    cast.hit(target, RANGED, NONE, ratio);
                    bounce(cast, destination, visited, plan, ratio * plan.decay(), remaining - 1, index + 1);
                }));
    }

    private static Vec destination(LivingEntity target, RicochetArrowProgram.Anchor anchor) {
        return switch (anchor) {
            case FEET_PLUS_ONE -> target.getPosition().asVec().add(0, 1, 0);
            case BODY_CENTER -> SkillTargeting.center(target);
        };
    }
}
