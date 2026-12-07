package dev.astralrecord.dev2.feature.skill.effect;

import static dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource.MANA;
import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.ManaSiphonProgram;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.WizardManaSiphonPilot;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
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

public final class CompiledManaSiphonEffectTest {
    private static final String ID = "wizard_mana_siphon";
    private static final String SOUND = "minecraft:block.enchantment_table.use";
    private static final Map<String, Double> STATS = Map.of(
            "ATTACK", 10d, "INTELLIGENCE", 20d, "ACCURACY", 100d, "CRITICAL_RATE", 0d, "MAX_MANA", 40d);
    private static final String DECLARATION = """
        {version:1,operation:'singleNeutralMagicProjectile',
         parameters:{range:{key:'range',fallback:14},ratio:{key:'damageRatio',fallback:1.2},
         speed:{key:'projectileSpeed',fallback:1.2},padding:{key:'hitRadius',fallback:0.35},
         mana:{key:'manaRecovery',fallback:20}},
         before:{particle:'snowflake',radius:0.45},
         projectile:{trail:'snowflake',contact:'enchanted_hit'},
         afterDamage:{result:'reportedDamage',resource:'fixedCasterMana',
         sound:'block.enchantment_table.use',volume:0.55,pitch:0.80}}
        """;

    @Test(timeout = 45_000) public void actualBakedTypeScriptMatchesLegacyProjectileAndMana() throws Exception {
        var dir = System.getProperty("astralrecord.test.manaSiphonArtifact");
        Assume.assumeNotNull(dir);
        var bundle = ScriptBundle.read(Path.of(dir));
        assertEquals(System.getProperty("astralrecord.test.manaSiphonFingerprint"), bundle.fingerprint());
        compare(compile(bundle));
    }

    @Test(timeout = 45_000) public void inertCompiledPlanMatchesCurrentJava() throws Exception {
        compare(compile(guest(DECLARATION)));
    }

    @Test(timeout = 35_000) public void rejectsUnreportedDamageUnauthorizedResourceAndDangerousShape() throws Exception {
        for (String invalid : List.of(
                DECLARATION.replace("reportedDamage", "contact"),
                DECLARATION.replace("fixedCasterMana", "targetMana"),
                DECLARATION.replace("key:'manaRecovery'", "key:'currentHp'"),
                DECLARATION.replace("fallback:20", "fallback:100001"),
                DECLARATION.replace("volume:0.55", "volume:0.55,unexpected:true"),
                DECLARATION.replace("radius:0.45", "radius:[0.45]"),
                DECLARATION.replace("pitch:0.80", "pitch:0.3"))) {
            assertThrows(ExecutionException.class, () -> compile(guest(invalid)));
        }
        var program = compile(guest(DECLARATION));
        assertEquals(new ManaSiphonProgram.Resolved(14, 1.2, 1.2, 0.35, 20), program.resolve(
                JsonParser.parseString("""
                   {"range":"9","damageRatio":0,"projectileSpeed":-3,"hitRadius":null,"manaRecovery":true}
                """).getAsJsonObject()));
        assertEquals(new ManaSiphonProgram.Resolved(7, 1.5, 1, 0.3, 28), program.resolve(params("hit")));
    }

    private static void compare(ManaSiphonProgram plan) throws Exception {
        for (String name : List.of("hit", "shield", "full", "wall", "range", "ownerGone", "worldGone", "immune",
                "otherTarget", "noManaCallback")) {
            var old = run(null, name);
            var migrated = run(plan, name);
            assertEquals(name, old, migrated);
            if (name.equals("noManaCallback")) {
                assertFalse(migrated.accepted());
                assertTrue(migrated.frames().stream().allMatch(List::isEmpty));
                continue;
            }
            assertTrue(name, migrated.accepted());
            assertEquals(name, 16, migrated.frames().getFirst().size());
            assertTrue(name, migrated.frames().getFirst().stream()
                    .allMatch(x -> x instanceof ParticlePacket particle && particle.particle() == Particle.SNOWFLAKE));
            if (List.of("hit", "full", "shield", "otherTarget").contains(name)) {
                int hp = name.equals("shield") || name.equals("otherTarget") ? 100 : 82;
                assertEquals(name, List.of((float) hp, name.equals("otherTarget") ? 82f : 100f, 100f), migrated.health());
                assertEquals(name, List.of(new Hit(name.equals("shield") ? 0 : 18, 18)), migrated.hits());
                assertEquals(name, name.equals("full") ? 40 : 31, migrated.mana(), 0);
                var event = migrated.frames().stream().filter(x -> x.stream().anyMatch(ManaSound.class::isInstance))
                        .findFirst().orElseThrow();
                assertEquals(Particle.ENCHANTED_HIT, ((ParticlePacket) event.getFirst()).particle());
                assertEquals(new ManaSound(SOUND, 0.55f, 0.80f), event.get(1));
                assertEquals(new Recovery(28), event.get(2));
            } else {
                assertEquals(name, List.of(100f, 100f, 100f), migrated.health());
                assertTrue(name, migrated.hits().isEmpty());
                assertEquals(name, 3, migrated.mana(), 0);
                assertFalse(name, migrated.frames().stream().flatMap(List::stream)
                        .anyMatch(x -> x instanceof ManaSound || x instanceof Recovery));
            }
        }
    }

    private record Hit(double finalDamage, float applied) {}
    private record ManaSound(String key, float volume, float pitch) {}
    private record Recovery(double requested) {}
    private record Observation(boolean accepted, List<Float> health, List<Hit> hits, double mana, List<List<Object>> frames) {}

    private static Observation run(ManaSiphonProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var other = manager.createInstanceContainer();
        var origin = new Pos(8, 64, 8);
        var wire = new ArrayList<Object>();
        var players = new ArrayList<Player>();
        var hits = new ArrayList<Hit>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        other.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        other.enableAutoChunkLoad(false);
        try {
            var player = join(world, origin, 1, null, players);
            join(world, origin.add(2, 0, 0), 2, wire, players);
            var near = scenario.equals("shield") ? shieldMob(world, origin.add(0, 0, 3.1), player)
                    : mob(world, origin.add(0, 0, 3.1));
            if (scenario.equals("immune")) near.eventNode().addListener(
                    net.minestom.server.event.entity.EntityDamageEvent.class, event -> event.setCancelled(true));
            var far = mob(world, origin.add(0, 0, 5.6));
            var elsewhere = mob(other, origin.add(0, 0, 1.5));
            if (scenario.equals("wall")) world.setBlock(8, 65, 10, Block.STONE);

            var stats = new SkillCasting();
            stats.tick(player, STATS, null);
            if (!scenario.equals("full")) assertTrue(stats.consume(Map.of(MANA, 37d)));
            var active = new AtomicBoolean(true);
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player source, LivingEntity target, float applied, double finalDamage,
                                          boolean critical, boolean defeated) {
                    assertSame(player, source);
                    assertSame(scenario.equals("otherTarget") ? far : near, target);
                    hits.add(new Hit(finalDamage, applied));
                }
            };
            var resolved = params(scenario);
            var forward = origin.direction().normalize();
            var right = forward.cross(new Vec(0, 1, 0)).normalize();
            var cast = new SkillEffects.Cast(player, world, origin.asVec(), origin.asVec().add(0, player.getEyeHeight(), 0),
                    forward, right, resolved, STATS, ignored -> {},
                    scenario.equals("noManaCallback") ? null : amount -> {
                        wire.add(new Recovery(amount));
                        stats.recoverMana(amount);
                    }, active::get, ignored -> Map.of(),
                    new SkillTargeting(target -> !scenario.equals("otherTarget") || target != near),
                    Set.of(), resources, 1, new MagicMigrationEffects(), "", () -> true);
            wire.clear();
            boolean accepted = program == null ? legacyManaSiphon(cast)
                    : CompiledManaSiphonEffect.execute(cast, program).accepted();
            resolved.addProperty("damageRatio", 99);
            resolved.addProperty("manaRecovery", 99); // 発射済みの解決値は置換しない。
            var frames = new ArrayList<List<Object>>();
            for (int i = 0; i < 10; i++) {
                frames.add(List.copyOf(wire));
                wire.clear();
                if (i == 1 && scenario.equals("ownerGone")) active.set(false);
                if (i == 1 && scenario.equals("worldGone")) player.setInstance(other, origin).get(5, TimeUnit.SECONDS);
                world.scheduler().processTick();
            }
            float nearHp = near instanceof CombatMob custom ? custom.currentHealth() : near.getHealth();
            return new Observation(accepted, List.of(nearHp, far.getHealth(), elsewhere.getHealth()), hits,
                    stats.currentMana(), frames);
        } finally {
            players.forEach(Player::remove);
            manager.unregisterInstance(world);
            manager.unregisterInstance(other);
        }
    }

    private static JsonObject params(String scenario) {
        var params = new JsonObject();
        params.addProperty("range", scenario.equals("range") ? 1.8 : 7);
        params.addProperty("projectileSpeed", 1d);
        params.addProperty("damageRatio", 1.5);
        params.addProperty("hitRadius", 0.3);
        params.addProperty("manaRecovery", 28);
        return params;
    }

    /** 比較専用の旧実装。発動時には呼ばない。 */
    private static boolean legacyManaSiphon(SkillEffects.Cast cast) {
        if (cast.recoverMana() == null) return false;
        double range = cast.positive("range", 14);
        double ratio = cast.positive("damageRatio", 1.2);
        double speed = cast.positive("projectileSpeed", 1.2);
        double padding = cast.positive("hitRadius", 0.35);
        double recovered = cast.positive("manaRecovery", 20);
        MagicSkillEffects.normalRing(cast, cast.eye(), 0.45, Particle.SNOWFLAKE);
        SkillEffects.projectile(cast, range, speed, padding, Particle.SNOWFLAKE, Particle.ENCHANTED_HIT,
                (target, impact) -> {
                    if (cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.NONE, ratio)) {
                        cast.sound(impact, "block.enchantment_table.use", 0.55f, 0.80f);
                        cast.recoverMana().accept(recovered);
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

    private static CombatMob shieldMob(InstanceContainer world, Pos at, Player player) throws Exception {
        var definition = JsonParser.parseString("""
                {"id":"fixture_shield","category":"BOSS","entityType":"ZOMBIE","name":"Fixture","level":1,
                 "baseStats":[{"status":"MAX_HEALTH","value":100}], "shield":{"enabled":true,"max":50}}
                """).getAsJsonObject();
        var mob = CombatMob.challenge(definition, 1, at, source -> source == player,
                ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
        mob.setInstance(world, at).get(5, TimeUnit.SECONDS);
        return mob;
    }

    private static Player join(InstanceContainer world, Pos position, long id, List<Object> wire, List<Player> players)
            throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (wire == null) return;
                if (packet instanceof ParticlePacket particle) wire.add(particle);
                if (packet instanceof SoundEffectPacket sound)
                    wire.add(new ManaSound(sound.soundEvent().key().asString(), sound.volume(), sound.pitch()));
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(new UUID(0, id), "Mana" + id));
        connection.setPlayer(player);
        players.add(player);
        player.setInstance(world, position).get(5, TimeUnit.SECONDS);
        return player;
    }

    private static ManaSiphonProgram compile(ScriptBundle bundle) throws Exception {
        try (var engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
             var stage = Executors.newSingleThreadExecutor()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            var allocated = new java.util.concurrent.atomic.AtomicReference<GraalScriptRuntime>();
            var program = stage.submit(() -> new WizardManaSiphonPilot(engine, limits, allocated::set).load(bundle))
                    .get(15, TimeUnit.SECONDS);
            assertTrue(allocated.get().termination().toCompletableFuture().isDone());
            return program;
        }
    }

    private static ScriptBundle guest(String declaration) throws Exception {
        String source = "({id:'" + ID + "',compileManaSiphon(){return " + declaration + ";}})";
        return new ScriptBundle("fixture", List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, ID,
                java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(source.getBytes(java.nio.charset.StandardCharsets.UTF_8))), source)));
    }
}
