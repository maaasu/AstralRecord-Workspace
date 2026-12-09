package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.Instance;

/** All-or-none summon publication; staged entities remain server-owned and hidden until commit. */
public final class SeleneaSupportSpawnBatch {
    private final Instance room;
    private final Vec center;
    private final SeleneaSupportWaves waves;
    private final Map<SeleneaSupportWaves.Role,Entity> live=new EnumMap<>(SeleneaSupportWaves.Role.class);
    private Batch pending;
    private boolean closed;

    public SeleneaSupportSpawnBatch(Instance room,Vec center,SeleneaSupportWaves waves) {
        this.room=room; this.center=center; this.waves=waves;
    }

    public boolean start(long tick,double hp,double maximum,Spawner spawn) {
        if(closed || pending!=null) return false;
        var ticket=waves.attempt(tick,hp,maximum);
        if(ticket==null) return false;
        var specs=new EnumMap<SeleneaSupportWaves.Role,Spec>(SeleneaSupportWaves.Role.class);
        for(var role:SeleneaSupportWaves.Role.values()) {
            var point=role.anchor(center,77,3);
            if(!room.isChunkLoaded(point) || !room.getWorldBorder().inBounds(point)) {
                waves.abort(ticket);
                return false;
            }
            specs.put(role,new Spec(role,point,ticket.addHealth()));
        }
        var jobs=new EnumMap<SeleneaSupportWaves.Role,CompletableFuture<? extends Entity>>(SeleneaSupportWaves.Role.class);
        var batch=new Batch(ticket,specs,jobs);
        pending=batch;
        for(var entry:specs.entrySet()) {
            try {
                var future=spawn.spawnHidden(entry.getValue());
                if(future==null) throw new IllegalStateException("Missing spawn future");
                jobs.put(entry.getKey(),future);
                future.thenAccept(actor->{if(batch.discarded) removeIfOwned(actor);});
            } catch(RuntimeException failure) {
                cancel(batch);
                return false;
            }
        }
        return true;
    }

    public boolean poll(long tick) {
        var batch=pending;
        if(batch==null || closed || batch.jobs.values().stream().anyMatch(f->!f.isDone())) return false;
        var ids=new EnumMap<SeleneaSupportWaves.Role,UUID>(SeleneaSupportWaves.Role.class);
        var ready=new EnumMap<SeleneaSupportWaves.Role,Entity>(SeleneaSupportWaves.Role.class);
        try {
            for(var entry:batch.jobs.entrySet()) {
                var actor=entry.getValue().getNow(null);
                var spec=batch.specs.get(entry.getKey());
                if(actor==null || actor.getInstance()!=room || actor.isRemoved()
                        || actor.isAutoViewable() || actor.getPosition().distanceSquared(spec.anchor)>.01) {
                    cancel(batch);
                    return false;
                }
                ready.put(entry.getKey(),actor);
                ids.put(entry.getKey(),actor.getUuid());
            }
            if(!waves.commit(batch.ticket,tick,ids)) {
                cancel(batch);
                return false;
            }
        } catch(RuntimeException failure) {
            cancel(batch);
            return false;
        }
        pending=null;
        live.putAll(ready);
        for(var actor:ready.values()) actor.setAutoViewable(true);
        return true;
    }

    public void defeated(SeleneaSupportWaves.Role role,Entity actor) {
        if(live.get(role)==actor && waves.defeated(role,actor.getUuid())) live.remove(role);
    }

    public void retire(SeleneaSupportWaves.Role role,Entity actor) {
        if(live.remove(role,actor)) removeIfOwned(actor);
    }

    public Map<SeleneaSupportWaves.Role,Entity> living() { return Map.copyOf(live); }

    public void close() {
        if(closed) return;
        closed=true;
        if(pending!=null) cancel(pending);
        for(var actor:List.copyOf(live.values())) removeIfOwned(actor);
        live.clear();
    }

    private void cancel(Batch batch) {
        batch.discarded=true;
        pending=null;
        waves.abort(batch.ticket);
        for(var job:batch.jobs.values()) {
            if(job.isDone() && !job.isCompletedExceptionally() && !job.isCancelled()) removeIfOwned(job.getNow(null));
        }
    }

    private void removeIfOwned(Entity actor) {
        if(actor!=null && actor.getInstance()==room && !actor.isRemoved()) actor.remove();
    }

    public interface Spawner { CompletableFuture<? extends Entity> spawnHidden(Spec spec); }
    public record Spec(SeleneaSupportWaves.Role role,Vec anchor,double combatHealth) {}
    private static final class Batch {
        public final SeleneaSupportWaves.Ticket ticket;
        public final Map<SeleneaSupportWaves.Role,Spec> specs;
        public final Map<SeleneaSupportWaves.Role,CompletableFuture<? extends Entity>> jobs;
        public volatile boolean discarded;
        public Batch(SeleneaSupportWaves.Ticket ticket,Map<SeleneaSupportWaves.Role,Spec> specs,
              Map<SeleneaSupportWaves.Role,CompletableFuture<? extends Entity>> jobs) {
            this.ticket=ticket;this.specs=specs;this.jobs=jobs;
        }
    }
}
