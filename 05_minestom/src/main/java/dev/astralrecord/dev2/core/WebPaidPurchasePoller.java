package dev.astralrecord.dev2.core;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletionStage;

/** 未接続のポーラー。I/O・保存排他・復旧はホストの保存laneが担当する。 */
final class WebPaidPurchasePoller implements AutoCloseable {
    record Actor(String server, UUID player, UUID account, UUID boot, UUID lease, long choiceGeneration) {
        Actor {
            if (server == null || server.isBlank() || choiceGeneration < 0)
                throw new IllegalArgumentException("参加世代が不正です");
            Objects.requireNonNull(player);
            Objects.requireNonNull(account);
            Objects.requireNonNull(boot);
            Objects.requireNonNull(lease);
        }
    }
    record Pending(UUID operation, UUID account) {
        Pending {
            Objects.requireNonNull(operation);
            Objects.requireNonNull(account);
        }
    }
    enum Outcome { COMPLETED, REJECTED, NOT_SENT, UNCERTAIN }
    interface Host {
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
        final Actor requestedBy;
        Pending operation;
        CompletionStage<?> active;
        Pending pendingQuery;
        Outcome outcome;
        Slot(Actor requestedBy) { this.requestedBy = requestedBy; }
    }
    private final Host host;
    private final String canonical;
    private final int maxActive, maxTracked;
    private final Map<UUID, Slot> slots = new LinkedHashMap<>();
    private boolean closed;

    WebPaidPurchasePoller(Host host, String canonical, int maxActive, int maxTracked) {
        if (canonical == null || canonical.isBlank() || maxActive < 1 || maxTracked < maxActive)
            throw new IllegalArgumentException("オンライン購入の実行上限が不正です");
        this.host = Objects.requireNonNull(host);
        this.canonical = canonical;
        this.maxActive = maxActive;
        this.maxTracked = maxTracked;
    }

    /** 起動時、成功応答を失った操作をホストの永続記録から復元する。 */
    synchronized boolean restore(Pending operation) {
        if (closed) return false;
        var existing = slots.get(operation.account);
        if (existing != null) return operation.equals(existing.operation);
        if (slots.size() >= maxTracked) return false;
        var slot = new Slot(null);
        slot.operation = operation;
        slot.outcome = Outcome.UNCERTAIN;
        slots.put(operation.account, slot);
        return true;
    }

    /** スケジューラから一定間隔で呼ぶ。開始数と同時作業数を制限する。 */
    synchronized void poll(Iterable<Actor> roster) {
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
            } else if (current != null && started < maxActive && active() < maxActive) {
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
                synchronized (this) {
                    if (closed || slots.get(actor.account) != slot) return;
                    slot.active = null;
                    slot.pendingQuery = error == null ? first(queue, actor.account) : null;
                }
            });
        } catch (RuntimeException unavailable) {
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
                synchronized (this) {
                    if (closed || slots.get(actor.account) != slot) return;
                    slot.active = null;
                    if (error == null && outcome != null && (!recovering || outcome != Outcome.NOT_SENT))
                        slot.outcome = outcome;
                }
            });
        } catch (RuntimeException unknown) {
            slot.active = null;
        }
    }

    private long active() {
        return slots.values().stream().filter(slot -> slot.active != null).count();
    }

    @Override public synchronized void close() {
        closed = true;
        // 進行中の確定は中断しない。サーバー停止後もホスト側の永続記録で照合する。
        slots.clear();
    }
}
