package dev.astralrecord.server.feature.challenge.boss.selenea;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;

/** Transfer intent and encounter-local locks. No chunk acquisition or teleport inside this class. */
public final class SeleneaSupportGates {
    private static final Set<String> HARM=Set.of("magma_block","campfire","soul_campfire","cactus",
            "fire","soul_fire","sweet_berry_bush","powder_snow");
    private static final Outcome NONE=new Outcome(null,false);
    private final Instance arena;
    private final Vec center;
    private final Map<UUID,Ticket> awaiting=new HashMap<>();
    private final Set<UUID> locked=new java.util.HashSet<>();
    private final Map<UUID,Long> warnings=new HashMap<>();

    public SeleneaSupportGates(Instance arena,Vec center) { this.arena=arena; this.center=center; }

    public Outcome request(UUID player,UUID room,Vec position,boolean opened,Set<SeleneaSupportWaves.Role> living,long tick) {
        if(!arena.getUuid().equals(room)) {
            forget(player);
            return NONE;
        }
        if(!opened || awaiting.containsKey(player)) return NONE;
        SeleneaSupportWaves.Role chosen=null;
        boolean outbound=false;
        for(var role:SeleneaSupportWaves.Role.values()) {
            if(inside(position,outer(role))) { chosen=role; break; }
            if(inside(position,inner(role))) { chosen=role; outbound=true; break; }
        }
        if(chosen==null) {
            locked.remove(player);
            return NONE;
        }
        if(locked.contains(player) || outbound && !living.contains(chosen)) return NONE;
        Vec destination=outbound?outer(chosen):inner(chosen);
        if(!safeLanding(arena,destination)) {
            if(tick<warnings.getOrDefault(player,Long.MIN_VALUE)) return NONE;
            warnings.put(player,tick+40);
            return new Outcome(null,true);
        }
        var ticket=new Ticket(player,chosen,destination);
        awaiting.put(player,ticket);
        return new Outcome(ticket,false);
    }

    public void finish(Ticket ticket,boolean landed) {
        if(ticket==null || awaiting.get(ticket.player)!=ticket) return;
        awaiting.remove(ticket.player);
        if(landed) locked.add(ticket.player);
    }

    public void retain(Set<UUID> participants) {
        awaiting.keySet().retainAll(participants);
        locked.retainAll(participants);
        warnings.keySet().retainAll(participants);
    }

    public void close() { awaiting.clear(); locked.clear(); warnings.clear(); }

    private void forget(UUID player) { awaiting.remove(player); locked.remove(player); warnings.remove(player); }
    private Vec inner(SeleneaSupportWaves.Role role) { return role.anchor(center,26,0); }
    private Vec outer(SeleneaSupportWaves.Role role) { return role.anchor(center,63,3); }

    private static boolean inside(Vec point,Vec base) {
        double y=point.y()-base.y(),x=point.x()-base.x(),z=point.z()-base.z();
        return y>=-.5 && y<=3.2 && x*x+z*z<=1.4*1.4;
    }

    public static boolean safeLanding(Instance arena,Vec point) {
        var dimension=MinecraftServer.getDimensionTypeRegistry().get(arena.getDimensionType());
        if(dimension==null || !Double.isFinite(point.lengthSquared()) || point.y()-.05<dimension.minY()
                || point.y()+1.9>=dimension.maxY()) return false;
        for(double x:new double[]{-.31,.31}) for(double z:new double[]{-.31,.31}) {
            Vec foot=point.add(x,0,z);
            if(!arena.isChunkLoaded(foot) || !arena.getWorldBorder().inBounds(foot)) return false;
            Vec below=foot.sub(0,.05,0);
            Block floor=arena.getBlock(below);
            var shape=floor.collisionShape();
            if(!floor.solid() || unsafe(floor) || shape.relativeStart().samePoint(shape.relativeEnd())
                    || Math.abs(below.blockY()+shape.relativeEnd().y()-point.y())>.01) return false;
            for(double y:new double[]{.1,1,1.9}) {
                Block b=arena.getBlock(foot.add(0,y,0));
                var body=b.collisionShape();
                if(unsafe(b) || !body.relativeStart().samePoint(body.relativeEnd())) return false;
            }
        }
        return true;
    }

    private static boolean unsafe(Block b) {
        return b.liquid() || "true".equals(b.getProperty("waterlogged")) || HARM.contains(b.key().value());
    }

    public record Ticket(UUID player,SeleneaSupportWaves.Role role,Vec destination) {}
    public record Outcome(Ticket transfer,boolean blockedWarning) {}
}
