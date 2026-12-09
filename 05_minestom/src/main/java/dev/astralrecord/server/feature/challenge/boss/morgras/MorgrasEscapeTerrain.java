package dev.astralrecord.server.feature.challenge.boss.morgras;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockFace;

/** One planning pass only. It neither loads chunks nor lets a route leave the boss room. */
public final class MorgrasEscapeTerrain {
    private static final int MAX_COLUMNS = 384;
    private static final Set<String> UNSAFE = Set.of("magma_block", "campfire", "soul_campfire", "fire", "soul_fire",
            "cactus", "sweet_berry_bush", "powder_snow", "cobweb", "soul_sand", "honey_block", "wither_rose");
    private final Instance world;
    private final Predicate<Point> inRoom;
    private final Map<Column, Boolean> cache = new HashMap<>();

    public MorgrasEscapeTerrain(Instance world, Predicate<Point> inRoom) {
        this.world = world;
        this.inRoom = inRoom;
    }

    public MorgrasEscapeSearch.Floor floorAt(int y, int headroom, boolean halfSteps) {
        return (x, z) -> walkable(new Column(x, y, z, headroom, halfSteps));
    }

    private boolean walkable(Column col) {
        var prior = cache.get(col);
        if (prior != null) return prior;
        if (cache.size() >= MAX_COLUMNS) return false;
        boolean pass = check(col);
        cache.put(col, pass);
        return pass;
    }

    private boolean check(Column col) {
        int x = col.x(), y = col.y(), z = col.z(), clearance = col.headroom() + (col.halfSteps() ? 1 : 0);
        var height = MinecraftServer.getDimensionTypeRegistry().get(world.getDimensionType());
        var center = new Vec(x + .5, y, z + .5);
        if (height == null || y <= height.minY() || (long)y + clearance > height.maxY()
                || !world.isChunkLoaded(center) || !world.getWorldBorder().inBounds(center) || !inRoom.test(center))
            return false;
        var feet = world.getBlock(x, y, z);
        if (unsafe(feet)) return false;
        if (empty(feet)) {
            var support = world.getBlock(x, y - 1, z);
            if (unsafe(support) || !support.collisionShape().isFaceFull(BlockFace.TOP)
                    || Math.abs(support.collisionShape().relativeEnd().y() - 1) > .01) return false;
        } else if (!col.halfSteps() || !feet.key().value().endsWith("_slab") || !"bottom".equals(feet.getProperty("type"))) {
            return false;
        }
        for (int i = 1; i < clearance; i++) {
            var space = world.getBlock(x, y + i, z);
            if (!empty(space) || unsafe(space)) return false;
        }
        return true;
    }

    private static boolean empty(Block block) {
        var shape = block.collisionShape();
        return shape.relativeStart().samePoint(shape.relativeEnd());
    }

    private static boolean unsafe(Block block) {
        return block.liquid() || "true".equals(block.getProperty("waterlogged"))
                || UNSAFE.contains(block.key().value());
    }

    private record Column(int x, int y, int z, int headroom, boolean halfSteps) {}
}
