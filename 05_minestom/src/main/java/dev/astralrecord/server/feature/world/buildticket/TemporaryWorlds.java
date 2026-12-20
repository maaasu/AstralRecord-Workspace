package dev.astralrecord.server.feature.world.buildticket;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.world.AnvilCompatibility;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.feature.world.admin.WorldDefinition;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.BinaryTagIO;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.LightingChunk;
import net.minestom.server.instance.Weather;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.Material;
import net.minestom.server.registry.RegistryKey;
import net.minestom.server.world.DimensionType;

/**
 * Minestom Dev 環境専用のテンポラリワールド管理。
 * マスターデータ非管理の仮ワールドを `<worldsRoot>/temp/<worldId>/` に永続化し、
 * 動的作成・複製・削除・起動時ロードを担う。
 */
public final class TemporaryWorlds {
    private static final System.Logger LOGGER = System.getLogger(TemporaryWorlds.class.getName());
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String META_FILE_NAME = "astral-temp-world.json";
    private static final Pattern SAFE_WORLD_ID = Pattern.compile("^[a-z0-9][a-z0-9_-]{1,47}$");

    public record TempWorldMeta(
            String worldId,
            String displayName,
            String description,
            String generatorType,
            String dimension,
            long seed,
            String flatPreset,
            String flatLayers,
            String sourceWorldId,
            boolean daylightCycle,
            int fixedTime,
            String weather,
            double spawnX,
            double spawnY,
            double spawnZ,
            String createdAtUtc) {

        public Pos spawn() {
            return new Pos(spawnX, spawnY, spawnZ);
        }

        public String iconMaterialName() {
            if ("THE_NETHER".equalsIgnoreCase(dimension)) return "netherrack";
            if ("THE_END".equalsIgnoreCase(dimension)) return "end_stone";
            return switch ((generatorType == null ? "" : generatorType).toUpperCase(Locale.ROOT)) {
                case "VOID" -> "barrier";
                case "NOISE" -> "oak_sapling";
                case "CLONE" -> "structure_block";
                default -> "clock";
            };
        }

        public WorldDefinition toWorldDefinition() {
            Material icon = Material.fromKey(iconMaterialName());
            if (icon == null) icon = Material.CLOCK;
            String desc = (description == null || description.isBlank())
                    ? ("テンポラリワールド (" + generatorType + " / " + dimension + ")")
                    : description;
            return new WorldDefinition(
                    worldId,
                    displayName == null || displayName.isBlank() ? worldId : displayName,
                    WorldDefinition.Category.TEMP,
                    "worlds/temp/" + worldId,
                    "worlds/temp/" + worldId,
                    true,
                    false,
                    100,
                    true,
                    true,
                    false,
                    daylightCycle,
                    spawn(),
                    desc,
                    icon);
        }
    }

    public record CreateSpec(
            String worldId,
            String displayName,
            String description,
            String generatorType,
            String dimension,
            Long seed,
            String flatPreset,
            String flatLayers,
            String sourceWorldId,
            boolean daylightCycle,
            Integer fixedTime,
            String weather,
            Double spawnX,
            Double spawnY,
            Double spawnZ) {}

    private final Worlds worlds;
    private final Path tempRoot;
    private final boolean enabled;
    private final Map<String, TempWorldMeta> metas = new ConcurrentHashMap<>();
    private final Object lifecycleLock = new Object();

    public TemporaryWorlds(Worlds worlds, boolean enabled) {
        this.worlds = worlds;
        this.tempRoot = worlds.worldsRoot().resolve("temp");
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public List<TempWorldMeta> listMetas() {
        return metas.values().stream()
                .sorted(Comparator.comparing(TempWorldMeta::worldId))
                .toList();
    }

    public TempWorldMeta findMeta(String worldId) {
        if (worldId == null) return null;
        return metas.get(worldId.toLowerCase(Locale.ROOT));
    }

    public List<WorldDefinition> definitions() {
        if (!enabled) return List.of();
        return listMetas().stream().map(TempWorldMeta::toWorldDefinition).toList();
    }

    public WorldDefinition findDefinition(String worldId) {
        TempWorldMeta meta = findMeta(worldId);
        return meta == null ? null : meta.toWorldDefinition();
    }

    /** 起動時に `<worldsRoot>/temp/` 配下の既存テンポラリワールドをすべて自動ロードする（Dev 専用）。 */
    public void loadAllFromDisk() {
        if (!enabled) return;
        if (!Files.isDirectory(tempRoot)) return;
        try (var stream = Files.list(tempRoot)) {
            List<Path> dirs = stream.filter(Files::isDirectory).sorted().toList();
            for (Path dir : dirs) {
                Path metaFile = dir.resolve(META_FILE_NAME);
                if (!Files.isRegularFile(metaFile)) continue;
                try {
                    TempWorldMeta meta = GSON.fromJson(Files.readString(metaFile, StandardCharsets.UTF_8), TempWorldMeta.class);
                    if (meta == null || meta.worldId() == null || !SAFE_WORLD_ID.matcher(meta.worldId()).matches()) continue;
                    if (!dir.getFileName().toString().equals(meta.worldId())) {
                        LOGGER.log(System.Logger.Level.WARNING,
                                "テンポラリワールドのフォルダ名と worldId が一致しないためスキップします: dir="
                                        + dir.getFileName() + ", worldId=" + meta.worldId());
                        continue;
                    }
                    if (worlds.contains(meta.worldId())) continue;
                    mountExisting(dir, meta);
                    LOGGER.log(System.Logger.Level.INFO,
                            "テンポラリワールドを読み込みました: " + meta.worldId() + " (" + meta.displayName() + ")");
                } catch (IOException | RuntimeException ex) {
                    ServerExceptions.report("TemporaryWorlds#loadAllFromDisk:" + dir.getFileName(), ex);
                }
            }
        } catch (IOException ex) {
            ServerExceptions.report("TemporaryWorlds#loadAllFromDisk", ex);
        }
    }

    /** 新規テンポラリワールドを作成して動的ロードする。 */
    public TempWorldMeta create(CreateSpec spec) throws IOException {
        if (!enabled) throw new IOException("テンポラリワールド機能は Dev 環境でのみ利用できます。");
        synchronized (lifecycleLock) {
            String id = normalizeId(spec.worldId(), spec.displayName());
            if (worlds.contains(id) || metas.containsKey(id)) {
                throw new IOException("ワールド ID '" + id + "' はすでに存在します。");
            }
            String displayName = (spec.displayName() == null || spec.displayName().isBlank()) ? id : spec.displayName().trim();
            String description = spec.description() == null ? "" : spec.description().trim();
            String generatorType = normalizeGenerator(spec.generatorType());
            String dimension = normalizeDimension(spec.dimension());
            long seed = spec.seed() != null ? spec.seed() : new Random().nextLong();
            String flatPreset = (spec.flatPreset() == null || spec.flatPreset().isBlank())
                    ? "CLASSIC" : spec.flatPreset().trim().toUpperCase(Locale.ROOT);
            String flatLayers = (spec.flatLayers() == null || spec.flatLayers().isBlank()) ? null : spec.flatLayers().trim();
            String sourceWorldId = (spec.sourceWorldId() == null || spec.sourceWorldId().isBlank())
                    ? null : spec.sourceWorldId().trim().toLowerCase(Locale.ROOT);
            int fixedTime = spec.fixedTime() == null ? 6000 : Math.max(0, Math.min(23999, spec.fixedTime()));
            String weather = normalizeWeather(spec.weather());

            Path folder = resolveWorldDir(id);
            if (Files.exists(folder)) {
                throw new IOException("ワールドフォルダがすでに存在します: " + id);
            }

            double defaultY = switch (generatorType) {
                case "VOID" -> 64.0;
                case "SUPERFLAT" -> TemporaryWorldGenerators.defaultSuperflatSurfaceY(dimension, flatPreset, flatLayers) + 1.0;
                case "NOISE" -> "THE_NETHER".equals(dimension) ? 68.0 : 88.0;
                default -> 64.0;
            };
            double sx = spec.spawnX() != null ? spec.spawnX() : 0.5;
            double sy = spec.spawnY() != null ? spec.spawnY() : defaultY;
            double sz = spec.spawnZ() != null ? spec.spawnZ() : 0.5;
            int dimMinY = TemporaryWorldGenerators.minY(dimension);
            int dimMaxY = TemporaryWorldGenerators.maxY(dimension);
            if (!"CLONE".equals(generatorType)) {
                sy = Math.max(dimMinY + 1.0, Math.min(dimMaxY - 2.0, sy));
            }

            if ("CLONE".equals(generatorType)) {
                if (sourceWorldId == null || !worlds.contains(sourceWorldId)) {
                    throw new IOException("複製元ワールドがロードされていません: " + sourceWorldId);
                }
                Path sourceFolder = worlds.folder(sourceWorldId);
                if (sourceFolder == null || !Files.isDirectory(sourceFolder)) {
                    throw new IOException("複製元ワールドのフォルダが見つかりません: " + sourceWorldId);
                }
                // 複製元ワールドのディメンション（ネザー/エンド等）を引き継ぎ、空チャンク化を防ぐ
                TempWorldMeta sourceMeta = metas.get(sourceWorldId);
                if (sourceMeta != null) {
                    dimension = normalizeDimension(sourceMeta.dimension());
                } else {
                    InstanceContainer srcInst = worlds.findInstance(sourceWorldId);
                    if (srcInst != null && srcInst.getDimensionType() != null) {
                        String dimKeyName = srcInst.getDimensionType().name().toUpperCase(Locale.ROOT);
                        if (dimKeyName.endsWith("THE_NETHER")) dimension = "THE_NETHER";
                        else if (dimKeyName.endsWith("THE_END")) dimension = "THE_END";
                        else dimension = "OVERWORLD";
                    }
                }
                Pos srcSpawn = worlds.spawn(sourceWorldId);
                if (spec.spawnX() == null) sx = srcSpawn.x();
                if (spec.spawnY() == null) sy = srcSpawn.y();
                if (spec.spawnZ() == null) sz = srcSpawn.z();

                flushWorldToDisk(sourceWorldId, false);
                copyDirectory(sourceFolder, folder);
            } else {
                Files.createDirectories(folder);
                writeMinimalLevelDat(folder, displayName);
            }

            TempWorldMeta meta = new TempWorldMeta(
                    id, displayName, description, generatorType, dimension, seed,
                    flatPreset, flatLayers, sourceWorldId, spec.daylightCycle(), fixedTime, weather,
                    sx, sy, sz, Instant.now().toString());
            writeMeta(folder, meta);

            try {
                mountNewOrCloned(folder, meta, !"CLONE".equals(generatorType));
                return meta;
            } catch (IOException | RuntimeException ex) {
                deleteDirectoryQuietly(folder);
                throw ex;
            }
        }
    }

    /** 既存のテンポラリワールドを複製して動的ロードする。 */
    public TempWorldMeta cloneWorld(String sourceWorldId, String newWorldId, String newDisplayName) throws IOException {
        if (!enabled) throw new IOException("テンポラリワールド機能は Dev 環境でのみ利用できます。");
        String sourceKey = sourceWorldId == null ? "" : sourceWorldId.trim().toLowerCase(Locale.ROOT);
        TempWorldMeta src = metas.get(sourceKey);
        if (src == null || !worlds.isTemporaryWorld(sourceKey)) {
            throw new IOException("複製元テンポラリワールドが見つかりません: " + sourceWorldId);
        }
        CreateSpec spec = new CreateSpec(
                newWorldId,
                (newDisplayName == null || newDisplayName.isBlank()) ? (src.displayName() + " (コピー)") : newDisplayName.trim(),
                src.description(),
                "CLONE",
                src.dimension(),
                src.seed(),
                src.flatPreset(),
                src.flatLayers(),
                sourceKey,
                src.daylightCycle(),
                src.fixedTime(),
                src.weather(),
                src.spawnX(),
                src.spawnY(),
                src.spawnZ());
        return create(spec);
    }

    /** 指定したテンポラリワールドを安全にアンロードし、ディスク上のフォルダを削除する。 */
    public boolean delete(String worldId) throws IOException {
        if (!enabled) throw new IOException("テンポラリワールド機能は Dev 環境でのみ利用できます。");
        synchronized (lifecycleLock) {
            String key = worldId == null ? "" : worldId.trim().toLowerCase(Locale.ROOT);
            if (!metas.containsKey(key) || !worlds.isTemporaryWorld(key)) {
                return false;
            }
            // 先に登録解除して新規テレポートによる入室を遮断する
            InstanceContainer removed = worlds.unregisterTemporaryWorld(key);
            metas.remove(key);
            if (removed != null) {
                evacuateAndUnregisterOnTick(removed);
            }
            Path folder = resolveWorldDir(key);
            deleteDirectory(folder);
            LOGGER.log(System.Logger.Level.INFO, "テンポラリワールドを削除しました: " + key);
            return true;
        }
    }

    /** サーバー停止時に全テンポラリワールドのチャンクと装飾エンティティを保存する。 */
    public void saveAll() {
        if (!enabled) return;
        for (String worldId : new ArrayList<>(metas.keySet())) {
            try {
                flushWorldToDisk(worldId, true);
            } catch (IOException | RuntimeException ex) {
                ServerExceptions.report("TemporaryWorlds#saveAll:" + worldId, ex);
            }
        }
    }

    private void evacuateAndUnregisterOnTick(InstanceContainer instance) throws IOException {
        CompletableFuture<Void> evacuated = new CompletableFuture<>();
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            List<Player> inside = new ArrayList<>(instance.getPlayers());
            if (inside.isEmpty()) {
                MinecraftServer.getInstanceManager().unregisterInstance(instance);
                evacuated.complete(null);
                return;
            }
            List<CompletableFuture<?>> moves = new ArrayList<>();
            for (Player player : inside) {
                if (!player.isOnline() || player.getInstance() != instance) continue;
                moves.add(worlds.travelAdmin(player, Worlds.FIRST_WORLD, worlds.spawn(Worlds.FIRST_WORLD), () -> true));
            }
            CompletableFuture.allOf(moves.toArray(new CompletableFuture[0]))
                    .whenComplete((ignored, err) -> MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                        if (!instance.getPlayers().isEmpty()) {
                            evacuated.completeExceptionally(new IOException("退避できないプレイヤーがワールド内に残っています。"));
                            return;
                        }
                        MinecraftServer.getInstanceManager().unregisterInstance(instance);
                        evacuated.complete(null);
                    }));
        });
        try {
            evacuated.get(12, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IOException("ワールドの安全なアンロードに失敗しました: " + ex.getMessage(), ex);
        }
    }

    private void flushWorldToDisk(String worldId, boolean onShutdown) throws IOException {
        InstanceContainer inst = worlds.findInstance(worldId);
        Path folder = worlds.folder(worldId);
        if (inst == null || folder == null) return;
        try {
            inst.saveChunksToStorage().orTimeout(15, TimeUnit.SECONDS).join();
        } catch (RuntimeException ex) {
            ServerExceptions.report("TemporaryWorlds#flushWorldToDisk:chunks:" + worldId, ex);
        }
        boolean isTemp = worlds.isTemporaryWorld(worldId);
        List<BinaryTag> snapshot;
        if (onShutdown) {
            snapshot = BuildDecorationEntities.collectWorldDecorations(inst, isTemp, null);
        } else {
            CompletableFuture<List<BinaryTag>> snapshotFuture = new CompletableFuture<>();
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                try {
                    snapshotFuture.complete(BuildDecorationEntities.collectWorldDecorations(inst, isTemp, null));
                } catch (RuntimeException ex) {
                    snapshotFuture.completeExceptionally(ex);
                }
            });
            try {
                snapshot = snapshotFuture.get(10, TimeUnit.SECONDS);
            } catch (Exception ex) {
                throw new IOException("装飾エンティティのスナップショット収集に失敗しました: " + ex.getMessage(), ex);
            }
        }
        BuildDecorationEntities.writeDecorationsFile(folder, snapshot);
    }

    private void mountExisting(Path folder, TempWorldMeta meta) throws IOException {
        mountNewOrCloned(folder, meta, false);
    }

    private void mountNewOrCloned(Path folder, TempWorldMeta meta, boolean initialGenerate) throws IOException {
        RegistryKey<DimensionType> dimKey = resolveDimensionKey(meta.dimension());
        Path regionDir = resolveRegionDir(folder, dimKey);
        if (Files.isDirectory(regionDir)) {
            AnvilCompatibility.prepare(regionDir);
        }
        AnvilLoader loader = createAnvilLoader(folder, dimKey);
        InstanceContainer instance = MinecraftServer.getInstanceManager().createInstanceContainer(dimKey, loader);
        instance.setChunkSupplier(LightingChunk::new);
        instance.setGenerator(TemporaryWorldGenerators.create(
                meta.generatorType(), meta.dimension(), meta.seed(), meta.flatPreset(), meta.flatLayers()));
        applyEnvironment(instance, meta);

        try {
            Pos spawn = meta.spawn();
            int spawnCx = spawn.chunkX();
            int spawnCz = spawn.chunkZ();
            int radius = initialGenerate ? 2 : 0;
            List<CompletableFuture<?>> loads = new ArrayList<>();
            for (int cx = spawnCx - radius; cx <= spawnCx + radius; cx++) {
                for (int cz = spawnCz - radius; cz <= spawnCz + radius; cz++) {
                    loads.add(instance.loadChunk(cx, cz));
                }
            }
            CompletableFuture.allOf(loads.toArray(new CompletableFuture[0])).orTimeout(20, TimeUnit.SECONDS).join();

            // Void ワールド初回作成時はスポーン直下に 3x3 の石足場を設置し落下を防ぐ
            if (initialGenerate && "VOID".equalsIgnoreCase(meta.generatorType())) {
                int bx = spawn.blockX();
                int dimMin = instance.getCachedDimensionType().minY();
                int by = Math.max(dimMin, Math.min(dimMin + instance.getCachedDimensionType().height() - 1, spawn.blockY() - 1));
                int bz = spawn.blockZ();
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        instance.setBlock(bx + dx, by, bz + dz, Block.SMOOTH_STONE);
                    }
                }
            }

            if (initialGenerate) {
                instance.saveChunksToStorage().orTimeout(20, TimeUnit.SECONDS).join();
            }

            BuildDecorationEntities.loadWorldDecorations(folder, instance);
            worlds.registerTemporaryWorld(meta.worldId(), folder, instance, spawn, meta.displayName(), meta.daylightCycle());
            metas.put(meta.worldId(), meta);
        } catch (RuntimeException ex) {
            MinecraftServer.getInstanceManager().unregisterInstance(instance);
            throw ex;
        }
    }

    private static void applyEnvironment(InstanceContainer instance, TempWorldMeta meta) {
        if (!instance.getCachedDimensionType().hasFixedTime() && instance.defaultClock() != null) {
            instance.setTime(meta.fixedTime());
            if (meta.daylightCycle()) {
                instance.defaultClock().resume();
            } else {
                instance.defaultClock().pause();
            }
            instance.refreshTime();
        }
        Weather w = switch (normalizeWeather(meta.weather())) {
            case "RAIN" -> Weather.RAIN;
            case "THUNDER" -> Weather.THUNDER;
            default -> Weather.CLEAR;
        };
        instance.setWeather(w);
    }

    @SuppressWarnings("removal")
    private static AnvilLoader createAnvilLoader(Path folder, RegistryKey<DimensionType> dimKey) {
        if (Files.isDirectory(folder.resolve("region")) && !Files.isDirectory(folder.resolve("dimensions"))) {
            return new AnvilLoader(folder);
        }
        return new AnvilLoader(folder, dimKey.key());
    }

    private static Path resolveRegionDir(Path folder, RegistryKey<DimensionType> dimKey) {
        Path dim = folder.resolve("dimensions").resolve(dimKey.key().namespace()).resolve(dimKey.key().value()).resolve("region");
        return Files.isDirectory(dim) ? dim : folder.resolve("region");
    }

    private static RegistryKey<DimensionType> resolveDimensionKey(String dimension) {
        return switch ((dimension == null ? "" : dimension).trim().toUpperCase(Locale.ROOT)) {
            case "THE_NETHER" -> DimensionType.THE_NETHER;
            case "THE_END" -> DimensionType.THE_END;
            default -> DimensionType.OVERWORLD;
        };
    }

    private Path resolveWorldDir(String id) throws IOException {
        if (!SAFE_WORLD_ID.matcher(id).matches()) {
            throw new IOException("不正なテンポラリワールド ID です: " + id);
        }
        Path resolved = tempRoot.resolve(id).normalize();
        if (!resolved.startsWith(tempRoot.normalize())) {
            throw new IOException("不正なワールドパスです: " + id);
        }
        return resolved;
    }

    private static String normalizeId(String rawId, String displayName) throws IOException {
        String base = (rawId == null || rawId.isBlank()) ? (displayName == null ? "" : displayName) : rawId;
        String slug = base.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]+", "_").replaceAll("^[_-]+|[_-]+$", "");
        if (slug.startsWith("temp_")) slug = slug.substring("temp_".length()).replaceAll("^[_-]+|[_-]+$", "");
        if (slug.isEmpty()) {
            slug = Long.toString(Math.abs(new Random().nextLong()), 36);
            if (slug.length() > 6) slug = slug.substring(0, 6);
        }
        if (slug.length() > 40) slug = slug.substring(0, 40).replaceAll("[_-]+$", "");
        String id = "temp_" + slug;
        if (!SAFE_WORLD_ID.matcher(id).matches()) {
            throw new IOException("ワールド ID は英小文字・数字・アンダースコア・ハイフンのみ使用できます。");
        }
        return id;
    }

    private static String normalizeGenerator(String generatorType) {
        if (generatorType == null) return "SUPERFLAT";
        return switch (generatorType.trim().toUpperCase(Locale.ROOT)) {
            case "VOID", "SUPERFLAT", "NOISE", "CLONE" -> generatorType.trim().toUpperCase(Locale.ROOT);
            default -> "SUPERFLAT";
        };
    }

    private static String normalizeDimension(String dimension) {
        if (dimension == null) return "OVERWORLD";
        return switch (dimension.trim().toUpperCase(Locale.ROOT)) {
            case "OVERWORLD", "THE_NETHER", "THE_END" -> dimension.trim().toUpperCase(Locale.ROOT);
            default -> "OVERWORLD";
        };
    }

    private static String normalizeWeather(String weather) {
        if (weather == null) return "CLEAR";
        return switch (weather.trim().toUpperCase(Locale.ROOT)) {
            case "CLEAR", "RAIN", "THUNDER" -> weather.trim().toUpperCase(Locale.ROOT);
            default -> "CLEAR";
        };
    }

    private static void writeMeta(Path folder, TempWorldMeta meta) throws IOException {
        Files.createDirectories(folder);
        Path tmp = Files.createTempFile(folder, META_FILE_NAME + ".", ".tmp");
        Path dst = folder.resolve(META_FILE_NAME);
        try {
            Files.writeString(tmp, GSON.toJson(meta), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmp, dst, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static void writeMinimalLevelDat(Path folder, String levelName) throws IOException {
        CompoundBinaryTag data = CompoundBinaryTag.builder()
                .putString("LevelName", levelName)
                .putInt("DataVersion", SpongeSchematicCodec.DATA_VERSION_26_3)
                .putInt("version", 19133)
                .build();
        CompoundBinaryTag root = CompoundBinaryTag.builder().put("Data", data).build();
        BinaryTagIO.writer().write(root, folder.resolve("level.dat"), BinaryTagIO.Compression.GZIP);
    }

    private static void copyDirectory(Path src, Path dst) throws IOException {
        Files.walkFileTree(src, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Files.createDirectories(dst.resolve(src.relativize(dir)));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                String name = file.getFileName().toString();
                if ("session.lock".equals(name) || name.endsWith(".tmp")) return FileVisitResult.CONTINUE;
                Files.copy(file, dst.resolve(src.relativize(file)), StandardCopyOption.REPLACE_EXISTING);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void deleteDirectory(Path root) throws IOException {
        if (!Files.exists(root)) return;
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.deleteIfExists(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                Files.deleteIfExists(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void deleteDirectoryQuietly(Path root) {
        try {
            deleteDirectory(root);
        } catch (IOException ex) {
            ServerExceptions.report("TemporaryWorlds#deleteDirectoryQuietly", ex);
        }
    }
}
