package dev.astralrecord.server.feature.challenge;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.challenge.hud.ChallengeHud;
import dev.astralrecord.server.feature.mob.DungeonMobProfile;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.player.DeathSpectate;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;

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
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import dev.astralrecord.server.feature.challenge.boss.ChallengeBossHealth;
import dev.astralrecord.server.feature.challenge.dungeon.DungeonBossBlessing;
import dev.astralrecord.server.feature.challenge.dungeon.DungeonLayout;
import dev.astralrecord.server.feature.challenge.dungeon.DungeonMapLayoutPlanner;
import dev.astralrecord.server.feature.challenge.dungeon.DungeonMapRoomState;
import dev.astralrecord.server.feature.challenge.dungeon.DungeonProgress;
import dev.astralrecord.server.feature.challenge.dungeon.DungeonRoomType;
import dev.astralrecord.server.feature.challenge.dungeon.DungeonRooms;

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

    public enum Notice { COUNTDOWN_START, DOORS_OPENED, TRANSFER_FAILED, RETURNED, RETURN_FAILED, GATE_REJOINED, EMERGENCY_JOIN_FAILED }

    public enum SkipResult { SKIPPED, NOT_IN_DUNGEON, INVALID_STATE, ALREADY_IN_BOSS }

    public enum DungeonKeyKind { TREASURE, ELITE }

    public enum UnlockGateResult { UNLOCKED, NO_KEY, NOT_LOCKED, PARENT_LOCKED, BUSY, INVALID }

    public record BlessingAltarView(
            int roomId,
            List<DungeonBossBlessing> choices,
            Map<UUID, String> votes,
            DungeonBossBlessing resolved,
            int eligibleVoters
    ) {
        public int voteCount(String blessingId) {
            int count = 0;
            for (var v : votes.values()) if (blessingId.equals(v)) count++;
            return count;
        }
    }

    public record BlessingVoteOutcome(boolean accepted, DungeonBossBlessing resolved, boolean bossUnlocked) {}

    public record AltarGuide(int roomId, Pos position, int votedCount, int totalVoters, String resolvedName) {}

    private static final class EliteBlessingVote {
        public final int roomId;
        public final List<DungeonBossBlessing> choices;
        public final Map<UUID, String> votes = new LinkedHashMap<>();
        public DungeonBossBlessing resolved;

        private EliteBlessingVote(int roomId, List<DungeonBossBlessing> choices) {
            this.roomId = roomId;
            this.choices = List.copyOf(choices);
        }
    }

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

        default void resultCountdown(Run run, int seconds) {}

        default void started(Run run) {}

        default String resultMemberName(Player player) { return player.getUsername(); }

        default void notice(Player player, Notice notice, int value) {}

        default void entryExcluded(Run run, Player player) {}

        /** 準備完了後の会場転送直前に呼ばれる。生成中ローディング画面のクローズに使う。 */
        default void entering(Run run, Player player) {}

        default void closed(Run run) {}

        default void rejoined(Run run, Player player) {}

        /** 部屋入場や通常復帰の無敵時間を、表示側へ伝える。 */
        default void roomEntryProtected(Run run, Player player, int ticks) {}

        /** 挑戦中の死亡による復活待ち開始を、表示・マーカー側へ伝える。 */
        default void revivalStarted(Run run, Player player, Pos position, int seconds, int totalSeconds) {}

        /** 挑戦中の復活カウントダウンの残り秒数更新を伝える。 */
        default void revivalTick(Run run, Player player, int remainingSeconds, int totalSeconds) {}

        /** 挑戦中の復活待ち終了（復帰成功または中断）を伝える。 */
        default void revivalEnded(Run run, Player player, boolean revived) {}

        default void keyDropped(Run run, Player killer, DungeonKeyKind kind, Pos position) {}

        default void eliteCleared(Run run, int roomId) {}

        default void blessingResolved(Run run, int roomId, DungeonBossBlessing chosen, boolean bossUnlocked) {}

        default void memberDeparted(Run run, Player player) {}
    }

    public record ResultMember(UUID id, String name) {}

    /** 勝利時に固定する結果。報酬の状態や受取には影響させない。 */
    public record VictorySummary(long elapsedSeconds, Map<UUID, Double> damageByPlayer, Map<UUID, Integer> deathsByPlayer, Map<UUID, Double> healingByPlayer, Map<UUID, Double> takenByPlayer, List<ResultMember> roster) {
        public VictorySummary {
            damageByPlayer = Map.copyOf(damageByPlayer);
            deathsByPlayer = Map.copyOf(deathsByPlayer);
            healingByPlayer = Map.copyOf(healingByPlayer);
            takenByPlayer = Map.copyOf(takenByPlayer);
            roster = List.copyOf(roster);
        }
        public double damageFor(UUID player) { return damageByPlayer.getOrDefault(player, 0.0); }
        public int deathsFor(UUID player) { return deathsByPlayer.getOrDefault(player, 0); }
        public double healingFor(UUID player) { return healingByPlayer.getOrDefault(player, 0.0); }
        public double takenFor(UUID player) { return takenByPlayer.getOrDefault(player, 0.0); }
    }

    private record LiveFoe(Entity entity, int room) {}

    private record Return(Instance instance, Pos position, GameMode mode) {}

    private static final class PendingRevival {
        public final Player player;
        public final Pos position;
        public final GameMode mode;
        public final int totalSeconds;
        public int seconds;
        public boolean notified;
        public boolean reviving;
        public boolean counted;

        public PendingRevival(Player player, int seconds) {
            this.player = player;
            this.position = player.getPosition();
            this.mode = player.getGameMode();
            this.totalSeconds = seconds;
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
        private final ChallengeBossHealth bossHealth = new ChallengeBossHealth();
        private final Set<UUID> transfers = new HashSet<>();
        private final Set<UUID> leaving = new HashSet<>();
        private final Set<UUID> evacuations = new HashSet<>();
        private final Map<UUID, Integer> reconnectSeconds = new HashMap<>();
        private final Set<UUID> gateUsers = new HashSet<>();
        private final Set<UUID> spectators = new HashSet<>();
        private final Set<UUID> spectatorReturns = new HashSet<>();
        private final Map<UUID, UUID> accounts = new HashMap<>();
        private final Map<UUID, Integer> emergencyInvitations = new HashMap<>();
        private final Set<UUID> emergencyJoining = new HashSet<>();
        private final CompletableFuture<Run> ready = new CompletableFuture<>();
        private volatile ChallengeArena arena;
        private boolean reclaimQueued;
        private boolean arenaUnregistered;
        private CompletableFuture<Void> copyReclaim;
        private volatile State state = State.PREPARING;
        private Outcome outcome;
        private Task timer;
        private Task bossHealthTimer;
        private int seconds, deaths, pending = 1;
        private long startedAtNanos = Long.MIN_VALUE;
        private final Map<UUID, Double> encounterDamage = new HashMap<>();
        private final Map<UUID, Integer> encounterDeaths = new HashMap<>();
        private final Map<UUID, Double> encounterHealing = new HashMap<>();
        private final Map<UUID, Double> encounterTaken = new HashMap<>();
        private List<ResultMember> resultRoster = List.of();
        private volatile VictorySummary victorySummary;
        private Pos lastFoeDefeatPosition;
        private UUID lastFoeDefeated;
        private int lastFoeDefeatRoom = Integer.MIN_VALUE;
        private final Map<UUID, Integer> currentRooms = new HashMap<>();
        private final Map<UUID, Long> entryProtectionUntil = new HashMap<>();
        private final Set<Integer> launching = new HashSet<>();
        private volatile DungeonProgress progress;
        private boolean emergencyTransferring;
        private boolean bossSkipping;
        private long emergencyReadyAt;
        private int treasureKeys, treasureKeysMax, eliteKeys, eliteKeysMax;
        private int remainingNormalFoes, remainingTreasureKeysToDrop, remainingEliteKeysToDrop;
        private final Map<UUID, Pos> customRespawns = new HashMap<>();
        private final Map<UUID, Integer> customRespawnRooms = new HashMap<>();
        private final Map<Integer, Set<UUID>> claimedTreasures = new HashMap<>();
        private final List<DungeonBossBlessing> bossBlessings = new ArrayList<>();
        private final Map<Integer, EliteBlessingVote> blessingVotes = new HashMap<>();
        private final Set<Integer> unlockingConnections = new HashSet<>();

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

        public synchronized boolean containsMember(Player player) {
            return members.get(player.getUuid()) == player;
        }

        public InstanceContainer instance() {
            return arena == null ? null : arena.instance();
        }

        public boolean inDungeonBossRoom(net.minestom.server.coordinate.Point point) {
            var current = arena;
            if (current == null || current.rooms() == null || point == null) return false;
            var rooms = current.rooms();
            return rooms.roomAt(new Pos(point.x(), point.y(), point.z())) == rooms.layout.bossRoomId();
        }

        public State state() {
            return state;
        }

        public VictorySummary victorySummary() { return victorySummary; }

        public int victoryReturnSeconds() { return state == State.RESULT && victorySummary != null ? seconds : 0; }

        public Pos victoryNoticePosition() { return victorySummary == null ? null : lastFoeDefeatPosition; }

        public UUID victoryDefeatedMobId() { return victorySummary == null ? null : lastFoeDefeated; }

        /** 最終敵の候補だけ受領表示を待つ。特定できても報酬表示は勝利の確定後に限る。 */
        public boolean finalRewardCandidate(UUID foe) {
            if (!foe.equals(lastFoeDefeated)) return false;
            return dungeon() ? arena != null && arena.rooms() != null && lastFoeDefeatRoom == arena.rooms().layout.bossRoomId()
                    : lastFoeDefeatRoom == -1;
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

        public Pos clearReturnPortalPosition() {
            return dungeon() ? arena.rooms().clearReturnPortal() : null;
        }

        private Pos spawn() {
            return arena.rooms() == null ? definition.playerSpawn() : arena.rooms().spawn();
        }

        private Pos respawnPosition(UUID playerId) {
            Pos custom = customRespawns.get(playerId);
            return custom != null ? custom : spawn();
        }

        private int respawnRoomId(UUID playerId) {
            Integer custom = customRespawnRooms.get(playerId);
            return custom != null ? custom : arena.rooms().layout.startRoomId();
        }

        private boolean dungeon() {
            return arena != null && arena.rooms() != null;
        }

    }

    /** 実測後に指定するゲームプロセス全体の同時実行上限。未指定は従来どおり。 */
    public record Limits(OptionalInt bosses, OptionalInt dungeons) {
        public Limits {
            Objects.requireNonNull(bosses);
            Objects.requireNonNull(dungeons);
            if (bosses.orElse(0) < 0 || dungeons.orElse(0) < 0)
                throw new IllegalArgumentException("挑戦上限は0以上で指定してください。");
        }

        public static Limits fromEnvironment(Map<String, String> environment) {
            return new Limits(parse(environment, "ASTRAL_BOSS_RUN_LIMIT"), parse(environment, "ASTRAL_DUNGEON_RUN_LIMIT"));
        }

        private static OptionalInt parse(Map<String, String> input, String key) {
            String value = input.get(key);
            if (value == null) return OptionalInt.empty();
            try {
                int parsed = Integer.parseInt(value.strip());
                if (parsed < 0) throw new NumberFormatException();
                return OptionalInt.of(parsed);
            } catch (NumberFormatException invalid) {
                throw new IllegalArgumentException(key + " は0以上の整数で指定してください。", invalid);
            }
        }

        private OptionalInt forType(ChallengeType type) {
            return switch (type) {
                case BOSS -> bosses;
                case DUNGEON -> dungeons;
            };
        }
    }

    public static final class CapacityReached extends IllegalStateException {
        private CapacityReached() { super("サーバーの挑戦会場が満員です。"); }
    }

    /** 新しい部屋へ入った直後に被ダメージを受けない時間（tick）。 */
    public static final int ROOM_ENTRY_PROTECTION_TICKS = 60;
    private static final int BOSS_REVIVAL_PROTECTION_TICKS = 100;

    private final Path root;
    private final Worlds worlds;
    private final Limits limits;
    private final Function<Supplier<ChallengeArena>, CompletableFuture<ChallengeArena>> prepareArena;
    private final Hooks hooks;
    private final Function<ChallengeArena, CompletableFuture<Void>> reclaimCopy;
    private final Map<UUID, Run> runs = new LinkedHashMap<>();
    private final Map<UUID, Run> participants = new ConcurrentHashMap<>();
    private final Map<Instance, Run> byInstance = new HashMap<>();
    private Consumer<Run> dungeonMapChanged = run -> {};
    private boolean closed;
    private CompletableFuture<Void> stopped = new CompletableFuture<>();

    // 複数会場で枠を共有する。要求の発行、ブロック書換、退場後の解放は互いを待たせない。
    private final ArenaQueue chunkRequests = new ArenaQueue("challenge.prepare_chunks", 8);
    private final ArenaQueue initialGates = new ArenaQueue("challenge.prepare_gates", 2);
    private final ArenaQueue cleanup = new ArenaQueue("challenge.reclaim", 16);

    /** ChallengeRuns のロック内で会場を一巡ずつ処理する。true なら次の一件を末尾に回す。 */
    private final class ArenaQueue {
        private final ArrayDeque<BooleanSupplier> pending = new ArrayDeque<>();
        private final PerfSection section;
        private final int limit;
        private boolean scheduled;

        ArenaQueue(String name, int limit) {
            this.section = Perf.section(name);
            this.limit = limit;
        }

        void add(BooleanSupplier step) {
            pending.addLast(step);
            if (!scheduled) {
                scheduled = true;
                main(section.wrap(this::advance));
            }
        }

        private void advance() {
            synchronized (ChallengeRuns.this) {
                // 通常時は各処理 0.5 ms を目安とし、停止時は回収の待機期限に備えて枠を広げる。
                long started = System.nanoTime();
                long budget = closed ? 5_000_000L : 500_000L;
                int remaining = closed ? limit * 8 : limit;
                try {
                    do {
                        var step = pending.removeFirst();
                        if (step.getAsBoolean()) pending.addLast(step);
                    } while (!pending.isEmpty() && --remaining > 0 && System.nanoTime() - started < budget);
                } finally {
                    if (pending.isEmpty()) scheduled = false;
                    else main(section.wrap(this::advance));
                }
            }
        }
    }

    public ChallengeRuns(Path root, Worlds worlds, Hooks hooks) {
        this(root, worlds, hooks, new Limits(OptionalInt.empty(), OptionalInt.empty()));
    }

    public ChallengeRuns(Path root, Worlds worlds, Hooks hooks, Limits limits) {
        this(root, worlds, hooks, limits, CompletableFuture::supplyAsync);
    }

    public ChallengeRuns(Path root, Worlds worlds, Hooks hooks, Limits limits,
                  Function<Supplier<ChallengeArena>, CompletableFuture<ChallengeArena>> prepareArena) {
        this(root, worlds, hooks, limits, prepareArena, ChallengeArena::removeCopyAsync);
    }

    public ChallengeRuns(Path root, Worlds worlds, Hooks hooks, Limits limits,
                  Function<Supplier<ChallengeArena>, CompletableFuture<ChallengeArena>> prepareArena,
                  Function<ChallengeArena, CompletableFuture<Void>> reclaimCopy) {
        this.root = root;
        this.worlds = worlds;
        this.hooks = hooks;
        this.limits = Objects.requireNonNull(limits);
        this.prepareArena = Objects.requireNonNull(prepareArena);
        this.reclaimCopy = Objects.requireNonNull(reclaimCopy);
    }

    // start のロック内で予約する。準備中・撤収中も数え、reclaim 完了時に初めて空ける。
    private boolean atCapacity(ChallengeType type) {
        var limit = limits.forType(type);
        if (limit.isEmpty()) return false;
        int remaining = limit.getAsInt();
        if (remaining == 0) return true;
        for (Run run : runs.values()) {
            if (run.definition().type() == type && --remaining == 0) return true;
        }
        return false;
    }

    public synchronized Collection<Run> active() {
        return List.copyOf(runs.values());
    }

    public synchronized Optional<Run> find(Player player) {
        return Optional.ofNullable(participants.get(player.getUuid()));
    }

    /** 参加者本人に表示する挑戦状態を、転送・帰還と同じロックで取得する。 */
    public synchronized ChallengeHud.Snapshot hud(Player player) {
        UUID id = player.getUuid();
        Run run = participants.get(id);
        if (run == null || run.members.get(id) != player
                || run.leaving.contains(id) || !sameAccount(run, player)) return null;
        var phase = switch (run.state) {
            case PREPARING -> ChallengeHud.Phase.PREPARING;
            case COUNTDOWN -> ChallengeHud.Phase.COUNTDOWN;
            case RUNNING -> ChallengeHud.Phase.RUNNING;
            case RESULT -> run.dungeon() && run.victorySummary != null ? ChallengeHud.Phase.RETURNING : null;
            case CLOSING, CLOSED -> null;
        };
        if (phase == null) return null;
        Instance arena = run.instance();
        boolean preparing = phase == ChallengeHud.Phase.PREPARING;
        Instance current = player.getInstance();
        if (current == null || current != arena && (!preparing || current != run.returns.get(id).instance())
                || !preparing && run.transfers.contains(id)) return null;

        var members = new ArrayList<ChallengeHud.Participant>();
        for (Player member : run.members.values()) {
            UUID memberId = member.getUuid();
            if (!member.isOnline() || !sameAccount(run, member) || run.leaving.contains(memberId)) continue;
            boolean arrived = arena != null && member.getInstance() == arena && !run.transfers.contains(memberId);
            if (arrived || preparing)
                members.add(new ChallengeHud.Participant(hooks.resultMemberName(member), !arrived));
        }
        // ボスで蘇生猶予中の離脱者は、復帰枠が消えるまで開始時の名前を表示する。
        if (!run.dungeon() && phase == ChallengeHud.Phase.RUNNING) {
            for (var member : run.resultRoster) {
                if (run.reconnectSeconds.containsKey(member.id()))
                    members.add(new ChallengeHud.Participant(member.name(), true));
            }
        }

        int phaseSeconds = phase == ChallengeHud.Phase.COUNTDOWN || phase == ChallengeHud.Phase.RETURNING
                ? run.seconds : 0;
        long elapsed = run.victorySummary == null ? elapsedSeconds(run) : run.victorySummary.elapsedSeconds();
        int totalRooms = run.dungeon() ? run.arena.rooms().layout.rooms().size() : 0;
        int treasureUnlocked = 0;
        int eliteUnlocked = 0;
        if (run.dungeon() && run.progress != null) {
            for (var room : run.arena.rooms().layout.rooms()) {
                if (room.role() == DungeonLayout.RoomRole.TREASURE && !run.progress.isKeyLocked(room.id())) {
                    treasureUnlocked++;
                } else if (room.role() == DungeonLayout.RoomRole.ELITE && !run.progress.isKeyLocked(room.id())) {
                    eliteUnlocked++;
                }
            }
        }
        int pendingBlessings = run.dungeon() && run.progress != null ? run.progress.pendingBlessingCount() : 0;
        return new ChallengeHud.Snapshot(run.definition, phase, phaseSeconds, elapsed,
                run.deaths, run.stage(), totalRooms, members,
                run.treasureKeys, run.treasureKeysMax, treasureUnlocked,
                run.eliteKeys, run.eliteKeysMax, eliteUnlocked, run.bossBlessings.size(), pendingBlessings);
    }

    private static long elapsedSeconds(Run run) {
        return run.startedAtNanos == Long.MIN_VALUE ? 0
                : Math.max(0, (System.nanoTime() - run.startedAtNanos) / 1_000_000_000L);
    }

    /** Called while the party roster is locked; only read the concurrent index and volatile state. */
    public boolean partyMutationBlocked(UUID id) {
        Run run = participants.get(id);
        if (run == null) return false;
        return switch (run.state()) {
            case PREPARING, COUNTDOWN, RUNNING, RESULT -> true;
            case CLOSING, CLOSED -> false;
        };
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
        if (atCapacity(def.type())) return CompletableFuture.failedFuture(new CapacityReached());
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
        try {
            run.timer = MinecraftServer.getSchedulerManager()
                        .buildTask(() -> tick(run))
                        .delay(TaskSchedule.seconds(1))
                        .repeat(TaskSchedule.seconds(1))
                        .schedule();
            prepareArena.apply(() -> {
                try {
                    return ChallengeArena.open(root, def, id, profiles, () -> {
                        if (run.state != State.PREPARING)
                            throw new java.util.concurrent.CancellationException();
                    });
                } catch (Exception e) {
                    throw new CompletionException(e);
                }
            }).whenComplete((arena, error) -> main(() -> prepared(run, arena, error)));
        } catch (RuntimeException rejected) {
            // 非同期準備を開始できなければ、予約だけが残らないよう同じロックで戻す。
            if (run.timer != null) run.timer.cancel();
            runs.remove(id, run);
            players.forEach(player -> participants.remove(player.getUuid(), run));
            run.state = State.CLOSED;
            run.ready.completeExceptionally(rejected);
        }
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
        var positions = new LinkedHashSet<Pos>();
        positions.add(run.spawn());
        if (run.dungeon()) {
            var rooms = arena.rooms();
            run.progress = new DungeonProgress(rooms.layout);
            int treasureRooms = 0, eliteRooms = 0, normalFoes = 0;
            for (var room : rooms.layout.rooms()) {
                if (room.role() == DungeonLayout.RoomRole.TREASURE) treasureRooms++;
                else if (room.role() == DungeonLayout.RoomRole.ELITE) eliteRooms++;
                else if (room.role() == DungeonLayout.RoomRole.NORMAL) normalFoes += rooms.foes(room.id()).size();
            }
            run.treasureKeysMax = treasureRooms;
            run.eliteKeysMax = eliteRooms;
            run.remainingTreasureKeysToDrop = treasureRooms;
            run.remainingEliteKeysToDrop = eliteRooms;
            run.remainingNormalFoes = normalFoes;
            positions.addAll(rooms.gateChunks());
            for (var room : rooms.layout.rooms())
                positions.add(rooms.center(room.id()));
            positions.addAll(rooms.specialInteractPositions());
            positions.add(run.returnPosition());
            if (run.clearReturnPortalPosition() != null) positions.add(run.clearReturnPortalPosition());
        }
        var remaining = positions.iterator();
        List<CompletableFuture<?>> chunks = new ArrayList<>();
        chunkRequests.add(() -> {
            if (run.state == State.PREPARING) {
                try {
                    var loaded = arena.instance().loadChunk(remaining.next());
                    chunks.add(chunks.isEmpty() ? loaded.thenAccept(chunk -> {
                        if (chunk.getSections().stream().allMatch(s -> s.blockPalette().isEmpty()))
                            throw new IllegalStateException("入場地点の地形が空です。");
                    }) : loaded);
                    if (remaining.hasNext()) return true;
                } catch (RuntimeException failed) {
                    chunks.add(CompletableFuture.failedFuture(failed));
                }
            }
            // 中止・失敗時も発行済みの要求を待つ。enter が pending を解放するまで会場を残す。
            CompletableFuture.allOf(chunks.toArray(CompletableFuture[]::new))
                    .whenComplete((v, e) -> main(() -> prepareGates(run, e)));
            return false;
        });
    }

    private synchronized void prepareGates(Run run, Throwable error) {
        if (error != null || run.state != State.PREPARING || !run.dungeon()) {
            enter(run, error);
            return;
        }
        var rooms = run.arena.rooms();
        var edges = rooms.layout.connections().iterator();
        initialGates.add(() -> {
            if (run.state == State.PREPARING) {
                try {
                    if (edges.hasNext()) {
                        rooms.gate(run.instance(), edges.next().id(), false);
                        return true;
                    }
                    run.instance().setBlock(run.returnPosition(), Block.LODESTONE);
                    rooms.placeSpecialRoomFurnishings(run.instance());
                } catch (RuntimeException failed) {
                    enter(run, failed);
                    return false;
                }
            }
            enter(run, null);
            return false;
        });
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
            for (Player player : members) {
                run.pending++;
                run.transfers.add(player.getUuid());
                try {
                    hooks.entering(run, player);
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
        for (var player : run.members()) {
            if (!player.isOnline() || player.getInstance() != run.instance() || !sameAccount(run, player)) continue;
            try {
                hooks.notice(player, notice, value);
            } catch (RuntimeException failed) {
                // 通知は進行状態に影響しない。失敗した通知だけを記録し、ほかの参加者へは続ける。
                System.getLogger(ChallengeRuns.class.getName()).log(System.Logger.Level.WARNING,
                        "挑戦の通知を送信できません: " + run.id() + " (" + notice + ")", failed);
            }
        }
    }

    private void countdown(Run run, int seconds) {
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

    private void notifyRevivalStarted(Run run, Player player, Pos position, int seconds, int totalSeconds) {
        try {
            hooks.revivalStarted(run, player, position, seconds, totalSeconds);
        } catch (RuntimeException failed) {
            ServerExceptions.report("ChallengeRuns#revivalStarted:" + run.id(), failed);
        }
    }

    private void notifyRevivalTick(Run run, Player player, int remainingSeconds, int totalSeconds) {
        try {
            hooks.revivalTick(run, player, remainingSeconds, totalSeconds);
        } catch (RuntimeException failed) {
            ServerExceptions.report("ChallengeRuns#revivalTick:" + run.id(), failed);
        }
    }

    private void notifyRevivalEnded(Run run, Player player, boolean revived) {
        try {
            hooks.revivalEnded(run, player, revived);
        } catch (RuntimeException failed) {
            ServerExceptions.report("ChallengeRuns#revivalEnded:" + run.id(), failed);
        }
    }

    public synchronized void tick(Run run) {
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
            // 起動中に管理者等がテレポートで滞在している場合は戻さず、離脱処理の再試行対象だけを退避する。
            // 会場削除時（CLOSING）の全滞在者の退避は reclaim で行う。
            if (run.instance() != null && !run.evacuations.isEmpty()) {
                var occupants = new HashMap<UUID, Player>();
                for (Player p : run.instance().getPlayers()) occupants.put(p.getUuid(), p);
                for (UUID id : List.copyOf(run.evacuations)) {
                    if (run.members.containsKey(id) || run.spectators.contains(id)) {
                        run.evacuations.remove(id);
                        continue;
                    }
                    Player p = occupants.get(id);
                    if (p != null) {
                        evacuate(run, p);
                    } else if (!run.transfers.contains(id) && !run.leaving.contains(id)) {
                        run.evacuations.remove(id);
                        clearDepartedState(run, id);
                    }
                }
            }
            if (run.state == State.COUNTDOWN && --run.seconds <= 0) {
                if (run.members().size() < run.definition.minimumPlayers()) {
                    finish(run, Outcome.ABANDONED);
                    return;
                }
                run.resultRoster = run.members().stream()
                        .map(player -> new ResultMember(player.getUuid(), hooks.resultMemberName(player))).toList();
                run.startedAtNanos = System.nanoTime();
                run.state = State.RUNNING;
                countdown(run, 0);
                run.seconds = run.definition.timeLimitSeconds();
                if (run.dungeon()) {
                    for (Player player : run.members()) protectDungeonEntry(run, player);
                }
                hooks.started(run);
                if (run.state == State.RUNNING && run.dungeon()) cleared(run, run.arena.rooms().layout.startRoomId());
                else if (run.state == State.RUNNING) launch(run, -1);
            } else if (run.state == State.COUNTDOWN) {
                countdown(run, run.seconds);
            } else if (run.state == State.RUNNING) {
                for (UUID id : List.copyOf(run.reconnectSeconds.keySet())) {
                    if (run.reconnectSeconds.merge(id, -1, Integer::sum) <= 0) {
                        run.reconnectSeconds.remove(id);
                        var expired = run.revive.remove(id);
                        if (expired != null) notifyRevivalEnded(run, expired.player, false);
                        clearDepartedState(run, id);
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
                    if (run.revive.get(uuid) != pending || pending.reviving || run.transfers.contains(uuid)) continue;
                    if (--pending.seconds > 0) {
                        Player member = run.members.get(uuid);
                        if (member != null && member.isOnline() && member.getInstance() == run.instance()) {
                            notifyRevivalTick(run, member, pending.seconds, pending.totalSeconds);
                        }
                        continue;
                    }
                    reviveNormally(run, uuid, pending);
                    if (run.state != State.RUNNING) return;
                }
            } else if (run.state == State.RESULT) {
                if (--run.seconds <= 0) beginClose(run);
                else if (run.victorySummary != null) hooks.resultCountdown(run, run.seconds);
            }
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
                                            if (run.state == State.RUNNING
                                                    && (!run.dungeon() || run.progress.state(room) == DungeonMapRoomState.ACTIVE))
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
                                                if (run.dungeon() && run.progress.state(room) != DungeonMapRoomState.ACTIVE) {
                                                    if (e != null) {
                                                        ServerExceptions.report("ChallengeRuns#launch:staleRoom:" + room, e);
                                                    }
                                                    return;
                                                }
                                                if (e != null) {
                                                    failure(run, e);
                                                    return;
                                                }
                                                if (room == bossHealthRoom(run)) startBossHealth(run);
                                                checkCleared(run, room);
                                            }
                                        }));
    }

    private static int bossHealthRoom(Run run) {
        return run.dungeon() ? run.arena.rooms().layout.bossRoomId() : -1;
    }

    private void startBossHealth(Run run) {
        refreshBossHealth(run);
        if (run.bossHealthTimer == null && run.bossHealth.present()) {
            run.bossHealthTimer = MinecraftServer.getSchedulerManager().buildTask(() -> tickBossHealth(run))
                    .delay(TaskSchedule.tick(4)).repeat(TaskSchedule.tick(4)).schedule();
        }
    }

    private synchronized void tickBossHealth(Run run) {
        refreshBossHealth(run);
        if (!run.bossHealth.present()) stopBossHealth(run);
    }

    private void refreshBossHealth(Run run) {
        int room = bossHealthRoom(run);
        if (run.state != State.RUNNING
                || run.dungeon() && run.progress.state(room) != DungeonMapRoomState.ACTIVE) {
            run.bossHealth.clear();
            return;
        }
        var instance = run.instance();
        CombatMob boss = run.foes.values().stream()
                .filter(foe -> foe.room() == room && foe.entity() instanceof CombatMob)
                .map(foe -> (CombatMob) foe.entity())
                .filter(mob -> mob.getInstance() == instance && !mob.isDead() && !mob.isRemoved())
                .min(Comparator.comparingInt(Entity::getEntityId)).orElse(null);
        if (boss == null) {
            run.bossHealth.clear();
            return;
        }
        run.bossHealth.update(boss, run.members(), player -> {
            UUID id = player.getUuid();
            return player.isOnline() && player.getInstance() == instance && sameAccount(run, player)
                    && !run.leaving.contains(id) && !run.transfers.contains(id)
                    && (!run.dungeon() || !player.isDead() && player.getGameMode() != GameMode.SPECTATOR
                        && !run.revive.containsKey(id) && run.arena.rooms().roomAt(player.getPosition()) == room);
        });
    }

    private static void stopBossHealth(Run run) {
        var timer = run.bossHealthTimer;
        run.bossHealthTimer = null;
        if (timer != null) timer.cancel();
        run.bossHealth.clear();
    }

    /** 命中処理で確定した実ダメージを、参加者と同じ会場の登録済み敵だけから受け付ける。 */
    public synchronized boolean recordDamage(Player player, Entity enemy, float applied) {
        if (!Float.isFinite(applied) || applied <= 0 || enemy == null) return false;
        var run = participants.get(player.getUuid());
        if (run == null || run.state != State.RUNNING || run.instance() != player.getInstance()
                || !run.containsMember(player) || !sameAccount(run, player)) return false;
        var foe = run.foes.get(enemy.getUuid());
        if (foe == null || foe.entity() != enemy) return false;
        run.encounterDamage.merge(player.getUuid(), (double) applied, Double::sum);
        return true;
    }

    /** 実際に消費されたHPとシールドのみを、進行中の会場で個人別に集計する。 */
    public synchronized boolean recordTaken(Player target, double applied) {
        if (!Double.isFinite(applied) || applied <= 0) return false;
        var run = participants.get(target.getUuid());
        if (run == null || run.state != State.RUNNING || run.instance() != target.getInstance()
                || !run.containsMember(target) || !sameAccount(run, target)
                || target.getGameMode() == GameMode.SPECTATOR) return false;
        run.encounterTaken.merge(target.getUuid(), applied, Double::sum);
        return true;
    }

    /** 上限適用後の回復を、進行中の同一会場の正式な参加者同士だけに記録する。 */
    public synchronized boolean recordHealing(Player source, Player target, float applied) {
        if (!Float.isFinite(applied) || applied <= 0) return false;
        var run = participants.get(source.getUuid());
        if (run == null || run.state != State.RUNNING
                || run.instance() != source.getInstance() || source.getInstance() != target.getInstance()
                || participants.get(target.getUuid()) != run || !run.containsMember(source) || !run.containsMember(target)
                || !sameAccount(run, source) || !sameAccount(run, target)
                || source.getGameMode() == GameMode.SPECTATOR || target.getGameMode() == GameMode.SPECTATOR) return false;
        run.encounterHealing.merge(source.getUuid(), (double) applied, Double::sum);
        return true;
    }

    public boolean defeated(Entity entity, Player killer) {
        return defeated(entity.getInstance(), entity, killer);
    }

    public synchronized boolean defeated(Instance instance, Entity entity, Player killer) {
        Run run = byInstance.get(instance);
        if (run == null || run.state != State.RUNNING) return false;
        var foe = run.foes.remove(entity.getUuid());
        if (foe == null) return false;
        run.lastFoeDefeatPosition = entity.getPosition();
        run.lastFoeDefeated = entity.getUuid();
        run.lastFoeDefeatRoom = foe.room();
        if (run.dungeon()) {
            var room = run.arena.rooms().layout.rooms().get(foe.room());
            if (room.role() == DungeonLayout.RoomRole.NORMAL) {
                rollNormalKeyDrop(run, killer, entity.getPosition());
            }
        }
        if (foe.room() == bossHealthRoom(run) && run.bossHealth.present()) tickBossHealth(run);
        checkCleared(run, foe.room());
        return true;
    }

    private void rollNormalKeyDrop(Run run, Player killer, Pos position) {
        int foes = Math.max(1, run.remainingNormalFoes);
        run.remainingNormalFoes = Math.max(0, run.remainingNormalFoes - 1);
        int totalRem = run.remainingTreasureKeysToDrop + run.remainingEliteKeysToDrop;
        if (totalRem <= 0) return;
        var random = java.util.concurrent.ThreadLocalRandom.current();
        if (foes <= totalRem) {
            int dropNow = foes == 1 ? totalRem : 1;
            for (int i = 0; i < dropNow; i++) grantRandomKey(run, killer, position, random);
            return;
        }
        double chance = Math.min(1.0, (double) totalRem * 1.25 / foes);
        if (random.nextDouble() < chance) grantRandomKey(run, killer, position, random);
    }

    private void grantRandomKey(Run run, Player killer, Pos position, java.util.Random random) {
        int remT = run.remainingTreasureKeysToDrop;
        int remE = run.remainingEliteKeysToDrop;
        if (remT <= 0 && remE <= 0) return;
        DungeonKeyKind kind;
        if (remT > 0 && remE > 0) {
            kind = random.nextInt(remT + remE) < remT ? DungeonKeyKind.TREASURE : DungeonKeyKind.ELITE;
        } else {
            kind = remT > 0 ? DungeonKeyKind.TREASURE : DungeonKeyKind.ELITE;
        }
        if (kind == DungeonKeyKind.TREASURE) {
            run.remainingTreasureKeysToDrop--;
            run.treasureKeys++;
        } else {
            run.remainingEliteKeysToDrop--;
            run.eliteKeys++;
        }
        try {
            hooks.keyDropped(run, killer, kind, position);
        } catch (RuntimeException failed) {
            ServerExceptions.report("ChallengeRuns#keyDropped:" + run.id(), failed);
        }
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
        for (var edge : opened) {
            if (!run.progress.isKeyLocked(edge.toRoomId())) {
                rooms.gate(run.instance(), edge.id(), true);
            }
        }
        dungeonMapChanged.accept(run);
        hooks.progressed(run, run.stage());
        if (rooms.layout.rooms().get(room).role() == DungeonLayout.RoomRole.ELITE) {
            Set<String> exclude = new HashSet<>(chosenBlessingIds(run));
            for (var existing : run.blessingVotes.values()) {
                for (var choice : existing.choices) exclude.add(choice.id());
            }
            var choices = DungeonBossBlessing.pickChoices(java.util.concurrent.ThreadLocalRandom.current(), 3, exclude);
            run.blessingVotes.put(room, new EliteBlessingVote(room, choices));
            rooms.placeEliteAltar(run.instance(), room);
            try {
                hooks.eliteCleared(run, room);
            } catch (RuntimeException failed) {
                ServerExceptions.report("ChallengeRuns#eliteCleared:" + run.id(), failed);
            }
        }
        if (!opened.isEmpty()) tell(run, Notice.DOORS_OPENED, 0);
    }

    public synchronized Pos moved(Player player, Pos position) {
        Run run = participants.get(player.getUuid());
        if (!canMap(player, run) || run.state != State.RUNNING || run.transfers.contains(player.getUuid()))
            return position;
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
        if (run.progress.canEnter(room)
                && !(run.bossSkipping && room == rooms.layout.bossRoomId())) launch(run, room);
        return position;
    }

    private void recordRoomEntry(Run run, Player player, int room) {
        UUID id = player.getUuid();
        if (room < 0) run.currentRooms.remove(id);
        else if (!Objects.equals(run.currentRooms.put(id, room), room)) {
            protectEntry(run, player, ROOM_ENTRY_PROTECTION_TICKS);
        }
    }

    private void protectDungeonEntry(Run run, Player player) {
        if (run.state == State.RUNNING && player.isOnline() && !player.isDead() && canMap(player, run)) {
            recordRoomEntry(run, player, run.arena.rooms().roomAt(player.getPosition()));
        }
    }

    private void protectEntry(Run run, Player player, int ticks) {
        run.entryProtectionUntil.put(player.getUuid(), player.getAliveTicks() + ticks);
        try {
            hooks.roomEntryProtected(run, player, ticks);
        } catch (RuntimeException presentationFailed) {
            // 表示の失敗で無敵時間そのものを止めない。
            System.err.println("挑戦中の無敵表示を送信できません: " + run.id() + " / " + presentationFailed);
        }
    }

    /** カウントダウン中の演出用に、確定済みのダンジョン配置を返す。ダンジョン以外や未確定なら null。 */
    public synchronized DungeonLayout plannedLayout(Run run) {
        var arena = run == null ? null : run.arena;
        var rooms = arena == null ? null : arena.rooms();
        return rooms == null ? null : rooms.layout;
    }

    public synchronized boolean entryProtected(Run run, Player player) {
        UUID id = player.getUuid();
        return run.state == State.RUNNING && run.members.get(id) == player && run.instance() == player.getInstance()
                && (run.revive.containsKey(id)
                    || run.dungeon() && (run.transfers.contains(id) || run.emergencyJoining.contains(id))
                    || player.getAliveTicks() < run.entryProtectionUntil.getOrDefault(id, 0L));
    }

    public synchronized boolean death(Player player) {
        Run run = participants.get(player.getUuid());
        if (run == null
                || run.state != State.RUNNING
                || run.members.get(player.getUuid()) != player
                || player.getInstance() != run.instance()
                || !sameAccount(run, player)) return false;
        if (run.revive.containsKey(player.getUuid())) return true;
        int delay = Math.max(1, run.definition.reviveDelaySeconds());
        var pending = new PendingRevival(player, delay);
        run.revive.put(player.getUuid(), pending);
        player.setHealth((float) player.getAttributeValue(Attribute.MAX_HEALTH));
        DeathSpectate.prepareClientMode(player);
        player.setGameMode(GameMode.SPECTATOR);
        notifyRevivalStarted(run, player, pending.position, pending.seconds, pending.totalSeconds);
        return true;
    }

    private void confirmDeath(Run run, UUID id, PendingRevival pending) {
        if (pending.counted) return;
        pending.counted = true;
        run.encounterDeaths.merge(id, 1, Integer::sum);
        if (++run.deaths > run.definition.deathLimit()) finish(run, Outcome.DEFEAT);
    }

    private boolean exceedsDeathLimit(Run run, PendingRevival pending) {
        return !pending.counted && run.deaths >= run.definition.deathLimit();
    }

    private void reviveNormally(Run run, UUID id, PendingRevival pending) {
        Player player = run.members.get(id);
        if (player == null) {
            if (run.revive.remove(id, pending)) notifyRevivalEnded(run, pending.player, false);
            return;
        }
        if (!currentRevival(run, player, pending)) return;
        if (exceedsDeathLimit(run, pending)) {
            confirmDeath(run, id, pending);
            return;
        }

        pending.reviving = true;
        run.pending++;
        Pos targetPos = run.respawnPosition(id);
        DeathSpectate.end(player);
        try {
            var transfer = player.teleport(targetPos);
            if (transfer.isDone()) {
                transfer.whenComplete((ignored, error) -> completeNormalRevival(run, player, pending, targetPos, error));
            } else {
                transfer.whenComplete((ignored, error) -> main(() -> completeNormalRevival(run, player, pending, targetPos, error)));
            }
        } catch (RuntimeException error) {
            completeNormalRevival(run, player, pending, targetPos, error);
        }
    }

    private synchronized void completeNormalRevival(Run run, Player player, PendingRevival pending, Pos targetPos, Throwable error) {
        run.pending--;
        UUID id = player.getUuid();
        try {
            if (!currentRevival(run, player, pending)) {
                if (error != null) ServerExceptions.report("ChallengeRuns#completeNormalRevival", error);
                return;
            }
            if (exceedsDeathLimit(run, pending)) {
                if (error != null) ServerExceptions.report("ChallengeRuns#completeNormalRevival", error);
                confirmDeath(run, id, pending);
                return;
            }
            if (error != null) {
                failure(run, error);
                return;
            }
            GameMode mode = run.returns.get(id).mode();
            if (!player.getPosition().samePoint(targetPos) || !player.setGameMode(mode) || player.getGameMode() != mode) {
                failure(run, new IllegalStateException("挑戦の通常復帰先とゲームモードを確定できません"));
                return;
            }
            if (!currentRevival(run, player, pending)) return;
            player.setHealth((float) player.getAttributeValue(Attribute.MAX_HEALTH));
            confirmDeath(run, id, pending);
            if (run.state != State.RUNNING) return;
            if (run.dungeon()) {
                run.currentRooms.put(id, run.respawnRoomId(id));
                protectEntry(run, player, ROOM_ENTRY_PROTECTION_TICKS);
            } else {
                protectEntry(run, player, BOSS_REVIVAL_PROTECTION_TICKS);
            }
            if (run.revive.remove(id, pending)) notifyRevivalEnded(run, player, true);
        } catch (RuntimeException errorDuringRevival) {
            failure(run, errorDuringRevival);
        } finally {
            pending.reviving = false;
            reclaim(run);
        }
    }

    public synchronized Pos revivalPosition(Player player) {
        Run run = participants.get(player.getUuid());
        var pending = run == null ? null : run.revive.get(player.getUuid());
        return pending != null && pending.player == player ? pending.position : null;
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
        DeathSpectate.end(player);
        try {
            var teleport = player.teleport(pending.position);
            if (!teleport.isDone()) {
                teleport.cancel(false);
                return false;
            }
            if (teleport.isCompletedExceptionally()) {
                ServerExceptions.observe("ChallengeRuns#reviveWithSkill", teleport);
                return false;
            }
            if (!player.getPosition().samePoint(pending.position)
                    || !currentRevival(run, player, pending)) return false;
            if (!player.setGameMode(pending.mode) || !currentRevival(run, player, pending)) return false;
            player.setHealth((float) player.getAttributeValue(Attribute.MAX_HEALTH));
            if (!run.revive.remove(id, pending)) return false;
            // スキル蘇生は通常マップ同様、スキル側が回復・演出を完結させるため通常復帰扱いにしない。
            notifyRevivalEnded(run, player, false);
            return true;
        } finally {
            pending.reviving = false;
        }
    }

    private PendingRevival pendingRevival(Run run, Player player) {
        var pending = run == null ? null : run.revive.get(player.getUuid());
        return pending != null && pending.player == player && pending.mode != GameMode.SPECTATOR
                && pending.seconds > 0 && !pending.reviving && player.getGameMode() == GameMode.SPECTATOR
                && currentRevival(run, player, pending) ? pending : null;
    }

    private boolean currentRevival(Run run, Player player, PendingRevival pending) {
        UUID id = player.getUuid();
        return run.state == State.RUNNING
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
                || run.state != State.RUNNING
                || run.instance() == null
                || player.getInstance() == run.instance()) return false;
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
        UUID id = player.getUuid();
        Run run = participants.get(id);
        if (run == null
                || !sameAccount(run, player)
                || run.state != State.RUNNING
                || !run.reconnectSeconds.containsKey(id)) return false;
        // ボスの復活待ちを引き継ぐ接続では、会場へ戻る前に観戦状態へ戻す。
        if (run.revive.containsKey(id)) {
            DeathSpectate.prepareClientMode(player);
            if (player.getGameMode() != GameMode.SPECTATOR && !player.setGameMode(GameMode.SPECTATOR)) {
                DeathSpectate.end(player, false);
                return false;
            }
        }
        run.evacuations.remove(id);
        run.reconnectSeconds.remove(id);
        synchronized (run) {
            run.members.put(id, player);
        }
        boolean transferred = transferExtra(run, player, run.spawn(), true);
        if (transferred) {
            var pending = run.revive.get(id);
            if (pending != null && pending.seconds > 0) {
                notifyRevivalTick(run, player, pending.seconds, pending.totalSeconds);
            }
        } else if (run.revive.containsKey(id)) {
            DeathSpectate.end(player, false);
        }
        return transferred;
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
        // この再入場ボタンを処理済みにし、失敗しても新規挑戦の申込みに流さない。
        transferExtra(run, player, run.spawn(), true, true);
        return true;
    }

    public synchronized DungeonRooms dungeonRooms(Run run) {
        return run != null && run.dungeon() ? run.arena.rooms() : null;
    }

    public synchronized boolean isRoomKeyLocked(Run run, int roomId) {
        return run != null && run.progress != null && run.progress.isKeyLocked(roomId);
    }

    public synchronized UnlockGateResult tryUnlockGate(Player player, int connection) {
        Run run = participants.get(player.getUuid());
        if (run == null || run.state != State.RUNNING || !run.dungeon() || !run.containsMember(player)
                || player.getInstance() != run.instance()) return UnlockGateResult.INVALID;
        var rooms = run.arena.rooms();
        if (connection < 0 || connection >= rooms.layout.connections().size()) return UnlockGateResult.INVALID;
        var edge = rooms.layout.connections().get(connection);
        int toRoom = edge.toRoomId();
        if (!run.progress.isKeyLocked(toRoom)) return UnlockGateResult.NOT_LOCKED;
        if (run.progress.state(toRoom) == DungeonMapRoomState.LOCKED) return UnlockGateResult.PARENT_LOCKED;
        if (run.unlockingConnections.contains(connection)) return UnlockGateResult.BUSY;
        var role = rooms.layout.rooms().get(toRoom).role();
        boolean isTreasure = role == DungeonLayout.RoomRole.TREASURE;
        boolean isElite = role == DungeonLayout.RoomRole.ELITE;
        if (!isTreasure && !isElite) return UnlockGateResult.NOT_LOCKED;
        if (isTreasure && run.treasureKeys <= 0) return UnlockGateResult.NO_KEY;
        if (isElite && run.eliteKeys <= 0) return UnlockGateResult.NO_KEY;
        if (isTreasure) run.treasureKeys--;
        else run.eliteKeys--;
        run.unlockingConnections.add(connection);
        run.progress.unlockKey(toRoom);
        rooms.animateGateOpen(run.instance(), connection, () -> main(() -> {
            synchronized (this) {
                run.unlockingConnections.remove(connection);
                dungeonMapChanged.accept(run);
            }
        }));
        return UnlockGateResult.UNLOCKED;
    }

    public synchronized boolean setRespawnRoom(Player player, int roomId) {
        Run run = participants.get(player.getUuid());
        if (run == null || run.state != State.RUNNING || !run.dungeon() || !run.containsMember(player)
                || player.getInstance() != run.instance()) return false;
        var rooms = run.arena.rooms();
        if (roomId < 0 || roomId >= rooms.layout.rooms().size()
                || rooms.layout.rooms().get(roomId).role() != DungeonLayout.RoomRole.REST) return false;
        run.customRespawns.put(player.getUuid(), rooms.restRespawnPosition(roomId));
        run.customRespawnRooms.put(player.getUuid(), roomId);
        return true;
    }

    public synchronized boolean claimTreasure(Player player, int roomId) {
        Run run = participants.get(player.getUuid());
        if (run == null || (run.state != State.RUNNING && run.state != State.RESULT) || !run.dungeon()
                || !run.containsMember(player) || player.getInstance() != run.instance()) return false;
        var rooms = run.arena.rooms();
        if (roomId < 0 || roomId >= rooms.layout.rooms().size()
                || rooms.layout.rooms().get(roomId).role() != DungeonLayout.RoomRole.TREASURE) return false;
        return run.claimedTreasures.computeIfAbsent(roomId, ignored -> new HashSet<>()).add(player.getUuid());
    }

    public synchronized boolean hasClaimedTreasure(Player player, int roomId) {
        Run run = participants.get(player.getUuid());
        if (run == null) return false;
        var set = run.claimedTreasures.get(roomId);
        return set != null && set.contains(player.getUuid());
    }

    public synchronized Set<String> chosenBlessingIds(Run run) {
        if (run == null) return Set.of();
        Set<String> ids = new HashSet<>();
        for (var b : run.bossBlessings) ids.add(b.id());
        return Set.copyOf(ids);
    }

    public synchronized DungeonBossBlessing.Modifiers bossModifiers(Run run) {
        if (run == null || run.bossBlessings.isEmpty()) return DungeonBossBlessing.Modifiers.IDENTITY;
        return DungeonBossBlessing.Modifiers.combine(run.bossBlessings);
    }

    public synchronized boolean canForceConfirmBlessing(Run run, Player player) {
        if (run == null || player == null || run.state != State.RUNNING) return false;
        var voters = activeVoters(run);
        if (voters.size() <= 1) return false;
        boolean leaderPresent = voters.stream().anyMatch(m -> m.getUuid().equals(run.leader.getUuid()));
        if (leaderPresent) return player.getUuid().equals(run.leader.getUuid());
        return voters.getFirst().getUuid().equals(player.getUuid());
    }

    public synchronized BlessingAltarView blessingAltarView(Run run, int roomId) {
        if (run == null || run.state != State.RUNNING) return null;
        var vote = run.blessingVotes.get(roomId);
        if (vote == null) return null;
        var voters = activeVoters(run);
        var filtered = activeVotes(voters, vote);
        return new BlessingAltarView(roomId, vote.choices, filtered, vote.resolved, Math.max(1, voters.size()));
    }

    public synchronized BlessingVoteOutcome voteBlessing(Player player, int roomId, String blessingId) {
        Run run = participants.get(player.getUuid());
        if (run == null || run.state != State.RUNNING || !run.dungeon() || !run.containsMember(player)
                || player.getInstance() != run.instance() || run.leaving.contains(player.getUuid())) {
            return new BlessingVoteOutcome(false, null, false);
        }
        var vote = run.blessingVotes.get(roomId);
        if (vote == null || vote.resolved != null) return new BlessingVoteOutcome(false, null, false);
        boolean valid = vote.choices.stream().anyMatch(c -> c.id().equals(blessingId));
        if (!valid) return new BlessingVoteOutcome(false, null, false);
        if (blessingId.equals(vote.votes.get(player.getUuid()))) {
            // 既に同一祝福へ投票済みの再クリックはスパム防止のため無視する
            return new BlessingVoteOutcome(false, null, false);
        }
        vote.votes.put(player.getUuid(), blessingId);
        var voters = activeVoters(run);
        var filtered = activeVotes(voters, vote);
        if (filtered.size() >= Math.max(1, voters.size())) {
            return finalizeBlessingVote(run, vote, voters);
        }
        return new BlessingVoteOutcome(true, null, false);
    }

    public synchronized BlessingVoteOutcome forceFinalizeBlessing(Player player, int roomId) {
        Run run = participants.get(player.getUuid());
        if (run == null || run.state != State.RUNNING || !run.dungeon() || !run.containsMember(player)
                || !canForceConfirmBlessing(run, player) || player.getInstance() != run.instance()) {
            return new BlessingVoteOutcome(false, null, false);
        }
        var vote = run.blessingVotes.get(roomId);
        var voters = activeVoters(run);
        if (vote == null || vote.resolved != null || activeVotes(voters, vote).isEmpty()) {
            return new BlessingVoteOutcome(false, null, false);
        }
        return finalizeBlessingVote(run, vote, voters);
    }

    private BlessingVoteOutcome finalizeBlessingVote(Run run, EliteBlessingVote vote, List<Player> voters) {
        var filtered = activeVotes(voters, vote);
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (var c : vote.choices) counts.put(c.id(), 0);
        for (var chosenId : filtered.values()) counts.merge(chosenId, 1, Integer::sum);
        int maxVotes = counts.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        List<DungeonBossBlessing> leaders = vote.choices.stream()
                .filter(c -> counts.getOrDefault(c.id(), 0) == maxVotes)
                .toList();
        DungeonBossBlessing selected;
        UUID tieBreaker = voters.stream().anyMatch(m -> m.getUuid().equals(run.leader.getUuid()))
                ? run.leader.getUuid() : (voters.isEmpty() ? null : voters.getFirst().getUuid());
        String leaderChoice = tieBreaker == null ? null : filtered.get(tieBreaker);
        if (leaders.size() == 1) {
            selected = leaders.getFirst();
        } else if (leaderChoice != null && leaders.stream().anyMatch(c -> c.id().equals(leaderChoice))) {
            selected = leaders.stream().filter(c -> c.id().equals(leaderChoice)).findFirst().orElse(leaders.getFirst());
        } else {
            selected = leaders.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(leaders.size()));
        }
        vote.resolved = selected;
        run.bossBlessings.add(selected);
        var rooms = run.arena.rooms();
        var opened = run.progress.completeEliteBlessing(vote.roomId);
        boolean bossUnlocked = false;
        for (var edge : opened) {
            if (!run.progress.isKeyLocked(edge.toRoomId())) {
                rooms.gate(run.instance(), edge.id(), true);
                if (edge.toRoomId() == rooms.layout.bossRoomId()) bossUnlocked = true;
            }
        }
        dungeonMapChanged.accept(run);
        return new BlessingVoteOutcome(true, selected, bossUnlocked);
    }

    private List<Player> activeVoters(Run run) {
        var list = new ArrayList<Player>();
        for (var m : run.members.values()) {
            if (m.isOnline() && m.getInstance() == run.instance() && !run.leaving.contains(m.getUuid())) {
                list.add(m);
            }
        }
        return list;
    }

    private static Map<UUID, String> activeVotes(List<Player> voters, EliteBlessingVote vote) {
        var result = new LinkedHashMap<UUID, String>();
        for (var m : voters) {
            String choice = vote.votes.get(m.getUuid());
            if (choice != null) result.put(m.getUuid(), choice);
        }
        return Map.copyOf(result);
    }

    public synchronized List<AltarGuide> altarGuides(Run run) {
        if (runs.get(run.id()) != run || !run.dungeon() || run.state() != State.RUNNING) return List.of();
        var rooms = run.arena.rooms();
        var voters = activeVoters(run);
        int totalVoters = Math.max(1, voters.size());
        var list = new ArrayList<AltarGuide>();
        for (var vote : run.blessingVotes.values()) {
            Pos base = rooms.eliteAltarPosition(vote.roomId);
            if (base == null) continue;
            int voted = activeVotes(voters, vote).size();
            list.add(new AltarGuide(vote.roomId, base.add(0, 1.5, 0), voted, totalVoters,
                    vote.resolved == null ? null : vote.resolved.name()));
        }
        return List.copyOf(list);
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
        public static MapCorridor snapshot(DungeonMapLayoutPlanner.CorridorPlacement corridor,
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

    public record RoomGuide(int number, Pos position, DungeonLayout.RoomRole role, DungeonMapRoomState state) {}

    public record GateGuide(int connectionId, Pos position, DungeonLayout.RoomRole role, boolean hasKey) {}

    public synchronized List<GateGuide> gateGuides(Run run) {
        if (runs.get(run.id()) != run || !run.dungeon() || run.progress == null
                || run.state() != State.RUNNING) return List.of();
        var rooms = run.arena.rooms();
        var guides = new ArrayList<GateGuide>();
        for (var edge : rooms.layout.connections()) {
            int toRoom = edge.toRoomId();
            if (!run.progress.isKeyLocked(toRoom)) continue;
            if (run.progress.state(toRoom) == DungeonMapRoomState.LOCKED) continue;
            var role = rooms.layout.rooms().get(toRoom).role();
            if (role != DungeonLayout.RoomRole.TREASURE && role != DungeonLayout.RoomRole.ELITE) continue;
            boolean hasKey = role == DungeonLayout.RoomRole.TREASURE ? run.treasureKeys > 0 : run.eliteKeys > 0;
            guides.add(new GateGuide(edge.id(), rooms.gateDisplayPosition(edge.id()), role, hasKey));
        }
        return List.copyOf(guides);
    }

    /** 地図と同じ状態から、読み込み済み部屋に出す案内の座標を返す。 */
    public synchronized List<RoomGuide> roomGuides(Run run) {
        if (runs.get(run.id()) != run || !run.dungeon() || run.progress == null
                || run.state() != State.RUNNING && run.state() != State.RESULT) return List.of();
        var rooms = run.arena.rooms();
        var guides = new ArrayList<RoomGuide>();
        double y = Math.min(rooms.layout.baseY() + 4.6, rooms.layout.baseY() + rooms.layout.roomHeight() - 1.5);
        for (var room : rooms.layout.rooms()) {
            var center = rooms.center(room.id());
            var anchor = rooms.foes(room.id()).stream().map(DungeonRooms.Foe::position)
                    .min(java.util.Comparator.comparingDouble(pos -> Math.abs(pos.x() - center.x())
                            + Math.abs(pos.z() - center.z()))).orElse(center);
            guides.add(new RoomGuide(guides.size() + 1, anchor.withY(y), room.role(), run.progress.state(room.id())));
        }
        return List.copyOf(guides);
    }

    public record DungeonMap(List<MapRoom> rooms, int currentRoom, long cooldown,
                             List<MapCorridor> corridors) {}

    /** ダンジョン地図の表示側へ、部屋の状態と扉を更新した後に通知する。 */
    public synchronized void onDungeonMapChanged(Consumer<Run> listener) {
        dungeonMapChanged = dungeonMapChanged.andThen(listener);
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

    public synchronized CompletableFuture<SkipResult> skipDungeonToBoss(Player player) {
        UUID id = player.getUuid();
        Run run = participants.get(id);
        if (run == null || run.definition().type() != ChallengeType.DUNGEON) {
            return CompletableFuture.completedFuture(SkipResult.NOT_IN_DUNGEON);
        }
        if (!run.dungeon() || run.progress == null || !canMap(player, run) || run.state != State.RUNNING
                || player.isDead() || run.transfers.contains(id) || run.leaving.contains(id)
                || run.emergencyJoining.contains(id) || run.emergencyTransferring || run.bossSkipping) {
            return CompletableFuture.completedFuture(SkipResult.INVALID_STATE);
        }
        var rooms = run.arena.rooms();
        int bossRoomId = rooms.layout.bossRoomId();
        var bossState = run.progress.state(bossRoomId);
        if (bossState == DungeonMapRoomState.ACTIVE || bossState == DungeonMapRoomState.CLEARED) {
            return CompletableFuture.completedFuture(SkipResult.ALREADY_IN_BOSS);
        }
        Pos landing = rooms.entranceLanding(bossRoomId);
        Pos center = rooms.center(bossRoomId);
        Pos destination = landing != null ? landing : center;
        if (landing != null && (center.x() != landing.x() || center.z() != landing.z())) {
            float yaw = (float) Math.toDegrees(Math.atan2(landing.x() - center.x(), center.z() - landing.z()));
            destination = landing.withYaw(yaw).withPitch(0f);
        } else {
            destination = destination.withView(player.getPosition().yaw(), player.getPosition().pitch());
        }
        run.bossSkipping = true;
        run.transfers.add(id);
        run.pending++;
        var done = new CompletableFuture<SkipResult>();
        var instance = run.instance();
        var target = destination;
        try {
            if (instance.isChunkLoaded(target)) {
                player.teleport(target).whenComplete((ignored, error) ->
                        main(() -> completeDungeonSkip(run, player, bossRoomId, error, done)));
            } else {
                instance.loadChunk(target).whenComplete((chunk, loadError) -> main(() -> {
                    if (loadError != null) {
                        completeDungeonSkip(run, player, bossRoomId, loadError, done);
                        return;
                    }
                    synchronized (this) {
                        if (run.state != State.RUNNING || !run.dungeon() || run.progress == null
                                || !canMap(player, run) || player.isDead() || run.leaving.contains(id)
                                || run.emergencyJoining.contains(id)) {
                            completeDungeonSkip(run, player, bossRoomId, null, done);
                            return;
                        }
                        var currentBossState = run.progress.state(bossRoomId);
                        if (currentBossState == DungeonMapRoomState.ACTIVE
                                || currentBossState == DungeonMapRoomState.CLEARED) {
                            completeDungeonSkip(run, player, bossRoomId, null, done);
                            return;
                        }
                        try {
                            player.teleport(target).whenComplete((ignored, error) ->
                                    main(() -> completeDungeonSkip(run, player, bossRoomId, error, done)));
                        } catch (RuntimeException failure) {
                            completeDungeonSkip(run, player, bossRoomId, failure, done);
                        }
                    }
                }));
            }
        } catch (RuntimeException failure) {
            run.bossSkipping = false;
            run.transfers.remove(id);
            run.pending--;
            done.completeExceptionally(failure);
            reclaim(run);
        }
        return done;
    }

    private synchronized void completeDungeonSkip(Run run, Player player, int bossRoomId,
                                                  Throwable error, CompletableFuture<SkipResult> done) {
        UUID id = player.getUuid();
        run.bossSkipping = false;
        run.transfers.remove(id);
        run.pending--;
        try {
            if (error != null) {
                done.completeExceptionally(error);
                return;
            }
            if (run.state != State.RUNNING || !run.dungeon() || run.progress == null || !canMap(player, run)
                    || player.isDead() || run.leaving.contains(id) || run.emergencyJoining.contains(id)) {
                done.complete(SkipResult.INVALID_STATE);
                return;
            }
            var bossState = run.progress.state(bossRoomId);
            if (bossState == DungeonMapRoomState.ACTIVE || bossState == DungeonMapRoomState.CLEARED) {
                done.complete(SkipResult.ALREADY_IN_BOSS);
                return;
            }
            var rooms = run.arena.rooms();
            // スキップ時に未制圧の雑魚部屋に残る生存モブを、討伐報酬やログを出さずに除去する。
            var iterator = run.foes.entrySet().iterator();
            while (iterator.hasNext()) {
                var foe = iterator.next().getValue();
                if (foe.room() != bossRoomId) {
                    foe.entity().remove();
                    iterator.remove();
                }
            }
            run.emergencyInvitations.values().removeIf(target -> target != bossRoomId);
            run.blessingVotes.clear();
            var opened = run.progress.skipToBoss();
            for (var room : rooms.layout.rooms()) {
                if (room.id() != rooms.layout.startRoomId() && room.id() != bossRoomId) {
                    rooms.entrance(run.instance(), room.id(), true);
                }
            }
            for (var edge : opened) rooms.gate(run.instance(), edge.id(), true);
            recordRoomEntry(run, player, bossRoomId);
            launch(run, bossRoomId);
            hooks.progressed(run, run.stage());
            done.complete(SkipResult.SKIPPED);
        } catch (RuntimeException failure) {
            done.completeExceptionally(failure);
        } finally {
            reclaim(run);
        }
    }

    public synchronized boolean teleportToClearedRoom(Player player, Run run, int room) {
        if (!canMap(player, run) || run.progress.state(room) != DungeonMapRoomState.CLEARED
                || run.progress.state(run.arena.rooms().roomAt(player.getPosition())) == DungeonMapRoomState.ACTIVE)
            return false;
        Pos destination = run.arena.rooms().clearedDestination(run.instance(), room);
        if (destination == null) return false;
        ServerExceptions.observe("ChallengeRuns#teleportToClearedRoom", player.teleport(destination));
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
                            (v, e) -> {
                                if (e != null) ServerExceptions.report("ChallengeRuns#emergency", e);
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
                                        });
                            });
        } catch (RuntimeException failure) {
            run.emergencyTransferring = false;
            run.pending--;
            done.completeExceptionally(failure);
        }
        return done;
    }

    public synchronized boolean joinEmergency(Player player, Run run, int room) {
        UUID id = player.getUuid();
        if (!canJoinEmergency(player, run, room) || !run.emergencyJoining.add(id)) return false;
        run.pending++;
        try {
            player.teleport(run.arena.rooms().center(room))
                    .whenComplete((ignored, failure) -> main(() -> completeEmergencyJoin(player, run, room, failure)));
        } catch (RuntimeException failure) {
            completeEmergencyJoin(player, run, room, failure);
        }
        return true;
    }

    private boolean canJoinEmergency(Player player, Run run, int room) {
        UUID id = player.getUuid();
        return canMap(player, run) && run.state == State.RUNNING && !player.isDead()
                && !run.leaving.contains(id) && !run.transfers.contains(id)
                && emergencyTarget(run, room) && Objects.equals(run.emergencyInvitations.get(id), room);
    }

    private synchronized void completeEmergencyJoin(Player player, Run run, int room, Throwable failure) {
        if (failure != null) ServerExceptions.report("ChallengeRuns#completeEmergencyJoin", failure);
        UUID id = player.getUuid();
        run.emergencyJoining.remove(id);
        run.pending--;
        try {
            if (failure == null) {
                if (run.members.get(id) == player) {
                    run.emergencyInvitations.remove(id, room);
                    protectDungeonEntry(run, player);
                }
            } else if (player.isOnline() && canJoinEmergency(player, run, room)) {
                hooks.notice(player, Notice.EMERGENCY_JOIN_FAILED, 0);
            }
        } finally {
            reclaim(run);
        }
    }

    public synchronized boolean returnGate(Player player) {
        UUID id = player.getUuid();
        Run run = participants.get(id);
        if (run == null || !run.dungeon() || run.members.get(id) != player
                || player.getInstance() != run.instance()
                || run.state != State.RUNNING && run.state != State.RESULT) return false;
        if (run.leaving.contains(id) || run.transfers.contains(id)) return true;
        var back = returnDestination(run, id);
        if (back == null || back.instance() == run.instance()) {
            hooks.notice(player, Notice.RETURN_FAILED, 0);
            return true;
        }

        run.leaving.add(id);
        run.bossHealth.remove(player);
        run.pending++;
        try {
            player.setInstance(back.instance(), back.position()).whenComplete((ignored, error) -> {
                if (error != null) ServerExceptions.report("ChallengeRuns#returnGate", error);
                main(() -> finishGateReturn(run, player, back));
            });
        } catch (RuntimeException failed) {
            ServerExceptions.report("ChallengeRuns#returnGate", failed);
            finishGateReturn(run, player, back);
        }
        return true;
    }

    private synchronized void finishGateReturn(Run run, Player player, Return destination) {
        var id = player.getUuid();
        if (!run.leaving.remove(id)) return;
        run.pending--;
        try {
            if (run.members.get(id) != player || participants.get(id) != run || !player.isOnline()) return;
            if (player.getInstance() != destination.instance()) {
                if (run.state == State.RUNNING || run.state == State.RESULT)
                    hooks.notice(player, Notice.RETURN_FAILED, 0);
                return;
            }
            DeathSpectate.end(player);
            player.setGameMode(destination.mode());
            if (run.state == State.RUNNING) run.gateUsers.add(id);
            depart(player, false);
            hooks.notice(player, Notice.RETURNED, 0);
        } finally {
            reclaim(run);
        }
    }

    private void remember(Run run, Player p) {
        run.evacuations.remove(p.getUuid());
        run.spectatorReturns.remove(p.getUuid());
        participants.put(p.getUuid(), run);
        run.returns.put(p.getUuid(), new Return(p.getInstance(), p.getPosition(), p.getGameMode()));
    }

    private boolean transferExtra(Run run, Player player, Pos destination, boolean rejoined) {
        return transferExtra(run, player, destination, rejoined, false);
    }

    private boolean transferExtra(Run run, Player player, Pos destination, boolean rejoined, boolean gateRejoin) {
        UUID id = player.getUuid();
        run.pending++;
        run.transfers.add(id);
        try {
            player.setInstance(run.instance(), destination).whenComplete((ignored, error) ->
                    main(() -> finishExtraTransfer(run, player, rejoined, gateRejoin, error)));
            return true;
        } catch (RuntimeException error) {
            finishExtraTransfer(run, player, rejoined, gateRejoin, error);
            return false;
        }
    }

    private synchronized void finishExtraTransfer(Run run, Player player, boolean rejoined,
                                                  boolean gateRejoin, Throwable error) {
        if (error != null) ServerExceptions.report("ChallengeRuns#finishExtraTransfer", error);
        UUID id = player.getUuid();
        if (!run.transfers.remove(id)) return;
        run.pending--;
        try {
            if (error != null) {
                if (participants.get(id) != run) return;
                boolean restoreGate = gateRejoin && run.state == State.RUNNING
                        && run.members.get(id) == player && player.isOnline() && sameAccount(run, player)
                        && player.getInstance() != run.instance();
                depart(player, false);
                if (restoreGate && run.state == State.RUNNING) run.gateUsers.add(id);
                hooks.notice(player, Notice.TRANSFER_FAILED, 0);
            } else if (!run.members.containsKey(id) && !run.spectators.contains(id)) {
                evacuate(run, player);
            } else if (rejoined && run.state == State.RUNNING && sameAccount(run, player)) {
                if (gateRejoin) protectDungeonEntry(run, player);
                if (run.bossHealth.present()) refreshBossHealth(run);
                hooks.rejoined(run, player);
                if (gateRejoin) hooks.notice(player, Notice.GATE_REJOINED, 0);
            } else if (rejoined && run.state == State.RESULT && run.outcome == Outcome.VICTORY
                    && !run.dungeon()) {
                recoverVictoryParticipants(run);
            }
        } finally {
            reclaim(run);
        }
    }

    private void depart(Player player, boolean disconnected) {
        Run run = participants.get(player.getUuid());
        if (run == null) {
            if (disconnected) runs.values().forEach(r -> r.gateUsers.remove(player.getUuid()));
            return;
        }
        UUID id = player.getUuid();
        run.bossHealth.remove(player);
        run.emergencyInvitations.remove(id);
        run.currentRooms.remove(id);
        run.entryProtectionUntil.remove(id);
        if (run.spectators.remove(id)) {
            if (disconnected) {
                run.evacuations.remove(id);
                clearDepartedState(run, id);
            } else {
                evacuate(run, player);
            }
            return;
        }
        synchronized (run) {
            run.members.remove(player.getUuid());
        }
        var pending = run.revive.get(id);
        if (run.state == State.RUNNING && pending != null) confirmDeath(run, id, pending);
        if (disconnected
                && run.state == State.RUNNING
                && !run.dungeon() && pending != null) {
            int grace = pending.seconds;
            if (grace > 0) {
                run.reconnectSeconds.put(id, grace);
                return;
            }
        }
        run.reconnectSeconds.remove(id);
        var removedRevival = run.revive.remove(player.getUuid());
        if (removedRevival != null) notifyRevivalEnded(run, player, false);
        if (!disconnected) evacuate(run, player);
        else {
            run.evacuations.remove(id);
            clearDepartedState(run, id);
        }
        if (run.members().isEmpty() && run.reconnectSeconds.isEmpty()
                || run.state == State.PREPARING
                || run.state == State.COUNTDOWN) {
            if (run.outcome == null) finish(run, Outcome.ABANDONED);
            else beginClose(run);
            return;
        }
        // 離脱者の未確定票を除外し、残存メンバー全員が投票済みなら自動確定させる
        if (run.state == State.RUNNING && run.dungeon() && !run.blessingVotes.isEmpty()) {
            var voters = activeVoters(run);
            for (var vote : List.copyOf(run.blessingVotes.values())) {
                if (vote.resolved != null) continue;
                vote.votes.remove(id);
                if (!voters.isEmpty() && activeVotes(voters, vote).size() >= voters.size()) {
                    var outcome = finalizeBlessingVote(run, vote, voters);
                    if (outcome.resolved() != null) {
                        try {
                            hooks.blessingResolved(run, vote.roomId, outcome.resolved(), outcome.bossUnlocked());
                        } catch (RuntimeException failed) {
                            ServerExceptions.report("ChallengeRuns#blessingResolved:" + run.id(), failed);
                        }
                    }
                }
            }
        }
        try {
            hooks.memberDeparted(run, player);
        } catch (RuntimeException failed) {
            ServerExceptions.report("ChallengeRuns#memberDeparted:" + run.id(), failed);
        }
    }

    public synchronized void stop(Run run) {
        if (run.outcome != null) beginClose(run);
        else finish(run, Outcome.STOPPED);
    }

    /** 勝敗を問わず、戦績マップを守る ChallengeRuns モニター上で現時点の戦績スナップショットを返す。 */
    public synchronized VictorySummary telemetrySummary(Run run) {
        if (run == null) return null;
        if (run.victorySummary != null) return run.victorySummary;
        long elapsed = elapsedSeconds(run);
        return new VictorySummary(elapsed, run.encounterDamage, run.encounterDeaths, run.encounterHealing,
                run.encounterTaken, run.resultRoster);
    }

    public synchronized void finish(Run run, Outcome outcome) {
        if (run.outcome != null || runs.get(run.id) != run) return;
        run.outcome = outcome;
        if (outcome == Outcome.VICTORY) {
            long elapsed = elapsedSeconds(run);
            run.victorySummary = new VictorySummary(elapsed, run.encounterDamage, run.encounterDeaths, run.encounterHealing,
                    run.encounterTaken, run.resultRoster);
        }
        run.state = State.RESULT;
        stopBossHealth(run);
        if (!run.ready.isDone())
            run.ready.completeExceptionally(new IllegalStateException("挑戦を開始できません: " + outcome));
        for (var foe : run.foes.values()) foe.entity().remove();
        run.foes.clear();
        boolean win = outcome == Outcome.VICTORY;
        run.seconds = run.dungeon() ? 30 : 15;
        try {
            if (win) recoverVictoryParticipants(run);
            if (win && run.dungeon()) run.instance().setBlock(run.rewardPosition(), Block.CHEST);
            hooks.resolved(
                    run,
                    outcome,
                    win ? run.members().stream().filter(hooks::isCurrent).toList() : List.of());
        } finally {
            if (!win) beginClose(run);
        }
    }

    /** 勝利時に復帰待ちだった参加者を、報酬前に会場の開始地点へ戻す。 */
    private void recoverVictoryParticipants(Run run) {
        Instance arena = run.instance();
        for (var entry : List.copyOf(run.revive.entrySet())) {
            var pending = entry.getValue();
            UUID id = entry.getKey();
            var player = run.members.get(id);
            if (arena == null || player == null || player.getInstance() != arena || !player.isOnline()
                    || participants.get(id) != run
                    || !sameAccount(run, player) || run.leaving.contains(id)) continue;
            try {
                DeathSpectate.end(player);
                if (!player.setGameMode(pending.mode)) continue;
                player.setHealth((float) player.getAttributeValue(Attribute.MAX_HEALTH));
                if (run.revive.remove(id, pending)) notifyRevivalEnded(run, player, true);
                // 開始地点へ戻せない場合も、会場内で移動と報酬の操作ができるようにする。
                var spawn = run.spawn();
                if (arena.isChunkLoaded(spawn))
                    ServerExceptions.observe("ChallengeRuns#recoverVictoryParticipants", player.teleport(spawn));
            } catch (RuntimeException unavailable) {
                System.err.println("勝利後の復帰を処理できません: " + run.id + " / " + unavailable);
            }
        }
    }

    private void failure(Run run, Throwable error) {
        ServerExceptions.report("ChallengeRuns#failure:" + run.id, error);
        run.ready.completeExceptionally(error);
        if (run.outcome == null) finish(run, Outcome.FAILED);
        else reclaim(run);
    }

    private void beginClose(Run run) {
        if (run.state == State.CLOSED) return;
        boolean resultEnded = run.state == State.RESULT && run.victorySummary != null;
        run.state = State.CLOSING;
        if (resultEnded) hooks.resultCountdown(run, 0);
        for (var entry : List.copyOf(run.revive.entrySet())) {
            if (run.revive.remove(entry.getKey(), entry.getValue())) {
                Player member = run.members.getOrDefault(entry.getKey(), entry.getValue().player);
                notifyRevivalEnded(run, member, false);
            }
        }
        stopBossHealth(run);
        reclaim(run);
    }

    private void evacuate(Run run, Player p) {
        UUID id = p.getUuid();
        if (run.transfers.contains(id) || run.leaving.contains(id)) {
            run.evacuations.add(id);
            return;
        }
        Return back = run.returns.get(id);
        if (!p.isOnline() || run.instance() == null || p.getInstance() != run.instance()) {
            run.evacuations.remove(id);
            clearDepartedState(run, id);
            if (p.isOnline() && back != null && p.getGameMode() == GameMode.SPECTATOR) {
                DeathSpectate.end(p);
                p.setGameMode(back.mode());
            }
            return;
        }
        var destination = returnDestination(run, id);
        if (destination == null || destination.instance() == run.instance()) return;
        run.evacuations.add(id);
        run.leaving.add(id);
        DeathSpectate.end(p);
        if (back != null) p.setGameMode(back.mode());
        try {
            p.setInstance(destination.instance(), destination.position())
                    .whenComplete(
                            (v, e) ->
                                    main(
                                            () -> {
                                                synchronized (this) {
                                                    run.leaving.remove(id);
                                                    if (e == null) {
                                                        run.evacuations.remove(id);
                                                        clearDepartedState(run, id);
                                                        reclaim(run);
                                                    } else
                                                        System.err.println("挑戦からの帰還を再試行します: " + e);
                                                }
                                            }));
        } catch (RuntimeException e) {
            ServerExceptions.report("ChallengeRuns#evacuate", e);
            run.leaving.remove(id);
        }
    }

    private void clearDepartedState(Run run, UUID id) {
        if (!run.members.containsKey(id)) {
            participants.remove(id, run);
            if (!run.spectators.contains(id) && !run.reconnectSeconds.containsKey(id)) {
                run.returns.remove(id);
                run.spectatorReturns.remove(id);
            }
        }
    }

    private Return returnDestination(Run run, UUID id) {
        var back = run.returns.get(id);
        var entrance = run.definition.entrance();
        if (back != null) {
            if (!run.spectatorReturns.contains(id) && worlds != null && worlds.contains(entrance.world())) {
                return new Return(worlds.instance(entrance.world()), entrance.position(), back.mode());
            }
            Instance backInstance = back.instance();
            Run otherRun = backInstance == null ? null : byInstance.get(backInstance);
            if (backInstance != null
                    && backInstance != run.instance()
                    && backInstance.isRegistered()
                    && (otherRun == null || otherRun.state != State.CLOSING && otherRun.state != State.CLOSED)) {
                return back;
            }
            return worlds == null ? null :
                    new Return(worlds.instance(Worlds.FIRST_WORLD), worlds.spawn(Worlds.FIRST_WORLD), back.mode());
        }
        return worlds == null ? null :
                new Return(worlds.instance(Worlds.FIRST_WORLD), worlds.spawn(Worlds.FIRST_WORLD), GameMode.ADVENTURE);
    }

    private void reclaim(Run run) {
        if (run.state != State.CLOSING || run.pending > 0) return;
        if (run.arena != null) {
            if (!run.arenaUnregistered) {
                if (run.reclaimQueued) return;
                for (Player p : List.copyOf(run.instance().getPlayers())) evacuate(run, p);
                if (!run.instance().getPlayers().isEmpty() || !run.leaving.isEmpty()) return;
                run.reclaimQueued = true;
                cleanup.add(() -> reclaimStep(run));
                return;
            }
            if (run.arena.copy() != null) {
                try {
                    if (run.copyReclaim == null) {
                        run.copyReclaim = Objects.requireNonNull(reclaimCopy.apply(run.arena));
                    }
                    if (!run.copyReclaim.isDone()) return;
                    // 完了済みだけを読む。ロック下やtickスレッドで I/O 完了を待たない。
                    run.copyReclaim.getNow(null);
                } catch (java.util.concurrent.RejectedExecutionException busy) {
                    // 有界キューが満杯の場合は予約を保持し、既存の毎秒tickで再投入する。
                    return;
                } catch (RuntimeException e) {
                    run.copyReclaim = null;
                    System.err.println("挑戦会場の一時データ削除を再試行します: " + run.id + " " + e);
                    return;
                }
            }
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

    private boolean reclaimStep(Run run) {
        var instance = run.instance();
        if (run.pending > 0 || !run.leaving.isEmpty() || !instance.getPlayers().isEmpty()) {
            run.reclaimQueued = false;
            reclaim(run);
            return false;
        }
        try {
            var entities = instance.getEntities().iterator();
            if (entities.hasNext()) {
                entities.next().remove();
                return true;
            }
            // Minestom の登録解除は残存チャンクを同期で全件解放するため、先に一件ずつ空にする。
            var chunks = instance.getChunks().iterator();
            if (chunks.hasNext()) {
                instance.unloadChunk(chunks.next());
                return true;
            }
            run.arena.unregister();
        } catch (RuntimeException failed) {
            // 既存の毎秒 tick で再試行する。登録解除に成功するまでコピーは削除しない。
            run.reclaimQueued = false;
            ServerExceptions.report("ChallengeRuns#reclaimStep:" + run.id, failed);
            return false;
        }
        run.reclaimQueued = false;
        byInstance.remove(instance, run);
        run.arenaUnregistered = true;
        reclaim(run);
        return false;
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
