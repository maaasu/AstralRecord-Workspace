package dev.astralrecord.server.feature.account.character;

import dev.astralrecord.server.shared.hud.TitleYield;
import java.time.Duration;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import net.minestom.server.entity.Player;
import dev.astralrecord.server.core.ServerResourcePack;

/** 旧版の到達レベルの告知と主効果音。複数のレベル上昇は一回にまとめる。 */
public final class LevelUpCues {
    public record Cue(Title title, Sound sound) {}

    private LevelUpCues() {}

    public static void play(Player player, int level, boolean rebirth, int classLevel, ServerResourcePack.Features features) {
        if (!player.isOnline() || (level <= 0 && classLevel <= 0)) return;
        var cue = cue(level, rebirth, classLevel, ServerResourcePack.levelUpSoundsApplied(player, features));
        var position = player.getPosition();
        player.playSound(cue.sound(), position.x(), position.y(), position.z());
        TitleYield.before(player, cue.title().times());
        player.showTitle(cue.title());
        LevelUpParticles.play(player, level, rebirth);
    }

    public static Cue cue(int level, boolean rebirth, int classLevel, boolean packReady) {
        Component heading;
        String cue;
        Sound fallback;
        long stay;
        if (level > 0 && !rebirth) {
            heading = Component.text("レベルアップ", NamedTextColor.GOLD);
            cue = "player";
            fallback = sound("minecraft:entity.generic.explode", .55f, .65f);
            stay = 900;
        } else if (level > 0) {
            heading = Component.text("転生中のレベルアップ", NamedTextColor.AQUA);
            cue = "reincarnation";
            fallback = sound("minecraft:block.amethyst_block.chime", .52f, 1.4f);
            stay = 650;
        } else {
            heading = Component.text("クラスレベルアップ", NamedTextColor.LIGHT_PURPLE);
            cue = "class";
            fallback = sound("minecraft:block.note_block.chime", .55f, 1.25f);
            stay = 650;
        }
        var player = level > 0 ? Component.text("Lv." + level, NamedTextColor.WHITE) : Component.empty();
        var clazz = classLevel > 0 ? Component.text("クラス Lv." + classLevel, NamedTextColor.WHITE) : Component.empty();
        var subtitle = level > 0 && classLevel > 0
                ? player.append(Component.text(" ／ ", NamedTextColor.DARK_GRAY)).append(clazz)
                : level > 0 ? player : clazz;
        return new Cue(Title.title(heading.decorate(TextDecoration.BOLD), subtitle,
                Title.Times.times(Duration.ZERO, Duration.ofMillis(stay), Duration.ofMillis(250))),
                packReady ? sound("astralrecord:level_up." + cue, .85f, 1f) : fallback);
    }

    private static Sound sound(String name, float volume, float pitch) {
        return Sound.sound(Key.key(name), Sound.Source.PLAYER, volume, pitch);
    }
}
