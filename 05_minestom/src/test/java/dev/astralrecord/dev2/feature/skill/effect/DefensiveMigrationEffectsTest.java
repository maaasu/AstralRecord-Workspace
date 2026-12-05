package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Cast;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Resources;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Before;
import org.junit.Test;

public final class DefensiveMigrationEffectsTest {
    private static final double DELTA = 1.0e-4;
    private final AtomicBoolean active = new AtomicBoolean(true);
    private final Map<String, Double> stats = Map.of(
            "ATTACK", 4d, "STRENGTH", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d, "MAX_MANA", 10d);
    private InstanceContainer instance;
    private Player player;

    @Before public void setup() throws Exception {
        MinecraftServer.init();
        instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        instance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        instance.enableAutoChunkLoad(false);
        player = player(new Pos(5, 64, 5));
    }

    @Test public void lanceUsesTheHolyFieldMultiplierAndRespectsTheEnemyFilter() throws Exception {
        var enemy = mob(5, 9, true);
        var npc = mob(5, 8, false);
        assertTrue(execute("paladin_holy_field", new JsonObject(), Resources.NONE));
        assertTrue(execute("paladin_blessed_lance", new JsonObject(), Resources.NONE));
        assertEquals(20, enemy.getHealth(), DELTA);
        tick(2);
        assertEquals(20 - 4 * 1.8 * 1.35, enemy.getHealth(), DELTA);
        assertEquals(20, npc.getHealth(), DELTA);
        active.set(false);
        assertFalse(PaladinFields.withinOwnField(player));
    }

    @Test public void renewalHealsFromMaximumHealthAndReprieveOnlyHealsPartyMembers() throws Exception {
        var ally = player(new Pos(6, 64, 5));
        var outsider = player(new Pos(8, 64, 5));
        player.setHealth(10);
        ally.setHealth(4);
        outsider.setHealth(4);
        assertTrue(execute("paladin_guardian_renewal", new JsonObject(), Resources.NONE));
        assertEquals(11.6, player.getHealth(), DELTA);
        var party = new Resources() {
            @Override public boolean sameParty(Player source, Player other) { return other == source || other == ally; }
        };
        assertTrue(execute("paladin_holy_reprieve", new JsonObject(), party));
        assertEquals(20, ally.getHealth(), DELTA);
        assertEquals(4, outsider.getHealth(), DELTA);
    }

    @Test public void protectPicksTheNearestPartyMemberAndSplitsOnlyWhileActive() throws Exception {
        var selected = player(new Pos(6, 64, 8));
        var farther = player(new Pos(5, 64, 10));
        var outsider = player(new Pos(5, 64, 6));

        assertFalse(execute("paladin_guardian_protect", new JsonObject(), Resources.NONE));
        var party = new Resources() {
            @Override public boolean sameParty(Player source, Player other) {
                return other == selected || other == farther;
            }
        };
        assertTrue(execute("paladin_guardian_protect", new JsonObject(), party));
        var split = DefensiveMigrationEffects.redirect(selected, 40);
        assertNotNull(split);
        assertSame(player, split.protector());
        assertEquals(4, split.targetDamage(), DELTA);
        assertEquals(36, split.protectorDamage(), DELTA);
        assertNull(DefensiveMigrationEffects.redirect(outsider, 40));
        assertNull(DefensiveMigrationEffects.redirect(farther, 40));
        active.set(false);
        assertNull(DefensiveMigrationEffects.redirect(selected, 40));
    }

    @Test public void bulwarkAndBastionPreserveTheDefenseAndResourceContracts() throws Exception {
        assertTrue(execute("paladin_guardian_bulwark", new JsonObject(), Resources.NONE));
        assertEquals(0.75, DefensiveMigrationEffects.incomingMultiplier(player), DELTA);
        assertEquals(0.8, DefensiveMigrationEffects.outgoingMultiplier(player), DELTA);
        assertEquals(1, DefensiveMigrationEffects.incomingMultiplier(mob(6, 9, true)), DELTA);
        active.set(false);
        assertEquals(1, DefensiveMigrationEffects.incomingMultiplier(player), DELTA);

        var target = mob(5, 8, true);
        var consumed = new AtomicReference<>(0d);
        var resources = new Resources() {
            @Override public boolean consume(Player source, Map<Resource, Double> costs) {
                consumed.set(costs.getOrDefault(Resource.MANA, 0d));
                return true;
            }
        };
        var params = new JsonObject();
        params.addProperty("consumeAllCurrentMana", true);
        var skill = new Resolved(params, Map.of(), Set.of(), 0, 0, Map.of());
        assertFalse(DefensiveMigrationEffects.tryBastionStrike(player, skill, 4, 8, stats, resources, entity -> entity == target));
        assertEquals(20, target.getHealth(), DELTA);
        assertTrue(DefensiveMigrationEffects.tryBastionStrike(player, skill, 5, 8, stats, resources, entity -> entity == target));
        assertEquals(8, consumed.get(), DELTA);
        assertEquals(20 - 4 * 1.875, target.getHealth(), DELTA);
    }

    @Test public void shieldTransfersHalfToAlliesAndCreatesAPillarWhenAlone() throws Exception {
        var ally = player(new Pos(6, 64, 5));
        var received = new AtomicReference<>(0d);
        var spent = new AtomicReference<>(0d);
        var resources = new Resources() {
            @Override public double currentShield(Player source) { return 10; }
            @Override public boolean consumeShield(Player source, double amount) { spent.set(amount); return true; }
            @Override public boolean sameParty(Player source, Player other) { return other == ally; }
            @Override public void grantTemporaryShield(Player target, double amount, long duration) {
                assertSame(ally, target);
                assertEquals(400, duration);
                received.set(amount);
            }
        };
        assertTrue(execute("paladin_shield", new JsonObject(), resources));
        assertEquals(5, spent.get(), DELTA);
        assertEquals(5, received.get(), DELTA);

        var enemy = mob(5, 8, true);
        var solo = new Resources() {
            @Override public double currentShield(Player source) { return 8; }
            @Override public boolean consumeShield(Player source, double amount) { return amount == 4; }
        };
        assertTrue(execute("paladin_shield", new JsonObject(), solo));
        tick(2);
        assertEquals(18, enemy.getHealth(), DELTA);
    }

    @Test public void holyControlMovesThePillarAndConsumesTheHealthCost() throws Exception {
        var leftBehind = mob(5, 6, true);
        var atDestination = mob(5, 10.5, true);
        assertTrue(execute("paladin_holy_smite", new JsonObject(), Resources.NONE));
        player.teleport(new Pos(5, 64, 11)).get(5, TimeUnit.SECONDS);
        var params = new JsonObject();
        params.addProperty("hpCost", 2);
        assertTrue(execute("paladin_holy_control", params, Resources.NONE));
        assertEquals(18, player.getHealth(), DELTA);
        tick(2);
        assertEquals(20, leftBehind.getHealth(), DELTA);
        assertTrue(atDestination.getHealth() < 20);
    }

    @Test public void fortressTauntsTheEnemyAndTheChainWaitsBeforePullingIt() throws Exception {
        var enemy = mob(5, 9, true);
        var npc = mob(5, 8, false);
        var taunted = new AtomicReference<LivingEntity>();
        var defense = new Resources() {
            @Override public void taunt(Player source, LivingEntity target, long ticks) {
                assertSame(player, source);
                assertEquals(21, ticks);
                taunted.set(target);
            }
        };
        assertTrue(execute("paladin_fortress", new JsonObject(), defense));
        var chain = new JsonObject();
        chain.addProperty("pullIntervalTicks", 4);
        assertTrue(execute("paladin_guardian_chain", chain, defense));
        assertEquals(0, enemy.getVelocity().z(), DELTA);
        tick(2);
        assertSame(enemy, taunted.get());
        assertEquals(0, enemy.getVelocity().z(), DELTA);
        tick(4);
        assertTrue(enemy.getVelocity().z() < 0);
        assertEquals(0, npc.getVelocity().z(), DELTA);
    }

    @Test public void administratorRechargeUsesTheResolvedShieldAndPercent() {
        var params = new JsonObject();
        params.addProperty("maxShield", 42);
        params.addProperty("rechargeDelaySeconds", 3.5);
        params.addProperty("rechargePercentPerSecond", 12);
        var skill = new Resolved(params, Map.of(), Set.of(), 0, 0, Map.of());
        assertEquals(new DefensiveMigrationEffects.ShieldRecharge(42, 70, 12),
                DefensiveMigrationEffects.shieldRecharge(skill));
    }

    private boolean execute(String id, JsonObject params, Resources resources) {
        var feet = player.getPosition().asVec();
        var cast = new Cast(player, instance, feet, feet.add(0, player.getEyeHeight(), 0), new Vec(0, 0, 1),
                new Vec(-1, 0, 0), params, stats, ignored -> {}, ignored -> {}, active::get, ignored -> Map.of(),
                new SkillTargeting(target -> Boolean.TRUE.equals(target.getTag(SkillEffects.HOSTILE))), Set.of(),
                resources, 1, (source, element, point, direction, range, radius) -> null, "HAMMER", active::get);
        return DefensiveMigrationEffects.execute(id, cast).accepted();
    }

    private Player player(Pos position) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        var participant = new Player(connection, new GameProfile(UUID.randomUUID(), "DefenseFixture"));
        participant.setHealth(20);
        participant.setRespawnPoint(position);
        participant.setInstance(instance, position).get(5, TimeUnit.SECONDS);
        return participant;
    }

    private LivingEntity mob(double x, double z, boolean hostile) throws Exception {
        var entity = new LivingEntity(EntityType.ZOMBIE);
        entity.getAttribute(Attribute.MAX_HEALTH).setBaseValue(20);
        entity.setHealth(20);
        entity.setTag(SkillEffects.HOSTILE, hostile);
        entity.setInstance(instance, new Pos(x, 64, z)).get(5, TimeUnit.SECONDS);
        return entity;
    }

    private void tick(int ticks) {
        for (int count = 0; count < ticks; count++) instance.scheduler().processTick();
    }
}
