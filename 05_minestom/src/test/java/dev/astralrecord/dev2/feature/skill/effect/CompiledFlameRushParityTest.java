package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.FlameRushProgram;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.SwordsmanFlameRushPilot;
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
import net.minestom.server.particle.Particle;
import net.minestom.server.network.player.PlayerConnection;
import org.graalvm.polyglot.Engine;
import org.junit.Test;
import static org.junit.Assert.*;
import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element.FIRE;

public final class CompiledFlameRushParityTest {
    private static final String ID = "swordsman_flame_rush";
    private static final Pos ORIGIN = new Pos(8, 64, 8);
    private static final Map<String, Double> STATS =
            Map.of("ATTACK", 20d, "STRENGTH", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);
    private static final String DECLARATION = """
            {"version":1,"operation":"flameRushTwoHitsOnInitialTargets",
             "defaults":{"range":6,"targetAngle":60,"maxTargets":5,"firstRatio":0.78,"secondRatio":0.9,
               "secondHitDelayTicks":4,"burningChance":0,"burningDurationTicks":100},
             "sweep":{"originForward":0.4,"originDown":0.3,"rangeForFullVisual":6,"maxAngle":55,
               "angleSpan":110,"frames":6,"points":6,"radii":[1.6,2.7,3.8],"volume":1.1,"pitch":1.2},
             "strike":{"down":1.2,"up":1.8,"spacing":0.2,"volume":1,"pitch":1.35}}
            """;

    @Test(timeout = 35000) public void actualGuestMatchesLegacyHitLifecycleAndPackets() throws Exception {
        var path = System.getProperty("astralrecord.test.flameRushArtifact");
        var bundle = path == null ? ScriptBundle.readBundled() : ScriptBundle.read(Path.of(path));
        if (path != null) assertEquals(System.getProperty("astralrecord.test.flameRushFingerprint"), bundle.fingerprint());
        var entry = bundle.entries().stream().filter(item -> ID.equals(item.id())).findFirst().orElseThrow();
        var compiled = compile(new ScriptBundle(bundle.fingerprint(), List.of(entry)));
        for (var scenario : List.of("defaults", "resolved", "zeroDelay", "ownerChanged", "worldChanged", "targetMoved",
                "targetChangedInstance", "blocked", "cancelSecondDamage", "noTargets")) {
            var old = run(null, scenario);
            var next = run(compiled, scenario);
            assertEquals(scenario, old, next);
            var hits = next.frames().stream().flatMap(List::stream).filter(Hit.class::isInstance).toList();
            long burns = next.frames().stream().flatMap(List::stream).filter(Burn.class::isInstance).count();
            if (scenario.equals("blocked") || scenario.equals("noTargets")) assertEquals(0, hits.size());
            else if (List.of("ownerChanged", "worldChanged", "targetChangedInstance", "cancelSecondDamage").contains(scenario))
                assertEquals(1, hits.size());
            else assertEquals(2, hits.size());
            assertEquals(scenario.equals("resolved") || scenario.equals("zeroDelay") ? 1 : 0, burns);
            assertEquals(100f, next.health().get(1), 0.0001);
            assertEquals(Vec.ZERO, next.velocity());
            if (scenario.equals("defaults")) {
                assertEquals(66.4f, next.health().getFirst(), 0.0001);
                assertEquals(1, next.frames().getFirst().stream().filter(Hit.class::isInstance).count());
                long timedTicks = next.frames().subList(1, 7).stream().filter(frame ->
                        frame.stream().filter(ParticlePacket.class::isInstance).count() >= 18).count();
                assertEquals(6, timedTicks);
                assertEquals(1, next.frames().get(4).stream().filter(Hit.class::isInstance).count());
            }
            if (scenario.equals("zeroDelay"))
                assertEquals(2, next.frames().getFirst().stream().filter(Hit.class::isInstance).count());
        }
    }

    @Test(timeout = 35000) public void rejectsInvalidPlansAndFreezesRadii() throws Exception {
        var actual = compile(guest(DECLARATION));
        assertEquals(List.of(1.6, 2.7, 3.8), actual.sweep().radii());
        assertThrows(UnsupportedOperationException.class, () -> actual.sweep().radii().clear());
        List<String> malformed = List.of(DECLARATION.replace("flameRushTwoHitsOnInitialTargets", "reacquireBetweenHits"),
                DECLARATION.replace("\"frames\":6", "\"frames\":100"),
                DECLARATION.replace("\"secondHitDelayTicks\":4", "\"secondHitDelayTicks\":1.5"),
                DECLARATION.replace("\"spacing\":0.2", "\"spacing\":0"),
                DECLARATION.replace("[1.6,2.7,3.8]", "[1.6,2.7,3.8,4.0]"));
        for (var value : malformed) assertThrows(ExecutionException.class, () -> compile(guest(value)));
    }

    private static boolean legacyFlameRush(SkillEffects.Cast cast) {
        double range = cast.positive("range", 6);
        double angle = cast.positive("targetAngle", 60);
        var targets = cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), cast.forward(),
                range, angle, cast.positiveInt("maxTargets", 5));
        Vec origin = cast.eye().add(cast.forward().mul(0.4)).add(0, -0.3, 0);
        double visualScale = Math.min(range, 6) / 6;
        cast.sound(origin, "entity.player.attack.sweep", 1.1f, 1.2f);
        cast.repeat(6, frame -> {
            double start = 55 - frame * (110d / 6);
            double end = 55 - (frame + 1) * (110d / 6);
            for (double radius : new double[]{1.6, 2.7, 3.8}) {
                SkillVisuals.arc(cast.instance(), origin, cast.forward(), cast.right(), radius * visualScale,
                        start, end, 6, Particle.FLAME);
            }
        });
        double first = cast.ratioAt("damageRatios", 0, 0.78);
        targets.forEach(target -> cast.hit(target, MELEE, FIRE, first));
        int delay = cast.nonnegativeInt("secondHitDelayTicks", 4);
        cast.later(delay, () -> {
            double second = cast.ratioAt("damageRatios", 1, 0.9);
            double burning = cast.nonnegative("burningChance", 0);
            for (var target : targets) {
                if (!cast.targeting().canHit(cast.instance(), target)) continue;
                Vec impact = SkillTargeting.center(target);
                SkillVisuals.line(cast.instance(), impact.add(0, -1.2, 0), impact.add(0, 1.8, 0), 0.2, Particle.FLAME);
                cast.sound(impact, "entity.player.attack.strong", 1f, 1.35f);
                if (cast.hit(target, MELEE, FIRE, second) && burning > 0) {
                    cast.condition(target, SkillConditions.Type.BURNING, burning,
                            cast.positiveInt("burningDurationTicks", 100), 0, MELEE);
                }
            }
        });
        return true;
    }

    private record Hit(float damage) {}
    private record Burn(SkillConditions.Type condition) {}
    private record Sound(String key, float volume, float pitch) {}
    private record Observation(List<Float> health, Vec velocity, List<List<Object>> frames) {}

    private static Observation run(FlameRushProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var elsewhere = manager.createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        elsewhere.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        elsewhere.enableAutoChunkLoad(false);
        var wire = new ArrayList<Object>();
        var player = join(world, ORIGIN, 1, null);
        var viewer = join(world, ORIGIN.add(2, 0, 0), 2, wire);
        try {
            var near = mob(world, ORIGIN.add(0, 0, 3));
            var capped = mob(world, ORIGIN.add(0, 0, 5));
            var excluded = mob(world, ORIGIN.add(0, 0, 2));
            var behind = mob(world, ORIGIN.add(0, 0, -2));
            if (scenario.equals("blocked")) {
                world.setBlock(8, 64, 10, Block.STONE);
                world.setBlock(8, 65, 10, Block.STONE);
            }
            var active = new AtomicBoolean(true);
            var reduced = new AtomicBoolean(false);
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player source, LivingEntity target, float applied, double finalDamage,
                                          boolean critical, boolean defeated) {
                    assertSame(near, target);
                    wire.add(new Hit(applied));
                }
                @Override public void conditionApplied(Player source, LivingEntity target, SkillConditions.Type condition) {
                    assertSame(near, target);
                    wire.add(new Burn(condition));
                }
                @Override public Map<String, Double> targetStats(LivingEntity target) {
                    return reduced.get() ? Map.of("DAMAGE_REDUCTION_RATE", 100d) : Map.of();
                }
            };
            String params = switch (scenario) {
                case "resolved" -> """
                        {"maxTargets":1,"range":4,"targetAngle":34,"damageRatios":[0.5,1.1],
                         "secondHitDelayTicks":2,"burningChance":100,"burningDurationTicks":20}
                        """;
                case "zeroDelay" -> "{\"maxTargets\":1,\"secondHitDelayTicks\":0,\"burningChance\":100}";
                case "noTargets" -> "{\"maxTargets\":1,\"range\":1}";
                default -> "{\"maxTargets\":1,\"damageRatios\":[0,\"not-numeric\"]}";
            };
            var cast = new SkillEffects.Cast(player, world, ORIGIN.asVec(), ORIGIN.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), JsonParser.parseString(params).getAsJsonObject(), STATS,
                    ignored -> {}, ignored -> {}, active::get, ignored -> Map.of(),
                    new SkillTargeting(target -> target != excluded && target != behind), Set.of(), resources, 1,
                    new MagicMigrationEffects(), "", () -> true);
            wire.clear();
            assertEquals(SkillEffects.Execution.ACCEPTED, program == null
                    ? SkillEffects.Execution.of(cast.present() && legacyFlameRush(cast))
                    : CompiledFlameRushEffect.execute(cast, program));
            var frames = new ArrayList<List<Object>>();
            frames.add(List.copyOf(wire));
            wire.clear();
            switch (scenario) {
                case "ownerChanged" -> active.set(false);
                case "worldChanged" -> player.setInstance(elsewhere, ORIGIN).get(5, TimeUnit.SECONDS);
                case "targetChangedInstance" -> near.setInstance(elsewhere, ORIGIN).get(5, TimeUnit.SECONDS);
                case "targetMoved" -> near.teleport(ORIGIN.add(5, 0, 0)).get(5, TimeUnit.SECONDS);
                case "cancelSecondDamage" -> reduced.set(true);
                default -> {}
            }
            for (int tick = 1; tick <= 8; tick++) {
                world.scheduler().processTick();
                frames.add(List.copyOf(wire));
                wire.clear();
            }
            return new Observation(List.of(near.getHealth(), capped.getHealth(), excluded.getHealth(), behind.getHealth()),
                    player.getVelocity(), frames);
        } finally {
            player.remove();
            viewer.remove();
            manager.unregisterInstance(world);
            manager.unregisterInstance(elsewhere);
        }
    }

    private static LivingEntity mob(InstanceContainer world, Pos at) throws Exception {
        var mob = new LivingEntity(EntityType.ZOMBIE);
        mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        mob.setHealth(100);
        mob.setInstance(world, at).get(5, TimeUnit.SECONDS);
        return mob;
    }

    private static Player join(InstanceContainer world, Pos at, long id, List<Object> wire) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (wire == null) return;
                if (packet instanceof ParticlePacket particle) wire.add(particle);
                if (packet instanceof SoundEffectPacket sound)
                    wire.add(new Sound(sound.soundEvent().key().asString(), sound.volume(), sound.pitch()));
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(new UUID(0, id), "Flame" + id));
        connection.setPlayer(player);
        player.setInstance(world, at).get(5, TimeUnit.SECONDS);
        return player;
    }

    private static FlameRushProgram compile(ScriptBundle bundle) throws Exception {
        try (var engine = Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
             var worker = Executors.newSingleThreadExecutor()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            return worker.submit(() -> new SwordsmanFlameRushPilot(engine, limits, ignored -> {}).load(bundle))
                    .get(15, TimeUnit.SECONDS);
        }
    }

    private static ScriptBundle guest(String json) {
        return new ScriptBundle("fixture", List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, ID,
                "a".repeat(64), "({id:'" + ID + "',compileFlameRush(){return " + json + ";}})")));
    }
}
