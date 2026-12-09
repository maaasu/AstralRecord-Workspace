package dev.astralrecord.server.feature.mob;

import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityTeleportPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/**
 * フィールド Mob の攻撃予告を、対応パックを適用した Java 接続だけに地面へ描く。
 * 表示用の Entity はインスタンスに登録せず、攻撃判定・射線・当たり範囲には関与しない。
 * 直線の外枠は射線、円の外枠は着弾範囲を示す。内側の充填は発射・着弾の時刻を示し、
 * 充填が外枠に達した瞬間に攻撃が出る。
 */
final class MobTelegraph {
    private static final String LANE = "astralrecord:mob_telegraph_lane";
    private static final String LANE_FILL = "astralrecord:mob_telegraph_lane_fill";
    private static final String CIRCLE = "astralrecord:mob_telegraph_circle";
    private static final String CIRCLE_FILL = "astralrecord:mob_telegraph_circle_fill";
    private static final double LIFT = .045;
    private static final double FILL_LIFT = .065;
    private static final double MIN_FILL = .02;
    // 表示エンティティの位置補間は 59 tick が上限。長い詠唱は区切って送り直す。
    private static final int MAX_INTERPOLATION = 59;
    private static final double CIRCLE_VIEW_RANGE = 48;

    /**
     * 発射の直線。start は Mob の足元、direction は標的の足元へ向かう単位ベクトルで、
     * 高低差がある場合は帯も同じ傾きで描く。
     */
    record Lane(Pos start, Vec direction, double length, double width, long startTick, long releaseTick) {
        Pos along(double distance, double lift) {
            return start.add(direction.mul(distance)).add(0, lift, 0).withDirection(direction);
        }
        double progress(long tick) {
            return Math.clamp((tick - startTick) / (double) Math.max(1L, releaseTick - startTick), 0d, 1d);
        }
    }

    private Lane lane;
    private boolean disposed;
    private Entity outline;
    private Entity fill;
    /** 視聴者ごとに、次に充填の補間を送る tick（送った補間の終点、または出現後の待ち）。 */
    private final Map<Player, Long> viewers = new HashMap<>();

    /** 毎 tick 呼び、詠唱の開始・終了と視聴者の出入りを反映する。next が null なら消す。 */
    synchronized void sync(Collection<? extends Player> tracking, Instance world, Lane next, Predicate<Player> ready,
                           long tick) {
        if (disposed) return;
        if (next == null ? lane != null : !next.equals(lane)) {
            close();
            lane = next;
        }
        if (lane == null) return;
        var audience = new ArrayList<Player>();
        for (var player : tracking) {
            if (player.isOnline() && player.getInstance() == world && !BedrockInventoryBridge.isBedrock(player)
                    && ready.test(player)) audience.add(player);
        }
        if (outline == null) {
            // 対応する視聴者がいない詠唱では表示用の Entity を作らない。
            if (audience.isEmpty()) return;
            outline = display(LANE, new Vec(lane.width(), 1, lane.length()));
            fill = display(LANE_FILL, new Vec(lane.width() * .78, 1, MIN_FILL));
        }
        viewers.entrySet().removeIf(entry -> {
            if (audience.contains(entry.getKey())) return false;
            if (entry.getKey().isOnline()) entry.getKey().sendPacket(destroyPacket());
            return true;
        });
        for (var player : audience) {
            Long aimed = viewers.get(player);
            if (aimed == null) {
                // 新しい視聴者には現在の充填で出す。出現直後は描画の状態がなく補間が効かないため、
                // 補間の開始は 2 tick 後に分ける。
                viewers.put(player, tick + 2);
                double reach = lane.length() * lane.progress(tick);
                var packets = new ArrayList<SendablePacket>(6);
                var center = lane.along(lane.length() / 2, LIFT);
                packets.add(new SpawnEntityPacket(outline.getEntityId(), outline.getUuid(), EntityType.ITEM_DISPLAY,
                        center, center.yaw(), 0, Vec.ZERO));
                packets.add(outline.getMetadataPacket());
                var at = lane.along(reach / 2, FILL_LIFT);
                packets.add(new SpawnEntityPacket(fill.getEntityId(), fill.getUuid(), EntityType.ITEM_DISPLAY,
                        at, at.yaw(), 0, Vec.ZERO));
                packets.add(fillState(reach, 0));
                // 出現の向きは 1/256 回転に丸められるため、補間なしの移動で正確な向きに合わせる。
                packets.add(new EntityTeleportPacket(outline.getEntityId(), center, Vec.ZERO, 0, false));
                packets.add(new EntityTeleportPacket(fill.getEntityId(), at, Vec.ZERO, 0, false));
                player.sendPackets(packets);
            } else if (tick >= aimed && tick < lane.releaseTick()) {
                long until = Math.min(lane.releaseTick(), tick + MAX_INTERPOLATION);
                int duration = (int) (until - tick);
                double reach = lane.length() * lane.progress(until);
                viewers.put(player, until);
                // 補間時間を先に送り、同じ tick の移動から補間させる。手前の端は Mob の足元に固定される。
                player.sendPackets(List.of(fillState(reach, duration),
                        new EntityTeleportPacket(fill.getEntityId(), lane.along(reach / 2, FILL_LIFT), Vec.ZERO, 0, false)));
            }
        }
    }

    /** Mob の消滅時に呼ぶ。以後の sync は無視し、消滅後に表示を作り直さない。 */
    synchronized void dispose() {
        disposed = true;
        close();
    }

    /** 表示用の ID は送信先だけが持つため、別のワールドへ移った視聴者に送っても影響しない。 */
    synchronized void close() {
        if (outline != null) {
            for (var player : viewers.keySet()) if (player.isOnline()) player.sendPacket(destroyPacket());
        }
        viewers.clear();
        lane = null;
        outline = null;
        fill = null;
    }

    private DestroyEntitiesPacket destroyPacket() {
        return new DestroyEntitiesPacket(List.of(outline.getEntityId(), fill.getEntityId()));
    }

    private SendablePacket fillState(double reach, int duration) {
        fill.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setTransformationInterpolationStartDelta(0);
            meta.setTransformationInterpolationDuration(duration);
            meta.setPosRotInterpolationDuration(duration);
            meta.setScale(new Vec(lane.width() * .78, 1, Math.max(MIN_FILL, reach)));
        });
        return fill.getMetadataPacket();
    }

    /**
     * 着弾位置が決まった円形の攻撃を、着弾までの ticks だけ表示する。返り値で早期に消せる。
     * 外枠は判定半径、内側の充填は中心から広がり、着弾の tick に外枠へ届く。
     */
    static Runnable circle(Instance world, Pos center, double radius, int ticks, Predicate<Player> ready) {
        var audience = new ArrayList<Player>();
        world.getEntityTracker().nearbyEntities(center, CIRCLE_VIEW_RANGE, EntityTracker.Target.PLAYERS, player -> {
            if (player.isOnline() && player.getInstance() == world && !BedrockInventoryBridge.isBedrock(player)
                    && ready.test(player)) audience.add(player);
        });
        if (audience.isEmpty() || ticks <= 1) return () -> {};
        double diameter = radius * 2;
        var ring = display(CIRCLE, new Vec(diameter, 1, diameter));
        var charge = display(CIRCLE_FILL, new Vec(MIN_FILL, 1, MIN_FILL));
        var ringAt = center.add(0, LIFT, 0).withView(0, 0);
        var chargeAt = center.add(0, FILL_LIFT, 0).withView(0, 0);
        var spawn = List.<SendablePacket>of(
                new SpawnEntityPacket(ring.getEntityId(), ring.getUuid(), EntityType.ITEM_DISPLAY, ringAt, 0, 0, Vec.ZERO),
                ring.getMetadataPacket(),
                new SpawnEntityPacket(charge.getEntityId(), charge.getUuid(), EntityType.ITEM_DISPLAY, chargeAt, 0, 0, Vec.ZERO),
                charge.getMetadataPacket());
        for (var player : audience) player.sendPackets(spawn);
        charge.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setTransformationInterpolationStartDelta(0);
            meta.setTransformationInterpolationDuration(Math.min(MAX_INTERPOLATION, ticks - 1));
            meta.setScale(new Vec(diameter, 1, diameter));
        });
        var grow = charge.getMetadataPacket();
        world.scheduler().scheduleNextTick(() -> {
            for (var player : audience) if (player.isOnline() && player.getInstance() == world) player.sendPacket(grow);
        });
        var destroy = new DestroyEntitiesPacket(List.of(ring.getEntityId(), charge.getEntityId()));
        var closed = new java.util.concurrent.atomic.AtomicBoolean();
        return () -> {
            if (!closed.compareAndSet(false, true)) return;
            for (var player : audience) if (player.isOnline()) player.sendPacket(destroy);
        };
    }

    private static Entity display(String model, Vec scale) {
        var display = new Entity(EntityType.ITEM_DISPLAY);
        display.setNoGravity(true);
        display.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setItemStack(ItemStack.of(Material.PAPER).with(DataComponents.ITEM_MODEL, model));
            meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.FIXED);
            meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
            meta.setViewRange(1.5f);
            meta.setBrightness(15, 15);
            meta.setScale(scale);
        });
        return display;
    }
}
