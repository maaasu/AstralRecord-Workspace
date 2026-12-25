package dev.astralrecord.server.feature.world.stellaseed;

import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.challenge.hud.ChallengeHud;
import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.economy.currency.EconomySettlement;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.mob.MobDeathPresentation;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.feature.world.stellaseed.StellaChallengeScaling.MobSnapshot;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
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
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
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
import net.minestom.server.network.packet.server.play.ParticlePacket;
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
    private static final long BOSS_NOTICE_COOLDOWN_NANOS = TimeUnit.SECONDS.toNanos(3);
    private static final long BOSS_WARP_COOLDOWN_NANOS = TimeUnit.MILLISECONDS.toNanos(1500);
    // 先行者がすぐ撤退しても、同行者の受付中に同じゲートで別の挑戦を再生成しない。
    private static final long IDLE_DISPOSE_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final long ENTER_COOLDOWN_NANOS = TimeUnit.SECONDS.toNanos(2);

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
    private final StellaChallengeScaling scaling;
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
    private volatile Host host;
    private volatile EconomySettlement settlement;
    private final Task ticker;
    private volatile boolean closed;

    public void connectSettlement(EconomySettlement settlement) {
        this.settlement = settlement;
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
        this.scaling = new StellaChallengeScaling(Objects.requireNonNull(masterSource));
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
        StellaChallengePortal entry = run.entryReturnPortal;
        StellaChallengePortal exit = run.clearReturnPortal;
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
            String direction = StellaBossArena.cardinalDirection(dx, dz);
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
        portalInteractions.clear();
        enterCooldown.clear();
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
        MobSnapshot snapshot = scaling.loadMobSnapshot();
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
            Pos exitOrigin = StellaBossArena.findNearbyGround(map.instance(), map.startPos().add(0.0, 0.0, -3.5), map.startPos());
            run.entryReturnPortal = new StellaChallengePortal(
                    map.instance(), exitOrigin, StellaChallengePortal.Kind.EXIT_ENTRY, javaPackReady, run.runToken);
            runsByInstance.put(map.instance(), run);
        }
        attachRunListeners(run, map.instance());
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            if (!closed && !run.disposed && run.entryReturnPortal != null) {
                run.entryReturnPortal.mountInteraction(portalInteractions);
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
                event.setRespawnPosition(StellaBossArena.findBossEntryPos(run.instance, run.bossPos, run.startPos, run.startPos));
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
                double distSq = StellaBossArena.horizontalDistanceSquared(next, run.bossPos);
                if (run.bossParticipants.contains(id)) {
                    if (StellaBossArena.isOutOfBossArena(run.bossPos, next)) {
                        event.setNewPosition(StellaBossArena.clampInsideArenaPos(run.instance, run.bossPos, run.startPos, next));
                        notifyBossBoundary(run, player);
                        return;
                    }
                } else if (StellaBossArena.isInsideBossArena(run.bossPos, next)) {
                    run.bossParticipants.add(id);
                } else if (!StellaBossArena.isInsideArenaColumn(run.bossPos, next)
                        && distSq <= StellaBossArena.OUTER_WARP_RADIUS * StellaBossArena.OUTER_WARP_RADIUS
                        && StellaBossArena.isWithinBossWarpHeight(run.bossPos, next)
                        && tryClaimBossWarp(run, id)) {
                    Pos entry = StellaBossArena.findBossEntryPos(run.instance, run.bossPos, run.startPos, next);
                    run.bossParticipants.add(id);
                    run.bossNoticeCooldown.put(id, System.nanoTime() + BOSS_NOTICE_COOLDOWN_NANOS);
                    event.setNewPosition(entry);
                    playBossWarpEffects(player, entry, true);
                    return;
                }
            }
            if (next.y() < -48.0) {
                if (isBossFightActive(run) && run.bossParticipants.contains(player.getUuid()) && run.bossPos != null) {
                    event.setNewPosition(StellaBossArena.findBossEntryPos(run.instance, run.bossPos, run.startPos, next));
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
            Pos respawnPos = toBossArena
                    ? StellaBossArena.findBossEntryPos(run.instance, run.bossPos, run.startPos, run.startPos)
                    : run.startPos;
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
                        if (StellaBossArena.isWithinBossTrigger(run.bossPos, player.getPosition())) {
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
                StellaChallengePortal entryPortal = run.entryReturnPortal;
                if (entryPortal != null) {
                    entryPortal.tick(players, run.ticks, id -> run.enteredTicks.getOrDefault(id, 0),
                            player -> returnToStellaSeed(player, run));
                }
                StellaChallengePortal bossEntryPortal = run.bossEntryPortal;
                if (bossEntryPortal != null) {
                    bossEntryPortal.tick(players, run.ticks, id -> run.enteredTicks.getOrDefault(id, 0),
                            player -> enterBossArenaByWarp(player, run));
                }
                StellaChallengePortal clearPortal = run.clearReturnPortal;
                if (clearPortal != null) {
                    clearPortal.tick(players, run.ticks, id -> run.enteredTicks.getOrDefault(id, 0),
                            player -> returnToStellaSeed(player, run));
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

        List<JsonObject> normalPool = StellaChallengeScaling.resolvePool(snapshot.enemies(), run.area.enemyPool());
        List<JsonObject> elitePool = StellaChallengeScaling.resolvePool(snapshot.enemies(), run.area.elitePool());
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
            Pos offsetPos = StellaBossArena.findNearbyGround(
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
            if (player.getGameMode() != GameMode.CREATIVE && StellaBossArena.isInsideBossArena(run.bossPos, player.getPosition())) {
                run.bossParticipants.add(player.getUuid());
                run.bossNoticeCooldown.put(player.getUuid(), System.nanoTime() + BOSS_NOTICE_COOLDOWN_NANOS);
            }
        }
        // 外にいる同行者や途中参加者がすぐ合流できるよう、入口付近へ転送ゲートを展開する。
        if (run.startPos != null) {
            Pos warpPos = StellaBossArena.findBossEntryPortalPos(run.instance, run.startPos);
            StellaChallengePortal bossEntry = new StellaChallengePortal(
                    run.instance, warpPos, StellaChallengePortal.Kind.BOSS_ENTRY, javaPackReady, run.runToken);
            run.bossEntryPortal = bossEntry;
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                if (!closed && !run.disposed && isBossFightActive(run) && run.bossEntryPortal == bossEntry) {
                    bossEntry.mountInteraction(portalInteractions);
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
        StellaChallengeRewards.resolveClearRewards(
                run.ownerUserId, run.tier, run.loadout, players, sessions, settlement, () -> closed, this::sendSystem);

        // ボス広場へ帰還ゲートを展開する。
        if (instance != null && run.bossPos != null) {
            StellaChallengePortal clearPortal = new StellaChallengePortal(
                    instance, run.bossPos, StellaChallengePortal.Kind.CLEAR_RETURN, javaPackReady, run.runToken);
            run.clearReturnPortal = clearPortal;
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                if (!closed && !run.disposed) {
                    clearPortal.mountInteraction(portalInteractions);
                }
            });
        }
    }

    private void returnPortalAction(Player player, StellaRun run, Entity target) {
        StellaChallengePortal bossEntry = run.bossEntryPortal;
        if (bossEntry != null && bossEntry.matchesInteraction(target)) {
            enterBossArenaByWarp(player, run);
            return;
        }
        StellaChallengePortal entry = run.entryReturnPortal;
        StellaChallengePortal clear = run.clearReturnPortal;
        boolean isEntry = entry != null && entry.matchesInteraction(target);
        boolean isClear = clear != null && clear.matchesInteraction(target);
        if (!isEntry && !isClear) return;
        returnToStellaSeed(player, run);
    }

    private void enterBossArenaByWarp(Player player, StellaRun run) {
        if (!isBossFightActive(run) || run.bossPos == null || StellaSeedTransfer.isLoading(player)
                || player.getInstance() != run.instance || player.isDead()
                || player.getGameMode() == GameMode.SPECTATOR) return;
        UUID id = player.getUuid();
        if (!tryClaimBossWarp(run, id)) return;
        StellaChallengePortal warp = run.bossEntryPortal;
        if (warp != null) warp.markExcluded(id);
        Pos entry = StellaBossArena.findBossEntryPos(run.instance, run.bossPos, run.startPos, player.getPosition());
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
        if (StellaBossArena.horizontalDistanceSquared(bossNow, center) > StellaBossArena.BOSS_LIMIT * StellaBossArena.BOSS_LIMIT
                || bossNow.y() < center.y() + StellaBossArena.MIN_Y_OFFSET
                || bossNow.y() > center.y() + StellaBossArena.MAX_Y_OFFSET) {
            Pos safeBoss = StellaBossArena.clampBossInsideArenaPos(run.instance, center, bossNow);
            ServerExceptions.observe("StellaSeedChallenges#clampBoss", boss.teleport(safeBoss));
        }
        for (Player player : players) {
            if (!player.isOnline() || player.isDead() || StellaSeedTransfer.isLoading(player)
                    || player.getGameMode() == GameMode.SPECTATOR
                    || player.getGameMode() == GameMode.CREATIVE) continue;
            UUID id = player.getUuid();
            Pos pos = player.getPosition();
            if (run.bossParticipants.contains(id)) {
                if (StellaBossArena.isOutOfBossArena(center, pos)) {
                    Pos safe = StellaBossArena.clampInsideArenaPos(run.instance, center, run.startPos, pos);
                    ServerExceptions.observe("StellaSeedChallenges#clampPlayer", player.teleport(safe));
                    notifyBossBoundary(run, player);
                }
            } else if (StellaBossArena.isInsideBossArena(center, pos)) {
                run.bossParticipants.add(id);
            }
        }
    }

    private void releaseBossArena(StellaRun run, InstanceContainer instance) {
        StellaChallengePortal bossEntry;
        synchronized (run) {
            bossEntry = run.bossEntryPortal;
            run.bossEntryPortal = null;
        }
        if (bossEntry != null) bossEntry.destroyAll();
        run.bossBarrier.unseal(instance);
        run.bossParticipants.clear();
        run.bossNoticeCooldown.clear();
        run.bossWarpCooldown.clear();
    }

    private static boolean isBossFightActive(StellaRun run) {
        return run != null && !run.disposed && run.bossSpawned && !run.cleared.get() && !run.failed;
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

    private void returnToStellaSeed(Player player, StellaRun run) {
        if (StellaSeedTransfer.isLoading(player) || player.getInstance() != run.instance) return;
        long now = System.nanoTime();
        Long until = enterCooldown.get(player.getUuid());
        if (until != null && now < until) return;
        StellaChallengePortal entry = run.entryReturnPortal;
        StellaChallengePortal exit = run.clearReturnPortal;
        if (entry != null) entry.markExcluded(player.getUuid());
        if (exit != null) exit.markExcluded(player.getUuid());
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

    static int mobLevelForTier(int tier) {
        return StellaChallengeScaling.mobLevelForTier(tier);
    }

    static int packMinCountForTier(int tier) {
        return StellaChallengeScaling.packMinCountForTier(tier);
    }

    static int packMaxCountForTier(int tier) {
        return StellaChallengeScaling.packMaxCountForTier(tier);
    }

    static double targetHpForTier(CombatRole role, int tier) {
        return StellaChallengeScaling.targetHpForTier(role, tier);
    }

    static double targetAttackForTier(CombatRole role, int tier) {
        return StellaChallengeScaling.targetAttackForTier(role, tier);
    }

    static double targetDefenseForTier(CombatRole role, int tier) {
        return StellaChallengeScaling.targetDefenseForTier(role, tier);
    }

    static JsonObject normalizeMasterForTier(JsonObject rawMaster, CombatRole role, int tier, int displayLevel) {
        return StellaChallengeScaling.normalizeMasterForTier(rawMaster, role, tier, displayLevel, null);
    }

    static JsonObject normalizeMasterForTier(
            JsonObject rawMaster, CombatRole role, int tier, int displayLevel, StellaItemData.RunLoadout loadout) {
        return StellaChallengeScaling.normalizeMasterForTier(rawMaster, role, tier, displayLevel, loadout);
    }

    private void disposeRun(StellaRun run, boolean evacuateToBase) {
        InstanceContainer instance;
        StellaChallengePortal entryPortal;
        StellaChallengePortal clearPortal;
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
        if (entryPortal != null) entryPortal.destroyAll();
        if (clearPortal != null) clearPortal.destroyAll();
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
            if (instance.isRegistered() || MinecraftServer.getInstanceManager().getInstances().contains(instance)) {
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
        final StellaBossArena bossBarrier = new StellaBossArena();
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
        volatile StellaChallengePortal entryReturnPortal;
        volatile StellaChallengePortal bossEntryPortal;
        volatile StellaChallengePortal clearReturnPortal;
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
            StellaChallengePortal entry = entryReturnPortal;
            StellaChallengePortal bossEntry = bossEntryPortal;
            StellaChallengePortal clear = clearReturnPortal;
            if (entry != null) entry.forget(player);
            if (bossEntry != null) bossEntry.forget(player);
            if (clear != null) clear.forget(player);
        }
    }
}
