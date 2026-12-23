package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.world.AnvilCompatibility;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.feature.world.admin.WorldDefinition;
import dev.astralrecord.server.feature.world.buildticket.BuildDecorationEntities;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.event.EventFilter;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerBlockBreakEvent;
import net.minestom.server.event.player.PlayerBlockPlaceEvent;
import net.minestom.server.event.trait.InstanceEvent;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.LightingChunk;
import net.minestom.server.instance.Section;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.instance.block.Block;

/**
 * 常設フォルダ {@code worlds/stella_seed/<areaId>} のステラシード挑戦テンプレートワールドを
 * 起動時に {@link Worlds} へマウントし、{@code /world} や {@code /wtp} からの移動・建築編集を可能にする。
 */
public final class StellaSeedTemplateWorlds {
    private static final System.Logger LOGGER = System.getLogger(StellaSeedTemplateWorlds.class.getName());
    private static final Pos DEFAULT_FALLBACK_SPAWN = new Pos(0.5, 64.0, 0.5, 0f, 0f);

    private final Worlds worlds;
    private final Set<StellaSeedArea> mountedAreas = ConcurrentHashMap.newKeySet();
    private final Map<String, StellaSeedArea> areaByWorldId = new ConcurrentHashMap<>();
    private final Set<StellaSeedArea> dirtyAreas = ConcurrentHashMap.newKeySet();
    private volatile List<WorldDefinition> definitionsSnapshot = List.of();

    public StellaSeedTemplateWorlds(Worlds worlds) {
        this.worlds = Objects.requireNonNull(worlds);
    }

    /** {@code worlds/stella_seed/<areaId>} に配置済みのテンプレートワールドをすべてロードする。 */
    public void loadAllFromDisk() {
        List<WorldDefinition> loaded = new ArrayList<>();
        for (StellaSeedArea area : StellaSeedArea.values()) {
            Path dir = StellaSeedMapTemplates.worldDir(worlds.worldsRoot(), area);
            if (!StellaSeedMapTemplates.isValidAnvilWorld(dir)) continue;
            String id = StellaSeedMapTemplates.worldId(area);
            if (worlds.contains(id)) continue;
            try {
                WorldDefinition definition = mountArea(area, dir, id);
                loaded.add(definition);
                mountedAreas.add(area);
                areaByWorldId.put(id, area);
                LOGGER.log(System.Logger.Level.INFO,
                        "ステラシード常設テンプレートを読み込みました: " + id + " (" + area.displayName() + ")");
            } catch (IOException | RuntimeException ex) {
                ServerExceptions.report("StellaSeedTemplateWorlds#loadAllFromDisk:" + id, ex);
            }
        }
        definitionsSnapshot = List.copyOf(loaded);
    }

    public List<WorldDefinition> definitions() {
        return definitionsSnapshot;
    }

    /** 建築チケット自動反映など、ブロック変更イベントを経由しない更新後に dirty を記録する。 */
    public void markDirtyByWorldId(String worldId) {
        if (worldId == null || worldId.isBlank()) return;
        String resolved = worlds.resolve(worldId);
        String key = (resolved != null ? resolved : worldId.strip()).toLowerCase(Locale.ROOT);
        StellaSeedArea area = areaByWorldId.get(key);
        if (area != null) dirtyAreas.add(area);
    }

    /**
     * 挑戦マップ抽出の直前に呼び出し、マウント中のテンプレートワールドで編集・滞在中なら
     * 最新チャンクをディスクへ書き出してからコピーさせる。
     * 保存完了を確認できない場合は dirty を復元して例外を送出し、書込途中の不完全コピーを防ぐ。
     */
    public void flushAreaToDisk(StellaSeedArea area) throws IOException {
        if (area == null || !mountedAreas.contains(area)) return;
        String id = StellaSeedMapTemplates.worldId(area);
        InstanceContainer inst = worlds.findInstance(id);
        if (inst == null) return;
        boolean wasDirty = dirtyAreas.remove(area);
        if (!wasDirty && inst.getPlayers().isEmpty()) return;
        try {
            inst.saveChunksToStorage().orTimeout(10, TimeUnit.SECONDS).join();
        } catch (RuntimeException failure) {
            dirtyAreas.add(area);
            ServerExceptions.report("StellaSeedTemplateWorlds#flushAreaToDisk:" + id, failure);
            throw new IOException("テンプレートワールドの保存待機に失敗しました: " + id, failure);
        }
    }

    private WorldDefinition mountArea(StellaSeedArea area, Path dir, String id) throws IOException {
        Path regionDir = StellaSeedMapTemplates.resolveRegionDir(dir);
        if (regionDir != null) {
            int converted = AnvilCompatibility.prepare(regionDir);
            if (converted > 0) {
                LOGGER.log(System.Logger.Level.INFO, id + ": 地形 " + converted + " チャンクを zlib に変換しました。");
            }
        }
        AnvilLoader loader = Worlds.anvilLoader(dir);
        InstanceContainer instance = MinecraftServer.getInstanceManager().createInstanceContainer(loader);
        instance.setChunkSupplier(LightingChunk::new);
        if (!instance.getCachedDimensionType().hasFixedTime() && instance.defaultClock() != null) {
            instance.setTime(6000L);
            instance.defaultClock().pause();
            instance.refreshTime();
        }

        try {
            Pos spawn = resolveEditorSpawn(instance);
            BuildDecorationEntities.loadWorldDecorations(dir, instance);

            EventNode<InstanceEvent> editWatcher = EventNode.type("stella-template-dirty-" + area.id(), EventFilter.INSTANCE);
            editWatcher.setPriority(Integer.MAX_VALUE);
            editWatcher.addListener(PlayerBlockPlaceEvent.class, event -> {
                if (!event.isCancelled()) dirtyAreas.add(area);
            });
            editWatcher.addListener(PlayerBlockBreakEvent.class, event -> {
                if (!event.isCancelled()) dirtyAreas.add(area);
            });
            instance.eventNode().addChild(editWatcher);

            String alias = StellaSeedMapTemplates.worldAlias(area);
            String displayName = "ステラシード【" + area.displayName() + "】";
            worlds.registerTemplateWorld(id, alias, dir, instance, spawn, displayName, "STELLA_SEED", false);

            return new WorldDefinition(
                    id,
                    displayName,
                    WorldDefinition.Category.DUNGEON,
                    "worlds/" + alias,
                    "worlds/" + alias,
                    true,
                    false,
                    100,
                    true,
                    true,
                    false,
                    false,
                    spawn,
                    "ステラシード挑戦テンプレート（worlds/" + alias + "）",
                    area.icon());
        } catch (RuntimeException failure) {
            MinecraftServer.getInstanceManager().unregisterInstance(instance);
            throw failure;
        }
    }

    /**
     * スロット 0 の開始地点付近（チャンク (1..2, 8..9)）の emerald_block を探して安全な着地座標を返す。
     * 見つからない場合は (0.5, 64.0, 0.5) へフォールバックする。
     */
    private static Pos resolveEditorSpawn(InstanceContainer instance) {
        List<CompletableFuture<Chunk>> probes = new ArrayList<>(4);
        for (int cx = 1; cx <= 2; cx++) {
            for (int cz = 8; cz <= 9; cz++) {
                probes.add(instance.loadChunk(cx, cz));
            }
        }
        CompletableFuture.allOf(probes.toArray(CompletableFuture[]::new)).orTimeout(15, TimeUnit.SECONDS).join();
        for (CompletableFuture<Chunk> future : probes) {
            Chunk chunk = future.join();
            if (chunk == null) continue;
            int baseX = chunk.getChunkX() << 4;
            int baseZ = chunk.getChunkZ() << 4;
            for (int sy = chunk.getMinSection(); sy < chunk.getMaxSection(); sy++) {
                Section section = chunk.getSection(sy);
                if (section == null || section.blockPalette().isEmpty()) continue;
                int sectionY = sy << 4;
                for (int ly = 0; ly < 16; ly++) {
                    int y = sectionY + ly;
                    for (int lx = 0; lx < 16; lx++) {
                        for (int lz = 0; lz < 16; lz++) {
                            if (chunk.getBlock(lx, y, lz).compare(Block.EMERALD_BLOCK)) {
                                return StellaSeedMapTemplates.standableAbove(instance, baseX + lx, y, baseZ + lz);
                            }
                        }
                    }
                }
            }
        }
        instance.loadChunk(DEFAULT_FALLBACK_SPAWN).orTimeout(15, TimeUnit.SECONDS).join();
        return DEFAULT_FALLBACK_SPAWN;
    }
}
