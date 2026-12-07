package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects;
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
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public class CompiledShieldRechargePolicyTest {
    static final String JSON = """
        {"version":1,"behavior":"increaseMaxShieldAndConfigureIncrementalRecharge",
         "maximumBonusParameter":"maxShield","delaySecondsParameter":"rechargeDelaySeconds",
         "percentPerSecondParameter":"rechargePercentPerSecond"}
        """;

    @Test(timeout = 30_000) public void actualGraalRecipeReadsMasterValuesRatherThanCopyingReleaseDefaults() throws Exception {
        var program = loadProgram();
        var values = row(13.5, .225, 3.5);
        assertEquals(new ShieldRechargeProgram.Plan(13.5, 5, 3.5), program.resolve(values));
        values.addProperty("maxShield", 47d);
        assertEquals(new ShieldRechargeProgram.Plan(47d, 5, 3.5), program.resolve(values));
        assertNull(program.resolve(new JsonObject()));
        for (String invalid : List.of("{\"maxShield\":30,\"rechargeDelaySeconds\":8,\"rechargePercentPerSecond\":0}",
                "{\"maxShield\":\"30\",\"rechargeDelaySeconds\":8,\"rechargePercentPerSecond\":2}",
                "{\"maxShield\":30,\"rechargeDelaySeconds\":1e100,\"rechargePercentPerSecond\":2}"))
            assertNull(program.resolve(JsonParser.parseString(invalid).getAsJsonObject()));
        assertThrows(IOException.class, () -> ShieldRechargeProgram.parse(JSON.replace("rechargeDelaySeconds", "maxShield")));
    }

    @Test(timeout = 30_000) public void compiledAndReferencePolicyUsePaperShieldRechargeTransitions() throws Exception {
        var compiled = loadProgram();
        var parameters = row(30, 8, 2);
        var previous = old(parameters);
        var next = compiled.resolve(parameters);
        assertEquals(previous, next);
        var actual = capture(next);
        assertEquals(capture(previous), actual);
        assertEquals(List.of(100d, 80d, 80d, 82d, 82d, 84d, 74d, 74d, 76d, 0d, 0d, 0d, 100d), actual);
    }

    @Test public void retainedHitRestartsTheSingleCountdownThenRecoversOncePerSecond() {
        var player = player();
        var caster = new SkillCasting();
        var stats = Map.of("MAX_SHIELD", 100d);
        caster.shieldPolicy(160, 2d);
        caster.tick(player, stats, null);
        assertTrue(caster.refillFromNpc());
        assertEquals(0, caster.shieldDamage(20), 0d);
        ticks(caster, player, stats, 75);
        assertEquals(0, caster.shieldDamage(10), 0d);
        ticks(caster, player, stats, 159);
        assertEquals(70, caster.currentShield(), 0d);
        ticks(caster, player, stats, 1);
        assertEquals(72, caster.currentShield(), 0d);
        ticks(caster, player, stats, 19);
        assertEquals(72, caster.currentShield(), 0d);
        ticks(caster, player, stats, 1);
        assertEquals(74, caster.currentShield(), 0d);
    }

    @Test public void temporaryOnlyLossAndExpiryDoNotRestartAStandingRetainedTimer() {
        var player = player();
        var caster = new SkillCasting();
        var stats = Map.of("MAX_SHIELD", 100d);
        caster.shieldPolicy(160, 2d);
        caster.tick(player, stats, null);
        assertTrue(caster.refillFromNpc());
        assertEquals(0, caster.shieldDamage(20), 0d);
        ticks(caster, player, stats, 40);
        caster.grantTemporaryShield(12, 60);
        assertEquals(0, caster.shieldDamage(4), 0d);
        assertTrue(caster.consumeShield(3));
        assertEquals(85, caster.currentShield(), 0d);
        ticks(caster, player, stats, 119);
        assertEquals(80, caster.currentShield(), 0d);
        ticks(caster, player, stats, 1);
        assertEquals(82, caster.currentShield(), 0d);
    }

    @Test public void directZeroConsumptionIsNotBreakAndUnbindingDoesNotEraseABreak() {
        var player = player();
        var caster = new SkillCasting();
        var stats = Map.of("MAX_SHIELD", 100d, "SHIELD_RECHARGE_REDUCTION", 50d);
        caster.shieldPolicy(160, 2d);
        caster.tick(player, stats, null);
        assertTrue(caster.refillFromNpc());
        assertTrue(caster.consumeShield(100));
        assertEquals(6, caster.shieldDamage(6), 0d);
        ticks(caster, player, stats, 601);
        assertEquals(0, caster.currentShield(), 0d);
        assertTrue(caster.refillFromNpc());
        assertEquals(1, caster.shieldDamage(101), 0d);
        caster.shieldPolicy(600, 0);
        ticks(caster, player, stats, 299);
        assertEquals(0, caster.currentShield(), 0d);
        ticks(caster, player, stats, 1);
        assertEquals(100, caster.currentShield(), 0d);
    }

    private static List<Double> capture(ShieldRechargeProgram.Plan plan) {
        var player = player();
        var caster = new SkillCasting();
        double cap = 70 + plan.bonusShield();
        Map<String, Double> stats = Map.of("MAX_SHIELD", cap);
        caster.shieldPolicy(plan.delayTicks(), plan.percentPerSecond());
        caster.tick(player, stats, null);
        assertTrue(caster.refillFromNpc()); // 実際の初期フル状態をセット。
        var observed = new ArrayList<Double>();
        observed.add(caster.currentShield());
        caster.shieldDamage(20);
        observed.add(caster.currentShield());
        ticks(caster, player, stats, 159);
        observed.add(caster.currentShield());
        ticks(caster, player, stats, 1);
        observed.add(caster.currentShield());
        ticks(caster, player, stats, 19);
        observed.add(caster.currentShield());
        ticks(caster, player, stats, 1);
        observed.add(caster.currentShield());
        // パラディンシールドの直接消費も残存時には待機を再開する。
        assertTrue(caster.consumeShield(10));
        observed.add(caster.currentShield());
        ticks(caster, player, stats, 159);
        observed.add(caster.currentShield());
        ticks(caster, player, stats, 1);
        observed.add(caster.currentShield());
        assertEquals(24, caster.shieldDamage(100), 0d);
        observed.add(caster.currentShield());
        ticks(caster, player, stats, 159);
        observed.add(caster.currentShield());
        assertEquals(10, caster.shieldDamage(10), 0d); // 追撃は破壊時の時計を延ばさない。
        ticks(caster, player, stats, 440);
        player.setTag(SkillEffects.HEALING_BLOCKED, true);
        ticks(caster, player, stats, 1);
        observed.add(caster.currentShield());
        player.removeTag(SkillEffects.HEALING_BLOCKED);
        ticks(caster, player, stats, 1);
        observed.add(caster.currentShield());
        return List.copyOf(observed);
    }

    private static void ticks(SkillCasting casting, Player player, Map<String, Double> stats, int count) {
        for (int i = 0; i < count; i++) casting.tick(player, stats, null);
    }

    private static JsonObject row(double bonus, double delay, double rate) {
        var params = new JsonObject();
        params.addProperty("maxShield", bonus);
        params.addProperty("rechargeDelaySeconds", delay);
        params.addProperty("rechargePercentPerSecond", rate);
        return params;
    }

    private static ShieldRechargeProgram.Plan old(JsonObject params) {
        double bonus = params.get("maxShield").getAsDouble();
        double delay = params.get("rechargeDelaySeconds").getAsDouble();
        double recovery = params.get("rechargePercentPerSecond").getAsDouble();
        return bonus > 0 && delay > 0 && recovery > 0 ?
                new ShieldRechargeProgram.Plan(bonus, (int) Math.max(1, (long) Math.ceil(delay * 20)), recovery) : null;
    }

    private static Player player() {
        MinecraftServer.init();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        return new Player(connection, new GameProfile(UUID.randomUUID(), "ShieldPolicy"));
    }

    private static ShieldRechargeProgram loadProgram() throws Exception {
        var artifact = System.getProperty("astralrecord.shieldRechargeGuest");
        var base64 = System.getProperty("astralrecord.shieldRechargeGuestBase64");
        var source = artifact != null ? Files.readString(Path.of(artifact))
                : base64 != null ? new String(java.util.Base64.getDecoder().decode(base64), StandardCharsets.UTF_8)
                : "({id:'administrator_shield_recharge',compileShieldRecharge(){return " + JSON + ";}})";
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("shield-recharge-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, ShieldRechargeProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new AdministratorShieldRechargePilot(engine, limits, ignored -> {}).load(bundle);
        }
    }
}
