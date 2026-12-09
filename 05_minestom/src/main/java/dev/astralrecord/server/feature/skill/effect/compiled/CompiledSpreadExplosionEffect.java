package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.SpreadExplosionProgram;
import dev.astralrecord.server.feature.skill.effect.SkillEffects.Cast;
import java.util.Set;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import dev.astralrecord.server.feature.skill.effect.RangedProjectiles;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.VerdantBurstVisual;

public final class CompiledSpreadExplosionEffect {
    private CompiledSpreadExplosionEffect() {}

    public static boolean start(Cast cast, SpreadExplosionProgram.Plan plan) {
        if (plan == null || !cast.present()) return false;
        var muzzle = cast.eye().add(cast.forward().mul(plan.muzzleAdvance()));
        for (var aim : RangedProjectiles.directions(cast.forward(), plan.projectileCount(), plan.angle())) {
            var flight = new RangedProjectiles.Ballistic(aim.mul(plan.speed()), 0,
                    (int) Math.ceil(plan.range() / plan.speed()) + 1, plan.range(), plan.padding(), 1,
                    null, null);
            // 共通飛翔体は最初の敵または壁で止まる。爆発は同じ矢につき一回だけ。
            RangedProjectiles.ballistic(cast, muzzle, flight, Double.POSITIVE_INFINITY, Set.of(),
                    (target, point) -> explode(cast, point, target, plan),
                    (block, point) -> explode(cast, point, null, plan),
                    (from, to) -> VerdantBurstVisual.flight(cast, from, to));
        }
        VerdantBurstVisual.launch(cast, muzzle);
        return true;
    }

    private static void explode(Cast cast, Vec point, LivingEntity direct, SpreadExplosionProgram.Plan plan) {
        if (direct != null) hit(cast, direct, plan.direct(), plan.conditionMultiplier());
        int gather = direct == null ? plan.limit() : plan.limit() + 1;
        for (var target : cast.targeting().sphere(cast.instance(), point, plan.radius(), gather, true).stream()
                .filter(candidate -> direct == null || !candidate.getUuid().equals(direct.getUuid()))
                .limit(plan.limit()).toList()) {
            hit(cast, target, plan.splash(), plan.conditionMultiplier());
        }
        VerdantBurstVisual.impact(cast, point, direct != null, plan.radius());
    }

    private static void hit(Cast cast, LivingEntity target, double ratio, double affectedMultiplier) {
        cast.strike(target, SkillDamage.Attack.RANGED, SkillDamage.Element.NONE,
                ratio * (cast.hasCondition(target) ? affectedMultiplier : 1d));
    }
}
