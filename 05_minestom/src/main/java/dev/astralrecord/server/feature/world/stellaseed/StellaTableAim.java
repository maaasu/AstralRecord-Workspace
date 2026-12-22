package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.world.stellaseed.StellaMapTable.Control;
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

/** 測量卓の当たり判定。透明な操作面は空手の入力を受けるだけで、行き先や操作は常に表示中の造形から求める。 */
record StellaTableAim(Target model, Control control) {
    private static final BoundingBox RAY = new BoundingBox(0, 0, 0);
    private static final double MISS = Double.POSITIVE_INFINITY;
    private static final double EPSILON = 1e-7;
    private static final StellaTableAim FRAME = new StellaTableAim(null, null);

    boolean isControl() { return control != null; }
    boolean opensMap() { return control == null && (model == null || model.hub() && !model.isCluster()); }

    static Entity mount(Instance instance, Pos center) {
        // 固定 11×11 ブロックの測量卓天面＋外枠の操作部品全体を覆う。
        Entity receiver = new Entity(EntityType.INTERACTION);
        receiver.setNoGravity(true);
        receiver.setHasPhysics(false);
        receiver.editEntityMeta(InteractionMeta.class, meta -> {
            meta.setWidth(2 * StellaMapTable.FIXED_RADIUS + 3);
            meta.setHeight(0.95f);
            meta.setResponse(true);
        });
        ServerExceptions.observe("StellaTableAim#mount", receiver.setInstance(instance, center.add(0, 1, 0)));
        return receiver;
    }

    static StellaTableAim trace(Player player, Pos view, Pos spawn, StellaMapTable table, boolean modelsVisible) {
        Pos eye = view.add(0, player.getEyeHeight(), 0);
        double reach = Attribute.BLOCK_INTERACTION_RANGE.defaultValue() + (BedrockInventoryBridge.isBedrock(player) ? 1.5 : 0.5);
        if (!modelsVisible) return physical(player.getInstance(), eye, eye.direction(), reach, spawn, table, null);
        return trace(player.getInstance(), player, eye, spawn, reach, table);
    }

    static StellaTableAim trace(Instance instance, Player player, Pos eye, Pos spawn, double reach, StellaMapTable table) {
        Pos center;
        List<Target> targets;
        List<Piece> frame;
        synchronized (table) {
            center = table.center(spawn);
            targets = table.targets(player);
            frame = table.frame();
        }
        if (instance == null || center == null) return null;
        Vec direction = eye.direction();
        Vec local = eye.asVec().sub(center);
        if (!Double.isFinite(direction.lengthSquared()) || !Double.isFinite(local.lengthSquared())) return null;
        double first = reach;
        double horizontal = direction.x() * direction.x() + direction.z() * direction.z();
        StellaTableAim hit = null;

        // 1) 外枠の真鍮操作部品（最優先で照準しやすいようわずかな余裕を含めて判定）。
        for (Control ctrl : StellaMapTable.controls()) {
            double dx = ctrl.x() - local.x(), dz = ctrl.z() - local.z();
            double t = horizontal < EPSILON ? 0 : Math.clamp((direction.x() * dx + direction.z() * dz) / horizontal, 0, first);
            if (Math.hypot(dx - t * direction.x(), dz - t * direction.z()) > 0.65) continue;
            for (Piece piece : ctrl.pieces()) {
                double depth = intersect(local, direction, piece, 0.05);
                if (depth < first) {
                    first = depth;
                    hit = new StellaTableAim(null, ctrl);
                }
            }
        }

        // 2) 表示中の星標模型・ドット・集合クラスタ。
        for (Target target : targets) {
            double dx = target.localX() - local.x(), dz = target.localZ() - local.z();
            double t = horizontal < EPSILON ? 0 : Math.clamp((direction.x() * dx + direction.z() * dz) / horizontal, 0, first);
            double radius = Math.max(0.28, target.step() * 0.78);
            if (Math.hypot(dx - t * direction.x(), dz - t * direction.z()) > radius) continue;
            for (Piece piece : target.pieces()) {
                double depth = intersect(local, direction, piece, 0.02);
                if (depth < first) {
                    first = depth;
                    hit = new StellaTableAim(target, null);
                }
            }
        }

        // 3) 卓の縁・天板の後ろにある模型は選択させない。
        for (Piece piece : frame) {
            double depth = intersect(local, direction, piece, 0.0);
            if (depth < first) {
                first = depth;
                hit = FRAME;
            }
        }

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
            if (point != null && table.covers(spawn, point)) return hit != null && hit.isControl() ? hit : FRAME;
        }
        return null;
    }

    /** 表示パーツの回転を逆に適用し、3 軸の区間が重なる最初の距離を返す。 */
    private static double intersect(Vec origin, Vec ray, Piece p, double pad) {
        double c = Math.cos(p.yaw()), s = Math.sin(p.yaw());
        double x = origin.x() - p.x(), z = origin.z() - p.z();
        double u = c * x - s * z, v = s * x + c * z, y = origin.y() - p.y();
        double dx = c * ray.x() - s * ray.z(), dz = s * ray.x() + c * ray.z();
        if (Math.abs(dx) < EPSILON) dx = EPSILON;
        if (Math.abs(dz) < EPSILON) dz = EPSILON;
        double dy = Math.abs(ray.y()) < EPSILON ? EPSILON : ray.y();
        double hw = p.w() / 2.0 + pad, hd = p.d() / 2.0 + pad;
        double x0 = (-hw - u) / dx, x1 = (hw - u) / dx;
        double z0 = (-hd - v) / dz, z1 = (hd - v) / dz;
        double y0 = (-pad - y) / dy, y1 = (p.h() + pad - y) / dy;
        double near = Math.max(0, Math.max(Math.min(x0, x1), Math.max(Math.min(z0, z1), Math.min(y0, y1))));
        double far = Math.min(Math.max(x0, x1), Math.min(Math.max(z0, z1), Math.max(y0, y1)));
        return near <= far ? near : MISS;
    }

    void outline(Player player, Pos center) {
        if (control != null) {
            var dust = Particle.DUST.withProperties(new Color(0xF6DA92), .36f);
            double offset = 0.28;
            for (int dx = -1; dx <= 1; dx += 2) {
                for (int dz = -1; dz <= 1; dz += 2) {
                    player.sendPacket(new ParticlePacket(dust, false, false,
                            center.x() + control.x() + dx * offset, center.y() + 1.24,
                            center.z() + control.z() + dz * offset, 0, 0, 0, 0, 1));
                }
            }
            return;
        }
        if (model == null) return;
        double offset = Math.max(0.14, model.step() * .42);
        var dust = Particle.DUST.withProperties(new Color(model.isCluster() ? 0x66EEFF : 0xF6DA92), .36f);
        for (int dx = -1; dx <= 1; dx += 2) {
            for (int dz = -1; dz <= 1; dz += 2) {
                player.sendPacket(new ParticlePacket(dust, false, false,
                        center.x() + model.localX() + dx * offset, center.y() + 1.12,
                        center.z() + model.localZ() + dz * offset, 0, 0, 0, 0, 1));
            }
        }
    }
}
