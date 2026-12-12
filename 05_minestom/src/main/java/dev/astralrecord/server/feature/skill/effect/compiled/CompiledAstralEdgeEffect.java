package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.scripting.program.AstralEdgeProgram;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;

/**
 * 扇の照準は発動時に固定し、追撃位置と命中可否は着弾時に共有戦闘処理で確認する。
 * Java 版は 3D 斬撃モデル＋補間テクスチャ＋コアーシェーダー VFX を主表示とし（未適用時は星光パーティクルへフォールバック）、
 * 統合版は当たり判定がわかる最小限のパーティクルで描画する。
 */
public final class CompiledAstralEdgeEffect {
    private static final double VIEW_DISTANCE_SQUARED = 32 * 32;

    private static final Key SOUND_SWEEP = Key.key("astralrecord", "skill.adventurer_astral_edge.sweep");
    private static final Key SOUND_HIT = Key.key("astralrecord", "skill.adventurer_astral_edge.hit");
    private static final Key SOUND_THRUST = Key.key("astralrecord", "skill.adventurer_astral_edge.thrust");

    private static final Particle JAVA_OUTER = Particle.DUST.withProperties(TextColor.color(87, 156, 255), 1.25f);
    private static final Particle JAVA_MIDDLE = Particle.DUST.withProperties(TextColor.color(124, 184, 255), 1.05f);
    private static final Particle JAVA_INNER = Particle.DUST.withProperties(TextColor.color(204, 213, 238), 0.85f);
    private static final Particle JAVA_SILVER = Particle.DUST.withProperties(TextColor.color(235, 244, 255), 0.90f);
    private static final Particle JAVA_THRUST = Particle.DUST.withProperties(TextColor.color(87, 156, 255), 1.10f);
    private static final Particle ASSIST_ASTRAL = Particle.DUST.withProperties(TextColor.color(99, 179, 255), 0.90f);

    private CompiledAstralEdgeEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, AstralEdgeProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var sweep = program.sweep();
        var thrust = program.thrust();
        var visited = new HashSet<UUID>();
        double scale = plan.reach() / sweep.referenceReach();
        double innerRadius = sweep.innerRadius() * scale;
        double middleRadius = sweep.middleRadius() * scale;
        double outerRadius = sweep.outerRadius() * scale;

        Set<Player> visualViewers = cast.resources().showAstralEdgeSweep(cast.player(), cast.eye(), cast.forward(), plan.reach());
        cast.repeat(sweep.frames(), frame -> {
            double start = sweep.halfAngle() - 2 * sweep.halfAngle() * frame / sweep.frames();
            double end = sweep.halfAngle() - 2 * sweep.halfAngle() * (frame + 1) / sweep.frames();
            renderSweepJavaAccent(cast.instance(), cast.eye(), cast.forward(), cast.right(),
                    innerRadius, outerRadius, start, end, visualViewers);
            renderSweepJavaFallback(cast.instance(), cast.eye(), cast.forward(), cast.right(),
                    innerRadius, middleRadius, outerRadius, start, end, sweep.points(), visualViewers);
            renderSweepBedrock(cast.instance(), cast.eye(), cast.forward(), cast.right(),
                    plan.reach(), start, end);
            var targets = cast.targeting().arc(cast.instance(), cast.eye(), cast.forward(), cast.right(),
                    plan.reach(), start, end, plan.maxTargets());
            for (var target : targets) {
                if (visited.size() >= plan.maxTargets()) break;
                if (!visited.add(target.getUuid())) continue;
                if (cast.hit(target, MELEE, NONE, plan.sweepDamage()))
                    cast.recoverEnergyRatio().accept(plan.energyRecoveryRatio());
                var center = SkillTargeting.center(target);
                renderSweepHit(cast, center);
                playSound(cast, center, SOUND_HIT, "entity.player.attack.crit", thrust.contactVolume(), thrust.contactPitch());
                cast.later(thrust.delayTicks(), () -> thrust(cast, target, plan, thrust));
            }
        });
        playSound(cast, cast.eye(), SOUND_SWEEP, "entity.player.attack.sweep", sweep.startVolume(), sweep.startPitch());
        return SkillEffects.Execution.ACCEPTED_WITH_SOUND;
    }

    private static void thrust(SkillEffects.Cast cast, LivingEntity target, AstralEdgeProgram.Tuning plan,
                               AstralEdgeProgram.Thrust cues) {
        if (!cast.targeting().canHit(cast.instance(), target)) return;
        var eye = cast.player().getPosition().asVec().add(0, cast.player().getEyeHeight(), 0);
        var impact = SkillTargeting.center(target);
        Set<Player> visualViewers = cast.resources().showAstralEdgeThrust(cast.player(), eye, impact);
        renderThrustJavaAccent(cast.instance(), eye, impact, visualViewers);
        renderThrustJavaFallback(cast.instance(), eye, impact, cues.spacing(), visualViewers);
        renderThrustBedrock(cast.instance(), eye, impact);
        if (cast.hit(target, MELEE, NONE, plan.thrustDamage()))
            cast.recoverEnergyRatio().accept(plan.energyRecoveryRatio());
        playSound(cast, impact, SOUND_THRUST, "entity.player.attack.crit", cues.contactVolume(), cues.contactPitch());
    }

    /** 3D 斬撃ブレード対応 Java 閲覧者向け: 刃先の星屑と内周の魔力粒で 3D 斬撃を補助する。 */
    private static void renderSweepJavaAccent(Instance instance, Vec origin, Vec forward, Vec right,
                                              double innerRadius, double outerRadius, double start, double end,
                                              Set<Player> visualViewers) {
        if (visualViewers.isEmpty()) return;
        for (int index = 1; index <= 2; index++) {
            double angle = Math.toRadians(start + (end - start) * index / 2.0);
            Vec dir = forward.mul(Math.cos(angle)).add(right.mul(Math.sin(angle)));
            Vec outer = origin.add(dir.mul(outerRadius));
            sendParticleTo(instance, outer, Particle.END_ROD, visualViewers);
            sendParticleTo(instance, outer, ASSIST_ASTRAL, visualViewers);
        }
        double midAngle = Math.toRadians((start + end) * 0.5);
        Vec midDir = forward.mul(Math.cos(midAngle)).add(right.mul(Math.sin(midAngle)));
        sendParticleTo(instance, origin.add(midDir.mul(innerRadius)), Particle.ENCHANT, visualViewers);
    }

    /** 未適用・旧パック Java 閲覧者向けフォールバック: 星光ダストの扇形斬撃。 */
    private static void renderSweepJavaFallback(Instance instance, Vec origin, Vec forward, Vec right,
                                                double innerRadius, double middleRadius, double outerRadius,
                                                double start, double end, int points, Set<Player> alreadyShown) {
        for (int index = 1; index <= points; index++) {
            double t = index / (double) points;
            double angle = Math.toRadians(start + (end - start) * t);
            Vec dir = forward.mul(Math.cos(angle)).add(right.mul(Math.sin(angle)));
            sendJavaFallbackParticle(instance, origin.add(dir.mul(outerRadius)), JAVA_OUTER, alreadyShown);
            sendJavaFallbackParticle(instance, origin.add(dir.mul(middleRadius)), JAVA_MIDDLE, alreadyShown);
            sendJavaFallbackParticle(instance, origin.add(dir.mul(innerRadius)), JAVA_INNER, alreadyShown);
            if (index == points) {
                sendJavaFallbackParticle(instance, origin.add(dir.mul(outerRadius)), Particle.END_ROD, alreadyShown);
            }
        }
    }

    /** 統合版共通仕様: 扇形の当たり判定外周と進行方向がわかる最小限のパーティクル（1フレーム2点）。 */
    private static void renderSweepBedrock(Instance instance, Vec origin, Vec forward, Vec right,
                                           double reach, double start, double end) {
        for (int index = 1; index <= 2; index++) {
            double angle = Math.toRadians(start + (end - start) * index / 2.0);
            Vec offset = forward.mul(reach * Math.cos(angle)).add(right.mul(reach * Math.sin(angle)));
            sendBedrockParticle(instance, origin.add(offset), Particle.CRIT);
        }
    }

    private static void renderSweepHit(SkillEffects.Cast cast, Vec center) {
        Set<Player> visualViewers = cast.resources().showAstralEdgeHit(cast.player(), center);
        if (!visualViewers.isEmpty()) {
            sendCloudTo(cast.instance(), center, Particle.END_ROD, new Vec(0.18, 0.20, 0.18), 0.04f, 3, visualViewers);
            sendCloudTo(cast.instance(), center, Particle.CRIT, new Vec(0.16, 0.18, 0.16), 0.08f, 4, visualViewers);
            sendCloudTo(cast.instance(), center, ASSIST_ASTRAL, new Vec(0.20, 0.20, 0.20), 0.02f, 3, visualViewers);
        }
        sendJavaFallbackCloud(cast.instance(), center, Particle.CRIT, new Vec(0.18, 0.2, 0.18), 0.06f, 4, visualViewers);
        sendBedrockParticle(cast.instance(), center, Particle.CRIT);
    }

    private static void renderThrustJavaAccent(Instance instance, Vec eye, Vec impact, Set<Player> visualViewers) {
        if (visualViewers.isEmpty()) return;
        for (int index = 1; index <= 4; index++) {
            Vec point = eye.lerp(impact, index / 5.0);
            sendParticleTo(instance, point, ASSIST_ASTRAL, visualViewers);
            if (index % 2 == 0) sendParticleTo(instance, point, Particle.END_ROD, visualViewers);
        }
        sendCloudTo(instance, impact, Particle.END_ROD, new Vec(0.22, 0.22, 0.22), 0.07f, 5, visualViewers);
        sendCloudTo(instance, impact, Particle.ENCHANTED_HIT, new Vec(0.20, 0.20, 0.20), 0.06f, 5, visualViewers);
    }

    private static void renderThrustJavaFallback(Instance instance, Vec eye, Vec impact, double spacing,
                                                 Set<Player> alreadyShown) {
        int steps = Math.max(2, (int) Math.ceil(eye.distance(impact) / spacing));
        for (int index = 1; index <= steps; index++) {
            var point = eye.lerp(impact, index / (double) steps);
            sendJavaFallbackParticle(instance, point, JAVA_THRUST, alreadyShown);
            if (index % 2 == 0) sendJavaFallbackParticle(instance, point, JAVA_SILVER, alreadyShown);
        }
        sendJavaFallbackParticle(instance, impact, Particle.SWEEP_ATTACK, alreadyShown);
    }

    /** 統合版共通仕様: 突き刺しの軌道と着弾点がわかる最小限のパーティクル（軌道2点＋着弾1点）。 */
    private static void renderThrustBedrock(Instance instance, Vec eye, Vec impact) {
        sendBedrockParticle(instance, eye.lerp(impact, 1.0 / 3.0), Particle.CRIT);
        sendBedrockParticle(instance, eye.lerp(impact, 2.0 / 3.0), Particle.CRIT);
        sendBedrockParticle(instance, impact, Particle.SWEEP_ATTACK);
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

    private static void sendJavaFallbackCloud(Instance instance, Vec center, Particle particle, Vec spread,
                                              float speed, int count, Set<Player> alreadyShown) {
        var packet = new ParticlePacket(particle, center, spread, speed, count);
        for (Player viewer : instance.getPlayers()) {
            if (!BedrockInventoryBridge.isBedrock(viewer) && !alreadyShown.contains(viewer)
                    && viewer.getPosition().distanceSquared(center) <= VIEW_DISTANCE_SQUARED) {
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
                if (cast.resources().skillSoundReady(viewer)) {
                    viewer.playSound(base, point);
                    viewer.playSound(accent, point);
                } else {
                    viewer.playSound(fallback, point);
                }
            }
        }
    }
}
