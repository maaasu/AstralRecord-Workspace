package dev.astralrecord.dev2.feature.challenge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import static dev.astralrecord.dev2.feature.challenge.ChallengeMasterValues.*;
import static dev.astralrecord.dev2.feature.challenge.ChallengeRuns.Outcome;

public final class DefenseChallenges implements AutoCloseable {
    public interface Hooks {
        UUID account(Player player);
        CombatDefense defense(Player player);
        void message(Player player, String key, Object... args);
    }

    private static final System.Logger LOG = System.getLogger(DefenseChallenges.class.getName());
    private static final int MAX_PLAYERS = 30;
    private static final long SECOND = 1_000_000_000L;
    private static final int DEATH_LIMIT = 3;
    private static final int REVIVE_SECONDS = 15;
    private static final long AFK_NANOS = 300 * SECOND;
    private static final String MESSAGE = "challenge.defense.";
    private final UUID instanceId = UUID.randomUUID();
    private final AstralApi api;
    private final ChallengeRuns runs;
    private final Supplier<ChallengeCatalog> catalog;
    private final Hooks hooks;
    private final Map<UUID, Member> waiting = new LinkedHashMap<>();
    private final Set<UUID> handled = new HashSet<>();
    private final String apiPath;
    private final String runtimeKey;
    private final DefenseJournal journal;
    private Task timer;
    private Session session;
    private Thread connection;
    private long generation;
    private long lastPoll;
    private long lastLog;
    private int ticks;
    private boolean ready;
    private boolean closed;
    private boolean healthy = true;

    public DefenseChallenges(Path root, AstralApi api, ChallengeRuns runs, Supplier<ChallengeCatalog> catalog, Hooks hooks) {
        this.api = api;
        this.runs = runs;
        this.catalog = catalog;
        this.hooks = hooks;
        Path file = root.resolve("config/defense-runtime.json");
        String key = null;
        String path = null;
        DefenseJournal store = null;
        if (Files.exists(file)) {
            try {
                var settings = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                String serverId = ref(settings.get("server_id"), "server");
                store = new DefenseJournal(root.resolve("data/defense-runtime-state.json"), serverId);
                key = text(settings, "runtime_key");
                path = "defense/runtime/" + serverId;
            } catch (IOException | RuntimeException invalid) {
                log("防衛戦ランタイム設定を読み込めません", invalid);
            }
        }
        this.runtimeKey = key;
        this.apiPath = path;
        this.journal = store;
        this.timer = scheduleTimer();
    }

    private Task scheduleTimer() {
        return apiPath == null ? null : MinecraftServer.getSchedulerManager().buildTask(this::tick)
                .delay(TaskSchedule.tick(1)).repeat(TaskSchedule.tick(1)).schedule();
    }

    public synchronized boolean waiting(Player player) {
        return waiting.containsKey(player.getUuid()) || session != null && !session.launched
                && session.members.containsKey(player.getUuid());
    }

    public synchronized void join(Player player) {
        if (closed || !healthy || !ready || session != null && session.launched) {
            tell(player, "unavailable");
            return;
        }
        UUID account = hooks.account(player);
        if (account == null || !player.isOnline() || player.isDead() || player.getGameMode() == GameMode.SPECTATOR) {
            tell(player, "unavailable");
            return;
        }
        if (runs.find(player).isPresent() || waiting.values().stream()
                .anyMatch(member -> member.account.equals(account) && member.player != player)) {
            tell(player, "conflict");
            return;
        }
        if (waiting.containsKey(player.getUuid())) return;
        if (waiting.size() >= MAX_PLAYERS) {
            tell(player, "full");
            return;
        }
        waiting.put(player.getUuid(), new Member(player, account, System.nanoTime()));
        tell(player, "joined");
    }

    public synchronized void leave(Player player) {
        waiting.remove(player.getUuid());
        Member member = session == null ? null : session.members.get(player.getUuid());
        if (member != null) {
            member.eliminated = true;
            if (session.bar != null) player.hideBossBar(session.bar);
            if (session.run != null && runs.find(player).orElse(null) == session.run) runs.leave(player);
        }
        tell(player, "left");
    }

    public synchronized void status(Player player) {
        tell(player, "status", session == null ? 0 : session.level, count(), session == null ? 0 : session.initialCount);
    }

    public synchronized void disconnected(Player player) {
        waiting.remove(player.getUuid());
        if (session == null) return;
        Member member = session.members.get(player.getUuid());
        if (member == null || member.player != player) return;
        member.disconnectedAt = System.nanoTime();
        if (session.bar != null) player.hideBossBar(session.bar);
    }

    public synchronized void moved(Player player, Pos position) {
        if (session == null || !session.launched || position.distanceSquared(player.getPosition()) == 0
                && position.yaw() == player.getPosition().yaw() && position.pitch() == player.getPosition().pitch()) return;
        Member member = session.members.get(player.getUuid());
        if (member != null && member.player == player) member.lastActivity = System.nanoTime();
    }

    public synchronized boolean death(Player player) {
        Member member = session == null ? null : session.members.get(player.getUuid());
        if (member == null || member.player != player || session.began == 0 || !active(session, member)) return false;
        if (member.eliminateAt != 0 || protectedFromDamage(player)) return true;
        if (!runs.death(player)) return false;
        long reviveAt = System.nanoTime() + REVIVE_SECONDS * SECOND;
        if (++member.deaths >= DEATH_LIMIT) member.eliminateAt = reviveAt;
        else member.protectedUntil = reviveAt + session.settings.reviveProtection() * SECOND;
        tell(player, "death", member.deaths, DEATH_LIMIT, REVIVE_SECONDS);
        return true;
    }

    public synchronized boolean skillRevivePending(Player player) {
        return skillReviveMember(player) != null && runs.skillRevivePending(player);
    }

    public synchronized boolean reviveWithSkill(Player player, Pos position) {
        Member member = skillReviveMember(player);
        if (member == null) return false;
        Session current = session;
        if (!runs.reviveWithSkill(player, position)) return false;
        member.skillRevived(System.nanoTime() + current.settings.reviveProtection() * SECOND);
        return true;
    }

    private Member skillReviveMember(Player player) {
        Session current = session;
        if (current == null || current.began == 0 || current.run == null
                || runs.find(player).orElse(null) != current.run) return null;
        Member member = current.members.get(player.getUuid());
        return member != null && member.player == player && member.account.equals(hooks.account(player))
                && member.disconnectedAt == 0 && member.skillReviveAllowed(System.nanoTime()) ? member : null;
    }

    public synchronized boolean protectedFromDamage(Player player) {
        Member member = session == null ? null : session.members.get(player.getUuid());
        return member != null && member.player == player && !member.eliminated
                && member.protectedUntil != 0 && System.nanoTime() < member.protectedUntil;
    }

    public synchronized void started(ChallengeRuns.Run run) {
        if (!matches(run)) return;
        Session current = session;
        current.run = run;
        current.core = CombatMob.defenseCore(current.settings.core(), Component.text("防衛核"),
                current.settings.health(), current.settings.defense());
        var core = current.core;
        core.setInstance(run.instance(), current.settings.core()).whenComplete((v, error) -> onTick(() -> coreReady(current, error)));
    }

    private synchronized void coreReady(Session current, Throwable failure) {
        if (current != session || current.run.state() != ChallengeRuns.State.RUNNING) {
            current.core.remove();
            return;
        }
        if (failure != null || !current.core.isActive()) {
            terminate("CORE_SPAWN_FAILED", Outcome.FAILED);
            return;
        }
        current.members.values().removeIf(member -> current.run.members().stream().noneMatch(p -> p == member.player));
        if (current.members.isEmpty()) {
            terminate("NO_PARTICIPANTS", Outcome.ABANDONED);
            return;
        }
        current.initialCount = current.members.size();
        long now = System.nanoTime();
        current.began = now;
        current.sampledSecond = 0;
        current.bar = BossBar.bossBar(coreBarText(current.level, current.core), (float) current.core.healthRatio(),
                BossBar.Color.PURPLE, BossBar.Overlay.PROGRESS);
        for (Member member : current.members.values()) {
            member.lastActivity = now;
            member.player.showBossBar(current.bar);
            tell(member.player, "started");
        }
        current.pending = current.settings.waveSize(current.initialCount, 0);
        current.nextWave = current.settings.interval();
        updateJournal(List.of(report(current, "STARTED", null)), current.interruption);
    }

    public synchronized void resolved(ChallengeRuns.Run run, Outcome outcome) {
        if (!matches(run)) return;
        finishSession(session, outcome);
    }

    private void finishSession(Session ended, Outcome outcome) {
        session = null;
        String reason = ended.reason != null ? ended.reason : switch (outcome) {
            case ABANDONED -> "NO_PARTICIPANTS";
            case STOPPED -> "SERVER_STOPPED";
            case DEFEAT -> "CORE_DESTROYED";
            case TIMEOUT -> "TIME_LIMIT";
            case VICTORY -> "COMPLETED";
            case FAILED -> "RUNTIME_ERROR";
        };
        boolean normal = outcome == Outcome.DEFEAT || outcome == Outcome.VICTORY || outcome == Outcome.TIMEOUT;
        updateJournal(List.of(report(ended, normal ? "ENDED" : "ABORTED", reason)), null);
        cleanup(ended);
    }

    private void cleanup(Session ended) {
        if (ended.core != null) ended.core.remove();
        ended.enemies.forEach(CombatMob::remove);
        for (Member member : ended.members.values()) {
            if (!member.player.isOnline()) continue;
            if (ended.bar != null) member.player.hideBossBar(ended.bar);
            if (!member.eliminated) tell(member.player, "ended", ended.level);
        }
    }

    private synchronized void tick() {
        if (closed || !healthy) return;
        try {
            long now = System.nanoTime();
            if (++ticks % 100 == 1) poll();
            if (lastPoll != 0 && now - lastPoll > 60 * SECOND) ready = false;
            Session current = session;
            if (current == null) return;
            if (now - lastPoll > Math.max(60, current.settings.reconnectGrace()) * SECOND) {
                ready = false;
                terminate("API_UNAVAILABLE", Outcome.FAILED);
                return;
            }
            if (!current.launched) {
                if (current.scheduled == null || !Instant.now().isBefore(current.scheduled)) launch(current);
                return;
            }
            if (current.began != 0) update(current, now);
        } catch (RuntimeException invalid) {
            log("防衛戦の進行に失敗しました", invalid);
            terminate("RUNTIME_ERROR", Outcome.FAILED);
        }
    }

    private void launch(Session current) {
        current.launched = true;
        for (Member member : waiting.values()) {
            Player player = member.player;
            if (player.isOnline() && !player.isDead() && player.getGameMode() != GameMode.SPECTATOR
                    && member.account.equals(hooks.account(player)) && runs.find(player).isEmpty()) {
                current.members.put(player.getUuid(), member);
            }
        }
        waiting.clear();
        List<Player> players = current.members.values().stream().map(member -> member.player).toList();
        if (players.isEmpty()) {
            terminate("NO_PARTICIPANTS", Outcome.ABANDONED);
            return;
        }
        var definition = new ChallengeCatalog.Definition(ChallengeType.DEFENSE, current.id.toString(), "防衛戦",
                new ChallengeCatalog.Entrance("", Pos.ZERO, 0), current.settings.world(), current.settings.entry(),
                current.settings.core(), 1, MAX_PLAYERS, 0, 0, REVIVE_SECONDS, 0, runSettings(current.settings));
        runs.start(definition, current.id, players, players.getFirst()).whenComplete((run, failure) -> {
            if (failure != null) onTick(() -> {
                synchronized (this) {
                    if (session == current) terminate("DEFENSE_WORLD_OR_ENTRY_INVALID", Outcome.FAILED);
                }
            });
        });
        current.run = runs.active().stream().filter(run -> run.id().equals(current.id)).findFirst().orElse(null);
    }

    private void update(Session current, long now) {
        if (current.core.isRemoved() || current.core.isDead() || current.core.getHealth() <= 0) {
            terminate("CORE_DESTROYED", Outcome.DEFEAT);
            return;
        }
        current.enemies.removeIf(mob -> mob.isRemoved() || mob.isDead());
        spawn(current);
        long seconds = (now - current.began) / SECOND;
        if (seconds == current.sampledSecond) return;
        current.sampledSecond = seconds;
        current.level = DefenseSettings.level(seconds);
        var online = current.run.members();
        for (Member member : current.members.values()) {
            if (member.disconnectedAt != 0) reconnect(current, member, online, now);
            if (member.eliminateAt != 0 && now - member.eliminateAt >= 0 && !member.eliminated) {
                member.eliminated = true;
                if (member.player.isOnline() && runs.find(member.player).orElse(null) == current.run) {
                    member.player.hideBossBar(current.bar);
                    tell(member.player, "eliminated");
                    runs.leave(member.player);
                    if (session != current) return;
                }
            }
            if (active(current, member) && !afk(member, now)) member.activeSeconds++;
        }
        if (seconds >= current.nextWave) {
            current.pending = current.settings.waveSize(current.initialCount, current.enemies.size());
            current.waveLevel = current.level;
            current.nextWave = seconds + current.settings.interval();
        }
        current.bar.name(coreBarText(current.level, current.core));
        current.bar.progress((float) current.core.healthRatio());
        advanceRewards(current, now);
    }

    /** Paperと同じ戦闘尺度のHPを表示し、内部のMinestom用HP縮尺は使わない。 */
    static Component coreBarText(int level, CombatMob core) {
        return Component.text("防衛Lv" + level + " | 防衛核 "
                + (long) Math.ceil(core.currentHealth()) + " / " + (long) Math.ceil(core.maximumHealth()));
    }

    private static JsonObject runSettings(DefenseSettings settings) {
        var raw = new JsonObject();
        raw.addProperty("reconnectGraceSeconds", settings.reconnectGrace());
        return raw;
    }

    private void reconnect(Session current, Member member, List<Player> online, long now) {
        if (member.eliminated) return;
        Player returned = online.stream().filter(player -> player.getUuid().equals(member.player.getUuid())
                && player.isOnline() && player.getInstance() == current.run.instance()
                && member.account.equals(hooks.account(player))).findFirst().orElse(null);
        if (returned != null) {
            member.player = returned;
            member.disconnectedAt = 0;
            member.lastActivity = now;
            returned.showBossBar(current.bar);
            tell(returned, "rejoined");
        } else if (now - member.disconnectedAt > current.settings.reconnectGrace() * SECOND) {
            member.eliminated = true;
        }
    }

    private void spawn(Session current) {
        var random = ThreadLocalRandom.current();
        for (int i = 0; i < current.settings.maxTick() && current.pending > 0
                && current.enemies.size() < current.settings.maxAlive(); i++) {
            current.pending--;
            List<Candidate> candidates = closest(current.candidates, current.waveLevel);
            Candidate candidate = candidates.get(random.nextInt(candidates.size()));
            Pos point = current.settings.spawns().get(random.nextInt(current.settings.spawns().size()));
            double hp = current.settings.multiplier(current.initialCount, current.waveLevel, current.maximumMobLevel,
                    current.settings.healthScale(), current.settings.lateHealthScale());
            double damage = current.settings.multiplier(current.initialCount, current.waveLevel, current.maximumMobLevel,
                    current.settings.damageScale(), current.settings.lateDamageScale());
            CombatMob enemy = CombatMob.challenge(candidate.raw(), candidate.level(), point,
                    player -> combatEligible(current, player), hooks::defense, () -> current.core, hp, damage,
                    current.settings.retaliationSeconds(), current.settings.retaliationRange());
            current.enemies.add(enemy);
            enemy.setInstance(current.run.instance(), point).whenComplete((ignored, error) -> onTick(() -> {
                synchronized (this) {
                    if (session != current) enemy.remove();
                    else if (error != null) terminate("ENEMY_SPAWN_FAILED", Outcome.FAILED);
                }
            }));
        }
    }

    private synchronized boolean combatEligible(Session current, Player player) {
        Member member = current.members.get(player.getUuid());
        return session == current && member != null && member.player == player && active(current, member);
    }

    private static boolean active(Session current, Member member) {
        Player player = member.player;
        return !member.eliminated && member.disconnectedAt == 0 && player.isOnline() && !player.isDead()
                && player.getInstance() == current.run.instance() && player.getGameMode() != GameMode.SPECTATOR;
    }

    private static boolean afk(Member member, long now) {
        return !member.player.isOnline() || member.disconnectedAt != 0 || now - member.lastActivity >= AFK_NANOS;
    }

    private void advanceRewards(Session current, long now) {
        int milestone = current.level / current.settings.rewardInterval() * current.settings.rewardInterval();
        boolean newMilestone = milestone > current.rewardedLevel;
        boolean heartbeat = current.sampledSecond % 5 == 0 && !journal.pendingHeartbeat(current.id);
        if (!newMilestone && !heartbeat) return;
        var deliveries = new ArrayList<DefenseJournal.Delivery>();
        if (heartbeat || newMilestone && milestone >= current.settings.firstRewardLevel()) {
            deliveries.add(report(current, "HEARTBEAT", null));
        }
        if (newMilestone && milestone >= current.settings.firstRewardLevel()) {
            JsonArray rewards = new JsonArray();
            for (Member member : current.members.values()) {
                if (!active(current, member) || afk(member, now) || member.activeSeconds < current.settings.minimumActiveSeconds()) {
                    continue;
                }
                JsonObject reward = memberData(member, now);
                reward.remove("eliminated");
                reward.addProperty("requiredDefenseLevel", milestone);
                rewards.add(reward);
            }
            if (!rewards.isEmpty()) {
                JsonObject body = common();
                body.add("rewards", rewards);
                deliveries.add(new DefenseJournal.Delivery(current.id, "rewards", body));
            }
        }
        if (deliveries.isEmpty() || updateJournal(deliveries, current.interruption)) current.rewardedLevel = milestone;
    }

    private void poll() {
        if (connection != null) return;
        long issued = generation;
        List<DefenseJournal.Delivery> batch = journal.batch();
        JsonObject registration = common();
        registration.addProperty("status", !ready || session != null && session.began != 0 ? "CLOSED"
                : session != null && session.launched ? "PREPARING" : "OPEN");
        registration.addProperty("registeredCount", count());
        connection = Thread.startVirtualThread(() -> {
            JsonObject response = null;
            List<DefenseJournal.Delivery> delivered = new ArrayList<>();
            IOException failure = null;
            try {
                response = api.defenseRequest("GET", apiPath + "?instanceId=" + instanceId, runtimeKey, null);
                for (DefenseJournal.Delivery delivery : batch) {
                    api.defenseRequest("POST", apiPath + "/runs/" + delivery.runId() + "/" + delivery.action(),
                            runtimeKey, delivery.body());
                    delivered.add(delivery);
                }
                api.defenseRequest("POST", apiPath + "/registration", runtimeKey, registration);
            } catch (IOException error) {
                failure = error;
            }
            JsonObject result = response;
            IOException error = failure;
            onTick(() -> received(result, delivered, error, issued));
        });
    }

    private synchronized void received(JsonObject response, List<DefenseJournal.Delivery> delivered, IOException error,
                                       long issued) {
        connection = null;
        if (!healthy) return;
        try {
            journal.acknowledge(delivered);
            if (closed || issued != generation) return;
            if (response != null) receive(response);
            if (error != null) log("防衛戦APIとの通信に失敗しました", error);
        } catch (IOException failure) {
            storageFailure(failure);
        } catch (RuntimeException invalid) {
            ready = false;
            log("防衛戦APIの応答を処理できません", invalid);
        }
    }

    private void receive(JsonObject response) {
        lastPoll = System.nanoTime();
        ready = value(response, "missingSettings") != null && array(response, "missingSettings").isEmpty();
        JsonObject pending = value(response, "pendingRun") instanceof JsonObject run ? run : null;
        JsonObject active = value(response, "activeRun") instanceof JsonObject run ? run : null;
        JsonObject directive = active == null ? pending : active;
        if (session != null) {
            if (directive == null || !session.id.toString().equals(text(directive, "runId"))
                    || "STOP_REQUESTED".equals(text(directive, "status"))) {
                terminate("MANAGEMENT_STOP", Outcome.STOPPED);
            }
            return;
        }
        if (pending == null || !"PENDING".equals(text(pending, "status"))) return;
        UUID id = UUID.fromString(text(pending, "runId"));
        if (!handled.add(id)) return;
        try {
            DefenseSettings settings = DefenseSettings.read(object(pending, "configuration"));
            List<Candidate> candidates = candidates(catalog.get());
            if (candidates.isEmpty()) {
                abortPending(id, "NO_ELIGIBLE_MOBS");
                return;
            }
            Instant scheduled = value(pending, "scheduledAtUtc") == null ? null : scheduledAt(text(pending, "scheduledAtUtc"));
            Session next = new Session(id, settings, candidates, scheduled);
            next.interruption = report(next, "ABORTED", "SERVER_RESTARTED");
            if (updateJournal(List.of(), next.interruption)) session = next;
        } catch (RuntimeException invalid) {
            log("防衛戦の開催設定が不正です", invalid);
            abortPending(id, "CONFIGURATION_OR_WORLD_INVALID");
        }
    }

    /** 共有DBでUTCとして保存した DateTime は、APIでオフセットなしの場合がある。 */
    static Instant scheduledAt(String utc) {
        try {
            return Instant.parse(utc);
        } catch (DateTimeParseException missingOffset) {
            return LocalDateTime.parse(utc).toInstant(ZoneOffset.UTC);
        }
    }

    private void terminate(String reason, Outcome outcome) {
        Session current = session;
        if (current == null) return;
        current.reason = reason;
        finishSession(current, outcome);
        if (current.run != null) runs.finish(current.run, outcome);
    }

    private void abortPending(UUID id, String reason) {
        JsonObject body = common();
        body.addProperty("event", "ABORTED");
        body.addProperty("reason", reason);
        updateJournal(List.of(new DefenseJournal.Delivery(id, "report", body)), null);
    }

    private DefenseJournal.Delivery report(Session value, String event, String reason) {
        JsonObject body = common();
        body.addProperty("event", event);
        if (reason != null) body.addProperty("reason", reason);
        body.addProperty("defenseLevel", value.level);
        JsonArray participants = new JsonArray();
        long now = System.nanoTime();
        value.members.values().forEach(member -> participants.add(memberData(member, now)));
        body.add("participants", participants);
        return new DefenseJournal.Delivery(value.id, "report", body);
    }

    private JsonObject common() {
        JsonObject value = new JsonObject();
        value.addProperty("instanceId", instanceId.toString());
        value.addProperty("operationId", UUID.randomUUID().toString());
        return value;
    }

    private static JsonObject memberData(Member member, long now) {
        JsonObject value = new JsonObject();
        value.addProperty("userUuid", member.player.getUuid().toString());
        value.addProperty("accountId", member.account.toString());
        value.addProperty("activeSeconds", member.activeSeconds);
        value.addProperty("eliminated", member.eliminated);
        value.addProperty("isAfk", afk(member, now));
        return value;
    }

    private boolean updateJournal(List<DefenseJournal.Delivery> deliveries, DefenseJournal.Delivery interrupted) {
        try {
            journal.update(deliveries, interrupted);
            return true;
        } catch (IOException failure) {
            storageFailure(failure);
            return false;
        }
    }

    private void storageFailure(IOException failure) {
        LOG.log(System.Logger.Level.ERROR, "防衛戦の保存に失敗しました", failure);
        if (!healthy) return;
        healthy = false;
        ready = false;
        Session current = session;
        session = null;
        if (current != null) {
            if (current.run != null) runs.finish(current.run, Outcome.FAILED);
            cleanup(current);
        }
        waiting.clear();
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        terminate("SERVER_STOPPED", Outcome.STOPPED);
        generation++;
        closed = true;
        waiting.clear();
        if (timer != null) timer.cancel();
        if (connection != null) connection.interrupt();
    }

    public synchronized void reopen() {
        if (!closed) return;
        closed = false;
        ready = false;
        lastPoll = 0;
        timer = scheduleTimer();
    }

    private boolean matches(ChallengeRuns.Run run) {
        return session != null && run.definition().type() == ChallengeType.DEFENSE && run.id().equals(session.id);
    }

    private int count() {
        return waiting.size() + (session == null ? 0 : (int) session.members.values().stream()
                .filter(member -> !member.eliminated).count());
    }

    private void tell(Player player, String key, Object... values) {
        hooks.message(player, MESSAGE + key, values);
    }

    private static void onTick(Runnable action) {
        MinecraftServer.getSchedulerManager().scheduleNextTick(action);
    }

    private void log(String message, Throwable error) {
        long now = System.nanoTime();
        if (lastLog == 0 || now - lastLog >= 60 * SECOND) {
            lastLog = now;
            LOG.log(System.Logger.Level.WARNING, message, error);
        }
    }

    static List<Candidate> candidates(ChallengeCatalog catalog) {
        List<Candidate> result = new ArrayList<>();
        for (JsonObject mob : catalog.defenseMobs()) {
            JsonObject ai = object(mob, "ai");
            var profiles = array(mob, "levels");
            if (profiles.isEmpty() && hasCombat(ai, new JsonObject())) {
                result.add(new Candidate(mob, Math.max(1, integer(mob, "level", 1))));
            }
            for (JsonElement element : profiles) {
                JsonObject profile = element.getAsJsonObject();
                int level = integer(profile, "level", 0);
                if (level > 0 && hasCombat(ai, object(profile, "ai"))) result.add(new Candidate(mob, level));
            }
        }
        return List.copyOf(result);
    }

    private static boolean hasCombat(JsonObject base, JsonObject leveled) {
        JsonObject combat = value(leveled, "combat") == null ? object(base, "combat") : object(leveled, "combat");
        return value(combat, "normalAttack") instanceof JsonObject
                && (value(leveled, "targeting") instanceof JsonObject || value(base, "targeting") instanceof JsonObject);
    }

    static List<Candidate> closest(List<Candidate> candidates, int level) {
        long distance = candidates.stream().mapToLong(candidate -> Math.abs((long) candidate.level() - level)).min().orElseThrow();
        return candidates.stream().filter(candidate -> Math.abs((long) candidate.level() - level) == distance).toList();
    }

    record Candidate(JsonObject raw, int level) {}

    static final class Member {
        Player player;
        final UUID account;
        long lastActivity;
        long disconnectedAt;
        int activeSeconds;
        int deaths;
        long protectedUntil;
        long eliminateAt;
        boolean eliminated;

        Member(Player player, UUID account, long now) {
            this.player = player;
            this.account = account;
            this.lastActivity = now;
        }

        boolean skillReviveAllowed(long now) {
            return deaths > 0 && !eliminated && (eliminateAt == 0 || now - eliminateAt < 0);
        }

        /** 共有の蘇生が成立した場合だけ、今回の死亡と脱落予約を取り消す。 */
        void skillRevived(long protectionEnd) {
            deaths--;
            eliminateAt = 0;
            protectedUntil = protectionEnd;
        }
    }

    private static final class Session {
        final UUID id;
        final DefenseSettings settings;
        final List<Candidate> candidates;
        final Instant scheduled;
        final int maximumMobLevel;
        final Map<UUID, Member> members = new LinkedHashMap<>();
        final Set<CombatMob> enemies = new HashSet<>();
        ChallengeRuns.Run run;
        DefenseJournal.Delivery interruption;
        CombatMob core;
        BossBar bar;
        String reason;
        boolean launched;
        long began;
        long sampledSecond;
        long nextWave;
        int initialCount;
        int level = 1;
        int waveLevel = 1;
        int rewardedLevel;
        int pending;

        Session(UUID id, DefenseSettings settings, List<Candidate> candidates, Instant scheduled) {
            this.id = id;
            this.settings = settings;
            this.candidates = candidates;
            this.scheduled = scheduled;
            this.maximumMobLevel = candidates.stream().max(Comparator.comparingInt(Candidate::level)).orElseThrow().level();
        }
    }
}
