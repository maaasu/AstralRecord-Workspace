package dev.astralrecord.server.infrastructure.scripting;

import dev.astralrecord.server.infrastructure.master.MasterData;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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

    /** REST マスターごとに公開成果物とは別に準備する宣言の索引。発動時は JSON を解析しない。 */
    public record Declarations(MasterData.Snapshot master, Set<String> declared, Set<String> invalid) {
        public Declarations {
            Objects.requireNonNull(master);
            declared = Set.copyOf(declared);
            invalid = Set.copyOf(invalid);
            declared.forEach(ActivePrograms::requireText);
            invalid.forEach(ActivePrograms::requireText);
            if (!Collections.disjoint(declared, invalid))
                throw new IllegalArgumentException("Conflicting active script declarations");
        }
    }

    private enum Intent { LEGACY, MANAGED, UNAVAILABLE }

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private final Set<String> managed;
    private final Function<MasterData.Snapshot, Snapshot<C, R>> currentForMaster;
    private final Function<MasterData.Snapshot, Declarations> declarationsForMaster;
    private final Resolution<C, R> legacy = new Resolution<>(Route.LEGACY, null);
    private final Resolution<C, R> unavailable = new Resolution<>(Route.UNAVAILABLE, null);

    /**
     * 既存の固定移行集合を使う入口。従来実装へ回せるのは移行管理されていない ID のみ。
     */
    public ActivePrograms(Set<String> managed, Function<MasterData.Snapshot, Snapshot<C, R>> currentForMaster) {
        this(managed, currentForMaster, Optional.empty());
    }

    /**
     * 宣言索引と公開済みルールはどちらも指定マスターのアタッチメント等から参照する。
     * 指定版について宣言がないことを確認済みなら空の索引を返す。未準備を空とみなさない。
     * 宣言索引は成果物が無い場合も用意できるものとし、取得時に I/O や JSON 全件走査をしない。
     */
    public ActivePrograms(Set<String> managed, Function<MasterData.Snapshot, Snapshot<C, R>> currentForMaster,
                          Function<MasterData.Snapshot, Declarations> declarationsForMaster) {
        this(managed, currentForMaster, Optional.of(declarationsForMaster));
    }

    private ActivePrograms(Set<String> managed, Function<MasterData.Snapshot, Snapshot<C, R>> currentForMaster,
                           Optional<Function<MasterData.Snapshot, Declarations>> declarationsForMaster) {
        this.managed = Set.copyOf(managed);
        this.managed.forEach(ActivePrograms::requireText);
        this.currentForMaster = Objects.requireNonNull(currentForMaster);
        this.declarationsForMaster = declarationsForMaster.orElse(null);
    }

    /** プレビューと発動入口で同じ決定を使う。実際の発動は admission で得たプログラムを固定する。 */
    public Resolution<C, R> resolve(MasterData.Snapshot master, String implementationId) {
        var intent = intent(master, implementationId);
        if (intent == Intent.UNAVAILABLE) return unavailable;
        if (intent == Intent.LEGACY && declarationsForMaster == null) return legacy;
        return resolve(master, implementationId, currentForMaster.apply(master), intent);
    }

    /** 同一公開時点から取得したスナップショットを使い、通常の供給元は再参照しない。 */
    public Resolution<C, R> resolveCaptured(MasterData.Snapshot master, String implementationId, Snapshot<C, R> snapshot) {
        return resolve(master, implementationId, snapshot, intent(master, implementationId));
    }

    private Intent intent(MasterData.Snapshot master, String implementationId) {
        if (implementationId == null || implementationId.isBlank()) return Intent.UNAVAILABLE;
        boolean fixed = managed.contains(implementationId);
        if (declarationsForMaster == null) {
            if (!fixed) return Intent.LEGACY;
            return master == null ? Intent.UNAVAILABLE : Intent.MANAGED;
        }
        if (master == null) return Intent.UNAVAILABLE;
        var declarations = declarationsForMaster.apply(master);
        if (declarations == null || declarations.master() != master)
            return fixed ? Intent.MANAGED : Intent.UNAVAILABLE;
        if (declarations.invalid().contains(implementationId)) return Intent.UNAVAILABLE;
        return fixed || declarations.declared().contains(implementationId) ? Intent.MANAGED : Intent.LEGACY;
    }

    private Resolution<C, R> resolve(MasterData.Snapshot master, String implementationId, Snapshot<C, R> snapshot,
                                     Intent intent) {
        if (intent == Intent.UNAVAILABLE) return unavailable;
        if (intent == Intent.LEGACY) {
            // 古い/不整合な公開版が現マスターで非宣言の実装を知っていても、旧経路へは落とさない。
            return declarationsForMaster != null && snapshot != null && snapshot.managed.contains(implementationId)
                    ? unavailable : legacy;
        }
        if (snapshot == null || snapshot.master != master || !snapshot.managed.contains(implementationId))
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
