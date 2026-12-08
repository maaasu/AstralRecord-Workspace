package dev.astralrecord.dev2.feature.fishing.service;

import static org.junit.Assert.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import net.minestom.server.MinecraftServer;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.coordinate.*;
import net.minestom.server.entity.*;
import net.minestom.server.instance.*;
import net.minestom.server.instance.block.Block;
import org.junit.*;

public final class LoadedFishingWorldTest {
    private InstanceContainer instance;
    private LoadedFishingWorld world;
    @Before public void setup() throws Exception {
        MinecraftServer.init();instance=MinecraftServer.getInstanceManager().createInstanceContainer();
        instance.loadChunk(0,0).get(5,TimeUnit.SECONDS);world=new LoadedFishingWorld(instance);
    }
    @After public void cleanup() {MinecraftServer.getInstanceManager().unregisterInstance(instance);}
    @Test public void solidOccupiedSpawnAndSweptUnloadedChunkAreRejected() {
        instance.setBlock(3,64,3,Block.STONE);var body=new BoundingBox(.5,.5,.5);
        assertFalse(world.clear(new Pos(3.5,64,3.5),new Pos(3.5,64,3.5),body));
        var start=new Pos(15,65,8);assertEquals(start,world.move(start,new Vec(2,0,0),body).position());
        assertEquals(1,instance.getChunks().size());assertNull(instance.getChunk(1,0));
    }
    @Test public void waterloggedSolidPortionIsNotWaterContact() {
        instance.setBlock(3,64,3,Block.OAK_SLAB.withProperty("type","bottom").withProperty("waterlogged","true"));
        var body=new BoundingBox(.2,.1,.2);
        assertFalse(world.touchesWater(new Pos(3.5,64.1,3.5),body));
        assertTrue(world.touchesWater(new Pos(3.5,64.7,3.5),body));
    }
    @Test public void waterSearchNeverLoadsNeighborAndRespectsFiveThousandBudget() {
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)for(int y=40;y<80;y++)instance.setBlock(x,y,z,Block.WATER);
        var paths=world.paths(new Pos(8.5,60.5,8.5),32);assertEquals(5000,paths.size());
        assertEquals(1,instance.getChunks().size());assertTrue(paths.keySet().stream().allMatch(p->p.x()>=0 && p.x()<16 && p.z()>=0 && p.z()<16));
    }
    @Test public void spawnAfterUnloadNeverStartsAutoLoaderEvenWhenAutoLoadEnabled() {
        AtomicInteger generation=new AtomicInteger();instance.setGenerator(unit->generation.incrementAndGet());instance.enableAutoChunkLoad(true);
        instance.unloadChunk(instance.getChunk(0,0));
        Entity fish=new Entity(EntityType.COD);
        assertThrows(IllegalStateException.class,()->world.spawn(fish,new Pos(8,64,8)));
        assertEquals(0,generation.get());assertTrue(instance.getChunks().isEmpty());assertNull(fish.getInstance());fish.remove();
    }
    @Test public void spawnUsesSameInstanceMonitorAsConcurrentUnload() throws Exception {
        AtomicBoolean monitor=new AtomicBoolean();CompletableFuture<Void> unload=new CompletableFuture<>();CountDownLatch attempted=new CountDownLatch(1);
        Entity fish=new Entity(EntityType.COD) {
            @Override public CompletableFuture<Void> setInstance(Instance destination,Pos position) {
                monitor.set(Thread.holdsLock(destination));
                Thread.ofVirtual().start(()->{attempted.countDown();try {LoadedFishingWorldTest.this.instance.unloadChunk(LoadedFishingWorldTest.this.instance.getChunk(0,0));unload.complete(null);}catch(Throwable error){unload.completeExceptionally(error);}});
                try {assertTrue(attempted.await(3,TimeUnit.SECONDS));}catch(InterruptedException error){throw new AssertionError(error);}
                assertFalse(unload.isDone());return super.setInstance(destination,position);
            }
        };
        fish.setNoGravity(true);fish.setHasPhysics(false);world.spawn(fish,new Pos(8,64,8));
        unload.get(5,TimeUnit.SECONDS);assertTrue(monitor.get());assertTrue(instance.getChunks().isEmpty());fish.remove();
    }
    @Test public void exposedSourceAndFallingWaterUseEightNinthsButCoveredWaterUsesFullHeight() {
        var body=new BoundingBox(.1,.05,.1);
        instance.setBlock(3,64,3,Block.WATER);
        assertFalse(world.touchesWater(new Pos(3.5,64.9,3.5),body));assertFalse(world.submerged(new Pos(3.5,64.9,3.5)));
        assertTrue(world.touchesWater(new Pos(3.5,64.85,3.5),body));
        instance.setBlock(3,64,3,Block.WATER.withProperty("level","8"));assertFalse(world.touchesWater(new Pos(3.5,64.9,3.5),body));
        instance.setBlock(3,65,3,Block.WATER);instance.setBlock(3,64,3,Block.WATER.withProperty("level","7"));
        assertTrue(world.touchesWater(new Pos(3.5,64.95,3.5),body));assertTrue(world.submerged(new Pos(3.5,64.95,3.5)));
    }
    @Test public void entityPositionRefreshStaysInsideUnloadMonitor() throws Exception {
        instance.loadChunk(1,0).get(5,TimeUnit.SECONDS);
        AtomicBoolean armed=new AtomicBoolean(),protectedMove=new AtomicBoolean();
        CompletableFuture<Void> unloaded=new CompletableFuture<>();CountDownLatch attempted=new CountDownLatch(1);
        Entity fish=new Entity(EntityType.COD) {
            @Override public void refreshPosition(Pos position) {
                if(armed.get()) {
                    protectedMove.set(Thread.holdsLock(LoadedFishingWorldTest.this.instance));
                    Thread.ofVirtual().start(()->{attempted.countDown();try {
                        LoadedFishingWorldTest.this.instance.unloadChunk(LoadedFishingWorldTest.this.instance.getChunk(1,0));unloaded.complete(null);
                    }catch(Throwable failure){unloaded.completeExceptionally(failure);}});
                    try {assertTrue(attempted.await(3,TimeUnit.SECONDS));}catch(InterruptedException failure){throw new AssertionError(failure);}
                    assertFalse(unloaded.isDone());
                }
                super.refreshPosition(position);
            }
        };
        fish.setNoGravity(true);fish.setHasPhysics(false);world.spawn(fish,new Pos(15,64,8));armed.set(true);
        assertTrue(world.moveEntity(fish,new Pos(16.5,64,8)));unloaded.get(5,TimeUnit.SECONDS);
        assertTrue(protectedMove.get());assertNull(instance.getChunk(1,0));fish.remove();
    }

}
