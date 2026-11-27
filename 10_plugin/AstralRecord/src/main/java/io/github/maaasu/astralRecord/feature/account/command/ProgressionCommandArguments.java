package io.github.maaasu.astralRecord.feature.account.command;

import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset;
import org.jetbrains.annotations.Nullable;

import java.util.regex.Pattern;

/** 進行プリセット ID と、順不同の適用先・レベルを解釈します。 */
record ProgressionCommandArguments(String presetId, @Nullable String playerName, @Nullable Integer level) {
    private static final Pattern LEVEL_ARGUMENT = Pattern.compile("[0-9]{1,2}");

    static @Nullable ProgressionCommandArguments parse(String[] args) {
        if (args.length < 1 || args.length > 3 || args[0].isBlank()) return null;
        String playerName = null;
        Integer level = null;
        for (int index = 1; index < args.length; index++) {
            String argument = args[index];
            if (isLevelArgument(argument)) {
                int value = Integer.parseInt(argument);
                if (level != null || value < ProgressionPreset.MIN_LEVEL || value > ProgressionPreset.MAX_LEVEL) {
                    return null;
                }
                level = value;
            } else {
                if (playerName != null || argument.isBlank()) return null;
                playerName = argument;
            }
        }
        return new ProgressionCommandArguments(args[0], playerName, level);
    }

    static boolean isLevelArgument(String argument) {
        return LEVEL_ARGUMENT.matcher(argument).matches();
    }
}
