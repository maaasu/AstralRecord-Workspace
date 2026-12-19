package dev.astralrecord.server.feature.mob;

import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.feature.skill.scripting.engine.ScriptCommandCodec;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityTeleportPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.particle.Particle;

/**
 * 通常 Mob の攻撃予告。全員に粒子、対応 Java パックには床の外枠・充填・発光する警告を重ねる。
 * 表示用 Entity はパケットだけを使い、攻撃判定・射線には参加させない。
 */
final class MobTelegraph {
    // 既存の警告字形。ワールド空間のこの色だけをテキストシェーダーで発光させる。
    private static final Component WARNING = Component.text("\uE003", TextColor.color(0xFE5030))
            .font(Key.key("astralrecord", "mob_overhead"));
    private static final int MAX_INTERPOLATION = 59;

    /** 円では中心と直径、帯では起点・水平方向と全幅・長さを固定し、描画と命中検査で共有する。 */
    record Area(boolean circle, Vec origin, Vec direction, double width, double length) {
        static Area circle(Vec center, double radius) {
            return new Area(true, center, Vec.ZERO, radius * 2, radius * 2);
        }

        static Area lane(Vec start, Vec direction, double width, double length) {
            Vec flat = ScriptCommandCodec.normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
            return new Area(false, start, flat, width, length);
        }

        boolean contains(Pos feet) {
            Vec delta = feet.asVec().sub(origin).withY(0);
            if (circle) return delta.lengthSquared() <= width * width / 4;
            double along = delta.dot(direction);
            return along >= 0 && along <= length
                    && Math.abs(delta.x() * direction.z() - delta.z() * direction.x()) <= width / 2;
        }

        /** 集団戦でも粒子数が射程に比例して増えないよう、長辺は最大 12 点にする。 */
        void particles(Instance world, Particle particle) {
            var ground = origin.add(0, .15, 0);
            if (circle) {
                SkillVisuals.ring(world, ground, width / 2, 12, particle);
                return;
            }
            Vec side = ScriptCommandCodec.rightVector(direction).mul(width / 2);
            Vec end = ground.add(direction.mul(length));
            double step = Math.max(.8, length / 12);
            SkillVisuals.line(world, ground.add(side), end.add(side), step, particle);
            SkillVisuals.line(world, ground.sub(side), end.sub(side), step, particle);
            SkillVisuals.point(world, ground, particle);
            SkillVisuals.point(world, end, particle);
        }

        Pos center(double reach, double lift) {
            Pos at = new Pos(origin.x(), origin.y() + lift, origin.z());
            return circle ? at : at.add(direction.mul(reach / 2)).withDirection(direction);
        }
    }

    private Area area;
    private long startTick, releaseTick;
    private String timerId;
    private Particle particle;
    private boolean disposed;
    private Entity outline, fill, warning;
    /** 視聴者ごとに次の補間を送る tick。 */
    private final Map<Player, Long> viewers = new HashMap<>();

    synchronized void start(Area area, long tick, int duration, Particle particle, String timerId) {
        if (disposed) return;
        close();
        this.area = area;
        this.startTick = tick;
        this.releaseTick = tick + duration;
        this.particle = particle;
        this.timerId = timerId;
    }

    synchronized void cancel(String id) {
        if (id.equals(timerId)) close();
    }

    synchronized String timerId() {
        return timerId;
    }

    synchronized void sync(Collection<? extends Player> tracking, Instance world, Predicate<Player> ready, long tick) {
        if (area == null) return;
        if (tick >= releaseTick) {
            close();
            return;
        }
        if ((tick - startTick) % 4 == 0) area.particles(world, particle);
        viewers.keySet().removeIf(player -> {
            if (tracking.contains(player) && player.isOnline() && player.getInstance() == world
                    && ready.test(player)) return false;
            if (player.isOnline()) player.sendPacket(destroyPacket());
            return true;
        });
        for (var player : tracking) {
            if (!player.isOnline() || player.getInstance() != world || BedrockInventoryBridge.isBedrock(player)
                    || !ready.test(player)) continue;
            Long aimed = viewers.get(player);
            if (aimed == null) {
                if (outline == null) {
                    String model = "astralrecord:mob_telegraph_" + (area.circle ? "circle" : "lane");
                    outline = display(model, new Vec(area.width, 1, area.length));
                    fill = display(model + "_fill", Vec.ONE);
                    warning = warning();
                }
                // 出現直後は補間の始点がないため、途中参加者にも現在の進捗を送ってから補間する。
                viewers.put(player, tick + 1);
                var packets = new ArrayList<SendablePacket>(8);
                Pos center = area.center(area.length, .045);
                spawn(packets, outline, center, outline.getMetadataPacket());
                spawn(packets, fill, area.center(reach(tick), .065), fillState(tick, 0));
                spawn(packets, warning, center.add(0, .05, 0).withPitch(-90), warningState(tick, 0));
                player.sendPackets(packets);
            } else if (tick >= aimed) {
                long until = Math.min(releaseTick, tick + MAX_INTERPOLATION);
                int duration = (int) (until - tick);
                viewers.put(player, until);
                // 帯は手前の端を固定し、先端だけが発射時刻に外枠へ届く。
                var packets = new ArrayList<SendablePacket>(3);
                packets.add(fillState(until, duration));
                packets.add(warningState(until, duration));
                if (!area.circle) packets.add(new EntityTeleportPacket(fill.getEntityId(),
                        area.center(reach(until), .065), Vec.ZERO, 0, false));
                player.sendPackets(packets);
            }
        }
    }

    private static void spawn(List<SendablePacket> packets, Entity entity, Pos at, SendablePacket state) {
        packets.add(new SpawnEntityPacket(entity.getEntityId(), entity.getUuid(), entity.getEntityType(),
                at, at.yaw(), 0, Vec.ZERO));
        packets.add(state);
        // 出現時の角度は 1/256 回転刻み。長い帯の端がずれないよう正確な角度を送る。
        if (at.yaw() != 0) packets.add(new EntityTeleportPacket(entity.getEntityId(), at, Vec.ZERO, 0, false));
    }

    synchronized void dispose() {
        disposed = true;
        close();
    }

    synchronized void close() {
        if (outline != null) {
            var destroy = destroyPacket();
            for (var player : viewers.keySet()) if (player.isOnline()) player.sendPacket(destroy);
        }
        viewers.clear();
        area = null;
        timerId = null;
        particle = null;
        outline = fill = warning = null;
    }

    private DestroyEntitiesPacket destroyPacket() {
        return new DestroyEntitiesPacket(List.of(outline.getEntityId(), fill.getEntityId(), warning.getEntityId()));
    }

    private double progress(long tick) {
        return Math.clamp((tick - startTick) / (double) (releaseTick - startTick), 0d, 1d);
    }

    private double reach(long tick) {
        return Math.max(.02, area.length * progress(tick));
    }

    private SendablePacket fillState(long tick, int duration) {
        double reach = reach(tick);
        fill.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setTransformationInterpolationStartDelta(0);
            meta.setTransformationInterpolationDuration(duration);
            meta.setPosRotInterpolationDuration(duration);
            meta.setScale(new Vec(area.circle ? reach : area.width * .78, 1, reach));
        });
        return fill.getMetadataPacket();
    }

    private Entity warning() {
        var display = new Entity(EntityType.TEXT_DISPLAY);
        display.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(WARNING);
            meta.setUseDefaultBackground(false);
            meta.setBackgroundColor(0);
            meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.FIXED);
            meta.setBrightness(15, 15);
            meta.setViewRange(1.5f);
            // 8px の字形 (1px = 0.025m) を予告の中央に置き、細い帯でも外にはみ出させない。
            double size = Math.min(.85, Math.min(area.width, area.length) * .55);
            meta.setScale(new Vec(size / .2));
            meta.setTranslation(new Vec(0, -size * .5, 0));
        });
        return display;
    }

    private SendablePacket warningState(long tick, int duration) {
        warning.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setTransformationInterpolationStartDelta(0);
            meta.setTransformationInterpolationDuration(duration);
            // 透過度をクライアントで補間し、シェーダーへ充填と同じ進捗を渡す。
            meta.setTextOpacity((byte) Math.round(144 + 111 * progress(tick)));
        });
        return warning.getMetadataPacket();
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
