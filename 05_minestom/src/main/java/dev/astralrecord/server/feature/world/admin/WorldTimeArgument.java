package dev.astralrecord.server.feature.world.admin;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** /world time のプリセット、時分表記、ティックを解釈する。 */
public final class WorldTimeArgument {
    static final int TICKS_PER_DAY = 24_000;
    private static final Pattern CLOCK = Pattern.compile("([0-9]{1,2}):([0-9]{2})");
    private static final Pattern TICKS = Pattern.compile("[0-9]+");
    private static final Map<String, Integer> PRESETS = Map.of(
            "day", 1000, "noon", 6000, "sunset", 12000,
            "night", 13000, "midnight", 18000, "sunrise", 23000);

    private WorldTimeArgument() {}

    public static List<String> completions() {
        return Stream.concat(PRESETS.keySet().stream().sorted(), Stream.of("00:00", "06:00", "12:00", "18:00"))
                .toList();
    }

    public static OptionalInt parse(String input) {
        Integer preset = PRESETS.get(input.toLowerCase(Locale.ROOT));
        if (preset != null) return OptionalInt.of(preset);

        var clock = CLOCK.matcher(input);
        if (clock.matches()) {
            int hour = Integer.parseInt(clock.group(1));
            int minute = Integer.parseInt(clock.group(2));
            if (hour >= 24 || minute >= 60) return OptionalInt.empty();
            // 6時を0とし、分を切り捨てる表示で指定した分に到達する最初のティックに丸める。
            return OptionalInt.of(Math.floorMod(hour - 6, 24) * 1000 + (minute * 1000 + 59) / 60);
        }

        if (!TICKS.matcher(input).matches()) return OptionalInt.empty();
        try {
            int ticks = Integer.parseInt(input);
            return ticks < TICKS_PER_DAY ? OptionalInt.of(ticks) : OptionalInt.empty();
        } catch (NumberFormatException invalid) {
            return OptionalInt.empty();
        }
    }
}
