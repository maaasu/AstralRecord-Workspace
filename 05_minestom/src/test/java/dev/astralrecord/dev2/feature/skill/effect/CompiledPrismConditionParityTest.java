package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.scripting.PrismConditionProgram;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.WizardPrismConditionPilot;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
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

public class CompiledPrismConditionParityTest {
    private static final Vec IMPACT = new Vec(8, 64, 8);
    private static final String JSON = """
            {"version":1,"trigger":"conditionApplied","targetPolicy":"firstEffectiveByUuid",
             "radiusParameter":"radius","durationParameter":"durationTicks","recoveryParameter":"manaRecoveryRatio",
             "centerY":0.08,"height":2,"ringEvery":4,"ringPoints":22,"sparkleY":1,
             "openVolume":0.45,"openPitch":1.3,"recoverVolume":0.5,"recoverPitch":1.55}
            """;

    @Test(timeout = 30000) public void realGuestAndLegacyAgreeOnGrowthUuidPriorityEffectiveRecoveryAndIndependentCircles()
            throws Exception {
        var program = loadProgram();
        var master = program.resolve(resolved(3).params());
        assertEquals(180, master.duration());
        assertEquals(3d, master.radius(), 1e-6);
        assertEquals(.03d, master.recoveryRatio(), 1e-6);
        for (String scenario : List.of("priority", "next", "late", "expires", "ownerLost")) {
            var actual = run(program, scenario);
            assertEquals(scenario, run(null, scenario), actual);
            assertEquals(2, actual.counts().getFirst().intValue());
            assertEquals(0, actual.counts().getLast().intValue());
            if (scenario.equals("priority")) assertEquals(List.of(new Recovery(1, 1, 4.5), new Recovery(1, 1, 4.5)), actual.recovery());
            if (scenario.equals("next")) assertEquals(List.of(new Recovery(2, 1, 3), new Recovery(2, 1, 3)), actual.recovery());
            if (scenario.equals("late")) assertEquals(List.of(new Recovery(1, 15, 4.5), new Recovery(1, 15, 4.5)), actual.recovery());
            if (scenario.equals("expires")) {
                assertTrue(actual.recovery().isEmpty());
                assertEquals(2, actual.counts().get(179).intValue());
                assertEquals(0, actual.counts().get(180).intValue());
            }
            if (scenario.equals("ownerLost")) {
                assertTrue(actual.recovery().isEmpty());
                assertEquals(0, actual.counts().get(4).intValue());
            }
        }
    }

    private record Recovery(int recipient, int tick, double amount) {}
    private record Sound(String id, float volume, float pitch) {}
    private record Result(List<Integer> counts, List<Boolean> affects, List<Recovery> recovery, List<Object> wire) {}

    private static Result run(PrismConditionProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var wire = new ArrayList<Object>();
        var owner = player(world, new Pos(12, 64, 8), null, 9);
        var far = player(world, new Pos(10.5, 64, 8), null, 1);
        var near = player(world, new Pos(8.3, 64, 8), wire, 2);
        var high = player(world, new Pos(8, 66.2, 8), null, 3);
        var noStats = player(world, new Pos(8, 64, 8), null, 0);
        var players = List.of(owner, far, near, high, noStats);
        var pools = new HashMap<Player, SkillCasting>();
        var recovery = new ArrayList<Recovery>();
        var clock = new AtomicInteger();
        var active = new AtomicBoolean(true);
        try {
            for (Player player : players) {
                var cast = new SkillCasting();
                cast.tick(player, Map.of("MAX_MANA", player == far ? 150d : 100d), null);
                pools.put(player, cast);
            }
            assertTrue(pools.get(high).consume(Map.of(Resource.MANA, 30d)));
            assertTrue(pools.get(noStats).consume(Map.of(Resource.MANA, 30d)));
            if (scenario.equals("priority")) assertTrue(pools.get(far).consume(Map.of(Resource.MANA, 30d)));
            if (scenario.equals("priority") || scenario.equals("next"))
                assertTrue(pools.get(near).consume(Map.of(Resource.MANA, 30d)));
            var resources = new SkillEffects.Resources() {
                @Override public double recover(Player player, Resource type, double amount) {
                    assertEquals(Resource.MANA, type);
                    double effective = pools.get(player).recover(type, amount);
                    if (effective > 0) recovery.add(new Recovery((int) player.getUuid().getLeastSignificantBits(), clock.get(), effective));
                    return effective;
                }
            };
            var learned = resolved(3);
            var cast = new SkillEffects.Cast(owner, world, owner.getPosition().asVec(), owner.getPosition().asVec(),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), learned.params(), Map.of("MAX_MANA", 100d),
                    ignored -> {}, ignored -> {}, active::get,
                    player -> player == noStats ? null : Map.of("MAX_MANA", player == far ? 150d : 100d),
                    new SkillTargeting(ignored -> true), Set.of(), resources, 1, new MagicMigrationEffects(), "", () -> true);
            var circles = new MagicCircles();
            wire.clear();
            for (int i = 0; i < 2; i++) {
                if (program == null) legacy(cast, circles, IMPACT.add(0, .08, 0), learned);
                else CompiledPrismConditionEffect.open(cast, circles, IMPACT, program.resolve(learned.params()));
            }
            var counts = new ArrayList<Integer>();
            counts.add(circles.count(cast));
            var affects = players.stream().map(p -> circles.affects(cast, p)).toList();
            assertEquals(List.of(false, true, true, false, false), affects);
            for (int tick = 1; tick <= 182; tick++) {
                clock.set(tick);
                if (scenario.equals("late") && tick == 15) assertTrue(pools.get(far).consume(Map.of(Resource.MANA, 30d)));
                if (scenario.equals("ownerLost") && tick == 4) active.set(false);
                if (scenario.equals("ownerLost") && tick == 6) active.set(true);
                world.scheduler().processTick();
                counts.add(circles.count(cast));
            }
            return new Result(List.copyOf(counts), affects, List.copyOf(recovery), List.copyOf(wire));
        } finally {
            players.forEach(Player::remove);
            manager.unregisterInstance(world);
        }
    }

    private static SkillDefinition.Resolved resolved(int level) {
        var definition = new SkillDefinition(JsonParser.parseString("""
                {"id":"wizard_prism_condition","implementationId":"wizard_prism_condition","maxLevel":3,
                 "levels":[{"level":2,"paramDeltas":{"radius":1,"durationTicks":60}},
                           {"level":3,"paramDeltas":{"radius":1,"durationTicks":60}}],
                 "params":{"radius":1,"durationTicks":60,"manaRecoveryRatio":0.03}}
                """).getAsJsonObject());
        return definition.resolve(new CharacterState.Skill(definition.id(), level), ignored -> null);
    }

    private static Player player(InstanceContainer world, Pos at, List<Object> wire, int slot) throws Exception {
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
        var result = new Player(connection, new GameProfile(new UUID(0, slot), "PrismPlayer" + slot));
        result.setRespawnPoint(at);
        connection.setPlayer(result);
        result.setInstance(world, at).get(5, TimeUnit.SECONDS);
        result.setHealth(20);
        return result;
    }

    private static PrismConditionProgram loadProgram() throws Exception {
        var artifact = System.getProperty("astralrecord.prismConditionGuest");
        var base64 = System.getProperty("astralrecord.prismConditionGuestBase64");
        var source = artifact != null ? Files.readString(Path.of(artifact))
                : base64 != null ? new String(java.util.Base64.getDecoder().decode(base64), StandardCharsets.UTF_8)
                : ScriptBundle.readBundled().entries().stream()
                        .filter(entry -> PrismConditionProgram.ID.equals(entry.id()))
                        .findFirst().orElseThrow().source();
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("prism-condition-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, PrismConditionProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new WizardPrismConditionPilot(engine, limits, ignored -> {}).load(bundle);
        }
    }

    // 製品側の旧分岐は削除。旧配置、フレーム順、効果を比較専用に保持する。
    private static void legacy(SkillEffects.Cast cast, MagicCircles circles, Vec center, SkillDefinition.Resolved spell) {
        double radius = value(spell, "radius", 1);
        double ratio = value(spell, "manaRecoveryRatio", 0.03);
        int duration = (int) value(spell, "durationTicks", 60);
        Predicate<Player> inside = player -> {
            if (!player.isOnline() || player.isDead() || player.getInstance() != cast.instance()) return false;
            Vec offset = player.getPosition().asVec().sub(center);
            return Math.abs(offset.y()) <= 2 && offset.withY(0).lengthSquared() <= radius * radius;
        };
        var circle = circles.open(cast, null, player -> inside.test(player) && ArchmageFieldEffects.stats(cast, player) != null, null);
        cast.sound(center, "block.enchantment_table.use", 0.45f, 1.3f);
        circle.repeat(duration, 1, age -> {
            if (age % 4 == 0) SkillVisuals.ring(cast.instance(), center, radius, 22, Particle.ENCHANT);
            for (var player : cast.instance().getPlayers().stream().filter(inside)
                    .sorted(Comparator.comparing(candidate -> candidate.getUuid().toString())).toList()) {
                var current = ArchmageFieldEffects.stats(cast, player);
                if (current == null) continue;
                double amount = SkillDamage.value(current, "MAX_MANA", 0) * ratio;
                if (cast.recoverMana(player, amount) > 0) {
                    SkillVisuals.point(cast.instance(), player.getPosition().asVec().add(0, 1, 0), Particle.END_ROD);
                    cast.sound(player.getPosition().asVec(), "block.amethyst_block.chime", 0.5f, 1.55f);
                    return false;
                }
            }
            return true;
        });
    }

    private static double value(SkillDefinition.Resolved definition, String key, double fallback) {
        var parameter = definition.params().get(key);
        if (parameter == null || !parameter.isJsonPrimitive() || !parameter.getAsJsonPrimitive().isNumber()) return fallback;
        double found = parameter.getAsDouble();
        return Double.isFinite(found) && found > 0 ? found : fallback;
    }


}
