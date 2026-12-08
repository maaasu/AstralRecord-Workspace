package dev.astralrecord.dev2.feature.challenge.selenea;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.instance.Instance;
import org.junit.Test;

public class SeleneaSupportSpawnBatchTest {
    @Test public void missingChunkPreventsAllAndThenAllFourPublishTogether() {
        var process=MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var room=process.instance().createInstanceContainer();
            var center=new Vec(8.5,64,8.5);
            var waves=new SeleneaSupportWaves(room.getUuid(),center);
            var batch=new SeleneaSupportSpawnBatch(room,center,waves);
            var staged=new ArrayList<Entity>();
            SeleneaSupportSpawnBatch.Spawner f=spec->{
                var actor=hidden(room,spec);
                staged.add(actor);
                return CompletableFuture.completedFuture(actor);
            };
            assertFalse(batch.start(0,40,100,f));
            assertTrue(staged.isEmpty());
            for(var role:SeleneaSupportWaves.Role.values()) room.loadChunk(role.anchor(center,77,3)).join();
            assertFalse(batch.start(99,40,100,f));
            assertTrue(batch.start(100,40,100,f));
            assertEquals(4,staged.size());
            assertTrue(staged.stream().noneMatch(Entity::isAutoViewable));
            assertEquals(0,waves.completed());
            assertTrue(batch.poll(101));
            assertTrue(staged.stream().allMatch(Entity::isAutoViewable));
            assertEquals(1,waves.completed());
            batch.close();
            assertTrue(staged.stream().allMatch(Entity::isRemoved));
        } finally {process.stop();}
    }

    @Test public void closingBeforeAsyncCompletionRemovesAllStagedWitchesWithoutPublishing() {
        var process=MinecraftServer.updateProcess();
        process.dispatcher().start();
        try {
            var room=process.instance().createInstanceContainer();
            var center=new Vec(8.5,64,8.5);
            for(var role:SeleneaSupportWaves.Role.values()) room.loadChunk(role.anchor(center,77,3)).join();
            var waves=new SeleneaSupportWaves(room.getUuid(),center);
            var batch=new SeleneaSupportSpawnBatch(room,center,waves);
            var late=new CompletableFuture<Entity>();
            var staged=new ArrayList<Entity>();
            assertTrue(batch.start(0,40,100,spec->{
                var actor=hidden(room,spec); staged.add(actor);
                return spec.role()==SeleneaSupportWaves.Role.WARD?late:CompletableFuture.completedFuture(actor);
            }));
            assertFalse(batch.poll(1));
            batch.close();
            late.complete(staged.getFirst());
            assertTrue(staged.stream().allMatch(Entity::isRemoved));
            assertEquals(0,waves.completed());
            assertFalse(batch.poll(2));
        } finally {process.stop();}
    }

    private static Entity hidden(Instance room,SeleneaSupportSpawnBatch.Spec spec){
        var actor=new Entity(EntityType.WITCH);
        actor.setAutoViewable(false);
        actor.setNoGravity(true);
        actor.setInstance(room,spec.anchor().asPos()).join();
        return actor;
    }
}
