package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.ManaBurstProgram;
import dev.astralrecord.dev2.feature.scripting.AdventurerManaBurstPilot;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.instance.block.Block;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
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

public class CompiledManaBurstEffectTest {
    private static final String ID = "adventurer_mana_burst";
    private static final String DECLARATION = """
        {version:1, operation:'wallClippedWaveThenVisibleCone', damage:'magicNeutral',
         parameters:{range:{key:'range',fallback:7},angle:{key:'angle',fallback:60},
            ratio:{key:'damageRatio',fallback:1.32},limit:{key:'maxTargets',fallback:6}},
         visual:{forwardOffset:0.35,verticalOffset:-0.25,minExtent:0.5,firstRing:1.8,secondRing:3.6,
            points:12,wave:'enchant',hit:'enchanted_hit',sound:'block.amethyst_block.chime',volume:0.9,pitch:1.35}}
        """;

    @Test(timeout = 35_000) public void actualGuestMatchesExistingJavaPathAndPacketOrder() throws Exception {
        var guestPath = System.getProperty("astralrecord.manaBurstGuest");
        var plan = compile(bundle(guestPath == null ? ScriptBundle.readBundled().entries().stream()
                .filter(entry -> ID.equals(entry.id())).findFirst().orElseThrow().source() : Files.readString(Path.of(guestPath))));
        for (var scenario : List.of("open", "blocked", "short", "ownerLost", "otherInstance", "twoTargets")) {
            var original = run(null, scenario);
            var candidate = run(plan, scenario);
            assertEquals(scenario, original, candidate);
            boolean valid = !Set.of("ownerLost", "otherInstance").contains(scenario);
            assertEquals(scenario, valid, candidate.accepted());
            assertEquals(scenario, switch (scenario) {
                case "open", "blocked" -> List.of("near");
                case "twoTargets" -> List.of("near", "far");
                default -> List.of();
            }, candidate.hits());
            assertEquals(100f, candidate.health().get(2), 0);
            assertEquals(100f, candidate.health().get(3), 0);
            assertEquals(100f, candidate.health().get(4), 0);
            if (valid) {
                assertEquals("minecraft:block.amethyst_block.chime", candidate.wire().getLast());
                int rings = Set.of("short", "blocked").contains(scenario) ? 1 : 3;
                assertEquals(12L * rings, candidate.wire().stream()
                        .filter(x -> x instanceof ParticlePacket p && p.particle() == Particle.ENCHANT).count());
                assertEquals(candidate.hits().size(), candidate.wire().stream()
                        .filter(x -> x instanceof ParticlePacket p && p.particle() == Particle.ENCHANTED_HIT).count());
            } else assertTrue(candidate.wire().isEmpty());
        }
    }

    @Test(timeout = 35_000) public void rejectsMalformedPlansAndPreservesMasterResolution() throws Exception {
        for (var bad : List.of(DECLARATION.replace("magicNeutral", "magicFire"),
                DECLARATION.replace("wallClippedWaveThenVisibleCone", "wallPiercing"),
                DECLARATION.replace("points:12", "points:13.5"),
                DECLARATION.replace("secondRing:3.6", "secondRing:0.1"),
                DECLARATION.replace("fallback:6", "fallback:6,unknown:8"))) {
            assertThrows(ExecutionException.class, () -> compile(bundle(guest(bad))));
        }
        var plan = compile(bundle(guest(DECLARATION)));
        var invalid = JsonParser.parseString("""
            {"range":"9","angle":-1,"damageRatio":0,"maxTargets":1.5}
            """).getAsJsonObject();
        assertEquals(new ManaBurstProgram.Resolved(7, 60, 1.32, 6), plan.resolve(invalid));
        invalid.addProperty("angle", 270);
        invalid.addProperty("maxTargets", 2);
        assertEquals(new ManaBurstProgram.Resolved(7, 180, 1.32, 2), plan.resolve(invalid));
    }

    private record Observation(boolean accepted, List<Float> health, List<String> hits, List<Object> wire) {}

    private static Observation run(ManaBurstProgram plan, String mode) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var other = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var wire = new ArrayList<Object>();
        var players = new ArrayList<Player>();
        var hits = new ArrayList<String>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        other.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        other.enableAutoChunkLoad(false);
        try {
            var player = join(world, origin, 1, null, players);
            join(world, origin.add(1, 0, 0), 2, wire, players);
            var near = mob(world, origin.add(0, 0, 1.4));
            var far = mob(world, origin.add(0, 0, 3.3));
            var offAxis = mob(world, origin.add(3.5, 0, 1));
            var friendly = mob(world, origin.add(0, 0, 0.7));
            var wrongRoom = mob(other, origin.add(0, 0, 0.8));
            if (mode.equals("blocked")) world.setBlock(8, 65, 10, Block.STONE);
            var params = new JsonObject();
            params.addProperty("range", mode.equals("short") ? 0.4 : 7);
            params.addProperty("maxTargets", Set.of("twoTargets", "blocked").contains(mode) ? 2 : 1);
            params.addProperty("damageRatio", 1.5);
            var active = new AtomicBoolean(!mode.equals("ownerLost"));
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player source, LivingEntity target, float hp, double damage,
                                          boolean critical, boolean defeated) {
                    assertSame(player, source);
                    String label = target == near ? "near" : target == far ? "far" : "unexpected";
                    hits.add(label);
                    wire.add("hit:" + label);
                }
            };
            var stats = Map.of("ATTACK", 10d, "INTELLIGENCE", 20d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);
            var feet = player.getPosition().asVec();
            var forward = player.getPosition().direction().normalize();
            var cast = new SkillEffects.Cast(player, world, feet, feet.add(0, player.getEyeHeight(), 0),
                    forward, forward.cross(new Vec(0, 1, 0)).normalize(), params, stats,
                    ignored -> { fail("unexpected ENG grant"); }, ignored -> { fail("unexpected MP grant"); },
                    active::get, ignored -> Map.of(), new SkillTargeting(target -> target != friendly),
                    Set.of(), resources, 1, new MagicMigrationEffects(), "", () -> true);
            if (mode.equals("otherInstance")) {
                player.setInstance(other, origin).get(5, TimeUnit.SECONDS);
                active.set(false); // old dispatcher also rejects this stale actor via the ownership predicate
            }
            wire.clear();
            boolean accepted;
            if (plan == null) {
                accepted = cast.present();
                if (accepted) legacyManaBurst(cast);
            } else accepted = CompiledManaBurstEffect.execute(cast, plan).accepted();
            return new Observation(accepted, List.of(near.getHealth(), far.getHealth(), offAxis.getHealth(),
                    friendly.getHealth(), wrongRoom.getHealth()), List.copyOf(hits), List.copyOf(wire));
        } finally {
            players.forEach(Player::remove);
            manager.unregisterInstance(world);
            manager.unregisterInstance(other);
        }
    }

    private static void legacyManaBurst(SkillEffects.Cast cast) {
        double range = cast.positive("range", 7);
        double angle = Math.min(180, cast.positive("angle", 60));
        double ratio = cast.positive("damageRatio", 1.32);
        int limit = cast.positiveInt("maxTargets", 6);
        Vec origin = cast.eye().add(cast.forward().mul(0.35)).add(0, -0.25, 0);
        var block = SkillTargeting.blockHit(cast.instance(), cast.eye(), cast.forward().mul(range));
        Vec end = block == null ? cast.eye().add(cast.forward().mul(range)) : block.position();
        double extent = Math.max(0.5, origin.distance(end));
        double last = 0;
        for (double radius : new double[]{Math.min(1.8, extent), Math.min(3.6, extent), extent}) {
            if (radius <= last + 1.0E-6) continue;
            SkillVisuals.arc(cast.instance(), origin, cast.forward(), cast.right(), radius,
                    -angle / 2, angle / 2, 12, Particle.ENCHANT);
            last = radius;
        }
        for (LivingEntity target : cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), cast.forward(),
                range, angle, limit)) {
            cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.NONE, ratio);
            SkillVisuals.point(cast.instance(), SkillTargeting.center(target), Particle.ENCHANTED_HIT);
        }
        cast.sound(origin, "block.amethyst_block.chime", 0.9f, 1.35f);
    }

    private static LivingEntity mob(InstanceContainer world, Pos at) throws Exception {
        var mob = new LivingEntity(EntityType.ZOMBIE);
        mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        mob.setHealth(100);
        mob.setInstance(world, at).get(5, TimeUnit.SECONDS);
        return mob;
    }

    private static Player join(InstanceContainer world, Pos position, long id, List<Object> wire, List<Player> players) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (wire == null) return;
                if (packet instanceof ParticlePacket particle) wire.add(particle);
                if (packet instanceof SoundEffectPacket sound) wire.add(sound.soundEvent().key().asString());
                if (packet instanceof EntitySoundEffectPacket sound) wire.add(sound.soundEvent().key().asString());
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(new UUID(0, id), "ManaBurst" + id));
        connection.setPlayer(player);
        players.add(player);
        player.setInstance(world, position).get(5, TimeUnit.SECONDS);
        player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        player.setHealth(20);
        return player;
    }

    private static ManaBurstProgram compile(ScriptBundle bundle) throws Exception {
        try (var engine = Engine.create(); var stage = Executors.newSingleThreadExecutor()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            return stage.submit(() -> new AdventurerManaBurstPilot(engine, limits, ignored -> {}).load(bundle)).get(15, TimeUnit.SECONDS);
        }
    }

    private static String guest(String declaration) {
        return "({id:'adventurer_mana_burst',compileManaBurst(){return " + declaration + ";}})";
    }

    private static ScriptBundle bundle(String source) {
        return new ScriptBundle("fixture", List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, "adventurer_mana_burst",
                "a".repeat(64), source)));
    }
}
