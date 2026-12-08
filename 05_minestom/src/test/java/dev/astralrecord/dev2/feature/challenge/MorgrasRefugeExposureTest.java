package dev.astralrecord.dev2.feature.challenge;
import static org.junit.Assert.*;
import java.util.Set;
import java.util.UUID;
import org.junit.Test;

public class MorgrasRefugeExposureTest {
    private static final MorgrasRefugeExposure.Viewer PLAYER = new MorgrasRefugeExposure.Viewer(UUID.randomUUID(),UUID.randomUUID());
    private static final MorgrasRefugeExposure.Tile A = new MorgrasRefugeExposure.Tile(15,64,2);
    private static final MorgrasRefugeExposure.Tile B = new MorgrasRefugeExposure.Tile(16,64,2);
    private static final MorgrasRefugeExposure.Tile OUT = new MorgrasRefugeExposure.Tile(12,64,2);

    @Test public void lateResendRestartsTheFullFortyTickWarningEvenWithSameGeometry() {
        var wave = new MorgrasRefugeExposure(Set.of(A,B),Set.of(PLAYER));
        wave.floorSent(PLAYER,Set.of(A),0);
        wave.floorSent(PLAYER,Set.of(B),5);
        assertFalse(wave.canBeHit(PLAYER,OUT,44,t -> true,t -> true));
        assertTrue(wave.canBeHit(PLAYER,OUT,45,t -> true,t -> true));
        wave.forgetChunk(PLAYER,1,0,46);
        wave.floorSent(PLAYER,Set.of(B),48);
        assertFalse(wave.canBeHit(PLAYER,OUT,60,t -> true,t -> true));
        assertTrue(wave.canBeHit(PLAYER,OUT,88,t -> true,t -> true));
        assertFalse(wave.canBeHit(PLAYER,A,88,t -> true,t -> true));
        assertFalse(wave.canBeHit(PLAYER,new MorgrasRefugeExposure.Tile(A.x(),66,A.z()),88,t -> true,t -> true));
    }

    @Test public void lostTileBlockedFloorAndRejoinsCanNeverHitThisWave() {
        var wave = new MorgrasRefugeExposure(Set.of(A,B),Set.of(PLAYER));
        wave.floorSent(PLAYER,Set.of(A,B),0);
        assertFalse(wave.canBeHit(PLAYER,OUT,40,t -> !t.equals(B), t -> true));
        assertFalse(wave.canBeHit(PLAYER,OUT,40,t -> true,t -> !t.equals(A)));
        var rejoin = new MorgrasRefugeExposure.Viewer(PLAYER.player(), UUID.randomUUID());
        wave.retainPresent(Set.of());
        wave.retainPresent(Set.of(rejoin,PLAYER));
        wave.floorSent(rejoin,Set.of(A,B),40);
        wave.floorSent(PLAYER,Set.of(A,B),40);
        assertFalse(wave.canBeHit(rejoin,OUT,100,t -> true,t -> true));
        assertFalse(wave.canBeHit(PLAYER,OUT,100,t -> true,t -> true));
    }
}
