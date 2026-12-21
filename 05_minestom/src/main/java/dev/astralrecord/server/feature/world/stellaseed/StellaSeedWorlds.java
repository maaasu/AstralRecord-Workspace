package dev.astralrecord.server.feature.world.stellaseed;

import com.dfsek.terra.api.block.entity.BlockEntity;
import com.dfsek.terra.api.block.state.BlockState;
import com.dfsek.terra.api.config.ConfigPack;
import com.dfsek.terra.api.world.ServerWorld;
import com.dfsek.terra.api.world.biome.generation.BiomeProvider;
import com.dfsek.terra.api.world.chunk.generation.ChunkGenerator;
import com.dfsek.terra.api.world.chunk.generation.ProtoChunk;
import com.dfsek.terra.api.world.chunk.generation.ProtoWorld;
import com.dfsek.terra.api.world.chunk.generation.stage.GenerationStage;
import com.dfsek.terra.api.world.info.WorldProperties;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.MinecraftServer;
import net.minestom.server.color.Color;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.BlockVec;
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
import net.minestom.server.instance.generator.GenerationUnit;
import net.minestom.server.instance.generator.Generator;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.BlockChangePacket;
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
 * 入退場・Java シェーダー霧バイオーム・Bedrock フェイクブロック境界・生成制限を管理する。
 */
public final class StellaSeedWorlds implements AutoCloseable {
    /** 50_resourcepack/assets/minecraft/shaders/include/fog.glsl が検知する専用霧色マーカー（非バニラ青緑）。 */
    public static final int SHADER_FOG_COLOR_RGB = 0x154B4A;
    /** 初期解放エリアの移動可能半径（-24..+24 の 48x48 ブロック）。 */
    public static final int PLAYABLE_HALF_EXTENT = 24;
    /** 境界の視覚壁（Bedrock フェイクブロック）を配置する座標。 */
    public static final int WALL_COORDINATE = PLAYABLE_HALF_EXTENT + 1;
    /** Terra で生成を許可するチャンク半径（[-2, 2] のみ生成し、外側は生成阻害する）。 */
    public static final int GENERATED_CHUNK_RADIUS = 2;

    static final String PORTAL_ITEM_MODEL = "astralrecord:stella_seed_portal";
    static final long BEDROCK_PORTAL_MARKER = 0x415354535350544CL;

    private static final Key STELLA_BIOME_KEY = Key.key("astralrecord", "stella_seed");
    private static final int MIN_Y = -64;
    private static final int MAX_Y = 320;
    private static final int SEA_LEVEL = 63;
    private static final int TICK_INTERVAL = 5;
    private static final int RETURN_GRACE_TICKS = 20;
    private static final long IDLE_UNLOAD_NANOS = 60_000_000_000L;
    private static final long NOTICE_COOLDOWN_NANOS = 1_500_000_000L;
    private static final long RETURN_COOLDOWN_NANOS = 2_000_000_000L;
    private static final double RETURN_STEP_RADIUS_SQUARED = 1.25 * 1.25;
    private static final double RETURN_LEAVE_RADIUS_SQUARED = 2.0 * 2.0;
    private static final int BEDROCK_WALL_LOCAL_SPAN = 14;
    private static final int BEDROCK_WALL_HEIGHT = 7;

    private final Path terraDataFolder;
    private final Worlds worlds;
    private final PlayerSessions sessions;
    private final Predicate<Player> javaPackReady;
    private final RegistryKey<Biome> stellaBiome;
    private final ExecutorService loader = Executors.newVirtualThreadPerTaskExecutor();
    private final Map<UUID, UserWorld> byOwner = new ConcurrentHashMap<>();
    private final Map<Instance, UserWorld> byInstance = new ConcurrentHashMap<>();
    private final Set<Entity> returnInteractions = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> boundaryNoticeCooldown = new ConcurrentHashMap<>();
    private final Map<UUID, Set<BlockVec>> bedrockFakeWalls = new ConcurrentHashMap<>();
    private final Map<UUID, Long> enterCooldown = new ConcurrentHashMap<>();
    private final Object platformLock = new Object();
    private volatile StellaSeedTerraPlatform terraPlatform;
    private final Task ticker;
    private volatile boolean closed;

    public StellaSeedWorlds(Path serverRoot, Worlds worlds, PlayerSessions sessions, Predicate<Player> javaPackReady) {
        this.terraDataFolder = Objects.requireNonNull(serverRoot).resolve("runtime").resolve("terra");
        this.worlds = Objects.requireNonNull(worlds);
        this.sessions = Objects.requireNonNull(sessions);
        this.javaPackReady = Objects.requireNonNull(javaPackReady);
        this.stellaBiome = registerStellaSeedBiome();
        var interval = TaskSchedule.tick(TICK_INTERVAL);
        this.ticker = MinecraftServer.getSchedulerManager().buildTask(this::tickAll)
                .delay(interval).repeat(interval).schedule();
        registerGlobalListeners();
    }

    private UserWorld worldOf(Instance instance) {
        return instance == null ? null : byInstance.get(instance);
    }

    /** ステラシードの個人インスタンスかどうかを返す。 */
    public boolean isStellaSeed(Instance instance) {
        return worldOf(instance) != null;
    }

    /** HUD の位置表示向けにステラシードの地名を返す。 */
    public Worlds.HudLocation hudLocation(Instance instance) {
        UserWorld world = worldOf(instance);
        if (world == null) return null;
        return new Worlds.HudLocation("ステラシード", world.ownerName + " の開拓領域", null);
    }

    /** 帰還ゲートの操作エンティティかを判定する（AttackActions / ActionRing の優先判定用）。 */
    public boolean isReturnPortalInteraction(Entity entity) {
        return entity != null && returnInteractions.contains(entity) && !entity.isRemoved();
    }

    /** 左クリックで帰還ゲートに触れた場合の処理。 */
    public boolean handleLeftClick(Player player, Entity target) {
        if (!isReturnPortalInteraction(target)) return false;
        UserWorld world = worldOf(player.getInstance());
        ReturnPortal portal = world == null ? null : world.returnPortal;
        if (portal == null || !portal.matchesInteraction(target)) return false;
        returnToBase(world, player);
        return true;
    }

    /** 対象オーナー（userId）のステラシード個人空間へ入場する。 */
    public void enter(Player player, UUID ownerUserId, String ownerName) {
        if (closed || player == null || ownerUserId == null || !player.isOnline() || player.isDead()) return;
        var session = sessions.gameplay(player);
        if (session == null) return;
        long now = System.nanoTime();
        Long until = enterCooldown.get(player.getUuid());
        if (until != null && now < until) return;
        enterCooldown.put(player.getUuid(), now + RETURN_COOLDOWN_NANOS);

        UserWorld existing = byOwner.get(ownerUserId);
        if (existing != null && existing.ready && !existing.disposed) {
            existing.ownerName = ownerName != null && !ownerName.isBlank() ? ownerName : existing.ownerName;
            transferInto(player, session, existing);
            return;
        }

        player.sendActionBar(Component.text("✦ ステラシード領域を展開しています...", NamedTextColor.AQUA));
        String safeOwnerName = ownerName == null || ownerName.isBlank() ? ownerUserId.toString().substring(0, 8) : ownerName;
        var future = CompletableFuture.supplyAsync(() -> getOrCreateWorld(ownerUserId, safeOwnerName), loader);
        ServerExceptions.observe("StellaSeedWorlds#enter:" + ownerUserId, future);
        future.whenComplete((world, failure) -> MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            if (closed || !player.isOnline() || !sessions.isCurrent(player, session)) return;
            if (failure != null || world == null || world.disposed) {
                enterCooldown.remove(player.getUuid());
                player.sendMessage(Component.text("ステラシード領域の生成に失敗しました。時間をおいてもう一度お試しください。",
                        NamedTextColor.RED));
                return;
            }
            transferInto(player, session, world);
        }));
    }

    /** プレイヤーごとの決定的シード値を算出する。 */
    public static long seedForUser(UUID ownerUserId) {
        long mixed = ownerUserId.getMostSignificantBits() ^ Long.rotateLeft(ownerUserId.getLeastSignificantBits(), 17);
        mixed ^= (mixed >>> 33);
        mixed *= 0xff51afd7ed558ccdL;
        mixed ^= (mixed >>> 33);
        mixed *= 0xc4ceb9fe1a85ec53L;
        return mixed ^ (mixed >>> 33);
    }

    /** 指定チャンク座標が実験生成範囲内かどうかを返す。 */
    public static boolean isChunkAllowed(int chunkX, int chunkZ) {
        return Math.abs(chunkX) <= GENERATED_CHUNK_RADIUS && Math.abs(chunkZ) <= GENERATED_CHUNK_RADIUS;
    }

    /** 座標を初期解放エリア（-24..+24）内へ丸める。 */
    public static Pos clampToPlayableArea(Pos position) {
        double max = PLAYABLE_HALF_EXTENT - 0.15;
        double clampedX = Math.max(-max, Math.min(max, position.x()));
        double clampedZ = Math.max(-max, Math.min(max, position.z()));
        return position.withX(clampedX).withZ(clampedZ);
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        ticker.cancel();
        for (UserWorld world : List.copyOf(byOwner.values())) {
            disposeWorld(world);
        }
        byOwner.clear();
        byInstance.clear();
        returnInteractions.clear();
        bedrockFakeWalls.clear();
        boundaryNoticeCooldown.clear();
        enterCooldown.clear();
        loader.shutdownNow();
    }

    private void registerGlobalListeners() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerDisconnectEvent.class, event -> {
            Player player = event.getPlayer();
            UUID id = player.getUuid();
            bedrockFakeWalls.remove(id);
            boundaryNoticeCooldown.remove(id);
            enterCooldown.remove(id);
            for (UserWorld world : byOwner.values()) {
                ReturnPortal portal = world.returnPortal;
                if (portal != null) {
                    portal.forget(player, false);
                }
            }
        });
        events.addListener(PlayerEntityInteractEvent.class, event -> {
            if (event.getHand() != net.minestom.server.entity.PlayerHand.MAIN) return;
            Player player = event.getPlayer();
            UserWorld world = worldOf(player.getInstance());
            ReturnPortal portal = world == null ? null : world.returnPortal;
            if (portal != null && portal.matchesInteraction(event.getTarget())) {
                returnToBase(world, player);
            }
        });
        events.addListener(PlayerDeathEvent.class, event -> {
            Player player = event.getPlayer();
            UserWorld world = worldOf(player.getInstance());
            if (world == null) return;
            bedrockFakeWalls.remove(player.getUuid());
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
            bedrockFakeWalls.remove(player.getUuid());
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

    private UserWorld getOrCreateWorld(UUID ownerUserId, String ownerName) {
        UserWorld created = null;
        while (true) {
            UserWorld existing = byOwner.get(ownerUserId);
            if (existing != null && !existing.disposed) {
                existing.readyFuture.join();
                if (!existing.disposed) return existing;
            }
            if (created == null) {
                created = new UserWorld(ownerUserId, ownerName);
            }
            if (existing == null) {
                if (byOwner.putIfAbsent(ownerUserId, created) == null) break;
            } else {
                if (byOwner.replace(ownerUserId, existing, created)) break;
            }
        }
        try {
            initializeWorld(created);
            // 初回 Terra ロードに時間がかかっても直後に idle 回収されないよう時刻を更新してから公開する。
            created.lastOccupiedNanos = System.nanoTime();
            created.ready = true;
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
        StellaSeedTerraPlatform platform = platform();
        ConfigPack pack = platform.overworldPack();
        long seed = seedForUser(world.ownerUserId);
        ChunkGenerator terraGenerator = pack.getGeneratorProvider().newInstance(pack);
        BiomeProvider biomeProvider = pack.getBiomeProvider();

        int[] landOffset = findDryLandOffset(platform, terraGenerator, biomeProvider, seed);
        BoundedTerraGenerator generator = new BoundedTerraGenerator(
                platform, pack, terraGenerator, biomeProvider, seed, landOffset[0], landOffset[1], stellaBiome);

        InstanceContainer instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        if (!instance.getCachedDimensionType().hasFixedTime() && instance.defaultClock() != null) {
            // Java 霧色マーカーが昼夜サイクルで変化しないよう正午に固定する。
            instance.setTime(6000L);
            instance.defaultClock().pause();
            instance.refreshTime();
        }
        instance.setGenerator(generator);
        world.instance = instance;
        byInstance.put(instance, world);

        // 初期解放エリアの 5x5 チャンク（[-2, 2]）を先読みして地形とスポーン高さを確定させる。
        List<CompletableFuture<Chunk>> loads = new ArrayList<>();
        for (int cx = -GENERATED_CHUNK_RADIUS; cx <= GENERATED_CHUNK_RADIUS; cx++) {
            for (int cz = -GENERATED_CHUNK_RADIUS; cz <= GENERATED_CHUNK_RADIUS; cz++) {
                loads.add(instance.loadChunk(cx, cz));
            }
        }
        CompletableFuture.allOf(loads.toArray(CompletableFuture[]::new)).join();
        generator.clearCache();

        int spawnY = findSafeSurfaceY(instance, 0, 0);
        ensureSafeLandingPad(instance, 0, spawnY - 1, 0);
        world.spawn = new Pos(0.5, spawnY, 0.5, 0f, 0f);

        int gateZ = -5;
        int gateY = findSafeSurfaceY(instance, 0, gateZ);
        ensureSafeLandingPad(instance, 0, gateY - 1, gateZ);
        Pos returnOrigin = new Pos(0.5, gateY, gateZ + 0.5, 0f, 0f);
        world.returnPortal = new ReturnPortal(world, returnOrigin);
        attachInstanceListeners(world);
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            ReturnPortal portal = world.returnPortal;
            if (!closed && !world.disposed && portal != null) {
                portal.mountInteraction();
            }
        });
    }

    /** (0, 0) が海や崖にならないよう、Terra ノイズ座標上の陸地オフセットを決定的に探索する。 */
    private static int[] findDryLandOffset(
            StellaSeedTerraPlatform platform, ChunkGenerator generator, BiomeProvider biomeProvider, long seed) {
        WorldProperties props = new SimpleWorldProperties(seed);
        Block[] columnBuffer = new Block[MAX_Y - MIN_Y];
        ProtoChunk probe = new ProbeProtoChunk(platform, columnBuffer);
        for (int attempt = 0; attempt < 48; attempt++) {
            int offsetX = attempt == 0 ? 0 : ((attempt % 7) - 3) * 16;
            int offsetZ = attempt == 0 ? 0 : ((attempt / 7) - 3) * 16;
            java.util.Arrays.fill(columnBuffer, Block.AIR);
            generator.generateChunkData(probe, props, biomeProvider, offsetX, offsetZ);
            for (int y = MAX_Y - 1; y >= SEA_LEVEL; y--) {
                Block block = columnBuffer[y - MIN_Y];
                if (block.air()) continue;
                if (block.solid() && !block.liquid() && !block.compare(Block.WATER) && !block.compare(Block.LAVA)) {
                    return new int[] {offsetX, offsetZ};
                }
                break;
            }
        }
        return new int[] {0, 0};
    }

    private static int findSafeSurfaceY(Instance instance, int x, int z) {
        for (int y = MAX_Y - 4; y >= MIN_Y + 4; y--) {
            Block ground = instance.getBlock(x, y, z);
            if (ground.air() || !ground.solid() || ground.liquid()) continue;
            if (instance.getBlock(x, y + 1, z).air() && instance.getBlock(x, y + 2, z).air()) {
                return y + 1;
            }
        }
        return SEA_LEVEL + 2;
    }

    private static void ensureSafeLandingPad(Instance instance, int centerX, int floorY, int centerZ) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int x = centerX + dx;
                int z = centerZ + dz;
                Block current = instance.getBlock(x, floorY, z);
                if (!current.solid() || current.liquid()) {
                    instance.setBlock(x, floorY, z,
                            (dx == 0 && dz == 0) ? Block.POLISHED_DEEPSLATE : Block.DEEPSLATE_TILES);
                }
                for (int dy = 1; dy <= 3; dy++) {
                    Block above = instance.getBlock(x, floorY + dy, z);
                    if (!above.air()) instance.setBlock(x, floorY + dy, z, Block.AIR);
                }
            }
        }
    }

    private void attachInstanceListeners(UserWorld world) {
        EventNode<InstanceEvent> node = EventNode.type("stella-seed-" + world.ownerUserId, EventFilter.INSTANCE);
        node.addListener(PlayerMoveEvent.class, event -> onMove(world, event));
        world.instance.eventNode().addChild(node);
    }

    private void onMove(UserWorld world, PlayerMoveEvent event) {
        if (event.isCancelled()) return;
        Player player = event.getPlayer();
        Pos next = event.getNewPosition();
        if (next.y() < MIN_Y + 2) {
            event.setNewPosition(world.spawn);
            return;
        }
        double limit = PLAYABLE_HALF_EXTENT;
        if (Math.abs(next.x()) > limit || Math.abs(next.z()) > limit) {
            Pos clamped = clampToPlayableArea(next);
            event.setNewPosition(clamped);
            notifyBoundaryReached(player, clamped);
        }
    }

    private void notifyBoundaryReached(Player player, Pos at) {
        long now = System.nanoTime();
        Long last = boundaryNoticeCooldown.get(player.getUuid());
        if (last != null && now - last < NOTICE_COOLDOWN_NANOS) return;
        boundaryNoticeCooldown.put(player.getUuid(), now);
        player.sendActionBar(Component.text("✦ 未開拓の境界です（これ以上先はまだ解放されていません）", NamedTextColor.AQUA));
        player.playSound(Sound.sound(Key.key("minecraft:block.amethyst_block.chime"),
                Sound.Source.BLOCK, 0.45f, 1.35f), Sound.Emitter.self());
        player.sendPacket(new ParticlePacket(Particle.END_ROD, at.add(0, 1.2, 0), new Vec(0.45, 0.7, 0.45), 0.02f, 10));
    }

    private void transferInto(Player player, PlayerSessions.Session session, UserWorld world) {
        if (closed || world.disposed || !player.isOnline() || !sessions.isCurrent(player, session)) return;
        world.lastOccupiedNanos = System.nanoTime();
        bedrockFakeWalls.remove(player.getUuid());
        ReturnPortal portal = world.returnPortal;
        if (portal != null) {
            portal.markInitiallyInside(player.getUuid());
        }
        player.setRespawnPoint(world.spawn);
        CompletableFuture<Void> moved = player.getInstance() == world.instance
                ? player.teleport(world.spawn)
                : player.setInstance(world.instance, world.spawn);
        ServerExceptions.observe("StellaSeedWorlds#transferInto:" + world.ownerUserId, moved);
        moved.whenComplete((ignored, failure) -> MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            if (failure != null || !player.isOnline() || player.getInstance() != world.instance) return;
            player.playSound(Sound.sound(Key.key("minecraft:entity.enderman.teleport"),
                    Sound.Source.PLAYER, 0.7f, 1.15f), Sound.Emitter.self());
            player.playSound(Sound.sound(Key.key("minecraft:block.amethyst_block.chime"),
                    Sound.Source.PLAYER, 0.65f, 1.2f), Sound.Emitter.self());
            player.sendActionBar(Component.text("✦ " + world.ownerName + " のステラシード領域へ移動しました",
                    NamedTextColor.AQUA));
            if (BedrockInventoryBridge.isBedrock(player)) {
                syncBedrockFakeWall(world, player);
            }
        }));
    }

    private void returnToBase(UserWorld world, Player player) {
        ReturnPortal portal = world.returnPortal;
        if (closed || world.disposed || !player.isOnline() || player.isDead()
                || player.getInstance() != world.instance || portal == null) return;
        if (!portal.tryClaimReturn(player.getUuid())) return;

        bedrockFakeWalls.remove(player.getUuid());
        portal.hide(player, true);
        player.playSound(Sound.sound(Key.key("minecraft:entity.enderman.teleport"),
                Sound.Source.PLAYER, 0.72f, 1.18f), Sound.Emitter.self());
        var travel = worlds.travel(player, Worlds.FIRST_WORLD);
        ServerExceptions.observe("StellaSeedWorlds#returnToBase:" + player.getUuid(), travel);
        travel.whenComplete((ignored, failure) -> {
            if (failure != null) {
                portal.releaseReturnClaim(player.getUuid());
            }
        });
    }

    private void tickAll() {
        if (closed || byOwner.isEmpty()) return;
        long now = System.nanoTime();
        for (UserWorld world : List.copyOf(byOwner.values())) {
            if (!world.ready || world.disposed || world.instance == null) continue;
            try {
                var players = world.instance.getPlayers();
                if (players.isEmpty()) {
                    if (now - world.lastOccupiedNanos >= IDLE_UNLOAD_NANOS) {
                        disposeWorld(world);
                    }
                    continue;
                }
                world.lastOccupiedNanos = now;
                ReturnPortal portal = world.returnPortal;
                if (portal != null) {
                    portal.tick(players);
                }
                for (Player player : players) {
                    if (!player.isOnline() || player.isRemoved() || player.isDead()) continue;
                    emitNearBoundaryParticles(player);
                    if (BedrockInventoryBridge.isBedrock(player)) {
                        syncBedrockFakeWall(world, player);
                    }
                }
            } catch (RuntimeException failure) {
                ServerExceptions.report("StellaSeedWorlds#tick:" + world.ownerUserId, failure);
            }
        }
    }

    /** 境界の 5 ブロック以内へ近づいたプレイヤーへ控えめな境界パーティクルを表示する。 */
    private static void emitNearBoundaryParticles(Player player) {
        Pos pos = player.getPosition();
        double limit = PLAYABLE_HALF_EXTENT;
        List<ServerPacket> packets = null;
        if (limit - Math.abs(pos.x()) <= 5.0) {
            double bx = pos.x() >= 0 ? limit + 0.5 : -limit - 0.5;
            packets = new ArrayList<>(2);
            packets.add(new ParticlePacket(Particle.END_ROD,
                    new Pos(bx, pos.y() + 1.4, pos.z()), new Vec(0.08, 1.2, 1.6), 0.01f, 3));
        }
        if (limit - Math.abs(pos.z()) <= 5.0) {
            double bz = pos.z() >= 0 ? limit + 0.5 : -limit - 0.5;
            if (packets == null) packets = new ArrayList<>(1);
            packets.add(new ParticlePacket(Particle.END_ROD,
                    new Pos(pos.x(), pos.y() + 1.4, bz), new Vec(1.6, 1.2, 0.08), 0.01f, 3));
        }
        if (packets != null) player.sendPackets(packets);
    }

    /**
     * 統合版プレイヤー向けに領域外周（x = ±25, z = ±25）へパケット限定のフェイクブロック障壁を送る。
     * 実ワールドのブロックは一切書き換えない。
     */
    private void syncBedrockFakeWall(UserWorld world, Player player) {
        Pos pos = player.getPosition();
        int px = pos.blockX();
        int pz = pos.blockZ();
        int baseY = Math.max(MIN_Y + 1, pos.blockY() - 1);
        Set<BlockVec> desired = new HashSet<>();

        // 東・西の境界壁（x = ±WALL_COORDINATE）
        if (WALL_COORDINATE - Math.abs(px) <= BEDROCK_WALL_LOCAL_SPAN + 4) {
            int wallX = px >= 0 ? WALL_COORDINATE : -WALL_COORDINATE;
            int minZ = Math.max(-WALL_COORDINATE, pz - BEDROCK_WALL_LOCAL_SPAN);
            int maxZ = Math.min(WALL_COORDINATE, pz + BEDROCK_WALL_LOCAL_SPAN);
            collectWallColumn(world.instance, wallX, minZ, maxZ, true, baseY, desired);
        }
        // 南・北の境界壁（z = ±WALL_COORDINATE）
        if (WALL_COORDINATE - Math.abs(pz) <= BEDROCK_WALL_LOCAL_SPAN + 4) {
            int wallZ = pz >= 0 ? WALL_COORDINATE : -WALL_COORDINATE;
            int minX = Math.max(-WALL_COORDINATE, px - BEDROCK_WALL_LOCAL_SPAN);
            int maxX = Math.min(WALL_COORDINATE, px + BEDROCK_WALL_LOCAL_SPAN);
            collectWallColumn(world.instance, wallZ, minX, maxX, false, baseY, desired);
        }

        Set<BlockVec> previous = bedrockFakeWalls.computeIfAbsent(player.getUuid(), ignored -> new HashSet<>());
        List<ServerPacket> packets = new ArrayList<>();
        for (BlockVec old : previous) {
            if (!desired.contains(old) && world.instance.isChunkLoaded(old)) {
                packets.add(new BlockChangePacket(old, world.instance.getBlock(old)));
            }
        }
        for (BlockVec next : desired) {
            if (!previous.contains(next)) {
                Block fake = ((next.blockX() + next.blockY() + next.blockZ()) & 1) == 0
                        ? Block.CYAN_STAINED_GLASS
                        : Block.LIGHT_BLUE_STAINED_GLASS;
                packets.add(new BlockChangePacket(next, fake));
            }
        }
        previous.clear();
        previous.addAll(desired);
        if (!packets.isEmpty()) {
            player.sendPackets(packets);
        }
    }

    private static void collectWallColumn(
            Instance instance, int fixedCoord, int start, int end, boolean fixedIsX, int baseY, Set<BlockVec> out) {
        for (int along = start; along <= end; along++) {
            int x = fixedIsX ? fixedCoord : along;
            int z = fixedIsX ? along : fixedCoord;
            if (!instance.isChunkLoaded(x >> 4, z >> 4)) continue;
            for (int dy = 0; dy < BEDROCK_WALL_HEIGHT; dy++) {
                int y = baseY + dy;
                if (y < MIN_Y || y >= MAX_Y) continue;
                if (instance.getBlock(x, y, z).air()) {
                    out.add(new BlockVec(x, y, z));
                }
            }
        }
    }

    private void disposeWorld(UserWorld world) {
        ReturnPortal portal;
        InstanceContainer instance;
        synchronized (world) {
            if (world.disposed) return;
            world.disposed = true;
            portal = world.returnPortal;
            world.returnPortal = null;
            instance = world.instance;
        }
        byOwner.remove(world.ownerUserId, world);
        if (portal != null) {
            portal.destroyAll();
        }
        if (instance != null) {
            byInstance.remove(instance, world);
            try {
                MinecraftServer.getInstanceManager().unregisterInstance(instance);
            } catch (RuntimeException failure) {
                ServerExceptions.report("StellaSeedWorlds#disposeWorld:" + world.ownerUserId, failure);
            }
        }
    }

    private final class UserWorld {
        final UUID ownerUserId;
        volatile String ownerName;
        final CompletableFuture<Void> readyFuture = new CompletableFuture<>();
        volatile boolean ready;
        volatile boolean disposed;
        volatile long lastOccupiedNanos = System.nanoTime();
        InstanceContainer instance;
        Pos spawn;
        volatile ReturnPortal returnPortal;

        UserWorld(UUID ownerUserId, String ownerName) {
            this.ownerUserId = ownerUserId;
            this.ownerName = ownerName;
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
                meta.setItemStack(ItemStack.of(Material.PAPER).with(DataComponents.ITEM_MODEL, PORTAL_ITEM_MODEL));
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
                meta.setText(Component.text("✦ 拠点へ帰還", NamedTextColor.AQUA, TextDecoration.BOLD)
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
            if (closed || world.disposed) return;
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
            var mounted = entity.setInstance(world.instance, origin.withView(0f, 0f));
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
                    var rod = new ParticlePacket(Particle.END_ROD, center, new Vec(0.65, 0.9, 0.65), 0.015f, 3);
                    var glow = new ParticlePacket(Particle.GLOW, center, new Vec(0.55, 0.85, 0.55), 0.02f, 3);
                    for (Player viewer : viewers.keySet()) {
                        if (viewer.isOnline() && viewer.getInstance() == world.instance) {
                            viewer.sendPackets(rod, glow);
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

    private record SimpleWorldProperties(long seed) implements WorldProperties {
        @Override public long getSeed() { return seed; }
        @Override public int getMaxHeight() { return MAX_Y; }
        @Override public int getMinHeight() { return MIN_Y; }
        @Override public Object getHandle() { return this; }
    }

    private static final class ProbeProtoChunk implements ProtoChunk {
        private final StellaSeedTerraPlatform platform;
        private final Block[] column;

        ProbeProtoChunk(StellaSeedTerraPlatform platform, Block[] column) {
            this.platform = platform;
            this.column = column;
        }

        @Override public int getMaxHeight() { return MAX_Y; }

        @Override
        public void setBlock(int x, int y, int z, BlockState blockState) {
            if (x == 0 && z == 0 && y >= MIN_Y && y < MAX_Y) {
                column[y - MIN_Y] = (Block) blockState.getHandle();
            }
        }

        @Override
        public BlockState getBlock(int x, int y, int z) {
            if (x == 0 && z == 0 && y >= MIN_Y && y < MAX_Y) {
                return StellaSeedTerraPlatform.wrapBlock(column[y - MIN_Y]);
            }
            return platform.getWorldHandle().air();
        }

        @Override public Object getHandle() { return this; }
    }

    /**
     * Terra を使って [-2, 2] チャンクのみを生成し、外側は空チャンクとして生成を阻害するジェネレータ。
     * 植生・木などの GenerationStage も領域境界内へ収める。
     */
    private static final class BoundedTerraGenerator implements Generator {
        private final StellaSeedTerraPlatform platform;
        private final ConfigPack pack;
        private final ChunkGenerator terraGenerator;
        private final BiomeProvider biomeProvider;
        private final WorldProperties props;
        private final int offsetChunkX;
        private final int offsetChunkZ;
        private final RegistryKey<Biome> stellaBiome;
        private final LoadingCache<Long, Block[]> chunkCache;
        private final ServerWorld virtualWorld;

        BoundedTerraGenerator(
                StellaSeedTerraPlatform platform, ConfigPack pack, ChunkGenerator terraGenerator,
                BiomeProvider biomeProvider, long seed, int offsetChunkX, int offsetChunkZ,
                RegistryKey<Biome> stellaBiome) {
            this.platform = platform;
            this.pack = pack;
            this.terraGenerator = terraGenerator;
            this.biomeProvider = biomeProvider;
            this.props = new SimpleWorldProperties(seed);
            this.offsetChunkX = offsetChunkX;
            this.offsetChunkZ = offsetChunkZ;
            this.stellaBiome = stellaBiome;
            this.chunkCache = Caffeine.newBuilder()
                    .maximumSize(64)
                    .expireAfterAccess(5, TimeUnit.SECONDS)
                    .build(this::generateBaseChunk);
            this.virtualWorld = new VirtualServerWorld();
        }

        void clearCache() {
            chunkCache.invalidateAll();
        }

        @Override
        public void generate(GenerationUnit unit) {
            int cx = unit.absoluteStart().chunkX();
            int cz = unit.absoluteStart().chunkZ();
            unit.modifier().fillBiome(stellaBiome);
            if (!isChunkAllowed(cx, cz)) {
                return;
            }
            int minY = unit.absoluteStart().blockY();
            int maxY = unit.absoluteEnd().blockY();
            Block[] blocks = chunkCache.get(chunkKey(cx, cz));
            if (blocks == null) return;
            var setter = unit.modifier();
            int baseX = cx << 4;
            int baseZ = cz << 4;
            synchronized (blocks) {
                for (int x = 0; x < 16; x++) {
                    int wx = baseX + x;
                    if (Math.abs(wx) > WALL_COORDINATE) continue;
                    for (int z = 0; z < 16; z++) {
                        int wz = baseZ + z;
                        if (Math.abs(wz) > WALL_COORDINATE) continue;
                        for (int y = Math.max(MIN_Y, minY); y < Math.min(MAX_Y, maxY); y++) {
                            Block block = blocks[index(x, y, z)];
                            if (block != null && !block.air()) {
                                setter.setBlock(wx, y, wz, block);
                            }
                        }
                    }
                }
            }
            unit.fork(forkSetter -> {
                ProtoWorld protoWorld = new BoundedProtoWorld(cx, cz, forkSetter);
                for (GenerationStage stage : pack.getStages()) {
                    try {
                        stage.populate(protoWorld);
                    } catch (RuntimeException failure) {
                        ServerExceptions.report("StellaSeedWorlds#populate(" + cx + "," + cz + ")", failure);
                    }
                }
            });
        }

        private Block[] generateBaseChunk(long key) {
            int cx = (int) (key >> 32);
            int cz = (int) key;
            Block[] blocks = new Block[16 * (MAX_Y - MIN_Y) * 16];
            ProtoChunk proto = new ProtoChunk() {
                @Override public int getMaxHeight() { return MAX_Y; }

                @Override
                public void setBlock(int x, int y, int z, BlockState blockState) {
                    if (x < 0 || x >= 16 || z < 0 || z >= 16 || y < MIN_Y || y >= MAX_Y) return;
                    blocks[index(x, y, z)] = (Block) blockState.getHandle();
                }

                @Override
                public BlockState getBlock(int x, int y, int z) {
                    if (x < 0 || x >= 16 || z < 0 || z >= 16 || y < MIN_Y || y >= MAX_Y) {
                        return platform.getWorldHandle().air();
                    }
                    Block b = blocks[index(x, y, z)];
                    return b == null ? platform.getWorldHandle().air() : StellaSeedTerraPlatform.wrapBlock(b);
                }

                @Override public Object getHandle() { return blocks; }
            };
            terraGenerator.generateChunkData(proto, props, biomeProvider, cx + offsetChunkX, cz + offsetChunkZ);
            return blocks;
        }

        private static long chunkKey(int cx, int cz) {
            return (((long) cx) << 32) | (cz & 0xffffffffL);
        }

        private static int index(int x, int y, int z) {
            return ((y - MIN_Y) << 8) | (z << 4) | x;
        }

        private BlockState cachedBlock(int worldX, int worldY, int worldZ) {
            if (worldY < MIN_Y || worldY >= MAX_Y) return platform.getWorldHandle().air();
            int cx = worldX >> 4;
            int cz = worldZ >> 4;
            Block[] blocks = chunkCache.get(chunkKey(cx, cz));
            if (blocks == null) return platform.getWorldHandle().air();
            Block b;
            synchronized (blocks) {
                b = blocks[index(worldX & 15, worldY, worldZ & 15)];
            }
            return b == null ? platform.getWorldHandle().air() : StellaSeedTerraPlatform.wrapBlock(b);
        }

        private final class BoundedProtoWorld implements ProtoWorld {
            private final int centerChunkX;
            private final int centerChunkZ;
            private final Block.Setter setter;

            BoundedProtoWorld(int centerChunkX, int centerChunkZ, Block.Setter setter) {
                this.centerChunkX = centerChunkX;
                this.centerChunkZ = centerChunkZ;
                this.setter = setter;
            }

            @Override public int centerChunkX() { return centerChunkX + offsetChunkX; }
            @Override public int centerChunkZ() { return centerChunkZ + offsetChunkZ; }
            @Override public ServerWorld getWorld() { return virtualWorld; }

            @Override
            public void setBlockState(int x, int y, int z, BlockState data, boolean physics) {
                int localX = x - (offsetChunkX << 4);
                int localZ = z - (offsetChunkZ << 4);
                if (y < MIN_Y || y >= MAX_Y || Math.abs(localX) > WALL_COORDINATE || Math.abs(localZ) > WALL_COORDINATE) {
                    return;
                }
                Block block = (Block) data.getHandle();
                setter.setBlock(localX, y, localZ, block);
                Block[] blocks = chunkCache.getIfPresent(chunkKey(localX >> 4, localZ >> 4));
                if (blocks != null) {
                    synchronized (blocks) {
                        blocks[index(localX & 15, y, localZ & 15)] = block;
                    }
                }
            }

            @Override
            public BlockState getBlockState(int x, int y, int z) {
                return cachedBlock(x - (offsetChunkX << 4), y, z - (offsetChunkZ << 4));
            }

            @Override public com.dfsek.terra.api.entity.Entity spawnEntity(double x, double y, double z, com.dfsek.terra.api.entity.EntityType entityType) { return null; }
            @Override public BlockEntity getBlockEntity(int x, int y, int z) { return null; }
            @Override public ChunkGenerator getGenerator() { return terraGenerator; }
            @Override public BiomeProvider getBiomeProvider() { return biomeProvider; }
            @Override public ConfigPack getPack() { return pack; }
            @Override public long getSeed() { return props.getSeed(); }
            @Override public int getMaxHeight() { return MAX_Y; }
            @Override public int getMinHeight() { return MIN_Y; }
            @Override public Object getHandle() { return setter; }
        }

        private final class VirtualServerWorld implements ServerWorld {
            @Override public com.dfsek.terra.api.world.chunk.Chunk getChunkAt(int x, int z) { return null; }
            @Override public void setBlockState(int x, int y, int z, BlockState data, boolean physics) {}
            @Override public com.dfsek.terra.api.entity.Entity spawnEntity(double x, double y, double z, com.dfsek.terra.api.entity.EntityType entityType) { return null; }
            @Override public BlockState getBlockState(int x, int y, int z) { return cachedBlock(x - (offsetChunkX << 4), y, z - (offsetChunkZ << 4)); }
            @Override public BlockEntity getBlockEntity(int x, int y, int z) { return null; }
            @Override public ChunkGenerator getGenerator() { return terraGenerator; }
            @Override public BiomeProvider getBiomeProvider() { return biomeProvider; }
            @Override public ConfigPack getPack() { return pack; }
            @Override public long getSeed() { return props.getSeed(); }
            @Override public int getMaxHeight() { return MAX_Y; }
            @Override public int getMinHeight() { return MIN_Y; }
            @Override public Object getHandle() { return this; }
        }
    }
}
