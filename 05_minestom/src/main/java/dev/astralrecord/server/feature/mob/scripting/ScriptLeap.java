package dev.astralrecord.server.feature.mob.scripting;

import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.collision.PhysicsUtils;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.property.ServerProperties;
import net.minestom.server.utils.chunk.ChunkCache;
import org.jetbrains.annotations.Nullable;

/** 着地予告を固定するための地形検査と、通常のモブ物理に渡す跳躍初速。 */
record ScriptLeap(Instance world, Vec landing, long launchTick, int airTicks, String timerId, String launchTimerId) {
    // 衝突面の手前で止まる微小な差だけを許容する。
    private static final double TOLERANCE = 0.01;

    static @Nullable Vec plan(Entity mob, Vec target, int airTicks) {
        Instance world = mob.getInstance();
        if (!mob.isOnGround() || mob.hasNoGravity() || !world.isChunkLoaded(target)) return null;
        // 標的が跳ねていても足元の地面を採用する。深い穴の底には飛び込まない。
        Pos above = new Pos(target.x(), target.y() + 0.125, target.z());
        var floor = CollisionUtils.handlePhysics(world, world.getChunkAt(above), mob.getBoundingBox(),
                above, new Vec(0, -2.5, 0), null, false);
        if (!floor.isOnGround()) return null;
        Vec landing = floor.newPosition().asVec();
        return checkedVelocity(mob, landing, airTicks) == null ? null : landing;
    }

    boolean launch(Entity mob) {
        // 溜め中のノックバックや地形変更に備え、着地点を動かさず再検査する。
        Vec velocity = checkedVelocity(mob, landing, airTicks);
        if (velocity == null) return false;
        mob.setVelocity(velocity.mul(ServerProperties.SERVER_TICKS_PER_SECOND.get()));
        return true;
    }

    boolean landed(Entity mob) {
        return mob.isOnGround() && mob.getPosition().distance(landing) <= TOLERANCE;
    }

    private static @Nullable Vec checkedVelocity(Entity mob, Vec landing, int ticks) {
        Instance world = mob.getInstance();
        Pos pos = mob.getPosition();
        if (!mob.isOnGround() || mob.hasNoGravity() || !world.isChunkLoaded(landing)) return null;
        var blocks = new ChunkCache(world, world.getChunkAt(pos), Block.STONE);
        var air = mob.getAerodynamics();
        Vec delta = landing.sub(pos);

        // v(t+1) = (v(t) - g) * 抵抗係数。初速が 1 のときの移動量と重力分を積算。
        double vertical = 1, horizontal = 0, drop = 0;
        for (int i = 1; i < ticks; i++) {
            horizontal = 1 + horizontal * air.horizontalAirResistance();
            vertical = 1 + vertical * air.verticalAirResistance();
            drop += (vertical - 1) * air.gravity();
        }
        // 最終 tick で確実に床と接触するよう数 mm だけ床を越える。
        double up = (delta.y() + drop - TOLERANCE / 2) / vertical;
        if (up <= 0) return null;
        // 踏み切り直後だけ空気抵抗に地面の摩擦も加わる。
        double firstDrag = PhysicsUtils.updateVelocity(pos.add(0, up, 0), Vec.ONE, blocks,
                air, true, false, true, false).x();
        Vec initial = delta.div(1 + horizontal * firstDrag).withY(up);
        if (initial.length() > 2) return null; // 異常な距離指定で高速移動させない

        // 実移動と同じ当たり判定で壁・天井・途中の段差と最終 tick の接地を確認。
        Vec velocity = initial;
        for (int i = 1; i <= ticks; i++) {
            var next = PhysicsUtils.simulateMovement(pos, velocity, mob.getBoundingBox(),
                    world.getWorldBorder(), blocks, air, false, true, i == 1, false, null);
            pos = next.newPosition();
            if (next.collisionX() || next.collisionZ()) return null;
            if (next.collisionY()) {
                return i == ticks && next.isOnGround() && pos.distance(landing) <= TOLERANCE ? initial : null;
            }
            velocity = next.newVelocity();
        }
        return null;
    }
}
