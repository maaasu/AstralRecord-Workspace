package dev.astralrecord.dev2.feature.scripting;

import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.Source;

/** Validates executable descriptors on a prepared worker, before publication. Do not call on a tick thread. */
public final class GraalBundleLoader implements ScriptGenerationPublisher.Loader<GraalScriptRuntime> {
    private final Engine engine;
    private final GraalScriptRuntime.Limits limits;
    private final Map<ScriptRegistry.Kind, Set<String>> hooks;
    private final Consumer<GraalScriptRuntime> allocated;

    public GraalBundleLoader(Engine owner, GraalScriptRuntime.Limits limits, Map<ScriptRegistry.Kind, Set<String>> hooks) {
        this(owner, limits, hooks, ignored -> {});
    }

    /** Observe allocations before preparation, including runtimes that do not successfully load. */
    public GraalBundleLoader(Engine owner, GraalScriptRuntime.Limits limits, Map<ScriptRegistry.Kind, Set<String>> hooks,
                            Consumer<GraalScriptRuntime> allocated) {
        this.engine = Objects.requireNonNull(owner);
        this.limits = Objects.requireNonNull(limits);
        var copy = new EnumMap<ScriptRegistry.Kind, Set<String>>(ScriptRegistry.Kind.class);
        hooks.forEach((kind, names) -> copy.put(kind, Set.copyOf(names)));
        this.hooks = Map.copyOf(copy);
        this.allocated = Objects.requireNonNull(allocated);
    }

    @Override
    public GraalScriptRuntime load(ScriptBundle bundle) throws Exception {
        var sources = new HashMap<ScriptRegistry.Key, Source>();
        for (var entry : bundle.entries()) {
            var key = new ScriptRegistry.Key(ScriptRegistry.Kind.valueOf(entry.kind().name()), entry.id());
            var source = Source.newBuilder("js", entry.source(), entry.sha256() + ".js").cached(true).buildLiteral();
            if (sources.putIfAbsent(key, source) != null) throw new IllegalArgumentException("duplicate script");
        }
        var runtime = new GraalScriptRuntime(engine, limits);
        try {
            allocated.accept(runtime);
            runtime.prepare(sources, hooks).toCompletableFuture().get();
            return runtime;
        } catch (ExecutionException e) {
            runtime.close();
            if (e.getCause() instanceof Exception cause) throw cause;
            throw e;
        } catch (InterruptedException | RuntimeException | Error e) {
            runtime.close();
            throw e;
        }
    }
}
