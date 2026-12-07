package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.scripting.HunterBuildUpPilot;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.scripting.HunterBuildUpProgram;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import org.graalvm.polyglot.Engine;
import java.util.function.Supplier;
import net.minestom.server.timer.TaskSchedule;
import org.junit.Test;

public final class CompiledHunterBuildUpParityTest {
    private static final Pos ORIGIN = new Pos(8, 64, 8);
    private static final Map<String, Double> STATS = Map.of(
            "ATTACK", 100d, "RANGED_ATTACK", 20d, "MAX_ENERGY", 200d);
    private static final String DECLARATION = """
            {version:1, operation:'timedRangedPowerWithEnergyRecovery',
             duration:{key:'buffDurationTicks', fallback:200},
             rangedRatio:{key:'rangedAttackIncreaseRatio', fallback:0.11},
             energyRatio:{key:'energyRecoveryRatio', fallback:0.01},
             pulseInterval:20, energyBase:'castSnapshotMaximum', stacking:'replace', shotConsumption:'none'}
            """;

    private record Pulse(long tick, double amount) {}
    private record Sound(String id, float volume, float pitch) {}
    private record Frame(long tick, double rangedAttack, List<Object> packets) {}
    private record Result(boolean accepted, List<Pulse> recovery, List<Frame> frames) {}

    @Test(timeout = 35_000) public void actualBuiltDescriptorMatchesJavaResourceOwnershipAndLifetime() throws Exception {
        var file = System.getenv("ASTRALRECORD_HUNTER_BUILD_UP_JS");
        String source = file == null ? ScriptBundle.readBundled().entries().stream()
                .filter(x -> x.id().equals(HunterBuildUpPilot.KEY.id())).findFirst().orElseThrow().source()
                : Files.readString(Path.of(file));
        compare(compile(source));
    }

    @Test(timeout = 35_000) public void fixtureDescriptorMatchesJavaAndRejectsUnboundedOptions() throws Exception {
        var pilot = compile(guest(DECLARATION));
        compare(pilot);
        var invalid = JsonParser.parseString("""
                {"buffDurationTicks":4.5,"rangedAttackIncreaseRatio":"0.5","energyRecoveryRatio":-1}
                """).getAsJsonObject();
        assertEquals(new HunterBuildUpProgram.Resolved(200, 0.11, 0.01, 20), pilot.resolve(invalid));
        invalid.addProperty("buffDurationTicks", 5);
        invalid.addProperty("rangedAttackIncreaseRatio", .23);
        invalid.addProperty("energyRecoveryRatio", .07);
        assertEquals(new HunterBuildUpProgram.Resolved(5, .23, .07, 20), pilot.resolve(invalid));
        for (var bad : List.of(DECLARATION.replace("none", "oneShot"), DECLARATION.replace("replace", "stack"),
                DECLARATION.replace("castSnapshotMaximum", "liveMaximum"), DECLARATION.replace("fallback:200", "fallback:200.5"),
                DECLARATION.replace("pulseInterval:20", "pulseInterval:0"), DECLARATION.replace("version:1", "version:2"),
                DECLARATION.replace("operation:", "another:1, operation:"))) {
            assertThrows(ExecutionException.class, () -> compile(guest(bad)));
        }
    }

    @Test(timeout = 20_000) public void resolvesLevelAndLeavesSigilResourceCostsAndCooldownWithCastHost() throws Exception {
        var definition = new SkillDefinition(JsonParser.parseString("""
                {"id":"hunter_build_up","implementationId":"hunter_build_up","resourceType":"MANA","resourceCost":6,
                 "cooldownTicks":300,"castTimeTicks":0,"maxLevel":5,
                 "params":{"buffDurationTicks":200,"rangedAttackIncreaseRatio":0.11,"energyRecoveryRatio":0.01},
                 "levels":[{"level":2,"paramDeltas":{"energyRecoveryRatio":0.01,"rangedAttackIncreaseRatio":0.01}}],
                 "sigilSlotsByLevel":[{"level":1,"slots":1}],"allowedSigilIds":["70a00001"]}
                """).getAsJsonObject());
        var sigil = new CharacterState.Sigil(UUID.randomUUID(), "70a00001", "fixture", 0);
        var learned = new CharacterState.Skill("hunter_build_up", 2, UUID.randomUUID(), 0, List.of(sigil));
        var resolved = definition.resolve(learned,
                ignored -> JsonParser.parseString("{\"sigil\":{\"equipGroupId\":\"fixture\"}}").getAsJsonObject());
        assertEquals(300, resolved.cooldownTicks());
        assertEquals(0, resolved.castTicks());
        assertEquals(Set.of("70a00001"), resolved.sigils());
        assertEquals(Map.of(Resource.MANA, 12d), SkillCasting.costs(resolved, Map.of()));
        var plan = compile(guest(DECLARATION)).resolve(resolved.params());
        assertEquals(200, plan.duration());
        assertEquals(.12, plan.rangedRatio(), .00001);
        assertEquals(.02, plan.energyRatio(), .00001);
    }

    private static void compare(HunterBuildUpProgram program) throws Exception {
        for (String scenario : List.of("duration", "finalPulse", "replacement", "full", "stale", "moved", "invalid",
                "default", "retainedWeaponChanged")) {
            var current = run(null, scenario);
            var candidate = run(program, scenario);
            assertEquals(scenario, current, candidate);
            if (scenario.equals("invalid")) {
                assertFalse(candidate.accepted());
                assertTrue(candidate.recovery().isEmpty());
                assertEquals(20d, candidate.frames().getFirst().rangedAttack(), 0);
                continue;
            }
            assertTrue(candidate.accepted());
            assertEquals(new Sound("minecraft:block.beacon.power_select", .8f, 1.2f),
                    candidate.frames().getFirst().packets().getFirst());
            assertEquals(16, candidate.frames().getFirst().packets().stream().filter(p -> p == Particle.ENCHANT).count());
            assertEquals("shots do not consume the buff", candidate.frames().getFirst().rangedAttack(),
                    candidate.frames().get(2).rangedAttack(), .0001);
            switch (scenario) {
                case "replacement" -> {
                    assertEquals(List.of(new Pulse(20, 6), new Pulse(45, 10)), candidate.recovery());
                    assertEquals(56d, candidate.frames().get(25).rangedAttack(), .0001);
                    assertEquals(20d, candidate.frames().get(50).rangedAttack(), .0001);
                }
                case "stale", "moved" -> {
                    assertEquals(List.of(new Pulse(20, 6)), candidate.recovery());
                    assertEquals(20d, candidate.frames().get(24).rangedAttack(), .0001);
                }
                case "finalPulse" -> {
                    assertEquals(List.of(new Pulse(20, 6), new Pulse(40, 6)), candidate.recovery());
                    assertEquals(20d, candidate.frames().get(40).rangedAttack(), .0001);
                }
                case "full" -> {
                    assertEquals(List.of(new Pulse(20, 6), new Pulse(40, 6)), candidate.recovery());
                    assertFalse(candidate.frames().stream().flatMap(f -> f.packets().stream())
                            .anyMatch(packet -> packet == Particle.HAPPY_VILLAGER));
                }
                case "default" -> assertEquals(List.of(new Pulse(20, 2), new Pulse(40, 2), new Pulse(60, 2)),
                        candidate.recovery());
                default -> assertEquals(List.of(new Pulse(20, 6), new Pulse(40, 6)), candidate.recovery());
            }
        }
    }

    private static Result run(HunterBuildUpProgram plan, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = room();
        var other = room();
        var frames = new ArrayList<Frame>();
        var packets = new ArrayList<Object>();
        var calls = new ArrayList<Pulse>();
        var clock = new AtomicLong();
        var live = new AtomicBoolean(!scenario.equals("invalid"));
        var holding = new AtomicBoolean(true);
        var player = player(world, clock, packets);
        var resources = new SkillEffects.Resources() {
            @Override public double recover(Player target, Resource resource, double amount) {
                if (target != player || resource != Resource.ENERGY) throw new AssertionError("Unexpected recovery");
                calls.add(new Pulse(clock.get(), amount));
                return scenario.equals("full") ? 0 : amount;
            }
            @Override public boolean consume(Player target, Map<Resource, Double> costs) {
                throw new AssertionError("Build Up does not spend in the effect body or on a shot");
            }
        };
        var effects = new SkillEffects(ignored -> null, ignored -> false, resources);
        var params = new JsonObject();
        if (!scenario.equals("default")) {
            params.addProperty("buffDurationTicks", scenario.equals("finalPulse") ? 40 : 45);
            params.addProperty("rangedAttackIncreaseRatio", .2);
            params.addProperty("energyRecoveryRatio", .03);
        }
        try {
            packets.clear();
            boolean accepted = cast(plan, effects, player, params, live, holding, resources);
            frames.add(observe(0, player, packets));
            // A valid normal bow selection and block impact cannot consume the timed buff.
            if (live.get()) {
                for (int index = 0; index < 2; index++) {
                    var bow = effects.prepareNormalBow(player, ORIGIN.add(0, player.getEyeHeight(), 0), STATS,
                            "BOW", live::get, holding::get, ignored -> { throw new AssertionError("no inheritance"); });
                    bow.impact(null, ORIGIN.asVec().add(0, 1, 3), new Vec(0, 0, 1), false);
                }
            }
            params.addProperty("energyRecoveryRatio", .8); // in-flight results must use captured values
            for (long tick = 1; tick <= 60; tick++) {
                clock.set(tick);
                if (tick == 24 && scenario.equals("stale")) live.set(false);
                if (tick == 24 && scenario.equals("moved")) player.setInstance(other, ORIGIN).get(5, TimeUnit.SECONDS);
                if (tick == 24 && scenario.equals("retainedWeaponChanged")) holding.set(false);
                world.scheduler().processTick();
                if (tick == 25 && scenario.equals("replacement")) {
                    var replacement = new JsonObject();
                    replacement.addProperty("buffDurationTicks", 25);
                    replacement.addProperty("rangedAttackIncreaseRatio", .3);
                    replacement.addProperty("energyRecoveryRatio", .05);
                    assertTrue(cast(plan, effects, player, replacement, live, holding, resources));
                }
                frames.add(observe(tick, player, packets));
            }
            return new Result(accepted, List.copyOf(calls), List.copyOf(frames));
        } finally {
            player.remove();
            manager.unregisterInstance(world);
            manager.unregisterInstance(other);
        }
    }

    private static boolean cast(HunterBuildUpProgram plan, SkillEffects effects, Player player, JsonObject params,
                                AtomicBoolean active, AtomicBoolean holding, SkillEffects.Resources resources) {
        var feet = player.getPosition().asVec();
        var cast = new SkillEffects.Cast(player, player.getInstance(), feet, feet.add(0, player.getEyeHeight(), 0),
                new Vec(0, 0, 1), new Vec(1, 0, 0), params, STATS, ignored -> {}, ignored -> {}, active::get,
                ignored -> null, new SkillTargeting(ignored -> false), Set.of("fixture-sigil"), resources, 1,
                new MagicMigrationEffects(), "BOW", holding::get);
        return plan == null ? legacyBuildUp(cast) : CompiledHunterBuildUpEffect.execute(cast, plan).accepted();
    }

    private static Frame observe(long tick, Player player, List<Object> packets) {
        var next = new Frame(tick, SkillEffects.modifiers(player, STATS).get("RANGED_ATTACK"), List.copyOf(packets));
        packets.clear();
        return next;
    }

    private static InstanceContainer room() throws Exception {
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        return world;
    }

    private static Player player(InstanceContainer world, AtomicLong clock, List<Object> packets) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof SoundEffectPacket sound) packets.add(
                        new Sound(sound.soundEvent().key().asString(), sound.volume(), sound.pitch()));
                if (packet instanceof ParticlePacket particle) packets.add(particle.particle());
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "BuildUpFixture")) {
            @Override public long getAliveTicks() { return clock.get(); }
        };
        connection.setPlayer(player);
        player.setRespawnPoint(ORIGIN);
        player.setInstance(world, ORIGIN).get(5, TimeUnit.SECONDS);
        return player;
    }

    private static HunterBuildUpProgram compile(String source) throws Exception {
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("fixture", List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, HunterBuildUpPilot.KEY.id(), digest, source)));
        var worker = new AtomicReference<GraalScriptRuntime>();
        try (var engine = Engine.newBuilder().option("engine.WarnInterpreterOnly", "false").build();
             var stage = Executors.newSingleThreadExecutor()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            var plan = stage.submit(() -> new HunterBuildUpPilot(engine, limits, worker::set).load(bundle)).get(12, TimeUnit.SECONDS);
            assertTrue(worker.get().termination().toCompletableFuture().isDone());
            return plan;
        }
    }

    private static String guest(String declaration) {
        return "({id:'hunter_build_up',compileHunterBuildUp(){return " + declaration + ";}})";
    }
    /** 比較専用。通常の発動経路では使用しない。 */
    private static boolean legacyBuildUp(SkillEffects.Cast cast) {
        if (!cast.present()) return false;
        int duration = cast.positiveInt("buffDurationTicks", 200);
        var state = RangedState.of(cast);
        var buff = RangedState.until(cast, duration, cast.positive("rangedAttackIncreaseRatio", 0.11));
        state.rangedPower = buff;
        cast.sound(cast.feet(), "block.beacon.power_select", 0.8f, 1.2f);
        SkillVisuals.ring(cast.instance(), cast.feet(), 0.85, 16, Particle.ENCHANT);
        double recovery = cast.positive("energyRecoveryRatio", 0.01);
        cast.instance().scheduler().scheduleTask(new Supplier<>() {
            private long nextRecovery = 20;

            @Override public TaskSchedule get() {
                if (!cast.present() || state.rangedPower != buff || nextRecovery > duration) return TaskSchedule.stop();
                double maximum = SkillDamage.value(cast.stats(), "MAX_ENERGY", 0);
                if (cast.recoverEnergy(cast.player(), maximum * recovery) > 0) {
                    SkillVisuals.point(cast.instance(), cast.player().getPosition().asVec().add(0, 1, 0),
                            Particle.HAPPY_VILLAGER);
                }
                nextRecovery += 20;
                return nextRecovery <= duration ? TaskSchedule.tick(20) : TaskSchedule.stop();
            }
        }, TaskSchedule.tick(20));
        return true;
    }

}
