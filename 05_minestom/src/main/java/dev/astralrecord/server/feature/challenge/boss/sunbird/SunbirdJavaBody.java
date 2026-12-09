package dev.astralrecord.server.feature.challenge.boss.sunbird;

import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityTeleportPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import dev.astralrecord.server.feature.challenge.boss.BossVisualCarrierMask;

/** 複数の ItemDisplay から成る旧Javaパックのボス本体を、対応クライアントだけに補間表示する。 */
public final class SunbirdJavaBody {

    private static final SunbirdWingPose.Part[] WING_PARTS = SunbirdWingPose.Part.values();

    private record Part(Entity display, ItemStack normal, ItemStack hurt) {}
    private final Predicate<Player> packReady;
    private final Set<Player> viewers = new HashSet<>();
    private final List<Part> parts = new ArrayList<>();
    private final SunbirdWingPose pose = new SunbirdWingPose();
    private int lastMotion = -1;
    private Pos previous;
    private boolean hurt;
    private long hurtUntil;
    private long nextHurt;

    public SunbirdJavaBody(Predicate<Player> ready) {
        packReady = ready;
        for (var wing : WING_PARTS) {
            var display = new Entity(EntityType.ITEM_DISPLAY);
            display.setNoGravity(true);
            display.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.FIXED);
                meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
                meta.setViewRange(2f);
            });
            var normal = ItemStack.of(Material.PAPER).with(DataComponents.ITEM_MODEL, "astralrecord:" + wing.model());
            var red = normal.with(DataComponents.CUSTOM_MODEL_DATA,
                        new CustomModelData(List.of(), List.of(), List.of(), List.of(TextColor.color(0xff6666))));
            parts.add(new Part(display, normal, red));
        }
    }

    public void hurt(long tick) {
        if (tick < nextHurt) return;
        hurtUntil = tick + 4;
        nextHurt = tick + 10;
    }

    public void sync(Entity source, long tick, int motion) {
        var current = new HashSet<Player>();
        for (var viewer : source.getViewers()) {
            if (viewer.isOnline() && viewer.getInstance() == source.getInstance()
                    && !BedrockInventoryBridge.isBedrock(viewer) && packReady.test(viewer)) current.add(viewer);
        }
        if (current.isEmpty()) {
            close(source);
            previous = null;
            return;
        }
        var position = source.getPosition().withPitch(0);
        boolean teleported = previous == null || previous.distanceSquared(position) > 9;
        boolean hit = tick < hurtUntil;
        boolean refresh = teleported || tick % 2 == 0 || hurt != hit || lastMotion != motion;
        var packets = new ArrayList<SendablePacket>();
        if (refresh) {
            hurt = hit;
            lastMotion = motion;
            var frame = pose.sample(motion, tick, teleported ? 0 : 2);
            for (int i = 0; i < parts.size(); i++) {
                var part = parts.get(i);
                var display = part.display();
                var wing = frame.transform(WING_PARTS[i]);
                display.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setPosRotInterpolationDuration(teleported ? 0 : 2);
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(teleported ? 0 : 2);
                    meta.setTranslation(wing.translation());
                    meta.setLeftRotation(wing.rotation());
                    meta.setItemStack(hit ? part.hurt() : part.normal());
                });
                packets.add(display.getMetadataPacket());
                if (!position.equals(previous))
                    packets.add(new EntityTeleportPacket(display.getEntityId(), position, Vec.ZERO, 0, false));
            }
            previous = position;
        }
        for (var viewer : current) {
            if (viewers.add(viewer)) {
                var spawn = new ArrayList<SendablePacket>(parts.size() * 2);
                for (var part : parts) {
                    var display = part.display();
                    spawn.add(new SpawnEntityPacket(display.getEntityId(), display.getUuid(),
                            EntityType.ITEM_DISPLAY, position, position.yaw(), 0, Vec.ZERO));
                    spawn.add(display.getMetadataPacket());
                }
                viewer.sendPackets(spawn);
                setHidden(viewer, source, true);
            } else if (!packets.isEmpty()) viewer.sendPackets(packets);
        }
        viewers.removeIf(viewer -> {
            if (current.contains(viewer)) return false;
            clearViewer(viewer, source);
            return true;
        });
    }

    public void close(Entity source) {
        viewers.forEach(viewer -> clearViewer(viewer, source));
        viewers.clear();
    }

    private void clearViewer(Player viewer, Entity source) {
        clearMask(viewer, source);
        if (!viewer.isOnline() || viewer.getInstance() != source.getInstance()) return;
        viewer.sendPacket(new DestroyEntitiesPacket(parts.stream().map(p -> p.display().getEntityId()).toList()));
        if (source.getViewers().contains(viewer)) setHidden(viewer, source, false);
    }
    public static void clearMask(Player viewer,Entity source) { BossVisualCarrierMask.clearMask(viewer,source); }
    public static void setHidden(Player viewer,Entity source,boolean hide) { BossVisualCarrierMask.setHidden(viewer,source,hide); }
    public static ServerPacket project(Player viewer,ServerPacket original) {
        return BossVisualCarrierMask.project(viewer,original);
    }
}
