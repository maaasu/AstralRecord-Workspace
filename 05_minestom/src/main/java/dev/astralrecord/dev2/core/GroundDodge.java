package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.effect.RangedMigrationEffects;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.sound.SoundEvent;

/** 受付済みの地上ドッジを実行する。入力・武器・地上条件は呼び出し元が確認する。 */
final class GroundDodge {
    private static final int SOUND_RANGE = 16;

    private GroundDodge() {}

    static void execute(Player player, SkillFootwork movement, SkillCasting casting, Vec start, long now,
                        Runnable onSuccess) {
        boolean free = RangedMigrationEffects.hasSpellStep(player);
        if (!movement.spend(now, casting, free ? 0d : 15d)) {
            denied(player);
            return;
        }
        if (free) RangedMigrationEffects.consumeSpellStep(player);
        Vec direction = player.getPosition().asVec().sub(start).withY(0);
        if (direction.lengthSquared() < 1.0e-4) direction = player.getPosition().withPitch(0).direction().neg();
        player.setVelocity(direction.normalize().withY(0.15).mul(20d));
        onSuccess.run();
        playSuccess(player);
    }

    private static void playSuccess(Player player) {
        var instance = player.getInstance();
        if (instance == null) return;
        var origin = player.getPosition();
        var packet = new SoundEffectPacket(SoundEvent.ENTITY_PLAYER_ATTACK_SWEEP, Sound.Source.PLAYER,
                origin, .8f, 1.6f, ThreadLocalRandom.current().nextLong());
        instance.getEntityTracker().nearbyEntities(origin, SOUND_RANGE, EntityTracker.Target.PLAYERS, listener -> {
            if (listener.isOnline() && listener.getInstance() == instance
                    && listener.getPosition().distanceSquared(origin) < SOUND_RANGE * SOUND_RANGE)
                listener.sendPacket(packet);
        });
    }

    private static void denied(Player player) {
        player.sendPacket(new SoundEffectPacket(SoundEvent.BLOCK_NOTE_BLOCK_BASS, Sound.Source.PLAYER,
                player.getPosition(), .4f, .7f, ThreadLocalRandom.current().nextLong()));
    }
}
