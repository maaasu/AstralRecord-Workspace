package dev.astralrecord.server.feature.skill.effect.legacy;

import java.util.Comparator;
import java.util.List;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.MagicCircles;
import dev.astralrecord.server.feature.skill.effect.MagicSparks;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** 円面に残っている死亡地点を選び、復活が確定した時だけ陣を消す。 */
public final class ArchmageRebornEffects {
    private static final double CONTACT_HEIGHT = 0.45;
    private final MagicCircles circles;

    public ArchmageRebornEffects(MagicCircles circles) {
        this.circles = circles;
    }

    public boolean cast(SkillEffects.Cast cast) {
        if (cast.resources() == SkillEffects.Resources.NONE) return false;
        double range = cast.positive("range", 16);
        Vec center = ground(cast, range);
        if (center == null) return false;
        double radius = cast.positive("radius", 5);
        int duration = cast.positiveInt("durationTicks", 400);
        draw(cast, center, radius);
        cast.sound(center, "block.enchantment_table.use", 0.75f, 1.05f);
        var circle = circles.open(cast, null, null, null);
        circle.repeat(duration, 1, age -> {
            if (age % 4 == 0) draw(cast, center, radius);
            var candidates = cast.instance().getPlayers().stream().filter(Player::isOnline)
                    .map(player -> new Candidate(player, cast.resources().deathAnchor(player)))
                    .filter(candidate -> contains(cast, candidate.anchor, center, radius))
                    .sorted(Comparator.comparingDouble((Candidate candidate) ->
                                    candidate.anchor.position().distanceSquared(center))
                            .thenComparing(candidate -> candidate.player.getUuid().toString())).toList();
            for (var candidate : candidates) {
                if (!cast.resources().revive(candidate.player, candidate.anchor)) continue;
                cast.buff(candidate.player, "archmage_battle_confusion", 200, List.of(
                        new SkillBuffs.Modifier("FINAL_DAMAGE_MULTIPLIER", SkillBuffs.Operation.FINAL_SCALAR, -1),
                        new SkillBuffs.Modifier("DEFENSE", SkillBuffs.Operation.FINAL_SCALAR, -1),
                        new SkillBuffs.Modifier("MELEE_DEFENSE", SkillBuffs.Operation.FINAL_SCALAR, -1),
                        new SkillBuffs.Modifier("MAGIC_DEFENSE", SkillBuffs.Operation.FINAL_SCALAR, -1)), true);
                Vec restored = candidate.player.getPosition().asVec();
                SkillVisuals.ring(cast.instance(), restored.add(0, 0.5, 0), 0.8, 20, Particle.END_ROD);
                cast.sound(restored, "item.totem.use", 0.75f, 1.2f);
                return false;
            }
            return true;
        });
        return true;
    }

    private static Vec ground(SkillEffects.Cast cast, double range) {
        var hit = MagicSparks.surface(cast.instance(), cast.eye(), cast.forward().mul(range));
        Vec sight = hit == null ? cast.eye().add(cast.forward().mul(range)) : hit.position();
        if (hit == null || hit.normal().y() <= 0.5) {
            var floor = MagicSparks.surface(cast.instance(), sight.add(0, 0.5, 0), new Vec(0, -32, 0));
            if (floor == null || floor.normal().y() <= 0.5) return null;
            sight = floor.position();
        }
        return sight.distanceSquared(cast.eye()) <= range * range + 1.0e-6 ? sight.add(0, 0.06, 0) : null;
    }

    private static boolean contains(SkillEffects.Cast cast, SkillEffects.DeathAnchor anchor, Vec center, double radius) {
        if (anchor == null || anchor.instance() != cast.instance()) return false;
        Vec delta = anchor.position().sub(center);
        return Math.abs(delta.y()) <= CONTACT_HEIGHT && delta.withY(0).lengthSquared() <= radius * radius;
    }

    private static void draw(SkillEffects.Cast cast, Vec center, double radius) {
        SkillVisuals.ring(cast.instance(), center, radius, 32, Particle.END_ROD);
        SkillVisuals.ring(cast.instance(), center, radius * 0.75, 22, Particle.ENCHANT);
    }

    private record Candidate(Player player, SkillEffects.DeathAnchor anchor) {}
}
