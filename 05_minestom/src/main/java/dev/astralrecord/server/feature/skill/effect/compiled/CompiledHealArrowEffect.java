package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.HealArrowProgram;
import dev.astralrecord.server.feature.skill.effect.RangedProjectiles.Ballistic;
import dev.astralrecord.server.feature.skill.effect.SkillEffects.Cast;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.RANGED;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.MagicSkillEffects;
import dev.astralrecord.server.feature.skill.effect.RangedProjectiles;
import dev.astralrecord.server.feature.skill.effect.RangedState;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 両版の投射物、範囲内の一度限りの回復、αの状態を共通基盤へ接続する。 */
public final class CompiledHealArrowEffect {
    private CompiledHealArrowEffect() {}

    public static SkillEffects.Execution execute(Cast cast, HealArrowProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        if (plan.receivedBuffTicks() > 0)
            RangedState.of(cast).healReceived = RangedState.until(cast, plan.receivedBuffTicks(), true);
        var flight = plan.flight();
        String impactStyle = program.implementationId();
        var shot = new Ballistic(cast.forward().mul(flight.speed()), flight.gravity(), flight.ticks(), flight.range(),
                flight.padding(), Integer.MAX_VALUE, Particle.HAPPY_VILLAGER, Particle.HEART);
        RangedProjectiles.ballistic(cast, cast.eye(), shot, Double.POSITIVE_INFINITY, (target, impact) -> {
            cast.hit(target, RANGED, NONE, flight.damage());
            healingArea(cast, impact, plan.area(), plan.landing(), impactStyle);
        }, (impact, visible) -> healingArea(cast, visible, plan.area(), plan.landing(), impactStyle));
        cast.sound(cast.eye(), "entity.arrow.shoot", plan.launch().volume(), plan.launch().pitch());
        return SkillEffects.Execution.ACCEPTED;
    }

    private static void healingArea(Cast cast, Vec center, HealArrowProgram.Area area,
                                    HealArrowProgram.Sound landing, String impactStyle) {
        var healed = new HashSet<UUID>();
        double radius = area.radius();
        cast.sound(center, "block.beacon.power_select", landing.volume(), landing.pitch());
        Set<Player> dedicated = cast.resources().showHealArrowImpact(cast.player(), center, impactStyle);
        SkillVisuals.point(cast.instance(), center, Particle.HEART, dedicated);
        cast.repeat(area.duration(), tick -> {
            if (tick % area.ringInterval() == 0)
                SkillVisuals.ring(cast.instance(), center, radius, area.ringPoints(), Particle.HAPPY_VILLAGER);
            for (var player : cast.instance().getPlayers()) {
                Vec delta = player.getPosition().asVec().sub(center);
                if (!player.isOnline() || player.isDead() || Math.abs(delta.y()) > radius
                        || delta.withY(0).lengthSquared() > radius * radius) continue;
                var stats = player == cast.player() ? cast.stats() : cast.supportTargetStats().apply(player);
                if (stats == null || !healed.add(player.getUuid())) continue;
                double amount = area.healing() == HealArrowProgram.Healing.PERCENT_MAX_HEALTH
                        ? player.getAttributeValue(Attribute.MAX_HEALTH) * area.amount() / 100d : area.amount();
                if (MagicSkillEffects.heal(cast, player, amount, RangedState.modified(player, stats))) {
                    SkillVisuals.point(cast.instance(), player.getPosition().asVec().add(0, 1, 0), Particle.HEART);
                }
            }
        });
    }
}
