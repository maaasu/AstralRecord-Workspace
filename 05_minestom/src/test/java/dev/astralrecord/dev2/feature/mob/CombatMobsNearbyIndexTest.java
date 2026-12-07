package dev.astralrecord.dev2.feature.mob;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.NormalAttack;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.Instance;
import org.junit.Test;

public final class CombatMobsNearbyIndexTest {
    private static final Pos ORIGIN = new Pos(8, 70, 8);
    private static final MobMaster.Spawner SPAWNER = new MobMaster.Spawner(
            6, Set.of(), List.of(), List.of(), 20, 100, 100, 3, 0, 1);

    @Test public void mixedInstancesMatchTheFormerLinearScanAndNarrowSiteVisits() throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var local = manager.createInstanceContainer();
        var remote = manager.createInstanceContainer();
        var third = manager.createInstanceContainer();
        var placements = new ArrayList<MobMaster.Placement>();
        for (int i = 0; i < 32; i++) {
            placements.add(new MobMaster.Placement("remote-" + i, i % 2 == 0 ? remote : third, ORIGIN, SPAWNER));
            if (i % 8 == 0) placements.add(new MobMaster.Placement("local-" + i, local, ORIGIN, SPAWNER));
        }

        try (var mobs = new CombatMobs(placements, p -> true, p -> CombatDefense.NONE)) {
            var sites = list(CombatMobs.class, mobs, "sites");
            var groupsField = CombatMobs.class.getDeclaredField("sitesByInstance");
            groupsField.setAccessible(true);
            var groups = (Map<?, ?>) groupsField.get(mobs);
            var localSites = (List<?>) groups.get(local);
            assertEquals(36, sites.size());
            assertEquals(4, localSites.size());
            for (int i = 0; i < localSites.size(); i++) assertSame(sites.get(i * 9 + 1), localSites.get(i));

            var siteType = sites.getFirst().getClass();
            Method nearby = CombatMobs.class.getDeclaredMethod("nearby", siteType);
            nearby.setAccessible(true);
            Method population = CombatMobs.class.getDeclaredMethod("population", String.class);
            population.setAccessible(true);
            var manual = list(CombatMobs.class, mobs, "manual");
            var localMobs = list(siteType, localSites.getFirst(), "mobs");
            var remoteMobs = list(siteType, sites.getFirst(), "mobs");
            // 未完了は初期位置で計上、登録失敗と削除済みは除外。型上限は別ワールドも含む。
            manual.add(spawn(local, ORIGIN, new CompletableFuture<>(), false));
            manual.add(spawn(third, ORIGIN, new CompletableFuture<>(), false));
            remoteMobs.add(spawn(remote, ORIGIN, new CompletableFuture<>(), false));
            localMobs.add(spawn(local, ORIGIN.add(6, 0, 0), new CompletableFuture<>(), false));
            localMobs.add(spawn(local, ORIGIN.add(7, 0, 0), new CompletableFuture<>(), false));
            localMobs.add(spawn(local, ORIGIN, CompletableFuture.failedFuture(new IllegalStateException("fixture")), false));
            localMobs.add(spawn(local, ORIGIN, new CompletableFuture<>(), true));

            for (var target : sites) {
                assertEquals(referenceNearby(target, sites, manual), nearby.invoke(mobs, target));
            }
            assertEquals(2L, nearby.invoke(mobs, localSites.getFirst()));
            assertEquals(5L, population.invoke(mobs, "fixture"));

            // 登録直後は別サイトへの出現判定でも即座に上限へ反映される。
            list(siteType, localSites.getLast(), "mobs").add(spawn(local, ORIGIN, new CompletableFuture<>(), false));
            assertEquals(3L, nearby.invoke(mobs, localSites.getFirst()));
            assertEquals(referenceNearby(localSites.getFirst(), sites, manual), nearby.invoke(mobs, localSites.getFirst()));
            assertEquals(6L, population.invoke(mobs, "fixture"));
        } finally {
            manager.unregisterInstance(local);
            manager.unregisterInstance(remote);
            manager.unregisterInstance(third);
        }
    }

    @Test public void publicationRebuildsBucketsAndKeepsOnlyMobsAtUnchangedSites() throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var before = manager.createInstanceContainer();
        var after = manager.createInstanceContainer();
        var moved = new MobMaster.Placement("moved", before, ORIGIN, SPAWNER);
        var staying = new MobMaster.Placement("staying", after, ORIGIN, SPAWNER);
        try (var mobs = new CombatMobs(List.of(moved, staying), p -> true, p -> CombatDefense.NONE)) {
            var oldSites = list(CombatMobs.class, mobs, "sites");
            var siteType = oldSites.getFirst().getClass();
            var oldMobs = list(siteType, oldSites.getFirst(), "mobs");
            oldMobs.add(spawn(before, ORIGIN, new CompletableFuture<>(), false));
            list(siteType, oldSites.getLast(), "mobs").add(spawn(after, ORIGIN, new CompletableFuture<>(), false));

            var rebound = new MobMaster.Placement(moved.id(), after, ORIGIN, SPAWNER);
            var snapshot = new MobMaster.Snapshot(Map.of(), Map.of(), List.of(staying, rebound), false);
            var type = Class.forName(CombatMobs.class.getName() + "$PlacementUpdate");
            var ctor = type.getDeclaredConstructor(long.class, long.class, MobMaster.Snapshot.class, JsonObject.class);
            ctor.setAccessible(true);
            var update = ctor.newInstance(1L, 1L, snapshot, null);
            var publish = CombatMobs.class.getDeclaredMethod("publish", type, JsonObject.class);
            publish.setAccessible(true);
            publish.invoke(mobs, update, null);

            var newSites = list(CombatMobs.class, mobs, "sites");
            assertSame(oldSites.getLast(), newSites.getFirst());
            assertEquals(List.of(), oldMobs);
            var groupsField = CombatMobs.class.getDeclaredField("sitesByInstance");
            groupsField.setAccessible(true);
            assertEquals(Map.of(after, newSites), groupsField.get(mobs));
            var nearby = CombatMobs.class.getDeclaredMethod("nearby", siteType);
            nearby.setAccessible(true);
            assertEquals(1L, nearby.invoke(mobs, newSites.getLast()));
        } finally {
            manager.unregisterInstance(before);
            manager.unregisterInstance(after);
        }
    }

    private static long referenceNearby(Object target, List<?> sites, List<?> manual) throws ReflectiveOperationException {
        var placement = placement(target);
        var candidates = new ArrayList<Object>();
        for (var spawned : manual) {
            if (access(spawned, "instance") == placement.instance()) candidates.add(spawned);
        }
        for (var site : sites) {
            if (placement(site).instance() == placement.instance()) {
                candidates.addAll(list(site.getClass(), site, "mobs"));
            }
        }
        long count = 0;
        for (var spawned : candidates) {
            if ((boolean) access(spawned, "counted")
                    && ((Pos) access(spawned, "position")).distanceSquared(placement.origin()) <= 36
                    && ++count == SPAWNER.nearbyLimit()) break;
        }
        return count;
    }

    private static Object spawn(Instance instance, Pos pos, CompletableFuture<Void> registration, boolean removed)
            throws ReflectiveOperationException {
        var spec = new MobMaster.Definition("fixture", 1, EntityType.PIG, Component.text("fixture"),
                20, CombatDefense.NONE, new MobMaster.Behavior(8, 10, 12, true, 100),
                new MobMaster.Offense(NormalAttack.Kind.MELEE, 5, 100, 0, 1, 2.5, 4));
        var field = new MobMaster.FieldDefinition(spec, "ENEMY", 0, new JsonObject(),
                new MobMaster.FieldDrops(List.of(), null, 0, 0), null, false);
        var mob = new CombatMob(field, pos, p -> true, p -> CombatDefense.NONE);
        if (removed) mob.remove();
        var type = Class.forName(CombatMobs.class.getName() + "$Spawned");
        Constructor<?> ctor = type.getDeclaredConstructor(CombatMob.class, Instance.class, Pos.class, CompletableFuture.class);
        ctor.setAccessible(true);
        return ctor.newInstance(mob, instance, pos, registration);
    }

    private static MobMaster.Placement placement(Object site) throws ReflectiveOperationException {
        Field field = site.getClass().getDeclaredField("placement");
        field.setAccessible(true);
        return (MobMaster.Placement) field.get(site);
    }

    private static Object access(Object target, String name) throws ReflectiveOperationException {
        Method method = target.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        return method.invoke(target);
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Class<?> owner, Object instance, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return (List<Object>) field.get(instance);
    }
}
