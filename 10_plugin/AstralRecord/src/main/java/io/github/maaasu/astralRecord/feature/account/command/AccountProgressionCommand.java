package io.github.maaasu.astralRecord.feature.account.command;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.account.model.ProgressionPreset;
import io.github.maaasu.astralRecord.feature.menu.model.MenuScreen;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerSessionTransitionGuard.Transition;
import io.github.maaasu.astralRecord.feature.user.model.UserPermission;
import io.github.maaasu.astralRecord.infrastructure.command.AstCommand;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.NotNull;

/** 選択中のアカウントへ戦闘検証用プリセットを適用します。 */
final class AccountProgressionCommand extends AstCommand {
    AccountProgressionCommand() {
        super("account progression", "戦闘検証用の進行プリセットを適用します。",
            "/account progression <presetId> [player] [level]", true, UserPermission.ADMIN.getValue());
    }

    /**
     * プリセット ID、適用先プレイヤー、レベルから構成を解決して適用します。
     * @param player 実行者の選択中セッション
     * @param args プリセット ID と、任意のプレイヤー名・レベル
     */
    @Override
    protected void executePlayerCommand(@NotNull AstPlayer player, @NotNull String[] args) {
        var sender = player.getBukkit();
        AstralRecord plugin = AstralRecord.getInstance();
        if (!plugin.isProgressionPresetEnabled()) {
            sendError(sender, PlayerMsgResource.getMessage(PlayerMsgId.P_7433.getId()));
            return;
        }
        var arguments = ProgressionCommandArguments.parse(args);
        if (arguments == null) {
            sendUsage(sender);
            return;
        }
        ProgressionPreset preset = ProgressionPreset.findById(plugin.getProgressionPresets(), arguments.presetId());
        if (preset == null) {
            sendError(sender, PlayerMsgResource.format(PlayerMsgId.P_7434.getId(), arguments.presetId()));
            return;
        }
        var target = arguments.playerName() == null ? sender : Bukkit.getPlayerExact(arguments.playerName());
        var targetPlayer = target == null || !target.isOnline() ? null : AstPlayerCache.get(target);
        if (targetPlayer == null) {
            sendError(sender, PlayerMsgResource.format(PlayerMsgId.P_7439.getId(), arguments.playerName()));
            return;
        }
        int level = arguments.level() == null ? preset.defaultLevel() : arguments.level();
        var checkpoint = preset.atLevel(level);
        var guard = plugin.getPlayerSessionTransitionGuard();
        var playerId = target.getUniqueId();
        MenuScreen screen = plugin.getMenuView().getMenuScreen(target.getOpenInventory().getTopInventory());
        if (!target.getItemOnCursor().getType().isAir()
            || screen == MenuScreen.TRASH || screen == MenuScreen.TRASH_CONFIRM
            || screen == MenuScreen.SELL || screen == MenuScreen.SELL_CONFIRM
            || plugin.getTradeService().getOpenSession(playerId) != null
            || !guard.tryBegin(playerId, Transition.PROGRESSION_PRESET)) {
            sendError(sender, PlayerMsgResource.getMessage(PlayerMsgId.P_7436.getId()));
            return;
        }
        try {
            switch (plugin.getProgressionPresetApplicationService().apply(targetPlayer, preset, checkpoint, level)) {
                case APPLIED -> {
                    if (!sender.getUniqueId().equals(playerId)) {
                        sendSuccess(sender, PlayerMsgResource.format(PlayerMsgId.P_7441.getId(),
                            target.getName(), preset.name(), level, checkpoint.classLevel()));
                    }
                    PlayerMsgId message = targetPlayer.isBedrock() ? PlayerMsgId.P_7438 : PlayerMsgId.P_7435;
                    sendSuccess(target, PlayerMsgResource.format(message.getId(), preset.name(), level, checkpoint.classLevel()));
                }
                case UNAVAILABLE -> sendError(sender, PlayerMsgResource.getMessage(PlayerMsgId.P_7436.getId()));
                case INVALID -> sendError(sender, PlayerMsgResource.format(PlayerMsgId.P_7437.getId(), preset.id()));
                case BAG_FULL -> sendError(sender, PlayerMsgResource.format(PlayerMsgId.P_7442.getId(),
                    plugin.getInventoryService().getBagSlotCapacity(targetPlayer.getAccount().getUuid())));
            }
        } finally {
            guard.end(playerId, Transition.PROGRESSION_PRESET);
        }
    }
}
