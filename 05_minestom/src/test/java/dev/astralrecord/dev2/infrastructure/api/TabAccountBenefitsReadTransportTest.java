package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class TabAccountBenefitsReadTransportTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void tabReadsTheAuthenticatedAccountBenefitsRouteWithoutDailyAwardPost() throws Exception {
        var account = UUID.randomUUID();
        var calls = new AtomicInteger();
        var fixture = new StorageTransportFixture();
        var api = fixture.connect(temporary.newFolder().toPath(), request -> {
            var path = request.uri().getPath();
            if (!path.contains("/benefits")) return fixture.send(request);
            calls.incrementAndGet();
            assertEquals("GET", request.method());
            assertEquals("/api/account/" + account + "/benefits", path);
            assertTrue(request.bodyPublisher().isEmpty());
            assertTrue(request.headers().firstValue("X-Api-Key").isPresent());
            return new AstralApi.Reply(200, """
                    {"accountId":"%s","vipTier":"NONE","vipExpiresAt":null,"donerExpiresAt":null,
                     "astralderExpiresAt":null,"instancePriorityUses":0}
                    """.formatted(account));
        });
        var reply = api.loadAccountBenefits(account);
        assertEquals(account.toString(), reply.get("accountId").getAsString());
        assertEquals("NONE", reply.get("vipTier").getAsString());
        assertEquals(1, calls.get());
    }
}
