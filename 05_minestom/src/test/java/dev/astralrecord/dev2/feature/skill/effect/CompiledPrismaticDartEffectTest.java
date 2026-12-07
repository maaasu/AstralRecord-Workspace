package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.PrismaticDartProgram;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.feature.scripting.WizardPrismaticDartPilot;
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

public class CompiledPrismaticDartEffectTest {
    private static final String DECLARATION = """
        {version:1,operation:'singleNeutralMagicProjectile',
         parameters:{range:{key:'range',fallback:16},ratio:{key:'damageRatio',fallback:1.4},
         speed:{key:'projectileSpeed',fallback:1.6},padding:{key:'hitRadius',fallback:0.3}},
         before:[{particle:'enchant',forward:0,radius:0.4},{particle:'end_rod',forward:0.25,radius:0.23}],
         projectile:{trail:'enchant',contact:'enchanted_hit'},
         afterDamage:{particle:'enchant',radius:0.45,sound:'block.amethyst_block.break',volume:0.6,pitch:1.55}}
        """;

    @Test(timeout = 35_000) public void comparesExistingProjectileWithCompiledGuest() throws Exception {
        var path = System.getProperty("astralrecord.prismaticDartGuest");
        var bundled = ScriptBundle.readBundled();
        var entry = bundled.entries().stream().filter(x -> x.id().equals(WizardPrismaticDartPilot.KEY.id())).findFirst().orElseThrow();
        var program = compile(path == null ? new ScriptBundle(bundled.fingerprint(), List.of(entry))
                : bundle(Files.readString(Path.of(path))));
        for (String caseName : List.of("hit", "wall", "expired", "ownerChanged", "instanceChanged", "immune")) {
            var legacy = run(null, caseName);
            var migrated = run(program, caseName);
            assertEquals(caseName, legacy, migrated);
            assertEquals(32, migrated.frames().getFirst().size());
            assertTrue(migrated.frames().getFirst().subList(0, 16).stream()
                    .allMatch(x -> x instanceof ParticlePacket packet && packet.particle() == Particle.ENCHANT));
            assertTrue(migrated.frames().getFirst().subList(16, 32).stream()
                    .allMatch(x -> x instanceof ParticlePacket packet && packet.particle() == Particle.END_ROD));
            var sounds = migrated.frames().stream().flatMap(List::stream).filter(String.class::isInstance).toList();
            if (caseName.equals("hit")) {
                assertEquals(List.of(82f, 100f, 100f), migrated.health());
                assertEquals(List.of(18f), migrated.hits());
                assertEquals(List.of("minecraft:block.amethyst_block.break"), sounds);
                var impact = migrated.frames().get(3);
                assertEquals(Particle.ENCHANTED_HIT, ((ParticlePacket) impact.getFirst()).particle());
                assertEquals("minecraft:block.amethyst_block.break", impact.get(17));
            } else {
                assertEquals(List.of(100f, 100f, 100f), migrated.health());
                assertTrue(migrated.hits().isEmpty());
                assertTrue(sounds.isEmpty());
            }
            if (caseName.endsWith("Changed"))
                assertTrue(migrated.frames().subList(2, migrated.frames().size()).stream().allMatch(List::isEmpty));
        }
    }

    @Test(timeout = 35_000) public void rejectsUnknownPhasesParametersAndUnboundedFallbacks() throws Exception {
        for (var bad : List.of(DECLARATION.replace("singleNeutralMagicProjectile", "multiHit"),
                DECLARATION.replace("radius:0.4", "radius:0.4,extra:0.4"),
                DECLARATION.replace("fallback:1.6", "fallback:10000"),
                DECLARATION.replace("key:'hitRadius'", "key:'targetHealth'"))) {
            assertThrows(ExecutionException.class, () -> compile(bundle(guest(bad))));
        }
        var program = compile(bundle(guest(DECLARATION)));
        var invalid = JsonParser.parseString("""
            {"range":"12","damageRatio":0,"projectileSpeed":-6,"hitRadius":null}
            """).getAsJsonObject();
        assertEquals(new PrismaticDartProgram.Resolved(16, 1.4, 1.6, 0.3), program.resolve(invalid));
    }

    private record Observation(List<Float> health, List<Float> hits, List<List<Object>> frames) {}

    private static Observation run(PrismaticDartProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var other = manager.createInstanceContainer();
        var origin = new Pos(8, 64, 8);
        var wire = new ArrayList<Object>();
        var players = new ArrayList<Player>();
        var hits = new ArrayList<Float>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        other.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        other.enableAutoChunkLoad(false);
        try {
            var player = join(world, origin, 1, null, players);
            join(world, origin.add(2, 0, 0), 2, wire, players);
            var near = mob(world, origin.add(0, 0, 3.1));
            if (scenario.equals("immune")) near.eventNode().addListener(
                    net.minestom.server.event.entity.EntityDamageEvent.class, event -> event.setCancelled(true));
            var far = mob(world, origin.add(0, 0, 5.6));
            var elsewhere = mob(other, origin.add(0, 0, 1.5));
            if (scenario.equals("wall")) world.setBlock(8, 65, 10, Block.STONE);
            var params = new JsonObject();
            params.addProperty("range", scenario.equals("expired") ? 1.8 : 7);
            params.addProperty("projectileSpeed", 1d);
            params.addProperty("damageRatio", 1.5);
            params.addProperty("hitRadius", 0.3);
            var active = new AtomicBoolean(true);
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player source, LivingEntity target, float applied, double finalDamage,
                                          boolean critical, boolean defeated) {
                    assertSame(player, source);
                    assertSame(near, target);
                    hits.add(applied);
                }
            };
            var stats = Map.of("ATTACK", 10d, "INTELLIGENCE", 20d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);
            var forward = origin.direction().normalize();
            var right = forward.cross(new Vec(0, 1, 0)).normalize();
            var cast = new SkillEffects.Cast(player, world, origin.asVec(), origin.asVec().add(0, player.getEyeHeight(), 0),
                    forward, right, params, stats,
                    ignored -> {}, ignored -> {}, active::get, ignored -> Map.of(),
                    new SkillTargeting(target -> true), Set.of(), resources, 1, new MagicMigrationEffects(), "", () -> true);
            wire.clear();
            if (program == null) {
                assertTrue(legacyPrismaticDart(cast));
            } else {
                var pinned = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                        StorageTransportFixture.masterData().refresh(), "fixture-generation", WizardPrismaticDartPilot.KEY.id(),
                        "a".repeat(64), invocation -> invocation.executePrismaticDart(program));
                var effects = new SkillEffects(ignored -> Map.of(), target -> true, resources);
                assertTrue(effects.executeActive(player, pinned, params, stats, Set.of(), ignored -> {},
                        ignored -> {}, active::get, "", () -> true, false, ignored -> null).accepted());
                // A new master must not change a projectile that already queued its resolved values.
                params.addProperty("damageRatio", 99);
                params.addProperty("projectileSpeed", 99);
            }
            var frames = new ArrayList<List<Object>>();
            for (int i = 0; i < 9; i++) {
                frames.add(List.copyOf(wire));
                wire.clear();
                if (i == 1 && scenario.equals("ownerChanged")) active.set(false);
                if (i == 1 && scenario.equals("instanceChanged")) player.setInstance(other, origin).get(5, TimeUnit.SECONDS);
                world.scheduler().processTick();
            }
            return new Observation(List.of(near.getHealth(), far.getHealth(), elsewhere.getHealth()), hits, frames);
        } finally {
            players.forEach(Player::remove);
            manager.unregisterInstance(world);
            manager.unregisterInstance(other);
        }
    }

    /** 比較専用の旧版スナップショット。 */
    private static boolean legacyPrismaticDart(SkillEffects.Cast cast) {
        double range = cast.positive("range", 16);
        double ratio = cast.positive("damageRatio", 1.4);
        double speed = cast.positive("projectileSpeed", 1.6);
        double padding = cast.positive("hitRadius", 0.3);
        MagicSkillEffects.normalRing(cast, cast.eye(), 0.4, Particle.ENCHANT);
        MagicSkillEffects.normalRing(cast, cast.eye().add(cast.forward().mul(0.25)), 0.23, Particle.END_ROD);
        SkillEffects.projectile(cast, range, speed, padding, Particle.ENCHANT, Particle.ENCHANTED_HIT,
                (target, impact) -> {
                    if (cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.NONE, ratio)) {
                        MagicSkillEffects.normalRing(cast, impact, 0.45, Particle.ENCHANT);
                        cast.sound(impact, "block.amethyst_block.break", 0.60f, 1.55f);
                    }
                }, null);
        return true;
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
        var player = new Player(connection, new GameProfile(new UUID(0, id), "Dart" + id));
        connection.setPlayer(player);
        players.add(player);
        player.setInstance(world, position).get(5, TimeUnit.SECONDS);
        player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        return player;
    }

    private static PrismaticDartProgram compile(ScriptBundle bundle) throws Exception {
        try (var engine = Engine.create(); var stage = Executors.newSingleThreadExecutor()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            return stage.submit(() -> new WizardPrismaticDartPilot(engine, limits, ignored -> {}).load(bundle)).get(15, TimeUnit.SECONDS);
        }
    }

    private static String guest(String declaration) {
        return "({id:'wizard_prismatic_dart',compilePrismaticDart(){return " + declaration + ";}})";
    }

    private static ScriptBundle bundle(String source) {
        return new ScriptBundle("fixture", List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, "wizard_prismatic_dart",
                "a".repeat(64), source)));
    }
}
