package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.*;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class MorgrasSlamTrackTest {
    private static final MorgrasSlamTrack.Scope SCOPE = new MorgrasSlamTrack.Scope(UUID.randomUUID(), UUID.randomUUID(), 3);
    private static final MorgrasSlamGeometry FAN = MorgrasSlamGeometry.targeted(Vec.ZERO, new Vec(2, 0, 0), Vec.ZERO);

    @Test public void oneWarningUsesFixedFanAndDealsImpactOnlyOnce() {
        var track = new MorgrasSlamTrack(SCOPE, 140);
        assertTrue(track.begin(SCOPE, 10, FAN, ignored -> true));
        assertEquals(1, track.motion(11));
        assertEquals(MorgrasSlamTrack.Event.NONE, track.advance(SCOPE, 14, true).kind());
        assertSame(FAN, track.advance(SCOPE, 15, true).geometry());
        var hit = track.advance(SCOPE, 40, true);
        assertEquals(MorgrasSlamTrack.Event.STRIKE, hit.kind());
        assertSame(FAN, hit.geometry());
        assertEquals(MorgrasSlamTrack.Event.NONE, track.advance(SCOPE, 40, true).kind());
        assertEquals("slam", track.pose(49).asset());
        assertEquals(0, track.motion(49));
        assertEquals(0, track.motion(50));
        assertFalse(track.begin(SCOPE, 149, FAN, ignored -> true));
        assertTrue(track.begin(SCOPE, 150, FAN, ignored -> true));
    }

    @Test public void unsafeRetreatDefersOnlyThisCastAndScopeOrCancellationCannotLeakImpact() {
        var foreign = new MorgrasSlamTrack.Scope(SCOPE.run(), UUID.randomUUID(), 3);
        var track = new MorgrasSlamTrack(SCOPE, 140);
        assertFalse(track.begin(SCOPE, 0, FAN, ignored -> false));
        assertFalse(track.begin(SCOPE, 9, FAN, ignored -> true));
        assertTrue(track.begin(SCOPE, 10, FAN, ignored -> true));
        assertEquals(MorgrasSlamTrack.Event.NONE, track.advance(foreign, 40, true).kind());
        assertEquals(MorgrasSlamTrack.Event.CANCELLED, track.advance(SCOPE, 40, false).kind());
        assertEquals(MorgrasSlamTrack.Event.NONE, track.advance(SCOPE, 50, true).kind());
        track.close();
        assertFalse(track.begin(SCOPE, 200, FAN, ignored -> true));
    }
}
