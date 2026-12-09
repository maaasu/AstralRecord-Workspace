package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.ElementalArrowProgram;
import dev.astralrecord.server.feature.skill.effect.SkillEffects.Cast;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.instance.block.Block;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.RANGED;
import dev.astralrecord.server.feature.skill.effect.MagicDisplays;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;

/** 一つの属性矢を発射し、確定した命中だけに状態異常を判定する。 */
public final class CompiledElementalArrowEffect {
    private static final Particle CYAN = Particle.DUST.withProperties(TextColor.color(105, 220, 255), 1.2f);
    private static final Vec ICE_SCALE = new Vec(.28, .28, .28);

    private CompiledElementalArrowEffect() {}

    public static boolean start(Cast cast, ElementalArrowProgram.Plan plan) {
        if (plan == null || !cast.present()) return false;
        var element = plan.inherited().palette();
        boolean ice = element == ElementalArrowProgram.Palette.ICE;
        var shot = new SkillEffects.Projectile(plan.range(), plan.speed(), plan.padding(),
                ice ? CYAN : Particle.FLAME, ice ? Particle.SNOWFLAKE : Particle.FLAME);
        var visuals = ice ? new MagicDisplays(cast.instance()) : null;
        var body = visuals == null ? null : visuals.add(cast.eye(), Block.ICE, ICE_SCALE, 0, 0);
        if (body != null) ((BlockDisplayMeta) body.getEntityMeta()).setBrightness(15, 15);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, 1, (target, point) -> {
            var result = cast.strike(target, RANGED, SkillDamage.Element.valueOf(element.name()), plan.damage());
            if (!result.evaded() && (result.applied() > 0 || result.shieldDamage() > 0))
                condition(cast, target, element, plan.directChance(), plan.inherited().conditionTicks());
        }, null, visuals == null ? null : point -> visuals.update(body, point, 0, 0),
                visuals == null ? null : visuals::close);
        switch (element) {
            case FIRE -> cast.sound(cast.eye(), "entity.blaze.shoot", 1.05f, .95f);
            case ICE -> cast.sound(cast.eye(), "entity.arrow.shoot", 1.05f, 1.25f);
        }
        return true;
    }

    public static void inherited(Cast source, LivingEntity target, ElementalArrowProgram.Inherited plan, boolean effective) {
        if (effective && target != null && !target.isDead())
            condition(source, target, plan.palette(), plan.chance(), plan.conditionTicks());
    }

    private static void condition(Cast source, LivingEntity target, ElementalArrowProgram.Palette element,
                                  double chance, int ticks) {
        source.condition(target, SkillConditions.Type.valueOf(element.condition()), chance, ticks, 1d, RANGED);
    }
}
