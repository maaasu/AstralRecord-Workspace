package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.scripting.FrostBlizzardProgram;
import dev.astralrecord.dev2.feature.scripting.MageFrostBlizzardPilot;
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
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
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

public class CompiledFrostBlizzardParityTest {
    private static final String JSON = """
            {"version":1,"operation":"advancingIceVortex",
             "parameters":{"damage":"damageRatio","radius":"radius","height":"height","speed":"movementSpeed",
               "orbit":"orbitVelocity","inward":"inwardVelocity","vertical":"verticalVelocity","limit":"maxTargets",
               "damageInterval":"damageIntervalTicks","duration":"durationTicks"},
             "pattern":{"startDistance":2,"clearance":0.55,"minSpawnDistance":0.3,"displays":7,
               "spiralEvery":2,"motionEvery":4,"floorOffset":-0.85,"ringPoints":16},
             "sound":{"volume":0.8,"pitch":0.65}}
            """;

    @Test public void strictRecipeAcceptsMasterZeroVelocityComponentsAndDefaultRadius() throws Exception {
        for (String bad : List.of(JSON.replace("advancingIceVortex", "frozen"), JSON.replace("inwardVelocity", "other"),
                JSON.replace("\"motionEvery\":4", "\"motionEvery\":0"),
                JSON.replace("\"version\":1", "\"version\":1,\"version\":1"), JSON + "{}"))
            assertThrows(IOException.class, () -> FrostBlizzardProgram.parse(bad));
        var program = FrostBlizzardProgram.parse(JSON);
        var plan = program.resolve(JsonParser.parseString("""
                {"radius":4.5,"damageRatio":0.2,"maxTargets":2,"inwardVelocity":0,"verticalVelocity":0,
                 "height":2,"movementSpeed":0.25,"durationTicks":12,"damageIntervalTicks":3}
                """).getAsJsonObject());
        assertEquals(new FrostBlizzardProgram.Plan(.2, 4.5, 2, .25, .16, 0, 0, 2, 3, 12,
                new FrostBlizzardProgram.Pattern(2, .55, .3, 7, 2, 4, -.85, 16),
                new FrostBlizzardProgram.Sound(.8f, .65f)), plan);
        assertEquals(5.25, program.resolve(new JsonObject()).radius(), .001);
    }

    @Test(timeout = 30_000) public void realGuestMatchesCenterDamageScheduleAndSevenDisplaysCleanup() throws Exception {
        var program = loadProgram();
        for (String scenario : List.of("open", "spawnWall", "advanceWall", "cancel")) {
            var actual = run(program, scenario);
            assertEquals(scenario, run(null, scenario), actual);
            assertTrue(scenario, actual.accepted());
            assertFalse(scenario, actual.frozen());
            assertEquals(7, actual.frames().getFirst().displays().size());
            assertTrue(scenario, actual.frames().getLast().displays().isEmpty());
            assertEquals(new Sound("minecraft:block.glass.break", .8f, .65f), actual.frames().getFirst().events().getFirst());
            var hits = actual.frames().stream().flatMap(frame -> frame.events().stream()).filter("hit"::equals).count();
            assertEquals(scenario, switch (scenario) { case "open" -> 4; case "cancel" -> 1; default -> 0; }, hits);
            if (scenario.equals("open")) assertTrue(actual.health() < 100f);
            if (scenario.equals("cancel")) assertTrue(actual.frames().subList(3, 16).stream()
                    .allMatch(frame -> frame.displays().isEmpty()));
        }
    }

    private record Sound(String id, float volume, float pitch) {}
    private record Frame(List<Vec> displays, List<Object> events) {}
    private record Observation(boolean accepted, float health, Vec velocity, boolean frozen, List<Frame> frames) {}

    private static Observation run(FrostBlizzardProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var targetPos = origin.add(0, 0, 4);
        var packets = new ArrayList<Object>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var source = player(origin, packets);
        var target = mob(source, targetPos);
        var active = new AtomicBoolean(true);
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            target.setInstance(world, targetPos).get(5, TimeUnit.SECONDS);
            if (scenario.endsWith("Wall")) {
                int z = scenario.equals("spawnWall") ? 9 : 11;
                for (int y = 64; y <= 66; y++) world.setBlock(8, y, z, Block.STONE);
            }
            var params = JsonParser.parseString("""
                    {"damageRatio":0.1,"durationTicks":12,"damageIntervalTicks":3,"movementSpeed":0.25}
                    """).getAsJsonObject();
            var resources = new SkillEffects.Resources() {
                @Override public void hit(Player player, LivingEntity victim, float applied, double damage,
                                          boolean critical, boolean defeated) {
                    if (applied > 0) packets.add("hit");
                }
            };
            var cast = new SkillEffects.Cast(source, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params,
                    Map.of("ATTACK", 100d, "INTELLIGENCE", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d),
                    ignored -> {}, ignored -> {}, active::get, ignored -> Map.of(),
                    new SkillTargeting(victim -> victim == target), Set.of(), resources,
                    1, new MagicMigrationEffects(), "", () -> true);
            packets.clear();
            boolean result = program == null ? LegacyFrostBlizzard.cast(cast) : CompiledFrostBlizzardEffect.execute(cast, program).accepted();
            var frames = new ArrayList<Frame>();
            for (int i = 0; i < 16; i++) {
                var displays = world.getEntities().stream().filter(e -> e.getEntityType() == EntityType.BLOCK_DISPLAY)
                        .map(e -> e.getPosition().asVec()).sorted(Comparator.comparingDouble(Vec::x)
                                .thenComparingDouble(Vec::y).thenComparingDouble(Vec::z)).toList();
                frames.add(new Frame(displays, List.copyOf(packets)));
                packets.clear();
                if (i == 1 && scenario.equals("cancel")) active.set(false);
                world.scheduler().processTick();
            }
            return new Observation(result, target.currentHealth(), target.getVelocity(),
                    SkillConditions.has(target, SkillConditions.Type.FROZEN), frames);
        } finally {
            target.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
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
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "BlizzTester"));
        source.setRespawnPoint(origin);
        connection.setPlayer(source);
        return source;
    }

    private static FrostBlizzardProgram loadProgram() throws Exception {
        var artifact = System.getProperty("astralrecord.frostBlizzardGuest");
        var base64 = System.getProperty("astralrecord.frostBlizzardGuestBase64");
        var source = artifact != null ? Files.readString(Path.of(artifact))
                : base64 != null ? new String(java.util.Base64.getDecoder().decode(base64), StandardCharsets.UTF_8)
                : ScriptBundle.readBundled().entries().stream()
                        .filter(entry -> FrostBlizzardProgram.ID.equals(entry.id()))
                        .findFirst().orElseThrow().source();
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("frost-blizzard-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, FrostBlizzardProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new MageFrostBlizzardPilot(engine, limits, ignored -> {}).load(bundle);
        }
    }
    private static final class LegacyFrostBlizzard {
        private static final double SPAWN_DISTANCE = 2;
        private static final double CLEARANCE = 0.55;
        private static final int DISPLAY_COUNT = 7;
        private final SkillEffects.Cast cast;
        private final List<Entity> displays = new ArrayList<>(DISPLAY_COUNT);
        private final double ratio;
        private final double radius;
        private final double height;
        private final double speed;
        private final double orbit;
        private final double inward;
        private final double vertical;
        private final int maxTargets;
        private final int damageInterval;
        private Vec center;
        private boolean stopped;

        private LegacyFrostBlizzard(SkillEffects.Cast cast) {
            this.cast = cast;
            ratio = cast.positive("damageRatio", 0.24);
            radius = cast.positive("radius", 5.25);
            height = cast.positive("height", 2.5);
            speed = cast.positive("movementSpeed", 0.18);
            orbit = cast.positive("orbitVelocity", 0.16);
            inward = cast.nonnegative("inwardVelocity", 0.08);
            vertical = cast.nonnegative("verticalVelocity", 0.04);
            maxTargets = cast.positiveInt("maxTargets", 8);
            damageInterval = cast.positiveInt("damageIntervalTicks", 10);
            var wall = SkillTargeting.blockHit(cast.instance(), cast.eye(), cast.forward().mul(SPAWN_DISTANCE + CLEARANCE));
            double distance = wall == null ? SPAWN_DISTANCE : Math.max(0.30, cast.eye().distance(wall.position()) - CLEARANCE);
            center = cast.eye().add(cast.forward().mul(distance));
            stopped = wall != null;
        }

        static boolean cast(SkillEffects.Cast cast) {
            var blizzard = new LegacyFrostBlizzard(cast);
            try {
                blizzard.spawnDisplays();
                cast.sound(blizzard.center, "block.glass.break", 0.8f, 0.65f);
                int duration = cast.positiveInt("durationTicks", 200);
                cast.repeat(duration, 1, blizzard::advance, blizzard::destroy);
            } catch (RuntimeException | Error failure) {
                blizzard.destroy();
                throw failure;
            }
            return true;
        }

        private void advance(int tick) {
            if (!stopped) {
                var wall = SkillTargeting.blockHit(cast.instance(), center, cast.forward().mul(speed + CLEARANCE));
                double step = wall == null ? speed : Math.clamp(center.distance(wall.position()) - CLEARANCE, 0, speed);
                center = center.add(cast.forward().mul(step));
                stopped = wall != null;
            }
            updateDisplays(tick);
            if ((tick & 1) == 0) drawSpiral(tick);
            if (tick % 4 == 0) SkillVisuals.ring(cast.instance(), center.add(0, -0.85, 0), radius, 16, Particle.SNOWFLAKE);

            boolean damageTick = tick % damageInterval == 0;
            if (!damageTick && tick % 4 != 0) return;
            for (var target : cast.targeting().radius(cast.instance(), center, radius, height, maxTargets, true)) {
                SkillMovement.applyMobVelocity(cast, target, vortex(target.getPosition().asVec()));
                if (damageTick) cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.ICE, ratio);
            }
        }

        private Vec vortex(Vec point) {
            Vec outward = point.sub(center).withY(0);
            if (outward.lengthSquared() <= 1.0e-8) outward = cast.forward().withY(0);
            if (outward.lengthSquared() <= 1.0e-8) outward = new Vec(0, 0, 1);
            outward = outward.normalize();
            Vec tangent = new Vec(-outward.z(), 0, outward.x());
            return tangent.mul(orbit).sub(outward.mul(inward)).withY(vertical);
        }

        private void drawSpiral(int tick) {
            for (int index = 0; index <= 16; index++) {
                double fraction = index / 16.0;
                double angle = tick * 0.30 + fraction * 35 * Math.PI * 0.24;
                double radius = 0.30 + fraction * 1.25;
                SkillVisuals.point(cast.instance(), center.add(Math.cos(angle) * radius, -0.85 + fraction * 2.35,
                        Math.sin(angle) * radius), Particle.SNOWFLAKE);
            }
        }

        private void spawnDisplays() {
            if (!cast.instance().isChunkLoaded(center)) return;
            for (int index = 0; index < DISPLAY_COUNT; index++) {
                var entity = new Entity(EntityType.BLOCK_DISPLAY);
                entity.setNoGravity(true);
                entity.setHasPhysics(false);
                var display = (BlockDisplayMeta) entity.getEntityMeta();
                display.setBlockState(Block.PACKED_ICE);
                display.setPosRotInterpolationDuration(1);
                display.setTransformationInterpolationDuration(2);
                double fraction = (index + 0.5) / DISPLAY_COUNT;
                double scale = 0.18 + fraction * 0.12;
                display.setScale(new Vec(scale));
                display.setTranslation(new Vec(-scale / 2));
                displays.add(entity);
                entity.setInstance(cast.instance(), center.asPos());
            }
            updateDisplays(0);
        }

        private void updateDisplays(int tick) {
            for (int index = 0; index < displays.size(); index++) {
                var entity = displays.get(index);
                if (entity.isRemoved() || entity.getInstance() == null) continue;
                double fraction = (index + 0.5) / DISPLAY_COUNT;
                double angle = tick * 0.32 + index * Math.PI * 0.72;
                double radius = 0.24 + fraction * 1.05;
                Vec position = center.add(Math.cos(angle) * radius, -0.75 + fraction * 2.10, Math.sin(angle) * radius);
                if (!cast.instance().isChunkLoaded(position)) continue;
                ((BlockDisplayMeta) entity.getEntityMeta()).setLeftRotation(new float[]{
                        0, (float) Math.sin(angle / 2), 0, (float) Math.cos(angle / 2)});
                entity.teleport(position.asPos());
            }
        }

        private void destroy() {
            for (var display : displays) display.remove();
            displays.clear();
        }
    }
}
