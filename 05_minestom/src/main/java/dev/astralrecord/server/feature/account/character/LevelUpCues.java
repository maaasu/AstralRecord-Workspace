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

    /** 昇格演出のタイトル・粒子・バニラ音源を再生する（features は互換維持用で現在は未使用）。 */
    public static void play(Player player, int level, boolean rebirth, int classLevel, ServerResourcePack.Features features) {
        if (!player.isOnline() || (level <= 0 && classLevel <= 0)) return;
        // カスタム合成音は使わず、両版で一貫した Minecraft バニラ音の組み合わせを鳴らす。
        var cue = cue(level, rebirth, classLevel, false);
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

    /** 昇格種別ごとのタイトルとバニラ音源シーケンスを組み立てる（packReady は互換維持用で現在は未使用）。 */
    public static Cue cue(int level, boolean rebirth, int classLevel, boolean packReady) {
        Component heading;
        List<Note> notes;
        long stay;
        if (level > 0 && !rebirth) {
            heading = Component.text("レベルアップ", NamedTextColor.GOLD);
            // 本家の昇格音に D 基音の五度・オクターブの鐘と控えめなアメジストを重ねて GUI 成功音と区別する。
            notes = List.of(
                    vanilla(0, "entity.player.levelup", .58f, 1f),
                    note(0, "bell", .32f, .794f),
                    note(4, "bell", .36f, 1.189f),
                    vanilla(8, "block.amethyst_block.chime", .30f, 1.20f),
                    note(10, "bell", .40f, 1.587f));
            stay = 1150;
        } else if (level > 0) {
            heading = Component.text("転生中のレベルアップ", NamedTextColor.AQUA);
            // アメジストとビーコンの静かな共鳴から高めの昇格音へ繋げて転生の特別感を出す。
            notes = List.of(
                    vanilla(0, "block.amethyst_block.chime", .42f, .95f),
                    vanilla(0, "block.beacon.activate", .30f, 1.35f),
                    note(4, "chime", .36f, 1f),
                    note(8, "chime", .38f, 1.26f),
                    vanilla(12, "entity.player.levelup", .44f, 1.18f),
                    note(12, "flute", .26f, 1f));
            stay = 1100;
        } else {
            heading = Component.text("クラスレベルアップ", NamedTextColor.LIGHT_PURPLE);
            // 経験値取得とハープの短い上昇フレーズで、プレイヤー昇格より軽快に聞かせる。
            notes = List.of(
                    vanilla(0, "entity.experience_orb.pickup", .45f, .90f),
                    vanilla(3, "entity.experience_orb.pickup", .48f, 1.18f),
                    note(6, "harp", .42f, .94f),
                    note(10, "harp", .46f, 1.26f),
                    vanilla(10, "block.amethyst_block.chime", .34f, 1.40f));
            stay = 950;
        }
        var player = level > 0 ? Component.text("Lv." + level, NamedTextColor.WHITE) : Component.empty();
        var clazz = classLevel > 0 ? Component.text("クラス Lv." + classLevel, NamedTextColor.WHITE) : Component.empty();
        var subtitle = level > 0 && classLevel > 0
                ? player.append(Component.text(" ／ ", NamedTextColor.DARK_GRAY)).append(clazz)
                : level > 0 ? player : clazz;
        return new Cue(Title.title(heading.decorate(TextDecoration.BOLD), subtitle,
                Title.Times.times(Duration.ZERO, Duration.ofMillis(stay), Duration.ofMillis(250))),
                notes);
    }

    private static Note note(int tick, String instrument, float volume, float pitch) {
        return vanilla(tick, "block.note_block." + instrument, volume, pitch);
    }

    private static Note vanilla(int tick, String name, float volume, float pitch) {
        return new Note(tick, sound("minecraft:" + name, volume, pitch));
    }

    private static Sound sound(String name, float volume, float pitch) {
        return Sound.sound(Key.key(name), Sound.Source.PLAYER, volume, pitch);
    }
}
