package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.scripting.AirShiftProgram;
import dev.astralrecord.dev2.feature.scripting.ArcherAirShiftPilot;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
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
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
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
import org.junit.Test;

public class CompiledAirShiftParityTest {
    private static final Pos ORIGIN = new Pos(8.5, 64.5, 8.5, 0, -35);
    private static final Map<String, Double> STATS = Map.of("MAX_ENERGY", 100d);
    private static final Vec DIAGONAL = new Vec(1, 20, 1);
    private static final String JSON = """
            {"version":1,"direction":"inputOrBackwards","reuse":"untilLanding",
            "horizontalParameter":"horizontalStrength","verticalParameter":"verticalStrength",
            "soundParameter":"triggerSound","volumeParameter":"triggerSoundVolume","pitchParameter":"triggerSoundPitch",
            "firstSound":"entity.wind_charge.wind_burst","firstVolume":0.85,"firstPitch":1.15,
            "deniedSound":"block.note_block.bass","deniedVolume":0.5,"deniedPitch":0.7,"lineSpacing":0.28}
            """;

    @Test(timeout = 30000) public void realGuestMatchesVelocityEngOncePerLandingAndFallbackDirection() throws Exception {
        var compiled = loadProgram();
        var actual = run(compiled);
        assertEquals(run(null), actual);
        assertEquals(List.of(false, false, false, true, true, true, false, true, false, true),
                actual.stream().map(Frame::handled).toList());
        assertEquals(List.of(0d,0d,0d,0d,15d,15d,15d,0d,0d,0d), actual.stream().map(Frame::energy).toList());
        assertEquals(List.of(0,0,0,1,2,2,2,3,3,4), actual.stream().map(Frame::spends).toList());
        assertEquals(List.of(0,0,0,0,1,1,1,2,2,3), actual.stream().map(Frame::dodges).toList());
        assertEquals(-29d, actual.get(4).velocity().z(), 1e-9); // カメラ俯仰を無視した後方。
        assertEquals(5d, actual.get(4).velocity().y(), 1e-9);
        assertEquals(new Vec(29 / Math.sqrt(2), 5, 29 / Math.sqrt(2)).x(), actual.get(7).velocity().x(), 1e-9);
        assertEquals(ORIGIN, actual.get(7).position()); // 速度のみを設定し、壁越しに座標転送しない。
    }

    @Test(timeout = 30000) public void approvedPlanReadsRealMasterSoundAndRejectsUnsafeOverrideValues() throws Exception {
        var program = loadProgram();
        var plan = program.resolve(JsonParser.parseString("""
            {"horizontalStrength":2.5,"verticalStrength":0,"triggerSound":"minecraft:block.note_block.pling",
             "triggerSoundVolume":0.65,"triggerSoundPitch":0.8}
            """).getAsJsonObject());
        assertEquals(2.5, plan.horizontal(), 1e-9);
        assertEquals(0, plan.vertical(), 1e-9);
        assertEquals(new AirShiftProgram.Sound("minecraft:block.note_block.pling", .65f, .8f), plan.trigger());
        var invalid = program.resolve(JsonParser.parseString("""
            {"horizontalStrength":1e200,"triggerSound":"invalid key","triggerSoundPitch":500}
            """).getAsJsonObject());
        assertEquals(1.45, invalid.horizontal(), 1e-9);
        assertEquals(new AirShiftProgram.Sound("entity.wind_charge.wind_burst", .85f, 1.15f), invalid.trigger());
    }

    private record Sound(String id, float volume, float pitch) {}
    private record Frame(boolean handled, double energy, int spends, int dodges, Vec velocity, Pos position, List<Object> wire) {}

    private static List<Frame> run(AirShiftProgram program) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        world.setBlock(9, 64, 9, Block.STONE); // 隣接壁があってもカスタム瞬間移動はしない。
        var wire = new ArrayList<Object>();
        var player = player(world, ORIGIN, wire, 1);
        var state = new SkillCasting();
        state.tick(player, STATS, null);
        state.consume(Map.of(Resource.ENERGY,100d));
        var skill = new SkillDefinition(JsonParser.parseString("""
                {"id":"archer_air_shift","implementationId":"archer_air_shift","resourceType":"ENERGY","resourceCost":15,
                 "passive":{"bindRequired":false},"params":{"horizontalStrength":1.45,"verticalStrength":0.25,
                 "triggerSound":"entity.wind_charge.wind_burst","triggerSoundVolume":0.85,"triggerSoundPitch":1.15}}
                """).getAsJsonObject());
        var learned = skill.resolve(new CharacterState.Skill(skill.id(), 1), ignored -> null);
        var valid = new AtomicBoolean(true);
        var bound = new AtomicBoolean(true);
        var spends = new AtomicInteger();
        var dodges = new AtomicInteger();
        BooleanSupplier spend = () -> {
            spends.incrementAndGet();
            return state.consume(SkillCasting.costs(learned, STATS));
        };
        java.util.function.Function<BooleanSupplier, SkillEffects.Cast> actor = alive -> new SkillEffects.Cast(player, world, ORIGIN.asVec(), ORIGIN.asVec(), ORIGIN.withPitch(0).direction(),
                new Vec(1, 0, 0), learned.params(), STATS, ignored -> {}, ignored -> {}, alive,
                ignored -> null, new SkillTargeting(ignored -> false), Set.of(), SkillEffects.Resources.NONE, 1,
                new MagicMigrationEffects(), "", () -> true, id -> bound.get() ? learned : null);
        var cast = actor.apply(valid::get);
        var result = new ArrayList<Frame>();
        try {
            for (int frame = 0; frame < 10; frame++) {
                player.refreshOnGround(frame == 1 || frame == 6);
                bound.set(frame != 0);
                if (frame == 2) player.setTag(SkillEffects.MOVEMENT_BLOCKED, true);
                else player.removeTag(SkillEffects.MOVEMENT_BLOCKED);
                if (frame == 4) state.recover(Resource.ENERGY, 30d);
                if (frame == 9) {
                    state.recover(Resource.ENERGY, 15d);
                    // キャラクターの所有権失効中に状態を捨て、新しい発動者に持ち越さない。
                    valid.set(false);
                    assertNull(RangedState.current(player));
                    cast = actor.apply(() -> true);
                }
                if (frame == 6) RangedMigrationEffects.landed(player);
                if (frame < 9) valid.set(frame != 8);
                Vec direction = frame >= 7 ? DIAGONAL : Vec.ZERO;
                wire.clear();
                boolean handled = program == null ? legacy(cast, direction, spend, dodges::incrementAndGet)
                      : CompiledAirShiftEffect.apply(cast, bound.get() ? program.resolve(learned.params()) : null,
                              direction, spend, dodges::incrementAndGet);
                result.add(new Frame(handled, state.vitals().energy(), spends.get(), dodges.get(),
                        player.getVelocity(), player.getPosition(), List.copyOf(wire)));
            }
            return List.copyOf(result);
        } finally {
            player.remove();
            manager.unregisterInstance(world);
        }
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


    private static AirShiftProgram loadProgram() throws Exception {
        var artifact = System.getProperty("astralrecord.airShiftGuest");
        var base64 = System.getProperty("astralrecord.airShiftGuestBase64");
        var source = artifact != null ? Files.readString(Path.of(artifact))
                : base64 != null ? new String(java.util.Base64.getDecoder().decode(base64), StandardCharsets.UTF_8)
                : ScriptBundle.readBundled().entries().stream()
                        .filter(entry -> AirShiftProgram.ID.equals(entry.id()))
                        .findFirst().orElseThrow().source();
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("air-shift-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, AirShiftProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new ArcherAirShiftPilot(engine, limits, ignored -> {}).load(bundle);
        }
    }


    // 旧Javaの運動量・音・ステートの順序を比較専用に固定する。
    private static boolean legacy(SkillEffects.Cast cast, Vec worldMoveInput, BooleanSupplier spendEnergy, Runnable justDodge) {
        var config = cast.passive(AirShiftProgram.ID);
        Player player = cast.player();
        if (config == null || !cast.present() || player.isOnGround() || player.isFlying()
                || player.isFlyingWithElytra() || player.getVehicle() != null
                || Boolean.TRUE.equals(player.getTag(SkillEffects.MOVEMENT_BLOCKED))) {
            return false;
        }
        var state = RangedState.of(cast);
        if (state.airShiftUsed) return true;
        if (!spendEnergy.getAsBoolean()) {
            cast.sound(cast.feet(), "block.note_block.bass", 0.5f, 0.7f);
            return true;
        }
        Vec horizontal = worldMoveInput.withY(0);
        if (horizontal.lengthSquared() <= 1e-8) horizontal = player.getPosition().withPitch(0).direction().neg();
        Vec shift = horizontal.normalize().mul(RangedMigrationEffects.number(config.params(), "horizontalStrength", 1.45))
                .withY(RangedMigrationEffects.number(config.params(), "verticalStrength", 0.25));
        player.setVelocity(shift.mul(20));
        state.airShiftUsed = true;
        justDodge.run();
        cast.sound(cast.feet(), "entity.wind_charge.wind_burst", 0.85f, 1.15f);
        SkillVisuals.line(cast.instance(), cast.feet(), cast.feet().add(shift), 0.28, Particle.CLOUD);
        return true;
    }


}
