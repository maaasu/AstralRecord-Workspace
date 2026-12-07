package dev.astralrecord.dev2.core;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.concurrent.CompletionException;
import org.junit.Test;
import static org.junit.Assert.*;

public final class ChallengeCatalogShutdownTest {
    @Test public void shutdownSuppressesOnlyTheLookupThatItInterrupted() {
        var interruption = new IOException("request interrupted", new InterruptedException());
        assertTrue(ChallengeActions.catalogCancellation(true, interruption));
        assertTrue(ChallengeActions.catalogCancellation(true, new CompletionException(interruption)));
        assertFalse(ChallengeActions.catalogCancellation(false, interruption));
        assertFalse(ChallengeActions.catalogCancellation(true, new SocketTimeoutException("request timed out")));
        assertFalse(ChallengeActions.catalogCancellation(true, new IOException("API response was invalid")));
    }
}
