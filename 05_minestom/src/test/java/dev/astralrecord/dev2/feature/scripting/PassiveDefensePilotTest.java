package dev.astralrecord.dev2.feature.scripting;

import static dev.astralrecord.dev2.feature.scripting.PaladinDefensePilot.KEY;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.scripting.PassiveDefenseProgram.Owner;
import dev.astralrecord.dev2.feature.scripting.PassiveDefenseProgram.Published;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public class PassiveDefensePilotTest {
    private static final GraalScriptRuntime.Limits LIMITS = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(5),
            Duration.ofSeconds(2), 100_000, 1024, 1024);
    private static final String TEMPLATE = """
            {"schemaVersion":1,"phase":"incomingDefenseBeforeModifiers","sourceStat":"ATTACK",
            "targetStat":"DEFENSE","operation":"add_nonnegative_scaled","multiplier":%s}
            """;

    @Test(timeout = 30_000) public void evaluatesExactBaselineAfterGuestRuntimeCloses() throws Exception {
        var generation = master("m1");
        var passes = new AtomicInteger();
        try (var engine = Engine.create();
             var offTick = Executors.newSingleThreadExecutor();
             var registry = new ScriptRegistry<String, PassiveDefenseProgram>(1, ignored -> {})) {
            var loader = new PaladinDefensePilot(engine, LIMITS);
            var publisher = new ScriptGenerationPublisher<>(registry, () -> generation, candidate -> {
                passes.incrementAndGet();
                return loader.load(candidate);
            }, ignored -> {});
            var candidate = artifactOrFixture();
            offTick.submit(() -> { publisher.publish(candidate); publisher.publish(candidate); return null; })
                    .get(10, TimeUnit.SECONDS);
            assertEquals(1, passes.get());
            try (var lease = registry.acquire(KEY).orElseThrow()) {
                var published = new Published<>(lease.prepared());
                var owner = new Owner(UUID.randomUUID(), UUID.randomUUID(), 11);
                for (double attack : new double[]{-100, -0d, 0, 0.001, 1, 8.25, 100, 150, Double.MAX_VALUE}) {
                    double expected = Math.max(0d, attack) * 0.2; // SkillActions.defense baseline.
                    assertEquals(Double.doubleToRawLongBits(expected),
                            Double.doubleToRawLongBits(published.addition(generation, owner, owner, attack)));
                    assertEquals(0d, published.addition(generation, owner, null, attack), 0d);
                }
                assertEquals(0d, published.addition(generation, owner,
                        new Owner(UUID.randomUUID(), owner.character(), owner.generation()), 100), 0d);
                assertEquals(0d, published.addition(generation, owner,
                        new Owner(owner.connection(), UUID.randomUUID(), owner.generation()), 100), 0d);
                assertEquals(0d, published.addition(generation, owner,
                        new Owner(owner.connection(), owner.character(), owner.generation() - 1), 100), 0d);
                assertThrows(IllegalArgumentException.class, () -> published.addition(generation, owner, owner, Double.NaN));
                assertThrows(IllegalArgumentException.class,
                        () -> published.addition(generation, owner, owner, Double.POSITIVE_INFINITY));
                assertThrows(IllegalStateException.class, () -> published.addition(master("m1"), owner, owner, 100));
            }
        }
    }

    @Test(timeout = 30_000) public void stagingDoesNotReplaceGoodPlanOnInvalidUnavailableOrStaleGeneration() throws Exception {
        var original = master("m1");
        var staged = new AtomicReference<>(original);
        try (var engine = Engine.create();
             var offTick = Executors.newSingleThreadExecutor();
             var registry = new ScriptRegistry<String, PassiveDefenseProgram>(1, ignored -> {})) {
            var loader = new PaladinDefensePilot(engine, LIMITS);
            var publisher = new ScriptGenerationPublisher<>(registry, staged::get, loader, ignored -> {});
            var initial = bundle("0.2");
            offTick.submit(() -> { publisher.publish(initial); return null; }).get(10, TimeUnit.SECONDS);
            var version = registry.state().version();
            assertThrows(ExecutionException.class,
                    () -> offTick.submit(() -> { publisher.publish(bundle("Infinity")); return null; })
                            .get(10, TimeUnit.SECONDS));
            assertEquals(version, registry.state().version());
            assertThrows(ExecutionException.class,
                    () -> offTick.submit(() -> { publisher.publish(new ScriptBundle("missing", List.of())); return null; })
                            .get(10, TimeUnit.SECONDS));
            assertEquals(version, registry.state().version());

            var second = master("m2");
            var superseded = new ScriptGenerationPublisher<>(registry, staged::get, candidate -> {
                var plan = loader.load(candidate);
                staged.set(second);
                return plan;
            }, ignored -> {});
            assertThrows(ExecutionException.class,
                    () -> offTick.submit(() -> { superseded.publish(bundle("0.4")); return null; })
                            .get(10, TimeUnit.SECONDS));
            assertEquals(version, registry.state().version());

            try (var disconnected = Engine.create()) {
                var notAvailable = new PaladinDefensePilot(disconnected, LIMITS);
                disconnected.close();
                var unavailable = new ScriptGenerationPublisher<>(registry, staged::get, notAvailable, ignored -> {});
                assertThrows(ExecutionException.class,
                        () -> offTick.submit(() -> { unavailable.publish(bundle("0.5")); return null; })
                                .get(10, TimeUnit.SECONDS));
            }
            try (var pinned = registry.acquire(KEY).orElseThrow()) {
                var old = new Published<>(pinned.prepared());
                var owner = new Owner(UUID.randomUUID(), UUID.randomUUID(), 1);
                assertSame(original, pinned.prepared().master());
                assertEquals(20, old.addition(original, owner, owner, 100), 0d);
                assertThrows(IllegalStateException.class, () -> old.addition(second, owner, owner, 100));

                // Same script + new master is a separately prepared publication; delayed users may keep the old pair.
                offTick.submit(() -> { publisher.publish(initial); return null; }).get(10, TimeUnit.SECONDS);
                assertNotEquals(version, registry.state().version());
                try (var current = registry.acquire(KEY).orElseThrow()) {
                    assertSame(second, current.prepared().master());
                    assertEquals(20, new Published<>(current.prepared()).addition(second, owner, owner, 100), 0d);
                    assertEquals(20, old.addition(original, owner, owner, 100), 0d);
                }
            }
        }
    }

    @Test public void declarationDoesNotCoerceNumbersOrAcceptUnexpectedEffects() {
        String base = TEMPLATE.formatted("0.2");
        for (var malformed : List.of(TEMPLATE.formatted("\"0.2\""), TEMPLATE.formatted("null"),
                TEMPLATE.formatted("-0.2"), TEMPLATE.formatted("1.01"), TEMPLATE.formatted("1e-9999"),
                base.replace("DEFENSE", "MAGIC_DEFENSE"), base.replace("incomingDefenseBeforeModifiers", "allDamage"),
                base.replace("add_nonnegative_scaled", "execute"), base.replace("\"schemaVersion\":1", "\"schemaVersion\":2"),
                base.replace("\"multiplier\":", "\"multiplier\":0.9,\"multiplier\":"),
                base.replace("\"multiplier\":", "\"unknown\":0.9,\"multiplier\":"), base + "{}")) {
            assertThrows(IOException.class, () -> PassiveDefenseProgram.parse(malformed));
        }
    }

    private static ScriptRegistry.Master<String> master(String revision) {
        return new ScriptRegistry.Master<>(revision, "snapshot:" + revision, Set.of(KEY));
    }

    /** Node/toolchain parity may be verified by supplying the independently built TS artifact directory. */
    private static ScriptBundle artifactOrFixture() throws IOException {
        String root = System.getProperty("astralrecord.defensePilotArtifact");
        if (root == null || root.isBlank()) return bundle("0.2");
        var artifact = ScriptBundle.read(Path.of(root));
        assertTrue(artifact.entries().getFirst().id().equals(KEY.id()));
        return artifact;
    }

    private static ScriptBundle bundle(String coefficient) throws IOException {
        String code = "({id:'" + KEY.id() + "',compileDefense(){return " + TEMPLATE.formatted(coefficient) + ";}})";
        String digest = ScriptBundle.sha256(code.getBytes(StandardCharsets.UTF_8));
        return new ScriptBundle(digest, List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, KEY.id(), digest, code)));
    }
}
