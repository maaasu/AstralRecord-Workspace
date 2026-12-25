package dev.astralrecord.server.feature.world.stellaseed;

import com.dfsek.terra.api.config.ConfigPack;
import com.dfsek.terra.api.world.biome.generation.BiomeProvider;
import com.dfsek.terra.api.world.chunk.generation.ChunkGenerator;
import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.challenge.hud.ChallengeHud;
import dev.astralrecord.server.feature.economy.currency.EconomySettlement;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.ChallengeGate;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorCoord;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorNode;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.color.Color;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.EventFilter;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.instance.RemoveEntityFromInstanceEvent;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerEntityInteractEvent;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.event.player.PlayerRespawnEvent;
import net.minestom.server.event.trait.InstanceEvent;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.registry.RegistryKey;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import net.minestom.server.world.DimensionType;
import net.minestom.server.world.attribute.EnvironmentAttribute;
import net.minestom.server.world.biome.Biome;
import net.minestom.server.world.biome.BiomeEffects;

/**
 * ユーザー単位（userId）のステラシード個人空間を Terra で生成し、
 * 入退場・霧バイオーム・Bedrock フェイクブロック境界・段階チャンク配信を管理する。
 */
public final class StellaSeedWorlds implements AutoCloseable, StellaSeedChallenges.Host {
    /** ステラシード未解放区画バイオームの霧色（青緑）。Sodium 互換のためサーバー側 EnvironmentAttribute のみで制御する。 */
    public static final int SHADER_FOG_COLOR_RGB = 0x123F41;

    static final String PORTAL_ITEM_MODEL = "astralrecord:stella_seed_portal";
    static final long BEDROCK_PORTAL_MARKER = 0x415354535350544CL;

    private static final Key STELLA_BIOME_KEY = Key.key("astralrecord", "stella_seed");
    private static final Key STELLA_OPEN_BIOME_KEY = Key.key("astralrecord", "stella_seed_open");
    private static final int TICK_INTERVAL = 5;
    private static final long IDLE_UNLOAD_NANOS = 60_000_000_000L;
    private static final long NOTICE_COOLDOWN_NANOS = 4_000_000_000L;
    private static final long RETURN_COOLDOWN_NANOS = 2_000_000_000L;
    private static final long CHUNK_PRUNE_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(10);
    private static final int CHUNK_PRUNE_THRESHOLD = 140;
    private static final int CHUNK_KEEP_RADIUS = 14;
    private static final int MAX_CHUNKS_PRUNED_PER_PASS = 24;
    private static final int MAX_STREAM_CHUNK_RADIUS = 10;
    private static final int MAX_EMPTY_CHUNKS_PER_TICK = 2;
    private static final int MAX_PRELOAD_SECTOR_DIST = 6;
    static final int MAX_CONCURRENT_INITIALIZATIONS = 2;
    private static final String SHOP_NPC_TEMPLATE_ID = "stella_merchant";
    private static final PerfSection PERF_TICK = Perf.section("world.stella_worlds");

    /** コマンド補完・管理表示向けに保持するステラシード所有者の概要。 */
    public record KnownOwner(UUID userId, String name, boolean loaded) {}

    /** ステラシード削除結果。 */
    public record DeleteResult(boolean existed, int evacuatedPlayers) {}

    /** 管理者コマンドによる一括攻略／視点先攻略の結果。 */
    public record ClearResult(
            int clearedCount,
            int newlyUnlockedCount,
            int totalCleared,
            int totalUnlocked,
            String message) {}

    /** GUI・手持ち地図・広場の地図台が共用する北固定の表示データ。広場だけ area が null。 */
    record MapNode(
            int x,
            int z,
            Pos position,
            StellaSeedArea area,
            boolean cleared,
            boolean selected,
            List<SectorCoord> neighbors,
            List<StellaSectorMeta.Modifier> modifiers) {
        MapNode(int x, int z, Pos position, StellaSeedArea area, boolean cleared, boolean selected,
                List<SectorCoord> neighbors) {
            this(x, z, position, area, cleared, selected, neighbors, List.of());
        }

        MapNode {
            modifiers = modifiers == null ? List.of() : List.copyOf(modifiers);
        }

        SectorCoord sector() {
            return new SectorCoord(x, z);
        }

        String name() {
            return area == null ? "中央広場" : area.displayName();
        }
    }

    record MapInfo(UUID owner, String name, List<MapNode> nodes) {
        MapNode node(StellaMapTable.Target target) {
            for (MapNode node : nodes) {
                if (node.x() == target.x() && node.z() == target.z()) return node;
            }
            return null;
        }
    }

    private final Path terraDataFolder;
    private final Worlds worlds;
    private final PlayerSessions sessions;
    private final MessageCatalog messages;
    private final Predicate<Player> javaPackReady;
    private final Predicate<Player> tablePackReady;
    private final Predicate<Player> bedrockTableV3Ready;
    private final StellaMapViewState.Store viewStore;
    private final StellaOwnerPersistence persistence;
    private final StellaLoadingOverlay loadingOverlay = new StellaLoadingOverlay();
    private final RegistryKey<Biome> stellaBiome;
    private final RegistryKey<Biome> stellaOpenBiome;
    private final ExecutorService loader = Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore initPermits = new Semaphore(MAX_CONCURRENT_INITIALIZATIONS, true);
    private final Map<UUID, StellaUserWorld> byOwner = new ConcurrentHashMap<>();
    private final Map<Instance, StellaUserWorld> byInstance = new ConcurrentHashMap<>();
    private final Map<UUID, AtomicLong> ownerGenerations = new ConcurrentHashMap<>();
    private final Set<Entity> returnInteractions = ConcurrentHashMap.newKeySet();
    private final Set<Entity> obeliskInteractions = ConcurrentHashMap.newKeySet();
    private final Set<Entity> gateInteractions = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> boundaryNoticeCooldown = new ConcurrentHashMap<>();
    private final Map<UUID, Long> chunkWaitNoticeCooldown = new ConcurrentHashMap<>();
    private final Map<UUID, Long> undergroundRescueCooldown = new ConcurrentHashMap<>();
    private final Map<UUID, Long> enterCooldown = new ConcurrentHashMap<>();
    private final Object platformLock = new Object();
    private volatile StellaSeedTerraPlatform terraPlatform;
    private volatile StellaSeedChallenges challenges;
    private volatile EconomySettlement settlement;
    private volatile MasterData masterData;
    private final Task ticker;
    private volatile boolean closed;

    public StellaSeedWorlds(
            Path serverRoot, Worlds worlds, PlayerSessions sessions,
            MessageCatalog messages, Predicate<Player> javaPackReady) {
        this(serverRoot, worlds, sessions, messages, javaPackReady, player -> false, player -> false);
    }

    public StellaSeedWorlds(
            Path serverRoot, Worlds worlds, PlayerSessions sessions,
            MessageCatalog messages, Predicate<Player> javaPackReady, Predicate<Player> tablePackReady) {
        this(serverRoot, worlds, sessions, messages, javaPackReady, tablePackReady, player -> false);
    }

    public StellaSeedWorlds(
            Path serverRoot, Worlds worlds, PlayerSessions sessions,
            MessageCatalog messages, Predicate<Player> javaPackReady, Predicate<Player> tablePackReady,
            Predicate<Player> bedrockTableV3Ready) {
        Path runtimeRoot = Objects.requireNonNull(serverRoot).resolve("runtime");
        this.terraDataFolder = runtimeRoot.resolve("terra");
        Path userDataFolder = runtimeRoot.resolve("stella-seed");
        this.viewStore = new StellaMapViewState.Store(userDataFolder);
        this.persistence = new StellaOwnerPersistence(userDataFolder);
        this.worlds = Objects.requireNonNull(worlds);
        this.sessions = Objects.requireNonNull(sessions);
        this.messages = Objects.requireNonNull(messages);
        this.javaPackReady = Objects.requireNonNull(javaPackReady);
        this.tablePackReady = Objects.requireNonNull(tablePackReady);
        this.bedrockTableV3Ready = Objects.requireNonNull(bedrockTableV3Ready);
        this.stellaBiome = registerStellaSeedBiome();
        this.stellaOpenBiome = registerStellaSeedOpenBiome();
        this.persistence.scanPersistedOwners();
        var interval = TaskSchedule.tick(TICK_INTERVAL);
        this.ticker = MinecraftServer.getSchedulerManager().buildTask(PERF_TICK.wrap(this::tickAll))
                .delay(interval).repeat(interval).schedule();
        registerGlobalListeners();
    }

    public void connectChallenges(StellaSeedChallenges challenges) {
        this.challenges = Objects.requireNonNull(challenges);
        challenges.connectHost(this);
    }

    public void connectSettlement(EconomySettlement settlement) {
        this.settlement = settlement;
    }

    public void connectMasterData(MasterData masterData) {
        this.masterData = masterData;
    }

    static boolean isVegetationOrCanopy( net.minestom.server.instance.block.Block block) {
        return StellaTerrainSurface.isVegetationOrCanopy(block);
    }

    static Set<SectorCoord> restoreUnlocked(long seed, Set<SectorCoord> saved, Set<SectorCoord> cleared) {
        return StellaOwnerPersistence.restoreUnlocked(seed, saved, cleared);
    }

    private void sendSystem(Player player, Component body) {
        if (player == null) return;
        messages.sendSystemBody(player, sessions.language(player), body);
    }

    private StellaUserWorld worldOf(Instance instance) {
        return instance == null ? null : byInstance.get(instance);
    }

    /** ステラシードの個人インスタンスかどうかを返す。 */
    public boolean isStellaSeed(Instance instance) {
        return worldOf(instance) != null;
    }

    /** 指定インスタンスのステラシード所有者 UUID を返す（ステラシード外は null）。 */
    UUID ownerOf(Instance instance) {
        StellaUserWorld world = worldOf(instance);
        return world == null ? null : world.ownerUserId;
    }

    String ownerName(UUID ownerUserId) {
        if (ownerUserId == null) return "";
        StellaUserWorld loaded = byOwner.get(ownerUserId);
        if (loaded != null && loaded.ownerName != null) return loaded.ownerName;
        return persistence.fallbackOwnerName(ownerUserId);
    }

    boolean isMapTable(Instance instance, Point block) {
        var world = worldOf(instance);
        return world != null && world.ready && !world.disposed && world.table.covers(world.spawn, block);
    }

    public boolean nearMapTable(Player player) {
        StellaUserWorld world = worldOf(player.getInstance());
        if (world == null || !world.ready || world.disposed || world.spawn == null) return false;
        if (world.table.radius() == 0) return false;
        var center = world.table.center(world.spawn);
        double extent = StellaMapTable.FIXED_RADIUS + 1.5;
        var pos = player.getPosition();
        return pos.distanceSquared(Math.clamp(pos.x(), center.x() - extent, center.x() + extent),
                center.y() + 1, Math.clamp(pos.z(), center.z() - extent, center.z() + extent)) <= 7 * 7;
    }

    boolean isTableReceiver(Player player, int entityId) {
        StellaUserWorld world = worldOf(player.getInstance());
        Entity receiver = world == null ? null : world.tableReceiver;
        return receiver != null && !receiver.isRemoved() && receiver.getEntityId() == entityId;
    }

    StellaTableAim tableAim(Player player, Pos view) {
        StellaUserWorld world = worldOf(player.getInstance());
        if (player.getOpenInventory() != null || !nearMapTable(player) || !canUseMap(player, world)) return null;
        return StellaTableAim.trace(player, view, world.spawn, world.table, seesModels(player));
    }

    private boolean seesModels(Player player) {
        return !BedrockInventoryBridge.isBedrock(player) || bedrockTableV3Ready.test(player);
    }

    StellaMapViewState.ViewSnapshot viewSnapshot(Player player) {
        StellaUserWorld world = worldOf(player.getInstance());
        if (world == null || !world.ready || world.disposed) return null;
        StellaMapViewState view = world.viewOf(player.getUuid());
        return view.snapshot(world.bounds());
    }

    boolean applyTableControl(Player player, StellaMapViewState.ControlAction action) {
        StellaUserWorld world = worldOf(player.getInstance());
        if (!canUseMap(player, world) || !seesModels(player)) return false;
        StellaMapViewState view = world.viewOf(player.getUuid());
        StellaMapViewState.Bounds bounds = world.bounds();
        boolean changed = switch (action) {
            case PAN_NORTH -> view.pan(0, -1, bounds);
            case PAN_SOUTH -> view.pan(0, 1, bounds);
            case PAN_EAST -> view.pan(1, 0, bounds);
            case PAN_WEST -> view.pan(-1, 0, bounds);
            case ZOOM_IN -> view.zoomIn(bounds);
            case ZOOM_OUT -> view.zoomOut(bounds);
            case FIT_ALL -> view.fitAll(bounds);
            case HOME -> {
                view.centerOn(world.location(player.getPosition()), bounds);
                yield true;
            }
        };
        if (changed) {
            viewStore.saveIfDirty(world.ownerUserId);
            world.refreshViewerTable(player);
        }
        return changed;
    }

    boolean zoomIntoCluster(Player player, StellaMapTable.Target cluster) {
        StellaUserWorld world = worldOf(player.getInstance());
        if (!canUseMap(player, world) || !seesModels(player) || !cluster.isCluster()) return false;
        StellaMapViewState view = world.viewOf(player.getUuid());
        double avgX = 0, avgZ = 0;
        for (SectorCoord c : cluster.cluster()) {
            avgX += c.x();
            avgZ += c.z();
        }
        avgX /= cluster.cluster().size();
        avgZ /= cluster.cluster().size();
        boolean changed = view.zoomInto(avgX, avgZ, world.bounds());
        if (changed) {
            viewStore.saveIfDirty(world.ownerUserId);
            world.refreshViewerTable(player);
        }
        return changed;
    }

    /** 模型クリック時は即時テレポートせず、確認 GUI を開く（誤操作・不要なチャンクロード防止）。 */
    boolean useModel(Player player, StellaMapTable.Target model) {
        StellaUserWorld world = worldOf(player.getInstance());
        if (player.getOpenInventory() != null || !canUseMap(player, world) || !seesModels(player)
                || world.table.targets(player).stream().noneMatch(current -> current == model)) return false;
        var session = sessions.get(player);
        MapInfo map = world.mapInfo(player.getUuid());
        MapNode node = map.node(model);
        if (node == null || session == null || node.area() == null) return false;
        long generation = session.characterGeneration;
        world.viewOf(player.getUuid()).select(node.sector(), false, world.bounds());
        viewStore.saveIfDirty(world.ownerUserId);
        world.refreshViewerTable(player);
        return StellaSeedAtlas.openConfirm(
                player, map, node, world.location(player.getPosition()),
                (goal, travel) -> navigate(player, session, generation, world, goal, travel),
                () -> openMap(player));
    }

    private void updateTableHint(Player player, StellaUserWorld world) {
        StellaTableAim aim = tableAim(player, player.getPosition());
        UUID id = player.getUuid();
        if (aim == null) {
            world.tableHints.remove(id);
            return;
        }
        aim.outline(player, world.table.center(world.spawn));
        if (aim.isControl()) {
            var snap = world.viewOf(id).snapshot(world.bounds());
            String detail = switch (aim.control().action()) {
                case ZOOM_IN -> snap.zoom() == StellaMapViewState.ZoomLevel.ULTRA_CLOSE
                        ? "最大倍率中" : snap.zoom().zoomIn().label() + "へ";
                case ZOOM_OUT -> snap.zoom() == StellaMapViewState.ZoomLevel.FIT_ALL
                        ? "最小倍率中" : snap.zoom().zoomOut().label() + "へ";
                case PAN_NORTH, PAN_SOUTH, PAN_EAST, PAN_WEST -> snap.panStep() + "区画移動";
                case FIT_ALL -> world.bounds().fitSpan() + "×" + world.bounds().fitSpan();
                case HOME -> "現在地を中心に表示";
            };
            world.tableHints.put(id, StellaSeedAtlas.tableHud(player, aim.control().action().label(), detail));
            return;
        }
        if (aim.opensMap()) {
            var snap = world.viewOf(id).snapshot(world.bounds());
            world.tableHints.put(id, StellaSeedAtlas.tableHud(player, "中央広場 [" + snap.shortLabel() + "]", "地図を開く"));
            return;
        }
        if (aim.model().isCluster()) {
            int n = aim.model().cluster().size();
            world.tableHints.put(id, StellaSeedAtlas.tableHud(player, n + " エリア集合", "この地域を拡大"));
            return;
        }
        MapInfo map = world.mapInfo(id);
        MapNode node = map.node(aim.model());
        if (node == null) {
            world.tableHints.remove(id);
            return;
        }
        String modSummary = StellaSectorMeta.summary(node.modifiers());
        String label = modSummary.isEmpty() ? node.name() : node.name() + "・" + modSummary;
        world.tableHints.put(id, StellaSeedAtlas.tableHud(player, label, "確認画面を開く"));
    }

    /** HUD の位置表示向けにステラシードの地名を返す。 */
    public Worlds.HudLocation hudLocation(Instance instance) {
        StellaUserWorld world = worldOf(instance);
        if (world == null) return null;
        return new Worlds.HudLocation("ステラシード", world.ownerName + " のステラシード", null);
    }

    MapInfo mapInfo(Player player) {
        StellaUserWorld world = worldOf(player.getInstance());
        return world == null || !world.ready || world.disposed ? null : world.mapInfo(player.getUuid());
    }

    public List<ChallengeHud.Row> hudRows(Player player) {
        StellaUserWorld world = worldOf(player.getInstance());
        if (world == null || !world.ready || world.disposed) return List.of();
        Pos pos = player.getPosition();
        SectorCoord here = world.location(pos);
        SectorNode current = world.obelisks.get(here);
        SectorCoord goal = world.destinations.get(player.getUuid());
        SectorNode target = goal == null ? null : world.obelisks.get(goal);
        var rows = StellaSeedAtlas.hud(pos, current, target, world.clearedSectors.size() - 1, world.unlockedSectors.size() - 1);
        var hint = world.tableHints.get(player.getUuid());
        if (hint == null || !canUseMap(player, world) || player.getOpenInventory() != null) return rows;
        var result = new ArrayList<>(rows);
        result.addAll(hint);
        return List.copyOf(result);
    }

    private boolean canUseMap(Player player, StellaUserWorld world) {
        return !closed && world != null && world.ready && !world.disposed && player.isOnline() && !player.isDead()
                && player.getGameMode() != GameMode.SPECTATOR && player.getInstance() == world.instance
                && currentGeneration(world.ownerUserId) == world.generation
                && !StellaSeedTransfer.isLoading(player) && !loadingOverlay.isLoading(player.getUuid())
                && sessions.worldManagementReady(player);
    }

    public boolean openMap(Player player) {
        StellaUserWorld world = worldOf(player.getInstance());
        if (!canUseMap(player, world)) return false;
        var session = sessions.get(player);
        if (session == null) return false;
        long generation = session.characterGeneration;
        StellaMapViewState view = world.viewOf(player.getUuid());
        return new StellaSeedAtlas(player, () -> world.location(player.getPosition()),
                () -> canUseMap(player, world) && sessions.isCurrent(player, session)
                        && session.characterGeneration == generation ? world.mapInfo(player.getUuid()) : null,
                view,
                (goal, travel) -> navigate(player, session, generation, world, goal, travel),
                () -> {
                    viewStore.saveIfDirty(world.ownerUserId);
                    world.refreshViewerTable(player);
                }).open();
    }

    private boolean navigate(
            Player player,
            PlayerSessions.Session session,
            long generation,
            StellaUserWorld world,
            SectorCoord goal,
            SectorCoord travel) {
        if (!canUseMap(player, world) || !sessions.isCurrent(player, session)
                || session.characterGeneration != generation) return false;
        if (goal != null && !world.unlockedSectors.contains(goal)) return false;
        if (travel == null) {
            if (player.getOpenInventory() != null) player.closeInventory();
            world.setDestination(player.getUuid(), goal);
            world.viewOf(player.getUuid()).select(goal, false, world.bounds());
            viewStore.saveIfDirty(world.ownerUserId);
            return true;
        }
        if (!world.clearedSectors.contains(travel)) return false;
        var instance = world.instance;
        if (instance == null) return false;
        Pos immediate = travel.equals(SectorCoord.ORIGIN) ? world.spawn
                : world.obelisks.get(travel) == null ? null : world.obelisks.get(travel).returnPos;
        if (immediate != null && instance.isChunkLoaded(immediate.chunkX(), immediate.chunkZ())
                && StellaTerrainSurface.isSafeLanding(instance, immediate)) {
            var move = StellaSeedTransfer.begin(player, sessions, messages, world.ownerUserId, success -> {
                if (success) {
                    world.setDestination(player.getUuid(), goal);
                    world.viewOf(player.getUuid()).select(goal != null ? goal : travel, false, world.bounds());
                    viewStore.saveIfDirty(world.ownerUserId);
                }
            });
            if (move == null) return false;
            if (player.getOpenInventory() != null) player.closeInventory();
            transferInto(player, move, world, immediate, false);
            return true;
        }
        // 遠方のクリア済み星標はチャンク未読込でもオンデマンドで読み込んで安全にファストトラベルする。
        var move = StellaSeedTransfer.begin(player, sessions, messages, world.ownerUserId, success -> {
            if (success) {
                world.setDestination(player.getUuid(), goal);
                world.viewOf(player.getUuid()).select(goal != null ? goal : travel, false, world.bounds());
                viewStore.saveIfDirty(world.ownerUserId);
            }
        });
        if (move == null) return false;
        if (player.getOpenInventory() != null) player.closeInventory();
        ensureSectorLoadedAsync(world, travel, true).whenComplete((node, failure) ->
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (closed || world.disposed || !move.permitted() || world.instance != instance) {
                        move.finish(false);
                        return;
                    }
                    Pos dest = travel.equals(SectorCoord.ORIGIN) ? world.spawn : node == null ? null : node.returnPos;
                    if (failure != null || dest == null || !StellaTerrainSurface.isSafeLanding(instance, dest)) {
                        move.finish(false);
                        sendSystem(player, Component.text("移動先の安全を確認できなかったため、テレポートを中止しました。", NamedTextColor.RED));
                        return;
                    }
                    transferInto(player, move, world, dest, false);
                }));
        return true;
    }

    /** ステラシード内にいるプレイヤーを即座に拠点へ帰還させる（/stellaseed return 等の非常帰還導線）。 */
    public boolean returnPlayerToBase(Player player) {
        if (closed || StellaSeedTransfer.isLoading(player) || player == null || !player.isOnline() || player.isDead()) return false;
        StellaUserWorld world = worldOf(player.getInstance());
        if (world == null || world.disposed) return false;
        StellaHubReturnPortal portal = world.returnPortal;
        if (portal != null && !portal.tryClaimReturn(player.getUuid())) {
            return true;
        }
        travelToBase(world.ownerUserId, player);
        return true;
    }

    /** 帰還ゲート・星標・挑戦ゲートの操作エンティティかを判定する（AttackActions / ActionRing の優先判定用）。 */
    public boolean isReturnPortalInteraction(Entity entity) {
        if (entity == null || entity.isRemoved()) return false;
        return returnInteractions.contains(entity)
                || obeliskInteractions.contains(entity)
                || gateInteractions.contains(entity);
    }

    /** 左クリックで帰還ゲート・星標・挑戦ゲートに触れた場合の処理。 */
    public boolean handleLeftClick(Player player, Entity target) {
        if (!isReturnPortalInteraction(target)) return false;
        return handleInteraction(player, target);
    }

    private boolean handleInteraction(Player player, Entity target) {
        StellaUserWorld world = worldOf(player.getInstance());
        if (StellaSeedTransfer.isLoading(player)) return false;
        if (world == null || world.disposed) return false;
        StellaHubReturnPortal portal = world.returnPortal;
        if (portal != null && portal.matchesInteraction(target)) {
            returnToBase(world, player);
            return true;
        }
        for (SectorNode node : world.obelisks.values()) {
            if (node.interaction == target) {
                openSectorObeliskMenu(world, node, player);
                return true;
            }
            ChallengeGate gate = node.activeGate;
            if (gate != null && gate.matchesInteraction(target)) {
                gate.enter(player);
                return true;
            }
        }
        return false;
    }

    private void openSectorObeliskMenu(StellaUserWorld world, SectorNode node, Player player) {
        StellaSeedChallenges activeChallenges = challenges;
        StellaSeedMapTemplates.TemplateSource preview = activeChallenges == null
                ? null : activeChallenges.previewTemplate(node.area);
        StellaRitualMenu.open(player, node, preview, settlement, () -> openMap(player), () -> {
            if (!canUseMap(player, world)) return false;
            if (activeChallenges == null) {
                sendSystem(player, Component.text("現在ステラシード挑戦システムが準備中です。", NamedTextColor.RED));
                return false;
            }
            return true;
        }, loadout -> {
            if (!canUseMap(player, world) || activeChallenges == null) return;
            node.openChallengeGate(loadout.tier(), loadout, gateInteractions, (gate, entrant) ->
                    activeChallenges.enterFromGate(entrant, gate, world.generation,
                            () -> node.entered(gate, entrant, gateInteractions)));
            world.activeObeliskSectors.add(node.sector);
            player.playSound(Sound.sound(Key.key("minecraft:block.portal.trigger"),
                    Sound.Source.AMBIENT, 0.55f, 1.3f), Sound.Emitter.self());
            sendSystem(player, Component.text(
                    node.area.displayName() + "（Tier." + loadout.tier()
                            + " / 許容死亡 " + loadout.allowedDeaths()
                            + "回）の開拓ゲートを星標の横に 30 秒間展開しました。触れて突入してください。",
                    NamedTextColor.AQUA));
        }, msg -> sendSystem(player, msg));
    }

    @Override
    public int onSectorCleared(UUID ownerUserId, long expectedGeneration, int sectorX, int sectorZ) {
        if (closed || ownerUserId == null) return 0;
        SectorCoord cleared = new SectorCoord(sectorX, sectorZ);
        AtomicLong ownerLock = ownerGeneration(ownerUserId);
        List<SectorCoord> newlyUnlocked = new ArrayList<>();
        StellaUserWorld loaded;
        synchronized (ownerLock) {
            // /stellaseed delete 後の古い挑戦クリアで削除済みデータが復活しないよう世代と存在を検証する。
            if (ownerLock.get() != expectedGeneration) return 0;
            loaded = byOwner.get(ownerUserId);
            if (loaded == null && !persistence.persistedSeeds.containsKey(ownerUserId)) return 0;

            // 攻略したプレイヤーの個人データには触れず、入場したワールドの所有者のみを更新する。
            long seed = loaded != null ? loaded.seed : persistence.persistedSeeds.get(ownerUserId);
            Set<SectorCoord> unlockedSet = new LinkedHashSet<>(loaded != null ? loaded.unlockedSectors
                    : persistence.persistedUnlocked.getOrDefault(ownerUserId, Set.of()));
            Set<SectorCoord> clearedSet = new LinkedHashSet<>(loaded != null ? loaded.clearedSectors
                    : persistence.persistedCleared.getOrDefault(ownerUserId, Set.of()));
            if (!unlockedSet.contains(cleared) || !clearedSet.add(cleared)) return 0;
            for (SectorCoord neighbor : cleared.neighbors(seed)) {
                if (unlockedSet.add(neighbor)) {
                    newlyUnlocked.add(neighbor);
                }
            }
            String ownerName = loaded != null ? loaded.ownerName : persistence.fallbackOwnerName(ownerUserId);
            saveOwnerProgress(ownerUserId, ownerName, seed, unlockedSet, clearedSet,
                    loaded != null ? loaded.sectorAreas : null);
            if (loaded != null && !loaded.disposed) {
                loaded.clearedSectors.add(cleared);
                loaded.unlockedSectors.addAll(unlockedSet);
                loaded.progressMutationSeq.incrementAndGet();
            }
        }
        if (loaded == null || loaded.disposed || !loaded.ready || loaded.instance == null) return newlyUnlocked.size();

        final StellaUserWorld targetWorld = loaded;
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            if (closed || targetWorld.disposed || targetWorld.instance == null) return;
            SectorNode clearedNode = targetWorld.obelisks.get(cleared);
            if (clearedNode != null) {
                clearedNode.markCleared();
                targetWorld.invalidateMap();
            }
            if (newlyUnlocked.isEmpty()) return;
            expandLoadedWorldForSectors(targetWorld, newlyUnlocked);
        });
        return newlyUnlocked.size();
    }

    private CompletableFuture<SectorNode> ensureSectorLoadedAsync(StellaUserWorld world, SectorCoord sector, boolean urgent) {
        InstanceContainer instance = world.instance;
        if (instance == null || world.disposed || SectorCoord.ORIGIN.equals(sector)) {
            return CompletableFuture.completedFuture(null);
        }
        SectorNode existing = world.obelisks.get(sector);
        if (existing != null && isSectorFullyGenerated(world, sector)) {
            return CompletableFuture.completedFuture(existing);
        }
        CompletableFuture<SectorNode> result;
        synchronized (world.inFlightLoads) {
            CompletableFuture<SectorNode> inFlight = world.inFlightLoads.get(sector);
            if (inFlight != null) {
                if (urgent) {
                    world.urgentSectors.add(sector);
                    StellaTerraGenerator.wakeWorker();
                }
                return inFlight;
            }
            result = new CompletableFuture<>();
            world.inFlightLoads.put(sector, result);
            if (urgent) {
                world.urgentSectors.add(sector);
                StellaTerraGenerator.wakeWorker();
            }
        }
        List<Long> targetChunks = new ArrayList<>();
        if (urgent) StellaTerraGenerator.beginUrgent();
        try {
            // SECTOR_SIZE=20・SECTOR_HALF=10 のため外周バリア列（min-1/max+1）も本体チャンク内に必ず収まる。
            for (int cx = sector.minChunkX(); cx <= sector.maxChunkX(); cx++) {
                for (int cz = sector.minChunkZ(); cz <= sector.maxChunkZ(); cz++) {
                    long ck = StellaTerraGenerator.chunkKey(cx, cz);
                    if (!instance.isChunkLoaded(cx, cz) || !world.generatedChunks.contains(ck)) {
                        targetChunks.add(ck);
                    }
                }
            }
            CompletableFuture<Void> all = loadChunksSequentially(world, instance, targetChunks, true);
            ServerExceptions.observe("StellaSeedWorlds#loadSector:" + world.ownerUserId + ":" + sector.serialize(), all);
            all.whenComplete((ignored, failure) -> {
                if (urgent) StellaTerraGenerator.endUrgent();
                Consumer<Boolean> finishOnTick = areaReady -> MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    SectorNode built = null;
                    try {
                        if (failure != null || !areaReady || isAborted(world) || world.instance != instance) {
                            world.loadRetryAfter.put(sector, System.nanoTime() + TimeUnit.SECONDS.toNanos(5));
                            return;
                        }
                        world.barriers.enqueueSync(instance, world.unlockedSectors, world.spawn,
                                Set.of(sector), instance.getPlayers());
                        ensureObelisksForSectors(world, List.of(sector), true);
                        if (!targetChunks.isEmpty()) {
                            sendChunksToViewers(instance, targetChunks);
                        }
                        built = world.obelisks.get(sector);
                        if (built == null) world.loadRetryAfter.put(sector, System.nanoTime() + TimeUnit.SECONDS.toNanos(5));
                        else world.loadRetryAfter.remove(sector);
                    } catch (Throwable tickFailure) {
                        world.loadRetryAfter.put(sector, System.nanoTime() + TimeUnit.SECONDS.toNanos(5));
                        ServerExceptions.report("StellaSeedWorlds#finishLoadSector:" + world.ownerUserId + ":" + sector.serialize(), tickFailure);
                    } finally {
                        synchronized (world.inFlightLoads) {
                            world.inFlightLoads.remove(sector, result);
                            world.urgentSectors.remove(sector);
                        }
                        result.complete(built);
                    }
                });
                if (failure == null && !isAborted(world) && world.instance == instance
                        && !world.hasResolvedArea(sector)) {
                    // 未キャッシュの地形分類は裏スレッドで済ませてから tick へ渡し、星標生成時の同期計算を防ぐ。
                    try {
                        loader.execute(() -> {
                            boolean resolved = false;
                            try {
                                if (!isAborted(world)) {
                                    world.resolveArea(sector);
                                    persistResolvedAreas(world);
                                    resolved = !isAborted(world);
                                }
                            } catch (RuntimeException areaFailure) {
                                ServerExceptions.report("StellaSeedWorlds#resolveSectorArea:"
                                        + world.ownerUserId + ":" + sector.serialize(), areaFailure);
                            } finally {
                                finishOnTick.accept(resolved);
                            }
                        });
                        return;
                    } catch (RejectedExecutionException stopped) {
                        if (!closed) {
                            ServerExceptions.report("StellaSeedWorlds#resolveSectorAreaQueue:"
                                    + world.ownerUserId + ":" + sector.serialize(), stopped);
                        }
                        finishOnTick.accept(false);
                        return;
                    }
                }
                finishOnTick.accept(failure == null && !isAborted(world));
            });
        } catch (RuntimeException syncFailure) {
            if (urgent) StellaTerraGenerator.endUrgent();
            synchronized (world.inFlightLoads) {
                world.inFlightLoads.remove(sector, result);
                world.urgentSectors.remove(sector);
            }
            world.loadRetryAfter.put(sector, System.nanoTime() + TimeUnit.SECONDS.toNanos(5));
            ServerExceptions.report("StellaSeedWorlds#loadSectorSync:" + world.ownerUserId + ":" + sector.serialize(), syncFailure);
            result.complete(null);
        }
        return result;
    }

    /** 複数チャンクを一斉投入せず 1 チャンクずつ連鎖ロードし、直前に空チャンク完了と競合しても確実に再生成する。 */
    private CompletableFuture<Void> loadChunksSequentially(
            StellaUserWorld world, InstanceContainer instance, List<Long> chunkKeys, boolean sendEach) {
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (long ck : chunkKeys) {
            int cx = (int) (ck >> 32);
            int cz = (int) ck;
            chain = chain.thenCompose(ignored -> loadTerrainChunkSafely(world, instance, cx, cz, ck, sendEach));
        }
        return chain;
    }

    /** 未解放時の空チャンクが直前に完了していても tick スレッド上で安全にアンロードしてから Terra 生成する。 */
    private CompletableFuture<Void> loadTerrainChunkSafely(
            StellaUserWorld world, InstanceContainer instance, int cx, int cz, long ck, boolean sendAfter) {
        CompletableFuture<Void> step = new CompletableFuture<>();
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            try {
                if (closed || world.disposed || world.instance != instance) {
                    step.complete(null);
                    return;
                }
                if (world.generatedChunks.contains(ck) && instance.isChunkLoaded(cx, cz)) {
                    if (sendAfter) sendChunkToViewers(instance, cx, cz);
                    step.complete(null);
                    return;
                }
                if (!world.generatedChunks.contains(ck) && instance.isChunkLoaded(cx, cz)) {
                    if (isChunkOccupied(instance, cx, cz)) {
                        step.complete(null);
                        return;
                    }
                    instance.unloadChunk(cx, cz);
                    world.barriers.onChunkUnloaded(cx, cz);
                }
                instance.loadChunk(cx, cz).whenComplete((chunk, failure) -> {
                    if (failure != null) {
                        step.completeExceptionally(failure);
                        return;
                    }
                    if (sendAfter && chunk != null && !closed && !world.disposed && world.instance == instance) {
                        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                            try {
                                if (!closed && !world.disposed && world.instance == instance) {
                                    sendChunkToViewers(instance, cx, cz);
                                }
                                step.complete(null);
                            } catch (Throwable sendFailure) {
                                step.completeExceptionally(sendFailure);
                            }
                        });
                    } else {
                        step.complete(null);
                    }
                });
            } catch (Throwable tickFailure) {
                step.completeExceptionally(tickFailure);
            }
        });
        return step;
    }

    private static void sendChunkToViewers(InstanceContainer instance, int cx, int cz) {
        Chunk chunk = instance.getChunk(cx, cz);
        if (chunk == null || !chunk.isLoaded()) return;
        for (Player viewer : instance.getPlayers()) {
            if (!viewer.isOnline() || viewer.isRemoved()) continue;
            int radius = viewer.effectiveViewDistance();
            Pos pos = viewer.getPosition();
            if (Math.abs(cx - pos.chunkX()) <= radius && Math.abs(cz - pos.chunkZ()) <= radius) {
                viewer.sendChunk(chunk);
            }
        }
    }

    private static void sendChunksToViewers(InstanceContainer instance, Collection<Long> chunkKeys) {
        for (Player viewer : instance.getPlayers()) {
            if (!viewer.isOnline() || viewer.isRemoved()) continue;
            int radius = viewer.effectiveViewDistance();
            Pos pos = viewer.getPosition();
            int vcx = pos.chunkX();
            int vcz = pos.chunkZ();
            for (long ck : chunkKeys) {
                int cx = (int) (ck >> 32);
                int cz = (int) ck;
                if (Math.abs(cx - vcx) <= radius && Math.abs(cz - vcz) <= radius) {
                    Chunk chunk = instance.getChunk(cx, cz);
                    if (chunk != null && chunk.isLoaded()) viewer.sendChunk(chunk);
                }
            }
        }
    }

    private static boolean isChunkOccupied(Instance instance, int cx, int cz) {
        for (Player p : instance.getPlayers()) {
            Pos pos = p.getPosition();
            if (pos.chunkX() == cx && pos.chunkZ() == cz) return true;
        }
        return false;
    }

    /** 管理者コマンド: 指定数の未攻略エリアを最前線から順に攻略済みにする（チャンクは全読込せず即時反映）。 */
    public ClearResult clearAreasCount(UUID ownerUserId, int count) {
        if (ownerUserId == null) return new ClearResult(0, 0, 0, 0, "対象が見つかりません。");
        int targetCount = Math.clamp(count, 1, 2000);
        AtomicLong ownerLock = ownerGeneration(ownerUserId);
        List<SectorCoord> clearedNow = new ArrayList<>();
        List<SectorCoord> newlyUnlocked = new ArrayList<>();
        int totalCleared;
        int totalUnlocked;
        StellaUserWorld loaded;
        synchronized (ownerLock) {
            loaded = byOwner.get(ownerUserId);
            if (loaded == null && !persistence.persistedSeeds.containsKey(ownerUserId)) {
                return new ClearResult(0, 0, 0, 0, "対象のステラシードデータが存在しません。");
            }
            long seed = loaded != null ? loaded.seed : persistence.persistedSeeds.get(ownerUserId);
            Set<SectorCoord> unlockedSet = new LinkedHashSet<>(loaded != null ? loaded.unlockedSectors
                    : persistence.persistedUnlocked.getOrDefault(ownerUserId, Set.of()));
            Set<SectorCoord> clearedSet = new LinkedHashSet<>(loaded != null ? loaded.clearedSectors
                    : persistence.persistedCleared.getOrDefault(ownerUserId, Set.of()));
            if (clearedSet.add(SectorCoord.ORIGIN)) unlockedSet.add(SectorCoord.ORIGIN);
            if (unlockedSet.size() <= 1) unlockedSet.addAll(SectorCoord.ORIGIN.neighbors(seed));

            // O(N log N): 深さ順の優先度キューで未攻略最前線を高速選択する。
            var queue = new PriorityQueue<SectorCoord>(
                    Comparator.comparingInt(SectorCoord::depth)
                            .thenComparingInt(SectorCoord::x)
                            .thenComparingInt(SectorCoord::z));
            var queued = new HashSet<SectorCoord>();
            for (SectorCoord c : unlockedSet) {
                if (!SectorCoord.ORIGIN.equals(c) && !clearedSet.contains(c) && queued.add(c)) {
                    queue.add(c);
                }
            }
            for (int i = 0; i < targetCount && !queue.isEmpty(); i++) {
                SectorCoord next = queue.poll();
                if (!clearedSet.add(next)) {
                    i--;
                    continue;
                }
                clearedNow.add(next);
                for (SectorCoord neighbor : next.neighbors(seed)) {
                    if (unlockedSet.add(neighbor)) {
                        newlyUnlocked.add(neighbor);
                        if (!SectorCoord.ORIGIN.equals(neighbor) && !clearedSet.contains(neighbor) && queued.add(neighbor)) {
                            queue.add(neighbor);
                        }
                    }
                }
            }
            totalCleared = Math.max(0, clearedSet.size() - 1);
            totalUnlocked = Math.max(0, unlockedSet.size() - 1);
            String ownerName = loaded != null ? loaded.ownerName : persistence.fallbackOwnerName(ownerUserId);
            saveOwnerProgress(ownerUserId, ownerName, seed, unlockedSet, clearedSet,
                    loaded != null ? loaded.sectorAreas : null);
            if (loaded != null && !loaded.disposed) {
                loaded.clearedSectors.addAll(clearedSet);
                loaded.unlockedSectors.addAll(unlockedSet);
                loaded.progressMutationSeq.incrementAndGet();
            }
        }
        if (loaded != null && !loaded.disposed && loaded.ready && loaded.instance != null) {
            final StellaUserWorld targetWorld = loaded;
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                if (closed || targetWorld.disposed) return;
                for (SectorCoord c : clearedNow) {
                    SectorNode node = targetWorld.obelisks.get(c);
                    if (node != null) node.markCleared();
                }
                if (!newlyUnlocked.isEmpty()) {
                    expandLoadedWorldForSectors(targetWorld, newlyUnlocked);
                } else {
                    targetWorld.invalidateMap();
                }
            });
        }
        String msg = clearedNow.size() + " エリアを攻略済みにしました（新規解放 " + newlyUnlocked.size()
                + " / 合計攻略 " + totalCleared + " / 解放 " + totalUnlocked + "）。";
        return new ClearResult(clearedNow.size(), newlyUnlocked.size(), totalCleared, totalUnlocked, msg);
    }

    /** 管理者コマンド: 視点先のエリア（測量卓の模型・星標・地形）を攻略済みにする。 */
    public ClearResult clearLookedArea(Player actor) {
        if (actor == null || !actor.isOnline()) return new ClearResult(0, 0, 0, 0, "プレイヤーが見つかりません。");
        StellaUserWorld world = worldOf(actor.getInstance());
        if (world == null || !world.ready || world.disposed) {
            return new ClearResult(0, 0, 0, 0, "ステラシード内で実行してください。");
        }
        SectorCoord target = null;
        // 1) 測量卓の模型に照準を合わせている場合。
        StellaTableAim aim = tableAim(actor, actor.getPosition());
        if (aim != null && aim.model() != null && !aim.model().isCluster() && !aim.model().hub()) {
            target = aim.model().sector();
        }
        // 2) ワールド内の星標・地面を視線レイキャスト（最大 256 ブロック）。
        if (target == null) {
            Pos eye = actor.getPosition().add(0, actor.getEyeHeight(), 0);
            Vec dir = eye.direction();
            double bestDist = 256.0;
            for (SectorNode node : world.obelisks.values()) {
                Vec to = node.origin.add(0, 2.2, 0).asVec().sub(eye);
                double proj = to.dot(dir);
                if (proj < 0 || proj > bestDist) continue;
                double perpSq = to.sub(dir.mul(proj)).lengthSquared();
                if (perpSq <= 3.2 * 3.2) {
                    bestDist = proj;
                    target = node.sector;
                }
            }
            if (target == null) {
                var instance = world.instance;
                for (double dist = 1.5; dist <= 256.0; dist += 1.0) {
                    Pos p = eye.add(dir.mul(dist));
                    if (!instance.isChunkLoaded(p.chunkX(), p.chunkZ())) continue;
                    var block = instance.getBlock(p);
                    if (!block.air() && !StellaTerrainSurface.isVegetationOrCanopy(block)) {
                        if (world.table.covers(world.spawn, p.withY(world.spawn.y()))) continue;
                        SectorCoord sc = SectorCoord.ofBlock(p.blockX(), p.blockZ());
                        if (!SectorCoord.ORIGIN.equals(sc)) target = sc;
                        break;
                    }
                }
            }
        }
        if (target == null) {
            return new ClearResult(0, 0, 0, 0, "視点先に攻略可能なエリアが見つかりません。測量卓の模型か星標に照準を合わせてください。");
        }
        if (SectorCoord.ORIGIN.equals(target)) {
            return new ClearResult(0, 0, 0, 0, "中央広場は攻略対象外です。");
        }
        if (!world.unlockedSectors.contains(target)) {
            return new ClearResult(0, 0, 0, 0, "区画 (" + target.x() + ", " + target.z() + ") はまだ未解放です。");
        }
        if (world.clearedSectors.contains(target)) {
            return new ClearResult(0, 0, 0, 0, "区画 (" + target.x() + ", " + target.z() + ") は既に攻略済みです。");
        }
        int unlocked = onSectorCleared(world.ownerUserId, world.generation, target.x(), target.z());
        int totalCleared = Math.max(0, world.clearedSectors.size() - 1);
        int totalUnlocked = Math.max(0, world.unlockedSectors.size() - 1);
        String name = world.areaOfNonBlocking(target).displayName();
        return new ClearResult(1, unlocked, totalCleared, totalUnlocked,
                name + " (" + target.x() + ", " + target.z() + ") を攻略済みにしました（新規解放 " + unlocked
                        + " / 合計攻略 " + totalCleared + "）。");
    }

    private void expandLoadedWorldForSectors(StellaUserWorld world, List<SectorCoord> newlyUnlocked) {
        InstanceContainer instance = world.instance;
        if (instance == null || world.disposed) return;

        // 新規解放された全区画の地形種別を裏スレッドで解決し、測量卓・地図の更新で tick を止めない。
        scheduleMissingAreasAsync(world, newlyUnlocked);

        // オンラインのプレイヤーから 2 区画以内の新規解放のみ即時生成し、遠方はオンデマンドに任せる。
        List<SectorCoord> nearby = new ArrayList<>();
        var players = instance.getPlayers();
        for (SectorCoord sector : newlyUnlocked) {
            for (Player p : players) {
                SectorCoord here = world.location(p.getPosition());
                if (Math.abs(sector.x() - here.x()) <= 2 && Math.abs(sector.z() - here.z()) <= 2) {
                    nearby.add(sector);
                    break;
                }
            }
        }
        world.table.notifyUnlocked(newlyUnlocked);
        world.invalidateMap();

        if (nearby.isEmpty()) {
            for (Player viewer : List.copyOf(players)) {
                if (!viewer.isOnline()) continue;
                viewer.playSound(Sound.sound(Key.key("minecraft:block.beacon.power_select"),
                        Sound.Source.AMBIENT, 0.75f, 1.25f), Sound.Emitter.self());
                sendSystem(viewer, Component.text(
                        "新たに " + newlyUnlocked.size() + " か所の星標が解放されました。",
                        NamedTextColor.GOLD));
            }
            return;
        }

        // 近傍の新規解放セクターは inFlightLoads 経由で 1 セクターずつ連鎖生成し、裏先読みとの競合を防ぐ。
        CompletableFuture<Void> all = CompletableFuture.completedFuture(null);
        for (SectorCoord sector : nearby) {
            all = all.thenCompose(ignored -> {
                if (closed || world.disposed || world.instance != instance) {
                    return CompletableFuture.completedFuture(null);
                }
                return ensureSectorLoadedAsync(world, sector, false).thenApply(node -> null);
            });
        }
        ServerExceptions.observe("StellaSeedWorlds#expandSectors:" + world.ownerUserId, all);
        all.whenComplete((ignored, failure) -> MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            if (closed || world.disposed || world.instance != instance) return;
            world.barriers.enqueueSync(instance, world.unlockedSectors, world.spawn, nearby, instance.getPlayers());
            ensureObelisksForSectors(world, nearby, true);
            for (Player viewer : List.copyOf(instance.getPlayers())) {
                if (!viewer.isOnline()) continue;
                viewer.playSound(Sound.sound(Key.key("minecraft:block.beacon.power_select"),
                        Sound.Source.AMBIENT, 0.75f, 1.25f), Sound.Emitter.self());
                sendSystem(viewer, Component.text(
                        "新たに " + newlyUnlocked.size() + " か所の星標が解放されました。",
                        NamedTextColor.GOLD));
                if (BedrockInventoryBridge.isBedrock(viewer)) {
                    world.barriers.syncBedrockFakeWall(instance, world.unlockedSectors,
                            world.unlockedVersion.get(), viewer, true);
                }
            }
        }));
    }

    @Override
    public void closeChallengeGate(UUID owner, int sectorX, int sectorZ, UUID runToken) {
        StellaUserWorld world = byOwner.get(owner);
        if (world == null) return;
        SectorNode node = world.obelisks.get(new SectorCoord(sectorX, sectorZ));
        if (node != null) node.closeIfCurrent(runToken, gateInteractions);
    }

    @Override
    public void returnToSector(Player player, UUID ownerUserId, String ownerName, int sectorX, int sectorZ) {
        if (closed || player == null || !player.isOnline() || StellaSeedTransfer.isLoading(player)) return;
        boolean allowAdmin = sessions.worldManagementReady(player) && sessions.gameplay(player) == null;
        // 無人回収を挟んでも、ワールド再生成後の星標から安全な着地位置を引き直す。
        enterInternal(player, ownerUserId, ownerName, allowAdmin, new SectorCoord(sectorX, sectorZ));
    }

    private static Pos landing(StellaUserWorld world, SectorCoord sector) {
        SectorNode node = sector == null ? null : world.obelisks.get(sector);
        InstanceContainer instance = world.instance;
        if (node != null && instance != null
                && instance.isChunkLoaded(node.returnPos.chunkX(), node.returnPos.chunkZ())) {
            return node.returnPos;
        }
        return world.spawn;
    }

    /** ロード済み・保存済みのステラシード所有者一覧を安定した順で返す（タブ補完用）。 */
    public List<KnownOwner> knownOwners() {
        return persistence.buildKnownOwners(byOwner);
    }

    /** 指定ユーザーのステラシード領域および保存データを削除し、滞在中のプレイヤーを拠点へ退避する。 */
    public DeleteResult deleteWorld(UUID ownerUserId) {
        if (ownerUserId == null) return new DeleteResult(false, 0);
        AtomicLong ownerLock = ownerGeneration(ownerUserId);
        boolean existed = false;
        StellaUserWorld loaded;
        synchronized (ownerLock) {
            // 先に世代番号を進めて進行中の生成・待機タスクをすべてキャンセルし、再作成やメタ復活を防ぐ。
            ownerLock.incrementAndGet();
            loaded = byOwner.remove(ownerUserId);
            if (loaded != null) {
                existed = true;
            }
            if (persistence.deleteOwner(ownerUserId, loaded != null ? loaded.seed : null)) {
                existed = true;
            }
            viewStore.deleteOwner(ownerUserId);
        }

        // ロード中の待機セッションは UserWorld 登録前であっても無条件に解除する。
        if (loadingOverlay.cancelOwner(ownerUserId, player -> sendSystem(player, Component.text(
                "管理操作によりステラシード領域が削除されたため、生成を中断しました。", NamedTextColor.YELLOW)))) {
            existed = true;
        }

        StellaSeedTransfer.cancelOwner(ownerUserId);
        StellaSeedChallenges activeChallenges = challenges;
        if (activeChallenges != null) {
            activeChallenges.cancelOwnerRuns(ownerUserId);
        }

        int evacuated = loaded != null ? disposeAndEvacuateWorld(loaded) : 0;
        return new DeleteResult(existed, evacuated);
    }

    /** 対象オーナー（userId）のステラシード個人空間へ入場する（通常プレイヤー向け）。 */
    public boolean enter(Player player, UUID ownerUserId, String ownerName) {
        return enterInternal(player, ownerUserId, ownerName, false, null);
    }

    /** 管理コマンド（/stellaseed tp）向け入場。管理者キャラクター（mode=2）からも入場できる。 */
    public boolean enterAdmin(Player player, UUID ownerUserId, String ownerName) {
        return enterInternal(player, ownerUserId, ownerName, true, null);
    }

    private boolean enterInternal(
            Player player,
            UUID ownerUserId,
            String ownerName,
            boolean allowAdminAccount,
            SectorCoord returnSector) {
        if (closed || player == null || ownerUserId == null || !player.isOnline() || player.isDead()) return false;
        if (validSession(player, allowAdminAccount) == null || StellaSeedTransfer.isLoading(player)) return false;
        long now = System.nanoTime();
        Long until = enterCooldown.get(player.getUuid());
        if (returnSector == null && until != null && now < until) return false;

        StellaSeedTransfer transfer = StellaSeedTransfer.begin(player, sessions, messages, ownerUserId, success -> {
            StellaLoadingOverlay.Session loading = loadingOverlay.get(player.getUuid());
            if (loading != null && loading.player == player) loadingOverlay.finish(player, loading, success);
            if (!success) enterCooldown.remove(player.getUuid());
        });
        if (transfer == null) return false;
        enterCooldown.put(player.getUuid(), now + RETURN_COOLDOWN_NANOS);
        long expectedGeneration = currentGeneration(ownerUserId);

        StellaUserWorld existing = byOwner.get(ownerUserId);
        if (existing != null && existing.ready && !existing.disposed && existing.generation == expectedGeneration) {
            existing.ownerName = ownerName != null && !ownerName.isBlank() ? ownerName : existing.ownerName;
            transferInto(player, transfer, existing, landing(existing, returnSector), true);
            return true;
        }

        String safeOwnerName = ownerName == null || ownerName.isBlank()
                ? persistence.fallbackOwnerName(ownerUserId)
                : ownerName;
        boolean firstCreation = persistence.isFirstCreation(ownerUserId);
        StellaLoadingOverlay.Session loading = loadingOverlay.start(player, ownerUserId, safeOwnerName, firstCreation);

        var future = CompletableFuture.supplyAsync(
                () -> getOrCreateWorld(ownerUserId, safeOwnerName, expectedGeneration), loader);
        ServerExceptions.observe("StellaSeedWorlds#enter:" + ownerUserId, future);
        future.whenComplete((world, failure) -> MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            if (closed || !transfer.permitted() || currentGeneration(ownerUserId) != expectedGeneration) {
                transfer.finish(false);
                return;
            }
            if (failure != null || world == null || world.disposed) {
                transfer.finish(false);
                sendSystem(player, Component.text(
                        "ステラシードを読み込めませんでした。時間をおいてもう一度お試しください。", NamedTextColor.RED));
                if (returnSector != null) travelToBase(ownerUserId, player);
                return;
            }
            loading.world = world;
            transferInto(player, transfer, world, landing(world, returnSector), false);
        }));
        return true;
    }

    private PlayerSessions.Session validSession(Player player, boolean allowAdminAccount) {
        return allowAdminAccount
                ? (sessions.worldManagementReady(player) ? sessions.get(player) : null)
                : sessions.gameplay(player);
    }

    private AtomicLong ownerGeneration(UUID ownerUserId) {
        return ownerGenerations.computeIfAbsent(ownerUserId, ignored -> new AtomicLong());
    }

    private long currentGeneration(UUID ownerUserId) {
        AtomicLong gen = ownerGenerations.get(ownerUserId);
        return gen == null ? 0L : gen.get();
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        ticker.cancel();
        StellaSeedTransfer.close();
        loadingOverlay.closeAll();
        for (StellaUserWorld world : List.copyOf(byOwner.values())) {
            disposeWorld(world);
        }
        byOwner.clear();
        byInstance.clear();
        returnInteractions.clear();
        obeliskInteractions.clear();
        gateInteractions.clear();
        boundaryNoticeCooldown.clear();
        chunkWaitNoticeCooldown.clear();
        undergroundRescueCooldown.clear();
        enterCooldown.clear();
        loader.shutdownNow();
        persistence.close();
    }

    public static void registerPacketGate() {
        StellaSeedTransfer.registerPacketGate();
    }

    private void registerGlobalListeners() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerDisconnectEvent.class, event -> {
            Player player = event.getPlayer();
            UUID id = player.getUuid();
            loadingOverlay.finishPlayer(player);
            boundaryNoticeCooldown.remove(id);
            chunkWaitNoticeCooldown.remove(id);
            undergroundRescueCooldown.remove(id);
            enterCooldown.remove(id);
            for (StellaUserWorld world : byOwner.values()) {
                world.setDestination(id, null);
                world.tableHints.remove(id);
                world.table.forget(player);
                world.barriers.forgetPlayer(id);
                viewStore.saveIfDirty(world.ownerUserId);
                StellaHubReturnPortal portal = world.returnPortal;
                if (portal != null) {
                    portal.forget(player, false);
                }
                for (SectorNode node : world.obelisks.values()) {
                    node.forgetViewer(player);
                }
            }
        });
        events.addListener(PlayerEntityInteractEvent.class, event -> {
            if (event.getHand() != PlayerHand.MAIN) return;
            handleInteraction(event.getPlayer(), event.getTarget());
        });
        events.addListener(PlayerDeathEvent.class, event -> {
            Player player = event.getPlayer();
            StellaUserWorld world = worldOf(player.getInstance());
            if (world == null) return;
            world.barriers.forgetPlayer(player.getUuid());
            StellaHubReturnPortal portal = world.returnPortal;
            if (portal != null) portal.hide(player, true);
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                if (!player.isOnline() || !isStellaSeed(player.getInstance())) return;
                if (player.isDead()) {
                    if (world.spawn != null) player.setRespawnPoint(world.spawn);
                    // player.respawn() が PlayerRespawnEvent を発火し、そこから拠点帰還を行う。
                    player.respawn();
                }
            });
        });
        events.addListener(PlayerRespawnEvent.class, event -> {
            Player player = event.getPlayer();
            StellaUserWorld world = worldOf(player.getInstance());
            if (world == null) return;
            if (world.spawn != null) event.setRespawnPosition(world.spawn);
            world.barriers.forgetPlayer(player.getUuid());
            StellaHubReturnPortal portal = world.returnPortal;
            if (portal != null) portal.hide(player, true);
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                if (player.isOnline() && !player.isDead() && isStellaSeed(player.getInstance())) {
                    var travel = worlds.travel(player, Worlds.FIRST_WORLD);
                    ServerExceptions.observe("StellaSeedWorlds#respawnReturn", travel);
                }
            });
        });
    }

    private RegistryKey<Biome> registerStellaSeedBiome() {
        var registry = MinecraftServer.getBiomeRegistry();
        RegistryKey<Biome> existing = registry.getKey(STELLA_BIOME_KEY);
        if (existing != null) return existing;
        Biome biome = Biome.builder()
                .precipitation(false)
                .temperature(0.7f)
                .downfall(0.4f)
                .setAttribute(EnvironmentAttribute.FOG_COLOR, new Color(SHADER_FOG_COLOR_RGB))
                .setAttribute(EnvironmentAttribute.FOG_START_DISTANCE, 16.0f)
                .setAttribute(EnvironmentAttribute.FOG_END_DISTANCE, 28.0f)
                .setAttribute(EnvironmentAttribute.SKY_FOG_END_DISTANCE, 32.0f)
                .setAttribute(EnvironmentAttribute.SKY_COLOR, new Color(0x1D3B53))
                .effects(BiomeEffects.builder()
                        .waterColor(new Color(0x287FA8))
                        .grassColor(new Color(0x63B37A))
                        .foliageColor(new Color(0x4CA36D))
                        .build())
                .build();
        return registry.register(STELLA_BIOME_KEY, biome);
    }

    /** 解放済み区画用バイオーム。空色と遠景霧が自然になじむ通常視界へ設定する。 */
    private RegistryKey<Biome> registerStellaSeedOpenBiome() {
        var registry = MinecraftServer.getBiomeRegistry();
        RegistryKey<Biome> existing = registry.getKey(STELLA_OPEN_BIOME_KEY);
        if (existing != null) return existing;
        Biome biome = Biome.builder()
                .precipitation(false)
                .temperature(0.7f)
                .downfall(0.4f)
                .setAttribute(EnvironmentAttribute.FOG_COLOR, new Color(0x9BC4E2))
                .setAttribute(EnvironmentAttribute.FOG_START_DISTANCE, 192.0f)
                .setAttribute(EnvironmentAttribute.FOG_END_DISTANCE, 384.0f)
                .setAttribute(EnvironmentAttribute.SKY_FOG_END_DISTANCE, 384.0f)
                .setAttribute(EnvironmentAttribute.SKY_COLOR, new Color(0x5E92C4))
                .effects(BiomeEffects.builder()
                        .waterColor(new Color(0x287FA8))
                        .grassColor(new Color(0x63B37A))
                        .foliageColor(new Color(0x4CA36D))
                        .build())
                .build();
        return registry.register(STELLA_OPEN_BIOME_KEY, biome);
    }

    private StellaSeedTerraPlatform platform() {
        StellaSeedTerraPlatform current = terraPlatform;
        if (current != null) return current;
        synchronized (platformLock) {
            if (terraPlatform == null) {
                terraPlatform = new StellaSeedTerraPlatform(terraDataFolder);
            }
            return terraPlatform;
        }
    }

    private StellaUserWorld getOrCreateWorld(UUID ownerUserId, String ownerName, long expectedGeneration) {
        AtomicLong ownerLock = ownerGeneration(ownerUserId);
        StellaUserWorld created;
        while (true) {
            StellaUserWorld existing;
            synchronized (ownerLock) {
                if (closed || ownerLock.get() != expectedGeneration) {
                    return null;
                }
                existing = byOwner.get(ownerUserId);
                if (existing == null || existing.disposed) {
                    long seed = persistence.resolveOrCreateSeed(ownerUserId);
                    Set<SectorCoord> cleared = new LinkedHashSet<>(
                            persistence.persistedCleared.getOrDefault(ownerUserId, Set.of()));
                    cleared.add(SectorCoord.ORIGIN);
                    Set<SectorCoord> unlocked = StellaOwnerPersistence.restoreUnlocked(
                            seed, persistence.persistedUnlocked.getOrDefault(ownerUserId, Set.of()), cleared);
                    Map<SectorCoord, StellaSeedArea> cachedAreas =
                            persistence.persistedSectorAreas.getOrDefault(ownerUserId, Map.of());
                    created = new StellaUserWorld(
                            ownerUserId, ownerName, expectedGeneration, seed, unlocked, cleared, cachedAreas,
                            viewStore, tablePackReady, bedrockTableV3Ready, this::scheduleMissingAreasAsync);
                    byOwner.put(ownerUserId, created);
                    break;
                }
            }
            // 既存の構築タスクが完了するまでロック外で待機する。
            existing.readyFuture.join();
            if (closed || existing.disposed || ownerLock.get() != expectedGeneration) {
                return null;
            }
            return existing;
        }
        try {
            if (closed || created.disposed || ownerLock.get() != expectedGeneration) {
                byOwner.remove(ownerUserId, created);
                disposeWorld(created);
                created.readyFuture.complete(null);
                return null;
            }
            if (!acquireInitPermit(initPermits, () -> created.phaseLabel = "生成待機中...")) {
                byOwner.remove(ownerUserId, created);
                disposeWorld(created);
                created.readyFuture.complete(null);
                return null;
            }
            try {
                if (closed || created.disposed || ownerLock.get() != expectedGeneration) {
                    byOwner.remove(ownerUserId, created);
                    disposeWorld(created);
                    created.readyFuture.complete(null);
                    return null;
                }
                initializeWorld(created);
            } finally {
                initPermits.release();
            }
            boolean aborted = false;
            boolean pendingMapRefresh = false;
            List<SectorCoord> pendingExpansion = List.of();
            List<SectorCoord> pendingClearedSync = List.of();
            List<SectorCoord> pendingMissingAreas = List.of();
            synchronized (ownerLock) {
                if (closed || created.disposed || ownerLock.get() != expectedGeneration) {
                    byOwner.remove(ownerUserId, created);
                    aborted = true;
                } else {
                    saveOwnerProgress(created.ownerUserId, created.ownerName, created.seed,
                            created.unlockedSectors, created.clearedSectors, created.sectorAreas);
                    // 初回 Terra ロードに時間がかかっても直後に idle 回収されないよう時刻を更新してから公開する。
                    created.lastOccupiedNanos = System.nanoTime();
                    created.progressPercent = 100;
                    created.phaseLabel = "テレポート中...";
                    created.ready = true;
                    pendingMapRefresh = created.progressMutationSeq.get() != created.preparedTableSeq;
                    // initializeWorld 実行中に onSectorCleared で追加された未生成セクターのうち近傍のみ後追い反映する。
                    List<SectorCoord> missing = new ArrayList<>();
                    List<SectorCoord> unresolvedAreas = new ArrayList<>();
                    for (SectorCoord sector : created.unlockedSectors) {
                        if (SectorCoord.ORIGIN.equals(sector)) continue;
                        if (!created.hasResolvedArea(sector)) {
                            unresolvedAreas.add(sector);
                        }
                        if (Math.abs(sector.x()) <= 1 && Math.abs(sector.z()) <= 1
                                && (!created.obelisks.containsKey(sector) || !isSectorFullyGenerated(created, sector))) {
                            missing.add(sector);
                        }
                    }
                    if (!missing.isEmpty()) pendingExpansion = missing;
                    if (!unresolvedAreas.isEmpty()) pendingMissingAreas = unresolvedAreas;
                    List<SectorCoord> unreflectedCleared = new ArrayList<>();
                    for (SectorCoord sector : created.clearedSectors) {
                        SectorNode existingNode = created.obelisks.get(sector);
                        if (existingNode != null && !existingNode.cleared) {
                            unreflectedCleared.add(sector);
                        }
                    }
                    if (!unreflectedCleared.isEmpty()) pendingClearedSync = unreflectedCleared;
                }
            }
            if (aborted) {
                disposeWorld(created);
                created.readyFuture.complete(null);
                return null;
            }
            if (!pendingMissingAreas.isEmpty()) {
                scheduleMissingAreasAsync(created, pendingMissingAreas);
            }
            if (pendingMapRefresh || !pendingExpansion.isEmpty() || !pendingClearedSync.isEmpty()) {
                List<SectorCoord> toExpand = pendingExpansion;
                List<SectorCoord> toMarkCleared = pendingClearedSync;
                StellaUserWorld finalWorld = created;
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (closed || finalWorld.disposed) return;
                    for (SectorCoord sector : toMarkCleared) {
                        SectorNode node = finalWorld.obelisks.get(sector);
                        if (node != null) node.markCleared();
                    }
                    finalWorld.invalidateMap();
                    if (!toExpand.isEmpty()) {
                        expandLoadedWorldForSectors(finalWorld, toExpand);
                    }
                });
            }
            created.readyFuture.complete(null);
            return created;
        } catch (Throwable failure) {
            byOwner.remove(ownerUserId, created);
            disposeWorld(created);
            created.readyFuture.completeExceptionally(failure);
            if (failure instanceof RuntimeException re) throw re;
            throw new IllegalStateException("ステラシード領域の初期化に失敗しました", failure);
        }
    }

    static boolean acquireInitPermit(Semaphore permits, Runnable onWaiting) {
        if (permits.tryAcquire()) return true;
        if (onWaiting != null) onWaiting.run();
        try {
            permits.acquire();
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void initializeWorld(StellaUserWorld world) {
        world.phaseLabel = "準備中...";
        world.progressPercent = 8;
        StellaSeedTerraPlatform platform = platform();
        if (isAborted(world)) return;
        ConfigPack pack = platform.overworldPack();
        long seed = world.seed;
        ChunkGenerator terraGenerator = pack.getGeneratorProvider().newInstance(pack);
        BiomeProvider biomeProvider = pack.getBiomeProvider();

        world.phaseLabel = "地形を準備中...";
        world.progressPercent = 18;
        int[] savedOffset = persistence.persistedLandOffsets.get(world.ownerUserId);
        int[] landOffset = savedOffset != null
                ? savedOffset
                : StellaTerrainSurface.findDryLandOffset(
                        platform, terraGenerator, biomeProvider, seed, () -> isAborted(world));
        if (isAborted(world)) return;
        if (savedOffset == null) {
            // オフセット未保存の旧データに古いキャッシュが残らないようリセットする。
            world.sectorAreas.clear();
        }
        AtomicLong ownerLock = ownerGeneration(world.ownerUserId);
        synchronized (ownerLock) {
            if (isAborted(world)) return;
            persistence.persistedLandOffsets.put(world.ownerUserId, landOffset);
        }
        viewStore.preloadOwner(world.ownerUserId, () -> isAborted(world));
        if (isAborted(world)) return;
        world.biomeProvider = biomeProvider;
        world.offsetChunkX = landOffset[0];
        world.offsetChunkZ = landOffset[1];
        StellaTerraGenerator generator = new StellaTerraGenerator(
                platform, pack, terraGenerator, biomeProvider, seed, landOffset[0], landOffset[1],
                stellaBiome, stellaOpenBiome, world::isChunkAllowed, world.generatedChunks,
                world::isUrgentChunk, () -> isAborted(world));
        world.generator = generator;

        // 初期チャンク生成・広場整地・バリア構築が完了するまで InstanceManager へ未登録のまま裏で組み上げ、
        // 生成中のロックや tick 巡回が他プレイヤーの MSPT へ波及するのを防ぐ。
        InstanceContainer instance = new InstanceContainer(UUID.randomUUID(), DimensionType.OVERWORLD);
        if (!instance.getCachedDimensionType().hasFixedTime() && instance.defaultClock() != null) {
            // 昼夜サイクルで霧色・空色が変化しないよう正午に固定する。
            instance.setTime(6000L);
            instance.defaultClock().pause();
            instance.refreshTime();
        }
        instance.setGenerator(generator);
        // WorldTransfer や Player#setInstance が視界内（最大数百チャンク）を一斉に同期生成して
        // タイムアウト・MSPT スパイクを起こすのを防ぐため、チャンク生成は StellaSeedWorlds が段階制御する。
        instance.enableAutoChunkLoad(false);
        synchronized (world) {
            if (isAborted(world)) {
                return;
            }
            world.instance = instance;
            byInstance.put(instance, world);
        }

        // 初期広場と直近の解放済みセクター本体（|x|,|z| <= 1、最大 16 チャンク）だけを近い順に先読みする。
        List<SectorCoord> initialSectors = world.initialSectors();
        List<Long> initialChunks = world.requiredInitialChunks(initialSectors);
        int totalChunks = Math.max(1, initialChunks.size());
        world.totalInitialChunks.set(totalChunks);
        world.phaseLabel = "チャンクを読み込み中...";
        world.progressPercent = 25;
        world.urgentChunks.addAll(initialChunks);
        StellaTerraGenerator.beginUrgent();
        try {
            for (long key : initialChunks) {
                if (isAborted(world)) return;
                int cx = (int) (key >> 32);
                int cz = (int) key;
                instance.loadChunk(cx, cz).join();
                int done = world.completedChunks.incrementAndGet();
                world.progressPercent = Math.min(92, 25 + (done * 67 / totalChunks));
                try {
                    Thread.sleep(4L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        } finally {
            world.urgentChunks.removeAll(initialChunks);
            StellaTerraGenerator.endUrgent();
        }
        if (isAborted(world)) return;

        world.phaseLabel = "星標と帰還ゲートを準備中...";
        world.progressPercent = 96;

        // 青空直下の地表高さを基準に原点広場（半径7）を一体整地し、
        // スポーン地点と帰還ゲートを必ず同じ高さ・真正面（5m先）へ配置する。
        int hubY = Math.max(StellaTerrainSurface.SEA_LEVEL + 1, StellaTerrainSurface.findOpenSkySurfaceY(instance, 0, 0));
        StellaTerrainSurface.buildOriginHubPlaza(instance, hubY - 1);
        world.spawn = new Pos(0.5, hubY, 0.5, 180f, 0f);

        // spawn 高さが確定してから、初期セクターのバリア壁と星標だけを構築する（遠方は段階生成で反映）。
        world.barriers.syncImmediate(instance, world.unlockedSectors, world.spawn, initialSectors);

        Pos returnOrigin = new Pos(0.5, hubY, -4.5, 0f, 0f);
        StellaHubReturnPortal createdPortal =
                new StellaHubReturnPortal(instance, returnOrigin, javaPackReady, world.ownerUserId);
        synchronized (world) {
            if (isAborted(world)) return;
            world.returnPortal = createdPortal;
        }
        ensureObelisksForSectors(world, initialSectors, false);
        SectorNode eastNode = world.obelisks.get(new SectorCoord(1, 0));
        world.table.ensureBasePlaced(instance, world.spawn, eastNode == null ? null : eastNode.origin);
        // 未保存の解放済み区画の地形種別をバックグラウンドで確定し、入場直後の測量卓・地図更新での tick 停止を防ぐ。
        world.precomputeMissingAreas(world.unlockedSectors, () -> isAborted(world));
        if (isAborted(world)) return;
        world.preparedTableSeq = world.progressMutationSeq.get();
        world.ensureTableData();
        JsonObject shopNpcMaster = masterData == null ? null : masterData.snapshot().npc(SHOP_NPC_TEMPLATE_ID);
        if (shopNpcMaster == null) {
            System.getLogger(StellaSeedWorlds.class.getName()).log(System.Logger.Level.WARNING,
                    "ステラ観測商人 NPC（" + SHOP_NPC_TEMPLATE_ID + "）のマスター定義が未配信のため配置を見送りました。");
        }
        attachInstanceListeners(world, instance);
        synchronized (world) {
            if (isAborted(world)) return;
            MinecraftServer.getInstanceManager().registerInstance(instance);
        }
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            StellaHubReturnPortal portal;
            InstanceContainer targetInstance;
            boolean shouldSpawnShop;
            synchronized (world) {
                if (closed || world.disposed) return;
                portal = world.returnPortal;
                targetInstance = world.instance;
                shouldSpawnShop = targetInstance != null && world.shopNpc == null && shopNpcMaster != null;
            }
            if (portal != null) {
                portal.mountInteraction(returnInteractions);
            }
            if (shouldSpawnShop) {
                Pos npcPos = new Pos(-3.5, hubY, -3.5, -45f, 0f);
                Worlds.DynamicNpc spawned = null;
                try {
                    spawned = worlds.spawnMasterNpc(
                            targetInstance, npcPos, SHOP_NPC_TEMPLATE_ID + ":" + world.ownerUserId, shopNpcMaster);
                } catch (RuntimeException failure) {
                    ServerExceptions.report("StellaSeedWorlds#spawnShopNpc:" + world.ownerUserId, failure);
                }
                if (spawned != null) {
                    boolean keep;
                    synchronized (world) {
                        keep = !closed && !world.disposed && world.instance == targetInstance && world.shopNpc == null;
                        if (keep) world.shopNpc = spawned;
                    }
                    if (!keep) worlds.despawnMasterNpc(spawned);
                }
            }
            if (!closed && !world.disposed) {
                for (SectorNode node : world.obelisks.values()) {
                    node.mountInteraction(obeliskInteractions);
                }
            }
        });
    }

    /** 指定した対象セクターのみに星標を構築する（1,000 区画の全走査を回避）。 */
    private void ensureObelisksForSectors(
            StellaUserWorld world, Collection<SectorCoord> candidates, boolean mountImmediately) {
        InstanceContainer instance = world.instance;
        BiomeProvider biomeProvider = world.biomeProvider;
        if (instance == null || biomeProvider == null || candidates == null || candidates.isEmpty()) return;
        boolean anyAdded = false;
        for (SectorCoord sector : candidates) {
            if (SectorCoord.ORIGIN.equals(sector)) continue;
            if (world.obelisks.containsKey(sector)) continue;
            if (!isSectorFullyGenerated(world, sector)) continue;
            if (mountImmediately && !world.hasResolvedArea(sector)) {
                // tick スレッド上で未キャッシュの地形計算を走らせず、裏解決完了後の再試行へ回す。
                scheduleMissingAreasAsync(world, List.of(sector));
                continue;
            }
            StellaSeedArea area = world.resolveArea(sector);
            boolean cleared = world.clearedSectors.contains(sector);
            SectorNode node = StellaSeedObelisks.buildSectorObelisk(
                    instance, world.ownerUserId, world.ownerName, sector, area, cleared, world.seed,
                    world.spawn.blockY() - 1, javaPackReady);
            world.obelisks.put(sector, node);
            for (SectorCoord side : sector.cardinalNeighbors()) {
                SectorNode adjacent = world.obelisks.get(side);
                Pos other = side.equals(SectorCoord.ORIGIN) ? world.spawn : adjacent == null ? null : adjacent.origin;
                if (other != null) {
                    boolean first = sector.x() < side.x() || sector.z() < side.z();
                    StellaSeedObelisks.connect(instance, world.seed, first ? node.origin : other,
                            first ? other : node.origin, sector.x() != side.x());
                }
            }
            anyAdded = true;
            if (mountImmediately) {
                node.mountInteraction(obeliskInteractions);
            }
        }
        if (anyAdded) world.invalidateMap();
    }

    private static boolean isSectorFullyGenerated(StellaUserWorld world, SectorCoord sector) {
        InstanceContainer instance = world.instance;
        if (instance == null) return false;
        for (int cx = sector.minChunkX(); cx <= sector.maxChunkX(); cx++) {
            for (int cz = sector.minChunkZ(); cz <= sector.maxChunkZ(); cz++) {
                if (!world.generatedChunks.contains(StellaTerraGenerator.chunkKey(cx, cz))
                        || !instance.isChunkLoaded(cx, cz)) {
                    return false;
                }
            }
        }
        return true;
    }

    private void attachInstanceListeners(StellaUserWorld world, InstanceContainer instance) {
        EventNode<InstanceEvent> node = EventNode.type("stella-seed-" + world.ownerUserId, EventFilter.INSTANCE);
        node.addListener(PlayerMoveEvent.class, event -> onMove(world, event));
        node.addListener(RemoveEntityFromInstanceEvent.class, event -> {
            if (event.getEntity() instanceof Player player) {
                // 実際に別ワールドへ離脱したタイミングでだけ視覚キャッシュを片付ける。
                world.setDestination(player.getUuid(), null);
                world.tableHints.remove(player.getUuid());
                world.table.forget(player);
                world.barriers.forgetPlayer(player.getUuid());
                StellaHubReturnPortal portal = world.returnPortal;
                if (portal != null) {
                    portal.forget(player, true);
                }
                for (SectorNode obelisk : world.obelisks.values()) {
                    obelisk.forgetViewer(player);
                }
                if (player.isOnline()) {
                    // 拠点帰還直後のチャンク送信バーストと大型のコマンドツリー再送が同一 tick で重ならないよう遅らせる。
                    MinecraftServer.getSchedulerManager()
                            .buildTask(() -> {
                                if (!closed && player.isOnline() && !isStellaSeed(player.getInstance())) {
                                    player.refreshCommands();
                                }
                            })
                            .delay(TaskSchedule.tick(20))
                            .schedule();
                }
            }
        });
        instance.eventNode().addChild(node);
    }

    private void onMove(StellaUserWorld world, PlayerMoveEvent event) {
        if (event.isCancelled()) return;
        Player player = event.getPlayer();
        Pos next = event.getNewPosition();
        Pos spawnPos = world.spawn;
        if (spawnPos != null && StellaTerrainSurface.isTrappedUnderground(spawnPos, world.instance, player, next)) {
            event.setNewPosition(spawnPos);
            notifyUndergroundRescue(player);
            return;
        }
        // 通常歩行は未解放セクター境界の BARRIER でクライアント衝突する（画面カクつきなし）。
        // 境界の壁をすり抜けた場合だけ安全網として最寄りの解放済みセクター内側へ戻す。
        if (!world.isWithinUnlockedWithMargin(next.x(), next.z(), 0.15)) {
            Pos clamped = world.clampToNearestUnlocked(next);
            event.setNewPosition(clamped);
            notifyBoundaryReached(player, clamped);
            return;
        }
        // 自動チャンク読込を無効にしているため、高速移動で未生成の解放済みチャンクへ踏み込む前に押し留めて優先生成する。
        InstanceContainer instance = world.instance;
        if (instance != null) {
            int ncx = next.chunkX();
            int ncz = next.chunkZ();
            long nextChunkKey = StellaTerraGenerator.chunkKey(ncx, ncz);
            if (!instance.isChunkLoaded(ncx, ncz) || !world.generatedChunks.contains(nextChunkKey)) {
                Pos currentPos = player.getPosition();
                long currentChunkKey = StellaTerraGenerator.chunkKey(currentPos.chunkX(), currentPos.chunkZ());
                if (instance.isChunkLoaded(currentPos.chunkX(), currentPos.chunkZ())
                        && world.generatedChunks.contains(currentChunkKey)) {
                    event.setNewPosition(currentPos.withView(next));
                    SectorCoord targetSector = SectorCoord.ofBlock(next.blockX(), next.blockZ());
                    if (world.unlockedSectors.contains(targetSector) && !SectorCoord.ORIGIN.equals(targetSector)) {
                        ensureSectorLoadedAsync(world, targetSector, true);
                    }
                    notifyChunkLoadingWait(player);
                    return;
                }
            }
        }
        // BARRIER 壁へ接したときは引き戻さず、境界案内と粒子だけを返す。
        if (world.isTouchingLockedEdge(next.x(), next.z(), 0.45)) {
            notifyBoundaryReached(player, next);
        }
    }

    private void notifyChunkLoadingWait(Player player) {
        long now = System.nanoTime();
        Long last = chunkWaitNoticeCooldown.get(player.getUuid());
        if (last != null && now - last < RETURN_COOLDOWN_NANOS) return;
        chunkWaitNoticeCooldown.put(player.getUuid(), now);
        sendSystem(player, Component.text("先のエリアを読み込んでいます。少しお待ちください。", NamedTextColor.AQUA));
    }

    private void notifyUndergroundRescue(Player player) {
        long now = System.nanoTime();
        Long last = undergroundRescueCooldown.get(player.getUuid());
        if (last != null && now - last < RETURN_COOLDOWN_NANOS) return;
        undergroundRescueCooldown.put(player.getUuid(), now);
        player.playSound(Sound.sound(Key.key("minecraft:entity.enderman.teleport"),
                Sound.Source.PLAYER, 0.65f, 1.25f), Sound.Emitter.self());
        sendSystem(player, Component.text("地下や深い穴へ落下したため、初期広場へ戻しました。", NamedTextColor.YELLOW));
    }

    private void notifyBoundaryReached(Player player, Pos at) {
        long now = System.nanoTime();
        Long last = boundaryNoticeCooldown.get(player.getUuid());
        if (last != null && now - last < NOTICE_COOLDOWN_NANOS) return;
        boundaryNoticeCooldown.put(player.getUuid(), now);
        sendSystem(player, Component.text("ここから先はまだ解放されていません（隣接エリアをクリアすると解放されます）", NamedTextColor.AQUA));
        player.playSound(Sound.sound(Key.key("minecraft:block.amethyst_block.chime"),
                Sound.Source.BLOCK, 0.45f, 1.35f), Sound.Emitter.self());
        player.sendPacket(new ParticlePacket(Particle.END_ROD, at.add(0, 1.2, 0), new Vec(0.45, 0.7, 0.45), 0.02f, 10));
    }

    private void transferInto(
            Player player,
            StellaSeedTransfer transfer,
            StellaUserWorld world,
            Pos target,
            boolean showArrivalTitle) {
        InstanceContainer instance = world.instance;
        if (closed || world.disposed || instance == null || target == null || !transfer.permitted()) {
            transfer.finish(false);
            return;
        }
        world.lastOccupiedNanos = System.nanoTime();
        boolean entering = player.getInstance() != instance;
        if (entering) world.barriers.forgetPlayer(player.getUuid());
        StellaHubReturnPortal portal = world.returnPortal;
        if (portal != null) {
            portal.markInitiallyInside(player.getUuid());
        }
        transfer.move(instance, () -> worlds.moveToInstanceGuarded(player, instance, target, world.spawn,
                () -> transfer.permitted() && !closed && !world.disposed && world.instance == instance
                        && currentGeneration(world.ownerUserId) == world.generation), () -> {
            player.playSound(Sound.sound(Key.key("minecraft:entity.enderman.teleport"),
                    Sound.Source.PLAYER, 0.7f, 1.15f), Sound.Emitter.self());
            player.playSound(Sound.sound(Key.key("minecraft:block.amethyst_block.chime"),
                    Sound.Source.PLAYER, 0.65f, 1.2f), Sound.Emitter.self());
            if (showArrivalTitle) {
                player.showTitle(StellaLoadingOverlay.arrivalTitle(world.ownerName));
            }
            if (entering && target.sameBlock(world.spawn)) {
                sendSystem(player, Component.text("広場の東にある測量卓の模型を選ぶと星標へ移動・案内します。中央の印で地図を開けます。"
                        + "携帯用のステラマップは雑貨店で購入できます。", NamedTextColor.AQUA));
            }
            player.refreshCommands();
            // 転送直後は足元 3×3 を即時再送し、外周リング（16チャンク）は 4 tick に分けて送信して MSPT スパイクを防ぐ。
            int tcx = target.chunkX();
            int tcz = target.chunkZ();
            List<long[]> outerRing = new ArrayList<>(16);
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (Math.abs(dx) <= 1 && Math.abs(dz) <= 1) {
                        Chunk chunk = instance.getChunk(tcx + dx, tcz + dz);
                        if (chunk != null) player.sendChunk(chunk);
                    } else {
                        outerRing.add(new long[] {tcx + dx, tcz + dz});
                    }
                }
            }
            for (int batch = 0; batch < 4; batch++) {
                int start = batch * 4;
                int end = Math.min(start + 4, outerRing.size());
                if (start >= end) break;
                List<long[]> slice = List.copyOf(outerRing.subList(start, end));
                MinecraftServer.getSchedulerManager().buildTask(() -> {
                    if (closed || world.disposed || world.instance != instance
                            || !player.isOnline() || player.isRemoved() || player.getInstance() != instance) {
                        return;
                    }
                    for (long[] coord : slice) {
                        Chunk chunk = instance.getChunk((int) coord[0], (int) coord[1]);
                        if (chunk != null && chunk.isLoaded()) player.sendChunk(chunk);
                    }
                }).delay(TaskSchedule.tick(batch + 1)).schedule();
            }
            if (BedrockInventoryBridge.isBedrock(player)) {
                world.barriers.syncBedrockFakeWall(instance, world.unlockedSectors,
                        world.unlockedVersion.get(), player, true);
            }
        });
    }

    private void returnToBase(StellaUserWorld world, Player player) {
        StellaHubReturnPortal portal = world.returnPortal;
        InstanceContainer instance = world.instance;
        if (closed || world.disposed || instance == null || !player.isOnline() || player.isDead()
                || player.getInstance() != instance || portal == null || StellaSeedTransfer.isLoading(player)) return;
        if (portal.tryClaimReturn(player.getUuid())) travelToBase(world.ownerUserId, player);
    }

    private void travelToBase(UUID owner, Player player) {
        var transfer = StellaSeedTransfer.begin(player, sessions, messages, owner, success -> {});
        if (transfer == null) return;
        player.playSound(Sound.sound(Key.key("minecraft:entity.enderman.teleport"),
                Sound.Source.PLAYER, 0.72f, 1.18f), Sound.Emitter.self());
        transfer.move(worlds.instance(Worlds.FIRST_WORLD),
                () -> worlds.travelFromSpawn(player, Worlds.FIRST_WORLD, transfer::permitted), () -> {});
    }

    private void tickAll() {
        if (closed) return;
        StellaSeedTransfer.tick();
        loadingOverlay.tick(byOwner::get);
        if (byOwner.isEmpty()) return;
        long now = System.nanoTime();
        for (StellaUserWorld world : List.copyOf(byOwner.values())) {
            InstanceContainer instance = world.instance;
            if (!world.ready || world.disposed || instance == null) continue;
            try {
                var players = instance.getPlayers();
                if (players.isEmpty()) {
                    for (SectorCoord activeSec : List.copyOf(world.activeObeliskSectors)) {
                        SectorNode node = world.obelisks.get(activeSec);
                        if (node == null) {
                            world.activeObeliskSectors.remove(activeSec);
                            continue;
                        }
                        ChallengeGate gate = node.activeGate;
                        if (gate != null && gate.expired(now)) node.closeIfCurrent(gate.runToken, gateInteractions);
                        if (!node.hasActiveVisuals()) world.activeObeliskSectors.remove(activeSec);
                    }
                    if (now - world.lastOccupiedNanos >= IDLE_UNLOAD_NANOS) {
                        disposeWorld(world);
                    }
                    continue;
                }
                world.lastOccupiedNanos = now;
                world.barriers.drainBudget(instance, world.spawn);
                synchronized (world) {
                    if (!world.disposed) world.refreshTable();
                }
                StellaHubReturnPortal portal = world.returnPortal;
                if (portal != null) {
                    portal.tick(players, viewer -> returnToBase(world, viewer));
                }
                // プレイヤー周辺 3×3 区画と現在表示中／ゲート展開中の星標だけを O(1) で更新する。
                Set<SectorCoord> tickCandidates = new HashSet<>(world.activeObeliskSectors);
                for (Player p : players) {
                    if (!p.isOnline() || p.isRemoved()) continue;
                    SectorCoord center = SectorCoord.ofBlock(p.getPosition().blockX(), p.getPosition().blockZ());
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            tickCandidates.add(new SectorCoord(center.x() + dx, center.z() + dz));
                        }
                    }
                }
                for (SectorCoord candidate : tickCandidates) {
                    SectorNode node = world.obelisks.get(candidate);
                    if (node == null) {
                        world.activeObeliskSectors.remove(candidate);
                        continue;
                    }
                    node.tick(players, gateInteractions);
                    if (node.hasActiveVisuals()) {
                        world.activeObeliskSectors.add(candidate);
                    } else {
                        world.activeObeliskSectors.remove(candidate);
                    }
                }
                for (Player player : players) {
                    if (!player.isOnline() || player.isRemoved() || player.isDead()) continue;
                    Pos spawnPos = world.spawn;
                    if (spawnPos != null && StellaTerrainSurface.isTrappedUnderground(
                            spawnPos, instance, player, player.getPosition())) {
                        ServerExceptions.observe("StellaSeedWorlds#undergroundRescue", player.teleport(spawnPos));
                        notifyUndergroundRescue(player);
                        continue;
                    }
                    int streamRadius = Math.min(player.effectiveViewDistance(), MAX_STREAM_CHUNK_RADIUS);
                    // 1) 未解放の霧バイオーム用空チャンクは Terra 不使用で軽いため、視界内を少しずつ配信して霧を保つ。
                    streamEmptyBoundaryChunks(world, instance, player, streamRadius);
                    // 2) 解放済みセクターの地形はワーカーに余裕がある時だけ、近い順に 1 セクターずつ裏生成する。
                    if (StellaTerraGenerator.hasSpareCapacityForPreload() && world.inFlightLoads.isEmpty()) {
                        if (!streamNearestUnlockedSector(world, player, streamRadius, now)) {
                            // 3) 近傍セクター本体が揃った後、解放済み外周の 1 チャンク余白地形を 1 チャンクずつ補完する。
                            streamAllowedMarginChunk(world, instance, player, streamRadius, now);
                        }
                    }
                    StellaTerrainSurface.emitNearBoundaryParticles(world.unlockedSectors, player);
                    updateTableHint(player, world);
                    SectorCoord goal = world.destinations.get(player.getUuid());
                    if (goal != null) {
                        SectorNode loadedTarget = world.obelisks.get(goal);
                        Pos targetPos = loadedTarget != null ? loadedTarget.origin
                                : new Pos(goal.centerBlockX() + 0.5, spawnPos.y(), goal.centerBlockZ() + 0.5);
                        if (player.getPosition().distanceSquared(targetPos) < 3.5 * 3.5 && loadedTarget != null) {
                            world.setDestination(player.getUuid(), null);
                            GuiSound.SUCCESS.play(player);
                        } else {
                            StellaSeedArea area = world.areaOfNonBlocking(goal);
                            StellaSeedAtlas.guide(player, targetPos, area.particleRgb());
                        }
                    }
                    if (BedrockInventoryBridge.isBedrock(player)) {
                        world.barriers.syncBedrockFakeWall(instance, world.unlockedSectors,
                                world.unlockedVersion.get(), player, false);
                    }
                }
                if (now - world.lastPruneNanos >= CHUNK_PRUNE_INTERVAL_NANOS) {
                    world.lastPruneNanos = now;
                    pruneDistantChunks(world, players);
                }
            } catch (RuntimeException failure) {
                ServerExceptions.report("StellaSeedWorlds#tick:" + world.ownerUserId, failure);
            }
        }
    }

    /**
     * プレイヤーから十分離れた未使用チャンクを定期的にアンロードし、長期滞在時のメモリ肥大を防ぐ。
     * 原点広場・プレイヤー周辺・挑戦ゲート展開中・読込中セクターのチャンクは保護する。
     */
    private void pruneDistantChunks(StellaUserWorld world, Set<Player> players) {
        InstanceContainer instance = world.instance;
        if (instance == null || world.disposed) return;
        var loadedChunks = instance.getChunks();
        if (loadedChunks.size() <= CHUNK_PRUNE_THRESHOLD) return;

        int unloaded = 0;
        for (Chunk chunk : List.copyOf(loadedChunks)) {
            if (unloaded >= MAX_CHUNKS_PRUNED_PER_PASS) break;
            int cx = chunk.getChunkX();
            int cz = chunk.getChunkZ();
            // 原点広場・測量卓・帰還ゲート周辺は常に保持する。
            if (Math.abs(cx) <= 3 && Math.abs(cz) <= 3) continue;
            if (isNearAnyPlayerChunk(players, cx, cz, CHUNK_KEEP_RADIUS)) continue;
            if (isProtectedChunk(world, cx, cz)) continue;

            SectorCoord owning = SectorCoord.ofBlock((cx << 4) + 8, (cz << 4) + 8);
            if (!SectorCoord.ORIGIN.equals(owning)) {
                SectorNode removed = world.obelisks.remove(owning);
                if (removed != null) {
                    removed.destroyAll(obeliskInteractions, gateInteractions);
                }
                world.activeObeliskSectors.remove(owning);
            }
            instance.unloadChunk(chunk);
            world.generatedChunks.remove(StellaTerraGenerator.chunkKey(cx, cz));
            world.barriers.onChunkUnloaded(cx, cz);
            unloaded++;
        }
    }

    /** 未解放エリアの空チャンク（霧バイオームのみ・Terra 不使用）を近い順に少しずつロード・配信する。 */
    private void streamEmptyBoundaryChunks(StellaUserWorld world, InstanceContainer instance, Player player, int radius) {
        Pos pos = player.getPosition();
        int pcx = pos.chunkX();
        int pcz = pos.chunkZ();
        int dispatched = 0;
        for (int dist = 1; dist <= radius && dispatched < MAX_EMPTY_CHUNKS_PER_TICK; dist++) {
            for (int dx = -dist; dx <= dist && dispatched < MAX_EMPTY_CHUNKS_PER_TICK; dx++) {
                for (int dz = -dist; dz <= dist && dispatched < MAX_EMPTY_CHUNKS_PER_TICK; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != dist) continue;
                    int cx = pcx + dx;
                    int cz = pcz + dz;
                    if (instance.isChunkLoaded(cx, cz) || world.isChunkAllowed(cx, cz)) continue;
                    long ck = StellaTerraGenerator.chunkKey(cx, cz);
                    if (!world.loadingEmptyChunks.add(ck)) continue;
                    dispatched++;
                    CompletableFuture<Chunk> load = instance.loadChunk(cx, cz);
                    ServerExceptions.observe("StellaSeedWorlds#streamEmpty:" + world.ownerUserId, load);
                    load.whenComplete((chunk, failure) -> {
                        world.loadingEmptyChunks.remove(ck);
                        if (failure == null && chunk != null && !closed && !world.disposed && world.instance == instance) {
                            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                                if (!closed && !world.disposed && world.instance == instance) {
                                    sendChunkToViewers(instance, cx, cz);
                                }
                            });
                        }
                    });
                }
            }
        }
    }

    /** プレイヤー視界内で最も近い未生成の解放済みセクターを 1 つだけ裏生成キューへ投入する。 */
    private boolean streamNearestUnlockedSector(StellaUserWorld world, Player player, int streamRadiusChunks, long now) {
        SectorCoord here = world.location(player.getPosition());
        int maxSectorDist = Math.min(MAX_PRELOAD_SECTOR_DIST, (streamRadiusChunks * 16) / StellaSeedObelisks.SECTOR_SIZE + 1);
        for (int dist = 0; dist <= maxSectorDist; dist++) {
            SectorCoord best = null;
            int bestDistSq = Integer.MAX_VALUE;
            for (int dx = -dist; dx <= dist; dx++) {
                for (int dz = -dist; dz <= dist; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != dist) continue;
                    SectorCoord adj = new SectorCoord(here.x() + dx, here.z() + dz);
                    if (SectorCoord.ORIGIN.equals(adj) || !world.unlockedSectors.contains(adj)) continue;
                    if (world.inFlightLoads.containsKey(adj)) continue;
                    if (world.obelisks.containsKey(adj) && isSectorFullyGenerated(world, adj)) continue;
                    Long retryAfter = world.loadRetryAfter.get(adj);
                    if (retryAfter != null && now < retryAfter) continue;
                    int distSq = dx * dx + dz * dz;
                    if (distSq < bestDistSq) {
                        bestDistSq = distSq;
                        best = adj;
                    }
                }
            }
            if (best != null) {
                ensureSectorLoadedAsync(world, best, false);
                return true;
            }
        }
        return false;
    }

    /** 解放済みセクター外周の 1 チャンク余白地形を、ワーカーが完全に空いている時だけ 1 チャンクずつ補完する。 */
    private void streamAllowedMarginChunk(
            StellaUserWorld world, InstanceContainer instance, Player player, int radius, long now) {
        if (!world.loadingMarginChunks.isEmpty()) return;
        Pos pos = player.getPosition();
        int pcx = pos.chunkX();
        int pcz = pos.chunkZ();
        for (int dist = 1; dist <= radius; dist++) {
            for (int dx = -dist; dx <= dist; dx++) {
                for (int dz = -dist; dz <= dist; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != dist) continue;
                    int cx = pcx + dx;
                    int cz = pcz + dz;
                    long ck = StellaTerraGenerator.chunkKey(cx, cz);
                    if (world.generatedChunks.contains(ck) || !world.isChunkAllowed(cx, cz)) continue;
                    Long retryAfter = world.marginRetryAfter.get(ck);
                    if (retryAfter != null && now < retryAfter) continue;
                    if (!world.loadingMarginChunks.add(ck)) return;
                    if (instance.isChunkLoaded(cx, cz)) {
                        if (isChunkOccupied(instance, cx, cz)) {
                            world.loadingMarginChunks.remove(ck);
                            world.marginRetryAfter.put(ck, now + TimeUnit.SECONDS.toNanos(5));
                            continue;
                        }
                        instance.unloadChunk(cx, cz);
                        world.barriers.onChunkUnloaded(cx, cz);
                    }
                    CompletableFuture<Chunk> load = instance.loadChunk(cx, cz);
                    ServerExceptions.observe("StellaSeedWorlds#streamMargin:" + world.ownerUserId, load);
                    load.whenComplete((chunk, failure) -> {
                        world.loadingMarginChunks.remove(ck);
                        if (failure != null || chunk == null || !world.generatedChunks.contains(ck)) {
                            world.marginRetryAfter.put(ck, System.nanoTime() + TimeUnit.SECONDS.toNanos(5));
                            return;
                        }
                        world.marginRetryAfter.remove(ck);
                        if (!closed && !world.disposed && world.instance == instance) {
                            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                                if (!closed && !world.disposed && world.instance == instance) {
                                    sendChunkToViewers(instance, cx, cz);
                                }
                            });
                        }
                    });
                    return;
                }
            }
        }
    }

    private static boolean isNearAnyPlayerChunk(Set<Player> players, int cx, int cz, int minRadius) {
        for (Player p : players) {
            if (!p.isOnline()) continue;
            Pos pos = p.getPosition();
            int radius = Math.max(minRadius, p.effectiveViewDistance() + 2);
            if (Math.abs(pos.chunkX() - cx) <= radius && Math.abs(pos.chunkZ() - cz) <= radius) {
                return true;
            }
        }
        return false;
    }

    private static boolean isProtectedChunk(StellaUserWorld world, int cx, int cz) {
        long ck = StellaTerraGenerator.chunkKey(cx, cz);
        if (world.urgentChunks.contains(ck) || world.loadingEmptyChunks.contains(ck)
                || world.loadingMarginChunks.contains(ck)) {
            return true;
        }
        for (SectorCoord loading : world.inFlightLoads.keySet()) {
            if (cx >= loading.minChunkX() - 1 && cx <= loading.maxChunkX() + 1
                    && cz >= loading.minChunkZ() - 1 && cz <= loading.maxChunkZ() + 1) {
                return true;
            }
        }
        for (SectorCoord active : world.activeObeliskSectors) {
            SectorNode node = world.obelisks.get(active);
            if (node != null && node.activeGate != null
                    && cx >= active.minChunkX() - 1 && cx <= active.maxChunkX() + 1
                    && cz >= active.minChunkZ() - 1 && cz <= active.maxChunkZ() + 1) {
                return true;
            }
        }
        return false;
    }

    private boolean isAborted(StellaUserWorld world) {
        return closed || world.disposed || currentGeneration(world.ownerUserId) != world.generation;
    }

    private int disposeAndEvacuateWorld(StellaUserWorld world) {
        InstanceContainer instance = detachAndCleanupWorldState(world);
        if (instance == null) return 0;

        List<Player> occupants = List.copyOf(instance.getPlayers());
        if (occupants.isEmpty()) {
            unregisterInstanceSafely(instance, world.ownerUserId);
            return 0;
        }

        Pos baseSpawn = worlds.spawn(Worlds.FIRST_WORLD);
        List<CompletableFuture<Void>> evacuations = new ArrayList<>(occupants.size());
        int evacuatedCount = 0;
        for (Player occupant : occupants) {
            if (!occupant.isOnline()) continue;
            evacuatedCount++;
            world.barriers.forgetPlayer(occupant.getUuid());
            sendSystem(occupant, Component.text(
                    "管理操作によりこのステラシード領域が削除されました。拠点へ戻ります。", NamedTextColor.YELLOW));
            // 強制退避は通常移動ガードをバイパスし、完了後にインスタンスを安全に解放する。
            CompletableFuture<Void> travel = worlds.travelAdmin(
                    occupant, Worlds.FIRST_WORLD, baseSpawn, occupant::isOnline);
            ServerExceptions.observe("StellaSeedWorlds#deleteEvacuate:" + occupant.getUuid(), travel);
            evacuations.add(travel.exceptionally(ignored -> null));
        }
        CompletableFuture.allOf(evacuations.toArray(CompletableFuture[]::new))
                .whenComplete((ignored, failure) -> scheduleUnregisterWhenEmpty(instance, world.ownerUserId, 20));
        return evacuatedCount;
    }

    private void disposeWorld(StellaUserWorld world) {
        InstanceContainer instance = detachAndCleanupWorldState(world);
        if (instance != null) {
            if (instance.getPlayers().isEmpty() || closed) {
                unregisterInstanceSafely(instance, world.ownerUserId);
            } else {
                scheduleUnregisterWhenEmpty(instance, world.ownerUserId, 20);
            }
        }
    }

    private InstanceContainer detachAndCleanupWorldState(StellaUserWorld world) {
        StellaHubReturnPortal portal;
        Worlds.DynamicNpc shopNpc;
        InstanceContainer instance;
        StellaTerraGenerator generator;
        synchronized (world) {
            if (world.disposed) return null;
            world.disposed = true;
            portal = world.returnPortal;
            world.returnPortal = null;
            shopNpc = world.shopNpc;
            world.shopNpc = null;
            instance = world.instance;
            world.instance = null;
            generator = world.generator;
            world.generator = null;
        }
        if (generator != null) generator.close();
        byOwner.remove(world.ownerUserId, world);
        if (portal != null) {
            portal.destroyAll();
        }
        if (shopNpc != null) {
            worlds.despawnMasterNpc(shopNpc);
        }
        for (SectorNode node : List.copyOf(world.obelisks.values())) {
            node.destroyAll(obeliskInteractions, gateInteractions);
        }
        world.clearTable();
        world.barriers.clearAll();
        world.obelisks.clear();
        world.activeObeliskSectors.clear();
        viewStore.flushAndDropOwner(world.ownerUserId);
        if (instance != null) {
            byInstance.remove(instance, world);
        }
        return instance;
    }

    private void scheduleUnregisterWhenEmpty(InstanceContainer instance, UUID ownerUserId, int remainingRetries) {
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            if (instance.getPlayers().isEmpty() || remainingRetries <= 0 || closed) {
                unregisterInstanceSafely(instance, ownerUserId);
                return;
            }
            MinecraftServer.getSchedulerManager()
                    .buildTask(() -> scheduleUnregisterWhenEmpty(instance, ownerUserId, remainingRetries - 1))
                    .delay(TaskSchedule.tick(5))
                    .schedule();
        });
    }

    private static void unregisterInstanceSafely(InstanceContainer instance, UUID ownerUserId) {
        if (instance == null) return;
        try {
            if (instance.isRegistered() || MinecraftServer.getInstanceManager().getInstances().contains(instance)) {
                MinecraftServer.getInstanceManager().unregisterInstance(instance);
            }
        } catch (RuntimeException failure) {
            ServerExceptions.report("StellaSeedWorlds#unregisterInstance:" + ownerUserId, failure);
        }
    }

    private void saveOwnerProgress(
            UUID ownerUserId,
            String ownerName,
            long seed,
            Set<SectorCoord> unlockedSectors,
            Set<SectorCoord> clearedSectors,
            Map<SectorCoord, StellaSeedArea> liveSectorAreas) {
        persistence.savePersistedOwner(
                ownerUserId,
                ownerName,
                seed,
                unlockedSectors,
                clearedSectors,
                liveSectorAreas,
                currentGeneration(ownerUserId),
                this::currentGeneration);
    }

    /** 未キャッシュの区画の地形種別を裏スレッドで解決し、完了後に永続化と地図・測量卓の再描画を行う。 */
    private void scheduleMissingAreasAsync(StellaUserWorld world, Collection<SectorCoord> candidates) {
        if (closed || world == null || world.disposed || candidates == null || candidates.isEmpty()) return;
        List<SectorCoord> toResolve = null;
        for (SectorCoord sector : candidates) {
            if (sector == null || SectorCoord.ORIGIN.equals(sector)) continue;
            if (world.hasResolvedArea(sector)) continue;
            if (!world.resolvingAreas.add(sector)) continue;
            if (toResolve == null) toResolve = new ArrayList<>();
            toResolve.add(sector);
        }
        if (toResolve == null || toResolve.isEmpty()) return;
        final List<SectorCoord> batch = toResolve;
        StellaTerrainSurface.sortSpatially(batch);
        try {
            loader.execute(() -> {
                boolean resolvedAny = false;
                try {
                    for (SectorCoord sector : batch) {
                        if (isAborted(world)) return;
                        world.resolveArea(sector);
                        resolvedAny = true;
                    }
                } catch (RuntimeException failure) {
                    ServerExceptions.report("StellaSeedWorlds#resolveMissingAreas:" + world.ownerUserId, failure);
                } finally {
                    world.resolvingAreas.removeAll(batch);
                }
                if (!resolvedAny || isAborted(world)) return;
                persistResolvedAreas(world);
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (!closed && !world.disposed) {
                        world.invalidateMap();
                    }
                });
            });
        } catch (RejectedExecutionException stopped) {
            world.resolvingAreas.removeAll(batch);
            if (!closed) {
                ServerExceptions.report("StellaSeedWorlds#scheduleMissingAreas:" + world.ownerUserId, stopped);
            }
        }
    }

    private void persistResolvedAreas(StellaUserWorld world) {
        AtomicLong ownerLock = ownerGeneration(world.ownerUserId);
        synchronized (ownerLock) {
            if (closed || world.disposed || ownerLock.get() != world.generation) return;
            if (byOwner.get(world.ownerUserId) != world) return;
            saveOwnerProgress(world.ownerUserId, world.ownerName, world.seed,
                    world.unlockedSectors, world.clearedSectors, world.sectorAreas);
        }
    }
}
