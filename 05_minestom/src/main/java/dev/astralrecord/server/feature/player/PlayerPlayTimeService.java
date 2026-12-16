package dev.astralrecord.server.feature.player;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.infrastructure.api.ApiConnectionStatus;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.infrastructure.api.AccountManagementApi;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** ゲームプレイ用リースで得た時間をアカウント別にまとめ、ACK が確認できた捕捉だけを解放する。 */
public final class PlayerPlayTimeService {
    interface Store {
        boolean valid(UUID player, UUID account, UUID lease);
        JsonObject find(UUID account, UUID snapshot) throws IOException;
        JsonObject save(UUID player, UUID account, UUID lease, UUID snapshot, long delta) throws IOException;
    }

    private record Lease(UUID player, UUID id) {}
    private record Pending(UUID id, PlayTimeAccumulator.Capture capture) {}
    private static final class Account {
        final UUID id;
        final PlayTimeAccumulator time;
        Lease lease;
        Pending pending;
        Thread worker;
        boolean closing;
        boolean reconciling;

        Account(UUID id, LongSupplier clock) {
            this.id = id;
            time = new PlayTimeAccumulator(clock);
        }
    }

    private static final System.Logger LOG = System.getLogger(PlayerPlayTimeService.class.getName());
    private final Store store;
    private final LongSupplier clock;
    private final Duration finalWait;
    private final Map<UUID, Account> accounts = new HashMap<>();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("dev-play-time-timer").factory());
    private boolean stopped;
    private boolean started;

    public PlayerPlayTimeService(AstralApi api) {
        this(new Store() {
            public boolean valid(UUID player, UUID account, UUID lease) {
                return api.hasCharacterRuntime(player, account, lease);
            }
            public JsonObject find(UUID account, UUID snapshot) throws IOException {
                return api.findInventorySnapshot(account, snapshot);
            }
            public JsonObject save(UUID player, UUID account, UUID lease, UUID snapshot, long delta) throws IOException {
                return api.savePlayTime(player, account, lease, snapshot, delta);
            }
        }, System::nanoTime, Duration.ofSeconds(2));
    }

    PlayerPlayTimeService(Store store, LongSupplier clock, Duration finalWait) {
        this.store = store;
        this.clock = clock;
        this.finalWait = finalWait;
    }

    public synchronized void start() {
        if (started || stopped) return;
        started = true;
        timer.scheduleWithFixedDelay(ServerExceptions.guarded("PlayerPlayTimeService#flush", this::flush), 60, 60, TimeUnit.SECONDS);
    }

    /** ゲームプレイ用のリース取得が確定したときだけ呼ぶ。転送のために再取得した場合は休止状態にする。 */
    public synchronized void open(CharacterState state, UUID lease, boolean playing) {
        if (stopped || state == null || lease == null || !state.gameplay()
                || !store.valid(state.playerId(), state.accountId(), lease)) return;
        var account = matching(state.accountId(), lease);
        if (account == null) {
            var previous = accounts.get(state.accountId());
            if (previous != null) detach(previous);
            account = new Account(state.accountId(), clock);
            account.lease = new Lease(state.playerId(), lease);
            accounts.put(account.id, account);
        } else valid(account);
        account.closing = false;
        account.time.start(account.lease, playing && state.mode() == AccountManagementApi.PLAYER_MODE);
        if (account.reconciling) send(account);
    }

    public synchronized void resume(CharacterState state, UUID lease) {
        if (state == null) return;
        var account = matching(state.accountId(), lease);
        if (account == null || account.closing || stopped) return;
        valid(account);
        account.time.changeMode(account.lease, state.gameplay() && state.mode() == AccountManagementApi.PLAYER_MODE);
    }

    /** 転送や退出が確定した時点で計測を休止する。リースはキュー内で最終保存するまで保持する。 */
    public synchronized void pause(UUID accountId, UUID lease) {
        var account = matching(accountId, lease);
        if (account == null) return;
        valid(account);
        account.time.changeMode(account.lease, false);
    }

    private Account matching(UUID accountId, UUID lease) {
        var account = accounts.get(accountId);
        return account != null && account.lease != null && account.lease.id().equals(lease) ? account : null;
    }

    // 有効期限や heartbeat で権限を失っていたら、直前の有効な計測点以後は加算しない。
    private boolean valid(Account account) {
        boolean valid = store.valid(account.lease.player(), account.id, account.lease.id());
        account.time.observeAuthority(account.lease, valid);
        return valid;
    }

    synchronized void flush() {
        if (stopped) return;
        for (var account : accounts.values()) {
            if (account.lease == null || account.closing || !valid(account)) continue;
            if (account.time.flush()) send(account);
        }
    }

    /** 既存の接続キューからリース解放直前に呼ぶ。応答不明時も期限内に解放側へ制御を返す。 */
    public void finish(UUID accountId, UUID lease) {
        Thread worker;
        synchronized (this) {
            var account = matching(accountId, lease);
            if (account == null) return;
            worker = beginClose(account);
        }
        await(worker, System.nanoTime() + finalWait.toNanos());
        synchronized (this) {
            var account = matching(accountId, lease);
            if (account != null) detach(account);
        }
    }

    private Thread beginClose(Account account) {
        account.closing = true;
        boolean valid = valid(account);
        account.time.stop(account.lease);
        var capture = account.time.capture();
        if (capture != null && account.pending == null && valid) {
            account.pending = new Pending(UUID.randomUUID(), capture);
            account.reconciling = false;
        }
        if (valid && capture != null) send(account);
        return account.worker;
    }

    private void detach(Account account) {
        account.lease = null;
        accounts.remove(account.id, account);
        if (account.worker != null) account.worker.interrupt();
    }

    /** 同時に終了する全アカウントで共通の待機期限を使う。 */
    public void stop() {
        long deadline = System.nanoTime() + finalWait.toNanos();
        var workers = new ArrayList<Thread>();
        synchronized (this) {
            if (stopped) return;
            stopped = true;
            timer.shutdownNow();
            for (var account : accounts.values()) {
                if (account.lease != null) workers.add(beginClose(account));
            }
        }
        for (var worker : workers) await(worker, deadline);
        synchronized (this) {
            // 各接続の解放と並行しても、停止開始後に計測を再開しない。
            for (var account : accounts.values()) {
                account.lease = null;
                if (account.worker != null) account.worker.interrupt();
            }
            accounts.clear();
        }
    }

    private static void await(Thread worker, long deadline) {
        long remaining = deadline - System.nanoTime();
        if (worker == null || remaining <= 0) return;
        try {
            worker.join(Duration.ofNanos(remaining));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    // 呼出元はサービスのモニタを保持する。HTTP は常にアカウントごとに一つの仮想スレッドから行う。
    private void send(Account account) {
        if (account.worker != null) return;
        var lease = account.lease;
        var scope = ApiConnectionStatus.forPlayer(lease.player(), () -> {
            synchronized (this) { return lease.equals(account.lease); }
        });
        account.worker = Thread.ofVirtual().name("dev-play-time-send").unstarted(() -> scope.run(() -> drain(account)));
        account.worker.start();
    }

    private void drain(Account account) {
        try {
            while (!Thread.currentThread().isInterrupted()) {
                boolean lookup;
                Lease lease;
                Pending pending;
                synchronized (this) {
                    lease = account.lease;
                    if (lease == null || !valid(account)) break;
                    if (account.pending == null) {
                        var capture = account.time.capture();
                        if (capture == null) {
                            account.worker = null;
                            return;
                        }
                        account.pending = new Pending(UUID.randomUUID(), capture);
                        account.reconciling = false;
                    }
                    pending = account.pending;
                    lookup = account.reconciling;
                }
                // 応答を失った保存は、同じリース・ID・差分で再送する前に受領を照会する。
                JsonObject ack = null;
                if (lookup) ack = store.find(account.id, pending.id());
                long delta = pending.capture().deltaSeconds();
                if (ack == null) {
                    synchronized (this) {
                        if (!lease.equals(account.lease) || !valid(account) || Thread.currentThread().isInterrupted()) return;
                        account.reconciling = true;
                    }
                    ack = store.save(lease.player(), account.id, lease.id(), pending.id(), delta);
                }
                validateAcknowledgement(account.id, delta, ack);
                synchronized (this) {
                    // 停止・切り離しの後で届いた応答は次の接続に適用しない。
                    if (accounts.get(account.id) != account) return;
                    account.time.acknowledge(pending.capture());
                    account.pending = null;
                    account.reconciling = false;
                }
            }
        } catch (IOException | RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "プレイ時間の保存を確認できませんでした。アカウント " + account.id, failure);
        } finally {
            synchronized (this) {
                if (account.worker == Thread.currentThread()) account.worker = null;
            }
        }
    }

    static void validateAcknowledgement(UUID account, long delta, JsonObject result) throws IOException {
        if (result == null || !(result.get("playTime") instanceof JsonObject ack)
                || !new JsonPrimitive(account.toString()).equals(ack.get("accountId"))
                || !(ack.get("totalSeconds") instanceof JsonPrimitive total) || !total.isNumber()) {
            throw new IOException("プレイ時間の保存応答が不正です");
        }
        try {
            long seconds = total.getAsBigDecimal().longValueExact();
            if (seconds < delta || seconds < 0) throw new IOException("プレイ時間の累計が送信差分を下回っています");
        } catch (ArithmeticException | NumberFormatException invalid) {
            throw new IOException("プレイ時間の累計が整数範囲外です", invalid);
        }
    }
}
