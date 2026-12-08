package dev.astralrecord.dev2.feature.fishing.service;

import static org.junit.Assert.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public final class FishingSessionTest {
    private final FishingSession.Identity identity = FishingFixtures.identity();
    private final List<FishingSession.Catch> catches = new ArrayList<>();
    private final AtomicInteger cleanup = new AtomicInteger();
    private FishingSession session(double attack) {
        return new FishingSession(identity,FishingFixtures.catalog().find("fixture_world",1),5,attack,catches::add,cleanup::incrementAndGet);
    }
    private void tick(FishingSession s,int n) { for(int i=0;i<n;i++) s.tick(identity,true,true,true,0,false); }
    private void release(FishingSession s) {
        s.bite(FishingFixtures.FISH,5); tick(s,20); assertTrue(s.reel());
        assertEquals(FishingSession.Phase.LANDING,s.phase()); tick(s,14);
        assertEquals(FishingSession.Phase.HANGING,s.phase()); s.rightClick();
        assertEquals(FishingSession.Phase.RELEASED,s.phase());
    }
    @Test public void onlyConfirmedDefeatAwardsOnceAfterCleanup() {
        var s=session(100); release(s); assertTrue(catches.isEmpty()); assertEquals(0,cleanup.get());
        s.defeated(identity,true,true,false); s.defeated(identity,true,true,false); s.close();
        assertEquals(1,catches.size()); assertEquals(1,cleanup.get()); assertEquals(FishingSession.Result.CAUGHT,s.result());
        assertEquals(identity,catches.getFirst().identity());
    }
    @Test public void waitingRetrieveAndCancelNeverReward() {
        var s=session(10); s.rightClick(); s.close(); tick(s,2000);
        assertTrue(catches.isEmpty()); assertEquals(1,cleanup.get()); assertEquals(FishingSession.Result.CANCELLED,s.result());
    }
    @Test public void gaugeCooldownAndBothButtonsShareTurn() {
        var s=session(1); s.bite(FishingFixtures.FISH,5); tick(s,20); double before=s.distance();
        assertEquals(1,s.gauge(),0); assertTrue(s.reel()); assertEquals(before-.3,s.distance(),1e-10);
        s.rightClick(); assertFalse(s.reel()); assertEquals(before-.3,s.distance(),1e-10);
    }
    @Test public void lineBreakAndWaitingTimeoutNeverReward() {
        var s=session(1); s.bite(FishingFixtures.FISH,5); s.tick(identity,true,true,true,10,false);
        assertEquals(FishingSession.Result.ESCAPED,s.result()); assertTrue(catches.isEmpty());
        var wait=session(1); tick(wait,1200); assertEquals(FishingSession.Result.ESCAPED,wait.result());
    }
    @Test public void hangingExpiresIntoReleasedWithoutReward() {
        var s=session(100); s.bite(FishingFixtures.FISH,5); tick(s,20); s.reel(); tick(s,114);
        assertEquals(FishingSession.Phase.RELEASED,s.phase()); assertTrue(catches.isEmpty());
        tick(s,1200); assertEquals(FishingSession.Result.ESCAPED,s.result());
    }
    @Test public void characterConnectionLeaseAndRodChangesCancel() {
        for (int field=0;field<5;field++) {
            var s=session(10); var ids=new UUID[]{identity.player(),identity.character(),identity.connection(),identity.lease(),identity.rodInstance()};
            ids[field]=UUID.randomUUID(); s.tick(new FishingSession.Identity(ids[0],ids[1],ids[2],ids[3],ids[4]),true,true,true,0,false);
            assertEquals(FishingSession.Result.CANCELLED,s.result());
        }
        assertTrue(catches.isEmpty());
    }
    @Test public void releasedAllowsWeaponSwitchButRejectsWaterOrOtherCharacter() {
        var s=session(100); release(s);
        var armed=new FishingSession.Identity(identity.player(),identity.character(),identity.connection(),identity.lease(),null);
        s.tick(armed,true,true,true,0,false); assertEquals(FishingSession.Phase.RELEASED,s.phase());
        s.defeated(armed,true,true,true); assertTrue(catches.isEmpty());
    }
    @Test public void disconnectDeathInstanceChangeAndMissingWaterClose() {
        for(int n=0;n<4;n++) {
            var s=session(10); s.tick(n==0?null:identity,n!=1,n!=2,n!=3,0,false);
            assertEquals(FishingSession.Phase.FINISHED,s.phase());
        }
        assertTrue(catches.isEmpty());
    }
    @Test public void foreignFishCannotBiteOrAward() {
        var s=session(100); s.defeated(identity,true,true,false); assertTrue(catches.isEmpty());
        var f=FishingFixtures.FISH;
        var foreign=new dev.astralrecord.dev2.feature.fishing.model.FishingMasters.FishDefinition(1,f.id(),f.name(),f.entityType(),
                999,f.swimSpeed(),f.fleeSpeed(),f.pullPerTick(),f.biteChancePercent(),f.landFleeSpeed(),f.hopSpeed(),f.caughtItemId(),1,null);
        assertThrows(IllegalArgumentException.class,()->s.bite(foreign,5));
    }
    @Test public void concurrentDefeatCallbacksStillAwardOnce() throws Exception {
        var s=session(100); release(s);
        try(var threads=Executors.newVirtualThreadPerTaskExecutor()) {
            var futures=new ArrayList<Future<?>>();
            for(int n=0;n<32;n++) futures.add(threads.submit(()->s.defeated(identity,true,true,false)));
            for(var future:futures) future.get(5,TimeUnit.SECONDS);
        }
        assertEquals(1,catches.size()); assertEquals(1,cleanup.get());
    }
    @Test public void cleanupExceptionDoesNotLoseConfirmedCatch() {
        var s=new FishingSession(identity,FishingFixtures.catalog().find("fixture_world",1),5,100,catches::add,
                ()->{cleanup.incrementAndGet();throw new IllegalStateException("fixture cleanup");});
        release(s); assertThrows(IllegalStateException.class,()->s.defeated(identity,true,true,false));
        s.defeated(identity,true,true,false); s.close();
        assertEquals(1,catches.size()); assertEquals(1,cleanup.get());
    }

    @Test public void blockedLandingDoesNotSkipIntoHangingOrAward() {
        var s=session(100);s.bite(FishingFixtures.FISH,5);tick(s,20);s.reel();
        for(int n=0;n<100;n++) s.tick(identity,true,true,true,0,false,false);
        assertEquals(FishingSession.Phase.LANDING,s.phase());assertTrue(catches.isEmpty());
        s.tick(identity,true,true,true,0,false,true);assertEquals(FishingSession.Phase.HANGING,s.phase());
    }

}
