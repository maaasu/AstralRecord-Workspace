package dev.astralrecord.server.feature.skill.effect.legacy;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.MagicCircles;
import dev.astralrecord.server.feature.skill.effect.MagicTerrain;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 完成済みの陣を照合し、重なる場所では最も高いレベルだけを反映する。 */
public final class ArchmageCelestialEffects {
    private static final String ID = "archmage_celestial_circle";
    private static final int CONSTRUCTION_TICKS = 40;
    private final MagicCircles circles;
    private final ConcurrentHashMap<UUID, Field> active = new ConcurrentHashMap<>();

    public ArchmageCelestialEffects(MagicCircles circles) {
        this.circles = circles;
    }

    public boolean cast(SkillEffects.Cast cast) {
        double range = cast.positive("placementRange", 24);
        Vec center = MagicTerrain.ground(cast.instance(), MagicTerrain.clipped(cast, range), 3, 32);
        if (center == null || center.distanceSquared(cast.eye()) > range * range) return false;
        int level = Math.min(10, cast.positiveInt("effectLevel", 1));
        int duration = cast.positiveInt("durationTicks", 600);
        double radius = level;
        var field = new Field(cast, center, radius, level, modifiers(level));
        UUID owner = cast.player().getUuid();
        active.put(owner, field);
        var circle = circles.open(cast, ID, player -> field.complete && inside(field, player), () -> {
            active.remove(owner, field);
            synchronize(cast.instance());
        });
        cast.sound(center, "block.beacon.power_select", 0.8f, 1.2f);
        circle.repeat(CONSTRUCTION_TICKS + duration, 1, age -> {
            if (age == CONSTRUCTION_TICKS - 1) {
                field.complete = true;
                synchronize(cast.instance());
                cast.sound(center, "block.amethyst_block.resonate", 0.7f, 1.3f);
                cast.sound(center, "block.note_block.chime", 0.5f, 1.55f);
            }
            if (field.complete && age % 4 == 0) {
                synchronize(cast.instance());
            }
            if (age % (field.complete ? 10 : 4) == 0) {
                draw(field, Math.min(1, (age + 1) / (double) CONSTRUCTION_TICKS));
            }
            return true;
        });
        return true;
    }

    private void synchronize(Instance instance) {
        List<Field> fields = active.values().stream().filter(field -> field.complete
                        && field.cast.instance() == instance && field.cast.present())
                .sorted(Comparator.comparingInt((Field field) -> field.level).reversed()
                        .thenComparing(field -> field.cast.player().getUuid().toString())).toList();
        for (Player player : instance.getPlayers()) {
            var best = fields.stream().filter(field -> inside(field, player)).findFirst();
            if (best.isEmpty()) {
                SkillBuffs.remove(player, ID);
            } else {
                var field = best.get();
                field.cast.buff(player, ID, 5, field.modifiers, false);
            }
        }
    }

    private static List<SkillBuffs.Modifier> modifiers(int level) {
        return List.of(
                new SkillBuffs.Modifier("FINAL_DAMAGE_MULTIPLIER", SkillBuffs.Operation.FLAT, level * 0.5),
                new SkillBuffs.Modifier("LIFE_STEAL", SkillBuffs.Operation.FLAT, level),
                new SkillBuffs.Modifier("HP_REGEN", SkillBuffs.Operation.SCALAR, level * 0.01),
                new SkillBuffs.Modifier("MP_REGEN", SkillBuffs.Operation.SCALAR, level * 0.01),
                new SkillBuffs.Modifier("ENERGY_REGEN", SkillBuffs.Operation.SCALAR, level * 0.01),
                new SkillBuffs.Modifier("DROP_RATE_INCREASE", SkillBuffs.Operation.FLAT, level));
    }

    private static boolean inside(Field field, Player player) {
        if (!player.isOnline() || player.isDead() || player.getInstance() != field.cast.instance()
                || (player != field.cast.player() && field.cast.supportTargetStats().apply(player) == null)) return false;
        Vec delta = player.getPosition().asVec().sub(field.center);
        return Math.abs(delta.y()) <= 2.5 && delta.withY(0).lengthSquared() <= field.radius * field.radius;
    }

    private static void draw(Field field, double progress) {
        int count = (int) Math.ceil(28 * progress);
        for (int index = 0; index < count; index++) {
            double angle = Math.PI * 2 * index / 28;
            Vec offset = new Vec(Math.cos(angle), 0, Math.sin(angle)).mul(field.radius);
            SkillVisuals.point(field.cast.instance(), field.center.add(offset), Particle.END_ROD);
            SkillVisuals.point(field.cast.instance(), field.center.add(offset.mul(0.82)), Particle.ENCHANT);
        }
    }

    private static final class Field {
        public final SkillEffects.Cast cast;
        public final Vec center;
        public final double radius;
        public final int level;
        public final List<SkillBuffs.Modifier> modifiers;
        public volatile boolean complete;

        public Field(SkillEffects.Cast cast, Vec center, double radius, int level, List<SkillBuffs.Modifier> modifiers) {
            this.cast = cast;
            this.center = center;
            this.radius = radius;
            this.level = level;
            this.modifiers = modifiers;
        }
    }
}
