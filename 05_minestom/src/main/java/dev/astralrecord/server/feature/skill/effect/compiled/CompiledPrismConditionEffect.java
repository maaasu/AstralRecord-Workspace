package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.PrismConditionProgram;
import java.util.Comparator;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.MagicCircles;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.feature.skill.effect.legacy.ArchmageFieldEffects;

/** 承認済みの陣を既存MagicCirclesに登録する。遅延処理には解決済みの同一計画を保持する。 */
public final class CompiledPrismConditionEffect {
    private CompiledPrismConditionEffect() {}

    public static void open(SkillEffects.Cast cast, MagicCircles circles, Vec origin, PrismConditionProgram.Plan plan) {
        var visual = plan.visual();
        Vec center = origin.add(0, visual.centerY(), 0);
        Predicate<Player> inside = player -> {
            if (!player.isOnline() || player.isDead() || player.getInstance() != cast.instance()) return false;
            Vec offset = player.getPosition().asVec().sub(center);
            return Math.abs(offset.y()) <= visual.height() && offset.withY(0).lengthSquared() <= plan.radius() * plan.radius();
        };
        var circle = circles.open(cast, null, player -> inside.test(player) && ArchmageFieldEffects.stats(cast, player) != null, null);
        try {
            cast.sound(center, "block.enchantment_table.use", visual.openVolume(), visual.openPitch());
            circle.repeat(plan.duration(), 1, age -> {
                if (age % visual.ringEvery() == 0)
                    SkillVisuals.ring(cast.instance(), center, plan.radius(), visual.ringPoints(), Particle.ENCHANT);
                for (var player : cast.instance().getPlayers().stream().filter(inside)
                        .sorted(Comparator.comparing(candidate -> candidate.getUuid().toString())).toList()) {
                    var current = ArchmageFieldEffects.stats(cast, player);
                    if (current == null) continue;
                    double amount = SkillDamage.value(current, "MAX_MANA", 0) * plan.recoveryRatio();
                    if (!(cast.recoverMana(player, amount) > 0)) continue;
                    Vec location = player.getPosition().asVec();
                    SkillVisuals.point(cast.instance(), location.add(0, visual.sparkleY(), 0), Particle.END_ROD);
                    cast.sound(location, "block.amethyst_block.chime", visual.recoverVolume(), visual.recoverPitch());
                    return false;
                }
                return true;
            });
        } catch (RuntimeException | Error failure) {
            circle.close();
            throw failure;
        }
    }
}
