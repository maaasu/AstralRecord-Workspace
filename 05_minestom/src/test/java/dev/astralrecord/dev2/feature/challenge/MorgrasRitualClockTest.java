package dev.astralrecord.dev2.feature.challenge;
import static org.junit.Assert.*;
import java.util.UUID;
import org.junit.Test;

public class MorgrasRitualClockTest {
    static final MorgrasRitualClock.Scope HOME = new MorgrasRitualClock.Scope(UUID.randomUUID(),UUID.randomUUID(),15);

    @Test public void clipsBurstAtFloorAndRunsOnlyThreeFullWarnings() {
        var clock = new MorgrasRitualClock(HOME);
        assertEquals(200,clock.limitedDamage(HOME,500,1000,800),0);
        assertEquals(0,clock.limitedDamage(HOME,300,1000,200),0);
        assertEquals(MorgrasRitualClock.Event.NONE,clock.advance(HOME,10,true,301,1000).event());
        var first = clock.advance(HOME,12,true,300,1000);
        assertEquals(75,first.opened().end());
        assertEquals(0,clock.limitedDamage(HOME,301,1000,200),0);
        assertEquals(MorgrasRitualClock.Event.NONE,clock.advance(HOME,74,true,300,1000).event());
        var second = clock.advance(HOME,75,true,300,1000);
        assertEquals(first.opened(),second.impact());
        assertEquals(135,second.opened().end());
        var third = clock.advance(HOME,135,true,300,1000);
        assertEquals(2,third.opened().index());
        assertEquals(MorgrasRitualClock.Event.FINISH,clock.advance(HOME,195,true,300,1000).event());
        assertFalse(clock.running());
        assertEquals(800,clock.limitedDamage(HOME,300,1000,800),0);
        assertEquals(MorgrasRitualClock.Event.NONE,clock.advance(HOME,196,true,300,1000).event());
    }

    @Test public void wrongInstanceCannotAdvanceAndCancellationReleasesTheFloor() {
        var clock = new MorgrasRitualClock(HOME);
        var other = new MorgrasRitualClock.Scope(HOME.run(),UUID.randomUUID(),HOME.bossId());
        assertEquals(900,clock.limitedDamage(other,500,1000,900),0);
        assertEquals(MorgrasRitualClock.Event.OPEN,clock.advance(HOME,0,true,300,1000).event());
        assertEquals(MorgrasRitualClock.Event.NONE,clock.advance(other,100,true,300,1000).event());
        assertEquals(MorgrasRitualClock.Event.CANCEL,clock.advance(HOME,5,false,300,1000).event());
        assertEquals(200,clock.limitedDamage(HOME,300,1000,200),0);
        assertEquals(MorgrasRitualClock.Event.NONE,clock.advance(HOME,60,true,300,1000).event());
    }
}
