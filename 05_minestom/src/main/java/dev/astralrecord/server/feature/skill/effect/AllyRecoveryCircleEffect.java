package dev.astralrecord.server.feature.skill.effect;

import dev.astralrecord.server.feature.skill.scripting.program.AllyRecoveryCircleProgram;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.legacy.ArchmageFieldEffects;

/** 認可された陣だけを既存の配置・対象・タスク所有権と同じ経路で発動する。 */
public final class AllyRecoveryCircleEffect {
    private AllyRecoveryCircleEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, MagicCircles circles,
                                          AllyRecoveryCircleProgram.Approved program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params()).orElse(null);
        if (plan == null) return SkillEffects.Execution.FAILED;
        Vec center = MagicTerrain.archmageGround(cast, plan.range());
        if (center == null) return SkillEffects.Execution.FAILED;
        var visual = switch (plan.binding().art()) {
            case ENCHANTED_HIT -> Particle.ENCHANTED_HIT;
            case HEART -> Particle.HEART;
            case END_ROD -> Particle.END_ROD;
        };
        return SkillEffects.Execution.of(ArchmageFieldEffects.openField(circles, cast, plan.binding().scope(), center,
                plan.radius(), plan.duration(), plan.interval(), visual,
                player -> ArchmageFieldEffects.inside(cast, player, center, plan.radius(), 2),
                () -> pulse(cast, plan, center, visual)));
    }

    private static boolean pulse(SkillEffects.Cast cast, AllyRecoveryCircleProgram.Plan plan,
                                 Vec center, Particle visual) {
        boolean any = false;
        for (var target : ArchmageFieldEffects.players(cast, center, plan.radius(), 2).toList()) {
            var stats = ArchmageFieldEffects.stats(cast, target);
            if (stats == null) continue;
            boolean effective = switch (plan.binding().pool()) {
                case SHIELD -> cast.recoverShield(target, SkillDamage.value(stats, "MAX_SHIELD", 0) * plan.power()) > 0;
                case HP -> MagicSkillEffects.heal(cast, target,
                        target.getAttributeValue(Attribute.MAX_HEALTH) * plan.power(), stats);
                case ENG -> cast.recoverEnergy(target, SkillDamage.value(stats, "MAX_ENERGY", 0) * plan.power()) > 0;
            };
            if (effective) {
                any = true;
                SkillVisuals.point(cast.instance(), target.getPosition().asVec().add(0, 0.85, 0), visual);
            }
        }
        return any;
    }
}
