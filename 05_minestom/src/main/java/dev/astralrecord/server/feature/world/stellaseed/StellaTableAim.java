package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.world.stellaseed.StellaMapTable.Piece;
import dev.astralrecord.server.feature.world.stellaseed.StellaMapTable.Target;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.List;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.color.Color;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.utils.chunk.ChunkUtils;

/** 測量卓の当たり判定。透明な操作面は空手の入力を受けるだけで、行き先は常に表示中の造形から求める。 */
record StellaTableAim(Target model) {
    private static final BoundingBox RAY = new BoundingBox(0, 0, 0);
    private static final double MISS = Double.POSITIVE_INFINITY;
    private static final double EPSILON = 1e-7;
    private static final StellaTableAim FRAME = new StellaTableAim(null);

    boolean opensMap() { return model == null || model.x() == 0 && model.z() == 0; }

    static Entity mount(Instance instance, Pos center, int radius) {
        // 空手で実ブロックに当たらない模型を右クリックしても入力が届くように、天板の上だけを覆う。
        Entity receiver = new Entity(EntityType.INTERACTION);
        receiver.setNoGravity(true);
        receiver.setHasPhysics(false);
        receiver.editEntityMeta(InteractionMeta.class, meta -> {
            meta.setWidth(2 * radius + 1);
            meta.setHeight(.85f);
            meta.setResponse(true);
        });
        ServerExceptions.observe("StellaTableAim#mount", receiver.setInstance(instance, center.add(0, 1, 0)));
        return receiver;
    }

    static StellaTableAim trace(Player player, Pos view, Pos spawn, StellaMapTable table, boolean modelsVisible) {
        Pos eye = view.add(0, player.getEyeHeight(), 0);
        double reach = Attribute.BLOCK_INTERACTION_RANGE.defaultValue() + (BedrockInventoryBridge.isBedrock(player) ? 1 : 0);
        if (!modelsVisible) return physical(player.getInstance(), eye, eye.direction(), reach, spawn, table, null);
        return trace(player.getInstance(), eye, spawn, reach, table);
    }

    static StellaTableAim trace(Instance instance, Pos eye, Pos spawn, double reach, StellaMapTable table) {
        Pos center;
        List<Target> targets;
        List<Piece> frame;
        synchronized (table) {
            center = table.center(spawn);
            targets = table.targets();
            frame = table.frame();
        }
        if (targets.isEmpty() || instance == null || center == null) return null;
        Vec direction = eye.direction();
        Vec local = eye.asVec().sub(center);
        if (!Double.isFinite(direction.lengthSquared()) || !Double.isFinite(local.lengthSquared())) return null;
        double first = reach;
        double horizontal = direction.x() * direction.x() + direction.z() * direction.z();
        StellaTableAim hit = null;
        for (Target target : targets) {
            // 拡大後も視線の通らないマスの細かい部品には交差判定を行わない。
            double dx = target.x() * target.step() - local.x(), dz = target.z() * target.step() - local.z();
            double t = horizontal < EPSILON ? 0 :
                    Math.clamp((direction.x() * dx + direction.z() * dz) / horizontal, 0, first);
            double radius = target.step() * .75;
            if (Math.hypot(dx - t * direction.x(), dz - t * direction.z()) > radius) continue;
            for (Piece piece : target.pieces()) {
                double depth = intersect(local, direction, piece);
                if (depth < first) {
                    first = depth;
                    hit = new StellaTableAim(target);
                }
            }
        }
        // 中央印、縁や金具の後ろにある模型を選択させない。
        for (Piece piece : frame) {
            double depth = intersect(local, direction, piece);
            if (depth < first) {
                first = depth;
                hit = FRAME;
            }
        }

        // 視線が実ブロックの上を抜けるときは模型だけで判定する。手前に別の壁があれば無効。
        return physical(instance, eye, direction, first, spawn, table, hit);
    }

    private static StellaTableAim physical(Instance instance, Pos eye, Vec direction, double first,
                                           Pos spawn, StellaMapTable table, StellaTableAim hit) {
        if (instance == null || !Double.isFinite(direction.lengthSquared())) return null;
        var chunk = instance.getChunkAt(eye);
        if (!ChunkUtils.isLoaded(chunk)) return null;
        var ray = CollisionUtils.handlePhysics(instance, chunk, RAY, eye, direction.mul(first), null, true);
        if (!ray.hasCollision()) return hit;
        for (Point point : ray.collisionShapePositions()) {
            if (point != null && table.covers(spawn, point)) return FRAME;
        }
        return null;
    }

    /** 表示パーツの回転を逆に適用し、3軸の区間が重なる最初の距離を返す。 */
    private static double intersect(Vec origin, Vec ray, Piece p) {
        double c = Math.cos(p.yaw()), s = Math.sin(p.yaw());
        double x = origin.x() - p.x(), z = origin.z() - p.z();
        double u = c * x - s * z, v = s * x + c * z, y = origin.y() - p.y();
        double dx = c * ray.x() - s * ray.z(), dz = s * ray.x() + c * ray.z();
        // 視線と平行な面で 0 / 0 にならないよう、最大リーチでの誤差が無視できる値に丸める。
        if (Math.abs(dx) < EPSILON) dx = EPSILON;
        if (Math.abs(dz) < EPSILON) dz = EPSILON;
        double dy = Math.abs(ray.y()) < EPSILON ? EPSILON : ray.y();
        double x0 = (-p.w() / 2 - u) / dx, x1 = (p.w() / 2 - u) / dx;
        double z0 = (-p.d() / 2 - v) / dz, z1 = (p.d() / 2 - v) / dz;
        double y0 = -y / dy, y1 = (p.h() - y) / dy;
        double near = Math.max(0, Math.max(Math.min(x0, x1), Math.max(Math.min(z0, z1), Math.min(y0, y1))));
        double far = Math.min(Math.max(x0, x1), Math.min(Math.max(z0, z1), Math.max(y0, y1)));
        return near <= far ? near : MISS;
    }

    void outline(Player player, Pos center) {
        if (model == null) return;
        double offset = model.step() * .39;
        var dust = Particle.DUST.withProperties(new Color(0xF6DA92), .38f);
        for (int dx = -1; dx <= 1; dx += 2) for (int dz = -1; dz <= 1; dz += 2) {
            player.sendPacket(new ParticlePacket(dust, false, false,
                    center.x() + model.x() * model.step() + dx * offset, center.y() + 1.1,
                    center.z() + model.z() * model.step() + dz * offset, 0, 0, 0, 0, 1));
        }
    }
}
