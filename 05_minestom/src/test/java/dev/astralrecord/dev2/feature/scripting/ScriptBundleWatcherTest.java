package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ScriptBundleWatcherTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test(timeout = 12_000)
    public void atomicUpdateSurvivesRejectionAndIgnoresNoOp() throws Exception {
        Path root = tmp.newFolder().toPath();
        Files.createDirectory(root.resolve("bundles"));
        var accepted = new LinkedBlockingQueue<ScriptBundle>();
        var failed = new LinkedBlockingQueue<Exception>();
        String first = ScriptBundleTest.script(root, "({id:'a'})");
        String second = ScriptBundleTest.script(root, "({id:'b'})");
        String rejected = ScriptBundleTest.script(root, "({id:'bad'})");
        publish(root, ScriptBundleTest.entry("skill", "a", first));
        try (var watcher = new ScriptBundleWatcher(root, Duration.ofMillis(25), next -> {
            if (next.entries().getFirst().id().equals("bad")) throw new IOException("fixture rejects");
            accepted.add(next);
        }, failed::add)) {
            var initial = accepted.poll(3, TimeUnit.SECONDS);
            assertNotNull(initial);
            assertEquals("a", initial.entries().getFirst().id());
            publish(root, ScriptBundleTest.entry("skill", "a", first));
            assertNull(accepted.poll(150, TimeUnit.MILLISECONDS));
            publish(root, ScriptBundleTest.entry("skill", "bad", rejected));
            assertNotNull(failed.poll(3, TimeUnit.SECONDS));
            assertNull(accepted.poll(100, TimeUnit.MILLISECONDS));
            publish(root, ScriptBundleTest.entry("skill", "b", second));
            var updated = accepted.poll(3, TimeUnit.SECONDS);
            assertNotNull(updated);
            assertEquals("b", updated.entries().getFirst().id());
        }
    }

    private static void publish(Path root, String entries) throws IOException {
        var staging = root.resolve("current.tmp");
        Files.writeString(staging, "{\"schemaVersion\":1,\"apiVersion\":1,\"entries\":[" + entries + "]}");
        Files.move(staging, root.resolve("current.json"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
}
