package dev.astralrecord.dev2.shared.scripts;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.Test;

public final class ScriptRegistryTest {
    private static final ScriptRegistry.Key SKILL = new ScriptRegistry.Key(ScriptRegistry.Kind.SKILL, "cast");
    private static final ScriptRegistry.Key BOSS = new ScriptRegistry.Key(ScriptRegistry.Kind.BOSS, "cast");
    private record Environment(String id) {}
    private record MasterSnapshot(String id) {}

    @Test
    public void bindsMasterAndImmutableEntriesTogether() {
        var required = new HashSet<>(Set.of(SKILL, BOSS));
        var snapshot = new MasterSnapshot("m1");
        var master = new ScriptRegistry.Master<>("m1", snapshot, required);
        required.clear();
        var entries = new HashMap<>(Map.of(SKILL, "castSkill", BOSS, "castBoss"));
        var env = new Environment("first");
        var prepared = new ScriptRegistry.Prepared<>("v1", master, entries, env);
        entries.clear();
        assertThrows(IllegalArgumentException.class,
                () -> new ScriptRegistry.Prepared<>("invalid", master, Map.of(SKILL, "castSkill"), env));
        try (var registry = new ScriptRegistry<MasterSnapshot, Environment>(0, ignore -> {})) {
            assertTrue(registry.publish(0, prepared));
            try (var lease = registry.acquire(BOSS).orElseThrow()) {
                assertSame(snapshot, lease.prepared().master().snapshot());
                assertEquals("castSkill", lease.prepared().entries().get(SKILL));
                assertEquals("castBoss", lease.prepared().entries().get(BOSS));
                assertSame(env, lease.prepared().environment());
            }
        }
    }

    @Test
    public void runsPinnedTasksOnOldGenerationAfterUpdateAndEviction() {
        var disposed = new ArrayList<String>();
        try (var registry = new ScriptRegistry<MasterSnapshot, Environment>(0, env -> disposed.add(env.id()))) {
            assertTrue(registry.publish(0, candidate("v1", "m1")));
            var old = registry.acquire(SKILL).orElseThrow();
            assertTrue(registry.publish(1, candidate("v2", "m2")));
            try (var current = registry.acquire(SKILL).orElseThrow()) {
                assertEquals("m2", current.prepared().master().snapshot().id());
                assertEquals("v2", current.prepared().version());
            }
            var deferred = old.fork();
            old.close();
            old.close();
            assertThrows(IllegalStateException.class, old::prepared);
            assertTrue(disposed.isEmpty());
            assertEquals("m1", deferred.prepared().master().snapshot().id());
            assertEquals("v1", deferred.prepared().version());
            deferred.close();
            assertEquals(List.of("v1"), disposed);
        }
        assertEquals(List.of("v1", "v2"), disposed);
    }

    @Test
    public void rollsBackOnlyRetainedHistoryForSameMaster() {
        var disposed = new ArrayList<String>();
        try (var registry = new ScriptRegistry<MasterSnapshot, Environment>(2, env -> disposed.add(env.id()))) {
            assertTrue(registry.publish(0, candidate("v1", "m1")));
            assertTrue(registry.publish(1, candidate("v2", "m2")));
            assertTrue(registry.publish(2, candidate("v3", "m2")));
            assertFalse(registry.rollback(3, "v1", "m2"));
            assertFalse(registry.rollback(2, "v2", "m2"));
            assertTrue(registry.rollback(3, "v2", "m2"));
            assertEquals(new ScriptRegistry.State(4, "v2", "m2", List.of("v3", "v1")), registry.state());
            assertTrue(registry.publish(4, candidate("v4", "m2")));
            assertEquals(List.of("v1"), disposed);
            assertFalse(registry.rollback(5, "v1", "m2"));
        }
        assertEquals(List.of("v1", "v4", "v2", "v3"), disposed);
    }

    @Test
    public void rollbackCannotRestoreOldRequirementsUnderSameMasterRevision() {
        try (var registry = new ScriptRegistry<MasterSnapshot, Environment>(1, ignore -> {})) {
            assertTrue(registry.publish(0, candidate("v1", "m1")));
            var snapshot = new MasterSnapshot("m1");
            assertTrue(registry.publish(1, new ScriptRegistry.Prepared<>("v2",
                    new ScriptRegistry.Master<>("m1", snapshot, Set.of(SKILL, BOSS)),
                    Map.of(SKILL, "castSkill", BOSS, "castBoss"), new Environment("v2"))));
            assertFalse(registry.rollback(2, "v1", "m1"));
            assertEquals("v2", registry.state().version());
        }
    }

    @Test
    public void retirementCallbackDoesNotHoldRegistryLock() throws Exception {
        var entered = new CountDownLatch(1);
        var finished = new CountDownLatch(1);
        try (var registry = new ScriptRegistry<MasterSnapshot, Environment>(0, environment -> {
            if (!environment.id().equals("v1")) return;
            entered.countDown();
            try {
                if (!finished.await(5, TimeUnit.SECONDS)) throw new AssertionError("Timed out");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
        }); var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            assertTrue(registry.publish(0, candidate("v1", "m1")));
            var published = executor.submit(() -> registry.publish(1, candidate("v2", "m2")));
            try {
                assertTrue(entered.await(3, TimeUnit.SECONDS));
                var acquired = executor.submit(() -> {
                    try (var use = registry.acquire(SKILL).orElseThrow()) {
                        return use.prepared().version();
                    }
                });
                assertEquals("v2", acquired.get(2, TimeUnit.SECONDS));
            } finally {
                finished.countDown();
            }
            assertTrue(published.get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    public void branchesFromOneGenerationCannotBothPublish() throws Exception {
        var disposed = new ArrayList<String>();
        try (var registry = new ScriptRegistry<MasterSnapshot, Environment>(0, env -> disposed.add(env.id()));
             var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            assertTrue(registry.publish(0, candidate("v1", "m1")));
            var gate = new CountDownLatch(1);
            var first = executor.submit(() -> {
                gate.await();
                return registry.publish(1, candidate("v2", "m2"));
            });
            var second = executor.submit(() -> {
                gate.await();
                return registry.publish(1, candidate("v3", "m3"));
            });
            gate.countDown();
            assertNotEquals(first.get(2, TimeUnit.SECONDS), second.get(2, TimeUnit.SECONDS));
            assertEquals(2, registry.state().publication());
            assertEquals(List.of("v1"), disposed); // 拒否側は所有権を移さない。
        }
    }

    @Test
    public void closeDoesNotDisposePinnedEnvironmentOrMakeFallbackAvailable() {
        var disposed = new ArrayList<String>();
        var registry = new ScriptRegistry<MasterSnapshot, Environment>(5, env -> disposed.add(env.id()));
        assertTrue(registry.publish(0, candidate("v1", "m1")));
        assertTrue(registry.acquire(BOSS).isEmpty());
        var pin = registry.acquire(SKILL).orElseThrow();
        registry.close();
        assertTrue(disposed.isEmpty());
        assertTrue(registry.acquire(SKILL).isEmpty());
        assertFalse(registry.publish(1, candidate("v2", "m1")));
        assertThrows(IllegalStateException.class, pin::fork);
        assertEquals("v1", pin.prepared().version());
        pin.close();
        registry.close();
        assertEquals(List.of("v1"), disposed);
    }

    private static ScriptRegistry.Prepared<MasterSnapshot, Environment> candidate(String version, String master) {
        return new ScriptRegistry.Prepared<>(version,
                new ScriptRegistry.Master<>(master, new MasterSnapshot(master), Set.of(SKILL)),
                Map.of(SKILL, "castSkill"), new Environment(version));
    }
}
