package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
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

public class SkillEffectsTest {
    private static final double DELTA = 1.0E-4;
    private static final Map<String, Double> STATS = Map.of(
            "ATTACK", 4d, "MELEE_ATTACK", 0d, "RANGED_ATTACK", 0d, "MAGIC_ATTACK", 0d,
            "STRENGTH", 0d, "DEXTERITY", 0d, "INTELLIGENCE", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);
    private final SkillEffects effects = new SkillEffects();
    private final List<Double> recovery = new ArrayList<>();
    private final AtomicBoolean active = new AtomicBoolean(true);
    private InstanceContainer instance;
    private Player player;

    @Before public void createWorld() throws Exception {
        MinecraftServer.init();
        instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        instance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        instance.enableAutoChunkLoad(false);
        player = playerAt(new Pos(5, 64, 5));
    }

    @Test public void injectedTargetPolicyAdmitsAnUntaggedMobAndSkipsProtectedBodies() throws Exception {
        var excluded = mob(5, 7, true);
        var invulnerable = mob(5, 8, true);
        invulnerable.setInvulnerable(true);
        var dead = mob(5, 8.5, true);
        dead.setHealth(0);
        var otherPlayer = playerAt(new Pos(5, 64, 9));
        var permitted = mob(5, 10, false);
        var selectedTargets = new SkillEffects(recipient -> null, target -> target != excluded);

        assertTrue(selectedTargets.execute(player, "adventurer_quick_shot", new JsonObject(), STATS,
                Set.of(), recovery::add, active::get));
        tick(10);
        assertEquals(20, excluded.getHealth(), DELTA);
        assertEquals(20, invulnerable.getHealth(), DELTA);
        assertTrue(dead.isDead());
        assertEquals(20, otherPlayer.getHealth(), DELTA);
        assertEquals(11, permitted.getHealth(), DELTA);
    }

    @Test public void delayedThrustRechecksTheInjectedTargetPolicy() throws Exception {
        var enemy = mob(5, 8, false);
        var allowed = new AtomicBoolean(true);
        var selectedTargets = new SkillEffects(recipient -> null, target -> target == enemy && allowed.get());
        assertTrue(selectedTargets.execute(player, "adventurer_astral_edge", new JsonObject(), STATS,
                Set.of(), recovery::add, active::get));
        tick(4);
        assertEquals(15.2, enemy.getHealth(), DELTA);
        allowed.set(false);
        tick(8);
        assertEquals(15.2, enemy.getHealth(), DELTA);
        assertEquals(List.of(0.05), recovery);
    }

    @Test public void delayedThrustStopsWhenATargetChangesInstanceOrBecomesInvulnerable() throws Exception {
        var moved = mob(5, 8, true);
        var protectedMob = mob(5.5, 8, true);
        assertTrue(cast("adventurer_astral_edge"));
        tick(4);
        assertEquals(15.2, moved.getHealth(), DELTA);
        assertEquals(15.2, protectedMob.getHealth(), DELTA);

        var otherInstance = MinecraftServer.getInstanceManager().createInstanceContainer();
        otherInstance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        moved.setInstance(otherInstance, new Pos(5, 64, 8)).get(5, TimeUnit.SECONDS);
        protectedMob.setInvulnerable(true);
        tick(8);
        assertEquals(15.2, moved.getHealth(), DELTA);
        assertEquals(15.2, protectedMob.getHealth(), DELTA);
        assertEquals(List.of(0.05, 0.05), recovery);
    }

    @Test public void attackPowerAppliesTypedStatsAndPaperDefenseCurve() {
        var stats = Map.of("ATTACK", 100d, "MELEE_ATTACK", 10d, "STRENGTH", 20d,
                "ACCURACY", 100d, "SKILL_DAMAGE_INCREASE", 25d);
        var defense = Map.of("DEFENSE", 100d, "MELEE_DEFENSE", 32d);
        assertEquals(82.5, SkillDamage.calculate(stats, defense, SkillDamage.Attack.MELEE, SkillDamage.Element.NONE,
                1, 1, () -> 99).amount(), DELTA);
        assertEquals(0, SkillDamage.calculate(stats, Map.of("EVASION", 100d), SkillDamage.Attack.MELEE,
                SkillDamage.Element.NONE, 1, 1, () -> 99).amount(), DELTA);
    }

    @Test public void healingUsesResolvedPercentAndOnlySupportEligiblePlayers() throws Exception {
        player.setHealth(10);
        var eligible = playerAt(new Pos(7, 64, 5));
        eligible.setHealth(10);
        var nonParticipant = playerAt(new Pos(4, 64, 5));
        nonParticipant.setHealth(10);
        var healing = new SkillEffects(target -> target == eligible ? Map.of("HEALING_INCREASE", 20d) : null);
        var support = Map.of("SUPPORT_POWER", 50d, "HEALING_INCREASE", 20d);
        var params = new JsonObject();
        params.addProperty("healPercent", 20);
        assertTrue(healing.execute(player, "wizard_self_heal", params, support, Set.of(), recovery::add, active::get));
        assertEquals(17.2, player.getHealth(), DELTA);
        assertTrue(healing.execute(player, "mage_heal_aura", new JsonObject(), support,
                Set.of(), recovery::add, active::get));
        assertEquals(20, player.getHealth(), DELTA);
        assertEquals(19, eligible.getHealth(), DELTA);
        assertEquals(10, nonParticipant.getHealth(), DELTA);
    }

    private boolean cast(String id) {
        return effects.execute(player, id, new JsonObject(), STATS, Set.of(), recovery::add, active::get);
    }

    private LivingEntity mob(double x, double z, boolean hostile) throws Exception {
        var entity = new LivingEntity(EntityType.ZOMBIE);
        entity.getAttribute(Attribute.MAX_HEALTH).setBaseValue(20);
        entity.setHealth(20);
        entity.setTag(SkillEffects.HOSTILE, hostile);
        entity.setInstance(instance, new Pos(x, 64, z)).get(5, TimeUnit.SECONDS);
        return entity;
    }

    private Player playerAt(Pos position) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}

            @Override public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        var participant = new Player(connection, new GameProfile(UUID.randomUUID(), "SkillFixture"));
        participant.setHealth(20);
        participant.setRespawnPoint(position);
        participant.setInstance(instance, position).get(5, TimeUnit.SECONDS);
        return participant;
    }

    private void tick(int count) {
        for (int index = 0; index < count; index++) instance.scheduler().processTick();
    }
}
