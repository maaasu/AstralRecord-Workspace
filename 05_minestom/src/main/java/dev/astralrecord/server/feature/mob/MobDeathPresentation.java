package dev.astralrecord.server.feature.mob;

import dev.astralrecord.server.feature.combat.effect.CueAudience;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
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
public final class MobDeathPresentation {
    static final byte NATIVE_DEATH_STATUS = 3;
    private static final int PARTICLE_RADIUS = 64;
    private static final int SOUND_RADIUS = 16;

    private MobDeathPresentation() {}

    /** 一斉討伐では全個体に粒子を残し、音は各閲覧者につき 3 tick 相当で一回にまとめる。 */
    public static void playGroup(Instance instance, Pos origin, boolean elite, boolean boss,
                                 Map<UUID, Long> lastSound) {
        Pos at = origin.add(0, boss ? 1.3 : .8, 0);
        Vec spread = boss ? new Vec(.95, .9, .95) : new Vec(.35, .3, .35);
        var poof = new ParticlePacket(Particle.POOF, at, spread, .025f, boss ? 32 : elite ? 12 : 6);
        var fleck = new ParticlePacket(boss ? Particle.END_ROD : elite ? Particle.ENCHANTED_HIT : Particle.CRIT,
                at, spread, .09f, boss ? 42 : elite ? 16 : 4);
        var viewers = CueAudience.viewers(instance, at, 40, CueAudience.javaParticleRange(0, poof, fleck));
        CueAudience.send(viewers, poof);
        CueAudience.send(viewers, fleck);
        long now = System.nanoTime();
        var listeners = CueAudience.viewers(instance, origin, SOUND_RADIUS, SOUND_RADIUS, player -> {
            Long previous = lastSound.get(player.getUuid());
            if (!boss && !elite && previous != null && now - previous < TimeUnit.MILLISECONDS.toNanos(150)) return false;
            lastSound.put(player.getUuid(), now);
            return true;
        });
        var event = boss ? SoundEvent.ENTITY_GENERIC_EXPLODE
                : elite ? SoundEvent.BLOCK_AMETHYST_BLOCK_CHIME : SoundEvent.ENTITY_ARROW_HIT_PLAYER;
        CueAudience.send(listeners, new SoundEffectPacket(event, Sound.Source.HOSTILE, origin,
                boss ? .6f : elite ? .55f : .32f, boss ? .85f : elite ? 1.2f : 1.7f,
                ThreadLocalRandom.current().nextLong()));
    }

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
