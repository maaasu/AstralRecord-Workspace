package dev.astralrecord.server.feature.world.stellaseed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.minestom.server.MinecraftServer;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.world.DimensionType;
import org.junit.jupiter.api.Test;

final class StellaSeedInitIsolationTest {
    @Test
    void acquireInitPermitLimitsConcurrencyAndNotifiesWaiters() throws Exception {
        Semaphore permits = new Semaphore(StellaSeedWorlds.MAX_CONCURRENT_INITIALIZATIONS, true);
        assertEquals(2, StellaSeedWorlds.MAX_CONCURRENT_INITIALIZATIONS);

        AtomicBoolean waited = new AtomicBoolean();
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        AtomicReference<Throwable> workerFailure = new AtomicReference<>();
        CountDownLatch twoRunning = new CountDownLatch(2);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch thirdFinished = new CountDownLatch(1);

        Runnable worker = () -> {
            try {
                assertTrue(StellaSeedWorlds.acquireInitPermit(permits, null));
                try {
                    int now = active.incrementAndGet();
                    maxActive.accumulateAndGet(now, Math::max);
                    twoRunning.countDown();
                    assertTrue(releaseFirst.await(5, TimeUnit.SECONDS));
                } finally {
                    active.decrementAndGet();
                    permits.release();
                }
            } catch (Throwable failure) {
                workerFailure.compareAndSet(null, failure);
            }
        };

        Thread t1 = Thread.ofVirtual().start(worker);
        Thread t2 = Thread.ofVirtual().start(worker);
        assertTrue(twoRunning.await(5, TimeUnit.SECONDS));

        Thread t3 = Thread.ofVirtual().start(() -> {
            try {
                assertTrue(StellaSeedWorlds.acquireInitPermit(permits, () -> waited.set(true)));
                try {
                    int now = active.incrementAndGet();
                    maxActive.accumulateAndGet(now, Math::max);
                } finally {
                    active.decrementAndGet();
                    permits.release();
                }
            } catch (Throwable failure) {
                workerFailure.compareAndSet(null, failure);
            } finally {
                thirdFinished.countDown();
            }
        });

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!waited.get() && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertTrue(waited.get(), "3rd concurrent initializer should enter waiting state");

        releaseFirst.countDown();
        assertTrue(thirdFinished.await(5, TimeUnit.SECONDS));
        t1.join(5000);
        t2.join(5000);
        t3.join(5000);
        assertNull(workerFailure.get(), () -> "Worker failure: " + workerFailure.get());
        assertEquals(StellaSeedWorlds.MAX_CONCURRENT_INITIALIZATIONS, maxActive.get());
        assertEquals(StellaSeedWorlds.MAX_CONCURRENT_INITIALIZATIONS, permits.availablePermits());
    }

    @Test
    void acquireInitPermitRestoresInterruptFlagAndDoesNotConsumePermit() throws Exception {
        Semaphore permits = new Semaphore(0, true);
        AtomicBoolean waiting = new AtomicBoolean();
        AtomicBoolean acquired = new AtomicBoolean(true);
        AtomicBoolean interruptPreserved = new AtomicBoolean();

        Thread waiter = Thread.ofVirtual().start(() -> {
            acquired.set(StellaSeedWorlds.acquireInitPermit(permits, () -> waiting.set(true)));
            interruptPreserved.set(Thread.currentThread().isInterrupted());
        });

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!waiting.get() && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertTrue(waiting.get());
        waiter.interrupt();
        waiter.join(5000);

        assertFalse(acquired.get());
        assertTrue(interruptPreserved.get());
        assertEquals(0, permits.availablePermits());
    }

    @Test
    void unregisteredInstanceCanPreloadChunksAndRegisterCleanly() {
        if (MinecraftServer.process() == null) {
            MinecraftServer.init();
        }
        InstanceContainer instance = new InstanceContainer(UUID.randomUUID(), DimensionType.OVERWORLD);
        try {
            assertFalse(instance.isRegistered());
            instance.enableAutoChunkLoad(false);
            var chunk = instance.loadChunk(0, 0).join();
            assertNotNull(chunk);
            instance.setBlock(0, 64, 0, Block.STONE);
            assertEquals(Block.STONE, instance.getBlock(0, 64, 0));

            MinecraftServer.getInstanceManager().registerInstance(instance);
            assertTrue(instance.isRegistered());
            assertEquals(Block.STONE, instance.getBlock(0, 64, 0));
        } finally {
            if (instance.isRegistered()) {
                MinecraftServer.getInstanceManager().unregisterInstance(instance);
            }
        }
    }

    @Test
    void startScriptEnablesGenerationalZgc() throws Exception {
        Path script = Path.of("Start-Minestom.ps1");
        if (!Files.exists(script)) {
            script = Path.of("05_minestom", "Start-Minestom.ps1");
        }
        String content = Files.readString(script, StandardCharsets.UTF_8);
        assertTrue(content.contains("'-XX:+UseZGC'"), "Start-Minestom.ps1 should enable -XX:+UseZGC");
    }
}
