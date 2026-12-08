package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.FireballProgram;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.MageFireballPilot;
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

public class CompiledFireballEffectTest {
    private static final String DECLARATION = """
        {version:1,operation:'fireProjectileWithContactSplash',
         parameters:{range:{key:'range',fallback:16},radius:{key:'radius',fallback:2.25},
         ratio:{key:'damageRatio',fallback:1.32},maxTargets:{key:'maxTargets',fallback:4},
         speed:{key:'projectileSpeed',fallback:1.45},padding:{key:'projectileHitRadius',fallback:0.45}},
         projectile:{trail:'flame',contact:'flame'},launch:{sound:'entity.blaze.shoot',volume:1,pitch:1.05},
         impact:{targetCenter:'contact',blockCenter:'lastVisiblePoint',rangeExhausted:'none',
         order:'explosionThenRingThenNearestFireDamageThenSound',points:18,
         sound:'entity.generic.explode',volume:0.5,pitch:1.55}}
        """;

    @Test(timeout = 35_000) public void comparesRealLegacyCastWithValidatedGuest() throws Exception {
        var path = System.getProperty("astralrecord.fireballGuest");
        var bundled = ScriptBundle.readBundled();
        var asset = bundled.entries().stream().filter(x -> x.id().equals(MageFireballPilot.KEY.id())).findFirst().orElseThrow();
        var program = compile(path == null ? new ScriptBundle(bundled.fingerprint(), List.of(asset))
                : bundle(Files.readString(Path.of(path))));
        for (String scenario : List.of("target", "wall", "expired", "ownerChanged", "instanceChanged")) {
            var legacy = run(null, scenario);
            var moved = run(program, scenario);
            assertEquals(scenario, legacy, moved);
            assertEquals(List.of("minecraft:entity.blaze.shoot"), moved.frames().getFirst());
            var wire = moved.frames().stream().flatMap(List::stream).toList();
            if (scenario.equals("target")) {
                assertEquals(List.of(82f, 82f, 100f, 100f, 100f), moved.health());
                assertEquals(List.of("on-axis", "nearby"), moved.hits());
                assertEquals(List.of("minecraft:entity.blaze.shoot", "minecraft:entity.generic.explode"),
                        wire.stream().filter(x -> x instanceof String event && event.startsWith("minecraft:")).toList());
                var impact = moved.frames().get(3);
                assertEquals(Particle.FLAME, ((ParticlePacket) impact.get(0)).particle());
                assertEquals(Particle.EXPLOSION, ((ParticlePacket) impact.get(1)).particle());
                assertEquals(List.of("hit:on-axis", "hit:nearby", "minecraft:entity.generic.explode"),
                        impact.subList(20, 23));
            } else if (scenario.equals("wall")) {
                assertEquals(List.of(100f, 82f, 100f, 100f, 100f), moved.health());
                assertEquals(List.of("nearby"), moved.hits());
                var explosion = moved.frames().stream().flatMap(List::stream).filter(x ->
                        x instanceof ParticlePacket p && p.particle() == Particle.EXPLOSION).map(ParticlePacket.class::cast)
                        .findFirst().orElseThrow();
                assertEquals(10, explosion.z(), 1e-4);
            } else {
                assertEquals(List.of(100f, 100f, 100f, 100f, 100f), moved.health());
                assertEquals(List.of(), moved.hits());
                assertTrue(wire.stream().noneMatch(x ->
                        x instanceof ParticlePacket packet && packet.particle() == Particle.EXPLOSION));
                assertEquals(List.of("minecraft:entity.blaze.shoot"), wire.stream().filter(x -> x instanceof String event && event.startsWith("minecraft:")).toList());
            }
        }
    }

    @Test(timeout = 35_000) public void validatesGuestShapeAndInclusiveLegacyPositiveResolution() throws Exception {
        for (var bad : List.of(DECLARATION.replace("lastVisiblePoint", "contact"),
                DECLARATION.replace("rangeExhausted:'none'", "rangeExhausted:'explode'"),
                DECLARATION.replace("points:18", "points:17.5"),
                DECLARATION.replace("fallback:4", "fallback:10000"),
                DECLARATION.replace("key:'projectileHitRadius'", "key:'friendlyFire'"))) {
            assertThrows(ExecutionException.class, () -> compile(bundle(guest(bad))));
        }
        var plan = compile(bundle(guest(DECLARATION)));
        var invalid = JsonParser.parseString("""
            {"range":"12","radius":-1,"damageRatio":0,"maxTargets":1.5,"projectileSpeed":-6,"projectileHitRadius":null}
            """).getAsJsonObject();
        assertEquals(new FireballProgram.Resolved(16, 2.25, 1.32, 4, 1.45, 0.45), plan.resolve(invalid));
        invalid.addProperty("maxTargets", 3);
        assertEquals(3, plan.resolve(invalid).maxTargets());
    }

    /** Runs the actual selected program and advances the projectile after the publisher's verified reload. */
    public interface Reload { void publish() throws Exception; }

    public static float runCapturedAcrossUpdate(
            ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution> program,
            Reload afterLaunch, boolean mana) throws Exception {
        return run(null, "target", program, afterLaunch, mana).health().getFirst();
    }

    private record Observation(List<Float> health, List<String> hits, List<List<Object>> frames) {}

    private static Observation run(FireballProgram program, String scenario) throws Exception {
        return run(program, scenario, null, () -> {}, false);
    }

    private static Observation run(FireballProgram program, String scenario,
            ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution> captured,
            Reload afterLaunch, boolean mana) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var other = manager.createInstanceContainer();
        var origin = new Pos(8, 64, 8);
        var wire = new ArrayList<Object>();
        var players = new ArrayList<Player>();
        var hits = new ArrayList<String>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        other.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        other.enableAutoChunkLoad(false);
        try {
            var player = join(world, origin, 1, null, players);
            var bystander = join(world, origin.add(2, 0, 0), 2, wire, players);
            var first = mob(world, origin.add(0, 0, 3.1));
            var near = mob(world, origin.add(0.95, 0, scenario.equals("wall") ? 1.9 : 3.15));
            var beyondLimit = mob(world, origin.add(1.6, 0, 3.4));
            var friendly = mob(world, origin.add(0, 0, 1.0));
            var otherRoom = mob(other, origin.add(0, 0, 1.5));
            if (scenario.equals("wall")) {
                for (int y = 64; y <= 66; y++) world.setBlock(8, y, 10, Block.STONE);
            }
            var params = new JsonObject();
            params.addProperty("range", scenario.equals("expired") ? 1.8 : 7);
            params.addProperty("projectileSpeed", 1d);
            params.addProperty("radius", 2d);
            if (captured == null) params.addProperty("damageRatio", 1.5);
            params.addProperty("projectileHitRadius", 0.3);
            params.addProperty("maxTargets", 2);
            var active = new AtomicBoolean(true);
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player source, LivingEntity target, float applied, double finalDamage,
                                          boolean critical, boolean defeated) {
                    assertSame(player, source);
                    var key = target == first ? "on-axis" : target == near ? "nearby" : "unexpected";
                    hits.add(key);
                    wire.add("hit:" + key);
                }
            };
            var cast = new SkillEffects.Cast(player, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params,
                    Map.of("ATTACK", 10d, "INTELLIGENCE", 20d, "ACCURACY", 100d, "CRITICAL_RATE", 0d),
                    ignored -> {}, ignored -> {}, active::get, ignored -> Map.of(),
                    new SkillTargeting(target -> target != friendly), Set.of(), resources, 1,
                    new MagicMigrationEffects(), "", () -> true);
            wire.clear();
            if (captured != null) {
                var effects = new SkillEffects(ignored -> Map.of(), target -> target != friendly, resources);
                assertTrue(effects.executeActive(player, captured, params, cast.stats(), Set.of(), ignored -> {},
                        mana ? ignored -> {} : null, active::get, "", () -> true, false, ignored -> null).accepted());
            } else {
                assertTrue(program == null ? legacyFireball(cast) : CompiledFireballEffect.execute(cast, program).accepted());
            }
            afterLaunch.publish();
            params.addProperty("damageRatio", 999); // already queued values must not change
            var frames = new ArrayList<List<Object>>();
            for (int i = 0; i < 9; i++) {
                frames.add(List.copyOf(wire));
                wire.clear();
                if (i == 1 && scenario.equals("ownerChanged")) active.set(false);
                if (i == 1 && scenario.equals("instanceChanged")) player.setInstance(other, origin).get(5, TimeUnit.SECONDS);
                world.scheduler().processTick();
            }
            assertEquals(20, bystander.getHealth(), 0);
            return new Observation(List.of(first.getHealth(), near.getHealth(), beyondLimit.getHealth(),
                    friendly.getHealth(), otherRoom.getHealth()), List.copyOf(hits), frames);
        } finally {
            players.forEach(Player::remove);
            manager.unregisterInstance(world);
            manager.unregisterInstance(other);
        }
    }

    /** 比較専用の旧実装。発動時には呼ばない。 */
    private static boolean legacyFireball(SkillEffects.Cast cast) {
        double range = cast.positive("range", 16);
        double radius = cast.positive("radius", 2.25);
        double ratio = cast.positive("damageRatio", 1.32);
        int maxTargets = cast.positiveInt("maxTargets", 4);
        double speed = cast.positive("projectileSpeed", 1.45);
        double padding = cast.positive("projectileHitRadius", 0.45);
        SkillEffects.projectile(cast, range, speed, padding, Particle.FLAME, Particle.FLAME,
                (target, impact) -> fireballImpact(cast, impact, impact, radius, ratio, maxTargets),
                (impact, visible) -> fireballImpact(cast, impact, visible, radius, ratio, maxTargets));
        cast.sound(cast.eye(), "entity.blaze.shoot", 1, 1.05f);
        return true;
    }

    private static void fireballImpact(SkillEffects.Cast cast, Vec display, Vec center, double radius,
                                       double ratio, int maxTargets) {
        SkillVisuals.point(cast.instance(), display, Particle.EXPLOSION);
        SkillVisuals.ring(cast.instance(), display, radius, 18, Particle.FLAME);
        cast.targeting().radius(cast.instance(), center, radius, maxTargets).forEach(target ->
                cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.FIRE, ratio));
        cast.sound(display, "entity.generic.explode", 0.50f, 1.55f);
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
        var player = new Player(connection, new GameProfile(new UUID(0, id), "Fireball" + id));
        connection.setPlayer(player);
        players.add(player);
        player.setInstance(world, position).get(5, TimeUnit.SECONDS);
        player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        player.setHealth(20);
        return player;
    }

    private static FireballProgram compile(ScriptBundle bundle) throws Exception {
        try (var engine = Engine.create(); var stage = Executors.newSingleThreadExecutor()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            return stage.submit(() -> new MageFireballPilot(engine, limits, ignored -> {}).load(bundle)).get(15, TimeUnit.SECONDS);
        }
    }

    private static String guest(String declaration) {
        return "({id:'mage_fireball',compileFireball(){return " + declaration + ";}})";
    }

    private static ScriptBundle bundle(String source) {
        return new ScriptBundle("fixture", List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, "mage_fireball",
                "a".repeat(64), source)));
    }
}
