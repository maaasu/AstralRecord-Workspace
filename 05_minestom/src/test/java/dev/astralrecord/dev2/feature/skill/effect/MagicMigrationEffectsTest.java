package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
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

public class MagicMigrationEffectsTest {
    private static final double DELTA = 1.0e-4;
    private static final Map<String, Double> STATS = Map.of(
            "ATTACK", 4d, "MAGIC_ATTACK", 0d, "INTELLIGENCE", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d,
            "MAX_ENERGY", 100d, "MAX_MANA", 100d);
    private final MagicMigrationEffects magic = new MagicMigrationEffects();
    private final AtomicBoolean live = new AtomicBoolean(true);
    private final List<String> cooldownClears = new ArrayList<>();
    private final List<Double> energyRestores = new ArrayList<>();
    private final List<Double> manaSpent = new ArrayList<>();
    private final List<Double> manaRestores = new ArrayList<>();
    private final Map<String, SkillDefinition.Resolved> passives = new HashMap<>();
    private final SkillEffects.Resources resources = new SkillEffects.Resources() {
        @Override public double recover(Player target, SkillDefinition.Resource type, double amount) {
            if (type == SkillDefinition.Resource.ENERGY) energyRestores.add(amount);
            if (type == SkillDefinition.Resource.MANA) manaRestores.add(amount);
            return amount;
        }

        @Override public SkillDefinition.Resolved passive(Player player, String id) {
            return passives.get(id);
        }

        @Override public boolean consume(Player player, Map<SkillDefinition.Resource, Double> amounts) {
            manaSpent.add(amounts.getOrDefault(SkillDefinition.Resource.MANA, 0d));
            return true;
        }

        @Override public void clearCooldown(Player target, String id) {
            cooldownClears.add(id);
        }
    };
    private InstanceContainer world;
    private Player player;

    @Before public void setup() throws Exception {
        MinecraftServer.init();
        world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}

            @Override public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        player = new Player(connection, new GameProfile(UUID.randomUUID(), "MagicFixture"));
        var spawn = new Pos(5, 64, 5);
        player.setRespawnPoint(spawn);
        player.setInstance(world, spawn).get(5, TimeUnit.SECONDS);
    }

    @Test public void archmageStrikeRejectsAnInvalidPlacementWithoutApplyingAnyHit() throws Exception {
        var enemy = enemy(5, 9);
        assertFalse(use("archmage_astral_spear", params("range", 8)));
        assertEquals(100, enemy.getHealth(), DELTA);
        floor();
        aim(new Vec(5, 64, 9));
        assertTrue(use("archmage_astral_spear", params("range", 8, "power", 2)));
        assertEquals(92, enemy.getHealth(), DELTA);
    }

    @Test public void fieldRecastReplacesThePreviousCircleAndItsBonusExpires() throws Exception {
        floor();
        aim(new Vec(5, 64, 9));
        var enemy = enemy(5, 9);
        var field = params("range", 8, "radius", 8, "durationTicks", 20, "pulseTicks", 10);
        assertTrue(use("archmage_vigor_circle", field));
        assertTrue(use("archmage_vigor_circle", field));
        tick(2);
        assertEquals(List.of(5d), energyRestores);
        assertTrue(use("archmage_orbital_volley", params("range", 8, "power", 1)));
        tick(23);
        assertEquals(88, enemy.getHealth(), DELTA);
        assertEquals(List.of(5d, 5d), energyRestores);
        assertTrue(use("archmage_orbital_volley", params("range", 8, "power", 1)));
        tick(8);
        assertEquals(80, enemy.getHealth(), DELTA);
    }

    @Test public void arcaneOverloadUsesTheManaRatioAtResolution() throws Exception {
        floor();
        aim(new Vec(5, 64, 9));
        var enemy = enemy(5, 9);
        var config = params("range", 8, "damageRatio", 2, "manaThreshold", 0.6, "empoweredMultiplier", 1.4);
        assertTrue(magic.execute("wizard_arcane_overload", cast(config, 0.599)).accepted());
        assertEquals(92, enemy.getHealth(), DELTA);
        assertTrue(magic.execute("wizard_arcane_overload", cast(config, 0.60)).accepted());
        assertEquals(80.8, enemy.getHealth(), DELTA);
    }

    @Test public void frostBallFreezesOnlyLivingTargetsHitOnTheNearSideOfTerrain() throws Exception {
        var near = enemy(5, 8);
        var hidden = enemy(5, 11);
        for (int y = 64; y <= 66; y++) world.setBlock(5, y, 10, Block.STONE);
        assertTrue(use("mage_frost_ball", params("freezeChance", 100, "freezeDurationTicks", 12)));
        tick(6);
        assertTrue(SkillConditions.has(near, SkillConditions.Type.FROZEN));
        assertEquals(98.2, near.getHealth(), DELTA);
        assertEquals(100, hidden.getHealth(), DELTA);
        assertFalse(SkillConditions.has(hidden, SkillConditions.Type.FROZEN));
        near.setNoGravity(true);
        long now = System.currentTimeMillis();
        for (int index = 0; index < 12; index++) near.tick(now + index * 50L);
        assertFalse(SkillConditions.has(near, SkillConditions.Type.FROZEN));
    }

    @Test public void elementalPrismRedirectsTheOwnersShotUsingThePlacementStats() throws Exception {
        floor();
        var enemy = enemy(5, 11);
        assertTrue(use("wizard_elemental_prism", params("damageRatio", 0.5, "projectileCount", 1, "durationTicks", 16)));
        assertTrue(use("wizard_elemental_ball", params("damageRatio", 3)));
        assertEquals(6, world.getEntities().stream().filter(entity -> entity.getEntityType() == EntityType.BLOCK_DISPLAY).count());
        tick(12);
        assertEquals(98, enemy.getHealth(), DELTA);
        tick(8);
        assertEquals(0, world.getEntities().stream().filter(entity -> entity.getEntityType() == EntityType.BLOCK_DISPLAY).count());
    }

    @Test public void healCircleUsesOneActualRecoveryAndClearsOnlyItsOwnCooldown() {
        floor();
        aim(new Vec(5, 64, 9));
        player.setHealth(7);
        assertTrue(use("archmage_heal_circle", params("range", 8, "radius", 6, "healPercent", 20)));
        tick(4);
        assertEquals(11, player.getHealth(), DELTA);
        assertEquals(List.of("archmage_heal_circle"), cooldownClears);
        tick(23);
        assertEquals(11, player.getHealth(), DELTA);
    }

    @Test public void rimeNovaHitsEachEnemyOnceAndStopsWhenItsCasterSessionEnds() throws Exception {
        var close = enemy(5, 6);
        var far = enemy(5, 12);
        assertTrue(use("wizard_rime_nova", params("radius", 8, "damageRatio", 1, "conditionChance", 100)));
        tick(3);
        assertEquals(96, close.getHealth(), DELTA);
        assertTrue(SkillConditions.has(close, SkillConditions.Type.CHILLED));
        live.set(false);
        tick(20);
        assertEquals(96, close.getHealth(), DELTA);
        assertEquals(100, far.getHealth(), DELTA);
        assertEquals(0, world.getEntities().stream().filter(entity -> entity.getEntityType() == EntityType.BLOCK_DISPLAY).count());
    }

    @Test public void meteorDamagesTheCenterFirstAndDoesNotRepeatInnerHitsDuringTheWave() throws Exception {
        var center = enemy(5, 9);
        var outside = enemy(5, 13.2);
        assertTrue(use("wizard_meteor", params("range", 4, "radius", 5, "damageRatio", 1,
                "impactDelayTicks", 6, "burningChance", 0)));
        tick(6);
        assertEquals(100, center.getHealth(), DELTA);
        assertEquals(100, outside.getHealth(), DELTA);
        tick(2);
        assertEquals(96, center.getHealth(), DELTA);
        assertEquals(100, outside.getHealth(), DELTA);
        tick(20);
        assertEquals(96, center.getHealth(), DELTA);
        assertEquals(96, outside.getHealth(), DELTA);
    }

    @Test public void manaVeilAppliesAllThreeResolvedBuffModifiers() {
        assertTrue(use("wizard_mana_veil", params("durationTicks", 100, "incomingMultiplier", 0.8,
                "outgoingMultiplier", 0.7, "manaRegenBonus", 40)));
        var adjusted = SkillBuffs.values(player, Map.of("FINAL_DAMAGE_MULTIPLIER", 100d, "MP_REGEN", 1d));
        assertEquals(70, adjusted.get("FINAL_DAMAGE_MULTIPLIER"), DELTA);
        assertEquals(20, adjusted.get("DAMAGE_REDUCTION_RATE"), DELTA);
        assertEquals(41, adjusted.get("MP_REGEN"), DELTA);
    }

    @Test public void bindCirclePullsAllContactsAndBindsOnlyTheNearest() throws Exception {
        floor();
        aim(new Vec(5, 64, 9));
        var closest = enemy(5.1, 9.1);
        var other = enemy(7, 9);
        assertTrue(use("archmage_bind_circle", params("range", 8)));
        tick(2);
        assertTrue(other.getVelocity().x() < 0);
        assertFalse(SkillConditions.movementBlocked(closest));
        tick(22);
        assertTrue(SkillConditions.movementBlocked(closest));
        assertFalse(SkillConditions.movementBlocked(other));
    }

    @Test public void boundBlinkFailsForStraightDownAndOtherwiseRequiresARealLanding() throws Exception {
        floor();
        player.teleport(new Pos(5, 65.5, 5)).get(5, TimeUnit.SECONDS);
        player.setView(0, 90);
        assertFalse(use("mage_blink", params("maxDistance", 8)));
        assertEquals(5, player.getPosition().z(), DELTA);
        aim(new Vec(5, 64.05, 10));
        assertTrue(use("mage_blink", params("maxDistance", 8)));
        assertTrue(player.getPosition().z() > 7);
        assertEquals(64, player.getPosition().y(), 0.01);
    }

    @Test public void arcaneFlowNeedsADifferentSuccessfulSkillAndClearsWithItsContext() {
        var configured = new SkillDefinition.Resolved(params("castTimeReductionPercent", 8.75),
                Map.of(), Set.of(), 0, 0, Map.of());
        assertEquals(0, MagicArcaneFlow.castTimeReduction(player, "mage_fireball", true, configured), DELTA);
        MagicArcaneFlow.record(player, "mage_fireball", configured);
        assertEquals(0, MagicArcaneFlow.castTimeReduction(player, "mage_fireball", true, configured), DELTA);
        assertEquals(0, MagicArcaneFlow.castTimeReduction(player, "hunter_fade_shot", false, configured), DELTA);
        assertEquals(8.75, MagicArcaneFlow.castTimeReduction(player, "wizard_elemental_ball", true, configured), DELTA);
        MagicArcaneFlow.clear(player);
        assertEquals(0, MagicArcaneFlow.castTimeReduction(player, "wizard_elemental_ball", true, configured), DELTA);
    }

    @Test public void phoenixConsumesManaForANormalAttackTargetAndCleansBothEditionBodies() throws Exception {
        enablePhoenix(500);
        var target = enemy(5, 9);
        magic.onDirectMobHit(cast(new JsonObject(), 1), target, true, () -> null);
        assertTrue(magic.phoenixSnapshot(player).active());
        assertEquals(500, magic.phoenixSnapshot(player).current(), DELTA);
        assertEquals(1, entities(EntityType.PARROT));
        assertEquals(1, entities(EntityType.ITEM_DISPLAY));
        tick(159);
        assertTrue(manaSpent.isEmpty());
        tick(2);
        assertEquals(List.of(20d), manaSpent);
        tick(31);
        assertEquals(98.8, target.getHealth(), DELTA);
        assertEquals(480, magic.phoenixSnapshot(player).current(), DELTA);
        live.set(false);
        tick(2);
        assertEquals(0, entities(EntityType.PARROT));
        assertEquals(0, entities(EntityType.ITEM_DISPLAY));
    }

    @Test public void phoenixEggRestoresItsGaugeAndUsesTheProvidedMaximumLevelMeteor() throws Exception {
        enablePhoenix(20);
        var target = enemy(5, 9);
        var maximumLevel = new SkillDefinition.Resolved(
                params("radius", 8, "damageRatio", 2, "impactDelayTicks", 4, "burningChance", 0),
                Map.of(), Set.of(), 0, 0, Map.of());
        magic.onDirectMobHit(cast(new JsonObject(), 1), target, true, () -> maximumLevel);
        tick(192);
        assertEquals(0, magic.phoenixSnapshot(player).current(), DELTA);
        assertEquals(0, entities(EntityType.PARROT));
        assertEquals(10, entities(EntityType.BLOCK_DISPLAY));
        tick(605);
        assertEquals(20, magic.phoenixSnapshot(player).current(), DELTA);
        assertEquals(1, entities(EntityType.PARROT));
        assertEquals(90.8, target.getHealth(), DELTA);
        assertEquals(0, entities(EntityType.BLOCK_DISPLAY));
    }

    @Test public void prismConditionEndsAfterTheFirstRealManaRestoration() throws Exception {
        passives.put("wizard_prism_condition", new SkillDefinition.Resolved(
                params("radius", 1, "manaRecoveryRatio", 0.03), Map.of(), Set.of(), 0, 0, Map.of()));
        var enemy = enemy(5, 8);
        var source = cast(new JsonObject(), 1);
        magic.onConditionApplied(source, enemy, SkillConditions.Type.SHOCKED, ignored -> false);
        tick(3);
        assertTrue(manaRestores.isEmpty());
        player.teleport(new Pos(5, 64, 8)).get(5, TimeUnit.SECONDS);
        tick(12);
        assertEquals(List.of(3d), manaRestores);
    }

    @Test public void lightningStrikeRequiresActualResourcePayment() throws Exception {
        passives.put("wizard_lightning_strike", new SkillDefinition.Resolved(
                params("damageRatio", 1.5), Map.of(), Set.of(), 0, 0, Map.of()));
        var enemy = enemy(5, 8);
        var source = cast(new JsonObject(), 1);
        magic.onConditionApplied(source, enemy, SkillConditions.Type.SHOCKED, ignored -> false);
        assertEquals(100, enemy.getHealth(), DELTA);
        magic.onConditionApplied(source, enemy, SkillConditions.Type.SHOCKED, ignored -> true);
        assertEquals(94, enemy.getHealth(), DELTA);
    }

    @Test public void spectralOrreryWaitsForThreeDifferentElementsAndTheNextTick() throws Exception {
        passives.put("wizard_spectral_orrery", new SkillDefinition.Resolved(
                params("damageRatio", 0.4), Map.of(), Set.of(), 0, 100, Map.of()));
        var enemy = enemy(5, 8);
        var source = cast(new JsonObject(), 1);
        int[] payments = {0};
        java.util.function.Predicate<SkillDefinition.Resolved> consume = ignored -> {
            payments[0]++;
            return true;
        };
        magic.onMagicHit(source, enemy, Set.of(SkillDamage.Element.FIRE), consume);
        magic.onMagicHit(source, enemy, Set.of(SkillDamage.Element.FIRE, SkillDamage.Element.ICE), consume);
        tick(3);
        assertEquals(0, payments[0]);
        magic.onMagicHit(source, enemy, Set.of(SkillDamage.Element.LIGHTNING), consume);
        assertEquals(100, enemy.getHealth(), DELTA);
        tick(2);
        assertEquals(1, payments[0]);
        assertEquals(95.2, enemy.getHealth(), DELTA);
    }

    private void enablePhoenix(double maximum) {
        passives.put("archmage_phoenix_resonance", new SkillDefinition.Resolved(
                params("phoenixMax", maximum), Map.of(), Set.of(), 0, 0, Map.of()));
    }

    private long entities(EntityType type) {
        return world.getEntities().stream().filter(entity -> entity.getEntityType() == type && !entity.isRemoved()).count();
    }

    private boolean use(String id, JsonObject parameters) {
        return magic.execute(id, cast(parameters, 1)).accepted();
    }

    private SkillEffects.Cast cast(JsonObject params, double manaRatio) {
        Vec feet = player.getPosition().asVec();
        Vec eye = feet.add(0, player.getEyeHeight(), 0);
        Vec direction = player.getPosition().direction().normalize();
        Vec right = direction.cross(new Vec(0, 1, 0)).normalize();
        return new SkillEffects.Cast(player, world, feet, eye, direction, right, params, STATS,
                ignored -> {}, ignored -> {}, live::get, target -> target == player ? STATS : null,
                new SkillTargeting(target -> Boolean.TRUE.equals(target.getTag(SkillEffects.HOSTILE))),
                Set.of(), resources, manaRatio, magic::prismIntercept, "STAFF", () -> true);
    }

    private LivingEntity enemy(double x, double z) throws Exception {
        var mob = new LivingEntity(EntityType.ZOMBIE);
        mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        mob.setHealth(100);
        mob.setTag(SkillEffects.HOSTILE, true);
        mob.setInstance(world, new Pos(x, 64, z)).get(5, TimeUnit.SECONDS);
        return mob;
    }

    private void floor() {
        for (int x = 3; x <= 7; x++) {
            for (int z = 4; z <= 12; z++) world.setBlock(x, 63, z, Block.STONE);
        }
    }

    private void aim(Vec target) {
        Pos look = player.getPosition().add(0, player.getEyeHeight(), 0).withLookAt(target);
        player.setView(look.yaw(), look.pitch());
    }

    private void tick(int count) {
        for (int index = 0; index < count; index++) world.scheduler().processTick();
    }

    private static JsonObject params(Object... pairs) {
        var params = new JsonObject();
        for (int index = 0; index < pairs.length; index += 2) {
            params.addProperty((String) pairs[index], (Number) pairs[index + 1]);
        }
        return params;
    }
}
