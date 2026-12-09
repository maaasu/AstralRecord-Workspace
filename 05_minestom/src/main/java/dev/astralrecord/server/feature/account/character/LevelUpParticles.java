package dev.astralrecord.server.feature.account.character;

import dev.astralrecord.server.feature.combat.effect.BedrockParticles;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.feature.player.hud.HudPlayer;
import dev.astralrecord.server.feature.player.setting.PlayerSettingPresentation;

/** 昇格地点の旧版演出。形状全体を閲覧者ごとの密度で均等に間引く。 */
public final class LevelUpParticles {
    public static final int BEDROCK_LIMIT = 96;
    private static final int RANGE = 64;
    private static final Particle GOLD = dust(0xffd36e, 1.1f);
    private static final Particle AMBER = dust(0xf3972e, .78f);
    private static final Particle BLUE = dust(0x5a9cf8, .78f);
    private static final Particle AQUA = dust(0x89e1ff, .65f);
    private static final Particle VIOLET = dust(0xcd9aff, .75f);
    private static final Particle LAVENDER = dust(0xebd4ff, .68f);

    public record Point(Vec offset, Particle color) {}
    public record Frame(int delay, List<Point> points) {}

    private LevelUpParticles() {}

    public static void play(Player source, int level, boolean rebirth) {
        Instance world = source.getInstance();
        if (world == null) return;
        Pos origin = source.getPosition();
        for (var frame : frames(level, rebirth)) {
            if (frame.delay() == 0) send(world, origin, frame);
            else source.scheduler().scheduleTask(() -> {
                if (stillNearby(source, world, origin)) send(world, origin, frame);
            }, TaskSchedule.tick(frame.delay()), TaskSchedule.stop());
        }
    }

    public static boolean stillNearby(Player source, Instance world, Pos origin) {
        return source.isOnline() && !source.isRemoved() && source.getInstance() == world
                && source.getPosition().distanceSquared(origin) <= 16 * 16;
    }

    public static List<Frame> frames(int level, boolean rebirth) {
        if (level <= 0) return List.of(new Frame(0, ring(.8, .2, 16, VIOLET)),
                new Frame(4, sparks(.25, VIOLET)), new Frame(8, sparks(.68, LAVENDER)));
        if (rebirth) return List.of(new Frame(0, ring(.48, .18, 12, BLUE)),
                new Frame(5, ring(.84, .27, 12, AQUA)));

        var burst = new ArrayList<>(ring(1.15, .13, 24, GOLD));
        for (int spoke = 0; spoke < 4; spoke++) {
            double angle = Math.PI * spoke / 2 + Math.PI / 4;
            for (int step = 0; step < 6; step++)
                burst.add(point(angle, 1.03 + step * .094, .16 + step * .37, GOLD));
        }
        var embers = new ArrayList<Point>();
        for (int ordinal = 0; ordinal < 16; ordinal++)
            embers.add(point(Math.PI * 2 * ordinal / 16, 1.35 + .28 * (ordinal % 4),
                    .19 + .14 * (ordinal % 3), AMBER));
        return List.of(new Frame(0, ring(.48, .12, 12, AMBER)), new Frame(3, List.copyOf(burst)),
                new Frame(6, ring(1.95, .15, 32, GOLD)), new Frame(11, ring(2.6, .13, 32, AMBER)),
                new Frame(17, List.copyOf(embers)));
    }

    private static List<Point> ring(double radius, double height, int size, Particle color) {
        var points = new ArrayList<Point>();
        for (int index = 0; index < size; index++) points.add(point(Math.PI * 2 * index / size, radius, height, color));
        return List.copyOf(points);
    }

    private static List<Point> sparks(double height, Particle color) {
        var points = new ArrayList<Point>();
        for (int step = 0; step < 4; step++) {
            double offset = .84 + .17 * height + .055 * step, rise = height + .12 * step;
            points.add(new Point(new Vec(offset, rise, offset * .54), color));
            points.add(new Point(new Vec(-offset, rise, -offset * .54), color));
        }
        return List.copyOf(points);
    }

    private static Point point(double angle, double radius, double height, Particle color) {
        return new Point(new Vec(radius * Math.cos(angle), height, radius * Math.sin(angle)), color);
    }

    public static List<Point> sample(List<Point> points, double scale, boolean bedrock) {
        int count = (int) Math.round(points.size() * scale);
        if (bedrock) count = Math.min(BEDROCK_LIMIT, count);
        if (count <= 0) return List.of();
        if (count == points.size()) return points;
        var visible = new ArrayList<Point>(count);
        for (int ordinal = 0; ordinal < count; ordinal++)
            visible.add(points.get(ordinal * points.size() / count));
        return visible;
    }

    private static void send(Instance world, Pos origin, Frame frame) {
        world.getEntityTracker().nearbyEntities(origin, RANGE + 1, EntityTracker.Target.PLAYERS, player -> {
            if (!player.isOnline() || player.getInstance() != world
                    || player.getPosition().distanceSquared(origin) > RANGE * RANGE) return;
            boolean bedrock = BedrockInventoryBridge.isBedrock(player);
            for (var point : sample(frame.points(), PlayerSettingPresentation.particleDensity(player), bedrock)) {
                Particle color = bedrock ? BedrockParticles.dustFor(point.color()) : point.color();
                var packet = new ParticlePacket(color, origin.add(point.offset()), Vec.ZERO, 0f, 1);
                if (player instanceof HudPlayer hud) hud.sendSampledParticle(packet);
                else player.sendPacket(packet);
            }
        });
    }

    private static Particle dust(int color, float size) {
        return Particle.DUST.withProperties(TextColor.color(color), size);
    }
}
