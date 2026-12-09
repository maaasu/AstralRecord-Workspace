package dev.astralrecord.server.infrastructure.scripting;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/** 原子的に切り替わる、検証済みスクリプトとマスターの組。コードの読み込み・実行は行わない。 */
public final class ScriptRegistry<M, E> implements AutoCloseable {
    public enum Kind { SKILL, BOSS, MOB }

    public record Key(Kind kind, String id) {
        public Key {
            Objects.requireNonNull(kind);
            requireText(id);
        }
    }

    /** snapshot は世代中に変更されない正本。required は環境設定も反映した必須実装。 */
    public record Master<M>(String revision, M snapshot, Set<Key> required) {
        public Master {
            requireText(revision);
            Objects.requireNonNull(snapshot);
            required = Set.copyOf(required);
        }
    }

    /** 整合性とロード検証を完了した環境を受理する。entries の値は環境内の入口識別子。 */
    public record Prepared<M, E>(String version, Master<M> master, Map<Key, String> entries, E environment) {
        public Prepared {
            requireText(version);
            Objects.requireNonNull(master);
            Objects.requireNonNull(environment);
            entries = Map.copyOf(entries);
            entries.values().forEach(ScriptRegistry::requireText);
            if (!entries.keySet().containsAll(master.required()))
                throw new IllegalArgumentException("Required script implementation is absent");
        }
    }

    public record State(long publication, String version, String masterRevision, List<String> rollbackVersions) {}
    private static final System.Logger LOG = System.getLogger(ScriptRegistry.class.getName());
    private final Object lock = new Object();
    private final int historyLimit;
    private final Consumer<? super E> dispose;
    private final Map<String, Generation> live = new HashMap<>();
    private final Map<E, Generation> environments = new IdentityHashMap<>();
    private final ArrayDeque<Generation> history = new ArrayDeque<>();
    private Generation active;
    private long publication;
    private boolean closed;

    /**
     * dispose は呼び出し元スレッド上で呼ぶ。実行環境を止める処理は渡さず、
     * 専用の処理キューに渡すなどブロックしない実装を指定する。
     */
    public ScriptRegistry(int historyLimit, Consumer<? super E> dispose) {
        if (historyLimit < 0) throw new IllegalArgumentException("Negative history limit");
        this.historyLimit = historyLimit;
        this.dispose = Objects.requireNonNull(dispose);
    }

    public State state() {
        synchronized (lock) {
            return new State(publication, active == null ? null : active.value.version(),
                    active == null ? null : active.value.master().revision(),
                    history.stream().map(generation -> generation.value.version()).toList());
        }
    }

    /**
     * 古いコンパイル結果が新しい発行を上書きしないよう比較して切り替える。
     * 成功したときだけ固有の environment の所有権を受け取り、拒否時は呼び出し元が解放する。
     * 一度受理された環境の再発行は禁止。ロールバックで履歴の同一環境を再利用できる。
     */
    public boolean publish(long expectedPublication, Prepared<M, E> prepared) {
        Objects.requireNonNull(prepared);
        List<E> retired = new ArrayList<>(1);
        synchronized (lock) {
            if (closed || publication != expectedPublication) return false;
            if (live.containsKey(prepared.version()) || environments.containsKey(prepared.environment()))
                throw new IllegalArgumentException("Script version or environment already owned by registry");
            var next = new Generation(prepared);
            live.put(prepared.version(), next);
            environments.put(prepared.environment(), next);
            switchTo(next, retired);
        }
        retire(retired);
        return true;
    }

    /** 現在のマスターと互換性がない旧環境は復帰させない。古い版を再検証して発行し直す。 */
    public boolean rollback(long expectedPublication, String version, String requiredMasterRevision) {
        requireText(version);
        requireText(requiredMasterRevision);
        List<E> retired = new ArrayList<>(1);
        synchronized (lock) {
            if (closed || publication != expectedPublication || active == null
                    || !active.value.master().revision().equals(requiredMasterRevision)) return false;
            var previous = live.get(version);
            if (previous == null || !previous.value.master().revision().equals(requiredMasterRevision)
                    || !previous.value.master().required().equals(active.value.master().required())
                    || !history.remove(previous)) return false;
            switchTo(previous, retired);
        }
        retire(retired);
        return true;
    }

    /** 登録のない実装を別ロジックに振り分けない。単一リースで同じ世代の複数の入口を利用できる。 */
    public Optional<Lease> acquire(Key requiredEntry) {
        Objects.requireNonNull(requiredEntry);
        synchronized (lock) {
            if (closed || active == null || !active.value.entries().containsKey(requiredEntry))
                return Optional.empty();
            return Optional.of(pin(active));
        }
    }

    @Override
    public void close() {
        List<E> retired = new ArrayList<>();
        synchronized (lock) {
            if (closed) return;
            closed = true;
            if (active != null) discard(active, retired);
            active = null;
            history.forEach(generation -> discard(generation, retired));
            history.clear();
        }
        retire(retired);
    }

    private final class Generation {
        private final Prepared<M, E> value;
        private int leases;
        private boolean retained = true;

        private Generation(Prepared<M, E> value) { this.value = value; }
    }

    /** 発動・戦闘・持続効果の終了時に閉じる。他スレッドへ引き渡す場合は専用の子リースを作る。 */
    public final class Lease implements AutoCloseable {
        private final Generation generation;
        private boolean released;

        private Lease(Generation generation) { this.generation = generation; }

        public Prepared<M, E> prepared() {
            synchronized (lock) {
                requireOpen();
                return generation.value;
            }
        }

        /** 遅延タスク等を登録した世代に固定する。発動元のリースが先に閉じてもよい。 */
        public Lease fork() {
            synchronized (lock) {
                requireOpen();
                if (closed) throw new IllegalStateException("Script registry is closed");
                return pin(generation);
            }
        }

        @Override
        public void close() {
            E retired = null;
            synchronized (lock) {
                if (released) return;
                released = true;
                generation.leases--;
                if (!generation.retained && generation.leases == 0) retired = remove(generation);
            }
            if (retired != null) retire(retired);
        }

        private void requireOpen() {
            if (released) throw new IllegalStateException("Script lease is closed");
        }
    }

    private Lease pin(Generation generation) {
        generation.leases = Math.incrementExact(generation.leases);
        return new Lease(generation);
    }

    private void switchTo(Generation next, List<E> retired) {
        if (active != null) history.addFirst(active);
        active = next;
        publication++;
        while (history.size() > historyLimit) discard(history.removeLast(), retired);
    }

    private void discard(Generation generation, List<E> retired) {
        generation.retained = false;
        if (generation.leases == 0) retired.add(remove(generation));
    }

    private E remove(Generation generation) {
        live.remove(generation.value.version());
        return generation.value.environment();
    }

    private void retire(List<E> retired) {
        retired.forEach(this::retire);
    }

    private void retire(E environment) {
        try {
            dispose.accept(environment);
        } catch (RuntimeException failure) {
            // 切替結果は確定済み。解放側の障害で呼び出し元に再発行・二重解放をさせない。
            LOG.log(System.Logger.Level.ERROR, "Could not retire script environment", failure);
        } finally {
            synchronized (lock) { environments.remove(environment); }
        }
    }

    private static void requireText(String value) {
        Objects.requireNonNull(value);
        if (value.isBlank()) throw new IllegalArgumentException("Blank script identity");
    }
}
