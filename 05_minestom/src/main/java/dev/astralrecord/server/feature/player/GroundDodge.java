package dev.astralrecord.server.feature.player;

import dev.astralrecord.server.feature.skill.SkillCasting;
import dev.astralrecord.server.feature.skill.effect.legacy.RangedMigrationEffects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.sound.SoundEvent;
import dev.astralrecord.server.feature.skill.HunterSpellStepBinding;
import dev.astralrecord.server.feature.skill.SkillFootwork;

/** 受付済みの地上ドッジを実行する。入力・武器・地上条件は呼び出し元が確認する。 */
public final class GroundDodge {
    private GroundDodge() {}

    public static void execute(Player player, SkillFootwork movement, SkillCasting casting, Vec start, long now,
                        Runnable onSuccess) {
        execute(player, start, () -> movement.spend(now, casting, 15d)
                ? HunterSpellStepBinding.Dodge.STANDARD : HunterSpellStepBinding.Dodge.DENIED, onSuccess);
    }

    public static void execute(Player player, Vec start, Supplier<HunterSpellStepBinding.Dodge> spend,
                        Runnable onSuccess) {
        var result = spend.get();
        if (result == HunterSpellStepBinding.Dodge.DENIED) {
            denied(player);
            return;
        }
        if (result == HunterSpellStepBinding.Dodge.FREE) RangedMigrationEffects.showSpellStepConsumed(player);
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
