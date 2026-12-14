package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.DivineChaserProgram;
import dev.astralrecord.server.feature.skill.SkillDefinition.Resource;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.HomingTargetProjectile;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** MPと防御/筋力は発射時点で、コンテンツの計画は追撃を予約した世代で固定する。 */
public final class CompiledDivineChaserEffect {
    private CompiledDivineChaserEffect() {}

    public static void schedule(SkillEffects.Cast cast, LivingEntity target, DivineChaserProgram.Plan plan) {
        cast.later(plan.delay(), () -> launch(cast, target, plan));
    }

    private static void launch(SkillEffects.Cast cast, LivingEntity target, DivineChaserProgram.Plan plan) {
        if (!cast.present() || !cast.targeting().canHit(cast.instance(), target)) return;
        var stats = cast.supportTargetStats().apply(cast.player());
        if (stats == null) stats = cast.stats();
        double cost = plan.manaCost() * (1 - Math.clamp(SkillDamage.value(stats, "MANA_COST_REDUCTION", 0), 0, 100) / 100);
        if (cost > 0 && !cast.resources().consume(cast.player(), Map.of(Resource.MANA, cost))) return;
        double strength = SkillDamage.value(stats, "STRENGTH", 0);
        double power = (SkillDamage.value(stats, "MELEE_DEFENSE", 0) + SkillDamage.value(stats, "MAGIC_DEFENSE", 0))
                * (strength / 100) + SkillDamage.value(stats, "DEFENSE", 0) / 2;
        var attackStats = new HashMap<>(stats);
        attackStats.put("MELEE_ATTACK", 0d);
        attackStats.put("ATTACK", Math.max(0, power) / Math.max(.01, 1 + strength / 100));
        var flight = plan.flight();
        Vec source = cast.player().getPosition().asVec().add(0, cast.player().getEyeHeight() + flight.aboveEye(), 0);
        SkillVisuals.ring(cast.instance(), source, plan.sphereRadius(), plan.spherePoints(), Particle.WAX_ON);
        var hitRatios = Map.of(SkillDamage.Element.NONE, plan.ratio());
        var telemetryMeta = new SkillEffects.TelemetryMeta(0L, DivineChaserProgram.ID, DivineChaserProgram.ID,
                0, List.of(), 0L, cost > 0 ? Resource.MANA.name() : null, cost);
        HomingTargetProjectile.launch(cast, target, source, plan.speed(), plan.padding(),
                flight.minimumRange(), flight.trailSpacing(), Particle.END_ROD,
                () -> {
                    var hit = SkillDamage.hit(cast.targeting(), cast.player(), target, attackStats,
                            SkillDamage.Attack.MELEE, hitRatios, cast.resources().targetStats(target));
                    if (hit.damaged() || hit.evaded()) {
                        cast.resources().skillTelemetryHit(cast.player(), target, telemetryMeta,
                                SkillDamage.Attack.MELEE, hitRatios, hit);
                    }
                    cast.reportHit(target, hit);
                });
    }
}
