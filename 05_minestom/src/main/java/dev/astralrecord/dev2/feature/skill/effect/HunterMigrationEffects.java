package dev.astralrecord.dev2.feature.skill.effect;

import dev.astralrecord.dev2.feature.skill.effect.RangedProjectiles.Ballistic;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Cast;
import java.util.HashSet;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Attack.RANGED;
import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element.NONE;

final class HunterMigrationEffects {
    private HunterMigrationEffects() {}

    static boolean healArrow(Cast cast, boolean alpha) {
        if (alpha) RangedState.of(cast).healReceived = RangedState.until(cast, 60, true);
        var shot = new Ballistic(cast.forward().mul(cast.positive("projectileSpeed", 1.25)), 0.14, 80, 48,
                cast.positive("projectileHitRadius", 0.45), Integer.MAX_VALUE, Particle.HAPPY_VILLAGER, Particle.HEART);
        RangedProjectiles.ballistic(cast, cast.eye(), shot, Double.POSITIVE_INFINITY, (target, impact) -> {
            cast.hit(target, RANGED, NONE, cast.positive("damageRatio", 0.36));
            healingArea(cast, impact, alpha);
        }, (impact, visible) -> healingArea(cast, visible, alpha));
        cast.sound(cast.eye(), "entity.arrow.shoot", 1f, 0.78f);
        return true;
    }

    private static void healingArea(Cast cast, Vec center, boolean alpha) {
        double radius = cast.positive("radius", 2);
        var healed = new HashSet<UUID>();
        cast.sound(center, "block.beacon.power_select", 0.8f, 1.35f);
        SkillVisuals.point(cast.instance(), center, Particle.HEART);
        cast.repeat(cast.positiveInt("areaDurationTicks", 60), tick -> {
            if (tick % 5 == 0) SkillVisuals.ring(cast.instance(), center, radius, 20, Particle.HAPPY_VILLAGER);
            for (var player : cast.instance().getPlayers()) {
                Vec delta = player.getPosition().asVec().sub(center);
                if (!player.isOnline() || player.isDead() || Math.abs(delta.y()) > radius
                        || delta.withY(0).lengthSquared() > radius * radius) continue;
                var stats = player == cast.player() ? cast.stats() : cast.supportTargetStats().apply(player);
                if (stats == null || !healed.add(player.getUuid())) continue;
                double amount = alpha ? player.getAttributeValue(Attribute.MAX_HEALTH)
                        * cast.positive("healPercent", 3.5) / 100d : cast.positive("healAmount", 45);
                if (MagicSkillEffects.heal(cast, player, amount, RangedState.modified(player, stats))) {
                    SkillVisuals.point(cast.instance(), player.getPosition().asVec().add(0, 1, 0), Particle.HEART);
                }
            }
        });
    }
}
