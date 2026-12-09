package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.PhantomMarkArrowProgram;
import dev.astralrecord.server.feature.skill.scripting.program.WraithStepProgram;
import dev.astralrecord.server.feature.skill.effect.SkillConditions.Type;
import dev.astralrecord.server.feature.skill.effect.SkillEffects.Cast;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.RANGED;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;
import dev.astralrecord.server.feature.skill.effect.RangedProjectiles;
import dev.astralrecord.server.feature.skill.effect.RangedState;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.feature.skill.effect.legacy.PhantomArcherMigrationEffects;

/** 軌道・衝突は共通の矢処理を使い、宣言の命中処理だけを適用する。 */
public final class CompiledPhantomMarkArrowEffect {
    private CompiledPhantomMarkArrowEffect() {}

    public static boolean start(Cast original, PhantomMarkArrowProgram.Plan plan) {
        if (plan == null || !original.present() || !PhantomArcherMigrationEffects.bow(original)
                || !original.weaponStillHeld()) return false;
        Cast cast = RangedProjectiles.retainWeapon(original);
        RangedState.of(cast);
        boolean addsMark = plan.variant() == PhantomMarkArrowProgram.Variant.SHADOW;
        var shot = new SkillEffects.Projectile(plan.range(), plan.speed(), plan.padding(),
                Particle.SCULK_SOUL, Particle.SOUL_FIRE_FLAME);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, plan.maxHits(), (target, point) -> {
            if (addsMark) {
                if (!cast.hit(target, RANGED, NONE, plan.damage())) return;
                cast.condition(target, Type.WEAKNESS, plan.weaknessChance(), plan.weaknessTicks(), 0, RANGED);
                RangedState.of(cast).mark(cast, target);
                SkillVisuals.point(cast.instance(), SkillTargeting.center(target), Particle.SCULK_SOUL);
            } else {
                consumeMarks(cast, target, plan);
            }
        }, null);
        cast.sound(cast.eye(), "entity.arrow.shoot", 0.8f, 0.7f);
        PhantomArcherMigrationEffects.phantomArrow(addsMark ? WraithStepProgram.SHADOW : WraithStepProgram.SOUL,
                cast, plan.range(), plan.speed(), plan.padding(), plan.damage());
        return true;
    }

    private static void consumeMarks(Cast cast, LivingEntity target, PhantomMarkArrowProgram.Plan plan) {
        var state = RangedState.of(cast);
        int marks = state.marks(cast, target);
        double perMark = plan.markBonus();
        if (marks > 0) {
            var events = cast.conditionEvents();
            var curse = events == null ? null : events.curseWeaving();
            var current = curse == null ? null : curse.current().get();
            if (current != null) perMark += current.perMark(marks);
        }
        double ratio = plan.damage() + marks * perMark;
        if (cast.hasCondition(target, Type.WEAKNESS) || cast.hasCondition(target, Type.BLINDNESS))
            ratio *= 1 + plan.conditionBonus();
        if (cast.hit(target, RANGED, NONE, ratio)) state.consumeMarks(target);
    }
}
