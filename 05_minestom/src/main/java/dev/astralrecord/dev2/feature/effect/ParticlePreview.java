package dev.astralrecord.dev2.feature.effect;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.timer.TaskSchedule;

/** 指定地点の近くにいるプレイヤーへ診断用のパーティクルを表示する。 */
public final class ParticlePreview {
    private static final int TICKS_PER_SECOND = 20;
    private static final int DISPLAY_INTERVAL_TICKS = 10;
    private static final int VIEWER_DISTANCE = 64;
    private static final double VIEWER_DISTANCE_SQUARED = VIEWER_DISTANCE * VIEWER_DISTANCE;
    private static final int BEDROCK_MAX_CANDIDATES = 96;

    private static final Particle.Dust BEDROCK_WARNING = dust(255, 155, 45, 1.0f);
    private static final Particle.Dust BEDROCK_SAFE = dust(70, 235, 120, 1.0f);
    private static final Particle.Dust BEDROCK_IMPACT = dust(255, 80, 65, 1.0f);
    private static final Particle.Dust BEDROCK_NEUTRAL = dust(210, 235, 255, 0.8f);

    private ParticlePreview() {}

    /**
     * サーバーの tick スレッドで初回表示し、指定時間内は同じ中心に繰り返し表示する。
     *
     * @param amount 標準密度の表示点数。1～256
     * @param seconds 表示時間。0 は初回のみ、1～300 は10 tick ごとに繰り返す
     * @param active 実行した接続が同じインスタンスで操作を続けられるかを判定する
     */
    public static void show(Instance instance, Pos center, DiagnosticParticles.Definition definition,
                            int amount, int seconds, BooleanSupplier active) {
        if (!instance.isRegistered() || !active.getAsBoolean()) return;
        Particle.Dust bedrock = bedrockParticle(definition.particle());
        display(instance, center, definition, bedrock, amount);
        if (seconds == 0) return;

        // インスタンスが破棄されても終了判定が届くようにサーバーのスケジューラで管理する。
        var interval = TaskSchedule.tick(DISPLAY_INTERVAL_TICKS);
        MinecraftServer.getSchedulerManager().scheduleTask(new Supplier<>() {
            private int remaining = seconds * TICKS_PER_SECOND / DISPLAY_INTERVAL_TICKS - 1;

            @Override
            public TaskSchedule get() {
                if (!instance.isRegistered() || !active.getAsBoolean()) return TaskSchedule.stop();
                display(instance, center, definition, bedrock, amount);
                return --remaining == 0 ? TaskSchedule.stop() : interval;
            }
        }, interval);
    }

    private static void display(Instance instance, Pos center, DiagnosticParticles.Definition definition,
                                Particle.Dust bedrockParticle, int amount) {
        List<Pos> points = createCandidates(center, amount, ThreadLocalRandom.current());
        var javaPackets = new ParticlePacket[points.size()];
        var bedrockPackets = new ParticlePacket[points.size()];
        var nearby = new int[points.size()];
        double reach = VIEWER_DISTANCE + distributionRadius(amount);

        for (Player viewer : instance.getPlayers()) {
            Pos position = viewer.getPosition();
            if (!viewer.isOnline() || viewer.getInstance() != instance
                    || position.distanceSquared(center) > reach * reach) continue;
            boolean bedrock = BedrockInventoryBridge.isBedrock(viewer);
            if (bedrock && definition.hideForBedrock()) continue;

            int count = 0;
            for (int index = 0; index < points.size(); index++) {
                if (position.distanceSquared(points.get(index)) <= VIEWER_DISTANCE_SQUARED) nearby[count++] = index;
            }
            int selected = sampleCount(count, bedrock);
            ParticlePacket[] packets = bedrock ? bedrockPackets : javaPackets;
            Particle particle = bedrock ? bedrockParticle : definition.particle();
            float speed = bedrock ? 0 : definition.speed();
            for (int ordinal = 0; ordinal < selected; ordinal++) {
                int index = nearby[sampleIndex(ordinal, count, selected)];
                if (packets[index] == null) {
                    packets[index] = new ParticlePacket(particle, points.get(index), Vec.ZERO, speed, 1);
                }
                viewer.sendPacket(packets[index]);
            }
        }
    }

    static List<Pos> createCandidates(Pos center, int amount, RandomGenerator random) {
        if (amount == 1) return List.of(center);

        double radius = distributionRadius(amount);
        double radiusSquared = radius * radius;
        Map<PointKey, Pos> points = new LinkedHashMap<>();
        for (int index = 0; index < amount * 2; index++) {
            double x;
            double y;
            double z;
            do {
                x = random.nextDouble(-radius, radius);
                y = random.nextDouble(-radius, radius);
                z = random.nextDouble(-radius, radius);
            } while (x * x + y * y + z * z > radiusSquared);

            Pos point = center.add(x, y, z);
            var key = new PointKey(Math.round(point.x() * 1.0e6), Math.round(point.y() * 1.0e6),
                    Math.round(point.z() * 1.0e6));
            points.putIfAbsent(key, point);
        }
        return List.copyOf(points.values());
    }

    private static double distributionRadius(int amount) {
        return amount == 1 ? 0 : Math.min(2.0, 0.25 + Math.sqrt(amount) * 0.08);
    }

    /** 標準密度では、描画距離内の候補点から半数を選ぶ。 */
    static int sampleCount(int candidates, boolean bedrock) {
        int eligible = bedrock ? Math.min(candidates, BEDROCK_MAX_CANDIDATES) : candidates;
        return (eligible + 1) / 2;
    }

    static int sampleIndex(int ordinal, int candidates, int selected) {
        return selected == 1 ? candidates / 2
                : (int) Math.round((double) ordinal * (candidates - 1) / (selected - 1));
    }

    static Particle.Dust bedrockParticle(Particle particle) {
        if (particle instanceof Particle.Dust dust) return dust.withScale(Math.min(1.0f, dust.scale()));
        if (particle instanceof Particle.DustColorTransition dust) {
            return Particle.DUST.withProperties(dust.color(), Math.min(1.0f, dust.scale()));
        }
        if (particle == Particle.ANGRY_VILLAGER) return BEDROCK_WARNING;
        if (particle == Particle.HAPPY_VILLAGER || particle == Particle.HEART) return BEDROCK_SAFE;
        if (particle == Particle.EXPLOSION || particle == Particle.EXPLOSION_EMITTER
                || particle instanceof Particle.Flash) return BEDROCK_IMPACT;
        return BEDROCK_NEUTRAL;
    }

    private static Particle.Dust dust(int red, int green, int blue, float scale) {
        return Particle.DUST.withProperties(TextColor.color(red, green, blue), scale);
    }

    private record PointKey(long x, long y, long z) {}
}
