package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.QuickShotProgram;
import dev.astralrecord.dev2.feature.scripting.AdventurerQuickShotPilot;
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

public class CompiledQuickShotParityTest {
    private static final String JSON = """
            {"version":1,"operation":"fixedSingleRangedShot",
             "shot":{"range":12,"speed":2.2,"padding":0.45,"damage":2.25},
             "sound":{"volume":0.8,"pitch":1.25}}
            """;

    @Test public void validatesBoundedFixedFireDeclaration() throws Exception {
        assertEquals(new QuickShotProgram.Values(12, 2.2, .45, 2.25, .8f, 1.25f),
                QuickShotProgram.parse(JSON).values());
        for (String invalid : List.of(JSON.replace("fixedSingleRangedShot", "anything"),
                JSON.replace("\"version\":1", "\"version\":1,\"version\":1"),
                JSON.replace("\"range\":12", "\"range\":0"), JSON.replace("\"damage\":2.25", "\"damage\":1e999"),
                JSON.replace("\"pitch\":1.25", "\"other\":1.25"), JSON + "{}")) {
            assertThrows(IOException.class, () -> QuickShotProgram.parse(invalid));
        }
    }

    @Test(timeout = 30_000) public void preservesFixedDirectShotAndSharedProjectileTermination() throws Exception {
        var program = loadProgram();
        for (String scenario : List.of("hit", "wall", "outOfRange", "cancelled", "alteredMaster")) {
            var expected = run(null, scenario);
            var observed = run(program, scenario);
            assertEquals(scenario, expected, observed);
            assertEquals(scenario, new Sound("minecraft:entity.arrow.shoot", .8f, 1.25f), observed.frames().getFirst().getFirst());
            int contacts = scenario.equals("hit") || scenario.equals("alteredMaster") ? 1 : 0;
            assertEquals(scenario, contacts, observed.frames().stream().flatMap(List::stream).filter("first"::equals).count());
            assertEquals(scenario, 100f, observed.second(), .01f);
            if (contacts == 0) assertEquals(scenario, 100f, observed.first(), .01f);
            else assertTrue(scenario, observed.first() < 100f && observed.first() > 0f);
            if (scenario.equals("alteredMaster")) assertEquals(run(program, "hit"), observed);
        }
    }

    private record Observation(float first, float second, List<List<Object>> frames) {}
    private record Sound(String id, float volume, float pitch) {}

    private static Observation run(QuickShotProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var firstPosition = origin.add(0, 0, scenario.equals("outOfRange") ? 14 : 3.5);
        var secondPosition = origin.add(0, 0, scenario.equals("outOfRange") ? 15 : 6);
        var packets = new ArrayList<Object>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.loadChunk(0, 1).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var source = player(origin, packets);
        var first = mob(source, firstPosition);
        var second = mob(source, secondPosition);
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            first.setInstance(world, firstPosition).get(5, TimeUnit.SECONDS);
            second.setInstance(world, secondPosition).get(5, TimeUnit.SECONDS);
            if (scenario.equals("wall")) world.setBlock(8, 65, 10, Block.STONE);
            var params = new JsonObject();
            if (scenario.equals("alteredMaster")) {
                params.addProperty("range", 0.1);
                params.addProperty("damageRatio", 99);
                params.addProperty("projectileSpeed", 0.1);
                params.addProperty("projectileHitRadius", 4);
                params.addProperty("inheritanceCriticalRate", 37);
            }
            var active = new AtomicBoolean(true);
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player player, LivingEntity victim, float applied, double damage,
                                          boolean critical, boolean defeated) {
                    assertSame(source, player);
                    packets.add(victim == first ? "first" : "second");
                }
            };
            var cast = new SkillEffects.Cast(source, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params,
                    Map.of("ATTACK", 10d, "DEXTERITY", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d),
                    ignored -> {}, ignored -> {}, active::get, ignored -> Map.of(),
                    new SkillTargeting(victim -> victim == first || victim == second), Set.of(), resources,
                    1, new MagicMigrationEffects(), "BOW", () -> true);
            packets.clear();
            if (program == null) oldQuickShot(cast);
            else assertTrue(CompiledQuickShotEffect.execute(cast, program).accepted());
            var frames = new ArrayList<List<Object>>();
            for (int frame = 0; frame < 14; frame++) {
                frames.add(List.copyOf(packets));
                packets.clear();
                if (frame == 0 && scenario.equals("cancelled")) active.set(false);
                world.scheduler().processTick();
            }
            return new Observation(first.currentHealth(), second.currentHealth(), frames);
        } finally {
            first.remove();
            second.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    /** 旧Java基準。移植後も本番のフォールバックとして登録しない。 */
    private static void oldQuickShot(SkillEffects.Cast cast) {
        SkillEffects.projectile(cast, 12, 2.2, 0.45, Particle.CRIT, Particle.CRIT,
                (target, impact) -> cast.hit(target, SkillDamage.Attack.RANGED, SkillDamage.Element.NONE, 2.25), null);
        cast.sound(cast.eye(), "entity.arrow.shoot", 0.8f, 1.25f);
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
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "QuickTester"));
        source.setRespawnPoint(origin);
        connection.setPlayer(source);
        return source;
    }

    private static QuickShotProgram loadProgram() throws Exception {
        var guest = System.getProperty("astralrecord.quickShotGuest");
        var source = guest == null ? ScriptBundle.readBundled().entries().stream()
                .filter(entry -> entry.id().equals(QuickShotProgram.ID)).findFirst().orElseThrow().source()
                : Files.readString(Path.of(guest));
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("quick-shot-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, QuickShotProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new AdventurerQuickShotPilot(engine, limits, ignored -> {}).load(bundle);
        }
    }
}
