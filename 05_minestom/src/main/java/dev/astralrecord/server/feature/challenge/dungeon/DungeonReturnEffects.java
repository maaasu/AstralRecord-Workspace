package dev.astralrecord.server.feature.challenge.dungeon;

import dev.astralrecord.server.feature.challenge.ChallengeRuns.State;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

/** ダンジョン帰還ゲートの旧版ポータル演出。プレイヤー個別の粒子設定は送信側が適用する。 */
public final class DungeonReturnEffects {
    public static final int INTERVAL_TICKS = 10;
    private static final double VIEW_RADIUS = 64;

    public static boolean isVisible(State state) {
        return state == State.COUNTDOWN || state == State.RUNNING || state == State.RESULT;
    }

    public static void show(Instance instance, Pos gate) {
        if (instance == null || gate == null || instance.getPlayers().isEmpty() || !instance.isChunkLoaded(gate)) return;
        var packet = packetAt(gate);
        for (var viewer : instance.getPlayers()) {
            if (isNearby(viewer.getInstance(), instance, viewer.getPosition(), gate)) viewer.sendPacket(packet);
        }
    }

    public static boolean isNearby(Instance viewer, Instance arena, Pos position, Pos gate) {
        return arena != null && viewer == arena
                && position.distanceSquared(gate.add(0, 1, 0)) <= VIEW_RADIUS * VIEW_RADIUS;
    }

    public static ParticlePacket packetAt(Pos gate) {
        return new ParticlePacket(Particle.PORTAL, gate.add(0, 1, 0), new Vec(.42, .78, .10), .08f, 8);
    }

    private DungeonReturnEffects() {}
}
