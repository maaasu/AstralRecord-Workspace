package dev.astralrecord.server.feature.mob;

import dev.astralrecord.server.feature.combat.effect.CueAudience;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.sound.SoundEvent;

/** The field mob defeat cue from Paper, sent independently of the native death animation. */
final class MobDeathPresentation {
    static final byte NATIVE_DEATH_STATUS = 3;
    private static final int PARTICLE_RADIUS = 64;
    private static final int SOUND_RADIUS = 16;

    private MobDeathPresentation() {}

    static void play(Instance instance, Pos origin) {
        if (instance == null) return;

        var poofAt = origin.add(0, .8, 0);
        var critAt = origin.add(0, .9, 0);
        var poof = new ParticlePacket(Particle.POOF, poofAt, new Vec(.45, .35, .45), .02f, 28);
        var crit = new ParticlePacket(Particle.CRIT, critAt, new Vec(.35, .3, .35), .1f, 18);
        var sound = new SoundEffectPacket(SoundEvent.ENTITY_ARROW_HIT_PLAYER, Sound.Source.PLAYER,
                origin, .8f, 1.65f, ThreadLocalRandom.current().nextLong());

        CueAudience.send(CueAudience.viewers(instance, poofAt, PARTICLE_RADIUS,
                CueAudience.javaParticleRange(0, poof)), poof);
        CueAudience.send(CueAudience.viewers(instance, critAt, PARTICLE_RADIUS,
                CueAudience.javaParticleRange(0, crit)), crit);
        CueAudience.send(CueAudience.viewers(instance, origin, SOUND_RADIUS, SOUND_RADIUS), sound);
    }
}
