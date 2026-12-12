package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.feature.skill.scripting.program.QuickShotProgram;
import java.util.Set;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.particle.Particle;

/** 固定値で一発だけ発射し、通常矢の継承付与は共通の発動成立処理に任せる。 */
public final class CompiledQuickShotEffect {
    private static final double VIEW_DISTANCE_SQUARED = 32 * 32;
    private static final Key SOUND_SHOOT = Key.key("astralrecord", "skill.adventurer_quick_shot.shoot");
    private static final Key SOUND_HIT = Key.key("astralrecord", "skill.adventurer_quick_shot.hit");

    private CompiledQuickShotEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, QuickShotProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.values();
        var visual = cast.resources().launchQuickShot(cast.player(), cast.eye(), cast.forward());
        var shot = new SkillEffects.Projectile(plan.range(), plan.speed(), plan.padding(), Particle.CRIT, Particle.CRIT);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, 1,
                (target, impact) -> {
                    cast.hit(target, SkillDamage.Attack.RANGED, SkillDamage.Element.NONE, plan.damage());
                    cast.resources().showQuickShotImpact(cast.player(), impact);
                    playSound(cast, impact, SOUND_HIT, "entity.arrow.hit", 0.85f, 1.25f);
                },
                (impact, inside) -> {
                    Set<Player> impactViewers = cast.resources().showQuickShotImpact(cast.player(), impact);
                    SkillVisuals.point(cast.instance(), impact, Particle.CRIT, impactViewers);
                    playSound(cast, impact, SOUND_HIT, "entity.arrow.hit", 0.7f, 1.15f);
                },
                visual::move, visual::close, visual.viewers());
        playSound(cast, cast.eye(), SOUND_SHOOT, "entity.arrow.shoot", plan.volume(), plan.pitch());
        return SkillEffects.Execution.ACCEPTED_WITH_SOUND;
    }

    private static void playSound(SkillEffects.Cast cast, Vec point, Key customKey, String fallbackKey,
                                  float volume, float fallbackPitch) {
        var custom = Sound.sound(customKey, Sound.Source.PLAYER, volume, 1.0f);
        var fallback = Sound.sound(Key.key(fallbackKey), Sound.Source.PLAYER, volume, fallbackPitch);
        for (Player viewer : cast.instance().getPlayers()) {
            if (viewer.getPosition().distanceSquared(point) <= VIEW_DISTANCE_SQUARED) {
                viewer.playSound(cast.resources().adventurerSkillSoundReady(viewer) ? custom : fallback, point);
            }
        }
    }
}
