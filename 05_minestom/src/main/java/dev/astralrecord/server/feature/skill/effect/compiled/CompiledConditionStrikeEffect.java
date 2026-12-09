package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.ConditionStrikeProgram;
import dev.astralrecord.server.feature.skill.SkillDefinition.Resolved;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.feature.skill.effect.legacy.WizardMeteorEffects;

/** 共通の成立判定・支払い・既存エンジン呼び出し。ゲスト呼び出しは行わない。 */
public final class CompiledConditionStrikeEffect {
    private CompiledConditionStrikeEffect() {}

    public static void apply(SkillEffects.Cast cast, WizardMeteorEffects meteors, LivingEntity target, Vec position,
                      SkillConditions.Type type, Predicate<Resolved> consume, ConditionStrikeProgram.Pair programs) {
        if (programs == null || !cast.present() || target.getInstance() != cast.instance()) return;
        var trigger = switch (type) {
            case BURNING -> ConditionStrikeProgram.Trigger.BURNING;
            case SHOCKED -> ConditionStrikeProgram.Trigger.SHOCKED;
            default -> null;
        };
        if (trigger == null) return;
        var program = programs.forTrigger(trigger);
        if (program.needsAttackableTarget() && !cast.targeting().canHit(cast.instance(), target)) return;
        var resolved = cast.passive(trigger.id());
        if (resolved == null) return;
        var plan = program.resolve(resolved);
        if (!(cast.player().getPosition().distanceSquared(position) <= plan.range() * plan.range())
                || !consume.test(resolved)) return;
        switch (plan.effect()) {
            case ConditionStrikeProgram.CompactMeteor meteor ->
                    meteors.compactStrike(cast, position, meteor.radius(), plan.ratio(), meteor.delayTicks(), meteor.scale());
            case ConditionStrikeProgram.Lightning ignored -> {
                lightning(cast, position);
                cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.LIGHTNING, plan.ratio());
            }
        }
    }

    private static void lightning(SkillEffects.Cast cast, Vec target) {
        var random = ThreadLocalRandom.current();
        Vec above = target.add(0, 6, 0);
        for (int index = 1; index <= 8; index++) {
            double age = index / 8.0;
            Vec below = index == 8 ? target : target.add(random.nextDouble(-0.65, 0.65),
                    (1 - age) * 6, random.nextDouble(-0.65, 0.65));
            SkillVisuals.line(cast.instance(), above, below, 0.23, Particle.ELECTRIC_SPARK);
            above = below;
        }
        SkillVisuals.ring(cast.instance(), target, 0.65, 14, Particle.ELECTRIC_SPARK);
        cast.sound(target, "entity.lightning_bolt.impact", 0.65f, 1.35f);
    }
}
