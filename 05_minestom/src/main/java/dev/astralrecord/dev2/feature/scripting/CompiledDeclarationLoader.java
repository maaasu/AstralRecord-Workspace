package dev.astralrecord.dev2.feature.scripting;

import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;

/** 起動・更新時に一度だけ宣言を実行し、ゲーム側へは型付きの値だけを返す。 */
final class CompiledDeclarationLoader<T> implements ScriptGenerationPublisher.Loader<T> {
    @FunctionalInterface interface Decoder<T> { T decode(String document) throws IOException; }

    private final ScriptRegistry.Key key;
    private final String hook;
    private final Engine engine;
    private final GraalScriptRuntime.Limits limits;
    private final Consumer<GraalScriptRuntime> onAllocated;
    private final Decoder<T> decoder;

    CompiledDeclarationLoader(ScriptRegistry.Key key, String hook, Engine engine, GraalScriptRuntime.Limits limits,
                              Consumer<GraalScriptRuntime> onAllocated, Decoder<T> decoder) {
        this.key = Objects.requireNonNull(key);
        this.hook = Objects.requireNonNull(hook);
        this.engine = Objects.requireNonNull(engine);
        this.limits = Objects.requireNonNull(limits);
        this.onAllocated = Objects.requireNonNull(onAllocated);
        this.decoder = Objects.requireNonNull(decoder);
        if (key.kind() != ScriptRegistry.Kind.SKILL || hook.isBlank())
            throw new IllegalArgumentException("スキルの宣言フックが不正です");
    }

    @Override public T load(ScriptBundle bundle) throws Exception {
        if (bundle.entries().size() != 1) throw new IOException("承認対象のスキルを一件指定してください");
        var entry = bundle.entries().getFirst();
        if (entry.kind() != ScriptBundle.Kind.SKILL || !entry.id().equals(key.id()))
            throw new IOException("承認対象と宣言のスキルが一致しません");
        var acquired = new ArrayList<GraalScriptRuntime>(1);
        var loader = new GraalBundleLoader(engine, limits,
                Map.of(ScriptRegistry.Kind.SKILL, Set.of(hook)), runtime -> {
                    acquired.add(runtime);
                    onAllocated.accept(runtime);
                });
        Throwable failure = null;
        try {
            var runtime = loader.load(bundle);
            return decoder.decode(runtime.invoke(key, hook, "{}").toCompletableFuture().get());
        } catch (Exception | Error error) {
            failure = error;
            throw error;
        } finally {
            boolean interrupted = Thread.interrupted() || failure instanceof InterruptedException;
            try {
                for (var runtime : acquired) runtime.close();
                for (var runtime : acquired) runtime.termination().toCompletableFuture().get(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                if (e instanceof InterruptedException) interrupted = true;
                if (failure == null) throw e;
                failure.addSuppressed(e);
            } finally {
                if (interrupted) Thread.currentThread().interrupt();
            }
        }
    }
}
