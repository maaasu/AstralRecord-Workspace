package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.HealAuraProgram;
import java.util.Comparator;
import java.util.HashSet;
import java.util.UUID;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.MagicSkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 明示的な検証用接続。旧範囲回復と同じ共有回復境界で、ゲームへの変更を一度だけ適用する。 */
public final class CompiledHealAuraEffect {
    private CompiledHealAuraEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, HealAuraProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var cues = program.cues();
        SkillVisuals.ring(cast.instance(), cast.feet(), plan.radius(), cues.ringPoints(), Particle.END_ROD);
        SkillVisuals.point(cast.instance(), cast.feet().add(0, cues.casterHeartHeight(), 0), Particle.HEART);
        var completed = new HashSet<UUID>();
        cast.instance().getPlayers().stream()
                .filter(target -> target.isOnline() && !target.isDead())
                .filter(target -> {
                    var delta = target.getPosition().asVec().sub(cast.feet());
                    return plan.contains(delta.x(), delta.y(), delta.z());
                })
                .sorted(Comparator.comparing(target -> target.getUuid().toString()))
                .forEach(target -> {
                    if (!completed.add(target.getUuid())) return;
                    var stats = target == cast.player() ? cast.stats() : cast.supportTargetStats().apply(target);
                    if (stats == null) return;
                    // 先の対象の回復通知で後続のHPが変更された場合も、その時点の値を使う。
                    double amount = plan.baseAmount(target.getHealth());
                    if (MagicSkillEffects.heal(cast, target, amount, stats)) {
                        SkillVisuals.point(cast.instance(), target.getPosition().asVec().add(0, cues.healedHeartHeight(), 0), Particle.HEART);
                    }
                });
        return SkillEffects.Execution.ACCEPTED;
    }
}
