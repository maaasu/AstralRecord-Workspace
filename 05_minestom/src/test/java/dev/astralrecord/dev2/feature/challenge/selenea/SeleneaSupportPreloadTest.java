package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.coordinate.Vec;
import org.junit.Test;

public class SeleneaSupportPreloadTest {
    @Test public void ownerOnlyLoadsUniqueChunksAroundTheRightSupportAnchors() {
        var center=new Vec(-.5,64,14.5);
        var chunks=SeleneaSupportPreload.required(center);
        assertTrue(chunks.size()<=29);
        assertEquals(chunks.size(),new java.util.HashSet<>(chunks).size());
        assertTrue(chunks.contains(new SeleneaSupportPreload.Cell(-1,0)));
        assertTrue(chunks.contains(SeleneaSupportPreload.Cell.at(SeleneaSupportWaves.Role.WARD.anchor(center,77,3))));
        var calls=new AtomicInteger();
        assertFalse(SeleneaSupportPreload.prepare(center,()->false,
                cell->{calls.incrementAndGet();return CompletableFuture.completedFuture(true);}).join());
        assertEquals(0,calls.get());
    }

    @Test public void completionAfterRoomClosureDoesNotPermitAnyWorldMutation() {
        var center=new Vec(-.5,64,14.5);
        var current=new AtomicBoolean(true);
        var pending=new CompletableFuture<Boolean>();
        var prepared=SeleneaSupportPreload.prepare(center,current::get,cell->pending);
        assertFalse(prepared.isDone());
        current.set(false);
        pending.complete(true);
        assertFalse(prepared.join());
        assertFalse(SeleneaSupportPreload.prepare(center,()->true,
                cell->CompletableFuture.failedFuture(new IllegalStateException("test"))).join());
    }
}
