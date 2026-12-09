package dev.astralrecord.server.feature.skill.tree.view;

import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** Builds the Paper-style confirmation without granting any authority or writing player state. */
public final class SkillTreeRelockInteraction {
    public record Confirmed(SkillTreeViewEvaluation.RelockDraft draft, boolean suppressForVisit) {}

    private SkillTreeRelockInteraction() {}

    public static ActionMenu open(Player player, SkillTreeViewEvaluation.RelockDraft draft, Component node,
                                  BooleanSupplier current, Consumer<Confirmed> confirmed) {
        if (!current.getAsBoolean()) return null;
        var menu = new ActionMenu(InventoryType.CHEST_3_ROW,
                Component.text("ノード解除プレビュー", NamedTextColor.DARK_RED));
        BooleanSupplier showing = () -> BedrockInventoryBridge.page(player.getOpenInventory()) == menu;
        var noAsk = new java.util.concurrent.atomic.AtomicBoolean();
        var selected = new java.util.concurrent.atomic.AtomicBoolean();
        menu.button(13, option(false), () -> {
            if (!showing.getAsBoolean() || !current.getAsBoolean() || selected.get()) return;
            noAsk.set(!noAsk.get());
            menu.setItemStack(13, ActionMenu.control(option(noAsk.get())));
            BedrockInventoryBridge.refresh(player, menu);
            GuiSound.TOGGLE.play(player);
        });
        menu.button(11, item(Material.GREEN_CONCRETE, "プレビューを確定", NamedTextColor.GREEN,
                        Component.text("解除に必要なゴールド: " + draft.goldCost(), NamedTextColor.YELLOW),
                        Component.text("プレビューでは消費・解除されません", NamedTextColor.GRAY),
                        node.colorIfAbsent(NamedTextColor.GRAY)),
                () -> {
                    if (!showing.getAsBoolean() || !current.getAsBoolean() || !selected.compareAndSet(false, true)) return;
                    player.closeInventory();
                    if (current.getAsBoolean()) confirmed.accept(new Confirmed(draft, noAsk.get()));
                });
        menu.button(15, item(Material.RED_CONCRETE, "キャンセル", NamedTextColor.RED,
                        Component.text("プレビューを閉じる", NamedTextColor.GRAY)),
                () -> {
                    if (!showing.getAsBoolean() || !selected.compareAndSet(false, true)) return;
                    player.closeInventory();
                    GuiSound.CLOSE.play(player);
                });
        if (BedrockInventoryBridge.open(player, menu) == null) return null;
        GuiSound.OPEN.play(player);
        return menu;
    }

    private static ItemStack option(boolean noAsk) {
        return item(noAsk ? Material.LIME_DYE : Material.GRAY_DYE,
                noAsk ? "確認GUIを表示しない: ON" : "確認GUIを表示しない: OFF",
                noAsk ? NamedTextColor.GREEN : NamedTextColor.GRAY,
                Component.text("試し操作です。設定は保存されません", NamedTextColor.DARK_GRAY));
    }

    private static ItemStack item(Material material, String name, NamedTextColor color, Component... lore) {
        return ItemStack.of(material).withCustomName(Component.text(name, color)).withLore(List.of(lore));
    }
}
