package dev.astralrecord.server.feature.skill;

import java.util.ArrayList;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

/** Paperと同じ、足元から半径6ブロック内の点火中の焚き火だけを利用する。 */
final class CampfireRecovery {
    private static final int RADIUS = 6;
    private static final int RADIUS_SQUARED = RADIUS * RADIUS;

    private CampfireRecovery() {}

    static void present(Player source, Predicate<Player> packReady) {
        var feet = source.getPosition();
        var world = source.getInstance();
        if (world == null) return;
        double yaw = Math.toRadians(feet.yaw());
        var center = feet.add(-.45d * Math.sin(yaw), 1.05d, .45d * Math.cos(yaw));
        var packet = new ParticlePacket(Particle.HEART, center, new Vec(.18d, .14d, .18d), 0f, 3);
        // HudPlayer applies each receiver's density exactly once.
        var nearby = new ArrayList<Player>();
        nearby.add(source);
        sendHeart(source, packet);
        int candidates = 0;
        for (var viewer : source.getViewers()) {
            if (viewer == source || viewer.getInstance() != world
                    || viewer.getPosition().distanceSquared(center) > 144d) continue;
            if (candidates++ >= 32) break;
            nearby.add(viewer);
            sendHeart(viewer, packet);
        }
        CampfireSpark.show(source, world, center, nearby, packReady);
    }

    private static void sendHeart(Player viewer, ParticlePacket packet) {
        if (viewer.isOnline() && viewer.getPlayerConnection().getServerState() == ConnectionState.PLAY) {
            viewer.sendPacket(packet);
        }
    }

    static boolean litNearby(Instance instance, Pos feet) {
        if (instance == null) return false;
        int x0 = (int) Math.ceil(feet.x() - RADIUS - .5d);
        int x1 = (int) Math.floor(feet.x() + RADIUS - .5d);
        int z0 = (int) Math.ceil(feet.z() - RADIUS - .5d);
        int z1 = (int) Math.floor(feet.z() + RADIUS - .5d);
        int y0 = (int) Math.ceil(feet.y() - RADIUS - .5d);
        int y1 = (int) Math.floor(feet.y() + RADIUS - .5d);
        for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) {
            for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
                var chunk = instance.getChunk(cx, cz);
                if (chunk == null) continue;
                chunk.lockReadLock();
                try {
                    if (!chunk.isLoaded()) continue;
                    int minY = Math.max(y0, chunk.getMinSection() * 16);
                    int maxY = Math.min(y1, chunk.getMaxSection() * 16 - 1);
                    for (int x = Math.max(x0, cx << 4); x <= Math.min(x1, (cx << 4) + 15); x++) {
                        double dx = x + .5d - feet.x();
                        for (int z = Math.max(z0, cz << 4); z <= Math.min(z1, (cz << 4) + 15); z++) {
                            double dz = z + .5d - feet.z();
                            double horizontal = dx * dx + dz * dz;
                            if (horizontal > RADIUS_SQUARED) continue;
                            for (int y = minY; y <= maxY; y++) {
                                double dy = y + .5d - feet.y();
                                if (horizontal + dy * dy > RADIUS_SQUARED) continue;
                                Block block = chunk.getBlock(x, y, z);
                                if ((block.compare(Block.CAMPFIRE) || block.compare(Block.SOUL_CAMPFIRE))
                                        && "true".equals(block.getProperty("lit"))) return true;
                            }
                        }
                    }
                } finally {
                    chunk.unlockReadLock();
                }
            }
        }
        return false;
    }
}
