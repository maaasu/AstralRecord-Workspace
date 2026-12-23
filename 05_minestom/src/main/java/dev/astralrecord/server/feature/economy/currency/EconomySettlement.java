package dev.astralrecord.server.feature.economy.currency;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.economy.sell.SellSettlement;
import dev.astralrecord.server.feature.economy.shop.ShopSettlement;
import dev.astralrecord.server.feature.inventory.persistence.InventoryReceivedStacks;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.InventoryActions;

/** 通貨・売買・取引の確定を既存の接続別保存キューに載せる。 */
public final class EconomySettlement {
    @FunctionalInterface public interface Query<T> { T get() throws IOException; }
    @FunctionalInterface public interface LocalChange { View apply(View view, UUID operation) throws IOException; }
    @FunctionalInterface public interface ExternalChange<T> { T apply(View view, UUID operation) throws IOException; }
    @FunctionalInterface public interface BilateralChange<T> {
        T apply(View sender, View receiver, UUID operation) throws IOException;
    }

    @FunctionalInterface public interface Reconcile<T> { void accept(T result, View fresh) throws IOException; }
    public record ObservedExternal<T>(java.util.function.BooleanSupplier current, Reconcile<T> reconcile,
                               java.util.function.BiConsumer<T, Exception> completed) {}

    private static final class ObserverDetached extends IOException {
        public ObserverDetached() { super("購入元の参加世代が変更されました"); }
    }

    private record Participant(Player player, Session session, View expected) {}

    private final AstralApi api;
    private final PlayerSessions sessions;
    private final InventoryActions inventories;
    private final Consumer<Player> reloadProfile;
    // 退出済みの接続も、確定結果を確認するまで既存の退出保存キューに参加する。
    private final Set<Settlement<?>> pending = new LinkedHashSet<>();

    public EconomySettlement(AstralApi api, PlayerSessions sessions, InventoryActions inventories,
                      Consumer<Player> reloadProfile) {
        this.api = api;
        this.sessions = sessions;
        this.inventories = inventories;
        this.reloadProfile = reloadProfile;
    }

    public String language(Player player) {
        Session session = sessions.get(player);
        return session == null ? "ja" : session.language;
    }

    public MasterData.Snapshot definitions(Player player) {
        Session session = sessions.get(player);
        if (session == null) throw new IllegalStateException("接続が終了しました");
        return inventories.definitions(session);
    }

    public void read(Player player, Consumer<View> success, Consumer<Exception> failure) {
        Session session = sessions.get(player);
        if (!ready(player, session) || session.inventoryOperationPending()) {
            failure.accept(new IOException("現在は取引を開始できません"));
            return;
        }
        inventories.readLocal(player, success, failure);
    }

    public <T> void query(Player player, Query<T> work, Consumer<T> success, Consumer<Exception> failure) {
        query(player, false, work, success, failure);
    }

    /** ローカルの未保存所持品変更を同期してから外部 API を照会する（マーケット拡張トークン等の反映用）。 */
    public <T> void queryAfterFlush(Player player, Query<T> work, Consumer<T> success, Consumer<Exception> failure) {
        query(player, true, work, success, failure);
    }

    private <T> void query(Player player, boolean flushFirst, Query<T> work, Consumer<T> success,
                           Consumer<Exception> failure) {
        Session session = sessions.get(player);
        if (!ready(player, session)) {
            failure.accept(new IOException("プレイ中のキャラクターを確認できません"));
            return;
        }
        var account = session.character.accountId();
        if (!sessions.submit(session, () -> {
            if (!sameCharacter(player, session, account)) {
                sessions.onTick(player, session, () -> failure.accept(new IOException("選択キャラクターが変わりました")));
                return;
            }
            try {
                if (flushFirst && session.inventory.dirty() && !session.inventoryOperationPending()
                        && !session.inventory.blocked()) {
                    try {
                        inventories.flushLocal(session);
                    } catch (IOException | RuntimeException flushFailure) {
                        ServerExceptions.report("EconomySettlement#queryAfterFlush", flushFailure);
                    }
                }
                T result = work.get();
                sessions.onTick(player, session, () -> {
                    if (sameCharacter(player, session, account)) success.accept(result);
                    else failure.accept(new IOException("選択キャラクターが変わりました"));
                });
            } catch (IOException | RuntimeException unavailable) {
                if (!isExpectedRejection(unavailable)) {
                    ServerExceptions.report("EconomySettlement#query", unavailable);
                }
                sessions.onTick(player, session, () -> failure.accept(unavailable));
            }
        })) failure.accept(new IOException("取引情報の取得を開始できません"));
    }

    public void local(Player player, View expected, LocalChange change, Runnable success, Consumer<Exception> failure) {
        start(player, expected, null, null, change, null, (Void ignored) -> success.run(), failure);
    }

    /**
     * 武器強化（OrbActions）と同様に、所持品と通貨の差分を接続のメモリ状態へ即時反映し、
     * 永続化はバックグラウンドの定期保存キュー（InventoryActions#scheduleSaves）へ委ねる。
     */
    public View mutateLocal(Player player, View expected, LocalChange change) throws IOException {
        UUID operation = UUID.randomUUID();
        View updated = inventories.mutateLocal(player, expected, current -> change.apply(current, operation));
        Session session = sessions.get(player);
        if (session != null && updated != expected) {
            inventories.notifyLowBagSpace(player, session, expected, updated);
        }
        return updated;
    }

    /** 下段インベントリ（ホットバー・バッグ）に表示中の所持行をスロット番号から解決する。 */
    public InventoryStore.Entry bagSource(Player player, int slot) {
        return inventories.menus.storageSource(player, slot);
    }

    /** 下段バッグのスクロールボタン（上下矢印）が押された場合に表示行を送る。 */
    public boolean scrollBag(Player player, int slot) {
        return inventories.menus.scrollBag(player, slot);
    }

    public <T> void external(Player player, View expected, ExternalChange<T> change,
                      Consumer<T> success, Consumer<Exception> failure) {
        start(player, expected, null, null, null, (one, two, id) -> change.apply(one, id), success, failure);
    }

    /** 応答は保存laneから通知し、離席後もUI用コールバックとは独立に終点を返す。 */
    public <T> void externalObserved(Player player, View expected, ExternalChange<T> change,
                              ObservedExternal<T> observer) {
        synchronized (sessions) {
            var owned = false;
            try {
                Participant first = participant(player, expected);
                synchronized (first.session) {
                    ensureAvailable(first);
                    if (!observer.current().getAsBoolean()) throw new IOException("購入元の参加世代が変更されました");
                    var settlement = new Settlement<T>(first, null, null, (one, two, id) -> change.apply(one, id),
                            ignored -> {}, ignored -> {}, observer);
                    first.session.economyBusy = true;
                    pending.add(settlement);
                    owned = true;
                    try {
                        settlement.enqueue();
                    } catch (RuntimeException error) {
                        pending.remove(settlement);
                        first.session.economyBusy = false;
                        throw error;
                    }
                }
            } catch (IOException | RuntimeException failure) {
                // IOException は開始前のローカル前提条件による拒否のため、予期しない実行時例外のみ記録する。
                if (failure instanceof RuntimeException) {
                    ServerExceptions.report("EconomySettlement#externalObserved", failure);
                }
                observer.completed().accept(null, owned && failure instanceof RuntimeException
                    ? new AstralApi.CommerceUncertain("購入laneの開始を確認できません") : failure);
            }
        }
    }

    public <T> void bilateral(Player sender, View expectedSender, Player receiver, View expectedReceiver,
                       BilateralChange<T> change, Consumer<T> success, Consumer<Exception> failure) {
        start(sender, expectedSender, receiver, expectedReceiver, null, change, success, failure);
    }

    private <T> void start(Player player, View expected, Player peer, View expectedPeer,
                           LocalChange local, BilateralChange<T> external,
                           Consumer<T> success, Consumer<Exception> failure) {
        try {
            synchronized (sessions) {
                Participant first = participant(player, expected);
                Participant second = peer == null ? null : participant(peer, expectedPeer);
                if (second != null && first.expected.accountId().equals(second.expected.accountId()))
                    throw new IOException("同じキャラクターとは取引できません");
                // 所持品のローカル書き換えと同じロックで参加者を予約する。
                synchronized (first.session) {
                    ensureAvailable(first);
                    if (second != null) {
                        synchronized (second.session) {
                            ensureAvailable(second);
                            reserve(first, second, local, external, success, failure);
                        }
                    } else reserve(first, null, local, external, success, failure);
                }
            }
        } catch (IOException denied) {
            // 取引開始前のローカル前提条件（状態変化・同一キャラ等）による拒否。
            failure.accept(denied);
        }
    }

    private <T> void reserve(Participant first, Participant second, LocalChange local, BilateralChange<T> external,
                             Consumer<T> success, Consumer<Exception> failure) {
        var settlement = new Settlement<>(first, second, local, external, success, failure, null);
        first.session.economyBusy = true;
        if (second != null) second.session.economyBusy = true;
        pending.add(settlement);
        settlement.enqueue();
    }

    private Participant participant(Player player, View expected) throws IOException {
        var session = sessions.get(player);
        if (!ready(player, session)) throw new IOException("取引するキャラクターを確認できません");
        var current = session.inventory.view();
        if (current == null || (expected != null && current != expected)
                || !session.character.accountId().equals(current.accountId()))
            throw new IOException("所持品の表示が更新されました");
        return new Participant(player, session, current);
    }

    private void ensureAvailable(Participant participant) throws IOException {
        var session = participant.session;
        if (!sameCharacter(participant.player, session, participant.expected.accountId())
                || session.inventoryOperationPending() || session.inventory.blocked()
                || session.inventory.view() != participant.expected)
            throw new IOException("現在は取引を開始できません");
    }

    private boolean ready(Player player, Session session) {
        var character = session == null ? null : session.character;
        return character != null && character.gameplay() && player.isOnline() && sessions.isCurrent(player, session)
                && !session.joining && !session.transferring && !session.reloading;
    }

    private boolean sameCharacter(Player player, Session session, UUID account) {
        var character = session.character;
        return ready(player, session) && character != null && account.equals(character.accountId());
    }

    public void scheduleRecovery() {
        MinecraftServer.getSchedulerManager().buildTask(this::retryPending)
                .repeat(TaskSchedule.seconds(5)).schedule();
    }

    public void retryPending() {
        synchronized (sessions) {
            pending.forEach(settlement -> {
                if (!settlement.queued) settlement.enqueue();
            });
        }
    }

    private final class Settlement<T> {
        private final Participant first, second;
        private final LocalChange local;
        private final BilateralChange<T> external;
        private final Consumer<T> success;
        private final Consumer<Exception> failure;
        private final ObservedExternal<T> observer;
        private final UUID operation = UUID.randomUUID();
        private final List<Participant> participants;
        private final Set<Participant> synchronizedInventories = new HashSet<>();
        private View firstView, secondView;
        private InventoryStore.PreparedSettlement prepared;
        private View confirmed;
        private T result;
        private Exception rejected;
        private boolean retry, decided, queued;

        public Settlement(Participant first, Participant second, LocalChange local, BilateralChange<T> external,
                   Consumer<T> success, Consumer<Exception> failure, ObservedExternal<T> observer) {
            this.first = first;
            this.second = second;
            this.local = local;
            this.external = external;
            this.success = success;
            this.failure = failure;
            this.observer = observer;
            participants = second == null ? List.of(first) : List.of(first, second);
        }

        public void enqueue() {
            queued = true;
            if (second == null) {
                sessions.finish(first.session, this::advance);
                return;
            }
            var peerReady = new CompletableFuture<Void>();
            var finished = new CompletableFuture<Void>();
            // 相手側の先行保存を待つ。相手側の後続保存・退出は決済終了まで進めない。
            sessions.finish(second.session, () -> {
                peerReady.complete(null);
                finished.join();
            });
            sessions.finish(first.session, () -> {
                try {
                    peerReady.join();
                    advance();
                } finally {
                    finished.complete(null);
                }
            });
        }

        public void advance() {
            boolean recover = false;
            try {
                ensureObserverCurrent();
                if (!retry && !decided) prepare();
                if (!decided) commit();
                ensureObserverCurrent();
                if (confirmed != null && !prepared.reloadAfterCommit()) install(first, firstView, confirmed);
                else if (confirmed != null) reload();
                else if (external != null && (rejected == null || retry || rejected instanceof AstralApi.CommerceRejected)
                        || rejected instanceof AstralApi.SnapshotConflict
                        || rejected instanceof AstralApi.CommerceUncertain) reload();
                if (observer != null && rejected == null) {
                    ensureObserverCurrent();
                    observer.reconcile().accept(result, first.session.inventory.view());
                }
            } catch (IOException | RuntimeException error) {
                if (!isExpectedRejection(error)) {
                    ServerExceptions.report("EconomySettlement#advance", error);
                }
                recover = !(error instanceof ObserverDetached) && (decided || error instanceof AstralApi.CommerceUncertain);
                if (recover) {
                    if (!retry) sessions.onTick(first.player, first.session,
                            () -> api.messages().sendSystem(first.player, first.session.language, "economy_pending"));
                    retry = true;
                } else rejected = error;
            } finally {
                synchronized (sessions) {
                    queued = false;
                    if (!recover) {
                        pending.remove(this);
                        for (var participant : participants) participant.session.economyBusy = false;
                    }
                }
            }
            if (!recover) {
                if (observer != null) {
                    observer.completed().accept(result, rejected);
                    return;
                }
                for (var participant : participants) {
                    if (participant.session.inventory.view() == null)
                        sessions.onTick(participant.player, participant.session, () -> {
                            participant.player.closeInventory();
                            inventories.menus.invalidate(participant.player);
                            reloadProfile.accept(participant.player);
                        });
                }
                if (second != null && rejected == null)
                    MinecraftServer.getSchedulerManager().scheduleNextTick(() -> success.accept(result));
                else sessions.onTick(first.player, first.session, () -> {
                    if (!sameCharacter(first.player, first.session, first.expected.accountId())) return;
                    if (rejected == null) success.accept(result);
                    else failure.accept(rejected);
                });
            }
        }

        private void ensureObserverCurrent() throws ObserverDetached {
            if (observer != null && !observer.current().getAsBoolean()) throw new ObserverDetached();
        }

        private void prepare() throws IOException {
            firstView = flush(first);
            if (second != null) secondView = flush(second);
            for (var participant : participants) {
                requireCurrentAuthority(participant);
                if (external != null) api.inventoryAccount(participant.player.getUuid(), participant.expected.accountId());
            }
            if (local != null)
                prepared = inventories.store.prepareSettlement(firstView, local.apply(firstView, operation), operation);
            else {
                firstView = ensureContainers(first, firstView);
                if (second != null) secondView = ensureContainers(second, secondView);
            }
        }

        private View flush(Participant participant) throws IOException {
            inventories.flushLocal(participant.session);
            return participant.session.inventory.settlementBaseline(participant.expected);
        }

        private View ensureContainers(Participant participant, View baseline) throws IOException {
            var initialized = InventoryStore.withTradeContainers(baseline);
            if (baseline == initialized) return baseline;
            var session = participant.session;
            session.inventory.replace(participant.expected, initialized);
            inventories.flushLocal(session);
            return session.inventory.settlementBaseline(initialized);
        }

        private void commit() throws IOException {
            try {
                if (prepared != null) {
                    var session = first.session;
                    var character = session.character;
                    if (retry && !api.hasCharacterRuntime(first.player.getUuid(), firstView.accountId(), session.leaseId))
                        session.updateLease(api, character);
                    confirmed = prepared.commit(session.leaseId, retry);
                } else {
                    if (retry && observer == null) checkRetryAuthority();
                    else for (var participant : participants) requireCurrentAuthority(participant);
                    result = external.apply(firstView, secondView, operation);
                }
            } catch (AstralApi.CommerceUncertain uncertain) {
                throw uncertain;
            } catch (AstralApi.CommerceRejected denial) {
                // 認証・運営編集中の拒否は、先行した同じ操作の結果を判定できない。
                if (retry && (denial.status() == 401 || denial.status() == 403
                        || "player_editing".equals(denial.code())))
                    throw new AstralApi.CommerceUncertain("引き続き決済の確定結果を確認しています", denial);
                rejected = denial;
            } catch (IOException | RuntimeException denial) {
                if (!isExpectedRejection(denial)) {
                    ServerExceptions.report("EconomySettlement#commit", denial);
                }
                if (retry && denial instanceof AstralApi.SnapshotConflict conflict
                        && conflict.selectionChanged()) {
                    rejected = new AstralApi.CommerceUncertain("キャラクター切り替え後のため決済結果を照会できません", denial);
                } else {
                    rejected = denial;
                }
            }
            decided = true;
        }

        private void reload() throws IOException {
            synchronize(first, firstView);
            if (second != null) synchronize(second, secondView);
        }

        private void synchronize(Participant participant, View before) throws IOException {
            ensureObserverCurrent();
            if (synchronizedInventories.contains(participant)) return;
            var session = participant.session;
            var loaded = load(participant);
            if (loaded != null && session.inventory.dirty()) {
                // 前回に保留した受取スタックの保存を解決してから、表示を更新する。
                inventories.flushLocal(session);
                loaded = load(participant);
            }
            if (loaded != null) {
                ensureObserverCurrent();
                boolean writable = api.hasCharacterRuntime(loaded.playerId(), loaded.accountId(), session.leaseId);
                session.inventory.initialize(loaded, writable);
                if (writable && external != null && rejected == null && observer == null) {
                    var current = session.inventory.view();
                    session.inventory.replace(current, InventoryReceivedStacks.split(before, current, operation));
                    inventories.flushLocal(session);
                }
                session.uncertainInventory = false;
                inventories.showRecoveredInventory(session);
                if (rejected == null) {
                    var after = session.inventory.view();
                    sessions.onTick(participant.player, session, () -> {
                        if (sameCharacter(participant.player, session, participant.expected.accountId()))
                            inventories.notifyLowBagSpace(participant.player, session, before, after);
                    });
                }
            }
            synchronizedInventories.add(participant);
        }

        private View load(Participant participant) throws IOException {
            if (!sessions.isCurrent(participant.player, participant.session) || !participant.player.isOnline()) {
                ensureObserverCurrent();
                // 決済は確定済み。切断した接続の表示用の整形は次回の読込に任せる。
                participant.session.inventory.initialize(null, false);
                participant.session.uncertainInventory = false;
                return null;
            }
            try {
                return inventories.store.load(participant.player.getUuid(), participant.expected.accountId(),
                        inventories.definitions(participant.session));
            } catch (AstralApi.SnapshotConflict changed) {
                if (!changed.selectionChanged()) throw changed;
                ensureObserverCurrent();
                participant.session.inventory.initialize(null, false);
                participant.session.uncertainInventory = false;
                return null;
            }
        }

        private void checkRetryAuthority() throws IOException {
            for (var participant : participants) {
                var session = participant.session;
                var user = participant.player.getUuid();
                var account = participant.expected.accountId();
                try {
                    api.inventoryAccount(user, account);
                } catch (AstralApi.SnapshotConflict changed) {
                    if (changed.selectionChanged()) throw changed;
                    throw new AstralApi.CommerceUncertain("再送前のキャラクターを確認できません", changed);
                } catch (IOException unavailable) {
                    throw new AstralApi.CommerceUncertain("再送前のキャラクターを確認できません", unavailable);
                }
                if (!api.hasCharacterRuntime(user, account, session.leaseId)
                        && !session.updateLease(api, session.character))
                    throw new AstralApi.CommerceUncertain("決済を再確認するための保存権限がありません");
            }
            for (var participant : participants) {
                if (!api.hasCharacterRuntime(participant.player.getUuid(), participant.expected.accountId(),
                        participant.session.leaseId))
                    throw new AstralApi.CommerceUncertain("決済を再確認するための保存権限がありません");
            }
        }

        private void requireCurrentAuthority(Participant participant) throws IOException {
            var session = participant.session;
            var account = participant.expected.accountId();
            if (!sameCharacter(participant.player, session, account)
                    || !api.hasCharacterRuntime(participant.player.getUuid(), account, session.leaseId))
                throw new IOException("取引に必要な参加セッションがありません");
        }

        private void install(Participant participant, View before, View view) {
            var session = participant.session;
            session.inventory.initialize(view, api.hasCharacterRuntime(view.playerId(), view.accountId(), session.leaseId));
            session.uncertainInventory = false;
            inventories.showRecoveredInventory(session);
            if (rejected == null) {
                sessions.onTick(participant.player, session, () -> {
                    if (sameCharacter(participant.player, session, participant.expected.accountId()))
                        inventories.notifyLowBagSpace(participant.player, session, before, view);
                });
            }
        }
    }

    /** プレイヤー向け業務拒否・競合・離席等の想定内分岐はエラーログへ出さない。 */
    private static boolean isExpectedRejection(Throwable error) {
        return error instanceof ObserverDetached
                || error instanceof AstralApi.CommerceRejected
                || error instanceof AstralApi.SnapshotConflict
                || (error instanceof AstralApi.RequestRejected rejected
                        && rejected.status() >= 400 && rejected.status() < 500)
                || error instanceof InventoryStore.InvalidMove
                || error instanceof ShopSettlement.Rejected
                || error instanceof SellSettlement.Rejected;
    }
}
