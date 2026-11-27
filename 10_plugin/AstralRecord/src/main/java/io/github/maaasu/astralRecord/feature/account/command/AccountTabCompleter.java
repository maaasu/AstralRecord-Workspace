package io.github.maaasu.astralRecord.feature.account.command;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.infrastructure.command.AstTabCompleter;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/**
 * /account 配下のサブコマンド補完を提供します。
 */
public class AccountTabCompleter extends AstTabCompleter {
    private final AccountModeTabCompleter modeTabCompleter = new AccountModeTabCompleter();
    private final AccountDeleteTabCompleter deleteTabCompleter = new AccountDeleteTabCompleter();
    private final AccountSwitchTabCompleter switchTabCompleter = new AccountSwitchTabCompleter();
    private final AccountManagementTabCompleter managementTabCompleter = new AccountManagementTabCompleter();

    /**
     * /account の入力位置に応じて補完候補を返します。
     *
     * @param sender コマンド送信者
     * @param args コマンド引数
     * @return 補完候補
     */
    @Override
    protected List<String> getCompletions(@NotNull CommandSender sender, @NotNull String[] args) {
        if (!hasAdminPermission(sender)) {
            return List.of();
        }
        AstralRecord plugin = AstralRecord.getInstance();
        boolean progressionAvailable = sender instanceof Player && plugin != null && plugin.isProgressionPresetEnabled();
        if (args.length == 1) {
            if (progressionAvailable) {
                return List.of("create", "rename", "mode", "delete", "switch", "uuid", "clone", "confirm", "progression");
            }
            return List.of("create", "rename", "mode", "delete", "switch", "uuid", "clone", "confirm");
        }
        if (args.length > 1 && args[0].equalsIgnoreCase("progression") && progressionAvailable) {
            return progressionCompletions(plugin.getProgressionPresets(), args);
        }
        if (args.length > 1 && (args[0].equalsIgnoreCase("uuid") || args[0].equalsIgnoreCase("clone"))) {
            return managementTabCompleter.onTabComplete(sender, null, "account", args);
        }
        if (args.length > 1 && args[0].equalsIgnoreCase("mode")) {
            return modeTabCompleter.onTabComplete(sender, null, "account", Arrays.copyOfRange(args, 1, args.length));
        }
        if (args.length > 1 && args[0].equalsIgnoreCase("delete")) {
            return deleteTabCompleter.onTabComplete(sender, null, "account", Arrays.copyOfRange(args, 1, args.length));
        }
        if (args.length > 1 && args[0].equalsIgnoreCase("switch")) {
            return switchTabCompleter.onTabComplete(sender, null, "account", Arrays.copyOfRange(args, 1, args.length));
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("create")) {
            return getOnlinePlayerNames();
        }
        return List.of();
    }

    private List<String> progressionCompletions(List<ProgressionPreset> presets, String[] args) {
        if (args.length == 2) {
            return presets.stream().map(ProgressionPreset::id).sorted().toList();
        }
        ProgressionPreset preset = ProgressionPreset.findById(presets, args[1]);
        List<String> levels = preset == null ? List.of() : preset.levels().stream()
            .map(checkpoint -> Integer.toString(checkpoint.level())).toList();
        return switch (args.length) {
            case 3 -> Stream.concat(getOnlinePlayerNames().stream(), levels.stream()).distinct().toList();
            case 4 -> ProgressionCommandArguments.isLevelArgument(args[2]) ? getOnlinePlayerNames() : levels;
            default -> List.of();
        };
    }

    private boolean hasAdminPermission(@NotNull CommandSender sender) {
        if (!(sender instanceof Player player)) {
            return true;
        }
        AstPlayer astPlayer = AstPlayerCache.get(player);
        return astPlayer != null && astPlayer.hasAdminPermission();
    }
}
