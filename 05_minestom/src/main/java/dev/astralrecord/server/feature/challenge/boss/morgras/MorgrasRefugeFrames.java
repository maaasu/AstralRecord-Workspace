package dev.astralrecord.server.feature.challenge.boss.morgras;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minestom.server.coordinate.Pos;

/** Java V3 refuge display: stable tile frames, descending lanterns, rising five-tick wards. */
public final class MorgrasRefugeFrames {
    public enum Art {
        TILE("tile"), LANTERN("lantern"), WARD("ward");
        public final String model;
        Art(String shape) { model = "astralrecord:morgras_refuge_" + shape; }
    }

    public record Pose(Art art, Pos at, int frame) {}
    private static final Comparator<MorgrasRefugePlan.Cell> ORDER = Comparator
            .comparingInt(MorgrasRefugePlan.Cell::x).thenComparingInt(MorgrasRefugePlan.Cell::z);

    public static Pose sample(Art art, Pos floor, double progress) {
        double p = Math.clamp(progress,0,1);
        int phase = p < .45 ? 0 : p < .78 ? 1 : 2;
        return switch (art) {
            case TILE -> new Pose(art,floor.add(0,.035,0),phase);
            case LANTERN -> new Pose(art,floor.add(0,3.15-1.15*p,0).withView((float)(150*p),0),phase);
            case WARD -> new Pose(art,floor.add(0,.08+.55*p,0),0);
        };
    }

    public static List<Pos> anchors(Set<MorgrasRefugePlan.Cell> tiles, int y) {
        var remaining = new HashSet<>(tiles);
        var anchors = new ArrayList<Pos>();
        for (var seed : tiles.stream().sorted(ORDER).toList()) {
            if (!remaining.remove(seed)) continue;
            var island = new ArrayList<MorgrasRefugePlan.Cell>();
            var queue = new ArrayDeque<MorgrasRefugePlan.Cell>();
            queue.add(seed);
            double sx=0,sz=0;
            while(!queue.isEmpty()) {
                var cell = queue.removeFirst();
                island.add(cell);
                sx+=cell.x()+.5;
                sz+=cell.z()+.5;
                for (var next : List.of(cell.offset(-1,0),cell.offset(1,0),cell.offset(0,-1),cell.offset(0,1)))
                    if (remaining.remove(next)) queue.add(next);
            }
            var mean = new Pos(sx/island.size(),y,sz/island.size());
            if (island.stream().anyMatch(c->c.x()==mean.blockX() && c.z()==mean.blockZ())) anchors.add(mean);
            else {
                var nearest = island.stream().sorted(ORDER).map(c->new Pos(c.x()+.5,y,c.z()+.5))
                        .min(Comparator.comparingDouble(p -> p.distanceSquared(mean))).orElseThrow();
                anchors.add(nearest);
            }
        }
        return List.copyOf(anchors);
    }
}
