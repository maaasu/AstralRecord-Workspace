package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.feature.skill.scripting.program.QuickShotProgram;
import java.util.Set;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

/** 固定値で一発だけ発射し、通常矢の継承付与は共通の発動成立処理に任せる。 */
public final class CompiledQuickShotEffect {
    private static final double VIEW_DISTANCE_SQUARED = 32 * 32;
    private static final Key SOUND_SHOOT = Key.key("astralrecord", "skill.adventurer_quick_shot.shoot");
    private static final Key SOUND_HIT = Key.key("astralrecord", "skill.adventurer_quick_shot.hit");
    private static final Particle ASSIST_JADE = Particle.DUST.withProperties(TextColor.color(118, 242, 178), 0.75f);

    private CompiledQuickShotEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, QuickShotProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.values();
        var visual = cast.resources().launchQuickShot(cast.player(), cast.eye(), cast.forward());
        var shot = new SkillEffects.Projectile(plan.range(), plan.speed(), plan.padding(), Particle.CRIT, Particle.CRIT);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, 1,
                (target, impact) -> {
                    cast.hit(target, SkillDamage.Attack.RANGED, SkillDamage.Element.NONE, plan.damage());
                    Set<Player> impactViewers = cast.resources().showQuickShotImpact(cast.player(), impact);
                    renderImpactJavaAccent(cast.instance(), impact, impactViewers);
                    playSound(cast, impact, SOUND_HIT, "entity.arrow.hit", 0.85f, 1.25f);
                },
                (impact, inside) -> {
                    Set<Player> impactViewers = cast.resources().showQuickShotImpact(cast.player(), impact);
                    renderImpactJavaAccent(cast.instance(), impact, impactViewers);
                    SkillVisuals.point(cast.instance(), impact, Particle.CRIT, impactViewers);
                    playSound(cast, impact, SOUND_HIT, "entity.arrow.hit", 0.7f, 1.15f);
                },
                pos -> {
                    visual.move(pos);
                    if (!visual.viewers().isEmpty()) {
                        sendParticleTo(cast.instance(), pos, ASSIST_JADE, visual.viewers());
                        sendParticleTo(cast.instance(), pos, Particle.CRIT, visual.viewers());
                    }
                },
                visual::close, visual.viewers());
        playSound(cast, cast.eye(), SOUND_SHOOT, "entity.arrow.shoot", plan.volume(), plan.pitch());
        return SkillEffects.Execution.ACCEPTED_WITH_SOUND;
    }

    private static void renderImpactJavaAccent(Instance instance, Vec impact, Set<Player> viewers) {
        if (viewers.isEmpty()) return;
        sendCloudTo(instance, impact, Particle.CRIT, new Vec(0.18, 0.18, 0.18), 0.10f, 6, viewers);
        sendCloudTo(instance, impact, ASSIST_JADE, new Vec(0.22, 0.22, 0.22), 0.04f, 4, viewers);
    }

    private static void sendParticleTo(Instance instance, Vec point, Particle particle, Set<Player> viewers) {
        var packet = new ParticlePacket(particle, point, Vec.ZERO, 0f, 1);
        for (Player viewer : viewers) {
            if (viewer.isOnline() && viewer.getInstance() == instance
                    && viewer.getPosition().distanceSquared(point) <= VIEW_DISTANCE_SQUARED) {
                viewer.sendPacket(packet);
            }
        }
    }

    private static void sendCloudTo(Instance instance, Vec center, Particle particle, Vec spread,
                                    float speed, int count, Set<Player> viewers) {
        var packet = new ParticlePacket(particle, center, spread, speed, count);
        for (Player viewer : viewers) {
            if (viewer.isOnline() && viewer.getInstance() == instance
                    && viewer.getPosition().distanceSquared(center) <= VIEW_DISTANCE_SQUARED) {
                viewer.sendPacket(packet);
            }
        }
    }

    private static void playSound(SkillEffects.Cast cast, Vec point, Key customKey, String fallbackKey,
                                  float volume, float fallbackPitch) {
        var base = Sound.sound(Key.key(fallbackKey), Sound.Source.PLAYER, volume * 0.80f, fallbackPitch);
        var accent = Sound.sound(customKey, Sound.Source.PLAYER, volume * 0.55f, 1.0f);
        var fallback = Sound.sound(Key.key(fallbackKey), Sound.Source.PLAYER, volume, fallbackPitch);
        for (Player viewer : cast.instance().getPlayers()) {
            if (viewer.getPosition().distanceSquared(point) <= VIEW_DISTANCE_SQUARED) {
                if (cast.resources().adventurerSkillSoundReady(viewer)) {
                    viewer.playSound(base, point);
                    viewer.playSound(accent, point);
                } else {
                    viewer.playSound(fallback, point);
                }
            }
        }
    }
}
