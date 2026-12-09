package dev.astralrecord.server.feature.player;

import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import java.util.concurrent.atomic.AtomicBoolean;
import net.kyori.adventure.text.Component;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** 通常死亡の地点を示す、衝突や戦闘のない一時表示。 */
public final class FieldDeathMarker {
    private final Entity head = new Entity(EntityType.ITEM_DISPLAY);
    private final Entity label = new Entity(EntityType.TEXT_DISPLAY);
    private final AtomicBoolean closed = new AtomicBoolean();

    private FieldDeathMarker(Player player, Component text) {
        head.setNoGravity(true);
        head.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setItemStack(InventoryMenusPaperArt.head(player, ItemStack.of(Material.PLAYER_HEAD)));
            meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
            meta.setViewRange(.75f);
        });
        label.setNoGravity(true);
        label.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(text);
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setShadow(true);
            meta.setSeeThrough(false);
            meta.setLineWidth(220);
            meta.setViewRange(.75f);
        });
    }

    public static FieldDeathMarker show(Player player, Instance world, Pos origin, Component text) {
        if (!world.isChunkLoaded(origin)) return null;
        var marker = new FieldDeathMarker(player, text);
        marker.mount(marker.head, world, origin.add(0, .65, 0));
        marker.mount(marker.label, world, origin.add(0, 1.35, 0));
        return marker;
    }

    private void mount(Entity entity, Instance world, Pos point) {
        if (closed.get()) return;
        entity.setInstance(world, point).whenComplete((ignored, failure) -> {
            if (failure != null) {
                close();
                System.getLogger(FieldDeathMarker.class.getName()).log(System.Logger.Level.WARNING,
                        "死亡地点の表示を作れませんでした", failure);
            } else if (closed.get() && !entity.isRemoved()) entity.remove();
        });
    }

    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        if (head.getInstance() != null && !head.isRemoved()) head.remove();
        if (label.getInstance() != null && !label.isRemoved()) label.remove();
    }
}
