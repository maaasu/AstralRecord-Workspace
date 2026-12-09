package dev.astralrecord.server.feature.mob;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.OptionalDouble;
import java.util.Set;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.collision.PhysicsResult;
import net.minestom.server.collision.ShapeImpl;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.pathfinding.PNode;
import net.minestom.server.entity.pathfinding.followers.GroundNodeFollower;
import net.minestom.server.entity.pathfinding.generators.NodeGenerator;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.WorldBorder;
import net.minestom.server.instance.block.Block;
import net.minestom.server.utils.chunk.ChunkCache;
import org.jetbrains.annotations.Nullable;

/** 戦闘モブの地上経路をブロックの当たり判定で求め、段差を歩いて越える。 */
final class MobGroundPath implements NodeGenerator {
    private static final double MAX_STEP = 1.0;
    private static final int MAX_FALL = 5;
    private static final double CLEARANCE = 2 * Vec.EPSILON;
    private static final double NEAR_FLOOR = .125;

    @Override
    public Collection<? extends PNode> getWalkable(Block.Getter getter, Set<PNode> visited, PNode current,
                                                   Point goal, BoundingBox box) {
        Pos start = new Pos(current.x(), current.y(), current.z());
        var terrain = new Terrain(getter, start);
        List<PNode> neighbors = new ArrayList<>();
        int range = (int) Math.max(1, Math.floor(box.width() / 2));
        for (int x = -range; x <= range; x++) {
            for (int z = -range; z <= range; z++) {
                if (x == 0 && z == 0) continue;
                double endX = start.blockX() + .5 + x;
                double endZ = start.blockZ() + .5 + z;
                var end = new Pos(endX, start.y(), endZ);
                if (getter instanceof Instance world && !world.isChunkLoaded(end)) continue;
                if (terrain.blockedAtEveryHeight(box, end)) continue;

                Vec delta = new Vec(endX - start.x(), 0, endZ - start.z());
                var motion = terrain.walk(box, start, delta);
                var floor = blockedHorizontally(motion)
                        ? terrain.step(box, start, delta, motion)
                        : terrain.floor(box, motion.newPosition(), MAX_FALL);
                if (floor == null) continue;

                var type = floor.y() < start.y() - CLEARANCE ? PNode.Type.FALL : PNode.Type.WALK;
                var node = new PNode(floor, current.g() + delta.length() * .98, heuristic(floor, goal), type, current);
                if (!visited.contains(node)) neighbors.add(node);
            }
        }
        return neighbors;
    }

    @Override
    public boolean hasGravitySnap() {
        return true;
    }

    @Override
    public OptionalDouble gravitySnap(Block.Getter getter, double x, double y, double z, BoundingBox box,
                                      double maxFall) {
        var start = new Pos(x, y, z);
        var floor = new Terrain(getter, start).floor(box, start, maxFall);
        return floor == null ? OptionalDouble.empty() : OptionalDouble.of(floor.y());
    }

    private static boolean blockedHorizontally(PhysicsResult result) {
        return result.collisionX() || result.collisionZ();
    }

    private record Terrain(Block.Getter blocks, @Nullable WorldBorder border) {
        Terrain(Block.Getter getter, Pos start) {
            this(getter instanceof Instance world ? new ChunkCache(world, world.getChunkAt(start), Block.STONE) : getter,
                    getter instanceof Instance world ? world.getWorldBorder() : null);
        }

        PhysicsResult sweep(BoundingBox box, Pos start, Vec delta) {
            return CollisionUtils.handlePhysics(blocks, border, box, start, delta, null, false);
        }

        PhysicsResult walk(BoundingBox box, Pos start, Vec delta) {
            return sweep(box, start.add(0, CLEARANCE, 0), delta);
        }

        boolean blockedAtEveryHeight(BoundingBox box, Pos end) {
            int highestFeetBlock = (int) Math.floor(end.y() + box.minY() + MAX_STEP + CLEARANCE);
            // 最も低い頭と最も高い足が同じ立方体を挟むなら、この列には入れない。
            return end.y() + box.maxY() > highestFeetBlock + CLEARANCE
                    && isFullCube(end.blockX(), highestFeetBlock, end.blockZ());
        }

        private boolean isFullCube(int x, int y, int z) {
            return blocks.getBlock(x, y, z, Block.Getter.Condition.TYPE).collisionShape() == Block.STONE.collisionShape();
        }

        @Nullable Pos floor(BoundingBox box, Pos start, double maxFall) {
            var feetAtStart = start.y() + box.minY();
            int floorBlock = (int) Math.floor(feetAtStart - CLEARANCE * 2);
            double floorTop = floorBlock + 1;
            if (feetAtStart >= floorTop && feetAtStart - floorTop <= CLEARANCE * 2
                    && isFullCube(start.blockX(), floorBlock, start.blockZ())) {
                return start.withY(floorTop - box.minY());
            }
            // 平地では足元の近くだけを調べ、下り段でだけ落下距離まで調べる。
            var result = sweep(box, start, new Vec(0, -Math.min(NEAR_FLOOR, maxFall), 0));
            if (!result.isOnGround() && maxFall > NEAR_FLOOR)
                result = sweep(box, start, new Vec(0, -maxFall, 0));
            if (!result.isOnGround()) return null;
            var landing = result.newPosition();
            if (!(result.collisionShapes()[1] instanceof ShapeImpl shape)) return landing;
            var block = result.collisionShapePositions()[1];
            assert block != null;
            // 衝突スイープが面の手前で止める微小な余裕を、地面の高さに持ち越さない。
            double feet = landing.y() + box.minY();
            double closest = Double.POSITIVE_INFINITY;
            double top = feet;
            for (var part : shape.boundingBoxes()) {
                double surface = block.y() + part.maxY();
                double error = Math.abs(surface - feet);
                if (error < closest) {
                    closest = error;
                    top = surface;
                }
            }
            return landing.withY(top - box.minY());
        }

        @Nullable Pos step(BoundingBox box, Pos start, Vec delta, PhysicsResult blocked) {
            double lifted = 0;
            while (blockedHorizontally(blocked)) {
                double rise = Math.min(nextRise(blocked, 0, start, box, lifted),
                        nextRise(blocked, 2, start, box, lifted));
                if (rise > MAX_STEP + CLEARANCE) return null;
                lifted = rise + CLEARANCE;
                // 先に垂直方向を確認し、天井や張り出しを抜けて段に乗らないようにする。
                var up = sweep(box, start, new Vec(0, lifted, 0));
                if (up.collisionY()) return null;
                blocked = sweep(box, up.newPosition(), delta);
            }
            var floor = floor(box, blocked.newPosition(), lifted);
            if (floor == null) return null;
            double rise = floor.y() - start.y();
            return rise > CLEARANCE && rise <= MAX_STEP + CLEARANCE ? floor : null;
        }

        private static double nextRise(PhysicsResult blocked, int axis, Pos start, BoundingBox box, double lifted) {
            if (!(blocked.collisionShapes()[axis] instanceof ShapeImpl shape)) return Double.POSITIVE_INFINITY;
            var block = blocked.collisionShapePositions()[axis];
            assert block != null;
            double feet = start.y() + box.minY();
            double rise = Double.POSITIVE_INFINITY;
            for (var part : shape.boundingBoxes()) {
                double top = block.y() + part.maxY() - feet;
                if (top > lifted) rise = Math.min(top, rise);
            }
            return rise;
        }
    }

    static final class Follower extends GroundNodeFollower {
        private final CombatMob mob;

        Follower(CombatMob mob) {
            super(mob);
            this.mob = mob;
        }

        @Override
        public void moveTowards(Point direction, double speed, Point lookAt) {
            var start = mob.getPosition();
            var offset = direction.sub(start);
            double distance = Math.hypot(offset.x(), offset.z());
            if (distance <= Vec.EPSILON || speed <= 0) return;
            // 既存の追従と同じく、ノードへ近づいたら減速する。向きは CombatMob が更新する。
            double scale = Math.min(distance, Math.min(speed, offset.lengthSquared())) / distance;
            var delta = new Vec(offset.x() * scale, 0, offset.z() * scale);
            var terrain = new Terrain(mob.getInstance(), start);
            var box = mob.getBoundingBox();
            var motion = terrain.walk(box, start, delta);
            Pos next = motion.newPosition().withY(start.y());
            if (mob.isOnGround() && blockedHorizontally(motion)) {
                Pos stepped = terrain.step(box, start, delta, motion);
                if (stepped != null) next = stepped;
            }
            // 段を下りるときは Minestom の重力に任せ、通常移動から鉛直速度を変えない。
            mob.refreshPosition(next);
        }

        @Override
        public boolean isAtPoint(Point node) {
            var at = mob.getPosition();
            return at.blockX() == node.blockX() && at.blockZ() == node.blockZ() && Math.abs(at.y() - node.y()) < .01;
        }
    }
}
