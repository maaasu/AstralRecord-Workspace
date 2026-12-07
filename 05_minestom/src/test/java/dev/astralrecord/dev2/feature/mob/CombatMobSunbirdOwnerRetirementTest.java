package dev.astralrecord.dev2.feature.mob;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import net.minestom.server.MinecraftServer;
import net.minestom.server.ServerProcess;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.event.entity.EntityDeathEvent;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.event.instance.AddEntityToInstanceEvent;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.world.DimensionType;
import org.junit.Test;

public class CombatMobSunbirdOwnerRetirementTest {
    private static final Pos POS = new Pos(8, 70, 8);

    @Test(timeout = 20_000) public void managedPhaseDoesNotConsumeShieldOrApplyNativeDamage() throws Exception {
        try (var fixture = new Fixture(false, true, "fixture_managed_phase")) {
            var mob = fixture.mob;
            assertTrue(mob.canBeAttackedBy(null));
            float before = mob.getHealth();
            fixture.immune.set(true);
            assertFalse(mob.canBeAttackedBy(null));
            assertEquals(new CombatMob.ShieldPortion(0d, 0d), mob.absorbShield(20d, 1d));
            assertFalse(mob.damage(Damage.fromEntity(mob, 20f)));
            assertEquals(before, mob.getHealth(), 0f);

            fixture.immune.set(false);
            assertTrue(mob.canBeAttackedBy(null));
            assertEquals(new CombatMob.ShieldPortion(10d, 10d), mob.absorbShield(20d, 1d));
        }
    }

    @Test(timeout = 20_000) public void externalRetirementDispatchesToTheOwnerAndNeverRecordsANativeDefeat() throws Exception {
        try (var fixture = new Fixture(false, true)) {
            var mob = fixture.mob;
            var one = mob.retireManagedFightOnOwner().toCompletableFuture();
            var two = mob.retireManagedFightOnOwner().toCompletableFuture();
            assertFalse(mob.isRemoved());
            assertFalse(one.isDone());
            assertFalse(two.isDone());
            fixture.drive(() -> one.isDone() && two.isDone());
            assertNull(one.join());
            assertNull(two.join());
            assertTrue(mob.isRemoved());
            assertNull(mob.getInstance());
            assertEquals(0, fixture.deaths.get());
            assertEquals(1, fixture.closes.get());
            assertNotSame(Thread.currentThread(), fixture.closedBy.get());
            assertNull(mob.retireManagedFightOnOwner().toCompletableFuture().join());
        }
    }

    @Test(timeout = 20_000) public void normalDeathDoesNotReleaseUntilActualRemovalAndReceiptSurvivesStoppedScheduler() throws Exception {
        try (var fixture = new Fixture(false, true)) {
            var mob = fixture.mob;
            // This test deliberately calls from the coordinator, not the entity owner.
            mob.kill();
            assertFalse(mob.isDead());
            fixture.drive(mob::isDead);
            assertFalse(mob.isRemoved());
            assertEquals(1, fixture.deaths.get());
            assertEquals(1, fixture.closes.get());
            assertNotSame(Thread.currentThread(), fixture.closedBy.get());
            var removed = new CompletableFuture<Void>();
            mob.scheduler().scheduleNextTick(() -> {
                mob.remove();
                removed.complete(null);
            });
            fixture.drive(removed::isDone);
            assertTrue(mob.isRemoved());
            assertNull(mob.retireManagedFightOnOwner().toCompletableFuture().get(1, TimeUnit.SECONDS));
            assertEquals(1, fixture.closes.get());
            assertEquals(1, fixture.deaths.get());
        }
    }

    @Test(timeout = 20_000) public void failedControllerCloseCannotBeReplacedByASuccessfulPhysicalReceipt() throws Exception {
        try (var fixture = new Fixture(true, true)) {
            var receipt = fixture.mob.retireManagedFightOnOwner().toCompletableFuture();
            fixture.drive(receipt::isDone);
            assertTrue(fixture.mob.isRemoved());
            assertEquals(1, fixture.closes.get());
            assertSame(fixture.failure, assertThrows(CompletionException.class, receipt::join).getCause());
            assertTrue(fixture.mob.retireManagedFightOnOwner().toCompletableFuture().isCompletedExceptionally());
        }
    }

    @Test(timeout = 20_000) public void theLegacyRouteDoesNotAcquireAnOwnerReceiptAndRemovalIsUnchanged() throws Exception {
        try (var fixture = new Fixture(false, false)) {
            assertTrue(fixture.mob.retireManagedFightOnOwner().toCompletableFuture().isCompletedExceptionally());
            var mob = fixture.mob;
            float maximum = mob.getHealth();
            mob.setHealth(maximum - 10);
            assertEquals(maximum - 10, mob.getHealth(), 0);
            mob.kill(); // Unattached legacy route remains synchronous.
            assertTrue(mob.isDead());
            assertEquals(1, fixture.deaths.get());
            mob.remove();
            assertTrue(mob.isRemoved());
            assertEquals(0, fixture.closes.get());
        }
    }

    @Test(timeout = 20_000) public void anotherTrustedChallengeIdUsesTheSameOwnerLifecycle() throws Exception {
        try (var fixture = new Fixture(false, true, "another_boss_fixture")) {
            assertEquals("another_boss_fixture", fixture.mob.mobId());
            var receipt = fixture.mob.retireManagedFightOnOwner().toCompletableFuture();
            fixture.drive(receipt::isDone);
            assertNull(receipt.join());
            assertEquals(1, fixture.closes.get());
            assertEquals(0, fixture.deaths.get());
        }
    }

    @Test(timeout = 20_000) public void failedManagedThinkDoesNotKillOrReturnToNativeCombat() throws Exception {
        try (var fixture = new Fixture(false, true)) {
            float hp = fixture.mob.getHealth();
            fixture.tickFailure.set(new IllegalStateException("fixture think failed"));
            fixture.drive(() -> fixture.reported.get() != null);
            assertSame(fixture.tickFailure.get(), fixture.reported.get());
            assertFalse(fixture.mob.isDead());
            assertFalse(fixture.mob.damage(Damage.fromEntity(fixture.mob, 20f)));
            assertEquals(hp, fixture.mob.getHealth(), 0);
            assertEquals(0, fixture.deaths.get());
            assertEquals(1, fixture.closes.get());
            var receipt = fixture.mob.retireManagedFightOnOwner().toCompletableFuture();
            fixture.drive(receipt::isDone);
            assertNull(receipt.join());
            assertEquals(1, fixture.closes.get());
        }
    }

    @Test(timeout = 20_000) public void cancelBeforeOwnerAssignmentFailsImmediatelyAndLatePlacementCannotResumeCombat() throws Exception {
        try (var fixture = new Fixture(false, true, "midgard_savanna_sunbird", false)) {
            var mob = fixture.mob;
            assertNull(mob.getInstance());
            assertNull(mob.acquirable().assignedThread());
            assertTrue(mob.acquirable().isLocal()); // Minestom treats the creator as local, not a tick owner.
            var receipt = mob.retireManagedFightOnOwner().toCompletableFuture();
            assertTrue(receipt.isCompletedExceptionally());
            assertTrue(assertThrows(CompletionException.class, receipt::join).getCause().getMessage().contains("未割当"));
            assertEquals(0, fixture.closes.get());
            assertFalse(mob.isRemoved());

            // A late successful placement still must not activate the cancelled encounter.
            mob.setInstance(fixture.world, POS).join();
            fixture.drive(() -> mob.acquirable().assignedThread() != null);
            fixture.process.ticker().tick(System.nanoTime());
            assertEquals(0, fixture.thinks.get());
            assertFalse(mob.damage(Damage.fromEntity(mob, 10f)));
            mob.kill();
            assertFalse(mob.isDead());
            assertEquals(0, fixture.deaths.get());

            // Explicit operator/owner disposal still runs cleanup, without rewriting the failed acknowledgement.
            mob.scheduler().scheduleNextTick(mob::remove);
            fixture.drive(mob::isRemoved);
            assertEquals(1, fixture.closes.get());
            assertTrue(mob.retireManagedFightOnOwner().toCompletableFuture().isCompletedExceptionally());
        }
    }

    @Test(timeout = 20_000) public void aFailedChunkLoadDoesNotMakeThePartiallySetInstanceAnOwner() throws Exception {
        try (var fixture = new Fixture(false, true, "midgard_savanna_sunbird", false)) {
            var cause = new IllegalStateException("fixture placement chunk failed");
            var rejecting = new InstanceContainer(UUID.randomUUID(), DimensionType.OVERWORLD) {
                @Override public CompletableFuture<Chunk> loadOptionalChunk(int x, int z) {
                    return CompletableFuture.failedFuture(cause);
                }
            };
            fixture.process.instance().registerInstance(rejecting);
            var mob = fixture.mob;
            assertSame(cause, assertThrows(CompletionException.class, () -> mob.setInstance(rejecting, POS).join()).getCause());
            assertSame(rejecting, mob.getInstance()); // Native placement assigns this field before loading chunks.
            assertNull(mob.acquirable().assignedThread());
            assertTrue(mob.retireManagedFightOnOwner().toCompletableFuture().isCompletedExceptionally());
            assertEquals(0, fixture.closes.get());
            assertFalse(mob.isRemoved());
        }
    }

    @Test(timeout = 20_000) public void cancelledNativePlacementDoesNotLeaveAPendingReceipt() throws Exception {
        try (var fixture = new Fixture(false, true, "midgard_savanna_sunbird", false)) {
            fixture.mob.eventNode().addListener(AddEntityToInstanceEvent.class, event -> event.setCancelled(true));
            assertNull(fixture.mob.setInstance(fixture.world, POS));
            assertNull(fixture.mob.getInstance());
            assertTrue(fixture.mob.retireManagedFightOnOwner().toCompletableFuture().isCompletedExceptionally());
            assertEquals(0, fixture.closes.get());
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ServerProcess process = MinecraftServer.updateProcess();
        final CombatMob mob;
        final InstanceContainer world;
        final AtomicBoolean immune = new AtomicBoolean();
        final AtomicInteger closes = new AtomicInteger(), deaths = new AtomicInteger(), thinks = new AtomicInteger();
        final AtomicReference<Thread> closedBy = new AtomicReference<>();
        final AtomicReference<RuntimeException> tickFailure = new AtomicReference<>(), reported = new AtomicReference<>();
        final IllegalStateException failure = new IllegalStateException("fixture cleanup failed");

        Fixture(boolean failClose, boolean install) throws InterruptedException {
            this(failClose, install, "midgard_savanna_sunbird");
        }

        Fixture(boolean failClose, boolean install, String bossId) throws InterruptedException {
            this(failClose, install, bossId, true);
        }

        Fixture(boolean failClose, boolean install, String bossId, boolean place) throws InterruptedException {
            process.dispatcher().start();
            world = process.instance().createInstanceContainer();
            world.loadChunk(POS).join();
            world.enableAutoChunkLoad(false);
            boolean phaseFixture = "fixture_managed_phase".equals(bossId);
            var master = JsonParser.parseString("""
                    {"id":"%s","category":"BOSS","entityType":"PIG","level":1,
                     "baseStats":[{"status":"MAX_HEALTH","value":100},{"status":"MAX_SHIELD","value":%d}]}
                    """.formatted(bossId, phaseFixture ? 10 : 0)).getAsJsonObject();
            mob = CombatMob.challenge(master, 1, POS, player -> phaseFixture, ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
            mob.eventNode().addListener(EntityDeathEvent.class, event -> deaths.incrementAndGet());
            if (install) mob.attachManagedFight(new CombatMob.ManagedMobFight() {
                @Override public void tick(long tick) {
                    thinks.incrementAndGet();
                    var failure = tickFailure.get();
                    if (failure != null) throw failure;
                }
                @Override public boolean immune() { return immune.get(); }
                @Override public void close() {
                    if (!mob.acquirable().isLocal()) throw new IllegalStateException("cleanup escaped owner");
                    closes.incrementAndGet();
                    closedBy.set(Thread.currentThread());
                    if (failClose) throw failure;
                }
            }, reported::set);
            if (place) {
                mob.setInstance(world, POS).join();
                drive(() -> mob.acquirable().assignedThread() != null);
            }
        }

        void drive(BooleanSupplier condition) throws InterruptedException {
            long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
            while (!condition.getAsBoolean() && System.nanoTime() < limit) {
                process.ticker().tick(System.nanoTime());
                Thread.sleep(1);
            }
            assertTrue(condition.getAsBoolean());
        }

        @Override public void close() {
            if (!mob.isRemoved() && mob.acquirable().assignedThread() != null) {
                mob.scheduler().scheduleNextTick(mob::remove);
                try { drive(mob::isRemoved); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            process.stop();
        }
    }
}
