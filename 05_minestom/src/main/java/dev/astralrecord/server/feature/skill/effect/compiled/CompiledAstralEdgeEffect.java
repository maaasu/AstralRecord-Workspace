package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.scripting.program.AstralEdgeProgram;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.HashSet;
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
 * Java 版はデザイン重視（専用スプライト＋星光斬撃パーティクル）、統合版は当たり判定がわかる最小限のパーティクルで描画する。
 */
public final class CompiledAstralEdgeEffect {
    private static final double VIEW_DISTANCE_SQUARED = 32 * 32;
    private static final int PHASE_CAST = 0;
    private static final int PHASE_TRAIL = 1;
    private static final int PHASE_IMPACT = 2;
    private static final int PHASE_AREA = 3;

    private static final Key SOUND_SWEEP = Key.key("astralrecord", "skill.adventurer_astral_edge.sweep");
    private static final Key SOUND_HIT = Key.key("astralrecord", "skill.adventurer_astral_edge.hit");
    private static final Key SOUND_THRUST = Key.key("astralrecord", "skill.adventurer_astral_edge.thrust");

    private static final Particle JAVA_OUTER = Particle.DUST.withProperties(TextColor.color(87, 156, 255), 1.25f);
    private static final Particle JAVA_MIDDLE = Particle.DUST.withProperties(TextColor.color(124, 184, 255), 1.05f);
    private static final Particle JAVA_INNER = Particle.DUST.withProperties(TextColor.color(204, 213, 238), 0.85f);
    private static final Particle JAVA_SILVER = Particle.DUST.withProperties(TextColor.color(235, 244, 255), 0.90f);
    private static final Particle JAVA_THRUST = Particle.DUST.withProperties(TextColor.color(87, 156, 255), 1.10f);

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

        cast.resources().showAstralEdgeSprite(cast.player(), cast.eye().add(cast.forward().mul(1.8)), PHASE_CAST, 1.6);
        int midFrame = sweep.frames() / 2;
        cast.repeat(sweep.frames(), frame -> {
            double start = sweep.halfAngle() - 2 * sweep.halfAngle() * frame / sweep.frames();
            double end = sweep.halfAngle() - 2 * sweep.halfAngle() * (frame + 1) / sweep.frames();
            renderSweepJava(cast.instance(), cast.eye(), cast.forward(), cast.right(),
                    innerRadius, middleRadius, outerRadius, start, end, sweep.points());
            renderSweepBedrock(cast.instance(), cast.eye(), cast.forward(), cast.right(),
                    plan.reach(), start, end);
            if (frame == midFrame) {
                cast.resources().showAstralEdgeSprite(cast.player(),
                        cast.eye().add(cast.forward().mul(plan.reach() * 0.58)), PHASE_AREA, 2.4);
            }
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
        renderThrustJava(cast, eye, impact, cues.spacing());
        renderThrustBedrock(cast.instance(), eye, impact);
        if (cast.hit(target, MELEE, NONE, plan.thrustDamage()))
            cast.recoverEnergyRatio().accept(plan.energyRecoveryRatio());
        playSound(cast, impact, SOUND_THRUST, "entity.player.attack.crit", cues.contactVolume(), cues.contactPitch());
    }

    private static void renderSweepJava(Instance instance, Vec origin, Vec forward, Vec right,
                                        double innerRadius, double middleRadius, double outerRadius,
                                        double start, double end, int points) {
        for (int index = 1; index <= points; index++) {
            double t = index / (double) points;
            double angle = Math.toRadians(start + (end - start) * t);
            Vec dir = forward.mul(Math.cos(angle)).add(right.mul(Math.sin(angle)));
            sendParticle(instance, origin.add(dir.mul(outerRadius)), JAVA_OUTER, false);
            sendParticle(instance, origin.add(dir.mul(middleRadius)), JAVA_MIDDLE, false);
            sendParticle(instance, origin.add(dir.mul(innerRadius)), JAVA_INNER, false);
            if (index == points) {
                sendParticle(instance, origin.add(dir.mul(outerRadius)), Particle.END_ROD, false);
                sendParticle(instance, origin.add(dir.mul(middleRadius)), JAVA_SILVER, false);
            }
        }
    }

    /** 統合版共通仕様: 扇形の当たり判定外周と進行方向がわかる最小限のパーティクル（1フレーム2点）。 */
    private static void renderSweepBedrock(Instance instance, Vec origin, Vec forward, Vec right,
                                           double reach, double start, double end) {
        for (int index = 1; index <= 2; index++) {
            double angle = Math.toRadians(start + (end - start) * index / 2.0);
            Vec offset = forward.mul(reach * Math.cos(angle)).add(right.mul(reach * Math.sin(angle)));
            sendParticle(instance, origin.add(offset), Particle.CRIT, true);
        }
    }

    private static void renderSweepHit(SkillEffects.Cast cast, Vec center) {
        cast.resources().showAstralEdgeSprite(cast.player(), center, PHASE_IMPACT, 1.35);
        sendCloud(cast.instance(), center, Particle.END_ROD, new Vec(0.22, 0.25, 0.22), 0.04f, 4, false);
        sendCloud(cast.instance(), center, Particle.CRIT, new Vec(0.18, 0.2, 0.18), 0.06f, 4, false);
        sendParticle(cast.instance(), center, Particle.CRIT, true);
    }

    private static void renderThrustJava(SkillEffects.Cast cast, Vec eye, Vec impact, double spacing) {
        var midpoint = eye.lerp(impact, 0.55);
        cast.resources().showAstralEdgeSprite(cast.player(), midpoint, PHASE_TRAIL, 1.45);
        cast.resources().showAstralEdgeSprite(cast.player(), impact, PHASE_IMPACT, 1.55);
        int steps = Math.max(2, (int) Math.ceil(eye.distance(impact) / spacing));
        for (int index = 1; index <= steps; index++) {
            var point = eye.lerp(impact, index / (double) steps);
            sendParticle(cast.instance(), point, JAVA_THRUST, false);
            if (index % 2 == 0) sendParticle(cast.instance(), point, JAVA_SILVER, false);
            if (index % 3 == 0 || index == steps) sendParticle(cast.instance(), point, Particle.END_ROD, false);
        }
        sendParticle(cast.instance(), impact, Particle.SWEEP_ATTACK, false);
        sendCloud(cast.instance(), impact, Particle.ENCHANTED_HIT, new Vec(0.28, 0.28, 0.28), 0.08f, 6, false);
    }

    /** 統合版共通仕様: 突き刺しの軌道と着弾点がわかる最小限のパーティクル（軌道2点＋着弾1点）。 */
    private static void renderThrustBedrock(Instance instance, Vec eye, Vec impact) {
        sendParticle(instance, eye.lerp(impact, 1.0 / 3.0), Particle.CRIT, true);
        sendParticle(instance, eye.lerp(impact, 2.0 / 3.0), Particle.CRIT, true);
        sendParticle(instance, impact, Particle.SWEEP_ATTACK, true);
    }

    private static void sendParticle(Instance instance, Vec point, Particle particle, boolean bedrockOnly) {
        var packet = new ParticlePacket(particle, point, Vec.ZERO, 0f, 1);
        for (Player viewer : instance.getPlayers()) {
            if (BedrockInventoryBridge.isBedrock(viewer) == bedrockOnly
                    && viewer.getPosition().distanceSquared(point) <= VIEW_DISTANCE_SQUARED) {
                viewer.sendPacket(packet);
            }
        }
    }

    private static void sendCloud(Instance instance, Vec center, Particle particle, Vec spread,
                                  float speed, int count, boolean bedrockOnly) {
        var packet = new ParticlePacket(particle, center, spread, speed, count);
        for (Player viewer : instance.getPlayers()) {
            if (BedrockInventoryBridge.isBedrock(viewer) == bedrockOnly
                    && viewer.getPosition().distanceSquared(center) <= VIEW_DISTANCE_SQUARED) {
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
                viewer.playSound(cast.resources().skillSoundReady(viewer) ? custom : fallback, point);
            }
        }
    }
}
