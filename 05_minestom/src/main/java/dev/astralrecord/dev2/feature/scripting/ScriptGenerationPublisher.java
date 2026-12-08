package dev.astralrecord.dev2.feature.scripting;

import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Pairs a validated artifact with a staged immutable master; the game only sees the published pair. */
public final class ScriptGenerationPublisher<M, E> {
    @FunctionalInterface public interface Loader<E> {
        /** Called off the game thread. Throws on incompatible or unexecutable definitions. */
        E load(ScriptBundle bundle) throws Exception;
    }

    private final ScriptRegistry<M, E> registry;
    private final Supplier<ScriptRegistry.Master<M>> master;
    private final Loader<E> loader;
    private final Consumer<E> disposeRejected;

    public ScriptGenerationPublisher(ScriptRegistry<M, E> registry, Supplier<ScriptRegistry.Master<M>> master,
                                  Loader<E> loader, Consumer<E> disposeRejected) {
        this.registry = Objects.requireNonNull(registry);
        this.master = Objects.requireNonNull(master);
        this.loader = Objects.requireNonNull(loader);
        this.disposeRejected = Objects.requireNonNull(disposeRejected);
    }

    /** Caller must request revalidation when a master is staged, even without artifact changes. */
    public void publish(ScriptBundle bundle) throws Exception {
        var observed = registry.state();
        var staged = master.get();
        var version = versionOf(bundle, staged);
        if (version.equals(observed.version())) return;
        // An explicit artifact rollback can reuse a retained generation with the same master.
        if (observed.rollbackVersions().contains(version)
                && registry.rollback(observed.publication(), version, staged.revision())) return;
        var keys = new HashMap<ScriptRegistry.Key, String>();
        for (var script : bundle.entries()) {
            var key = new ScriptRegistry.Key(ScriptRegistry.Kind.valueOf(script.kind().name()), script.id());
            // Keep only an identity; guest objects stay inside the owning runtime.
            if (keys.putIfAbsent(key, script.sha256()) != null) throw new IOException("duplicate script implementation");
        }
        if (!keys.keySet().containsAll(staged.required())) throw new IOException("required script implementation is missing");
        E next = Objects.requireNonNull(loader.load(bundle));
        boolean transferred = false;
        try {
            var current = master.get();
            if (current != staged) throw new IOException("master changed during script preparation");
            transferred = registry.publish(observed.publication(), new ScriptRegistry.Prepared<>(version, staged, keys, next));
            if (!transferred) throw new IOException("script publication superseded");
        } finally {
            if (!transferred) disposeRejected.accept(next);
        }
    }

    private static String versionOf(ScriptBundle bundle, ScriptRegistry.Master<?> master) {
        var key = new StringBuilder();
        append(key, bundle.fingerprint());
        append(key, master.revision());
        master.required().stream().map(entry -> entry.kind() + ":" + entry.id()).sorted()
                .forEach(required -> append(key, required));
        return ScriptBundle.sha256(key.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void append(StringBuilder key, String value) {
        key.append(value.length()).append(':').append(value);
    }
}
