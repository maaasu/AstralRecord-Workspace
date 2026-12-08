package dev.astralrecord.dev2.infrastructure.api;

import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;

public final class WebLoginTransportFixture {
    public final AtomicInteger requests = new AtomicInteger();
    public final CountDownLatch requested = new CountDownLatch(1);
    public final CountDownLatch release = new CountDownLatch(1);

    public AstralApi connect(Path root, UUID expectedPlayer) throws IOException {
        var delegate = new StorageTransportFixture();
        return delegate.connect(root, http -> {
            if (!http.uri().getPath().equals("/api/web-auth/challenges")) return delegate.send(http);
            assertEquals("POST", http.method());
            assertEquals(expectedPlayer.toString(), CharacterRuntimeFixtureTest.body(http).get("userUuid").getAsString());
            int number = requests.incrementAndGet();
            requested.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("web login fixture timed out");
            return new AstralApi.Reply(201, """
                    {"challengeId":"%s","loginCode":"FIXTURE-CODE-%d","expiresAt":"2030-01-01T00:00:00Z",
                     "loginUrl":"https://example.invalid"}
                    """.formatted(UUID.randomUUID(), number));
        });
    }
}
