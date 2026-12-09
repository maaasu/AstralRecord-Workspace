package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.UUID;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.utils.block.BlockIterator;

/** Server-authoritative seal participation. Never use a client-reported ground flag. */
public final class SeleneaSealProximity {
    private static final BoundingBox POINT = new BoundingBox(Vec.ZERO, Vec.ZERO);
    private SeleneaSealProximity() {}

    public static boolean eligible(Instance arena, SeleneaFloor floors, Vec seal, UUID world,
                            Vec feet, double eyeHeight, boolean sneaking) {
        if (!sneaking || !arena.getUuid().equals(world) || !Double.isFinite(eyeHeight)
                || Math.abs(feet.y() - seal.y()) > 3) return false;
        double x = feet.x() - seal.x(), z = feet.z() - seal.z();
        double squared = x * x + z * z;
        if (!Double.isFinite(squared) || squared > SeleneaSealPlacement.SEAL_RADIUS * SeleneaSealPlacement.SEAL_RADIUS) return false;
        Double floor = floors.nearbyFloor(feet);
        return floor != null && Math.abs(feet.y() - floor) <= .1
                && visible(arena, seal.add(0, .5, 0), feet.add(0, eyeHeight, 0));
    }

    public static boolean visible(Instance arena, Vec from, Vec to) {
        Vec delta = to.sub(from);
        double length = delta.length();
        if (!Double.isFinite(length) || length > 100 || !arena.isChunkLoaded(from) || !arena.isChunkLoaded(to)) return false;
        if (length < .001) return true;
        var path = new BlockIterator(from, delta.div(length), 0, length);
        while (path.hasNext()) {
            if (!arena.isChunkLoaded(path.next())) return false;
        }
        Block.Getter loadedOnly = (x, y, z, condition) -> {
            var chunk = arena.getChunk(Math.floorDiv(x, 16), Math.floorDiv(z, 16));
            if (chunk == null) return Block.STONE;
            chunk.lockReadLock();
            try {
                return chunk.isLoaded() ? chunk.getBlock(x, y, z, condition) : Block.STONE;
            } finally {
                chunk.unlockReadLock();
            }
        };
        var hit = CollisionUtils.handlePhysics(loadedOnly, POINT, from.asPos(), delta, null, true);
        return !hit.hasCollision() || hit.newPosition().distance(from) >= length - 1e-8;
    }
}
