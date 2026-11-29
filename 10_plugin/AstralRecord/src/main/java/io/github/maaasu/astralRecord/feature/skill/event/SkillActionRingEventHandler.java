package io.github.maaasu.astralRecord.feature.skill.event;

import io.github.maaasu.astralRecord.core.event.AbstractEventHandler;
import io.github.maaasu.astralRecord.feature.account.model.AccountMode;
import io.github.maaasu.astralRecord.feature.item.model.ItemCategory;
import io.github.maaasu.astralRecord.feature.item.model.ItemEquipmentSlot;
import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.playersetting.service.PlayerSettingService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillActionRingHoldService;
import io.github.maaasu.astralRecord.feature.skill.service.SkillActionRingService;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.shared.interaction.InputClaimPolicy;
import io.github.maaasu.astralRecord.shared.interaction.InputFamily;
import io.github.maaasu.astralRecord.shared.interaction.InteractionCandidateOrder;
import io.github.maaasu.astralRecord.shared.interaction.InteractionTier;
import io.github.maaasu.astralRecord.shared.interaction.PlayerInputCandidate;
import io.github.maaasu.astralRecord.shared.interaction.PlayerInputContext;
import io.github.maaasu.astralRecord.shared.interaction.PlayerInputResolver;
import io.github.maaasu.astralRecord.shared.interaction.PlayerInteractionSnapshot;
import io.papermc.paper.event.packet.ClientTickEndEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.jetbrains.annotations.NotNull;

import java.util.Collection;
import java.util.List;

/**
 * 武器の使用入力を版ごとのスキル操作へ振り替えます。
 */
public final class SkillActionRingEventHandler extends AbstractEventHandler
    implements PlayerInputResolver<PlayerInteractionSnapshot> {
    private final SkillActionRingService actionRingService;
    private final InventoryService inventoryService;
    private final PlayerSettingService playerSettingService;
    private final SkillActionRingHoldService actionRingHoldService;

    /**
     * ハンドラを生成します。
     *
     * @param actionRingService アクションリング表示サービス
     */
    public SkillActionRingEventHandler(
        @NotNull SkillActionRingService actionRingService,
        @NotNull InventoryService inventoryService,
        @NotNull PlayerSettingService playerSettingService,
        @NotNull SkillActionRingHoldService actionRingHoldService
    ) {
        this.actionRingService = actionRingService;
        this.inventoryService = inventoryService;
        this.playerSettingService = playerSettingService;
        this.actionRingHoldService = actionRingHoldService;
    }

    /** 統合版で武器の使用をスキル操作として受け付けるかを返します。 */
    public boolean isBedrockShortcutInput(@NotNull PlayerInteractionSnapshot snapshot) {
        AstPlayer astPlayer = AstPlayerCache.get(snapshot.player());
        return snapshot.isMainHandInput() && astPlayer != null && astPlayer.isBedrock()
            && (actionRingService.isBedrockHotbarOpen(snapshot.player()) || isArmedPlayer(astPlayer));
    }

    @Override
    public @NotNull Collection<PlayerInputCandidate> resolve(
        @NotNull PlayerInputContext<PlayerInteractionSnapshot> context
    ) {
        Player contextPlayer = context.inputSnapshot().player();
        if (actionRingHoldService.isHolding(contextPlayer)
            && (context.family() == InputFamily.HOTBAR_SLOT
                || context.family() == InputFamily.RIGHT_CLICK
                || context.family() == InputFamily.LEFT_CLICK)) {
            return List.of(new PlayerInputCandidate(
                "skill-action-ring-hold-guard",
                InteractionTier.EXCLUSIVE_CONTEXT,
                0.0D,
                InteractionCandidateOrder.OPEN_ACTION_RING,
                contextPlayer.getUniqueId().toString(),
                InputClaimPolicy.CLAIM_AND_CANCEL,
                () -> actionRingHoldService.cancelAndClose(contextPlayer)
            ));
        }
        if (context.family() == InputFamily.HOTBAR_SLOT) {
            return actionRingService.isOpen(contextPlayer)
                ? List.of(candidate(
                    "skill-action-ring-hotbar-guard",
                    InteractionCandidateOrder.OPEN_ACTION_RING,
                    contextPlayer,
                    () -> {
                        if (actionRingService.isWaitingForCast(contextPlayer)) {
                            actionRingService.close(contextPlayer);
                        }
                    }
                ))
                : List.of();
        }
        PlayerInteractionSnapshot snapshot = context.inputSnapshot();
        Player player = snapshot.player();
        AstPlayer astPlayer = AstPlayerCache.get(player);
        if (astPlayer != null && astPlayer.isBedrock()) {
            return resolveBedrock(context.family(), snapshot, astPlayer);
        }
        if (context.family() != InputFamily.RIGHT_CLICK && context.family() != InputFamily.LEFT_CLICK) {
            return List.of();
        }
        if (snapshot.hand() == EquipmentSlot.OFF_HAND) {
            return actionRingService.isOpen(player)
                ? List.of(candidate(
                    "skill-action-ring-offhand-guard",
                    InteractionCandidateOrder.OPEN_ACTION_RING,
                    player,
                    () -> {
                    }
                ))
                : List.of();
        }
        if (!snapshot.isMainHandInput()) {
            return List.of();
        }
        if (actionRingService.isOpen(player)) {
            Runnable leftClick = context.family() == InputFamily.LEFT_CLICK && astPlayer != null
                ? actionRingService.selectionClick(astPlayer)
                : () -> { };
            Runnable executor = context.family() == InputFamily.RIGHT_CLICK
                ? () -> {
                    if (isPlayerMode(astPlayer)) {
                        actionRingService.toggle(astPlayer);
                    } else {
                        actionRingService.close(player);
                    }
                }
                : () -> {
                    actionRingService.suppressAttack(player);
                    if (isPlayerMode(astPlayer)) {
                        leftClick.run();
                    } else {
                        actionRingService.close(player);
                    }
                };
            return List.of(candidate(
                "skill-action-ring-open-control",
                InteractionCandidateOrder.OPEN_ACTION_RING,
                player,
                executor
            ));
        }

        if (context.family() == InputFamily.RIGHT_CLICK && isArmedPlayer(astPlayer)) {
            boolean holdSelectEnabled = !actionRingService.isProgressionPresetQuickCastPending(player)
                && playerSettingService.isActionRingHoldSelectEnabled(player.getUniqueId())
                && actionRingService.hasMultipleConfiguredActions(astPlayer);
            // 長押しはクライアント側の仮想トライデント使用を始められる AIR 入力だけで受け付ける。
            // 従来モードは block / entity 右クリックも含めた既存の入力範囲を維持する。
            if (holdSelectEnabled && snapshot.action() != Action.RIGHT_CLICK_AIR) {
                return List.of();
            }
            return List.of(candidate(
                "skill-action-ring-open",
                InteractionCandidateOrder.NEW_ACTION_RING,
                player,
                holdSelectEnabled ? InputClaimPolicy.CLAIM : InputClaimPolicy.CLAIM_AND_CANCEL,
                () -> {
                    if (holdSelectEnabled) {
                        actionRingHoldService.begin(astPlayer);
                    } else {
                        actionRingService.toggle(astPlayer);
                    }
                }
            ));
        }
        return List.of();
    }

    /**
     * クリックに続く同じクライアント tick の視点入力まで反映済みの状態で、リングを確定します。
     *
     * @param event クライアント tick の終端イベント
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onClientTickEnd(@NotNull ClientTickEndEvent event) {
        actionRingService.onClientTickEnd(event.getPlayer());
    }

    private Collection<PlayerInputCandidate> resolveBedrock(
        InputFamily family, PlayerInteractionSnapshot snapshot, AstPlayer astPlayer
    ) {
        Player player = snapshot.player();
        boolean open = actionRingService.isBedrockHotbarOpen(player);
        boolean click = family == InputFamily.RIGHT_CLICK || family == InputFamily.LEFT_CLICK;
        if ((click && (open || actionRingService.isBedrockHotbarClickCoolingDown(player)))
            || (open && (family == InputFamily.DROP_ITEM || family == InputFamily.BLOCK_MUTATION))) {
            Runnable executor = open && click && snapshot.isMainHandInput()
                ? actionRingService.bedrockHotbarClick(astPlayer, family == InputFamily.RIGHT_CLICK)
                : () -> { };
            return List.of(new PlayerInputCandidate(
                "skill-action-ring-bedrock-selection",
                InteractionTier.EXCLUSIVE_CONTEXT,
                0.0D,
                InteractionCandidateOrder.OPEN_ACTION_RING,
                player.getUniqueId().toString(),
                InputClaimPolicy.CLAIM_AND_CANCEL,
                executor
            ));
        }
        if (family == InputFamily.RIGHT_CLICK && snapshot.isMainHandInput() && isArmedPlayer(astPlayer)) {
            return List.of(candidate(
                "skill-action-ring-bedrock-open",
                InteractionCandidateOrder.NEW_ACTION_RING,
                player,
                actionRingService.bedrockHotbarClick(astPlayer, true)
            ));
        }
        return List.of();
    }

    private PlayerInputCandidate candidate(
        String id,
        int stableOrder,
        Player player,
        Runnable executor
    ) {
        return candidate(id, stableOrder, player, InputClaimPolicy.CLAIM_AND_CANCEL, executor);
    }

    private PlayerInputCandidate candidate(
        String id,
        int stableOrder,
        Player player,
        InputClaimPolicy claimPolicy,
        Runnable executor
    ) {
        return new PlayerInputCandidate(
            id,
            InteractionTier.FALLBACK,
            0.0D,
            stableOrder,
            player.getUniqueId().toString(),
            claimPolicy,
            executor
        );
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(@NotNull PlayerQuitEvent event) {
        runSafely(
            () -> {
                actionRingService.forgetBedrockHotbar(event.getPlayer());
                actionRingService.close(event.getPlayer());
            },
            LogId.E_3002,
            "skill_action_ring_quit:" + event.getPlayer().getName()
        );
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(@NotNull PlayerDeathEvent event) {
        actionRingService.closeBedrockHotbar(event.getEntity());
        actionRingService.closeOpenJavaRing(event.getEntity());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(@NotNull PlayerChangedWorldEvent event) {
        actionRingService.closeBedrockHotbar(event.getPlayer());
        actionRingService.closeOpenJavaRing(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryOpen(@NotNull InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player) {
            actionRingService.closeBedrockHotbar(player);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInventoryClick(@NotNull InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player && actionRingService.dismissBedrockHotbarForInventory(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInventoryDrag(@NotNull InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && actionRingService.dismissBedrockHotbarForInventory(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onSwapHands(@NotNull PlayerSwapHandItemsEvent event) {
        if (actionRingService.isBedrockHotbarOpen(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    private boolean isPlayerMode(AstPlayer astPlayer) {
        return astPlayer != null && astPlayer.getAccount().getMode() == AccountMode.PLAYER;
    }

    private boolean isArmedPlayer(AstPlayer astPlayer) {
        return isPlayerMode(astPlayer) && isWeapon(astPlayer);
    }

    private boolean isWeapon(@NotNull AstPlayer astPlayer) {
        ItemModel item = inventoryService.getItemModelInHand(astPlayer, EquipmentSlot.HAND);
        return item != null
            && ItemCategory.EQUIPMENT.getApiValue().equalsIgnoreCase(item.getCategory())
            && item.getEquipment() != null
            && item.getEquipment().getSlot() == ItemEquipmentSlot.WEAPON;
    }
}
