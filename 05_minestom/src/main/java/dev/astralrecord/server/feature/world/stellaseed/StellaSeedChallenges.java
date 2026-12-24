package dev.astralrecord.server.feature.world.stellaseed;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.challenge.hud.ChallengeHud;
import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.economy.currency.EconomySettlement;
import dev.astralrecord.server.feature.inventory.persistence.InventoryItemGrant;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.mob.MobDeathPresentation;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import net.minestom.server.MinecraftServer;
import net.minestom.server.color.Color;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.BlockVec;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.ItemEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.event.EventFilter;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.entity.EntityDeathEvent;
import net.minestom.server.event.instance.RemoveEntityFromInstanceEvent;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerEntityInteractEvent;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.event.player.PlayerRespawnEvent;
import net.minestom.server.event.trait.InstanceEvent;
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
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/**
 * ステラシードの星標から開く挑戦インスタンス（AI 建築マップの読込・雑魚パック・ボス戦闘・クリア時の開拓解放）を管理する。
 */
public final class StellaSeedChallenges implements AutoCloseable {
    /** 挑戦完了・帰還時のコールバック先（StellaSeedWorlds が実装）。 */
    public interface Host {
        int onSectorCleared(UUID ownerUserId, long ownerGeneration, int sectorX, int sectorZ);

        void closeChallengeGate(UUID ownerUserId, int sectorX, int sectorZ, UUID runToken);

        void returnToSector(Player player, UUID ownerUserId, String ownerName, int sectorX, int sectorZ);
    }

    private static final int TICK_INTERVAL = 5;
    private static final PerfSection PERF_TICK = Perf.section("world.stella_challenges");
    private static final int MAX_ACTIVE_ENEMIES_PER_RUN = 56;
    private static final double MOB_PACK_TRIGGER_RADIUS_SQUARED = 40.0 * 40.0;
    // ボスフィールド（全バイオーム半径 16〜18m 程度）の内側へ入った時点で起動し、外周バリアで封鎖する。
    private static final int BOSS_ARENA_RADIUS = 17;
    private static final int BOSS_ARENA_RADIUS_SQUARED = BOSS_ARENA_RADIUS * BOSS_ARENA_RADIUS;
    private static final double BOSS_ARENA_BOSS_LIMIT = BOSS_ARENA_RADIUS - 1.0;
    private static final double BOSS_ARENA_ENTRY_RADIUS = 14.0;
    private static final double BOSS_ARENA_OUTER_WARP_RADIUS = BOSS_ARENA_RADIUS + 3.0;
    private static final int BOSS_ARENA_WALL_BELOW = 5;
    private static final int BOSS_ARENA_WALL_HEIGHT = 12;
    private static final double BOSS_ARENA_MIN_Y_OFFSET = -6.0;
    private static final double BOSS_ARENA_MAX_Y_OFFSET = BOSS_ARENA_WALL_HEIGHT - 1.0;
    private static final double BOSS_TRIGGER_RADIUS_SQUARED = 15.0 * 15.0;
    private static final long BOSS_NOTICE_COOLDOWN_NANOS = TimeUnit.SECONDS.toNanos(3);
    private static final long BOSS_WARP_COOLDOWN_NANOS = TimeUnit.MILLISECONDS.toNanos(1500);
    private static final double PORTAL_STEP_RADIUS_SQUARED = 1.35 * 1.35;
    private static final double PORTAL_LEAVE_RADIUS_SQUARED = 2.2 * 2.2;
    // 先行者がすぐ撤退しても、同行者の受付中に同じゲートで別の挑戦を再生成しない。
    private static final long IDLE_DISPOSE_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final long ENTER_COOLDOWN_NANOS = TimeUnit.SECONDS.toNanos(2);
    private static final int PORTAL_GRACE_TICKS = 25;
    // モブ・ボスの元ステータス格差を吸収するための基準目標ステータス（Tier 1 基準）。
    // 雑魚は 8〜12 体の群れで爽快になぎ倒せるよう個体を弱めに設定し、ボスは元ステータスの個性比率を ±15% だけ残す。
    private static final double NORMAL_BASE_HP = 75.0;
    private static final double NORMAL_BASE_ATK = 11.0;
    private static final double NORMAL_BASE_DEF = 8.0;
    private static final double ELITE_BASE_HP = 320.0;
    private static final double ELITE_BASE_ATK = 20.0;
    private static final double ELITE_BASE_DEF = 15.0;
    private static final double BOSS_BASE_HP = 3200.0;
    private static final double BOSS_BASE_ATK = 42.0;
    private static final double BOSS_BASE_DEF = 24.0;
    private static final double BOSS_PERSONALITY_MARGIN = 0.15;
    private static final double MOB_PERSONALITY_MARGIN = 0.12;

    enum CombatRole {
        NORMAL(NORMAL_BASE_HP, NORMAL_BASE_ATK, NORMAL_BASE_DEF, MOB_PERSONALITY_MARGIN),
        ELITE(ELITE_BASE_HP, ELITE_BASE_ATK, ELITE_BASE_DEF, MOB_PERSONALITY_MARGIN),
        BOSS(BOSS_BASE_HP, BOSS_BASE_ATK, BOSS_BASE_DEF, BOSS_PERSONALITY_MARGIN);

        final double baseHp;
        final double baseAtk;
        final double baseDef;
        final double personalityMargin;

        CombatRole(double baseHp, double baseAtk, double baseDef, double personalityMargin) {
            this.baseHp = baseHp;
            this.baseAtk = baseAtk;
            this.baseDef = baseDef;
            this.personalityMargin = personalityMargin;
        }
    }

    private final StellaSeedMapTemplates templates;
    private final MasterData.Source masterSource;
    private final Worlds worlds;
    private final PlayerSessions sessions;
    private final MessageCatalog messages;
    private final Function<Player, CombatDefense> playerDefense;
    private final Predicate<Player> javaPackReady;
    private final ExecutorService loader = Executors.newVirtualThreadPerTaskExecutor();
    private final Map<UUID, StellaRun> runsByToken = new ConcurrentHashMap<>();
    private final Map<Instance, StellaRun> runsByInstance = new ConcurrentHashMap<>();
    private final Set<Entity> portalInteractions = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> enterCooldown = new ConcurrentHashMap<>();
    private volatile BiConsumer<CombatMob, Player> defeatListener = (mob, player) -> {};
    private final Object mobCatalogLock = new Object();
    private volatile MobSnapshot mobSnapshot;
    private volatile Host host;
    private volatile EconomySettlement settlement;
    private final Task ticker;
    private volatile boolean closed;

    public void connectSettlement(EconomySettlement settlement) {
        this.settlement = settlement;
    }

    private record MobSnapshot(Map<String, JsonObject> enemies, List<JsonObject> bosses) {
        boolean usable() { return !enemies.isEmpty() && !bosses.isEmpty(); }
    }

    public StellaSeedChallenges(
            Path serverRoot,
            MasterData.Source masterSource,
            Worlds worlds,
            PlayerSessions sessions,
            MessageCatalog messages,
            Function<Player, CombatDefense> playerDefense,
            Predicate<Player> javaPackReady) {
        this(serverRoot, masterSource, worlds, sessions, messages, playerDefense, javaPackReady, ignored -> {});
    }

    public StellaSeedChallenges(
            Path serverRoot,
            MasterData.Source masterSource,
            Worlds worlds,
            PlayerSessions sessions,
            MessageCatalog messages,
            Function<Player, CombatDefense> playerDefense,
            Predicate<Player> javaPackReady,
            StellaSeedMapTemplates.TemplateFlush beforeTemplateRead) {
        this.templates = new StellaSeedMapTemplates(serverRoot, beforeTemplateRead);
        this.masterSource = Objects.requireNonNull(masterSource);
        this.worlds = Objects.requireNonNull(worlds);
        this.sessions = Objects.requireNonNull(sessions);
        this.messages = Objects.requireNonNull(messages);
        this.playerDefense = Objects.requireNonNull(playerDefense);
        this.javaPackReady = Objects.requireNonNull(javaPackReady);
        var interval = TaskSchedule.tick(TICK_INTERVAL);
        this.ticker = MinecraftServer.getSchedulerManager().buildTask(PERF_TICK.wrap(this::tickAll))
                .delay(interval).repeat(interval).schedule();
        registerGlobalListeners();
    }

    public void connectHost(Host host) {
        this.host = Objects.requireNonNull(host);
    }

    public void onDefeat(BiConsumer<CombatMob, Player> listener) {
        defeatListener = Objects.requireNonNull(listener);
    }

    record MapInfo(UUID token, StellaSeedArea area, int tier, Pos entry, Pos boss, boolean bossSpawned,
                   boolean cleared, Pos exit, int defeated) {}

    MapInfo mapInfo(Player player) {
        if (player == null || player.getInstance() == null) return null;
        StellaRun run = runsByInstance.get(player.getInstance());
        if (run == null || !run.ready || run.disposed) return null;
        RunPortal entry = run.entryReturnPortal;
        RunPortal exit = run.clearReturnPortal;
        return new MapInfo(run.runToken, run.area, run.tier, entry == null ? null : entry.origin,
                run.bossPos, run.bossSpawned, run.cleared.get(), exit == null ? null : exit.origin,
                run.defeatedEnemies.get());
    }

    public StellaSeedMapTemplates.TemplateSource previewTemplate(StellaSeedArea area) {
        return templates.resolveSource(area);
    }

    public boolean inRun(Player player) {
        return player != null && player.getInstance() != null && runsByInstance.containsKey(player.getInstance());
    }

    public boolean isRunInstance(Instance instance) {
        return instance != null && runsByInstance.containsKey(instance);
    }

    public String hudLocation(Instance instance) {
        StellaRun run = instance == null ? null : runsByInstance.get(instance);
        if (run == null) return null;
        return run.area.displayName() + " Tier." + run.tier;
    }

    /**
     * 挑戦中の進行状況・討伐数・ボス方向／HP を常設 HUD（Java 版固定パネル・統合版サイドバー）の行として返す。
     * アクションバーを直接上書きすると装備スキル・現在地・クエストガイド等の常設 HUD が点滅するため、必ずこちらへ統合する。
     */
    public List<ChallengeHud.Row> hudRows(Player player) {
        if (player == null) return List.of();
        Instance instance = player.getInstance();
        StellaRun run = instance == null ? null : runsByInstance.get(instance);
        if (run == null || run.disposed) return List.of();

        var rows = new ArrayList<ChallengeHud.Row>(3);
        rows.add(new ChallengeHud.Row(
                new ChallengeHud.Cell("ステラシード挑戦", "Tier." + run.tier, ChallengeHud.Tone.GOLD)));
        String defeated = Integer.toString(run.defeatedEnemies.get());
        CombatMob boss = run.bossEntity;
        Pos bossPos = run.bossPos;
        if (run.failed) {
            rows.add(new ChallengeHud.Row(
                    new ChallengeHud.Cell("入口のゲートから帰還", null, ChallengeHud.Tone.RED)));
        } else if (run.cleared.get()) {
            rows.add(new ChallengeHud.Row(
                    new ChallengeHud.Cell("クリア完了", null, ChallengeHud.Tone.GOLD),
                    new ChallengeHud.Cell("討伐", defeated, ChallengeHud.Tone.WHITE)));
            rows.add(new ChallengeHud.Row(
                    new ChallengeHud.Cell("ボス広場の帰還ゲートへ", null, ChallengeHud.Tone.WHITE)));
        } else if (run.bossSpawned && boss != null && !boss.isDead() && !boss.isRemoved()) {
            int hp = Math.max(0, (int) Math.ceil(boss.currentHealth()));
            int maxHp = Math.max(1, (int) Math.ceil(boss.maximumHealth()));
            String bossPlain = PlainTextComponentSerializer.plainText().serialize(run.bossName).strip();
            if (bossPlain.isEmpty()) bossPlain = "領域ボス";
            rows.add(new ChallengeHud.Row(
                    new ChallengeHud.Cell("ボス交戦中", null, ChallengeHud.Tone.RED),
                    new ChallengeHud.Cell("HP", hp + "/" + maxHp, ChallengeHud.Tone.RED)));
            if (!run.bossParticipants.contains(player.getUuid())) {
                rows.add(new ChallengeHud.Row(
                        new ChallengeHud.Cell("転送ゲートか外周から合流", null, ChallengeHud.Tone.GOLD)));
            } else {
                rows.add(new ChallengeHud.Row(
                        new ChallengeHud.Cell(bossPlain, null, ChallengeHud.Tone.WHITE)));
            }
        } else if (bossPos != null) {
            double dx = bossPos.x() - player.getPosition().x();
            double dz = bossPos.z() - player.getPosition().z();
            int distance = (int) Math.round(Math.hypot(dx, dz));
            String direction = cardinalDirection(dx, dz);
            rows.add(new ChallengeHud.Row(
                    new ChallengeHud.Cell("討伐", defeated, ChallengeHud.Tone.WHITE),
                    new ChallengeHud.Cell("ボス", direction + " 約" + distance + "m", ChallengeHud.Tone.GOLD)));
        } else {
            rows.add(new ChallengeHud.Row(
                    new ChallengeHud.Cell("討伐", defeated, ChallengeHud.Tone.WHITE)));
        }
        return StellaCartography.withSurvey(player, mapInfo(player), rows);
    }

    public boolean isInteraction(Entity entity) {
        return entity != null && portalInteractions.contains(entity) && !entity.isRemoved();
    }

    public boolean handleLeftClick(Player player, Entity entity) {
        if (player == null || entity == null || !portalInteractions.contains(entity)) return false;
        StellaRun run = runsByInstance.get(player.getInstance());
        if (run == null) return false;
        returnPortalAction(player, run, entity);
        return true;
    }

    /** 指定オーナーの進行中挑戦インスタンスをすべて終了し、滞在プレイヤーを拠点へ退避する（データ削除時）。 */
    public void cancelOwnerRuns(UUID ownerUserId) {
        if (ownerUserId == null) return;
        for (StellaRun run : List.copyOf(runsByToken.values())) {
            if (!ownerUserId.equals(run.ownerUserId)) continue;
            disposeRun(run, true);
        }
    }

    /** 星標横の挑戦ゲートから対象セクターの挑戦インスタンスへ入場する。 */
    void enterFromGate(Player player, StellaSeedObelisks.ChallengeGate gate, long ownerGeneration,
                       Runnable onArrival) {
        if (closed || !player.isOnline() || player.isDead() || player.getInstance() != gate.node.instance) return;
        long now = System.nanoTime();
        Long until = enterCooldown.get(player.getUuid());
        if (until != null && now < until) return;
        var node = gate.node;
        var transfer = StellaSeedTransfer.begin(player, sessions, messages, node.ownerUserId, success -> {
            if (!success) enterCooldown.remove(player.getUuid());
        });
        if (transfer == null) return;
        enterCooldown.put(player.getUuid(), now + ENTER_COOLDOWN_NANOS);

        StellaRun existing = runsByToken.get(gate.runToken);
        if (existing != null && existing.ready) {
            transferIntoRun(player, transfer, existing, onArrival);
            return;
        }
        player.showTitle(Title.title(
                Component.text("マップを読み込み中", node.area.accentColor(), TextDecoration.BOLD),
                Component.text(node.area.displayName() + " Tier." + gate.tier, NamedTextColor.GRAY),
                Title.Times.times(Duration.ZERO, Duration.ofSeconds(60), Duration.ofMillis(300))));

        var future = CompletableFuture.supplyAsync(() -> getOrCreateRun(
                gate.runToken, node.ownerUserId, node.ownerName, ownerGeneration,
                node.sector.x(), node.sector.z(), node.area, gate.tier, gate.loadout), loader);
        ServerExceptions.observe("StellaSeedChallenges#enter:" + gate.runToken, future);
        future.whenComplete((run, failure) -> MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            if (!transfer.permitted() || closed) {
                transfer.finish(false);
                return;
            }
            if (failure != null || run == null || run.disposed) {
                transfer.finish(false);
                sendSystem(player, Component.text("マップを読み込めませんでした。", NamedTextColor.RED));
                return;
            }
            transferIntoRun(player, transfer, run, onArrival);
        }));
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        ticker.cancel();
        for (StellaRun run : List.copyOf(runsByToken.values())) {
            disposeRun(run, false);
        }
        loader.shutdownNow();
    }

    private void sendSystem(Player player, Component body) {
        if (player == null) return;
        messages.sendSystemBody(player, sessions.language(player), body);
    }

    private void registerGlobalListeners() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerDisconnectEvent.class, event -> {
            Player player = event.getPlayer();
            enterCooldown.remove(player.getUuid());
            StellaRun run = player.getInstance() == null ? null : runsByInstance.get(player.getInstance());
            if (run != null) {
                run.hideBossBar(player);
                run.forgetViewer(player);
            }
        });
        events.addListener(PlayerEntityInteractEvent.class, event -> {
            if (event.getHand() != PlayerHand.MAIN) return;
            Entity target = event.getTarget();
            if (!portalInteractions.contains(target)) return;
            Player player = event.getPlayer();
            StellaRun run = runsByInstance.get(player.getInstance());
            if (run != null) {
                returnPortalAction(player, run, target);
            }
        });
    }

    private StellaRun getOrCreateRun(
            UUID runToken,
            UUID ownerUserId,
            String ownerName,
            long ownerGeneration,
            int sectorX,
            int sectorZ,
            StellaSeedArea area,
            int tier,
            StellaItemData.RunLoadout loadout) {
        StellaRun created = null;
        while (true) {
            if (closed) return null;
            StellaRun existing = runsByToken.get(runToken);
            if (existing != null && !existing.disposed) {
                existing.readyFuture.join();
                return existing.disposed ? null : existing;
            }
            if (created == null) {
                created = new StellaRun(runToken, ownerUserId, ownerName, ownerGeneration, sectorX, sectorZ, area, tier, loadout);
            }
            if (existing == null) {
                if (runsByToken.putIfAbsent(runToken, created) == null) break;
            } else if (runsByToken.replace(runToken, existing, created)) {
                break;
            }
        }
        try {
            initializeRun(created);
            created.lastOccupiedNanos = System.nanoTime();
            created.ready = true;
            created.readyFuture.complete(null);
            return created;
        } catch (Throwable failure) {
            runsByToken.remove(runToken, created);
            disposeRun(created, false);
            created.readyFuture.completeExceptionally(failure);
            if (failure instanceof RuntimeException re) throw re;
            throw new IllegalStateException("ステラシード挑戦エリアの初期化に失敗しました", failure);
        }
    }

    private void initializeRun(StellaRun run) throws IOException {
        long selectionSeed = StellaSeedArea.mix(run.runToken.getMostSignificantBits(), run.sectorX, run.sectorZ);
        MobSnapshot snapshot = loadMobSnapshot();
        if (!snapshot.usable()) throw new IOException("ステラシードの敵またはボスのデータがありません");
        StellaSeedMapTemplates.LoadedMap map = templates.loadIsolatedMap(run.area, selectionSeed, run.runToken);
        synchronized (run) {
            if (closed || run.disposed) {
                unregisterSafely(map.instance());
                return;
            }
            run.instance = map.instance();
            run.startPos = map.startPos();
            run.bossPos = map.bossPos();
            run.templateSource = map.source();
            run.slotIndex = map.slotIndex();
            run.mobSnapshot = snapshot;
            for (Pos mobPos : map.mobPoints()) {
                run.mobPacks.add(new MobPack(mobPos));
            }
            // 開始地点の少し後ろへ、いつでもステラシードへ戻れる撤退ゲートを配置する。
            Pos exitOrigin = findNearbyGround(map.instance(), map.startPos().add(0.0, 0.0, -3.5), map.startPos());
            run.entryReturnPortal = new RunPortal(run, exitOrigin, PortalKind.EXIT_ENTRY);
            runsByInstance.put(map.instance(), run);
        }
        attachRunListeners(run, map.instance());
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            if (!closed && !run.disposed && run.entryReturnPortal != null) {
                run.entryReturnPortal.mountInteraction();
            }
        });
    }

    private void attachRunListeners(StellaRun run, InstanceContainer instance) {
        EventNode<InstanceEvent> node = EventNode.type("stella-run-" + run.runToken, EventFilter.INSTANCE);
        node.addListener(EntityDeathEvent.class, event -> onEntityDeath(run, event.getEntity()));
        node.addListener(RemoveEntityFromInstanceEvent.class, event -> {
            if (event.getEntity() instanceof Player player) {
                // /tp や /spawn 等で直接離脱した場合も BossBar と視覚キャッシュを確実に回収する。
                run.hideBossBar(player);
                run.forgetViewer(player);
            }
        });
        node.addListener(PlayerDeathEvent.class, event -> onPlayerDeath(run, event));
        node.addListener(PlayerRespawnEvent.class, event -> {
            if (isBossFightActive(run) && run.bossPos != null) {
                event.setRespawnPosition(findBossEntryPos(run, run.startPos));
            } else if (run.startPos != null) {
                event.setRespawnPosition(run.startPos);
            }
        });
        node.addListener(PlayerMoveEvent.class, event -> {
            if (event.isCancelled()) return;
            Player player = event.getPlayer();
            Pos next = event.getNewPosition();
            if (isBossFightActive(run) && run.bossPos != null
                    && !player.isDead()
                    && !StellaSeedTransfer.isLoading(player)
                    && player.getGameMode() != GameMode.SPECTATOR
                    && player.getGameMode() != GameMode.CREATIVE) {
                UUID id = player.getUuid();
                double distSq = horizontalDistanceSquared(next, run.bossPos);
                if (run.bossParticipants.contains(id)) {
                    if (isOutOfBossArena(run.bossPos, next)) {
                        event.setNewPosition(clampInsideArenaPos(run, next));
                        notifyBossBoundary(run, player);
                        return;
                    }
                } else if (isInsideBossArena(run.bossPos, next)) {
                    run.bossParticipants.add(id);
                } else if (!isInsideArenaColumn(run.bossPos, next)
                        && distSq <= BOSS_ARENA_OUTER_WARP_RADIUS * BOSS_ARENA_OUTER_WARP_RADIUS
                        && isWithinBossWarpHeight(run.bossPos, next)
                        && tryClaimBossWarp(run, id)) {
                    Pos entry = findBossEntryPos(run, next);
                    run.bossParticipants.add(id);
                    run.bossNoticeCooldown.put(id, System.nanoTime() + BOSS_NOTICE_COOLDOWN_NANOS);
                    event.setNewPosition(entry);
                    playBossWarpEffects(player, entry, true);
                    return;
                }
            }
            if (next.y() < -48.0) {
                if (isBossFightActive(run) && run.bossParticipants.contains(player.getUuid()) && run.bossPos != null) {
                    event.setNewPosition(findBossEntryPos(run, next));
                } else if (run.startPos != null) {
                    event.setNewPosition(run.startPos);
                }
            }
        });
        instance.eventNode().addChild(node);
    }

    private void onEntityDeath(StellaRun run, Entity entity) {
        Instance instance = run.instance;
        if (run.disposed || run.failed || instance == null || !(entity instanceof CombatMob mob)) return;
        boolean boss = mob == run.bossEntity;
        CombatRole role = boss ? CombatRole.BOSS : run.activeEnemies.remove(mob);
        if (role == null || (boss ? !run.cleared.compareAndSet(false, true) : run.cleared.get())) return;
        if (!boss) run.defeatedEnemies.incrementAndGet();

        // 所有者の開拓処理とは分け、実際にこの挑戦へ転送された参加者へ各一度だけ通知する。
        for (Player member : List.copyOf(instance.getPlayers())) {
            Long generation = run.members.get(member);
            PlayerSessions.Session session = sessions.gameplay(member);
            if (generation == null || session == null || generation != session.characterGeneration
                    || member.getInstance() != instance || member.getGameMode() == GameMode.SPECTATOR) continue;
            try {
                defeatListener.accept(mob, member);
            } catch (RuntimeException failure) {
                ServerExceptions.report("StellaSeedChallenges#defeat:" + member.getUuid(), failure);
            }
        }
        try {
            MobDeathPresentation.playGroup(instance, mob.getPosition(), role == CombatRole.ELITE, boss,
                    run.lastDefeatSound);
        } catch (RuntimeException failure) {
            ServerExceptions.report("StellaSeedChallenges#deathCue:" + run.runToken, failure);
        }
        if (boss) completeRunVictory(run);
    }

    private void onPlayerDeath(StellaRun run, PlayerDeathEvent event) {
        Player player = event.getPlayer();
        event.setChatMessage(null);
        if (run.cleared.get() || run.failed || run.disposed) return;
        int deaths = run.deathCount.incrementAndGet();
        int allowed = run.loadout == null ? 0 : run.loadout.allowedDeaths();
        if (deaths > allowed) {
            failRunByDeath(run);
            return;
        }
        int remaining = allowed - deaths;
        MinecraftServer.getSchedulerManager().buildTask(() -> {
            if (closed || run.disposed || run.failed || !player.isOnline() || !player.isDead()) return;
            if (player.getInstance() != run.instance) return;
            player.respawn();
            boolean toBossArena = isBossFightActive(run) && run.bossPos != null;
            Pos respawnPos = toBossArena ? findBossEntryPos(run, run.startPos) : run.startPos;
            if (toBossArena && player.getGameMode() != GameMode.SPECTATOR
                    && player.getGameMode() != GameMode.CREATIVE) {
                run.bossParticipants.add(player.getUuid());
                run.bossNoticeCooldown.put(player.getUuid(), System.nanoTime() + BOSS_NOTICE_COOLDOWN_NANOS);
            }
            if (respawnPos != null) {
                ServerExceptions.observe("StellaSeedChallenges#deathRespawn", player.teleport(respawnPos));
            }
            player.setFireTicks(0);
            sendSystem(player, Component.text(
                    toBossArena
                            ? "戦闘不能になりました。ボスフィールド内から復帰します（残り許容死亡回数: " + remaining + " 回）。"
                            : "戦闘不能になりました。開始地点から復帰します（残り許容死亡回数: " + remaining + " 回）。",
                    NamedTextColor.YELLOW));
        }).delay(TaskSchedule.tick(20)).schedule();
    }

    private void failRunByDeath(StellaRun run) {
        if (run.failed || run.cleared.get()) return;
        run.failed = true;
        for (CombatMob mob : List.copyOf(run.activeEnemies.keySet())) {
            if (!mob.isRemoved()) mob.remove();
        }
        run.activeEnemies.clear();
        if (run.bossEntity != null && !run.bossEntity.isRemoved()) {
            run.bossEntity.remove();
        }
        releaseBossArena(run, run.instance);
        Host currentHost = host;
        if (currentHost != null) {
            currentHost.closeChallengeGate(run.ownerUserId, run.sectorX, run.sectorZ, run.runToken);
        }
        InstanceContainer instance = run.instance;
        List<Player> players = instance == null ? List.of() : List.copyOf(instance.getPlayers());
        for (Player member : players) {
            run.hideBossBar(member);
            member.showTitle(Title.title(
                    Component.text("挑戦失敗", NamedTextColor.RED, TextDecoration.BOLD),
                    Component.text("許容死亡回数を超えました（観測盤と種は消滅）", NamedTextColor.GRAY),
                    Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(2200), Duration.ofMillis(500))));
            member.playSound(Sound.sound(Key.key("minecraft:entity.wither.death"),
                    Sound.Source.MASTER, 0.5f, 0.8f));
            sendSystem(member, Component.text(
                    "許容死亡回数を超えたため挑戦失敗となりました。セットした観測盤とステラの種はすべて消滅しました。",
                    NamedTextColor.RED));
        }
        MinecraftServer.getSchedulerManager().buildTask(() -> {
            if (closed || run.disposed) return;
            InstanceContainer cur = run.instance;
            if (cur == null) return;
            for (Player member : List.copyOf(cur.getPlayers())) {
                if (member.isDead()) member.respawn();
                returnToStellaSeed(member, run);
            }
        }).delay(TaskSchedule.tick(35)).schedule();
    }

    private void transferIntoRun(Player player, StellaSeedTransfer transfer, StellaRun run, Runnable onArrival) {
        InstanceContainer targetInstance = run.instance;
        if (closed || run.disposed || targetInstance == null || run.cleared.get() || run.failed) {
            transfer.finish(false);
            return;
        }
        run.lastOccupiedNanos = System.nanoTime();
        Pos spawn = run.startPos;
        transfer.move(targetInstance, () -> worlds.moveToInstanceGuarded(player, targetInstance, spawn, spawn,
                () -> transfer.permitted() && !closed && !run.disposed && !run.cleared.get()
                        && !run.failed && run.instance == targetInstance).thenRun(() -> {
            // 着地から次の表示更新までの討伐にも、合流した本人の受領資格がある。
            if (transfer.arrived(targetInstance) && !run.disposed && run.instance == targetInstance)
                run.members.put(player, transfer.characterGeneration());
        }), () -> {
            if (closed || run.disposed || run.instance != targetInstance) return;
            run.enteredTicks.put(player.getUuid(), run.ticks);
            run.lastOccupiedNanos = System.nanoTime();
            onArrival.run();
            if (run.failed || run.cleared.get()) return;
            if (run.bossBar != null && run.bossSpawned && !run.cleared.get()) {
                player.showBossBar(run.bossBar);
            }
            player.showTitle(Title.title(
                    Component.text(run.area.displayName(), run.area.accentColor(), TextDecoration.BOLD),
                    Component.text("Tier." + run.tier + "　最奥のボスを倒そう", NamedTextColor.GRAY),
                    Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(1800), Duration.ofMillis(500))));
            player.playSound(Sound.sound(Key.key("minecraft:block.beacon.activate"),
                    Sound.Source.AMBIENT, 0.7f, 1.15f));
            String fallbackNote = run.templateSource != null && run.templateSource.fallback()
                    ? "（※" + run.area.displayName() + "マップ未構築のため 平原・丘陵 地形を使用）"
                    : "";
            String bossNote = isBossFightActive(run)
                    ? " 現在ボス交戦中です。入口の「ボス広場へ転送」ゲートまたは外周から合流できます。"
                    : "";
            sendSystem(player, Component.text(
                    run.area.displayName() + "（Tier." + run.tier + " / マップ#" + (run.slotIndex + 1) + "）へ入場しました。"
                            + fallbackNote + bossNote,
                    NamedTextColor.AQUA));
        });
    }

    private void tickAll() {
        if (closed) return;
        long now = System.nanoTime();
        for (StellaRun run : List.copyOf(runsByToken.values())) {
            InstanceContainer instance = run.instance;
            if (!run.ready || run.disposed || instance == null) continue;
            try {
                run.ticks += TICK_INTERVAL;
                List<Player> players = List.copyOf(instance.getPlayers());
                if (players.isEmpty()) {
                    if (now - run.lastOccupiedNanos >= IDLE_DISPOSE_NANOS) {
                        disposeRun(run, false);
                    }
                    continue;
                }
                run.lastOccupiedNanos = now;

                // 死亡処理の確定は EntityDeathEvent へ集約する。撤収や消失では討伐を加算しない。
                run.activeEnemies.keySet().removeIf(mob -> mob.isRemoved() && !mob.isDead());

                // プレイヤー接近で雑魚パックを順次出現させる（TPS 保護のため同時上限あり）。
                tickMobPacks(run, players);

                // ボス広場へ接近したらボスを召喚する。
                if (!run.failed && !run.bossSpawned && run.bossPos != null) {
                    for (Player player : players) {
                        if (!run.members.containsKey(player) || StellaSeedTransfer.isLoading(player)
                                || player.getGameMode() == GameMode.SPECTATOR || player.isDead()) continue;
                        if (isWithinBossTrigger(run.bossPos, player.getPosition())) {
                            spawnBoss(run, players);
                            break;
                        }
                    }
                }

                // ボス生存チェック・フィールド封鎖維持・BossBar 更新。
                if (isBossFightActive(run)) {
                    CombatMob boss = run.bossEntity;
                    if (boss == null || (boss.isRemoved() && !boss.isDead())) {
                        failBoss(run, new IllegalStateException("討伐前にボスが消失しました"));
                    } else if (!boss.isDead()) {
                        enforceBossArenaContainment(run, boss, players);
                        updateBossBar(run, boss, players);
                        run.bossBarrier.emitRing(players, run.ticks);
                    }
                }

                // 帰還ゲート（入口撤退・ボス広場転送・ボス討伐後の帰還）の演出＆接触判定。
                RunPortal entryPortal = run.entryReturnPortal;
                if (entryPortal != null) {
                    entryPortal.tick(players, run.ticks);
                }
                RunPortal bossEntryPortal = run.bossEntryPortal;
                if (bossEntryPortal != null) {
                    bossEntryPortal.tick(players, run.ticks);
                }
                RunPortal clearPortal = run.clearReturnPortal;
                if (clearPortal != null) {
                    clearPortal.tick(players, run.ticks);
                }
            } catch (RuntimeException failure) {
                ServerExceptions.report("StellaSeedChallenges#tick:" + run.runToken, failure);
            }
        }
    }

    private void tickMobPacks(StellaRun run, List<Player> players) {
        if (run.failed || run.cleared.get() || run.activeEnemies.size() >= MAX_ACTIVE_ENEMIES_PER_RUN) return;
        MobPack next = null;
        double nearest = MOB_PACK_TRIGGER_RADIUS_SQUARED;
        for (MobPack pack : run.mobPacks) {
            if (pack.remaining == 0) continue;
            for (Player player : players) {
                if (!run.members.containsKey(player) || player.getGameMode() == GameMode.SPECTATOR
                        || player.isDead() || StellaSeedTransfer.isLoading(player)) continue;
                double distance = player.getPosition().distanceSquared(pack.center);
                if (distance <= nearest) {
                    nearest = distance;
                    next = pack;
                }
            }
        }
        // 1 更新に最寄りの 1 群だけ展開し、空きがなければ未出現数をそのまま残す。
        if (next != null) spawnMobPack(run, next);
    }

    private void spawnMobPack(StellaRun run, MobPack pack) {
        MobSnapshot snapshot = run.mobSnapshot;
        var rng = ThreadLocalRandom.current();
        if (pack.remaining < 0) {
            pack.total = rng.nextInt(packMinCountForTier(run.tier), packMaxCountForTier(run.tier) + 1);
            pack.remaining = pack.total;
        }
        Pos center = pack.center;
        int mobLevel = mobLevelForTier(run.tier);

        List<JsonObject> normalPool = resolvePool(snapshot.enemies(), run.area.enemyPool());
        List<JsonObject> elitePool = resolvePool(snapshot.enemies(), run.area.elitePool());
        if (normalPool.isEmpty()) {
            normalPool = List.copyOf(snapshot.enemies().values());
        }
        while (pack.remaining > 0 && run.activeEnemies.size() < MAX_ACTIVE_ENEMIES_PER_RUN
                && !run.disposed && !run.cleared.get()) {
            int i = pack.total - pack.remaining--;
            boolean spawnElite = i == 0 && run.tier >= 2 && !elitePool.isEmpty() && rng.nextDouble() < 0.35;
            JsonObject rawMaster = spawnElite
                    ? elitePool.get(rng.nextInt(elitePool.size()))
                    : normalPool.get(rng.nextInt(normalPool.size()));
            CombatRole role = spawnElite ? CombatRole.ELITE : CombatRole.NORMAL;
            JsonObject normalizedMaster = normalizeMasterForTier(rawMaster, role, run.tier, mobLevel, run.loadout);
            double angle = (Math.PI * 2.0 * i) / pack.total + rng.nextDouble(0.45);
            double dist = 1.5 + rng.nextDouble(2.7);
            Pos offsetPos = findNearbyGround(
                    run.instance,
                    center.add(Math.cos(angle) * dist, 0.0, Math.sin(angle) * dist),
                    center);
            try {
                CombatMob mob = CombatMob.challenge(
                        normalizedMaster,
                        mobLevel,
                        offsetPos,
                        p -> p.getGameMode() != GameMode.SPECTATOR && p.getInstance() == run.instance && !p.isDead()
                                && !StellaSeedTransfer.isLoading(p),
                        playerDefense,
                        null,
                        1.0,
                        1.0,
                        1.0,
                        1.0,
                        1.0,
                        0,
                        0.0);
                run.activeEnemies.put(mob, role);
                try {
                    var spawned = mob.setInstance(run.instance, offsetPos);
                    ServerExceptions.observe("StellaSeedChallenges#spawnMob", spawned);
                    spawned.whenComplete((ignored, error) -> {
                        if (error != null) run.activeEnemies.remove(mob);
                    });
                } catch (RuntimeException failure) {
                    run.activeEnemies.remove(mob);
                    throw failure;
                }
            } catch (RuntimeException failure) {
                ServerExceptions.report("StellaSeedChallenges#spawnMob:" + run.area.id(), failure);
            }
        }
    }

    private void failBoss(StellaRun run, Throwable failure) {
        ServerExceptions.report("StellaSeedChallenges#boss:" + run.runToken, failure);
        if (run.disposed || run.failed || run.cleared.get()) return;
        run.failed = true;
        releaseBossArena(run, run.instance);
        Host current = host;
        if (current != null) current.closeChallengeGate(run.ownerUserId, run.sectorX, run.sectorZ, run.runToken);
        InstanceContainer instance = run.instance;
        if (instance != null) {
            for (Player player : instance.getPlayers()) {
                run.hideBossBar(player);
                sendSystem(player, Component.text("ボスを配置できませんでした。入口のゲートからお戻りください。", NamedTextColor.RED));
            }
        }
    }

    private void spawnBoss(StellaRun run, List<Player> players) {
        try {
            createBoss(run, players);
        } catch (RuntimeException failure) {
            failBoss(run, failure);
        }
    }

    private void createBoss(StellaRun run, List<Player> players) {
        MobSnapshot snapshot = run.mobSnapshot;
        long mix = StellaSeedArea.mix(run.runToken.getLeastSignificantBits(), run.sectorX, run.sectorZ);
        JsonObject rawBossMaster = snapshot.bosses().get(Math.floorMod(Long.hashCode(mix), snapshot.bosses().size()));
        int bossLevel = mobLevelForTier(run.tier) + 2;
        JsonObject normalizedBoss = normalizeMasterForTier(rawBossMaster, CombatRole.BOSS, run.tier, bossLevel, run.loadout);
        String rawName = rawBossMaster.has("name") && rawBossMaster.get("name").isJsonPrimitive()
                ? rawBossMaster.get("name").getAsString()
                : "ステラシード・ボス";
        Component bossDisplayName = LegacyComponentSerializer.legacyAmpersand().deserialize(rawName.replace('§', '&'));
        run.bossName = bossDisplayName;

        CombatMob boss = CombatMob.challenge(
                normalizedBoss,
                bossLevel,
                run.bossPos,
                p -> p.getGameMode() != GameMode.SPECTATOR && p.getInstance() == run.instance && !p.isDead()
                        && !StellaSeedTransfer.isLoading(p),
                playerDefense,
                null,
                1.0,
                1.0,
                1.0,
                1.0,
                1.0,
                0,
                0.0);
        boss.showHealthInBossBar();
        run.bossEntity = boss;
        BossBar bar = BossBar.bossBar(
                bossDisplayName.append(Component.text("  [Tier." + run.tier + "]", NamedTextColor.GOLD)),
                1.0f,
                BossBar.Color.PURPLE,
                BossBar.Overlay.NOTCHED_10);
        run.bossBar = bar;
        run.bossSpawned = true;
        // バリアブロックでボス広場を封鎖し、ボス本体と参加者の場外離脱を防ぐ。
        run.bossBarrier.seal(run.instance, run.bossPos);
        for (Player player : players) {
            if (!player.isOnline() || player.isDead() || player.getGameMode() == GameMode.SPECTATOR) continue;
            if (player.getGameMode() != GameMode.CREATIVE && isInsideBossArena(run.bossPos, player.getPosition())) {
                run.bossParticipants.add(player.getUuid());
                run.bossNoticeCooldown.put(player.getUuid(), System.nanoTime() + BOSS_NOTICE_COOLDOWN_NANOS);
            }
        }
        // 外にいる同行者や途中参加者がすぐ合流できるよう、入口付近へ転送ゲートを展開する。
        if (run.startPos != null) {
            Pos warpPos = findBossEntryPortalPos(run.instance, run.startPos);
            RunPortal bossEntry = new RunPortal(run, warpPos, PortalKind.BOSS_ENTRY);
            run.bossEntryPortal = bossEntry;
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                if (!closed && !run.disposed && isBossFightActive(run) && run.bossEntryPortal == bossEntry) {
                    bossEntry.mountInteraction();
                }
            });
        }
        boss.setInstance(run.instance, run.bossPos).whenComplete((ignored, error) -> {
            if (error != null) MinecraftServer.getSchedulerManager().scheduleNextTick(() -> failBoss(run, error));
        });
        for (Player player : players) {
            player.showBossBar(bar);
            player.showTitle(Title.title(
                    Component.text("ボス出現", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD),
                    bossDisplayName,
                    Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(1600), Duration.ofMillis(400))));
            player.playSound(Sound.sound(Key.key("minecraft:entity.ender_dragon.growl"),
                    Sound.Source.HOSTILE, 0.7f, 0.9f));
            sendSystem(player, Component.text("最奥の領域ボスが出現しました: ", NamedTextColor.LIGHT_PURPLE)
                    .append(bossDisplayName));
            if (run.bossParticipants.contains(player.getUuid())) {
                sendSystem(player, Component.text(
                        "ボスフィールドが封鎖されました。討伐するまで外へ出られません。", NamedTextColor.GOLD));
            } else {
                sendSystem(player, Component.text(
                        "ボス戦が始まりました。入口の「ボス広場へ転送」ゲートまたは外周から合流できます。", NamedTextColor.AQUA));
            }
        }
    }

    private void updateBossBar(StellaRun run, CombatMob boss, List<Player> players) {
        if (run.bossBar == null) return;
        double max = Math.max(1.0, boss.maximumHealth());
        float ratio = (float) Math.max(0.0, Math.min(1.0, boss.currentHealth() / max));
        run.bossBar.progress(ratio);
        for (Player player : players) {
            player.showBossBar(run.bossBar);
        }
    }

    private void completeRunVictory(StellaRun run) {
        InstanceContainer instance = run.instance;
        // バリアブロックの残留を防ぐため、報酬処理やフック実行より先に必ず封鎖を解除する。
        releaseBossArena(run, instance);
        // 残存する雑魚モブを撤収し、ボス撃破後に安心して帰還できるようにする。
        for (CombatMob mob : List.copyOf(run.activeEnemies.keySet())) {
            if (!mob.isRemoved()) mob.remove();
        }
        run.activeEnemies.clear();

        Host currentHost = host;
        int opened = 0;
        if (currentHost != null) {
            currentHost.closeChallengeGate(run.ownerUserId, run.sectorX, run.sectorZ, run.runToken);
            opened = currentHost.onSectorCleared(run.ownerUserId, run.ownerGeneration, run.sectorX, run.sectorZ);
        }
        List<Player> players = instance == null ? List.of() : List.copyOf(instance.getPlayers());
        for (Player player : players) {
            run.hideBossBar(player);
            player.showTitle(Title.title(
                    Component.text("クリア！", NamedTextColor.GOLD, TextDecoration.BOLD),
                    Component.text(run.area.displayName() + " Tier." + run.tier + " をクリアしました", NamedTextColor.AQUA),
                    Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(2400), Duration.ofMillis(600))));
            player.playSound(Sound.sound(Key.key("minecraft:ui.toast.challenge_complete"),
                    Sound.Source.MASTER, 0.9f, 1.0f));
            sendSystem(player, Component.text(
                    run.ownerName + " のステラシード　新たに解放した星標 " + opened + " か所", NamedTextColor.GOLD));
        }

        // 所有者へステラの種の融合・成長判定およびボスドロップ付与を行う。
        resolveClearRewards(run, players);

        // ボス広場へ帰還ゲートを展開する。
        if (instance != null && run.bossPos != null) {
            RunPortal clearPortal = new RunPortal(run, run.bossPos, PortalKind.CLEAR_RETURN);
            run.clearReturnPortal = clearPortal;
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                if (!closed && !run.disposed) {
                    clearPortal.mountInteraction();
                }
            });
        }
    }

    private void resolveClearRewards(StellaRun run, List<Player> players) {
        EconomySettlement activeSettlement = settlement;
        if (activeSettlement == null) return;
        Player owner = null;
        for (Player p : players) {
            PlayerSessions.Session s = sessions.gameplay(p);
            if (s != null && run.ownerUserId.equals(s.userId)) {
                owner = p;
                break;
            }
        }
        if (owner == null || !owner.isOnline()) return;

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        List<PendingStellaReward> pending = new ArrayList<>();
        List<Component> immediateNotices = new ArrayList<>();

        if (run.loadout != null && !run.loadout.seeds().isEmpty()) {
            StellaItemData.FusionOutcome outcome = StellaItemData.resolveFusion(run.loadout.seeds(), rng);
            if (outcome.succeeded() && outcome.produced() != null) {
                StellaItemData.Instance produced = outcome.produced();
                Component msg = produced.kind() == StellaItemData.Kind.FRUITED_DISC
                        ? Component.text(
                                "ステラの種が最大成長に到達し、「結実の観測盤」へ変化しました！（成功率 " + outcome.ratePct() + "%）",
                                NamedTextColor.GOLD)
                        : Component.text(
                                "種の融合・成長に成功！ステラの種 [成長度 " + produced.growthLevel() + "] を獲得しました（成功率 "
                                        + outcome.ratePct() + "%）。",
                                NamedTextColor.GREEN);
                pending.add(new PendingStellaReward(produced, msg));
            } else {
                immediateNotices.add(Component.text(
                        "種の融合・成長に失敗しました（成功率 " + outcome.ratePct() + "%）。セットしていた種はすべて消滅しました。",
                        NamedTextColor.RED));
            }
        }

        // ボス討伐レアドロップ枠（ドロップ獲得型）
        if (rng.nextInt(100) < 45) {
            int baseGrowth = Math.max(1, Math.min(3, (run.tier + 1) / 2));
            StellaItemData.Instance droppedSeed = StellaItemData.rollSeedFromDrop(baseGrowth, rng);
            pending.add(new PendingStellaReward(droppedSeed, Component.text(
                    "ボスドロップ: ステラの種 [成長度 " + droppedSeed.growthLevel() + "]（ドロップ獲得型）を入手しました。",
                    NamedTextColor.AQUA)));
        }
        if (rng.nextInt(100) < 20) {
            StellaItemData.Instance droppedDisc = StellaItemData.rollDiscFromDrop(rng);
            pending.add(new PendingStellaReward(droppedDisc, Component.text(
                    "ボスレアドロップ: 効果付きの観測盤を入手しました！", NamedTextColor.GOLD)));
        }

        Player recipient = owner;
        for (Component msg : immediateNotices) sendSystem(recipient, msg);
        if (pending.isEmpty()) return;

        grantClearRewardsWithRetry(activeSettlement, recipient, pending, 3);
    }

    private record PendingStellaReward(StellaItemData.Instance item, Component notice) {}

    private void grantClearRewardsWithRetry(
            EconomySettlement activeSettlement,
            Player recipient,
            List<PendingStellaReward> pending,
            int attemptsLeft) {
        if (closed || !recipient.isOnline()) return;
        Runnable retryOrFail = () -> {
            if (attemptsLeft > 1 && !closed && recipient.isOnline()) {
                MinecraftServer.getSchedulerManager()
                        .buildTask(() -> grantClearRewardsWithRetry(activeSettlement, recipient, pending, attemptsLeft - 1))
                        .delay(TaskSchedule.tick(20))
                        .schedule();
            } else if (recipient.isOnline()) {
                sendSystem(recipient, Component.text("クリア報酬の付与に失敗しました。所持品の処理が混み合っていました。", NamedTextColor.RED));
            }
        };
        activeSettlement.read(recipient,
                view -> {
                    AtomicInteger grantedCount = new AtomicInteger();
                    try {
                        activeSettlement.mutateLocal(recipient, view, (working, op) -> {
                            InventoryStore.View next = working;
                            int granted = 0;
                            for (PendingStellaReward reward : pending) {
                                if (InventoryItemGrant.freeBagSlots(next) <= 0) break;
                                next = InventoryItemGrant.grantStellaItem(
                                        next, reward.item().instanceId(), reward.item().kind().itemId,
                                        reward.item().toDetailsJson(), reward.item().toSnapshotPayload(), op);
                                granted++;
                            }
                            grantedCount.set(granted);
                            return next;
                        });
                    } catch (IOException | RuntimeException failure) {
                        ServerExceptions.report("StellaSeedChallenges#grantRewards:" + recipient.getUuid(), failure);
                        retryOrFail.run();
                        return;
                    }
                    int granted = grantedCount.get();
                    for (int i = 0; i < granted; i++) {
                        sendSystem(recipient, pending.get(i).notice());
                    }
                    int skipped = pending.size() - granted;
                    if (skipped > 0) {
                        sendSystem(recipient, Component.text(
                                "バッグに空きがないため、クリア報酬 " + skipped + " 個を受け取れませんでした。",
                                NamedTextColor.RED));
                    }
                },
                failure -> {
                    ServerExceptions.report("StellaSeedChallenges#readForRewards:" + recipient.getUuid(), failure);
                    retryOrFail.run();
                });
    }

    private static String cardinalDirection(double dx, double dz) {
        double angle = Math.toDegrees(Math.atan2(dz, dx));
        // Minecraft: +X=東, -X=西, +Z=南, -Z=北
        if (angle >= -22.5 && angle < 22.5) return "東";
        if (angle >= 22.5 && angle < 67.5) return "南東";
        if (angle >= 67.5 && angle < 112.5) return "南";
        if (angle >= 112.5 && angle < 157.5) return "南西";
        if (angle >= 157.5 || angle < -157.5) return "西";
        if (angle >= -157.5 && angle < -112.5) return "北西";
        if (angle >= -112.5 && angle < -67.5) return "北";
        return "北東";
    }

    private void returnPortalAction(Player player, StellaRun run, Entity target) {
        RunPortal bossEntry = run.bossEntryPortal;
        if (bossEntry != null && bossEntry.interaction == target) {
            enterBossArenaByWarp(player, run);
            return;
        }
        RunPortal entry = run.entryReturnPortal;
        RunPortal clear = run.clearReturnPortal;
        boolean isEntry = entry != null && entry.interaction == target;
        boolean isClear = clear != null && clear.interaction == target;
        if (!isEntry && !isClear) return;
        returnToStellaSeed(player, run);
    }

    private void enterBossArenaByWarp(Player player, StellaRun run) {
        if (!isBossFightActive(run) || run.bossPos == null || StellaSeedTransfer.isLoading(player)
                || player.getInstance() != run.instance || player.isDead()
                || player.getGameMode() == GameMode.SPECTATOR) return;
        UUID id = player.getUuid();
        if (!tryClaimBossWarp(run, id)) return;
        RunPortal warp = run.bossEntryPortal;
        if (warp != null) warp.steppedOut.remove(id);
        Pos entry = findBossEntryPos(run, player.getPosition());
        boolean confined = player.getGameMode() != GameMode.CREATIVE;
        if (confined) {
            run.bossParticipants.add(id);
            run.bossNoticeCooldown.put(id, System.nanoTime() + BOSS_NOTICE_COOLDOWN_NANOS);
        }
        ServerExceptions.observe("StellaSeedChallenges#bossWarp", player.teleport(entry));
        playBossWarpEffects(player, entry, confined);
    }

    private void enforceBossArenaContainment(StellaRun run, CombatMob boss, List<Player> players) {
        Pos center = run.bossPos;
        if (center == null) return;
        Pos bossNow = boss.getPosition();
        if (horizontalDistanceSquared(bossNow, center) > BOSS_ARENA_BOSS_LIMIT * BOSS_ARENA_BOSS_LIMIT
                || bossNow.y() < center.y() + BOSS_ARENA_MIN_Y_OFFSET
                || bossNow.y() > center.y() + BOSS_ARENA_MAX_Y_OFFSET) {
            Pos safeBoss = clampBossInsideArenaPos(run, bossNow);
            ServerExceptions.observe("StellaSeedChallenges#clampBoss", boss.teleport(safeBoss));
        }
        for (Player player : players) {
            if (!player.isOnline() || player.isDead() || StellaSeedTransfer.isLoading(player)
                    || player.getGameMode() == GameMode.SPECTATOR
                    || player.getGameMode() == GameMode.CREATIVE) continue;
            UUID id = player.getUuid();
            Pos pos = player.getPosition();
            if (run.bossParticipants.contains(id)) {
                if (isOutOfBossArena(center, pos)) {
                    Pos safe = clampInsideArenaPos(run, pos);
                    ServerExceptions.observe("StellaSeedChallenges#clampPlayer", player.teleport(safe));
                    notifyBossBoundary(run, player);
                }
            } else if (isInsideBossArena(center, pos)) {
                run.bossParticipants.add(id);
            }
        }
    }

    private void releaseBossArena(StellaRun run, InstanceContainer instance) {
        RunPortal bossEntry;
        synchronized (run) {
            bossEntry = run.bossEntryPortal;
            run.bossEntryPortal = null;
        }
        if (bossEntry != null) bossEntry.destroyAll(instance);
        run.bossBarrier.unseal(instance);
        run.bossParticipants.clear();
        run.bossNoticeCooldown.clear();
        run.bossWarpCooldown.clear();
    }

    private static boolean isBossFightActive(StellaRun run) {
        return run != null && !run.disposed && run.bossSpawned && !run.cleared.get() && !run.failed;
    }

    private static boolean isWithinBossTrigger(Pos center, Pos pos) {
        return horizontalDistanceSquared(pos, center) <= BOSS_TRIGGER_RADIUS_SQUARED
                && pos.y() >= center.y() + BOSS_ARENA_MIN_Y_OFFSET
                && pos.y() <= center.y() + 8.0;
    }

    /** バリア壁生成（BossArenaBarrier）と同一の離散円判定で、隅の誤押し戻しと外周の死角を防ぐ。 */
    private static boolean isInsideArenaColumn(Pos center, Pos pos) {
        int dx = pos.blockX() - center.blockX();
        int dz = pos.blockZ() - center.blockZ();
        return dx * dx + dz * dz < BOSS_ARENA_RADIUS_SQUARED;
    }

    private static boolean isInsideBossArena(Pos center, Pos pos) {
        return isInsideArenaColumn(center, pos)
                && pos.y() >= center.y() + BOSS_ARENA_MIN_Y_OFFSET
                && pos.y() <= center.y() + BOSS_ARENA_MAX_Y_OFFSET;
    }

    private static boolean isOutOfBossArena(Pos center, Pos pos) {
        return !isInsideBossArena(center, pos);
    }

    private static boolean isWithinBossWarpHeight(Pos center, Pos pos) {
        return pos.y() >= center.y() + BOSS_ARENA_MIN_Y_OFFSET
                && pos.y() <= center.y() + BOSS_ARENA_MAX_Y_OFFSET;
    }

    private static boolean tryClaimBossWarp(StellaRun run, UUID playerId) {
        long now = System.nanoTime();
        Long until = run.bossWarpCooldown.get(playerId);
        if (until != null && now < until) return false;
        run.bossWarpCooldown.put(playerId, now + BOSS_WARP_COOLDOWN_NANOS);
        return true;
    }

    private void notifyBossBoundary(StellaRun run, Player player) {
        long now = System.nanoTime();
        UUID id = player.getUuid();
        Long until = run.bossNoticeCooldown.get(id);
        if (until != null && now < until) return;
        run.bossNoticeCooldown.put(id, now + BOSS_NOTICE_COOLDOWN_NANOS);
        sendSystem(player, Component.text("ボス戦中はフィールドの外へ出られません。", NamedTextColor.YELLOW));
    }

    private void playBossWarpEffects(Player player, Pos entry, boolean confined) {
        player.playSound(Sound.sound(Key.key("minecraft:entity.enderman.teleport"),
                Sound.Source.PLAYER, 0.7f, 1.15f), Sound.Emitter.self());
        player.sendPacket(new ParticlePacket(
                Particle.END_ROD, false, false, entry.x(), entry.y() + 1.0, entry.z(), 0.45f, 0.7f, 0.45f, 0.04f, 18));
        sendSystem(player, Component.text(
                confined
                        ? "ボスフィールドへ入りました。討伐するまで外へ出られません。"
                        : "ボスフィールドへ転送しました。",
                NamedTextColor.AQUA));
    }

    private static Pos findBossEntryPortalPos(InstanceContainer instance, Pos startPos) {
        Pos first = findNearbyGround(instance, startPos.add(3.5, 0.0, 0.0), null);
        if (first != null) return first;
        Pos second = findNearbyGround(instance, startPos.add(-3.5, 0.0, 0.0), null);
        if (second != null) return second;
        return findNearbyGround(instance, startPos.add(0.0, 0.0, 3.5), startPos);
    }

    private static Pos findBossEntryPos(StellaRun run, Pos fromPos) {
        Pos center = run.bossPos;
        if (center == null) return run.startPos != null ? run.startPos : Pos.ZERO;
        Pos dirSource = (fromPos != null && horizontalDistanceSquared(fromPos, center) >= 1.0)
                ? fromPos
                : (run.startPos != null && horizontalDistanceSquared(run.startPos, center) >= 1.0 ? run.startPos : center.add(0.0, 0.0, -1.0));
        double dx = dirSource.x() - center.x();
        double dz = dirSource.z() - center.z();
        double len = Math.hypot(dx, dz);
        double ux = len > 1e-4 ? dx / len : 0.0;
        double uz = len > 1e-4 ? dz / len : -1.0;
        double[] candidateRadii = {BOSS_ARENA_ENTRY_RADIUS, 12.0, 9.0, 5.0};
        for (double radius : candidateRadii) {
            Pos raw = new Pos(center.x() + ux * radius, center.y(), center.z() + uz * radius);
            Pos grounded = findNearbyGround(run.instance, raw, null);
            if (grounded != null && !isOutOfBossArena(center, grounded)) {
                return faceToward(grounded, center);
            }
        }
        return faceToward(center, center.add(-ux, 0.0, -uz));
    }

    private static Pos clampInsideArenaPos(StellaRun run, Pos current) {
        Pos clamped = clampToArenaPos(run, current, BOSS_ARENA_ENTRY_RADIUS, false);
        return clamped != null ? clamped : findBossEntryPos(run, current).withView(current.yaw(), current.pitch());
    }

    private static Pos clampBossInsideArenaPos(StellaRun run, Pos current) {
        Pos clamped = clampToArenaPos(run, current, BOSS_ARENA_BOSS_LIMIT - 1.5, true);
        return clamped != null ? clamped : run.bossPos.withView(current.yaw(), current.pitch());
    }

    private static Pos clampToArenaPos(StellaRun run, Pos current, double maxRadius, boolean checkBossLimit) {
        Pos center = run.bossPos;
        if (center == null) return current;
        double dx = current.x() - center.x();
        double dz = current.z() - center.z();
        double len = Math.hypot(dx, dz);
        double ux = len > 1e-4 ? dx / len : 0.0;
        double uz = len > 1e-4 ? dz / len : 1.0;
        double targetRadius = Math.min(len, maxRadius);
        Pos raw = new Pos(center.x() + ux * targetRadius, center.y(), center.z() + uz * targetRadius, current.yaw(), current.pitch());
        Pos grounded = findNearbyGround(run.instance, raw, null);
        if (grounded == null) return null;
        boolean inside = checkBossLimit
                ? horizontalDistanceSquared(grounded, center) <= BOSS_ARENA_BOSS_LIMIT * BOSS_ARENA_BOSS_LIMIT
                : !isOutOfBossArena(center, grounded);
        return inside ? grounded.withView(current.yaw(), current.pitch()) : null;
    }

    private static Pos faceToward(Pos origin, Pos target) {
        float yaw = (float) Math.toDegrees(Math.atan2(-(target.x() - origin.x()), target.z() - origin.z()));
        return origin.withView(yaw, 0f);
    }

    private void returnToStellaSeed(Player player, StellaRun run) {
        if (StellaSeedTransfer.isLoading(player) || player.getInstance() != run.instance) return;
        long now = System.nanoTime();
        Long until = enterCooldown.get(player.getUuid());
        if (until != null && now < until) return;
        RunPortal entry = run.entryReturnPortal;
        RunPortal exit = run.clearReturnPortal;
        if (entry != null) entry.steppedOut.remove(player.getUuid());
        if (exit != null) exit.steppedOut.remove(player.getUuid());
        enterCooldown.put(player.getUuid(), now + ENTER_COOLDOWN_NANOS);

        Host currentHost = host;
        if (currentHost != null) {
            currentHost.returnToSector(player, run.ownerUserId, run.ownerName, run.sectorX, run.sectorZ);
        } else {
            Pos baseSpawn = worlds.spawn(Worlds.FIRST_WORLD);
            ServerExceptions.observe("StellaSeedChallenges#fallbackReturn",
                    worlds.travelAdmin(player, Worlds.FIRST_WORLD, baseSpawn, player::isOnline));
        }
    }

    private MobSnapshot loadMobSnapshot() {
        MobSnapshot cached = mobSnapshot;
        if (cached != null && cached.usable()) return cached;
        synchronized (mobCatalogLock) {
            if (mobSnapshot != null && mobSnapshot.usable()) return mobSnapshot;
            Map<String, JsonObject> enemies = new LinkedHashMap<>();
            List<JsonObject> bosses = new ArrayList<>();
            loadCategoryMobs("ENEMY", enemies, null);
            loadCategoryMobs("BOSS", null, bosses);
            bosses.sort(Comparator.comparing(obj -> obj.has("id") ? obj.get("id").getAsString() : ""));
            MobSnapshot loaded = new MobSnapshot(Map.copyOf(enemies), List.copyOf(bosses));
            if (loaded.usable()) {
                mobSnapshot = loaded;
            }
            return loaded;
        }
    }

    private void loadCategoryMobs(String category, Map<String, JsonObject> mapOut, List<JsonObject> listOut) {
        try {
            JsonElement listElement = masterSource.get("Mob?category=" + category);
            if (listElement == null || !listElement.isJsonArray()) return;
            JsonArray summaries = listElement.getAsJsonArray();
            for (JsonElement element : summaries) {
                if (!element.isJsonObject()) continue;
                JsonObject summary = element.getAsJsonObject();
                if (!summary.has("id") || !summary.get("id").isJsonPrimitive()) continue;
                String id = summary.get("id").getAsString();
                try {
                    JsonElement detail = masterSource.get("Mob/" + id);
                    if (detail == null || !detail.isJsonObject()) continue;
                    JsonObject mob = detail.getAsJsonObject().deepCopy();
                    if (mapOut != null) mapOut.put(id, mob);
                    if (listOut != null) listOut.add(mob);
                } catch (IOException | RuntimeException failure) {
                    ServerExceptions.report("StellaSeedChallenges#loadMob:" + id, failure);
                }
            }
        } catch (IOException | RuntimeException failure) {
            ServerExceptions.report("StellaSeedChallenges#listMobs:" + category, failure);
        }
    }

    private static List<JsonObject> resolvePool(Map<String, JsonObject> allEnemies, List<String> preferredIds) {
        List<JsonObject> result = new ArrayList<>();
        for (String id : preferredIds) {
            JsonObject found = allEnemies.get(id);
            if (found != null) result.add(found);
        }
        return result;
    }

    static int mobLevelForTier(int tier) {
        return Math.max(1, Math.min(50, 1 + (tier - 1) * 2));
    }

    static int packMinCountForTier(int tier) {
        if (tier >= 6) return 10;
        if (tier >= 3) return 9;
        return 8;
    }

    static int packMaxCountForTier(int tier) {
        return packMinCountForTier(tier) + 2;
    }

    static double targetHpForTier(CombatRole role, int tier) {
        return Math.round(role.baseHp * Math.pow(1.38, Math.max(0, tier - 1)));
    }

    static double targetAttackForTier(CombatRole role, int tier) {
        return Math.round(role.baseAtk * Math.pow(1.22, Math.max(0, tier - 1)));
    }

    static double targetDefenseForTier(CombatRole role, int tier) {
        return Math.round(role.baseDef * Math.pow(1.16, Math.max(0, tier - 1)));
    }

    /**
     * 任意のモブ／ボスマスターを Tier 基準の目標ステータスへ正規化し、
     * 元の HP/ATK/DEF の相対バランス（個性）だけを ±15%（雑魚は ±12%）の範囲で残した JSON を返す。
     * これにより序盤ボス（Lv.5）と今後追加される終盤ボス（Lv.50 等）が同一 Tier で格差なく戦える。
     */
    static JsonObject normalizeMasterForTier(JsonObject rawMaster, CombatRole role, int tier, int displayLevel) {
        return normalizeMasterForTier(rawMaster, role, tier, displayLevel, null);
    }

    static JsonObject normalizeMasterForTier(
            JsonObject rawMaster, CombatRole role, int tier, int displayLevel, StellaItemData.RunLoadout loadout) {
        JsonObject copy = rawMaster.deepCopy();
        copy.addProperty("level", displayLevel);
        // 個別レベル表を除外し、正規化した baseStats が確実にそのまま読み込まれるようにする。
        copy.remove("levels");

        String styleAttackKey = combatStyleAttackStat(copy);
        double origHp = readBaseStat(copy, "MAX_HEALTH", role.baseHp);
        // MobMaster と同じく ATTACK + <style>_ATTACK の合算値を元攻撃力として評価する。
        double rawGenericAtk = readOptionalBaseStat(copy, "ATTACK");
        double rawStyleAtk = readOptionalBaseStat(copy, styleAttackKey);
        double origAtk = (rawGenericAtk + rawStyleAtk) > 0.0 ? (rawGenericAtk + rawStyleAtk) : role.baseAtk;
        double rawGenericDef = readOptionalBaseStat(copy, "DEFENSE");
        double rawTypedDefMax = Math.max(readOptionalBaseStat(copy, "MELEE_DEFENSE"),
                Math.max(readOptionalBaseStat(copy, "RANGED_DEFENSE"), readOptionalBaseStat(copy, "MAGIC_DEFENSE")));
        double origDef = (rawGenericDef + rawTypedDefMax) > 0.0 ? (rawGenericDef + rawTypedDefMax) : role.baseDef;

        // 各項目の基準比の幾何平均で割ることで総合力の桁差を消し、純粋な配分の偏りだけを抽出する。
        double rHp = Math.max(0.01, origHp / role.baseHp);
        double rAtk = Math.max(0.01, origAtk / role.baseAtk);
        double rDef = Math.max(0.01, origDef / role.baseDef);
        double geo = Math.cbrt(rHp) * Math.cbrt(rAtk) * Math.cbrt(rDef);
        if (!Double.isFinite(geo) || geo <= 0.0) geo = 1.0;

        double minFactor = 1.0 - role.personalityMargin;
        double maxFactor = 1.0 + role.personalityMargin;
        double pHp = clampFinite(rHp / geo, minFactor, maxFactor);
        double pAtk = clampFinite(rAtk / geo, minFactor, maxFactor);
        double pDef = clampFinite(rDef / geo, minFactor, maxFactor);

        double hpMul = loadout == null ? 1.0
                : loadout.allEnemyHpMultiplier() * (role == CombatRole.ELITE ? loadout.eliteHpMultiplier() : 1.0);
        double atkMul = loadout == null ? 1.0
                : loadout.allEnemyAtkMultiplier() * (role == CombatRole.BOSS ? loadout.bossAtkMultiplier() : 1.0);
        double defMul = loadout == null ? 1.0
                : (role == CombatRole.NORMAL ? loadout.normalDefMultiplier() : 1.0);
        double finalHp = Math.max(10.0, Math.round(targetHpForTier(role, tier) * pHp * hpMul));
        double finalAtk = Math.max(1.0, Math.round(targetAttackForTier(role, tier) * pAtk * atkMul));
        double finalDef = Math.max(1.0, Math.round(targetDefenseForTier(role, tier) * pDef * defMul));
        double defRatio = origDef > 0.0 ? finalDef / origDef : 1.0;

        JsonArray stats = copy.has("baseStats") && copy.get("baseStats").isJsonArray()
                ? copy.getAsJsonArray("baseStats")
                : new JsonArray();
        if (!copy.has("baseStats") || !copy.get("baseStats").isJsonArray()) {
            copy.add("baseStats", stats);
        }

        boolean setHp = false;
        boolean setAtk = false;
        boolean setDef = false;
        for (JsonElement element : stats) {
            if (!element.isJsonObject()) continue;
            JsonObject row = element.getAsJsonObject();
            if (!row.has("status") || !row.get("status").isJsonPrimitive()) continue;
            String status = row.get("status").getAsString().toUpperCase(java.util.Locale.ROOT);
            switch (status) {
                case "MAX_HEALTH" -> { row.addProperty("value", finalHp); setHp = true; }
                case "ATTACK" -> { row.addProperty("value", finalAtk); setAtk = true; }
                // ATTACK へ一本化して合算値が finalAtk と厳密に一致するようスタイル別攻撃は 0 に正規化する。
                case "MELEE_ATTACK", "RANGED_ATTACK", "MAGIC_ATTACK" -> row.addProperty("value", 0.0);
                case "DEFENSE" -> { row.addProperty("value", finalDef); setDef = true; }
                case "MELEE_DEFENSE", "RANGED_DEFENSE", "MAGIC_DEFENSE" -> {
                    double cur = readFiniteNumber(row.get("value"));
                    double scaled = cur > 0.0 ? Math.min(finalDef, Math.round(cur * defRatio)) : 0.0;
                    row.addProperty("value", scaled);
                }
                default -> {}
            }
        }
        if (!setHp) stats.add(statEntry("MAX_HEALTH", finalHp));
        if (!setAtk) stats.add(statEntry("ATTACK", finalAtk));
        if (!setDef) stats.add(statEntry("DEFENSE", finalDef));
        // ステラシードは既存モブのドロップを使用しない（将来は専用ドロップ表を別途接続）。
        if (copy.has("drops") && copy.get("drops").isJsonObject()) {
            JsonObject drops = copy.getAsJsonObject("drops");
            drops.remove("items");
            drops.remove("lootTable");
            drops.remove("money");
        }
        return copy;
    }

    private static String combatStyleAttackStat(JsonObject master) {
        if (master.has("ai") && master.get("ai").isJsonObject()) {
            JsonObject ai = master.getAsJsonObject("ai");
            if (ai.has("combat") && ai.get("combat").isJsonObject()) {
                JsonObject combat = ai.getAsJsonObject("combat");
                if (combat.has("style") && combat.get("style").isJsonPrimitive()) {
                    String style = combat.get("style").getAsString().toUpperCase(java.util.Locale.ROOT);
                    if ("RANGED".equals(style)) return "RANGED_ATTACK";
                    if ("MAGIC".equals(style)) return "MAGIC_ATTACK";
                }
            }
        }
        return "MELEE_ATTACK";
    }

    private static double clampFinite(double value, double min, double max) {
        if (!Double.isFinite(value)) return 1.0;
        return Math.clamp(value, min, max);
    }

    private static double readFiniteNumber(JsonElement element) {
        if (element == null || !element.isJsonPrimitive()) return 0.0;
        var prim = element.getAsJsonPrimitive();
        if (!prim.isNumber()) return 0.0;
        double val = prim.getAsDouble();
        return Double.isFinite(val) ? val : 0.0;
    }

    private static double readOptionalBaseStat(JsonObject master, String statusName) {
        if (!master.has("baseStats") || !master.get("baseStats").isJsonArray()) return 0.0;
        for (JsonElement element : master.getAsJsonArray("baseStats")) {
            if (!element.isJsonObject()) continue;
            JsonObject row = element.getAsJsonObject();
            if (!row.has("status") || !row.get("status").isJsonPrimitive()) continue;
            if (statusName.equalsIgnoreCase(row.get("status").getAsString())) {
                double val = readFiniteNumber(row.get("value"));
                return val > 0.0 ? val : 0.0;
            }
        }
        return 0.0;
    }

    private static double readBaseStat(JsonObject master, String statusName, double fallback) {
        double val = readOptionalBaseStat(master, statusName);
        return val > 0.0 ? val : fallback;
    }

    private static JsonObject statEntry(String status, double value) {
        JsonObject obj = new JsonObject();
        obj.addProperty("status", status);
        obj.addProperty("value", value);
        return obj;
    }

    private static Pos findNearbyGround(Instance instance, Pos desired, Pos fallback) {
        if (instance == null) return fallback;
        int bx = desired.blockX();
        int bz = desired.blockZ();
        if (!instance.isChunkLoaded(bx >> 4, bz >> 4)) return fallback;
        int baseY = desired.blockY();
        // 二層洞窟や樹冠・高架橋の下で上階へ飛び移らないよう、同一階層付近（±4m）を優先探索する。
        for (int dy = 0; dy <= 4; dy++) {
            int[] offsets = dy == 0 ? new int[] {0} : new int[] {-dy, dy};
            for (int offset : offsets) {
                int y = baseY + offset;
                if (y < -60 || y > 314) continue;
                var floor = instance.getBlock(bx, y - 1, bz);
                var feet = instance.getBlock(bx, y, bz);
                var head = instance.getBlock(bx, y + 1, bz);
                if (floor.solid() && !floor.liquid()
                        && !feet.solid() && !feet.liquid()
                        && !head.solid() && !head.liquid()) {
                    return new Pos(bx + 0.5, y, bz + 0.5, desired.yaw(), 0f);
                }
            }
        }
        return fallback;
    }

    private void disposeRun(StellaRun run, boolean evacuateToBase) {
        InstanceContainer instance;
        RunPortal entryPortal;
        RunPortal clearPortal;
        synchronized (run) {
            if (run.disposed) return;
            run.disposed = true;
            instance = run.instance;
            run.instance = null;
            entryPortal = run.entryReturnPortal;
            run.entryReturnPortal = null;
            clearPortal = run.clearReturnPortal;
            run.clearReturnPortal = null;
        }
        runsByToken.remove(run.runToken, run);
        releaseBossArena(run, instance);
        if (entryPortal != null) entryPortal.destroyAll(instance);
        if (clearPortal != null) clearPortal.destroyAll(instance);
        for (CombatMob mob : List.copyOf(run.activeEnemies.keySet())) {
            if (!mob.isRemoved()) mob.remove();
        }
        run.activeEnemies.clear();
        if (run.bossEntity != null && !run.bossEntity.isRemoved()) {
            run.bossEntity.remove();
        }
        if (instance == null) return;
        runsByInstance.remove(instance, run);

        List<Player> occupants = List.copyOf(instance.getPlayers());
        for (Player occupant : occupants) {
            run.hideBossBar(occupant);
        }
        if (occupants.isEmpty() || !evacuateToBase || closed) {
            unregisterSafely(instance);
            return;
        }
        Pos baseSpawn = worlds.spawn(Worlds.FIRST_WORLD);
        List<CompletableFuture<Void>> evacuations = new ArrayList<>(occupants.size());
        for (Player occupant : occupants) {
            if (!occupant.isOnline()) continue;
            sendSystem(occupant, Component.text(
                    "ステラシード領域が削除されたため、拠点へ戻ります。", NamedTextColor.YELLOW));
            CompletableFuture<Void> travel = worlds.travelAdmin(occupant, Worlds.FIRST_WORLD, baseSpawn, occupant::isOnline);
            ServerExceptions.observe("StellaSeedChallenges#evacuate:" + occupant.getUuid(), travel);
            evacuations.add(travel.exceptionally(ignored -> null));
        }
        CompletableFuture.allOf(evacuations.toArray(CompletableFuture[]::new))
                .whenComplete((ignored, failure) -> scheduleUnregisterWhenEmpty(instance, 20));
    }

    private void scheduleUnregisterWhenEmpty(InstanceContainer instance, int remainingRetries) {
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            if (instance.getPlayers().isEmpty() || remainingRetries <= 0 || closed) {
                unregisterSafely(instance);
                return;
            }
            MinecraftServer.getSchedulerManager()
                    .buildTask(() -> scheduleUnregisterWhenEmpty(instance, remainingRetries - 1))
                    .delay(TaskSchedule.tick(5))
                    .schedule();
        });
    }

    private static void unregisterSafely(InstanceContainer instance) {
        if (instance == null) return;
        try {
            if (MinecraftServer.getInstanceManager().getInstances().contains(instance)) {
                MinecraftServer.getInstanceManager().unregisterInstance(instance);
            }
        } catch (RuntimeException failure) {
            ServerExceptions.report("StellaSeedChallenges#unregisterInstance", failure);
        }
    }

    private static final class MobPack {
        final Pos center;
        int total;
        int remaining = -1;

        MobPack(Pos center) {
            this.center = center;
        }
    }

    private static final class StellaRun {
        final UUID runToken;
        final UUID ownerUserId;
        final String ownerName;
        final long ownerGeneration;
        final int sectorX;
        final int sectorZ;
        final StellaSeedArea area;
        final int tier;
        final StellaItemData.RunLoadout loadout;
        final AtomicInteger deathCount = new AtomicInteger();
        final CompletableFuture<Void> readyFuture = new CompletableFuture<>();
        final List<MobPack> mobPacks = new ArrayList<>();
        final Map<CombatMob, CombatRole> activeEnemies = new ConcurrentHashMap<>();
        final Map<Player, Long> members = new ConcurrentHashMap<>();
        final Map<UUID, Long> lastDefeatSound = new ConcurrentHashMap<>();
        final Map<UUID, Integer> enteredTicks = new ConcurrentHashMap<>();
        final Set<UUID> bossParticipants = ConcurrentHashMap.newKeySet();
        final Map<UUID, Long> bossNoticeCooldown = new ConcurrentHashMap<>();
        final Map<UUID, Long> bossWarpCooldown = new ConcurrentHashMap<>();
        final BossArenaBarrier bossBarrier = new BossArenaBarrier();
        final AtomicInteger defeatedEnemies = new AtomicInteger();
        final AtomicBoolean cleared = new AtomicBoolean();
        volatile InstanceContainer instance;
        volatile Pos startPos;
        volatile Pos bossPos;
        volatile StellaSeedMapTemplates.TemplateSource templateSource;
        volatile int slotIndex;
        volatile MobSnapshot mobSnapshot;
        volatile CombatMob bossEntity;
        volatile Component bossName = Component.text("領域ボス", NamedTextColor.LIGHT_PURPLE);
        volatile BossBar bossBar;
        volatile boolean bossSpawned;
        volatile boolean failed;
        volatile RunPortal entryReturnPortal;
        volatile RunPortal bossEntryPortal;
        volatile RunPortal clearReturnPortal;
        volatile boolean ready;
        volatile boolean disposed;
        volatile long lastOccupiedNanos = System.nanoTime();
        int ticks;

        StellaRun(UUID runToken, UUID ownerUserId, String ownerName, long ownerGeneration,
                  int sectorX, int sectorZ, StellaSeedArea area, int tier, StellaItemData.RunLoadout loadout) {
            this.runToken = runToken;
            this.ownerUserId = ownerUserId;
            this.ownerName = ownerName;
            this.ownerGeneration = ownerGeneration;
            this.sectorX = sectorX;
            this.sectorZ = sectorZ;
            this.area = area;
            this.tier = tier;
            this.loadout = loadout;
        }

        void hideBossBar(Player player) {
            BossBar bar = bossBar;
            if (bar != null && player != null && player.isOnline()) {
                player.hideBossBar(bar);
            }
        }

        void forgetViewer(Player player) {
            members.remove(player);
            enteredTicks.remove(player.getUuid());
            lastDefeatSound.remove(player.getUuid());
            bossParticipants.remove(player.getUuid());
            bossNoticeCooldown.remove(player.getUuid());
            bossWarpCooldown.remove(player.getUuid());
            RunPortal entry = entryReturnPortal;
            RunPortal bossEntry = bossEntryPortal;
            RunPortal clear = clearReturnPortal;
            if (entry != null) entry.forget(player);
            if (bossEntry != null) bossEntry.forget(player);
            if (clear != null) clear.forget(player);
        }
    }

    /** ボス広場を円形の透明バリア壁・天井で封鎖し、終了時に置いたブロックだけを復元する。 */
    private static final class BossArenaBarrier {
        private static final int RING_PARTICLE_POINTS = 16;
        private static final double RING_PARTICLE_RANGE_SQ = 48.0 * 48.0;
        private final Set<BlockVec> placedAirBarriers = new HashSet<>();
        private final Map<BlockVec, Block> savedNonAirBlocks = new HashMap<>();
        private volatile Pos center;
        private volatile boolean sealed;

        synchronized void seal(InstanceContainer instance, Pos bossPos) {
            if (sealed || instance == null || bossPos == null) return;
            sealed = true;
            center = bossPos;
            int cx = bossPos.blockX();
            int cz = bossPos.blockZ();
            int floorY = bossPos.blockY() - 1;
            int minY = Math.max(-60, floorY - BOSS_ARENA_WALL_BELOW);
            int maxY = Math.min(316, floorY + BOSS_ARENA_WALL_HEIGHT);
            int r = BOSS_ARENA_RADIUS;
            int rSq = r * r;

            for (int dx = -r - 1; dx <= r + 1; dx++) {
                for (int dz = -r - 1; dz <= r + 1; dz++) {
                    int x = cx + dx;
                    int z = cz + dz;
                    if (!instance.isChunkLoaded(x >> 4, z >> 4)) continue;
                    boolean inside = (dx * dx + dz * dz) < rSq;
                    if (inside) {
                        placeBarrier(instance, x, maxY, z);
                    } else if (hasInsideNeighbor8(dx, dz, rSq)) {
                        for (int y = minY; y <= maxY; y++) {
                            placeBarrier(instance, x, y, z);
                        }
                    }
                }
            }
            emitBurst(instance, bossPos);
        }

        synchronized void unseal(InstanceContainer instance) {
            if (!sealed) return;
            sealed = false;
            center = null;
            if (instance != null) {
                for (BlockVec bv : placedAirBarriers) {
                    if (instance.isChunkLoaded(bv) && instance.getBlock(bv).compare(Block.BARRIER)) {
                        instance.setBlock(bv, Block.AIR);
                    }
                }
                for (Map.Entry<BlockVec, Block> entry : savedNonAirBlocks.entrySet()) {
                    BlockVec bv = entry.getKey();
                    if (instance.isChunkLoaded(bv) && instance.getBlock(bv).compare(Block.BARRIER)) {
                        instance.setBlock(bv, entry.getValue());
                    }
                }
            }
            placedAirBarriers.clear();
            savedNonAirBlocks.clear();
        }

        void emitRing(List<Player> players, int tick) {
            Pos c = center;
            if (!sealed || c == null || players.isEmpty()) return;
            double phase = (tick * 0.04) % (Math.PI * 2.0);
            Particle dust = Particle.DUST.withProperties(new Color(0xC084FC), 0.9f);
            List<Player> nearby = new ArrayList<>();
            for (Player player : players) {
                if (player.isOnline() && horizontalDistanceSquared(player.getPosition(), c) <= RING_PARTICLE_RANGE_SQ) {
                    nearby.add(player);
                }
            }
            if (nearby.isEmpty()) return;
            double baseY = c.y() + 1.0;
            for (int i = 0; i < RING_PARTICLE_POINTS; i++) {
                double angle = phase + (Math.PI * 2.0 * i) / RING_PARTICLE_POINTS;
                double px = c.x() + Math.cos(angle) * BOSS_ARENA_RADIUS;
                double pz = c.z() + Math.sin(angle) * BOSS_ARENA_RADIUS;
                ServerPacket packet = new ParticlePacket(dust, false, false, px, baseY, pz, 0.12f, 0.45f, 0.12f, 0.0f, 1);
                for (Player player : nearby) {
                    player.sendPacket(packet);
                }
            }
        }

        private void placeBarrier(InstanceContainer instance, int x, int y, int z) {
            Block current = instance.getBlock(x, y, z);
            if (current.compare(Block.BARRIER)) return;
            BlockVec bv = new BlockVec(x, y, z);
            if (current.air()) {
                instance.setBlock(x, y, z, Block.BARRIER);
                placedAirBarriers.add(bv);
            } else if (!current.solid() || current.liquid()) {
                savedNonAirBlocks.put(bv, current);
                instance.setBlock(x, y, z, Block.BARRIER);
            }
        }

        private static boolean hasInsideNeighbor8(int dx, int dz, int rSq) {
            for (int ox = -1; ox <= 1; ox++) {
                for (int oz = -1; oz <= 1; oz++) {
                    if (ox == 0 && oz == 0) continue;
                    int nx = dx + ox;
                    int nz = dz + oz;
                    if (nx * nx + nz * nz < rSq) return true;
                }
            }
            return false;
        }

        private static void emitBurst(InstanceContainer instance, Pos c) {
            Collection<Player> viewers = instance.getPlayers();
            if (viewers.isEmpty()) return;
            Particle dust = Particle.DUST.withProperties(new Color(0xC084FC), 1.3f);
            for (int i = 0; i < 32; i++) {
                double angle = (Math.PI * 2.0 * i) / 32.0;
                double px = c.x() + Math.cos(angle) * BOSS_ARENA_RADIUS;
                double pz = c.z() + Math.sin(angle) * BOSS_ARENA_RADIUS;
                ServerPacket packet = new ParticlePacket(dust, false, false, px, c.y() + 1.2, pz, 0.1f, 0.9f, 0.1f, 0.0f, 2);
                for (Player viewer : viewers) {
                    if (viewer.isOnline() && horizontalDistanceSquared(viewer.getPosition(), c) <= RING_PARTICLE_RANGE_SQ) {
                        viewer.sendPacket(packet);
                    }
                }
            }
        }
    }

    private enum PortalKind {
        EXIT_ENTRY,
        CLEAR_RETURN,
        BOSS_ENTRY
    }

    /** 挑戦マップ内の撤退／ボス広場転送／クリア帰還ゲート（Java/Bedrock 両対応、接触またはクリックで作動）。 */
    private final class RunPortal {
        final StellaRun run;
        final Pos origin;
        final PortalKind kind;
        final Map<UUID, List<Entity>> visuals = new HashMap<>();
        final Set<UUID> steppedOut = ConcurrentHashMap.newKeySet();
        volatile Entity interaction;
        volatile boolean destroyed;

        RunPortal(StellaRun run, Pos origin, PortalKind kind) {
            this.run = run;
            this.origin = origin;
            this.kind = kind;
        }

        synchronized void mountInteraction() {
            InstanceContainer instance = run.instance;
            if (destroyed || run.disposed || instance == null || interaction != null) return;
            Entity hitbox = new Entity(EntityType.INTERACTION);
            hitbox.setNoGravity(true);
            hitbox.editEntityMeta(InteractionMeta.class, meta -> {
                meta.setWidth(2.4f);
                meta.setHeight(3.2f);
                meta.setResponse(true);
            });
            ServerExceptions.observe("StellaSeedChallenges#mountRunPortal", hitbox.setInstance(instance, origin));
            interaction = hitbox;
            portalInteractions.add(hitbox);
        }

        synchronized void tick(List<Player> players, int runTicks) {
            Set<UUID> active = new HashSet<>();
            for (Player player : players) {
                if (!player.isOnline()) continue;
                UUID id = player.getUuid();
                active.add(id);
                if (!visuals.containsKey(id)) {
                    spawnVisualsFor(player);
                }
                Pos pos = player.getPosition();
                double distSq = horizontalDistanceSquared(pos, origin);
                int enteredAt = run.enteredTicks.getOrDefault(id, 0);
                if (distSq > PORTAL_LEAVE_RADIUS_SQUARED) {
                    steppedOut.add(id);
                }
                double dy = pos.y() - origin.y();
                // ゲート出現時に重なっていた場合や転送失敗時にも、再接触まで勝手に作動させない。
                boolean eligibleByTime = steppedOut.contains(id) && (kind != PortalKind.EXIT_ENTRY || runTicks - enteredAt >= PORTAL_GRACE_TICKS);
                if (eligibleByTime
                        && !player.isDead()
                        && player.getGameMode() != GameMode.SPECTATOR
                        && player.getOpenInventory() == null
                        && dy >= -0.5 && dy <= 2.6
                        && distSq <= PORTAL_STEP_RADIUS_SQUARED) {
                    if (kind == PortalKind.BOSS_ENTRY) {
                        enterBossArenaByWarp(player, run);
                    } else {
                        returnToStellaSeed(player, run);
                    }
                }
            }
            for (UUID stale : List.copyOf(visuals.keySet())) {
                if (!active.contains(stale)) visuals.remove(stale);
            }
            emitParticles(players, runTicks);
        }

        synchronized void forget(Player player) {
            StellaSeedObelisks.hide(player, visuals.remove(player.getUuid()));
            steppedOut.remove(player.getUuid());
        }

        synchronized void destroyAll(InstanceContainer instance) {
            destroyed = true;
            if (interaction != null) {
                portalInteractions.remove(interaction);
                interaction.remove();
                interaction = null;
            }
            if (instance != null) {
                for (Player player : List.copyOf(instance.getPlayers())) {
                    List<Entity> list = visuals.remove(player.getUuid());
                    if (list != null && player.isOnline()) {
                        player.sendPacket(new DestroyEntitiesPacket(list.stream().map(Entity::getEntityId).toList()));
                    }
                }
            }
            visuals.clear();
        }

        private void spawnVisualsFor(Player player) {
            List<Entity> list = new ArrayList<>(3);
            Pos flatOrigin = origin.withView(0f, 0f);
            if (BedrockInventoryBridge.isBedrock(player)) {
                Entity marker = new Entity(EntityType.TEXT_DISPLAY);
                Material fallbackMat = switch (kind) {
                    case CLEAR_RETURN -> Material.NETHER_STAR;
                    case BOSS_ENTRY -> Material.ENDER_PEARL;
                    case EXIT_ENTRY -> Material.AMETHYST_CLUSTER;
                };
                ItemEntity fallbackItem = new ItemEntity(ItemStack.of(fallbackMat));
                marker.setNoGravity(true);
                fallbackItem.setNoGravity(true);
                UUID markerUuid = StellaSeedObelisks.bedrockPortalUuid(0L, marker);
                UUID fallbackUuid = StellaSeedObelisks.bedrockPortalUuid(0L, fallbackItem);
                player.sendPacket(new SpawnEntityPacket(
                        marker.getEntityId(), markerUuid, EntityType.TEXT_DISPLAY, flatOrigin, 0f, 0, Vec.ZERO));
                player.sendPacket(marker.getMetadataPacket());
                player.sendPacket(new SpawnEntityPacket(
                        fallbackItem.getEntityId(), fallbackUuid, EntityType.ITEM, flatOrigin.add(0, 1.25, 0), 0f, 0, Vec.ZERO));
                player.sendPacket(fallbackItem.getMetadataPacket());
                list.add(marker);
                list.add(fallbackItem);
            } else {
                Entity display = new Entity(EntityType.ITEM_DISPLAY);
                display.setNoGravity(true);
                display.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
                    ItemStack stack = javaPackReady.test(player)
                            ? ItemStack.of(Material.LIGHT_BLUE_STAINED_GLASS)
                                    .with(DataComponents.ITEM_MODEL, StellaSeedWorlds.PORTAL_ITEM_MODEL)
                            : ItemStack.of(switch (kind) {
                                case CLEAR_RETURN -> Material.GOLD_BLOCK;
                                case BOSS_ENTRY -> Material.AMETHYST_BLOCK;
                                case EXIT_ENTRY -> Material.LIGHT_BLUE_STAINED_GLASS;
                            });
                    meta.setItemStack(stack);
                    meta.setBrightness(15, 15);
                    meta.setScale(Vec.ONE);
                });
                sendFakeEntity(player, display, flatOrigin);
                list.add(display);
            }

            Entity label = new Entity(EntityType.TEXT_DISPLAY);
            label.setNoGravity(true);
            label.editEntityMeta(TextDisplayMeta.class, meta -> {
                meta.setText(switch (kind) {
                    case CLEAR_RETURN -> Component.text("帰還ゲート（クリア）", NamedTextColor.GOLD, TextDecoration.BOLD)
                            .append(Component.newline())
                            .append(Component.text("触れるとステラシードへ戻ります", NamedTextColor.AQUA));
                    case BOSS_ENTRY -> Component.text("ボス広場へ転送", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                            .append(Component.newline())
                            .append(Component.text("触れるとボス戦へ合流します", NamedTextColor.GRAY));
                    case EXIT_ENTRY -> Component.text("撤退ゲート", NamedTextColor.AQUA, TextDecoration.BOLD)
                            .append(Component.newline())
                            .append(Component.text("ステラシードへ戻る", NamedTextColor.GRAY));
                });
                meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
                meta.setSeeThrough(false);
                meta.setBackgroundColor(0x5504101C);
                meta.setLineWidth(200);
                meta.setViewRange(2.0f);
            });
            sendFakeEntity(player, label, origin.add(0.0, 3.45, 0.0));
            list.add(label);
            visuals.put(player.getUuid(), list);
        }

        private void emitParticles(List<Player> players, int tick) {
            if (players.isEmpty()) return;
            double angle = (tick * 0.25) % (Math.PI * 2.0);
            double x = origin.x() + Math.cos(angle) * 1.15;
            double z = origin.z() + Math.sin(angle) * 1.15;
            double y = origin.y() + 0.4 + ((tick % 40) / 40.0) * 2.4;
            int rgb = switch (kind) {
                case CLEAR_RETURN -> 0xFFD966;
                case BOSS_ENTRY -> 0xD580FF;
                case EXIT_ENTRY -> 0x66EEFF;
            };
            Particle dust = Particle.DUST.withProperties(new Color(rgb), 1.0f);
            ServerPacket p1 = new ParticlePacket(dust, false, false, x, y, z, 0.1f, 0.15f, 0.1f, 0.0f, 3);
            ServerPacket p2 = new ParticlePacket(Particle.END_ROD, false, false,
                    origin.x(), origin.y() + 1.5, origin.z(), 0.45f, 0.9f, 0.45f, 0.01f, 2);
            for (Player player : players) {
                if (player.isOnline()) {
                    player.sendPacket(p1);
                    player.sendPacket(p2);
                }
            }
        }
    }

    private static double horizontalDistanceSquared(Pos a, Pos b) {
        double dx = a.x() - b.x();
        double dz = a.z() - b.z();
        return dx * dx + dz * dz;
    }

    private static void sendFakeEntity(Player viewer, Entity entity, Pos pos) {
        viewer.sendPacket(new SpawnEntityPacket(
                entity.getEntityId(), entity.getUuid(), entity.getEntityType(),
                pos, pos.yaw(), 0, Vec.ZERO));
        viewer.sendPacket(entity.getMetadataPacket());
    }
}
