package dev.astralrecord.server.feature.player;

import dev.astralrecord.server.feature.combat.effect.BedrockParticles;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.sound.SoundEvent;
import dev.astralrecord.server.feature.player.hud.HudPlayer;
import dev.astralrecord.server.feature.player.setting.PlayerSettingPresentation;

/** ドッジの近傍音・粒子を同じ走査で送り、統合版は従来の代替ダストを使う。 */
public final class DodgeEffects {
    private static final int SOUND_RANGE = 16;
    private static final int PARTICLE_RANGE = 64;
    private static final int BEDROCK_LIMIT = 4;
    private static final Vec FEET_SPREAD = new Vec(.2, .05, .2);
    private static final Cue GROUND = new Cue(SoundEvent.ENTITY_PLAYER_ATTACK_SWEEP, .8f, 1.6f,
            Particle.CLOUD, .2, FEET_SPREAD, 0, 6);
    private static final Cue NEGATED = new Cue(SoundEvent.ITEM_SHIELD_BLOCK, .85f, 1.35f,
            Particle.CLOUD, .2, FEET_SPREAD, 0, 6);
    private static final Cue RECOVERY = new Cue(SoundEvent.ENTITY_EXPERIENCE_ORB_PICKUP, .75f, 1.15f,
            Particle.END_ROD, 1d, new Vec(.16, .22, .16), .01f, 8);

    private DodgeEffects() {}

    public static void ground(Player player) {
        send(player, GROUND, null);
    }

    public static void negated(Player player, boolean recovery) {
        send(player, NEGATED, recovery ? RECOVERY : null);
    }

    private static void send(Player player, Cue main, Cue additional) {
        var instance = player.getInstance();
        if (instance == null) return;
        var origin = player.getPosition();
        var cue = packets(origin, main);
        var extra = additional == null ? null : packets(origin, additional);
        instance.getEntityTracker().nearbyEntities(origin, PARTICLE_RANGE + 1, EntityTracker.Target.PLAYERS, listener -> {
            if (!listener.isOnline() || listener.getInstance() != instance) return;
            boolean audible = listener.getPosition().distanceSquared(origin) < SOUND_RANGE * SOUND_RANGE;
            boolean bedrock = BedrockInventoryBridge.isBedrock(listener);
            cue.send(listener, audible, bedrock);
            if (extra != null) extra.send(listener, audible, bedrock);
        });
    }

    private static Packets packets(Pos origin, Cue cue) {
        var sound = new SoundEffectPacket(cue.event, Sound.Source.PLAYER, origin,
                cue.volume, cue.pitch, ThreadLocalRandom.current().nextLong());
        var point = origin.add(0, cue.height, 0);
        var java = new ParticlePacket(cue.particle, point, cue.spread, cue.speed, cue.count);
        var bedrock = new ParticlePacket(BedrockParticles.dustFor(cue.particle), point, cue.spread, 0, cue.count);
        return new Packets(sound, java, bedrock, point);
    }

    private record Cue(SoundEvent event, float volume, float pitch, Particle particle, double height,
                       Vec spread, float speed, int count) {}

    private record Packets(SoundEffectPacket sound, ParticlePacket java, ParticlePacket bedrock, Pos point) {
        public void send(Player player, boolean audible, boolean isBedrock) {
            if (audible) player.sendPacket(sound);
            if (player.getPosition().distanceSquared(point) > PARTICLE_RANGE * PARTICLE_RANGE) return;
            if (!isBedrock) player.sendPacket(java);
            else if (player instanceof HudPlayer hud) hud.sendCappedParticles(bedrock, BEDROCK_LIMIT);
            else player.sendPacket(PlayerSettingPresentation.particleCap(bedrock, BEDROCK_LIMIT));
        }
    }
}
