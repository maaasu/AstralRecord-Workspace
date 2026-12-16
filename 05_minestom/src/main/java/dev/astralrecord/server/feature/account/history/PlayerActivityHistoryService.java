package dev.astralrecord.server.feature.account.history;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.infrastructure.api.AstralApi;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** ゲームプレイとは独立して運営用履歴をまとめて送信する。送信待ちはメモリ内だけに保持する。 */
public final class PlayerActivityHistoryService {
    private static final System.Logger LOG = System.getLogger(PlayerActivityHistoryService.class.getName());
    private static final int FLUSH_THRESHOLD = 100;
    private static final int MAX_BATCH_SIZE = 1_000;
    private static final int MAX_QUEUED_EVENTS = 10_000;
    private static final int MAX_MOB_DAMAGE_WINDOWS = 10_000;
    private static final int MAX_BATCHES_PER_FLUSH = 4;
    private static final int FLUSH_PERIOD_SECONDS = 60;
    private static final long RETRY_BACKOFF_MILLIS = 60_000L;

    @FunctionalInterface
    interface BatchSender {
        int send(JsonObject batch) throws Exception;
    }

    private final BatchSender sender;
    private final Clock clock;
    private final ScheduledExecutorService worker;
    private final ArrayDeque<ActivityEvent> queued = new ArrayDeque<>();
    private final Map<DamageWindow, DamageTotal> damageWindows = new HashMap<>();
    private ScheduledFuture<?> timer;
    private boolean accepting;
    private boolean scheduled;
    private long retryAfterMillis;
    // pending は単一の送信スレッドだけが操作する。
    private ActivityBatch pending;

    public PlayerActivityHistoryService(AstralApi api) {
        this(api::sendActivityBatch, Clock.systemUTC(),
                Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("activity-history").factory()));
    }

    PlayerActivityHistoryService(BatchSender sender, Clock clock, ScheduledExecutorService worker) {
        this.sender = sender;
        this.clock = clock;
        this.worker = worker;
    }

    public synchronized void start() {
        if (accepting || worker.isShutdown()) return;
        accepting = true;
        timer = worker.scheduleWithFixedDelay(
                ServerExceptions.guarded("PlayerActivityHistoryService#scheduleFlush", this::scheduleFlush),
                FLUSH_PERIOD_SECONDS, FLUSH_PERIOD_SECONDS, TimeUnit.SECONDS);
    }

    public void stop() {
        synchronized (this) {
            if (!accepting) return;
            accepting = false;
            timer.cancel(false);
            collectDamage(true);
            worker.execute(ServerExceptions.guarded("PlayerActivityHistoryService#stop", () -> {
                while (flushBatches()) {
                    // 停止の待機期限まで、残った窓を含めてバッチ単位で送る。
                }
            }));
            worker.shutdown();
        }
        try {
            if (!worker.awaitTermination(2, TimeUnit.SECONDS)) worker.shutdownNow();
        } catch (InterruptedException interrupted) {
            worker.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    public void recordIpObservation(ActivityPlayerSnapshot player, String globalIp, Instant observedAt) {
        if (globalIp != null && !globalIp.isBlank()) {
            enqueue(new IpObservationEvent(UUID.randomUUID(), observedAt, globalIp, player));
        }
    }

    public void recordTrade(UUID eventId, Instant completedAt, ActivityPlayerSnapshot source,
                            ActivityPlayerSnapshot destination, List<TradeItem> items, long gold) {
        enqueue(new TradeEvent(eventId, completedAt, source, destination, List.copyOf(items), Math.max(0, gold)));
    }

    public void recordDungeonClear(DungeonClearEvent event) {
        enqueue(event);
    }

    public void recordBossClear(BossClearEvent event) {
        enqueue(event);
    }

    public synchronized void recordMobDamage(String mobId, String mobName, ActivityPlayerSnapshot victim,
                                             double damage, boolean lethal, Instant occurredAt) {
        if (!accepting || !(damage > 0) || !Double.isFinite(damage)) return;
        Instant start = occurredAt.truncatedTo(ChronoUnit.MINUTES);
        DamageWindow key = new DamageWindow(mobId, victim.accountId(), start);
        DamageTotal total = damageWindows.get(key);
        if (total == null) {
            if (damageWindows.size() >= MAX_MOB_DAMAGE_WINDOWS) return;
            total = new DamageTotal(mobName, victim);
            damageWindows.put(key, total);
        }
        total.damage += damage;
        total.hits++;
        if (lethal) enqueue(new MobPlayerDeathEvent(UUID.randomUUID(), occurredAt, mobId, mobName, victim));
    }

    private synchronized void collectDamage(boolean includeCurrent) {
        Instant current = clock.instant().truncatedTo(ChronoUnit.MINUTES);
        var entries = damageWindows.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            DamageWindow key = entry.getKey();
            if (!includeCurrent && !key.start().isBefore(current)) continue;
            DamageTotal total = entry.getValue();
            if (queued.size() < MAX_QUEUED_EVENTS) {
                queued.addLast(new MobDamageSummaryEvent(UUID.randomUUID(), key.mobId(), total.mobName,
                        key.start(), key.start().plusSeconds(60), total.victim, total.damage, total.hits));
            }
            entries.remove();
        }
    }

    private synchronized void enqueue(ActivityEvent event) {
        if (!accepting || queued.size() >= MAX_QUEUED_EVENTS) return;
        queued.addLast(event);
        if (queued.size() >= FLUSH_THRESHOLD) scheduleFlush();
    }

    synchronized void scheduleFlush() {
        if (!accepting || scheduled || clock.millis() < retryAfterMillis) return;
        scheduled = true;
        worker.execute(ServerExceptions.guarded("PlayerActivityHistoryService#flush", () -> {
            try {
                collectDamage(false);
                flushBatches();
            } finally {
                synchronized (this) {
                    scheduled = false;
                    if (queued.size() >= FLUSH_THRESHOLD) scheduleFlush();
                }
            }
        }));
    }

    private synchronized ActivityBatch nextBatch() {
        if (queued.isEmpty()) return null;
        List<ActivityEvent> events = new ArrayList<>(Math.min(MAX_BATCH_SIZE, queued.size()));
        while (events.size() < MAX_BATCH_SIZE && !queued.isEmpty()) events.add(queued.removeFirst());
        return new ActivityBatch(UUID.randomUUID(), List.copyOf(events));
    }

    private boolean flushBatches() {
        for (int i = 0; i < MAX_BATCHES_PER_FLUSH; i++) {
            if (Thread.currentThread().isInterrupted() || clock.millis() < retryAfterMillis) return false;
            if (pending == null) pending = nextBatch();
            if (pending == null) return false;
            try {
                int status = sender.send(pending.toJson());
                if (status != 200) {
                    LOG.log(System.Logger.Level.WARNING, "活動履歴 API が HTTP {0} を返しました", status);
                    if (status == 408 || status == 429 || status >= 500) {
                        backOff();
                        return false;
                    }
                }
                pending = null;
            } catch (Exception failure) {
                LOG.log(System.Logger.Level.WARNING, "活動履歴を送信できませんでした", failure);
                if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
                backOff();
                return false;
            }
        }
        return true;
    }

    private synchronized void backOff() {
        retryAfterMillis = clock.millis() + RETRY_BACKOFF_MILLIS;
    }

    private record DamageWindow(String mobId, UUID victimAccountId, Instant start) {}

    private static final class DamageTotal {
        final String mobName;
        final ActivityPlayerSnapshot victim;
        double damage;
        int hits;

        DamageTotal(String mobName, ActivityPlayerSnapshot victim) {
            this.mobName = mobName;
            this.victim = victim;
        }
    }

    public record TradeItem(String itemId, String itemName, long quantity) {}
    public record DungeonParticipant(ActivityPlayerSnapshot player, Double distanceMeters, int movementSampleCount) {}
    public record BossParticipant(ActivityPlayerSnapshot player, double damageDealt, int deathCount) {}

    sealed interface ActivityEvent {}
    record IpObservationEvent(UUID eventId, Instant observedAt, String globalIp,
                              ActivityPlayerSnapshot player) implements ActivityEvent {}
    record TradeEvent(UUID eventId, Instant completedAt, ActivityPlayerSnapshot source,
                      ActivityPlayerSnapshot destination, List<TradeItem> items, long gold) implements ActivityEvent {}
    public record DungeonClearEvent(UUID eventId, String dungeonId, String dungeonName, Instant startedAt,
                                   Instant clearedAt, List<DungeonParticipant> participants) implements ActivityEvent {
        public DungeonClearEvent { participants = List.copyOf(participants); }
    }
    public record BossClearEvent(UUID eventId, String bossId, String bossName, Instant startedAt,
                                Instant clearedAt, List<BossParticipant> participants) implements ActivityEvent {
        public BossClearEvent { participants = List.copyOf(participants); }
    }
    record MobDamageSummaryEvent(UUID eventId, String mobId, String mobName, Instant windowStartedAt,
                                 Instant windowEndedAt, ActivityPlayerSnapshot victim, double damage,
                                 int hitCount) implements ActivityEvent {}
    record MobPlayerDeathEvent(UUID eventId, Instant occurredAt, String mobId, String mobName,
                               ActivityPlayerSnapshot victim) implements ActivityEvent {}

    record ActivityBatch(UUID batchId, List<ActivityEvent> events) {
        private static final Gson JSON = new GsonBuilder().serializeNulls()
                .registerTypeAdapter(Instant.class, (JsonSerializer<Instant>)
                        (value, type, context) -> new JsonPrimitive(value.toString())).create();

        JsonObject toJson() {
            JsonObject body = new JsonObject();
            body.addProperty("batchId", batchId.toString());
            for (String key : List.of("ipObservations", "trades", "dungeonClears", "bossClears",
                    "mobDamageSummaries", "mobPlayerDeaths")) {
                body.add(key, new JsonArray());
            }
            for (ActivityEvent event : events) {
                String key = switch (event) {
                    case IpObservationEvent ignored -> "ipObservations";
                    case TradeEvent ignored -> "trades";
                    case DungeonClearEvent ignored -> "dungeonClears";
                    case BossClearEvent ignored -> "bossClears";
                    case MobDamageSummaryEvent ignored -> "mobDamageSummaries";
                    case MobPlayerDeathEvent ignored -> "mobPlayerDeaths";
                };
                body.getAsJsonArray(key).add(JSON.toJsonTree(event));
            }
            return body;
        }
    }
}
