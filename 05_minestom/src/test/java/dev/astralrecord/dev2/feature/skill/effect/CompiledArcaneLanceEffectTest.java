package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.ArcaneLanceProgram;
import dev.astralrecord.dev2.feature.scripting.WizardArcaneLancePilot;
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

public class CompiledArcaneLanceEffectTest {
    private static final Particle[] LANCE_STRANDS = {Particle.ENCHANT, Particle.ELECTRIC_SPARK, Particle.END_ROD};
    private static final String DECLARATION = """
        {version:1,operation:'neutralMagicLineBeforeVisuals',
         parameters:{range:{key:'range',fallback:20},ratio:{key:'damageRatio',fallback:3.2},
         padding:{key:'hitRadius',fallback:0.3},maxTargets:{key:'maxTargets',fallback:3}},
         muzzle:{particle:'enchant',maximumAdvance:0.5,radius:0.48},
         cadence:{interval:2,travelFrames:6,terminalFrames:3},
         helix:{strandOrder:'enchantElectricSparkEndRod',segments:8,minimumDepth:1,
         visibleLength:5,taperLength:0.85,amplitude:0.46,period:3},
         tip:{particle:'end_rod',maximumRetreat:0.12,radius:0.24,growth:0.18}}
        """;

    @Test(timeout = 35_000) public void matchesClippedImmediateHitsAndEveryLegacyVisualFrame() throws Exception {
        var path = System.getProperty("astralrecord.arcaneLanceGuest");
        var bundled = ScriptBundle.readBundled();
        var artifact = bundled.entries().stream().filter(x -> x.id().equals(WizardArcaneLancePilot.KEY.id())).findFirst().orElseThrow();
        var program = compile(path == null ? new ScriptBundle(bundled.fingerprint(), List.of(artifact))
                : bundle(Files.readString(Path.of(path))));
        for (var scenario : List.of("open", "wall", "short", "ownerChanged", "instanceChanged", "weaponChanged")) {
            var legacy = run(null, scenario);
            var viewed = run(program, scenario);
            assertEquals(scenario, legacy, viewed);
            var immediate = scenario.equals("wall") ? List.of("hit:first") : scenario.equals("short")
                    ? List.<String>of() : List.of("hit:first", "hit:second");
            assertEquals(immediate, viewed.frames().getFirst().stream().filter(String.class::isInstance).toList());
            assertEquals(immediate.size() + 16, viewed.frames().getFirst().size());
            assertEquals(scenario.equals("wall") ? List.of(82f, 100f, 100f, 100f, 100f)
                    : scenario.equals("short") ? List.of(100f, 100f, 100f, 100f, 100f)
                    : List.of(82f, 82f, 100f, 100f, 100f), viewed.health());

            var sizes = viewed.frames().subList(1, viewed.frames().size()).stream().map(List::size).toList();
            if (scenario.equals("open") || scenario.equals("weaponChanged")) {
                assertEquals(List.of(27, 0, 27, 0, 27, 0, 27, 0, 27, 0, 27, 0, 16, 0, 16, 0, 16, 0), sizes);
                var first = viewed.frames().get(1).stream().map(ParticlePacket.class::cast).map(ParticlePacket::particle).toList();
                assertEquals(List.of(Particle.ENCHANT, Particle.ELECTRIC_SPARK, Particle.END_ROD),
                        List.of(first.get(0), first.get(9), first.get(18)));
            } else if (scenario.endsWith("Changed")) {
                assertEquals(27, (int) sizes.getFirst());
                assertTrue(sizes.subList(1, sizes.size()).stream().allMatch(size -> size == 0));
            } else if (scenario.equals("short")) {
                assertTrue(sizes.subList(0, 12).stream().allMatch(size -> size == 0));
                assertEquals(List.of(16, 0, 16, 0, 16, 0), sizes.subList(12, sizes.size()));
            } else {
                var finalTip = (ParticlePacket) viewed.frames().get(17).getFirst();
                assertEquals(9.88, finalTip.z(), 1e-4);
            }
        }
    }

    @Test(timeout = 35_000) public void invalidCadenceOrUnauthorizedSelectorCannotMaterialize() throws Exception {
        for (var bad : List.of(DECLARATION.replace("neutralMagicLineBeforeVisuals", "allTargets"),
                DECLARATION.replace("interval:2", "interval:0"), DECLARATION.replace("segments:8", "segments:17"),
                DECLARATION.replace("fallback:3}", "fallback:2.5}"), DECLARATION.replace("period:3", "period:0"))) {
            assertThrows(ExecutionException.class, () -> compile(bundle(guest(bad))));
        }
        var plan = compile(bundle(guest(DECLARATION)));
        var invalid = JsonParser.parseString("""
            {"range":"12","damageRatio":0,"hitRadius":null,"maxTargets":3.5}
            """).getAsJsonObject();
        assertEquals(new ArcaneLanceProgram.Resolved(20, 3.2, 0.3, 3), plan.resolve(invalid));
    }

    private record Observation(List<Float> health, List<List<Object>> frames) {}

    private static Observation run(ArcaneLanceProgram program, String scenario) throws Exception {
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
            var observer = join(world, origin.add(2, 0, 0), 2, wire, players);
            var first = mob(world, origin.add(0, 0, 1.60));
            var second = mob(world, origin.add(0, 0, 3.1));
            var capped = mob(world, origin.add(0, 0, 4.8));
            var friendly = mob(world, origin.add(0, 0, 0.95));
            var otherRoom = mob(other, origin.add(0, 0, 1.0));
            if (scenario.equals("wall"))
                for (int y = 64; y <= 66; y++) world.setBlock(8, y, 10, Block.STONE);
            var params = new JsonObject();
            params.addProperty("range", scenario.equals("short") ? 0.4 : 7);
            params.addProperty("damageRatio", 1.5);
            params.addProperty("hitRadius", 0.30);
            params.addProperty("maxTargets", 2);
            var active = new AtomicBoolean(true);
            var held = new AtomicBoolean(true);
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player source, LivingEntity target, float applied, double finalDamage,
                                          boolean critical, boolean defeated) {
                    assertSame(player, source);
                    wire.add(target == first ? "hit:first" : target == second ? "hit:second" : "hit:unexpected");
                }
            };
            var cast = new SkillEffects.Cast(player, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params,
                    Map.of("ATTACK", 10d, "INTELLIGENCE", 20d, "ACCURACY", 100d, "CRITICAL_RATE", 0d),
                    ignored -> {}, ignored -> {}, active::get, ignored -> Map.of(),
                    new SkillTargeting(target -> target != friendly), Set.of(), resources, 1,
                    new MagicMigrationEffects(), "", held::get);
            wire.clear();
            assertTrue(program == null ? legacyArcaneLance(cast)
                    : CompiledArcaneLanceEffect.execute(cast, program).accepted());
            params.addProperty("range", 999); // 遅延演出は発動時の射線を変えない。
            var frames = new ArrayList<List<Object>>();
            for (int i = 0; i < 19; i++) {
                frames.add(List.copyOf(wire));
                wire.clear();
                if (i == 1 && scenario.equals("ownerChanged")) active.set(false);
                if (i == 1 && scenario.equals("weaponChanged")) held.set(false);
                if (i == 1 && scenario.equals("instanceChanged")) player.setInstance(other, origin).get(5, TimeUnit.SECONDS);
                world.scheduler().processTick();
            }
            assertEquals(20, observer.getHealth(), 0);
            return new Observation(List.of(first.getHealth(), second.getHealth(), capped.getHealth(),
                    friendly.getHealth(), otherRoom.getHealth()), frames);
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
                if (packet instanceof SoundEffectPacket sound) wire.add(sound.soundEvent().key().asString());
                if (packet instanceof EntitySoundEffectPacket sound) wire.add(sound.soundEvent().key().asString());
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(new UUID(0, id), "Lance" + id));
        connection.setPlayer(player);
        players.add(player);
        player.setInstance(world, position).get(5, TimeUnit.SECONDS);
        player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        player.setHealth(20);
        return player;
    }

    private static ArcaneLanceProgram compile(ScriptBundle bundle) throws Exception {
        try (var engine = Engine.create(); var stage = Executors.newSingleThreadExecutor()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            return stage.submit(() -> new WizardArcaneLancePilot(engine, limits, ignored -> {}).load(bundle)).get(15, TimeUnit.SECONDS);
        }
    }

    private static String guest(String declaration) {
        return "({id:'wizard_arcane_lance',compileArcaneLance(){return " + declaration + ";}})";
    }

    private static ScriptBundle bundle(String source) {
        return new ScriptBundle("fixture", List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, "wizard_arcane_lance",
                "a".repeat(64), source)));
    }
    /** 比較専用の旧実装。通常発動経路からは呼ばない。 */
    private static boolean legacyArcaneLance(SkillEffects.Cast cast) {
        double range = cast.positive("range", 20);
        double ratio = cast.positive("damageRatio", 3.2);
        double padding = cast.positive("hitRadius", 0.3);
        int limit = cast.positiveInt("maxTargets", 3);
        var wall = SkillTargeting.blockHit(cast.instance(), cast.eye(), cast.forward().mul(range));
        double distance = wall == null ? range : wall.clearDistance();
        var end = cast.eye().add(cast.forward().mul(distance));
        cast.targeting().line(cast.instance(), cast.eye(), cast.forward(), distance, padding, wall != null)
                .limit(limit).forEach(hit -> cast.hit(hit.entity(), SkillDamage.Attack.MAGIC, SkillDamage.Element.NONE, ratio));
        MagicSkillEffects.normalRing(cast, cast.eye().add(cast.forward().mul(Math.min(distance, 0.5))), 0.48, Particle.ENCHANT);
        cast.repeat(9, 2, frame -> {
            if (frame < 6) {
                lanceTrail(cast, distance * (frame + 1) / 6);
            } else {
                MagicSkillEffects.normalRing(cast, end.sub(cast.forward().mul(Math.min(distance, 0.12))),
                        0.24 + (frame - 6) * 0.18, Particle.END_ROD);
            }
        });
        return true;
    }

    private static void lanceTrail(SkillEffects.Cast cast, double front) {
        double start = Math.max(1, front - 5);
        if (front < start) return;
        Vec up = cast.right().cross(cast.forward()).normalize();
        for (int strand = 0; strand < LANCE_STRANDS.length; strand++) {
            int points = 8;
            for (int index = 0; index <= points; index++) {
                double distance = start + (front - start) * index / points;
                double taper = Math.min(1, (front - distance) / 0.85);
                double radius = 0.46 * Math.sin(Math.PI * distance / 3) * taper;
                double angle = Math.PI * 2 * (distance + strand) / 3;
                Vec point = cast.eye().add(cast.forward().mul(distance))
                        .add(cast.right().mul(radius * Math.cos(angle))).add(up.mul(radius * Math.sin(angle)));
                SkillVisuals.point(cast.instance(), point, LANCE_STRANDS[strand]);
            }
        }
    }


}
