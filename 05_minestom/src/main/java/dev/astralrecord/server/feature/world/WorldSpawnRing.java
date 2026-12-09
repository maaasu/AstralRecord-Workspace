package dev.astralrecord.server.feature.world;

import java.util.List;
import java.util.stream.IntStream;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

/** ワールドマスターで指定されたスポーンの近傍だけに旧Paperの周回を描画する。 */
public final class WorldSpawnRing {
    private static final int PERIOD = 5;
    private static final int NORMAL_POINTS = 6;
    private static final double VIEW_RADIUS_SQUARED = 64.0 * 64.0;

    private WorldSpawnRing() {}

    public static void register(Worlds worlds) {
        MinecraftServer.getGlobalEventHandler().addListener(PlayerTickEvent.class, event -> {
            var player = event.getPlayer();
            long tick = player.getAliveTicks();
            if (tick % PERIOD != 0) return;
            var spawn = worlds.particleSpawn(player.getInstance());
            if (!inRange(spawn, player.getPosition())) return;
            // 通常の送信経路でプレイヤー設定のパーティクル密度が適用される。
            points(spawn, tick / PERIOD).forEach(point ->
                    player.sendPacket(new ParticlePacket(Particle.END_ROD, point, Vec.ZERO, 0f, 1)));
        });
    }

    static boolean inRange(Pos spawn, Pos viewer) {
        return spawn != null && spawn.distanceSquared(viewer) <= VIEW_RADIUS_SQUARED;
    }

    static List<Pos> points(Pos center, long frame) {
        double angle = frame * .22;
        double radius = 1.5 + Math.sin(angle * .65) * .12;
        return IntStream.range(0, NORMAL_POINTS).mapToObj(i -> {
            double step = angle + Math.PI * 2 * i / NORMAL_POINTS;
            return center.add(Math.cos(step) * radius, 1.15 + Math.sin(angle * 1.4 + i * .9) * .25,
                    Math.sin(step) * radius);
        }).toList();
    }
}
