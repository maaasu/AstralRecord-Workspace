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

/** 昇格地点の軌跡と光輪。形状全体を閲覧者ごとの密度で均等に間引く。 */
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
        return source.isOnline() && !source.isRemoved() && !source.isDead() && source.getInstance() == world
                && source.getPosition().distanceSquared(origin) <= 16 * 16;
    }

    public static List<Frame> frames(int level, boolean rebirth) {
        var result = new ArrayList<Frame>();
        if (level <= 0) {
            // 四隅の紫の光を上げ、最後にクラスの紋章を描く。
            result.add(new Frame(0, ring(.85, .15, 16, VIOLET)));
            for (int step = 0; step < 4; step++) {
                double progress = (step + 1) / 4d;
                result.add(new Frame(2 + step * 3, trails(4, progress * Math.PI / 4,
                        1.1 - .48 * progress, .3 + 1.65 * progress, VIOLET, LAVENDER)));
            }
            var crest = new ArrayList<Point>();
            for (int i = 0; i < 32; i++) {
                double a = Math.PI * 2 * i / 32;
                crest.add(point(a, .4 + .65 * Math.pow(Math.cos(2 * a), 4), 2.20, LAVENDER));
            }
            result.add(new Frame(13, List.copyOf(crest)));
        } else if (rebirth) {
            // 二筋の軌跡をらせん状に立ち上げ、頭上から水色の輪を広げる。
            result.add(new Frame(0, ring(1.12, .16, 20, BLUE)));
            for (int step = 0; step < 6; step++) {
                double progress = (step + 1) / 6d;
                result.add(new Frame(2 + step * 2, trails(2, progress * Math.PI * 2,
                        1.22 - .65 * progress, .32 + 2.05 * progress, BLUE, AQUA)));
            }
            result.add(new Frame(15, ring(.83, 2.52, 20, AQUA)));
            result.add(new Frame(19, ring(1.30, 2.64, 24, AQUA)));
        } else {
            // 金色の光柱が広がり、和音に合わせて弧を描く火花が外へ開く。
            result.add(new Frame(0, ring(.7, .12, 20, AMBER)));
            for (int step = 0; step < 4; step++) {
                double progress = (step + 1) / 4d;
                result.add(new Frame(2 + step * 3, trails(5, progress * .85,
                        1.2 - .55 * progress, .35 + 1.85 * progress, AMBER, GOLD)));
            }
            for (int step = 0; step < 3; step++) {
                var crown = new ArrayList<Point>();
                for (int ray = 0; ray < 8; ray++) {
                    double angle = ray * Math.PI / 4;
                    for (int dot = 0; dot < 4; dot++) {
                        double t = (step + dot / 4d) / 3d;
                        crown.add(point(angle, .62 + 1.65 * t, 2.22 + Math.sin(Math.PI * t) * .72 - .4 * t,
                                dot == 3 ? GOLD : AMBER));
                    }
                }
                result.add(new Frame(14 + step * 3, List.copyOf(crown)));
            }
        }
        return List.copyOf(result);
    }

    private static List<Point> trails(int arms, double rotation, double radius, double height,
                                      Particle tail, Particle tip) {
        var points = new ArrayList<Point>();
        for (int arm = 0; arm < arms; arm++) {
            double angle = rotation + arm * Math.PI * 2 / arms;
            for (int dot = 0; dot < 6; dot++) {
                double lag = (5 - dot) / 5d;
                points.add(point(angle - .62 * lag, radius + .12 * lag, height - .32 * lag,
                        dot >= 4 ? tip : tail));
            }
        }
        return List.copyOf(points);
    }

    private static List<Point> ring(double radius, double height, int size, Particle color) {
        var points = new ArrayList<Point>();
        for (int index = 0; index < size; index++) points.add(point(Math.PI * 2 * index / size, radius, height, color));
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
