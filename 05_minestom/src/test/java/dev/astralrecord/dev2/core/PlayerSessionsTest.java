package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

public class PlayerSessionsTest {
    @Test
    public void disconnectQueuesBehindAcceptedWorkEvenWhenQueueIsFull() throws Exception {
        PlayerSessions sessions = new PlayerSessions();
        var connection = new PlayerSessions.Session();
        var gate = new CountDownLatch(1);
        var sequence = new ArrayList<Integer>();
        UUID id = UUID.randomUUID();
        try {
            assertTrue(
                    sessions.submit(
                            connection,
                            () -> {
                                try {
                                    if (!gate.await(5, TimeUnit.SECONDS))
                                        throw new AssertionError("受付処理の期限超過");
                                } catch (InterruptedException interrupted) {
                                    Thread.currentThread().interrupt();
                                    throw new AssertionError(interrupted);
                                }
                                sequence.add(0);
                            }));
            for (int i = 1; i <= 7; i++) {
                final int value = i;
                assertTrue(
                        sessions.submit(
                                connection,
                                () -> {
                                    sequence.add(value);
                                    if (value == 3)
                                        throw new IllegalStateException("失敗した操作より後も保存キューは進む");
                                }));
            }
            assertFalse(sessions.submit(connection, () -> fail("キュー上限を超えた操作")));
            var done = sessions.finish(connection, () -> sequence.add(8));
            sessions.trackDeparture(id, done);
            assertFalse(done.isDone());
            CompletableFuture<Void> rejoin =
                    CompletableFuture.runAsync(() -> sessions.awaitPriorDeparture(id));
            gate.countDown();
            done.get(5, TimeUnit.SECONDS);
            rejoin.get(5, TimeUnit.SECONDS);
            assertEquals(List.of(0, 1, 2, 3, 4, 5, 6, 7, 8), sequence);
        } finally {
            gate.countDown();
            sessions.shutdown(ignored -> CompletableFuture.completedFuture(null));
        }
    }
}
