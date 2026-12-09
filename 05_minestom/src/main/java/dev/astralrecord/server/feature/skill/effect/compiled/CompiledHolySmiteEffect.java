package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.HolySmiteProgram;
import java.util.Objects;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.feature.skill.effect.legacy.DefensiveMigrationEffects;

/** 聖撃だけの演出と攻撃。柱の管理・移動・抽選をパラディンシールドと共有する。 */
public final class CompiledHolySmiteEffect {
    private CompiledHolySmiteEffect() {}

    @FunctionalInterface
    public interface PillarHost {
        /** 共通の柱として登録し、存続中だけplanを保持する。 */
        void start(SkillEffects.Cast cast, HolySmiteProgram.Plan plan);
    }

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, HolySmiteProgram program, PillarHost host) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        Objects.requireNonNull(host).start(cast, program.resolve(cast.params()));
        return SkillEffects.Execution.ACCEPTED;
    }

    public static void drawIdle(SkillEffects.Cast cast, Vec center, int frame, HolySmiteProgram.Plan plan) {
        var cue = plan.cues();
        if (frame % cue.idleInterval() != 0) return;
        var top = center.add(0, plan.pillar().pillarHeight(), 0);
        SkillVisuals.line(cast.instance(), center, top, cue.idleSpacing(), Particle.END_ROD);
        SkillVisuals.ring(cast.instance(), center.add(0, cue.idleRingHeight(), 0),
                cue.idleRingRadius(), cue.idleRingPoints(), Particle.WAX_ON);
    }

    public static void impact(SkillEffects.Cast cast, LivingEntity target, HolySmiteProgram.Plan plan) {
        var p = plan.pillar();
        var cue = plan.cues();
        var position = target.getPosition().asVec();
        var top = position.add(0, p.pillarHeight(), 0);
        SkillVisuals.line(cast.instance(), top, position, cue.hitSpacing(), Particle.END_ROD);
        SkillVisuals.ring(cast.instance(), top, p.slashRingRadius(), cue.slashRingPoints(), Particle.WAX_ON);
        var hit = cast.strike(target, MELEE, NONE, p.damageRatio());
        if (hit.evaded()) return;
        // ガード等でHPが減らなくても非回避なら衰弱を試行する。パラディンシールドの柱ではこの経路を呼ばない。
        var w = plan.weakness();
        cast.condition(target, SkillConditions.Type.WEAKNESS, w.chance(), w.duration(), w.strength(), MELEE);
        if (hit.damaged()) DefensiveMigrationEffects.chaseHolyHit(cast, target);
    }
}
