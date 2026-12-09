package dev.astralrecord.server.feature.challenge.boss.selenea;

import dev.astralrecord.server.feature.combat.effect.DiagnosticParticles;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

/** Vanilla warning outlines for a client without the matching presentation pack. */
public final class SeleneaFallbackWarning {
    private static final int MAX_DANGER=320;
    private static final Particle DANGER=DiagnosticParticles.find("selenea_warning_edge").particle();
    private static final Particle SAFE=Particle.DUST.withProperties(TextColor.color(0x8affa4),.9f);
    private final SeleneaEncounter.Warning warning;
    private final Instance arena;
    private final Function<Player,SeleneaWarningPackets.Capability> capability;
    private final List<ParticlePacket> packets;
    private long lastTick=Long.MIN_VALUE;

    public SeleneaFallbackWarning(Instance arena, Function<Player,SeleneaWarningPackets.Capability> capability,
                           SeleneaEncounter.Warning warning) {
        this.warning=warning;
        this.arena=arena;
        this.capability=capability;
        var layout=outline(arena,warning);
        var values=new ArrayList<ParticlePacket>(layout.danger.size()+layout.safe.size());
        for(var point:layout.danger) values.add(new ParticlePacket(DANGER,point,Vec.ZERO,0,1));
        for(var point:layout.safe) values.add(new ParticlePacket(SAFE,point,Vec.ZERO,0,1));
        this.packets=List.copyOf(values);
    }

    public void sync(List<Player> allowed,long tick) {
        if(packets.isEmpty() || tick<=lastTick || tick<warning.start() || tick>=warning.ends()) return;
        if(lastTick!=Long.MIN_VALUE && tick-lastTick<5) return;
        lastTick=tick;
        for(Player p:allowed) {
            var mode=capability.apply(p);
            if((mode==null || mode==SeleneaWarningPackets.Capability.NONE) && p.isOnline() && p.getInstance()==arena
                    && p.getPosition().distanceSquared(warning.area().center())<=64*64) p.sendPackets(packets);
        }
    }

    public static Outline outline(Instance arena,SeleneaEncounter.Warning warning) {
        var area=warning.area();
        if(!arena.getUuid().equals(area.instance())) return new Outline(List.of(),List.of());
        var floor=new SeleneaFloor(arena,area.center());
        var hazard=new ArrayList<Vec>();
        Vec center=area.center(), aim=area.direction(), side=new Vec(-aim.z(),0,aim.x());
        switch(area.shape()) {
            case INNER -> ring(hazard,center,11.99,64);
            case OUTER -> { ring(hazard,center,12.01,64); ring(hazard,center,area.radius()-.01,90); }
            case RETURN -> { ring(hazard,center,area.radius()+.01,64); ring(hazard,center,31.99,90); }
            case MARKS -> { for(Vec mark:area.marks()) ring(hazard,mark,4.99,64); }
            case FORK -> {
                for(int ray=-1;ray<=1;ray++) {
                    double a=ray*Math.PI/6,c=Math.cos(a),s=Math.sin(a);
                    Vec forward=new Vec(aim.x()*c+aim.z()*s,0,aim.z()*c-aim.x()*s);
                    Vec lateral=new Vec(-forward.z(),0,forward.x());
                    for(int sign : new int[]{-1,1}) {
                        var edge=center.add(lateral.mul(sign*1.24));
                        segment(hazard,edge.sub(forward.mul(.49)),edge.add(forward.mul(area.radius()-.1)),48);
                    }
                }
            }
            case PASSAGE,ULTIMATE_PASSAGE -> {
                double across=(area.shape()==SeleneaAttackArea.Shape.ULTIMATE_PASSAGE ? 2.75 : 6)+.05;
                if(area.radius()>across) {
                    double extent=Math.sqrt(area.radius()*area.radius()-across*across)-.05;
                    for(int sign : new int[]{-1,1}) {
                        var edge=center.add(side.mul(across*sign));
                        segment(hazard,edge.sub(aim.mul(extent)),edge.add(aim.mul(extent)),64);
                    }
                }
                ring(hazard,center,area.radius()-.01,96);
            }
            default -> { }
        }
        List<Vec> hazardFloor=hazard.stream().map(p->onFloor(floor,p)).filter(p->p!=null)
                .filter(p->area.hits(arena.getUuid(),p,floor::fieldFloor)).limit(MAX_DANGER).map(p->p.add(0,.12,0)).toList();
        var safe=new ArrayList<Vec>();
        if(warning.move()==SeleneaCadence.Move.SEALS || warning.move()==SeleneaCadence.Move.BLINK) {
            for(Vec anchor:warning.hints()) ring(safe,anchor,warning.move()==SeleneaCadence.Move.SEALS?3:1.5,36);
        }
        return new Outline(hazardFloor,safe.stream().map(p->onFloor(floor,p)).filter(p->p!=null).map(p->p.add(0,.12,0)).toList());
    }

    private static Vec onFloor(SeleneaFloor floor,Vec point) {
        Double surface=floor.nearbyFloor(point);
        return surface==null?null:point.withY(surface);
    }

    private static void ring(List<Vec> out,Vec center,double radius,int count) {
        if(radius<=0) return;
        for(int k=0;k<count;k++) {
            double a=2*Math.PI*k/count;
            out.add(center.add(radius*Math.cos(a),0,radius*Math.sin(a)));
        }
    }

    private static void segment(List<Vec> out,Vec from,Vec to,int count) {
        for(int k=0;k<count;k++) out.add(from.lerp(to,k/(double)(count-1)));
    }

    public record Outline(List<Vec> danger,List<Vec> safe) {}
}
