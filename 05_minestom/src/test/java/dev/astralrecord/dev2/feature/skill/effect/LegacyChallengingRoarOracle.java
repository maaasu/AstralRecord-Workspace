package dev.astralrecord.dev2.feature.skill.effect;

import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Cast;
import java.util.function.Supplier;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.TaskSchedule;

final class LegacyChallengingRoarOracle {
    private static final Tag<Object> ROAR = Tag.Transient("astralrecord.skill.challenging_roar");

    private LegacyChallengingRoarOracle() {}

    /** 旧動作との比較専用。実発動の一覧には登録しない。 */
    static boolean challengingRoar(Cast cast) {
        Player player = cast.player();
        Object scope = new Object();
        player.setTag(ROAR, scope);
        int duration = cast.positiveInt("durationTicks", 80);
        int visualInterval = cast.positiveInt("visualIntervalTicks", 5);
        int tauntInterval = cast.positiveInt("tauntIntervalTicks", 20);
        long hold = cast.positiveInt("tauntHoldTicks", 21);
        double radius = cast.positive("radius", 8);
        double height = cast.positive("height", 8);
        int limit = cast.positiveInt("maxTargets", 24);
        cast.sound(cast.feet(), "entity.ravager.roar", 1.35f, 0.85f);
        cast.instance().scheduler().scheduleTask(new Supplier<>() {
            private long elapsed;

            @Override public TaskSchedule get() {
                if (player.getTag(ROAR) != scope) return TaskSchedule.stop();
                if (!cast.present() || elapsed >= duration) {
                    player.removeTag(ROAR);
                    return TaskSchedule.stop();
                }
                Vec center = player.getPosition().asVec().add(0, 1, 0);
                if (elapsed % visualInterval == 0) showRoar(cast, center);
                if (elapsed % tauntInterval == 0) {
                    cast.targeting().radius(cast.instance(), center, radius, height, limit, true).forEach(target ->
                            cast.resources().taunt(player, target, hold));
                }
                long visual = visualInterval - elapsed % visualInterval;
                long taunt = tauntInterval - elapsed % tauntInterval;
                int next = (int) Math.min(duration - elapsed, Math.min(visual, taunt));
                elapsed += next;
                return TaskSchedule.tick(next);
            }
        }, TaskSchedule.nextTick());
        return true;
    }

    private static void showRoar(Cast cast, Vec center) {
        var particle = new ParticlePacket(Particle.WARPED_SPORE, center, Vec.ZERO, 0, 1);
        for (var viewer : cast.instance().getPlayers()) {
            if (viewer != cast.player() && viewer.getPosition().distanceSquared(center) <= 32 * 32) {
                viewer.sendPacket(particle);
            }
        }
    }
}
