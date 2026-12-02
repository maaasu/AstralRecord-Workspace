package io.github.maaasu.astralRecord.shared.gui;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketEvent;
import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.item.service.EquipmentRequirementService;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.item.service.ItemStackFactory;
import io.github.maaasu.astralRecord.feature.menu.model.MenuScreen;
import io.github.maaasu.astralRecord.feature.menu.view.MenuInventoryHolder;
import io.github.maaasu.astralRecord.feature.player.AccountModeGuard;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.status.model.StatusType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.IntPredicate;

/** 装備条件と破損を、サーバー上のスタックを変更せずインベントリ送信時に表示します。 */
public final class EquipmentRequirementDisplay {
    private static final Component BROKEN_REASON = Component.text("装備が破損しています", NamedTextColor.RED);

    private EquipmentRequirementDisplay() {}

    /**
     * 通常の装備アイコン変換の後に、所有者・閲覧者向けの条件表示を加えます。
     * @param plugin リスナーを管理するプラグイン
     * @param itemService 読み込み済み装備の参照先
     * @param factory 装備の説明行を組み立てるファクトリ
     * @param isBagSlot Bukkit の BAG 管理スロットの判定
     */
    public static void register(AstralRecord plugin, ItemService itemService, ItemStackFactory factory,
                                IntPredicate isBagSlot) {
        final AstralRecord astralRecord = plugin;
        ProtocolLibrary.getProtocolManager().addPacketListener(new PacketAdapter(astralRecord, ListenerPriority.HIGHEST,
            PacketType.Play.Server.SET_SLOT, PacketType.Play.Server.SET_PLAYER_INVENTORY,
            PacketType.Play.Server.WINDOW_ITEMS) {
            @Override
            public void onPacketSending(PacketEvent event) {
                if (event.isCancelled() || !Bukkit.isPrimaryThread() || astralRecord.getStatusService() == null) return;
                AstPlayer viewer = AstPlayerCache.get(event.getPlayer());
                if (viewer == null) return;
                var packet = event.getPacket();
                boolean direct = packet.getType() == PacketType.Play.Server.SET_PLAYER_INVENTORY;
                Integer window = direct ? Integer.valueOf(-2) : packet.getIntegers().readSafely(0);
                if (window == null || window == -1) return; // カーソル更新
                var context = new Presentation(astralRecord, itemService, factory, isBagSlot, viewer, window);
                if (packet.getType() == PacketType.Play.Server.WINDOW_ITEMS) {
                    var slots = packet.getItemListModifier().readSafely(0);
                    if (slots == null) return;
                    var updated = new ArrayList<>(slots);
                    boolean changed = false;
                    for (int slot = 0; slot < slots.size(); slot++) {
                        ItemStack original = slots.get(slot);
                        ItemStack display = context.render(original, slot);
                        if (display != original) {
                            updated.set(slot, display);
                            changed = true;
                        }
                    }
                    if (changed) packet.getItemListModifier().writeSafely(0, updated);
                } else {
                    Integer slot = packet.getIntegers().readSafely(direct ? 0 : 2);
                    if (slot == null) {
                        Short shortSlot = packet.getShorts().readSafely(0);
                        if (shortSlot == null) return;
                        slot = Short.toUnsignedInt(shortSlot);
                    }
                    ItemStack original = packet.getItemModifier().readSafely(0);
                    ItemStack display = context.render(original, slot);
                    if (display != original) packet.getItemModifier().writeSafely(0, display);
                }
            }
        });
    }

    /** パケット内の装備に、所有者ごとに同じ能力値を使います。 */
    private static final class Presentation {
        private final AstralRecord plugin;
        private final ItemService items;
        private final ItemStackFactory factory;
        private final IntPredicate isBagSlot;
        private final AstPlayer viewer;
        private final int window;
        private final InventoryView view;
        private final Map<AstPlayer, Map<StatusType, Double>> currentByPlayer = new IdentityHashMap<>();

        Presentation(AstralRecord plugin, ItemService items, ItemStackFactory factory,
                     IntPredicate isBagSlot, AstPlayer viewer, int window) {
            this.plugin = plugin;
            this.items = items;
            this.factory = factory;
            this.isBagSlot = isBagSlot;
            this.viewer = viewer;
            this.window = window;
            this.view = viewer.getBukkit().getOpenInventory();
        }

        /** 所持装備の条件不足と破損を表示し、商品プレビューでは能力値の説明行を更新します。 */
        @Nullable ItemStack render(@Nullable ItemStack stack, int slot) {
            if (stack == null || stack.getType().isAir()) return stack;
            String itemId = ItemStackFactory.getAstralItemId(stack);
            var model = itemId == null ? null : items.findLoadedById(itemId);
            var equipment = model == null ? null : model.getEquipment();
            if (equipment == null) return stack;

            AstPlayer owner = viewer;
            ItemStack serverStack = null;
            String instanceId = ItemStackFactory.getEquipmentInstanceId(stack);
            if (instanceId != null) {
                if (window > 0 && slot >= 0 && slot < view.getTopInventory().getSize()
                    && BedrockMenuInventory.holder(view.getTopInventory(), false) instanceof MenuInventoryHolder holder) {
                    if (holder.screen() == MenuScreen.EQUIPMENT_GUI) {
                        owner = holder.equipmentTargetId() == null ? viewer : AstPlayerCache.get(holder.equipmentTargetId());
                        serverStack = view.getTopInventory().getItem(slot);
                    } else if (holder.screen() == MenuScreen.STORAGE) {
                        serverStack = view.getTopInventory().getItem(slot);
                    }
                } else {
                    int bagSlot = window <= 0 ? slot : slot - view.getTopInventory().getSize() + 9;
                    if (AccountModeGuard.isGameplayPlayer(viewer) && isBagSlot.test(bagSlot)) {
                        serverStack = viewer.getBukkit().getInventory().getItem(bagSlot);
                    }
                }
            }
            if (owner == null) return stack;
            boolean ownedDisplay = serverStack != null
                && instanceId.equals(ItemStackFactory.getEquipmentInstanceId(serverStack));
            var instance = ownedDisplay ? items.findLoadedEquipmentInstanceById(instanceId) : null;
            if (instance != null && (!owner.getAccount().getUuid().toString().equalsIgnoreCase(instance.getAccountId())
                || !itemId.equalsIgnoreCase(instance.getItemId()))) {
                ownedDisplay = false;
            }
            if (!ownedDisplay && equipment.getRequiredStatuses().isEmpty()) return stack;

            Map<StatusType, Double> current = equipment.getRequiredStatuses().isEmpty() ? Map.of()
                : currentByPlayer.computeIfAbsent(owner, plugin.getStatusService()::getEquipmentRequirementStatuses);
            ItemStack display = factory.withEquipmentRequirementLore(stack, equipment, current);
            if (!ownedDisplay) return display;
            boolean broken = ItemStackFactory.isBrokenEquipmentForDisplay(serverStack, instance);
            Component reason = BROKEN_REASON;
            if (!broken) {
                var result = EquipmentRequirementService.check(owner, equipment, current);
                reason = switch (result.failure()) {
                    case NONE -> null;
                    case STATUS -> Component.text("必要能力値が不足しています", NamedTextColor.RED);
                    case PLAYER_LEVEL -> Component.text("必要レベルが不足しています", NamedTextColor.RED);
                    case CLASS, CLASS_LEVEL -> Component.text("必要クラスの条件を満たしていません", NamedTextColor.RED);
                };
            }
            if (reason == null) return display;
            String iconRole = EquipmentUnavailableIcon.resolve(equipment, model.getIcon()).role(broken);
            return GuiItemState.renderUnavailableEquipment(display, serverStack, iconRole, reason);
        }
    }
}
