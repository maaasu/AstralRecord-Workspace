package io.github.maaasu.astralRecord.feature.world.command;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.user.model.UserPermission;
import io.github.maaasu.astralRecord.feature.world.model.WorldMasterData;
import io.github.maaasu.astralRecord.feature.world.service.WorldService;
import io.github.maaasu.astralRecord.infrastructure.command.AstCommand;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Locale;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * /world コマンドです。
 */
public class WorldCommand extends AstCommand {

    static final int REQUIRED_PERMISSION_LEVEL = UserPermission.ADMIN.getValue();

    private final WorldService worldService;
    private final Consumer<Player> openAdminWorldGui;

    /**
     * WorldCommand を初期化します。
     *
     * @param worldService WorldMasterData サービス
     * @param openAdminWorldGui 管理者用ワールド GUI を開く処理
     */
    public WorldCommand(@NotNull WorldService worldService, @NotNull Consumer<Player> openAdminWorldGui) {
        super("world", "ワールドのマスターデータと時刻を管理します。",
                "/world [list|info|tp|loaded|reload] [worldId|[temp]worldName] | /world time <時刻> [ワールド名]",
                true, REQUIRED_PERMISSION_LEVEL);
        this.worldService = worldService;
        this.openAdminWorldGui = openAdminWorldGui;
    }

    /**
     * 引数がなければワールド GUI を開き、引数があればサブコマンドを実行します。
     *
     * @param player 実行者
     * @param args コマンド引数
     */
    @Override
    protected void executePlayerCommand(@NotNull AstPlayer player, @NotNull String[] args) {
        if (args.length == 0) {
            openAdminWorldGui.accept(player.getBukkit());
            return;
        }

        String action = args[0].toLowerCase(Locale.ROOT);
        switch (action) {
            case "list" -> handleList(player);
            case "info" -> handleInfo(player, args);
            case "tp" -> handleTeleport(player, args);
            case "loaded" -> handleLoaded(player);
            case "reload" -> handleReload(player);
            case "time" -> handleTime(player.getBukkit(), args);
            default -> sendUsage(player.getBukkit());
        }
    }

    private void handleList(@NotNull AstPlayer player) {
        var worlds = worldService.getAll();
        if (worlds.isEmpty()) {
            sendInfo(player.getBukkit(), PlayerMsgResource.getMessage(PlayerMsgId.P_5751.getId()));
            return;
        }

        sendInfo(player.getBukkit(), PlayerMsgResource.format(PlayerMsgId.P_5752.getId(), worlds.size()));
        for (WorldMasterData world : worlds) {
            sendInfo(player.getBukkit(), PlayerMsgResource.format(
                    PlayerMsgId.P_5753.getId(),
                    world.id(),
                    ColorCodeUtil.toLegacyText(world.displayName(), world.id()),
                    world.worldType().getRegionDisplayName(),
                    enabledLabel(world.instanceEnabled())
            ));
        }
    }

    private void handleInfo(@NotNull AstPlayer player, @NotNull String[] args) {
        if (!checkArgsLength(args, 2, player.getBukkit())) {
            return;
        }

        WorldMasterData world = worldService.getByCommandName(args[1]);
        if (world == null) {
            sendError(player.getBukkit(), PlayerMsgResource.format(PlayerMsgId.P_5754.getId(), args[1]));
            return;
        }

        sendInfo(player.getBukkit(), PlayerMsgResource.format(
                PlayerMsgId.P_5755.getId(),
                world.id(),
                ColorCodeUtil.toLegacyText(world.displayName(), world.id())
        ));
        sendInfo(player.getBukkit(), PlayerMsgResource.format(
                PlayerMsgId.P_5756.getId(),
                world.worldType().getRegionDisplayName(),
                world.baseWorldPath(),
                world.instanceRootPath()
        ));
        sendInfo(player.getBukkit(), PlayerMsgResource.format(
                PlayerMsgId.P_5757.getId(),
                enabledLabel(world.autoLoad()),
                enabledLabel(world.instanceEnabled()),
                world.maxPlayers()
        ));
        sendInfo(player.getBukkit(), PlayerMsgResource.format(
                PlayerMsgId.P_5758.getId(),
                permissionLabel(world.allowBlockBreak()),
                permissionLabel(world.allowBlockPlace()),
                permissionLabel(world.allowMobSpawn())
        ));
        sendInfo(player.getBukkit(), PlayerMsgResource.format(PlayerMsgId.P_5759.getId(), world.description()));
    }

    private void handleTeleport(@NotNull AstPlayer player, @NotNull String[] args) {
        if (!checkArgsLength(args, 2, player.getBukkit())) {
            return;
        }

        WorldMasterData data = worldService.getByCommandName(args[1]);
        if (data == null) {
            sendError(player.getBukkit(), PlayerMsgResource.format(PlayerMsgId.P_5754.getId(), args[1]));
            return;
        }

        var spawnLocation = worldService.resolveOrLoadSpawnLocation(data);
        if (spawnLocation == null || spawnLocation.getWorld() == null) {
            sendError(player.getBukkit(), PlayerMsgResource.format(PlayerMsgId.P_5760.getId(), data.id()));
            return;
        }

        sendInfo(player.getBukkit(), PlayerMsgResource.format(
                PlayerMsgId.P_5764.getId(),
                data.id(),
                spawnLocation.getWorld().getName(),
                spawnLocation.getX(),
                spawnLocation.getY(),
                spawnLocation.getZ()
        ));
        worldService.teleportToSpawnAsync(player.getBukkit(), data).thenAccept(success ->
                Bukkit.getScheduler().runTask(AstralRecord.getInstance(), () -> {
                    sendInfo(player.getBukkit(), PlayerMsgResource.format(
                            PlayerMsgId.P_5765.getId(),
                            success ? commonLabel(PlayerMsgId.P_6701) : commonLabel(PlayerMsgId.P_6702),
                            player.getBukkit().getWorld() == null
                                ? commonLabel(PlayerMsgId.P_6703)
                                : player.getBukkit().getWorld().getName(),
                            player.getBukkit().getLocation().getX(),
                            player.getBukkit().getLocation().getY(),
                            player.getBukkit().getLocation().getZ()
                    ));
                    if (!success) {
                        Logger.log(
                                LogId.W_5753,
                                data.id(),
                                spawnLocation.getWorld() == null ? "null" : spawnLocation.getWorld().getName(),
                                spawnLocation.getX(),
                                spawnLocation.getY(),
                                spawnLocation.getZ()
                        );
                        sendError(
                                player.getBukkit(),
                                PlayerMsgResource.format(
                                        PlayerMsgId.P_5766.getId(),
                                        data.id(),
                                        spawnLocation.getWorld() == null
                                            ? commonLabel(PlayerMsgId.P_6703)
                                            : spawnLocation.getWorld().getName()
                                )
                        );
                        return;
                    }
                    sendSuccess(
                            player.getBukkit(),
                            PlayerMsgResource.format(PlayerMsgId.P_5761.getId(), spawnLocation.getWorld().getName())
                    );
                })
        );
    }

    /**
     * 指定ワールドのスポーン地点へ実行者を移動します。
     *
     * @param player 移動対象プレイヤー
     * @param args ワールド ID を先頭に持つ引数
     */
    public void teleport(@NotNull AstPlayer player, @NotNull String[] args) {
        handleTeleport(player, args);
    }

    private void handleLoaded(@NotNull AstPlayer player) {
        String loaded = Bukkit.getWorlds().stream()
                .map(World::getName)
                .collect(Collectors.joining(", "));
        if (loaded.isBlank()) {
            loaded = "-";
        }
        sendInfo(player.getBukkit(), PlayerMsgResource.format(PlayerMsgId.P_5762.getId(), loaded));
    }

    private void handleReload(@NotNull AstPlayer player) {
        int count = worldService.reloadFromYaml();
        sendSuccess(player.getBukkit(), PlayerMsgResource.format(PlayerMsgId.P_5763.getId(), count));
    }

    /**
     * 指定された時刻を現在地または指定ワールドに適用します。
     *
     * @param player 実行者
     * @param args 時刻と省略可能なロード済みワールド名を含むコマンド引数
     */
    private void handleTime(@NotNull Player player, @NotNull String[] args) {
        if (args.length < 2 || args.length > 3) {
            sendError(player, PlayerMsgResource.getMessage(PlayerMsgId.P_5782.getId()));
            return;
        }
        var parsedTime = WorldTimeArgument.parse(args[1]);
        if (parsedTime.isEmpty()) {
            sendError(player, PlayerMsgResource.getMessage(PlayerMsgId.P_5783.getId()));
            return;
        }

        World world = args.length == 2 ? player.getWorld() : Bukkit.getWorlds().stream()
                .filter(loaded -> loaded.getName().equalsIgnoreCase(args[2]))
                .findFirst()
                .orElse(null);
        if (world == null) {
            sendError(player, PlayerMsgResource.format(PlayerMsgId.P_5784.getId(), args[2]));
            return;
        }
        if (world.isFixedTime()) {
            sendError(player, PlayerMsgResource.format(PlayerMsgId.P_5785.getId(), world.getName()));
            return;
        }

        int ticks = parsedTime.getAsInt();
        worldService.setWorldTime(world, ticks);
        if (worldService.isDaylightCycleEnabled(world)) {
            sendSuccess(player, PlayerMsgResource.format(PlayerMsgId.P_5786.getId(), ticks));
        } else {
            sendSuccess(player, PlayerMsgResource.format(PlayerMsgId.P_5787.getId(), world.getName(), ticks));
        }
    }

    private @NotNull String enabledLabel(boolean enabled) {
        return commonLabel(enabled ? PlayerMsgId.P_6704 : PlayerMsgId.P_6705);
    }

    private @NotNull String permissionLabel(boolean allowed) {
        return commonLabel(allowed ? PlayerMsgId.P_6706 : PlayerMsgId.P_6707);
    }

    private @NotNull String commonLabel(@NotNull PlayerMsgId messageId) {
        return PlayerMsgResource.getMessage(messageId.getId());
    }
}
