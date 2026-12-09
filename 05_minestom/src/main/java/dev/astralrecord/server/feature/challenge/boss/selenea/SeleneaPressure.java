package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.Instance;

/** Selenea's separate one-tick projectile and ground-wave clock. */
public final class SeleneaPressure {
    private static final int MAX_BOLTS=108, MAX_WAVES=3;
    private static final double SPEED=.35, DAMAGE=.22;
    private final Instance arena;
    private final Vec center;
    private final boolean field;
    private final double radius;
    private final List<Bolt> bolts=new ArrayList<>();
    private final List<SeleneaGroundWave> waves=new ArrayList<>();
    private Charge charge;
    private long nextVolley, nextWave;
    private long last=Long.MIN_VALUE;

    public SeleneaPressure(Instance arena,Vec center,boolean field,long tick) {
        this.arena=arena;
        this.center=center;
        this.field=field;
        this.radius=field?SeleneaAttackArea.FIELD_RADIUS:SeleneaAttackArea.ARENA_RADIUS;
        this.nextVolley=tick+40;
        this.nextWave=tick+60;
    }

    public Frame tick(long tick,boolean suspended,Vec body,int partySize,UUID preferred,List<Hittable> roster) {
        if(tick<=last) return Frame.EMPTY;
        last=tick;
        var active=roster.stream().filter(p->p.member.alive() && arena.getUuid().equals(p.member.world())
                && Double.isFinite(p.member.feet().lengthSquared())).toList();
        if(suspended || active.isEmpty()) {
            bolts.clear();
            waves.clear();
            charge=null;
            nextVolley=tick+30;
            nextWave=tick+40;
            return Frame.EMPTY;
        }
        var primary=active.stream().filter(p->p.member.id().equals(preferred)).findFirst()
                .orElseGet(()->active.stream().min(Comparator.comparingDouble(p->horizontal(p.member.feet(),body))).orElseThrow());
        List<SeleneaImpact.Hit> hits=new ArrayList<>();
        List<Vec> trails=new ArrayList<>();
        for(var i=bolts.iterator();i.hasNext();) {
            Bolt bolt=i.next();
            var target=active.stream().filter(p->p.member.id().equals(bolt.target)).findFirst().orElse(null);
            if(target==null || tick-bolt.born>300) { i.remove(); continue; }
            Vec from=bolt.point, to=from.add(bolt.direction.mul(Math.min(5,tick-bolt.last)*SPEED));
            bolt.last=tick;
            double at=intersection(from,to,target.low,target.high);
            if(Double.isFinite(at) && SeleneaSealProximity.visible(arena,from,from.lerp(to,at))) {
                hits.add(new SeleneaImpact.Hit(target.member.id(),DAMAGE));
                i.remove();
            } else if(!SeleneaSealProximity.visible(arena,from,to)) i.remove();
            else {
                bolt.point=to;
                if((tick-bolt.born)%2==0) trails.add(to);
            }
        }
        var waveRoster=active.stream().map(Hittable::member).toList();
        for(var i=waves.iterator();i.hasNext();) {
            var wave=i.next();
            hits.addAll(wave.tick(tick,waveRoster));
            if(wave.ended()) i.remove();
        }
        if(charge!=null && !charge.target.equals(primary.member.id())) charge=null;
        if(charge==null && tick>=nextVolley) {
            nextVolley=tick+60;
            charge=new Charge(primary.member.id(),primary.member.feet().add(0,.9,0),tick+30);
        }
        boolean released=charge!=null && tick>=charge.due;
        if(released) {
            var sources=new ArrayList<Vec>();
            sources.add(body.add(0,3,0));
            int clones=Math.clamp(partySize-1,0,5);
            for(int j=0;j<clones;j++) {
                double angle=j*Math.PI*2/clones;
                sources.add(body.add(Math.cos(angle)*3.5,4,Math.sin(angle)*3.5));
            }
            for(Vec source:sources) {
                if(!arena.isChunkLoaded(source)) continue;
                Vec flat=charge.aim.sub(source).withY(0);
                Vec forward=flat.lengthSquared()<.001?new Vec(1,0,0):flat.normalize();
                Vec side=new Vec(-forward.z(),0,forward.x());
                for(int j=-1;j<=1 && bolts.size()<MAX_BOLTS;j++) {
                    Vec point=source.add(side.mul(j*.45));
                    Vec direction=charge.aim.sub(point);
                    if(direction.lengthSquared()<.001) direction=forward;
                    bolts.add(new Bolt(point,direction.normalize(),charge.target,tick));
                }
            }
            charge=null;
        }
        if(tick>=nextWave) {
            nextWave=tick+100;
            if(waves.size()<MAX_WAVES) waves.add(new SeleneaGroundWave(arena,center,radius,field,tick));
        }
        return new Frame(charge==null?null:charge.aim,released,bolts.size(),
                waves.stream().map(SeleneaGroundWave::radius).toList(),List.copyOf(trails),List.copyOf(hits));
    }

    private static double horizontal(Vec a,Vec b) {
        double x=a.x()-b.x(), z=a.z()-b.z();
        return x*x+z*z;
    }

    /** First fraction of the segment inside the target's expanded bounding box. */
    private static double intersection(Vec from,Vec to,Vec low,Vec high) {
        double[] clip={0,1};
        Vec d=to.sub(from);
        return clip(clip,low.x()-.25-from.x(),high.x()+.25-from.x(),d.x())
                && clip(clip,low.y()-.25-from.y(),high.y()+.25-from.y(),d.y())
                && clip(clip,low.z()-.25-from.z(),high.z()+.25-from.z(),d.z()) ? clip[0] : Double.NaN;
    }

    private static boolean clip(double[] extent,double low,double high,double delta) {
        if(Math.abs(delta)<1e-8) return low<=0 && high>=0;
        double a=low/delta,b=high/delta;
        extent[0]=Math.max(extent[0],Math.min(a,b));
        extent[1]=Math.min(extent[1],Math.max(a,b));
        return extent[0]<=extent[1];
    }

    public record Hittable(SeleneaEncounter.Participant member,Vec low,Vec high) {}
    public record Frame(Vec lockedAim,boolean released,int bolts,List<Double> waveRadius,List<Vec> trails,List<SeleneaImpact.Hit> hits) {
        public static final Frame EMPTY=new Frame(null,false,0,List.of(),List.of(),List.of());
    }
    private record Charge(UUID target,Vec aim,long due) {}
    private static final class Bolt {
        public Vec point;
        public final Vec direction;
        public final UUID target;
        public final long born;
        public long last;
        public Bolt(Vec point,Vec direction,UUID target,long tick) {
            this.point=point;this.direction=direction;this.target=target;this.born=tick;this.last=tick;
        }
    }
}
