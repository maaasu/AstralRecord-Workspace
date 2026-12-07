package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.*;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public class CompiledShieldRechargePublicationTest {
    private static final String FIXTURE_JS = """
            ({id:'administrator_shield_recharge',compileShieldRecharge(){return {
              version:1,behavior:'increaseMaxShieldAndConfigureIncrementalRecharge',
              maximumBonusParameter:'maxShield',delaySecondsParameter:'rechargeDelaySeconds',
              percentPerSecondParameter:'rechargePercentPerSecond'
            };}})
            """;
    private static final String VALID = """
            {"maxShield":30,"rechargeDelaySeconds":8,"rechargePercentPerSecond":2}
            """;

    @Test(timeout = 40_000) public void publishedMasterAndExecutableRemainTheSameUntilBothValuesAndReferencesValidate() throws Exception {
        var originalBundle = bundle(officialSource());
        // 正しいゲスト文法だが、REST側に存在しない参照名。
        var wrongReference = bundle(FIXTURE_JS.replace("'rechargeDelaySeconds'", "'absentDelaySeconds'"));
        var newNames = bundle(FIXTURE_JS.replace("'rechargeDelaySeconds'", "'nextDelaySeconds'"));
        var rest = new Rest();
        var script = new AtomicReference<>(originalBundle);
        var published = new AtomicInteger();
        var attach = new MasterData.AttachmentKey<>(ShieldRechargeProgram.Published.class);
        var programs = new java.util.HashMap<String, ShieldRechargeProgram>();
        var masters = new MasterData(rest, attach, candidate -> {
            try {
                var staged = script.get();
                var prepared = programs.get(staged.fingerprint());
                if (prepared == null) {
                    try (var resource = new Verified(candidate)) {
                        prepared = resource.load(staged);
                    }
                }
                // キャッシュ済み宣言でも、RESTとの組の検証は毎回行い、不適合は公開しない。
                prepared.validateMaster(candidate);
                return new ShieldRechargeProgram.Published(candidate, staged.fingerprint(), prepared);
            } catch (IOException rejected) {
                throw rejected;
            } catch (Exception failure) {
                throw new IOException("Shield policy fixture could not prepare", failure);
            }
        }, (candidate, value) -> assertTrue(value.matches(candidate, script.get().fingerprint())),
                (candidate, value) -> {
                    programs.put(value.generation(), value.program());
                    published.incrementAndGet();
                });
        var original = masters.refresh();
        var originalProgram = original.attachment(attach).orElseThrow();
        assertEquals(new ShieldRechargeProgram.Plan(30, 160, 2), plan(originalProgram));
        for (String invalid : List.of(
                "{\"rechargeDelaySeconds\":8,\"rechargePercentPerSecond\":2}",
                "{\"maxShield\":\"30\",\"rechargeDelaySeconds\":8,\"rechargePercentPerSecond\":2}",
                "{\"maxShield\":30,\"rechargeDelaySeconds\":1e999,\"rechargePercentPerSecond\":2}",
                "{\"maxShield\":30,\"rechargeDelaySeconds\":107374183,\"rechargePercentPerSecond\":2}")) {
            rest.change(invalid);
            assertThrows(IOException.class, masters::refreshIfChanged);
            assertSame(original, masters.snapshot());
            assertSame(originalProgram, masters.snapshot().attachment(attach).orElseThrow());
        }
        rest.change(VALID);
        // 同じREST候補に対してスクリプトの参照だけ変えても公開されない。
        script.set(wrongReference);
        assertThrows(IOException.class, masters::refresh);
        assertSame(original, masters.snapshot());
        assertSame(originalProgram, masters.snapshot().attachment(attach).orElseThrow());
        assertEquals(1, published.get());

        script.set(newNames);
        rest.change("""
                {"maxShield":13.5,"nextDelaySeconds":0.225,"rechargePercentPerSecond":3.5}
                """);
        var changed = masters.refresh();
        var changedProgram = changed.attachment(attach).orElseThrow();
        assertNotSame(original, changed);
        assertNotSame(originalProgram.program(), changedProgram.program());
        assertEquals(2, published.get());
        assertEquals(new ShieldRechargeProgram.Plan(13.5, 5, 3.5), plan(changedProgram));
        assertEquals(new ShieldRechargeProgram.Plan(30, 160, 2), plan(originalProgram)); // Aの既取得物は変化しない。
    }

    @Test(timeout = 40_000) public void coldUsesAnApprovedOlderPackageOnlyAgainstTheSameMasterAndNeverRestoresAnOldMaster()
            throws Exception {
        var root = Files.createTempDirectory("recharge-publication-fixture");
        try {
            var invalidPackage = bundle(FIXTURE_JS.replace("'maxShield'", "'missingMaxShield'"));
            var currentPin = write(root.resolve("current"), invalidPackage);
            var lkgPin = write(root.resolve("last-known-good"), bundle(officialSource()));
            var config = new ScriptEngineBootstrap.TestDeployment(root, currentPin, Optional.of(lkgPin));
            var rest = new Rest();
            var sameOnBoot = new MasterData(rest).refresh();
            var live = boot(config, sameOnBoot);
            try (live; var lease = live.acquire(AdministratorShieldRechargePilot.KEY).orElseThrow()) {
                assertEquals(ScriptEngineBootstrap.Slot.LAST_KNOWN_GOOD, live.bootedFrom());
                assertSame(sameOnBoot, lease.prepared().master().snapshot());
                assertEquals(new ShieldRechargeProgram.Plan(30, 160, 2),
                        lease.prepared().environment().resolve(sameOnBoot.skill(ShieldRechargeProgram.ID)
                                .getAsJsonObject("params")));
            } finally {
                live.termination().toCompletableFuture().get(10, TimeUnit.SECONDS);
            }
            rest.change("{\"maxShield\":30,\"rechargeDelaySeconds\":\"8\",\"rechargePercentPerSecond\":2}");
            var incompatible = new MasterData(rest).refresh();
            assertNotEquals(sameOnBoot.revision(), incompatible.revision());
            // 両スロットの承認が有効でも、同一RESTが不適合なら起動不可。
            assertThrows(IOException.class, () -> boot(config, incompatible));
        } finally {
            try (var paths = Files.walk(root)) {
                for (var item : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(item);
            }
        }
    }

    @Test(timeout = 30_000) public void invalidLearnableLevelCannotHideBehindAValidBaseRow() throws Exception {
        var rest = new Rest();
        try (var candidate = new Verified(new MasterData(rest).refresh())) {
            var program = candidate.load(bundle(officialSource()));
            rest.skill.get().addProperty("maxLevel", 2);
            rest.skill.get().add("levels", JsonParser.parseString("""
                    [{"level":2,"paramDeltas":{"rechargeDelaySeconds":-8}}]
                    """));
            assertThrows(IOException.class, () -> program.validateMaster(new MasterData(rest).refresh()));
            rest.skill.get().add("levels", JsonParser.parseString("""
                    [{"level":2,"paramDeltas":{"rechargeDelaySeconds":"1"}}]
                    """));
            assertThrows(IOException.class, () -> program.validateMaster(new MasterData(rest).refresh()));
            rest.skill.get().add("levels", JsonParser.parseString("""
                    [{"level":2,"paramDeltas":{"rechargeDelaySeconds":1}}]
                    """));
            program.validateMaster(new MasterData(rest).refresh());
        }
    }

    private static ShieldRechargeProgram.Plan plan(ShieldRechargeProgram.Published published) {
        return published.program().resolve(published.master().skill(ShieldRechargeProgram.ID).getAsJsonObject("params"));
    }

    private static ScriptEngineBootstrap<MasterData.Snapshot, ShieldRechargeProgram> boot(
            ScriptEngineBootstrap.TestDeployment config, MasterData.Snapshot snapshot) throws Exception {
        var master = new ScriptRegistry.Master<>(snapshot.revision(), snapshot, Set.of(AdministratorShieldRechargePilot.KEY));
        return ScriptEngineBootstrap.start(Optional.of(config), master, () -> new Verified(snapshot)).orElseThrow();
    }

    private static String officialSource() {
        var property = System.getProperty("astralrecord.shieldRechargeGuestBase64");
        return property == null ? FIXTURE_JS : new String(java.util.Base64.getDecoder().decode(property), StandardCharsets.UTF_8);
    }

    private static ScriptBundle bundle(String source) throws Exception {
        var hash = sha256(source);
        return new ScriptBundle(hash, List.of(new ScriptBundle.Entry(
                ScriptBundle.Kind.SKILL, ShieldRechargeProgram.ID, hash, source)));
    }

    private static String sha256(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static String write(Path slot, ScriptBundle bundle) throws Exception {
        var entry = bundle.entries().getFirst();
        Files.createDirectories(slot.resolve("bundles"));
        Files.writeString(slot.resolve("bundles").resolve(entry.sha256() + ".js"), entry.source());
        var manifest = """
                {"schemaVersion":1,"apiVersion":1,"entries":[
                {"kind":"skill","id":"administrator_shield_recharge","file":"bundles/%1$s.js","sha256":"%1$s"}]}
                """.formatted(entry.sha256());
        Files.writeString(slot.resolve("current.json"), manifest);
        return sha256(manifest);
    }

    /** 実ブートと検証を、他の技能を含めない隔離環境へ接続する。 */
    private static final class Verified implements ScriptEngineBootstrap.Resources<ShieldRechargeProgram> {
        private final Engine engine = Engine.create();
        private final MasterData.Snapshot master;
        private final GraalScriptRuntime.Limits limits = new GraalScriptRuntime.Limits(
                1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);

        Verified(MasterData.Snapshot master) { this.master = master; }
        @Override public ShieldRechargeProgram load(ScriptBundle bundle) throws Exception {
            var plan = new AdministratorShieldRechargePilot(engine, limits, ignored -> {}).load(bundle);
            plan.validateMaster(master);
            return plan;
        }
        @Override public CompletionStage<Void> retire(ShieldRechargeProgram environment) {
            return CompletableFuture.completedFuture(null);
        }
        @Override public void close() { engine.close(); }
    }

    private static final class Rest implements MasterData.Source {
        final AtomicReference<UUID> revision = new AtomicReference<>(UUID.randomUUID());
        final AtomicReference<JsonObject> skill = new AtomicReference<>(row(VALID));
        void change(String params) {
            skill.set(row(params));
            revision.set(UUID.randomUUID());
        }
        @Override public JsonElement get(String path) {
            if (path.equals("master-data/health")) return JsonParser.parseString("""
                    {"lastSeedRunId":"%s","lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-07T00:00:00Z"}
                    """.formatted(revision.get()));
            if (path.startsWith("Skill/details?")) return JsonParser.parseString("""
                    {"generation":"shield-test","total":1,"items":[{"master":%s}]}
                    """.formatted(skill.get()));
            if (path.startsWith("Class/details?") || path.startsWith("Item/details?")) return JsonParser.parseString("""
                    {"generation":"shield-test","total":0,"items":[]}
                    """);
            if (path.equals("master-data/runtime-filebase")) return JsonParser.parseString("""
                    {"schemaVersion":1,"files":[]}
                    """);
            if (path.equals("Mob?category=NPC")) return JsonParser.parseString("[]");
            throw new AssertionError(path);
        }
        private static JsonObject row(String params) {
            return JsonParser.parseString("""
                    {"schemaVersion":1,"id":"administrator_shield_recharge","implementationId":"administrator_shield_recharge",
                    "passive":{"bindRequired":true},"maxLevel":1,"params":%s}
                    """.formatted(params)).getAsJsonObject();
        }
    }
}
