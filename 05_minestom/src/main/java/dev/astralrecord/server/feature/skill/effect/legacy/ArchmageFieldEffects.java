package dev.astralrecord.server.feature.skill.effect.legacy;

import java.util.Comparator;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.MagicCircles;
import dev.astralrecord.server.feature.skill.effect.MagicSkillEffects;
import dev.astralrecord.server.feature.skill.effect.MagicTerrain;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** アークメイジの固定位置に置く陣。設置後も同じプレイヤーとワールドを追跡する。 */
public final class ArchmageFieldEffects {
    public enum Field {
        AEGIS(0.08, 160, 20, Particle.ENCHANTED_HIT, true),
        RENEWAL(0.03, 120, 20, Particle.HEART, true),
        VIGOR(0.05, 140, 20, Particle.END_ROD, true),
        STASIS(0.2, 160, 20, Particle.SNOWFLAKE, false),
        REPULSION(0.5, 120, 30, Particle.CLOUD, false),
        METEOR(0.55, 120, 20, Particle.FLAME, false);

        public final double power;
        public final int duration;
        public final int pulse;
        public final Particle visual;
        public final boolean allies;

        Field(double power, int duration, int pulse, Particle visual, boolean allies) {
            this.power = power;
            this.duration = duration;
            this.pulse = pulse;
            this.visual = visual;
            this.allies = allies;
        }
    }

    private final MagicCircles circles;

    public ArchmageFieldEffects(MagicCircles circles) {
        this.circles = circles;
    }

    public boolean field(SkillEffects.Cast cast, Field field) {
        Vec center = MagicTerrain.archmageGround(cast, cast.positive("range", 16));
        if (center == null) return false;
        double radius = cast.positive("radius", 3);
        double power = cast.positive("power", field.power);
        int duration = cast.positiveInt("durationTicks", field.duration);
        int interval = cast.positiveInt("pulseTicks", field.pulse);
        if (duration < 10 || duration % 10 != 0 || interval < 10 || interval % 10 != 0) return false;
        Predicate<Player> influence = field.allies ? player -> inside(cast, player, center, radius, 2) : null;
        return openField(circles, cast, field.name(), center, radius, duration, interval, field.visual, influence,
                () -> pulse(cast, field, center, radius, power));
    }

    /** 固定位置の陣でスケジューラー、表示、終了、置換の契約を一か所に保つ。 */
    public static boolean openField(MagicCircles circles, SkillEffects.Cast cast, String scope, Vec center,
                             double radius, int duration, int interval, Particle visual,
                             Predicate<Player> influence, BooleanSupplier pulse) {
        var circle = circles.open(cast, scope, influence, null);
        cast.sound(center, "block.enchantment_table.use", 0.65f, 1.2f);
        draw(cast, center, radius, visual, false);
        int[] lastSoundAge = {-40};
        circle.repeat(duration / 10 + 1, 10, frame -> {
            int age = frame * 10;
            if (age >= duration) {
                SkillVisuals.ring(cast.instance(), center, radius * 0.75, 18, Particle.ENCHANT);
                return false;
            }
            boolean isPulse = age % interval == 0;
            draw(cast, center, radius, visual, isPulse);
            if (isPulse && pulse.getAsBoolean() && age - lastSoundAge[0] >= 40) {
                cast.sound(center, "block.amethyst_block.chime", 0.45f, 1.15f);
                lastSoundAge[0] = age;
            }
            return true;
        });
        return true;
    }

    public boolean healCircle(SkillEffects.Cast cast) {
        Vec center = MagicTerrain.archmageGround(cast, cast.positive("range", 16));
        if (center == null) return false;
        double radius = cast.positive("radius", 3);
        double healPercent = cast.positive("healPercent", 14);
        int duration = cast.positiveInt("durationTicks", 20);
        draw(cast, center, radius, Particle.HEART, true);
        cast.sound(center, "block.beacon.activate", 0.65f, 1.25f);
        var circle = circles.open(cast, null, target -> inside(cast, target, center, radius, 0.45), null);
        circle.repeat(duration, 1, age -> {
            if (age % 4 == 0) draw(cast, center, radius, Particle.HEART, false);
            for (var target : players(cast, center, radius, 0.45).toList()) {
                var current = stats(cast, target);
                if (current == null) continue;
                double amount = target.getAttributeValue(Attribute.MAX_HEALTH) * healPercent / 100;
                if (MagicSkillEffects.heal(cast, target, amount, current)) {
                    cast.clearCooldown("archmage_heal_circle");
                    SkillVisuals.point(cast.instance(), target.getPosition().asVec().add(0, 1, 0), Particle.HEART);
                    cast.sound(target.getPosition().asVec(), "block.beacon.activate", 0.45f, 1.6f);
                    return false;
                }
            }
            return true;
        });
        return true;
    }

    public boolean clearCircle(SkillEffects.Cast cast) {
        Vec center = MagicTerrain.archmageGround(cast, cast.positive("range", 12));
        if (center == null) return false;
        double radius = cast.positive("radius", 3);
        int duration = cast.positiveInt("durationTicks", 120);
        draw(cast, center, radius, Particle.END_ROD, true);
        var circle = circles.open(cast, null, target -> inside(cast, target, center, radius, 0.45), null);
        circle.repeat(duration, 1, age -> {
            if (age % 4 == 0) draw(cast, center, radius, Particle.END_ROD, false);
            for (var target : players(cast, center, radius, 0.45).toList()) {
                if (cast.clearNegativeEffects(target) > 0) {
                    SkillVisuals.point(cast.instance(), target.getPosition().asVec().add(0, 1, 0), Particle.END_ROD);
                    cast.sound(target.getPosition().asVec(), "block.amethyst_block.chime", 0.7f, 1.65f);
                    return false;
                }
            }
            return true;
        });
        return true;
    }

    private static boolean pulse(SkillEffects.Cast cast, Field field, Vec center, double radius, double power) {
        if (field.allies) {
            boolean any = false;
            for (var target : players(cast, center, radius, 2).toList()) {
                var stats = stats(cast, target);
                if (stats == null) continue;
                boolean effective = switch (field) {
                    case AEGIS -> cast.recoverShield(target, SkillDamage.value(stats, "MAX_SHIELD", 0) * power) > 0;
                    case RENEWAL -> MagicSkillEffects.heal(cast, target,
                            target.getAttributeValue(Attribute.MAX_HEALTH) * power, stats);
                    case VIGOR -> cast.recoverEnergy(target, SkillDamage.value(stats, "MAX_ENERGY", 0) * power) > 0;
                    default -> false;
                };
                if (effective) {
                    any = true;
                    SkillVisuals.point(cast.instance(), target.getPosition().asVec().add(0, 0.85, 0), field.visual);
                }
            }
            return any;
        }
        boolean any = false;
        for (var target : cast.targeting().radius(cast.instance(), center, radius, 2.5, 8, true)) {
            boolean effective = switch (field) {
                case STASIS -> {
                    var targetStats = target.getTag(SkillEffects.TARGET_STATS);
                    double speed = targetStats == null ? 100 : SkillDamage.value(targetStats, "MOVEMENT_SPEED", 100);
                    cast.slow(target, (speed > 0 ? speed : 100) * power, 30);
                    yield true;
                }
                case REPULSION -> {
                    ArchmageStrikeEffects.knockback(cast, target, center, power, 0.12);
                    yield true;
                }
                case METEOR -> cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.FIRE, power);
                default -> false;
            };
            if (effective) {
                any = true;
                Vec impact = SkillTargeting.center(target);
                if (field == Field.METEOR) {
                    SkillVisuals.line(cast.instance(), impact.add(0.4, 3, 0), impact, 0.3, Particle.FLAME);
                }
                SkillVisuals.point(cast.instance(), impact, field.visual);
            }
        }
        return any;
    }

    public static java.util.stream.Stream<Player> players(SkillEffects.Cast cast, Vec center, double radius, double height) {
        return cast.instance().getPlayers().stream().filter(player -> inside(cast, player, center, radius, height))
                .sorted(Comparator.comparingDouble((Player player) -> player.getPosition().distanceSquared(center))
                        .thenComparing(player -> player.getUuid().toString()));
    }

    public static Map<String, Double> stats(SkillEffects.Cast cast, Player player) {
        return player == cast.player() ? cast.stats() : cast.supportTargetStats().apply(player);
    }

    public static boolean inside(SkillEffects.Cast cast, Player player, Vec center, double radius, double height) {
        if (!player.isOnline() || player.isDead() || player.getInstance() != cast.instance() || stats(cast, player) == null) {
            return false;
        }
        Vec delta = player.getPosition().asVec().sub(center);
        return Math.abs(delta.y()) <= height && delta.withY(0).lengthSquared() <= radius * radius;
    }

    private static void draw(SkillEffects.Cast cast, Vec center, double radius, Particle visual, boolean pulse) {
        SkillVisuals.ring(cast.instance(), center, radius, 24, visual);
        if (pulse) SkillVisuals.ring(cast.instance(), center.add(0, 0.18, 0), radius * 0.60, 18, visual);
    }
}
