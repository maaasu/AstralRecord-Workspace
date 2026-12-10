package dev.astralrecord.server.feature.skill.tree.view;

import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.shared.gui.ActionMenu;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.component.DataComponents;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** クリックは候補の入力だけを返す。習得・保存はここでは行わない。 */
final class SkillTreeUnlockMenus {
    private static final List<InventoryType> CHESTS = List.of(InventoryType.CHEST_1_ROW, InventoryType.CHEST_2_ROW,
            InventoryType.CHEST_3_ROW, InventoryType.CHEST_4_ROW, InventoryType.CHEST_5_ROW, InventoryType.CHEST_6_ROW);

    private SkillTreeUnlockMenus() {}

    static ActionMenu chooseClass(SkillTreeViewEvaluation.UnlockOptions options,
            Function<String, Component> className, Consumer<String> choose) {
        var choices = options.classChoices();
        if (choices.isEmpty() || choices.size() > 54) throw new IllegalArgumentException("CP choice count");
        var view = new ActionMenu(CHESTS.get((choices.size()-1)/9),
                Component.text("CP消費元クラスを選択", NamedTextColor.DARK_AQUA));
        fill(view);
        for (int slot = 0; slot < choices.size(); slot++) {
            var choice = choices.get(slot);
            var item = icon(choice.affordable() ? Material.EXPERIENCE_BOTTLE : Material.GLASS_BOTTLE,
                    className.apply(choice.id()).color(choice.affordable() ? NamedTextColor.AQUA : NamedTextColor.DARK_GRAY),
                    List.of(Component.text("残りCP: " + choice.remaining(), NamedTextColor.YELLOW),
                            Component.text("消費CP: " + options.cost(), NamedTextColor.GOLD),
                            choice.affordable() ? Component.text("クリックしてこのクラスのCPを消費", NamedTextColor.GREEN)
                                    : Component.text("CPが不足しています", NamedTextColor.RED)));
            if (choice.affordable()) view.button(slot, item, () -> choose.accept(choice.id()));
            else view.setItemStack(slot, item);
        }
        return view;
    }

    static ActionMenu chooseStatus(SkillTreeViewEvaluation.UnlockOptions options,
            ToDoubleFunction<String> currentStatus, Consumer<String> choose, Runnable cancel) {
        var choices = options.statusChoices();
        if (choices.isEmpty() || choices.size() > 8) throw new IllegalArgumentException("status choice count");
        var view = new ActionMenu(InventoryType.CHEST_1_ROW, Component.text("上昇する能力値を選択", NamedTextColor.DARK_AQUA));
        fill(view);
        for (int slot = 0; slot < choices.size(); slot++) {
            var choice = choices.get(slot);
            var material = Material.fromKey(choice.icon().toLowerCase(Locale.ROOT));
            view.button(slot, icon(material == null ? Material.PAPER : material,
                    Component.text(choice.label(), NamedTextColor.AQUA), List.of(
                            Component.text("現在の値: " + currentStatus.applyAsDouble(choice.id()), NamedTextColor.GRAY),
                            Component.text("クリックして選択", NamedTextColor.YELLOW))), () -> choose.accept(choice.id()));
        }
        view.button(8, InventoryMenusPaperArt.icon("cancel",
                icon(Material.RED_CONCRETE, Component.text("キャンセル", NamedTextColor.RED), List.of())), cancel);
        return view;
    }

    private static void fill(ActionMenu menu) {
        var panel = InventoryMenusPaperArt.icon("panel",
                icon(Material.GRAY_STAINED_GLASS_PANE, Component.space(), List.of()));
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);
    }

    private static ItemStack icon(Material material, Component label, List<Component> lore) {
        return ActionMenu.control(ItemStack.builder(material).set(DataComponents.CUSTOM_NAME, label)
                .set(DataComponents.LORE, lore).build());
    }
}
