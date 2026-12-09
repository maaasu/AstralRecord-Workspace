package dev.astralrecord.server.feature.challenge.boss.selenea;

import static dev.astralrecord.server.feature.challenge.boss.selenea.SeleneaSupportWaves.Role.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;

/** A support orb is owned by the live or remnant source that created it. */
public final class SeleneaSupportOrbs {
    private static final int CAP=5;
    private static final long INTERVAL=60, FLIGHT=40;
    private final UUID room;
    private final ArrayList<Orb> flying=new ArrayList<>(CAP);
    private long next=Long.MIN_VALUE;
    private long last=Long.MIN_VALUE;

    public SeleneaSupportOrbs(UUID room) { this.room=room; }

    public Frame tick(long tick,UUID boss,Map<SeleneaSupportWaves.Role,UUID> live,
               Map<SeleneaSupportWaves.Role,UUID> remnants,Map<UUID,Actor> current) {
        if(tick<=last) return Frame.EMPTY;
        last=tick;
        var trail=new ArrayList<Vec>();
        var heals=new ArrayList<Heal>();
        for(var it=flying.iterator();it.hasNext();) {
            var orb=it.next();
            Actor source=valid(current,orb.source,room), target=valid(current,orb.target,room);
            if(source==null || target==null || !(live.containsValue(orb.source) || remnants.containsValue(orb.source))) {
                it.remove();
                continue;
            }
            double progress=Math.clamp((tick-orb.born)/(double)FLIGHT,0,1);
            Vec destination=target.feet.add(0,1.2,0);
            for(int i=0;i<6;i++) {
                double tail=Math.max(0,progress-i*.0125);
                trail.add(orb.origin.lerp(destination,tail).add(0,48*tail*(1-tail),0));
            }
            if(progress>=1) {
                it.remove();
                heals.add(new Heal(orb.target,target.maximum*.03));
            }
        }
        if(next==Long.MIN_VALUE && (!live.isEmpty() || !remnants.isEmpty())) next=tick+INTERVAL;
        if(next!=Long.MIN_VALUE && tick>=next) {
            next=tick+INTERVAL;
            UUID lunar=remnants.getOrDefault(LUNAR,live.get(LUNAR));
            launch(lunar,boss,tick,current);
            launch(remnants.get(MERCY),boss,tick,current);
            UUID mercy=live.get(MERCY);
            for(var role:List.of(WARD,LUNAR,WRATH)) launch(mercy,live.get(role),tick,current);
        }
        return new Frame(flying.size(),List.copyOf(trail),List.copyOf(heals));
    }

    public static Traits traits(Set<SeleneaSupportWaves.Role> live,Set<SeleneaSupportWaves.Role> permanent) {
        return new Traits(live.contains(WARD)||permanent.contains(WARD)?3:1,
                live.contains(WRATH)||permanent.contains(WRATH)?2:1);
    }

    public void clear() { flying.clear(); next=Long.MIN_VALUE; }

    private void launch(UUID sourceId,UUID targetId,long tick,Map<UUID,Actor> current) {
        Actor source=valid(current,sourceId,room);
        if(flying.size()<CAP && source!=null && valid(current,targetId,room)!=null)
            flying.add(new Orb(sourceId,targetId,source.feet.add(0,1.2,0),tick));
    }

    private static Actor valid(Map<UUID,Actor> actors,UUID id,UUID room) {
        if(id==null) return null;
        Actor actor=actors.get(id);
        return actor!=null && room.equals(actor.room) && actor.alive && Double.isFinite(actor.maximum)
                && actor.maximum>0 && Double.isFinite(actor.feet.lengthSquared()) ? actor : null;
    }

    public record Actor(UUID room,Vec feet,double maximum,boolean alive) {}
    public record Heal(UUID target,double amount) {}
    public record Traits(double defenseFactor,double outgoingFactor) {}
    public record Frame(int flying,List<Vec> trail,List<Heal> heals) {
        public static final Frame EMPTY=new Frame(0,List.of(),List.of());
    }
    private record Orb(UUID source,UUID target,Vec origin,long born) {}
}
