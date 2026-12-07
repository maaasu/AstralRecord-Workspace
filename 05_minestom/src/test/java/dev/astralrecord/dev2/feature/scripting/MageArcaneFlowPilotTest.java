package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.graalvm.polyglot.Engine;
import org.junit.Assume;
import org.junit.Test;

public final class MageArcaneFlowPilotTest {
    private static final String NEXT = "wizard_self_heal";
    private static final String MAGIC = "adventurer_lightning_bolt";
    private static final String PHYSICAL = "paladin_shield_bash";
    private static final String DECLARATION = """
            {"schemaVersion":1,"phase":"beforeMagicCastTiming","history":"lastAcceptedImplementation",
            "condition":"differentImplementation","percentKey":"castTimeReductionPercent",
            "missingOrNonNumeric":"legacyDefault","nonFinite":"noReduction","range":"legacyClamp"}
            """;
    private static final GraalScriptRuntime.Limits LIMITS = new GraalScriptRuntime.Limits(
            1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 1024, 1024);

    @Test public void rejectsUnsupportedShapeAndUnexpectedStateOrMasterValues() {
        for (var invalid : List.of(
                DECLARATION.replace("\"schemaVersion\":1", "\"schemaVersion\":\"1\""),
                DECLARATION.replace("\"schemaVersion\":1", "\"schemaVersion\":1,\"schemaVersion\":1"),
                DECLARATION.replace("\"phase\":\"beforeMagicCastTiming\",", ""),
                DECLARATION.replace("lastAcceptedImplementation", "lastMagicImplementation"),
                DECLARATION.replace("castTimeReductionPercent", "manaCost"),
                DECLARATION.replace("\"range\":\"legacyClamp\"", "\"range\":\"legacyClamp\",\"previous\":\"effect\""),
                DECLARATION.replace("\"range\":\"legacyClamp\"", "\"range\":\"legacyClamp\",\"percent\":8.75"),
                DECLARATION.replace("\"range\":\"legacyClamp\"", "\"range\":\"legacyClamp\",\"history\":\"lastAcceptedImplementation\""),
                DECLARATION + "{}",
                DECLARATION + " ".repeat(1024),
                "[]")) {
            assertThrows(invalid, IOException.class, () -> ArcaneFlowProgram.parse(invalid));
        }
    }

    @Test public void resolvesOnlyConfiguredBoundMasterAndDoesNotWriteHistoryOrParameters() throws Exception {
        var program = ArcaneFlowProgram.parse(DECLARATION);
        assertParity(program);
    }

    @Test public void rejectsWrongManifestIdentityAndDisposesFailedGuestPreparation() throws Exception {
        var observed = new AtomicReference<GraalScriptRuntime>();
        try (var engine = engine()) {
            var pilot = new MageArcaneFlowPilot(engine, LIMITS, observed::set);
            var entry = new ScriptBundle.Entry(ScriptBundle.Kind.BOSS, "mage_arcane_flow", "a".repeat(64), "{}");
            assertThrows(IOException.class, () -> pilot.load(new ScriptBundle("b".repeat(64), List.of(entry))));
            assertNull(observed.get());

            var invalid = bundle("({id:'mage_arcane_flow',compileArcaneFlow(){return {schemaVersion:1}}})");
            var capability = capability(pilot);
            var compiler = new ScriptCapabilityCompiler(List.of(capability));
            assertThrows(IOException.class, () -> compiler.prepare(invalid, "c".repeat(64)));
            assertNull(observed.get());
            assertThrows(IOException.class, () -> compiler.prepare(invalid, invalid.fingerprint()));
            assertNotNull(observed.get());
            assertTrue(observed.get().termination().toCompletableFuture().isDone());
        }
    }

    @Test public void preparesOnWorkerAndEvaluatesAfterGuestAndEngineClosure() throws Exception {
        var source = bundle("({id:'mage_arcane_flow',compileArcaneFlow(){return " + DECLARATION + ";}})");
        assertParity(prepareAndClose(source, source.fingerprint()));
    }

    /** Pass an artifact built by the isolated TypeScript CLI; ordinary Java tests do not require Node.js. */
    @Test public void compiledTypeScriptArtifactProducesAnInertPlan() throws Exception {
        String dir = System.getProperty("astralrecord.test.arcaneFlowArtifact");
        Assume.assumeNotNull(dir);
        var source = ScriptBundle.read(Path.of(dir));
        String expectedFingerprint = System.getProperty("astralrecord.test.arcaneFlowFingerprint");
        assertNotNull(expectedFingerprint);
        assertParity(prepareAndClose(source, expectedFingerprint));
    }

    private static void assertParity(ArcaneFlowProgram program) {
        var key = "castTimeReductionPercent";
        var current = new JsonObject();
        current.addProperty(key, 6.25);
        var original = current.deepCopy();
        assertEquals(0, program.castTimeReduction(NEXT, true, NEXT, current), 0);
        assertEquals(0, program.castTimeReduction(NEXT, false, MAGIC, current), 0);
        assertEquals(0, program.castTimeReduction(NEXT, true, null, current), 0);
        assertEquals(0, program.castTimeReduction(NEXT, true, PHYSICAL, null), 0);
        assertEquals(6.25, program.castTimeReduction(NEXT, true, MAGIC, current), 0);
        assertEquals(6.25, program.castTimeReduction(NEXT, true, PHYSICAL, current), 0);
        assertEquals(6.25, program.castTimeReduction(NEXT, true, MAGIC, current), 0);
        assertEquals(original, current);

        // At master refresh the host can retain history while supplying a new
        // resolved master. A world/session transition instead clears history.
        var refreshed = new JsonObject();
        refreshed.addProperty(key, 8.75);
        assertEquals(8.75, program.castTimeReduction(NEXT, true, MAGIC, refreshed), 0);
        assertEquals(0, program.castTimeReduction(NEXT, true, null, refreshed), 0);
        assertEquals(6.25, program.castTimeReduction(NEXT, true, MAGIC, current), 0);

        assertEquals(5, program.castTimeReduction(NEXT, true, MAGIC, new JsonObject()), 0);
        for (String malformed : List.of("null", "true", "{}", "[]", "\"8.75\"")) {
            var master = new JsonObject();
            master.add(key, JsonParser.parseString(malformed));
            assertEquals(5, program.castTimeReduction(NEXT, true, MAGIC, master), 0);
        }
        for (double invalid : new double[]{Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, -2}) {
            var master = new JsonObject();
            master.addProperty(key, invalid);
            assertEquals(0, program.castTimeReduction(NEXT, true, MAGIC, master), 0);
        }
        refreshed.addProperty(key, 12);
        assertEquals(10, program.castTimeReduction(NEXT, true, MAGIC, refreshed), 0);
    }

    private static ArcaneFlowProgram prepareAndClose(ScriptBundle source, String fingerprint) throws Exception {
        var caller = Thread.currentThread();
        var runtime = new AtomicReference<GraalScriptRuntime>();
        var preparedOn = new AtomicReference<Thread>();
        try (var worker = Executors.newSingleThreadExecutor(); var engine = engine()) {
            var loader = new MageArcaneFlowPilot(engine, LIMITS, allocated -> {
                preparedOn.set(Thread.currentThread());
                runtime.set(allocated);
            });
            var capability = capability(loader);
            var compiler = new ScriptCapabilityCompiler(List.of(capability));
            var generation = worker.submit(() -> compiler.prepare(source, fingerprint)).get(25, TimeUnit.SECONDS);
            assertNotSame(caller, preparedOn.get());
            assertNotNull(runtime.get());
            assertTrue(runtime.get().termination().toCompletableFuture().isDone());
            assertEquals(fingerprint, generation.manifestFingerprint());
            return generation.required(capability);
        }
    }

    private static ScriptCapabilityCompiler.Capability<ArcaneFlowProgram> capability(MageArcaneFlowPilot pilot) {
        return ScriptCapabilityCompiler.Capability.inert(MageArcaneFlowPilot.KEY, ArcaneFlowProgram.class, pilot);
    }

    private static Engine engine() {
        return Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
    }

    private static ScriptBundle bundle(String source) {
        var digest = ScriptBundle.sha256(source.getBytes(StandardCharsets.UTF_8));
        return new ScriptBundle("b".repeat(64), List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, MageArcaneFlowPilot.KEY.id(), digest, source)));
    }
}
