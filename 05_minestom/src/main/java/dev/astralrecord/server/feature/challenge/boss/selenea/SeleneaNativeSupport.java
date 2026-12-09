package dev.astralrecord.server.feature.challenge.boss.selenea;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.mob.CombatMob;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

/** Native support actors and healing, deliberately outside the main boss foe/reward registry. */
public final class SeleneaNativeSupport {
    private final Instance room;
    private final CombatMob boss;
    private final Vec center;
    private final Function<String,JsonObject> masters;
    private final Predicate<Player> eligible;
    private final Function<Player,CombatDefense> defense;
    private final SeleneaSupportWaves waves;
    private final SeleneaSupportSpawnBatch batch;
    private final SeleneaSupportOrbs orbs;
    private final Map<SeleneaSupportWaves.Role,CombatMob> remnants=new EnumMap<>(SeleneaSupportWaves.Role.class);
    private final Map<SeleneaSupportWaves.Role,CompletableFuture<CombatMob>> awaiting=new EnumMap<>(SeleneaSupportWaves.Role.class);
    private volatile boolean closed;
    private long last=Long.MIN_VALUE;

    public SeleneaNativeSupport(Instance room,Vec center,CombatMob boss,Function<String,JsonObject> masters,
                         Predicate<Player> eligible,Function<Player,CombatDefense> defense) {
        this.room=room; this.center=center; this.boss=boss; this.masters=masters; this.eligible=eligible; this.defense=defense;
        this.waves=new SeleneaSupportWaves(room.getUuid(),center);
        this.batch=new SeleneaSupportSpawnBatch(room,center,waves);
        this.orbs=new SeleneaSupportOrbs(room.getUuid());
    }

    public Frame tick(long tick) {
        if(closed || tick<=last) return Frame.EMPTY;
        last=tick;
        if(!valid(boss)) { close(); return Frame.EMPTY; }
        batch.living().forEach((role,actor)->{
            if(!(actor instanceof CombatMob nativeActor) || !valid(nativeActor)) batch.defeated(role,actor);
        });
        batch.poll(tick);
        var blasts=waves.detonate(tick);
        for(var blast:blasts) {
            Entity actor=batch.living().get(blast.role());
            if(actor!=null && actor.getUuid().equals(blast.actor())) {
                double health=((CombatMob)actor).maximumHealth();
                batch.retire(blast.role(),actor);
                if(remnants.containsKey(blast.role()) || awaiting.containsKey(blast.role())) continue;
                var replacement=spawn(blast.role(),blast.remnant(),health,true);
                awaiting.put(blast.role(),replacement);
                replacement.thenAccept(next->{if(closed && next.getInstance()==room && !next.isRemoved()) next.remove();});
            }
        }
        for(var it=awaiting.entrySet().iterator();it.hasNext();) {
            var waiting=it.next();
            var future=waiting.getValue();
            if(!future.isDone()) continue;
            if(!future.isCompletedExceptionally() && !future.isCancelled()) {
                var actor=future.getNow(null);
                if(actor!=null && valid(actor)) {
                    remnants.put(waiting.getKey(),actor);
                    actor.setAutoViewable(true);
                }
            }
            it.remove();
        }

        batch.start(tick,boss.currentHealth(),boss.maximumHealth(),
                request->spawn(request.role(),request.anchor(),request.combatHealth(),false));
        batch.poll(tick);
        var live=new EnumMap<SeleneaSupportWaves.Role,UUID>(SeleneaSupportWaves.Role.class);
        var permanent=new EnumMap<SeleneaSupportWaves.Role,UUID>(SeleneaSupportWaves.Role.class);
        var actors=new HashMap<UUID,CombatMob>();
        actors.put(boss.getUuid(),boss);
        batch.living().forEach((role,actor)->{
            if(actor instanceof CombatMob nativeActor && valid(nativeActor)) {
                live.put(role,nativeActor.getUuid());
                actors.put(nativeActor.getUuid(),nativeActor);
            }
        });
        remnants.forEach((role,actor)->{
            if(valid(actor)) {
                permanent.put(role,actor.getUuid());
                actors.put(actor.getUuid(),actor);
            }
        });
        var current=new HashMap<UUID,SeleneaSupportOrbs.Actor>();
        actors.forEach((id,actor)->current.put(id,new SeleneaSupportOrbs.Actor(room.getUuid(),actor.getPosition().asVec(),
                actor.maximumHealth(),valid(actor))));
        var effects=orbs.tick(tick,boss.getUuid(),live,permanent,current);
        var healed=new ArrayList<SeleneaSupportOrbs.Heal>();
        for(var heal:effects.heals()) {
            var target=actors.get(heal.target());
            if(closed || !valid(boss) || target==null || !valid(target)) continue;
            double restored=target.restoreCombatHealth(heal.amount());
            if(restored>0) healed.add(new SeleneaSupportOrbs.Heal(heal.target(),restored));
        }
        return new Frame(waves.completed(),live.size(),List.copyOf(blasts),effects.trail(),List.copyOf(healed),
                SeleneaSupportOrbs.traits(live.keySet(),permanent.keySet()));
    }

    public SeleneaSupportWaves waves() { return waves; }
    public Map<SeleneaSupportWaves.Role,Entity> living() { return batch.living(); }
    public Map<SeleneaSupportWaves.Role,CombatMob> remnants() { return Map.copyOf(remnants); }

    public void close() {
        if(closed) return;
        closed=true;
        batch.close();
        orbs.clear();
        for(var actor:remnants.values()) if(actor.getInstance()==room && !actor.isRemoved()) actor.remove();
        remnants.clear();
        for(var future:awaiting.values()) {
            if(future.isDone() && !future.isCancelled() && !future.isCompletedExceptionally()) {
                var actor=future.getNow(null);
                if(actor!=null && actor.getInstance()==room && !actor.isRemoved()) actor.remove();
            }
        }
        awaiting.clear();
    }

    private CompletableFuture<CombatMob> spawn(SeleneaSupportWaves.Role role,Vec anchor,double health,boolean remnant) {
        if(closed || !room.isChunkLoaded(anchor) || !room.getWorldBorder().inBounds(anchor))
            return CompletableFuture.failedFuture(new IllegalStateException("Support destination is not ready"));
        var master=masters.apply(role.masterId);
        if(master==null || !master.has("id") || !role.masterId.equals(master.get("id").getAsString()))
            return CompletableFuture.failedFuture(new IllegalArgumentException("Support master is not ready"));
        try {
            var nativeActor=CombatMob.seleneaSupport(master,boss.mobLevel(),anchor.asPos(),eligible,defense,health,remnant);
            return nativeActor.setInstance(room,anchor.asPos()).thenApply(ignored->nativeActor);
        } catch(IllegalArgumentException badMaster) {
            return CompletableFuture.failedFuture(badMaster);
        }
    }

    private boolean valid(CombatMob actor) {
        return actor.getInstance()==room && !actor.isRemoved() && !actor.isDead() && actor.currentHealth()>0;
    }

    public record Frame(int waves,int alive,List<SeleneaSupportWaves.Blast> blasts,List<Vec> orbTrail,
                 List<SeleneaSupportOrbs.Heal> heals,SeleneaSupportOrbs.Traits traits) {
        public static final Frame EMPTY=new Frame(0,0,List.of(),List.of(),List.of(),new SeleneaSupportOrbs.Traits(1,1));
    }
}
