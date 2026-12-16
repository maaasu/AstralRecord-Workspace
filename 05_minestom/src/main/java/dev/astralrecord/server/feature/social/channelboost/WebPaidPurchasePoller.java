package dev.astralrecord.server.feature.social.channelboost;

import dev.astralrecord.server.ServerExceptions;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;

/** 未接続のポーラー。I/O・保存排他・復旧はホストの保存laneが担当する。 */
public final class WebPaidPurchasePoller implements AutoCloseable {
    public record Actor(String server, UUID player, UUID account, UUID boot, UUID lease, long choiceGeneration) {
        public Actor {
            if (server == null || server.isBlank() || choiceGeneration < 0)
                throw new IllegalArgumentException("参加世代が不正です");
            Objects.requireNonNull(player);
            Objects.requireNonNull(account);
            Objects.requireNonNull(boot);
            Objects.requireNonNull(lease);
        }
    }
    public record Pending(UUID operation, UUID account) {
        public Pending {
            Objects.requireNonNull(operation);
            Objects.requireNonNull(account);
        }
    }
    public enum Outcome { COMPLETED, REJECTED, NOT_SENT, UNCERTAIN }
    public interface Host {
        /** 接続・相手・キャラ・世代の最新状態を確認する。I/Oしない。 */
        boolean current(Actor actor);

        /** 直ちに返り、照会をtick外で実行する。 */
        CompletionStage<List<Pending>> query(Actor actor);

        /**
         * 直ちに返る。アカウントの既存保存laneで現在の権限を再確認し、
         * ローカル保存を確定してから、同じ操作IDでAPIへ要求する。
         * 送信前に不確定復旧用の記録を保持し、確定時に正本の在庫・残高・特典・
         * ブーストとイベントカーソルを照合してから COMPLETED を返す。
         * actor が交代した場合は古いGUIに反映せず、再接続では fresh snapshot を使う。
         * NOT_SENT はAPIへ一度も送っていないことが確かな場合だけ。
         */
        CompletionStage<Outcome> settle(Actor actor, Pending operation, boolean recovering);

        /** 現在の接続への通知だけ。決済やデータ反映は行わない。 */
        default void notify(Actor actor, Pending operation, Outcome outcome) {}
    }

    private static final class Slot {
        public final Actor requestedBy;
        public Pending operation;
        public CompletionStage<?> active;
        public Pending pendingQuery;
        public Outcome outcome;
        public Slot(Actor requestedBy) { this.requestedBy = requestedBy; }
    }
    private final Host host;
    private final String canonical;
    private final int maxActive, maxTracked;
    private final Map<UUID, Slot> slots = new LinkedHashMap<>();
    private boolean closed;
    private boolean queryFailureReported;

    public WebPaidPurchasePoller(Host host, String canonical, int maxActive, int maxTracked) {
        if (canonical == null || canonical.isBlank() || maxActive < 1 || maxTracked < maxActive)
            throw new IllegalArgumentException("オンライン購入の実行上限が不正です");
        this.host = Objects.requireNonNull(host);
        this.canonical = canonical;
        this.maxActive = maxActive;
        this.maxTracked = maxTracked;
    }

    /** スケジューラから一定間隔で呼ぶ。開始数と同時作業数を制限する。 */
    public synchronized void poll(Iterable<Actor> roster) {
        if (closed) return;
        var actors = new LinkedHashMap<UUID, Actor>();
        var duplicates = new HashSet<UUID>();
        for (Actor candidate : roster) {
            if (!canonical.equalsIgnoreCase(candidate.server) || !host.current(candidate)) continue;
            if (actors.putIfAbsent(candidate.account, candidate) != null) duplicates.add(candidate.account);
        }
        duplicates.forEach(actors::remove);
        int started = 0;
        var visited = new HashSet<UUID>();
        for (var entry : List.copyOf(slots.entrySet())) {
            UUID account = entry.getKey();
            Slot slot = entry.getValue();
            Actor current = actors.get(account);
            visited.add(account);
            if (slot.active != null) continue;
            if (current == null) {
                slots.remove(account, slot);
                continue;
            }
            if (slot.operation == null) {
                Pending operation = slot.pendingQuery;
                if (operation == null || !slot.requestedBy.equals(current)) {
                    slots.remove(account, slot);
                } else if (started < maxActive && active() < maxActive) {
                    settle(slot, current, operation, false);
                    started++;
                }
            } else if (slot.outcome == Outcome.COMPLETED || slot.outcome == Outcome.REJECTED) {
                slots.remove(account, slot);
                // 確定した古い接続を通知先に再利用しない。
                if (slot.requestedBy.equals(current) && host.current(current))
                    host.notify(current, slot.operation, slot.outcome);
            } else if (slot.outcome == Outcome.NOT_SENT) {
                slots.remove(account, slot);
            } else if (started < maxActive && active() < maxActive) {
                settle(slot, current, slot.operation, true);
                started++;
            }
        }
        for (Actor candidate : actors.values()) {
            if (started >= maxActive || active() >= maxActive || slots.size() >= maxTracked) break;
            if (visited.contains(candidate.account) || slots.containsKey(candidate.account)) continue;
            query(candidate);
            started++;
        }
    }

    private static Pending first(List<Pending> queue, UUID account) {
        if (queue == null || queue.isEmpty()) return null;
        // 混在する応答のうち別アカウント分だけを捨てるのではなく、応答全体を採用しない。
        List<Pending> candidates = queue.stream().limit(129).toList();
        if (candidates.size() > 128 || candidates.stream().anyMatch(p -> p == null || !account.equals(p.account))
                || candidates.stream().map(Pending::operation).distinct().count() != candidates.size()) return null;
        return candidates.getFirst();
    }

    private void query(Actor actor) {
        var slot = new Slot(actor);
        slots.put(actor.account, slot);
        try {
            slot.active = Objects.requireNonNull(host.query(actor));
            @SuppressWarnings("unchecked")
            var query = (CompletionStage<List<Pending>>) slot.active;
            query.whenComplete((queue, error) -> {
                Throwable reportFailure = null;
                synchronized (this) {
                    if (error == null) {
                        queryFailureReported = false;
                    } else if (!closed) {
                        Throwable cause = error instanceof CompletionException ce && ce.getCause() != null ? ce.getCause() : error;
                        if (!(cause instanceof CancellationException) && !queryFailureReported) {
                            queryFailureReported = true;
                            reportFailure = cause;
                        }
                    }
                    if (!closed && slots.get(actor.account) == slot) {
                        slot.active = null;
                        slot.pendingQuery = error == null ? first(queue, actor.account) : null;
                    }
                }
                if (reportFailure != null) ServerExceptions.report("WebPaidPurchasePoller#query", reportFailure);
            });
        } catch (RuntimeException unavailable) {
            if (!queryFailureReported) {
                queryFailureReported = true;
                ServerExceptions.report("WebPaidPurchasePoller#query", unavailable);
            }
            slots.remove(actor.account, slot);
        }
    }

    private void settle(Slot previous, Actor actor, Pending operation, boolean recovering) {
        // 端末が変わっても保留の購入IDだけを保持し、権限と正本は新しい接続のlaneで取り直す。
        if (!host.current(actor)) return;
        var slot = new Slot(actor);
        slot.operation = operation;
        // 以前に送信を試みた操作については NOT_SENTでも未知の既存確定を捨てない。
        slot.outcome = Outcome.UNCERTAIN;
        slots.replace(actor.account, previous, slot);
        try {
            slot.active = Objects.requireNonNull(host.settle(actor, operation, recovering));
            @SuppressWarnings("unchecked")
            var result = (CompletionStage<Outcome>) slot.active;
            result.whenComplete((outcome, error) -> {
                if (error != null) {
                    Throwable cause = error instanceof CompletionException ce && ce.getCause() != null ? ce.getCause() : error;
                    if (!(cause instanceof CancellationException)) {
                        ServerExceptions.report("WebPaidPurchasePoller#settle", cause);
                    }
                }
                synchronized (this) {
                    if (closed || slots.get(actor.account) != slot) return;
                    slot.active = null;
                    if (error == null && outcome != null && (!recovering || outcome != Outcome.NOT_SENT))
                        slot.outcome = outcome;
                }
            });
        } catch (RuntimeException unknown) {
            ServerExceptions.report("WebPaidPurchasePoller#settle", unknown);
            slot.active = null;
        }
    }

    private long active() {
        return slots.values().stream().filter(slot -> slot.active != null).count();
    }

    @Override public synchronized void close() {
        closed = true;
        // 進行中の確定は中断しない。サーバー再開後は共有APIの未処理伝票を取得する。
        slots.clear();
    }
}
