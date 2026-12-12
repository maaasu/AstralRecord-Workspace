package dev.astralrecord.server.feature.skill.effect.compiled;

import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillTargeting;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.feature.skill.scripting.program.LightningBoltProgram;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.Set;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack.MAGIC;
import static dev.astralrecord.server.feature.skill.effect.SkillDamage.Element.LIGHTNING;

/** 飛翔・命中・可視性・対象順序は既存のゲームエンジンへ委譲する。 */
public final class CompiledLightningBoltEffect {
    private static final double VIEW_DISTANCE_SQUARED = 32 * 32;
    private static final Key SOUND_CAST = Key.key("astralrecord", "skill.adventurer_lightning_bolt.cast");
    private static final Key SOUND_IMPACT = Key.key("astralrecord", "skill.adventurer_lightning_bolt.impact");
    private static final Key SOUND_CHAIN = Key.key("astralrecord", "skill.adventurer_lightning_bolt.chain");

    private CompiledLightningBoltEffect() {}

    public static SkillEffects.Execution execute(SkillEffects.Cast cast, LightningBoltProgram program) {
        if (!cast.present()) return SkillEffects.Execution.FAILED;
        var tuning = program.resolve(cast.params());
        var cues = program.cues();
        var visual = cast.resources().launchLightningBolt(cast.player(), cast.eye(), cast.forward());
        var shot = new SkillEffects.Projectile(tuning.range(), tuning.projectileSpeed(), tuning.projectileHitRadius(),
                Particle.ELECTRIC_SPARK, Particle.ELECTRIC_SPARK);
        SkillEffects.projectile(cast, cast.eye(), cast.forward(), shot, 1,
                (primary, impact) -> {
                    cast.hit(primary, MAGIC, LIGHTNING, tuning.damageRatio());
                    cast.resources().showLightningBoltImpact(cast.player(), impact);
                    playSound(cast, impact, SOUND_IMPACT, "entity.lightning_bolt.impact", cues.primaryVolume(), cues.primaryPitch());
                    cast.targeting().radius(cast.instance(), impact, tuning.chainRadius(), Integer.MAX_VALUE).stream()
                            .filter(target -> target != primary && Boolean.TRUE.equals(target.getTag(SkillEffects.SHOCKED)))
                            .limit(tuning.maxChainTargets()).forEach(target -> {
                                var center = SkillTargeting.center(target);
                                Set<Player> chainViewers = cast.resources().showLightningBoltChain(cast.player(), impact, center);
                                sendJavaFallbackLine(cast.instance(), impact, center, cues.lineSpacing(), Particle.ELECTRIC_SPARK, chainViewers);
                                // 統合版共通仕様: 連鎖軌道2点の最小限パーティクル
                                sendBedrockParticle(cast.instance(), impact.lerp(center, 0.5), Particle.ELECTRIC_SPARK);
                                sendBedrockParticle(cast.instance(), center, Particle.ELECTRIC_SPARK);
                                cast.hit(target, MAGIC, LIGHTNING, tuning.chainDamageRatio());
                                playSound(cast, center, SOUND_CHAIN, "entity.lightning_bolt.impact", cues.chainVolume(), cues.chainPitch());
                            });
                },
                (impact, inside) -> {
                    Set<Player> impactViewers = cast.resources().showLightningBoltImpact(cast.player(), impact);
                    SkillVisuals.point(cast.instance(), impact, Particle.ELECTRIC_SPARK, impactViewers);
                    playSound(cast, impact, SOUND_IMPACT, "entity.lightning_bolt.impact", cues.primaryVolume() * 0.7f, cues.primaryPitch());
                },
                visual::move, visual::close, visual.viewers());
        playSound(cast, cast.eye(), SOUND_CAST, "entity.lightning_bolt.thunder", 0.7f, 1.55f);
        return SkillEffects.Execution.ACCEPTED_WITH_SOUND;
    }

    private static void sendJavaFallbackLine(Instance instance, Vec start, Vec end, double spacing, Particle particle,
                                             Set<Player> alreadyShown) {
        int steps = Math.max(1, (int) Math.ceil(start.distance(end) / spacing));
        for (int i = 1; i <= steps; i++) {
            var point = start.lerp(end, i / (double) steps);
            var packet = new ParticlePacket(particle, point, Vec.ZERO, 0f, 1);
            for (Player viewer : instance.getPlayers()) {
                if (!BedrockInventoryBridge.isBedrock(viewer) && !alreadyShown.contains(viewer)
                        && viewer.getPosition().distanceSquared(point) <= VIEW_DISTANCE_SQUARED) {
                    viewer.sendPacket(packet);
                }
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
