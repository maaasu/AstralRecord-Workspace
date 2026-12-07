package dev.astralrecord.dev2.feature.scripting;

import dev.astralrecord.dev2.feature.scripting.ScriptDeploymentStatus.Candidate;
import dev.astralrecord.dev2.feature.scripting.ScriptDeploymentStatus.Outcome;
import dev.astralrecord.dev2.feature.scripting.ScriptDeploymentStatus.Reason;
import dev.astralrecord.dev2.feature.scripting.ScriptDeploymentStatus.RestVersion;
import dev.astralrecord.dev2.feature.scripting.ScriptDeploymentStatus.Source;
import dev.astralrecord.dev2.feature.scripting.ScriptDeploymentStatus.Version;
import org.junit.Test;

import java.time.Instant;
import java.util.Optional;

import static org.junit.Assert.*;

public class ScriptDeploymentStatusTest {
    private static final Instant T0 = Instant.parse("2026-12-07T00:00:00Z");
    private static final RestVersion FIRST = new RestVersion("32495651-c10f-4170-a96f-76e201426b43", "rest-first");
    private static final RestVersion NEXT = new RestVersion("32495651-c10f-4170-a96f-76e201426b44", "rest-next");
    private static final Version V1 = new Version("a".repeat(64), FIRST);
    private static final Version V2 = new Version("b".repeat(64), NEXT);

    @Test public void readyDoesNotClaimInitialBootWasPublished() {
        var initial = ScriptDeploymentStatus.initial(T0);
        var ready = initial.readyToPublish(T0.plusSeconds(1), Candidate.pair(V1, Source.CURRENT_RECEIPT));
        assertEquals(Outcome.READY_TO_PUBLISH, ready.outcome());
        assertTrue(ready.active().isEmpty());
        assertEquals(V1.manifestFingerprint(), ready.candidate().orElseThrow().manifestFingerprint().orElseThrow());
        assertFalse(ready.structuredLine().contains("active_manifest="));
        var active = ready.published(T0.plusSeconds(2), V1, Source.CURRENT_RECEIPT);
        assertEquals(Outcome.PUBLISHED, active.outcome());
        assertEquals(T0.plusSeconds(2), active.active().orElseThrow().publishedAt());
        assertEquals(Source.CURRENT_RECEIPT, active.active().orElseThrow().source());
        assertTrue(active.candidate().isEmpty());
    }

    @Test public void waitingAndRejectedUpdateRetainExactOldActivePairAndTime() {
        var active = ScriptDeploymentStatus.initial(T0).published(T0, V1, Source.BUNDLED);
        var waiting = active.waitingForPair(T0.plusSeconds(1), Candidate.artifact(V2.manifestFingerprint(), Source.HOT_UPDATE));
        assertEquals(Outcome.WAITING_FOR_PAIR, waiting.outcome());
        assertEquals(Reason.WAITING_FOR_MATCHING_PAIR, waiting.reason());
        assertTrue(waiting.candidate().orElseThrow().rest().isEmpty());

        var ready = waiting.readyToPublish(T0.plusSeconds(2), Candidate.pair(V2, Source.HOT_UPDATE));
        var retained = ready.rejected(T0.plusSeconds(3), Reason.APPROVAL_CHANGED, ready.candidate().orElseThrow());
        assertEquals(Outcome.RETAINED, retained.outcome());
        assertEquals(Reason.APPROVAL_CHANGED, retained.reason());
        assertEquals(T0.plusSeconds(3), retained.observedAt());
        assertSame(active.active().orElseThrow(), waiting.active().orElseThrow());
        assertSame(active.active().orElseThrow(), ready.active().orElseThrow());
        assertSame(active.active().orElseThrow(), retained.active().orElseThrow());
        assertEquals(T0, retained.active().orElseThrow().publishedAt());
        assertTrue(retained.structuredLine().contains("active_manifest=" + V1.manifestFingerprint()));
        assertTrue(retained.structuredLine().contains("candidate_manifest=" + V2.manifestFingerprint()));
        assertTrue(retained.structuredLine().contains("active_rest_generation=" + FIRST.generation()));
        assertTrue(retained.structuredLine().contains("candidate_rest_generation=" + NEXT.generation()));

        var published = retained.published(T0.plusSeconds(4), V2, Source.HOT_UPDATE);
        assertEquals(V2, published.active().orElseThrow().version());
        assertEquals(Source.HOT_UPDATE, published.active().orElseThrow().source());
        assertTrue(published.candidate().isEmpty());
        assertEquals(V1, retained.active().orElseThrow().version());
    }

    @Test public void coldFailureAndAuthorizedFallbackAreDistinct() {
        var failed = ScriptDeploymentStatus.initial(T0)
                .rejected(T0, Reason.NO_AUTHORIZED_BOOT_PAIR, Candidate.unknown());
        assertEquals(Outcome.FAILED, failed.outcome());
        assertTrue(failed.active().isEmpty());
        assertEquals("script_deployment outcome=FAILED reason=NO_AUTHORIZED_BOOT_PAIR at=2026-12-07T00:00:00Z",
                failed.structuredLine());
        var fallback = failed.published(T0.plusSeconds(3), V1, Source.LAST_KNOWN_GOOD);
        assertEquals(Outcome.PUBLISHED, fallback.outcome());
        assertTrue(fallback.structuredLine().contains("active_source=LAST_KNOWN_GOOD"));
        assertTrue(failed.active().isEmpty());
    }

    @Test public void freeFormDataAndInconsistentOutcomesCannotReachStructuredStatus() {
        for (var invalid : new String[] { "../secrets", "hash\naccess_token=secret", "a".repeat(63), "A".repeat(64) })
            assertThrows(IllegalArgumentException.class, () -> Candidate.artifact(invalid, Source.HOT_UPDATE));
        assertThrows(IllegalArgumentException.class, () -> new RestVersion(FIRST.revision(), "dir/file"));
        assertThrows(IllegalArgumentException.class, () -> new RestVersion(FIRST.revision(), "rest\noutcome=FAKE"));
        assertThrows(IllegalArgumentException.class, () -> new RestVersion("not-a-seed-id", FIRST.generation()));
        var initial = ScriptDeploymentStatus.initial(T0);
        assertThrows(IllegalArgumentException.class, () -> initial.readyToPublish(T0, Candidate.unknown()));
        assertThrows(IllegalArgumentException.class, () -> initial.rejected(T0, Reason.NONE, Candidate.unknown()));
        assertThrows(IllegalArgumentException.class, () -> new ScriptDeploymentStatus(
                T0, Outcome.PUBLISHED, Reason.NONE, Optional.empty(), Optional.empty()));
    }
}
