package io.github.maaasu.astralRecord.feature.spawner.service;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.playersetting.model.PlayerSettingChangeRequest;
import io.github.maaasu.astralRecord.feature.playersetting.model.PlayerSettingKey;
import io.github.maaasu.astralRecord.feature.mob.model.MobInstance;
import io.github.maaasu.astralRecord.feature.mob.model.MobState;
import io.github.maaasu.astralRecord.feature.mob.model.MobTemplate;
import io.github.maaasu.astralRecord.feature.mob.service.MobService;
import io.github.maaasu.astralRecord.feature.account.model.AccountMode;
import io.github.maaasu.astralRecord.feature.spawner.model.MobSpawnerDefinition;
import io.github.maaasu.astralRecord.feature.spawner.model.MobSpawnerEntry;
import io.github.maaasu.astralRecord.feature.spawner.model.MobSpawnerLocation;
import io.github.maaasu.astralRecord.feature.spawner.model.MobSpawnerTimeWindow;
import io.github.maaasu.astralRecord.feature.spawner.repository.MobSpawnerDefinitionRepository;
import io.github.maaasu.astralRecord.feature.spawner.repository.MobSpawnerLocationRepository;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.network.NetworkAuthorityRegistry;
import io.github.maaasu.astralRecord.feature.network.NetworkChannelAccessRegistry;
import io.github.maaasu.astralRecord.feature.user.model.UserPermission;
import io.github.maaasu.astralRecord.feature.player.service.PlayerRegionService;
import io.github.maaasu.astralRecord.feature.world.model.WorldType;
import io.github.maaasu.astralRecord.feature.world.service.WorldService;
import io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil;
import io.github.maaasu.astralRecord.shared.effect.ParticleDisplayService;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Mob スポナー定義・配置座標・スポーン制御を集約するサービスです。
 */
public class MobSpawnerService {

    private static final long TICK_INTERVAL = 20L;
    private static final long SAVE_INTERVAL = 20L * 60L;
    private static final int MAX_PLAYER_SCALE = 6;
    private static final int SPAWN_SEARCH_CHECKS_PER_TICK = 32;

    private final Plugin plugin;
    private final MobService mobService;
    private final PlayerRegionService playerRegionService;
    private final MobSpawnerDefinitionRepository definitionRepository;
    private final MobSpawnerLocationRepository locationRepository;
    private final WorldService worldService;
    private final NamespacedKey spawnerIdKey;

    private final Map<String, MobSpawnerDefinition> definitions = new LinkedHashMap<>();
    private final Map<String, SpawnLevelWeights> spawnLevelWeightsById = new HashMap<>();
    private final Map<String, MobSpawnerLocation> locations = new LinkedHashMap<>();
    private final Map<String, Set<UUID>> spawnedByLocation = new HashMap<>();
    private final LinkedHashMap<String, SpawnAttempt> pendingSpawns = new LinkedHashMap<>();

    private ParticleDisplayService particleDisplayService;
    private BukkitTask task;
    private BukkitTask saveTask;
    private MobSpawnerVisualizer visualizer;
    private long tick;
    private boolean dirty;

    /**
     * サービスを構築します。
     *
     * @param plugin               プラグイン本体
     * @param mobService           Mob サービス
     * @param playerRegionService  プレイヤー地域サービス
     * @param definitionRepository スポナーマスタリポジトリ
     * @param locationRepository   スポナー座標リポジトリ
     * @param worldService          配置先のワールド種別と時刻を解決するサービス
     */
    public MobSpawnerService(
            @NotNull Plugin plugin,
            @NotNull MobService mobService,
            @NotNull PlayerRegionService playerRegionService,
            @NotNull MobSpawnerDefinitionRepository definitionRepository,
            @NotNull MobSpawnerLocationRepository locationRepository,
            @NotNull WorldService worldService
    ) {
        this.plugin = plugin;
        this.mobService = mobService;
        this.playerRegionService = playerRegionService;
        this.definitionRepository = definitionRepository;
        this.locationRepository = locationRepository;
        this.worldService = worldService;
        this.spawnerIdKey = new NamespacedKey(plugin, "mob_spawner_id");
    }

    /**
     * マスタ定義と座標ファイルを一括ロードし、定義ごとの出現 Mob のレベル集計を更新します。
     *
     * @return ロードしたスポナー定義数
     */
    public int loadAll() {
        MasterDataSnapshot snapshot = loadMasterDataSnapshot();
        replaceMasterDataSnapshot(snapshot);
        return definitions.size();
    }

    /**
     * スポナー定義と配置 YAML を読み込み、公開前のスナップショットを作成します。
     * API モードでは非同期準備中にメインスレッドの配置キャッシュを読まないため、配置は空で返します。
     *
     * @return スポナーマスタスナップショット
     */
    public @NotNull MasterDataSnapshot loadMasterDataSnapshot() {
        return new MasterDataSnapshot(
                List.copyOf(definitionRepository.findAll()),
                locationRepository.isApiMode() ? List.of() : List.copyOf(locationRepository.loadAll())
        );
    }

    /**
     * API から取得した配置だけを公開します。スポナーマスタ定義は現在のものを維持します。
     * @param snapshot 検証済み配置
     */
    public void replacePlacementSnapshot(@NotNull List<MobSpawnerLocation> snapshot) {
        replaceMasterDataSnapshot(new MasterDataSnapshot(List.copyOf(definitions.values()), snapshot));
    }

    /**
     * マスターデータ再読込時に、現在公開中の API 配置を保ったまま定義を切り替えます。
     * @param snapshot 新しいマスタ定義
     */
    public void replaceDefinitionsKeepingPlacements(@NotNull MasterDataSnapshot snapshot) {
        replaceMasterDataSnapshot(new MasterDataSnapshot(snapshot.definitions(), List.copyOf(locations.values())));
    }

    /**
     * 準備済みスポナーマスタを実行時キャッシュへ一括反映します。
     * 同じ座標の生存 Mob を引き継ぎ、定義と配置が未変更の場合だけ探索待機状態も維持します。
     *
     * @param snapshot スポナーマスタスナップショット
     */
    public void replaceMasterDataSnapshot(@NotNull MasterDataSnapshot snapshot) {
        Map<String, MobSpawnerDefinition> previousDefinitions = new LinkedHashMap<>(definitions);
        Map<String, MobSpawnerLocation> previousLocations = new LinkedHashMap<>(locations);
        Map<String, Set<UUID>> previousTracked = new HashMap<>(spawnedByLocation);
        Map<String, SpawnAttempt> previousPending = new LinkedHashMap<>(pendingSpawns);
        definitions.clear();
        spawnLevelWeightsById.clear();
        for (MobSpawnerDefinition definition : snapshot.definitions()) {
            definitions.put(definition.id(), definition);
            spawnLevelWeightsById.put(definition.id(), calculateSpawnLevelWeights(definition));
        }

        locations.clear();
        spawnedByLocation.clear();
        pendingSpawns.clear();
        for (MobSpawnerLocation location : snapshot.locations()) {
            String key = location.locationKey();
            MobSpawnerLocation previous = previousLocations.get(key);
            MobSpawnerLocation published = location.equals(previous) ? previous : location;
            locations.put(key, published);
            spawnedByLocation.put(key, new HashSet<>(previousTracked.getOrDefault(key, Set.of())));
            SpawnAttempt pending = previousPending.get(key);
            if (pending != null && published == previous && definitions.containsKey(published.spawnerId())
                && java.util.Objects.equals(previousDefinitions.get(previous.spawnerId()), definitions.get(published.spawnerId()))) {
                pendingSpawns.put(key, pending);
            }
        }
        dirty = false;
    }

    /** @return 公開中の定義・配置と未保存フラグを再読込失敗時の復元用に保持する状態。 */
    public @NotNull PublishedState snapshotPublishedState() {
        Map<String, Set<UUID>> spawned = new LinkedHashMap<>();
        spawnedByLocation.forEach((key, ids) -> spawned.put(key, Set.copyOf(ids)));
        return new PublishedState(new MasterDataSnapshot(
                List.copyOf(definitions.values()), List.copyOf(locations.values())), dirty,
                Map.copyOf(spawned), new LinkedHashMap<>(pendingSpawns));
    }

    /** 失敗した再読込の前に公開されていた定義・配置・未保存フラグへ戻します。 */
    public void restorePublishedState(@NotNull PublishedState state) {
        replaceMasterDataSnapshot(state.snapshot());
        spawnedByLocation.clear();
        state.spawnedByLocation().forEach((key, ids) -> spawnedByLocation.put(key, new HashSet<>(ids)));
        pendingSpawns.clear();
        pendingSpawns.putAll(state.pendingSpawns());
        dirty = state.dirty();
    }

    public static final class PublishedState {
        private final MasterDataSnapshot snapshot;
        private final boolean dirty;
        private final Map<String, Set<UUID>> spawnedByLocation;
        private final Map<String, SpawnAttempt> pendingSpawns;

        private PublishedState(MasterDataSnapshot snapshot, boolean dirty,
                               Map<String, Set<UUID>> spawnedByLocation,
                               Map<String, SpawnAttempt> pendingSpawns) {
            this.snapshot = snapshot;
            this.dirty = dirty;
            this.spawnedByLocation = spawnedByLocation;
            this.pendingSpawns = pendingSpawns;
        }

        private MasterDataSnapshot snapshot() { return snapshot; }
        private boolean dirty() { return dirty; }
        private Map<String, Set<UUID>> spawnedByLocation() { return spawnedByLocation; }
        private Map<String, SpawnAttempt> pendingSpawns() { return pendingSpawns; }
    }

    /** 公開前に準備したスポナー定義と配置の immutable スナップショットです。 */
    public record MasterDataSnapshot(
            @NotNull List<MobSpawnerDefinition> definitions,
            @NotNull List<MobSpawnerLocation> locations
    ) {
    }

    /**
     * スポーン処理と座標オートセーブを開始します。
     */
    public void start() {
        if (task == null) {
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
        }
        if (saveTask == null) {
            saveTask = Bukkit.getScheduler().runTaskTimer(plugin, this::saveIfDirty, SAVE_INTERVAL, SAVE_INTERVAL);
        }
        if (visualizer == null && particleDisplayService != null) {
            visualizer = new MobSpawnerVisualizer(plugin, this, particleDisplayService);
            visualizer.start();
        }
    }

    public void setParticleDisplayService(@NotNull ParticleDisplayService particleDisplayService) {
        this.particleDisplayService = particleDisplayService;
    }

    /**
     * スポナー関連タスクを停止し、未保存座標を保存します。
     */
    public void stop() {
        pendingSpawns.clear();
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (saveTask != null) {
            saveTask.cancel();
            saveTask = null;
        }
        if (visualizer != null) {
            visualizer.stop();
            visualizer = null;
        }
        saveIfDirty();
    }

    /**
     * 管理者向けに表示するスポナー名を、出現対象 Mob の日本語表示名から生成します。
     *
     * @param spawnerId スポナー ID
     * @return 出現対象の表示名一覧。定義がない、または対象がない場合は汎用表示
     */
    @NotNull
    public String getSpawnerDisplayName(@NotNull String spawnerId) {
        MobSpawnerDefinition definition = definitions.get(spawnerId);
        if (definition == null || definition.spawnMobs().isEmpty()) {
            return "出現対象なし";
        }

        List<String> names = new ArrayList<>();
        for (MobSpawnerEntry entry : definition.spawnMobs()) {
            String name = resolveMobDisplayName(entry.mobId(), entry.level());
            if (!names.contains(name)) {
                names.add(name);
            }
        }
        return names.isEmpty() ? "出現対象なし" : String.join("、", names);
    }

    /**
     * 管理者用の Mob スポナー設置アイテムを作成します。
     * lore には種別、スポーン対象の日本語表示名、時間帯、半径、判定間隔、上限値など、
     * 設置前に確認できるスポナー情報を表示します。
     *
     * @param spawnerId スポナー ID
     * @param amount    作成個数。1 未満の場合は 1 として扱います。
     * @return スポナー設置用 ItemStack。定義が存在しない場合は null
     */
    @Nullable
    public ItemStack createSpawnerItem(@NotNull String spawnerId, int amount) {
        MobSpawnerDefinition definition = definitions.get(spawnerId);
        if (definition == null) {
            return null;
        }
        ItemStack itemStack = new ItemStack(definition.itemMaterial(), Math.max(1, amount));
        ItemMeta meta = itemStack.getItemMeta();
        if (meta != null) {
            meta.displayName(PlayerMsgResource.formatComponent(
                    PlayerMsgId.P_5730.getId(),
                    getSpawnerDisplayName(spawnerId)
            ));
            meta.lore(buildSpawnerLore(definition));
            meta.addItemFlags(ItemFlag.values());
            meta.getPersistentDataContainer().set(spawnerIdKey, PersistentDataType.STRING, spawnerId);
            itemStack.setItemMeta(meta);
        }
        return itemStack;
    }

    /**
     * 管理者用アイテムに共通条件と出現対象ごとの条件を表示します。
     *
     * @param definition スポナー定義
     * @return 色を適用した説明行
     */
    @NotNull
    private List<Component> buildSpawnerLore(@NotNull MobSpawnerDefinition definition) {
        List<String> lore = new ArrayList<>();
        lore.add("&7モブスポナー設置アイテム");
        lore.add("");
        lore.add("&e基本情報");
        lore.add("&7種別: &fモブスポナー");
        lore.add("&7地域: &f" + (definition.region() == null ? "未設定" : definition.region()));
        lore.add("&7表示ブロック: &f" + definition.itemMaterial().name());
        lore.add("");
        lore.add("&eスポーン条件");
        lore.add("&7半径: &f" + formatMeters(definition.radiusMeters()));
        lore.add("&7判定間隔: &f" + formatTicks(definition.spawnIntervalTicks()));
        lore.add("&7時間帯: &f" + formatTimeWindows(definition.timeWindows()));
        if (!definition.spawnGroundMaterials().isEmpty()) {
            lore.add("&7地面ブロック: &f" + String.join(", ",
                    definition.spawnGroundMaterials().stream().map(Material::name).sorted().toList()));
        }
        lore.add("");
        lore.add("&e出現対象");
        if (definition.spawnMobs().isEmpty()) {
            lore.add("&7 - なし");
        } else {
            for (MobSpawnerEntry entry : definition.spawnMobs()) {
                String level = entry.level() == null ? "最低レベル" : "Lv." + entry.level();
                String timeOfDay = entry.timeOfDay() == null ? "" : ", " + entry.timeOfDay().displayName();
                lore.add("&7 - &f" + resolveMobDisplayName(entry.mobId(), entry.level())
                        + " &7(" + level + ", 重み " + entry.weight() + timeOfDay + ")");
            }
        }
        lore.add("");
        lore.add("&e上限");
        lore.add("&7スポナー単位: &f" + definition.maxAlivePerSpawner() + " 体");
        lore.add("&7周辺 Mob: &f" + definition.maxNearbyMobs() + " 体");
        lore.add("&7プレイヤーあたり: &f" + definition.spawnPerPlayer() + " 体");
        return lore.stream()
                .map(line -> ColorCodeUtil.toComponent(line, ""))
                .toList();
    }

    @NotNull
    private String resolveMobDisplayName(@NotNull String mobId, @Nullable Integer level) {
        MobTemplate template = mobService.findTemplate(mobId);
        if (template == null && mobId.indexOf(':') >= 0) {
            template = mobService.findTemplate(mobId.substring(mobId.indexOf(':') + 1).trim());
        }
        if (template == null) {
            return "未登録のモブ";
        }

        MobTemplate displayTemplate = template.resolveLevel(level);
        String plainName = ColorCodeUtil.toPlainText(displayTemplate.displayName(), "").trim();
        String normalizedMobId = mobId.indexOf(':') >= 0
                ? mobId.substring(mobId.indexOf(':') + 1).trim()
                : mobId;
        if (plainName.isBlank() || plainName.equalsIgnoreCase(normalizedMobId)) {
            return "未登録のモブ";
        }
        return ColorCodeUtil.toLegacyText(displayTemplate.displayName(), "未登録のモブ");
    }

    @NotNull
    private String formatMeters(double meters) {
        return String.format(Locale.ROOT, "%.1fm", meters);
    }

    @NotNull
    private String formatTicks(long ticks) {
        double seconds = ticks / 20.0D;
        return String.format(Locale.ROOT, "%d tick / %.1f秒", ticks, seconds);
    }

    @NotNull
    private String formatTimeWindows(@NotNull List<MobSpawnerTimeWindow> windows) {
        List<String> formatted = new ArrayList<>();
        for (MobSpawnerTimeWindow window : windows) {
            if (window.startTick() == 0L && window.endTick() == 23999L) {
                formatted.add("終日");
            } else {
                formatted.add(window.startTick() + "-" + window.endTick() + " tick");
            }
        }
        return String.join(", ", formatted);
    }

    /**
     * ItemStack に保存されたスポナー ID を読み取ります。
     *
     * @param itemStack 対象 ItemStack
     * @return スポナー ID。該当しない場合は null
     */
    @Nullable
    public String readSpawnerId(@Nullable ItemStack itemStack) {
        if (itemStack == null || itemStack.getType() == Material.AIR || !itemStack.hasItemMeta()) {
            return null;
        }
        return itemStack.getItemMeta().getPersistentDataContainer().get(spawnerIdKey, PersistentDataType.STRING);
    }

    /**
     * スポナー座標を登録します。同一座標は ID に関係なく登録できません。
     *
     * @param spawnerId スポナー ID
     * @param location  登録座標
     * @return 登録できた場合は true。API 読み取り専用モードでは false
     */
    public boolean registerLocation(@NotNull String spawnerId, @NotNull Location location) {
        if (locationRepository.isApiMode()) {
            return false;
        }
        if (!definitions.containsKey(spawnerId)) {
            return false;
        }
        MobSpawnerLocation spawnerLocation = MobSpawnerLocation.from(spawnerId, location);
        if (locations.containsKey(spawnerLocation.locationKey())) {
            return false;
        }
        locations.put(spawnerLocation.locationKey(), spawnerLocation);
        spawnedByLocation.put(spawnerLocation.locationKey(), new HashSet<>());
        dirty = true;
        return true;
    }

    /**
     * 指定座標に登録されたスポナーを削除します。
     *
     * @param location 対象座標
     * @return 削除した場合は true。API 読み取り専用モードでは false
     */
    public boolean removeLocation(@NotNull Location location) {
        if (locationRepository.isApiMode()) {
            return false;
        }
        String key = MobSpawnerLocation.from("_", location).locationKey();
        boolean removed = locations.remove(key) != null;
        spawnedByLocation.remove(key);
        pendingSpawns.remove(key);
        if (removed) {
            dirty = true;
        }
        return removed;
    }

    /**
     * 指定座標にスポナーが登録されているか返します。
     *
     * @param location 対象座標
     * @return 登録済みなら true
     */
    public boolean hasLocation(@NotNull Location location) {
        return locations.containsKey(MobSpawnerLocation.from("_", location).locationKey());
    }

    /**
     * Mob スポナーの既存の管理者権限を判定します。
     *
     * @param astPlayer 対象プレイヤー
     * @return user.permission が管理者なら true
     */
    public boolean isAdminMode(@Nullable AstPlayer astPlayer) {
        return astPlayer != null && astPlayer.hasAdminPermission();
    }

    /**
     * Mob スポナー削除を許可する管理状態か判定します。
     * <p>
     * 表示・設置の user permission 判定とは分離し、削除だけは user.permission が管理者かつ
     * account mode が {@link AccountMode#ADMIN} の場合に限定します。
     *
     * @param astPlayer 対象プレイヤー
     * @return 削除が許可される場合は true
     */
    public boolean canRemoveSpawner(@Nullable AstPlayer astPlayer) {
        return hasSpawnerAdminPermission(astPlayer)
            && astPlayer.getAccount().getMode() == AccountMode.ADMIN;
    }

    /** @return API 配置モードでゲーム内管理操作が読み取り専用なら true。 */
    public boolean isPlacementReadOnly() {
        return locationRepository.isApiMode();
    }

    /**
     * スポナー表示を見せる account mode か判定します。
     *
     * @param astPlayer 対象プレイヤー
     * @return account mode が {@link AccountMode#ADMIN} の場合は true
     */
    public boolean canViewSpawnerVisual(@Nullable AstPlayer astPlayer) {
        return astPlayer != null && astPlayer.getAccount().getMode() == AccountMode.ADMIN;
    }

    /**
     * 管理者本人の Mob・採集スポナー共通の表示モードを取得します。
     *
     * @param viewer 表示対象のプレイヤー
     * @return ロード済みのユーザー設定。未読込の場合は非表示
     */
    public @NotNull MobSpawnerVisualMode getVisualMode(@NotNull Player viewer) {
        var settings = AstralRecord.getInstance().getPlayerSettingService();
        return settings == null ? MobSpawnerVisualMode.OFF : settings.getSpawnerVisualMode(viewer.getUniqueId());
    }

    /**
     * 管理者本人の共通表示モードを cache と通常の非同期保存キューへ登録し、表示へ直ちに反映します。
     * Bukkit メインスレッドから呼び出してください。
     *
     * @param viewer 表示設定を変更するオンラインセッション
     * @param mode 新しい表示モード
     * @return 有効な設定セッションで更新を受け付けた場合は true
     */
    public boolean setVisualMode(@NotNull AstPlayer viewer, @NotNull MobSpawnerVisualMode mode) {
        var settings = AstralRecord.getInstance().getPlayerSettingService();
        if (settings == null || !canViewSpawnerVisual(viewer)) return false;
        UUID userId = viewer.getUser().getUuid();
        if (!settings.isInitialLoadComplete(userId)) return false;
        var request = new PlayerSettingChangeRequest(
            userId, PlayerSettingKey.SPAWNER_VISUAL_MODE, mode, userId
        );
        if (!settings.updatePlayerSetting(request, settings.captureSessionToken(userId)).success()) return false;
        if (visualizer != null) {
            visualizer.refresh();
        }
        return true;
    }

    private boolean hasSpawnerAdminPermission(@Nullable AstPlayer astPlayer) {
        return astPlayer != null
            && (astPlayer.getUser().getPermission() == UserPermission.ADMIN.getValue()
                || astPlayer.getBukkit() != null
                    && (NetworkAuthorityRegistry.isAuthority(astPlayer.getBukkit().getUniqueId())
                        || NetworkChannelAccessRegistry.isAuthority(astPlayer.getBukkit().getUniqueId())));
    }

    /**
     * スポナー定義の表示 Material を返します。
     *
     * @param spawnerId スポナー ID
     * @return 定義済み Material。未ロードなら SPAWNER
     */
    @NotNull
    public Material getDisplayMaterial(@NotNull String spawnerId) {
        MobSpawnerDefinition definition = definitions.get(spawnerId);
        return definition == null ? Material.SPAWNER : definition.itemMaterial();
    }

    /**
     * ロード済みスポナー ID 一覧を返します。
     *
     * @return スポナー ID 一覧
     */
    @NotNull
    public Collection<String> getLoadedSpawnerIds() {
        return List.copyOf(definitions.keySet());
    }

    /**
     * 登録済み座標を返します。
     *
     * @return 座標一覧
     */
    @NotNull
    public Collection<MobSpawnerLocation> getLocations() {
        return List.copyOf(locations.values());
    }

    /**
     * 地域・出現周期は1秒ごとに判定し、現在時刻で出現対象がある配置を待機列に追加します。
     * 待機中の探索は毎 tick 1配置ずつ進めます。
     * 1 tick の空間判定を32回、Mob生成を最大1体に制限します。
     */
    private void tick() {
        tick++;
        if (tick % TICK_INTERVAL == 0L) {
            updateNearbyPlayerRegions();
            for (MobSpawnerLocation location : locations.values()) {
                MobSpawnerDefinition definition = definitions.get(location.spawnerId());
                if (definition != null && tick % definition.spawnIntervalTicks() == 0L) {
                    Location origin = location.toLocation();
                    if (origin != null && origin.getWorld() != null
                            && !resolveSpawnCandidates(definition, origin.getWorld()).isEmpty()
                            && countNearbyGameplayPlayers(origin, definition.radiusMeters(), 1) > 0) {
                        pendingSpawns.computeIfAbsent(location.locationKey(), ignored -> new SpawnAttempt(location));
                    }
                }
            }
        }
        var pending = pendingSpawns.pollFirstEntry();
        if (pending != null && processSpawner(pending.getValue())) {
            pendingSpawns.put(pending.getKey(), pending.getValue());
        }
    }

    /**
     * 範囲内のスポナー配置から地域名と出現 Mob の加重平均レベルを決めます。
     * 地域名は最寄りの地域付きスポナーを使い、レベルは地域名にかかわらず集計します。
     */
    private void updateNearbyPlayerRegions() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            AstPlayer astPlayer = AstPlayerCache.get(player);
            World world = player.getWorld();
            if (astPlayer == null
                    || !astPlayer.getAccount().getMode().shouldProcessGameplay()
                    || !playerRegionService.isSpawnerRegionWorld(world)) {
                continue;
            }

            Location playerLocation = player.getLocation();
            String nearestRegion = null;
            String nearestKey = null;
            double nearestDistanceSquared = Double.POSITIVE_INFINITY;
            long weightedLevels = 0L;
            long totalWeight = 0L;
            for (var placement : locations.entrySet()) {
                MobSpawnerLocation spawnerLocation = placement.getValue();
                MobSpawnerDefinition definition = definitions.get(spawnerLocation.spawnerId());
                if (definition == null) {
                    continue;
                }
                Location origin = spawnerLocation.toLocation();
                if (origin == null || origin.getWorld() != world) {
                    continue;
                }
                double distanceSquared = playerLocation.distanceSquared(origin);
                double radiusSquared = definition.radiusMeters() * definition.radiusMeters();
                if (!(distanceSquared <= radiusSquared)) {
                    continue;
                }
                SpawnLevelWeights weights = spawnLevelWeightsById.get(definition.id());
                weightedLevels += weights.weightedLevels();
                totalWeight += weights.totalWeight();

                if (definition.region() != null) {
                    int comparison = Double.compare(distanceSquared, nearestDistanceSquared);
                    if (nearestRegion == null || comparison < 0
                            || (comparison == 0 && placement.getKey().compareTo(nearestKey) < 0)) {
                        nearestRegion = definition.region();
                        nearestKey = placement.getKey();
                        nearestDistanceSquared = distanceSquared;
                    }
                }
            }

            int regionLevel = totalWeight == 0L ? 0 : (int) Math.round((double) weightedLevels / totalWeight);
            playerRegionService.updateRegionFromSpawner(astPlayer, nearestRegion, regionLevel);
        }
    }

    /**
     * スポナー定義の実効レベルと抽選重みを集計します。出現確率が 0 の定義と解決できない Mob は除外します。
     *
     * @param definition 集計対象スポナー定義
     * @return レベルの加重合計と抽選重みの合計
     */
    @NotNull
    private SpawnLevelWeights calculateSpawnLevelWeights(@NotNull MobSpawnerDefinition definition) {
        if (definition.spawnChancePercent() == 0.0D) {
            return new SpawnLevelWeights(0L, 0L);
        }
        long weightedLevels = 0L;
        long totalWeight = 0L;
        for (MobSpawnerEntry entry : definition.spawnMobs()) {
            MobTemplate template = mobService.findLoadedTemplate(entry.mobId());
            if (template == null) {
                continue;
            }
            int level = template.resolveLevel(entry.level()).level();
            weightedLevels += (long) Math.max(0, level) * entry.weight();
            totalWeight += entry.weight();
        }
        return new SpawnLevelWeights(weightedLevels, totalWeight);
    }

    /**
     * 待機中の配置の条件と現在時刻の出現対象を再検証し、探索予算分だけ処理します。
     *
     * @param attempt 処理する配置と継続中の探索
     * @return 次の tick 以降も探索を継続する場合は true
     */
    private boolean processSpawner(@NotNull SpawnAttempt attempt) {
        MobSpawnerLocation spawnerLocation = attempt.location;
        MobSpawnerDefinition definition = definitions.get(spawnerLocation.spawnerId());
        Location origin = spawnerLocation.toLocation();
        if (locations.get(spawnerLocation.locationKey()) != spawnerLocation
                || definition == null || origin == null || origin.getWorld() == null) {
            return false;
        }
        List<MobSpawnerEntry> candidates = resolveSpawnCandidates(definition, origin.getWorld());
        String locationKey = spawnerLocation.locationKey();
        removeOutOfTimeMobs(locationKey, definition, candidates);
        int alive = cleanupTracked(locationKey);
        if (candidates.isEmpty()) {
            return false;
        }

        int nearbyPlayers = countNearbyGameplayPlayers(origin, definition.radiusMeters(), MAX_PLAYER_SCALE);
        if (nearbyPlayers <= 0) {
            return false;
        }

        int desired = definition.desiredAliveCount(Math.min(MAX_PLAYER_SCALE, nearbyPlayers));
        if (alive >= desired || countNearbyMobs(origin, definition.radiusMeters(), definition.maxNearbyMobs()) >= definition.maxNearbyMobs()) {
            return false;
        }
        if (!attempt.chanceChecked) {
            attempt.chanceChecked = true;
            if (ThreadLocalRandom.current().nextDouble(100.0D) >= definition.spawnChancePercent()) {
                return false;
            }
        }

        if (attempt.search == null || attempt.world != origin.getWorld()) {
            attempt.world = origin.getWorld();
            attempt.search = new MobSpawnLocationSearch(origin, definition.radiusMeters(),
                    definition.spawnGroundMaterials(), ThreadLocalRandom.current());
        }
        Location spawnLocation = attempt.search.advance(SPAWN_SEARCH_CHECKS_PER_TICK);
        if (spawnLocation == null) {
            return !attempt.search.isFinished();
        }
        MobSpawnerEntry entry = choose(candidates);
        if (entry == null) {
            return false;
        }
        if (definition.maxAlivePerMob() > 0 && mobService.getInstances().stream()
                .filter(instance -> instance.template().id().equals(entry.mobId()))
                .limit(definition.maxAlivePerMob())
                .count() >= definition.maxAlivePerMob()) {
            return false;
        }
        MobInstance instance = mobService.spawn(entry.mobId(), entry.level(), spawnLocation);
        if (instance != null) {
            spawnedByLocation.computeIfAbsent(locationKey, key -> new HashSet<>()).add(instance.instanceId());
        }
        return false;
    }

    /**
     * 配置先のワールド種別と現在時刻から抽選対象を解決します。
     *
     * @param definition スポナー定義
     * @param world 配置先ワールド
     * @return 現在の抽選対象
     */
    @NotNull
    private List<MobSpawnerEntry> resolveSpawnCandidates(
            @NotNull MobSpawnerDefinition definition, @NotNull World world
    ) {
        return definition.spawnCandidatesAt(
                worldService.resolveWorldTime(world), worldService.resolveWorldType(world) == WorldType.OVERWORLD
        );
    }

    /** 1配置につき1件だけ保持し、削除・再読込・停止時に破棄するスポーン待機状態です。 */
    private static final class SpawnAttempt {
        private final MobSpawnerLocation location;
        private boolean chanceChecked;
        private World world;
        private MobSpawnLocationSearch search;

        /** 対象配置を固定し、実際の探索は実行順が来てから作成します。 */
        private SpawnAttempt(MobSpawnerLocation location) {
            this.location = location;
        }
    }

    /**
     * 同じワールド・三次元距離内の gameplay プレイヤー数を、判定に必要な数まで数えます。
     *
     * @param origin 判定中心
     * @param radius 判定半径
     * @param limit 存在確認なら1、人数スケールの判定ならその飽和値。正数を指定する
     * @return 実人数と {@code limit} の小さい方
     */
    private int countNearbyGameplayPlayers(@NotNull Location origin, double radius, int limit) {
        double radiusSq = radius * radius;
        int count = 0;
        for (Player player : Bukkit.getOnlinePlayers()) {
            AstPlayer astPlayer = AstPlayerCache.get(player);
            if (astPlayer == null || !astPlayer.getAccount().getMode().shouldProcessGameplay()) {
                continue;
            }
            if (player.getWorld() == origin.getWorld() && player.getLocation().distanceSquared(origin) <= radiusSq) {
                count++;
                if (count >= limit) {
                    return count;
                }
            }
        }
        return count;
    }

    /**
     * カテゴリを限定せず周辺 Mob を数え、上限判定が確定した時点で終了します。
     *
     * @param origin 判定中心
     * @param radius 三次元の判定半径
     * @param limit 周辺 Mob 上限。正数を指定する
     * @return 実数と {@code limit} の小さい方
     */
    private int countNearbyMobs(@NotNull Location origin, double radius, int limit) {
        double radiusSq = radius * radius;
        int count = 0;
        for (MobInstance instance : mobService.getInstances()) {
            Location current = instance.currentLocation();
            if (current.getWorld() == origin.getWorld() && current.distanceSquared(origin) <= radiusSq) {
                count++;
                if (count >= limit) {
                    return count;
                }
            }
        }
        return count;
    }

    /**
     * 昼夜の候補が交代する狩場で、前の時間帯の Mob を除去します。
     * ダメージを受けて交戦中の個体は残します。
     *
     * @param locationKey スポナーの配置キー
     * @param definition スポナーの定義
     * @param candidates 現在の出現候補
     */
    private void removeOutOfTimeMobs(@NotNull String locationKey, @NotNull MobSpawnerDefinition definition,
                                    @NotNull List<MobSpawnerEntry> candidates) {
        if (candidates.size() == definition.spawnMobs().size()
                || candidates.stream().noneMatch(entry -> entry.timeOfDay() != null)) {
            return;
        }
        for (UUID id : spawnedByLocation.getOrDefault(locationKey, Set.of())) {
            MobInstance instance = mobService.getInstance(id);
            if (instance == null) continue;
            MobState state = instance.state();
            if ((state == MobState.COMBAT || state == MobState.AGGRO)
                    && instance.currentHealth() < instance.maxHealth()) continue;
            String mobId = instance.template().id();
            if (definition.spawnMobs().stream().anyMatch(entry -> entry.mobId().equals(mobId))
                    && candidates.stream().noneMatch(entry -> entry.mobId().equals(mobId))) {
                mobService.destroy(id);
            }
        }
    }

    private int cleanupTracked(@NotNull String locationKey) {
        Set<UUID> ids = spawnedByLocation.computeIfAbsent(locationKey, key -> new HashSet<>());
        ids.removeIf(id -> mobService.getInstance(id) == null);
        return ids.size();
    }

    @Nullable
    private MobSpawnerEntry choose(@NotNull List<MobSpawnerEntry> entries) {
        if (entries.isEmpty()) {
            return null;
        }
        int total = entries.stream().mapToInt(MobSpawnerEntry::weight).sum();
        int roll = ThreadLocalRandom.current().nextInt(Math.max(1, total));
        int cursor = 0;
        for (MobSpawnerEntry entry : entries) {
            cursor += entry.weight();
            if (roll < cursor) {
                return entry;
            }
        }
        return entries.get(entries.size() - 1);
    }

    private void saveIfDirty() {
        if (!dirty) {
            return;
        }
        if (locationRepository.saveAll(new ArrayList<>(locations.values()))) {
            dirty = false;
        }
    }

    private record SpawnLevelWeights(long weightedLevels, long totalWeight) {
    }
}
