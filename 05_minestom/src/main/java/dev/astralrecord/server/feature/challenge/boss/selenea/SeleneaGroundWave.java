package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.Instance;

/** A swept expanding ring: crossing is consumed even if the player jumped clear. */
public final class SeleneaGroundWave {
    public static final double SPEED=.2, HALF_WIDTH=.55, JUMP_CLEARANCE=.65, DAMAGE_RATIO=.55;
    private final long start;
    private final SeleneaAttackArea area;
    private final SeleneaFloor floor;
    private final HashMap<UUID,Vec> previous=new HashMap<>();
    private final HashSet<UUID> consumed=new HashSet<>();
    private double previousRadius;
    private long last=Long.MIN_VALUE;
    private boolean ended;

    public SeleneaGroundWave(Instance room,Vec origin,double maximum,boolean field,long start) {
        if (!(maximum>0) || !Double.isFinite(maximum)) throw new IllegalArgumentException("Wave radius");
        this.start=start;
        this.area=new SeleneaAttackArea(SeleneaAttackArea.Shape.NONE,room.getUuid(),origin,new Vec(1,0,0),List.of(),maximum,field);
        this.floor=new SeleneaFloor(room,origin);
    }

    public List<SeleneaImpact.Hit> tick(long tick,List<SeleneaEncounter.Participant> roster) {
        if(ended || tick<start || tick<=last) return List.of();
        last=tick;
        double radius=Math.min(area.radius()+HALF_WIDTH,(tick-start)*SPEED);
        var present=new HashSet<UUID>();
        var hit=new ArrayList<SeleneaImpact.Hit>();
        for(var player:roster) {
            if(!player.alive() || !area.instance().equals(player.world()) || !present.add(player.id())) continue;
            Vec at=player.feet(), before=previous.put(player.id(),at);
            if(consumed.contains(player.id())) continue;
            if(before==null) before=at;
            double old=radial(before)-previousRadius, now=radial(at)-radius;
            if(!Double.isFinite(old) || !Double.isFinite(now) || Math.min(old,now)>HALF_WIDTH
                    || Math.max(old,now)<-HALF_WIDTH || !area.inside(player.world(),at,floor::fieldFloor)) continue;
            double fraction=old>HALF_WIDTH ? (old-HALF_WIDTH)/(old-now)
                    : old<-HALF_WIDTH ? (-HALF_WIDTH-old)/(now-old) : 0;
            Vec crossing=before.lerp(at,Math.clamp(fraction,0,1));
            consumed.add(player.id());
            Double surface=area.field()?floor.fieldFloor(crossing):floor.nearbyFloor(crossing);
            if(surface!=null && crossing.y()-surface<JUMP_CLEARANCE) {
                hit.add(new SeleneaImpact.Hit(player.id(),DAMAGE_RATIO));
            }
        }
        previous.keySet().retainAll(present);
        previousRadius=radius;
        ended=radius>=area.radius()+HALF_WIDTH;
        return List.copyOf(hit);
    }

    public double radius() { return previousRadius; }
    public boolean ended() { return ended; }

    private double radial(Vec p) {
        return Math.hypot(p.x()-area.center().x(),p.z()-area.center().z());
    }
}
