package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.ChallengingRoarProgram;
import java.util.function.Supplier;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;

/** スナップショット化した周期と範囲を使い、ヘイト制御は既存の戦闘処理へ渡す。 */
public final class CompiledChallengingRoarEffect {
    private static final Tag<Object> ACTIVE = Tag.Transient("astralrecord.skill.challenging_roar");

    private CompiledChallengingRoarEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, ChallengingRoarProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var player = cast.player();
        Object scope = new Object();
        player.setTag(ACTIVE, scope);
        cast.sound(cast.feet(), "entity.ravager.roar", plan.volume(), plan.pitch());
        cast.instance().scheduler().scheduleTask(new Supplier<>() {
            private long elapsed;

            @Override public TaskSchedule get() {
                if (player.getTag(ACTIVE) != scope) return TaskSchedule.stop();
                if (!cast.present() || elapsed >= plan.duration()) {
                    player.removeTag(ACTIVE);
                    return TaskSchedule.stop();
                }
                var center = player.getPosition().asVec().add(0, plan.centerOffset(), 0);
                if (elapsed % plan.visualInterval() == 0) show(cast, center, plan.viewerDistance());
                if (elapsed % plan.tauntInterval() == 0) {
                    cast.targeting().radius(cast.instance(), center, plan.radius(), plan.height(), plan.limit(), true)
                            .forEach(target -> cast.resources().taunt(player, target, plan.hold()));
                }
                long untilVisual = plan.visualInterval() - elapsed % plan.visualInterval();
                long untilTaunt = plan.tauntInterval() - elapsed % plan.tauntInterval();
                int delay = (int) Math.min(plan.duration() - elapsed, Math.min(untilVisual, untilTaunt));
                elapsed += delay;
                return TaskSchedule.tick(delay);
            }
        }, TaskSchedule.nextTick());
        return SkillEffects.Execution.ACCEPTED;
    }

    private static void show(SkillEffects.Cast cast, Vec center, double viewerDistance) {
        var packet = new ParticlePacket(Particle.WARPED_SPORE, center, Vec.ZERO, 0, 1);
        double limitSquared = viewerDistance * viewerDistance;
        for (var viewer : cast.instance().getPlayers()) {
            if (viewer != cast.player() && viewer.getPosition().distanceSquared(center) <= limitSquared) {
                viewer.sendPacket(packet);
            }
        }
    }
}
