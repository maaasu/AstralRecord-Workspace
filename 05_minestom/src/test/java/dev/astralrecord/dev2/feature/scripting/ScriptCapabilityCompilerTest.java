package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.graalvm.polyglot.Engine;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class ScriptCapabilityCompilerTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();
    private static final ScriptRegistry.Key DEFENSE = PaladinDefensePilot.KEY;
    private static final ScriptRegistry.Key HEAL = key(ScriptRegistry.Kind.SKILL, "wizard_self_heal");
    private static final ScriptRegistry.Key WRONG_KIND = key(ScriptRegistry.Kind.BOSS, HEAL.id());

    @Test public void preservesOriginalManifestAndEntryWhenAdaptingSingleEntryLoaders() throws Exception {
        var source = bundle("defense", "heal");
        var seen = new ArrayList<ScriptBundle>();
        var defense = ScriptCapabilityCompiler.Capability.inert(DEFENSE, String.class, partition -> {
            seen.add(partition);
            return partition.entries().getFirst().source();
        });
        var heal = ScriptCapabilityCompiler.Capability.inert(HEAL, Integer.class, partition -> {
            seen.add(partition);
            return partition.entries().getFirst().source().length();
        });
        var plans = new ScriptCapabilityCompiler(List.of(defense, heal)).prepare(source, source.fingerprint());
        assertEquals(source.fingerprint(), plans.manifestFingerprint());
        assertEquals("defense", plans.required(defense));
        assertEquals(4, plans.required(heal).intValue());
        assertEquals(source.entries().getFirst().sha256(), plans.requiredSourceDigest(DEFENSE));
        assertEquals(source.entries().getLast().sha256(), plans.requiredSourceDigest(HEAL));
        assertNotEquals(plans.manifestFingerprint(), plans.requiredSourceDigest(HEAL));
        assertThrows(IllegalStateException.class, () -> plans.requiredSourceDigest(WRONG_KIND));
        for (int i = 0; i < 2; i++) {
            assertEquals(source.fingerprint(), seen.get(i).fingerprint());
            assertEquals(1, seen.get(i).entries().size());
            assertSame(source.entries().get(i), seen.get(i).entries().getFirst());
        }
        var wrongType = new ScriptCapabilityCompiler.Capability<>(HEAL, String.class, input -> input.result("wrong"));
        assertThrows(IllegalStateException.class, () -> plans.required(wrongType));
    }

    @Test public void checksEveryIdentityAndDigestBeforeRunningAnyCompiler() throws Exception {
        var calls = new AtomicInteger();
        var defense = new ScriptCapabilityCompiler.Capability<>(DEFENSE, String.class,
                input -> input.result("run" + calls.incrementAndGet()));
        var heal = new ScriptCapabilityCompiler.Capability<>(HEAL, String.class,
                input -> input.result("run" + calls.incrementAndGet()));
        var helper = new ScriptCapabilityCompiler(List.of(defense, heal));
        var approved = bundle("defense", "heal");
        assertThrows(IOException.class, () -> helper.prepare(approved, "0".repeat(64)));
        var wrongKind = build(DEFENSE, "defense", WRONG_KIND, "other");
        assertThrows(IOException.class, () -> helper.prepare(wrongKind, wrongKind.fingerprint()));
        assertThrows(IOException.class, () -> helper.prepare(
                new ScriptBundle(approved.fingerprint(), List.of(approved.entries().getFirst())), approved.fingerprint()));
        var unexpected = new ArrayList<>(approved.entries());
        unexpected.add(new ScriptBundle.Entry(ScriptBundle.Kind.BOSS, "extra",
                approved.entries().getFirst().sha256(), "defense"));
        assertThrows(IOException.class, () -> helper.prepare(
                new ScriptBundle(approved.fingerprint(), unexpected), approved.fingerprint()));
        var duplicate = new ScriptBundle(approved.fingerprint(), List.of(approved.entries().getFirst(), approved.entries().getFirst()));
        assertThrows(IOException.class, () -> helper.prepare(duplicate, approved.fingerprint()));
        var original = approved.entries().getLast();
        var broken = new ScriptBundle(approved.fingerprint(), List.of(approved.entries().getFirst(),
                new ScriptBundle.Entry(original.kind(), original.id(), original.sha256(), "wrong bytes")));
        assertThrows(IOException.class, () -> helper.prepare(broken, approved.fingerprint()));
        assertEquals(0, calls.get());
        assertThrows(IllegalArgumentException.class, () -> new ScriptCapabilityCompiler(List.of(defense, defense)));
    }

    @Test public void rejectsCompilerOutputForWrongEntryWrongManifestOrWrongSourceDigest() throws Exception {
        var source = bundle("defense", "heal");
        var heal = new ScriptCapabilityCompiler.Capability<>(HEAL, String.class, input -> input.result("ok"));
        List<ScriptCapabilityCompiler.Compiler<String>> wrongOutputs = List.of(
                input -> new ScriptCapabilityCompiler.Compiled<>(HEAL, input.manifestFingerprint(), input.entry().sha256(), "wrong"),
                input -> new ScriptCapabilityCompiler.Compiled<>(DEFENSE, "a".repeat(64), input.entry().sha256(), "wrong"),
                input -> new ScriptCapabilityCompiler.Compiled<>(DEFENSE, input.manifestFingerprint(), "b".repeat(64), "wrong"));
        for (var compiler : wrongOutputs) {
            var spec = new ScriptCapabilityCompiler.Capability<>(DEFENSE, String.class, compiler);
            var helper = new ScriptCapabilityCompiler(List.of(spec, heal));
            assertThrows(IOException.class, () -> helper.prepare(source, source.fingerprint()));
        }
    }

    @Test public void failedSecondCompilerCannotReplaceFirstGenerationOrAffectExistingPins() throws Exception {
        var aliveStagingWorkers = new AtomicInteger();
        var fail = new AtomicBoolean();
        var defense = new ScriptCapabilityCompiler.Capability<>(DEFENSE, String.class, input -> {
            aliveStagingWorkers.incrementAndGet();
            try { return input.result(input.entry().source()); }
            finally { aliveStagingWorkers.decrementAndGet(); }
        });
        var heal = new ScriptCapabilityCompiler.Capability<>(HEAL, String.class, input -> {
            aliveStagingWorkers.incrementAndGet();
            try {
                if (fail.get()) throw new IOException("script compiler fixture failure");
                return input.result(input.entry().source());
            } finally { aliveStagingWorkers.decrementAndGet(); }
        });
        var helper = new ScriptCapabilityCompiler(List.of(defense, heal));
        var master = new ScriptRegistry.Master<>("m1", "master", Set.of(DEFENSE, HEAL));
        var old = bundle("defense-original", "heal-original");
        var update = bundle("defense-update", "heal-update");
        var approvedPin = new AtomicReference<>(old.fingerprint());
        try (var registry = new ScriptRegistry<String, ScriptCapabilityCompiler.Generation>(1, ignored -> {})) {
            var publisher = new ScriptGenerationPublisher<>(registry, () -> master,
                    candidate -> helper.prepare(candidate, approvedPin.get()), ignored -> {});
            publisher.publish(old);
            try (var pinned = registry.acquire(DEFENSE).orElseThrow()) {
                var baseline = registry.state();
                fail.set(true);
                approvedPin.set(update.fingerprint());
                assertThrows(IOException.class, () -> publisher.publish(update));
                assertEquals(0, aliveStagingWorkers.get());
                assertEquals(baseline, registry.state());
                try (var current = registry.acquire(HEAL).orElseThrow()) {
                    assertSame(pinned.prepared(), current.prepared());
                }
                fail.set(false);
                publisher.publish(update);
                try (var current = registry.acquire(HEAL).orElseThrow()) {
                    assertEquals("defense-update", current.prepared().environment().required(defense));
                    assertEquals("heal-update", current.prepared().environment().required(heal));
                    assertEquals("defense-original", pinned.prepared().environment().required(defense));
                    assertEquals("heal-original", pinned.prepared().environment().required(heal));
                }
            }
        }
    }

    @Test public void actualDefensePilotCanPrepareItsPartitionWithoutOwningOtherCapabilities() throws Exception {
        var source = bundle("""
                ({id:'paladin_defense_conversion',compileDefense(){return {
                  schemaVersion:1,phase:'incomingDefenseBeforeModifiers',sourceStat:'ATTACK',
                  targetStat:'DEFENSE',operation:'add_nonnegative_scaled',multiplier:.2
                };}})
                """, "heal-fixture");
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 1024, 1024);
        try (var engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build()) {
            var pilot = new PaladinDefensePilot(engine, limits);
            var defense = ScriptCapabilityCompiler.Capability.inert(DEFENSE, PassiveDefenseProgram.class, pilot);
            var heal = new ScriptCapabilityCompiler.Capability<>(HEAL, String.class, input -> input.result("heal-validated"));
            var prepared = new ScriptCapabilityCompiler(List.of(defense, heal)).prepare(source, source.fingerprint());
            assertNotNull(prepared.required(defense));
            assertEquals("heal-validated", prepared.required(heal));
        }
    }

    private ScriptBundle bundle(String defense, String heal) throws IOException {
        return build(DEFENSE, defense, HEAL, heal);
    }

    private ScriptBundle build(ScriptRegistry.Key first, String a, ScriptRegistry.Key second, String b) throws IOException {
        Path directory = temp.newFolder().toPath();
        Files.createDirectory(directory.resolve("bundles"));
        var firstSha = ScriptBundleTest.script(directory, a);
        var secondSha = ScriptBundleTest.script(directory, b);
        var entries = ScriptBundleTest.entry(first.kind().name().toLowerCase(java.util.Locale.ROOT), first.id(), firstSha)
                + "," + ScriptBundleTest.entry(second.kind().name().toLowerCase(java.util.Locale.ROOT), second.id(), secondSha);
        ScriptBundleTest.manifest(directory, entries);
        return ScriptBundle.read(directory);
    }

    private static ScriptRegistry.Key key(ScriptRegistry.Kind kind, String id) {
        return new ScriptRegistry.Key(kind, id);
    }
}
