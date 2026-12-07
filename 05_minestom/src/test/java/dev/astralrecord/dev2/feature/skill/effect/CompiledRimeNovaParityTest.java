package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.RimeNovaProgram;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.WizardRimeNovaPilot;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.graalvm.polyglot.Engine;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

public final class CompiledRimeNovaParityTest {
    private static final String ID = "wizard_rime_nova";
    private static final Pos ORIGIN = new Pos(8, 64, 8);
    private static final Pos NEAR = ORIGIN.add(0, 0, 1.2);
    private static final Map<String, Double> STATS =
            Map.of("ATTACK", 20d, "INTELLIGENCE", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);
    private static final String DECLARATION = """
            {"version":1,"operation":"fixedOriginRimeWaves",
             "defaults":{"radius":8,"ratio":2.2,"burningMultiplier":1.4,"conditionChance":100,
               "frozenTicks":40,"chilledTicks":120,"maxTargets":8},
             "waves":{"centerHeight":0.6,"frames":9,"hitFrames":5,"interval":2,"snowPoints":28,
               "rodPoints":18,"rodHeight":0.28},
             "sigil":{"spokes":6,"down":0.52,"length":1.76,"spacing":0.2,"branchAt":1.3,
               "branchLength":0.5,"branchSpacing":0.18},
             "crystals":{"count":6,"width":0.22,"height":0.68,"baseLift":0.15,"lift":0.45,"yawStep":0.2,"tilt":0.1},
             "sounds":{"startVolume":1.2,"startPitch":0.65,"waveVolume":1,"wavePitch":1.65,
               "steamVolume":0.45,"steamPitch":1.6}}
            """;

    @Test(timeout = 45000) public void actualGuestMatchesExistingWavesAndNeverShortensBossFreeze() throws Exception {
        var path = System.getProperty("astralrecord.test.rimeNovaArtifact");
        ScriptBundle bundle;
        if (path != null) {
            bundle = ScriptBundle.read(Path.of(path));
            assertEquals(System.getProperty("astralrecord.test.rimeNovaFingerprint"), bundle.fingerprint());
        } else {
            var bundled = ScriptBundle.readBundled();
            var entries = bundled.entries().stream().filter(entry -> entry.id().equals(ID)).toList();
            assumeTrue("standalone artifact or an installed Rime Nova seed required", entries.size() == 1);
            bundle = new ScriptBundle(bundled.fingerprint(), entries);
        }
        var program = compile(bundle);
        for (var scenario : List.of("defaults", "burning", "boss", "zeroChance", "wall", "fixedCenter",
                "disconnectedOwner", "differentInstance", "failedConsumesBudget", "resolved")) {
            var old = run(null, scenario);
            var migrated = run(program, scenario);
            assertEquals(scenario, old, migrated);
            assertFalse(scenario, migrated.frames().getFirst().isEmpty()); // 発動地点の紋章は即時。
            assertTrue(scenario, migrated.crystals().getFirst().isEmpty());
            assertEquals(scenario, 6, migrated.crystals().get(1).size());
            assertTrue(scenario, migrated.crystals().getLast().isEmpty()); // 正常終了と中断で両方回収。
            assertEquals(scenario, 100, migrated.health().get(2), 0.0001); // 3体目は上限外。
            var hits = migrated.frames().stream().flatMap(List::stream).filter(Hit.class::isInstance).toList();
            if (scenario.equals("failedConsumesBudget")) {
                assertEquals(0, hits.size());
                assertEquals(100, migrated.health().get(1), 0.0001);
            } else if (List.of("wall", "disconnectedOwner", "differentInstance", "resolved").contains(scenario)) {
                assertEquals(1, hits.size());
                assertEquals(100, migrated.health().get(1), 0.0001);
            } else {
                assertEquals(2, hits.size());
                assertEquals(56, migrated.health().get(1), 0.0001);
            }
            if (scenario.equals("defaults") || scenario.equals("fixedCenter")) {
                assertEquals(56, migrated.health().getFirst(), 0.0001);
                assertEquals(1, migrated.frames().get(1).stream().filter(Hit.class::isInstance).count());
                assertEquals(1, migrated.frames().get(5).stream().filter(Hit.class::isInstance).count());
            }
            if (scenario.equals("burning")) {
                assertEquals(38.4, migrated.health().getFirst(), 0.0001);
                assertTrue(migrated.burningStill());
                assertTrue(migrated.frames().stream().flatMap(List::stream).anyMatch(x ->
                        x instanceof Sound s && s.key().equals("minecraft:block.fire.extinguish")));
            }
            if (scenario.equals("boss")) assertEquals(List.of(40L, 120L), migrated.durations());
            if (scenario.equals("zeroChance"))
                assertEquals(0, migrated.frames().stream().flatMap(List::stream).filter(Condition.class::isInstance).count());
        }
    }

    @Test(timeout = 35000) public void rejectsInvalidGuestDurationGeometryAndWaveBudget() throws Exception {
        assertEquals(9, compile(guest(DECLARATION)).waves().frames());
        for (var invalid : List.of(DECLARATION.replace("\"frames\":9", "\"frames\":1"),
                DECLARATION.replace("\"hitFrames\":5", "\"hitFrames\":10"),
                DECLARATION.replace("\"interval\":2", "\"interval\":0"),
                DECLARATION.replace("\"count\":6", "\"count\":100"),
                DECLARATION.replace("\"branchAt\":1.3", "\"branchAt\":2.0"),
                DECLARATION.replace("\"operation\":\"fixedOriginRimeWaves\"", "\"operation\":\"recenterOnCaster\"")))
            assertThrows(ExecutionException.class, () -> compile(guest(invalid)));
    }

    private record Hit(String target, float applied) {}
    private record Condition(String target, SkillConditions.Type type) {}
    private record Sound(String key, float volume, float pitch) {}
    private record Observation(List<Float> health, List<List<Object>> frames, List<List<Vec>> crystals,
                               boolean burningStill, List<Long> durations) {}

    private static Observation run(RimeNovaProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var other = manager.createInstanceContainer();
        for (var instance : List.of(world, other)) {
            instance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
            instance.enableAutoChunkLoad(false);
        }
        var wire = new ArrayList<Object>();
        var player = join(world, ORIGIN, 1, null);
        var viewer = join(world, ORIGIN.add(1, 0, 0), 2, wire);
        for (int x = 6; x <= 13; x++) for (int z = 6; z <= 15; z++) world.setBlock(x, 63, z, Block.STONE);
        try {
            var near = scenario.equals("boss") ? boss(world, player) : mob(world, NEAR);
            var far = mob(world, ORIGIN.add(0, 0, 5));
            var capped = mob(world, ORIGIN.add(0, 0, 6.5));
            var remote = mob(other, NEAR);
            if (scenario.equals("wall")) {
                world.setBlock(8, 64, 11, Block.STONE);
                world.setBlock(8, 65, 11, Block.STONE);
            }
            var names = Map.of(near, "near", far, "far", capped, "cap", remote, "remote");
            if (scenario.equals("burning"))
                assertTrue(SkillConditions.apply(player, near, SkillConditions.Type.BURNING, 100, 120, 1,
                        SkillDamage.Attack.MAGIC, STATS, Map.of(), () -> true, null));
            var active = new AtomicBoolean(true);
            var forceMiss = new AtomicBoolean(scenario.equals("failedConsumesBudget"));
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player source, LivingEntity target, float applied, double finalDamage,
                                          boolean critical, boolean defeated) {
                    wire.add(new Hit(names.get(target), applied));
                }
                @Override public void conditionApplied(Player source, LivingEntity target, SkillConditions.Type type) {
                    wire.add(new Condition(names.get(target), type));
                }
                @Override public Map<String, Double> targetStats(LivingEntity target) {
                    return target == near && forceMiss.get() ? Map.of("DAMAGE_REDUCTION_RATE", 100d) : Map.of();
                }
            };
            String params = switch (scenario) {
                case "zeroChance" -> "{\"maxTargets\":2,\"conditionChance\":0}";
                case "failedConsumesBudget" -> "{\"maxTargets\":1}";
                case "resolved" -> """
                        {"maxTargets":2,"radius":3,"damageRatio":1.1,"burningMultiplier":2,
                         "conditionChance":100,"frozenTicks":12,"conditionTicks":30}
                        """;
                default -> "{\"maxTargets\":2,\"conditionChance\":\"invalid\"}";
            };
            var cast = new SkillEffects.Cast(player, world, ORIGIN.asVec(), ORIGIN.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), JsonParser.parseString(params).getAsJsonObject(), STATS,
                    ignored -> {}, ignored -> {}, active::get, ignored -> Map.of(),
                    new SkillTargeting(names::containsKey), Set.of(), resources, 1,
                    new MagicMigrationEffects(), "", () -> true);
            wire.clear();
            assertEquals(SkillEffects.Execution.ACCEPTED, program == null
                    ? SkillEffects.Execution.of(WizardMigrationSpells.rimeNova(cast)) : CompiledRimeNovaEffect.execute(cast, program));
            var frames = new ArrayList<List<Object>>();
            var crystals = new ArrayList<List<Vec>>();
            frames.add(List.copyOf(wire));
            crystals.add(positions(world));
            wire.clear();
            for (int tick = 1; tick <= 19; tick++) {
                world.scheduler().processTick();
                frames.add(List.copyOf(wire));
                crystals.add(positions(world));
                wire.clear();
                if (tick == 1) switch (scenario) {
                    case "fixedCenter" -> player.teleport(ORIGIN.add(6, 0, 0)).get(5, TimeUnit.SECONDS);
                    case "differentInstance" -> player.setInstance(other, ORIGIN).get(5, TimeUnit.SECONDS);
                    case "disconnectedOwner" -> active.set(false);
                    case "failedConsumesBudget" -> forceMiss.set(false);
                    default -> {}
                }
            }
            assertEquals(100, remote.getHealth(), 0.0001);
            var health = List.of(health(near), health(far), health(capped));
            var burning = SkillConditions.has(near, SkillConditions.Type.BURNING);
            var durations = scenario.equals("boss") ? durations(near, world) : List.<Long>of();
            return new Observation(health, frames, crystals, burning, durations);
        } finally {
            player.remove();
            viewer.remove();
            manager.unregisterInstance(world);
            manager.unregisterInstance(other);
        }
    }

    private static List<Vec> positions(InstanceContainer world) {
        return world.getEntities().stream().filter(e -> e.getEntityType() == EntityType.BLOCK_DISPLAY && !e.isRemoved())
                .map(e -> e.getPosition().asVec()).sorted(Comparator.comparingDouble(Vec::x)
                        .thenComparingDouble(Vec::y).thenComparingDouble(Vec::z)).toList();
    }

    private static List<Long> durations(LivingEntity target, InstanceContainer world) {
        long frozen = 0, chilled = 0;
        for (long tick = 0; tick <= 124; tick++) {
            if (SkillConditions.has(target, SkillConditions.Type.FROZEN)) frozen++;
            if (SkillConditions.has(target, SkillConditions.Type.CHILLED)) chilled++;
            target.tick((tick + 1) * 50);
            world.scheduler().processTick();
        }
        return List.of(frozen, chilled);
    }

    private static float health(LivingEntity mob) {
        return mob instanceof CombatMob combat ? combat.currentHealth() : mob.getHealth();
    }

    private static LivingEntity boss(InstanceContainer world, Player player) throws Exception {
        var row = JsonParser.parseString("""
                {"id":"rime_fixture","category":"BOSS","entityType":"ZOMBIE","level":1,"name":"Rime fixture",
                 "baseStats":[{"status":"MAX_HEALTH","value":100}]}
                """).getAsJsonObject();
        var mob = CombatMob.challenge(row, 1, NEAR, candidate -> candidate == player,
                ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
        mob.setInstance(world, NEAR).get(5, TimeUnit.SECONDS);
        assertEquals("BOSS", mob.mobCategory());
        return mob;
    }

    private static LivingEntity mob(InstanceContainer world, Pos at) throws Exception {
        var mob = new LivingEntity(EntityType.ZOMBIE);
        mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        mob.setHealth(100);
        mob.setInstance(world, at).get(5, TimeUnit.SECONDS);
        return mob;
    }

    private static Player join(InstanceContainer world, Pos at, long id, List<Object> wire) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (wire == null) return;
                if (packet instanceof ParticlePacket particle) wire.add(particle);
                if (packet instanceof SoundEffectPacket sound)
                    wire.add(new Sound(sound.soundEvent().key().asString(), sound.volume(), sound.pitch()));
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(new UUID(0, id), "Rime" + id));
        connection.setPlayer(player);
        player.setInstance(world, at).get(5, TimeUnit.SECONDS);
        return player;
    }

    private static RimeNovaProgram compile(ScriptBundle bundle) throws Exception {
        try (var engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
             var worker = Executors.newSingleThreadExecutor()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            return worker.submit(() -> new WizardRimeNovaPilot(engine, limits, ignored -> {}).load(bundle))
                    .get(15, TimeUnit.SECONDS);
        }
    }

    private static ScriptBundle guest(String json) {
        return new ScriptBundle("fixture", List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, ID,
                "a".repeat(64), "({id:'" + ID + "',compileRimeNova(){return " + json + ";}})")));
    }
}
