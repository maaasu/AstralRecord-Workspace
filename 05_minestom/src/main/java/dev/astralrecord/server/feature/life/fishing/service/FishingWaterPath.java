package dev.astralrecord.server.feature.life.fishing.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.pathfinding.PNode;
import net.minestom.server.entity.pathfinding.followers.NodeFollower;
import net.minestom.server.entity.pathfinding.generators.NodeGenerator;
import net.minestom.server.instance.block.Block;

/** 読込済みの水ブロック内だけを3D探索・滑らか追従する釣り魚用パスファインダー。 */
final class FishingWaterPath implements NodeGenerator {
    private static final double VERTICAL_COST_PENALTY = 1.12;
    private static final double NODE_ARRIVAL_RADIUS_SQ = 0.45 * 0.45;
    private static final float BODY_TURN_PER_TICK = 14f;
    private static final float PITCH_TURN_PER_TICK = 8f;
    private static final float MAX_PITCH = 35f;
    private static final double WOBBLE_AMPLITUDE = 5.0;

    private final LoadedFishingWorld world;

    FishingWaterPath(LoadedFishingWorld world) {
        this.world = Objects.requireNonNull(world);
    }

    @Override
    public Collection<? extends PNode> getWalkable(Block.Getter getter, Set<PNode> visited, PNode current,
                                                   Point goal, BoundingBox box) {
        int cx = current.blockX(), cy = current.blockY(), cz = current.blockZ();
        List<PNode> neighbors = new ArrayList<>(18);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) continue;
                    int nx = cx + dx, ny = cy + dy, nz = cz + dz;
                    Pos nextPos = new Pos(nx + 0.5, ny + 0.5, nz + 0.5);
                    if (!world.water(nextPos) || !world.space(nextPos, box)) continue;
                    // 斜め移動時は隣接する軸方向セルも水であることを確認し、ブロックの角抜けを防ぐ。
                    if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) > 1) {
                        if (dx != 0 && !world.water(new Pos(cx + dx + 0.5, cy + 0.5, cz + 0.5))) continue;
                        if (dy != 0 && !world.water(new Pos(cx + 0.5, cy + dy + 0.5, cz + 0.5))) continue;
                        if (dz != 0 && !world.water(new Pos(cx + 0.5, cy + 0.5, cz + dz + 0.5))) continue;
                    }
                    double step = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (dy != 0) step *= VERTICAL_COST_PENALTY;
                    PNode node = new PNode(nextPos, current.g() + step, heuristic(nextPos, goal), PNode.Type.WALK, current);
                    if (!visited.contains(node)) neighbors.add(node);
                }
            }
        }
        return neighbors;
    }

    @Override
    public boolean hasGravitySnap() {
        return false;
    }

    @Override
    public OptionalDouble gravitySnap(Block.Getter getter, double x, double y, double z, BoundingBox box,
                                      double maxFall) {
        return OptionalDouble.empty();
    }

    @Override
    public boolean pointInvalid(Block.Getter getter, Point point, BoundingBox box) {
        return !world.water(point) || !world.space(toPos(point), box);
    }

    @Override
    public boolean canMoveTowards(Block.Getter getter, Point start, Point end, BoundingBox box) {
        return world.water(end) && world.clear(toPos(start), toPos(end), box);
    }

    private static Pos toPos(Point point) {
        return point instanceof Pos pos ? pos : new Pos(point.x(), point.y(), point.z());
    }

    static float turnAngle(float from, float to, float maxDelta) {
        return Pos.fixYaw(from + (float) Math.clamp(Math.IEEEremainder(to - from, 360.0), -maxDelta, maxDelta));
    }

    static float yawFrom(Vec direction, float fallbackYaw) {
        if (direction.x() * direction.x() + direction.z() * direction.z() < 1e-10) return fallbackYaw;
        return Pos.fixYaw((float) Math.toDegrees(Math.atan2(-direction.x(), direction.z())));
    }

    static float pitchFrom(Vec direction) {
        double horiz = Math.hypot(direction.x(), direction.z());
        if (horiz <= 1e-5 && Math.abs(direction.y()) <= 1e-5) return 0f;
        return (float) Math.clamp(Math.toDegrees(-Math.atan2(direction.y(), horiz)), -MAX_PITCH, MAX_PITCH);
    }

    /** Navigator のノード列に沿って水中を滑らかに進み、向きを角速度制限付きで補間する。 */
    static final class Follower implements NodeFollower {
        private final Entity entity;
        private final LoadedFishingWorld world;
        private final DoubleSupplier speedSupplier;
        private final BooleanSupplier activeSupplier;
        private final double phaseOffset;
        private volatile float bodyYaw;
        private volatile float pitch;
        private int swimTicks;

        Follower(Entity entity, LoadedFishingWorld world, DoubleSupplier speedSupplier,
                 BooleanSupplier activeSupplier, double phaseOffset, float initialYaw) {
            this.entity = Objects.requireNonNull(entity);
            this.world = Objects.requireNonNull(world);
            this.speedSupplier = Objects.requireNonNull(speedSupplier);
            this.activeSupplier = Objects.requireNonNull(activeSupplier);
            this.phaseOffset = phaseOffset;
            this.bodyYaw = initialYaw;
        }

        float bodyYaw() {
            return bodyYaw;
        }

        synchronized void syncYaw(float yaw, float pitch) {
            this.bodyYaw = Pos.fixYaw(yaw);
            this.pitch = (float) Math.clamp(pitch, -MAX_PITCH, MAX_PITCH);
        }

        @Override
        public void moveTowards(Point direction, double speed, Point lookAt) {
            if (!activeSupplier.getAsBoolean() || entity.isRemoved() || entity.getInstance() != world.instance()) return;
            Pos start = entity.getPosition();
            Vec offset = LoadedFishingWorld.vector(direction).sub(LoadedFishingWorld.vector(start));
            double distance = offset.length();
            if (distance <= 1e-4 || speed <= 0) return;

            double stepLength = Math.min(distance, speed);
            Vec step = offset.mul(stepLength / distance);
            Vec applied = tryStep(start, step);
            if (applied == null) return;

            float visualYaw;
            float nextPitch;
            synchronized (this) {
                swimTicks++;
                float targetYaw = yawFrom(applied, bodyYaw);
                float targetPitch = pitchFrom(applied);
                bodyYaw = turnAngle(bodyYaw, targetYaw, BODY_TURN_PER_TICK);
                pitch = pitch + Math.clamp(targetPitch - pitch, -PITCH_TURN_PER_TICK, PITCH_TURN_PER_TICK);
                float wobble = (float) (Math.sin(swimTicks * 0.35 + phaseOffset) * WOBBLE_AMPLITUDE);
                visualYaw = Pos.fixYaw(bodyYaw + wobble);
                nextPitch = pitch;
            }
            entity.setView(visualYaw, nextPitch, visualYaw);
        }

        private Vec tryStep(Pos start, Vec step) {
            Pos next = start.add(step);
            if (world.water(next) && world.moveEntityPosition(entity, next)) return step;

            // 斜め移動が角に引っかかった場合は水平・X単独・Z単独・垂直の順で滑らせる。
            if (Math.abs(step.y()) > 1e-6 && step.x() * step.x() + step.z() * step.z() > 1e-8) {
                Pos horiz = start.add(step.x(), 0, step.z());
                if (world.water(horiz) && world.moveEntityPosition(entity, horiz)) {
                    return new Vec(step.x(), 0, step.z());
                }
            }
            if (Math.abs(step.x()) > 1e-6) {
                Pos onlyX = start.add(step.x(), 0, 0);
                if (world.water(onlyX) && world.moveEntityPosition(entity, onlyX)) {
                    return new Vec(step.x(), 0, 0);
                }
            }
            if (Math.abs(step.z()) > 1e-6) {
                Pos onlyZ = start.add(0, 0, step.z());
                if (world.water(onlyZ) && world.moveEntityPosition(entity, onlyZ)) {
                    return new Vec(0, 0, step.z());
                }
            }
            if (Math.abs(step.y()) > 1e-6) {
                Pos onlyY = start.add(0, step.y(), 0);
                if (world.water(onlyY) && world.moveEntityPosition(entity, onlyY)) {
                    return new Vec(0, step.y(), 0);
                }
            }
            return null;
        }

        @Override
        public void jump(Point from, Point to) {
            // 水中移動のためジャンプは不要。
        }

        @Override
        public boolean isAtPoint(Point node) {
            return entity.getPosition().distanceSquared(node) <= NODE_ARRIVAL_RADIUS_SQ;
        }

        @Override
        public double movementSpeed() {
            return speedSupplier.getAsDouble();
        }
    }
}
