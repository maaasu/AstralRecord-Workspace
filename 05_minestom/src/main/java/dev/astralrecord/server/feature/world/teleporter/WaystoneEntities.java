package dev.astralrecord.server.feature.world.teleporter;

import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;

/** ロード済みワールドでのみ、アイコン、名前、操作用の判定を所有する。 */
public final class WaystoneEntities implements AutoCloseable {
    private static final double REACH_SQUARED = 25;
    private Map<String, Display> displayed = Map.of();
    private volatile Map<Entity, WaystoneDefinition> hits = Map.of();

    private record Display(WaystoneDefinition definition, Instance instance, Entity icon, Entity name, Entity hitbox,
                           BedrockWaystoneDisplay bedrock, JavaWaystoneModel javaModel) {
        void show() {
            for (Entity entity : List.of(icon, name, hitbox)) entity.setAutoViewable(true);
        }

        void remove() {
            bedrock.clear(icon);
            javaModel.clear();
            for (Entity entity : List.of(icon, name, hitbox)) entity.remove();
        }
    }

    /** 描画に必要なチャンクを API ワーカーで読み込む。 */
    public static void loadChunks(Collection<WaystoneDefinition> definitions,
                                  Function<WaystoneDefinition, Instance> resolveWorld) {
        for (var definition : definitions) {
            if (!definition.enabled()) continue;
            Instance instance = resolveWorld.apply(definition);
            if (instance != null) instance.loadChunk(definition.center()).join();
        }
    }

    /**
     * 新規エンティティを先に用意する。ほかの配置を公開できた場合だけ表示を差し替える。
     */
    public synchronized void replace(Collection<WaystoneDefinition> definitions, Function<WaystoneDefinition, Instance> resolveWorld,
                        Runnable applyOtherPlacements) {
        Map<String, Display> next = new HashMap<>();
        Map<Entity, WaystoneDefinition> nextHits = new HashMap<>();
        List<Display> created = new ArrayList<>();
        try {
            for (var definition : definitions) {
                if (!definition.enabled()) continue;
                Instance instance = resolveWorld.apply(definition);
                if (instance == null) continue;
                Display display = displayed.get(definition.lookupId());
                if (display == null || display.instance() != instance || !display.definition().equals(definition)) {
                    display = stage(definition, instance);
                    created.add(display);
                }
                next.put(definition.lookupId(), display);
                nextHits.put(display.hitbox(), definition);
            }
            applyOtherPlacements.run();
        } catch (RuntimeException failed) {
            created.forEach(Display::remove);
            throw failed;
        }
        for (var entry : displayed.entrySet()) {
            if (entry.getValue() != next.get(entry.getKey())) entry.getValue().remove();
        }
        displayed = Map.copyOf(next);
        hits = Map.copyOf(nextHits);
        created.forEach(Display::show);
    }

    /** 表示対象は既存トラッキングを候補として再利用。チャンクの追加ロードは行わない。 */
    public synchronized void syncViews(BiFunction<Player, WaystoneDefinition, Boolean> unlock,
                                       BiFunction<Player, WaystoneDefinition, Boolean> javaUnlock) {
        for (var display : displayed.values()) {
            display.bedrock().sync(display.icon(), display.hitbox(), display.definition(), unlock);
            display.javaModel().sync(display.icon(), display.definition(), javaUnlock);
        }
    }

    public WaystoneDefinition forEntity(Entity entity) {
        return hits.get(entity);
    }

    /** 同一ワールドの表示が見えており、操作可能距離内であることを確認する。 */
    public boolean reaches(Player player, WaystoneDefinition definition, boolean requireLook) {
        var display = displayed.get(definition.lookupId());
        if (display == null || !display.definition().equals(definition)) return false;
        Entity target = display.hitbox();
        var eye = player.getPosition().add(0, player.getEyeHeight(), 0);
        var instance = display.instance();
        if (player.getInstance() != instance || !target.isActive() || !target.getViewers().contains(player)
                || eye.distanceSquared(definition.center()) > REACH_SQUARED) return false;
        var bounds = target.getBoundingBox();
        if (requireLook && !bounds.boundingBoxRayIntersectionCheck(eye.asVec(), eye.direction(), target.getPosition()))
            return false;
        var chunk = instance.getChunkAt(eye);
        return chunk != null && CollisionUtils.isLineOfSightReachingShape(instance, chunk, eye,
                definition.center(), bounds, target.getPosition());
    }

    private static Display stage(WaystoneDefinition definition, Instance instance) {
        var icon = new Entity(EntityType.ITEM_DISPLAY) {
            @Override public void updateNewViewer(Player viewer) {
                if (!BedrockInventoryBridge.isBedrock(viewer)) super.updateNewViewer(viewer);
            }

            @Override public void updateOldViewer(Player viewer) {
                if (!BedrockInventoryBridge.isBedrock(viewer)) super.updateOldViewer(viewer);
            }
        };
        configureDisplay(icon);
        icon.updateViewableRule(viewer -> !BedrockInventoryBridge.isBedrock(viewer));
        icon.editEntityMeta(ItemDisplayMeta.class, metadata -> {
            metadata.setItemStack(ItemStack.of(definition.displayIcon()));
            metadata.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.CENTER);
            metadata.setDisplayContext(ItemDisplayMeta.DisplayContext.GROUND);
            metadata.setScale(new Vec(1.2, 1.2, 1.2));
        });
        var name = displayEntity(EntityType.TEXT_DISPLAY);
        name.editEntityMeta(TextDisplayMeta.class, metadata -> {
            metadata.setText(LegacyComponentSerializer.legacyAmpersand().deserialize(definition.name().replace('§', '&')));
            metadata.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.CENTER);
            metadata.setShadow(true);
        });
        var hitbox = displayEntity(EntityType.INTERACTION);
        hitbox.setBoundingBox(1, 1.8, 1);
        hitbox.editEntityMeta(InteractionMeta.class, metadata -> {
            metadata.setWidth(1);
            metadata.setHeight(1.8f);
            metadata.setResponse(true);
        });
        var display = new Display(definition, instance, icon, name, hitbox, new BedrockWaystoneDisplay(), new JavaWaystoneModel());
        try {
            var center = definition.center();
            icon.setInstance(instance, center).join();
            name.setInstance(instance, center.add(0, 0.95, 0)).join();
            hitbox.setInstance(instance, definition.position().add(0.5, 0, 0.5)).join();
            if (List.of(icon, name, hitbox).stream().anyMatch(entity -> !entity.isActive()
                    || !Objects.equals(entity.getInstance(), instance)))
                throw new IllegalStateException("ウェイストーンの表示を配置できません");
            return display;
        } catch (RuntimeException failed) {
            display.remove();
            throw failed;
        }
    }

    private static Entity displayEntity(EntityType type) {
        var entity = new Entity(type);
        configureDisplay(entity);
        return entity;
    }

    private static void configureDisplay(Entity entity) {
        entity.setAutoViewable(false);
        entity.setHasPhysics(false);
        entity.setNoGravity(true);
    }

    @Override
    public synchronized void close() {
        displayed.values().forEach(Display::remove);
        displayed = Map.of();
        hits = Map.of();
    }
}
