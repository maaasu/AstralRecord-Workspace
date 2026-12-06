package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.util.List;
import java.util.UUID;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.text.Component;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/** 参加者本人だけに送る、同一平面のリザルト。 */
final class ChallengeVictoryDisplays {
    static final long ALIGNED_PLAQUE_TAG = 0xa57ac2e570000002L;
    private static final int RESULT_LINES = 6; // 見出し、戦績4行、帰還タイマー
    private static final int DURATION_SHIFT = 5;
    private static final int MAX_DURATION_TICKS = 65_535;
    private static final int PLAQUE_BACKGROUND = 0x2c0d1522;
    private final Map<Player, Display> viewers = new HashMap<>();

    private record Display(UUID run, Instance arena, Entity marker, int initialSeconds,
                           BooleanSupplier allowed, IntFunction<Component> text) {}

    synchronized void show(UUID run, Instance arena, Pos defeat, Player player, int seconds,
                           BooleanSupplier allowed, IntFunction<Component> text) {
        if (seconds <= 0 || arena == null || defeat == null || !player.isOnline() || player.getInstance() != arena
                || !allowed.getAsBoolean() || !arena.isChunkLoaded(defeat)
                || player.getPosition().distanceSquared(defeat) > 32 * 32) return;
        clear(player);
        var marker = new Entity(EntityType.TEXT_DISPLAY);
        marker.setNoGravity(true);
        marker.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(text.apply(seconds));
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setLineWidth(280);
            meta.setShadow(true);
            meta.setSeeThrough(false);
            meta.setUseDefaultBackground(false);
            meta.setBackgroundColor(PLAQUE_BACKGROUND);
            meta.setAlignment(TextDisplayMeta.Alignment.LEFT);
        });
        int id = marker.getEntityId();
        viewers.put(player, new Display(run, arena, marker, seconds, allowed, text));
        var packet = BedrockInventoryBridge.isBedrock(player) ? bedrockSpawn(id, defeat, seconds)
                : nativeSpawn(id, marker.getUuid(), defeat);
        player.sendPackets(packet, marker.getMetadataPacket());
    }

    private static SpawnEntityPacket bedrockSpawn(int entityId, Pos defeat, int seconds) {
        long ticks = Math.clamp(seconds * 20L, 1L, MAX_DURATION_TICKS);
        // Geyserの同一平面表示：上位32bitはレイアウト、下位32bitはJava側エンティティID。
        long flags = (ticks << DURATION_SHIFT) | RESULT_LINES;
        var id = new UUID(ALIGNED_PLAQUE_TAG, (flags << 32) | Integer.toUnsignedLong(entityId));
        return nativeSpawn(entityId, id, defeat);
    }

    private static SpawnEntityPacket nativeSpawn(int entityId, UUID id, Pos defeat) {
        return new SpawnEntityPacket(entityId, id, EntityType.TEXT_DISPLAY,
                defeat.add(0, 2.4, 0).withView(0, 0), 0f, 0, Vec.ZERO);
    }

    synchronized void tick(UUID run, int seconds) {
        if (seconds <= 0) return;
        viewers.entrySet().removeIf(entry -> {
            var player = entry.getKey();
            var display = entry.getValue();
            if (!display.run().equals(run)) return false;
            if (!player.isOnline()) return true;
            if (player.getInstance() != display.arena() || !display.allowed().getAsBoolean()) {
                destroy(player, display);
                return true;
            }
            display.marker().editEntityMeta(TextDisplayMeta.class,
                    meta -> meta.setText(display.text().apply(seconds)));
            player.sendPacket(display.marker().getMetadataPacket());
            return false;
        });
    }

    synchronized boolean replacePages(UUID run, Player viewer, int seconds,
                                      IntFunction<IntFunction<Component>> pages) {
        var display = viewers.get(viewer);
        if (seconds <= 0 || display == null || !display.run().equals(run) || !viewer.isOnline()
                || viewer.getInstance() != display.arena() || !display.allowed().getAsBoolean()) return false;
        var text = pages.apply(display.initialSeconds());
        display.marker().editEntityMeta(TextDisplayMeta.class, meta -> meta.setText(text.apply(seconds)));
        viewers.put(viewer, new Display(run, display.arena(), display.marker(), display.initialSeconds(),
                display.allowed(), text));
        viewer.sendPacket(display.marker().getMetadataPacket());
        return true;
    }

    synchronized void clear(Player viewer) {
        var display = viewers.remove(viewer);
        if (display != null && viewer.isOnline()) destroy(viewer, display);
    }

    synchronized void clearRun(UUID run) {
        viewers.entrySet().removeIf(entry -> {
            if (!entry.getValue().run().equals(run)) return false;
            if (entry.getKey().isOnline()) destroy(entry.getKey(), entry.getValue());
            return true;
        });
    }

    private static void destroy(Player viewer, Display display) {
        viewer.sendPacket(new DestroyEntitiesPacket(List.of(display.marker().getEntityId())));
    }
}
