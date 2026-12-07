package dev.astralrecord.dev2.feature.skill.effect;

import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;

final class LegacyPiercingLineEffect {
    private LegacyPiercingLineEffect() {}

    /** 旧仕様との比較専用。実発動には登録しない。 */
    static boolean piercingLine(SkillEffects.Cast cast) {
        double range = cast.positive("range", 23);
        double ratio = cast.positive("damageRatio", 1.5);
        double decay = Math.min(1, cast.positive("pierceDecay", 0.8));
        double speed = cast.positive("projectileSpeed", 2);
        double padding = cast.positive("projectileHitRadius", 0.55);
        int maxHits = Math.clamp(cast.positiveInt("maxHits", 3), 2, 6);
        var shot = new SkillEffects.Projectile(range, speed, padding, Particle.END_ROD, Particle.ENCHANTED_HIT);
        cast.sound(cast.eye(), "entity.arrow.shoot", 1, 0.8f);
        int[] hits = {0};
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, maxHits, (target, impact) -> {
            int index = hits[0]++;
            cast.hit(target, SkillDamage.Attack.RANGED, SkillDamage.Element.NONE, ratio * Math.pow(decay, index));
            piercingImpact(cast, impact, index);
        }, (impact, visible) -> piercingImpact(cast, impact, hits[0]));
        return true;
    }

    private static void piercingImpact(SkillEffects.Cast cast, Vec impact, int index) {
        SkillVisuals.ring(cast.instance(), impact, 0.55, 12, Particle.END_ROD);
        cast.sound(impact, "entity.arrow.hit", 0.8f, 1 + index * 0.13f);
    }
}
