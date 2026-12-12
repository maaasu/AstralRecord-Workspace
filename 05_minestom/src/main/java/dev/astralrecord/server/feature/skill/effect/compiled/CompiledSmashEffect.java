package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillMovement;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.scripting.program.SmashProgram;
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

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MELEE;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.NONE;

/** 固定着弾点・共有対象検索・共有ノックバックを使う、宣言済みスマッシュの実行。 */
public final class CompiledSmashEffect {
    private static final double VIEW_DISTANCE_SQUARED = 32 * 32;
    private static final Vec UP = new Vec(0, 1, 0);
    private static final Key SOUND_SWING = Key.key("astralrecord", "skill.adventurer_smash.swing");
    private static final Key SOUND_IMPACT = Key.key("astralrecord", "skill.adventurer_smash.impact");
    private static final Particle ASSIST_AMBER = Particle.DUST.withProperties(TextColor.color(245, 165, 55), 1.0f);

    private CompiledSmashEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, SmashProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var plan = program.resolve(cast.params());
        var ground = program.ground();
        var cues = program.cues();
        var candidates = cast.targeting().radius(cast.instance(), cast.eye(), plan.primaryRadius(), Integer.MAX_VALUE);
        LivingEntity primary = candidates.stream().filter(target -> Double.isFinite(
                        SkillTargeting.rayDistance(target, cast.eye(), cast.forward(), plan.primaryRadius())))
                .findFirst().orElse(candidates.isEmpty() ? null : candidates.getFirst());
        Vec direction = cast.player().getPosition().withPitch(0).direction();
        Vec impact = primary == null ? groundImpact(cast, direction, ground)
                : primary.getPosition().asVec().add(0, ground.contactLift(), 0);
        Vec strike = impact == null ? cast.feet() : impact;
        Vec right = direction.cross(UP).mul(cues.swingSide());
        Vec swingStart = strike.add(right).add(0, cues.swingHeight(), 0);

        Set<Player> swingViewers = cast.resources().showSmashSwing(cast.player(), cast.eye(), direction, plan.primaryRadius());
        renderSwingJavaAccent(cast.instance(), swingStart, strike, swingViewers);
        sendLineFallback(cast.instance(), swingStart, strike, cues.swingSpacing(), Particle.ELECTRIC_SPARK, swingViewers);
        sendBedrockParticle(cast.instance(), swingStart.lerp(strike, 0.5), Particle.CRIT);
        sendBedrockParticle(cast.instance(), strike, Particle.CRIT);
        playSound(cast, cast.feet(), SOUND_SWING, "entity.player.attack.sweep", cues.swingVolume(), cues.swingPitch());
        if (impact == null) return SkillEffects.Execution.ACCEPTED_WITH_SOUND;
        cast.later(plan.impactDelayTicks(), () -> {
            if (primary != null) cast.hit(primary, MELEE, NONE, plan.damageRatio());
            cast.targeting().radius(cast.instance(), impact, plan.impactRadius(), Integer.MAX_VALUE).stream()
                    .filter(target -> target != primary).limit(plan.maxSecondaryTargets()).forEach(target -> {
                        if (!cast.hit(target, MELEE, NONE, plan.secondaryRatio())) return;
                        Vec away = target.getPosition().asVec().sub(impact).withY(0);
                        if (away.lengthSquared() > 1.0E-6) away = away.normalize().mul(plan.secondaryKnockback());
                        SkillMovement.applyMobVelocity(cast, target, away.withY(cues.knockbackLift()));
                    });
            Set<Player> impactViewers = cast.resources().showSmashImpact(cast.player(), impact, plan.impactRadius());
            renderImpactJavaAccent(cast.instance(), impact, plan.impactRadius(), impactViewers);
            sendJavaFallbackParticle(cast.instance(), impact.add(0, cues.hitHeight(), 0), Particle.CRIT, impactViewers);
            cast.repeat(cues.ringFrames(), frame -> sendRingFallback(cast.instance(), impact,
                    plan.impactRadius() * (frame + 1) / cues.ringFrames(), cues.ringPoints(), Particle.SWEEP_ATTACK, impactViewers));
            // 統合版共通仕様: 着弾点と衝撃波外周の最小限パーティクル
            sendBedrockParticle(cast.instance(), impact.add(0, cues.hitHeight(), 0), Particle.CRIT);
            sendBedrockRing(cast.instance(), impact, plan.impactRadius(), 6, Particle.SWEEP_ATTACK);
            playSound(cast, impact, SOUND_IMPACT, "entity.player.attack.strong", cues.hitVolume(), cues.hitPitch());
        });
        return SkillEffects.Execution.ACCEPTED_WITH_SOUND;
    }

    private static Vec groundImpact(SkillEffects.Cast cast, Vec direction, SmashProgram.Ground parameters) {
        Vec start = cast.feet().add(0, parameters.originHeight(), 0);
        var wall = SkillTargeting.blockHit(cast.instance(), start, direction.mul(parameters.forwardRange()));
        double clear = wall == null ? parameters.forwardRange() : wall.clearDistance();
        for (double distance = clear; distance > 0; distance -= parameters.backstep()) {
            var ground = SkillTargeting.blockHit(cast.instance(), start.add(direction.mul(distance)),
                    new Vec(0, -parameters.probeDepth(), 0));
            if (ground != null) return ground.position().add(0, parameters.contactLift(), 0);
        }
        var ground = SkillTargeting.blockHit(cast.instance(), start, new Vec(0, -parameters.fallbackDepth(), 0));
        return ground == null ? null : ground.position().add(0, parameters.contactLift(), 0);
    }

    private static void sendLineFallback(Instance instance, Vec start, Vec end, double spacing, Particle particle,
                                         Set<Player> alreadyShown) {
        int steps = Math.max(1, (int) Math.ceil(start.distance(end) / spacing));
        for (int i = 1; i <= steps; i++) {
            sendJavaFallbackParticle(instance, start.lerp(end, i / (double) steps), particle, alreadyShown);
        }
    }

    private static void sendRingFallback(Instance instance, Vec center, double radius, int points, Particle particle,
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

    /** 3D 振り下ろし対応 Java 閲覧者向け: 振り軌道の琥珀ダストと打撃火花で重量感を補助する。 */
    private static void renderSwingJavaAccent(Instance instance, Vec start, Vec end, Set<Player> viewers) {
        if (viewers.isEmpty()) return;
        for (int i = 1; i <= 4; i++) {
            Vec point = start.lerp(end, i / 4.0);
            sendParticleTo(instance, point, ASSIST_AMBER, viewers);
            if (i % 2 == 0) sendParticleTo(instance, point, Particle.CRIT, viewers);
        }
    }

    /** 3D 衝撃波対応 Java 閲覧者向け: 着弾火花・砂煙・外周リングで当たり判定と質感を補助する。 */
    private static void renderImpactJavaAccent(Instance instance, Vec impact, double radius, Set<Player> viewers) {
        if (viewers.isEmpty()) return;
        sendCloudTo(instance, impact.add(0, 0.25, 0), Particle.CRIT, new Vec(0.45, 0.20, 0.45), 0.12f, 8, viewers);
        sendCloudTo(instance, impact.add(0, 0.15, 0), Particle.POOF, new Vec(0.35, 0.12, 0.35), 0.04f, 4, viewers);
        for (int i = 0; i < 8; i++) {
            double angle = 2 * Math.PI * i / 8.0;
            Vec rim = impact.add(radius * Math.cos(angle), 0.12, radius * Math.sin(angle));
            sendParticleTo(instance, rim, i % 2 == 0 ? ASSIST_AMBER : Particle.CLOUD, viewers);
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
