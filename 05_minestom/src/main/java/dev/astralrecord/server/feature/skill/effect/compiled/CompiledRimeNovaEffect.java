package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.scripting.program.RimeNovaProgram;
import java.util.HashSet;
import java.util.UUID;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.block.Block;
import net.minestom.server.particle.Particle;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MAGIC;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.ICE;
import dev.astralrecord.server.feature.skill.effect.MagicDisplays;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;

/** パイロット専用。波を描画し、共通Javaの対象選定・凍結と冷気・表示の解放を使う。 */
public final class CompiledRimeNovaEffect {
    private CompiledRimeNovaEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, RimeNovaProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var defaults = program.defaults();
        var waves = program.waves();
        var crystal = program.crystals();
        var sounds = program.sounds();
        var center = cast.feet().add(0, waves.centerHeight(), 0);
        double radius = cast.positive("radius", defaults.radius());
        double ratio = cast.positive("damageRatio", defaults.ratio());
        double burningMultiplier = cast.positive("burningMultiplier", defaults.burningMultiplier());
        double chance = cast.nonnegative("conditionChance", defaults.conditionChance());
        int frozen = cast.positiveInt("frozenTicks", defaults.frozenTicks());
        int chill = cast.positiveInt("conditionTicks", defaults.chilledTicks());
        int limit = cast.positiveInt("maxTargets", defaults.maxTargets());
        var struck = new HashSet<UUID>();
        var visuals = new MagicDisplays(cast.instance());
        var crystals = new Entity[crystal.count()];
        drawSigil(cast, center, program.sigil());
        cast.repeat(waves.frames(), waves.interval(), frame -> {
            if (frame == 0) {
                cast.sound(center, "block.glass.break", sounds.startVolume(), sounds.startPitch());
                SkillVisuals.point(cast.instance(), center, Particle.SNOWFLAKE);
                for (int index = 0; index < crystals.length; index++)
                    crystals[index] = visuals.add(crystalPoint(center, radius, index, 0, waves, crystal),
                            Block.PACKED_ICE, new Vec(crystal.width(), crystal.height(), crystal.width()), index, 0);
            }
            if (frame < waves.hitFrames()) {
                double wave = radius * (frame + 1) / waves.hitFrames();
                SkillVisuals.ring(cast.instance(), center, wave, waves.snowPoints(), Particle.SNOWFLAKE);
                SkillVisuals.ring(cast.instance(), center.add(0, waves.rodHeight(), 0), wave, waves.rodPoints(), Particle.END_ROD);
                strike(cast, sounds, center, wave, ratio, burningMultiplier, chance, frozen, chill, limit, struck);
            }
            for (int index = 0; index < crystals.length; index++)
                visuals.update(crystals[index], crystalPoint(center, radius, index, frame, waves, crystal),
                        frame * crystal.yawStep() + index, crystal.tilt());
            if (frame == waves.hitFrames() - 1)
                cast.sound(center, "block.amethyst_block.resonate", sounds.waveVolume(), sounds.wavePitch());
        }, visuals::close);
        return SkillEffects.Execution.ACCEPTED;
    }

    private static void strike(SkillEffects.Cast cast, RimeNovaProgram.Sounds sound, Vec center, double wave, double ratio,
                               double burningMultiplier, double chance, int frozen, int chill, int limit,
                               HashSet<UUID> struck) {
        for (var target : cast.targeting().sphere(cast.instance(), center, wave, limit + struck.size())) {
            if (struck.size() >= limit) break;
            if (!struck.add(target.getUuid())) continue;
            boolean burning = cast.hasCondition(target, SkillConditions.Type.BURNING);
            if (!cast.hit(target, MAGIC, ICE, ratio * (burning ? burningMultiplier : 1))) continue;
            // Frost Ball alone opts into the boss-specific shorter freeze; neither effect here does.
            cast.condition(target, SkillConditions.Type.FROZEN, chance, frozen, 1);
            cast.condition(target, SkillConditions.Type.CHILLED, chance, chill, 1);
            var impact = SkillTargeting.center(target);
            SkillVisuals.point(cast.instance(), impact, Particle.SNOWFLAKE);
            if (burning) {
                SkillVisuals.point(cast.instance(), impact, Particle.CLOUD);
                cast.sound(impact, "block.fire.extinguish", sound.steamVolume(), sound.steamPitch());
            }
        }
    }

    private static void drawSigil(SkillEffects.Cast cast, Vec center, RimeNovaProgram.Sigil p) {
        var base = center.add(0, -p.down(), 0);
        for (int index = 0; index < p.spokes(); index++) {
            double step = p.spokes() / 2.0;
            double angle = Math.PI * index / step;
            var outward = new Vec(Math.cos(angle), 0, Math.sin(angle));
            SkillVisuals.line(cast.instance(), base, base.add(outward.mul(p.length())), p.spacing(), Particle.SNOWFLAKE);
            for (int sign : new int[]{-1, 1}) {
                var branch = base.add(outward.mul(p.branchAt()));
                double twig = angle + sign * Math.PI / step;
                SkillVisuals.line(cast.instance(), branch, branch.add(p.branchLength() * Math.cos(twig), 0,
                        p.branchLength() * Math.sin(twig)), p.branchSpacing(), Particle.SNOWFLAKE);
            }
        }
    }

    private static Vec crystalPoint(Vec center, double radius, int index, int frame,
                                    RimeNovaProgram.Waves waves, RimeNovaProgram.Crystals p) {
        double angle = Math.PI * index / (p.count() / 2.0);
        double distance = radius * Math.min(1, (frame + 1) / (double) waves.hitFrames());
        return center.add(Math.cos(angle) * distance,
                p.baseLift() + Math.sin(Math.PI * frame / (waves.frames() - 1)) * p.lift(),
                Math.sin(angle) * distance);
    }
}
