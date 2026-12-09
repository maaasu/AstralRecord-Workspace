package dev.astralrecord.server.feature.combat.effect;

import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.particle.Particle;

/** Paper と同じ色・サイズの統合版用ダストを選ぶ。 */
public final class BedrockParticles {
    private static final Particle.Dust BEDROCK_WARNING = dust(255, 155, 45, 1.0f);
    private static final Particle.Dust BEDROCK_SAFE = dust(70, 235, 120, 1.0f);
    private static final Particle.Dust BEDROCK_IMPACT = dust(255, 80, 65, 1.0f);
    private static final Particle.Dust BEDROCK_NEUTRAL = dust(210, 235, 255, 0.8f);

    private BedrockParticles() {}

    public static Particle.Dust dustFor(Particle particle) {
        if (particle instanceof Particle.Dust dust) return dust.withScale(Math.min(1.0f, dust.scale()));
        if (particle instanceof Particle.DustColorTransition dust) {
            return Particle.DUST.withProperties(dust.color(), Math.min(1.0f, dust.scale()));
        }
        if (particle == Particle.ANGRY_VILLAGER) return BEDROCK_WARNING;
        if (particle == Particle.HAPPY_VILLAGER || particle == Particle.HEART) return BEDROCK_SAFE;
        if (particle == Particle.EXPLOSION || particle == Particle.EXPLOSION_EMITTER
                || particle instanceof Particle.Flash) return BEDROCK_IMPACT;
        return BEDROCK_NEUTRAL;
    }

    private static Particle.Dust dust(int red, int green, int blue, float scale) {
        return Particle.DUST.withProperties(TextColor.color(red, green, blue), scale);
    }
}
