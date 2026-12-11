package dev.astralrecord.server.feature.challenge;

import dev.astralrecord.server.feature.challenge.ChallengeVictoryNotice.PlaqueBook;
import dev.astralrecord.server.feature.combat.CombatRewardPlaque;
import dev.astralrecord.server.feature.combat.CombatRewardPlaque.Layout;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;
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
public final class ChallengeVictoryDisplays {
    public static final long ALIGNED_PLAQUE_TAG = 0xa57ac2e570000002L;
    private static final int DURATION_SHIFT = 5;
    private static final int MAX_DURATION_TICKS = 65_535;
    private static final int BEDROCK_BASE_WIDTH = 192;
    private static final int BEDROCK_DEFAULT_DURATION_TICKS = 120;
    private static final int PLAQUE_BACKGROUND = 0xb00d1522;
    private final Map<Player, Display> viewers = new HashMap<>();

    private record Display(UUID run, Instance arena, Pos defeat, Visual visual, int initialSeconds,
                           BooleanSupplier allowed, boolean plaqueReady, CombatRewardPlaque.Tier tier, PlaqueBook book) {}

    private record Visual(Entity body, Entity frame, Layout layout) {
        public static Visual create(Layout layout, boolean bedrock) {
            var body = new Entity(EntityType.TEXT_DISPLAY);
            body.setNoGravity(true);
            if (layout == null || bedrock) {
                body.editEntityMeta(TextDisplayMeta.class, meta -> {
                    meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
                    meta.setLineWidth(440);
                    meta.setShadow(true);
                    meta.setSeeThrough(false);
                    meta.setUseDefaultBackground(false);
                    meta.setBackgroundColor(layout == null ? PLAQUE_BACKGROUND : 0);
                    meta.setAlignment(TextDisplayMeta.Alignment.LEFT);
                });
            }
            return new Visual(body, layout == null || bedrock ? null : layout.createFrame(), layout);
        }
    }

    public synchronized void show(UUID run, Instance arena, Pos defeat, Player player, int seconds,
                           BooleanSupplier allowed, boolean plaqueReady, CombatRewardPlaque.Tier tier, PlaqueBook book) {
        if (seconds <= 0 || arena == null || defeat == null || !player.isOnline() || player.isDead() || player.getInstance() != arena
                || !allowed.getAsBoolean() || !arena.isChunkLoaded(defeat)) return;
        boolean bedrock = BedrockInventoryBridge.isBedrock(player);
        var resolvedTier = tier == null ? CombatRewardPlaque.Tier.BOSS : tier;
        var visual = Visual.create(plaqueLayout(player, plaqueReady, seconds, resolvedTier, book), bedrock);
        clear(player);
        spawn(player, new Display(run, arena, defeat, visual, seconds, allowed, plaqueReady, resolvedTier, book), seconds);
    }

    private static Layout plaqueLayout(Player player, boolean javaReady, int seconds,
                                       CombatRewardPlaque.Tier tier, PlaqueBook book) {
        boolean bedrock = BedrockInventoryBridge.isBedrock(player);
        if (!bedrock && !javaReady) return null;
        var layout = CombatRewardPlaque.measure(book.measurementPages(), tier, false);
        if (bedrock && layout != null && !ChallengeBedrockReadiness.combatRewardPlaqueReady(player,
                seconds * 20L > BEDROCK_DEFAULT_DURATION_TICKS, layout.frameWidth() > BEDROCK_BASE_WIDTH)) return null;
        return layout;
    }

    private void spawn(Player player, Display display, int seconds) {
        render(display, seconds);
        viewers.put(player, display);
        var body = display.visual().body();
        var packet = BedrockInventoryBridge.isBedrock(player) && display.visual().layout() != null
                ? bedrockSpawn(body.getEntityId(), display.defeat(), seconds, display.visual().layout())
                : nativeSpawn(body.getEntityId(), body.getUuid(), display.defeat());
        var frame = display.visual().frame();
        if (frame == null) player.sendPackets(packet, body.getMetadataPacket());
        else player.sendPackets(nativeSpawn(frame.getEntityId(), frame.getUuid(), display.defeat()),
                frame.getMetadataPacket(), packet, body.getMetadataPacket());
    }

    private static void render(Display display, int seconds) {
        var visual = display.visual();
        visual.body().editEntityMeta(TextDisplayMeta.class, meta -> {
            if (visual.layout() == null) meta.setText(display.book().fallback().apply(seconds));
            else if (visual.frame() == null) meta.setText(display.book().text().apply(seconds));
            else visual.layout().applyBody(meta, display.book().text().apply(seconds));
        });
    }

    private static SpawnEntityPacket bedrockSpawn(int entityId, Pos defeat, int seconds, Layout layout) {
        long ticks = Math.clamp(seconds * 20L, 1L, MAX_DURATION_TICKS);
        // Geyserの同一平面表示：上位32bitはレイアウト、下位32bitはJava側エンティティID。
        long widthSteps = Math.ceilDiv(Math.max(0, layout.frameWidth() - BEDROCK_BASE_WIDTH), 8);
        long flags = (widthSteps << 21) | (ticks << DURATION_SHIFT) | layout.lineCount();
        var id = new UUID(ALIGNED_PLAQUE_TAG, (flags << 32) | Integer.toUnsignedLong(entityId));
        return nativeSpawn(entityId, id, defeat);
    }

    private static SpawnEntityPacket nativeSpawn(int entityId, UUID id, Pos defeat) {
        return new SpawnEntityPacket(entityId, id, EntityType.TEXT_DISPLAY,
                defeat.add(0, 2.4, 0).withView(0, 0), 0f, 0, Vec.ZERO);
    }

    public synchronized void tick(UUID run, int seconds) {
        if (seconds <= 0) {
            clearRun(run);
            return;
        }
        viewers.entrySet().removeIf(entry -> {
            var player = entry.getKey();
            var display = entry.getValue();
            if (!display.run().equals(run)) return false;
            if (!player.isOnline()) return true;
            if (player.getInstance() != display.arena() || !display.allowed().getAsBoolean()) {
                destroy(player, display);
                return true;
            }
            render(display, seconds);
            player.sendPacket(display.visual().body().getMetadataPacket());
            return false;
        });
    }

    public synchronized boolean replacePages(UUID run, Player viewer, int seconds,
                                      IntFunction<PlaqueBook> pages) {
        var display = viewers.get(viewer);
        if (seconds <= 0 || display == null || !display.run().equals(run) || !viewer.isOnline()
                || viewer.getInstance() != display.arena() || !display.allowed().getAsBoolean()) return false;
        var book = pages.apply(display.initialSeconds());
        var layout = plaqueLayout(viewer, display.plaqueReady(), seconds, display.tier(), book);
        boolean reuse = Objects.equals(layout, display.visual().layout());
        var visual = reuse ? display.visual() : Visual.create(layout, BedrockInventoryBridge.isBedrock(viewer));
        var updated = new Display(run, display.arena(), display.defeat(), visual, display.initialSeconds(),
                display.allowed(), display.plaqueReady(), display.tier(), book);
        if (reuse) {
            render(updated, seconds);
            viewers.put(viewer, updated);
            viewer.sendPacket(visual.body().getMetadataPacket());
        } else {
            destroy(viewer, display);
            spawn(viewer, updated, seconds);
        }
        return true;
    }

    public synchronized void clear(Player viewer) {
        var display = viewers.remove(viewer);
        if (display != null && viewer.isOnline()) destroy(viewer, display);
    }

    public synchronized void clearRun(UUID run) {
        viewers.entrySet().removeIf(entry -> {
            if (!entry.getValue().run().equals(run)) return false;
            if (entry.getKey().isOnline()) destroy(entry.getKey(), entry.getValue());
            return true;
        });
    }

    private static void destroy(Player viewer, Display display) {
        var visual = display.visual();
        int body = visual.body().getEntityId();
        var frame = visual.frame();
        viewer.sendPacket(new DestroyEntitiesPacket(frame == null
                ? List.of(body) : List.of(body, frame.getEntityId())));
    }
}
