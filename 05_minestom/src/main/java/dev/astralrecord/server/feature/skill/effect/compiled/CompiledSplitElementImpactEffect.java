package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.SplitElementImpactProgram;
import dev.astralrecord.server.feature.skill.effect.SkillEffects.Cast;
import java.util.EnumMap;
import java.util.Set;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.ParadoxBoltVisual;
import dev.astralrecord.server.feature.skill.effect.RangedProjectiles;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;

public final class CompiledSplitElementImpactEffect {
    private CompiledSplitElementImpactEffect() {}

    public static boolean start(Cast cast, SplitElementImpactProgram.Plan plan) {
        if (plan == null || !cast.present()) return false;
        ParadoxBoltVisual.launch(cast);
        var shot = new RangedProjectiles.Ballistic(cast.forward().mul(plan.speed()), 0,
                (int) Math.ceil(plan.range() / plan.speed()) + 1, plan.range(), plan.padding(), 1, Particle.ENCHANT, null);
        RangedProjectiles.ballistic(cast, cast.eye(), shot, Double.POSITIVE_INFINITY, Set.of(), (target, point) -> {
            hit(cast, target, 1d, plan);
            ParadoxBoltVisual.impact(cast, point);
        }, (block, point) -> ParadoxBoltVisual.impact(cast, point),
                (from, to) -> ParadoxBoltVisual.flight(cast, from, to));
        return true;
    }

    public static void inherited(Cast cast, LivingEntity target, Vec point, double multiplier, SplitElementImpactProgram.Plan plan) {
        if (!cast.present() || target == null || target.isDead()) return;
        ParadoxBoltVisual.impact(cast, point);
        hit(cast, target, multiplier, plan);
    }

    private static void hit(Cast cast, LivingEntity target, double multiplier, SplitElementImpactProgram.Plan plan) {
        boolean affected = plan.matchAny().stream().anyMatch(key -> cast.hasCondition(target, SkillConditions.Type.valueOf(key)));
        double total = (plan.baseRatio() + (affected ? plan.conditionBonus() : 0d)) * multiplier;
        var split = new EnumMap<SkillDamage.Element, Double>(SkillDamage.Element.class);
        if (plan.fire() > 0) split.put(SkillDamage.Element.FIRE, total * plan.fire());
        if (plan.ice() > 0) split.put(SkillDamage.Element.ICE, total * plan.ice());
        cast.strike(target, SkillDamage.Attack.RANGED, split);
    }
}
