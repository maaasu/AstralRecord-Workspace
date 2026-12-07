package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.scripting.BundledAdventurerSkills;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.CombatDps;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.DoubleConsumer;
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

        assertTrue(selectedTargets.executeActive(player, BundledAdventurerSkills.quickShot(), new JsonObject(), STATS,
                Set.of(), recovery::add, ignored -> {}, active::get, "", active::get, true, ignored -> null).accepted());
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
        assertTrue(selectedTargets.executeActive(player, BundledAdventurerSkills.astralEdge(), new JsonObject(), STATS,
                Set.of(), recovery::add, ignored -> {}, active::get, "", active::get, false, ignored -> null).accepted());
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
        assertTrue(effects.executeActive(player, BundledAdventurerSkills.astralEdge(), new JsonObject(), STATS,
                Set.of(), recovery::add, ignored -> {}, active::get, "", active::get, false, ignored -> null).accepted());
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

    @Test public void reportsPhoenixDirectDamageOnceWithCombatMobDefense() {
        var definition = JsonParser.parseString("""
                {"id":"defended","category":"BOSS","entityType":"ZOMBIE","name":"Defended","level":1,
                 "baseStats":[{"status":"MAX_HEALTH","value":20},{"status":"MAGIC_DEFENSE","value":4}]}
                """).getAsJsonObject();
        var at = new Pos(5, 64, 8);
        var enemy = CombatMob.challenge(definition, 1, at, source -> source == player,
                ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
        enemy.setInstance(instance, at).join();
        assertEquals(4d, enemy.defense().magic(), DELTA);
        var damage = new ArrayList<Double>();
        var phoenix = passiveDamageEffects("archmage_phoenix_resonance", enemy, STATS, damage::add);
        try {
            phoenix.normalHit(player, enemy, player.getPosition().add(0, player.getEyeHeight(), 0), STATS,
                    "STAFF", false, active::get, active::get);
            tick(220);

            assertEquals(19.4, enemy.currentHealth(), DELTA);
            assertEquals(1, damage.size());
            assertEquals(0.6, damage.getFirst(), DELTA);
        } finally {
            phoenix.clear(player);
        }
    }

    @Test public void countsHolySmashAndDivineChaserOnceEach() throws Exception {
        var enemy = mob(5, 8, true);
        var dps = new CombatDps(() -> 0L);
        var account = UUID.randomUUID();
        var damage = new ArrayList<Double>();
        var stats = new HashMap<>(STATS);
        stats.put("DEFENSE", 20d);
        var paladin = passiveDamageEffects("paladin_divine_chaser", enemy, stats, amount -> {
            damage.add(amount);
            dps.recordDamage(player.getUuid(), account, amount);
        });
        var params = new JsonObject();
        params.addProperty("damageRatio", 1d);

        var plan = CompiledHolySmashParityTest.artifact();
        var pinned = new dev.astralrecord.dev2.feature.scripting.ActivePrograms.Program<
                SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture.masterData().refresh(),
                "fixture-generation", "paladin_holy_smash", "a".repeat(64), invocation -> invocation.executeHolySmash(plan));
        var chaser = new Resolved(new JsonObject(), Map.of(), Set.of(), 0, 0, Map.of());
        assertTrue(paladin.executeActive(player, pinned, params, stats, Set.of(), recovery::add,
                ignored -> {}, active::get, "", () -> true, false, false,
                id -> id.equals("paladin_divine_chaser") ? chaser : null,
                CompiledDivineChaserParityTest.fixtureProgram()).accepted());
        assertEquals(List.of(4d), damage);
        assertEquals(0.4, dps.averageDps(player.getUuid(), account), DELTA);

        tick(20);
        assertEquals(List.of(4d, 2d), damage);
        assertEquals(14, enemy.getHealth(), DELTA);
        assertEquals(0.6, dps.averageDps(player.getUuid(), account), DELTA);
    }

    @Test public void healAuraCannotHealWithoutAnApprovedActiveProgram() {
        player.setHealth(10);
        assertFalse(new SkillEffects().supports("mage_heal_aura"));
        assertFalse(cast("mage_heal_aura"));
        assertEquals(10, player.getHealth(), DELTA);
    }

    private boolean cast(String id) {
        return effects.execute(player, id, new JsonObject(), STATS, Set.of(), recovery::add, active::get);
    }

    private SkillEffects passiveDamageEffects(String passiveId, LivingEntity enemy, Map<String, Double> stats,
                                              DoubleConsumer confirmedDamage) {
        var passive = new Resolved(new JsonObject(), Map.of(), Set.of(), 0, 0, Map.of());
        return new SkillEffects(recipient -> stats, target -> target == enemy, new SkillEffects.Resources() {
            @Override public Resolved passive(Player source, String skillId) {
                return skillId.equals(passiveId) ? passive : null;
            }

            @Override public boolean consume(Player source, Map<Resource, Double> costs) {
                return true;
            }

            @Override public Map<String, Double> targetStats(LivingEntity target) {
                return target instanceof CombatMob mob ? mob.skillStats() : SkillEffects.Resources.super.targetStats(target);
            }

            @Override public void hit(Player source, LivingEntity target, float applied, double finalDamage,
                                      boolean critical, boolean defeated) {
                assertSame(player, source);
                assertSame(enemy, target);
                confirmedDamage.accept(finalDamage);
            }
        });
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
