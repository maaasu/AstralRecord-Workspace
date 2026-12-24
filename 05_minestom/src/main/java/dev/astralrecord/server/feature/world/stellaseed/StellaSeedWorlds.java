package dev.astralrecord.server.feature.world.stellaseed;

import com.dfsek.terra.api.config.ConfigPack;
import com.dfsek.terra.api.world.biome.generation.BiomeProvider;
import com.dfsek.terra.api.world.chunk.generation.ChunkGenerator;
import com.dfsek.terra.api.world.chunk.generation.ProtoChunk;
import com.dfsek.terra.api.world.info.WorldProperties;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.challenge.hud.ChallengeHud;
import dev.astralrecord.server.feature.economy.currency.EconomySettlement;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.ChallengeGate;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorCoord;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorNode;
import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import net.minestom.server.MinecraftServer;
import net.minestom.server.color.Color;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.ItemEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.entity.metadata.other.InteractionMeta;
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
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.registry.RegistryKey;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import net.minestom.server.world.attribute.EnvironmentAttribute;
import net.minestom.server.world.biome.Biome;
import net.minestom.server.world.biome.BiomeEffects;

/**
 * ユーザー単位（userId）のステラシード個人空間を Terra で実験生成し、
 * 入退場・霧バイオーム・Bedrock フェイクブロック境界・生成制限を管理する。
 */
public final class StellaSeedWorlds implements AutoCloseable, StellaSeedChallenges.Host {
    /** ステラシード未解放区画バイオームの霧色（青緑）。Sodium 互換のためサーバー側 EnvironmentAttribute のみで制御する。 */
    public static final int SHADER_FOG_COLOR_RGB = 0x123F41;

    static final String PORTAL_ITEM_MODEL = "astralrecord:stella_seed_portal";
    static final long BEDROCK_PORTAL_MARKER = 0x415354535350544CL;

    private static final Key STELLA_BIOME_KEY = Key.key("astralrecord", "stella_seed");
    private static final Key STELLA_OPEN_BIOME_KEY = Key.key("astralrecord", "stella_seed_open");
    private static final int MIN_Y = -64;
    private static final int MAX_Y = 320;
    private static final int SEA_LEVEL = 63;
    private static final int TICK_INTERVAL = 5;
    private static final int RETURN_GRACE_TICKS = 20;
    private static final long IDLE_UNLOAD_NANOS = 60_000_000_000L;
    private static final long NOTICE_COOLDOWN_NANOS = 4_000_000_000L;
    private static final long RETURN_COOLDOWN_NANOS = 2_000_000_000L;
    private static final double RETURN_STEP_RADIUS_SQUARED = 1.25 * 1.25;
    private static final double RETURN_LEAVE_RADIUS_SQUARED = 2.0 * 2.0;
    private static final long CHUNK_PRUNE_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(10);
    private static final int CHUNK_PRUNE_THRESHOLD = 140;
    private static final int CHUNK_KEEP_RADIUS = 14;
    private static final int MAX_CHUNKS_PRUNED_PER_PASS = 24;
    private static final int MAX_STREAM_CHUNK_RADIUS = 10;
    private static final int MAX_EMPTY_CHUNKS_PER_TICK = 2;
    private static final int MAX_PRELOAD_SECTOR_DIST = 6;
    private static final String SHOP_NPC_TEMPLATE_ID = "stella_merchant";
    // 区画間隔を変更しても保存済みの星標が別の種類に変わらないよう、地形分類のサンプル位置だけは従来どおり。
    private static final int AREA_SAMPLE_STRIDE = 48;
    private static final PerfSection PERF_TICK = Perf.section("world.stella_worlds");

    /** コマンド補完・管理表示向けに保持するステラシード所有者の概要。 */
    public record KnownOwner(UUID userId, String name, boolean loaded) {}

    /** ステラシード削除結果。 */
    public record DeleteResult(boolean existed, int evacuatedPlayers) {}

    private final Path terraDataFolder;
    private final Path userDataFolder;
    private final Worlds worlds;
    private final PlayerSessions sessions;
    private final MessageCatalog messages;
    private final Predicate<Player> javaPackReady;
    private final Predicate<Player> tablePackReady;
    private final Predicate<Player> bedrockTableV3Ready;
    private final StellaMapViewState.Store viewStore;
    private final RegistryKey<Biome> stellaBiome;
    private final RegistryKey<Biome> stellaOpenBiome;
    private final ExecutorService loader = Executors.newVirtualThreadPerTaskExecutor();
    private final ExecutorService saver = Executors.newVirtualThreadPerTaskExecutor();
    private final Map<UUID, UserWorld> byOwner = new ConcurrentHashMap<>();
    private final Map<Instance, UserWorld> byInstance = new ConcurrentHashMap<>();
    private final Map<UUID, AtomicLong> ownerGenerations = new ConcurrentHashMap<>();
    private final Map<UUID, Object> ownerSaveLocks = new ConcurrentHashMap<>();
    private final Map<UUID, AtomicLong> ownerSaveSequences = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastWrittenSaveSeq = new ConcurrentHashMap<>();
    private final Map<UUID, String> persistedOwners = new ConcurrentHashMap<>();
    private final Map<UUID, Long> persistedSeeds = new ConcurrentHashMap<>();
    private final Map<UUID, int[]> persistedLandOffsets = new ConcurrentHashMap<>();
    private final Map<UUID, Set<SectorCoord>> persistedUnlocked = new ConcurrentHashMap<>();
    private final Map<UUID, Set<SectorCoord>> persistedCleared = new ConcurrentHashMap<>();
    private final Map<UUID, Map<SectorCoord, StellaSeedArea>> persistedSectorAreas = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastDeletedSeeds = new ConcurrentHashMap<>();
    private final Map<UUID, LoadingSession> loadingSessions = new ConcurrentHashMap<>();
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

    /** 管理者コマンドによる一括攻略／視点先攻略の結果。 */
    public record ClearResult(int clearedCount, int newlyUnlockedCount, int totalCleared, int totalUnlocked, String message) {}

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
        this.userDataFolder = runtimeRoot.resolve("stella-seed");
        this.viewStore = new StellaMapViewState.Store(this.userDataFolder);
        this.worlds = Objects.requireNonNull(worlds);
        this.sessions = Objects.requireNonNull(sessions);
        this.messages = Objects.requireNonNull(messages);
        this.javaPackReady = Objects.requireNonNull(javaPackReady);
        this.tablePackReady = Objects.requireNonNull(tablePackReady);
        this.bedrockTableV3Ready = Objects.requireNonNull(bedrockTableV3Ready);
        this.stellaBiome = registerStellaSeedBiome();
        this.stellaOpenBiome = registerStellaSeedOpenBiome();
        scanPersistedOwners();
        var interval = TaskSchedule.tick(TICK_INTERVAL);
        this.ticker = MinecraftServer.getSchedulerManager().buildTask(PERF_TICK.wrap(this::tickAll))
                .delay(interval).repeat(interval).schedule();
        registerGlobalListeners();
    }

    private void sendSystem(Player player, Component body) {
        if (player == null) return;
        messages.sendSystemBody(player, sessions.language(player), body);
    }

    private UserWorld worldOf(Instance instance) {
        return instance == null ? null : byInstance.get(instance);
    }

    /** ステラシードの個人インスタンスかどうかを返す。 */
    public boolean isStellaSeed(Instance instance) {
        return worldOf(instance) != null;
    }

    /** 指定インスタンスのステラシード所有者 UUID を返す（ステラシード外は null）。 */
    UUID ownerOf(Instance instance) {
        UserWorld world = worldOf(instance);
        return world == null ? null : world.ownerUserId;
    }

    String ownerName(UUID ownerUserId) {
        if (ownerUserId == null) return "";
        UserWorld loaded = byOwner.get(ownerUserId);
        if (loaded != null && loaded.ownerName != null) return loaded.ownerName;
        return persistedOwners.getOrDefault(ownerUserId, ownerUserId.toString().substring(0, 8));
    }

    boolean isMapTable(Instance instance, Point block) {
        var world = worldOf(instance);
        return world != null && world.ready && !world.disposed && world.table.covers(world.spawn, block);
    }

    public boolean nearMapTable(Player player) {
        UserWorld world = worldOf(player.getInstance());
        if (world == null || !world.ready || world.disposed || world.spawn == null) return false;
        int radius = world.table.radius();
        if (radius == 0) return false;
        var center = world.table.center(world.spawn);
        double extent = StellaMapTable.FIXED_RADIUS + 1.5;
        var pos = player.getPosition();
        return pos.distanceSquared(Math.clamp(pos.x(), center.x() - extent, center.x() + extent),
                center.y() + 1, Math.clamp(pos.z(), center.z() - extent, center.z() + extent)) <= 7 * 7;
    }

    boolean isTableReceiver(Player player, int entityId) {
        UserWorld world = worldOf(player.getInstance());
        Entity receiver = world == null ? null : world.tableReceiver;
        return receiver != null && !receiver.isRemoved() && receiver.getEntityId() == entityId;
    }

    StellaTableAim tableAim(Player player, Pos view) {
        UserWorld world = worldOf(player.getInstance());
        if (player.getOpenInventory() != null || !nearMapTable(player) || !canUseMap(player, world)) return null;
        return StellaTableAim.trace(player, view, world.spawn, world.table, seesModels(player));
    }

    private boolean seesModels(Player player) {
        return !BedrockInventoryBridge.isBedrock(player) || bedrockTableV3Ready.test(player);
    }

    StellaMapViewState.ViewSnapshot viewSnapshot(Player player) {
        UserWorld world = worldOf(player.getInstance());
        if (world == null || !world.ready || world.disposed) return null;
        StellaMapViewState view = world.viewOf(player.getUuid());
        return view.snapshot(world.bounds());
    }

    boolean applyTableControl(Player player, StellaMapViewState.ControlAction action) {
        UserWorld world = worldOf(player.getInstance());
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
        UserWorld world = worldOf(player.getInstance());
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
        UserWorld world = worldOf(player.getInstance());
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

    private void updateTableHint(Player player, UserWorld world) {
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
        UserWorld world = worldOf(instance);
        if (world == null) return null;
        return new Worlds.HudLocation("ステラシード", world.ownerName + " のステラシード", null);
    }

    /** GUI・手持ち地図・広場の地図台が共用する北固定の表示データ。広場だけ area が null。 */
    record MapNode(int x, int z, Pos position, StellaSeedArea area, boolean cleared, boolean selected,
                   List<SectorCoord> neighbors, List<StellaSectorMeta.Modifier> modifiers) {
        MapNode(int x, int z, Pos position, StellaSeedArea area, boolean cleared, boolean selected,
                List<SectorCoord> neighbors) {
            this(x, z, position, area, cleared, selected, neighbors, List.of());
        }
        MapNode {
            modifiers = modifiers == null ? List.of() : List.copyOf(modifiers);
        }
        SectorCoord sector() { return new SectorCoord(x, z); }
        String name() { return area == null ? "中央広場" : area.displayName(); }
    }

    record MapInfo(UUID owner, String name, List<MapNode> nodes) {
        MapNode node(StellaMapTable.Target target) {
            for (MapNode node : nodes) {
                if (node.x() == target.x() && node.z() == target.z()) return node;
            }
            return null;
        }
    }

    MapInfo mapInfo(Player player) {
        UserWorld world = worldOf(player.getInstance());
        return world == null || !world.ready || world.disposed ? null : world.mapInfo(player.getUuid());
    }

    public List<ChallengeHud.Row> hudRows(Player player) {
        UserWorld world = worldOf(player.getInstance());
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

    private boolean canUseMap(Player player, UserWorld world) {
        return !closed && world != null && world.ready && !world.disposed && player.isOnline() && !player.isDead()
                && player.getGameMode() != GameMode.SPECTATOR && player.getInstance() == world.instance
                && currentGeneration(world.ownerUserId) == world.generation
                && !StellaSeedTransfer.isLoading(player) && !loadingSessions.containsKey(player.getUuid())
                && sessions.worldManagementReady(player);
    }

    public boolean openMap(Player player) {
        UserWorld world = worldOf(player.getInstance());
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

    private boolean navigate(Player player, PlayerSessions.Session session, long generation, UserWorld world,
                             SectorCoord goal, SectorCoord travel) {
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
                && isSafeLanding(instance, immediate)) {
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
                    if (failure != null || dest == null || !isSafeLanding(instance, dest)) {
                        move.finish(false);
                        sendSystem(player, Component.text("移動先の安全を確認できなかったため、テレポートを中止しました。", NamedTextColor.RED));
                        return;
                    }
                    transferInto(player, move, world, dest, false);
                }));
        return true;
    }

    private static boolean isSafeLanding(Instance instance, Pos pos) {
        return instance.isChunkLoaded(pos.chunkX(), pos.chunkZ())
                && instance.getBlock(pos.sub(0, 1, 0)).solid()
                && !instance.getBlock(pos).solid()
                && !instance.getBlock(pos.add(0, 1, 0)).solid();
    }

    /** ステラシード内にいるプレイヤーを即座に拠点へ帰還させる（/stellaseed return 等の非常帰還導線）。 */
    public boolean returnPlayerToBase(Player player) {
        if (closed || StellaSeedTransfer.isLoading(player) || player == null || !player.isOnline() || player.isDead()) return false;
        UserWorld world = worldOf(player.getInstance());
        if (world == null || world.disposed) return false;
        ReturnPortal portal = world.returnPortal;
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
        UserWorld world = worldOf(player.getInstance());
        if (StellaSeedTransfer.isLoading(player)) return false;
        if (world == null || world.disposed) return false;
        ReturnPortal portal = world.returnPortal;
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
            if (gate != null && gate.interaction == target) {
                gate.enter(player);
                return true;
            }
        }
        return false;
    }

    private void openSectorObeliskMenu(UserWorld world, SectorNode node, Player player) {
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
        UserWorld loaded;
        synchronized (ownerLock) {
            // /stellaseed delete 後の古い挑戦クリアで削除済みデータが復活しないよう世代と存在を検証する。
            if (ownerLock.get() != expectedGeneration) return 0;
            loaded = byOwner.get(ownerUserId);
            if (loaded == null && !persistedSeeds.containsKey(ownerUserId)) return 0;

            // 攻略したプレイヤーの個人データには触れず、入場したワールドの所有者のみを更新する。
            long seed = loaded != null ? loaded.seed : persistedSeeds.get(ownerUserId);
            Set<SectorCoord> unlockedSet = new LinkedHashSet<>(loaded != null ? loaded.unlockedSectors
                    : persistedUnlocked.getOrDefault(ownerUserId, Set.of()));
            Set<SectorCoord> clearedSet = new LinkedHashSet<>(loaded != null ? loaded.clearedSectors
                    : persistedCleared.getOrDefault(ownerUserId, Set.of()));
            if (!unlockedSet.contains(cleared) || !clearedSet.add(cleared)) return 0;
            for (SectorCoord neighbor : cleared.neighbors(seed)) {
                if (unlockedSet.add(neighbor)) {
                    newlyUnlocked.add(neighbor);
                }
            }
            String ownerName = loaded != null ? loaded.ownerName
                    : persistedOwners.getOrDefault(ownerUserId, ownerUserId.toString().substring(0, 8));
            savePersistedOwner(ownerUserId, ownerName, seed, unlockedSet, clearedSet,
                    loaded != null ? loaded.sectorAreas : null);
            if (loaded != null && !loaded.disposed) {
                loaded.clearedSectors.add(cleared);
                loaded.unlockedSectors.addAll(unlockedSet);
                loaded.progressMutationSeq.incrementAndGet();
            }
        }
        if (loaded == null || loaded.disposed || !loaded.ready || loaded.instance == null) return newlyUnlocked.size();

        final UserWorld targetWorld = loaded;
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

    private CompletableFuture<SectorNode> ensureSectorLoadedAsync(UserWorld world, SectorCoord sector, boolean urgent) {
        InstanceContainer instance = world.instance;
        if (instance == null || world.disposed) {
            return CompletableFuture.completedFuture(null);
        }
        if (SectorCoord.ORIGIN.equals(sector)) {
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
                    // 既に裏先読み中のセクターでも、プレイヤーが接近・ファストトラベルしたら即座に優先昇格する。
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
            UserWorld world, InstanceContainer instance, List<Long> chunkKeys, boolean sendEach) {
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
            UserWorld world, InstanceContainer instance, int cx, int cz, long ck, boolean sendAfter) {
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
        UserWorld loaded;
        synchronized (ownerLock) {
            loaded = byOwner.get(ownerUserId);
            if (loaded == null && !persistedSeeds.containsKey(ownerUserId)) {
                return new ClearResult(0, 0, 0, 0, "対象のステラシードデータが存在しません。");
            }
            long seed = loaded != null ? loaded.seed : persistedSeeds.get(ownerUserId);
            Set<SectorCoord> unlockedSet = new LinkedHashSet<>(loaded != null ? loaded.unlockedSectors
                    : persistedUnlocked.getOrDefault(ownerUserId, Set.of()));
            Set<SectorCoord> clearedSet = new LinkedHashSet<>(loaded != null ? loaded.clearedSectors
                    : persistedCleared.getOrDefault(ownerUserId, Set.of()));
            if (clearedSet.add(SectorCoord.ORIGIN)) unlockedSet.add(SectorCoord.ORIGIN);
            if (unlockedSet.size() <= 1) unlockedSet.addAll(SectorCoord.ORIGIN.neighbors(seed));

            // O(N log N): 深さ順の優先度キューで未攻略最前線を高速選択する。
            var queue = new java.util.PriorityQueue<SectorCoord>(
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
            String ownerName = loaded != null ? loaded.ownerName
                    : persistedOwners.getOrDefault(ownerUserId, ownerUserId.toString().substring(0, 8));
            savePersistedOwner(ownerUserId, ownerName, seed, unlockedSet, clearedSet,
                    loaded != null ? loaded.sectorAreas : null);
            if (loaded != null && !loaded.disposed) {
                loaded.clearedSectors.addAll(clearedSet);
                loaded.unlockedSectors.addAll(unlockedSet);
                loaded.progressMutationSeq.incrementAndGet();
            }
        }
        if (loaded != null && !loaded.disposed && loaded.ready && loaded.instance != null) {
            final UserWorld targetWorld = loaded;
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
        UserWorld world = worldOf(actor.getInstance());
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
                    if (!instance.getBlock(p).air() && !isVegetationOrCanopy(instance.getBlock(p))) {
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

    private void expandLoadedWorldForSectors(UserWorld world, List<SectorCoord> newlyUnlocked) {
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
        UserWorld world = byOwner.get(owner);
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

    private static Pos landing(UserWorld world, SectorCoord sector) {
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
        Map<UUID, KnownOwner> merged = new HashMap<>();
        persistedOwners.forEach((id, name) -> merged.put(id, new KnownOwner(id, name, false)));
        byOwner.forEach((id, world) -> {
            if (!world.disposed) {
                merged.put(id, new KnownOwner(id, world.ownerName, world.ready));
            }
        });
        List<KnownOwner> result = new ArrayList<>(merged.values());
        result.sort(Comparator.comparing(KnownOwner::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(owner -> owner.userId().toString()));
        return List.copyOf(result);
    }

    /** 指定ユーザーのステラシード領域および保存データを削除し、滞在中のプレイヤーを拠点へ退避する。 */
    public DeleteResult deleteWorld(UUID ownerUserId) {
        if (ownerUserId == null) return new DeleteResult(false, 0);
        AtomicLong ownerLock = ownerGeneration(ownerUserId);
        boolean existed = false;
        UserWorld loaded;
        synchronized (ownerLock) {
            // 先に世代番号を進めて進行中の生成・待機タスクをすべてキャンセルし、再作成やメタ復活を防ぐ。
            ownerLock.incrementAndGet();

            Long previousSeed = persistedSeeds.remove(ownerUserId);
            loaded = byOwner.remove(ownerUserId);
            if (loaded != null) {
                existed = true;
                if (previousSeed == null) previousSeed = loaded.seed;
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
            viewStore.deleteOwner(ownerUserId);
            // 実行中の旧世代保存と直列化し、削除済みメタの復活や連番汚染を防ぐ（ownerSaveLocks/Sequences は保持）。
            Object saveLock = ownerSaveLocks.computeIfAbsent(ownerUserId, k -> new Object());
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
        }

        // ロード中の待機セッションは UserWorld 登録前であっても無条件に解除する。
        for (LoadingSession loading : List.copyOf(loadingSessions.values())) {
            if (ownerUserId.equals(loading.ownerUserId)) {
                existed = true;
                finishLoading(loading.player, loading, false);
                sendSystem(loading.player, Component.text(
                        "管理操作によりステラシード領域が削除されたため、生成を中断しました。", NamedTextColor.YELLOW));
            }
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

    private boolean enterInternal(Player player, UUID ownerUserId, String ownerName, boolean allowAdminAccount,
                                  SectorCoord returnSector) {
        if (closed || player == null || ownerUserId == null || !player.isOnline() || player.isDead()) return false;
        if (validSession(player, allowAdminAccount) == null || StellaSeedTransfer.isLoading(player)) return false;
        long now = System.nanoTime();
        Long until = enterCooldown.get(player.getUuid());
        if (returnSector == null && until != null && now < until) return false;

        StellaSeedTransfer transfer = StellaSeedTransfer.begin(player, sessions, messages, ownerUserId, success -> {
            LoadingSession loading = loadingSessions.get(player.getUuid());
            if (loading != null && loading.player == player) finishLoading(player, loading, success);
            if (!success) enterCooldown.remove(player.getUuid());
        });
        if (transfer == null) return false;
        enterCooldown.put(player.getUuid(), now + RETURN_COOLDOWN_NANOS);
        long expectedGeneration = currentGeneration(ownerUserId);

        UserWorld existing = byOwner.get(ownerUserId);
        if (existing != null && existing.ready && !existing.disposed && existing.generation == expectedGeneration) {
            existing.ownerName = ownerName != null && !ownerName.isBlank() ? ownerName : existing.ownerName;
            transferInto(player, transfer, existing, landing(existing, returnSector), true);
            return true;
        }

        String safeOwnerName = ownerName == null || ownerName.isBlank()
                ? persistedOwners.getOrDefault(ownerUserId, ownerUserId.toString().substring(0, 8))
                : ownerName;
        boolean firstCreation = !persistedOwners.containsKey(ownerUserId) && !Files.exists(userMetaFile(ownerUserId));
        LoadingSession loading = startLoading(player, ownerUserId, safeOwnerName, firstCreation);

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
        for (LoadingSession loading : List.copyOf(loadingSessions.values())) {
            finishLoading(loading.player, loading, false);
        }
        loadingSessions.clear();
        for (UserWorld world : List.copyOf(byOwner.values())) {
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
        saver.shutdown();
        try {
            saver.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    public static void registerPacketGate() {
        StellaSeedTransfer.registerPacketGate();
    }

    private void registerGlobalListeners() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerDisconnectEvent.class, event -> {
            Player player = event.getPlayer();
            UUID id = player.getUuid();
            LoadingSession activeLoading = loadingSessions.get(id);
            if (activeLoading != null) finishLoading(player, activeLoading, false);
            boundaryNoticeCooldown.remove(id);
            chunkWaitNoticeCooldown.remove(id);
            undergroundRescueCooldown.remove(id);
            enterCooldown.remove(id);
            for (UserWorld world : byOwner.values()) {
                world.setDestination(id, null);
                world.tableHints.remove(id);
                world.table.forget(player);
                world.barriers.forgetPlayer(id);
                viewStore.saveIfDirty(world.ownerUserId);
                ReturnPortal portal = world.returnPortal;
                if (portal != null) {
                    portal.forget(player, false);
                }
                for (SectorNode node : world.obelisks.values()) {
                    node.forgetViewer(player);
                }
            }
        });
        events.addListener(PlayerEntityInteractEvent.class, event -> {
            if (event.getHand() != net.minestom.server.entity.PlayerHand.MAIN) return;
            handleInteraction(event.getPlayer(), event.getTarget());
        });
        events.addListener(PlayerDeathEvent.class, event -> {
            Player player = event.getPlayer();
            UserWorld world = worldOf(player.getInstance());
            if (world == null) return;
            world.barriers.forgetPlayer(player.getUuid());
            ReturnPortal portal = world.returnPortal;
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
            UserWorld world = worldOf(player.getInstance());
            if (world == null) return;
            if (world.spawn != null) event.setRespawnPosition(world.spawn);
            world.barriers.forgetPlayer(player.getUuid());
            ReturnPortal portal = world.returnPortal;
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

    private long resolveOrCreateSeed(UUID ownerUserId) {
        Long saved = persistedSeeds.get(ownerUserId);
        if (saved != null) return saved;
        Long avoided = lastDeletedSeeds.get(ownerUserId);
        long candidate = ThreadLocalRandom.current().nextLong();
        while (avoided != null && candidate == avoided) {
            candidate = ThreadLocalRandom.current().nextLong();
        }
        return candidate;
    }

    private UserWorld getOrCreateWorld(UUID ownerUserId, String ownerName, long expectedGeneration) {
        AtomicLong ownerLock = ownerGeneration(ownerUserId);
        UserWorld created;
        while (true) {
            UserWorld existing;
            synchronized (ownerLock) {
                if (closed || ownerLock.get() != expectedGeneration) {
                    return null;
                }
                existing = byOwner.get(ownerUserId);
                if (existing == null || existing.disposed) {
                    long seed = resolveOrCreateSeed(ownerUserId);
                    Set<SectorCoord> cleared = new LinkedHashSet<>(persistedCleared.getOrDefault(ownerUserId, Set.of()));
                    cleared.add(SectorCoord.ORIGIN);
                    Set<SectorCoord> unlocked = restoreUnlocked(seed, persistedUnlocked.getOrDefault(ownerUserId, Set.of()), cleared);
                    Map<SectorCoord, StellaSeedArea> cachedAreas = persistedSectorAreas.getOrDefault(ownerUserId, Map.of());
                    created = new UserWorld(ownerUserId, ownerName, expectedGeneration, seed, unlocked, cleared, cachedAreas);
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
            initializeWorld(created);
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
                    savePersistedOwner(created.ownerUserId, created.ownerName, created.seed,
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
                UserWorld finalWorld = created;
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

    private void initializeWorld(UserWorld world) {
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
        int[] savedOffset = persistedLandOffsets.get(world.ownerUserId);
        int[] landOffset = savedOffset != null
                ? savedOffset
                : findDryLandOffset(platform, terraGenerator, biomeProvider, seed, () -> isAborted(world));
        if (isAborted(world)) return;
        if (savedOffset == null) {
            // オフセット未保存の旧データに古いキャッシュが残らないようリセットする。
            world.sectorAreas.clear();
        }
        AtomicLong ownerLock = ownerGeneration(world.ownerUserId);
        synchronized (ownerLock) {
            if (isAborted(world)) return;
            persistedLandOffsets.put(world.ownerUserId, landOffset);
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

        InstanceContainer instance = MinecraftServer.getInstanceManager().createInstanceContainer();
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
                unregisterInstanceSafely(instance, world.ownerUserId);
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
        int hubY = Math.max(SEA_LEVEL + 1, findOpenSkySurfaceY(instance, 0, 0));
        buildOriginHubPlaza(instance, hubY - 1);
        world.spawn = new Pos(0.5, hubY, 0.5, 180f, 0f);

        // spawn 高さが確定してから、初期セクターのバリア壁と星標だけを構築する（遠方は段階生成で反映）。
        world.barriers.syncImmediate(instance, world.unlockedSectors, world.spawn, initialSectors);

        Pos returnOrigin = new Pos(0.5, hubY, -4.5, 0f, 0f);
        ReturnPortal createdPortal = new ReturnPortal(world, returnOrigin);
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
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            ReturnPortal portal;
            InstanceContainer targetInstance;
            boolean shouldSpawnShop;
            synchronized (world) {
                if (closed || world.disposed) return;
                portal = world.returnPortal;
                targetInstance = world.instance;
                shouldSpawnShop = targetInstance != null && world.shopNpc == null && shopNpcMaster != null;
            }
            if (portal != null) {
                portal.mountInteraction();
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
    private void ensureObelisksForSectors(UserWorld world, Collection<SectorCoord> candidates, boolean mountImmediately) {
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

    private static boolean isSectorFullyGenerated(UserWorld world, SectorCoord sector) {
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

    /** (0, 0) が海や急崖にならないよう、チャンク内 5 点の陸地・平坦度を評価してオフセットを決定的に探索する。 */
    private static int[] findDryLandOffset(
            StellaSeedTerraPlatform platform, ChunkGenerator generator, BiomeProvider biomeProvider, long seed,
            BooleanSupplier aborted) {
        WorldProperties props = new StellaTerraGenerator.SimpleWorldProperties(seed);
        Block[][] columns = new Block[StellaTerraGenerator.ProbeProtoChunk.SAMPLE_POINTS.length][MAX_Y - MIN_Y];
        ProtoChunk probe = new StellaTerraGenerator.ProbeProtoChunk(platform, columns);
        int[] bestOffset = {0, 0};
        int bestScore = Integer.MAX_VALUE;
        int bestDryCount = 0;
        for (int attempt = 0; attempt < 25; attempt++) {
            if (aborted.getAsBoolean()) return bestOffset;
            int offsetX = attempt == 0 ? 0 : ((attempt % 5) - 2) * 16;
            int offsetZ = attempt == 0 ? 0 : ((attempt / 5) - 2) * 16;
            for (Block[] col : columns) java.util.Arrays.fill(col, Block.AIR);
            StellaTerraGenerator.runOnWorker(true, () -> {
                if (!aborted.getAsBoolean()) {
                    generator.generateChunkData(probe, props, biomeProvider, offsetX, offsetZ);
                }
                return null;
            });
            if (aborted.getAsBoolean()) return bestOffset;

            int dryCount = 0;
            int minY = MAX_Y;
            int maxY = MIN_Y;
            for (Block[] col : columns) {
                for (int y = MAX_Y - 1; y >= SEA_LEVEL; y--) {
                    Block block = col[y - MIN_Y];
                    if (block.air()) continue;
                    if (block.solid() && !block.liquid() && !block.compare(Block.WATER) && !block.compare(Block.LAVA)) {
                        dryCount++;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                    break;
                }
            }
            if (dryCount == columns.length) {
                int relief = maxY - minY;
                if (relief <= 6) {
                    return new int[] {offsetX, offsetZ};
                }
                if (relief < bestScore) {
                    bestScore = relief;
                    bestOffset = new int[] {offsetX, offsetZ};
                }
            } else if (bestScore == Integer.MAX_VALUE && dryCount > bestDryCount) {
                bestDryCount = dryCount;
                bestOffset = new int[] {offsetX, offsetZ};
            }
        }
        return bestOffset;
    }

    /** 草・花・雪レイヤー・葉・原木など地表本体ではない植生・樹冠ブロックかを判定する。 */
    static boolean isVegetationOrCanopy(Block block) {
        if (block == null || block.air() || !block.solid()) return true;
        if (block.compare(Block.SNOW) || block.compare(Block.MOSS_CARPET)
                || block.compare(Block.BAMBOO) || block.compare(Block.SHROOMLIGHT)
                || block.compare(Block.MANGROVE_ROOTS) || block.compare(Block.MUDDY_MANGROVE_ROOTS)) {
            return true;
        }
        String name = block.key().value();
        return name.endsWith("_leaves") || name.endsWith("_log") || name.endsWith("_wood")
                || name.endsWith("_stem") || name.endsWith("_hyphae") || name.endsWith("_wart_block")
                || name.endsWith("_mushroom_block") || name.equals("mushroom_stem")
                || name.contains("azalea") || name.contains("bee_nest");
    }

    /**
     * 青空直下の最上位地表高さを返す。
     * 草・花・雪レイヤー・木の葉や幹は読み飛ばし、最初に当たった自然地面ブロックで必ず停止するため、
     * 地下洞窟や天井の下へ潜り込むことはない。
     */
    private static int findOpenSkySurfaceY(Instance instance, int x, int z) {
        for (int y = MAX_Y - 10; y >= SEA_LEVEL - 4; y--) {
            Block block = instance.getBlock(x, y, z);
            if (block.air()) continue;
            if (block.liquid()) {
                return Math.max(SEA_LEVEL + 1, y + 1);
            }
            if (isVegetationOrCanopy(block)) continue;
            return y + 1;
        }
        return SEA_LEVEL + 2;
    }

    /**
     * スポーン地点 (0, 0) と帰還ゲート (0, -5) を同一高さで収める半径 7 の安全な初期広場を整地する。
     * 上空は青空まで完全クリアし、下方向は基礎柱を伸ばして浮きを防止、外縁は歩ける段差へならす。
     */
    private static void buildOriginHubPlaza(Instance instance, int floorY) {
        for (int dx = -9; dx <= 9; dx++) {
            for (int dz = -9; dz <= 9; dz++) {
                int distSq = dx * dx + dz * dz;
                if (distSq > 90) continue;
                if (!instance.isChunkLoaded(dx >> 4, dz >> 4)) continue;

                if (distSq <= 50) {
                    // 広場本体（半径7）: 同じ高さの床＋下方向基礎＋青空までの完全クリア。
                    Block floor;
                    if (distSq <= 4 || (dx == 0 && Math.abs(dz + 5) <= 1)) {
                        floor = Block.POLISHED_DEEPSLATE;
                    } else if ((Math.abs(dx) == 5 && dz == 0) || (dx == 0 && Math.abs(dz) == 5)) {
                        floor = Block.SEA_LANTERN;
                    } else if (((dx + dz) & 1) == 0) {
                        floor = Block.STONE_BRICKS;
                    } else {
                        floor = Block.MOSSY_STONE_BRICKS;
                    }
                    instance.setBlock(dx, floorY, dz, floor);
                    for (int down = 1; down <= 20; down++) {
                        int y = floorY - down;
                        if (y < MIN_Y + 2) break;
                        Block below = instance.getBlock(dx, y, dz);
                        if (below.solid() && !below.liquid()) break;
                        instance.setBlock(dx, y, dz, (down <= 2) ? Block.STONE_BRICKS : Block.COBBLESTONE);
                    }
                    for (int y = floorY + 1; y < MAX_Y - 1; y++) {
                        if (!instance.getBlock(dx, y, dz).air()) {
                            instance.setBlock(dx, y, dz, Block.AIR);
                        }
                    }
                } else {
                    // 外縁リング（半径 7〜9.5）: 頭上の木・崖壁を取り払い四方へスムーズに歩けるようにする。
                    for (int dy = 1; dy <= 6; dy++) {
                        int y = floorY + dy;
                        if (y >= MAX_Y - 1) break;
                        if (!instance.getBlock(dx, y, dz).air()) {
                            instance.setBlock(dx, y, dz, Block.AIR);
                        }
                    }
                    // 広場すぐ外が深い落ち込みになっている場合は 1 段低いステップを敷いて落下を防ぐ。
                    Block belowEdge = instance.getBlock(dx, floorY - 1, dz);
                    if (belowEdge.air() || belowEdge.liquid() || !belowEdge.solid()) {
                        instance.setBlock(dx, floorY - 1, dz, Block.MOSSY_STONE_BRICKS);
                        for (int down = 2; down <= 12; down++) {
                            int y = floorY - down;
                            if (y < MIN_Y + 2) break;
                            Block b = instance.getBlock(dx, y, dz);
                            if (b.solid() && !b.liquid()) break;
                            instance.setBlock(dx, y, dz, Block.COBBLESTONE);
                        }
                    }
                }
            }
        }
    }

    private void attachInstanceListeners(UserWorld world, InstanceContainer instance) {
        EventNode<InstanceEvent> node = EventNode.type("stella-seed-" + world.ownerUserId, EventFilter.INSTANCE);
        node.addListener(PlayerMoveEvent.class, event -> onMove(world, event));
        node.addListener(RemoveEntityFromInstanceEvent.class, event -> {
            if (event.getEntity() instanceof Player player) {
                // 実際に別ワールドへ離脱したタイミングでだけ視覚キャッシュを片付ける。
                world.setDestination(player.getUuid(), null);
                world.tableHints.remove(player.getUuid());
                world.table.forget(player);
                world.barriers.forgetPlayer(player.getUuid());
                ReturnPortal portal = world.returnPortal;
                if (portal != null) {
                    portal.forget(player, true);
                }
                for (SectorNode obelisk : world.obelisks.values()) {
                    obelisk.forgetViewer(player);
                }
                if (player.isOnline()) {
                    MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                        if (player.isOnline()) player.refreshCommands();
                    });
                }
            }
        });
        instance.eventNode().addChild(node);
    }

    private void onMove(UserWorld world, PlayerMoveEvent event) {
        if (event.isCancelled()) return;
        Player player = event.getPlayer();
        Pos next = event.getNewPosition();
        Pos spawnPos = world.spawn;
        if (spawnPos != null && isTrappedUnderground(world, player, next)) {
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

    /** 深い縦穴・地下洞窟へ落ち込んで自力脱出できない状態かを判定する（クリエイティブ／スペクテイターは除外）。 */
    private static boolean isTrappedUnderground(UserWorld world, Player player, Pos pos) {
        GameMode mode = player.getGameMode();
        if (mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR) return false;
        if (pos.y() < MIN_Y + 4) return true;
        if (pos.y() < SEA_LEVEL - 14) return true;
        Pos spawn = world.spawn;
        InstanceContainer instance = world.instance;
        if (spawn == null || instance == null) return false;
        if (pos.y() >= spawn.y() - 18.0) return false;
        int bx = pos.blockX();
        int by = pos.blockY();
        int bz = pos.blockZ();
        if (!instance.isChunkLoaded(bx >> 4, bz >> 4)) return false;
        int solidCeilingCount = 0;
        for (int dy = 3; dy <= 28; dy++) {
            int checkY = by + dy;
            if (checkY >= MAX_Y - 1) break;
            Block overhead = instance.getBlock(bx, checkY, bz);
            if (!overhead.air() && overhead.solid() && !overhead.liquid() && !isVegetationOrCanopy(overhead)) {
                if (++solidCeilingCount >= 2) return true;
            }
        }
        return false;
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

    private void transferInto(Player player, StellaSeedTransfer transfer, UserWorld world,
                              Pos target, boolean showArrivalTitle) {
        InstanceContainer instance = world.instance;
        if (closed || world.disposed || instance == null || target == null || !transfer.permitted()) {
            transfer.finish(false);
            return;
        }
        world.lastOccupiedNanos = System.nanoTime();
        boolean entering = player.getInstance() != instance;
        if (entering) world.barriers.forgetPlayer(player.getUuid());
        ReturnPortal portal = world.returnPortal;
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
                player.showTitle(arrivalTitle(world.ownerName));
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

    private void returnToBase(UserWorld world, Player player) {
        ReturnPortal portal = world.returnPortal;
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
        tickLoadingSessions();
        if (byOwner.isEmpty()) return;
        long now = System.nanoTime();
        for (UserWorld world : List.copyOf(byOwner.values())) {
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
                ReturnPortal portal = world.returnPortal;
                if (portal != null) {
                    portal.tick(players);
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
                    if (spawnPos != null && isTrappedUnderground(world, player, player.getPosition())) {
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
                    emitNearBoundaryParticles(world, player);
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

    /** 未解放境界の 5 ブロック以内へ近づいたプレイヤーへ控えめな境界パーティクルを表示する。 */
    private static void emitNearBoundaryParticles(UserWorld world, Player player) {
        Pos pos = player.getPosition();
        SectorCoord sector = SectorCoord.ofBlock(pos.blockX(), pos.blockZ());
        if (!world.unlockedSectors.contains(sector)) return;
        List<ServerPacket> packets = null;
        double eastEdge = sector.maxBlockX() + 1.0;
        double westEdge = sector.minBlockX();
        double southEdge = sector.maxBlockZ() + 1.0;
        double northEdge = sector.minBlockZ();
        if (eastEdge - pos.x() <= 5.0 && !world.unlockedSectors.contains(new SectorCoord(sector.x() + 1, sector.z()))) {
            packets = addParticle(packets, new ParticlePacket(Particle.END_ROD,
                    new Pos(eastEdge, pos.y() + 1.4, pos.z()), new Vec(0.08, 1.2, 1.6), 0.01f, 3));
        }
        if (pos.x() - westEdge <= 5.0 && !world.unlockedSectors.contains(new SectorCoord(sector.x() - 1, sector.z()))) {
            packets = addParticle(packets, new ParticlePacket(Particle.END_ROD,
                    new Pos(westEdge, pos.y() + 1.4, pos.z()), new Vec(0.08, 1.2, 1.6), 0.01f, 3));
        }
        if (southEdge - pos.z() <= 5.0 && !world.unlockedSectors.contains(new SectorCoord(sector.x(), sector.z() + 1))) {
            packets = addParticle(packets, new ParticlePacket(Particle.END_ROD,
                    new Pos(pos.x(), pos.y() + 1.4, southEdge), new Vec(1.6, 1.2, 0.08), 0.01f, 3));
        }
        if (pos.z() - northEdge <= 5.0 && !world.unlockedSectors.contains(new SectorCoord(sector.x(), sector.z() - 1))) {
            packets = addParticle(packets, new ParticlePacket(Particle.END_ROD,
                    new Pos(pos.x(), pos.y() + 1.4, northEdge), new Vec(1.6, 1.2, 0.08), 0.01f, 3));
        }
        if (packets != null) player.sendPackets(packets);
    }

    private static List<ServerPacket> addParticle(List<ServerPacket> list, ServerPacket packet) {
        if (list == null) list = new ArrayList<>(2);
        list.add(packet);
        return list;
    }

    /**
     * プレイヤーから十分離れた未使用チャンクを定期的にアンロードし、長期滞在時のメモリ肥大を防ぐ。
     * 原点広場・プレイヤー周辺・挑戦ゲート展開中・読込中セクターのチャンクは保護する。
     */
    private void pruneDistantChunks(UserWorld world, Set<Player> players) {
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
    private void streamEmptyBoundaryChunks(UserWorld world, InstanceContainer instance, Player player, int radius) {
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
    private boolean streamNearestUnlockedSector(UserWorld world, Player player, int streamRadiusChunks, long now) {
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
    private void streamAllowedMarginChunk(UserWorld world, InstanceContainer instance, Player player, int radius, long now) {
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

    private static boolean isProtectedChunk(UserWorld world, int cx, int cz) {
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

    private boolean isAborted(UserWorld world) {
        return closed || world.disposed || currentGeneration(world.ownerUserId) != world.generation;
    }

    private int disposeAndEvacuateWorld(UserWorld world) {
        ReturnPortal portal;
        Worlds.DynamicNpc shopNpc;
        InstanceContainer instance;
        StellaTerraGenerator generator;
        synchronized (world) {
            if (world.disposed) return 0;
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
        if (instance == null) return 0;
        byInstance.remove(instance, world);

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

    private void scheduleUnregisterWhenEmpty(InstanceContainer instance, UUID ownerUserId, int remainingRetries) {
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            if (instance.getPlayers().isEmpty() || remainingRetries <= 0) {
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
            if (MinecraftServer.getInstanceManager().getInstances().contains(instance)) {
                MinecraftServer.getInstanceManager().unregisterInstance(instance);
            }
        } catch (RuntimeException failure) {
            ServerExceptions.report("StellaSeedWorlds#unregisterInstance:" + ownerUserId, failure);
        }
    }

    private void disposeWorld(UserWorld world) {
        ReturnPortal portal;
        Worlds.DynamicNpc shopNpc;
        InstanceContainer instance;
        StellaTerraGenerator generator;
        synchronized (world) {
            if (world.disposed) return;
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
            if (instance.getPlayers().isEmpty() || closed) {
                unregisterInstanceSafely(instance, world.ownerUserId);
            } else {
                scheduleUnregisterWhenEmpty(instance, world.ownerUserId, 20);
            }
        }
    }

    private LoadingSession startLoading(Player player, UUID ownerUserId, String ownerName, boolean firstCreation) {
        LoadingSession previous = loadingSessions.get(player.getUuid());
        if (previous != null) finishLoading(player, previous, false);
        BossBar bar = BossBar.bossBar(
                loadingBarTitle(ownerName, firstCreation, "準備中...", 5, 0, 0),
                0.05f,
                BossBar.Color.BLUE,
                BossBar.Overlay.NOTCHED_10);
        LoadingSession loading = new LoadingSession(player, ownerUserId, ownerName, firstCreation, bar);
        loadingSessions.put(player.getUuid(), loading);
        player.showBossBar(bar);
        renderLoadingFrame(loading);
        player.playSound(Sound.sound(Key.key("minecraft:block.amethyst_cluster.hit"),
                Sound.Source.PLAYER, 0.65f, 1.3f), Sound.Emitter.self());
        return loading;
    }

    private void tickLoadingSessions() {
        if (loadingSessions.isEmpty()) return;
        for (LoadingSession loading : List.copyOf(loadingSessions.values())) {
            if (!loading.player.isOnline()) {
                finishLoading(loading.player, loading, false);
                continue;
            }
            if (loading.world == null) {
                UserWorld active = byOwner.get(loading.ownerUserId);
                if (active != null && !active.disposed) {
                    loading.world = active;
                }
            }
            loading.frame++;
            renderLoadingFrame(loading);
        }
    }

    private void renderLoadingFrame(LoadingSession loading) {
        UserWorld world = loading.world;
        int percent = world == null ? Math.min(20, 5 + loading.frame * 2) : world.progressPercent;
        int doneChunks = world == null ? 0 : world.completedChunks.get();
        int totalChunks = world == null ? 0 : world.totalInitialChunks.get();
        String phase = world == null ? "準備中..." : world.phaseLabel;

        loading.bossBar.progress(Math.max(0.02f, Math.min(1.0f, percent / 100.0f)));
        loading.bossBar.name(loadingBarTitle(loading.ownerName, loading.firstCreation, phase, percent, doneChunks, totalChunks));

        String heading = loading.firstCreation ? "ステラシード初回生成中" : "ステラシード読み込み中";
        Component titleText = Component.text(heading, NamedTextColor.AQUA, TextDecoration.BOLD);
        Component subtitleText = progressBarComponent(percent)
                .append(Component.text(" " + percent + "%  ", NamedTextColor.WHITE, TextDecoration.BOLD))
                .append(Component.text(phase, NamedTextColor.GRAY));
        loading.player.showTitle(Title.title(titleText, subtitleText,
                Title.Times.times(Duration.ZERO, Duration.ofMillis(1200), Duration.ofMillis(250))));
    }

    private static Title arrivalTitle(String ownerName) {
        return Title.title(
                Component.text("ステラシード", NamedTextColor.AQUA, TextDecoration.BOLD),
                Component.text(ownerName + " のステラシードへ移動しました", NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(900), Duration.ofMillis(400)));
    }

    private static Component loadingBarTitle(
            String ownerName, boolean firstCreation, String phase, int percent, int doneChunks, int totalChunks) {
        String label = firstCreation ? "初回生成" : "読込中";
        String chunkSuffix = doneChunks > 0 && totalChunks > 0 ? " [" + Math.min(doneChunks, totalChunks) + "/" + totalChunks + "]" : "";
        return Component.text("ステラシード (" + ownerName + ") " + label + " " + percent + "% - " + phase + chunkSuffix,
                NamedTextColor.AQUA);
    }

    private static Component progressBarComponent(int percent) {
        int totalSegments = 16;
        int filled = Math.max(0, Math.min(totalSegments, (percent * totalSegments) / 100));
        return Component.text("█".repeat(filled), NamedTextColor.AQUA)
                .append(Component.text("░".repeat(totalSegments - filled), NamedTextColor.DARK_GRAY));
    }

    private void finishLoading(Player player, LoadingSession expected, boolean succeeded) {
        if (player == null || expected == null) return;
        if (!loadingSessions.remove(player.getUuid(), expected)) return;
        if (!player.isOnline()) return;
        player.hideBossBar(expected.bossBar);
        if (succeeded) {
            player.showTitle(arrivalTitle(expected.ownerName));
        } else {
            player.clearTitle();
        }
    }

    private Path userMetaFile(UUID ownerUserId) {
        return userDataFolder.resolve(ownerUserId + ".json");
    }

    private void scanPersistedOwners() {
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

    private void savePersistedOwner(
            UUID ownerUserId, String ownerName, long seed,
            Set<SectorCoord> unlockedSectors, Set<SectorCoord> clearedSectors,
            Map<SectorCoord, StellaSeedArea> liveSectorAreas) {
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
        long expectedGen = currentGeneration(ownerUserId);
        long saveSeq = ownerSaveSequences.computeIfAbsent(ownerUserId, k -> new AtomicLong()).incrementAndGet();
        String updatedAt = Instant.now().toString();
        // ディスク I/O を仮想スレッドへ逃がし、攻略・解放時の tick 停止を防ぐ。
        try {
            saver.execute(() -> {
                Object saveLock = ownerSaveLocks.computeIfAbsent(ownerUserId, k -> new Object());
                synchronized (saveLock) {
                    if (currentGeneration(ownerUserId) != expectedGen) return;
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
                            Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                        } catch (java.nio.file.AtomicMoveNotSupportedException fallback) {
                            Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        }
                        lastWrittenSaveSeq.put(ownerUserId, saveSeq);
                    } catch (IOException failure) {
                        ServerExceptions.report("StellaSeedWorlds#savePersistedOwner:" + ownerUserId, failure);
                    }
                }
            });
        } catch (RejectedExecutionException stopped) {
            if (!closed) ServerExceptions.report("StellaSeedWorlds#savePersistedOwner:" + ownerUserId, stopped);
        }
    }

    /** 未キャッシュの区画の地形種別を裏スレッドで解決し、完了後に永続化と地図・測量卓の再描画を行う。 */
    private void scheduleMissingAreasAsync(UserWorld world, Collection<SectorCoord> candidates) {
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
        sortSpatially(batch);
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
            if (!closed) ServerExceptions.report("StellaSeedWorlds#scheduleMissingAreas:" + world.ownerUserId, stopped);
        }
    }

    private void persistResolvedAreas(UserWorld world) {
        AtomicLong ownerLock = ownerGeneration(world.ownerUserId);
        synchronized (ownerLock) {
            if (closed || world.disposed || ownerLock.get() != world.generation) return;
            if (byOwner.get(world.ownerUserId) != world) return;
            savePersistedOwner(world.ownerUserId, world.ownerName, world.seed,
                    world.unlockedSectors, world.clearedSectors, world.sectorAreas);
        }
    }

    /** Terra 内部のバイオームチャンクキャッシュ局所性を高めるため、4x4 セクターブロック単位で並べる。 */
    private static void sortSpatially(List<SectorCoord> sectors) {
        sectors.sort(Comparator.comparingInt((SectorCoord s) -> s.x() >> 2)
                .thenComparingInt(s -> s.z() >> 2)
                .thenComparingInt(SectorCoord::z)
                .thenComparingInt(SectorCoord::x));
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

    private static final class LoadingSession {
        final Player player;
        final UUID ownerUserId;
        final String ownerName;
        final boolean firstCreation;
        final BossBar bossBar;
        volatile UserWorld world;
        int frame;

        LoadingSession(Player player, UUID ownerUserId, String ownerName, boolean firstCreation, BossBar bossBar) {
            this.player = player;
            this.ownerUserId = ownerUserId;
            this.ownerName = ownerName;
            this.firstCreation = firstCreation;
            this.bossBar = bossBar;
        }
    }

    private final class UserWorld {
        final StellaMapTable table = new StellaMapTable(tablePackReady, bedrockTableV3Ready);
        volatile Entity tableReceiver;
        final Map<UUID, List<ChallengeHud.Row>> tableHints = new ConcurrentHashMap<>();
        final UUID ownerUserId;
        volatile String ownerName;
        final long generation;
        final long seed;
        final Set<SectorCoord> unlockedSectors = ConcurrentHashMap.newKeySet();
        final Set<SectorCoord> clearedSectors = ConcurrentHashMap.newKeySet();
        final Set<Long> generatedChunks = ConcurrentHashMap.newKeySet();
        final Set<Long> urgentChunks = ConcurrentHashMap.newKeySet();
        final Set<SectorCoord> urgentSectors = ConcurrentHashMap.newKeySet();
        final Set<Long> loadingEmptyChunks = ConcurrentHashMap.newKeySet();
        final Set<Long> loadingMarginChunks = ConcurrentHashMap.newKeySet();
        final Map<Long, Long> marginRetryAfter = new ConcurrentHashMap<>();
        final Map<SectorCoord, SectorNode> obelisks = new ConcurrentHashMap<>();
        final Map<SectorCoord, CompletableFuture<SectorNode>> inFlightLoads = new ConcurrentHashMap<>();
        final Map<SectorCoord, Long> loadRetryAfter = new ConcurrentHashMap<>();
        final Map<SectorCoord, StellaSeedArea> sectorAreas = new ConcurrentHashMap<>();
        final Set<SectorCoord> resolvingAreas = ConcurrentHashMap.newKeySet();
        final Map<SectorCoord, List<StellaSectorMeta.Modifier>> sectorModifiers = new ConcurrentHashMap<>();
        final Map<UUID, SectorCoord> destinations = new ConcurrentHashMap<>();
        private final Map<UUID, MapInfo> markedMaps = new HashMap<>();
        private MapInfo sharedMap;
        private StellaMapViewState.Bounds cachedBounds = StellaMapViewState.Bounds.EMPTY;
        private boolean boundsDirty = true;
        private boolean tableDataDirty = true;
        final StellaBarrierController barriers = new StellaBarrierController();
        final Set<SectorCoord> activeObeliskSectors = ConcurrentHashMap.newKeySet();
        final AtomicLong unlockedVersion = new AtomicLong();
        final AtomicLong progressMutationSeq = new AtomicLong();
        volatile long preparedTableSeq;
        volatile long lastPruneNanos = System.nanoTime();
        final CompletableFuture<Void> readyFuture = new CompletableFuture<>();
        final AtomicInteger completedChunks = new AtomicInteger();
        final AtomicInteger totalInitialChunks = new AtomicInteger();
        volatile int progressPercent = 5;
        volatile String phaseLabel = "準備中...";
        volatile boolean ready;
        volatile boolean disposed;
        volatile long lastOccupiedNanos = System.nanoTime();
        volatile BiomeProvider biomeProvider;
        volatile int offsetChunkX;
        volatile int offsetChunkZ;
        volatile StellaTerraGenerator generator;
        volatile InstanceContainer instance;
        volatile Pos spawn;
        volatile ReturnPortal returnPortal;
        volatile Worlds.DynamicNpc shopNpc;

        UserWorld(UUID ownerUserId, String ownerName, long generation, long seed,
                  Set<SectorCoord> initialUnlocked, Set<SectorCoord> initialCleared,
                  Map<SectorCoord, StellaSeedArea> initialAreas) {
            this.ownerUserId = ownerUserId;
            this.ownerName = ownerName;
            this.generation = generation;
            this.seed = seed;
            this.unlockedSectors.addAll(initialUnlocked);
            this.clearedSectors.addAll(initialCleared);
            if (initialAreas != null && !initialAreas.isEmpty()) {
                for (var entry : initialAreas.entrySet()) {
                    if (initialUnlocked.contains(entry.getKey()) && !SectorCoord.ORIGIN.equals(entry.getKey())
                            && entry.getValue() != null) {
                        this.sectorAreas.put(entry.getKey(), entry.getValue());
                    }
                }
            }
        }

        SectorCoord location(Pos pos) {
            return table.covers(spawn, pos.withY(spawn.y())) ? SectorCoord.ORIGIN : SectorCoord.ofBlock(pos.blockX(), pos.blockZ());
        }

        synchronized StellaMapViewState.Bounds bounds() {
            if (boundsDirty) {
                cachedBounds = StellaMapViewState.Bounds.of(unlockedSectors);
                boundsDirty = false;
            }
            return cachedBounds;
        }

        boolean hasResolvedArea(SectorCoord sector) {
            return SectorCoord.ORIGIN.equals(sector) || obelisks.containsKey(sector) || sectorAreas.containsKey(sector);
        }

        /** バックグラウンド用: 未キャッシュの区画も Terra バイオームから確定して記憶する（マップロック外で計算）。 */
        StellaSeedArea resolveArea(SectorCoord sector) {
            if (SectorCoord.ORIGIN.equals(sector)) return null;
            SectorNode loaded = obelisks.get(sector);
            if (loaded != null) {
                sectorAreas.putIfAbsent(sector, loaded.area);
                return loaded.area;
            }
            StellaSeedArea cached = sectorAreas.get(sector);
            if (cached != null) return cached;
            BiomeProvider bp = biomeProvider;
            int wx = sector.x() * AREA_SAMPLE_STRIDE + (offsetChunkX << 4);
            int wz = sector.z() * AREA_SAMPLE_STRIDE + (offsetChunkZ << 4);
            StellaSeedArea resolved = StellaSeedArea.resolveForSector(bp, seed, wx, wz, SEA_LEVEL, sector.x(), sector.z());
            StellaSeedArea prev = sectorAreas.putIfAbsent(sector, resolved);
            return prev != null ? prev : resolved;
        }

        /**
         * メイン tick スレッド用: キャッシュ済みの地形種別を即座に返す。
         * 万一未計算でも tick スレッドでは Terra バイオーム計算を行わず、裏スレッドへ予約して仮値を返す。
         */
        StellaSeedArea areaOfNonBlocking(SectorCoord sector) {
            if (SectorCoord.ORIGIN.equals(sector)) return null;
            SectorNode loaded = obelisks.get(sector);
            if (loaded != null) return loaded.area;
            StellaSeedArea cached = sectorAreas.get(sector);
            if (cached != null) return cached;
            StellaSeedArea special = StellaSeedArea.specialAreaOrNull(seed, sector.x(), sector.z());
            if (special != null) {
                sectorAreas.putIfAbsent(sector, special);
                return special;
            }
            scheduleMissingAreasAsync(this, List.of(sector));
            return StellaSeedArea.PLAINS;
        }

        /** ロード中（バックグラウンド）に未キャッシュの解放済み区画をまとめて事前解決する。 */
        void precomputeMissingAreas(Collection<SectorCoord> sectors, BooleanSupplier aborted) {
            List<SectorCoord> missing = new ArrayList<>();
            for (SectorCoord s : sectors) {
                if (s == null || SectorCoord.ORIGIN.equals(s) || hasResolvedArea(s)) continue;
                missing.add(s);
            }
            if (missing.isEmpty()) return;
            sortSpatially(missing);
            phaseLabel = "開拓エリア情報を整理中...";
            int total = missing.size();
            for (int i = 0; i < total; i++) {
                if (aborted.getAsBoolean()) return;
                resolveArea(missing.get(i));
                progressPercent = Math.min(99, 96 + ((i + 1) * 3 / total));
            }
        }

        StellaMapViewState viewOf(UUID viewerId) {
            return viewStore.getOrCreate(ownerUserId, viewerId, seed, unlockedSectors, bounds());
        }

        synchronized void ensureTableData() {
            if (!tableDataDirty) return;
            var sites = new ArrayList<StellaMapTable.Site>(unlockedSectors.size() + 1);
            sites.add(new StellaMapTable.Site(0, 0, null, true, sectorModifiers.getOrDefault(SectorCoord.ORIGIN, List.of())));
            List<SectorCoord> unresolved = null;
            for (SectorCoord s : unlockedSectors) {
                if (SectorCoord.ORIGIN.equals(s)) continue;
                StellaSeedArea area = cachedOrSpecialArea(s);
                if (area == null) {
                    if (unresolved == null) unresolved = new ArrayList<>();
                    unresolved.add(s);
                    area = StellaSeedArea.PLAINS;
                }
                sites.add(new StellaMapTable.Site(
                        s.x(), s.z(), area, clearedSectors.contains(s),
                        sectorModifiers.getOrDefault(s, List.of())));
            }
            table.updateData(sites, seed);
            tableDataDirty = false;
            if (unresolved != null) {
                scheduleMissingAreasAsync(this, unresolved);
            }
        }

        private StellaSeedArea cachedOrSpecialArea(SectorCoord sector) {
            SectorNode loaded = obelisks.get(sector);
            if (loaded != null) return loaded.area;
            StellaSeedArea cached = sectorAreas.get(sector);
            if (cached != null) return cached;
            StellaSeedArea special = StellaSeedArea.specialAreaOrNull(seed, sector.x(), sector.z());
            if (special != null) {
                sectorAreas.putIfAbsent(sector, special);
                return special;
            }
            return null;
        }

        void refreshTable() {
            SectorNode east = obelisks.get(new SectorCoord(1, 0));
            table.ensureBasePlaced(instance, spawn, east == null ? null : east.origin);
            table.pruneDistant(instance, spawn);
            Pos center = table.center(spawn);
            boolean anyNear = false;
            if (center != null) {
                for (Player player : instance.getPlayers()) {
                    if (player.getPosition().distanceSquared(center) <= 22 * 22) {
                        anyNear = true;
                        break;
                    }
                }
            }
            if (anyNear) {
                ensureTableData();
                for (Player player : instance.getPlayers()) {
                    if (player.getPosition().distanceSquared(center) <= 22 * 22) {
                        refreshViewerTable(player);
                    }
                }
            }
            if (table.radius() > 0 && (tableReceiver == null || tableReceiver.isRemoved())) {
                tableReceiver = StellaTableAim.mount(instance, center);
            }
        }

        void refreshViewerTable(Player player) {
            if (disposed || spawn == null || instance == null) return;
            ensureTableData();
            StellaMapViewState.ViewSnapshot snap = viewOf(player.getUuid()).snapshot(bounds());
            SectorCoord here = location(player.getPosition());
            table.refreshViewer(player, instance, spawn, snap, here, player.getPosition().yaw(), seed);
        }

        void clearTable() {
            table.clear();
            tableHints.clear();
            if (tableReceiver != null) {
                tableReceiver.remove();
                tableReceiver = null;
            }
        }

        synchronized void invalidateMap() {
            table.invalidate();
            tableDataDirty = true;
            boundsDirty = true;
            sharedMap = null;
            markedMaps.clear();
            unlockedVersion.incrementAndGet();
        }

        synchronized void setDestination(UUID playerId, SectorCoord goal) {
            if (goal == null) destinations.remove(playerId);
            else destinations.put(playerId, goal);
            markedMaps.remove(playerId);
        }

        synchronized MapInfo mapInfo(UUID playerId) {
            // 全解放済み区画を（未読込の遠方も含めて）メタデータのみで即座に構築する。
            if (sharedMap == null || !sharedMap.name().equals(ownerName)) {
                List<MapNode> nodes = new ArrayList<>(unlockedSectors.size() + 1);
                Pos hubPos = spawn == null ? Pos.ZERO : spawn;
                nodes.add(new MapNode(0, 0, hubPos, null, true, false,
                        SectorCoord.ORIGIN.neighbors(seed),
                        sectorModifiers.getOrDefault(SectorCoord.ORIGIN, List.of())));
                List<SectorCoord> sorted = new ArrayList<>(unlockedSectors);
                sorted.remove(SectorCoord.ORIGIN);
                sorted.sort(Comparator.comparingInt(SectorCoord::z).thenComparingInt(SectorCoord::x));
                List<SectorCoord> unresolved = null;
                for (SectorCoord s : sorted) {
                    SectorNode loaded = obelisks.get(s);
                    Pos pos = loaded != null ? loaded.origin
                            : new Pos(s.centerBlockX() + 0.5, hubPos.y(), s.centerBlockZ() + 0.5);
                    StellaSeedArea area = cachedOrSpecialArea(s);
                    if (area == null) {
                        if (unresolved == null) unresolved = new ArrayList<>();
                        unresolved.add(s);
                        area = StellaSeedArea.PLAINS;
                    }
                    nodes.add(new MapNode(s.x(), s.z(), pos, area, clearedSectors.contains(s), false,
                            s.neighbors(seed), sectorModifiers.getOrDefault(s, List.of())));
                }
                sharedMap = new MapInfo(ownerUserId, ownerName, List.copyOf(nodes));
                markedMaps.clear();
                if (unresolved != null) {
                    scheduleMissingAreasAsync(this, unresolved);
                }
            }
            SectorCoord goal = destinations.get(playerId);
            if (goal == null) return sharedMap;
            return markedMaps.computeIfAbsent(playerId, ignored -> new MapInfo(ownerUserId, ownerName,
                    sharedMap.nodes().stream().map(n -> n.x() == goal.x() && n.z() == goal.z()
                            ? new MapNode(n.x(), n.z(), n.position(), n.area(), n.cleared(), true, n.neighbors(), n.modifiers()) : n).toList()));
        }

        /** O(1): 指定チャンク（±1 チャンク余白込み）と重なる解放済みセクターがあるか判定する。 */
        boolean isChunkAllowed(int cx, int cz) {
            int minBx = (cx - 1) << 4;
            int maxBx = ((cx + 1) << 4) + 15;
            int minBz = (cz - 1) << 4;
            int maxBz = ((cz + 1) << 4) + 15;
            SectorCoord min = SectorCoord.ofBlock(minBx, minBz);
            SectorCoord max = SectorCoord.ofBlock(maxBx, maxBz);
            for (int sx = min.x(); sx <= max.x(); sx++) {
                for (int sz = min.z(); sz <= max.z(); sz++) {
                    if (unlockedSectors.contains(new SectorCoord(sx, sz))) return true;
                }
            }
            return false;
        }

        boolean isUrgentChunk(long ck) {
            if (urgentChunks.contains(ck)) return true;
            if (urgentSectors.isEmpty()) return false;
            int cx = (int) (ck >> 32);
            int cz = (int) ck;
            for (SectorCoord sector : urgentSectors) {
                if (cx >= sector.minChunkX() && cx <= sector.maxChunkX()
                        && cz >= sector.minChunkZ() && cz <= sector.maxChunkZ()) {
                    return true;
                }
            }
            return false;
        }

        /** 初回生成対象となる原点＋隣接セクター（|x|,|z| <= 1）を返す。 */
        List<SectorCoord> initialSectors() {
            List<SectorCoord> sectors = new ArrayList<>();
            for (SectorCoord sector : unlockedSectors) {
                if (Math.abs(sector.x()) <= 1 && Math.abs(sector.z()) <= 1) {
                    sectors.add(sector);
                }
            }
            return sectors;
        }

        /** 初回生成時は広場と直近セクター本体（最大 16 チャンク）だけを原点に近い順で先読みする。 */
        List<Long> requiredInitialChunks(Collection<SectorCoord> sectors) {
            Set<Long> unique = new HashSet<>();
            // 原点広場（半径 9 ブロック）の 4 チャンクは必ず含める。
            for (int cx = -1; cx <= 0; cx++) {
                for (int cz = -1; cz <= 0; cz++) {
                    unique.add(StellaTerraGenerator.chunkKey(cx, cz));
                }
            }
            for (SectorCoord sector : sectors) {
                for (int cx = sector.minChunkX(); cx <= sector.maxChunkX(); cx++) {
                    for (int cz = sector.minChunkZ(); cz <= sector.maxChunkZ(); cz++) {
                        unique.add(StellaTerraGenerator.chunkKey(cx, cz));
                    }
                }
            }
            List<Long> ordered = new ArrayList<>(unique);
            ordered.sort(Comparator.comparingInt((Long ck) -> {
                long raw = ck;
                int cx = (int) (raw >> 32);
                int cz = (int) raw;
                return cx * cx + cz * cz;
            }).thenComparingInt(ck -> (int) (ck >> 32)).thenComparingInt(ck -> (int) ck.longValue()));
            return ordered;
        }

        boolean isUnlockedBlock(int bx, int bz) {
            return unlockedSectors.contains(SectorCoord.ofBlock(bx, bz));
        }

        /** O(1): 座標の周囲 margin 内に解放済み区画が含まれるか判定する。 */
        boolean isWithinUnlockedWithMargin(double x, double z, double margin) {
            int minBx = (int) Math.floor(x - margin);
            int maxBx = (int) Math.floor(x + margin);
            int minBz = (int) Math.floor(z - margin);
            int maxBz = (int) Math.floor(z + margin);
            SectorCoord min = SectorCoord.ofBlock(minBx, minBz);
            SectorCoord max = SectorCoord.ofBlock(maxBx, maxBz);
            for (int sx = min.x(); sx <= max.x(); sx++) {
                for (int sz = min.z(); sz <= max.z(); sz++) {
                    if (unlockedSectors.contains(new SectorCoord(sx, sz))) return true;
                }
            }
            return false;
        }

        boolean isTouchingLockedEdge(double x, double z, double threshold) {
            SectorCoord sector = SectorCoord.ofBlock((int) Math.floor(x), (int) Math.floor(z));
            if (!unlockedSectors.contains(sector)) return true;
            double eastEdge = sector.maxBlockX() + 1.0;
            double westEdge = sector.minBlockX();
            double southEdge = sector.maxBlockZ() + 1.0;
            double northEdge = sector.minBlockZ();
            if (eastEdge - x <= threshold && !unlockedSectors.contains(new SectorCoord(sector.x() + 1, sector.z()))) {
                return true;
            }
            if (x - westEdge <= threshold && !unlockedSectors.contains(new SectorCoord(sector.x() - 1, sector.z()))) {
                return true;
            }
            if (southEdge - z <= threshold && !unlockedSectors.contains(new SectorCoord(sector.x(), sector.z() + 1))) {
                return true;
            }
            return z - northEdge <= threshold && !unlockedSectors.contains(new SectorCoord(sector.x(), sector.z() - 1));
        }

        Pos clampToNearestUnlocked(Pos pos) {
            double bestDistSq = Double.MAX_VALUE;
            double bestX = 0.5;
            double bestZ = 0.5;
            for (SectorCoord sector : unlockedSectors) {
                double minX = sector.minBlockX() + 0.5;
                double maxX = sector.maxBlockX() + 0.5;
                double minZ = sector.minBlockZ() + 0.5;
                double maxZ = sector.maxBlockZ() + 0.5;
                double cx = Math.max(minX, Math.min(maxX, pos.x()));
                double cz = Math.max(minZ, Math.min(maxZ, pos.z()));
                double dx = pos.x() - cx;
                double dz = pos.z() - cz;
                double distSq = dx * dx + dz * dz;
                if (distSq < bestDistSq) {
                    bestDistSq = distSq;
                    bestX = cx;
                    bestZ = cz;
                }
            }
            return pos.withX(bestX).withZ(bestZ);
        }
    }

    /** ステラシード空間内に配置する拠点帰還ゲート。 */
    private final class ReturnPortal {
        final UserWorld world;
        final Pos origin;
        final int yawTenths;
        final Map<Player, Model> viewers = new HashMap<>();
        final Set<UUID> initiallyInside = new HashSet<>();
        final Map<UUID, Long> returnCooldown = new HashMap<>();
        final Entity label = new Entity(EntityType.TEXT_DISPLAY);
        final SpawnEntityPacket labelSpawn;
        final DestroyEntitiesPacket labelDestroy;
        final Model javaModel;
        final Model javaFallback;
        final Model bedrockModel;
        Entity interaction;
        int ageTicks;

        ReturnPortal(UserWorld world, Pos origin) {
            this.world = world;
            this.origin = origin;
            this.yawTenths = Math.floorMod(Math.round((origin.yaw() % 360f) * 10f), 3600);
            Pos flatOrigin = origin.withView(0f, 0f);

            var marker = new Entity(EntityType.TEXT_DISPLAY);
            var fallbackItem = new ItemEntity(ItemStack.of(Material.AMETHYST_CLUSTER));
            marker.setNoGravity(true);
            fallbackItem.setNoGravity(true);
            long payload = (long) yawTenths << 40;
            bedrockModel = new Model(
                    List.of(
                            bedrockSpawn(marker, flatOrigin, payload), marker.getMetadataPacket(),
                            bedrockSpawn(fallbackItem, flatOrigin.add(0, 1.25, 0), payload), fallbackItem.getMetadataPacket()),
                    new DestroyEntitiesPacket(List.of(marker.getEntityId(), fallbackItem.getEntityId())));

            double halfAngle = Math.toRadians(-yawTenths / 10.0) / 2.0;
            float[] rotation = {0f, (float) Math.sin(halfAngle), 0f, (float) Math.cos(halfAngle)};
            var itemDisplay = new Entity(EntityType.ITEM_DISPLAY);
            itemDisplay.setNoGravity(true);
            itemDisplay.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
                // 透過レンダーレイヤー（STAINED_GLASS）＋発光輝度15で半透明オーロラ膜を滑らかに描画する。
                meta.setItemStack(ItemStack.of(Material.LIGHT_BLUE_STAINED_GLASS)
                        .with(DataComponents.ITEM_MODEL, PORTAL_ITEM_MODEL));
                meta.setBrightness(15, 15);
                meta.setLeftRotation(rotation);
                meta.setScale(Vec.ONE);
            });
            javaModel = new Model(
                    List.of(spawn(itemDisplay, flatOrigin, itemDisplay.getUuid()), itemDisplay.getMetadataPacket()),
                    new DestroyEntitiesPacket(itemDisplay.getEntityId()));

            var fallbackStar = new Entity(EntityType.ITEM_DISPLAY);
            fallbackStar.setNoGravity(true);
            fallbackStar.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
                meta.setItemStack(ItemStack.of(Material.AMETHYST_CLUSTER));
                meta.setScale(new Vec(1.1, 1.1, 1.1));
            });
            javaFallback = new Model(
                    List.of(spawn(fallbackStar, flatOrigin.add(0, 1.4, 0), fallbackStar.getUuid()),
                            fallbackStar.getMetadataPacket()),
                    new DestroyEntitiesPacket(fallbackStar.getEntityId()));

            label.setNoGravity(true);
            label.editEntityMeta(TextDisplayMeta.class, meta -> {
                meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
                meta.setShadow(true);
                meta.setLineWidth(260);
                meta.setText(Component.text("拠点へ帰還", NamedTextColor.AQUA, TextDecoration.BOLD)
                        .append(Component.newline())
                        .append(Component.text("触れる / クリックで戻る", NamedTextColor.GRAY)));
            });
            labelSpawn = spawn(label, flatOrigin.add(0, 3.35, 0), label.getUuid());
            labelDestroy = new DestroyEntitiesPacket(label.getEntityId());
        }

        synchronized boolean matchesInteraction(Entity target) {
            return target != null && interaction == target && !interaction.isRemoved();
        }

        synchronized void markInitiallyInside(UUID playerId) {
            initiallyInside.add(playerId);
        }

        synchronized boolean tryClaimReturn(UUID playerId) {
            long now = System.nanoTime();
            Long until = returnCooldown.get(playerId);
            if (until != null && now < until) return false;
            returnCooldown.put(playerId, now + RETURN_COOLDOWN_NANOS);
            initiallyInside.add(playerId);
            return true;
        }

        synchronized void releaseReturnClaim(UUID playerId) {
            returnCooldown.remove(playerId);
        }

        synchronized void forget(Player viewer, boolean sendDestroy) {
            hide(viewer, sendDestroy);
            initiallyInside.remove(viewer.getUuid());
            returnCooldown.remove(viewer.getUuid());
        }

        synchronized void mountInteraction() {
            InstanceContainer instance = world.instance;
            if (closed || world.disposed || instance == null || interaction != null) return;
            var entity = new Entity(EntityType.INTERACTION);
            entity.setNoGravity(true);
            entity.setHasPhysics(false);
            entity.setBoundingBox(2.0, 2.8, 2.0);
            entity.editEntityMeta(InteractionMeta.class, meta -> {
                meta.setWidth(2.0f);
                meta.setHeight(2.8f);
                meta.setResponse(true);
            });
            this.interaction = entity;
            returnInteractions.add(entity);
            var mounted = entity.setInstance(instance, origin.withView(0f, 0f));
            ServerExceptions.observe("StellaSeedWorlds#mountReturnPortal:" + world.ownerUserId, mounted);
        }

        void tick(Set<Player> players) {
            List<Player> toReturn = null;
            synchronized (this) {
                ageTicks += TICK_INTERVAL;
                Set<Player> active = new HashSet<>();
                for (Player player : players) {
                    if (!player.isOnline() || player.isRemoved() || player.isDead()) continue;
                    active.add(player);
                }
                for (Player old : List.copyOf(viewers.keySet())) {
                    if (!active.contains(old)) hide(old, true);
                }
                for (Player viewer : active) {
                    Model target = BedrockInventoryBridge.isBedrock(viewer)
                            ? bedrockModel
                            : javaPackReady.test(viewer) ? javaModel : javaFallback;
                    Model current = viewers.get(viewer);
                    if (current != target) {
                        if (current != null) viewer.sendPacket(current.destroy());
                        viewer.sendPackets(target.spawn());
                        if (current == null) {
                            viewer.sendPacket(labelSpawn);
                            viewer.sendPacket(label.getMetadataPacket());
                        }
                        viewers.put(viewer, target);
                    }
                    if (shouldStepInReturn(viewer)) {
                        if (toReturn == null) toReturn = new ArrayList<>(2);
                        toReturn.add(viewer);
                    }
                }
                if (!viewers.isEmpty()) {
                    Pos center = origin.add(0, 1.45, 0);
                    var rod = new ParticlePacket(Particle.END_ROD, center, new Vec(0.75, 1.0, 0.75), 0.014f, 3);
                    var glow = new ParticlePacket(Particle.GLOW, center, new Vec(0.65, 0.95, 0.65), 0.018f, 4);
                    var enchant = new ParticlePacket(Particle.ENCHANT, center.add(0, 0.25, 0), new Vec(0.85, 0.95, 0.85), 0.35f, 4);
                    for (Player viewer : viewers.keySet()) {
                        if (viewer.isOnline() && viewer.getInstance() == world.instance) {
                            viewer.sendPackets(rod, glow, enchant);
                        }
                    }
                }
            }
            if (toReturn != null) {
                for (Player viewer : toReturn) {
                    returnToBase(world, viewer);
                }
            }
        }

        private boolean shouldStepInReturn(Player player) {
            if (ageTicks < RETURN_GRACE_TICKS || player.getGameMode() == GameMode.SPECTATOR
                    || player.getOpenInventory() != null) return false;
            Pos pos = player.getPosition();
            double dx = pos.x() - origin.x();
            double dz = pos.z() - origin.z();
            double distSq = dx * dx + dz * dz;
            double dy = pos.y() - origin.y();
            UUID id = player.getUuid();
            if (initiallyInside.contains(id)) {
                if (distSq > RETURN_LEAVE_RADIUS_SQUARED || dy < -1.0 || dy > 3.2) {
                    initiallyInside.remove(id);
                }
                return false;
            }
            return dy >= -0.5 && dy <= 2.6 && distSq <= RETURN_STEP_RADIUS_SQUARED;
        }

        synchronized void hide(Player viewer, boolean sendDestroy) {
            Model old = viewers.remove(viewer);
            if (old == null || !sendDestroy || !viewer.isOnline() || viewer.isRemoved()) return;
            viewer.sendPacket(labelDestroy);
            viewer.sendPacket(old.destroy());
        }

        synchronized void destroyAll() {
            for (Player viewer : List.copyOf(viewers.keySet())) {
                hide(viewer, true);
            }
            viewers.clear();
            initiallyInside.clear();
            returnCooldown.clear();
            if (interaction != null) {
                returnInteractions.remove(interaction);
                if (!interaction.isRemoved()) {
                    try {
                        interaction.remove();
                    } catch (RuntimeException failure) {
                        ServerExceptions.report("StellaSeedWorlds#removeReturnPortal:" + world.ownerUserId, failure);
                    }
                }
                interaction = null;
            }
        }

        private SpawnEntityPacket bedrockSpawn(Entity entity, Pos point, long payload) {
            return spawn(entity, point, new UUID(BEDROCK_PORTAL_MARKER, payload | Integer.toUnsignedLong(entity.getEntityId())));
        }

        private SpawnEntityPacket spawn(Entity entity, Pos point, UUID uuid) {
            return new SpawnEntityPacket(entity.getEntityId(), uuid, entity.getEntityType(), point, 0f, 0, Vec.ZERO);
        }
    }

    private record Model(List<ServerPacket> spawn, DestroyEntitiesPacket destroy) {}
}
