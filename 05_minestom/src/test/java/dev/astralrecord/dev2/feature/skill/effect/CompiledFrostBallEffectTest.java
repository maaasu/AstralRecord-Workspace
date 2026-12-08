package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.FrostBallProgram;
import dev.astralrecord.dev2.feature.scripting.MageFrostBallPilot;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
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
import net.minestom.server.particle.Particle;
import org.graalvm.polyglot.Engine;
import org.junit.Assume;
import org.junit.Test;

public final class CompiledFrostBallEffectTest {
    private static final String ID = "mage_frost_ball";
    private static final String GLASS = "minecraft:block.glass.break";
    private static final String PRISM = "minecraft:block.amethyst_block.chime";
    private static final Map<String, Double> STATS = Map.of(
            "ATTACK", 10d, "INTELLIGENCE", 20d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);
    private static final String DECLARATION = """
            {version:1,operation:'iceProjectileWithContactFreezeSplash',
             parameters:{range:{key:'range',fallback:16},radius:{key:'radius',fallback:2.25},
                         ratio:{key:'damageRatio',fallback:0.45},maxTargets:{key:'maxTargets',fallback:4},
                         speed:{key:'projectileSpeed',fallback:1.45},padding:{key:'projectileHitRadius',fallback:0.45},
                         chance:{key:'freezeChance',fallback:75},duration:{key:'freezeDurationTicks',fallback:40}},
             projectile:{trail:'snowflake',contact:'snowflake',prism:'ice'},
             launch:{sound:'block.glass.break',volume:0.8,pitch:1.25},
             impact:{targetCenter:'contact',blockCenter:'lastVisiblePoint',rangeExhausted:'none',
                     condition:'frozenAfterReportedDamage',order:'snowPointThenRingThenSoundThenNearestIceDamage',
                     points:24,sound:'block.glass.break',volume:0.75,pitch:0.85}}
            """;

    @Test(timeout = 50_000) public void actualTypeScriptMatchesCurrentProjectilesAndPrisms() throws Exception {
        var directory = System.getProperty("astralrecord.test.frostBallArtifact");
        Assume.assumeNotNull(directory);
        var bundle = ScriptBundle.read(Path.of(directory));
        assertEquals(System.getProperty("astralrecord.test.frostBallFingerprint"), bundle.fingerprint());
        compare(compile(bundle));
    }

    @Test(timeout = 50_000) public void comparesCompiledRulesToDirectCurrentJava() throws Exception {
        compare(compile(guest(DECLARATION)));
    }

    @Test(timeout = 45_000) public void rejectsChangedBranchesAndPreservesResolvedNumberPolicy() throws Exception {
        for (var bad : List.of(DECLARATION.replace("prism:'ice'", "prism:'none'"),
                DECLARATION.replace("frozenAfterReportedDamage", "chilledOnContact"),
                DECLARATION.replace("rangeExhausted:'none'", "rangeExhausted:'explode'"),
                DECLARATION.replace("lastVisiblePoint", "contact"),
                DECLARATION.replace("points:24", "points:24.5"),
                DECLARATION.replace("fallback:75", "fallback:101"),
                DECLARATION.replace("fallback:40", "fallback:40.5"))) {
            assertThrows(ExecutionException.class, () -> compile(guest(bad)));
        }
        var plan = compile(guest(DECLARATION));
        var invalid = JsonParser.parseString("""
              {"range":"12","radius":-1,"damageRatio":0,"maxTargets":1.5,"projectileSpeed":-6,
               "projectileHitRadius":null,"freezeChance":-1,"freezeDurationTicks":2.5}
            """).getAsJsonObject();
        assertEquals(new FrostBallProgram.Resolved(16, 2.25, 0.45, 4, 1.45, 0.45, 75, 40), plan.resolve(invalid));
        invalid.addProperty("freezeChance", 0);
        invalid.addProperty("freezeDurationTicks", 80);
        assertEquals(0, plan.resolve(invalid).chance(), 0);
        assertEquals(80, plan.resolve(invalid).duration());
        // Existing Minestom takes resolved nonnegative chances as-is and applies modifiers in the condition host.
        invalid.addProperty("freezeChance", 125);
        assertEquals(125, plan.resolve(invalid).chance(), 0);
    }

    private static void compare(FrostBallProgram plan) throws Exception {
        for (String name : List.of("contact", "wall", "range", "owner", "world", "immune", "noFreeze")) {
            var got = runSplash(plan, name);
            assertEquals(name, runSplash(null, name), got);
            assertEquals(List.of(new Sound(GLASS, 0.8f, 1.25f)), got.frames().getFirst());
            switch (name) {
                case "contact", "noFreeze" -> {
                    assertEquals(List.of(82f, 82f, 100f, 100f, 100f), got.hp());
                    assertEquals(name.equals("contact") ? List.of(true, true, false, false, false)
                            : List.of(false, false, false, false, false), got.frozen());
                    assertEquals(List.of("direct", "near"), got.hits());
                }
                case "wall", "immune" -> {
                    assertEquals(List.of(100f, 82f, 100f, 100f, 100f), got.hp());
                    assertEquals(List.of(false, true, false, false, false), got.frozen());
                    assertEquals(List.of("near"), got.hits());
                }
                default -> {
                    assertEquals(List.of(100f, 100f, 100f, 100f, 100f), got.hp());
                    assertTrue(got.hits().isEmpty());
                    assertFalse(got.frozen().contains(true));
                }
            }
            assertFalse(got.chilled().contains(true));
            var impact = got.frames().stream().filter(f -> f.contains(new Sound(GLASS, 0.75f, 0.85f))).findFirst();
            assertEquals(!List.of("range", "owner", "world").contains(name), impact.isPresent());
            if (impact.isPresent() && !got.hits().isEmpty()) {
                var events = impact.orElseThrow();
                assertTrue(events.indexOf(new Sound(GLASS, 0.75f, 0.85f)) < events.indexOf(got.hits().getFirst()));
                if (name.equals("wall")) {
                    assertTrue(events.stream().anyMatch(x -> x instanceof ParticlePacket p && Math.abs(p.z() - 10d) < 1e-4));
                }
            }
        }
        for (String name : List.of("own", "foreign", "closer", "ownOtherRoom")) {
            var actual = runPrism(plan, name);
            assertEquals(name, runPrism(null, name), actual);
            if (name.equals("own")) {
                assertEquals(91f, actual.hp(), 0);
                assertEquals(List.of(3f, 3f, 3f), actual.hits());
                assertFalse(actual.frozen());
                assertTrue(actual.sounds().contains(PRISM));
                assertEquals(1, actual.sounds().stream().filter(GLASS::equals).count());
            } else {
                assertEquals(82f, actual.hp(), 0);
                assertEquals(List.of(18f), actual.hits());
                assertTrue(actual.frozen());
                assertFalse(actual.sounds().contains(PRISM));
                assertEquals(2, actual.sounds().stream().filter(GLASS::equals).count());
            }
        }
    }

    private record Sound(String id, float volume, float pitch) {}
    private record Splash(List<Float> hp, List<Boolean> frozen, List<Boolean> chilled,
                          List<String> hits, List<List<Object>> frames) {}
    private record Refraction(float hp, boolean frozen, List<Float> hits, List<String> sounds) {}

    private static Splash runSplash(FrostBallProgram plan, String scenario) throws Exception {
        try (var fixture = new Fixture()) {
            var world = fixture.room(false);
            var other = fixture.room(false);
            var origin = new Pos(8, 64, 8);
            var wire = new ArrayList<Object>();
            var player = fixture.player(world, origin, null);
            fixture.player(world, origin.add(2, 0, 0), wire);
            var first = fixture.mob(world, origin.add(0, 0, 3.1));
            var near = fixture.mob(world, origin.add(0.95, 0, scenario.equals("wall") ? 1.9 : 3.15));
            var beyond = fixture.mob(world, origin.add(1.6, 0, 3.4));
            var ignored = fixture.mob(world, origin.add(0, 0, 1.0));
            var elsewhere = fixture.mob(other, origin.add(0, 0, 1.5));
            if (scenario.equals("wall"))
                for (int y = 64; y <= 66; y++) world.setBlock(8, y, 10, Block.STONE);
            if (scenario.equals("immune")) first.eventNode().addListener(
                    net.minestom.server.event.entity.EntityDamageEvent.class, event -> event.setCancelled(true));
            var hits = new ArrayList<String>();
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player source, LivingEntity target, float applied, double finalDamage,
                                          boolean critical, boolean defeated) {
                    assertSame(player, source);
                    var name = target == first ? "direct" : target == near ? "near" : "unexpected";
                    hits.add(name);
                    wire.add(name);
                }
            };
            var active = new AtomicBoolean(true);
            var params = params(scenario);
            var cast = cast(player, world, params, active, new SkillTargeting(target -> target != ignored), resources,
                    new MagicMigrationEffects());
            wire.clear();
            cast(plan, cast);
            params.addProperty("freezeChance", 0);
            params.addProperty("damageRatio", 99);
            var frames = new ArrayList<List<Object>>();
            for (int i = 0; i < 12; i++) {
                frames.add(List.copyOf(wire));
                wire.clear();
                if (i == 1 && scenario.equals("owner")) active.set(false);
                if (i == 1 && scenario.equals("world")) player.setInstance(other, origin).get(5, TimeUnit.SECONDS);
                world.scheduler().processTick();
            }
            var all = List.of(first, near, beyond, ignored, elsewhere);
            return new Splash(all.stream().map(LivingEntity::getHealth).toList(),
                    all.stream().map(x -> SkillConditions.has(x, SkillConditions.Type.FROZEN)).toList(),
                    all.stream().map(x -> SkillConditions.has(x, SkillConditions.Type.CHILLED)).toList(),
                    List.copyOf(hits), frames);
        }
    }

    private static Refraction runPrism(FrostBallProgram plan, String scenario) throws Exception {
        try (var fixture = new Fixture()) {
            var world = fixture.room(true);
            var prismRoom = scenario.equals("ownOtherRoom") ? fixture.room(true) : world;
            var at = new Pos(8.5, 64, 8.5);
            var wire = new ArrayList<Object>();
            var player = fixture.player(prismRoom, at, wire);
            var placer = scenario.equals("foreign") ? fixture.player(world, at, null) : player;
            var enemyAt = switch (scenario) {
                case "own" -> new Pos(11.5, 64, 12.5);
                case "closer" -> new Pos(8.5, 64, 9.5);
                default -> new Pos(8.5, 64, 14);
            };
            var enemy = fixture.mob(world, enemyAt);
            var hits = new ArrayList<Float>();
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player source, LivingEntity target, float applied, double finalDamage,
                                          boolean critical, boolean defeated) {
                    assertSame(player, source);
                    assertSame(enemy, target);
                    hits.add(applied);
                }
            };
            var targeting = new SkillTargeting(target -> target == enemy);
            var magic = new MagicMigrationEffects();
            var prism = JsonParser.parseString("""
                {"placementRange":3,"durationTicks":60,"radius":6,"maxTargets":1,
                 "projectileCount":3,"projectileSpeed":1.5,"damageRatio":0.25}
                """).getAsJsonObject();
            assertTrue(magic.execute("wizard_elemental_prism", cast(placer, prismRoom, prism, new AtomicBoolean(true),
                    targeting, resources, magic)).accepted());
            if (prismRoom != world) player.setInstance(world, at).get(5, TimeUnit.SECONDS);
            wire.clear();
            cast(plan, cast(player, world, params("contact"), new AtomicBoolean(true), targeting, resources, magic));
            for (int i = 0; i < 30; i++) world.scheduler().processTick();
            return new Refraction(enemy.getHealth(), SkillConditions.has(enemy, SkillConditions.Type.FROZEN),
                    List.copyOf(hits), wire.stream().filter(Sound.class::isInstance).map(Sound.class::cast).map(Sound::id).toList());
        }
    }

    private static JsonObject params(String scenario) {
        var result = new JsonObject();
        result.addProperty("range", scenario.equals("range") ? 1.8 : 7);
        result.addProperty("radius", 2);
        result.addProperty("maxTargets", 2);
        result.addProperty("projectileSpeed", 1);
        result.addProperty("projectileHitRadius", 0.3);
        result.addProperty("damageRatio", 1.5);
        result.addProperty("freezeChance", scenario.equals("noFreeze") ? 0 : 100);
        result.addProperty("freezeDurationTicks", 80);
        return result;
    }

    private static SkillEffects.Cast cast(Player player, InstanceContainer world, JsonObject params, AtomicBoolean active,
                                          SkillTargeting targeting, SkillEffects.Resources res, MagicMigrationEffects magic) {
        var pos = player.getPosition().asVec();
        return new SkillEffects.Cast(player, world, pos, pos.add(0, player.getEyeHeight(), 0),
                new Vec(0, 0, 1), new Vec(-1, 0, 0), params, STATS,
                ignored -> {}, ignored -> {}, active::get, ignored -> Map.of(), targeting,
                Set.of(), res, 1, magic, "", () -> true);
    }

    private static void cast(FrostBallProgram compiled, SkillEffects.Cast cast) {
        assertTrue(compiled == null ? legacyFrostBall(cast)
                : CompiledFrostBallEffect.execute(cast, compiled).accepted());
    }

    private static final class Fixture implements AutoCloseable {
        private final List<InstanceContainer> rooms = new ArrayList<>();
        private final List<LivingEntity> entities = new ArrayList<>();

        Fixture() { MinecraftServer.init(); }

        InstanceContainer room(boolean floor) throws Exception {
            var world = MinecraftServer.getInstanceManager().createInstanceContainer();
            rooms.add(world);
            world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
            world.enableAutoChunkLoad(false);
            if (floor) for (int x = 7; x <= 13; x++) for (int z = 7; z <= 14; z++) world.setBlock(x, 63, z, Block.STONE);
            return world;
        }

        Player player(InstanceContainer world, Pos position, List<Object> wire) throws Exception {
            var connection = new PlayerConnection() {
                @Override public void sendPacket(SendablePacket packet) {
                    if (wire == null) return;
                    if (packet instanceof ParticlePacket p) wire.add(p);
                    if (packet instanceof SoundEffectPacket sound)
                        wire.add(new Sound(sound.soundEvent().key().asString(), sound.volume(), sound.pitch()));
                }
                @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
            };
            connection.setClientState(ConnectionState.PLAY);
            connection.setServerState(ConnectionState.PLAY);
            var player = new Player(connection, new GameProfile(UUID.randomUUID(), "Frost"));
            connection.setPlayer(player);
            entities.add(player);
            player.setInstance(world, position).get(5, TimeUnit.SECONDS);
            return player;
        }

        LivingEntity mob(InstanceContainer world, Pos at) throws Exception {
            var mob = new LivingEntity(EntityType.ZOMBIE);
            mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
            mob.setHealth(100);
            entities.add(mob);
            mob.setInstance(world, at).get(5, TimeUnit.SECONDS);
            return mob;
        }

        @Override public void close() {
            entities.forEach(LivingEntity::remove);
            rooms.forEach(MinecraftServer.getInstanceManager()::unregisterInstance);
        }
    }

    private static FrostBallProgram compile(ScriptBundle bundle) throws Exception {
        try (var engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
             var stage = Executors.newSingleThreadExecutor()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            var allocated = new java.util.concurrent.atomic.AtomicReference<GraalScriptRuntime>();
            var plan = stage.submit(() -> new MageFrostBallPilot(engine, limits, allocated::set).load(bundle))
                    .get(15, TimeUnit.SECONDS);
            assertTrue(allocated.get().termination().toCompletableFuture().isDone());
            return plan;
        }
    }

    private static ScriptBundle guest(String declaration) throws Exception {
        String source = "({id:'" + ID + "',compileFrostBall(){return " + declaration + ";}})";
        return new ScriptBundle("fixture", List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, ID,
                java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(source.getBytes(java.nio.charset.StandardCharsets.UTF_8))), source)));
    }
    /** 比較専用の旧実装。通常発動経路からは呼ばない。 */
    private static boolean legacyFrostBall(SkillEffects.Cast cast) {
        double range = cast.positive("range", 16);
        double radius = cast.positive("radius", 2.25);
        double speed = cast.positive("projectileSpeed", 1.45);
        double padding = cast.positive("projectileHitRadius", 0.45);
        double ratio = cast.positive("damageRatio", 0.45);
        double chance = cast.nonnegative("freezeChance", 75);
        int duration = cast.positiveInt("freezeDurationTicks", 40);
        int limit = cast.positiveInt("maxTargets", 4);
        var shot = new SkillEffects.Projectile(range, speed, padding, Particle.SNOWFLAKE, Particle.SNOWFLAKE, SkillDamage.Element.ICE);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, 1,
                (target, impact) -> freeze(cast, impact, impact, radius, ratio, chance, duration, limit),
                (impact, safe) -> freeze(cast, impact, safe, radius, ratio, chance, duration, limit));
        cast.sound(cast.eye(), "block.glass.break", 0.8f, 1.25f);
        return true;
    }

    private static void freeze(SkillEffects.Cast cast, Vec display, Vec center, double radius,
                               double ratio, double chance, int duration, int limit) {
        SkillVisuals.point(cast.instance(), display, Particle.SNOWFLAKE);
        SkillVisuals.ring(cast.instance(), display, radius, 24, Particle.SNOWFLAKE);
        cast.sound(display, "block.glass.break", 0.75f, 0.85f);
        for (var target : cast.targeting().radius(cast.instance(), center, radius, limit)) {
            if (cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.ICE, ratio)) {
                cast.condition(target, SkillConditions.Type.FROZEN, chance, duration, 1);
            }
        }
    }


}
