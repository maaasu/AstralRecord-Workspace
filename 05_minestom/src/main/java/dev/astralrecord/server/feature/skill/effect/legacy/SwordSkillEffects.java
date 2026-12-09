package dev.astralrecord.server.feature.skill.effect.legacy;

import dev.astralrecord.server.feature.skill.scripting.program.MirageRetreatProgram;
import dev.astralrecord.server.feature.skill.scripting.program.StarCleaveProgram;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledMirageRetreatEffect;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledStarCleaveEffect;

public final class SwordSkillEffects {
    private SwordSkillEffects() {}

    public static SkillEffects.Execution executeMirageRetreat(SkillEffects.Cast cast, MirageRetreatProgram program) {
        return CompiledMirageRetreatEffect.execute(cast, program,
                (center, direction, radius, particle, rising) -> slash(cast, center, direction, radius, particle, rising));
    }

    public static SkillEffects.Execution executeStarCleave(SkillEffects.Cast cast, StarCleaveProgram program) {
        return CompiledStarCleaveEffect.execute(cast, program,
                (center, direction, radius, particle, rising) -> slash(cast, center, direction, radius, particle, rising));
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
