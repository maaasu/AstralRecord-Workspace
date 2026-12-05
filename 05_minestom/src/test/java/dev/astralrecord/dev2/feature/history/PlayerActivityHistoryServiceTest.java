package dev.astralrecord.dev2.feature.history;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.history.PlayerActivityHistoryService.*;
import org.junit.Test;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class PlayerActivityHistoryServiceTest {
    private static final Instant START = Instant.parse("2026-11-11T14:15:00Z");
    private static final Instant END = START.plusSeconds(17).plusNanos(1);
    private static final ActivityPlayerSnapshot PLAYER = new ActivityPlayerSnapshot(id(1), id(2), "Mcid", "キャラ");
    private static final ActivityPlayerSnapshot OTHER = new ActivityPlayerSnapshot(id(3), id(4), "Other", "相手");

    private static UUID id(long number) {
        return new UUID(0, number);
    }

    @Test public void serializesAllSixPaperEventsIncludingExplicitUnknownDistance() {
        var batch = new ActivityBatch(id(20), List.of(
                new IpObservationEvent(id(10), END, "2001:db8::1", PLAYER),
                new TradeEvent(id(11), END, PLAYER, OTHER, List.of(new TradeItem("ore", "原石", 12)), 7),
                new DungeonClearEvent(id(12), "ruins", "遺跡", START, END,
                        List.of(new DungeonParticipant(PLAYER, null, 0))),
                new BossClearEvent(id(13), "boss", "時計", START, END,
                        List.of(new BossParticipant(OTHER, 12.375, 2))),
                new MobDamageSummaryEvent(id(14), "wolf", "狼", START, START.plusSeconds(60), PLAYER, 4.25, 3),
                new MobPlayerDeathEvent(id(15), END, "wolf", "狼", PLAYER)));
        String expected = """
                {
                  "batchId":"00000000-0000-0000-0000-000000000014",
                  "ipObservations":[{"eventId":"00000000-0000-0000-0000-00000000000a","observedAt":"END","globalIp":"2001:db8::1","player":PLAYER}],
                  "trades":[{"eventId":"00000000-0000-0000-0000-00000000000b","completedAt":"END","source":PLAYER,"destination":OTHER,
                    "items":[{"itemId":"ore","itemName":"原石","quantity":12}],"gold":7}],
                  "dungeonClears":[{"eventId":"00000000-0000-0000-0000-00000000000c","dungeonId":"ruins","dungeonName":"遺跡","startedAt":"START","clearedAt":"END",
                    "participants":[{"player":PLAYER,"distanceMeters":null,"movementSampleCount":0}]}],
                  "bossClears":[{"eventId":"00000000-0000-0000-0000-00000000000d","bossId":"boss","bossName":"時計","startedAt":"START","clearedAt":"END",
                    "participants":[{"player":OTHER,"damageDealt":12.375,"deathCount":2}]}],
                  "mobDamageSummaries":[{"eventId":"00000000-0000-0000-0000-00000000000e","mobId":"wolf","mobName":"狼","windowStartedAt":"START",
                    "windowEndedAt":"2026-11-11T14:16:00Z","victim":PLAYER,"damage":4.25,"hitCount":3}],
                  "mobPlayerDeaths":[{"eventId":"00000000-0000-0000-0000-00000000000f","occurredAt":"END","mobId":"wolf","mobName":"狼","victim":PLAYER}]
                }
                """.replace("START", "2026-11-11T14:15:00Z").replace("END", "2026-11-11T14:15:17.000000001Z")
                .replace("PLAYER", """
                        {"userUuid":"00000000-0000-0000-0000-000000000001","accountId":"00000000-0000-0000-0000-000000000002",
                         "mcid":"Mcid","accountName":"キャラ"}""")
                .replace("OTHER", """
                        {"userUuid":"00000000-0000-0000-0000-000000000003","accountId":"00000000-0000-0000-0000-000000000004",
                         "mcid":"Other","accountName":"相手"}""");
        assertEquals(JsonParser.parseString(expected), batch.toJson());
    }

    @Test public void retriesUnchangedBatchAfterBackoffAndKeepsNewEventsSeparate() throws Exception {
        for (int failure : List.of(408, 429, 500, 503, 599, -1)) {
            var sent = new ArrayList<JsonObject>();
            try (Harness h = new Harness(batch -> {
                sent.add(batch);
                if (sent.size() != 1) return 200;
                if (failure < 0) throw new IOException("応答切断");
                return failure;
            })) {
                h.ip();
                h.flush();
                h.ip();
                h.clock.advance(59);
                h.flush();
                assertEquals(1, sent.size());
                h.clock.advance(1);
                h.flush();
                assertEquals(3, sent.size());
                assertEquals(sent.getFirst(), sent.get(1));
                assertNotEquals(sent.getFirst().get("batchId"), sent.get(2).get("batchId"));
                assertEquals(1, sent.get(2).getAsJsonArray("ipObservations").size());
                h.flush();
                assertEquals(3, sent.size());
            }
        }
    }

    @Test public void permanentHttpErrorsDiscardOnlyRejectedBatch() throws Exception {
        for (int rejected : List.of(400, 401, 403, 404, 409, 422)) {
            var sent = new ArrayList<JsonObject>();
            try (Harness h = new Harness(batch -> {
                sent.add(batch);
                return sent.size() == 1 ? rejected : 200;
            })) {
                h.ip();
                h.flush();
                h.ip();
                h.flush();
                assertEquals(2, sent.size());
                assertNotEquals(sent.get(0), sent.get(1));
                assertEquals(1, sent.get(1).getAsJsonArray("ipObservations").size());
            }
        }
    }

    @Test public void sumsOnlyPositiveHitsWithinMobAccountAndMinuteAndFlushesCurrentWindowOnStop() throws Exception {
        var sent = new ArrayList<JsonObject>();
        try (Harness h = new Harness(batch -> { sent.add(batch); return 200; })) {
            h.service.recordMobDamage("wolf", "狼", PLAYER, 0, true, START);
            h.service.recordMobDamage("wolf", "狼", PLAYER, 2, false, START.plusSeconds(2));
            h.service.recordMobDamage("wolf", "狼", PLAYER, 1.25, true, START.plusSeconds(59));
            h.service.recordMobDamage("wolf", "狼", OTHER, 3, false, START.plusSeconds(59));
            h.service.recordMobDamage("bat", "蝙蝠", PLAYER, 5, false, START.plusSeconds(59));
            h.flush();
            assertEquals(1, sent.getFirst().getAsJsonArray("mobPlayerDeaths").size());
            assertEquals(0, sent.getFirst().getAsJsonArray("mobDamageSummaries").size());
            h.clock.advance(60);
            h.service.recordMobDamage("wolf", "狼", PLAYER, 4, false, START.plusSeconds(60));
            h.flush();
            var summaries = sent.get(1).getAsJsonArray("mobDamageSummaries");
            assertEquals(3, summaries.size());
            var wolf = summaries.asList().stream().map(e -> e.getAsJsonObject())
                    .filter(e -> e.get("mobId").getAsString().equals("wolf"))
                    .filter(e -> e.getAsJsonObject("victim").get("mcid").getAsString().equals("Mcid"))
                    .findFirst().orElseThrow();
            assertEquals(3.25, wolf.get("damage").getAsDouble(), 0);
            assertEquals(2, wolf.get("hitCount").getAsInt());
            assertEquals(START.toString(), wolf.get("windowStartedAt").getAsString());
            assertEquals(START.plusSeconds(60).toString(), wolf.get("windowEndedAt").getAsString());
        }
        var finalWindow = sent.get(2).getAsJsonArray("mobDamageSummaries");
        assertEquals(1, finalWindow.size());
        assertEquals(4, finalWindow.get(0).getAsJsonObject().get("damage").getAsDouble(), 0);
    }

    @Test(timeout = 90000) public void dropsNewestEventsWhenQueueIsFullAndDoesNotBlockTheProducer() throws Exception {
        var gate = new CompletableFuture<Void>();
        var done = new CountDownLatch(10);
        var sent = new ArrayList<JsonObject>();
        var senderThread = new AtomicReference<Thread>();
        try (Harness h = new Harness(batch -> {
            senderThread.set(Thread.currentThread());
            sent.add(batch);
            done.countDown();
            return 200;
        })) {
            h.worker.execute(gate::join);
            try {
                for (int i = 0; i < 10_005; i++) {
                    h.service.recordTrade(id(i + 1), END, PLAYER, OTHER, List.of(), i);
                }
            } finally {
                gate.complete(null);
            }
            assertTrue(done.await(60, TimeUnit.SECONDS));
            h.flush();
            assertNotSame(Thread.currentThread(), senderThread.get());
            assertEquals(10, sent.size());
            for (int i = 0; i < 10; i++) {
                var trades = sent.get(i).getAsJsonArray("trades");
                assertEquals(1_000, trades.size());
                assertEquals(i * 1_000, trades.get(0).getAsJsonObject().get("gold").getAsInt());
                assertEquals((i + 1) * 1_000 - 1, trades.get(999).getAsJsonObject().get("gold").getAsInt());
            }
        }
    }

    @Test public void capsDistinctDamageWindowsButStillAddsHitsToExistingWindows() throws Exception {
        var sent = new ArrayList<JsonObject>();
        var delivered = new CountDownLatch(10);
        try (Harness h = new Harness(batch -> {
            sent.add(batch);
            delivered.countDown();
            return 200;
        })) {
            for (int i = 0; i < 10_001; i++) {
                h.service.recordMobDamage("mob-" + i, "Mob", PLAYER, 1, false, START);
            }
            h.service.recordMobDamage("mob-0", "Mob", PLAYER, 2, false, START);
            h.clock.advance(60);
            h.flush();
            assertTrue(delivered.await(60, TimeUnit.SECONDS));
        }
        var summaries = sent.stream().flatMap(batch -> batch.getAsJsonArray("mobDamageSummaries").asList().stream())
                .map(e -> e.getAsJsonObject()).toList();
        assertEquals(10_000, summaries.size());
        assertFalse(summaries.stream().anyMatch(e -> "mob-10000".equals(e.get("mobId").getAsString())));
        var first = summaries.stream().filter(e -> "mob-0".equals(e.get("mobId").getAsString())).findFirst().orElseThrow();
        assertEquals(3, first.get("damage").getAsDouble(), 0);
    }

    private static final class Harness implements AutoCloseable {
        final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
        final TestClock clock = new TestClock();
        final PlayerActivityHistoryService service;

        Harness(BatchSender sender) {
            service = new PlayerActivityHistoryService(sender, clock, worker);
            service.start();
        }

        void ip() {
            service.recordIpObservation(PLAYER, "192.0.2.1", clock.instant());
        }

        void flush() throws Exception {
            service.scheduleFlush();
            worker.submit(() -> {}).get(60, TimeUnit.SECONDS);
        }

        @Override public void close() {
            service.stop();
        }
    }

    private static final class TestClock extends Clock {
        private volatile Instant now = START;

        void advance(int seconds) { now = now.plusSeconds(seconds); }
        @Override public Instant instant() { return now; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
    }
}
