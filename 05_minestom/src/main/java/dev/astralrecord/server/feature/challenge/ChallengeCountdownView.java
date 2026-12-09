package dev.astralrecord.server.feature.challenge;

import java.time.Duration;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import net.minestom.server.entity.Player;

/** 挑戦の既存の秒時計から、プレイヤー本人にだけ色付きタイトルと短音を送る。 */
public final class ChallengeCountdownView {
    public enum Style { FALLBACK, JAVA, BEDROCK }

    private ChallengeCountdownView() {}

    public static void show(Player player, String name, boolean boss, int seconds, Style style) {
        if (seconds < 0 || seconds > 10) return;
        player.showTitle(title(name, boss, seconds, style));
        playSound(player, seconds, style != Style.FALLBACK);
    }

    /** 秒ごとの短音だけを鳴らす。挑戦開始パネルを表示する場合も同じ音を使う。 */
    public static void playSound(Player player, int seconds, boolean themed) {
        if (seconds < 0 || seconds > 10) return;
        var sound = Sound.sound(soundKey(seconds, themed), Sound.Source.PLAYER,
                themed || seconds > 0 ? .8f : .9f, themed || seconds == 0 ? 1f : 1.2f);
        var pos = player.getPosition();
        player.playSound(sound, pos.x(), pos.y(), pos.z());
    }

    public static Title title(String name, boolean boss, int seconds, boolean themed) {
        return title(name, boss, seconds, themed ? Style.JAVA : Style.FALLBACK);
    }

    public static Title title(String name, boolean boss, int seconds, Style style) {
        String normalized = name.replaceAll("(?i)[&§]x(?:[&§][0-9a-f]){6}|[&§][0-9a-fk-or]", "")
                .replaceAll("[\\p{Cc}\\p{Cf}]", "").strip();
        var color = TextColor.color(boss ? 0xF3C970 : 0x71E1DA);
        int size = normalized.codePointCount(0, normalized.length());
        if (size > 20) normalized = normalized.substring(0, normalized.offsetByCodePoints(0, 19)) + "…";
        var times = Title.Times.times(Duration.ZERO, Duration.ofMillis(seconds == 0 ? 1300 : 850),
                Duration.ofMillis(150));
        Component title = switch (style) {
            case JAVA -> Component.text(Character.toString(0xE900 + (boss ? 0 : 16) + seconds) + "\uE9FF")
                    .font(Key.key("astralrecord:challenge_countdown"));
            case BEDROCK -> Component.text("arcd1:" + (boss ? "b" : "d") + ":" + seconds);
            case FALLBACK -> Component.text(seconds == 0 ? "挑戦開始！" : Integer.toString(seconds), color);
        };
        return Title.title(title, Component.text(normalized, color), times);
    }
    public static Key soundKey(int seconds, boolean themed) {
        if (!themed) return Key.key(seconds == 0 ? "minecraft:ui.toast.challenge_complete" : "minecraft:block.note_block.hat");
        String cue = switch (seconds) {
            case 0 -> "start";
            case 1 -> "one";
            case 2 -> "two";
            case 3 -> "three";
            default -> "tick";
        };
        return Key.key("astralrecord:challenge.countdown." + cue);
    }
}
