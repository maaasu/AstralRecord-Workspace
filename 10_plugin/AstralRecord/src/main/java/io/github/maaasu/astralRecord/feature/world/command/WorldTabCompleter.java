package io.github.maaasu.astralRecord.feature.world.command;

import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.world.service.WorldService;
import io.github.maaasu.astralRecord.infrastructure.command.AstTabCompleter;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * /world コマンドのタブ補完です。
 */
public class WorldTabCompleter extends AstTabCompleter {

    private final WorldService worldService;

    /**
     * WorldTabCompleter を初期化します。
     *
     * @param worldService WorldMasterData サービス
     */
    public WorldTabCompleter(@NotNull WorldService worldService) {
        super(true);
        this.worldService = worldService;
    }

    /**
     * 実行者の権限と入力済みの引数に応じて、次の入力候補を返します。
     *
     * @param player コマンド入力者
     * @param args 補完対象を含むコマンド引数
     * @return 補完可能なサブコマンド名、時刻、またはワールド名
     */
    @Override
    protected List<String> getPlayerCompletions(@NotNull AstPlayer player, @NotNull String[] args) {
        if (!player.hasPermissionLevel(WorldCommand.REQUIRED_PERMISSION_LEVEL)) {
            return List.of();
        }
        if (args.length <= 1) {
            return List.of("list", "info", "tp", "loaded", "reload", "time");
        }
        if ("time".equalsIgnoreCase(args[0])) {
            return getTimeCompletions(args);
        }
        if (args.length == 2 && ("info".equalsIgnoreCase(args[0]) || "tp".equalsIgnoreCase(args[0]))) {
            return worldService.getCommandWorldNames();
        }
        return List.of();
    }

    /**
     * 時刻の位置に応じた候補を返し、妥当な時刻の後でロード済みワールドを補完します。
     *
     * @param args 補完対象を含む {@code /world time} の引数
     * @return 時刻またはワールド名の候補
     */
    private List<String> getTimeCompletions(@NotNull String[] args) {
        if (args.length == 2) {
            return WorldTimeArgument.completions();
        }
        if (args.length != 3 || WorldTimeArgument.parse(args[1]).isEmpty()) {
            return List.of();
        }
        return Bukkit.getWorlds().stream()
                .filter(world -> !world.isFixedTime())
                .map(World::getName)
                .filter(name -> name.codePoints().noneMatch(Character::isWhitespace))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }
}
