package dev.astralrecord.dev2.feature.scripting;

import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/** 発動時に I/O をせず、同じマスターで検証されたアクティブなプログラムを選ぶ。 */
public final class ActivePrograms<C, R> {
    public enum Route { LEGACY, UNAVAILABLE, SCRIPTED }

    @FunctionalInterface
    public interface Handler<C, R> {
        /** 事前検証済みの命令だけを適用する。IO・スクリプト実行・他スレッド待機は行わない。 */
        R execute(C invocation);
    }

    /** 一回の発動が保持できる型付きの不変値。識別子はマスター定義 ID ではなく実装 ID。 */
    public record Program<C, R>(MasterData.Snapshot master, String generation, String implementationId,
                                String sourceDigest, Handler<C, R> handler) {
        public Program {
            Objects.requireNonNull(master);
            requireText(generation);
            requireText(implementationId);
            requireDigest(sourceDigest);
            Objects.requireNonNull(handler);
        }
    }

    public static final class Resolution<C, R> {
        private final Route route;
        private final Program<C, R> program;

        private Resolution(Route route, Program<C, R> program) {
            this.route = route;
            this.program = program;
        }

        public Route route() { return route; }

        public Program<C, R> requireProgram() {
            if (program == null) throw new IllegalStateException("No paired active script program: " + route);
            return program;
        }
    }

    /** オフスレッドで組み立てた一組。検証済みソースの SHA と生成プログラムを一対一で照合する。 */
    public static final class Snapshot<C, R> {
        private final MasterData.Snapshot master;
        private final String generation;
        private final Set<String> managed;
        private final Map<String, Resolution<C, R>> routes;

        public Snapshot(MasterData.Snapshot master, String generation, Set<String> managed,
                        Map<String, String> verifiedSourceDigests, Map<String, Program<C, R>> programs) {
            this.master = Objects.requireNonNull(master);
            requireText(generation);
            this.generation = generation;
            this.managed = Set.copyOf(managed);
            this.managed.forEach(ActivePrograms::requireText);
            var sources = Map.copyOf(verifiedSourceDigests);
            var verified = Map.copyOf(programs);
            if (!sources.keySet().equals(verified.keySet()) || !this.managed.containsAll(verified.keySet()))
                throw new IllegalArgumentException("Active script programs do not match the approved source set");
            var resolved = new HashMap<String, Resolution<C, R>>();
            for (var entry : verified.entrySet()) {
                var id = entry.getKey();
                var program = entry.getValue();
                if (program.master() != master || !generation.equals(program.generation())
                        || !id.equals(program.implementationId()) || !sources.get(id).equals(program.sourceDigest())) {
                    throw new IllegalArgumentException("Active script program identity mismatch: " + id);
                }
                resolved.put(id, new Resolution<>(Route.SCRIPTED, program));
            }
            routes = Map.copyOf(resolved);
        }

        public MasterData.Snapshot master() { return master; }
        public String generation() { return generation; }
    }

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private final Set<String> managed;
    private final Function<MasterData.Snapshot, Snapshot<C, R>> currentForMaster;
    private final Resolution<C, R> legacy = new Resolution<>(Route.LEGACY, null);
    private final Resolution<C, R> unavailable = new Resolution<>(Route.UNAVAILABLE, null);

    /**
     * currentForMaster は指定マスターに紐づく公開済みアタッチメントを参照するだけの関数。
     * 従来実装へ回せるのはまだ移行管理されていない ID のみ。移行済み ID の欠落は不許可。
     */
    public ActivePrograms(Set<String> managed, Function<MasterData.Snapshot, Snapshot<C, R>> currentForMaster) {
        this.managed = Set.copyOf(managed);
        this.managed.forEach(ActivePrograms::requireText);
        this.currentForMaster = Objects.requireNonNull(currentForMaster);
    }

    /** プレビューと発動入口で同じ決定を使う。実際の発動は admission で得たプログラムを固定する。 */
    public Resolution<C, R> resolve(MasterData.Snapshot master, String implementationId) {
        if (implementationId == null || implementationId.isBlank()) return unavailable;
        if (!managed.contains(implementationId)) return legacy;
        if (master == null) return unavailable;
        return resolveCaptured(master, implementationId, currentForMaster.apply(master));
    }

    /** 同一公開時点から取得したスナップショットを使い、通常の供給元は再参照しない。 */
    public Resolution<C, R> resolveCaptured(MasterData.Snapshot master, String implementationId, Snapshot<C, R> snapshot) {
        if (implementationId == null || implementationId.isBlank()) return unavailable;
        if (!managed.contains(implementationId)) return legacy;
        if (master == null || snapshot == null || snapshot.master != master || !snapshot.managed.contains(implementationId))
            return unavailable;
        return snapshot.routes.getOrDefault(implementationId, unavailable);
    }

    private static void requireText(String value) {
        if (Objects.requireNonNull(value).isBlank()) throw new IllegalArgumentException("Blank active script identity");
    }

    private static void requireDigest(String value) {
        if (!SHA256.matcher(Objects.requireNonNull(value)).matches())
            throw new IllegalArgumentException("Expected an approved active script source digest");
    }
}
