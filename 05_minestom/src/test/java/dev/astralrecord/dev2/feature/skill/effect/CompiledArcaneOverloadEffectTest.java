package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.ArcaneOverloadProgram;
import dev.astralrecord.dev2.feature.scripting.WizardArcaneOverloadPilot;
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
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public class CompiledArcaneOverloadEffectTest {
    private static final String DECLARATION = """
        {version:1,operation:'immediateNeutralMagicGroundBurst',manaPolicy:'atLeastThresholdBeforeSettlement',
         parameters:{threshold:{key:'manaThreshold',fallback:0.6},ratio:{key:'damageRatio',fallback:3.8},
         multiplier:{key:'empoweredMultiplier',fallback:1.4},radius:{key:'radius',fallback:3.5},
         limit:{key:'maxTargets',fallback:5},range:{key:'range',fallback:16}},
         blast:{particle:'explosion',height:0.45,sound:'block.amethyst_block.resonate',
         volume:1.1,normalPitch:0.8,empoweredPitch:1.3},
         waves:{frames:4,interval:2,primaryPoints:24,secondaryPoints:18,secondaryHeight:0.24,
         secondaryScale:0.78,normal:'enchant',empowered:'end_rod',secondary:'enchanted_hit'}}
        """;

    @Test(timeout = 35_000) public void comparesActualGuestAtReleaseBeforeCostAndMatchesEveryWave() throws Exception {
        var path = System.getProperty("astralrecord.arcaneOverloadGuest");
        var bundled = ScriptBundle.readBundled();
        var entry = bundled.entries().stream().filter(x -> x.id().equals(WizardArcaneOverloadPilot.KEY.id())).findFirst().orElseThrow();
        var plan = compile(path == null ? new ScriptBundle(bundled.fingerprint(), List.of(entry))
                : bundle(Files.readString(Path.of(path))));
        for (String scenario : List.of("threshold", "below", "crossed", "interrupted", "ownerChanged", "instanceChanged")) {
            var old = run(null, scenario);
            var migrated = run(plan, scenario);
            assertEquals(scenario, old, migrated);
            boolean canceled = scenario.equals("interrupted");
            boolean empowered = !scenario.equals("below");
            assertEquals(List.of(canceled ? 100f : empowered ? 73f : 82f, 100f, 100f, 100f), migrated.health());
            assertEquals(canceled ? 60 : scenario.equals("below") ? 39 : 40, migrated.mana(), 0);
            assertEquals(canceled ? 0 : 40, migrated.cooldown());
            if (canceled) {
                assertTrue(migrated.frames().stream().allMatch(List::isEmpty));
                continue;
            }
            var release = migrated.frames().getFirst();
            assertEquals(Particle.EXPLOSION, ((ParticlePacket) release.get(0)).particle());
            assertEquals(new Sound("minecraft:block.amethyst_block.resonate", empowered ? 1.3f : 0.8f), release.get(1));
            assertEquals(new Hit(scenario.equals("below") ? 59 : 60, empowered ? 27 : 18), release.get(2));
            var sizes = migrated.frames().subList(1, 10).stream().map(List::size).toList();
            assertEquals(scenario.endsWith("Changed") ? List.of(42, 0, 0, 0, 0, 0, 0, 0, 0)
                    : List.of(42, 0, 42, 0, 42, 0, 42, 0, 0), sizes);
            assertEquals(empowered ? Particle.END_ROD : Particle.ENCHANT,
                    ((ParticlePacket) migrated.frames().get(1).getFirst()).particle());
        }
    }

    @Test(timeout = 35_000) public void rejectsUnapprovedSettlementOrUnboundedWaves() throws Exception {
        for (var bad : List.of(DECLARATION.replace("atLeastThresholdBeforeSettlement", "afterSettlement"),
                DECLARATION.replace("frames:4", "frames:99"), DECLARATION.replace("interval:2", "interval:0"),
                DECLARATION.replace("fallback:0.6", "fallback:1.1"), DECLARATION.replace("fallback:5}", "fallback:0.5}"))) {
            assertThrows(ExecutionException.class, () -> compile(bundle(guest(bad))));
        }
        var plan = compile(bundle(guest(DECLARATION)));
        var invalid = JsonParser.parseString("""
            {"manaThreshold":"0.5","damageRatio":0,"radius":null,"maxTargets":2.1,"empoweredMultiplier":-1,"range":true}
            """).getAsJsonObject();
        assertEquals(new ArcaneOverloadProgram.Resolved(0.6, 3.8, 1.4, 3.5, 5, 16), plan.resolve(invalid));
    }

    private record Sound(String key, float pitch) {}
    private record Hit(double manaBeforeCost, double damage) {}
    private record Observation(List<Float> health, double mana, long cooldown, List<List<Object>> frames) {}

    private static Observation run(ArcaneOverloadProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var other = manager.createInstanceContainer();
        var origin = new Pos(8, 64, 8);
        var wire = new ArrayList<Object>();
        var players = new ArrayList<Player>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        other.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        other.enableAutoChunkLoad(false);
        try {
            var player = join(world, origin, 1, null, players);
            join(world, origin.add(2, 0, 0), 2, wire, players);
            var near = mob(world, origin.add(0, 0, 6));
            var capped = mob(world, origin.add(1.8, 0, 6));
            var friendly = mob(world, origin.add(0.2, 0, 6));
            var elsewhere = mob(other, origin.add(0, 0, 6));
            world.setBlock(8, 63, 14, Block.STONE);
            var stats = Map.of("ATTACK", 10d, "INTELLIGENCE", 20d, "ACCURACY", 100d,
                    "CRITICAL_RATE", 0d, "MAX_MANA", 100d);
            var casting = new SkillCasting();
            casting.tick(player, stats, null);
            assertTrue(casting.consume(Map.of(SkillDefinition.Resource.MANA,
                    scenario.equals("below") || scenario.equals("crossed") ? 41d : 40d)));
            var definition = new SkillDefinition(JsonParser.parseString("""
                {"id":"wizard_arcane_overload","implementationId":"wizard_arcane_overload","resourceType":"MANA",
                 "resourceCost":20,"castTimeTicks":2,"cooldownTicks":40,
                 "params":{"range":6,"radius":3.5,"damageRatio":1.5,"manaThreshold":0.6,"empoweredMultiplier":1.5,"maxTargets":1}}
                """).getAsJsonObject());
            var skill = new CharacterState.Skill(definition.id(), 1, UUID.randomUUID(), 0, List.of());
            var resolved = definition.resolve(skill, ignored -> null);
            var active = new AtomicBoolean(true);
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player source, LivingEntity target, float applied, double finalDamage,
                                          boolean critical, boolean defeated) {
                    assertSame(player, source);
                    assertSame(near, target);
                    wire.add(new Hit(casting.currentMana(), finalDamage));
                }
            };
            wire.clear();
            assertEquals(SkillCasting.Result.ACCEPTED, casting.start(player, definition, resolved, stats, active::get, () -> {
                var cast = new SkillEffects.Cast(player, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                        new Vec(0, 0, 1), new Vec(1, 0, 0), resolved.params(), stats,
                        ignored -> {}, ignored -> {}, active::get, ignored -> Map.of(),
                        new SkillTargeting(target -> target != friendly), Set.of(), resources, casting.manaRatio(),
                        new MagicMigrationEffects(), "", () -> true);
                return program == null ? SkillEffects.Execution.of(legacyArcaneOverload(cast))
                        : CompiledArcaneOverloadEffect.execute(cast, program);
            }, ignored -> {}));
            casting.tick(player, stats, null);
            assertTrue(wire.isEmpty());
            if (scenario.equals("crossed")) casting.recoverMana(1);
            if (scenario.equals("interrupted")) active.set(false);
            casting.tick(player, stats, null);

            double mana = casting.currentMana();
            long cooldown = casting.remaining(definition.cooldownId());
            var frames = new ArrayList<List<Object>>();
            for (int i = 0; i < 10; i++) {
                frames.add(List.copyOf(wire));
                wire.clear();
                if (i == 1 && scenario.equals("ownerChanged")) active.set(false);
                if (i == 1 && scenario.equals("instanceChanged")) player.setInstance(other, origin).get(5, TimeUnit.SECONDS);
                world.scheduler().processTick();
            }
            return new Observation(List.of(near.getHealth(), capped.getHealth(), friendly.getHealth(), elsewhere.getHealth()),
                    mana, cooldown, frames);
        } finally {
            players.forEach(Player::remove);
            manager.unregisterInstance(world);
            manager.unregisterInstance(other);
        }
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
                if (packet instanceof SoundEffectPacket sound) wire.add(new Sound(sound.soundEvent().key().asString(), sound.pitch()));
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(new UUID(0, id), "Overload" + id));
        connection.setPlayer(player);
        players.add(player);
        player.setInstance(world, position).get(5, TimeUnit.SECONDS);
        player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        player.setHealth(20);
        return player;
    }

    private static ArcaneOverloadProgram compile(ScriptBundle bundle) throws Exception {
        try (var engine = Engine.create(); var stage = Executors.newSingleThreadExecutor()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            return stage.submit(() -> new WizardArcaneOverloadPilot(engine, limits, ignored -> {}).load(bundle)).get(15, TimeUnit.SECONDS);
        }
    }

    private static String guest(String declaration) {
        return "({id:'wizard_arcane_overload',compileArcaneOverload(){return " + declaration + ";}})";
    }

    private static ScriptBundle bundle(String source) {
        return new ScriptBundle("fixture", List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, "wizard_arcane_overload",
                "a".repeat(64), source)));
    }
    /** 比較専用。通常の発動経路では使用しない。 */
    private static boolean legacyArcaneOverload(SkillEffects.Cast cast) {
        double threshold = cast.positive("manaThreshold", 0.6);
        boolean empowered = cast.manaRatio() >= threshold;
        double ratio = cast.positive("damageRatio", 3.8) * (empowered ? cast.positive("empoweredMultiplier", 1.4) : 1);
        double radius = cast.positive("radius", 3.5);
        int maximum = cast.positiveInt("maxTargets", 5);
        Vec center = WizardMigrationSpells.groundTarget(cast, cast.positive("range", 16));
        SkillVisuals.point(cast.instance(), center.add(0, 0.45, 0), Particle.EXPLOSION);
        cast.sound(center, "block.amethyst_block.resonate", 1.1f, empowered ? 1.3f : 0.8f);
        cast.targeting().sphere(cast.instance(), center, radius, maximum)
                .forEach(target -> cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.NONE, ratio));
        cast.repeat(4, 2, frame -> {
            double wave = radius * (frame + 1) / 4;
            SkillVisuals.ring(cast.instance(), center, wave, 24, empowered ? Particle.END_ROD : Particle.ENCHANT);
            SkillVisuals.ring(cast.instance(), center.add(0, 0.24, 0), wave * 0.78, 18, Particle.ENCHANTED_HIT);
        });
        return true;
    }

}
