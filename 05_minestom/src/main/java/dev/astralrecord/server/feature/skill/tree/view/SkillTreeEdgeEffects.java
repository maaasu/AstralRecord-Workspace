package dev.astralrecord.server.feature.skill.tree.view;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

/** Paperと同じ点間隔・色。端点はアイコンと重ならないよう送らない。 */
final class SkillTreeEdgeEffects {
    private static final double SPACING = .75d;
    private static final int MIN = 6, MAX = 16;
    private static final double Y_OFFSET = .02d;

    private SkillTreeEdgeEffects() {}

    static List<Pos> points(Point from, Point to) {
        double length = from.distance(to);
        if (!Double.isFinite(length) || length <= 0d) return List.of();
        int count = Math.clamp((int) Math.ceil(length / SPACING), MIN, MAX);
        var positions = new ArrayList<Pos>(count);
        for (int i = 1; i <= count; i++) {
            double t = (double) i / (count + 1);
            positions.add(new Pos(from.x() * (1-t) + to.x() * t,
                    from.y() * (1-t) + to.y() * t + Y_OFFSET,
                    from.z() * (1-t) + to.z() * t));
        }
        return List.copyOf(positions);
    }

    static ParticlePacket dust(Point at, SkillTreeViewPlan.Connection state) {
        var color = switch (state) {
            case LOCKED -> TextColor.color(255, 95, 95);
            case CONNECTED -> TextColor.color(95, 175, 255);
            case UNLOCKED -> TextColor.color(120, 255, 135);
        };
        return new ParticlePacket(Particle.DUST.withProperties(color, 1.1f), at, new Vec(.015d), 0f, 1);
    }
}
