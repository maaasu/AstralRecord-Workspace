package dev.astralrecord.dev2.feature.challenge.selenea;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;

/** Per-encounter state for support waves; no entities are published until all four roles are ready. */
final class SeleneaSupportWaves {
    private static final long DETONATION=3600, RETRY=100;
    private final UUID room;
    private final Vec center;
    private final Map<Role,UUID> alive=new EnumMap<>(Role.class);
    private final Set<Role> permanent=EnumSet.noneOf(Role.class);
    private boolean first,second;
    private int completed;
    private long nextAttempt;
    private long due=Long.MAX_VALUE;
    private Ticket pending;

    SeleneaSupportWaves(UUID room,Vec center) { this.room=room; this.center=center; }

    Ticket attempt(long tick,double hp,double maximum) {
        if(!Double.isFinite(hp) || !(hp>0) || !Double.isFinite(maximum) || maximum<6) return null;
        if(hp<maximum*.50) first=true;
        if(hp<maximum*.10) second=true;
        if(pending!=null || completed>=2 || !alive.isEmpty() || tick<nextAttempt || !(completed==0?first:second)) return null;
        nextAttempt=tick+RETRY;
        int wave=completed+1;
        pending=new Ticket(wave,maximum/(wave==1?6:3));
        return pending;
    }

    boolean commit(Ticket ticket,long tick,Map<Role,UUID> ready) {
        if(ticket==null || ticket!=pending) return false;
        if(ready.size()!=Role.values().length || !ready.keySet().containsAll(EnumSet.allOf(Role.class))
                || ready.values().stream().anyMatch(java.util.Objects::isNull)
                || new HashSet<>(ready.values()).size()!=Role.values().length) {
            pending=null;
            return false;
        }
        pending=null;
        completed=ticket.wave;
        alive.putAll(ready);
        due=tick+DETONATION;
        return true;
    }

    void abort(Ticket ticket) {
        if(ticket==pending) pending=null;
    }

    boolean defeated(Role role,UUID actor) {
        if(!alive.remove(role,actor)) return false;
        if(alive.isEmpty()) due=Long.MAX_VALUE;
        return true;
    }

    List<Blast> detonate(long tick) {
        if(alive.isEmpty() || tick<due) return List.of();
        var result=activeBlasts();
        permanent.addAll(alive.keySet());
        alive.clear();
        due=Long.MAX_VALUE;
        return result;
    }

    boolean inBlast(Blast blast,UUID world,Vec feet) {
        return room.equals(world) && feet.distanceSquared(blast.center)<=60*60;
    }

    long deadline() { return due; }
    List<Blast> activeBlasts() {
        return alive.entrySet().stream().map(e->new Blast(e.getKey(),e.getValue(),
                e.getKey().anchor(center,77,3),e.getKey().anchor(center,26,0))).toList();
    }

    int completed() { return completed; }
    Set<Role> living() { return Set.copyOf(alive.keySet()); }
    Set<Role> permanent() { return Set.copyOf(permanent); }

    enum Role {
        WARD("selenea_ward_page",1,0), LUNAR("selenea_lunar_page",-1,0),
        WRATH("selenea_wrath_page",0,1), MERCY("selenea_mercy_page",0,-1);
        final String masterId;
        final int x,z;
        Role(String masterId,int x,int z){this.masterId=masterId;this.x=x;this.z=z;}
        Vec anchor(Vec center,double radius,double y){return center.add(x*radius,y,z*radius);}
    }

    record Ticket(int wave,double addHealth) {}
    record Blast(Role role,UUID actor,Vec center,Vec remnant) {}
}
