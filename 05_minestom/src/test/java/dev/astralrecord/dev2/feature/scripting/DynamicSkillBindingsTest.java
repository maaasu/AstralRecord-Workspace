package dev.astralrecord.dev2.feature.scripting;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.feature.scripting.DynamicSkillBindings.MasterCandidate;
import dev.astralrecord.dev2.feature.scripting.DynamicSkillBindings.MasterVersion;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import org.graalvm.polyglot.Engine;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;

public class DynamicSkillBindingsTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private static final MasterVersion BASE = new MasterVersion("revision-33", "rest-33");
    private static final MasterVersion NEXT = new MasterVersion("revision-35", "rest-35");
    private static final MasterVersion LATER = new MasterVersion("revision-36", "rest-36");
    private static final String A = "extension_fixture_a", B = "extension_fixture_b";
    private static final GraalScriptRuntime.Limits LIMITS = new GraalScriptRuntime.Limits(
            2, Duration.ofSeconds(12), Duration.ofSeconds(3), 100_000, 4096, 4096);

    @Test public void externalFirstWaitsThenTwoNewIdsUseRealGraalAndKeepExistingSeedBytes() throws Exception {
        var root = temporary.newFolder().toPath();
        try (var engine = engine()) {
            var coordinator = coordinator(root, engine);
            external(root, Map.of(A, script(A, "healingPower"), B, script(B, "recoverPercent")));
            coordinator.stageExternal(NEXT);
            assertFalse(coordinator.publishStaged());
            assertTrue(coordinator.current().isEmpty());
            coordinator.stageMaster(master(BASE));
            assertFalse(coordinator.publishStaged());
            assertTrue(coordinator.current().isEmpty());
            coordinator.stageMaster(master(NEXT));
            assertTrue(coordinator.publishStaged());

            var pair = coordinator.current().orElseThrow();
            assertEquals(NEXT, pair.master());
            assertTrue(pair.heal(BASE, A).isEmpty());
            assertTrue(pair.heal(NEXT, "not_declared").isEmpty());
            assertEquals(90.0, pair.heal(NEXT, A).orElseThrow()
                    .resolvedPercent(json("{\"healingPower\":90}")).orElseThrow(), 0.0);
            assertEquals(34.0, pair.heal(NEXT, B).orElseThrow()
                    .resolvedPercent(json("{\"recoverPercent\":34}")).orElseThrow(), 0.0);
            var plan = pair.heal(NEXT, B).orElseThrow();
            assertEquals(100.0, plan.resolvedPercent(json("{\"recoverPercent\":100}")).orElseThrow(), 0.0);
            for (var invalid : List.of("0", "-1", "100.01", "1e999", "\"34\"", "true", "null", "[]"))
                assertTrue(invalid, plan.resolvedPercent(json("{\"recoverPercent\":" + invalid + "}")).isEmpty());
            assertFalse(coordinator.publishStaged());
        }
    }

    @Test public void masterFirstAndMalformedOrMismatchedCandidatesLeaveOldPairVisible() throws Exception {
        var root = temporary.newFolder().toPath();
        try (var engine = engine()) {
            var coordinator = coordinator(root, engine);
            coordinator.stageMaster(master(BASE));
            assertFalse(coordinator.publishStaged());
            external(root, Map.of());
            coordinator.stageExternal(BASE);
            assertTrue(coordinator.publishStaged());
            var baseline = coordinator.current().orElseThrow();
            coordinator.stageMaster(master(NEXT));
            assertFalse(coordinator.publishStaged());
            assertSame(baseline, coordinator.current().orElseThrow());

            external(root, Map.of(A, script(A, "healingPower")));
            coordinator.stageExternal(NEXT);
            assertThrows(IOException.class, coordinator::publishStaged);
            assertSame(baseline, coordinator.current().orElseThrow());

            external(root, Map.of(A, withOldScriptCap(A, "healingPower"), B, script(B, "recoverPercent")));
            coordinator.stageExternal(NEXT);
            assertThrows(IOException.class, coordinator::publishStaged);
            assertSame(baseline, coordinator.current().orElseThrow());

            external(root, Map.of(A, script(A, "healingPower"), B, script(B, "recoverPercent")));
            coordinator.stageExternal(NEXT);
            assertTrue(coordinator.publishStaged());
            var active = coordinator.current().orElseThrow();
            coordinator.stageMaster(master(LATER)); // same IDs, different REST version
            assertFalse(coordinator.publishStaged());
            assertSame(active, coordinator.current().orElseThrow());
            assertTrue(active.heal(LATER, A).isEmpty());
        }
    }

    @Test public void unapprovedTamperedOrRevokedPackagesNeverPublish() throws Exception {
        var root = temporary.newFolder().toPath();
        try (var engine = engine()) {
            var coordinator = coordinator(root, engine);
            coordinator.stageMaster(master(NEXT));
            external(root, Map.of(A, script(A, "healingPower"), B, script(B, "recoverPercent")));
            Files.writeString(root.resolve("approved-current.sha256"), "9".repeat(64));
            assertThrows(IOException.class, () -> coordinator.stageExternal(NEXT));
            assertFalse(coordinator.publishStaged());
            assertTrue(coordinator.current().isEmpty());

            var hashes = external(root, Map.of(A, script(A, "healingPower"), B, script(B, "recoverPercent")));
            var altered = root.resolve("current/bundles/" + hashes.get(A) + ".js");
            Files.writeString(altered, script(A, "healingPower") + " /* tampered */");
            assertThrows(IOException.class, () -> coordinator.stageExternal(NEXT));
            assertTrue(coordinator.current().isEmpty());

            external(root, Map.of(A, script(A, "healingPower"), B, script(B, "recoverPercent")));
            coordinator.stageExternal(NEXT);
            Files.delete(root.resolve("approved-current.sha256"));
            assertThrows(IOException.class, coordinator::publishStaged);
            assertTrue(coordinator.current().isEmpty());
        }
    }

    @Test public void duplicateImplementationAndWrongRestParameterAreRejected() throws Exception {
        assertThrows(IOException.class, () -> MasterCandidate.fromRest(NEXT, Map.of(
                "book-a", row("book-a", A, "healingPower", "20"), "book-b", row("book-b", A, "healingPower", "60"))));
        assertThrows(IOException.class, () -> MasterCandidate.fromRest(NEXT, Map.of(
                "book-a", row("book-a", A, "healingPower", "\"20\""))));
    }

    @Test public void actualSkillDetailsWireRegistersActiveAndUsesRestLevelValue() throws Exception {
        // Unmodified output from the actual C# YAML parser -> SkillRepository -> SkillController fixture.
        var wire = json("""
                {"generation":"5b3558063313485593272cbc8daff7c3","total":1,"items":[{"master":{"schemaVersion":1,"id":"mage_fixture_shared_heal","type":"SKILL","implementationId":"mage_fixture_shared_heal","name":"Fixture shared heal","description":null,"icon":null,"iconTexture":null,"lore":[],"conditionalLore":[],"cooldownTicks":0,"cooldownId":null,"manaCost":0,"resourceType":null,"resourceCost":null,"castTimeTicks":0,"requiredLevel":1,"requiredStatuses":[],"onCast":null,"passive":null,"maxLevel":2,"levels":[{"level":2,"cooldownTicksDelta":0,"resourceCostDelta":0,"castTimeTicksDelta":0,"paramDeltas":{"healPercent":5},"statusModifiers":[]}],"sigilSlotsByLevel":[],"allowedSigilIds":[],"learnRequiredItems":[],"levelUpRequiredItems":[],"params":{"healPercent":25,"scriptBinding":{"capability":"shared-heal-v1","percentParam":"healPercent"}},"tags":["active","magic","support"]},"responseBodySha256":"ce9bdb0e04b08d189e9e15f0e65e7171611f6fbfcb65bd4896d32e3d90f048c3"}]}
                """);
        var generation = wire.get("generation").getAsString();
        var master = new MasterData(path -> {
            if (path.equals("master-data/health")) return json("""
                    {"lastSeedRunId":"32495651-c10f-4170-a96f-76e201426b43","lastSeedRunStatus":"SUCCEEDED",
                     "lastSucceededAt":"2026-12-07T00:00:00Z"}
                    """);
            if (path.startsWith("Skill/details?")) return wire;
            if (path.startsWith("Class/details?") || path.startsWith("Item/details?"))
                return json("{\"generation\":\"" + generation + "\",\"total\":0,\"items\":[]}");
            if (path.equals("master-data/runtime-filebase")) return json("{\"schemaVersion\":1,\"files\":[]}");
            if (path.equals("Mob?category=NPC")) return JsonParser.parseString("[]");
            throw new AssertionError(path);
        }).refresh();

        var id = "mage_fixture_shared_heal";
        var candidate = MasterCandidate.fromRest(master);
        assertEquals("healPercent", candidate.healBindings().get(new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, id)));
        var definition = new SkillDefinition(master.skill(id));
        assertFalse(definition.passive());
        var resolved = definition.resolve(new CharacterState.Skill(id, 2, UUID.randomUUID(), 0, List.of()), ignored -> null);
        assertEquals(30.0, resolved.params().get("healPercent").getAsDouble(), 0.0);

        var root = temporary.newFolder().toPath();
        try (var engine = engine()) {
            var coordinator = coordinator(root, engine);
            coordinator.stageMaster(candidate);
            external(root, Map.of(id, script(id, "healPercent")));
            coordinator.stageExternal(candidate.version());
            assertTrue(coordinator.publishStaged());
            var plan = coordinator.current().orElseThrow().heal(candidate.version(), id).orElseThrow();
            assertEquals(30.0, plan.resolvedPercent(resolved.params()).orElseThrow(), 0.0);
        }
    }

    @Test public void wrongBindingLocationTypeAndPassiveDataAreRejected() throws Exception {
        var rootLevel = row("book-a", A, "healingPower", "20");
        rootLevel.add("scriptBinding", rootLevel.getAsJsonObject("params").remove("scriptBinding"));
        assertThrows(IOException.class, () -> MasterCandidate.fromRest(NEXT, Map.of("book-a", rootLevel)));

        for (var raw : List.of("null", "false", "[]", "\"shared-heal-v1\"", "{}",
                "{\"capability\":true,\"percentParam\":\"healingPower\"}",
                "{\"capability\":\"shared-heal-v1\",\"percentParam\":20}",
                "{\"capability\":\"shared-heal-v1\",\"percentParam\":\"healingPower\",\"capPercent\":80}")) {
            var malformed = row("book-a", A, "healingPower", "20");
            malformed.getAsJsonObject("params").add("scriptBinding", JsonParser.parseString(raw));
            assertThrows(raw, IOException.class, () -> MasterCandidate.fromRest(NEXT, Map.of("book-a", malformed)));
        }
        for (var badPassive : List.of("{}", "false", "\"none\"")) {
            var invalid = row("book-a", A, "healingPower", "20");
            invalid.add("passive", JsonParser.parseString(badPassive));
            assertThrows(badPassive, IOException.class, () -> MasterCandidate.fromRest(NEXT, Map.of("book-a", invalid)));
        }
        var wrongType = row("book-a", A, "healingPower", "20");
        wrongType.add("type", new JsonPrimitive(true));
        assertThrows(IOException.class, () -> MasterCandidate.fromRest(NEXT, Map.of("book-a", wrongType)));
    }

    private static Engine engine() {
        return Engine.newBuilder().option("engine.WarnInterpreterOnly", "false").build();
    }

    private static DynamicSkillBindings coordinator(Path root, Engine engine) throws Exception {
        var seed = ScriptBundle.readBundled();
        assertFalse(seed.entries().isEmpty());
        // Byte-identity probes stand in for the existing host binders. Their gameplay is not re-executed here.
        var legacy = seed.entries().stream().map(entry -> new ScriptCapabilityCompiler.Capability<>(
                new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, entry.id()), String.class, input -> {
                    if (!entry.sha256().equals(input.entry().sha256())) throw new IOException("Seed changed");
                    return input.result(entry.sha256());
                })).<ScriptCapabilityCompiler.Capability<?>>map(capability -> capability).toList();
        return new DynamicSkillBindings(engine, LIMITS, legacy, root);
    }

    private static MasterCandidate master(MasterVersion version) throws IOException {
        return MasterCandidate.fromRest(version, version.equals(BASE) ? Map.of() : Map.of(
                "book-a", row("book-a", A, "healingPower", "20"),
                "book-b", row("book-b", B, "recoverPercent", "35")));
    }

    static JsonObject row(String id, String implementation, String parameter, String number) {
        return json("""
                {"id":"%s","implementationId":"%s","type":"SKILL","params":{"%s":%s,
                 "scriptBinding":{"capability":"shared-heal-v1","percentParam":"%s"}}}
                """.formatted(id, implementation, parameter, number, parameter));
    }

    static String script(String implementation, String parameter) {
        return """
                ({id:"%s", declareSharedHeal() {
                  return {capability:"shared-heal-v1", percentParam:"%s"};
                }})
                """.formatted(implementation, parameter);
    }

    private static String withOldScriptCap(String implementation, String parameter) {
        return script(implementation, parameter).replace("};", ", capPercent: 70};");
    }

    private static JsonObject json(String value) { return JsonParser.parseString(value).getAsJsonObject(); }

    static Map<String, String> external(Path root, Map<String, String> extra) throws Exception {
        var seed = ScriptBundle.readBundled();
        var current = root.resolve("current");
        Files.createDirectories(current.resolve("bundles"));
        var manifest = json("{\"schemaVersion\":1,\"apiVersion\":1,\"entries\":[]}");
        var hashes = new java.util.HashMap<String, String>();
        var sources = new java.util.LinkedHashMap<String, String>();
        seed.entries().forEach(entry -> sources.put(entry.id(), entry.source()));
        sources.putAll(extra);
        for (var entry : sources.entrySet()) {
            var bytes = entry.getValue().getBytes(StandardCharsets.UTF_8);
            var hash = ScriptBundle.sha256(bytes);
            hashes.put(entry.getKey(), hash);
            Files.write(current.resolve("bundles/" + hash + ".js"), bytes);
            manifest.getAsJsonArray("entries").add(json("""
                    {"kind":"skill","id":"%s","file":"bundles/%s.js","sha256":"%s"}
                    """.formatted(entry.getKey(), hash, hash)));
        }
        var bytes = manifest.toString().getBytes(StandardCharsets.UTF_8);
        // A test operator writes the receipt separately and before the atomic manifest switch.
        var receipt = Files.createTempFile(root, "approve-", ".tmp");
        Files.writeString(receipt, ScriptBundle.sha256(bytes));
        Files.move(receipt, root.resolve("approved-current.sha256"),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        var manifestFile = Files.createTempFile(current, "manifest-", ".tmp");
        Files.write(manifestFile, bytes);
        Files.move(manifestFile, current.resolve("current.json"),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        return hashes;
    }
}
