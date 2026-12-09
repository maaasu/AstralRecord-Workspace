package dev.astralrecord.server.feature.skill.effect.legacy;

import dev.astralrecord.server.feature.skill.effect.SkillConditions.Type;
import dev.astralrecord.server.feature.skill.effect.SkillDamage.Element;
import dev.astralrecord.server.feature.skill.effect.SkillEffects.Cast;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.RANGED;
import dev.astralrecord.server.feature.skill.effect.RangedProjectiles;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

public final class SharpshooterMigrationEffects {
    private SharpshooterMigrationEffects() {}

    public static void inheritedPierce(Cast cast, LivingEntity first, Vec impact, Vec direction, double multiplier) {
        int maxHits = cast.positiveInt("maxHits", 3);
        pierce(cast, first, impact, multiplier, 0);
        if (maxHits <= 1) return;
        double speed = cast.positive("projectileSpeed", 2);
        double range = cast.positive("range", 23);
        var shot = new RangedProjectiles.Ballistic(direction.mul(speed), 0, (int) Math.ceil(range / speed),
                range, cast.positive("projectileHitRadius", 0.55), maxHits, Particle.ELECTRIC_SPARK, Particle.CRIT);
        var contacts = new AtomicInteger(1);
        RangedProjectiles.ballistic(cast, impact.add(direction.mul(0.1)), shot, Double.POSITIVE_INFINITY,
                Set.of(first.getUuid()), (target, position) -> pierce(cast, target, position, multiplier, contacts.getAndIncrement()),
                (block, visible) -> {});
    }

    private static void pierce(Cast cast, LivingEntity target, Vec impact, double multiplier, int index) {
        double ratio = cast.positive("damageRatio", 1.5) * multiplier * Math.pow(cast.positive("pierceDecay", 0.8), index);
        cast.hit(target, RANGED, Element.NONE, ratio);
        SkillVisuals.ring(cast.instance(), impact, 0.3, 8, Particle.ELECTRIC_SPARK);
    }
}
