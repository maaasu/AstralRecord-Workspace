package dev.astralrecord.dev2.core;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.core.ChallengeJournal.Event;
import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.challenge.ChallengeLoot.Reward;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.timer.TaskSchedule;

/** 討伐・踏破を先にジャーナルへ固定し、同じアカウントの接続で保存する。 */
final class ChallengeProgress {
    private record Connection(Session session, UUID account) {}
    private static final class Drain {
        boolean requested;
        final HashSet<UUID> deferred = new HashSet<>();
        final HashSet<UUID> notified = new HashSet<>();
    }

    private static final Gson GSON = new Gson();
    private final PlayerSessions sessions;
    private final InventoryActions inventory;
    private final ChallengeJournal journal;
    private final ExecutorService writes = Executors.newSingleThreadExecutor(Thread.ofVirtual().factory());
    private final Map<UUID, Consumer<Event>> fieldPresentation = new ConcurrentHashMap<>();
    private final Set<UUID> unwritten = ConcurrentHashMap.newKeySet();
    private final Map<Connection, Drain> active = new HashMap<>();

    ChallengeProgress(Path root, PlayerSessions sessions, InventoryActions inventory) {
        this.sessions = sessions;
        this.inventory = inventory;
        journal = new ChallengeJournal(root);
    }

    void recordDefeat(Player player, UUID spawnId, String mobId, String category, long exp) {
        recordDefeat(player, spawnId, mobId, category, exp, List.of(), 0);
    }

    /** 通常 Mob の討伐報酬もこの入口でジャーナルへ固定し、バッグ満杯時には分割して受領する。 */
    void recordDefeat(Player player, UUID spawnId, String mobId, String category, long exp,
                      List<Reward> drops, long gold) {
        recordDefeat(player, spawnId, mobId, category, exp, drops, gold, null);
    }

    void recordDefeat(Player player, UUID spawnId, String mobId, String category, long exp,
                      List<Reward> drops, long gold, Consumer<Event> presentation) {
        recordDefeat(player, spawnId, mobId, category, exp, drops, gold, presentation, false);
    }

    void recordDefeat(Player player, UUID spawnId, String mobId, String category, long exp,
                      List<Reward> drops, long gold, Consumer<Event> presentation, boolean morgrasScripture) {
        if (category == null) return;
        String normalized = category.strip().toUpperCase(Locale.ROOT);
        if (!normalized.equals("ENEMY") && !normalized.equals("BOSS")) return;
        if (morgrasScripture && !MorgrasScriptureDrop.isEligibleDefeat(mobId, normalized)) return;
        record(player, spawnId, mobId, normalized, Math.max(0, exp), drops, Math.max(0, gold), presentation, morgrasScripture);
    }

    void recordDungeonClear(Player player, UUID runId, String dungeonId) {
        record(player, runId, dungeonId, null, 0, List.of(), 0, null, false);
    }

    void resume(Player player) {
        var session = sessions.get(player);
        var character = session == null ? null : session.character;
        if (character == null) return;
        var connection = new Connection(session, character.accountId());
        if (eligible(player, connection)) wake(player, connection);
    }

    private void record(Player player, UUID eventId, String subject, String category, long experience,
                        List<Reward> drops, long gold, Consumer<Event> presentation, boolean morgrasScripture) {
        if (eventId == null || subject == null || subject.isBlank() || subject.length() > 100) return;
        var session = sessions.get(player);
        var character = session == null ? null : session.character;
        if (character == null) return;
        var connection = new Connection(session, character.accountId());
        if (!eligible(player, connection)) return;
        String kind = category == null ? "dungeon" : "mob";
        UUID operation = id("astralrecord:challenge:v1:" + connection.account() + ":" + kind + ":" + eventId);
        var event = new Event(operation, player.getUuid(), connection.account(), System.currentTimeMillis(),
                subject.strip(), category, experience, drops, gold);
        // 再接続や遅い回復処理で、以前の討伐地点にプレートを出さない。
        if (presentation != null && fieldPresentation.putIfAbsent(operation, presentation) == null)
            MinecraftServer.getSchedulerManager().buildTask(() -> fieldPresentation.remove(operation, presentation))
                    .delay(TaskSchedule.seconds(8)).schedule();
        enqueue(player, event);
        if (morgrasScripture) enqueue(player, MorgrasScriptureDrop.journal(event));
    }

    private void enqueue(Player player, Event event) {
        synchronized (writes) {
            if (writes.isShutdown()) return;
            unwritten.add(event.operation());
            writes.execute(() -> persist(player, event));
        }
    }

    private void persist(Player player, Event event) {
        try {
            journal.append(event);
        } catch (IOException failure) {
            System.err.println("挑戦の保留記録を書き込めません　" + event.operation());
            MinecraftServer.getSchedulerManager().buildTask(() -> enqueue(player, event))
                    .delay(TaskSchedule.seconds(5)).schedule();
            return;
        }
        unwritten.remove(event.operation());
        var connected = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(event.owner());
        resume(connected == null ? player : connected);
    }

    private void wake(Player player, Connection connection) {
        Drain drain;
        synchronized (active) {
            drain = active.get(connection);
            if (drain != null) {
                drain.requested = true;
                return;
            }
            drain = new Drain();
            active.put(connection, drain);
        }
        submit(player, connection, drain);
    }

    private void submit(Player player, Connection connection, Drain drain) {
        if (!eligible(player, connection)) {
            finish(player, connection, drain, false);
            return;
        }
        if (!sessions.submit(connection.session(), () -> saveNext(player, connection, drain)))
            retry(player, connection, drain);
    }

    private void saveNext(Player player, Connection connection, Drain drain) {
        if (!eligible(player, connection)) {
            finish(player, connection, drain, false);
            return;
        }
        try {
            var pending = journal.scanPending(player.getUuid(), connection.account());
            var events = pending.events();
            if (events.isEmpty()) {
                if (pending.retryRead()) retry(player, connection, drain);
                else finish(player, connection, drain, false);
                return;
            }
            Event event = events.stream().filter(candidate -> !drain.deferred.contains(candidate.operation()))
                    .findFirst().orElse(null);
            if (event == null) {
                drain.deferred.clear();
                retry(player, connection, drain);
                return;
            }
            if (event.morgrasScripture()) {
                try {
                    inventory.saveMorgrasScripture(player, connection.session(), event.account(), event.operation());
                    journal.acknowledge(event);
                } catch (IOException | RuntimeException unavailable) {
                    // Keep the fixed roll, but do not let a missing master or delayed receipt block other rewards.
                    drain.deferred.add(event.operation());
                }
                if (events.size() > 1 || !drain.deferred.isEmpty()) submit(player, connection, drain);
                else if (pending.retryRead()) retry(player, connection, drain);
                else finish(player, connection, drain, false);
                return;
            }
            var outcome = ChallengeSettlement.settle(journal, event, new ChallengeSettlement.Rewards() {
                @Override public void full(Event e) throws IOException {
                    inventory.saveAdventureReward(player, connection.session(), e.account(), e.operation(),
                            adventure(e), e.category(), e.experience(), e.drops(), e.gold());
                }

                @Override public void progress(Event part) throws IOException {
                    inventory.saveAdventureReward(player, connection.session(), part.account(), part.operation(),
                            adventure(part), part.category(), part.experience(), List.of(), part.gold());
                }

                @Override public void items(Event part) throws IOException {
                    inventory.saveAdventureItems(player, connection.session(), part.account(), part.operation(),
                            part.category(), part.drops());
                }
            });
            if (outcome != ChallengeSettlement.Outcome.SETTLED) {
                if (drain.notified.add(event.operation())) inventory.notifyAdventureSpace(player, connection.session(), event.account());
                drain.deferred.add(event.operation());
                submit(player, connection, drain);
                return;
            }
            var presentation = fieldPresentation.remove(event.operation());
            if (presentation != null) sessions.onTick(player, connection.session(), () -> {
                if (eligible(player, connection)) presentation.accept(event);
            });
            if (events.size() > 1) submit(player, connection, drain);
            else if (pending.retryRead()) retry(player, connection, drain);
            else finish(player, connection, drain, false);
        } catch (IOException | RuntimeException unavailable) {
            retry(player, connection, drain);
        }
    }

    private void retry(Player player, Connection connection, Drain drain) {
        MinecraftServer.getSchedulerManager().buildTask(() -> submit(player, connection, drain))
                .delay(TaskSchedule.seconds(5)).schedule();
    }

    private void finish(Player player, Connection connection, Drain drain, boolean more) {
        boolean again;
        synchronized (active) {
            active.remove(connection, drain);
            again = more || drain.requested;
        }
        if (again && eligible(player, connection)) wake(player, connection);
    }

    private boolean eligible(Player player, Connection connection) {
        Session session = connection.session();
        var character = session.character;
        return sessions.isCurrent(player, session) && player.isOnline() && !session.joining
                && !session.reloading && !session.transferring
                && character != null && character.gameplay() && connection.account().equals(character.accountId());
    }

    boolean flushJournalWrites() {
        Future<?> flushed;
        synchronized (writes) {
            if (writes.isShutdown()) return writes.isTerminated() && unwritten.isEmpty();
            flushed = writes.submit(() -> {});
        }
        try {
            flushed.get(5, TimeUnit.SECONDS);
            return unwritten.isEmpty();
        } catch (TimeoutException | ExecutionException unfinished) {
            System.err.println("挑戦の保留記録の書き込みが終了していません");
            return false;
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    void closeJournalWrites() {
        synchronized (writes) {
            writes.shutdown();
        }
        try {
            if (!writes.awaitTermination(5, TimeUnit.SECONDS))
                System.err.println("挑戦の保留記録の書き込みが終了していません");
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
    }

    private static UUID id(String source) {
        return UUID.nameUUIDFromBytes(source.getBytes(StandardCharsets.UTF_8));
    }

    static JsonObject adventure(Event event) {
        // 受領の照合には、抽選時に固定した報酬と経験値も含める。
        String kind = event.category() == null ? "dungeon" : "mob";
        var fingerprint = new JsonObject();
        fingerprint.addProperty("operation", event.operation().toString());
        fingerprint.addProperty("subject", event.subject());
        fingerprint.addProperty("category", event.category());
        fingerprint.addProperty("experience", event.experience());
        fingerprint.add("drops", GSON.toJsonTree(event.drops()));
        fingerprint.addProperty("gold", event.gold());
        var adventures = new JsonObject();
        adventures.addProperty("accountId", event.account().toString());
        adventures.addProperty("clientRevision", id(fingerprint.toString()).getMostSignificantBits() & Long.MAX_VALUE);
        var delta = new JsonObject();
        JsonArray mobs = new JsonArray();
        JsonArray dungeons = new JsonArray();
        delta.addProperty("delta", 1);
        if (kind.equals("dungeon")) {
            delta.addProperty("dungeonId", event.subject());
            dungeons.add(delta);
        } else {
            delta.addProperty("mobId", event.subject());
            delta.addProperty("mobCategory", event.category());
            mobs.add(delta);
        }
        adventures.add("mobDefeatDeltas", mobs);
        adventures.add("dungeonClearDeltas", dungeons);
        return adventures;
    }
}
