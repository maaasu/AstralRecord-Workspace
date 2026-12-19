package dev.astralrecord.server.feature.player;

import dev.astralrecord.server.feature.skill.SkillCasting;
import dev.astralrecord.server.feature.skill.SkillFootwork;
import dev.astralrecord.server.feature.skill.effect.ScriptEntityTags;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.sound.SoundEvent;

/** 受付済みの地上ドッジを実行する。入力・武器・地上条件は呼び出し元が確認する。 */
public final class GroundDodge {
    private static final String FREE_DODGE_TAG = "spell_step_free_dodge";

    private GroundDodge() {}

    public static void execute(Player player, SkillFootwork movement, SkillCasting casting, Vec start, long now,
                        Runnable onSuccess) {
        boolean freeDodge = ScriptEntityTags.snapshot(player).getOrDefault(FREE_DODGE_TAG, 0.0d) > 0.0d;
        double energyCost = freeDodge ? 0d : 15d;
        execute(player, start, () -> {
            if (!movement.spend(now, casting, energyCost)) return false;
            if (freeDodge) {
                ScriptEntityTags.clear(player, FREE_DODGE_TAG);
                player.sendPacket(new SoundEffectPacket(SoundEvent.BLOCK_BEACON_POWER_SELECT, Sound.Source.PLAYER,
                        player.getPosition(), 0.8f, 1.3f, ThreadLocalRandom.current().nextLong()));
            }
            return true;
        }, onSuccess);
    }

    public static void execute(Player player, Vec start, BooleanSupplier spend, Runnable onSuccess) {
        if (!spend.getAsBoolean()) {
            denied(player);
            return;
        }
        Vec direction = player.getPosition().asVec().sub(start).withY(0);
        if (direction.lengthSquared() < 1.0e-4) direction = player.getPosition().withPitch(0).direction().neg();
        player.setVelocity(direction.normalize().withY(0.15).mul(20d));
        onSuccess.run();
        DodgeEffects.ground(player);
    }

    private static void denied(Player player) {
        player.sendPacket(new SoundEffectPacket(SoundEvent.BLOCK_NOTE_BLOCK_BASS, Sound.Source.PLAYER,
                player.getPosition(), .4f, .7f, ThreadLocalRandom.current().nextLong()));
    }
}
