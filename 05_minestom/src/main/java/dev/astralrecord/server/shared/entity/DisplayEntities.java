package dev.astralrecord.server.shared.entity;

import java.util.Objects;
import java.util.function.Consumer;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.EntityMeta;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.entity.metadata.item.ItemEntityMeta;
import net.minestom.server.entity.metadata.other.InteractionMeta;

/**
 * Display / Interaction / 非物理マーカー Item エンティティ生成時の定型初期化をまとめた補助クラス。
 */
public final class DisplayEntities {
    private DisplayEntities() {}

    public static Entity blockDisplay(Consumer<BlockDisplayMeta> configure) {
        return create(EntityType.BLOCK_DISPLAY, BlockDisplayMeta.class, configure);
    }

    public static Entity itemDisplay(Consumer<ItemDisplayMeta> configure) {
        return create(EntityType.ITEM_DISPLAY, ItemDisplayMeta.class, configure);
    }

    public static Entity textDisplay(Consumer<TextDisplayMeta> configure) {
        return create(EntityType.TEXT_DISPLAY, TextDisplayMeta.class, configure);
    }

    public static Entity interaction(Consumer<InteractionMeta> configure) {
        return create(EntityType.INTERACTION, InteractionMeta.class, configure);
    }

    public static Entity markerItem(Consumer<ItemEntityMeta> configure) {
        return create(EntityType.ITEM, ItemEntityMeta.class, configure);
    }

    /** 既存の Display / Interaction エンティティ（WireEntity 等）へ定型初期化を適用する。 */
    public static <E extends Entity, M extends EntityMeta> E configure(E entity, Class<M> metaType, Consumer<M> configure) {
        Objects.requireNonNull(entity, "entity");
        Objects.requireNonNull(metaType, "metaType");
        Objects.requireNonNull(configure, "configure");
        entity.setNoGravity(true);
        entity.setHasPhysics(false);
        entity.editEntityMeta(metaType, configure);
        return entity;
    }

    private static <M extends EntityMeta> Entity create(EntityType type, Class<M> metaType, Consumer<M> configure) {
        return configure(new Entity(type), metaType, configure);
    }
}
