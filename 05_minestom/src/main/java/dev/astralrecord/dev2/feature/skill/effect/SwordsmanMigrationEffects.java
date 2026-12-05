package dev.astralrecord.dev2.feature.skill.effect;

import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Cast;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.TaskSchedule;

import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element.FIRE;
import static dev.astralrecord.dev2.feature.skill.effect.SkillDamage.Element.NONE;

/** 剣士の発動技を、Mobの対象選択と共有の戦闘・移動処理へ接続する。 */
final class SwordsmanMigrationEffects {
    private static final Tag<Flight> STAMP = Tag.Transient("astralrecord.skill.exept_stamp");
    private static final Tag<Object> ROAR = Tag.Transient("astralrecord.skill.challenging_roar");
    private static final double[] FLAME_SWEEP_RADII = {1.6, 2.7, 3.8};
    private static final double[] FAN_RADII = {0.25, 0.5, 0.75, 1};
    private static final Map<String, Predicate<Cast>> EFFECTS = Map.of(
            "swordsman_flame_rush", SwordsmanMigrationEffects::flameRush,
            "swordsman_exept_stamp", SwordsmanMigrationEffects::exeptStamp,
            "swordsman_challenging_roar", SwordsmanMigrationEffects::challengingRoar,
            "swordsman_shield_drain", SwordsmanMigrationEffects::shieldDrain);

    private SwordsmanMigrationEffects() {}

    static boolean supports(String id) { return id != null && EFFECTS.containsKey(id); }

    static boolean execute(String id, Cast cast) {
        return supports(id) && cast.present() && EFFECTS.get(id).test(cast);
    }

    private static boolean flameRush(Cast cast) {
        double range = cast.positive("range", 6);
        double angle = cast.positive("targetAngle", 60);
        var targets = cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), cast.forward(),
                range, angle, cast.positiveInt("maxTargets", 5));
        Vec origin = cast.eye().add(cast.forward().mul(0.4)).add(0, -0.3, 0);
        double visualScale = Math.min(range, 6) / 6;
        cast.sound(origin, "entity.player.attack.sweep", 1.1f, 1.2f);
        cast.repeat(6, frame -> {
            double start = 55 - frame * (110d / 6);
            double end = 55 - (frame + 1) * (110d / 6);
            for (double radius : FLAME_SWEEP_RADII) {
                SkillVisuals.arc(cast.instance(), origin, cast.forward(), cast.right(), radius * visualScale,
                        start, end, 6, Particle.FLAME);
            }
        });
        double first = cast.ratioAt("damageRatios", 0, 0.78);
        targets.forEach(target -> cast.hit(target, MELEE, FIRE, first));
        int delay = cast.nonnegativeInt("secondHitDelayTicks", 4);
        cast.later(delay, () -> {
            double second = cast.ratioAt("damageRatios", 1, 0.9);
            double burning = cast.nonnegative("burningChance", 0);
            for (var target : targets) {
                if (!cast.targeting().canHit(cast.instance(), target)) continue;
                Vec impact = SkillTargeting.center(target);
                SkillVisuals.line(cast.instance(), impact.add(0, -1.2, 0), impact.add(0, 1.8, 0), 0.2, Particle.FLAME);
                cast.sound(impact, "entity.player.attack.strong", 1f, 1.35f);
                if (cast.hit(target, MELEE, FIRE, second) && burning > 0) {
                    cast.condition(target, SkillConditions.Type.BURNING, burning,
                            cast.positiveInt("burningDurationTicks", 100), 0, MELEE);
                }
            }
        });
        return true;
    }

    private static final class Flight implements Supplier<TaskSchedule> {
        final Cast cast;
        final int limit;
        boolean leftGround;
        boolean previousSneaking;
        boolean diving;
        int elapsed;

        Flight(Cast cast) {
            this.cast = cast;
            limit = cast.positiveInt("maxFlightTicks", 100);
            previousSneaking = cast.player().isSneaking();
        }

        @Override public TaskSchedule get() {
            Player player = cast.player();
            if (player.getTag(STAMP) != this) return TaskSchedule.stop();
            if (!cast.present() || elapsed++ == limit) return finish();
            boolean grounded = player.isOnGround();
            boolean sneaking = player.isSneaking();
            if (!grounded) {
                leftGround = true;
                if (!diving && sneaking && !previousSneaking && !SkillConditions.movementBlocked(player)) {
                    player.setVelocity(new Vec(0, -20 * cast.positive("diveVelocity", 2.4), 0));
                    cast.sound(player.getPosition().asVec(), "entity.player.attack.sweep", 1f, 0.55f);
                    diving = true;
                }
            } else if (leftGround) {
                if (diving) land(cast);
                return finish();
            }
            previousSneaking = sneaking;
            return TaskSchedule.nextTick();
        }

        private TaskSchedule finish() {
            Player player = cast.player();
            player.removeTag(STAMP);
            if (player.isOnline()) player.clearTitle();
            return TaskSchedule.stop();
        }
    }

    private static boolean exeptStamp(Cast cast) {
        Player player = cast.player();
        if (SkillConditions.movementBlocked(player)) return true;
        Vec direction = cast.forward().withY(0);
        if (direction.lengthSquared() <= 1e-8) direction = player.getPosition().withPitch(0).direction();
        Vec velocity = direction.normalize().mul(cast.positive("launchHorizontalVelocity", 1.3))
                .withY(cast.positive("launchVerticalVelocity", 1.05));
        player.setVelocity(velocity.mul(20));
        var flight = new Flight(cast);
        player.setTag(STAMP, flight);
        var times = Title.Times.times(Duration.ZERO, Duration.ofMillis(50L * flight.limit), Duration.ZERO);
        player.showTitle(Title.title(Component.empty(),
                Component.text("空中でスニークすると急降下", NamedTextColor.YELLOW), times));
        cast.instance().scheduler().scheduleTask(flight, TaskSchedule.nextTick());
        return true;
    }

    private static void land(Cast cast) {
        Vec feet = cast.player().getPosition().asVec();
        var ground = SkillTargeting.blockHit(cast.instance(), feet.add(0, 2, 0), new Vec(0, -4, 0));
        Vec impact = ground == null ? feet : ground.position().add(0, 0.05, 0);
        double radius = cast.positive("radius", 1);
        for (var target : cast.targeting().radius(cast.instance(), impact, radius, radius, Integer.MAX_VALUE, true)) {
            if (cast.hit(target, MELEE, NONE, cast.positive("damageRatio", 1.1))) {
                cast.slow(target, cast.positive("movementSpeedReduction", 10),
                        cast.positiveInt("movementSpeedDebuffDurationTicks", 100));
            }
        }
        SkillVisuals.ring(cast.instance(), impact, radius, 20, Particle.CLOUD);
        SkillVisuals.ring(cast.instance(), impact, radius * 0.65, 12, Particle.CRIT);
        cast.sound(impact, "entity.generic.explode", 0.9f, 0.67f);
    }

    private static boolean challengingRoar(Cast cast) {
        Player player = cast.player();
        Object scope = new Object();
        player.setTag(ROAR, scope);
        int duration = cast.positiveInt("durationTicks", 80);
        int visualInterval = cast.positiveInt("visualIntervalTicks", 5);
        int tauntInterval = cast.positiveInt("tauntIntervalTicks", 20);
        long hold = cast.positiveInt("tauntHoldTicks", 21);
        double radius = cast.positive("radius", 8);
        double height = cast.positive("height", 8);
        int limit = cast.positiveInt("maxTargets", 24);
        cast.sound(cast.feet(), "entity.ravager.roar", 1.35f, 0.85f);
        cast.instance().scheduler().scheduleTask(new Supplier<>() {
            private long elapsed;

            @Override public TaskSchedule get() {
                if (player.getTag(ROAR) != scope) return TaskSchedule.stop();
                if (!cast.present() || elapsed >= duration) {
                    player.removeTag(ROAR);
                    return TaskSchedule.stop();
                }
                Vec center = player.getPosition().asVec().add(0, 1, 0);
                if (elapsed % visualInterval == 0) showRoar(cast, center);
                if (elapsed % tauntInterval == 0) {
                    cast.targeting().radius(cast.instance(), center, radius, height, limit, true).forEach(target ->
                            cast.resources().taunt(player, target, hold));
                }
                long visual = visualInterval - elapsed % visualInterval;
                long taunt = tauntInterval - elapsed % tauntInterval;
                int next = (int) Math.min(duration - elapsed, Math.min(visual, taunt));
                elapsed += next;
                return TaskSchedule.tick(next);
            }
        }, TaskSchedule.nextTick());
        return true;
    }

    private static void showRoar(Cast cast, Vec center) {
        var particle = new ParticlePacket(Particle.WARPED_SPORE, center, Vec.ZERO, 0, 1);
        for (var viewer : cast.instance().getPlayers()) {
            if (viewer != cast.player() && viewer.getPosition().distanceSquared(center) <= 32 * 32) {
                viewer.sendPacket(particle);
            }
        }
    }

    private static boolean shieldDrain(Cast cast) {
        double range = cast.positive("range", 8);
        double angle = cast.positive("targetAngle", 110);
        var targets = cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), cast.forward(), range, angle,
                cast.positiveInt("maxTargets", 8));
        Vec origin = cast.eye().add(cast.forward().mul(0.35)).add(0, -0.25, 0);
        for (double radius : FAN_RADII) {
            SkillVisuals.arc(cast.instance(), origin, cast.forward(), cast.right(), range * radius, -angle / 2,
                    angle / 2, 18, Particle.ENCHANT);
        }
        cast.sound(origin, "entity.player.attack.sweep", 1f, 1.1f);
        double ratio = cast.positive("damageRatio", 0.975);
        double absorb = Math.min(1d, cast.positive("shieldAbsorbRatio", 0.5));
        var stats = new HashMap<>(cast.stats());
        stats.put("SHIELD_DAMAGE_MULTIPLIER", cast.positive("shieldBreakMultiplier", 3));
        Cast strike = RangedProjectiles.withStats(cast, stats);
        var recoveredFrom = new ArrayList<Vec>();
        for (var target : targets) {
            Vec point = SkillTargeting.center(target);
            float damage = strike.strike(target, MELEE, NONE, ratio).shieldDamage();
            if (damage <= 0) continue;
            SkillVisuals.point(cast.instance(), point, Particle.ELECTRIC_SPARK);
            if (cast.recoverShield(cast.player(), damage * absorb) > 0) recoveredFrom.add(point);
        }
        if (!recoveredFrom.isEmpty()) {
            cast.repeat(4, frame -> {
                Vec arrival = cast.player().getPosition().asVec().add(0, 1, 0);
                for (Vec point : recoveredFrom) {
                    SkillVisuals.point(cast.instance(), point.lerp(arrival, (frame + 1d) / 4), Particle.END_ROD);
                }
                if (frame == 3) {
                    SkillVisuals.ring(cast.instance(), arrival, 0.85, 18, Particle.END_ROD);
                    cast.sound(arrival, "block.amethyst_block.chime", 0.8f, 1.2f);
                }
            });
        }
        return true;
    }
}
