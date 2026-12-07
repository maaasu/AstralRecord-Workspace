package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import org.graalvm.polyglot.Engine;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class BundledScriptBootstrapTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();
    private static final String ROOT = "/dev/astralrecord/dev2/feature/scripting/seed/";
    private static final ScriptRegistry.Key KEY = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, "proof");
    private static final ScriptRegistry.Master<String> MASTER = new ScriptRegistry.Master<>("m1", "master", Set.of(KEY));
    private static final String SCRIPT = "({id:'proof',onCast({n}) {return n+1;}})";

    @Test public void runsBundledScriptWithReleasePinAndNoExternalDirectory() throws Exception {
        var seed = fixture();
        try (var engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build()) {
            var limits = new GraalScriptRuntime.Limits(2, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 1024, 1024);
            var owner = ScriptEngineBootstrap.startEnabled(Optional.empty(), seed.pin(), MASTER, () ->
                    new GraalBootstrapResources(engine, limits, Map.of(KEY.kind(), Set.of("onCast")), Duration.ofSeconds(8)),
                    seed::open);
            try (var use = owner.acquire(KEY).orElseThrow()) {
                assertEquals(ScriptEngineBootstrap.Slot.BUNDLED, owner.bootedFrom());
                assertEquals("m1", use.prepared().master().revision());
                assertEquals("6", done(use.prepared().environment().invoke(KEY, "onCast", "{\"n\":5}")));
            } finally {
                owner.close();
                done(owner.termination());
            }
        }
    }

    @Test public void invalidExternalDeploymentNeverReadsBundledSeedEvenIfItsKnownGoodExists() throws Exception {
        var seed = fixture();
        var external = new ScriptEngineBootstrap.TestDeployment(temp.newFolder().toPath(),
                "1".repeat(64), Optional.of("2".repeat(64)));
        var failure = assertThrows(IOException.class, () ->
                ScriptEngineBootstrap.startEnabled(Optional.of(external), seed.pin(), MASTER,
                        BundledScriptBootstrapTest::fixtureResources,
                        ignored -> { throw new AssertionError("Tried to fall back to release seed"); }));
        assertNotEquals(0, failure.getSuppressed().length);
    }

    @Test public void approvedExternalLastKnownGoodHasPriorityOverBundledSeed() throws Exception {
        var root = temp.newFolder().toPath();
        var lastGood = Files.createDirectory(root.resolve("last-known-good"));
        Files.createDirectory(lastGood.resolve("bundles"));
        var sha = ScriptBundleTest.script(lastGood, SCRIPT);
        ScriptBundleTest.manifest(lastGood, ScriptBundleTest.entry("skill", KEY.id(), sha));
        var fallback = ScriptBundle.read(lastGood);
        var external = new ScriptEngineBootstrap.TestDeployment(root, "1".repeat(64), Optional.of(fallback.fingerprint()));
        var owner = ScriptEngineBootstrap.startEnabled(Optional.of(external), fixture().pin(), MASTER,
                BundledScriptBootstrapTest::fixtureResources,
                ignored -> { throw new AssertionError("Read bundled resources in external mode"); });
        try (var use = owner.acquire(KEY).orElseThrow()) {
            assertEquals(ScriptEngineBootstrap.Slot.LAST_KNOWN_GOOD, owner.bootedFrom());
            assertEquals(fallback.fingerprint(), use.prepared().environment());
        } finally {
            owner.close();
            done(owner.termination());
        }
    }

    @Test public void refusesMissingOrUnapprovedBundledManifestBeforeOpeningEngine() throws Exception {
        var seed = fixture();
        assertThrows(IOException.class, () -> ScriptEngineBootstrap.<String, String>startEnabled(
                Optional.empty(), "0".repeat(64), MASTER, () -> { throw new AssertionError("Opened engine too early"); },
                seed::open));
        assertThrows(IOException.class, () -> ScriptEngineBootstrap.<String, String>startEnabled(
                Optional.empty(), seed.pin(), MASTER, () -> { throw new AssertionError("Opened engine without seed"); },
                ignored -> null));
    }

    @Test public void usesIdenticalStrictPathHashAndUtf8ValidationForResources() throws Exception {
        var seed = fixture();
        var js = seed.files().keySet().stream().filter(path -> path.endsWith(".js")).findFirst().orElseThrow();
        assertEquals(seed.pin(), ScriptBundle.readBundled(seed::open).fingerprint());
        seed.files().put(js, new byte[] {(byte) 0xc3, 0x28});
        assertThrows(IOException.class, () -> ScriptBundle.readBundled(seed::open));
        var digest = ScriptBundle.sha256(seed.files().get(js));
        seed.files().put(ROOT + "bundles/" + digest + ".js", seed.files().get(js));
        seed.files().put(ROOT + "current.json", manifest(ScriptBundleTest.entry("skill", KEY.id(), digest)));
        assertThrows(IOException.class, () -> ScriptBundle.readBundled(seed::open)); // 正しいハッシュでも不正UTF-8。
        var pathEscape = ScriptBundleTest.entry("skill", KEY.id(), digest).replace("bundles/", "../");
        seed.files().put(ROOT + "current.json", manifest(pathEscape));
        assertThrows(IOException.class, () -> ScriptBundle.readBundled(request -> {
            assertEquals(ROOT + "current.json", request); // 不正なファイル名でクラスパスを読まない。
            return seed.open(request);
        }));
    }

    @Test public void enforcesByteBoundsForBothBundledManifestAndBundle() throws Exception {
        var seed = fixture();
        var js = seed.files().keySet().stream().filter(path -> path.endsWith(".js")).findFirst().orElseThrow();
        seed.files().put(js, new byte[512 * 1024 + 1]);
        assertTrue(assertThrows(IOException.class, () -> ScriptBundle.readBundled(seed::open))
                .getMessage().contains("size limit"));
        seed.files().put(ROOT + "current.json", new byte[512 * 1024 + 1]);
        assertTrue(assertThrows(IOException.class, () -> ScriptBundle.readBundled(seed::open))
                .getMessage().contains("size limit"));
    }

    private record Seed(String pin, Map<String, byte[]> files) {
        private ByteArrayInputStream open(String path) {
            var bytes = files.get(path);
            return bytes != null ? new ByteArrayInputStream(bytes) : null;
        }
    }

    private static Seed fixture() {
        var script = SCRIPT.getBytes(StandardCharsets.UTF_8);
        var sha = ScriptBundle.sha256(script);
        var manifest = manifest(ScriptBundleTest.entry("skill", KEY.id(), sha));
        return new Seed(ScriptBundle.sha256(manifest), new HashMap<>(Map.of(
                ROOT + "current.json", manifest, ROOT + "bundles/" + sha + ".js", script)));
    }

    private static byte[] manifest(String entries) {
        return ("{\"schemaVersion\":1,\"apiVersion\":1,\"entries\":[" + entries + "]}").getBytes(StandardCharsets.UTF_8);
    }

    private static ScriptEngineBootstrap.Resources<String> fixtureResources() {
        return new ScriptEngineBootstrap.Resources<>() {
            @Override public String load(ScriptBundle bundle) { return bundle.fingerprint(); }
            @Override public CompletionStage<Void> retire(String ignored) { return CompletableFuture.completedFuture(null); }
            @Override public void close() {}
        };
    }

    private static <T> T done(CompletionStage<T> stage) throws Exception {
        return stage.toCompletableFuture().get(12, TimeUnit.SECONDS);
    }
}
