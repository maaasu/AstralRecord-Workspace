package dev.astralrecord.dev2.feature.scripting;

import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.graalvm.polyglot.Value;

/** 承認済みのスクリプト世代を、戦闘側が参照できる不変のプログラム群へ変換する。 */
public final class ScriptCapabilityCompiler {
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern REUSE_CONTRACT = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9_.:/-]{0,95}");
    private final List<Capability<?>> capabilities;

    public ScriptCapabilityCompiler(List<Capability<?>> capabilities) {
        this.capabilities = List.copyOf(capabilities);
        var keys = new HashSet<ScriptRegistry.Key>();
        for (var capability : this.capabilities) {
            if (!keys.add(capability.key())) throw new IllegalArgumentException("Duplicate script capability");
        }
        if (keys.isEmpty()) throw new IllegalArgumentException("Empty capability contract");
    }

    @FunctionalInterface
    public interface Compiler<T> {
        /**
         * 戻す値は不変で、ゲスト Value・Context・外部リソースを保持しない。
         * 一時実行環境は例外時もコンパイラ自身が停止・解放する。
         */
        Compiled<T> compile(Partition partition) throws Exception;
    }

    public record Capability<T>(ScriptRegistry.Key key, Class<T> type, Compiler<T> compiler, String reuseContract) {
        public Capability(ScriptRegistry.Key key, Class<T> type, Compiler<T> compiler) {
            this(key, type, compiler, null);
        }

        public Capability {
            Objects.requireNonNull(key);
            Objects.requireNonNull(type);
            Objects.requireNonNull(compiler);
            if (reuseContract != null && !REUSE_CONTRACT.matcher(reuseContract).matches())
                throw new IllegalArgumentException("Invalid script plan reuse contract");
        }

        /**
         * コンパイラの結果がソース・key・type・この固定契約だけに依存する能力に限定する。
         * schema/安全制限/ホスト実装が変わる場合は契約を変える。manifestやREST masterに依存する能力は使用しない。
         * 戻り値の推移的な不変性、ゲストや外部リソースを含まないことは呼出側が監査する。
         */
        public Capability<T> reusable(String contract) {
            return new Capability<>(key, type, compiler, Objects.requireNonNull(contract));
        }

        /** 単一エントリを検証し不変値を返す既存ローダー用。 */
        public static <T> Capability<T> inert(ScriptRegistry.Key key, Class<T> type,
                                             ScriptGenerationPublisher.Loader<T> loader) {
            Objects.requireNonNull(loader);
            return new Capability<>(key, type, input -> input.result(loader.load(input.singleEntryBundle())));
        }
    }

    public record Partition(ScriptRegistry.Key key, String manifestFingerprint, ScriptBundle.Entry entry) {
        public Partition {
            Objects.requireNonNull(key);
            Objects.requireNonNull(entry);
            requireFingerprint(manifestFingerprint);
            if (!key.equals(keyOf(entry))) throw new IllegalArgumentException("Script partition identity mismatch");
        }

        /** 元マニフェストと元エントリをそのまま保持し、新しい承認済みファイルを仮装しない。 */
        public ScriptBundle singleEntryBundle() {
            return new ScriptBundle(manifestFingerprint, List.of(entry));
        }

        public <T> Compiled<T> result(T value) {
            return new Compiled<>(key, manifestFingerprint, entry.sha256(), value);
        }
    }

    public record Compiled<T>(ScriptRegistry.Key key, String manifestFingerprint, String sourceDigest, T value) {
        public Compiled {
            Objects.requireNonNull(key);
            requireFingerprint(manifestFingerprint);
            requireFingerprint(sourceDigest);
            Objects.requireNonNull(value);
        }
    }

    private record CacheKey(ScriptRegistry.Key key, Class<?> type, String sourceDigest, String contract) {}
    private record Program(Compiled<?> compiled, Class<?> type, CacheKey cacheKey) {}

    /**
     * 配備単位の準備専用キャッシュ。公開済みの直近1世代から最大 limit 件のplan値だけを保持する。
     * prepareによる更新・参照時の並び替えはしない。tick経路はこの型に依存しない。
     */
    public static final class PlanCache {
        private static final int MAX_PLANS = 128;
        private final int limit;
        private volatile Map<CacheKey, Object> published = Map.of();

        public PlanCache(int limit) {
            if (limit < 1 || limit > MAX_PLANS) throw new IllegalArgumentException("Invalid script plan cache limit");
            this.limit = limit;
        }

        /**
         * 呼出側が master/artifact の実際の原子的公開を確定した後、同じ公開順でのみ呼ぶ。
         * 準備完了・承認保留・破棄された世代を渡さない。
         */
        public void acceptPublished(Generation generation) {
            Objects.requireNonNull(generation);
            var accepted = new HashMap<CacheKey, Object>();
            for (var program : generation.programs.values()) {
                if (program.cacheKey() != null) {
                    accepted.put(program.cacheKey(), program.compiled().value());
                    if (accepted.size() == limit) break;
                }
            }
            published = Map.copyOf(accepted);
        }
    }

    /** 全プログラムの検証に成功した場合だけ生成される。ScriptRegistry の単一世代として公開する。 */
    public static final class Generation {
        private final String manifestFingerprint;
        private final Map<ScriptRegistry.Key, Program> programs;

        private Generation(String manifestFingerprint, Map<ScriptRegistry.Key, Program> programs) {
            this.manifestFingerprint = manifestFingerprint;
            this.programs = Collections.unmodifiableMap(new LinkedHashMap<>(programs));
        }

        public String manifestFingerprint() { return manifestFingerprint; }

        /** ホットパスでファイル、JS エンジン、コンパイラにアクセスしない。 */
        public <T> T required(Capability<T> capability) {
            var program = programs.get(capability.key());
            if (program == null || program.type() != capability.type())
                throw new IllegalStateException("Required script capability is unavailable: " + capability.key());
            return capability.type().cast(program.compiled().value());
        }

        /** マニフェストではなく、検証した個別ソースの SHA-256。 */
        public String requiredSourceDigest(ScriptRegistry.Key key) {
            var program = programs.get(key);
            if (program == null) throw new IllegalStateException("Required script capability is unavailable: " + key);
            return program.compiled().sourceDigest();
        }
    }

    /**
     * 入力は ScriptBundle の検証済み読み込みから得た原本に限る。
     * expectedFingerprint はファイル自身でなく、配布承認またはリリースの固定値から渡す。
     * マスターと払い出し世代の原子的な結合は ScriptGenerationPublisher が担当する。
     */
    public Generation prepare(ScriptBundle verifiedBundle, String expectedFingerprint) throws Exception {
        return prepareInternal(verifiedBundle, expectedFingerprint, Map.of());
    }

    /** キャッシュを使う場合も、manifest・ID・全ソースを最初に照合する。ここでは何もキャッシュへ登録しない。 */
    public Generation prepare(ScriptBundle verifiedBundle, String expectedFingerprint, PlanCache cache) throws Exception {
        return prepareInternal(verifiedBundle, expectedFingerprint, Objects.requireNonNull(cache).published);
    }

    private Generation prepareInternal(ScriptBundle verifiedBundle, String expectedFingerprint,
                                       Map<CacheKey, Object> cached) throws Exception {
        Objects.requireNonNull(verifiedBundle);
        requireFingerprint(expectedFingerprint);
        if (!expectedFingerprint.equals(verifiedBundle.fingerprint()))
            throw new IOException("Script capability generation is not approved");
        if (verifiedBundle.entries().size() != capabilities.size())
            throw new IOException("Script capability manifest does not match exactly");
        var entries = new HashMap<ScriptRegistry.Key, ScriptBundle.Entry>();
        for (var entry : verifiedBundle.entries()) {
            var key = keyOf(entry);
            if (entries.putIfAbsent(key, entry) != null) throw new IOException("Duplicate script capability entry");
            if (entry.source().isEmpty() || !ScriptBundle.sha256(entry.source().getBytes(StandardCharsets.UTF_8)).equals(entry.sha256()))
                throw new IOException("Script capability bytes do not match: " + key);
        }
        for (var capability : capabilities) {
            if (!entries.containsKey(capability.key())) throw new IOException("Required script capability is missing: " + capability.key());
        }
        var programs = new LinkedHashMap<ScriptRegistry.Key, Program>();
        for (var capability : capabilities) {
            var key = capability.key();
            var partition = new Partition(key, expectedFingerprint, entries.get(key));
            var cacheKey = capability.reuseContract() == null ? null
                    : new CacheKey(key, capability.type(), partition.entry().sha256(), capability.reuseContract());
            var value = cacheKey == null ? null : cached.get(cacheKey);
            // 過去のmanifest identityを借りず、現候補の検証済みpartitionに値だけを結びつける。
            var result = value == null ? capability.compiler().compile(partition) : partition.result(value);
            if (result == null || !key.equals(result.key()) || !expectedFingerprint.equals(result.manifestFingerprint())
                    || !partition.entry().sha256().equals(result.sourceDigest()) || !capability.type().isInstance(result.value()))
                throw new IOException("Compiled script capability identity does not match: " + key);
            if (cacheKey != null && (result.value() instanceof Value || result.value() instanceof AutoCloseable))
                throw new IOException("Reusable script capability returned a resource: " + key);
            programs.put(key, new Program(result, capability.type(), cacheKey));
        }
        return new Generation(expectedFingerprint, programs);
    }

    private static ScriptRegistry.Key keyOf(ScriptBundle.Entry entry) {
        return new ScriptRegistry.Key(ScriptRegistry.Kind.valueOf(entry.kind().name()), entry.id());
    }

    private static void requireFingerprint(String value) {
        if (!SHA256.matcher(Objects.requireNonNull(value)).matches())
            throw new IllegalArgumentException("Expected a SHA-256 fingerprint");
    }
}
