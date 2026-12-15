package dev.astralrecord.server.feature.skill.effect;

import java.util.Set;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

/** 接続の種類に関わらず範囲と着弾を伝える粒子・効果音。 */
public final class SkillVisuals {
    private static final double VIEW_DISTANCE_SQUARED = 32 * 32;
    private static final Predicate<Player> ALL_VIEWERS = ignored -> true;

    private SkillVisuals() {}

    public static void point(Instance instance, Vec point, Particle particle) {
        point(instance, point, particle, Set.of());
    }

    public static void point(Instance instance, Vec point, Particle particle, Set<Player> alreadyShown) {
        point(instance, point, particle, viewer -> !alreadyShown.contains(viewer));
    }

    public static void point(Instance instance, Vec point, Particle particle, Predicate<Player> filter) {
        var packet = new ParticlePacket(particle, point, Vec.ZERO, 0, 1);
        for (var viewer : instance.getPlayers()) {
            if (filter.test(viewer) && viewer.getPosition().distanceSquared(point) <= VIEW_DISTANCE_SQUARED)
                viewer.sendPacket(packet);
        }
    }

    /** 固定中心の点群は、中心の近くにいる同じ閲覧者にまとめて送る。 */
    public static void pattern(Instance instance, Vec center, java.util.List<Vec> points, Particle particle) {
        pattern(instance, center, points, particle, Vec.ZERO, 0f, 1);
    }

    public static void pattern(Instance instance, Vec center, java.util.List<Vec> points, Particle particle,
                        Vec spread, float speed, int count) {
        var viewers = instance.getPlayers().stream()
                .filter(viewer -> viewer.getPosition().distanceSquared(center) <= VIEW_DISTANCE_SQUARED).toList();
        if (viewers.isEmpty()) return;
        for (var point : points) {
            var packet = new ParticlePacket(particle, point, spread, speed, count);
            for (var viewer : viewers) viewer.sendPacket(packet);
        }
    }

    public static void cloud(Instance instance, Vec center, Particle particle, Vec spread, float speed, int count) {
        cloud(instance, center, particle, spread, speed, count, ALL_VIEWERS);
    }

    public static void cloud(Instance instance, Vec center, Particle particle, Vec spread, float speed, int count,
                             Predicate<Player> filter) {
        var packet = new ParticlePacket(particle, center, spread, speed, count);
        for (var viewer : instance.getPlayers()) {
            if (filter.test(viewer) && viewer.getPosition().distanceSquared(center) <= VIEW_DISTANCE_SQUARED)
                viewer.sendPacket(packet);
        }
    }

    public static void line(Instance instance, Vec start, Vec end, double spacing, Particle particle) {
        line(instance, start, end, spacing, particle, ALL_VIEWERS);
    }

    public static void line(Instance instance, Vec start, Vec end, double spacing, Particle particle,
                            Predicate<Player> filter) {
        int steps = Math.max(1, (int) Math.ceil(start.distance(end) / spacing));
        for (int index = 1; index <= steps; index++) {
            point(instance, start.lerp(end, index / (double) steps), particle, filter);
        }
    }

    public static void ring(Instance instance, Vec center, double radius, int points, Particle particle) {
        ring(instance, center, radius, points, particle, ALL_VIEWERS);
    }

    public static void ring(Instance instance, Vec center, double radius, int points, Particle particle,
                            Predicate<Player> filter) {
        for (int index = 0; index < points; index++) {
            double angle = 2 * Math.PI * index / points;
            point(instance, center.add(radius * Math.cos(angle), 0, radius * Math.sin(angle)), particle, filter);
        }
    }

    public static void arc(Instance instance, Vec origin, Vec forward, Vec right, double radius,
                    double start, double end, int points, Particle particle) {
        arc(instance, origin, forward, right, radius, start, end, points, particle, ALL_VIEWERS);
    }

    public static void arc(Instance instance, Vec origin, Vec forward, Vec right, double radius,
                    double start, double end, int points, Particle particle, Predicate<Player> filter) {
        for (int index = 1; index <= points; index++) {
            double angle = Math.toRadians(start + (end - start) * index / points);
            Vec offset = forward.mul(radius * Math.cos(angle)).add(right.mul(radius * Math.sin(angle)));
            point(instance, origin.add(offset), particle, filter);
        }
    }

    public static void sound(Instance instance, Vec point, String key, float volume, float pitch) {
        var sound = Sound.sound(Key.key(key), Sound.Source.PLAYER, volume, pitch);
        for (var viewer : instance.getPlayers()) {
            if (viewer.getPosition().distanceSquared(point) <= VIEW_DISTANCE_SQUARED) viewer.playSound(sound, point);
        }
    }
}
