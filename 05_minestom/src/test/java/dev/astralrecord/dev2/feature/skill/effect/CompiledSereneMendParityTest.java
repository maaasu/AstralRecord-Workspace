package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.feature.scripting.SereneMendProgram;
import dev.astralrecord.dev2.feature.scripting.SwordmasterSereneMendPilot;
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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public class CompiledSereneMendParityTest {
    private static final String JSON = """
            {"version":1,"operation":"healAndPrepareRiposte",
             "recovery":{"health":"healHpRatio","bonusHealth":"riposteHealHpRatio","energy":"energyRecovery","gain":"riposteGain"},
             "rings":{"centerHeight":0.3,"frames":4,"interval":3,"heightStep":0.35,"baseRadius":1.2,"radiusStep":0.18,"points":28},
             "sound":{"volume":1,"reinforcedPitch":1.5,"normalPitch":0.9}}
            """;

    @Test public void validatesRecipeAndResolvesTheMasterWithoutChangingFallback() throws Exception {
        for (String invalid : List.of(JSON.replace("healAndPrepareRiposte", "anything"),
                JSON.replace("\"version\":1", "\"version\":1,\"version\":1"),
                JSON.replace("riposteHealHpRatio", "other"), JSON.replace("\"radiusStep\":0.18", "\"radiusStep\":1.2"),
                JSON + "{}")) assertThrows(IOException.class, () -> SereneMendProgram.parse(invalid));
        var program = SereneMendProgram.parse(JSON);
        var p = JsonParser.parseString("""
                {"healHpRatio":0.2,"riposteHealHpRatio":0.15,"energyRecovery":19,"riposteGain":0}
                """).getAsJsonObject();
        var plan = program.resolve(p);
        assertEquals(.20, plan.health(), .001);
        assertEquals(.15, plan.bonusHealth(), .001);
        assertEquals(19, plan.energy(), .001);
        assertTrue("legacy positive() fallback does not interpret zero as disabling gain", plan.gain());
        assertEquals(.12, program.resolve(new JsonObject()).health(), .001);
    }

    @Test(timeout = 30_000) public void sameHealingEnergyAndCueOrderingAcrossExistingReserveStates() throws Exception {
        var program = loadProgram();
        for (String scenario : List.of("withoutPassive", "free", "full", "blocked", "empowered", "empoweredBlocked", "cancelled")) {
            var observed = run(program, scenario);
            assertEquals(scenario, run(null, scenario), observed);
            boolean empowered = scenario.startsWith("empowered");
            boolean gained = !empowered && !scenario.equals("withoutPassive") && !scenario.equals("cancelled");
            float hp = switch (scenario) {
                case "full" -> 100;
                case "blocked", "empoweredBlocked", "cancelled" -> 40;
                case "empowered" -> 75;
                default -> 60;
            };
            assertEquals(scenario, hp, observed.hp(), .01f);
            assertEquals(scenario, empowered ? List.of(19d) : List.of(), observed.energy());
            assertEquals(scenario, gained ? 1 : 0, observed.gained());
            if (scenario.equals("cancelled")) {
                assertFalse(observed.accepted());
                assertTrue(observed.frames().stream().allMatch(List::isEmpty));
            } else {
                assertTrue(observed.accepted());
                assertEquals(new Sound("minecraft:block.amethyst_block.resonate", 1f, gained ? 1.5f : .9f),
                        observed.frames().getFirst().getLast());
                assertEquals(gained ? 28 : 0, observed.frames().stream().flatMap(List::stream)
                        .filter(p -> p instanceof ParticlePacket packet && packet.particle().equals(Particle.END_ROD)).count());
                assertEquals(hp > 40 && !scenario.equals("full") ? List.of(hp - 40) : List.of(), observed.receipts());
            }
        }
    }

    private record Sound(String id, float volume, float pitch) {}
    private record Observation(boolean accepted, float hp, int gained, List<Float> receipts, List<Double> energy,
                               List<List<Object>> frames) {}

    private static Observation run(SereneMendProgram program, String scenario) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var packets = new ArrayList<Object>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var source = player(origin, packets);
        var gain = new AtomicInteger();
        var receipts = new ArrayList<Float>();
        var energy = new ArrayList<Double>();
        var active = new AtomicBoolean(!scenario.equals("cancelled"));
        boolean empowered = scenario.startsWith("empowered");
        java.util.function.BooleanSupplier gainOne = () -> {
            assertFalse("empowered casts never request a new charge", empowered);
            if (scenario.equals("withoutPassive")) return false;
            gain.incrementAndGet();
            return true;
        };
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            source.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
            source.setHealth(scenario.equals("full") ? 100 : 40);
            if (scenario.toLowerCase(java.util.Locale.ROOT).endsWith("blocked"))
                source.setTag(SkillEffects.HEALING_BLOCKED, true);
            var params = JsonParser.parseString("""
                    {"healHpRatio":0.2,"riposteHealHpRatio":0.15,"energyRecovery":19}
                    """).getAsJsonObject();
            var resources = new SkillEffects.Resources() {
                @Override public double recover(Player player, Resource resource, double amount) {
                    assertSame(source, player);
                    assertEquals(Resource.ENERGY, resource);
                    energy.add(amount);
                    return amount;
                }
                @Override public void healed(Player healer, Player target, float amount) {
                    assertSame(source, healer);
                    assertSame(source, target);
                    receipts.add(amount);
                }
            };
            var cast = new SkillEffects.Cast(source, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params, Map.of(), ignored -> {}, ignored -> {},
                    active::get, ignored -> Map.of(), new SkillTargeting(victim -> false),
                    Set.of(), resources, 1, new MagicMigrationEffects(), "SWORD", () -> true);
            packets.clear();
            var result = program == null ? oldSereneMend(cast, empowered, gainOne)
                    : CompiledSereneMendEffect.execute(cast, program, empowered, gainOne);
            var frames = new ArrayList<List<Object>>();
            for (int frame = 0; frame < 14; frame++) {
                frames.add(List.copyOf(packets));
                packets.clear();
                world.scheduler().processTick();
            }
            return new Observation(result.accepted(), source.getHealth(), gain.get(), receipts, energy, frames);
        } finally {
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    /** 変更前の演出、回復、ENG処理を比較。剣気の入力と付与はテストの境界のみで表現。 */
    private static SkillEffects.Execution oldSereneMend(SkillEffects.Cast cast, boolean empowered,
                                                         java.util.function.BooleanSupplier gainOne) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var player = cast.player();
        double maximum = player.getAttributeValue(Attribute.MAX_HEALTH);
        double ratio = cast.positive("healHpRatio", .12) + (empowered ? cast.positive("riposteHealHpRatio", .1) : 0);
        if (!SkillConditions.healingBlocked(player)) MagicSkillEffects.applyHealing(cast, player, Math.min(maximum,
                player.getHealth() + maximum * ratio * cast.hpRecoveryMultiplier()));
        if (empowered) cast.recoverEnergy(player, cast.positive("energyRecovery", 15));
        boolean gained = !empowered && cast.positive("riposteGain", 1) > 0 && gainOne.getAsBoolean();
        Vec center = cast.feet().add(0, .3, 0);
        for (int i = 0; i < 4; i++) {
            int frame = i;
            cast.later(i * 3, () -> SkillVisuals.ring(cast.instance(), center.add(0, frame * .35, 0),
                    1.2 - frame * .18, 28, gained && frame == 3 ? Particle.END_ROD : Particle.HAPPY_VILLAGER));
        }
        cast.sound(center, "block.amethyst_block.resonate", 1, gained ? 1.5f : .9f);
        return SkillEffects.Execution.ACCEPTED;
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
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "MendTester"));
        source.setRespawnPoint(origin);
        connection.setPlayer(source);
        return source;
    }

    private static SereneMendProgram loadProgram() throws Exception {
        var guest = System.getProperty("astralrecord.sereneMendGuest");
        if (guest == null) return SereneMendProgram.parse(JSON);
        var source = Files.readString(Path.of(guest));
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("serene-mend-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, SereneMendProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new SwordmasterSereneMendPilot(engine, limits, ignored -> {}).load(bundle);
        }
    }
}
