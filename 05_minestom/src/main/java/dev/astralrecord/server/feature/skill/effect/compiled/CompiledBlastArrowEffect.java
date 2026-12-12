package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.scripting.program.BlastArrowProgram;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.Set;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.RANGED;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;

/** 着弾点と壁の手前の遮蔽判定点を区別し、範囲打撃を共通戦闘基盤へ渡す。 */
public final class CompiledBlastArrowEffect {
    private static final double VIEW_DISTANCE_SQUARED = 32 * 32;
    private static final Key SOUND_SHOOT = Key.key("astralrecord", "skill.adventurer_blast_arrow.shoot");
    private static final Key SOUND_EXPLODE = Key.key("astralrecord", "skill.adventurer_blast_arrow.explode");

    private CompiledBlastArrowEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, BlastArrowProgram.DirectPlan plan) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var visual = cast.resources().launchBlastArrow(cast.player(), cast.eye(), cast.forward());
        var shot = new SkillEffects.Projectile(plan.range(), plan.speed(), plan.padding(), Particle.FLAME, Particle.EXPLOSION);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, 1,
                (target, impact) -> detonate(cast, impact, impact, plan),
                (impact, inside) -> detonate(cast, impact, inside, plan),
                pos -> {
                    visual.move(pos);
                    if (!visual.viewers().isEmpty()) {
                        sendParticleTo(cast.instance(), pos, Particle.FLAME, visual.viewers());
                        sendParticleTo(cast.instance(), pos, Particle.SMOKE, visual.viewers());
                    }
                },
                visual::close, visual.viewers());
        playSound(cast, cast.eye(), SOUND_SHOOT, "entity.arrow.shoot", plan.launch().volume(), plan.launch().pitch());
        return SkillEffects.Execution.ACCEPTED_WITH_SOUND;
    }

    private static void detonate(SkillEffects.Cast cast, Vec display, Vec center, BlastArrowProgram.DirectPlan plan) {
        Set<Player> visualViewers = cast.resources().showBlastArrowExplosion(cast.player(), display, plan.explosion().radius());
        renderExplosionJavaAccent(cast.instance(), display, plan.explosion().radius(), visualViewers);
        sendJavaFallbackParticle(cast.instance(), display, Particle.EXPLOSION, visualViewers);
        sendJavaFallbackRing(cast.instance(), display, plan.explosion().radius(), plan.presentation().points(), Particle.FLAME, visualViewers);
        // 統合版共通仕様: 爆発中心と範囲外周の最小限パーティクル
        sendBedrockParticle(cast.instance(), display, Particle.EXPLOSION);
        sendBedrockRing(cast.instance(), display, plan.explosion().radius(), 8, Particle.FLAME);
        damage(cast, center, plan.explosion(), 1);
        playSound(cast, display, SOUND_EXPLODE, "entity.generic.explode", plan.presentation().blast().volume(), plan.presentation().blast().pitch());
    }

    /** 共通の通常矢が付与元の有効期限、所持者、支払いを判定した後に呼ぶ。 */
    public static void inherited(SkillEffects.Cast cast, Vec point, double multiplier, BlastArrowProgram.InheritedPlan plan) {
        if (!cast.present()) return;
        Set<Player> visualViewers = cast.resources().showBlastArrowExplosion(cast.player(), point, plan.explosion().radius());
        renderExplosionJavaAccent(cast.instance(), point, plan.explosion().radius(), visualViewers);
        sendJavaFallbackRing(cast.instance(), point, plan.explosion().radius(), plan.presentation().points(), Particle.FLAME, visualViewers);
        sendBedrockParticle(cast.instance(), point, Particle.EXPLOSION);
        sendBedrockRing(cast.instance(), point, plan.explosion().radius(), 8, Particle.FLAME);
        playSound(cast, point, SOUND_EXPLODE, "entity.generic.explode", plan.presentation().blast().volume(), plan.presentation().blast().pitch());
        damage(cast, point, plan.explosion(), multiplier);
    }

    private static void damage(SkillEffects.Cast cast, Vec center, BlastArrowProgram.Explosion plan, double multiplier) {
        cast.targeting().radius(cast.instance(), center, plan.radius(), plan.maxTargets())
                .forEach(target -> cast.hit(target, RANGED, NONE, plan.damage() * multiplier));
    }

    private static void sendJavaFallbackRing(Instance instance, Vec center, double radius, int points, Particle particle,
                                             Set<Player> alreadyShown) {
        for (int i = 0; i < points; i++) {
            double angle = 2 * Math.PI * i / points;
            sendJavaFallbackParticle(instance, center.add(radius * Math.cos(angle), 0, radius * Math.sin(angle)),
                    particle, alreadyShown);
        }
    }

    private static void sendBedrockRing(Instance instance, Vec center, double radius, int points, Particle particle) {
        for (int i = 0; i < points; i++) {
            double angle = 2 * Math.PI * i / points;
            sendBedrockParticle(instance, center.add(radius * Math.cos(angle), 0, radius * Math.sin(angle)), particle);
        }
    }

    /** 3D 爆炎対応 Java 閲覧者向け: 炎・火の粉・黒煙と外周炎リングで爆発範囲と熱量を補助する。 */
    private static void renderExplosionJavaAccent(Instance instance, Vec center, double radius, Set<Player> viewers) {
        if (viewers.isEmpty()) return;
        sendCloudTo(instance, center, Particle.FLAME, new Vec(0.45, 0.35, 0.45), 0.09f, 8, viewers);
        sendCloudTo(instance, center, Particle.LAVA, new Vec(0.35, 0.25, 0.35), 0.06f, 4, viewers);
        sendCloudTo(instance, center, Particle.LARGE_SMOKE, new Vec(0.40, 0.30, 0.40), 0.04f, 4, viewers);
        for (int i = 0; i < 10; i++) {
            double angle = 2 * Math.PI * i / 10.0;
            sendParticleTo(instance, center.add(radius * Math.cos(angle), 0.15, radius * Math.sin(angle)),
                    Particle.FLAME, viewers);
        }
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

    private static void sendJavaFallbackParticle(Instance instance, Vec point, Particle particle, Set<Player> alreadyShown) {
        var packet = new ParticlePacket(particle, point, Vec.ZERO, 0f, 1);
        for (Player viewer : instance.getPlayers()) {
            if (!BedrockInventoryBridge.isBedrock(viewer) && !alreadyShown.contains(viewer)
                    && viewer.getPosition().distanceSquared(point) <= VIEW_DISTANCE_SQUARED) {
                viewer.sendPacket(packet);
            }
        }
    }

    private static void sendBedrockParticle(Instance instance, Vec point, Particle particle) {
        var packet = new ParticlePacket(particle, point, Vec.ZERO, 0f, 1);
        for (Player viewer : instance.getPlayers()) {
            if (BedrockInventoryBridge.isBedrock(viewer)
                    && viewer.getPosition().distanceSquared(point) <= VIEW_DISTANCE_SQUARED) {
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
