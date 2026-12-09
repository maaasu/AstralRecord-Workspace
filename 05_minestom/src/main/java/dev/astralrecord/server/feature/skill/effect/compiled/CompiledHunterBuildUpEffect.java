package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.HunterBuildUpProgram;
import java.util.function.Supplier;
import net.minestom.server.particle.Particle;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.feature.skill.effect.RangedState;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 比較候補。通常のバフ欄と効果発動を再利用し、追加の射撃・リソース消費もゲスト呼び出しも行わない。 */
public final class CompiledHunterBuildUpEffect {
    private CompiledHunterBuildUpEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, HunterBuildUpProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var state = RangedState.of(cast);
        var buff = RangedState.until(cast, plan.duration(), plan.rangedRatio());
        state.rangedPower = buff;
        cast.sound(cast.feet(), "block.beacon.power_select", 0.8f, 1.2f);
        SkillVisuals.ring(cast.instance(), cast.feet(), 0.85, 16, Particle.ENCHANT);
        final double amount = SkillDamage.value(cast.stats(), "MAX_ENERGY", 0) * plan.energyRatio();
        cast.instance().scheduler().scheduleTask(new Supplier<>() {
            private long nextRecovery = plan.pulseInterval();

            @Override public TaskSchedule get() {
                if (!cast.present() || state.rangedPower != buff || nextRecovery > plan.duration()) return TaskSchedule.stop();
                if (cast.recoverEnergy(cast.player(), amount) > 0) {
                    SkillVisuals.point(cast.instance(), cast.player().getPosition().asVec().add(0, 1, 0),
                            Particle.HAPPY_VILLAGER);
                }
                nextRecovery += plan.pulseInterval();
                return nextRecovery <= plan.duration() ? TaskSchedule.tick(plan.pulseInterval()) : TaskSchedule.stop();
            }
        }, TaskSchedule.tick(plan.pulseInterval()));
        return SkillEffects.Execution.ACCEPTED;
    }
}
