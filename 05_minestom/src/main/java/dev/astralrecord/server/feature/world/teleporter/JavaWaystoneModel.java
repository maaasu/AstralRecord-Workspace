package dev.astralrecord.server.feature.world.teleporter;

import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/** Java版向けに、解放状況に合う専用モデルを表示する。実体・当たり判定は追加しない。 */
final class JavaWaystoneModel {
    private final Entity locked = display(false);
    private final Entity unlocked = display(true);
    private final Map<Player, Entity> current = new HashMap<>();

    void sync(Entity icon, WaystoneDefinition definition, BiFunction<Player, WaystoneDefinition, Boolean> access) {
        var seen = new HashSet<Player>();
        for (Player player : icon.getViewers()) {
            if (BedrockInventoryBridge.isBedrock(player) || player.isDead() || player.getInstance() != icon.getInstance()
                    || player.getPosition().distanceSquared(definition.position()) > 64 * 64) continue;
            Boolean open = access.apply(player, definition);
            if (open == null) continue;
            seen.add(player);
            var model = open ? unlocked : locked;
            var before = current.put(player, model);
            if (before == model) continue;
            destroy(player, before);
            var position = definition.position().add(.5, .5, .5).withView(0, 0);
            player.sendPacket(new SpawnEntityPacket(model.getEntityId(), model.getUuid(), EntityType.ITEM_DISPLAY,
                    position, 0, 0, Vec.ZERO));
            player.sendPacket(model.getMetadataPacket());
        }
        current.entrySet().removeIf(entry -> {
            if (seen.contains(entry.getKey())) return false;
            destroy(entry.getKey(), entry.getValue());
            return true;
        });
    }

    void clear() {
        current.forEach(JavaWaystoneModel::destroy);
        current.clear();
    }

    private static void destroy(Player player, Entity model) {
        if (model != null && !player.isRemoved()) player.sendPacket(new DestroyEntitiesPacket(model.getEntityId()));
    }

    static ItemStack item(boolean unlocked) {
        return ItemStack.of(Material.LODESTONE).withCustomModelData(List.of(), List.of(),
                List.of("astralrecord:world/waystone_" + (unlocked ? "unlocked" : "locked")), List.of());
    }

    private static Entity display(boolean unlocked) {
        var model = new Entity(EntityType.ITEM_DISPLAY);
        model.setNoGravity(true);
        model.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.FIXED);
            meta.setDisplayContext(ItemDisplayMeta.DisplayContext.NONE);
            meta.setItemStack(item(unlocked));
        });
        return model;
    }
}
