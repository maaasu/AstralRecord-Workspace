package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.ScriptGenerationPublisher;
import dev.astralrecord.dev2.feature.scripting.SelfHealProgram;
import dev.astralrecord.dev2.feature.scripting.WizardSelfHealPilot;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.EntitySoundEffectPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public final class CompiledSelfHealEffectTest {
    private static final ScriptRegistry.Key KEY = WizardSelfHealPilot.KEY;
    private static final String DECLARATION = """
            {schemaVersion:1,phase:'selfHealBeforeSettlement',target:'self',percentKey:'healPercent',fallbackPercent:25,
             capPercent:100,initialRingParticle:'end_rod',initialRingRadius:0.8,initialRingPoints:28,
             initialPointParticle:'heart',initialPointHeight:1,recoveredLineParticle:'end_rod',recoveredLineHeight:1.8,
             recoveredLineStep:0.35,recoveredSound:'block.beacon.activate',recoveredSoundVolume:0.4,recoveredSoundPitch:1.45}
            """;

    @Test(timeout = 35_000) public void exactLegacyEffectsAndSettlementWithResolvedMasterAndSigil() throws Exception {
        var program = compiled();
        for (var option : List.of(Scenario.RECOVER, Scenario.FULL, Scenario.BLOCKED, Scenario.CANCELLED, Scenario.NO_MANA)) {
            var legacy = run(null, option);
            var migrated = run(program, option);
            assertEquals(option.name(), legacy, migrated);
            switch (option) {
                case RECOVER -> {
                    assertEquals(17.2, migrated.hp(), 1e-4);
                    assertEquals(List.of("healed-before-settlement:100.0:0"), migrated.calls());
                    assertEquals(List.of("minecraft:block.beacon.activate", "minecraft:block.beacon.power_select"),
                            migrated.events().stream().filter(SoundCue.class::isInstance)
                                    .map(SoundCue.class::cast).map(SoundCue::key).toList());
                }
                case FULL, BLOCKED -> {
                    assertTrue(migrated.calls().isEmpty());
                    assertEquals(29, migrated.events().stream().filter(ParticlePacket.class::isInstance).count());
                    assertEquals(List.of("minecraft:block.beacon.power_select"),
                            migrated.events().stream().filter(SoundCue.class::isInstance)
                                    .map(SoundCue.class::cast).map(SoundCue::key).toList());
                }
                case CANCELLED, NO_MANA -> {
                    assertEquals(option == Scenario.NO_MANA ? 50 : 100, migrated.mana(), 0d);
                    assertEquals(0, migrated.cooldown());
                    assertTrue(migrated.events().isEmpty());
                }
            }
            if (option == Scenario.RECOVER || option == Scenario.FULL || option == Scenario.BLOCKED) {
                assertEquals(34, migrated.mana(), 0d);
                assertEquals(100, migrated.cooldown());
            }
        }
    }

    @Test(timeout = 25_000) public void validatesDeclarationBeforePublicationAndDoesNotInventMasterValues() throws Exception {
        var master = new ScriptRegistry.Master<>("fixture", "api-master", Set.of(KEY));
        try (var engine = Engine.create();
             var stage = Executors.newSingleThreadExecutor();
             var registry = new ScriptRegistry<String, SelfHealProgram>(1, ignored -> {})) {
            var loader = loader(engine);
            var publication = new ScriptGenerationPublisher<>(registry, () -> master, loader, ignored -> {});
            stage.submit(() -> { publication.publish(fixture(DECLARATION)); return null; }).get(10, TimeUnit.SECONDS);
            var original = registry.state().version();
            for (var invalid : List.of(DECLARATION.replace("target:'self'", "target:'party'"),
                    DECLARATION.replace("initialRingPoints:28", "initialRingPoints:1000"),
                    DECLARATION.replace("recoveredLineStep:0.35", "recoveredLineStep:0"),
                    DECLARATION.replace("fallbackPercent:25", "fallbackPercent:NaN"),
                    DECLARATION.replace("recoveredSound:'block.beacon.activate'", "recoveredSound:'custom:unchecked'"))) {
                assertThrows(java.util.concurrent.ExecutionException.class, () ->
                        stage.submit(() -> { publication.publish(fixture(invalid)); return null; }).get(10, TimeUnit.SECONDS));
                assertEquals(original, registry.state().version());
            }
            try (var prepared = registry.acquire(KEY).orElseThrow()) {
                var math = prepared.prepared().environment();
                assertEquals(5, math.baseAmount(20, new JsonObject()), 0d);
                var values = new JsonObject();
                values.addProperty("healPercent", "40");
                assertEquals(5, math.baseAmount(20, values), 0d);
                values.addProperty("healPercent", 0);
                assertEquals(5, math.baseAmount(20, values), 0d);
                values.addProperty("healPercent", Double.POSITIVE_INFINITY);
                assertEquals(5, math.baseAmount(20, values), 0d);
                values.addProperty("healPercent", 80);
                assertEquals(16, math.baseAmount(20, values), 0d);
                values.addProperty("healPercent", 200);
                assertEquals(20, math.baseAmount(20, values), 0d);
            }
        }
    }

    @Test(timeout = 35_000) public void castAlreadyQueuedUsesInitialCompiledPlanAndRecordsAcceptedFlow() throws Exception {
        var original = compiled();
        var updated = compile(fixture(DECLARATION.replace("capPercent:100", "capPercent:10")
                .replace("fallbackPercent:25", "fallbackPercent:10")));
        assertEquals(17.2, run(original, Scenario.RECOVER, updated).hp(), 1e-4);
        assertEquals(13.6, run(updated, Scenario.RECOVER, null).hp(), 1e-4);
    }

    private enum Scenario { RECOVER, FULL, BLOCKED, CANCELLED, NO_MANA }
    private record SoundCue(String key, float volume, float pitch) {}
    private record Observation(float hp, double mana, long cooldown, List<Object> events,
                               List<String> calls, List<SkillCasting.Result> results) {}

    private static Observation run(SelfHealProgram program, Scenario scenario) throws Exception {
        return run(program, scenario, null);
    }

    private static Observation run(SelfHealProgram program, Scenario scenario, SelfHealProgram replacement) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(5, 64, 5);
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var events = new ArrayList<Object>();
        var player = join(world, origin, events);
        try {
            player.setHealth(scenario == Scenario.FULL ? 20 : 10);
            if (scenario == Scenario.BLOCKED) player.setTag(SkillEffects.HEALING_BLOCKED, true);
            var definition = new SkillDefinition(JsonParser.parseString("""
                    {"id":"wizard_self_heal","implementationId":"wizard_self_heal",
                     "params":{"healPercent":15},"resourceType":"MANA","resourceCost":33,"castTimeTicks":4,
                     "cooldownTicks":100,"allowedSigilIds":["fixture-sigil"],"sigilSlotsByLevel":[{"level":1,"slots":1}],
                     "levels":[{"level":2,"paramDeltas":{"healPercent":5}}],
                     "onCast":{"sound":"block.beacon.power_select"}}
                    """).getAsJsonObject());
            var skill = new CharacterState.Skill(definition.id(), 2, UUID.randomUUID(), 0,
                    List.of(new CharacterState.Sigil(UUID.randomUUID(), "fixture-sigil", "support", 0)));
            var resolved = definition.resolve(skill, id -> JsonParser.parseString("""
                    {"sigil":{"equipGroupId":"support","modifiers":[{"status":"SUPPORT_POWER","value":20}]}}
                    """).getAsJsonObject());
            var stats = new HashMap<>(Map.of("MAX_MANA", scenario == Scenario.NO_MANA ? 50d : 100d,
                    "MAX_ENERGY", 100d,"SUPPORT_POWER", 30d,"HEALING_INCREASE", 20d));
            resolved.bonuses().forEach((key, value) -> stats.merge(key, value, Double::sum));
            var casting = new SkillCasting();
            casting.tick(player, stats, null);
            var alive = new AtomicBoolean(true);
            var healed = new ArrayList<String>();
            var results = new ArrayList<SkillCasting.Result>();
            var resources = new SkillEffects.Resources() {
                @Override public void healed(Player source, Player target, float amount) {
                    assertSame(player, source);
                    assertSame(player, target);
                    assertTrue(amount > 0f);
                    healed.add("healed-before-settlement:" + casting.currentMana() + ":" + casting.remaining(definition.cooldownId()));
                }
            };
            var magic = new MagicMigrationEffects();
            var cast = new SkillEffects.Cast(player, world, origin.asVec(), origin.asVec().add(0, 1.6, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), resolved.params(), stats,
                    ignored -> {}, ignored -> {}, alive::get, ignored -> null, new SkillTargeting(ignored -> false),
                    Set.of(), resources, 1d, magic, "", alive::get);
            var effects = new SkillEffects(ignored -> null, ignored -> false, resources);
            var published = new AtomicReference<>(program);
            var captured = published.get();
            var prepared = captured == null ? null : new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                    new MasterData(CompiledSelfHealEffectTest::fixtureMaster).refresh(), "fixture", KEY.id(), "c".repeat(64),
                    invocation -> invocation.executeSelfHeal(captured));
            var flow = new SkillDefinition.Resolved(new JsonObject(), Map.of(), Set.of(), 0, 0, Map.of());
            events.clear();
            if (program != null) {
                assertFalse(effects.supports(definition.implementationId()));
                assertFalse("Unpinned public dispatch must not run legacy Java or settle the cast",
                        effects.execute(player, definition.implementationId(), resolved.params(), stats, resolved.sigils(),
                                ignored -> {}, alive::get));
                assertTrue(events.isEmpty());
            }
            var accepted = casting.start(player, definition, resolved, stats, alive::get,
                    () -> captured == null ? SkillEffects.Execution.of(legacySelfHeal(cast))
                            : effects.executeActive(player, prepared, resolved.params(), stats, resolved.sigils(),
                                    ignored -> {}, ignored -> {}, alive::get, "", alive::get, false,
                                    id -> id.equals("mage_arcane_flow") ? flow : null), results::add);
            if (replacement != null) published.set(replacement);
            assertEquals(scenario == Scenario.NO_MANA ? SkillCasting.Result.NO_MANA : SkillCasting.Result.ACCEPTED, accepted);
            for (int tick = 0; tick < 3; tick++) {
                assertTrue(events.isEmpty());
                if (scenario == Scenario.CANCELLED && tick == 1) alive.set(false);
                casting.tick(player, stats, null);
            }
            assertTrue(events.isEmpty());
            casting.tick(player, stats, null);
            if (scenario == Scenario.RECOVER) {
                assertEquals(1, events.stream().filter(ParticlePacket.class::isInstance).map(ParticlePacket.class::cast)
                        .filter(packet -> packet.particle().equals(Particle.HEART)).count());
                assertTrue(events.stream().filter(ParticlePacket.class::isInstance).count() > 29);
            }
            if (program != null) {
                var castWasAccepted = scenario != Scenario.CANCELLED && scenario != Scenario.NO_MANA;
                assertEquals(castWasAccepted ? 5d : 0d,
                        MagicArcaneFlow.castTimeReduction(player, "mage_fireball", true, flow), 0d);
            }
            return new Observation(player.getHealth(), casting.currentMana(), casting.remaining(definition.cooldownId()),
                    List.copyOf(events), List.copyOf(healed), List.copyOf(results));
        } finally {
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    // テスト内の凍結した比較基準。ゲーム内の発動経路からは到達できない。
    private static boolean legacySelfHeal(SkillEffects.Cast cast) {
        double rate = Math.min(100, cast.positive("healPercent", 25)) / 100;
        SkillVisuals.ring(cast.instance(), cast.feet(), 0.8, 28, Particle.END_ROD);
        SkillVisuals.point(cast.instance(), cast.feet().add(0, 1, 0), Particle.HEART);
        if (MagicSkillEffects.heal(cast, cast.player(), cast.player().getAttributeValue(Attribute.MAX_HEALTH) * rate,
                cast.stats())) {
            SkillVisuals.line(cast.instance(), cast.feet(), cast.feet().add(0, 1.8, 0), 0.35, Particle.END_ROD);
            cast.sound(cast.feet(), "block.beacon.activate", 0.40f, 1.45f);
        }
        return true;
    }

    private static Player join(InstanceContainer world, Pos origin, List<Object> events) throws Exception {
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof ParticlePacket particle) events.add(particle);
                if (packet instanceof SoundEffectPacket sound)
                    cue(events, sound.soundEvent().key().asString(), sound.volume(), sound.pitch());
                if (packet instanceof EntitySoundEffectPacket sound)
                    cue(events, sound.soundEvent().key().asString(), sound.volume(), sound.pitch());
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        wire.setClientState(ConnectionState.PLAY);
        wire.setServerState(ConnectionState.PLAY);
        var player = new Player(wire, new GameProfile(UUID.randomUUID(), "HealFixture"));
        wire.setPlayer(player);
        player.setInstance(world, origin).get(5, TimeUnit.SECONDS);
        return player;
    }

    private static void cue(List<Object> events, String key, float volume, float pitch) {
        if (key.equals("minecraft:block.beacon.activate") || key.equals("minecraft:block.beacon.power_select"))
            events.add(new SoundCue(key, volume, pitch));
    }

    public record SharedReceipt(float health, double mana, long cooldown) {}

    public static SharedReceipt runPublishedSharedHeal(
            ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution> program,
            SkillDefinition definition) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(5, 64, 5);
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var player = join(world, origin, new ArrayList<>());
        try {
            player.setHealth(5);
            var effects = new SkillEffects(ignored -> null, ignored -> false);
            var stats = Map.of("MAX_MANA", 100d, "MAX_ENERGY", 100d);
            var cast = new SkillCasting();
            cast.tick(player, stats, null);
            var resolved = definition.resolve(new CharacterState.Skill(definition.id(), 1, UUID.randomUUID(), 0,
                    List.of()), ignored -> null);
            assertEquals(SkillCasting.Result.ACCEPTED, cast.start(player, definition, resolved, stats, () -> true,
                    () -> effects.executeActive(player, program, resolved.params(), stats, resolved.sigils(),
                            ignored -> {}, ignored -> {}, () -> true, "", () -> true, false, ignored -> null), ignored -> {}));
            return new SharedReceipt(player.getHealth(), cast.currentMana(), cast.remaining(definition.cooldownId()));
        } finally {
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    private static JsonElement fixtureMaster(String path) {
        if (path.equals("master-data/health")) return JsonParser.parseString("""
                {"lastSeedRunId":"32495651-c10f-4170-a96f-76e201426b43","lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-07T00:00:00Z"}
                """);
        if (path.startsWith("Skill/details?") || path.startsWith("Class/details?") || path.startsWith("Item/details?"))
            return JsonParser.parseString("{\"generation\":\"fixture\",\"total\":0,\"items\":[]}");
        if (path.equals("master-data/runtime-filebase"))
            return JsonParser.parseString("{\"schemaVersion\":1,\"files\":[]}");
        if (path.equals("Mob?category=NPC")) return JsonParser.parseString("[]");
        throw new AssertionError(path);
    }

    private static SelfHealProgram compiled() throws Exception {
        String built = System.getProperty("astralrecord.selfHealArtifact");
        return compile(built == null ? fixture(DECLARATION) : ScriptBundle.read(Path.of(built)));
    }

    private static SelfHealProgram compile(ScriptBundle bundle) throws Exception {
        try (var engine = Engine.create(); var stage = Executors.newSingleThreadExecutor()) {
            return stage.submit(() -> loader(engine).load(bundle)).get(15, TimeUnit.SECONDS);
        }
    }

    private static WizardSelfHealPilot loader(Engine engine) {
        return new WizardSelfHealPilot(engine, new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8),
                Duration.ofSeconds(2), 100_000, 4096, 4096), ignored -> {});
    }

    private static ScriptBundle fixture(String declaration) {
        var source = "({id:'wizard_self_heal',compileSelfHeal(){return " + declaration + ";}})";
        String fingerprint = UUID.nameUUIDFromBytes(source.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        return new ScriptBundle(fingerprint, List.of(new ScriptBundle.Entry(
                ScriptBundle.Kind.SKILL, KEY.id(), fingerprint, source)));
    }
}
