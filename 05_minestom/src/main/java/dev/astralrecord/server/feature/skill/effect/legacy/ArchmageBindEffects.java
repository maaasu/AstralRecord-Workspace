package dev.astralrecord.server.feature.skill.effect.legacy;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.MagicCircles;
import dev.astralrecord.server.feature.skill.effect.MagicTerrain;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 接地した敵を引き寄せ、最も中心に近い敵一体だけを拘束する。 */
public final class ArchmageBindEffects {
    private static final double CONTACT_HEIGHT = 0.35;
    private static final int WAIT_TICKS = 400;
    private static final int PULL_TICKS = 20;
    private final MagicCircles circles;

    public ArchmageBindEffects(MagicCircles circles) {
        this.circles = circles;
    }

    public boolean cast(SkillEffects.Cast cast) {
        Vec center = MagicTerrain.archmageGround(cast, cast.positive("range", 16));
        if (center == null) return false;
        var state = new Binding(cast, center, cast.positive("radius", 4), cast.positiveInt("bindTicks", 600));
        state.draw();
        cast.sound(center, "block.respawn_anchor.charge", 0.7f, 0.65f);
        cast.sound(center, "block.chain.place", 0.55f, 0.8f);
        var circle = circles.open(cast, null, null, null);
        circle.repeat(WAIT_TICKS + PULL_TICKS + 1, 1, state::advance);
        return true;
    }

    private static final class Binding {
        private final SkillEffects.Cast cast;
        private final Vec center;
        private final double radius;
        private final int duration;
        private List<LivingEntity> touched = List.of();
        private int pulledAt = -1;

        public Binding(SkillEffects.Cast cast, Vec center, double radius, int duration) {
            this.cast = cast;
            this.center = center;
            this.radius = radius;
            this.duration = duration;
        }

        public boolean advance(int tick) {
            if (pulledAt < 0 && tick >= WAIT_TICKS) return false;
            if (pulledAt >= 0 && tick >= pulledAt + PULL_TICKS) {
                Stream.concat(touched.stream(), contact().stream()).filter(target -> cast.targeting().canHit(cast.instance(), target))
                        .distinct().min(Comparator.comparingDouble((LivingEntity target) ->
                                        target.getPosition().asVec().sub(center).withY(0).lengthSquared())
                                .thenComparing(target -> target.getUuid().toString()))
                        .ifPresent(target -> {
                            if (cast.bind(target, duration)) {
                                Vec origin = SkillTargeting.center(target);
                                SkillVisuals.ring(cast.instance(), origin, 0.8, 18, Particle.ENCHANTED_HIT);
                                cast.sound(origin, "block.chain.place", 0.8f, 0.8f);
                            }
                        });
                return false;
            }
            if (tick > 0 && tick % 10 == 0) draw();
            if (pulledAt < 0) {
                if (tick % 2 != 0 && tick != WAIT_TICKS - 1) return true;
                touched = contact();
                if (touched.isEmpty()) return true;
                pulledAt = tick;
                for (int index = 0; index < touched.size(); index++) pull(touched.get(index), index < 24);
                cast.sound(center, "block.respawn_anchor.charge", 0.6f, 1.25f);
                return true;
            }
            int start = touched.isEmpty() ? 0 : tick / 5 * 24 % touched.size();
            for (int index = 0; index < touched.size(); index++) {
                boolean show = tick % 5 == 0 && (index - start + touched.size()) % touched.size() < 24;
                pull(touched.get(index), show);
            }
            return true;
        }

        private List<LivingEntity> contact() {
            return cast.targeting().radius(cast.instance(), center, radius, CONTACT_HEIGHT, Integer.MAX_VALUE, false);
        }

        private void pull(LivingEntity target, boolean show) {
            if (!cast.targeting().canHit(cast.instance(), target)) return;
            Vec position = target.getPosition().asVec();
            Vec toward = center.sub(position).withY(0);
            double distance = toward.length();
            Vec velocity = distance > 0.5 ? toward.mul(20 * Math.min(0.35, distance * 0.18) / distance) : Vec.ZERO;
            target.setVelocity(velocity);
            if (show && distance > 0.5) {
                Vec start = position.add(0, 1, 0);
                SkillVisuals.line(cast.instance(), start.add(toward.mul(0.2)), start.add(toward.mul(0.8)),
                        0.32, Particle.ENCHANTED_HIT);
            }
        }

        public void draw() {
            SkillVisuals.ring(cast.instance(), center, radius, 36, Particle.ENCHANT);
            SkillVisuals.ring(cast.instance(), center, radius * 0.74, 26, Particle.ENCHANTED_HIT);
            for (int side = 0; side < 3; side++) {
                double a = side * Math.PI * 2 / 3;
                double b = a + Math.PI * 2 / 3;
                Vec from = center.add(Math.cos(a) * radius, 0.10, Math.sin(a) * radius);
                Vec to = center.add(Math.cos(b) * radius, 0.10, Math.sin(b) * radius);
                SkillVisuals.line(cast.instance(), from, to, 0.4, Particle.ENCHANT);
            }
        }
    }
}
