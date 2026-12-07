package dev.astralrecord.dev2.feature.skill.effect;

import dev.astralrecord.dev2.feature.scripting.MirageRetreatProgram;
import dev.astralrecord.dev2.feature.scripting.StarCleaveProgram;
import java.util.List;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.particle.Particle;

final class SwordSkillEffects {
    private SwordSkillEffects() {}

    static SkillEffects.Execution executeMirageRetreat(SkillEffects.Cast cast, MirageRetreatProgram program) {
        return CompiledMirageRetreatEffect.execute(cast, program,
                (center, direction, radius, particle, rising) -> slash(cast, center, direction, radius, particle, rising));
    }

    static SkillEffects.Execution executeStarCleave(SkillEffects.Cast cast, StarCleaveProgram program) {
        return CompiledStarCleaveEffect.execute(cast, program,
                (center, direction, radius, particle, rising) -> slash(cast, center, direction, radius, particle, rising));
    }

    static boolean shieldImpact(SkillEffects.Cast cast) {
        double radius = cast.positive("radius", 6);
        double ratio = cast.positive("damageRatio", 0.55);
        double reduction = cast.nonnegative("defenseReductionRatio", 30);
        int duration = cast.positiveInt("defenseDebuffDurationTicks", 100);
        Vec center = cast.feet().add(0, 1, 0);
        cast.sound(center, "entity.player.attack.strong", 0.85f, 0.85f);
        cast.sound(center, "item.shield.block", 0.75f, 0.80f);
        for (int ring = 1; ring <= 5; ring++) {
            SkillVisuals.ring(cast.instance(), center.add(0, -0.85, 0), radius * ring / 5, 12 + 4 * ring, Particle.CRIT);
        }
        SkillVisuals.point(cast.instance(), center, Particle.EXPLOSION);
        for (var target : cast.targeting().radius(cast.instance(), center, radius, radius, Integer.MAX_VALUE, false)) {
            var visit = PaladinDefenseDebuffs.capture(target, cast.instance());
            var hit = melee(cast, target, ratio);
            if (hit.evaded()) continue;
            PaladinDefenseDebuffs.apply(cast, target, visit, hit, PaladinDefenseDebuffs.Source.SHIELD_IMPACT, reduction, duration);
            Vec point = SkillTargeting.center(target);
            SkillVisuals.line(cast.instance(), point.add(0, 0.9, 0), point.add(0, -0.4, 0), 0.2, Particle.SMOKE);
        }
        return true;
    }

    private static List<LivingEntity> cone(SkillEffects.Cast cast, Vec feet, Vec eye, Vec forward,
                                            double range, double angle, int maximum) {
        return cast.targeting().cone(cast.instance(), feet, eye, forward, range, angle, maximum);
    }

    private static SkillDamage.Hit melee(SkillEffects.Cast cast, LivingEntity target, double ratio) {
        return cast.strike(target, SkillDamage.Attack.MELEE, SkillDamage.Element.NONE, ratio);
    }

    private static void slash(SkillEffects.Cast cast, Vec center, Vec direction, double radius,
                              Particle particle, boolean rising) {
        Vec flat = direction.withY(0);
        Vec forward = flat.lengthSquared() > 1.0e-8 ? flat.normalize() : new Vec(0, 0, 1);
        Vec right = new Vec(-forward.z(), 0, forward.x());
        for (int band = 0; band < 2; band++) {
            for (int sample = 0; sample <= 12; sample++) {
                double angle = Math.toRadians(-65 + sample * 130.0 / 12);
                Vec offset = forward.mul(Math.cos(angle) * radius).add(right.mul(Math.sin(angle) * radius));
                SkillVisuals.point(cast.instance(), center.add(offset)
                        .add(0, band * 0.14 + (rising ? Math.sin(angle) * 1.1 : 0), 0), particle);
            }
        }
        cast.sound(center, "entity.player.attack.sweep", 0.8f, rising ? 1.4f : 0.9f);
    }
}
