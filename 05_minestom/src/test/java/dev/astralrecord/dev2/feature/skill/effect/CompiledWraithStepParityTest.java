package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.PhantomMarkArrowProgramTest;
import dev.astralrecord.dev2.feature.scripting.WraithStepProgram;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

/** 合否を共有スキル実行・詠唱・資源消費の入口で比較する。 */
public class CompiledWraithStepParityTest {
    private final SkillEffects effects = new SkillEffects();
    private final AtomicLong clock = new AtomicLong(100);
    private final AtomicBoolean held = new AtomicBoolean(true);
    private final AtomicBoolean bound = new AtomicBoolean(true);
    private final Map<String, Double> stats = Map.of("MAX_MANA", 100d, "MAX_ENERGY", 100d);
    private InstanceContainer world;
    private Player player;
    private WraithStepProgram program;
    private MasterData.Snapshot master;

    @Before public void setup() throws Exception {
        MinecraftServer.init();
        world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        player = new Player(connection, new GameProfile(UUID.randomUUID(), "WraithFixture")) {
            @Override public long getAliveTicks() { return clock.get(); }
        };
        var pos = new Pos(5, 64, 5);
        player.setHealth(20);
        player.setRespawnPoint(pos);
        player.setInstance(world, pos).get(5, TimeUnit.SECONDS);

        // Actual deploy loader integration uses its own generated module; here use the same closed JSON shape.
        var parse = WraithStepProgram.class.getDeclaredMethod("parse", String.class);
        parse.setAccessible(true);
        program = (WraithStepProgram) parse.invoke(null, """
                {"schemaVersion":1,"operation":"reserveOnePhantomArrow","armOn":"phantom_archer_mist_retreat",
                "armPhase":"successfulBackstep","releaseOn":["phantom_archer_shadow_stitch","phantom_archer_soul_pierce","phantom_archer_eclipse_shot"],
                "releasePhase":"afterPrimaryProjectileLaunch","deadline":"exclusive","replace":"one",
                "clearOn":"passiveDeactivationOrOwnerInvalidation","weaponAtRelease":"usableBow",
                "durationParam":"readyDurationTicks","ratioParam":"phantomDamageRatio","impact":"singleUnmarkedRangedHit"}
                """);
        var revision = UUID.randomUUID();
        master = new MasterData(path -> JsonParser.parseString(path.equals("master-data/health")
                ? "{\"lastSeedRunId\":\"" + revision + "\",\"lastSeedRunStatus\":\"SUCCEEDED\",\"lastSucceededAt\":\"2026-12-07T00:00:00Z\"}"
                : path.equals("master-data/runtime-filebase") ? "{\"schemaVersion\":1,\"files\":[]}"
                : path.equals("Mob?category=NPC") ? "[]" : "{\"generation\":\"fixture\",\"total\":0,\"items\":[]}")).refresh();
    }

    @Test public void blockedBackstepRetainsLegacyAcceptedCostCooldownButDoesNotArm() {
        var definition = new SkillDefinition(JsonParser.parseString("""
                {"id":"phantom_archer_mist_retreat","implementationId":"phantom_archer_mist_retreat",
                "resourceType":"ENERGY","resourceCost":18,"manaCost":8,"cooldownTicks":140}
                """).getAsJsonObject());
        var resolved = definition.resolve(new dev.astralrecord.dev2.feature.character.CharacterState.Skill(
                WraithStepProgram.RETREAT, 1, UUID.randomUUID(), 1, java.util.List.of()), ignored -> null);
        var casting = new SkillCasting();
        casting.tick(player, stats, null);
        player.setTag(SkillEffects.MOVEMENT_BLOCKED, true);
        assertEquals(SkillCasting.Result.ACCEPTED,
                casting.start(player, definition, resolved, stats, () -> true,
                        () -> cast(WraithStepProgram.RETREAT, "BOW", "a", 0.6), ignored -> {}));
        assertEquals(92d, casting.currentMana(), 0d);
        assertEquals(82d, casting.vitals().energy(), 0d);
        assertEquals(140, casting.remaining(WraithStepProgram.RETREAT));
        assertNull(grant());
        assertEquals(SkillCasting.Result.COOLDOWN,
                casting.start(player, definition, resolved, stats, () -> true,
                        () -> cast(WraithStepProgram.RETREAT, "BOW", "a", 0.6), ignored -> {}));
    }

    @Test public void weaponSwapDoesNotInvalidateReservationButNonBowCannotConsume() {
        assertTrue(cast(WraithStepProgram.RETREAT, "BOW", "a", 0.6).accepted());
        var reserved = grant();
        assertNotNull(reserved);
        held.set(false);
        assertEquals(3d, reserved.damage(WraithStepProgram.SHADOW, 101, true, true, 5), 1e-8);
        held.set(true);
        assertFalse(cast(WraithStepProgram.SHADOW, "STAFF", "b", 0.1).accepted());
        assertSame(reserved, grant());
        assertTrue(cast(WraithStepProgram.SHADOW, "LONGBOW", "b", 0.1).accepted());
        assertNull(grant());
    }

    @Test public void newBackstepReplacesAndDeactivateThenRebindCannotRecover() {
        assertTrue(cast(WraithStepProgram.RETREAT, "BOW", "a", 0.6).accepted());
        clock.set(105);
        assertTrue(cast(WraithStepProgram.RETREAT, "BOW", "b", 0.5).accepted());
        assertEquals("b", grant().published().generation());
        assertEquals(2.5d, grant().damage(WraithStepProgram.SOUL, 224, true, true, 5), 1e-8);
        assertEquals(0d, grant().damage(WraithStepProgram.SOUL, 225, true, true, 5), 0d);
        bound.set(false);
        effects.clearWraithStep(player);
        bound.set(true);
        assertTrue(cast(WraithStepProgram.SOUL, "BOW", "b", 0.5).accepted());
        assertNull(grant());
    }

    @Test public void eclipseDoesNotConsumeUntilLaunchAndLegacyIsNotFallbackForMissingPublication() {
        assertTrue(cast(WraithStepProgram.RETREAT, "BOW", "a", 0.6).accepted());
        assertTrue(cast(WraithStepProgram.ECLIPSE, "BOW", "b", 0.2).accepted());
        assertNotNull(grant());
        for (int i = 0; i < 20; i++) world.scheduler().processTick();
        assertNull(grant());
        assertTrue(cast(WraithStepProgram.RETREAT, "BOW", null, 0.6).accepted());
        assertNull(grant());
    }

    private SkillEffects.Execution cast(String id, String weapon, String generation, double multiplier) {
        var publication = generation == null ? null : new WraithStepProgram.Published(master, generation, program);
        var events = publication == null ? null : new SkillEffects.ConditionEvents(null, () -> null,
                new SkillEffects.WraithStepEvents(() -> bound.get() ? publication.resolve(JsonParser.parseString(
                        "{\"readyDurationTicks\":120,\"phantomDamageRatio\":" + multiplier + "}").getAsJsonObject()) : null,
                        bound::get));
        if (WraithStepProgram.SHADOW.equals(id) || WraithStepProgram.SOUL.equals(id)) {
            try {
                var approved = PhantomMarkArrowProgramTest.fixture(id);
                var active = new ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                        master, "phantom-mark-arrow", id, "c".repeat(64), invocation -> invocation.executePhantomMarkArrow(approved));
                return effects.executeActive(player, active, PhantomMarkArrowProgramTest.fixtureParams(id), stats,
                        Set.of(), ignored -> {}, ignored -> {}, () -> true, weapon, held::get,
                        true, false, ignored -> null, null, events);
            } catch (java.io.IOException failure) {
                throw new AssertionError(failure);
            }
        }
        return effects.executeResult(player, id, new JsonObject(), stats, Set.of(), ignored -> {}, ignored -> {}, () -> true,
                weapon, held::get, true, null, events, ignored -> null);
    }

    private WraithStepProgram.Grant grant() {
        var state = RangedState.current(player);
        return state == null ? null : state.phantomArrow.get();
    }
}
