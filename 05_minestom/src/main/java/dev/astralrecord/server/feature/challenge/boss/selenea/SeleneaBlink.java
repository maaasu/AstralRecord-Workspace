package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.List;
import net.minestom.server.MinecraftServer;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.Instance;

/** Selects a frozen destination and rechecks it immediately before the server relocates the boss. */
public final class SeleneaBlink {
    public static final double HOVER = 2;
    private static final double[] RINGS = {12,8};

    private SeleneaBlink() {}

    public static Vec plan(Instance arena, Vec center, Vec body, Vec aim, BoundingBox box, List<Vec> active) {
        var floors = new SeleneaFloor(arena, center);
        double first = Math.atan2(aim.z(), aim.x()) + Math.PI / 2;
        for (double radius : RINGS) {
            for (int i=0;i<12;i++) {
                double angle = first + i * Math.PI / 6;
                Vec sample = center.add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
                Double y = floors.nearbyFloor(sample);
                if (y == null || radialSquared(sample, body) < 36) continue;
                Vec anchor = sample.withY(y);
                if (destination(arena, center, anchor, box, active) != null) return anchor;
            }
        }
        return null;
    }

    public static Vec destination(Instance arena, Vec center, Vec plannedFloor, BoundingBox box, List<Vec> active) {
        if (plannedFloor == null || active.stream().anyMatch(p -> radialSquared(p, plannedFloor) < 9)) return null;
        Double floor = new SeleneaFloor(arena, center).nearbyFloor(plannedFloor);
        if (floor == null || Math.abs(floor - center.y()) > .6 || Math.abs(floor - plannedFloor.y()) > .01) return null;
        Vec destination = plannedFloor.add(0,HOVER,0);
        if (Math.abs(destination.y() - center.y()) > 3
                || radialSquared(destination, center) > SeleneaAttackArea.ARENA_RADIUS * SeleneaAttackArea.ARENA_RADIUS) return null;
        Vec low = destination.add(box.relativeStart()), high = destination.add(box.relativeEnd());
        var height = MinecraftServer.getDimensionTypeRegistry().get(arena.getDimensionType());
        if (height == null || low.y() < height.minY() || high.y() > height.maxY()) return null;
        for (double x : new double[]{low.x(), high.x()}) {
            for (double z : new double[]{low.z(), high.z()}) {
                if (!arena.getWorldBorder().inBounds(new Vec(x, destination.y(), z))) return null;
            }
        }
        for (int x=low.blockX();x<=(int)Math.floor(Math.nextDown(high.x()));x++) {
            for (int z=low.blockZ();z<=(int)Math.floor(Math.nextDown(high.z()));z++) {
                if (!arena.isChunkLoaded(new Vec(x,destination.y(),z))) return null;
                for (int y=low.blockY();y<=(int)Math.floor(Math.nextDown(high.y()));y++) {
                    var block = arena.getBlock(x,y,z);
                    String id = block.key().value();
                    if (block.liquid() || "true".equals(block.getProperty("waterlogged"))
                            || "fire".equals(id) || "soul_fire".equals(id)
                            || block.collisionShape().intersectBox(destination.sub(x,y,z),box)) return null;
                }
            }
        }
        return destination;
    }

    private static double radialSquared(Vec a, Vec b) {
        double x=a.x()-b.x(), z=a.z()-b.z();
        return x*x+z*z;
    }
}
