package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Cast;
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
import java.util.concurrent.atomic.AtomicInteger;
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

public final class RangedMigrationEffectsTest {
    private static final float EPSILON = 1e-4f;
    private static final Map<String, Double> STATS = Map.of("ATTACK", 4d, "DEXTERITY", 0d, "CRITICAL_RATE", 0d,
            "ACCURACY", 100d, "MAX_ENERGY", 100d);
    private final Map<String, SkillDefinition.Resolved> passives = new HashMap<>();
    private final List<Double> energy = new ArrayList<>();
    private final AtomicBoolean equipped = new AtomicBoolean(true);
    private InstanceContainer world;
    private Player player;
    private long tick;

    @Before public void setup() throws Exception {
        MinecraftServer.init();
        world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        for (int x = 4; x <= 7; x++) {
            for (int z = 4; z <= 14; z++) world.setBlock(x, 63, z, Block.STONE);
        }
        player = player(new Pos(5.5, 64, 5.5));
    }

    @Test public void healingArrowHealsAnAllyOnceFromTheBlockImpactWithoutAHostileTarget() throws Exception {
        Player ally = player(new Pos(5.5, 64, 7.2));
        ally.setHealth(5);
        world.setBlock(5, 65, 8, Block.STONE);
        assertTrue(RangedMigrationEffects.execute("hunter_heal_arrow", cast("""
                {"healAmount":5,"areaDurationTicks":21}
                """)));
        advance(12);
        assertEquals(10, ally.getHealth(), EPSILON);
        advance(25);
        assertEquals(10, ally.getHealth(), EPSILON);
    }

    @Test public void glacialTrapWarnsBeforeFreezingAndThermalBreakUsesTheCondition() throws Exception {
        LivingEntity enemy = mob(5.5, 9.4, true);
        LivingEntity neutral = mob(6.5, 9.4, false);
        assertTrue(RangedMigrationEffects.execute("sharpshooter_glacial_trap", cast("""
                {"range":4,"conditionChance":100,"damageRatio":1}
                """)));
        advance(11);
        assertEquals(50, enemy.getHealth(), EPSILON);
        advance(2);
        assertEquals(46, enemy.getHealth(), EPSILON);
        assertTrue(SkillConditions.has(enemy, SkillConditions.Type.FROZEN));
        assertEquals(50, neutral.getHealth(), EPSILON);

        assertTrue(RangedMigrationEffects.execute("sharpshooter_thermal_break", cast("""
                {"damageRatio":1,"statusBonusRatio":0.5}
                """)));
        advance(12);
        assertEquals(40, enemy.getHealth(), EPSILON);
        assertTrue(SkillConditions.has(enemy, SkillConditions.Type.FROZEN));
    }

    @Test public void eclipseUsesTheBoundWeaponAndDiscardsAnOldPreparedShot() throws Exception {
        var enemy = mob(5.5, 9.4, true);
        assertFalse(RangedMigrationEffects.execute("phantom_archer_eclipse_shot", cast("{}", "SWORD")));
        assertTrue(RangedMigrationEffects.execute("phantom_archer_eclipse_shot", cast("""
                {"chargeTicks":4,"damageRatio":1}
                """, "SHORTBOW")));
        equipped.set(false);
        advance(12);
        assertEquals(50, enemy.getHealth(), EPSILON);
    }

    @Test public void soulPierceConsumesOnlyMarksOnTheSuccessfullyHitEntity() throws Exception {
        var enemy = mob(5.5, 9.4, true);
        var other = mob(7.5, 9.4, true);
        Cast cast = cast("""
                {"damageRatio":1,"markDamageRatio":0.5,"conditionBonusRatio":0.5}
                """);
        var state = RangedState.of(cast);
        state.mark(cast, enemy);
        state.mark(cast, enemy);
        state.mark(cast, other);
        assertTrue(cast.condition(enemy, SkillConditions.Type.WEAKNESS, 100, 50, 0,
                SkillDamage.Attack.RANGED));
        enemy.setInvulnerable(true);
        assertTrue(RangedMigrationEffects.execute("phantom_archer_soul_pierce", cast));
        advance(8);
        assertEquals(2, state.marks(cast, enemy));
        enemy.setInvulnerable(false);
        assertTrue(RangedMigrationEffects.execute("phantom_archer_soul_pierce", cast));
        advance(8);
        assertEquals(38, enemy.getHealth(), EPSILON);
        assertEquals(0, state.marks(cast, enemy));
        assertEquals(1, state.marks(cast, other));
    }

    @Test public void simultaneousBuildUpRenewalDoesNotDuplicateEnergyRecovery() {
        var first = cast("""
                {"buffDurationTicks":40,"energyRecoveryRatio":0.1,"rangedAttackIncreaseRatio":0.1}
                """);
        var second = cast("""
                {"buffDurationTicks":40,"energyRecoveryRatio":0.02,"rangedAttackIncreaseRatio":0.15}
                """);
        assertTrue(RangedMigrationEffects.execute("hunter_build_up", first));
        assertTrue(RangedMigrationEffects.execute("hunter_build_up", second));
        assertEquals(0.6, RangedMigrationEffects.modifyStats(player, STATS).get("RANGED_ATTACK"), EPSILON);
        advance(20);
        assertEquals(List.of(2d), energy);
        advance(20);
        assertEquals(List.of(2d, 2d), energy);
        assertFalse(RangedMigrationEffects.modifyStats(player, STATS).containsKey("RANGED_ATTACK"));
    }

    @Test public void inheritanceWaitsForFirstEligibleImpactAndConsumesSourceResourcesOnce() throws Exception {
        passive("sharpshooter_inheritance_mastery", """
                {"normalAttackDamageMultiplier":0.5,"inheritedSkillDamageMultiplier":0.5,
                  "inheritanceBuffs":[{"sourceSkillId":"skill:sharpshooter_thermal_break",
                                       "durationConsumptionTicks":600,"consumeSourceSkillResources":true}]}
                """);
        Cast source = cast("""
                {"damageRatio":1,"inheritanceDurationTicks":600}
                """);
        RangedMigrationEffects.recordAccepted("sharpshooter_thermal_break", source, true);
        var spending = new ArrayList<String>();
        var miss = RangedMigrationEffects.prepareNormalBow(source, spending::add);
        assertEquals(0.5, miss.damageMultiplier(), EPSILON);
        miss.impact(null, new Vec(5.5, 64, 9.4), source.forward(), false);
        assertTrue(spending.isEmpty());

        var enemy = mob(5.5, 9.4, true);
        var other = mob(6.5, 9.4, true);
        var hit = RangedMigrationEffects.prepareNormalBow(source, spending::add);
        hit.hit(enemy, true);
        hit.hit(other, true);
        assertEquals(List.of("sharpshooter_thermal_break"), spending);
        assertEquals(48, enemy.getHealth(), EPSILON);
        assertEquals(50, other.getHealth(), EPSILON);
        RangedMigrationEffects.prepareNormalBow(source, spending::add).hit(enemy, true);
        assertEquals(1, spending.size());
    }

    @Test public void airShiftSpendsOncePerLandingAndSpellStepSpendsOneCharge() {
        passive("archer_air_shift", """
                {"horizontalStrength":1.45,"verticalStrength":0.25}
                """);
        passive("hunter_spell_step", """
                {"windowTicks":20}
                """);
        var payment = new AtomicInteger();
        var dodge = new AtomicInteger();
        Cast cast = cast("{}");
        player.refreshOnGround(false);
        assertTrue(RangedMigrationEffects.tryAirShift(cast, Vec.ZERO, () -> payment.incrementAndGet() > 0, dodge::incrementAndGet));
        assertTrue(RangedMigrationEffects.tryAirShift(cast, Vec.ZERO, () -> payment.incrementAndGet() > 0, dodge::incrementAndGet));
        assertEquals(1, payment.get());
        assertEquals(1, dodge.get());
        assertEquals(-29, player.getVelocity().z(), EPSILON);
        player.refreshOnGround(true);
        RangedMigrationEffects.landed(player);
        player.refreshOnGround(false);
        assertTrue(RangedMigrationEffects.tryAirShift(cast, new Vec(1, 0, 0), () -> payment.incrementAndGet() > 0, dodge::incrementAndGet));
        assertEquals(2, payment.get());
        assertEquals(29, player.getVelocity().x(), EPSILON);

        RangedMigrationEffects.afterRangedSkill(cast);
        assertTrue(RangedMigrationEffects.consumeSpellStep(player));
        assertFalse(RangedMigrationEffects.consumeSpellStep(player));
        RangedMigrationEffects.afterRangedSkill(cast);
        advance(21);
        assertFalse(RangedMigrationEffects.consumeSpellStep(player));
    }

    private void passive(String id, String params) {
        passives.put(id, new SkillDefinition.Resolved(JsonParser.parseString(params).getAsJsonObject(),
                Map.of(), Set.of(), 0, 40, Map.of()));
    }

    private Cast cast(String params) { return cast(params, "BOW"); }

    private Cast cast(String params, String weapon) {
        var resources = new SkillEffects.Resources() {
            @Override public SkillDefinition.Resolved passive(Player owner, String id) { return passives.get(id); }
            @Override public double recover(Player owner, SkillDefinition.Resource kind, double amount) {
                if (kind == SkillDefinition.Resource.ENERGY) energy.add(amount);
                return amount;
            }
        };
        Vec feet = player.getPosition().asVec();
        return new Cast(player, world, feet, feet.add(0, player.getEyeHeight(), 0), new Vec(0, 0, 1), new Vec(-1, 0, 0),
                JsonParser.parseString(params).getAsJsonObject(), STATS, ignored -> {}, ignored -> {},
                () -> true, ignored -> Map.of(), new SkillTargeting(target -> Boolean.TRUE.equals(target.getTag(SkillEffects.HOSTILE))),
                Set.of(), resources, 0, (source, element, pos, aim, range, radius) -> null, weapon, equipped::get);
    }

    private LivingEntity mob(double x, double z, boolean hostile) throws Exception {
        var result = new LivingEntity(EntityType.ZOMBIE);
        result.getAttribute(Attribute.MAX_HEALTH).setBaseValue(50);
        result.setHealth(50);
        result.setTag(SkillEffects.HOSTILE, hostile);
        result.setInstance(world, new Pos(x, 64, z)).get(5, TimeUnit.SECONDS);
        return result;
    }

    private Player player(Pos position) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        var result = new Player(connection, new GameProfile(UUID.randomUUID(), "RangedFixture")) {
            @Override public long getAliveTicks() { return tick; }
        };
        result.setHealth(20);
        result.setRespawnPoint(position);
        result.setInstance(world, position).get(5, TimeUnit.SECONDS);
        return result;
    }

    private void advance(int count) {
        for (int index = 0; index < count; index++) {
            tick++;
            world.scheduler().processTick();
        }
    }
}
