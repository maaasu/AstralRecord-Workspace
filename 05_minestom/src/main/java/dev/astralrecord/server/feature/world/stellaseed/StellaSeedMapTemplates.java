package dev.astralrecord.server.feature.world.stellaseed;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.world.AnvilCompatibility;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.BlockVec;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.LightingChunk;
import net.minestom.server.instance.Section;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.instance.block.Block;
import net.minestom.server.world.DimensionType;

/**
 * AI 建築されたステラシード挑戦マップ（160x160〜176x176 の最大 8 スロット構成または単一マップ）を
 * 検出・抽出して独立した挑戦用 InstanceContainer へ複製し、床下マーカーを解析する。
 *
 * <p>探索優先順:
 * <ol>
 *   <li>{@code worlds/stella_seed/<areaId>}（常設配置）</li>
 *   <li>{@code worlds/temp/*} 内の {@code astral-temp-world.json} で displayName が
 *       「ステラシード」かつエリアキーワード（例:「平原」）を含むワールド</li>
 *   <li>未構築エリアの場合は {@link StellaSeedArea#PLAINS} へフォールバック</li>
 * </ol>
 */
public final class StellaSeedMapTemplates {
    /** 8 バリエーション建築グリッドの列数・行数・ピッチ・1枠の有効サイズ。 */
    public static final int GRID_COLS = 4;
    public static final int GRID_ROWS = 2;
    public static final int SLOT_STRIDE = 200;
    public static final int SLOT_SIZE = 176;

    private final Path worldsRoot;

    public record TemplateSource(
            StellaSeedArea requestedArea,
            StellaSeedArea resolvedArea,
            Path worldDir,
            String sourceLabel,
            boolean fallback) {}

    public record LoadedMap(
            InstanceContainer instance,
            TemplateSource source,
            int slotIndex,
            Pos startPos,
            Pos bossPos,
            List<Pos> mobPoints) {}

    public StellaSeedMapTemplates(Path serverRoot) {
        this.worldsRoot = Objects.requireNonNull(serverRoot).resolve("worlds");
    }

    /** 指定エリア用のテンプレートワールドを解決する（未構築時は平原・丘陵へフォールバック）。 */
    public TemplateSource resolveSource(StellaSeedArea requestedArea) {
        TemplateSource direct = findDirectSource(requestedArea);
        if (direct != null) return direct;
        if (requestedArea != StellaSeedArea.PLAINS) {
            TemplateSource plains = findDirectSource(StellaSeedArea.PLAINS);
            if (plains != null) {
                return new TemplateSource(
                        requestedArea,
                        StellaSeedArea.PLAINS,
                        plains.worldDir(),
                        plains.sourceLabel(),
                        true);
            }
        }
        return null;
    }

    private TemplateSource findDirectSource(StellaSeedArea area) {
        Path permanent = worldsRoot.resolve("stella_seed").resolve(area.id());
        if (isValidAnvilWorld(permanent)) {
            return new TemplateSource(area, area, permanent, "stella_seed/" + area.id(), false);
        }
        Path tempRoot = worldsRoot.resolve("temp");
        if (!Files.isDirectory(tempRoot)) return null;
        try (var dirs = Files.list(tempRoot)) {
            List<Path> candidates = dirs.filter(Files::isDirectory)
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
            for (Path dir : candidates) {
                if (!isValidAnvilWorld(dir)) continue;
                Path metaFile = dir.resolve("astral-temp-world.json");
                if (!Files.isRegularFile(metaFile)) continue;
                try {
                    String content = Files.readString(metaFile, StandardCharsets.UTF_8);
                    JsonObject meta = JsonParser.parseString(content).getAsJsonObject();
                    String displayName = meta.has("displayName") && meta.get("displayName").isJsonPrimitive()
                            ? meta.get("displayName").getAsString()
                            : "";
                    if (displayName.contains("ステラシード") && displayName.contains(area.worldKeyword())) {
                        return new TemplateSource(area, area, dir, displayName, false);
                    }
                } catch (IOException | RuntimeException failure) {
                    ServerExceptions.report("StellaSeedMapTemplates#readTempMeta:" + dir.getFileName(), failure);
                }
            }
        } catch (IOException failure) {
            ServerExceptions.report("StellaSeedMapTemplates#scanTempWorlds", failure);
        }
        return null;
    }

    private static boolean isValidAnvilWorld(Path worldDir) {
        if (!Files.isRegularFile(worldDir.resolve("level.dat"))) return false;
        Path region = resolveRegionDir(worldDir);
        return region != null && Files.isDirectory(region);
    }

    private static Path resolveRegionDir(Path worldDir) {
        Path nested = worldDir.resolve("dimensions/minecraft/overworld/region");
        if (Files.isDirectory(nested)) return nested;
        Path flat = worldDir.resolve("region");
        return Files.isDirectory(flat) ? flat : null;
    }

    /**
     * 指定エリアのテンプレートから 1 スロット（最大 8 バリエーションから決定的に選定）を抽出し、
     * 原点 (0..175, 0..175) に正規化された新規 {@link InstanceContainer} とマーカー座標を返す。
     */
    public LoadedMap loadIsolatedMap(StellaSeedArea requestedArea, long selectionSeed, UUID runId) throws IOException {
        TemplateSource source = resolveSource(requestedArea);
        if (source == null) {
            throw new IOException("ステラシード用の挑戦マップが見つかりません（エリア: " + requestedArea.displayName() + "）");
        }
        Path regionDir = resolveRegionDir(source.worldDir());
        if (regionDir == null) {
            throw new IOException("挑戦マップの region フォルダが見つかりません: " + source.worldDir());
        }

        // 先にリージョンファイルから存在し得るスロット候補を絞り、空きスロットを避ける。
        List<Integer> candidateSlots = candidateSlotsByRegionFiles(regionDir);
        if (candidateSlots.isEmpty()) {
            candidateSlots = List.of(0);
        }

        Path tempCopy = Files.createTempDirectory("astral-stella-map-" + runId + "-");
        AnvilLoader loader = null;
        InstanceContainer readerInstance = null;
        InstanceContainer targetInstance = null;
        List<Chunk> allLoadedSourceChunks = new ArrayList<>();
        Set<Long> touchedRegions = new HashSet<>();
        try {
            copyRelevantRegions(source.worldDir(), regionDir, tempCopy, candidateSlots);
            loader = new AnvilLoader(tempCopy, DimensionType.OVERWORLD.key());
            readerInstance = MinecraftServer.getInstanceManager().createInstanceContainer(loader);

            // 実際にブロックが存在するスロットだけを有効候補として選定する。
            int preferredIndex = Math.floorMod(Long.hashCode(selectionSeed), candidateSlots.size());
            int chosenSlot = -1;
            List<Chunk> chosenChunks = null;
            for (int attempt = 0; attempt < candidateSlots.size(); attempt++) {
                int slot = candidateSlots.get((preferredIndex + attempt) % candidateSlots.size());
                List<Chunk> loaded = loadSlotChunks(readerInstance, loader, slot, touchedRegions);
                allLoadedSourceChunks.addAll(loaded);
                if (hasMeaningfulBlocks(loaded, slot)) {
                    chosenSlot = slot;
                    chosenChunks = loaded;
                    break;
                }
            }
            if (chosenSlot < 0 || chosenChunks == null) {
                throw new IOException("テンプレートワールドに建築済みマップが見つかりません: " + source.sourceLabel());
            }

            targetInstance = MinecraftServer.getInstanceManager().createInstanceContainer();
            targetInstance.setChunkSupplier(LightingChunk::new);
            if (!targetInstance.getCachedDimensionType().hasFixedTime() && targetInstance.defaultClock() != null) {
                targetInstance.setTime(6000L);
                targetInstance.defaultClock().pause();
                targetInstance.refreshTime();
            }

            // 0..175 の 11x11 チャンク（0..10）を事前確保する。
            int maxDestChunk = (SLOT_SIZE - 1) >> 4;
            List<CompletableFuture<Chunk>> preload = new ArrayList<>((maxDestChunk + 1) * (maxDestChunk + 1));
            for (int cx = 0; cx <= maxDestChunk; cx++) {
                for (int cz = 0; cz <= maxDestChunk; cz++) {
                    preload.add(targetInstance.loadChunk(cx, cz));
                }
            }
            CompletableFuture.allOf(preload.toArray(CompletableFuture[]::new)).join();

            int slotMinX = (chosenSlot % GRID_COLS) * SLOT_STRIDE;
            int slotMinZ = (chosenSlot / GRID_COLS) * SLOT_STRIDE;
            int slotMaxX = slotMinX + SLOT_SIZE - 1;
            int slotMaxZ = slotMinZ + SLOT_SIZE - 1;

            List<BlockVec> startMarkers = new ArrayList<>();
            List<BlockVec> bossMarkers = new ArrayList<>();
            List<BlockVec> mobMarkers = new ArrayList<>();

            for (Chunk srcChunk : chosenChunks) {
                int baseX = srcChunk.getChunkX() << 4;
                int baseZ = srcChunk.getChunkZ() << 4;
                int minSection = srcChunk.getMinSection();
                int maxSection = srcChunk.getMaxSection();
                for (int sy = minSection; sy < maxSection; sy++) {
                    Section section = srcChunk.getSection(sy);
                    if (section == null || section.blockPalette().isEmpty()) continue;
                    int sectionBaseY = sy << 4;
                    for (int ly = 0; ly < 16; ly++) {
                        int y = sectionBaseY + ly;
                        for (int lx = 0; lx < 16; lx++) {
                            int wx = baseX + lx;
                            if (wx < slotMinX || wx > slotMaxX) continue;
                            for (int lz = 0; lz < 16; lz++) {
                                int wz = baseZ + lz;
                                if (wz < slotMinZ || wz > slotMaxZ) continue;
                                Block block = srcChunk.getBlock(lx, y, lz);
                                if (block.air()) continue;
                                int dx = wx - slotMinX;
                                int dz = wz - slotMinZ;
                                Block placed = block;
                                if (block.compare(Block.EMERALD_BLOCK)) {
                                    startMarkers.add(new BlockVec(dx, y, dz));
                                    placed = replacementGround(srcChunk, lx, y, lz);
                                } else if (block.compare(Block.GOLD_BLOCK)) {
                                    bossMarkers.add(new BlockVec(dx, y, dz));
                                    placed = replacementGround(srcChunk, lx, y, lz);
                                } else if (block.compare(Block.LAPIS_BLOCK)) {
                                    mobMarkers.add(new BlockVec(dx, y, dz));
                                    placed = replacementGround(srcChunk, lx, y, lz);
                                }
                                Chunk destChunk = targetInstance.getChunk(dx >> 4, dz >> 4);
                                if (destChunk != null) {
                                    destChunk.setBlock(dx & 15, y, dz & 15, placed);
                                }
                            }
                        }
                    }
                }
            }

            Pos startPos = resolveMarkerPos(targetInstance, startMarkers, new Pos(SLOT_SIZE / 2.0, 65.0, SLOT_SIZE / 2.0));
            int fallbackBossX = Math.clamp(startPos.blockX() + 40, 4, SLOT_SIZE - 5);
            int fallbackBossZ = Math.clamp(startPos.blockZ() + 40, 4, SLOT_SIZE - 5);
            Pos bossPos = resolveMarkerPos(targetInstance, bossMarkers, new Pos(fallbackBossX + 0.5, startPos.y(), fallbackBossZ + 0.5));
            List<Pos> mobPoints = new ArrayList<>(mobMarkers.size());
            for (BlockVec marker : mobMarkers) {
                Pos candidate = standableAbove(targetInstance, marker.blockX(), marker.blockY(), marker.blockZ());
                // 開始地点から極端に近い点、および隣接マーカー（6m以内）の重複湧きを抑止する。
                if (candidate.distanceSquared(startPos) < 10.0 * 10.0) continue;
                boolean tooClose = false;
                for (Pos existing : mobPoints) {
                    if (candidate.distanceSquared(existing) < 6.0 * 6.0) {
                        tooClose = true;
                        break;
                    }
                }
                if (!tooClose) mobPoints.add(candidate);
            }

            // 入場前に非同期スレッド側でチャンク光源を事前計算し、入場時のスパイクを平準化する。
            LightingChunk.relight(targetInstance, targetInstance.getChunks());

            InstanceContainer completed = targetInstance;
            targetInstance = null;
            return new LoadedMap(completed, source, chosenSlot, startPos, bossPos, List.copyOf(mobPoints));
        } finally {
            // Windows で .mca のファイルハンドルを開放してから一時フォルダを削除するため、全読込チャンクをアンロードする。
            // 0 チャンクしか読まれなかったリージョンも RegionFile が開いたままになるためダミーチャンクで閉じる。
            if (loader != null) {
                Set<Long> unloadedRegions = new HashSet<>();
                for (Chunk loadedChunk : allLoadedSourceChunks) {
                    unloadedRegions.add(regionKey(loadedChunk.getChunkX() >> 5, loadedChunk.getChunkZ() >> 5));
                    try {
                        loader.unloadChunk(loadedChunk);
                    } catch (RuntimeException failure) {
                        ServerExceptions.report("StellaSeedMapTemplates#unloadSourceChunk", failure);
                    }
                }
                if (readerInstance != null) {
                    for (long rKey : touchedRegions) {
                        if (unloadedRegions.contains(rKey)) continue;
                        int rx = (int) (rKey >> 32);
                        int rz = (int) rKey;
                        try {
                            Chunk dummy = readerInstance.getChunkSupplier()
                                    .createChunk(readerInstance, rx << 5, rz << 5);
                            loader.unloadChunk(dummy);
                        } catch (RuntimeException failure) {
                            ServerExceptions.report("StellaSeedMapTemplates#unloadEmptyRegion", failure);
                        }
                    }
                }
            }
            if (readerInstance != null) {
                unregisterSafely(readerInstance);
            }
            if (targetInstance != null) {
                unregisterSafely(targetInstance);
            }
            deleteQuietly(tempCopy);
        }
    }

    private static List<Integer> candidateSlotsByRegionFiles(Path regionDir) {
        List<Integer> slots = new ArrayList<>();
        for (int slot = 0; slot < GRID_COLS * GRID_ROWS; slot++) {
            int minX = (slot % GRID_COLS) * SLOT_STRIDE;
            int minZ = (slot / GRID_COLS) * SLOT_STRIDE;
            int maxX = minX + SLOT_SIZE - 1;
            int maxZ = minZ + SLOT_SIZE - 1;
            boolean hasAnyRegion = false;
            for (int rx = minX >> 9; rx <= maxX >> 9; rx++) {
                for (int rz = minZ >> 9; rz <= maxZ >> 9; rz++) {
                    if (Files.isRegularFile(regionDir.resolve("r." + rx + "." + rz + ".mca"))) {
                        hasAnyRegion = true;
                        break;
                    }
                }
                if (hasAnyRegion) break;
            }
            if (hasAnyRegion) slots.add(slot);
        }
        return slots;
    }

    private static void copyRelevantRegions(Path worldDir, Path regionDir, Path tempCopy, List<Integer> slots)
            throws IOException {
        Path targetRegion = Files.createDirectories(tempCopy.resolve("dimensions/minecraft/overworld/region"));
        Files.copy(worldDir.resolve("level.dat"), tempCopy.resolve("level.dat"));
        Set<String> neededRegions = new HashSet<>();
        for (int slot : slots) {
            int minX = (slot % GRID_COLS) * SLOT_STRIDE;
            int minZ = (slot / GRID_COLS) * SLOT_STRIDE;
            int maxX = minX + SLOT_SIZE - 1;
            int maxZ = minZ + SLOT_SIZE - 1;
            for (int rx = minX >> 9; rx <= maxX >> 9; rx++) {
                for (int rz = minZ >> 9; rz <= maxZ >> 9; rz++) {
                    neededRegions.add("r." + rx + "." + rz + ".mca");
                }
            }
        }
        try (var files = Files.list(regionDir)) {
            for (Path file : files.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).toList()) {
                String name = file.getFileName().toString();
                if (neededRegions.contains(name) || name.matches("c[.]-?[0-9]+[.]-?[0-9]+[.]mcc")) {
                    Files.copy(file, targetRegion.resolve(name));
                }
            }
        }
        AnvilCompatibility.prepare(targetRegion);
    }

    private static List<Chunk> loadSlotChunks(
            InstanceContainer readerInstance, AnvilLoader loader, int slot, Set<Long> touchedRegions) {
        int minX = (slot % GRID_COLS) * SLOT_STRIDE;
        int minZ = (slot / GRID_COLS) * SLOT_STRIDE;
        int maxX = minX + SLOT_SIZE - 1;
        int maxZ = minZ + SLOT_SIZE - 1;
        List<Chunk> chunks = new ArrayList<>();
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                touchedRegions.add(regionKey(cx >> 5, cz >> 5));
                Chunk chunk = loader.loadChunk(readerInstance, cx, cz);
                if (chunk != null) {
                    chunks.add(chunk);
                }
            }
        }
        return chunks;
    }

    private static long regionKey(int rx, int rz) {
        return (((long) rx) << 32) | (rz & 0xffffffffL);
    }

    private static boolean hasMeaningfulBlocks(List<Chunk> chunks, int slot) {
        if (chunks.isEmpty()) return false;
        int minX = (slot % GRID_COLS) * SLOT_STRIDE;
        int minZ = (slot / GRID_COLS) * SLOT_STRIDE;
        int maxX = minX + SLOT_SIZE - 1;
        int maxZ = minZ + SLOT_SIZE - 1;
        int nonAirSamples = 0;
        for (Chunk chunk : chunks) {
            int baseX = chunk.getChunkX() << 4;
            int baseZ = chunk.getChunkZ() << 4;
            for (int sy = chunk.getMinSection(); sy < chunk.getMaxSection(); sy++) {
                Section section = chunk.getSection(sy);
                if (section == null || section.blockPalette().isEmpty()) continue;
                int sectionY = sy << 4;
                for (int ly = 0; ly < 16; ly += 2) {
                    for (int lx = 0; lx < 16; lx += 4) {
                        int wx = baseX + lx;
                        if (wx < minX || wx > maxX) continue;
                        for (int lz = 0; lz < 16; lz += 4) {
                            int wz = baseZ + lz;
                            if (wz < minZ || wz > maxZ) continue;
                            if (!chunk.getBlock(lx, sectionY + ly, lz).air()) {
                                if (++nonAirSamples >= 32) return true;
                            }
                        }
                    }
                }
            }
        }
        return false;
    }

    private static Block replacementGround(Chunk chunk, int lx, int y, int lz) {
        int[][] offsets = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] offset : offsets) {
            int nx = lx + offset[0];
            int nz = lz + offset[1];
            if (nx < 0 || nx > 15 || nz < 0 || nz > 15) continue;
            Block neighbor = chunk.getBlock(nx, y, nz);
            if (!neighbor.air() && neighbor.solid()
                    && !neighbor.compare(Block.EMERALD_BLOCK)
                    && !neighbor.compare(Block.GOLD_BLOCK)
                    && !neighbor.compare(Block.LAPIS_BLOCK)) {
                return neighbor;
            }
        }
        return Block.STONE;
    }

    private static Pos resolveMarkerPos(InstanceContainer instance, List<BlockVec> markers, Pos fallback) {
        if (markers.isEmpty()) {
            return standableAbove(instance, fallback.blockX(), fallback.blockY() - 1, fallback.blockZ());
        }
        BlockVec first = markers.getFirst();
        return standableAbove(instance, first.blockX(), first.blockY(), first.blockZ());
    }

    /** マーカーが床下に埋設されていても、その直上の歩行可能な地表座標を算出する。 */
    private static Pos standableAbove(InstanceContainer instance, int x, int markerY, int z) {
        int clampedX = Math.clamp(x, 0, SLOT_SIZE - 1);
        int clampedZ = Math.clamp(z, 0, SLOT_SIZE - 1);
        if (!instance.isChunkLoaded(clampedX >> 4, clampedZ >> 4)) {
            return new Pos(clampedX + 0.5, markerY + 1.0, clampedZ + 0.5, 0f, 0f);
        }
        for (int y = markerY; y <= Math.min(316, markerY + 12); y++) {
            Block floor = instance.getBlock(clampedX, y, clampedZ);
            if (!floor.solid() || floor.liquid()) continue;
            Block feet = instance.getBlock(clampedX, y + 1, clampedZ);
            Block head = instance.getBlock(clampedX, y + 2, clampedZ);
            if (!feet.solid() && !feet.liquid() && !head.solid() && !head.liquid()) {
                return new Pos(clampedX + 0.5, y + 1.0, clampedZ + 0.5, 0f, 0f);
            }
        }
        return new Pos(clampedX + 0.5, markerY + 1.0, clampedZ + 0.5, 0f, 0f);
    }

    private static void unregisterSafely(InstanceContainer instance) {
        try {
            if (MinecraftServer.getInstanceManager().getInstances().contains(instance)) {
                MinecraftServer.getInstanceManager().unregisterInstance(instance);
            }
        } catch (RuntimeException failure) {
            ServerExceptions.report("StellaSeedMapTemplates#unregisterInstance", failure);
        }
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null || !Files.exists(dir)) return;
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException failure) {
                    ServerExceptions.report("StellaSeedMapTemplates#deleteTemp:" + path.getFileName(), failure);
                }
            });
        } catch (IOException failure) {
            ServerExceptions.report("StellaSeedMapTemplates#deleteTempDir", failure);
        }
    }
}
