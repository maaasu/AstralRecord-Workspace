package dev.astralrecord.server.feature.account.character;

import dev.astralrecord.server.shared.hud.TitleYield;
import java.time.Duration;
import java.util.List;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import net.minestom.server.entity.Player;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.core.ServerResourcePack;

/** 到達レベルの告知と種類ごとのファンファーレ。複数のレベル上昇は一回にまとめる。 */
public final class LevelUpCues {
    public record Note(int tick, Sound sound) {}
    public record Cue(Title title, List<Note> notes) {}


    private LevelUpCues() {}

    public static void play(Player player, int level, boolean rebirth, int classLevel, ServerResourcePack.Features features) {
        if (!player.isOnline() || (level <= 0 && classLevel <= 0)) return;
        var cue = cue(level, rebirth, classLevel, ServerResourcePack.levelUpSoundsApplied(player, features));
        var position = player.getPosition();
        var world = player.getInstance();
        if (world == null) return;
        for (var note : cue.notes()) {
            if (note.tick() == 0) player.playSound(note.sound(), Sound.Emitter.self());
            else player.scheduler().scheduleTask(() -> {
                if (LevelUpParticles.stillNearby(player, world, position))
                    player.playSound(note.sound(), Sound.Emitter.self());
            }, TaskSchedule.tick(note.tick()), TaskSchedule.stop());
        }
        TitleYield.before(player, cue.title().times());
        player.showTitle(cue.title());
        LevelUpParticles.play(player, level, rebirth);
    }

    public static Cue cue(int level, boolean rebirth, int classLevel, boolean packReady) {
        Component heading;
        String cue;
        List<Note> fallback;
        long stay;
        if (level > 0 && !rebirth) {
            heading = Component.text("レベルアップ", NamedTextColor.GOLD);
            cue = "player";
            fallback = List.of(note(0, "bass", .65f, .79f), note(0, "bell", .55f, .79f),
                    note(4, "bell", .62f, 1f), note(8, "bell", .67f, 1.19f),
                    note(14, "bass", .54f, 1.19f), note(14, "bell", .74f, 1.59f));
            stay = 1150;
        } else if (level > 0) {
            heading = Component.text("転生中のレベルアップ", NamedTextColor.AQUA);
            cue = "reincarnation";
            fallback = List.of(note(0, "chime", .52f, .67f), note(3, "chime", .54f, 1f),
                    note(6, "chime", .56f, 1.26f), note(10, "chime", .60f, 1.50f),
                    note(15, "flute", .38f, 1f), note(15, "chime", .64f, 2f));
            stay = 1100;
        } else {
            heading = Component.text("クラスレベルアップ", NamedTextColor.LIGHT_PURPLE);
            cue = "class";
            fallback = List.of(note(0, "bit", .46f, .75f), note(2, "bit", .45f, .75f),
                    note(6, "bit", .49f, .94f), note(9, "bit", .53f, 1.12f),
                    note(13, "harp", .65f, .94f), note(13, "bit", .57f, 1.50f));
            stay = 950;
        }
        var player = level > 0 ? Component.text("Lv." + level, NamedTextColor.WHITE) : Component.empty();
        var clazz = classLevel > 0 ? Component.text("クラス Lv." + classLevel, NamedTextColor.WHITE) : Component.empty();
        var subtitle = level > 0 && classLevel > 0
                ? player.append(Component.text(" ／ ", NamedTextColor.DARK_GRAY)).append(clazz)
                : level > 0 ? player : clazz;
        return new Cue(Title.title(heading.decorate(TextDecoration.BOLD), subtitle,
                Title.Times.times(Duration.ZERO, Duration.ofMillis(stay), Duration.ofMillis(250))),
                packReady ? List.of(new Note(0, sound("astralrecord:level_up." + cue, .85f, 1f))) : fallback);
    }

    private static Note note(int tick, String instrument, float volume, float pitch) {
        return new Note(tick, sound("minecraft:block.note_block." + instrument, volume, pitch));
    }

    private static Sound sound(String name, float volume, float pitch) {
        return Sound.sound(Key.key(name), Sound.Source.PLAYER, volume, pitch);
    }
}
