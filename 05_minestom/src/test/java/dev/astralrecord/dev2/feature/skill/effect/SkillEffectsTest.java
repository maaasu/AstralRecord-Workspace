package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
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

    @Test public void astralEdgeHitsTheSameEnemyTwiceAndRecoversEnergyForEachHit() throws Exception {
        var mob = mob(5, 8, true);
        var npc = mob(6, 8, false);
        var otherPlayer = playerAt(new Pos(4, 64, 8));
        otherPlayer.setTag(SkillEffects.HOSTILE, true);
        assertTrue(cast("adventurer_astral_edge"));
        tick(4);
        assertEquals(15.2, mob.getHealth(), DELTA);
        assertEquals(List.of(0.05), recovery);
        tick(8);
        assertEquals(12.8, mob.getHealth(), DELTA);
        assertEquals(List.of(0.05, 0.05), recovery);
        assertEquals(20, npc.getHealth(), DELTA);
        assertEquals(20, otherPlayer.getHealth(), DELTA);
    }

    @Test public void projectileStopsAtSolidsAndDoesNotLeaveAnAttackAfterSessionChange() throws Exception {
        var enemy = mob(5, 10, true);
        instance.setBlock(5, 65, 7, Block.STONE);
        var origin = new Vec(5, 65.62, 5);
        var obstruction = SkillTargeting.blockHit(instance, origin, new Vec(0, 0, 6));
        assertEquals(7, obstruction.position().z(), 0.01);

        assertTrue(cast("adventurer_quick_shot"));
        tick(10);
        assertEquals(20, enemy.getHealth(), DELTA);

        instance.setBlock(5, 65, 7, Block.AIR);
        assertTrue(cast("adventurer_quick_shot"));
        active.set(false);
        tick(10);
        assertEquals(20, enemy.getHealth(), DELTA);

        active.set(true);
        assertTrue(cast("adventurer_quick_shot"));
        tick(10);
        assertEquals(11, enemy.getHealth(), DELTA);
    }

    @Test public void lightningChainsOnlyToEnemiesWithTheShockedCondition() throws Exception {
        var primary = mob(5, 8, true);
        var shocked = mob(7, 8, true);
        var unaffected = mob(3, 8, true);
        shocked.setTag(SkillEffects.SHOCKED, true);
        assertTrue(cast("adventurer_lightning_bolt"));
        tick(7);
        assertEquals(13.04, primary.getHealth(), DELTA);
        assertEquals(18.08, shocked.getHealth(), DELTA);
        assertEquals(20, unaffected.getHealth(), DELTA);
    }

    @Test public void blastArrowDetonatesOnTheNearSideOfABlock() throws Exception {
        instance.setBlock(5, 65, 8, Block.STONE);
        var near = mob(6, 7, true);
        var behind = mob(5.5, 10, true);
        assertTrue(cast("adventurer_blast_arrow"));
        tick(12);
        assertEquals(13.04, near.getHealth(), DELTA);
        assertEquals(20, behind.getHealth(), DELTA);
    }

    @Test public void manaBurstChecksTheConeAndSmashStrikesPrimaryAndSecondaryAfterDelay() throws Exception {
        var primary = mob(5, 9, true);
        var outsideCone = mob(7, 8, true);
        assertTrue(cast("adventurer_mana_burst"));
        assertEquals(14.72, primary.getHealth(), DELTA);
        assertEquals(20, outsideCone.getHealth(), DELTA);

        assertTrue(cast("adventurer_smash"));
        tick(7);
        assertEquals(14.72, primary.getHealth(), DELTA);
        tick(2);
        assertEquals(0.32, primary.getHealth(), DELTA);
        assertEquals(17.696, outsideCone.getHealth(), DELTA);
        assertTrue(outsideCone.getVelocity().x() > 0);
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

    @Test public void piercingSpellSelectsMultipleEnemiesBeforeTheWall() throws Exception {
        var first = mob(5, 8, true);
        var second = mob(5, 10, true);
        var behind = mob(5, 13, true);
        instance.setBlock(5, 65, 12, Block.STONE);
        assertTrue(cast("wizard_arcane_lance"));
        assertEquals(7.2, first.getHealth(), DELTA);
        assertEquals(7.2, second.getHealth(), DELTA);
        assertEquals(20, behind.getHealth(), DELTA);
    }

    @Test public void fireballUsesFireResistanceAndPrismaticDartUsesItsResolvedRatio() throws Exception {
        var enemy = mob(5, 8, true);
        enemy.setTag(SkillEffects.TARGET_STATS, Map.of("FIRE_RESISTANCE", 50d));
        assertTrue(cast("mage_fireball"));
        tick(8);
        assertEquals(17.36, enemy.getHealth(), DELTA);

        var params = new JsonObject();
        params.addProperty("damageRatio", 2.5);
        assertTrue(effects.execute(player, "wizard_prismatic_dart", params, STATS,
                Set.of(), recovery::add, active::get));
        tick(8);
        assertEquals(7.36, enemy.getHealth(), DELTA);
    }

    @Test public void ricochetDecaysAndVisitsEachEnemyOnce() throws Exception {
        var first = mob(5, 8, true);
        var second = mob(7, 8, true);
        var third = mob(8, 10, true);
        assertTrue(cast("sharpshooter_ricochet_arrow"));
        tick(2);
        assertEquals(15.2, first.getHealth(), DELTA);
        assertEquals(20, second.getHealth(), DELTA);
        tick(8);
        assertEquals(15.2, first.getHealth(), DELTA);
        assertEquals(16.64, second.getHealth(), DELTA);
        assertEquals(17.648, third.getHealth(), DELTA);
    }

    @Test public void heartseekerRequiresATargetAndOnlyHealsOnItsOwnKill() throws Exception {
        assertFalse(cast("swordmaster_heartseeker"));
        player.setHealth(10);
        var target = mob(5, 8, true);
        target.setHealth(6);
        var params = new JsonObject();
        params.addProperty("damageRatio", 1);
        assertTrue(effects.execute(player, "swordmaster_heartseeker", params, STATS,
                Set.of(), recovery::add, active::get));
        assertTrue(target.isDead());
        assertEquals(10.8, player.getHealth(), DELTA);
    }

    @Test public void mirageRetreatNeedsSafeMovementAndLeavesThreeEchoStrikes() throws Exception {
        var enemy = mob(6, 6, true);
        player.setTag(SkillEffects.MOVEMENT_BLOCKED, true);
        assertFalse(cast("swordmaster_mirage_retreat"));
        tick(10);
        assertEquals(20, enemy.getHealth(), DELTA);

        player.setTag(SkillEffects.MOVEMENT_BLOCKED, false);
        for (int z = 1; z <= 5; z++) instance.setBlock(5, 63, z, Block.STONE);
        assertTrue(cast("swordmaster_mirage_retreat"));
        assertEquals(1, player.getPosition().z(), DELTA);
        tick(12);
        assertEquals(3.8, enemy.getHealth(), DELTA);
    }

    @Test public void crescentDuetChecksTheNextAimAndKeepsTheOpeningCriticalBonus() throws Exception {
        var opening = mob(5, 8, true);
        var following = mob(8, 5, true);
        var stats = new java.util.HashMap<>(STATS);
        stats.put("CRITICAL_RATE", 100d);
        var params = new JsonObject();
        params.addProperty("damageRatio", 1);
        assertTrue(effects.execute(player, "swordmaster_crescent_duet", params, stats,
                Set.of(), recovery::add, active::get));
        tick(2);
        assertEquals(14, opening.getHealth(), DELTA);
        player.setView(-90, 0);
        tick(8);
        assertEquals(14, opening.getHealth(), DELTA);
        assertEquals(10.4, following.getHealth(), DELTA);
    }

    @Test public void starCleaveAppliesOneFollowUpAtTheFirstCriticalTarget() throws Exception {
        var first = mob(5, 8, true);
        var outsideCone = mob(8, 8, true);
        var stats = new java.util.HashMap<>(STATS);
        stats.put("CRITICAL_RATE", 100d);
        var params = new JsonObject();
        params.addProperty("damageRatio", 1);
        params.addProperty("burstRatio", 1);
        assertTrue(effects.execute(player, "swordmaster_star_cleave", params, stats,
                Set.of(), recovery::add, active::get));
        assertEquals(14, first.getHealth(), DELTA);
        assertEquals(20, outsideCone.getHealth(), DELTA);
        tick(3);
        assertEquals(8, first.getHealth(), DELTA);
        assertEquals(14, outsideCone.getHealth(), DELTA);
    }

    @Test public void galeReaperReportsFailureWithoutFloorAndOneTickCooldownOnDirectKill() throws Exception {
        assertFalse(result("swordmaster_gale_reaper", new JsonObject(), ignored -> {}).accepted());
        assertEquals(5, player.getPosition().z(), DELTA);
        for (int z = 5; z <= 12; z++) instance.setBlock(5, 63, z, Block.STONE);
        var enemy = mob(5, 8, true);
        enemy.setHealth(8);
        var cast = result("swordmaster_gale_reaper", new JsonObject(), ignored -> {});
        assertTrue(cast.accepted());
        assertEquals(1, cast.cooldownOverrideTicks());
        assertTrue(enemy.isDead());
        assertEquals(12, player.getPosition().z(), DELTA);
    }

    @Test public void bladeTempestUsesTheCurrentPositionOnEachOfItsScheduledHits() throws Exception {
        var beforeMoving = mob(5, 7, true);
        var afterMoving = mob(5, 14, true);
        var params = new JsonObject();
        params.addProperty("radius", 2.8);
        params.addProperty("damageRatio", 1);
        params.addProperty("hitCount", 3);
        assertTrue(result("swordmaster_blade_tempest", params, ignored -> {}).accepted());
        tick(2);
        assertEquals(16, beforeMoving.getHealth(), DELTA);
        assertEquals(20, afterMoving.getHealth(), DELTA);
        player.teleport(new Pos(5, 64, 12)).get(5, TimeUnit.SECONDS);
        tick(10);
        assertEquals(16, beforeMoving.getHealth(), DELTA);
        assertEquals(12, afterMoving.getHealth(), DELTA);
    }

    @Test public void vortexEdgePullsSurvivingTargetsAndRespectsKnockbackResistance() throws Exception {
        var target = mob(5, 9, true);
        var resistant = mob(7, 8, true);
        resistant.setTag(SkillEffects.TARGET_STATS, Map.of("KNOCKBACK_RESISTANCE", 100d));
        var params = new JsonObject();
        params.addProperty("damageRatio", 1);
        assertTrue(result("swordmaster_vortex_edge", params, ignored -> {}).accepted());
        assertEquals(16, target.getHealth(), DELTA);
        assertEquals(16, resistant.getHealth(), DELTA);
        assertTrue(target.getVelocity().z() < 0);
        assertTrue(resistant.getVelocity().isZero());
    }

    @Test public void fadeShotStillLaunchesAllPelletsWhenRetreatIsBlocked() throws Exception {
        var enemy = mob(5, 8, true);
        var params = new JsonObject();
        params.addProperty("pelletCount", 3);
        params.addProperty("spreadAngle", 2);
        params.addProperty("damageRatio", 1);
        player.setTag(SkillEffects.MOVEMENT_BLOCKED, true);
        assertTrue(result("hunter_fade_shot", params, ignored -> {}).accepted());
        assertTrue(player.getVelocity().isZero());
        tick(7);
        assertEquals(8, enemy.getHealth(), DELTA);
        player.removeTag(SkillEffects.MOVEMENT_BLOCKED);
        assertTrue(result("hunter_fade_shot", params, ignored -> {}).accepted());
        assertEquals(-27, player.getVelocity().z(), DELTA);
    }

    @Test public void piercingLineDoesNotHitTheSameBodyTwiceAndStopsAtItsHitLimit() throws Exception {
        var first = mob(5, 7, true);
        var second = mob(5, 8, true);
        var third = mob(5, 10, true);
        var fourth = mob(5, 12, true);
        assertTrue(cast("sharpshooter_piercing_line"));
        tick(12);
        assertEquals(14, first.getHealth(), DELTA);
        assertEquals(15.2, second.getHealth(), DELTA);
        assertEquals(16.16, third.getHealth(), DELTA);
        assertEquals(20, fourth.getHealth(), DELTA);
    }

    @Test public void frostBlizzardStopsAtTheWallAndClearsDisplaysWhenTheCastEnds() throws Exception {
        var nearby = mob(6, 6, true);
        var behind = mob(5.5, 9, true);
        for (int x = 4; x <= 6; x++) {
            instance.setBlock(x, 64, 7, Block.STONE);
            instance.setBlock(x, 65, 7, Block.STONE);
        }
        var params = new JsonObject();
        params.addProperty("damageRatio", 1);
        params.addProperty("durationTicks", 9);
        params.addProperty("damageIntervalTicks", 3);
        assertTrue(result("mage_frost_blizzard", params, ignored -> {}).accepted());
        assertEquals(7, iceDisplays());
        tick(10);
        assertEquals(8, nearby.getHealth(), DELTA);
        assertEquals(20, behind.getHealth(), DELTA);
        assertEquals(0, iceDisplays());
        assertTrue(result("mage_frost_blizzard", params, ignored -> {}).accepted());
        active.set(false);
        tick(2);
        assertEquals(0, iceDisplays());
        assertEquals(8, nearby.getHealth(), DELTA);
    }

    @Test public void shieldImpactDefenseReductionTakesEffectEvenOnAnAbsorbedHitAndRefreshes() throws Exception {
        var enemy = mob(5, 8, true);
        enemy.setTag(SkillEffects.TARGET_STATS, Map.of("DEFENSE", 10d));
        var params = new JsonObject();
        params.addProperty("defenseReductionRatio", 60);
        params.addProperty("defenseDebuffDurationTicks", 4);
        assertTrue(result("paladin_shield_impact", params, ignored -> {}).accepted());
        assertEquals(20, enemy.getHealth(), DELTA);
        tick(2);
        assertTrue(result("paladin_shield_impact", params, ignored -> {}).accepted());
        assertEquals(18.9, enemy.getHealth(), DELTA);
        tick(3);
        var targeting = new SkillTargeting(target -> target == enemy);
        var attack = SkillDamage.hit(targeting, player, enemy, STATS, SkillDamage.Attack.MELEE,
                SkillDamage.Element.NONE, 1);
        assertTrue(attack.damaged());
        assertEquals(16.9, enemy.getHealth(), DELTA);
        tick(3);
        assertFalse(SkillDamage.hit(targeting, player, enemy, STATS, SkillDamage.Attack.MELEE,
                SkillDamage.Element.NONE, 1).damaged());
    }

    @Test public void manaSiphonRecoversFixedManaOnlyAfterAnEffectiveProjectileHit() throws Exception {
        var restored = new ArrayList<Double>();
        var params = new JsonObject();
        params.addProperty("manaRecovery", 7);
        assertFalse(cast("wizard_mana_siphon"));
        var enemy = mob(5, 8, true);
        assertTrue(result("wizard_mana_siphon", params, restored::add).accepted());
        assertTrue(restored.isEmpty());
        tick(8);
        assertEquals(15.2, enemy.getHealth(), DELTA);
        assertEquals(List.of(7d), restored);

        enemy.setTag(SkillEffects.TARGET_STATS, Map.of("DEFENSE", 10d));
        assertTrue(result("wizard_mana_siphon", params, restored::add).accepted());
        tick(8);
        assertEquals(List.of(7d), restored);
    }

    private SkillEffects.Execution result(String id, JsonObject params, java.util.function.DoubleConsumer restoreMana) {
        return effects.executeResult(player, id, params, STATS, Set.of(), recovery::add, restoreMana, active::get);
    }

    private long iceDisplays() {
        return instance.getEntities().stream()
                .filter(entity -> entity.getEntityType() == EntityType.BLOCK_DISPLAY && !entity.isRemoved()).count();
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
