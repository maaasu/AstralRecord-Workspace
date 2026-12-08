package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public class CompiledMeditationParityTest {
    private static final String JSON = """
            {"schemaVersion":1,"chargeTicks":"chargeTicks","durationTicks":"activeDurationTicks",
             "initialMultiplier":"initialRegenMultiplier","multiplierIncrement":"regenMultiplierIncrement",
             "stepTicks":20,"movementBonus":1.2,"refillMana":true,"refillEnergy":true}
            """;
    private static final String MASTER_PARAMS = """
            {"chargeTicks":60,"activeDurationTicks":140,"initialRegenMultiplier":2,"regenMultiplierIncrement":0.5}
            """;
    private static final Map<String, Double> STATS = Map.of("MAX_MANA", 100d, "MAX_ENERGY", 100d,
            "MP_REGEN", 5d, "ENERGY_REGEN", 10d, "HP_REGEN", 5d);

    @Test public void strictRecipeRejectsAmbiguousOrUnsafePlans() {
        for (String bad : List.of(JSON.replace("\"stepTicks\":20", "\"stepTicks\":0"),
                JSON.replace("\"movementBonus\":1.2", "\"movementBonus\":1e999"),
                JSON.replace("activeDurationTicks", "chargeTicks"),
                JSON.replace("\"refillMana\":true", "\"refillMana\":\"true\""),
                JSON.replace("\"schemaVersion\":1", "\"schemaVersion\":1,\"schemaVersion\":1"), JSON + "{}"))
            assertThrows(IOException.class, () -> MeditationProgram.parse(bad));
    }

    @Test(timeout = 30000) public void realGraalAndSkillClockPreserveChargeRampCompletionAndOrdinaryHp() throws Exception {
        var plan = loadProgram();
        var mode = skill("""
                {"id":"adventurer_meditation","passive":{"bindRequired":true},"params":%s}
                """.formatted(MASTER_PARAMS));
        var resolved = resolve(mode);
        var player = player();
        var cast = new SkillCasting();
        double speed = speed(player);
        player.setHealth(1f);
        player.setSneaking(true);
        for (int tick = 1; tick <= 201; tick++) {
            cast.tick(player, STATS, resolved, plan);
            if (tick == 1) reduce(cast);
            if (tick == 60) {
                assertEquals(speed, speed(player), 1e-6);
                assertEquals(3d, cast.vitals().mana(), 1e-6);
            }
            if (tick == 61) assertEquals(speed * 2.2d, speed(player), 1e-6);
            if (tick == 80) assertEquals(5d, cast.vitals().mana(), 1e-6);
            if (tick == 100) {
                assertEquals(7.5d, cast.vitals().mana(), 1e-6);
                assertEquals(15d, cast.vitals().energy(), 1e-6);
                assertEquals(6d, player.getHealth(), 1e-6);
            }
            if (tick == 200) {
                assertEquals(27.5d, cast.vitals().mana(), 1e-6);
                // 旧実装では満タン処理は自然回復禁止の外側。
                player.setTag(SkillEffects.HEALING_BLOCKED, true);
            }
        }
        assertEquals(100d, cast.vitals().mana(), 1e-6);
        assertEquals(100d, cast.vitals().energy(), 1e-6);
        assertEquals(speed, speed(player), 1e-6);
        player.removeTag(SkillEffects.HEALING_BLOCKED);
        reduce(cast);
        for (int i = 0; i < 80; i++) cast.tick(player, STATS, resolved, plan);
        assertEquals(4d, cast.vitals().mana(), 1e-6); // スニークを続けても再開しない。
        assertEquals(speed, speed(player), 1e-6);
    }

    @Test(timeout = 30000) public void onlyOwnerRetainsFrozenPlanAndInterruptsOnHitAcceptedCastRemovalOrClose() throws Exception {
        var published = loadProgram();
        var changed = MeditationProgram.parse(JSON.replace("\"movementBonus\":1.2", "\"movementBonus\":0.5"));
        var meditation = resolve(skill("""
                {"id":"adventurer_meditation","params":{"chargeTicks":2,"activeDurationTicks":8,"initialRegenMultiplier":3}}
                """));
        var player = player();
        var cast = new SkillCasting();
        var other = player();
        var otherCast = new SkillCasting();
        double speed = speed(player);
        player.setSneaking(true);
        other.setSneaking(true);
        cast.tick(player, STATS, meditation, published);
        cast.tick(player, STATS, meditation, changed);
        cast.tick(player, STATS, meditation, changed);
        otherCast.tick(other, STATS, null);
        assertEquals(speed * 2.2d, speed(player), 1e-6);
        assertEquals(speed, speed(other), 1e-6);

        // 被弾と通常攻撃は SkillActions の既存中断フックからこれを呼ぶ。
        cast.interruptMeditation(player);
        assertEquals(speed, speed(player), 1e-6);
        for (int i = 0; i < 3; i++) cast.tick(player, STATS, meditation, changed);
        assertEquals(speed * 1.5d, speed(player), 1e-6);

        var spell = skill("""
                {"id":"fixture_spell","castTimeTicks":5,"manaCost":8}
                """);
        reduce(cast);
        assertEquals(SkillCasting.Result.NO_MANA, cast.start(player, spell, resolve(spell), STATS,
                () -> true, () -> new SkillEffects.Execution(true, 0), ignored -> {}));
        assertEquals(speed * 1.5d, speed(player), 1e-6);
        cast.recoverMana(30);
        assertEquals(SkillCasting.Result.ACCEPTED, cast.start(player, spell, resolve(spell), STATS,
                () -> true, () -> new SkillEffects.Execution(true, 0), ignored -> {}));
        for (int i = 0; i < 4; i++) cast.tick(player, STATS, meditation, published);
        assertEquals(speed * .5d, speed(player), 1e-6);
        cast.tick(player, STATS, meditation, published);
        assertEquals(speed, speed(player), 1e-6);
        for (int i = 0; i < 3; i++) cast.tick(player, STATS, meditation, published);
        assertEquals(speed * 2.2d, speed(player), 1e-6);

        cast.tick(player, STATS, null); // 枠解除、未習得、または有効公開なし。
        assertEquals(speed, speed(player), 1e-6);
        for (int i = 0; i < 3; i++) cast.tick(player, STATS, meditation, published);
        player.setSneaking(false);
        cast.tick(player, STATS, meditation, published);
        assertEquals(speed, speed(player), 1e-6);
        player.setSneaking(true);
        for (int i = 0; i < 3; i++) cast.tick(player, STATS, meditation, published);
        assertEquals(speed * 2.2d, speed(player), 1e-6);
        cast.close(player); // 切断、インスタンス退出・キャラ変更の既存片付け。
        assertEquals(speed, speed(player), 1e-6);
        new SkillCasting().tick(player, STATS, meditation, changed);
        assertEquals(speed, speed(player), 1e-6);
    }

    private static void reduce(SkillCasting cast) {
        assertTrue(cast.consume(Map.of(Resource.MANA, cast.vitals().mana(), Resource.ENERGY, cast.vitals().energy())));
    }

    private static double speed(Player player) { return player.getAttributeValue(Attribute.MOVEMENT_SPEED); }

    private static SkillDefinition skill(String json) {
        return new SkillDefinition(JsonParser.parseString(json).getAsJsonObject());
    }

    private static SkillDefinition.Resolved resolve(SkillDefinition skill) {
        return skill.resolve(new CharacterState.Skill(skill.id(), 1), ignored -> null);
    }

    private static Player player() {
        MinecraftServer.init();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        return new Player(connection, new GameProfile(UUID.randomUUID(), "RestTest"));
    }

    private static MeditationProgram loadProgram() throws Exception {
        var artifact = System.getProperty("astralrecord.meditationGuest");
        var base64 = System.getProperty("astralrecord.meditationGuestBase64");
        var source = artifact != null ? Files.readString(Path.of(artifact))
                : base64 != null ? new String(java.util.Base64.getDecoder().decode(base64), StandardCharsets.UTF_8)
                : ScriptBundle.readBundled().entries().stream()
                        .filter(entry -> MeditationProgram.ID.equals(entry.id()))
                        .findFirst().orElseThrow().source();
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("meditation-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, MeditationProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new AdventurerMeditationPilot(engine, limits, ignored -> {}).load(bundle);
        }
    }
}
