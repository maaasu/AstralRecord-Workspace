package dev.astralrecord.server.feature.mob;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.OptionalDouble;
import java.util.Set;
import net.minestom.server.collision.Aerodynamics;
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
public final class MobGroundPath implements NodeGenerator {
    private static final double MAX_STEP = 1.0;
    private static final double WALK_STEP_HEIGHT = 0.5;
    private static final double JUMP_CLEARANCE_HEIGHT = 1.25;
    private static final double MIN_STEP_PROBE_DISTANCE = 0.15;
    private static final double MAX_STEP_PROBE_DISTANCE = 0.45;
    // 旧 4 tick ごとの setVelocity 適用時の地上摩擦 (0.6 * 0.91) 減衰平均に合わせ、既存モブの実効速度を維持する。
    private static final double SCRIPT_GROUND_DRAG = 0.6 * 0.91;
    public static final double SCRIPT_EFFECTIVE_SPEED_SCALE =
            (1.0 + SCRIPT_GROUND_DRAG + SCRIPT_GROUND_DRAG * SCRIPT_GROUND_DRAG
                    + SCRIPT_GROUND_DRAG * SCRIPT_GROUND_DRAG * SCRIPT_GROUND_DRAG) / 4.0;
    private static final int MAX_FALL = 5;
    private static final double CLEARANCE = 2 * Vec.EPSILON;
    private static final double NEAR_FLOOR = .125;

    /** 1 tick の移動に対する段差対応（低段差リフトまたは 1 マス段差ジャンプ）の計算結果。 */
    public record StepAction(double liftY, double verticalVelocityPerTick, boolean jumped) {
        public static final StepAction NONE = new StepAction(0, Double.NaN, false);
    }

    /** スクリプトの moveToward 速度を、従来の 4 tick 周期・地上摩擦減衰と同等の毎 tick 速度へ換算する。 */
    public static double effectiveMoveSpeed(double scriptedSpeed) {
        return scriptedSpeed * SCRIPT_EFFECTIVE_SPEED_SCALE;
    }

    /**
     * 地上移動の直前に段差があるとき、低段差（0.5m 以下）なら即時リフト、1 マス段差ならジャンプ初速を返す。
     * 低段差は 1 tick の移動量以内で接触する段差だけを持ち上げ、手前からの早上がりを防ぐ。
     */
    public static StepAction resolveStepAction(@Nullable Instance world, BoundingBox box, Pos start,
                                                 Vec horizontalDirection, double speedPerTick,
                                                 Aerodynamics air, boolean allowWalkLift) {
        if (world == null) return StepAction.NONE;
        return resolveStepAction(new ChunkCache(world, world.getChunkAt(start), Block.STONE),
                world.getWorldBorder(), box, start, horizontalDirection, speedPerTick, air, allowWalkLift);
    }

    static StepAction resolveStepAction(Block.Getter blocks, @Nullable WorldBorder border, BoundingBox box,
                                        Pos start, Vec horizontalDirection, double speedPerTick,
                                        Aerodynamics air, boolean allowWalkLift) {
        if (speedPerTick <= Vec.EPSILON) return StepAction.NONE;
        if (allowWalkLift) {
            double walkRise = stepRise(blocks, border, box, start, horizontalDirection, speedPerTick);
            if (isWalkableStep(walkRise)) {
                return new StepAction(walkRise + CLEARANCE, 0.0, false);
            }
        }
        double jumpProbe = Math.clamp(speedPerTick * 1.5, MIN_STEP_PROBE_DISTANCE, MAX_STEP_PROBE_DISTANCE);
        double rise = stepRise(blocks, border, box, start, horizontalDirection, jumpProbe);
        if (rise > 0 && !isWalkableStep(rise)) {
            double jumpPerTick = jumpVelocityPerTick(air);
            if (jumpPerTick > 0) {
                return new StepAction(0.0, jumpPerTick, true);
            }
        }
        return StepAction.NONE;
    }

    /**
     * 進行方向の直前に越えられる段差があるとき、その段差の高さ（0 より大きく 1.0 ブロック以下）を返す。
     * 平地・下り段・2 マス以上の壁・天井がつかえる場所・足場がない場所では 0 を返す。
     */
    public static double stepRise(@Nullable Instance world, BoundingBox box, Pos start,
                                  Vec horizontalDirection, double probeDistance) {
        if (world == null) return 0;
        return stepRise(new ChunkCache(world, world.getChunkAt(start), Block.STONE),
                world.getWorldBorder(), box, start, horizontalDirection, probeDistance);
    }

    static double stepRise(Block.Getter blocks, @Nullable WorldBorder border, BoundingBox box, Pos start,
                           Vec horizontalDirection, double probeDistance) {
        if (probeDistance <= Vec.EPSILON) return 0;
        double len = Math.hypot(horizontalDirection.x(), horizontalDirection.z());
        if (len <= Vec.EPSILON) return 0;
        Vec delta = new Vec(horizontalDirection.x() / len * probeDistance, 0,
                horizontalDirection.z() / len * probeDistance);
        var terrain = new Terrain(blocks, border);
        var motion = terrain.walk(box, start, delta);
        if (!blockedHorizontally(motion)) return 0;
        Pos stepped = terrain.step(box, start, delta, motion);
        if (stepped == null) return 0;
        double rise = stepped.y() - start.y();
        return rise > CLEARANCE && rise <= MAX_STEP + CLEARANCE ? rise : 0;
    }

    /** ハーフブロックや階段のようにジャンプせず歩いて越えられる低段差か判定する。 */
    public static boolean isWalkableStep(double rise) {
        return rise > CLEARANCE && rise <= WALK_STEP_HEIGHT + CLEARANCE;
    }

    /**
     * 指定した空気抵抗・重力のもとで 1 マス段差（約 1.25m の頂点）を越えるためのジャンプ初速（ブロック/tick）を返す。
     * 標準の重力 0.08 / 抵抗 0.98 ではバニラ準拠の 0.42 を返す。
     */
    public static double jumpVelocityPerTick(Aerodynamics air) {
        double gravity = air.gravity();
        double drag = air.verticalAirResistance();
        if (!Double.isFinite(gravity) || !Double.isFinite(drag) || gravity <= 0 || drag <= 0 || drag >= 1) return 0;
        if (Math.abs(gravity - 0.08) < 1.0e-6 && Math.abs(drag - 0.98) < 1.0e-6) return 0.42;
        double low = 0.0;
        double high = Math.max(1.0, Math.sqrt(2.0 * gravity * JUMP_CLEARANCE_HEIGHT) * 2.0);
        while (maxJumpHeight(high, gravity, drag) < JUMP_CLEARANCE_HEIGHT && high < 10.0) {
            high *= 2.0;
        }
        for (int i = 0; i < 32; i++) {
            double mid = (low + high) * 0.5;
            if (maxJumpHeight(mid, gravity, drag) >= JUMP_CLEARANCE_HEIGHT) high = mid;
            else low = mid;
        }
        return high;
    }

    private static double maxJumpHeight(double initialVelocity, double gravity, double drag) {
        double height = 0;
        double velocity = initialVelocity;
        for (int tick = 0; tick < 80 && velocity > 0; tick++) {
            height += velocity;
            velocity = (velocity - gravity) * drag;
        }
        return height;
    }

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
