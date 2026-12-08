package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.ChallengingRoarProgram;
import dev.astralrecord.dev2.feature.scripting.SwordsmanChallengingRoarPilot;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.io.IOException;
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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public class CompiledChallengingRoarParityTest {
    private static final String JSON = """
            {"version":1,"operation":"repeatedAreaTaunt",
             "parameters":{"radius":{"key":"radius","fallback":8},"height":{"key":"height","fallback":8},
               "limit":{"key":"maxTargets","fallback":24},"duration":{"key":"durationTicks","fallback":80},
               "visualInterval":{"key":"visualIntervalTicks","fallback":5},
               "tauntInterval":{"key":"tauntIntervalTicks","fallback":20},"hold":{"key":"tauntHoldTicks","fallback":21}},
             "visuals":{"centerOffset":1,"viewerDistance":32},"sound":{"volume":1.35,"pitch":0.85}}
            """;

    @Test public void declarationIsStrictAndMasterParametersKeepPrecedence() throws Exception {
        for (String invalid : List.of(JSON.replace("repeatedAreaTaunt", "anything"),
                JSON.replace("\"version\":1", "\"version\":1,\"version\":1"),
                JSON.replace("\"fallback\":24", "\"fallback\":24.5"),
                JSON.replace("\"viewerDistance\":32", "\"viewerDistance\":1e999"),
                JSON.replace("\"tauntHoldTicks\"", "\"other\""), JSON + "{}")) {
            assertThrows(IOException.class, () -> ChallengingRoarProgram.parse(invalid));
        }
        var program = ChallengingRoarProgram.parse(JSON);
        var values = program.resolve(JsonParser.parseString("""
                {"radius":5,"height":2.5,"maxTargets":4,"durationTicks":15,
                 "visualIntervalTicks":2.5,"tauntIntervalTicks":3,"tauntHoldTicks":0}
                """).getAsJsonObject());
        assertEquals(new ChallengingRoarProgram.Values(5, 2.5, 4, 15, 5, 3, 21, 1, 32, 1.35f, .85f), values);
    }

    @Test(timeout = 30_000) public void matchesPulseCadenceLiveCenterStealthAndRecast() throws Exception {
        var program = loadProgram();
        for (String scenario : List.of("default", "moves", "cancelled", "recast")) {
            var result = run(program, scenario);
            assertEquals(scenario, run(null, scenario), result);
            assertEquals(0, result.sourceVisuals());
            assertEquals(0, result.farVisuals());
            assertEquals(scenario.equals("recast") ? 2 : 1, result.sounds().size());
            assertEquals(new Sound("minecraft:entity.ravager.roar", 1.35f, .85f), result.sounds().getFirst());
            var taunts = result.taunts();
            switch (scenario) {
                case "default" -> {
                    assertEquals(List.of("near", "near", "near"), taunts.stream().map(Taunt::target).toList());
                    assertEquals(List.of(5, 5), gaps(taunts.stream().map(Taunt::frame).toList()));
                    assertEquals(List.of(3, 3, 3), gaps(result.viewFrames()));
                }
                case "moves" -> assertEquals(List.of("near", "farther", "farther"),
                        taunts.stream().map(Taunt::target).toList());
                case "cancelled" -> {
                    assertEquals(1, taunts.size());
                    assertEquals(1, result.viewFrames().size());
                }
                case "recast" -> assertEquals(List.of(7L, 9L, 9L, 9L), taunts.stream().map(Taunt::hold).toList());
                default -> fail(scenario);
            }
        }
    }

    private static List<Integer> gaps(List<Integer> frames) {
        return java.util.stream.IntStream.range(1, frames.size()).mapToObj(i -> frames.get(i) - frames.get(i - 1)).toList();
    }

    private record Taunt(int frame, String target, long hold) {}
    private record Sound(String id, float volume, float pitch) {}
    private record Observation(List<Taunt> taunts, List<Integer> viewFrames, List<Sound> sounds,
                               long sourceVisuals, long farVisuals) {}

    private static Observation run(ChallengingRoarProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var nearPosition = origin.add(0, 0, 3);
        var fartherPosition = origin.add(0, 0, 6);
        var farViewerPosition = origin.add(34, 0, 0);
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.loadChunk(2, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var sourcePackets = new ArrayList<Object>();
        var viewPackets = new ArrayList<Object>();
        var farViewPackets = new ArrayList<Object>();
        var source = player(origin, sourcePackets);
        var viewer = player(origin.add(1, 0, 0), viewPackets);
        var farViewer = player(farViewerPosition, farViewPackets);
        var near = mob(source, nearPosition);
        var farther = mob(source, fartherPosition);
        var taunts = new ArrayList<Taunt>();
        var viewFrames = new ArrayList<Integer>();
        var frame = new int[1];
        var active = new AtomicBoolean(true);
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            viewer.setInstance(world, origin.add(1, 0, 0)).get(5, TimeUnit.SECONDS);
            farViewer.setInstance(world, farViewerPosition).get(5, TimeUnit.SECONDS);
            near.setInstance(world, nearPosition).get(5, TimeUnit.SECONDS);
            farther.setInstance(world, fartherPosition).get(5, TimeUnit.SECONDS);
            world.setBlock(8, 65, 10, Block.STONE); // Target must still be taunted through a wall.
            sourcePackets.clear();
            viewPackets.clear();
            farViewPackets.clear();
            var params = new JsonObject();
            params.addProperty("radius", 8);
            params.addProperty("height", 8);
            params.addProperty("maxTargets", 1);
            params.addProperty("durationTicks", 12);
            params.addProperty("visualIntervalTicks", 3);
            params.addProperty("tauntIntervalTicks", 5);
            params.addProperty("tauntHoldTicks", 7);
            var resources = new SkillEffects.Resources() {
                @Override public void taunt(Player player, LivingEntity target, long ticks) {
                    assertSame(source, player);
                    assertTrue(target == near || target == farther);
                    taunts.add(new Taunt(frame[0], target == near ? "near" : "farther", ticks));
                }
            };
            assertTrue(execute(program, cast(source, params, resources, active)));
            for (frame[0] = 0; frame[0] < 24; frame[0]++) {
                if (frame[0] == 2 && scenario.equals("cancelled")) active.set(false);
                if (frame[0] == 4 && scenario.equals("moves"))
                    source.teleport(origin.add(0, 0, 7)).get(5, TimeUnit.SECONDS);
                if (frame[0] == 4 && scenario.equals("recast")) {
                    var next = params.deepCopy();
                    next.addProperty("tauntHoldTicks", 9);
                    assertTrue(execute(program, cast(source, next, resources, active)));
                }
                world.scheduler().processTick();
                if (countSpores(viewPackets) > 0) {
                    assertEquals(1, countSpores(viewPackets));
                    viewFrames.add(frame[0]);
                }
                viewPackets.clear();
            }
            return new Observation(List.copyOf(taunts), List.copyOf(viewFrames),
                    sourcePackets.stream().filter(Sound.class::isInstance).map(Sound.class::cast).toList(),
                    countSpores(sourcePackets), countSpores(farViewPackets));
        } finally {
            near.remove();
            farther.remove();
            farViewer.remove();
            viewer.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private static long countSpores(List<Object> packets) {
        return packets.stream().filter(p -> p instanceof ParticlePacket packet
                && packet.particle().equals(Particle.WARPED_SPORE)).count();
    }

    private static boolean execute(ChallengingRoarProgram program, SkillEffects.Cast cast) {
        return program == null ? LegacyChallengingRoarOracle.challengingRoar(cast)
                : CompiledChallengingRoarEffect.execute(cast, program).accepted();
    }

    private static SkillEffects.Cast cast(Player source, JsonObject params, SkillEffects.Resources resources, AtomicBoolean active) {
        var feet = source.getPosition().asVec();
        return new SkillEffects.Cast(source, source.getInstance(), feet, feet.add(0, 1.62, 0),
                new Vec(0, 0, 1), new Vec(1, 0, 0), params, Map.of(), ignored -> {}, ignored -> {}, active::get,
                ignored -> Map.of(), new SkillTargeting(target -> target instanceof CombatMob), Set.of(),
                resources, 1, new MagicMigrationEffects(), "SWORD", () -> true);
    }

    private static CombatMob mob(Player source, Pos position) {
        var spec = JsonParser.parseString("""
                {"id":"target","category":"BOSS","entityType":"ZOMBIE","name":"Target","level":1,
                 "baseStats":[{"status":"MAX_HEALTH","value":100}]}
                """).getAsJsonObject();
        return CombatMob.challenge(spec, 1, position, p -> p == source, ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
    }

    private static Player player(Pos origin, List<Object> packets) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof ParticlePacket particle) packets.add(particle);
                if (packet instanceof SoundEffectPacket sound)
                    packets.add(new Sound(sound.soundEvent().key().asString(), sound.volume(), sound.pitch()));
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "RoarTester"));
        source.setRespawnPoint(origin);
        connection.setPlayer(source);
        return source;
    }

    private static ChallengingRoarProgram loadProgram() throws Exception {
        var guest = System.getProperty("astralrecord.challengingRoarGuest");
        var source = guest == null ? ScriptBundle.readBundled().entries().stream()
                .filter(entry -> entry.id().equals(ChallengingRoarProgram.ID)).findFirst().orElseThrow().source()
                : Files.readString(Path.of(guest));
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("challenging-roar-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, ChallengingRoarProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new SwordsmanChallengingRoarPilot(engine, limits, ignored -> {}).load(bundle);
        }
    }
}
