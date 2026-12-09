package dev.astralrecord.server.feature.world.teleporter;

import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.ItemEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/** 旧Paperと同じ統合版のウェイストーン本体を、対応する接続だけに表示する。 */
final class BedrockWaystoneDisplay {
    private static final long MODEL_TAG = 0x415354574d4f444cL;
    private static final long FALLBACK_TAG = 0x4153545746414c4cL;
    private static final double VIEW_RANGE_SQUARED = 64 * 64;

    enum Mode { STANDARD, LOCKED, UNLOCKED }

    // MinestomのIDを割り当てるが、拾える落下アイテム等の実体はワールドに置かない。
    private final Entity marker = new Entity(EntityType.TEXT_DISPLAY);
    private final Entity fallback = new ItemEntity(ItemStack.of(Material.LODESTONE));
    private final Map<Player, Mode> viewers = new HashMap<>();

    BedrockWaystoneDisplay() {
        marker.setNoGravity(true);
        fallback.setNoGravity(true);
    }

    void sync(Entity icon, Entity hitbox, WaystoneDefinition definition,
              BiFunction<Player, WaystoneDefinition, Boolean> unlock) {
        var current = new HashSet<Player>();
        for (Player viewer : hitbox.getViewers()) {
            if (!BedrockInventoryBridge.isBedrock(viewer) || viewer.isDead()
                    || viewer.getInstance() != hitbox.getInstance()
                    || viewer.getPosition().distanceSquared(definition.position()) > VIEW_RANGE_SQUARED) continue;
            current.add(viewer);
            Boolean confirmed = unlock.apply(viewer, definition);
            Mode next = confirmed == null ? Mode.STANDARD : confirmed ? Mode.UNLOCKED : Mode.LOCKED;
            Mode previous = viewers.put(viewer, next);
            if (previous == next) continue;
            if (previous != null) destroy(viewer, previous, icon);
            show(viewer, next, icon, definition);
        }
        viewers.entrySet().removeIf(entry -> {
            if (current.contains(entry.getKey())) return false;
            destroy(entry.getKey(), entry.getValue(), icon);
            return true;
        });
    }

    void clear(Entity icon) {
        viewers.forEach((viewer, mode) -> destroy(viewer, mode, icon));
        viewers.clear();
    }

    private void show(Player player, Mode mode, Entity icon, WaystoneDefinition definition) {
        if (mode == Mode.STANDARD) {
            send(player, icon, icon.getPosition(), icon.getUuid());
            return;
        }
        var origin = definition.position().add(.5, 0, .5).withView(0, 0);
        int style = mode == Mode.UNLOCKED ? 1 : 0;
        send(player, marker, origin, markerUuid(marker, MODEL_TAG, style));
        // パック確認済みの接続では拡張側がこの従来ITEMだけを抑止する。
        send(player, fallback, origin.add(0, .55, 0), markerUuid(fallback, FALLBACK_TAG, style));
    }

    private void destroy(Player player, Mode mode, Entity icon) {
        if (player.isRemoved()) return;
        if (mode == Mode.STANDARD) player.sendPacket(new DestroyEntitiesPacket(icon.getEntityId()));
        else player.sendPacket(new DestroyEntitiesPacket(List.of(marker.getEntityId(), fallback.getEntityId())));
    }

    private static void send(Player player, Entity entity, Pos position, UUID uuid) {
        player.sendPacket(new SpawnEntityPacket(entity.getEntityId(), uuid, entity.getEntityType(),
                position, position.yaw(), 0, Vec.ZERO));
        player.sendPacket(entity.getMetadataPacket());
    }

    private static UUID markerUuid(Entity entity, long tag, int style) {
        return new UUID(tag, ((long) style << 32) | Integer.toUnsignedLong(entity.getEntityId()));
    }
}
