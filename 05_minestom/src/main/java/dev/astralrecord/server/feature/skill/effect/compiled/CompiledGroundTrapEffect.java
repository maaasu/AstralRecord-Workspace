package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.GroundTrapProgram;
import dev.astralrecord.server.feature.skill.effect.SkillEffects.Cast;
import java.util.ArrayList;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.RANGED;
import dev.astralrecord.server.feature.skill.effect.RangedProjectiles;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

public final class CompiledGroundTrapEffect {
    private static final Particle BLUE = Particle.DUST.withProperties(TextColor.color(90, 205, 255), 1.1f);
    private static final Particle WHITE = Particle.DUST.withProperties(TextColor.color(235, 250, 255), 1f);
    private static final double TAU = 2d * Math.PI;

    private CompiledGroundTrapEffect() {}

    public static boolean start(Cast cast, GroundTrapProgram.Plan plan) {
        if (plan == null || !cast.present()) return false;
        var aim = RangedProjectiles.clipped(cast, plan.range());
        var ground = RangedProjectiles.ground(cast, aim, 3d, 35d);
        return arm(cast, ground == null ? aim : ground, 1d, plan);
    }

    public static boolean arm(Cast cast, Vec point, double multiplier, GroundTrapProgram.Plan plan) {
        if (!cast.present() || !Double.isFinite(multiplier) || !(multiplier > 0d)) return false;
        double visualRadius = Math.clamp(plan.radius(), 1d, 6d);
        cast.sound(point, "block.amethyst_block.chime", .55f, .75f);
        // 固定座標の予兆だけを0/4/8 tickで描く。短い版では爆発後に予兆を表示しない。
        for (int i = 0; i < 3 && i * 4 < plan.armTicks(); i++) {
            int stage = i;
            cast.later(stage * 4, () -> warning(cast, point, visualRadius * (.42d + stage * .23d)));
        }
        cast.later(plan.armTicks(), () -> {
            var targets = cast.targeting().sphere(cast.instance(), point, plan.radius(), plan.maxTargets(), true);
            for (var target : targets) {
                var hit = cast.strike(target, RANGED, SkillDamage.Element.ICE, plan.damage() * multiplier);
                if (!hit.evaded() && (hit.applied() > 0 || hit.shieldDamage() > 0)) {
                    cast.condition(target, SkillConditions.Type.FROZEN, plan.chance(), plan.durationTicks(), 1d, RANGED);
                }
            }
            burst(cast, point, visualRadius);
        });
        return true;
    }

    private static void warning(Cast cast, Vec center, double reach) {
        var branches = new ArrayList<Vec>(132);
        var rim = new ArrayList<Vec>(48);
        for (int ray = 0; ray < 6; ray++) {
            double angle = TAU * ray / 6d;
            for (int i = 1; i <= 14; i++) {
                branches.add(center.add(Math.cos(angle) * reach * i / 14d, .08d,
                        Math.sin(angle) * reach * i / 14d));
            }
            for (int side : new int[]{-1, 1}) {
                double branch = angle + side * Math.PI / 3d;
                for (int i = 1; i <= 4; i++) {
                    double length = i / 2d * reach * .13d;
                    branches.add(center.add(Math.cos(angle) * reach * .66d + Math.cos(branch) * length,
                            .08d, Math.sin(angle) * reach * .66d + Math.sin(branch) * length));
                }
            }
        }
        for (int i = 0; i < 48; i++) {
            double angle = TAU * i / 48d;
            rim.add(center.add(Math.cos(angle) * reach, .08d, Math.sin(angle) * reach));
        }
        SkillVisuals.pattern(cast.instance(), center, branches, WHITE);
        SkillVisuals.pattern(cast.instance(), center, rim, BLUE);
    }

    private static void burst(Cast cast, Vec center, double size) {
        var petals = new ArrayList<Vec>(108);
        var spires = new ArrayList<Vec>(72);
        for (int ray = 0; ray < 6; ray++) {
            double angle = TAU * ray / 6d;
            for (int i = 1; i <= 18; i++) {
                double t = i / 18d;
                petals.add(center.add(Math.cos(angle) * size * t,
                        .12d + Math.sin(Math.PI * t) * .65d, Math.sin(angle) * size * t));
            }
            for (int i = 1; i <= 12; i++) {
                spires.add(center.add(Math.cos(angle) * size * .68d,
                        .15d + 1.3d * i / 12d, Math.sin(angle) * size * .68d));
            }
        }
        SkillVisuals.pattern(cast.instance(), center, petals, BLUE);
        SkillVisuals.pattern(cast.instance(), center, spires, WHITE);
        SkillVisuals.cloud(cast.instance(), center, Particle.SNOWFLAKE, new Vec(.5, .35, .5), .02f, 12);
        cast.sound(center, "block.glass.break", .9f, .7f);
    }
}
