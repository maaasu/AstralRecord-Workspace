package dev.astralrecord.server.feature.skill.effect;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.instance.block.Block;
import net.minestom.server.particle.Particle;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/** 設置者の攻撃魔法を吸収し、設置時スキル値の追撃へ変換するプリズム。 */
public final class MagicPrisms {
    private static final double HIT_HEIGHT = 1.45;
    private static final double HIT_RADIUS = 0.82;
    private final ConcurrentHashMap<UUID, Prism> placed = new ConcurrentHashMap<>();

    public record Contact(double distance, Runnable onHit) {}

    public boolean place(SkillEffects.Cast cast) {
        Vec base = placement(cast, cast.positive("placementRange", 3));
        if (base == null) return false;
        var state = new Prism(cast, base);
        var owner = cast.player().getUuid();
        Prism old = placed.put(owner, state);
        if (old != null) old.close();
        try {
            state.display();
            int duration = cast.positiveInt("durationTicks", 7200);
            state.task = cast.instance().scheduler().scheduleTask(new Supplier<>() {
                private int tick;
                @Override public TaskSchedule get() {
                    if (!cast.present() || !state.open || tick == duration) {
                        placed.remove(owner, state);
                        state.close();
                        return TaskSchedule.stop();
                    }
                    if (tick % 5 == 0) state.draw(tick);
                    tick++;
                    return TaskSchedule.nextTick();
                }
            }, TaskSchedule.nextTick());
            if (!state.open) state.task.cancel();
        } catch (RuntimeException | Error failure) {
            placed.remove(owner, state);
            state.close();
            throw failure;
        }
        Vec core = state.hitCenter();
        SkillVisuals.line(cast.instance(), cast.eye(), core, 0.35, Particle.ENCHANT);
        SkillVisuals.point(cast.instance(), core, Particle.END_ROD);
        cast.sound(core, "block.amethyst_block.chime", 0.8f, 1.3f);
        return true;
    }

    public Contact contact(SkillEffects.Cast source, SkillDamage.Element element, Vec origin, Vec direction,
                    double range, double projectileRadius) {
        var state = placed.get(source.player().getUuid());
        if (state == null || !state.open || !state.cast.present() || state.cast.player() != source.player()
                || state.cast.instance() != source.instance() || range <= 0) return null;
        Vec offset = origin.sub(state.hitCenter());
        double along = offset.dot(direction);
        double radius = HIT_RADIUS + projectileRadius;
        double discriminant = along * along - offset.lengthSquared() + radius * radius;
        if (discriminant < 0) return null;
        double root = Math.sqrt(discriminant);
        double distance = Math.max(0, -along - root);
        if (-along + root < 0 || distance >= range) return null;
        return new Contact(distance, () -> refract(source, state, element));
    }

    private void refract(SkillEffects.Cast source, Prism state, SkillDamage.Element element) {
        if (!state.open || placed.get(source.player().getUuid()) != state) return;
        Vec origin = state.hitCenter();
        SkillVisuals.ring(source.instance(), origin, 1, 18, Particle.ENCHANT);
        source.sound(origin, "block.amethyst_block.chime", 0.8f, 1.7f);
        List<LivingEntity> ordered = new ArrayList<>(source.targeting().sphere(source.instance(), origin,
                state.radius, Integer.MAX_VALUE));
        if (ordered.isEmpty()) return;
        Collections.shuffle(ordered);
        List<LivingEntity> choices = ordered.subList(0, Math.min(state.maxTargets, ordered.size()));
        Vec[] previous = {origin};
        for (int index = 0; index < state.shots; index++) {
            var target = choices.get(ThreadLocalRandom.current().nextInt(choices.size()));
            boolean last = index == state.shots - 1;
            source.later(index + 1, () -> {
                if (!state.cast.targeting().canHit(source.instance(), target)) return;
                Vec impact = target.getPosition().asVec().add(0, 1, 0);
                if (element == SkillDamage.Element.LIGHTNING) {
                    Vec start = previous[0].distanceSquared(impact) < 0.01 ? origin : previous[0];
                    SkillVisuals.line(source.instance(), start, impact, 0.25, Particle.ELECTRIC_SPARK);
                    SkillVisuals.point(source.instance(), impact, Particle.ELECTRIC_SPARK);
                    state.cast.hit(target, SkillDamage.Attack.MAGIC, element, state.ratio);
                    previous[0] = impact;
                    if (last) source.sound(origin, "entity.lightning_bolt.impact", 0.65f, 1.55f);
                } else {
                    bolt(state, target, origin, element);
                }
            });
        }
    }

    private static void bolt(Prism state, LivingEntity target, Vec origin, SkillDamage.Element element) {
        var cast = state.cast;
        Particle trail = switch (element) {
            case FIRE -> Particle.FLAME;
            case ICE -> Particle.SNOWFLAKE;
            default -> Particle.ENCHANT;
        };
        cast.instance().scheduler().scheduleTask(new Supplier<>() {
            private Vec at = origin;
            private double remaining = state.radius + 2;

            @Override public TaskSchedule get() {
                if (!cast.present() || !cast.targeting().canHit(cast.instance(), target)) return TaskSchedule.stop();
                Vec offset = target.getPosition().asVec().add(0, 1, 0).sub(at);
                double distance = offset.length();
                double step = Math.min(remaining, Math.min(state.speed, distance));
                Vec direction = distance > 1.0e-8 ? offset.mul(1 / distance) : new Vec(0, 1, 0);
                var block = SkillTargeting.blockHit(cast.instance(), at, direction.mul(step));
                double clear = block == null ? step : block.clearDistance();
                Vec end = at.add(direction.mul(clear));
                var contact = cast.targeting().line(cast.instance(), at, direction, clear, 0.35, block != null)
                        .filter(hit -> hit.entity() == target).findFirst();
                if (contact.isPresent()) {
                    end = at.add(direction.mul(contact.get().distance()));
                    state.cast.hit(target, SkillDamage.Attack.MAGIC, element, state.ratio);
                    SkillVisuals.point(cast.instance(), end, trail);
                }
                SkillVisuals.line(cast.instance(), at, end, 0.35, trail);
                at = end;
                remaining -= step;
                return block == null && contact.isEmpty() && remaining > 1.0e-8 && step > 1.0e-8
                        ? TaskSchedule.nextTick() : TaskSchedule.stop();
            }
        }, TaskSchedule.nextTick());
    }

    private static Vec placement(SkillEffects.Cast cast, double range) {
        Vec horizontal = cast.forward().withY(0);
        horizontal = horizontal.lengthSquared() > 1.0e-8 ? horizontal.normalize() : new Vec(0, 0, 1);
        var wall = SkillTargeting.blockHit(cast.instance(), cast.eye(), horizontal.mul(range));
        double farthest = wall == null ? range : Math.max(0, cast.eye().distance(wall.position()) - 1.35);
        for (double distance = farthest; distance >= 0; distance -= 0.25) {
            var ground = MagicTerrain.ground(cast.instance(), cast.eye().add(horizontal.mul(distance)), 3, 32);
            if (ground == null || MagicTerrain.blocks(cast.instance(), ground.add(0, 1, 0))
                    || MagicTerrain.blocks(cast.instance(), ground.add(0, 2, 0))
                    || MagicTerrain.blocks(cast.instance(), ground.add(0, 3, 0))) continue;
            if (SkillTargeting.visible(cast.instance(), cast.eye(), ground.add(0, HIT_HEIGHT, 0))) return ground;
        }
        return null;
    }

    private static final class Prism implements AutoCloseable {
        public final SkillEffects.Cast cast;
        public final Vec base;
        public final double radius;
        public final double ratio;
        public final int maxTargets;
        public final int shots;
        public final double speed;
        public final MagicDisplays displays;
        public volatile boolean open = true;
        public Entity top;
        public volatile Task task;

        public Prism(SkillEffects.Cast cast, Vec base) {
            this.cast = cast;
            this.base = base;
            radius = cast.positive("radius", 6);
            ratio = cast.positive("damageRatio", 0.40);
            maxTargets = cast.positiveInt("maxTargets", 5);
            shots = cast.positiveInt("projectileCount", 5);
            speed = cast.positive("projectileSpeed", 1.5);
            displays = new MagicDisplays(cast.instance());
        }

        public Vec hitCenter() {
            return base.add(0, HIT_HEIGHT, 0);
        }

        public void display() {
            displays.add(base.add(0, 0.14, 0), Block.AMETHYST_BLOCK, new Vec(0.62, 0.14, 0.62), 0, 0);
            displays.add(base.add(0, 1.90, 0), Block.PURPLE_STAINED_GLASS, new Vec(1.15, 0.30, 1.15), 0.78, 0);
            displays.add(base.add(0, 1.52, 0), Block.ORANGE_STAINED_GLASS, new Vec(0.82, 0.46, 0.82), 0.78, 0);
            displays.add(base.add(0, 1.16, 0), Block.LIGHT_BLUE_STAINED_GLASS, new Vec(0.52, 0.42, 0.52), 0.78, 0);
            displays.add(base.add(0, 0.86, 0), Block.PURPLE_STAINED_GLASS, new Vec(0.25, 0.36, 0.25), 0.78, 0);
            top = displays.add(base.add(0, 2.82, 0), Block.PURPLE_STAINED_GLASS, new Vec(0.40), 0, 0.78);
        }

        public void draw(int tick) {
            double time = tick * 0.065;
            displays.update(top, base.add(0, 2.82 + Math.sin(time) * 0.18, 0), time, 0.78);
            SkillVisuals.ring(cast.instance(), base.add(0, 1.91, 0), 0.8, 12, Particle.ENCHANT);
            SkillVisuals.ring(cast.instance(), base.add(0, 1.52, 0), 0.56, 9, Particle.FLAME);
            SkillVisuals.ring(cast.instance(), base.add(0, 1.16, 0), 0.37, 8, Particle.SNOWFLAKE);
        }

        @Override public void close() {
            if (!open) return;
            open = false;
            if (task != null) task.cancel();
            displays.close();
        }
    }
}
