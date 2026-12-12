package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.scripting.program.ManaBurstProgram;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.Set;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

/** マナ波の計画だけを受け取り、衝突・対象・効果は既存のサーバー処理に委ねる。 */
public final class CompiledManaBurstEffect {
    private static final double EPSILON = 1.0E-6;
    private static final double VIEW_DISTANCE_SQUARED = 32 * 32;
    private static final Key SOUND_CAST = Key.key("astralrecord", "skill.adventurer_mana_burst.cast");

    private CompiledManaBurstEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, ManaBurstProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var rule = program.resolve(cast.params());
        var visual = program.visual();
        Vec origin = cast.eye().add(cast.forward().mul(visual.forwardOffset())).add(0, visual.verticalOffset(), 0);
        Vec path = cast.forward().mul(rule.range());
        var block = SkillTargeting.blockHit(cast.instance(), cast.eye(), path);
        Vec end = block == null ? cast.eye().add(path) : block.position();
        double extent = Math.max(visual.minExtent(), origin.distance(end));

        Set<Player> visualViewers = cast.resources().showManaBurst(cast.player(), origin, cast.forward(), extent);
        double last = 0;
        for (double radius : new double[]{Math.min(visual.firstRing(), extent), Math.min(visual.secondRing(), extent), extent}) {
            if (radius <= last + EPSILON) continue;
            sendJavaFallbackArc(cast.instance(), origin, cast.forward(), cast.right(), radius,
                    -rule.angle() / 2, rule.angle() / 2, visual.points(), Particle.ENCHANT, visualViewers);
            last = radius;
        }
        // 統合版共通仕様: コーン外縁がわかる最小限のパーティクル（4点）
        sendBedrockArc(cast.instance(), origin, cast.forward(), cast.right(), extent,
                -rule.angle() / 2, rule.angle() / 2, 4, Particle.ENCHANT);

        for (LivingEntity target : cast.targeting().cone(cast.instance(), cast.feet(), cast.eye(), cast.forward(),
                rule.range(), rule.angle(), rule.limit())) {
            cast.hit(target, SkillDamage.Attack.MAGIC, SkillDamage.Element.NONE, rule.ratio());
            var center = SkillTargeting.center(target);
            Set<Player> hitViewers = cast.resources().showManaBurstHit(cast.player(), center);
            sendJavaFallbackParticle(cast.instance(), center, Particle.ENCHANTED_HIT, hitViewers);
            sendBedrockParticle(cast.instance(), center, Particle.ENCHANTED_HIT);
        }
        playSound(cast, origin, SOUND_CAST, "block.amethyst_block.chime", visual.volume(), visual.pitch());
        return SkillEffects.Execution.ACCEPTED_WITH_SOUND;
    }

    private static void sendJavaFallbackArc(Instance instance, Vec origin, Vec forward, Vec right, double radius,
                                            double start, double end, int points, Particle particle, Set<Player> alreadyShown) {
        for (int index = 1; index <= points; index++) {
            double angle = Math.toRadians(start + (end - start) * index / points);
            Vec offset = forward.mul(radius * Math.cos(angle)).add(right.mul(radius * Math.sin(angle)));
            sendJavaFallbackParticle(instance, origin.add(offset), particle, alreadyShown);
        }
    }

    private static void sendBedrockArc(Instance instance, Vec origin, Vec forward, Vec right, double radius,
                                       double start, double end, int points, Particle particle) {
        for (int index = 0; index < points; index++) {
            double angle = Math.toRadians(start + (end - start) * index / Math.max(1, points - 1));
            Vec offset = forward.mul(radius * Math.cos(angle)).add(right.mul(radius * Math.sin(angle)));
            sendBedrockParticle(instance, origin.add(offset), particle);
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
        var custom = Sound.sound(customKey, Sound.Source.PLAYER, volume, 1.0f);
        var fallback = Sound.sound(Key.key(fallbackKey), Sound.Source.PLAYER, volume, fallbackPitch);
        for (Player viewer : cast.instance().getPlayers()) {
            if (viewer.getPosition().distanceSquared(point) <= VIEW_DISTANCE_SQUARED) {
                viewer.playSound(cast.resources().adventurerSkillSoundReady(viewer) ? custom : fallback, point);
            }
        }
    }
}
