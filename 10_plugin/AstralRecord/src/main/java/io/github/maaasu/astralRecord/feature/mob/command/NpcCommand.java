package io.github.maaasu.astralRecord.feature.mob.command;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.mob.model.MobCategory;
import io.github.maaasu.astralRecord.feature.mob.model.NpcPlacement;
import io.github.maaasu.astralRecord.feature.mob.service.MobService;
import io.github.maaasu.astralRecord.feature.mob.service.NpcPlacementService;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import io.github.maaasu.astralRecord.feature.spawner.service.MobSpawnerService;
import io.github.maaasu.astralRecord.feature.user.model.UserPermission;
import io.github.maaasu.astralRecord.feature.world.model.WorldType;
import io.github.maaasu.astralRecord.feature.worldplacement.repository.WorldPlacementRepository;
import io.github.maaasu.astralRecord.infrastructure.command.AstCommand;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import io.github.maaasu.astralRecord.infrastructure.util.AsyncTaskUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** /npc と /mob npc の配置管理コマンドです。 */
public final class NpcCommand extends AstCommand {
    static final List<String> ACTIONS = List.of("place", "remove", "list", "reload");
    static final List<MobCategory> NPC_CATEGORIES = List.of(MobCategory.NPC);

    private final AstralRecord plugin;
    private final MobService mobService;
    private final MobSpawnerService spawnerService;
    private final NpcPlacementService npcPlacementService;
    private final WorldPlacementRepository worldPlacementRepository;

    public NpcCommand(@NotNull AstralRecord plugin, @NotNull MobService mobService,
            @NotNull MobSpawnerService spawnerService, @NotNull NpcPlacementService npcPlacementService,
            @NotNull WorldPlacementRepository worldPlacementRepository) {
        super("npc", "AstralRecord の NPC 配置を管理します。", "/npc <place|remove|list|reload> [npcId] [x y z]",
                true, UserPermission.ADMIN.getValue());
        this.plugin = plugin;
        this.mobService = mobService;
        this.spawnerService = spawnerService;
        this.npcPlacementService = npcPlacementService;
        this.worldPlacementRepository = worldPlacementRepository;
    }

    @Override
    protected void executePlayerCommand(@NotNull AstPlayer player, @NotNull String[] args) {
        executeNpcAction(player, args, () -> sendUsage(player.getBukkit()));
    }

    /** 呼び出し元の使用方法を使って NPC 操作を実行します。 */
    void executeNpcAction(AstPlayer player, String[] args, Runnable showUsage) {
        if (args.length == 0) {
            showUsage.run();
            return;
        }
        String action = args[0].toLowerCase(Locale.ROOT);
        switch (action) {
            case "place", "remove" -> handleWrite(player, args, action.equals("place"), showUsage);
            case "reload" -> {
                if (npcPlacementService.isPlacementReadOnly()) {
                    sendWarning(player.getBukkit(), PlayerMsgResource.getMessage(PlayerMsgId.P_6415.getId()));
                    return;
                }
                int count = npcPlacementService.loadAll();
                sendSuccess(player.getBukkit(), PlayerMsgResource.format(PlayerMsgId.P_5715.getId(), count));
            }
            case "list" -> sendInfo(player.getBukkit(), PlayerMsgResource.format(
                    PlayerMsgId.P_5716.getId(), npcPlacementService.getPlacements().size()));
            default -> showUsage.run();
        }
    }

    private void handleWrite(AstPlayer player, String[] args, boolean placing, Runnable showUsage) {
        boolean apiMode = worldPlacementRepository.isApiMode();
        if (apiMode && !worldPlacementRepository.isDevApiMode()) {
            sendError(player.getBukkit(), PlayerMsgResource.getMessage(PlayerMsgId.P_6410.getId()));
            return;
        }
        if (apiMode && !worldPlacementRepository.hasWriteKey()) {
            sendError(player.getBukkit(), PlayerMsgResource.getMessage(PlayerMsgId.P_6416.getId()));
            return;
        }
        if (!spawnerService.isAdminMode(player)) {
            sendError(player.getBukkit(), PlayerMsgResource.getMessage(PlayerMsgId.P_5719.getId()));
            return;
        }
        if (args.length < 2 || placing && args.length > 2 && args.length < 5) {
            showUsage.run();
            return;
        }
        String npcId = mobService.resolveTemplateId(args[1], NPC_CATEGORIES);
        if (npcId == null) {
            sendError(player.getBukkit(), PlayerMsgResource.format(PlayerMsgId.P_5703.getId(), args[1]));
            return;
        }
        if (placing) {
            handlePlace(player, args, npcId, apiMode);
        } else if (apiMode) {
            removeDevNpcs(player, npcId);
        } else {
            int count = npcPlacementService.removeByNpcId(npcId);
            if (count <= 0) {
                sendError(player.getBukkit(), PlayerMsgResource.format(PlayerMsgId.P_5727.getId(), npcId));
                return;
            }
            sendSuccess(player.getBukkit(), PlayerMsgResource.format(PlayerMsgId.P_5726.getId(), npcId, count));
        }
    }

    private void handlePlace(AstPlayer player, String[] args, String npcId, boolean apiMode) {
        Location location = player.getBukkit().getLocation();
        if (args.length >= 5) {
            try {
                location = location.clone();
                location.setX(Double.parseDouble(args[2]));
                location.setY(Double.parseDouble(args[3]));
                location.setZ(Double.parseDouble(args[4]));
            } catch (NumberFormatException ex) {
                sendError(player.getBukkit(), PlayerMsgResource.getMessage(PlayerMsgId.P_5717.getId()));
                return;
            }
        }

        if (apiMode) {
            registerDevNpc(player, npcId, location);
            return;
        }
        var instance = npcPlacementService.place(npcId, location);
        if (instance == null) {
            sendError(player.getBukkit(), PlayerMsgResource.format(PlayerMsgId.P_5703.getId(), args[1]));
            return;
        }
        sendSuccess(player.getBukkit(), PlayerMsgResource.format(PlayerMsgId.P_5718.getId(),
                placementMessageArgs(NpcPlacement.from(instance.template().id(), location))));
    }

    /** ワールドと座標を確認し、Dev への保存とゲーム内への反映を待ちます。 */
    private void registerDevNpc(AstPlayer player, String npcId, Location location) {
        var world = location.getWorld();
        var worldService = plugin.getWorldService();
        var worldData = world == null ? null : worldService.findByBukkitWorld(world);
        if (worldData == null || worldData.worldType() == WorldType.TEMP
                || !world.equals(worldService.resolveLoadedWorld(worldData))) {
            sendError(player.getBukkit(), PlayerMsgResource.getMessage(PlayerMsgId.P_6422.getId()));
            return;
        }
        NpcPlacement placement = NpcPlacement.from(npcId, location);
        if (!isValidDevLocation(placement)) {
            sendError(player.getBukkit(), PlayerMsgResource.getMessage(PlayerMsgId.P_6428.getId()));
            return;
        }
        UUID playerId = player.getBukkit().getUniqueId();
        sendInfo(player.getBukkit(), PlayerMsgResource.format(PlayerMsgId.P_6426.getId(), npcId));
        AsyncTaskUtil.supplyAsync(plugin, () -> worldPlacementRepository.createDevNpc(worldData.id(), placement))
            .whenComplete((saved, failure) -> {
                if (failure != null) {
                    Logger.log(LogId.E_6413, failure, npcId);
                    notifyResult(playerId, PlayerMsgId.P_6424, npcId);
                } else if (!saved) {
                    notifyResult(playerId, PlayerMsgId.P_6423);
                } else {
                    plugin.reloadWorldPlacementsAfterWrite().whenComplete((snapshot, reloadFailure) -> {
                        if (reloadFailure != null || snapshot.npcs().stream().noneMatch(row -> samePlacement(row, placement))) {
                            Logger.log(LogId.E_6414, reloadFailure, npcId);
                            notifyResult(playerId, PlayerMsgId.P_6425, npcId);
                        } else {
                            notifyResult(playerId, PlayerMsgId.P_5718, placementMessageArgs(placement));
                        }
                    });
                }
            });
    }

    private static boolean isValidDevLocation(NpcPlacement placement) {
        return Math.abs(placement.x()) <= 30_000_000 && Math.abs(placement.z()) <= 30_000_000
                && Math.abs(placement.y()) <= 100_000
                && Float.isFinite(placement.yaw()) && Math.abs(placement.pitch()) <= 90;
    }

    private static boolean samePlacement(NpcPlacement row, NpcPlacement placement) {
        return row.npcId().equals(placement.npcId()) && row.worldName().equals(placement.worldName())
                && row.x() == placement.x() && row.y() == placement.y() && row.z() == placement.z();
    }

    private static Object[] placementMessageArgs(NpcPlacement placement) {
        return new Object[] {placement.npcId(), placement.worldName(),
                String.format(Locale.ROOT, "%.2f", placement.x()),
                String.format(Locale.ROOT, "%.2f", placement.y()),
                String.format(Locale.ROOT, "%.2f", placement.z())};
    }

    /** Dev で対象 NPC の配置を削除し、一部だけ削除された場合も最新の配置を取得します。 */
    private void removeDevNpcs(AstPlayer player, String npcId) {
        UUID playerId = player.getBukkit().getUniqueId();
        sendInfo(player.getBukkit(), PlayerMsgResource.format(PlayerMsgId.P_6427.getId(), npcId));
        AsyncTaskUtil.supplyAsync(plugin, () -> worldPlacementRepository.removeDevNpcs(npcId))
            .whenComplete((result, failure) -> {
                if (failure != null) {
                    Logger.log(LogId.E_6413, failure, npcId);
                    plugin.reloadWorldPlacementsAfterWrite();
                    notifyResult(playerId, PlayerMsgId.P_6424, npcId);
                    return;
                }
                int count = result.removedCount();
                if (count == 0) {
                    if (result.conflict()) {
                        notifyResult(playerId, PlayerMsgId.P_6423);
                    } else {
                        notifyResult(playerId, PlayerMsgId.P_5727, npcId);
                    }
                    return;
                }
                plugin.reloadWorldPlacementsAfterWrite().whenComplete((snapshot, reloadFailure) -> {
                    if (result.conflict()) {
                        notifyResult(playerId, PlayerMsgId.P_6429, npcId, count);
                    }
                    if (reloadFailure != null) {
                        Logger.log(LogId.E_6414, reloadFailure, npcId);
                        notifyResult(playerId, PlayerMsgId.P_6425, npcId);
                    } else if (!result.conflict()) {
                        notifyResult(playerId, PlayerMsgId.P_5726, npcId, count);
                    }
                });
            });
    }

    /** ログイン中の実行者にメインスレッドから結果を通知します。 */
    private void notifyResult(UUID playerId, PlayerMsgId messageId, Object... args) {
        if (plugin.isEnabled()) {
            AsyncTaskUtil.runSync(plugin, () -> {
                var player = Bukkit.getPlayer(playerId);
                if (player != null) {
                    PlayerMessageService.getInstance().send(player, messageId, args);
                }
            });
        }
    }
}
