package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

public class ScriptGenerationPublisherTest {
    private static final ScriptRegistry.Key SKILL = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, "heal");

    @Test public void stagingFailureAndMasterRaceKeepActiveIntact() throws Exception {
        var removed = new ArrayList<Object>();
        var initial = master("master-a");
        var changed = master("master-b");
        var latest = new AtomicReference<>(initial);
        var compileCount = new AtomicInteger();
        try (var registry = new ScriptRegistry<String, Object>(1, removed::add)) {
            var writer = new ScriptGenerationPublisher<>(registry, latest::get, bundle -> {
                compileCount.incrementAndGet();
                if (bundle.fingerprint().equals("bad")) throw new IOException("compile");
                if (bundle.fingerprint().equals("race")) latest.set(changed);
                return new Object();
            }, removed::add);
            writer.publish(bundle("a"));
            var version = registry.state().version();
            writer.publish(bundle("a"));
            assertEquals(1, compileCount.get());
            assertThrows(IOException.class, () -> writer.publish(new ScriptBundle("incomplete", List.of())));
            assertEquals(1, compileCount.get());
            assertThrows(IOException.class, () -> writer.publish(bundle("bad")));
            assertThrows(IOException.class, () -> writer.publish(bundle("race")));
            assertEquals(version, registry.state().version());
            assertEquals(1, removed.size());
            try (var pinned = registry.acquire(SKILL).orElseThrow()) {
                writer.publish(bundle("a"));
                try (var next = registry.acquire(SKILL).orElseThrow()) {
                    assertSame(initial, pinned.prepared().master());
                    assertSame(changed, next.prepared().master());
                }
            }
        }
    }

    private static ScriptRegistry.Master<String> master(String revision) {
        return new ScriptRegistry.Master<>(revision, "data:" + revision, Set.of(SKILL));
    }
    private static ScriptBundle bundle(String version) {
        return new ScriptBundle(version, List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, "heal", version, "code")));
    }
}
