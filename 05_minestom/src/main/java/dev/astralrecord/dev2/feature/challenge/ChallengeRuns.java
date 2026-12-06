package dev.astralrecord.dev2.feature.challenge;

import dev.astralrecord.dev2.feature.mob.DungeonMobProfile;
import dev.astralrecord.dev2.feature.world.Worlds;

import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.*;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BiFunction;
import java.util.function.Consumer;

public final class ChallengeRuns implements AutoCloseable {
    public enum State {
        PREPARING,
        COUNTDOWN,
        RUNNING,
        RESULT,
        CLOSING,
        CLOSED
    }

    public enum Outcome {
        VICTORY,
        TIMEOUT,
        DEFEAT,
        ABANDONED,
        FAILED,
        STOPPED
    }

    public enum Notice { COUNTDOWN_START, DOORS_OPENED, TRANSFER_FAILED }

    public interface Hooks {
        boolean isCurrent(Player player);

        default UUID accountId(Player player) {
            return player.getUuid();
        }

        CompletableFuture<? extends Entity> spawn(
                Instance instance, String mobId, int level, Pos position);

        void resolved(Run run, Outcome outcome, List<Player> eligible);

        default void progressed(Run run, int clearedRooms) {}

        default void countdown(Run run, Player player, int seconds) {}

        default void started(Run run) {}

        default void notice(Player player, Notice notice, int value) {}

        default void entryExcluded(Run run, Player player) {}

        default void closed(Run run) {}

        default void rejoined(Run run, Player player) {}
    }

    private record LiveFoe(Entity entity, int room) {}

    private record Return(Instance instance, Pos position, GameMode mode) {}

    private static final class PendingRevival {
        final Player player;
        final Pos position;
        final GameMode mode;
        int seconds;
        boolean notified;
        boolean reviving;

        PendingRevival(Player player, int seconds) {
            this.player = player;
            this.position = player.getPosition();
            this.mode = player.getGameMode();
            this.seconds = seconds;
        }
    }

    public static final class Run {
        private final UUID id;
        private final ChallengeCatalog.Definition definition;
        private final Player leader;
        private final Map<UUID, Player> members = new LinkedHashMap<>();
        private final Map<UUID, Return> returns = new HashMap<>();
        private final Map<UUID, PendingRevival> revive = new HashMap<>();
        private final Map<UUID, LiveFoe> foes = new HashMap<>();
        private final Set<UUID> transfers = new HashSet<>();
        private final Set<UUID> leaving = new HashSet<>();
        private final Map<UUID, Integer> reconnectSeconds = new HashMap<>();
        private final Set<UUID> gateUsers = new HashSet<>();
        private final Set<UUID> spectators = new HashSet<>();
        private final Set<UUID> spectatorReturns = new HashSet<>();
        private final Map<UUID, UUID> accounts = new HashMap<>();
        private final Map<UUID, Integer> emergencyInvitations = new HashMap<>();
        private final CompletableFuture<Run> ready = new CompletableFuture<>();
        private volatile ChallengeArena arena;
        private volatile State state = State.PREPARING;
        private Outcome outcome;
        private Task timer;
        private int seconds, deaths, pending = 1;
        private final Map<UUID, Integer> currentRooms = new HashMap<>();
        private final Map<UUID, Long> entryProtectionUntil = new HashMap<>();
        private final Set<Integer> launching = new HashSet<>();
        private volatile DungeonProgress progress;
        private boolean emergencyTransferring;
        private long emergencyReadyAt;

        private Run(
                UUID id,
                ChallengeCatalog.Definition definition,
                Player leader,
                List<Player> players) {
            this.id = id;
            this.definition = definition;
            this.leader = leader;
            for (Player p : players) {
                members.put(p.getUuid(), p);
                returns.put(
                        p.getUuid(), new Return(p.getInstance(), p.getPosition(), p.getGameMode()));
            }
        }

        public UUID id() {
            return id;
        }

        public ChallengeCatalog.Definition definition() {
            return definition;
        }

        public Player leader() {
            return leader;
        }

        public synchronized List<Player> members() {
            return List.copyOf(members.values());
        }

        public InstanceContainer instance() {
            return arena == null ? null : arena.instance();
        }

        public State state() {
            return state;
        }

        /** ダンジョンで制圧した部屋数。 */
        public int stage() {
            return progress == null ? 0 : progress.clearedCount();
        }

        public Pos rewardPosition() {
            return arena != null && arena.rooms() != null
                    ? arena.rooms().reward()
                    : definition.playerSpawn();
        }

        public Pos returnPosition() {
            return dungeon() ? arena.rooms().spawn().add(2, 0, 0) : null;
        }

        private Pos spawn() {
            return arena.rooms() == null ? definition.playerSpawn() : arena.rooms().spawn();
        }

        private boolean dungeon() {
            return arena != null && arena.rooms() != null;
        }

        private boolean defense() {
            return definition.type() == ChallengeType.DEFENSE;
        }

    }

    private final Path root;
    private final Worlds worlds;
    private final Hooks hooks;
    private final Map<UUID, Run> runs = new LinkedHashMap<>(), participants = new HashMap<>();
    private final Map<Instance, Run> byInstance = new HashMap<>();
    private Consumer<Run> dungeonMapChanged = run -> {};
    private boolean closed;
    private CompletableFuture<Void> stopped = new CompletableFuture<>();

    public ChallengeRuns(Path root, Worlds worlds, Hooks hooks) {
        this.root = root;
        this.worlds = worlds;
        this.hooks = hooks;
    }

    public synchronized Collection<Run> active() {
        return List.copyOf(runs.values());
    }

    public synchronized Optional<Run> find(Player player) {
        return Optional.ofNullable(participants.get(player.getUuid()));
    }

    public synchronized CompletableFuture<Run> start(
            ChallengeCatalog.Definition def, UUID id, List<Player> players, Player leader) {
        return start(def, id, players, leader, DungeonMobProfile::standard);
    }

    public synchronized CompletableFuture<Run> start(
            ChallengeCatalog.Definition def, UUID id, List<Player> players, Player leader,
            BiFunction<String, Integer, DungeonMobProfile> profiles) {
        if (closed
                || runs.containsKey(id)
                || players.size() < def.minimumPlayers()
                || players.size() > def.maximumPlayers()
                || !players.contains(leader)
                || players.stream().map(Player::getUuid).distinct().count() != players.size()
                || players.stream()
                        .anyMatch(
                                p -> !hooks.isCurrent(p) || participants.containsKey(p.getUuid())))
            return CompletableFuture.failedFuture(
                    new IllegalStateException("参加条件を満たさないか、別の挑戦に参加中です。"));
        Run run = new Run(id, def, leader, players);
        for (Player p : players) {
            UUID account = hooks.accountId(p);
            if (account == null)
                return CompletableFuture.failedFuture(
                        new IllegalStateException("キャラクターが確定していません。"));
            run.accounts.put(p.getUuid(), account);
        }
        runs.put(id, run);
        players.forEach(p -> participants.put(p.getUuid(), run));
        run.timer =
                MinecraftServer.getSchedulerManager()
                        .buildTask(() -> tick(run))
                        .delay(TaskSchedule.seconds(1))
                        .repeat(TaskSchedule.seconds(1))
                        .schedule();
        CompletableFuture.supplyAsync(
                        () -> {
                            try {
                                return ChallengeArena.open(root, def, id, profiles, () -> {
                                    if (run.state != State.PREPARING)
                                        throw new java.util.concurrent.CancellationException();
                                });
                            } catch (Exception e) {
                                throw new CompletionException(e);
                            }
                        })
                .whenComplete((arena, error) -> main(() -> prepared(run, arena, error)));
        return run.ready;
    }

    private void main(Runnable action) {
        MinecraftServer.getSchedulerManager().scheduleNextTick(action);
    }

    private synchronized void prepared(Run run, ChallengeArena arena, Throwable error) {
        run.pending--;
        run.arena = arena;
        if (arena != null) byInstance.put(arena.instance(), run);
        if (run.state != State.PREPARING) {
            reclaim(run);
            return;
        }
        if (error != null) {
            failure(run, error);
            return;
        }
        run.pending++;
        try {
            prepareChunks(run, arena);
        } catch (RuntimeException e) {
            enter(run, e);
        }
    }

    private void prepareChunks(Run run, ChallengeArena arena) {
        List<CompletableFuture<?>> chunks = new ArrayList<>();
        chunks.add(
                arena.instance()
                        .loadChunk(run.spawn())
                        .thenAccept(
                                chunk -> {
                                    if (chunk.getSections().stream()
                                            .allMatch(s -> s.blockPalette().isEmpty()))
                                        throw new IllegalStateException("入場地点の地形が空です。");
                                }));
        if (run.dungeon()) {
            run.progress = new DungeonProgress(arena.rooms().layout);
            for (Pos p : arena.rooms().gateChunks()) chunks.add(arena.instance().loadChunk(p));
            for (var room : arena.rooms().layout.rooms())
                chunks.add(arena.instance().loadChunk(arena.rooms().center(room.id())));
            chunks.add(arena.instance().loadChunk(run.returnPosition()));
        }
        CompletableFuture.allOf(chunks.toArray(CompletableFuture[]::new))
                .whenComplete((v, e) -> main(() -> enter(run, e)));
    }

    private synchronized void enter(Run run, Throwable error) {
        run.pending--;
        if (error != null) {
            failure(run, error);
            return;
        }
        if (run.state != State.PREPARING) {
            reclaim(run);
            return;
        }
        try {
            var members = run.members();
            if (members.stream().anyMatch(player -> !sameAccount(run, player))) {
                finish(run, Outcome.ABANDONED);
                return;
            }
            if (run.dungeon()) {
                // Preparation can outlive a world change. Match Paper: keep only those still eligible.
                var departed = members.stream().filter(player -> {
                    Return origin = run.returns.get(player.getUuid());
                    return origin == null || player.getInstance() != origin.instance();
                }).toList();
                if (members.size() - departed.size() < run.definition.minimumPlayers()) {
                    finish(run, Outcome.ABANDONED);
                    return;
                }
                for (Player player : departed) {
                    UUID id = player.getUuid();
                    synchronized (run) { run.members.remove(id); }
                    run.returns.remove(id);
                    run.accounts.remove(id);
                    participants.remove(id, run);
                    hooks.entryExcluded(run, player);
                }
                members = run.members();
            }
            if (run.dungeon()) {
                for (var edge : run.arena.rooms().layout.connections())
                    run.arena.rooms().gate(run.instance(), edge.id(), false);
                run.instance().setBlock(run.returnPosition(), Block.LODESTONE);
            }
            for (Player player : members) {
                run.pending++;
                run.transfers.add(player.getUuid());
                try {
                    player.setInstance(run.instance(), run.spawn())
                            .whenComplete((v, e) -> main(() -> arrived(run, player, e)));
                } catch (RuntimeException e) {
                    arrived(run, player, e);
                    return;
                }
            }
        } catch (RuntimeException e) {
            failure(run, e);
        }
    }

    private synchronized void arrived(Run run, Player player, Throwable error) {
        run.pending--;
        run.transfers.remove(player.getUuid());
        if (error == null && run.state == State.PREPARING && !sameAccount(run, player)) {
            finish(run, Outcome.ABANDONED);
            return;
        }
        if (error != null) {
            failure(run, error);
            return;
        }
        if (run.state != State.PREPARING || !run.members.containsKey(player.getUuid())) {
            evacuate(run, player);
            reclaim(run);
            return;
        }
        if (run.pending == 0) {
            run.state = State.COUNTDOWN;
            run.seconds = 10;
            tell(run, Notice.COUNTDOWN_START, run.seconds);
            countdown(run, run.seconds);
            run.ready.complete(run);
        }
    }

    private void tell(Run run, Notice notice, int value) {
        for (var player : run.members())
            if (player.isOnline() && player.getInstance() == run.instance() && sameAccount(run, player))
                hooks.notice(player, notice, value);
    }

    private void countdown(Run run, int seconds) {
        if (run.defense()) return;
        for (Player player : run.members()) {
            if (!player.isOnline() || player.getInstance() != run.instance() || !hooks.isCurrent(player)
                    || run.leaving.contains(player.getUuid()) || run.transfers.contains(player.getUuid())) continue;
            try {
                hooks.countdown(run, player, seconds);
            } catch (RuntimeException presentationFailed) {
                // 演出の失敗で挑戦そのものを止めない。
                System.err.println("挑戦開始演出を送信できません: " + run.id() + " / " + presentationFailed);
            }
        }
    }

    synchronized void tick(Run run) {
        try {
            if (run.state == State.CLOSED) return;
            if (run.state == State.CLOSING) {
                reclaim(run);
                return;
            }
            if (run.state == State.RUNNING
                    || run.state == State.COUNTDOWN
                    || run.state == State.RESULT) {
                for (Player p : run.members()) {
                    if (p.isOnline()
                            && p.getInstance() != run.instance()
                            && !run.transfers.contains(p.getUuid())
                            && !run.leaving.contains(p.getUuid())) depart(p, false);
                }
                if (run.state == State.CLOSED || run.state == State.CLOSING) return;
            }
            if (run.instance() != null)
                for (Player p : List.copyOf(run.instance().getPlayers())) {
                    if (!run.members.containsKey(p.getUuid())
                            && !run.spectators.contains(p.getUuid())) evacuate(run, p);
                }
            if (run.state == State.COUNTDOWN && --run.seconds <= 0) {
                if (run.members().size() < run.definition.minimumPlayers()) {
                    finish(run, Outcome.ABANDONED);
                    return;
                }
                run.state = State.RUNNING;
                countdown(run, 0);
                run.seconds = run.definition.timeLimitSeconds();
                hooks.started(run);
                if (run.state == State.RUNNING && run.dungeon()) cleared(run, run.arena.rooms().layout.startRoomId());
                else if (run.state == State.RUNNING && !run.defense()) launch(run, -1);
            } else if (run.state == State.COUNTDOWN) {
                countdown(run, run.seconds);
            } else if (run.state == State.RUNNING) {
                for (UUID id : List.copyOf(run.reconnectSeconds.keySet())) {
                    if (run.reconnectSeconds.merge(id, -1, Integer::sum) <= 0) {
                        run.reconnectSeconds.remove(id);
                        participants.remove(id, run);
                    }
                }
                if (run.members().isEmpty() && run.reconnectSeconds.isEmpty()) {
                    finish(run, Outcome.ABANDONED);
                    return;
                }
                if (run.definition.timeLimitSeconds() > 0 && --run.seconds <= 0) {
                    finish(run, Outcome.TIMEOUT);
                    return;
                }
                for (var entry : List.copyOf(run.revive.entrySet())) {
                    UUID uuid = entry.getKey();
                    PendingRevival pending = entry.getValue();
                    if (!pending.reviving && --pending.seconds <= 0 && run.revive.remove(uuid, pending)) {
                        Player p = run.members.get(uuid);
                        if (p != null && hooks.isCurrent(p)) {
                            p.teleport(run.spawn());
                            p.setGameMode(run.returns.get(uuid).mode());
                            p.setHealth(20);
                        }
                    }
                }
            } else if (run.state == State.RESULT && --run.seconds <= 0) beginClose(run);
        } catch (RuntimeException e) {
            failure(run, e);
        }
    }

    private void launch(Run run, int room) {
        if (run.dungeon()) {
            if (!run.progress.activate(room)) return;
            run.arena.rooms().entrance(run.instance(), room, false);
            dungeonMapChanged.accept(run);
        }
        run.launching.add(room);
        List<DungeonRooms.Foe> foes =
                run.dungeon()
                        ? run.arena.rooms().foes(room)
                        : List.of(
                                new DungeonRooms.Foe(
                                        run.definition.id(),
                                        Math.max(
                                                1,
                                                ChallengeMasterValues.integer(
                                                        run.definition.raw(), "level", 1)),
                                        run.definition.bossSpawn()));
        if (foes.isEmpty()) {
            run.launching.remove(room);
            if (run.dungeon() && room != run.arena.rooms().layout.bossRoomId()) cleared(run, room);
            else finish(run, Outcome.FAILED);
            return;
        }
        List<CompletableFuture<?>> spawned = new ArrayList<>();
        for (var foe : foes) {
            run.pending++;
            var registered = new CompletableFuture<Void>();
            spawned.add(registered);
            try {
                hooks.spawn(run.instance(), foe.id(), foe.level(), foe.position())
                        .whenComplete(
                                (entity, error) -> {
                                    synchronized (this) {
                                        run.pending--;
                                        if (error != null || entity == null)
                                            registered.completeExceptionally(
                                                    error == null
                                                            ? new IllegalStateException(
                                                                    "Mobを生成できません: " + foe.id())
                                                            : error);
                                        else {
                                            if (run.state == State.RUNNING)
                                                run.foes.put(entity.getUuid(), new LiveFoe(entity, room));
                                            else entity.remove();
                                            registered.complete(null);
                                        }
                                    }
                                });
            } catch (RuntimeException e) {
                run.pending--;
                registered.completeExceptionally(e);
            }
        }
        CompletableFuture.allOf(spawned.toArray(CompletableFuture[]::new))
                .whenComplete(
                        (v, e) ->
                                main(
                                        () -> {
                                            synchronized (this) {
                                                run.launching.remove(room);
                                                if (run.state != State.RUNNING) {
                                                    reclaim(run);
                                                    return;
                                                }
                                                if (e != null) {
                                                    failure(run, e);
                                                    return;
                                                }
                                                checkCleared(run, room);
                                            }
                                        }));
    }

    public boolean defeated(Entity entity, Player killer) {
        return defeated(entity.getInstance(), entity, killer);
    }

    public synchronized boolean defeated(Instance instance, Entity entity, Player killer) {
        Run run = byInstance.get(instance);
        if (run == null || run.state != State.RUNNING) return false;
        var foe = run.foes.remove(entity.getUuid());
        if (foe == null) return false;
        checkCleared(run, foe.room());
        return true;
    }

    private void checkCleared(Run run, int room) {
        if (!run.launching.contains(room) && run.foes.values().stream().noneMatch(foe -> foe.room() == room))
            cleared(run, room);
    }

    private void cleared(Run run, int room) {
        if (!run.dungeon()) {
            finish(run, Outcome.VICTORY);
            return;
        }
        var rooms = run.arena.rooms();
        var opened = run.progress.clear(room);
        if (room != rooms.layout.startRoomId()) rooms.entrance(run.instance(), room, true);
        run.emergencyInvitations.values().removeIf(target -> target == room);
        if (room == rooms.layout.bossRoomId()) {
            finish(run, Outcome.VICTORY);
            dungeonMapChanged.accept(run);
            return;
        }
        for (var edge : opened) rooms.gate(run.instance(), edge.id(), true);
        dungeonMapChanged.accept(run);
        hooks.progressed(run, run.stage());
        if (!opened.isEmpty()) tell(run, Notice.DOORS_OPENED, 0);
    }

    public synchronized Pos moved(Player player, Pos position) {
        Run run = participants.get(player.getUuid());
        if (!canMap(player, run) || run.state != State.RUNNING) return position;
        var rooms = run.arena.rooms();
        int room = rooms.roomAt(position);
        if (room < 0) {
            int target = rooms.approach(position);
            if (run.progress.state(target) == DungeonMapRoomState.ACTIVE) {
                position = rooms.entranceLanding(target).withView(position.yaw(), position.pitch());
                room = target;
            }
        }
        recordRoomEntry(run, player, room);
        if (run.progress.state(room) == DungeonMapRoomState.AVAILABLE) launch(run, room);
        return position;
    }

    private void recordRoomEntry(Run run, Player player, int room) {
        UUID id = player.getUuid();
        if (room < 0) run.currentRooms.remove(id);
        else if (!Objects.equals(run.currentRooms.put(id, room), room))
            run.entryProtectionUntil.put(id, player.getAliveTicks() + 60L);
    }

    public synchronized boolean entryProtected(Run run, Player player) {
        return run.state == State.RUNNING && run.members.get(player.getUuid()) == player
                && run.instance() == player.getInstance()
                && player.getAliveTicks() < run.entryProtectionUntil.getOrDefault(player.getUuid(), 0L);
    }

    public synchronized boolean death(Player player) {
        Run run = participants.get(player.getUuid());
        if (run == null
                || run.state != State.RUNNING
                || run.members.get(player.getUuid()) != player
                || player.getInstance() != run.instance()
                || !sameAccount(run, player)) return false;
        if (run.revive.containsKey(player.getUuid())) return true;
        if (++run.deaths > run.definition.deathLimit() && !run.defense()) {
            finish(run, Outcome.DEFEAT);
            return true;
        }
        var pending = new PendingRevival(player, Math.max(1, run.definition.reviveDelaySeconds()));
        player.setHealth(20);
        player.setGameMode(GameMode.SPECTATOR);
        run.revive.put(player.getUuid(), pending);
        return true;
    }

    public synchronized boolean skillRevivePending(Player player) {
        return pendingRevival(participants.get(player.getUuid()), player) != null;
    }

    /** 死亡を処理した入力側が、同じ保留について復活陣へ一度だけ通知する。 */
    public synchronized boolean claimSkillReviveNotice(Player player) {
        var pending = pendingRevival(participants.get(player.getUuid()), player);
        if (pending == null || pending.notified) return false;
        pending.notified = true;
        return true;
    }

    public synchronized boolean reviveWithSkill(Player player, Pos position) {
        UUID id = player.getUuid();
        Run run = participants.get(id);
        PendingRevival pending = pendingRevival(run, player);
        if (pending == null || position == null || !pending.position.samePoint(position)
                || !run.instance().isChunkLoaded(pending.position)) return false;

        pending.reviving = true;
        try {
            var teleport = player.teleport(pending.position);
            if (!teleport.isDone()) {
                teleport.cancel(false);
                return false;
            }
            if (teleport.isCompletedExceptionally() || !player.getPosition().samePoint(pending.position)
                    || !currentRevival(run, player, pending)) return false;
            if (!player.setGameMode(pending.mode) || !currentRevival(run, player, pending)) return false;
            player.setHealth((float) player.getAttributeValue(Attribute.MAX_HEALTH));
            if (!run.revive.remove(id, pending)) return false;
            run.deaths--;
            return true;
        } finally {
            pending.reviving = false;
        }
    }

    private PendingRevival pendingRevival(Run run, Player player) {
        var pending = run == null ? null : run.revive.get(player.getUuid());
        return pending != null && !pending.reviving && player.getGameMode() == GameMode.SPECTATOR
                && currentRevival(run, player, pending) ? pending : null;
    }

    private boolean currentRevival(Run run, Player player, PendingRevival pending) {
        UUID id = player.getUuid();
        return pending.player == player && pending.mode != GameMode.SPECTATOR && run.state == State.RUNNING
                && participants.get(id) == run && run.members.get(id) == player && run.revive.get(id) == pending
                && player.isOnline() && !player.isDead() && player.getInstance() == run.instance()
                && !run.transfers.contains(id) && !run.leaving.contains(id) && sameAccount(run, player);
    }

    public synchronized void leave(Player player) {
        depart(player, false);
    }

    public synchronized void disconnected(Player player) {
        depart(player, true);
    }

    public synchronized boolean spectate(Player player, Run run) {
        if (!player.isOnline()
                || participants.containsKey(player.getUuid())
                || run.state != State.RUNNING) return false;
        remember(run, player);
        run.spectators.add(player.getUuid());
        run.spectatorReturns.add(player.getUuid());
        player.setGameMode(GameMode.SPECTATOR);
        Player leader = run.members.get(run.leader.getUuid());
        return transferExtra(
                run,
                player,
                leader != null && leader.getInstance() == run.instance()
                        ? leader.getPosition()
                        : run.spawn(),
                false);
    }

    public synchronized boolean reconnect(Player player) {
        Run run = participants.get(player.getUuid());
        if (run == null
                || !sameAccount(run, player)
                || run.state != State.RUNNING
                || run.reconnectSeconds.remove(player.getUuid()) == null) return false;
        synchronized (run) {
            run.members.put(player.getUuid(), player);
        }
        return transferExtra(run, player, run.spawn(), true);
    }

    public synchronized boolean rejoin(Player player, Run run, boolean emergency) {
        if (emergency
                || !run.dungeon()
                || run.state != State.RUNNING
                || !sameAccount(run, player)
                || participants.containsKey(player.getUuid())
                || !run.gateUsers.remove(player.getUuid())) return false;
        remember(run, player);
        synchronized (run) {
            run.members.put(player.getUuid(), player);
        }
        return transferExtra(run, player, run.spawn(), true);
    }

    private boolean sameAccount(Run run, Player player) {
        UUID account = run.accounts.get(player.getUuid());
        return account != null
                && hooks.isCurrent(player)
                && account.equals(hooks.accountId(player));
    }

    public record MapRoom(
            int id, Pos center, DungeonMapRoomState state, DungeonLayout.RoomRole role,
            DungeonRoomType type, int page, int slot) {
        public boolean emergencyTarget() {
            return role != DungeonLayout.RoomRole.START
                    && (state == DungeonMapRoomState.AVAILABLE || state == DungeonMapRoomState.ACTIVE);
        }
    }

    public record MapCorridor(int page, int slot, int openDirections, int closedDirections) {
        static MapCorridor snapshot(DungeonMapLayoutPlanner.CorridorPlacement corridor,
                                    DungeonLayout layout, DungeonProgress progress) {
            int open = 0;
            for (var entry : corridor.directionsByConnection().entrySet()) {
                var edge = layout.connections().get(entry.getKey());
                if (progress.state(edge.fromRoomId()) == DungeonMapRoomState.CLEARED
                        && progress.state(edge.toRoomId()) != DungeonMapRoomState.LOCKED)
                    open |= entry.getValue();
            }
            return new MapCorridor(corridor.page(), corridor.slot(), open, corridor.directionMask() & ~open);
        }
    }

    public record DungeonMap(List<MapRoom> rooms, int currentRoom, long cooldown,
                             List<MapCorridor> corridors) {}

    /** ダンジョン地図の表示側へ、部屋の状態と扉を更新した後に通知する。 */
    public synchronized void onDungeonMapChanged(Consumer<Run> listener) {
        dungeonMapChanged = listener;
    }

    public synchronized DungeonMap dungeonMap(Player viewer, Run run) {
        if (!canMap(viewer, run)) return null;
        var layout = run.arena.rooms();
        int current = layout.roomAt(viewer.getPosition());
        List<MapRoom> rooms = new ArrayList<>();
        for (var place : layout.placements) {
            int id = place.roomId();
            var room = layout.layout.rooms().get(id);
            rooms.add(new MapRoom(id, layout.center(id), run.progress.state(id), room.role(), room.type(),
                    place.page(), place.slot()));
        }
        long seconds =
                Math.max(
                        0,
                        (run.emergencyReadyAt - System.nanoTime() + 999_999_999L) / 1_000_000_000L);
        return new DungeonMap(List.copyOf(rooms), current, seconds, layout.mapCorridors.stream()
                .map(corridor -> MapCorridor.snapshot(corridor, layout.layout, run.progress)).toList());
    }

    public record HeldMapLayout(DungeonLayout layout, Map<Integer, DungeonMapRoomState> states, int currentRoom) {}

    public synchronized HeldMapLayout heldMapLayout(Player viewer, Run run) {
        if (!canMap(viewer, run) || run.state() == State.RESULT || viewer.isDead()) return null;
        var rooms = run.arena.rooms();
        var states = new HashMap<Integer, DungeonMapRoomState>();
        for (var room : rooms.layout.rooms()) states.put(room.id(), run.progress.state(room.id()));
        return new HeldMapLayout(rooms.layout, Map.copyOf(states), rooms.roomAt(viewer.getPosition()));
    }

    private boolean canMap(Player p, Run run) {
        return run != null
                && run.dungeon()
                && (run.state == State.RUNNING
                        || run.state == State.RESULT
                        || run.state == State.COUNTDOWN)
                && run.members.get(p.getUuid()) == p
                && !run.revive.containsKey(p.getUuid())
                && p.getGameMode() != GameMode.SPECTATOR
                && p.getInstance() == run.instance()
                && sameAccount(run, p);
    }

    public synchronized boolean teleportToClearedRoom(Player player, Run run, int room) {
        if (!canMap(player, run) || run.progress.state(room) != DungeonMapRoomState.CLEARED
                || run.progress.state(run.arena.rooms().roomAt(player.getPosition())) == DungeonMapRoomState.ACTIVE)
            return false;
        Pos destination = run.arena.rooms().clearedDestination(run.instance(), room);
        if (destination == null) return false;
        player.teleport(destination);
        return true;
    }

    private boolean emergencyTarget(Run run, int room) {
        var state = run.progress.state(room);
        return room != run.arena.rooms().layout.startRoomId()
                && (state == DungeonMapRoomState.AVAILABLE || state == DungeonMapRoomState.ACTIVE);
    }

    public synchronized CompletableFuture<Boolean> emergency(Player player, Run run, int room) {
        if (!canMap(player, run)
                || run.state != State.RUNNING
                || !emergencyTarget(run, room)
                || run.emergencyTransferring
                || run.emergencyReadyAt > System.nanoTime())
            return CompletableFuture.completedFuture(false);
        run.emergencyTransferring = true;
        run.pending++;
        var done = new CompletableFuture<Boolean>();
        try {
            player.teleport(run.arena.rooms().center(room))
                    .whenComplete(
                            (v, e) ->
                                    main(
                                            () -> {
                                                synchronized (this) {
                                                    run.emergencyTransferring = false;
                                                    run.pending--;
                                                    boolean ok =
                                                            e == null
                                                                    && canMap(player, run)
                                                                    && run.state == State.RUNNING
                                                                    && emergencyTarget(run, room);
                                                    if (ok) {
                                                        long duration =
                                                                Math.max(
                                                                        1,
                                                                        run.definition
                                                                                        .timeLimitSeconds()
                                                                                / run.arena
                                                                                        .rooms()
                                                                                        .count());
                                                        run.emergencyReadyAt =
                                                                System.nanoTime()
                                                                        + duration * 1_000_000_000L;
                                                        for (Player member : run.members())
                                                            if (member != player
                                                                    && canMap(member, run))
                                                                run.emergencyInvitations.put(
                                                                        member.getUuid(), room);
                                                        recordRoomEntry(run, player, room);
                                                        launch(run, room);
                                                    }
                                                    done.complete(ok);
                                                    reclaim(run);
                                                }
                                            }));
        } catch (RuntimeException failure) {
            run.emergencyTransferring = false;
            run.pending--;
            done.completeExceptionally(failure);
        }
        return done;
    }

    public synchronized boolean joinEmergency(Player player, Run run, int room) {
        if (!run.dungeon()
                || run.state != State.RUNNING
                || run.members.get(player.getUuid()) != player
                || player.getInstance() != run.instance()
                || run.revive.containsKey(player.getUuid())
                || !sameAccount(run, player)
                || !emergencyTarget(run, room)
                || !run.emergencyInvitations.remove(player.getUuid(), room)) return false;
        player.teleport(run.arena.rooms().center(room));
        return true;
    }

    public synchronized boolean returnGate(Player player) {
        Run run = participants.get(player.getUuid());
        if (run == null
                || !run.dungeon()
                || !run.members.containsKey(player.getUuid())
                || run.state != State.RUNNING && run.state != State.RESULT) return false;
        run.gateUsers.add(player.getUuid());
        depart(player, false);
        return true;
    }

    private void remember(Run run, Player p) {
        run.spectatorReturns.remove(p.getUuid());
        participants.put(p.getUuid(), run);
        run.returns.put(p.getUuid(), new Return(p.getInstance(), p.getPosition(), p.getGameMode()));
    }

    private boolean transferExtra(Run run, Player p, Pos destination, boolean rejoined) {
        UUID id = p.getUuid();
        run.pending++;
        run.transfers.add(id);
        try {
            p.setInstance(run.instance(), destination)
                    .whenComplete(
                            (v, e) ->
                                    main(
                                            () -> {
                                                synchronized (this) {
                                                    run.pending--;
                                                    run.transfers.remove(id);
                                                    if (e != null) {
                                                        depart(p, false);
                                                        hooks.notice(p, Notice.TRANSFER_FAILED, 0);
                                                    } else if (!run.members.containsKey(id)
                                                            && !run.spectators.contains(id))
                                                        evacuate(run, p);
                                                    else if (rejoined
                                                            && run.state == State.RUNNING
                                                            && sameAccount(run, p))
                                                        hooks.rejoined(run, p);
                                                    reclaim(run);
                                                }
                                            }));
            return true;
        } catch (RuntimeException e) {
            run.pending--;
            run.transfers.remove(id);
            depart(p, false);
            return false;
        }
    }

    private void depart(Player player, boolean disconnected) {
        Run run = participants.get(player.getUuid());
        if (run == null) {
            if (disconnected) runs.values().forEach(r -> r.gateUsers.remove(player.getUuid()));
            return;
        }
        UUID id = player.getUuid();
        run.emergencyInvitations.remove(id);
        run.currentRooms.remove(id);
        run.entryProtectionUntil.remove(id);
        if (run.spectators.contains(id)) {
            if (disconnected) participants.remove(id, run);
            else evacuate(run, player);
            run.spectators.remove(id);
            return;
        }
        synchronized (run) {
            run.members.remove(player.getUuid());
        }
        if (disconnected
                && run.state == State.RUNNING
                && (run.defense() || !run.dungeon() && run.revive.containsKey(id))) {
            int grace =
                    run.defense()
                            ? ChallengeMasterValues.integer(run.definition.raw(), "reconnectGraceSeconds", 0)
                            : run.revive.get(id).seconds;
            if (grace > 0) {
                run.reconnectSeconds.put(id, grace);
                return;
            }
        }
        run.reconnectSeconds.remove(id);
        run.revive.remove(player.getUuid());
        if (!disconnected) evacuate(run, player);
        else participants.remove(player.getUuid(), run);
        if (run.members().isEmpty() && run.reconnectSeconds.isEmpty()
                || run.state == State.PREPARING
                || run.state == State.COUNTDOWN) {
            if (run.outcome == null) finish(run, Outcome.ABANDONED);
            else beginClose(run);
        }
    }

    public synchronized void stop(Run run) {
        if (run.outcome != null) beginClose(run);
        else finish(run, Outcome.STOPPED);
    }

    public synchronized void finish(Run run, Outcome outcome) {
        if (run.outcome != null || runs.get(run.id) != run) return;
        run.outcome = outcome;
        run.state = State.RESULT;
        if (!run.ready.isDone())
            run.ready.completeExceptionally(new IllegalStateException("挑戦を開始できません: " + outcome));
        for (var foe : run.foes.values()) foe.entity().remove();
        run.foes.clear();
        boolean win = outcome == Outcome.VICTORY;
        run.seconds = run.dungeon() ? 30 : 15;
        try {
            if (win && run.dungeon()) run.instance().setBlock(run.rewardPosition(), Block.CHEST);
            hooks.resolved(
                    run,
                    outcome,
                    win ? run.members().stream().filter(hooks::isCurrent).toList() : List.of());
        } finally {
            if (!win) beginClose(run);
        }
    }

    private void failure(Run run, Throwable error) {
        System.err.println("挑戦 " + run.id + " の処理に失敗しました: " + error);
        run.ready.completeExceptionally(error);
        if (run.outcome == null) finish(run, Outcome.FAILED);
        else reclaim(run);
    }

    private void beginClose(Run run) {
        if (run.state == State.CLOSED) return;
        run.state = State.CLOSING;
        reclaim(run);
    }

    private void evacuate(Run run, Player p) {
        UUID id = p.getUuid();
        if (run.transfers.contains(id) || run.leaving.contains(id)) return;
        Return back = run.returns.get(id);
        if (!p.isOnline() || run.instance() == null || p.getInstance() != run.instance()) {
            if (!run.members.containsKey(id)) participants.remove(id, run);
            if (p.isOnline() && back != null && p.getGameMode() == GameMode.SPECTATOR)
                p.setGameMode(back.mode());
            return;
        }
        run.leaving.add(id);
        var entrance = run.definition.entrance();
        Instance target;
        Pos pos;
        if (back != null
                && !run.spectatorReturns.contains(id)
                && worlds != null
                && worlds.contains(entrance.world())) {
            target = worlds.instance(entrance.world());
            pos = entrance.position();
        } else if (back != null) {
            target = back.instance();
            pos = back.position();
        } else {
            target = worlds.instance(Worlds.FIRST_WORLD);
            pos = worlds.spawn(Worlds.FIRST_WORLD);
        }
        if (back != null) p.setGameMode(back.mode());
        try {
            p.setInstance(target, pos)
                    .whenComplete(
                            (v, e) ->
                                    main(
                                            () -> {
                                                synchronized (this) {
                                                    run.leaving.remove(id);
                                                    if (e == null) {
                                                        if (!run.members.containsKey(id))
                                                            participants.remove(id, run);
                                                        reclaim(run);
                                                    } else
                                                        System.err.println("挑戦からの帰還を再試行します: " + e);
                                                }
                                            }));
        } catch (RuntimeException e) {
            run.leaving.remove(id);
        }
    }

    private void reclaim(Run run) {
        if (run.state != State.CLOSING || run.pending > 0) return;
        if (run.arena != null) {
            for (Player p : List.copyOf(run.instance().getPlayers())) evacuate(run, p);
            if (!run.instance().getPlayers().isEmpty() || !run.leaving.isEmpty()) return;
            for (Entity e : List.copyOf(run.instance().getEntities())) e.remove();
            try {
                run.arena.release();
            } catch (RuntimeException e) {
                System.err.println("挑戦会場の解放を再試行します: " + run.id + " " + e);
                return;
            }
            byInstance.remove(run.instance(), run);
        }
        runs.remove(run.id, run);
        run.returns.keySet().forEach(id -> participants.remove(id, run));
        run.state = State.CLOSED;
        run.timer.cancel();
        try {
            hooks.closed(run);
        } finally {
            if (closed && runs.isEmpty()) stopped.complete(null);
        }
    }

    @Override
    public synchronized void close() {
        shutdown();
    }

    public synchronized CompletableFuture<Void> shutdown() {
        closed = true;
        for (Run run : List.copyOf(runs.values())) stop(run);
        if (runs.isEmpty()) stopped.complete(null);
        return stopped.copy();
    }

    public synchronized boolean reopen() {
        if (!closed || !runs.isEmpty()) return false;
        stopped = new CompletableFuture<>();
        closed = false;
        return true;
    }
}
