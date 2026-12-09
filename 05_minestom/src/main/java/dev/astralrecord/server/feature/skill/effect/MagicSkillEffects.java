package dev.astralrecord.server.feature.skill.effect;

import java.util.Map;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.particle.Particle;

public final class MagicSkillEffects {
    private MagicSkillEffects() {}

    public static boolean heal(SkillEffects.Cast cast, Player target, double baseAmount, Map<String, Double> targetStats) {
        if (!cast.present() || target.isDead() || SkillConditions.healingBlocked(target)) {
            return false;
        }
        double support = Math.max(0, SkillDamage.value(cast.stats(), "SUPPORT_POWER", 0));
        double received = Math.max(0, SkillDamage.value(targetStats, "HEALING_INCREASE", 0));
        float before = target.getHealth();
        double result = Math.min(target.getAttributeValue(Attribute.MAX_HEALTH),
                before + baseAmount * (1 + support / 100) * (1 + received / 100) * cast.hpRecoveryMultiplier());
        return applyHealing(cast, target, result);
    }

    public static boolean applyHealing(SkillEffects.Cast cast, Player target, double result) {
        float before = target.getHealth();
        if (result <= before) return false;
        target.setHealth((float) result);
        float applied = target.getHealth() - before;
        if (applied > 0) cast.resources().healed(cast.player(), target, applied);
        return applied > 0;
    }

    public static void normalRing(SkillEffects.Cast cast, Vec center, double radius, Particle particle) {
        Vec up = cast.right().cross(cast.forward()).normalize();
        for (int index = 0; index < 16; index++) {
            double angle = Math.PI * 2 * index / 16;
            SkillVisuals.point(cast.instance(), center.add(cast.right().mul(radius * Math.cos(angle)))
                    .add(up.mul(radius * Math.sin(angle))), particle);
        }
    }
}
