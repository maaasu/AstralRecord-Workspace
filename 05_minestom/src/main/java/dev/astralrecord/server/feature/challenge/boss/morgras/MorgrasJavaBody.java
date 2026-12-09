package dev.astralrecord.server.feature.challenge.boss.morgras;

import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.item.ItemStack;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityTeleportPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import dev.astralrecord.server.feature.challenge.boss.sunbird.SunbirdJavaBody;

/** 対応済みJavaプレイヤーにだけ送る外観。挑戦Mobの体力、当たり判定、向きの正本を変更しない。 */
public final class MorgrasJavaBody {
    private final Entity display = new Entity(EntityType.ITEM_DISPLAY);
    private final MorgrasGait gait = new MorgrasGait();
    private final Predicate<Player> packReady;
    private final Set<Player> viewers = new HashSet<>();
    private Pos previous;
    private ItemStack item;

    public MorgrasJavaBody(Predicate<Player> packReady) {
        this.packReady = packReady;
        display.setNoGravity(true);
        display.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.FIXED);
            meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
            meta.setViewRange(2f);
            meta.setPosRotInterpolationDuration(1);
        });
    }

    private long hurtUntil, nextHurt;

    public void hurt(long tick) {
        if (tick >= nextHurt) {
            hurtUntil = tick + 4;
            nextHurt = tick + 10;
        }
    }

    public void sync(Entity source, long tick) { sync(source, tick, MorgrasAttackPose.IDLE); }

    public void sync(Entity source, long tick, MorgrasAttackPose.Frame pose) {
        var position = source.getPosition().withPitch(0);
        boolean teleport = previous == null || previous.distanceSquared(position) > 9;
        gait.advance(teleport ? 0 : Math.hypot(position.x() - previous.x(), position.z() - previous.z()), teleport);
        var selected = MorgrasJavaFrames.frame(gait.frame(), tick < hurtUntil, pose);
        boolean changed = selected != item;
        if (changed) {
            item = selected;
            ((ItemDisplayMeta) display.getEntityMeta()).setItemStack(item);
        }
        boolean moved = !position.equals(previous);
        previous = position;
        var current = new HashSet<Player>();
        for (var viewer : source.getViewers()) {
            if (!viewer.isOnline() || viewer.getInstance() != source.getInstance()
                    || BedrockInventoryBridge.isBedrock(viewer) || !packReady.test(viewer)) continue;
            current.add(viewer);
            if (viewers.add(viewer)) {
                viewer.sendPacket(new SpawnEntityPacket(display.getEntityId(), display.getUuid(),
                        EntityType.ITEM_DISPLAY, position, position.yaw(), 0, Vec.ZERO));
                viewer.sendPacket(display.getMetadataPacket());
                SunbirdJavaBody.setHidden(viewer, source, true);
            } else {
                if (moved) viewer.sendPacket(new EntityTeleportPacket(display.getEntityId(), position, Vec.ZERO, 0, false));
                if (changed) viewer.sendPacket(display.getMetadataPacket());
            }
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
        SunbirdJavaBody.clearMask(viewer, source);
        if (!viewer.isOnline() || viewer.getInstance() != source.getInstance()) return;
        viewer.sendPacket(new DestroyEntitiesPacket(display.getEntityId()));
        if (source.getViewers().contains(viewer)) SunbirdJavaBody.setHidden(viewer, source, false);
    }

}
