package dev.astralrecord.dev2.feature.player;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.infrastructure.api.AccountManagementApi;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
    private record Pending(UUID id, Lease origin, PlayTimeAccumulator.Capture capture) {}
    private static final class Account {
        final UUID id;
        final PlayTimeAccumulator time;
        Lease lease;
        Pending pending;
        Thread worker;
        boolean closing;
        UUID playerId;
        boolean needsRead = true;
        boolean writeFailed;
        boolean reconciling;
        PlayTimeJournal.Entry recorded;

        Account(UUID id, LongSupplier clock) {
            this.id = id;
            time = new PlayTimeAccumulator(clock);
        }

        void restore(PlayTimeJournal.Entry entry) {
            var saved = entry.pending();
            long delta = saved == null ? 0 : saved.deltaSeconds();
            time.restore(delta, entry.unsentSeconds());
            recorded = entry;
            if (playerId == null) playerId = entry.playerId();
            reconciling = true;
            if (saved != null) {
                pending = new Pending(saved.snapshotId(), new Lease(entry.playerId(), saved.leaseId()),
                        new PlayTimeAccumulator.Capture(delta, delta));
            }
        }
    }

    private static final System.Logger LOG = System.getLogger(PlayerPlayTimeService.class.getName());
    private final Store store;
    private final PlayTimeJournal journal;
    private final LongSupplier clock;
    private final Duration finalWait;
    private final int maxDetached;
    private final Map<UUID, Account> accounts = new HashMap<>();
    private final LinkedHashMap<UUID, Account> detached = new LinkedHashMap<>();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("dev2-play-time-timer").factory());
    private boolean stopped;
    private boolean started;

    public PlayerPlayTimeService(AstralApi api, Path root) {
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
        }, System::nanoTime, Duration.ofSeconds(2), 10_000, root);
    }

    PlayerPlayTimeService(Store store, LongSupplier clock, Duration finalWait, int maxDetached, Path root) {
        this.store = store;
        this.clock = clock;
        this.finalWait = finalWait;
        this.maxDetached = maxDetached;
        journal = new PlayTimeJournal(root);
        journal.loadAll(entry -> {
            var account = new Account(entry.accountId(), clock);
            account.restore(entry);
            account.needsRead = false;
            accounts.put(account.id, account);
            retainDetached(account);
        });
    }

    public synchronized void start() {
        if (started || stopped) return;
        started = true;
        timer.scheduleWithFixedDelay(this::flush, 60, 60, TimeUnit.SECONDS);
    }

    /** ゲームプレイ用のリース取得が確定したときだけ呼ぶ。転送のために再取得した場合は休止状態にする。 */
    public synchronized void open(CharacterState state, UUID lease, boolean playing) {
        if (stopped || state == null || lease == null || !state.gameplay()
                || !store.valid(state.playerId(), state.accountId(), lease)) return;
        var account = accounts.computeIfAbsent(state.accountId(), id -> new Account(id, clock));
        readPrevious(account);
        account.playerId = state.playerId();
        detached.remove(account.id);
        if (account.lease != null) valid(account);
        account.lease = new Lease(state.playerId(), lease);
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
            if (account.time.flush() || account.needsRead) send(account);
            else if (account.writeFailed) checkpoint(account);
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

    // 未読の記録がある間は経過時間だけを積み、旧捕捉より先に新しい ID を発行しない。
    private boolean readPrevious(Account account) {
        if (!account.needsRead) return true;
        try {
            var entry = journal.load(account.id);
            if (entry != null) account.restore(entry);
            account.needsRead = false;
            return true;
        } catch (IOException | RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "プレイ時間の保留記録を読み込めませんでした " + account.id, failure);
            return false;
        }
    }

    private Thread beginClose(Account account) {
        account.closing = true;
        boolean valid = valid(account);
        account.time.stop(account.lease);
        if (!readPrevious(account)) return account.worker;
        var capture = account.time.capture();
        if (capture != null && account.pending == null && valid) {
            account.pending = new Pending(UUID.randomUUID(), account.lease, capture);
            account.reconciling = false;
        }
        // 共通の HTTP 待機期限に入る前に、最後の計測点までをディスクに確定する。
        checkpoint(account);
        if (valid && capture != null) send(account);
        return account.worker;
    }

    // 呼出元はモニタを保持する。ACK と期限切れの保存が古い内容で上書きし合わないようにする。
    private boolean checkpoint(Account account) {
        if (!readPrevious(account)) return false;
        UUID player = account.playerId;
        var capture = account.time.capture();
        PlayTimeJournal.Entry entry = null;
        if (capture != null) {
            var pending = account.pending;
            PlayTimeJournal.Pending saved = null;
            long unsent = capture.deltaSeconds();
            if (pending != null) {
                long delta = pending.capture().deltaSeconds();
                saved = new PlayTimeJournal.Pending(pending.id(), delta, pending.origin().id());
                unsent -= delta;
                player = pending.origin().player();
            }
            entry = new PlayTimeJournal.Entry(1, account.id, player, saved, unsent);
        }
        if (java.util.Objects.equals(entry, account.recorded)) {
            account.writeFailed = false;
            return true;
        }
        try {
            if (entry == null) journal.delete(account.id);
            else journal.write(entry);
            account.recorded = entry;
            account.writeFailed = false;
            return true;
        } catch (IOException | RuntimeException failure) {
            account.writeFailed = true;
            LOG.log(System.Logger.Level.WARNING, "プレイ時間の保留記録を更新できませんでした " + account.id, failure);
            return false;
        }
    }

    private void detach(Account account) {
        checkpoint(account);
        account.lease = null;
        if (account.worker == null) retainDetached(account);
        else account.worker.interrupt();
    }

    private void retainDetached(Account account) {
        detached.put(account.id, account);
        if (detached.size() > maxDetached) {
            var oldest = detached.pollFirstEntry();
            accounts.remove(oldest.getKey(), oldest.getValue());
        }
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
                else if (account.needsRead || account.writeFailed) checkpoint(account);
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
            detached.clear();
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
        account.worker = Thread.ofVirtual().name("dev2-play-time-send").unstarted(() -> drain(account));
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
                    if (lease == null || !valid(account) || !readPrevious(account)) break;
                    if (account.pending == null) {
                        var capture = account.time.capture();
                        if (capture == null) {
                            account.worker = null;
                            return;
                        }
                        account.pending = new Pending(UUID.randomUUID(), lease, capture);
                        account.reconciling = false;
                    }
                    pending = account.pending;
                    lookup = account.reconciling || !lease.equals(pending.origin());
                }
                // authority も要求ハッシュに含まれる。旧リースの ACK を先に照会し、
                // 404 の場合も同じ ID を使って、遅れて到着する旧 POST と二重に加算しない。
                JsonObject ack = null;
                if (lookup) ack = store.find(account.id, pending.id());
                long delta = pending.capture().deltaSeconds();
                if (ack == null) {
                    synchronized (this) {
                        if (!lease.equals(account.lease) || !valid(account) || Thread.currentThread().isInterrupted()) return;
                        if (!lease.equals(pending.origin()))
                            account.pending = pending = new Pending(pending.id(), lease, pending.capture());
                        // 旧 POST が照会の直後に到着する場合も、次の再試行でその ACK を探す。
                        account.reconciling = lookup;
                        if (!checkpoint(account)) return;
                    }
                    ack = store.save(lease.player(), account.id, lease.id(), pending.id(), delta);
                }
                validateAcknowledgement(account.id, delta, ack);
                synchronized (this) {
                    // stop の期限後に戻った旧ワーカーが、次回起動の記録を削除しないようにする。
                    if (accounts.get(account.id) != account) return;
                    account.time.acknowledge(pending.capture());
                    account.pending = null;
                    account.reconciling = false;
                    checkpoint(account);
                }
            }
        } catch (IOException | RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "プレイ時間の保存を確認できませんでした。アカウント " + account.id, failure);
        } finally {
            synchronized (this) {
                if (account.worker == Thread.currentThread()) account.worker = null;
                if (account.lease == null && !stopped && accounts.get(account.id) == account) retainDetached(account);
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
