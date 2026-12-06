package dev.astralrecord.dev2.feature.pet;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public final class PetCombatTargetingTest {
    private static final Pos ORIGIN = new Pos(8, 64, 8);
    private final ArrayList<Entity> actors = new ArrayList<>();
    private final ArrayList<InstanceContainer> worlds = new ArrayList<>();
    private InstanceContainer world;
    private Player owner;
    private LivingEntity follower;

    @Before public void setup() throws Exception {
        MinecraftServer.init();
        world = world();
        owner = player(world, "PetOwner");
        follower = place(new LivingEntity(EntityType.WOLF), world, ORIGIN);
    }

    @After public void cleanup() {
        actors.forEach(Entity::remove);
        worlds.forEach(MinecraftServer.getInstanceManager()::unregisterInstance);
    }

    @Test public void ownerTargetHasPriorityButAutonomousSearchRequiresVisibilityAndPermission() throws Exception {
        var blocked = target(1, player -> player == owner);
        var forbidden = target(2, player -> false);
        var visible = target(3, player -> true);
        var preferred = target(10, player -> true);
        var distant = target(26, player -> true);
        var permitted = (Predicate<CombatMob>) ignored -> true;
        Predicate<CombatMob> line = candidate -> candidate != blocked && candidate != preferred;

        assertSame(preferred, PetCombatTargeting.choose(owner, follower, preferred, 8, permitted, line));
        assertSame(visible, PetCombatTargeting.choose(owner, follower, distant, 8, permitted, line));
        assertSame(visible, PetCombatTargeting.choose(owner, follower, forbidden, 8, permitted, line));
        assertNull(PetCombatTargeting.choose(owner, follower, null, 8, candidate -> false, line));

        follower.setInstance(world(), ORIGIN).get(5, TimeUnit.SECONDS);
        assertNull(PetCombatTargeting.choose(owner, follower, visible, 8, permitted, line));
    }

    @Test public void onlyAReleasedFishBelongingToThePetOwnerCanBeSelected() throws Exception {
        var other = player(world, "Other");
        var foreign = place(CombatMob.fishing(EntityType.COD, Component.text("Foreign"), 20,
                ORIGIN.add(1, 0, 0), other, ignored -> other), world, ORIGIN.add(1, 0, 0));
        var own = place(CombatMob.fishing(EntityType.COD, Component.text("Own"), 20,
                ORIGIN.add(2, 0, 0), owner, entity -> entity == follower ? owner : null), world, ORIGIN.add(2, 0, 0));
        foreign.registerFishingCombat(other, () -> true, hp -> {}, () -> {});
        assertNull(PetCombatTargeting.choose(owner, follower, foreign, 8, mob -> true, mob -> true));
        var unregister = own.registerFishingCombat(owner, () -> true, hp -> {}, () -> {});
        assertSame(own, PetCombatTargeting.choose(owner, follower, foreign, 8, mob -> true, mob -> true));
        unregister.run();
        assertNull(PetCombatTargeting.choose(owner, follower, own, 8, mob -> true, mob -> true));
    }

    @Test public void selectionScansEveryTwentyTicksAndRespectsEachSpeciesAttackInterval() throws Exception {
        var blocked = target(2, player -> player == owner);
        var close = target(3, player -> player == owner);
        var state = new PetBasicAttackState();
        var attack = new PetData.BasicAttack(.35, 3000, 3);
        Predicate<CombatMob> any = ignored -> true;
        state.prefer(blocked);
        assertEquals(PetBasicAttackState.Action.PURSUE,
                state.decide(owner, follower, attack, 8, 0, 50, any, target -> target != blocked).action());

        state.prefer(close);
        assertEquals(PetBasicAttackState.Action.STRIKE,
                state.decide(owner, follower, attack, 8, 1, 100, any, any).action());
        state.emitted(attack, 100);
        assertEquals(PetBasicAttackState.Action.WAIT,
                state.decide(owner, follower, attack, 8, 10, 3_099, any, any).action());
        assertEquals(PetBasicAttackState.Action.STRIKE,
                state.decide(owner, follower, attack, 8, 11, 3_100, any, any).action());

        var scans = new PetBasicAttackState();
        assertEquals(PetBasicAttackState.Action.FOLLOW,
                scans.decide(owner, follower, attack, 8, 0, 0, any, target -> false).action());
        assertEquals(PetBasicAttackState.Action.FOLLOW,
                scans.decide(owner, follower, attack, 8, 19, 250, any, any).action());
        assertEquals(PetBasicAttackState.Action.STRIKE,
                scans.decide(owner, follower, attack, 8, 20, 300, any, any).action());
    }

    @Test public void releasedFishReceivesDamageOnlyFromItsOwnersLivePetAndDefeatsOnce() throws Exception {
        var other = player(world, "Other");
        var fishAt = ORIGIN.add(2, 0, 0);
        var fish = place(CombatMob.fishing(EntityType.COD, Component.text("Own"), 20, fishAt, owner,
                entity -> entity == follower ? owner : null), world, fishAt);
        var defeated = new java.util.concurrent.atomic.AtomicInteger();
        var attack = new PetData.BasicAttack(.35, 3000, 3);
        var inheritance = new PetData.PowerInheritance(1, 1, 20);
        java.util.function.ToDoubleFunction<String> stats = key -> "ATTACK".equals(key) ? 100d : 0d;
        assertSame(PetBasicAttackHit.Hit.NONE, PetBasicAttackHit.strike(owner, follower, fish, attack, inheritance, 0,
                stats, pet -> owner, candidate -> true, candidate -> true, () -> .9));
        fish.registerFishingCombat(owner, () -> true, hp -> {}, defeated::incrementAndGet);
        assertSame(PetBasicAttackHit.Hit.NONE, PetBasicAttackHit.strike(owner, follower, fish, attack, inheritance, 0,
                stats, pet -> other, candidate -> true, candidate -> true, () -> .9));
        assertEquals(20d, fish.currentHealth(), .01);

        var result = PetBasicAttackHit.strike(owner, follower, fish, attack, inheritance, 0,
                stats, pet -> owner, candidate -> true, candidate -> true, () -> .9);
        assertTrue(result.defeated());
        assertEquals(20d, result.applied(), .01);
        assertEquals(1, defeated.get());
        assertSame(PetBasicAttackHit.Hit.NONE, PetBasicAttackHit.strike(owner, follower, fish, attack, inheritance, 0,
                stats, pet -> owner, candidate -> true, candidate -> true, () -> .9));
        assertEquals(1, defeated.get());
    }

    @Test public void enabledFollowerAttacksInRangeAndCreditsItsOwnerOnlyOnce() throws Exception {
        var enemy = target(1, player -> player == owner);
        var reports = new java.util.concurrent.atomic.AtomicInteger();
        var followers = new PetFollowers((player, species) -> {});
        followers.enableCombat(new PetBasicCombatPreview(
                player -> stat -> "ATTACK".equals(stat) ? 100d : 0d,
                target -> target == enemy,
                (actor, target, damage, health, critical, defeated) -> {
                    assertSame(owner, actor);
                    assertSame(enemy, target);
                    assertTrue(defeated);
                    assertEquals(20d, health, .01);
                    reports.incrementAndGet();
                }, followers::ownerOf));
        var master = PetData.Master.parse(JsonParser.parseString("""
                {"species":[{"id":"wolf","entityType":"WOLF",
                    "basicAttack":{"damageRatio":0.35,"cooldownSeconds":3,"range":3},
                    "stats":{"POWER":{"inheritanceMin":1,"inheritanceMax":1}}}]}
                """).getAsJsonObject());
        var pet = new PetData.Pet(UUID.randomUUID(), "wolf", "80a00001", false, 1, "犬", "", 1,
                1d, 1d, false, "", "", 0d);
        try {
            followers.update(owner, master, pet);
            MinecraftServer.getSchedulerManager().processTick();
            followers.update(owner, master, pet);
            followers.update(owner, master, pet);
            assertTrue(enemy.isDead());
            assertEquals(1, reports.get());
        } finally { followers.close(); }
    }

    @Test public void isolatedFollowerExecutesLearnedFollowUpAndCounterWithoutRecursion() throws Exception {
        var enemy = target(2, player -> player == owner);
        var counterEnemy = target(3, player -> player == owner);
        var forbidden = target(4, player -> false);
        var reports = new ArrayList<CombatMob>();
        var followers = new PetFollowers((player, species) -> {});
        var master = PetData.Master.parse(JsonParser.parseString("""
                {"species":[{"id":"wolf","entityType":"WOLF",
                    "skills":[
                      {"id":"fang","trigger":"OWNER_HIT","effect":"FOLLOW_UP","value":0.05,"attackCount":2,
                       "cooldownSeconds":180,"hitCount":2},
                      {"id":"claw","trigger":"OWNER_DODGE","effect":"COUNTER","value":0.05,"cooldownSeconds":180},
                      {"id":"unlearned","trigger":"OWNER_HIT","effect":"FOLLOW_UP","value":10}],
                    "stats":{"POWER":{"inheritanceMin":1,"inheritanceMax":1}}}]}
                """).getAsJsonObject());
        var pet = new PetData.Pet(UUID.randomUUID(), "wolf", "80a00001", false, 1, "犬", "", 1,
                1d, 1d, false, "", "", 0d, 0d, java.util.List.of("fang", "claw"), java.util.Map.of(), 0d, 0d, 0d, 0L);
        try {
            followers.enableCombat(new PetBasicCombatPreview(
                    player -> stat -> "ATTACK".equals(stat) ? 100d : 0d,
                    target -> true,
                    (actor, target, damage, health, critical, defeated) -> {
                        assertSame(owner, actor);
                        assertTrue(health > 0);
                        reports.add(target);
                    }, followers::ownerOf));
            followers.update(owner, master, pet);
            MinecraftServer.getSchedulerManager().processTick();
            followers.signal(owner, forbidden, PetStrikeTriggers.Trigger.OWNER_HIT);
            followers.signal(owner, enemy, PetStrikeTriggers.Trigger.OWNER_HIT);
            owner.scheduler().processTick();
            assertTrue(reports.isEmpty());
            assertEquals(20d, forbidden.currentHealth(), .01);
            followers.signal(owner, enemy, PetStrikeTriggers.Trigger.OWNER_HIT);
            owner.scheduler().processTick();
            assertEquals(java.util.List.of(enemy, enemy), reports);
            assertTrue(enemy.currentHealth() < 20d);

            followers.signal(owner, counterEnemy, PetStrikeTriggers.Trigger.OWNER_DODGE);
            followers.signal(owner, counterEnemy, PetStrikeTriggers.Trigger.OWNER_DODGE);
            owner.scheduler().processTick();
            assertEquals(java.util.List.of(enemy, enemy, counterEnemy), reports);
            assertTrue(counterEnemy.currentHealth() < 20d);

            followers.signal(owner, counterEnemy, PetStrikeTriggers.Trigger.OWNER_HIT);
            followers.remove(owner);
            owner.scheduler().processTick();
            assertEquals(3, reports.size());
        } finally { followers.close(); }
    }

    @Test public void summonedChickenUsesMasterSupportAndSendsAllThreeRecoveryRatiosOnce() throws Exception {
        var calls = new ArrayList<String>();
        var ratios = new ArrayList<Double>();
        var followers = new PetFollowers((player, species) -> {});
        var master = PetData.Master.parse(JsonParser.parseString("""
                {"species":[{"id":"chicken","entityType":"CHICKEN",
                    "skills":[{"id":"rhythm","name":"生命のリズム","trigger":"PERIODIC","effect":"HEAL_ALL",
                               "value":0.025,"cooldownSeconds":40,"durationSeconds":12}],
                    "stats":{"SUPPORT":{"inheritanceMin":0.1,"inheritanceMax":0.3,"scale":40}}}]}
                """).getAsJsonObject());
        var id = UUID.randomUUID();
        var ownerId = owner.getUuid();
        var account = PetData.Account.parse(master, ownerId, JsonParser.parseString("""
                {"accountId":"%s","instances":[{"accountId":"%s","instanceId":"%s","speciesId":"chicken",
                  "details":{"stats":{"SUPPORT":{"currentValue":40}},"skills":[{"id":"rhythm"}]}}]}
                """.formatted(ownerId, ownerId, id)).getAsJsonObject());
        var pet = account.pets().get(id);
        try {
            followers.enableCombat(new PetBasicCombatPreview(player -> stat -> 0d, target -> true,
                    (actor, target, damage, health, critical, defeated) -> fail("support only"),
                    followers::ownerOf, (actor, hp, mp, energy, name) -> {
                assertSame(owner, actor);
                calls.add(name);
                ratios.add(hp);
                ratios.add(mp);
                ratios.add(energy);
            }));
            followers.update(owner, master, pet);
            MinecraftServer.getSchedulerManager().processTick();
            followers.update(owner, master, pet);
            followers.update(owner, master, pet);
            assertEquals(java.util.List.of("生命のリズム"), calls);
            assertEquals(3, ratios.size());
            for (double ratio : ratios) assertEquals(.03, ratio, 1e-9);
        } finally { followers.close(); }
    }

    @Test public void summonedWolfWaitsForCooldownAlreadySavedByPaper() throws Exception {
        var enemy = target(1, player -> player == owner);
        var hits = new java.util.concurrent.atomic.AtomicInteger();
        var followers = new PetFollowers((player, species) -> {});
        var master = PetData.Master.parse(JsonParser.parseString("""
                {"species":[{"id":"wolf","entityType":"WOLF",
                  "basicAttack":{"damageRatio":0.35,"cooldownSeconds":3,"range":3},
                  "stats":{"POWER":{"inheritanceMin":1,"inheritanceMax":1}}}]}
                """).getAsJsonObject());
        var id = UUID.randomUUID();
        var ownerId = owner.getUuid();
        var account = PetData.Account.parse(master, ownerId, JsonParser.parseString("""
                {"accountId":"%s","instances":[{"accountId":"%s","instanceId":"%s","speciesId":"wolf",
                   "details":{"cooldowns":{"__basic_attack":%d}}}]}
                """.formatted(ownerId, ownerId, id, System.currentTimeMillis() + 60_000)).getAsJsonObject());
        try {
            followers.enableCombat(new PetBasicCombatPreview(
                    player -> stat -> "ATTACK".equals(stat) ? 100d : 0d, target -> target == enemy,
                    (actor, target, damage, health, crit, defeated) -> hits.incrementAndGet(), followers::ownerOf));
            followers.update(owner, master, account.pets().get(id));
            MinecraftServer.getSchedulerManager().processTick();
            followers.update(owner, master, account.pets().get(id));
            assertEquals(0, hits.get());
            assertEquals(20d, enemy.currentHealth(), .01);
        } finally { followers.close(); }
    }

    @Test public void isolatedPetDefeatRemovesSummonAndNotifiesOnlyOnce() throws Exception {
        var enemy = target(1, player -> player == owner);
        var notices = new ArrayList<String>();
        var followers = new PetFollowers((player, species) -> {},
                (player, name) -> { assertSame(owner, player); notices.add(name); });
        var master = PetData.Master.parse(JsonParser.parseString("""
                {"species":[{"id":"wolf","entityType":"WOLF",
                  "displayName":"オオカミ","stats":{"VITALITY":{"inheritanceMin":0.5,"inheritanceMax":0.5}}}]}
                """).getAsJsonObject());
        var pet = new PetData.Pet(UUID.randomUUID(), "wolf", "80a00001", false, 1, "犬", "", 1,
                1d, 1d, false, "", "", 0d);
        try {
            followers.enableCombat(new PetBasicCombatPreview(player -> stat -> 0d,
                    target -> true, (actor,target,damage,health,crit,defeated) -> {}, followers::ownerOf));
            followers.update(owner, master, pet);
            MinecraftServer.getSchedulerManager().processTick();
            var summon = world.getEntities().stream()
                    .filter(entity -> entity.getTag(CombatMob.PREVIEW_PET_TARGET) != null).findFirst().orElseThrow();
            var actor = summon.getTag(CombatMob.PREVIEW_PET_TARGET);
            assertSame(owner, actor.owner());
            actor.hit(enemy, 100d);
            actor.hit(enemy, 100d);
            summon.scheduler().processTick();
            assertTrue(summon.isRemoved());
            assertEquals(java.util.List.of("犬"), notices);
            followers.update(owner, master, pet);
            MinecraftServer.getSchedulerManager().processTick();
            assertFalse(world.getEntities().stream().anyMatch(entity -> entity.getTag(CombatMob.PREVIEW_PET_TARGET) != null));
        } finally { followers.close(); }
    }

    @Test public void acceptedEmberHitFreezesTheFollowerAndBurnsItsOwnHealthAfterCasterDeath() throws Exception {
        var enemy = dev.astralrecord.dev2.feature.mob.FieldMobFixture.spawn(world, ORIGIN.add(3, 0, 0));
        var notices = new ArrayList<String>();
        var followers = new PetFollowers((player, species) -> {}, (player, name) -> notices.add(name));
        var master = PetData.Master.parse(JsonParser.parseString("""
                {"species":[{"id":"wolf","entityType":"WOLF",
                   "stats":{"VITALITY":{"inheritanceMin":0.5,"inheritanceMax":0.5}}}]}
                """).getAsJsonObject());
        var pet = new PetData.Pet(UUID.randomUUID(), "wolf", "80a00001", false, 1, "犬", "", 1,
                1d, 1d, false, "", "", 0d);
        owner.getAttribute(net.minestom.server.entity.attribute.Attribute.MAX_HEALTH).setBaseValue(20);
        owner.setHealth(20);
        try {
            followers.enableCombat(new PetBasicCombatPreview(player -> stat -> 0d,
                    target -> true, (actor,target,damage,health,crit,defeated) -> {}, followers::ownerOf));
            followers.update(owner, master, pet);
            MinecraftServer.getSchedulerManager().processTick();
            var summon = (net.minestom.server.entity.LivingEntity) world.getEntities().stream()
                    .filter(entity -> entity.getTag(CombatMob.PREVIEW_PET_TARGET) != null).findFirst().orElseThrow();
            var status = dev.astralrecord.dev2.feature.skill.effect.SkillConditions.Type.FROZEN;
            var burn = dev.astralrecord.dev2.feature.skill.effect.SkillConditions.Type.BURNING;
            var actor = summon.getTag(CombatMob.PREVIEW_PET_TARGET);
            var at = summon.getPosition();
            float nativeHealth = summon.getHealth();
            actor.emberHit(enemy, 0, 20, 100, 60, 100);
            summon.scheduler().processTick();
            assertFalse(dev.astralrecord.dev2.feature.skill.effect.SkillConditions.has(summon, status));
            assertFalse(dev.astralrecord.dev2.feature.skill.effect.SkillConditions.has(summon, burn));

            actor.emberHit(enemy, 7, 20, 100, 60, 100);
            summon.scheduler().processTick();
            assertTrue(dev.astralrecord.dev2.feature.skill.effect.SkillConditions.has(summon, status));
            assertTrue(dev.astralrecord.dev2.feature.skill.effect.SkillConditions.has(summon, burn));
            assertEquals(nativeHealth, summon.getHealth(), 0f);
            enemy.remove();
            owner.teleport(ORIGIN.add(4, 0, 0)).join();
            followers.update(owner, master, pet);
            assertEquals(at, summon.getPosition());
            long now = System.currentTimeMillis();
            for (int i = 1; i <= 25; i++) summon.tick(now + 50L * i);
            assertFalse(dev.astralrecord.dev2.feature.skill.effect.SkillConditions.has(summon, status));
            assertFalse(summon.isRemoved());
            assertEquals(nativeHealth, summon.getHealth(), 0f);
            for (int i = 26; i <= 45 && !summon.isRemoved(); i++) summon.tick(now + 50L * i);
            assertTrue("燃焼は表示用エンティティではなくペットの固有HPを消費する", summon.isRemoved());
            assertEquals(java.util.List.of("犬"), notices);
            assertEquals(20f, owner.getHealth(), 0f);
        } finally {
            if (!enemy.isRemoved()) enemy.remove();
            followers.close();
        }
    }

    private CombatMob target(int distance, Predicate<Player> eligible) throws Exception {
        var master = JsonParser.parseString("""
                {"id":"pet_target","category":"BOSS","entityType":"ZOMBIE","name":"試験対象","level":1,
                 "baseStats":[{"status":"MAX_HEALTH","value":20}]}
                """).getAsJsonObject();
        var at = ORIGIN.add(distance, 0, 0);
        return place(CombatMob.challenge(master, 1, at, eligible, ignored -> CombatDefense.NONE, null, 1, 1, 0, 0),
                world, at);
    }

    private InstanceContainer world() throws Exception {
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        worlds.add(world);
        world.loadChunk(ORIGIN.chunkX(), ORIGIN.chunkZ()).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        return world;
    }

    private Player player(InstanceContainer world, String name) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), name));
        connection.setPlayer(player);
        return place(player, world, ORIGIN);
    }

    private <T extends Entity> T place(T entity, InstanceContainer instance, Pos at) throws Exception {
        instance.loadChunk(at.chunkX(), at.chunkZ()).get(5, TimeUnit.SECONDS);
        entity.setInstance(instance, at).get(5, TimeUnit.SECONDS);
        actors.add(entity);
        return entity;
    }
}
