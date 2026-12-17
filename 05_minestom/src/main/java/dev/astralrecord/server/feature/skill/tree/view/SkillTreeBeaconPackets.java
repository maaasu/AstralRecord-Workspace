package dev.astralrecord.server.feature.skill.tree.view;

import java.util.ArrayList;
import java.util.Map;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;

/** 対象プレイヤーにだけ出す、習得スキルノードの目印。実ブロックは置かない。 */
final class SkillTreeBeaconPackets {
    static final double RANGE = 110;
    static final double WIDTH = .36, HEIGHT = 12, DEPTH = .08, OFFSET = 2.95;
    record Site(Pos position, Block color) {}
    record Beacon(Entity display, Pos site, double scale, Block color) {}

    private SkillTreeBeaconPackets() {}

    static double horizontalDistanceSquared(Pos a, Pos b) {
        double x = a.x()-b.x(), z = a.z()-b.z();
        return x*x+z*z;
    }

    static double scale(Pos site, Pos viewer) {
        double distance = Math.hypot(site.x()-viewer.x(),site.z()-viewer.z());
        return Double.isFinite(distance) ? Math.clamp((distance-1)/4,0,1) : 0;
    }

    static void reconcile(Player viewer, Map<String,Beacon> shown, Map<String,Site> sites) {
        final var position = viewer.getPosition();
        var removed = new ArrayList<Integer>();
        shown.entrySet().removeIf(entry -> {
            var next = sites.get(entry.getKey());
            if (next != null && next.position().equals(entry.getValue().site()) && scale(next.position(),position)>0) return false;
            removed.add(entry.getValue().display().getEntityId());
            return true;
        });
        if (!removed.isEmpty() && viewer.isOnline()) viewer.sendPacket(new DestroyEntitiesPacket(removed));
        sites.forEach((id,target) -> {
            var site = target.position();
            var next = scale(site,position);
            if (!(next > 0)) return;
            var old = shown.get(id);
            if (old != null && old.color().equals(target.color()) && Math.abs(old.scale()-next) < .0025) return;
            var entity = old == null ? new Entity(EntityType.BLOCK_DISPLAY) : old.display();
            entity.editEntityMeta(BlockDisplayMeta.class,meta -> {
                meta.setBlockState(target.color());
                if (old == null) {
                    meta.setBillboardRenderConstraints(BillboardConstraints.FIXED);
                    meta.setBrightness(15,15);
                    meta.setViewRange(512);
                    meta.setTransformationInterpolationDuration(2);
                }
                meta.setTranslation(new Vec(-WIDTH*next/2,0,-DEPTH*next/2));
                meta.setScale(new Vec(WIDTH*next,HEIGHT*next,DEPTH*next));
            });
            if (old == null) SkillTreeDisplays.send(viewer,entity,site.add(0,OFFSET,0));
            else viewer.sendPacket(entity.getMetadataPacket());
            shown.put(id,new Beacon(entity,site,next,target.color()));
        });
    }

    record Hit(String node, Pos site, double distance) {}

    static java.util.Optional<Hit> target(Pos viewer, Pos eye, Vec direction, Map<String,Beacon> shown) {
        double length = direction.length();
        if (!(length > 0) || !Double.isFinite(length)) return java.util.Optional.empty();
        var forward = direction.div(length);
        var hits = new java.util.ArrayList<Hit>();
        shown.forEach((id,beacon) -> {
            var site = beacon.site();
            double horizontal = horizontalDistanceSquared(site,viewer);
            if (!(horizontal >= 25 && horizontal <= RANGE * RANGE)) return;
            double s = scale(site,viewer);
            var min = site.add(-WIDTH*s/2,OFFSET,-DEPTH*s/2);
            var max = site.add(WIDTH*s/2,OFFSET+HEIGHT*s,DEPTH*s/2);
            double at = rayDistance(eye,forward,min,max);
            if (Double.isFinite(at)) hits.add(new Hit(id,site,at));
        });
        return hits.stream().min(java.util.Comparator.comparingDouble(Hit::distance).thenComparing(Hit::node));
    }

    private static double rayDistance(Pos from, Vec direction, Pos min, Pos max) {
        double near = 0, far = RANGE;
        double[] origins = {from.x(), from.y(), from.z()};
        double[] rates = {direction.x(), direction.y(), direction.z()};
        double[] low = {min.x(), min.y(), min.z()}, high = {max.x(), max.y(), max.z()};
        for (int dim = 0; dim < 3; dim++) {
            double value = origins[dim], delta = rates[dim];
            if (Math.abs(delta) < 1e-9) {
                if (!(value >= low[dim] && value <= high[dim])) return Double.NaN;
            } else {
                double a = (low[dim] - value)/delta, b = (high[dim] - value)/delta;
                near = Math.max(near, Math.min(a,b));
                far = Math.min(far, Math.max(a,b));
                if (!(near <= far)) return Double.NaN;
            }
        }
        return near;
    }

    static boolean pathClear(Pos eye,Vec direction,double distance,java.util.function.Predicate<Pos> canSee) {
        double length = direction.length();
        if (!(length > 0) || !Double.isFinite(length) || !(distance >= 0 && distance <= RANGE)) return false;
        Vec forward = direction.div(length);
        for (double i = 0; i < distance; i += .25) {
            if (!canSee.test(eye.add(forward.mul(i)))) return false;
        }
        return true;
    }
}
