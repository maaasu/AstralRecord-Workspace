package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.graalvm.polyglot.Engine;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ExecutableGenerationTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test(timeout = 25_000) public void watchedPublicationActuallyExecutesAndPinsOldGuestVersion() throws Exception {
        var root = tmp.newFolder().toPath();
        Files.createDirectory(root.resolve("bundles"));
        var key = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, "proof");
        var master = new ScriptRegistry.Master<>("base", "resolved", Set.of(key));
        var ready = new LinkedBlockingQueue<String>();
        var failed = new LinkedBlockingQueue<Exception>();
        var closing = new CopyOnWriteArrayList<GraalScriptRuntime>();
        try (var engine = Engine.create()) {
            try (var registry = new ScriptRegistry<String, GraalScriptRuntime>(0, runtime -> retire(runtime, closing))) {
                var limits = new GraalScriptRuntime.Limits(2, Duration.ofSeconds(5), Duration.ofSeconds(2),
                        100_000L, 4096, 4096);
                var loader = new GraalBundleLoader(engine, limits, Map.of(ScriptRegistry.Kind.SKILL, Set.of("onCast")));
                var publisher = new ScriptGenerationPublisher<>(registry, () -> master, loader, runtime -> retire(runtime, closing));
                publish(root, bundle(root, "({id:'proof',onCast({n}) {return n+1;}})"));
                try (var watch = new ScriptBundleWatcher(root, Duration.ofMillis(30), next -> {
                    publisher.publish(next);
                    ready.add(next.fingerprint());
                }, failed::add)) {
                    assertNotNull(ready.poll(6, TimeUnit.SECONDS));
                    try (var old = registry.acquire(key).orElseThrow()) {
                        assertEquals("6", run(old.prepared().environment(), key));
                        publish(root, bundle(root, "({id:'wrong',onCast(){return 0;}})"));
                        assertNotNull(failed.poll(6, TimeUnit.SECONDS));
                        try (var same = registry.acquire(key).orElseThrow()) {
                            assertEquals("6", run(same.prepared().environment(), key));
                        }
                        publish(root, bundle(root, "({id:'proof',onCast({n}) {return n*2;}})"));
                        assertNotNull(ready.poll(6, TimeUnit.SECONDS));
                        try (var latest = registry.acquire(key).orElseThrow()) {
                            assertEquals("10", run(latest.prepared().environment(), key));
                            assertEquals("6", run(old.prepared().environment(), key));
                        }
                    }
                }
            }
            for (var runtime : closing) runtime.termination().toCompletableFuture().get(6, TimeUnit.SECONDS);
        }
        assertEquals(2, closing.size());
    }

    private static void retire(GraalScriptRuntime runtime, CopyOnWriteArrayList<GraalScriptRuntime> closing) {
        closing.add(runtime);
        runtime.close();
    }

    private static String run(GraalScriptRuntime runtime, ScriptRegistry.Key key) throws Exception {
        return runtime.invoke(key, "onCast", "{\"n\":5}").toCompletableFuture().get(3, TimeUnit.SECONDS);
    }

    private static String bundle(Path root, String source) throws IOException {
        return ScriptBundleTest.entry("skill", "proof", ScriptBundleTest.script(root, source));
    }

    private static void publish(Path root, String entries) throws IOException {
        var staging = root.resolve("current.tmp");
        Files.writeString(staging, "{\"schemaVersion\":1,\"apiVersion\":1,\"entries\":[" + entries + "]}");
        Files.move(staging, root.resolve("current.json"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
}
