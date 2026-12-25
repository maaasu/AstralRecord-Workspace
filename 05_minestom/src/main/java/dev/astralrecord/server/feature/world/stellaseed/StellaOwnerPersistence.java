package dev.astralrecord.server.feature.world.stellaseed;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorCoord;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedWorlds.KnownOwner;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.ToLongFunction;

/**
 * ステラシード個人空間の所有者メタデータ（シード値・陸地オフセット・解放／攻略区画・バイオーム分類キャッシュ）の
 * インメモリ索引および非同期 JSON 永続化・削除を担う補助クラス。
 */
final class StellaOwnerPersistence {
    private final Path userDataFolder;
    private final ExecutorService saver = Executors.newVirtualThreadPerTaskExecutor();
    private final Map<UUID, Object> ownerSaveLocks = new ConcurrentHashMap<>();
    private final Map<UUID, AtomicLong> ownerSaveSequences = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastWrittenSaveSeq = new ConcurrentHashMap<>();

    final Map<UUID, String> persistedOwners = new ConcurrentHashMap<>();
    final Map<UUID, Long> persistedSeeds = new ConcurrentHashMap<>();
    final Map<UUID, int[]> persistedLandOffsets = new ConcurrentHashMap<>();
    final Map<UUID, Set<SectorCoord>> persistedUnlocked = new ConcurrentHashMap<>();
    final Map<UUID, Set<SectorCoord>> persistedCleared = new ConcurrentHashMap<>();
    final Map<UUID, Map<SectorCoord, StellaSeedArea>> persistedSectorAreas = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastDeletedSeeds = new ConcurrentHashMap<>();
    private volatile boolean closed;

    StellaOwnerPersistence(Path userDataFolder) {
        this.userDataFolder = userDataFolder;
    }

    Path userMetaFile(UUID ownerUserId) {
        return userDataFolder.resolve(ownerUserId + ".json");
    }

    boolean isFirstCreation(UUID ownerUserId) {
        return !persistedOwners.containsKey(ownerUserId) && !Files.exists(userMetaFile(ownerUserId));
    }

    String fallbackOwnerName(UUID ownerUserId) {
        return persistedOwners.getOrDefault(ownerUserId, ownerUserId.toString().substring(0, 8));
    }

    long resolveOrCreateSeed(UUID ownerUserId) {
        Long saved = persistedSeeds.get(ownerUserId);
        if (saved != null) return saved;
        Long avoided = lastDeletedSeeds.get(ownerUserId);
        long candidate = ThreadLocalRandom.current().nextLong();
        while (avoided != null && candidate == avoided) {
            candidate = ThreadLocalRandom.current().nextLong();
        }
        return candidate;
    }

    List<KnownOwner> buildKnownOwners(Map<UUID, StellaUserWorld> loadedWorlds) {
        Map<UUID, KnownOwner> merged = new HashMap<>();
        persistedOwners.forEach((id, name) -> merged.put(id, new KnownOwner(id, name, false)));
        loadedWorlds.forEach((id, world) -> {
            if (!world.disposed) {
                merged.put(id, new KnownOwner(id, world.ownerName, world.ready));
            }
        });
        List<KnownOwner> result = new ArrayList<>(merged.values());
        result.sort(Comparator.comparing(KnownOwner::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(owner -> owner.userId().toString()));
        return List.copyOf(result);
    }

    /** 指定ユーザーの永続データを直列化ロック下で安全に削除する。存在していた場合 true。 */
    boolean deleteOwner(UUID ownerUserId, Long loadedFallbackSeed) {
        boolean existed = false;
        Long previousSeed = persistedSeeds.remove(ownerUserId);
        if (previousSeed == null) {
            previousSeed = loadedFallbackSeed;
        }
        if (previousSeed != null) {
            lastDeletedSeeds.put(ownerUserId, previousSeed);
        }
        if (persistedOwners.remove(ownerUserId) != null) {
            existed = true;
        }
        persistedLandOffsets.remove(ownerUserId);
        persistedUnlocked.remove(ownerUserId);
        persistedCleared.remove(ownerUserId);
        persistedSectorAreas.remove(ownerUserId);

        // 実行中の旧世代保存と直列化し、削除済みメタの復活や連番汚染を防ぐ（ownerSaveLocks/Sequences は保持）。
        Object saveLock = ownerSaveLocks.computeIfAbsent(ownerUserId, ignored -> new Object());
        Path metaFile = userMetaFile(ownerUserId);
        Path tmpMetaFile = userDataFolder.resolve(ownerUserId + ".json.tmp");
        synchronized (saveLock) {
            lastWrittenSaveSeq.remove(ownerUserId);
            try {
                if (Files.deleteIfExists(metaFile)) {
                    existed = true;
                }
                Files.deleteIfExists(tmpMetaFile);
            } catch (IOException failure) {
                ServerExceptions.report("StellaSeedWorlds#deleteMeta:" + ownerUserId, failure);
            }
        }
        Path userDir = userDataFolder.resolve(ownerUserId.toString());
        if (Files.isDirectory(userDir)) {
            existed = true;
            deleteDirectoryQuietly(userDir, ownerUserId);
        }
        return existed;
    }

    void scanPersistedOwners() {
        if (!Files.isDirectory(userDataFolder)) return;
        try (var stream = Files.list(userDataFolder)) {
            stream.filter(path -> path.getFileName().toString().endsWith(".json")).forEach(path -> {
                String fileName = path.getFileName().toString();
                String rawId = fileName.substring(0, fileName.length() - 5);
                try {
                    UUID userId = UUID.fromString(rawId);
                    String content = Files.readString(path, StandardCharsets.UTF_8);
                    JsonObject obj = JsonParser.parseString(content).getAsJsonObject();
                    String name = obj.has("ownerName") && obj.get("ownerName").isJsonPrimitive()
                            ? obj.get("ownerName").getAsString()
                            : rawId.substring(0, 8);
                    persistedOwners.put(userId, name);
                    if (obj.has("seed") && obj.get("seed").isJsonPrimitive()) {
                        persistedSeeds.put(userId, obj.get("seed").getAsLong());
                    }
                    boolean hasLandOffset = obj.has("offsetChunkX") && obj.get("offsetChunkX").isJsonPrimitive()
                            && obj.has("offsetChunkZ") && obj.get("offsetChunkZ").isJsonPrimitive();
                    if (hasLandOffset) {
                        persistedLandOffsets.put(userId, new int[] {
                                obj.get("offsetChunkX").getAsInt(),
                                obj.get("offsetChunkZ").getAsInt()
                        });
                    }
                    Set<SectorCoord> unlocked = parseSectorArray(obj.get("unlockedSectors"));
                    if (!unlocked.isEmpty()) {
                        persistedUnlocked.put(userId, unlocked);
                    }
                    Set<SectorCoord> cleared = parseSectorArray(obj.get("clearedSectors"));
                    if (!cleared.isEmpty()) {
                        persistedCleared.put(userId, cleared);
                    }
                    if (hasLandOffset) {
                        Map<SectorCoord, StellaSeedArea> areas = parseSectorAreaMap(obj.get("sectorAreas"));
                        if (!areas.isEmpty()) {
                            persistedSectorAreas.put(userId, areas);
                        }
                    }
                } catch (IOException | RuntimeException failure) {
                    ServerExceptions.report("StellaSeedWorlds#scanPersistedOwners:" + fileName, failure);
                }
            });
        } catch (IOException failure) {
            ServerExceptions.report("StellaSeedWorlds#scanPersistedOwners", failure);
        }
    }

    /** 原点を含むクリア済みの全地点に、旧データに無かった斜めの接続先だけを補う。 */
    static Set<SectorCoord> restoreUnlocked(long seed, Set<SectorCoord> saved, Set<SectorCoord> cleared) {
        Set<SectorCoord> set = new LinkedHashSet<>(saved);
        for (SectorCoord sector : cleared) {
            set.add(sector);
            set.addAll(sector.neighbors(seed));
        }
        return set;
    }

    void savePersistedOwner(
            UUID ownerUserId,
            String ownerName,
            long seed,
            Set<SectorCoord> unlockedSectors,
            Set<SectorCoord> clearedSectors,
            Map<SectorCoord, StellaSeedArea> liveSectorAreas,
            long expectedGen,
            ToLongFunction<UUID> currentGenerationLookup) {
        Set<SectorCoord> unlockedCopy = new LinkedHashSet<>(unlockedSectors);
        Set<SectorCoord> clearedCopy = new LinkedHashSet<>(clearedSectors);
        Map<SectorCoord, StellaSeedArea> mergedAreas = new HashMap<>();
        Map<SectorCoord, StellaSeedArea> previousAreas = persistedSectorAreas.get(ownerUserId);
        if (previousAreas != null) {
            for (var entry : previousAreas.entrySet()) {
                if (unlockedCopy.contains(entry.getKey()) && !SectorCoord.ORIGIN.equals(entry.getKey())) {
                    mergedAreas.put(entry.getKey(), entry.getValue());
                }
            }
        }
        if (liveSectorAreas != null) {
            for (var entry : liveSectorAreas.entrySet()) {
                if (unlockedCopy.contains(entry.getKey()) && !SectorCoord.ORIGIN.equals(entry.getKey())
                        && entry.getValue() != null) {
                    mergedAreas.put(entry.getKey(), entry.getValue());
                }
            }
        }
        Map<SectorCoord, StellaSeedArea> areasCopy = Map.copyOf(mergedAreas);
        persistedOwners.put(ownerUserId, ownerName);
        persistedSeeds.put(ownerUserId, seed);
        persistedUnlocked.put(ownerUserId, unlockedCopy);
        persistedCleared.put(ownerUserId, clearedCopy);
        if (areasCopy.isEmpty()) persistedSectorAreas.remove(ownerUserId);
        else persistedSectorAreas.put(ownerUserId, areasCopy);
        lastDeletedSeeds.remove(ownerUserId);

        int[] landOffset = persistedLandOffsets.get(ownerUserId);
        long saveSeq = ownerSaveSequences.computeIfAbsent(ownerUserId, ignored -> new AtomicLong()).incrementAndGet();
        String updatedAt = Instant.now().toString();

        // ディスク I/O を仮想スレッドへ逃がし、攻略・解放時の tick 停止を防ぐ。
        try {
            saver.execute(() -> {
                Object saveLock = ownerSaveLocks.computeIfAbsent(ownerUserId, ignored -> new Object());
                synchronized (saveLock) {
                    if (currentGenerationLookup.applyAsLong(ownerUserId) != expectedGen) return;
                    Long written = lastWrittenSaveSeq.get(ownerUserId);
                    if (written != null && saveSeq < written) return;
                    try {
                        Files.createDirectories(userDataFolder);
                        JsonObject meta = new JsonObject();
                        meta.addProperty("ownerUserId", ownerUserId.toString());
                        meta.addProperty("ownerName", ownerName);
                        meta.addProperty("seed", seed);
                        if (landOffset != null) {
                            meta.addProperty("offsetChunkX", landOffset[0]);
                            meta.addProperty("offsetChunkZ", landOffset[1]);
                        }
                        JsonArray unlockedArr = new JsonArray();
                        for (SectorCoord s : unlockedCopy) unlockedArr.add(s.serialize());
                        meta.add("unlockedSectors", unlockedArr);
                        JsonArray clearedArr = new JsonArray();
                        for (SectorCoord s : clearedCopy) clearedArr.add(s.serialize());
                        meta.add("clearedSectors", clearedArr);
                        if (!areasCopy.isEmpty()) {
                            JsonObject areasObj = new JsonObject();
                            for (SectorCoord s : unlockedCopy) {
                                StellaSeedArea area = areasCopy.get(s);
                                if (area != null) areasObj.addProperty(s.serialize(), area.id());
                            }
                            meta.add("sectorAreas", areasObj);
                        }
                        meta.addProperty("updatedAt", updatedAt);
                        Path target = userMetaFile(ownerUserId);
                        Path tmp = userDataFolder.resolve(ownerUserId + ".json.tmp");
                        Files.writeString(tmp, meta.toString() + "\n", StandardCharsets.UTF_8);
                        try {
                            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                        } catch (AtomicMoveNotSupportedException fallback) {
                            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                        }
                        lastWrittenSaveSeq.put(ownerUserId, saveSeq);
                    } catch (IOException failure) {
                        ServerExceptions.report("StellaSeedWorlds#savePersistedOwner:" + ownerUserId, failure);
                    }
                }
            });
        } catch (RejectedExecutionException stopped) {
            if (!closed) {
                ServerExceptions.report("StellaSeedWorlds#savePersistedOwner:" + ownerUserId, stopped);
            }
        }
    }

    void close() {
        closed = true;
        saver.shutdown();
        try {
            saver.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static Set<SectorCoord> parseSectorArray(JsonElement element) {
        Set<SectorCoord> set = new LinkedHashSet<>();
        if (element == null || !element.isJsonArray()) return set;
        for (JsonElement item : element.getAsJsonArray()) {
            if (!item.isJsonPrimitive()) continue;
            SectorCoord parsed = SectorCoord.parse(item.getAsString());
            if (parsed != null) set.add(parsed);
        }
        return set;
    }

    private static Map<SectorCoord, StellaSeedArea> parseSectorAreaMap(JsonElement element) {
        Map<SectorCoord, StellaSeedArea> map = new HashMap<>();
        if (element == null || !element.isJsonObject()) return map;
        for (var entry : element.getAsJsonObject().entrySet()) {
            if (!entry.getValue().isJsonPrimitive()) continue;
            SectorCoord coord = SectorCoord.parse(entry.getKey());
            StellaSeedArea area = StellaSeedArea.fromId(entry.getValue().getAsString());
            if (coord != null && !SectorCoord.ORIGIN.equals(coord) && area != null) {
                map.put(coord, area);
            }
        }
        return map;
    }

    private static void deleteDirectoryQuietly(Path dir, UUID ownerUserId) {
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException failure) {
                    ServerExceptions.report("StellaSeedWorlds#deleteDir:" + ownerUserId, failure);
                }
            });
        } catch (IOException failure) {
            ServerExceptions.report("StellaSeedWorlds#deleteDir:" + ownerUserId, failure);
        }
    }
}
