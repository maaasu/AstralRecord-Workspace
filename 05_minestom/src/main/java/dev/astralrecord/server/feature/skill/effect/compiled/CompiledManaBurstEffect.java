package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.scripting.program.ManaBurstProgram;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.Set;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.format.TextColor;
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
    private static final Particle ASSIST_ORCHID = Particle.DUST.withProperties(TextColor.color(176, 130, 255), 0.95f);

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
        renderCastJavaAccent(cast.instance(), origin, cast.forward(), cast.right(), extent, rule.angle(), visualViewers);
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
            renderHitJavaAccent(cast.instance(), center, hitViewers);
            sendJavaFallbackParticle(cast.instance(), center, Particle.ENCHANTED_HIT, hitViewers);
            sendBedrockParticle(cast.instance(), center, Particle.ENCHANTED_HIT);
        }
        playSound(cast, origin, SOUND_CAST, "block.amethyst_block.chime", visual.volume(), visual.pitch());
        return SkillEffects.Execution.ACCEPTED_WITH_SOUND;
    }

    /** 3D マナ波動対応 Java 閲覧者向け: 扇外縁の薄紫ダストとエンチャント文字で波動の広がりを補助する。 */
    private static void renderCastJavaAccent(Instance instance, Vec origin, Vec forward, Vec right,
                                             double extent, double coneAngle, Set<Player> viewers) {
        if (viewers.isEmpty()) return;
        double arcRadius = extent * 0.85;
        double start = -coneAngle / 2.0;
        double end = coneAngle / 2.0;
        for (int i = 0; i < 6; i++) {
            double angle = Math.toRadians(start + (end - start) * i / 5.0);
            Vec offset = forward.mul(arcRadius * Math.cos(angle)).add(right.mul(arcRadius * Math.sin(angle)));
            sendParticleTo(instance, origin.add(offset), ASSIST_ORCHID, viewers);
        }
        Vec mid = origin.add(forward.mul(extent * 0.5));
        sendCloudTo(instance, mid, Particle.ENCHANT, new Vec(0.55, 0.30, 0.55), 0.12f, 8, viewers);
        sendCloudTo(instance, mid, Particle.END_ROD, new Vec(0.45, 0.25, 0.45), 0.05f, 3, viewers);
    }

    private static void renderHitJavaAccent(Instance instance, Vec center, Set<Player> viewers) {
        if (viewers.isEmpty()) return;
        sendCloudTo(instance, center, Particle.ENCHANTED_HIT, new Vec(0.22, 0.22, 0.22), 0.07f, 6, viewers);
        sendCloudTo(instance, center, Particle.END_ROD, new Vec(0.18, 0.20, 0.18), 0.04f, 3, viewers);
        sendCloudTo(instance, center, ASSIST_ORCHID, new Vec(0.20, 0.20, 0.20), 0.02f, 3, viewers);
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
