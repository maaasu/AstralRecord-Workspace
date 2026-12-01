package io.github.maaasu.astralRecord.feature.world.command;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** {@code /world time} の時刻指定とタブ補完を管理します。 */
final class WorldTimeArgument {
    private static final int TICKS_PER_HOUR = 1000;
    private static final int HOURS_PER_DAY = 24;
    private static final int MINUTES_PER_HOUR = 60;
    private static final int SUNRISE_HOUR = 6;
    private static final int TICKS_PER_DAY = HOURS_PER_DAY * TICKS_PER_HOUR;
    private static final Pattern CLOCK = Pattern.compile("([0-9]{1,2}):([0-9]{2})");
    private static final Pattern TICKS = Pattern.compile("[0-9]+");
    private static final Map<String, Integer> PRESETS = Map.of(
            "day", 1000,
            "noon", 6000,
            "sunset", 12000,
            "night", 13000,
            "midnight", 18000,
            "sunrise", 23000
    );
    private static final List<String> COMPLETIONS = Stream.concat(
            PRESETS.keySet().stream().sorted(), Stream.of("00:00", "06:00", "12:00", "18:00")
    ).toList();

    private WorldTimeArgument() {
    }

    /**
     * プリセット名、24時間表記、またはティック数をワールド時刻に変換します。
     *
     * @param input 補完または入力された時刻引数
     * @return 0～23999 の時刻。未定義または範囲外の場合は空
     */
    static OptionalInt parse(String input) {
        Integer preset = PRESETS.get(input.toLowerCase(Locale.ROOT));
        if (preset != null) {
            return OptionalInt.of(preset);
        }

        var clock = CLOCK.matcher(input);
        if (clock.matches()) {
            int hour = Integer.parseInt(clock.group(1));
            int minute = Integer.parseInt(clock.group(2));
            if (hour >= HOURS_PER_DAY || minute >= MINUTES_PER_HOUR) {
                return OptionalInt.empty();
            }
            int hourSinceSunrise = Math.floorMod(hour - SUNRISE_HOUR, HOURS_PER_DAY);
            // HUD が分を切り捨てて表示するため、指定した分に到達する最初のティックへ丸める。
            int minuteTicks = (minute * TICKS_PER_HOUR + MINUTES_PER_HOUR - 1) / MINUTES_PER_HOUR;
            return OptionalInt.of(hourSinceSunrise * TICKS_PER_HOUR + minuteTicks);
        }

        if (!TICKS.matcher(input).matches()) {
            return OptionalInt.empty();
        }
        try {
            int ticks = Integer.parseInt(input);
            return ticks < TICKS_PER_DAY ? OptionalInt.of(ticks) : OptionalInt.empty();
        } catch (NumberFormatException ignored) {
            return OptionalInt.empty();
        }
    }

    /**
     * 実行時と同じプリセット名と代表的な時分を返します。
     *
     * @return 入力可能な時刻の補完候補
     */
    static List<String> completions() {
        return COMPLETIONS;
    }
}
