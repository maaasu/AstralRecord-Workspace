package dev.astralrecord.server.feature.skill.effect;

import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;

public final class MagicProjectileSpells {
    private MagicProjectileSpells() {}

    public static boolean elementalBall(SkillEffects.Cast cast) {
        double range = cast.positive("range", 16);
        double radius = cast.positive("radius", 2.25);
        double speed = cast.positive("projectileSpeed", 1.45);
        double padding = cast.positive("projectileHitRadius", 0.45);
        double ratio = cast.positive("damageRatio", 2.45);
        int limit = cast.positiveInt("maxTargets", 4);
        var shot = new SkillEffects.Projectile(range, speed, padding, Particle.ENCHANT, Particle.ENCHANT, SkillDamage.Element.NONE);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, 1,
                (target, impact) -> detonate(cast, impact, impact, radius, ratio, limit),
                (impact, safe) -> detonate(cast, impact, safe, radius, ratio, limit));
        cast.sound(cast.eye(), "block.amethyst_block.chime", 0.9f, 1.25f);
        return true;
    }

    private static void detonate(SkillEffects.Cast cast, Vec display, Vec center, double radius,
                                 double ratio, int limit) {
        SkillVisuals.ring(cast.instance(), display, radius, 24, Particle.ENCHANT);
        SkillVisuals.point(cast.instance(), display, Particle.FLAME);
        SkillVisuals.point(cast.instance(), display, Particle.SNOWFLAKE);
        SkillVisuals.point(cast.instance(), display, Particle.ELECTRIC_SPARK);
        cast.sound(display, "entity.firework_rocket.blast", 0.8f, 1.35f);
        for (var target : cast.targeting().radius(cast.instance(), center, radius, limit)) {
            double applied = cast.hasCondition(target) ? ratio * 2 : ratio;
            cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.NONE, applied);
        }
    }
}
