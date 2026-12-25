package dev.astralrecord.server.feature.mob;

import net.minestom.server.collision.Aerodynamics;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.PhysicsUtils;
import net.minestom.server.coordinate.BlockVec;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MobGroundPath の段差検出・ジャンプ初速計算・共通の段差行動決定と、Minestom 物理での登坂を検証する。
 */
final class MobStepJumpTest {
    private static final BoundingBox HUSK_BOX = new BoundingBox(0.6, 1.95, 0.6);
    private static final Aerodynamics STANDARD_AIR = new Aerodynamics(0.08, 0.91, 0.98);
    private static final double FLOOR_Y = 64.0;

    private static final class MapBlocks implements Block.Getter {
        private final Map<BlockVec, Block> overrides = new HashMap<>();

        MapBlocks set(int x, int y, int z, Block block) {
            overrides.put(new BlockVec(x, y, z), block);
            return this;
        }

        MapBlocks flatFloor(int minX, int maxX, int minZ, int maxZ) {
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    set(x, (int) FLOOR_Y - 1, z, Block.STONE);
                }
            }
            return this;
        }

        @Override
        public @Nullable Block getBlock(int x, int y, int z, Condition condition) {
            return overrides.getOrDefault(new BlockVec(x, y, z), Block.AIR);
        }
    }

    private static final class SimResult {
        Pos pos;
        boolean onGround;
        boolean jumped;
        boolean liftedEarly;

        SimResult(Pos pos, boolean onGround, boolean jumped, boolean liftedEarly) {
            this.pos = pos;
            this.onGround = onGround;
            this.jumped = jumped;
            this.liftedEarly = liftedEarly;
        }
    }

    private static SimResult simulate(MapBlocks world, Pos start, Vec direction, double scriptedSpeed, int ticks) {
        Pos pos = start;
        Vec velocity = Vec.ZERO;
        boolean onGround = true;
        boolean jumped = false;
        boolean liftedEarly = false;
        double effectiveSpeed = MobGroundPath.effectiveMoveSpeed(scriptedSpeed);
        Vec dir = direction.normalize();

        for (int tick = 0; tick < ticks; tick++) {
            double vy = velocity.y();
            if (onGround) {
                var step = MobGroundPath.resolveStepAction(world, null, HUSK_BOX, pos, dir,
                        effectiveSpeed, STANDARD_AIR, true);
                if (step.liftY() > 0) {
                    pos = pos.withY(pos.y() + step.liftY());
                    vy = step.verticalVelocityPerTick();
                } else if (step.jumped()) {
                    vy = step.verticalVelocityPerTick();
                    jumped = true;
                }
            }
            double beforeY = pos.y();
            velocity = new Vec(dir.x() * effectiveSpeed, vy, dir.z() * effectiveSpeed);
            var result = PhysicsUtils.simulateMovement(pos, velocity, HUSK_BOX, null, world,
                    STANDARD_AIR, false, true, onGround, false, null);
            pos = result.newPosition();
            velocity = result.newVelocity();
            onGround = result.isOnGround();
            if (!jumped && beforeY > FLOOR_Y + 0.4 && pos.y() < beforeY - 0.05) {
                liftedEarly = true;
            }
        }
        return new SimResult(pos, onGround, jumped, liftedEarly);
    }

    @Test
    void detectsOneBlockStepAndSkipsFlatOrUnclimbableWalls() {
        var flat = new MapBlocks().flatFloor(0, 10, -2, 2);
        Pos start = new Pos(5.7, FLOOR_Y, 0.5);
        Vec east = new Vec(1, 0, 0);

        assertEquals(0.0, MobGroundPath.stepRise(flat, null, HUSK_BOX, start, east, 0.36), 1.0e-6);

        var oneBlock = new MapBlocks().flatFloor(0, 10, -2, 2)
                .set(6, 64, 0, Block.STONE);
        double oneRise = MobGroundPath.stepRise(oneBlock, null, HUSK_BOX, start, east, 0.36);
        assertEquals(1.0, oneRise, 1.0e-4);
        assertFalse(MobGroundPath.isWalkableStep(oneRise));

        var slab = new MapBlocks().flatFloor(0, 10, -2, 2)
                .set(6, 64, 0, Block.STONE_SLAB);
        double slabRise = MobGroundPath.stepRise(slab, null, HUSK_BOX, start, east, 0.36);
        assertEquals(0.5, slabRise, 1.0e-4);
        assertTrue(MobGroundPath.isWalkableStep(slabRise));

        var twoHigh = new MapBlocks().flatFloor(0, 10, -2, 2)
                .set(6, 64, 0, Block.STONE)
                .set(6, 65, 0, Block.STONE);
        assertEquals(0.0, MobGroundPath.stepRise(twoHigh, null, HUSK_BOX, start, east, 0.36), 1.0e-6);

        var lowCeiling = new MapBlocks().flatFloor(0, 10, -2, 2)
                .set(6, 64, 0, Block.STONE)
                .set(5, 66, 0, Block.STONE);
        assertEquals(0.0, MobGroundPath.stepRise(lowCeiling, null, HUSK_BOX, start, east, 0.36), 1.0e-6);

        var fence = new MapBlocks().flatFloor(0, 10, -2, 2)
                .set(6, 64, 0, Block.OAK_FENCE);
        assertEquals(0.0, MobGroundPath.stepRise(fence, null, HUSK_BOX, start, east, 0.36), 1.0e-6);
    }

    @Test
    void jumpVelocityMatchesVanillaAndClearsOneBlockUnderExtremeAerodynamics() {
        assertEquals(0.42, MobGroundPath.jumpVelocityPerTick(STANDARD_AIR), 1.0e-6);
        assertEquals(0.0, MobGroundPath.jumpVelocityPerTick(new Aerodynamics(0.0, 0.91, 0.98)), 1.0e-6);

        for (var air : new Aerodynamics[]{
                new Aerodynamics(0.12, 0.91, 0.96),
                new Aerodynamics(0.08, 0.91, 0.2),
        }) {
            double jump = MobGroundPath.jumpVelocityPerTick(air);
            double peak = 0;
            double vy = jump;
            for (int t = 0; t < 60 && vy > 0; t++) {
                peak += vy;
                vy = (vy - air.gravity()) * air.verticalAirResistance();
            }
            assertTrue(peak >= 1.25, "非標準空気抵抗 " + air + " でも 1.25m 以上必要: peak=" + peak);
        }
    }

    @Test
    void effectiveSpeedPreservesLegacyScriptBalance() {
        // 旧 4 tick ごとの setVelocity と地上摩擦 0.546 の平均値と一致する。
        assertEquals(0.5017, MobGroundPath.SCRIPT_EFFECTIVE_SPEED_SCALE, 0.001);
        assertEquals(0.24 * MobGroundPath.SCRIPT_EFFECTIVE_SPEED_SCALE, MobGroundPath.effectiveMoveSpeed(0.24), 1.0e-9);
    }

    @Test
    void claySentinelClimbsOneBlockStepFromFlushAndApproachingPositions() {
        var world = new MapBlocks().flatFloor(0, 12, -2, 2);
        for (int x = 6; x <= 12; x++) {
            world.set(x, 64, 0, Block.STONE);
            world.set(x, 64, -1, Block.STONE);
            world.set(x, 64, 1, Block.STONE);
        }

        // クレイ・センチネル既定値 0.24（実効約 0.12 ブロック/tick）で密着・手前の両方から登り切る。
        for (double startX : new double[]{5.7, 5.55, 5.35}) {
            SimResult result = simulate(world, new Pos(startX, FLOOR_Y, 0.5), new Vec(1, 0, 0), 0.24, 30);
            assertTrue(result.jumped, "startX=" + startX + " で 1 マス段差をジャンプしていない");
            assertTrue(result.onGround, "startX=" + startX + " で段差上に着地できていない: pos=" + result.pos);
            assertEquals(FLOOR_Y + 1.0, result.pos.y(), 1.0e-3, "startX=" + startX + " の着地高さ");
            assertTrue(result.pos.x() >= 6.4, "startX=" + startX + " で段差奥へ進めていない: pos=" + result.pos);
        }
    }

    @Test
    void claySentinelClimbsDiagonalOneBlockStep() {
        var world = new MapBlocks().flatFloor(0, 12, 0, 12);
        for (int x = 6; x <= 12; x++) {
            for (int z = 6; z <= 12; z++) {
                world.set(x, 64, z, Block.STONE);
            }
        }
        SimResult result = simulate(world, new Pos(5.65, FLOOR_Y, 5.65), new Vec(1, 0, 1), 0.24, 35);
        assertTrue(result.jumped, "斜め 1 マス段差でジャンプしていない");
        assertTrue(result.onGround, "斜め 1 マス段差で着地できていない: pos=" + result.pos);
        assertEquals(FLOOR_Y + 1.0, result.pos.y(), 1.0e-3);
        assertTrue(result.pos.x() >= 6.2 && result.pos.z() >= 6.2, "斜め段差の奥へ進めていない: pos=" + result.pos);
    }

    @Test
    void slabStepWalksUpWithoutJumpingOrEarlyLiftBounce() {
        var world = new MapBlocks().flatFloor(0, 10, -2, 2);
        for (int x = 6; x <= 10; x++) {
            world.set(x, 64, 0, Block.STONE_SLAB);
        }

        for (double startX : new double[]{5.7, 5.55, 5.40, 5.35}) {
            SimResult result = simulate(world, new Pos(startX, FLOOR_Y, 0.5), new Vec(1, 0, 0), 0.24, 25);
            assertFalse(result.jumped, "startX=" + startX + ": ハーフブロックはジャンプせず歩いて上るべき");
            assertFalse(result.liftedEarly, "startX=" + startX + ": 手前で早上がりして落ち直している");
            assertTrue(result.onGround, "startX=" + startX + ": 着地できていない pos=" + result.pos);
            assertEquals(FLOOR_Y + 0.5, result.pos.y(), 1.0e-3, "startX=" + startX + ": 高さ不一致");
            assertTrue(result.pos.x() >= 6.4, "startX=" + startX + ": 奥へ進めていない pos=" + result.pos);
        }
    }
}
