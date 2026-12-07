package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class CharacterProfileReadRecoveryTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void selectedCharacterLookupRecoversOne503WithoutRetryingDeniedOrInventoryReads() throws Exception {
        var fixture = new StorageTransportFixture();
        var accountReads = new AtomicInteger();
        var inventoryReads = new AtomicInteger();
        var accountFailures = new AtomicInteger(1);
        var status = new AtomicInteger(503);
        var inventoryFailure = new java.util.concurrent.atomic.AtomicBoolean(false);
        var api = fixture.connect(temp.getRoot().toPath(), request -> {
            assertEquals("GET", request.method());
            var path = request.uri().getPath();
            if (path.equals("/api/Account")) {
                accountReads.incrementAndGet();
                if (accountFailures.getAndDecrement() > 0) return new AstralApi.Reply(status.get(), "{}");
            } else if (path.equals("/api/Inventory")) {
                inventoryReads.incrementAndGet();
                if (inventoryFailure.get()) return new AstralApi.Reply(503, "{}");
            }
            return fixture.send(request);
        });
        var master = StorageTransportFixture.masterData().refresh();
        var loaded = api.loadCharacter(fixture.playerId(), master).state();
        assertEquals(fixture.accountId(), loaded.accountId());
        assertEquals(2, accountReads.get());
        assertEquals(1, inventoryReads.get());

        accountFailures.set(3);
        var outage = assertThrows(IOException.class, () -> api.loadCharacter(fixture.playerId(), master));
        assertTrue(outage.getMessage().contains("HTTP 503"));
        assertEquals(4, accountReads.get());
        assertEquals(1, inventoryReads.get());

        status.set(403);
        assertThrows(IOException.class, () -> api.loadCharacter(fixture.playerId(), master));
        assertEquals(5, accountReads.get());
        assertEquals(1, inventoryReads.get());

        inventoryFailure.set(true);
        assertThrows(IOException.class, () -> api.loadCharacter(fixture.playerId(), master));
        assertEquals(2, inventoryReads.get());
        assertEquals(0, fixture.commitCount());
    }
}
