package io.github.maaasu.astralRecord.feature.world.service;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.world.model.WorldMasterData;
import io.github.maaasu.astralRecord.feature.world.model.WorldSpawnLocation;
import io.github.maaasu.astralRecord.feature.world.model.WorldType;
import io.github.maaasu.astralRecord.feature.world.repository.WorldRepository;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil;
import io.github.maaasu.astralRecord.shared.display.OverheadDisplayService;
import io.github.maaasu.astralRecord.shared.teleport.PlayerTeleportService;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.WorldCreator;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * WorldMasterData と system/_temp の一時ワールド定義をロードし、Plugin 内で保持するサービスです。
 */
public class WorldService {
    private static final String DEFAULT_BOSS_FIELD_DISPLAY_NAME = "ボスフィールド";
    private static final String TEMP_WORLD_DISPLAY_PREFIX = "[temp]";
    private static final Path PLUGIN_WORLDS_PATH = Path.of("plugins", "AstralRecord", "worlds");

    private static final long TELEPORT_PREPARE_DELAY_TICKS = 2L;
    private static final long TELEPORT_RESUME_DELAY_TICKS = 10L;
    private static final long DAYLIGHT_SYNC_INTERVAL_TICKS = 20L;
    private static final long DAYLIGHT_SYNC_TOLERANCE_TICKS = 1L;
    private static final long TICKS_PER_DAY = 24_000L;
    private static final Title.Times WORLD_CHANGE_TITLE_TIMES =
            Title.Times.times(Duration.ofMillis(150L), Duration.ofMillis(1800L), Duration.ofMillis(250L));

    private final WorldRepository repository;
    private final Supplier<File> worldContainerSupplier;
    private final Supplier<Collection<org.bukkit.World>> bukkitWorldsSupplier;
    private final Supplier<File> tempWorldRootSupplier;
    private final @Nullable Path pluginWorldsRoot;
    private volatile Map<String, WorldMasterData> loadedWorlds = Map.of();
    private final Map<String, org.bukkit.World> resolvedBukkitWorldsById = new LinkedHashMap<>();
    private final Map<String, Location> loadedSpawnLocationsById = new LinkedHashMap<>();
    private final Map<UUID, String> worldIdByBukkitWorldId = new LinkedHashMap<>();
    private final Map<UUID, RuntimeWorldRegistration> runtimeWorldByBukkitWorldId = new LinkedHashMap<>();
    private final Map<String, RuntimeWorldRegistration> pendingWorldByName = new LinkedHashMap<>();
    private final Set<UUID> advancingDaylightWorlds = new LinkedHashSet<>();
    private BukkitTask daylightCycleTask;
    private long daylightClockTicks;
    private org.bukkit.World daylightClockWorld;
    private long lastDaylightClockGameTime;
    private org.bukkit.World daylightTimeUpdate;

    /**
     * WorldService を初期化します。
     *
     * @param repository WorldMasterData リポジトリ
     */
    public WorldService(@NotNull WorldRepository repository) {
        this(repository, Bukkit::getWorldContainer, Bukkit::getWorlds, WorldService::defaultTempWorldRoot,
                defaultPluginDataFolder());
    }

    WorldService(
            @NotNull WorldRepository repository,
            @NotNull Supplier<File> worldContainerSupplier
    ) {
        this(repository, worldContainerSupplier, List::of, () -> null);
    }

    WorldService(
            @NotNull WorldRepository repository,
            @NotNull Supplier<File> worldContainerSupplier,
            @NotNull Supplier<Collection<org.bukkit.World>> bukkitWorldsSupplier
    ) {
        this(repository, worldContainerSupplier, bukkitWorldsSupplier, () -> null);
    }

    WorldService(
            @NotNull WorldRepository repository,
            @NotNull Supplier<File> worldContainerSupplier,
            @NotNull Supplier<Collection<org.bukkit.World>> bukkitWorldsSupplier,
            @NotNull Supplier<File> tempWorldRootSupplier
    ) {
        this(repository, worldContainerSupplier, bukkitWorldsSupplier, tempWorldRootSupplier, null);
    }

    /**
     * Bukkit のワールドコンテナと、プラグインに配置された地形を別々の保存先から解決します。
     * @param repository ワールドマスターの取得元
     * @param worldContainerSupplier Bukkit のワールドコンテナ
     * @param bukkitWorldsSupplier 読み込み済みワールドの取得元
     * @param tempWorldRootSupplier 一時ワールドの格納先
     * @param pluginDataFolder プラグインのデータディレクトリ。省略時は従来の探索先を使います。
     */
    WorldService(
            @NotNull WorldRepository repository,
            @NotNull Supplier<File> worldContainerSupplier,
            @NotNull Supplier<Collection<org.bukkit.World>> bukkitWorldsSupplier,
            @NotNull Supplier<File> tempWorldRootSupplier,
            @Nullable File pluginDataFolder
    ) {
        this.repository = repository;
        this.worldContainerSupplier = worldContainerSupplier;
        this.bukkitWorldsSupplier = bukkitWorldsSupplier;
        this.tempWorldRootSupplier = tempWorldRootSupplier;
        this.pluginWorldsRoot = pluginDataFolder == null ? null
                : pluginDataFolder.toPath().toAbsolutePath().normalize().resolve("worlds");
    }

    /**
     * WorldMasterData を API から全件ロードし、system/_temp の一時ワールドも検出して、
     * autoLoad が有効なワールドを Bukkit ワールドとして読み込みます。
     *
     * @return WorldMasterData のロード件数
     */
    public synchronized int loadAll() {
        DefinitionSnapshot snapshot = loadDefinitionSnapshot();
        replaceDefinitionSnapshot(snapshot);
        activateDefinitionSnapshot(snapshot);
        return loadedWorlds.size();
    }

    /**
     * WorldMasterData を API から取得し、system/_temp の一時ワールドを加えた公開前のスナップショットを作成します。
     *
     * @return 検証済み WorldMasterData スナップショット
     */
    public @NotNull DefinitionSnapshot loadDefinitionSnapshot() {
        List<WorldMasterData> worlds = new ArrayList<>(repository.findAll());
        Set<String> occupiedWorldIds = worlds.stream()
                .map(WorldMasterData::id)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        discoverTempWorlds(occupiedWorldIds).forEach(worlds::add);
        worlds = worlds.stream()
                .sorted(Comparator.comparing(WorldMasterData::id))
                .toList();
        validateOverworldTeleportGuiSlots(worlds);

        Map<String, WorldMasterData> worldsById = new LinkedHashMap<>();
        for (WorldMasterData world : worlds) {
            worldsById.put(world.id(), world);
        }
        return new DefinitionSnapshot(
                worlds,
                Collections.unmodifiableMap(new LinkedHashMap<>(worldsById))
        );
    }

    /**
     * 準備済み WorldMasterData を参照交換で公開します。
     * Bukkit API を操作しないため、公開後のワールド読込は {@link #activateDefinitionSnapshot(DefinitionSnapshot)}
     * で実行してください。
     *
     * @param snapshot WorldMasterData スナップショット
     */
    public synchronized void replaceDefinitionSnapshot(@NotNull DefinitionSnapshot snapshot) {
        Map<String, Location> retainedSpawns = new LinkedHashMap<>();
        loadedSpawnLocationsById.forEach((worldId, location) -> {
            WorldMasterData previous = loadedWorlds.get(worldId);
            WorldMasterData next = snapshot.worldsById().get(worldId);
            if (previous != null && next != null
                    && normalizeWorldPath(previous.baseWorldPath()).equals(normalizeWorldPath(next.baseWorldPath()))) {
                // 同じ実ワールドの定義再公開では、activation までの間も初期スポーンを使用できる。
                // TEMP の保存済み spawn は再解決まで保持し、通常 world は新しいマスター座標へ更新する。
                var spawn = next.spawnLocation();
                retainedSpawns.put(worldId, isTemporaryWorld(next) ? location.clone()
                        : new Location(location.getWorld(), spawn.x(), spawn.y(), spawn.z(), spawn.yaw(), spawn.pitch()));
            }
        });
        loadedWorlds = snapshot.worldsById();
        clearWorldResolutionCaches();
        loadedSpawnLocationsById.clear();
        loadedSpawnLocationsById.putAll(retainedSpawns);
        Logger.log(LogId.I_5750, loadedWorlds.size());
    }

    /**
     * 公開済み定義に従って autoLoad 対象の Bukkit ワールドを読み込みます。
     * 個別ワールドの失敗はログへ記録し、他の定義公開を巻き戻しません。
     * Bukkit API を操作するためメインスレッドから呼び出してください。
     *
     * @param snapshot 公開済み WorldMasterData スナップショット
     */
    public synchronized void activateDefinitionSnapshot(@NotNull DefinitionSnapshot snapshot) {
        loadRegisteredBukkitWorlds(snapshot.worlds());
        tickDaylightCycle();
    }

    private void validateOverworldTeleportGuiSlots(@NotNull List<WorldMasterData> worlds) {
        Map<Integer, String> worldIdBySlot = new LinkedHashMap<>();
        for (WorldMasterData world : worlds) {
            if (world.worldType() != WorldType.OVERWORLD || world.overworldTeleportGui() == null) {
                continue;
            }
            Integer slot = world.overworldTeleportGui().slot();
            if (slot == null) {
                continue;
            }
            if (!world.overworldTeleportGui().hasValidSlot()) {
                Logger.log(LogId.W_5755, world.id(), slot);
                continue;
            }

            String keptWorldId = worldIdBySlot.putIfAbsent(slot, world.id());
            if (keptWorldId != null) {
                Logger.log(LogId.W_5754, slot, keptWorldId, world.id());
            }
        }
    }

    /**
     * filebase YAML を MasterDataDB に同期してから WorldMasterData を再ロードします。
     *
     * @return ロード件数
     */
    public synchronized int reloadFromYaml() {
        repository.seedMasterData();
        return loadAll();
    }

    /**
     * ロード済み WorldMasterData 一覧を返します。一時ワールドの合成定義も含みます。
     *
     * @return WorldMasterData 一覧
     */
    @NotNull
    public synchronized Collection<WorldMasterData> getAll() {
        return List.copyOf(loadedWorlds.values());
    }

    /**
     * 通常のワールド移動で現在ワールド名を表示します。挑戦インスタンスへの移動では表示を省きます。
     *
     * @param player タイトル表示対象のプレイヤー
     */
    public void showWorldChangeTitle(@NotNull Player player) {
        org.bukkit.World destination = player.getWorld();
        if (isChallengeInstance(destination)) {
            return;
        }
        player.showTitle(Title.title(
                PlayerMsgResource.formatComponent(PlayerMsgId.P_5767.getId(), resolveDisplayName(destination)),
                PlayerMsgResource.getComponent(PlayerMsgId.P_5768.getId()),
                WORLD_CHANGE_TITLE_TIMES
        ));
    }

    /**
     * 指定 ID の WorldMasterData を返します。
     *
     * @param worldId WorldMasterData ID
     * @return WorldMasterData。未ロード時は {@code null}
     */
    @Nullable
    public synchronized WorldMasterData getById(@NotNull String worldId) {
        return loadedWorlds.get(worldId);
    }

    /**
     * コマンド入力からワールド定義を解決します。
     * 一時ワールドは予測変換に表示する {@code [temp]ワールド名} と、タグのない実ワールド名の両方を受け付けます。
     *
     * @param worldName コマンドへ入力されたワールド名またはワールド ID
     * @return 対応する定義。未解決の場合は {@code null}
     */
    @Nullable
    public synchronized WorldMasterData getByCommandName(@NotNull String worldName) {
        String normalized = worldName.trim();
        WorldMasterData temporaryByTaggedName = loadedWorlds.values().stream()
                .filter(this::isTemporaryWorld)
                .filter(world -> commandWorldName(world).equals(normalized))
                .findFirst()
                .orElse(null);
        if (temporaryByTaggedName != null) {
            return temporaryByTaggedName;
        }

        WorldMasterData direct = loadedWorlds.get(normalized);
        if (direct != null) {
            return direct;
        }

        return loadedWorlds.values().stream()
                .filter(this::isTemporaryWorld)
                .filter(world -> temporaryWorldName(world).equals(normalized))
                .findFirst()
                .orElse(null);
    }

    /**
     * {@code /world tp} と {@code /wtp} が表示するワールド名一覧を返します。
     *
     * @return コマンド入力として使用できるワールド名一覧
     */
    @NotNull
    public synchronized List<String> getCommandWorldNames() {
        return loadedWorlds.values().stream()
                .map(this::commandWorldName)
                .distinct()
                .toList();
    }

    /**
     * 配置に保存された Bukkit ワールド名に対応する基底ワールドを、ロードせずに解決します。
     * @param worldName 配置が保存したワールド名。パス形式にも対応
     * @return 同じフォルダ候補を持つ定義が一意の場合はその定義。未解決または重複時は null
     */
    public synchronized @Nullable WorldMasterData findByBaseWorldName(@NotNull String worldName) {
        String normalizedName = normalizeWorldPath(worldName);
        if (normalizedName.isBlank()) return null;
        List<File> placementFolders = resolveWorldFolderCandidates(normalizedName);
        WorldMasterData match = null;
        for (WorldMasterData data : loadedWorlds.values()) {
            if (isTemporaryWorld(data) || data.baseWorldPath().isBlank()) continue;
            List<File> baseFolders = resolveWorldFolderCandidates(normalizeWorldPath(data.baseWorldPath()));
            boolean sameFolder = baseFolders.stream().anyMatch(base ->
                placementFolders.stream().anyMatch(placement -> sameNormalizedPath(base, placement)));
            if (!sameFolder) continue;
            if (match != null) return null;
            match = data;
        }
        return match;
    }

    /**
     * 定義に対応する Bukkit ロード済みワールドを解決します。
     *
     * @param data WorldMasterData
     * @return ロード済みワールド。未ロード時は {@code null}
     */
    @Nullable
    public synchronized org.bukkit.World resolveLoadedWorld(@NotNull WorldMasterData data) {
        List<File> expectedWorldFolders = resolveWorldFolderCandidates(
                normalizeWorldPath(data.baseWorldPath())
        );
        org.bukkit.World cached = resolvedBukkitWorldsById.get(data.id());
        if (cached != null) {
            org.bukkit.World stillLoaded = Bukkit.getWorld(cached.getUID());
            if (stillLoaded != null && matchesWorldDefinition(stillLoaded, data, expectedWorldFolders)) {
                cacheResolvedWorld(data, stillLoaded);
                return stillLoaded;
            }
            resolvedBukkitWorldsById.remove(data.id());
            loadedSpawnLocationsById.remove(data.id());
            worldIdByBukkitWorldId.remove(cached.getUID());
        }

        for (org.bukkit.World world : bukkitWorldsSupplier.get()) {
            if (matchesWorldDefinition(world, data, expectedWorldFolders)) {
                cacheResolvedWorld(data, world);
                return world;
            }
        }

        // Bukkit の名前解決は、実フォルダ一致を確認できる場合だけ互換経路として使う。
        // 論理 ID やフォルダ名と同名の自動生成ワールドを管理ワールドへ誤結合しない。
        for (String candidate : baseWorldNameCandidates(data)) {
            org.bukkit.World world = Bukkit.getWorld(candidate);
            if (world != null && matchesWorldDefinition(world, data, expectedWorldFolders)) {
                cacheResolvedWorld(data, world);
                return world;
            }
        }
        return null;
    }

    /**
     * 定義に対応する Bukkit ワールドを解決し、未ロードであれば baseWorldPath からロードします。
     *
     * @param data WorldMasterData
     * @return ロード済みまたはロードできたワールド。ワールドフォルダが存在しない場合は {@code null}
     */
    @Nullable
    public synchronized org.bukkit.World resolveOrLoadWorld(@NotNull WorldMasterData data) {
        org.bukkit.World loaded = resolveLoadedWorld(data);
        if (loaded != null) {
            return loaded;
        }
        return loadBukkitWorld(data);
    }

    /**
     * Bukkit ワールドから対応する WorldMasterData を解決します。
     *
     * @param world Bukkit ワールド
     * @return 対応する WorldMasterData。未登録時は {@code null}
     */
    @Nullable
    public synchronized WorldMasterData findByBukkitWorld(@NotNull org.bukkit.World world) {
        RuntimeWorldRegistration runtimeRegistration = runtimeWorldByBukkitWorldId.get(world.getUID());
        String worldId = worldIdByBukkitWorldId.get(world.getUID());
        if (worldId == null && runtimeRegistration != null) {
            worldId = runtimeRegistration.worldId();
        }
        if (worldId == null) {
            RuntimeWorldRegistration pendingRegistration = pendingWorldByName.get(
                    normalizeWorldPath(world.getName())
            );
            worldId = pendingRegistration == null ? null : pendingRegistration.worldId();
        }

        WorldMasterData worldData = worldId == null ? null : loadedWorlds.get(worldId);
        if (worldData != null) {
            return worldData;
        }
        worldIdByBukkitWorldId.remove(world.getUID());
        if (runtimeRegistration == null) {
            runtimeWorldByBukkitWorldId.remove(world.getUID());
        }
        return null;
    }

    /**
     * Bukkit ワールドに対応するワールド種別を返します。
     * 一時ワールドのマスタが再読込中に欠落している場合は、実行時登録の種別を使用します。
     *
     * @param world Bukkit ワールド
     * @return 対応するワールド種別。管理対象外の場合は {@code null}
     */
    @Nullable
    public synchronized WorldType resolveWorldType(@NotNull org.bukkit.World world) {
        WorldMasterData worldData = findByBukkitWorld(world);
        if (worldData != null) {
            return worldData.worldType();
        }
        RuntimeWorldRegistration registration = runtimeWorldByBukkitWorldId.get(world.getUID());
        if (registration == null) {
            registration = pendingWorldByName.get(normalizeWorldPath(world.getName()));
        }
        return registration == null ? null : registration.worldType();
    }

    /**
     * @param world 判定する移動先ワールド
     * @return ダンジョンまたはボス挑戦用に作成され、UUIDで実行時登録されたワールドなら true
     */
    public synchronized boolean isChallengeInstance(@NotNull org.bukkit.World world) {
        RuntimeWorldRegistration registration = runtimeWorldByBukkitWorldId.get(world.getUID());
        return registration != null
                && (registration.worldType() == WorldType.DUNGEON || registration.worldType() == WorldType.BOSS_FIELD);
    }

    /**
     * ワールドがサーバー共通の昼夜サイクルを使用するかを返します。
     *
     * @param world 判定対象の Bukkit ワールド
     * @return サイクル設定が有効で、時刻が可変の通常ディメンションの場合は true
     */
    public synchronized boolean isDaylightCycleEnabled(@NotNull org.bukkit.World world) {
        WorldMasterData data = findByBukkitWorld(world);
        return data != null && data.daylightCycleEnabled()
                && hasVariableOverworldTime(world);
    }

    /**
     * 昼夜判定と表示を、ワールドの実際の空の時刻に揃えます。メインスレッドから呼び出してください。
     *
     * @param world 時刻を取得する Bukkit ワールド
     * @return ワールドの時刻（0～23999 tick）
     */
    public long resolveWorldTime(@NotNull org.bukkit.World world) {
        return world.getTime();
    }

    /**
     * 外部からロードされた共通時計の対象をマスターに対応付けます。
     * 同じ実フォルダの固定時刻定義の場合は、保存済みの時刻進行ルールだけを戻します。
     *
     * @param world ロードイベントで受け取った Bukkit ワールド
     */
    public synchronized void registerLoadedDaylightCycleWorld(@NotNull org.bukkit.World world) {
        if (!hasVariableOverworldTime(world) || findByBukkitWorld(world) != null) {
            return;
        }
        boolean fixedTimeDefinition = false;
        for (WorldMasterData data : loadedWorlds.values()) {
            if (isTemporaryWorld(data) || !matchesWorldDefinition(world, data, resolveWorldFolderCandidates(
                    normalizeWorldPath(data.baseWorldPath())))) {
                continue;
            }
            if (data.daylightCycleEnabled()) {
                cacheResolvedWorld(data, world);
                return;
            }
            fixedTimeDefinition = true;
        }
        if (fixedTimeDefinition) {
            setDaylightAdvancement(world, false);
        }
    }

    /**
     * Paper の通常の時刻進行を使い、一定間隔でサーバー共通時計とのずれだけを補正します。
     * メインスレッドから呼び出してください。
     *
     * @param plugin 同期タスクを登録するプラグイン
     */
    public synchronized void startDaylightCycle(@NotNull Plugin plugin) {
        if (daylightCycleTask == null) {
            currentDaylightClockTicks(bukkitWorldsSupplier.get());
            daylightCycleTask = plugin.getServer().getScheduler().runTaskTimer(
                    plugin, this::tickDaylightCycle, DAYLIGHT_SYNC_INTERVAL_TICKS, DAYLIGHT_SYNC_INTERVAL_TICKS);
        }
    }

    /** 共通時計の同期をメインスレッドで停止し、対象ワールドを保存前に固定時刻へ戻します。 */
    public synchronized void stopDaylightCycle() {
        if (daylightCycleTask != null) {
            daylightCycleTask.cancel();
            daylightCycleTask = null;
        }
        for (org.bukkit.World world : bukkitWorldsSupplier.get()) {
            releaseDaylightWorld(world);
        }
        advancingDaylightWorlds.clear();
        daylightClockWorld = null;
    }

    /**
     * ワールドを共通時計から切り離します。基準ワールドの場合はアンロードまでの経過を確定します。
     *
     * @param world 保存前にアンロードする Bukkit ワールド
     */
    public synchronized void releaseDaylightWorld(@NotNull org.bukkit.World world) {
        if (daylightClockWorld == world) {
            advanceDaylightClock(world);
            daylightClockWorld = null;
        }
        stopAdvancingDaylightWorld(world);
    }

    /**
     * プラグインが有効にした時刻進行を固定に戻します。
     *
     * @param world 共通時計の対象から外れた Bukkit ワールド
     */
    private void stopAdvancingDaylightWorld(@NotNull org.bukkit.World world) {
        if (advancingDaylightWorlds.remove(world.getUID())) {
            setDaylightAdvancement(world, false);
        }
    }

    /**
     * ロード済みワールドの時刻を設定します。共通時計の対象なら、ほかの対象ワールドにも即時反映します。
     * メインスレッドから呼び出してください。
     *
     * @param world 時刻を設定する Bukkit ワールド
     * @param ticks 日の出を 0 としたゲーム内時刻（0～23999 tick）
     * @throws IllegalArgumentException 時刻が範囲外、またはディメンションの時刻が固定の場合
     */
    public synchronized void setWorldTime(@NotNull org.bukkit.World world, long ticks) {
        if (ticks < 0 || ticks >= TICKS_PER_DAY || world.isFixedTime()) {
            throw new IllegalArgumentException("Invalid time or fixed-time world");
        }
        if (!isDaylightCycleEnabled(world)) {
            world.setTime(ticks);
            return;
        }

        Collection<org.bukkit.World> loadedWorlds = bukkitWorldsSupplier.get();
        long currentTime = currentDaylightClockTicks(loadedWorlds);
        daylightClockTicks = currentTime + Math.floorMod(ticks - currentTime, TICKS_PER_DAY);
        for (org.bukkit.World loadedWorld : loadedWorlds) {
            synchronizeDaylightWorld(loadedWorld, daylightClockTicks, 0L);
        }
    }

    /**
     * サイクル対象で時計の同期以外の時刻スキップを拒否するかを返します。
     *
     * @param world 時刻スキップが発生した Bukkit ワールド
     * @return 外部操作によるスキップを拒否する場合は true
     */
    public synchronized boolean shouldBlockDaylightTimeSkip(@NotNull org.bukkit.World world) {
        return world != daylightTimeUpdate && isDaylightCycleEnabled(world);
    }

    /** ロード済みワールドの昼夜進行設定と、共通時計からのずれを確認します。 */
    synchronized void tickDaylightCycle() {
        Collection<org.bukkit.World> loadedWorlds = bukkitWorldsSupplier.get();
        long currentTime = currentDaylightClockTicks(loadedWorlds);
        for (org.bukkit.World world : loadedWorlds) {
            synchronizeDaylightWorld(world, currentTime, DAYLIGHT_SYNC_TOLERANCE_TICKS);
        }
    }

    /**
     * 最初にロードされたワールドの実際の経過を共通時計へ加えます。時刻進行が休止中なら変化しません。
     *
     * @param loadedWorlds 現在ロード済みのワールド（ロード順）
     * @return 共通時計の累積ティック
     */
    private long currentDaylightClockTicks(@NotNull Collection<org.bukkit.World> loadedWorlds) {
        if (daylightClockWorld != null && loadedWorlds.contains(daylightClockWorld)) {
            advanceDaylightClock(daylightClockWorld);
        } else {
            daylightClockWorld = loadedWorlds.stream().findFirst().orElse(null);
            if (daylightClockWorld != null) {
                lastDaylightClockGameTime = daylightClockWorld.getGameTime();
            }
        }
        return daylightClockTicks;
    }

    /**
     * 基準ワールドが前回の取得から進んだティックを、昼夜設定と独立に記録します。
     *
     * @param clockWorld 現在の基準ワールド
     */
    private void advanceDaylightClock(@NotNull org.bukkit.World clockWorld) {
        long gameTime = clockWorld.getGameTime();
        daylightClockTicks += Math.max(0L, gameTime - lastDaylightClockGameTime);
        lastDaylightClockGameTime = gameTime;
    }

    /**
     * ワールドが昼夜を変更できる通常のディメンションかを判定します。
     *
     * @param world 判定対象の Bukkit ワールド
     * @return 時刻が可変の通常ディメンションなら true
     */
    private boolean hasVariableOverworldTime(@NotNull org.bukkit.World world) {
        return world.getEnvironment() == org.bukkit.World.Environment.NORMAL && !world.isFixedTime();
    }

    /**
     * 新規ワールドは即時同期し、進行中のワールドには指定の許容差を適用します。
     *
     * @param world 同期対象の Bukkit ワールド
     * @param currentTime 共通時計の時刻
     * @param tolerance Bukkit の同期タスクとワールド tick の実行順の違いで生じる許容差
     */
    private void synchronizeDaylightWorld(@NotNull org.bukkit.World world, long currentTime, long tolerance) {
        if (!isDaylightCycleEnabled(world)) {
            stopAdvancingDaylightWorld(world);
            return;
        }
        setDaylightAdvancement(world, true);
        if (advancingDaylightWorlds.add(world.getUID())) {
            tolerance = 0L;
        }

        long worldTime = world.getFullTime();
        if (worldTime >= currentTime - tolerance && worldTime <= currentTime + tolerance) {
            return;
        }
        org.bukkit.World previousUpdate = daylightTimeUpdate;
        daylightTimeUpdate = world;
        try {
            world.setFullTime(currentTime);
        } finally {
            daylightTimeUpdate = previousUpdate;
        }
    }

    /**
     * ワールドの時刻進行ルールが変わる場合にだけ、Paper に設定を書き込みます。
     *
     * @param world 変更対象の Bukkit ワールド
     * @param advancing Paper が時刻を進める場合は true
     */
    void setDaylightAdvancement(@NotNull org.bukkit.World world, boolean advancing) {
        if (!Boolean.valueOf(advancing).equals(world.getGameRuleValue(GameRules.ADVANCE_TIME))) {
            world.setGameRule(GameRules.ADVANCE_TIME, advancing);
        }
    }

    /**
     * 管理ワールドのロード予定名を登録します。
     * {@link Bukkit#createWorld(WorldCreator)} 中にワールドイベントが発生しても、
     * ファイル探索を行わず対応するマスタを解決できるようにします。
     *
     * @param worldName Bukkit へ渡す一時ワールド名
     * @param worldData 対応する WorldMasterData
     * @throws IllegalStateException 同名ワールドのロード準備が既に進行中の場合
     */
    public synchronized void prepareWorldLoad(
            @NotNull String worldName,
            @NotNull WorldMasterData worldData
    ) {
        String normalizedName = normalizeWorldPath(worldName);
        RuntimeWorldRegistration registration = RuntimeWorldRegistration.from(worldData);
        RuntimeWorldRegistration existingRegistration = pendingWorldByName.putIfAbsent(
                normalizedName,
                registration
        );
        if (existingRegistration != null) {
            throw new IllegalStateException("World load is already pending: " + normalizedName);
        }
    }

    /**
     * ロードに成功した一時生成ワールドを UUID で登録します。
     *
     * @param world 一時生成された Bukkit ワールド
     * @param worldData 対応する WorldMasterData
     */
    public synchronized void registerRuntimeWorld(
            @NotNull org.bukkit.World world,
            @NotNull WorldMasterData worldData
    ) {
        RuntimeWorldRegistration registration = RuntimeWorldRegistration.from(worldData);
        runtimeWorldByBukkitWorldId.put(world.getUID(), registration);
        removePendingWorldRegistration(world.getName(), registration.worldId());
    }

    /**
     * 一時生成ワールドのロード予定名を解除します。
     *
     * @param worldName Bukkit へ渡した一時ワールド名
     * @param worldData 対応する WorldMasterData
     */
    public synchronized void cancelWorldLoad(
            @NotNull String worldName,
            @NotNull WorldMasterData worldData
    ) {
        removePendingWorldRegistration(worldName, worldData.id());
    }

    /**
     * 一時生成ワールドの UUID 登録と残存するロード予定名を解除します。
     *
     * @param world 破棄する一時生成ワールド
     */
    public synchronized void unregisterRuntimeWorld(@NotNull org.bukkit.World world) {
        RuntimeWorldRegistration registration = runtimeWorldByBukkitWorldId.remove(world.getUID());
        if (registration != null) {
            removePendingWorldRegistration(world.getName(), registration.worldId());
        }
    }

    private void removePendingWorldRegistration(@NotNull String worldName, @NotNull String worldId) {
        String normalizedName = normalizeWorldPath(worldName);
        RuntimeWorldRegistration registration = pendingWorldByName.get(normalizedName);
        if (registration != null && registration.worldId().equals(worldId)) {
            pendingWorldByName.remove(normalizedName);
        }
    }

    private void cacheResolvedWorld(@NotNull WorldMasterData data, @NotNull org.bukkit.World world) {
        resolvedBukkitWorldsById.put(data.id(), world);
        worldIdByBukkitWorldId.put(world.getUID(), data.id());
        Location spawnLocation = resolveSpawnLocation(data, world);
        if (spawnLocation != null) {
            loadedSpawnLocationsById.put(data.id(), spawnLocation.clone());
        } else {
            loadedSpawnLocationsById.remove(data.id());
        }
    }

    private void clearWorldResolutionCaches() {
        resolvedBukkitWorldsById.clear();
        worldIdByBukkitWorldId.clear();
    }

    /**
     * メインスレッドで解決済みのスポーン地点のコピーを返します。
     * ワールド検索・読込・Bukkit のワールド状態へのアクセスを行わず、非同期イベントから利用できます。
     * 定義再公開では同じ実ワールドの最新座標を保持し、削除・パス変更・アンロードで失効します。
     *
     * @param worldId WorldMasterData ID
     * @return 解決済みのスポーン地点のコピー。未解決・失効時は {@code null}
     */
    @Nullable
    public synchronized Location getLoadedSpawnLocationSnapshot(@NotNull String worldId) {
        Location location = loadedSpawnLocationsById.get(worldId);
        return location == null ? null : location.clone();
    }

    /**
     * アンロードされるワールドの非同期スポーン地点を失効させます。
     * メインスレッドの、取消されていない WorldUnloadEvent から呼び出してください。
     *
     * @param world アンロード対象ワールド
     */
    public synchronized void invalidateSpawnLocationSnapshots(@NotNull org.bukkit.World world) {
        loadedSpawnLocationsById.values().removeIf(location -> location.getWorld() == world);
    }

    /**
     * WorldMasterData のスポーン地点を Bukkit Location に変換します。
     * TEMP の場合は、対応する Bukkit world の保存済み spawn 地点を返します。
     *
     * @param data WorldMasterData
     * @return スポーン地点。ワールド未ロード時は {@code null}
     */
    @Nullable
    public Location resolveSpawnLocation(@NotNull WorldMasterData data) {
        org.bukkit.World world = resolveLoadedWorld(data);
        if (world == null) {
            return null;
        }

        return resolveSpawnLocation(data, world);
    }

    /**
     * WorldMasterData のスポーン地点を Bukkit Location に変換します。
     * TEMP の場合は、対応する Bukkit world の保存済み spawn 地点を返します。
     * 対応する Bukkit ワールドが未ロードの場合は、baseWorldPath からオンデマンドでロードします。
     *
     * @param data WorldMasterData
     * @return スポーン地点。ワールドをロードできない場合は {@code null}
     */
    @Nullable
    public Location resolveOrLoadSpawnLocation(@NotNull WorldMasterData data) {
        org.bukkit.World world = resolveOrLoadWorld(data);
        if (world == null) {
            return null;
        }

        return resolveSpawnLocation(data, world);
    }

    /**
     * WorldMasterData のスポーン地点へプレイヤーを移動します。
     *
     * @param player 移動対象プレイヤー
     * @param data 移動先 WorldMasterData
     * @return 移動に成功した場合は {@code true}
     */
    public boolean teleportToSpawn(@NotNull org.bukkit.entity.Player player, @NotNull WorldMasterData data) {
        Location spawnLocation = resolveOrLoadSpawnLocation(data);
        return teleportToSpawnLocation(player, spawnLocation);
    }

    /**
     * 指定した Bukkit ワールド内の WorldMasterData スポーン地点へプレイヤーを移動します。
     * TEMP の場合は、指定ワールドの保存済み spawn 地点へ移動します。
     * 同一マスターから複数の runtime world が存在する場合でも、指定ワールドを転送先として使用します。
     *
     * @param player 移動対象プレイヤー
     * @param data 移動先 WorldMasterData
     * @param targetWorld 通常ワールドではマスタースポーン座標、TEMPでは保存済みspawn地点を適用する Bukkit ワールド
     * @return 移動に成功した場合は {@code true}
     */
    public boolean teleportToSpawnInWorld(
            @NotNull org.bukkit.entity.Player player,
            @NotNull WorldMasterData data,
            @NotNull org.bukkit.World targetWorld
    ) {
        Location spawnLocation = resolveSpawnLocation(data, targetWorld);
        return teleportToSpawnLocation(player, spawnLocation);
    }

    @NotNull
    private Location resolveSpawnLocation(
            @NotNull WorldMasterData data,
            @NotNull org.bukkit.World world
    ) {
        if (isTemporaryWorld(data)) {
            return world.getSpawnLocation();
        }

        var spawn = data.spawnLocation();
        return new Location(world, spawn.x(), spawn.y(), spawn.z(), spawn.yaw(), spawn.pitch());
    }

    private boolean teleportToSpawnLocation(
            @NotNull org.bukkit.entity.Player player,
            @Nullable Location spawnLocation
    ) {
        if (spawnLocation == null || spawnLocation.getWorld() == null) {
            return false;
        }

        logPlayerTransportState(player);
        OverheadDisplayService overheadDisplayService = suspendOverheadDisplay(player);
        try {
            detachTextDisplayPassengers(player);
            // 異世界移動前に対象チャンクを明示ロードして teleport() の失敗を減らす
            spawnLocation.getChunk().load();
            return PlayerTeleportService.teleport(player, spawnLocation);
        } finally {
            resumeOverheadDisplay(overheadDisplayService, player);
        }
    }

    /**
     * WorldMasterData のスポーン地点へプレイヤーを非同期で移動します。
     *
     * @param player 移動対象プレイヤー
     * @param data 移動先 WorldMasterData
     * @return 移動結果を返す Future
     */
    @NotNull
    public CompletableFuture<Boolean> teleportToSpawnAsync(
            @NotNull org.bukkit.entity.Player player,
            @NotNull WorldMasterData data
    ) {
        return teleportToSpawnAsync(player, data, null);
    }

    @NotNull
    public CompletableFuture<Boolean> teleportToSpawnAsync(
            @NotNull org.bukkit.entity.Player player,
            @NotNull WorldMasterData data,
            @Nullable Runnable onSuccess
    ) {
        return teleportToSpawnAsync(player, data, onSuccess, () -> true);
    }

    /**
     * WorldMasterData のスポーン地点へ非同期で移動し、実転送直前に条件を再検証します。
     *
     * @param player 移動対象プレイヤー
     * @param data 移動先 WorldMasterData
     * @param onSuccess 転送成功後に実行する処理。不要な場合は {@code null}
     * @param beforeTeleport 実転送直前にメインスレッドで評価する条件
     * @return 移動結果を返す Future
     */
    @NotNull
    public CompletableFuture<Boolean> teleportToSpawnAsync(
            @NotNull org.bukkit.entity.Player player,
            @NotNull WorldMasterData data,
            @Nullable Runnable onSuccess,
            @NotNull BooleanSupplier beforeTeleport
    ) {
        Location spawnLocation = resolveOrLoadSpawnLocation(data);
        if (spawnLocation == null || spawnLocation.getWorld() == null) {
            return CompletableFuture.completedFuture(false);
        }

        logPlayerTransportState(player);
        org.bukkit.World world = spawnLocation.getWorld();
        int chunkX = spawnLocation.getBlockX() >> 4;
        int chunkZ = spawnLocation.getBlockZ() >> 4;
        Logger.log(LogId.I_5753, data.id(), world.getName(), chunkX, chunkZ);
        return teleportPlayerAsync(player, spawnLocation, onSuccess, beforeTeleport);
    }

    /**
     * 指定 Location へプレイヤーを非同期転送します。
     * 転送先チャンクが準備済みなら重複先読みを省略し、未準備の場合だけ緊急先読みを行います。
     * Bukkit API のスレッド制約に従い、メインスレッドから呼び出すことを前提とします。
     *
     * @param player 転送対象プレイヤー
     * @param targetLocation 転送先
     * @param onSuccess 転送成功後に実行する処理。不要な場合は {@code null}
     * @return 転送結果を返す Future
     */
    @NotNull
    public CompletableFuture<Boolean> teleportPlayerAsync(
            @NotNull org.bukkit.entity.Player player,
            @NotNull Location targetLocation,
            @Nullable Runnable onSuccess
    ) {
        return teleportPlayerAsync(player, targetLocation, onSuccess, () -> true);
    }

    /**
     * 指定 Location へプレイヤーを非同期転送し、チャンク準備完了後の実転送直前に条件を再検証します。
     * 条件が失効している場合は転送せず {@code false} を返します。
     *
     * @param player 転送対象プレイヤー
     * @param targetLocation 転送先
     * @param onSuccess 転送成功後に実行する処理。不要な場合は {@code null}
     * @param beforeTeleport 実転送直前にメインスレッドで評価する条件
     * @return 転送結果を返す Future
     */
    @NotNull
    public CompletableFuture<Boolean> teleportPlayerAsync(
            @NotNull org.bukkit.entity.Player player,
            @NotNull Location targetLocation,
            @Nullable Runnable onSuccess,
            @NotNull BooleanSupplier beforeTeleport
    ) {
        return teleportPlayerAsync(player, targetLocation, onSuccess, beforeTeleport, false);
    }

    /**
     * 明示された行き先のyaw/pitchを適用し、チャンク準備と頭上表示の退避を経て転送します。
     * サーバーレコードの指定入場方向・保存した帰還方向の復元に使用します。
     * @param player 転送対象
     * @param targetLocation 指定方向を含む転送先
     * @param onSuccess 成功後処理
     * @param beforeTeleport 実転送直前の有効性検証
     * @return 非同期転送結果
     */
    public CompletableFuture<Boolean> teleportPlayerWithTargetDirectionAsync(
            @NotNull org.bukkit.entity.Player player,
            @NotNull Location targetLocation,
            @Nullable Runnable onSuccess,
            @NotNull BooleanSupplier beforeTeleport
    ) {
        return teleportPlayerAsync(player, targetLocation, onSuccess, beforeTeleport, true);
    }

    /**
     * 転送先チャンクの準備後に条件を検証し、方向の適用方式を選んで転送します。
     * @param player 対象
     * @param targetLocation 転送先
     * @param onSuccess 成功後処理
     * @param beforeTeleport 有効性条件
     * @param targetDirection 行き先の明示方向を適用するか
     * @return 転送結果
     */
    private CompletableFuture<Boolean> teleportPlayerAsync(
            @NotNull org.bukkit.entity.Player player,
            @NotNull Location targetLocation,
            @Nullable Runnable onSuccess,
            @NotNull BooleanSupplier beforeTeleport,
            boolean targetDirection
    ) {
        if (targetLocation.getWorld() == null) {
            return CompletableFuture.completedFuture(false);
        }

        AstralRecord plugin = AstralRecord.getInstance();
        if (plugin == null) {
            return CompletableFuture.completedFuture(false);
        }

        OverheadDisplayService overheadDisplayService = suspendOverheadDisplay(player);
        detachTextDisplayPassengers(player);

        org.bukkit.World targetWorld = targetLocation.getWorld();
        int chunkX = targetLocation.getBlockX() >> 4;
        int chunkZ = targetLocation.getBlockZ() >> 4;
        CompletableFuture<?> chunkPreparation = targetWorld.isChunkLoaded(chunkX, chunkZ)
                ? CompletableFuture.completedFuture(null)
                : targetWorld.getChunkAtAsyncUrgently(targetLocation, true);

        CompletableFuture<Boolean> result = new CompletableFuture<>();
        chunkPreparation.whenComplete((chunk, chunkThrowable) -> {
            if (chunkThrowable != null) {
                scheduleOverheadResume(plugin, overheadDisplayService, player);
                result.complete(false);
                return;
            }

            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                boolean allowed;
                try {
                    allowed = beforeTeleport.getAsBoolean();
                } catch (RuntimeException failure) {
                    allowed = false;
                }
                if (!player.isOnline() || !allowed) {
                    scheduleOverheadResume(plugin, overheadDisplayService, player);
                    result.complete(false);
                    return;
                }

                detachTextDisplayPassengers(player);
                CompletableFuture<Boolean> teleport = targetDirection
                        ? PlayerTeleportService.teleportAsyncWithTargetDirection(player, targetLocation)
                        : PlayerTeleportService.teleportAsync(player, targetLocation);
                teleport.whenComplete((success, teleportThrowable) ->
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            boolean teleported = teleportThrowable == null && Boolean.TRUE.equals(success);
                            if (teleported && onSuccess != null) {
                                onSuccess.run();
                            }
                            scheduleOverheadResume(plugin, overheadDisplayService, player);
                            result.complete(teleported);
                        })
                );
            }, TELEPORT_PREPARE_DELAY_TICKS);
        });
        return result;
    }

    @Nullable
    private OverheadDisplayService suspendOverheadDisplay(@NotNull org.bukkit.entity.Player player) {
        AstralRecord plugin = AstralRecord.getInstance();
        if (plugin == null) {
            return null;
        }

        OverheadDisplayService overheadDisplayService = plugin.getOverheadDisplayService();
        if (overheadDisplayService != null) {
            overheadDisplayService.suspendPlayerDisplay(player.getUniqueId());
        }
        return overheadDisplayService;
    }

    private void resumeOverheadDisplay(
            @Nullable OverheadDisplayService overheadDisplayService,
            @NotNull org.bukkit.entity.Player player
    ) {
        if (overheadDisplayService != null) {
            overheadDisplayService.resumePlayerDisplay(player.getUniqueId());
        }
    }

    private void scheduleOverheadResume(
            @NotNull AstralRecord plugin,
            @Nullable OverheadDisplayService overheadDisplayService,
            @NotNull org.bukkit.entity.Player player
    ) {
        Bukkit.getScheduler().runTaskLater(
                plugin,
                () -> resumeOverheadDisplay(overheadDisplayService, player),
                TELEPORT_RESUME_DELAY_TICKS
        );
    }

    private void detachTextDisplayPassengers(@NotNull org.bukkit.entity.Player player) {
        for (Entity passenger : new ArrayList<>(player.getPassengers())) {
            if (passenger instanceof TextDisplay) {
                player.removePassenger(passenger);
            }
        }
    }

    private void logPlayerTransportState(@NotNull org.bukkit.entity.Player player) {
        String vehicle = player.getVehicle() == null ? "-" : player.getVehicle().getType().name();
        String passengers = player.getPassengers().isEmpty()
                ? "-"
                : player.getPassengers().stream()
                .map(entity -> entity.getType().name())
                .collect(Collectors.joining(","));
        Logger.log(LogId.I_5754, player.getName(), vehicle, passengers);
    }

    /**
     * Bukkit ワールドのプレイヤー向け表示名を解決します。
     * マスタ未解決時は実行時登録、最後に Bukkit ワールド名を使用します。
     *
     * @param world 表示名を解決する Bukkit ワールド
     * @return カラーコードを正規化したワールド表示名
     */
    @NotNull
    public synchronized String resolveDisplayName(@NotNull org.bukkit.World world) {
        WorldMasterData worldData = findByBukkitWorld(world);
        if (worldData != null && !worldData.displayName().isBlank()) {
            return ColorCodeUtil.toLegacyText(worldData.displayName(), worldData.id());
        }

        RuntimeWorldRegistration registration = runtimeWorldByBukkitWorldId.get(world.getUID());
        if (registration == null) {
            registration = pendingWorldByName.get(normalizeWorldPath(world.getName()));
        }
        if (registration != null) {
            if (!registration.displayName().isBlank()) {
                return ColorCodeUtil.toLegacyText(registration.displayName(), registration.worldId());
            }
            if (registration.worldType() == WorldType.BOSS_FIELD) {
                return DEFAULT_BOSS_FIELD_DISPLAY_NAME;
            }
        }
        return world.getName();
    }

    /**
     * 自動ロード対象を読み込み、既に開いているサイクル対象のワールドにも設定を適用します。
     *
     * @param worlds 公開済みのワールドマスター
     */
    private void loadRegisteredBukkitWorlds(@NotNull Collection<WorldMasterData> worlds) {
        int loadedCount = 0;
        for (WorldMasterData world : worlds) {
            try {
                if (!world.autoLoad()) {
                    org.bukkit.World loaded = resolveLoadedWorld(world);
                    if (loaded != null && !isTemporaryWorld(world) && hasVariableOverworldTime(loaded)) {
                        if (world.daylightCycleEnabled()) {
                            applyRpgGameRules(loaded);
                        } else {
                            setDaylightAdvancement(loaded, false);
                            advancingDaylightWorlds.remove(loaded.getUID());
                        }
                    }
                    continue;
                }
                org.bukkit.World loaded = loadBukkitWorld(world);
                if (loaded != null) {
                    loadedCount++;
                }
            } catch (RuntimeException e) {
                Logger.log(LogId.E_5753, e, world.id());
            }
        }
        Logger.log(LogId.I_5751, loadedCount, worlds.size());
    }

    @Nullable
    private org.bukkit.World loadBukkitWorld(@NotNull WorldMasterData data) {
        org.bukkit.World existing = resolveLoadedWorld(data);
        if (existing != null) {
            Logger.log(LogId.D_5751, data.id(), existing.getName());
            if (!isTemporaryWorld(data)) {
                applyRpgGameRules(existing);
            }
            return existing;
        }

        String worldName = normalizeWorldPath(data.baseWorldPath());
        if (worldName.isBlank()) {
            Logger.log(LogId.W_5752, data.id(), data.baseWorldPath());
            return null;
        }

        File worldFolder = resolveExistingWorldFolder(worldName);
        if (worldFolder == null) {
            Logger.log(LogId.W_5752, data.id(), worldName);
            return null;
        }

        boolean pendingRegistered = false;
        try {
            prepareWorldLoad(worldName, data);
            pendingRegistered = true;
            org.bukkit.World created = Bukkit.createWorld(new WorldCreator(worldName));
            if (created == null) {
                Logger.log(LogId.W_5752, data.id(), worldName);
                return null;
            }
            cacheResolvedWorld(data, created);
            if (!isTemporaryWorld(data)) {
                applyRpgGameRules(created);
            }
            Logger.log(LogId.D_5751, data.id(), created.getName());
            return created;
        } catch (RuntimeException e) {
            Logger.log(LogId.E_5753, e, data.id() + " path=" + worldName);
            return null;
        } finally {
            if (pendingRegistered) {
                cancelWorldLoad(worldName, data);
            }
        }
    }

    @NotNull
    private Set<String> baseWorldNameCandidates(@NotNull WorldMasterData data) {
        Set<String> candidates = new LinkedHashSet<>();
        var normalizedPath = normalizeWorldPath(data.baseWorldPath());
        addCandidate(candidates, normalizedPath);
        addCandidate(candidates, new File(normalizedPath).getName());
        return candidates;
    }

    private static void addCandidate(@NotNull Set<String> candidates, @Nullable String candidate) {
        if (candidate != null && !candidate.isBlank()) {
            candidates.add(candidate);
        }
    }

    private boolean matchesWorldDefinition(
            @NotNull org.bukkit.World world,
            @NotNull WorldMasterData data,
            @NotNull List<File> expectedWorldFolders
    ) {
        if (!expectedWorldFolders.isEmpty()
                && expectedWorldFolders.stream()
                .anyMatch(candidate -> sameNormalizedPath(world.getWorldFolder(), candidate))) {
            return true;
        }

        // 旧定義の単純なワールド名は Bukkit の world container 直下を意味する。
        // ディレクトリを含む設定では、同名だけの互換解決を許可しない。
        String normalizedPath = normalizeWorldPath(data.baseWorldPath());
        return !normalizedPath.contains("/")
                && baseWorldNameCandidates(data).contains(world.getName());
    }

    @NotNull
    private static String normalizeWorldPath(@NotNull String path) {
        return path.trim()
                .replace('\\', '/')
                .replaceAll("/{2,}", "/")
                .replaceFirst("^\\./", "");
    }

    @NotNull
    private List<File> resolveWorldFolderCandidates(@NotNull String worldName) {
        Set<File> candidates = new LinkedHashSet<>();
        File folder = new File(worldName);
        if (folder.isAbsolute()) {
            candidates.add(folder);
            return List.copyOf(candidates);
        }

        Path logical = folder.toPath().normalize();
        if (pluginWorldsRoot != null && logical.startsWith(PLUGIN_WORLDS_PATH)
                && !logical.equals(PLUGIN_WORLDS_PATH)) {
            // WorldCreator の論理名を保ち、プラグインの実データフォルダで登録ワールドを照合する。
            candidates.add(pluginWorldsRoot.resolve(PLUGIN_WORLDS_PATH.relativize(logical)).toFile());
        }
        for (File searchRoot : worldSearchRoots()) {
            candidates.add(new File(searchRoot, worldName));
        }

        File worldContainer = worldContainerSupplier.get();
        String normalizedContainer = normalizeWorldPath(worldContainer.getPath());
        String normalizedName = normalizeWorldPath(worldName);
        if (!normalizedContainer.isBlank()
                && normalizedName.startsWith(normalizedContainer + "/")) {
            String relativeName = normalizedName.substring(normalizedContainer.length() + 1);
            candidates.add(new File(worldContainer, relativeName));
        }

        String containerLeaf = worldContainer.getName();
        if (!containerLeaf.isBlank() && normalizedName.startsWith(containerLeaf + "/")) {
            String relativeName = normalizedName.substring(containerLeaf.length() + 1);
            candidates.add(new File(worldContainer, relativeName));
        }

        return List.copyOf(candidates);
    }

    @NotNull
    private List<File> worldSearchRoots() {
        Set<File> roots = new LinkedHashSet<>();
        File worldContainer = worldContainerSupplier.get();
        roots.add(worldContainer);
        roots.add(new File(worldContainer, "worlds"));

        for (org.bukkit.World loadedWorld : bukkitWorldsSupplier.get()) {
            File cursor = loadedWorld.getWorldFolder();
            int depth = 0;
            while (cursor != null && depth < 4) {
                File parent = cursor.getParentFile();
                if (parent == null) {
                    break;
                }
                roots.add(parent);
                cursor = parent;
                depth++;
            }
        }
        return List.copyOf(roots);
    }

    @Nullable
    private File resolveExistingWorldFolder(@NotNull String worldName) {
        for (File candidate : resolveWorldFolderCandidates(worldName)) {
            if (new File(candidate, "level.dat").isFile()) {
                return candidate;
            }
        }
        return null;
    }

    private List<WorldMasterData> discoverTempWorlds(@NotNull Set<String> occupiedWorldIds) {
        File root;
        try {
            root = tempWorldRootSupplier.get();
        } catch (RuntimeException ignored) {
            return List.of();
        }
        if (root == null || !root.isDirectory()) {
            return List.of();
        }

        File[] children;
        try {
            children = root.listFiles(file -> file.isDirectory() && new File(file, "level.dat").isFile());
        } catch (SecurityException ignored) {
            return List.of();
        }
        if (children == null) {
            return List.of();
        }

        List<WorldMasterData> worlds = new ArrayList<>();
        Arrays.sort(children, Comparator.comparing(File::getName));
        for (File child : children) {
            WorldMasterData world = createTempWorldData(child, occupiedWorldIds);
            if (world != null) {
                worlds.add(world);
            }
        }
        return worlds;
    }

    @Nullable
    private WorldMasterData createTempWorldData(
            @NotNull File worldFolder,
            @NotNull Set<String> occupiedWorldIds
    ) {
        String worldName = worldFolder.getName().trim();
        if (worldName.isBlank()) {
            return null;
        }

        String id = TEMP_WORLD_DISPLAY_PREFIX + worldName;
        int suffix = 2;
        while (!occupiedWorldIds.add(id)) {
            id = TEMP_WORLD_DISPLAY_PREFIX + worldName + "#" + suffix++;
        }

        return new WorldMasterData(
                1,
                id,
                TEMP_WORLD_DISPLAY_PREFIX + worldName,
                WorldType.TEMP,
                worldPath(worldFolder),
                "",
                true,
                false,
                0,
                false,
                false,
                false,
                false,
                WorldSpawnLocation.defaultLocation(),
                "",
                null,
                null,
                null,
                null
        );
    }

    @NotNull
    private String worldPath(@NotNull File worldFolder) {
        Path absoluteFolder = worldFolder.toPath().toAbsolutePath().normalize();
        if (pluginWorldsRoot != null && absoluteFolder.startsWith(pluginWorldsRoot)) {
            Path relative = pluginWorldsRoot.relativize(absoluteFolder);
            return normalizeWorldPath(PLUGIN_WORLDS_PATH.resolve(relative).toString());
        }
        Path container = worldContainerSupplier.get().toPath().toAbsolutePath().normalize();
        if (absoluteFolder.startsWith(container)) {
            return normalizeWorldPath(container.relativize(absoluteFolder).toString());
        }
        return normalizeWorldPath(absoluteFolder.toString());
    }

    private boolean isTemporaryWorld(@NotNull WorldMasterData world) {
        return world.worldType() == WorldType.TEMP;
    }

    @NotNull
    private String commandWorldName(@NotNull WorldMasterData world) {
        if (isTemporaryWorld(world)) {
            return world.displayName();
        }
        return world.id();
    }

    @NotNull
    private String temporaryWorldName(@NotNull WorldMasterData world) {
        String displayName = world.displayName();
        if (displayName.startsWith(TEMP_WORLD_DISPLAY_PREFIX)) {
            return displayName.substring(TEMP_WORLD_DISPLAY_PREFIX.length());
        }
        return new File(normalizeWorldPath(world.baseWorldPath())).getName();
    }

    @Nullable
    private static File defaultTempWorldRoot() {
        File dataFolder = defaultPluginDataFolder();
        return dataFolder == null ? null : new File(dataFolder, "worlds/system/_temp");
    }

    /** @return 稼働中のプラグインのデータディレクトリ。初期化前は {@code null} */
    @Nullable
    private static File defaultPluginDataFolder() {
        AstralRecord plugin = AstralRecord.getInstance();
        return plugin == null ? null : plugin.getDataFolder();
    }

    /**
     * ファイルシステムへアクセスせず、絶対正規化パスとして一致するかを返します。
     *
     * @param left 比較元
     * @param right 比較先
     * @return 字句的に同じ絶対パスの場合は {@code true}
     */
    private static boolean sameNormalizedPath(@NotNull File left, @NotNull File right) {
        return left.toPath().toAbsolutePath().normalize()
                .equals(right.toPath().toAbsolutePath().normalize());
    }

    /** 公開前に構築・検証した WorldMasterData スナップショットです。 */
    public record DefinitionSnapshot(
            @NotNull List<WorldMasterData> worlds,
            @NotNull Map<String, WorldMasterData> worldsById
    ) {
    }

    private record RuntimeWorldRegistration(
            @NotNull String worldId,
            @NotNull String displayName,
            @NotNull WorldType worldType
    ) {
        private static @NotNull RuntimeWorldRegistration from(@NotNull WorldMasterData worldData) {
            return new RuntimeWorldRegistration(
                    worldData.id(),
                    worldData.displayName(),
                    worldData.worldType()
            );
        }
    }

    /**
     * RPG ワールドへ標準のゲームルールを適用し、昼夜サイクルが有効なら時刻を同期します。
     *
     * @param world 適用対象の Bukkit ワールド
     */
    public synchronized void applyRpgGameRules(@NotNull org.bukkit.World world) {
        world.setGameRule(GameRules.SPAWN_MOBS, false);
        world.setGameRule(GameRules.SPAWN_MONSTERS, false);
        world.setGameRule(GameRules.SPAWN_PATROLS, false);
        world.setGameRule(GameRules.SPAWN_WANDERING_TRADERS, false);
        world.setGameRule(GameRules.SPAWN_WARDENS, false);
        world.setGameRule(GameRules.RAIDS, false);
        world.setGameRule(GameRules.SPAWN_PHANTOMS, false);
        world.setGameRule(GameRules.MOB_GRIEFING, false);
        world.setGameRule(GameRules.MOB_DROPS, false);
        world.setGameRule(GameRules.ENTITY_DROPS, false);
        world.setGameRule(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, 0);
        if (isDaylightCycleEnabled(world)) {
            synchronizeDaylightWorld(world, currentDaylightClockTicks(bukkitWorldsSupplier.get()),
                    DAYLIGHT_SYNC_TOLERANCE_TICKS);
        } else {
            advancingDaylightWorlds.remove(world.getUID());
            setDaylightAdvancement(world, false);
        }
        world.setGameRule(GameRules.ADVANCE_WEATHER, false);
        world.setGameRule(GameRules.KEEP_INVENTORY, true);
        world.setGameRule(GameRules.IMMEDIATE_RESPAWN, true);
        world.setGameRule(GameRules.NATURAL_HEALTH_REGENERATION, false);
        world.setGameRule(GameRules.SHOW_ADVANCEMENT_MESSAGES, false);
        world.setGameRule(GameRules.SEND_COMMAND_FEEDBACK, false);
    }
}
