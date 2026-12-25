package dev.astralrecord.server.shared.gui;

import dev.astralrecord.server.shared.item.ItemAppearance;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.Inventory;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.TooltipDisplay;
import net.minestom.server.network.packet.server.play.OpenWindowPacket;
import net.minestom.server.tag.Tag;

/** プレイヤーごとに開く読み取り専用メニュー。表示用アイテムの移動を禁止する。 */
public final class ActionMenu extends Inventory {
    private static final Tag<Boolean> ORB_REMOTE_PANEL = Tag.Transient("astralrecord.gui_orb_remote_panel");
    private static final Tag<Boolean> STELLA_RITUAL_PANEL = Tag.Transient("astralrecord.gui_stella_ritual_panel");
    private static final Tag<String> STATUS_SHEET_PANEL = Tag.Transient("astralrecord.gui_status_sheet_panel");
    private static final Tag<String> SKILL_OR_BESTIARY_GLYPH = Tag.Transient("astralrecord.gui_skill_or_bestiary_glyph");
    private static final Tag<String> MENU_LAYOUT_GLYPH = Tag.Transient("astralrecord.gui_menu_layout_glyph");
    private static final Tag<Boolean> EQUIPMENT_PANEL = Tag.Transient("astralrecord.gui_equipment_panel");
    private final Map<Integer, Runnable> buttons = new HashMap<>();
    private final Map<Integer, Runnable> dropButtons = new HashMap<>();
    private final Map<Integer, Consumer<Click>> clickButtons = new HashMap<>();
    private final Map<Integer, Consumer<Click>> rawClickButtons = new HashMap<>();

    private BiConsumer<Integer, Click> playerInventoryClick;

    public ActionMenu(InventoryType type, Component title) {
        super(type, title);
    }

    @Override
    public boolean addViewer(Player player) {
        if (!ChestGuiTitle.isApplied(player) || !ChestGuiTitle.supports(getInventoryType())) {
            return super.addViewer(player);
        }
        // Inventory.addViewer と同じ順で同期し、送信するタイトルだけを差し替える。
        if (!viewers.add(player)) return false;
        sendWindow(player, true);
        return true;
    }

    void refreshTitle(Player player) {
        if (ChestGuiTitle.supports(getInventoryType())) {
            sendWindow(player, ChestGuiTitle.isApplied(player));
        }
    }

    public void useOrbRemotePanel() {
        setTag(ORB_REMOTE_PANEL, Boolean.TRUE);
    }

    public boolean usesOrbRemotePanel() {
        return Boolean.TRUE.equals(getTag(ORB_REMOTE_PANEL));
    }

    public void useStellaRitualPanel() {
        setTag(STELLA_RITUAL_PANEL, Boolean.TRUE);
    }

    public boolean usesStellaRitualPanel() {
        return Boolean.TRUE.equals(getTag(STELLA_RITUAL_PANEL));
    }

    public void useStatusSheetPanel(boolean adventure, int tabIndex) {
        setTag(STATUS_SHEET_PANEL, ChestGuiTitle.statusSheetGlyph(adventure, tabIndex));
    }

    public String statusSheetPanelGlyph() {
        return getTag(STATUS_SHEET_PANEL);
    }

    public void useEquipmentPanel() {
        setTag(EQUIPMENT_PANEL, Boolean.TRUE);
    }

    public boolean usesEquipmentPanel() {
        return Boolean.TRUE.equals(getTag(EQUIPMENT_PANEL));
    }

    public void useSkillManagerPanel() {
        setTag(SKILL_OR_BESTIARY_GLYPH, ChestGuiTitle.SKILL_MANAGER_GLYPH);
    }

    public void useBestiaryPanel() {
        setTag(SKILL_OR_BESTIARY_GLYPH, ChestGuiTitle.BESTIARY_GLYPH);
    }

    public void useListActionPanel() {
        setTag(MENU_LAYOUT_GLYPH, ChestGuiTitle.LIST_ACTION_GLYPH);
    }

    public void useTrashPanel() {
        setTag(MENU_LAYOUT_GLYPH, ChestGuiTitle.TRASH_GLYPH);
    }

    public void useQuestBoardPanel() {
        setTag(MENU_LAYOUT_GLYPH, ChestGuiTitle.QUEST_BOARD_GLYPH);
    }

    public void useQuestDetailPanel() {
        setTag(MENU_LAYOUT_GLYPH, ChestGuiTitle.QUEST_DETAIL_GLYPH);
    }

    public void useGuideListPanel() {
        setTag(MENU_LAYOUT_GLYPH, ChestGuiTitle.GUIDE_LIST_GLYPH);
    }

    public void useGuideChapterPanel() {
        setTag(MENU_LAYOUT_GLYPH, ChestGuiTitle.GUIDE_CHAPTER_GLYPH);
    }

    public void useMailDetailPanel() {
        setTag(MENU_LAYOUT_GLYPH, ChestGuiTitle.MAIL_DETAIL_GLYPH);
    }

    public void useListPagedPanel() {
        setTag(MENU_LAYOUT_GLYPH, ChestGuiTitle.LIST_PAGED_GLYPH);
    }

    private void sendWindow(Player player, boolean themed) {
        InventoryType type = getInventoryType();
        String customGlyph = null;
        if (themed) {
            if (usesOrbRemotePanel() && type == InventoryType.CHEST_6_ROW
                    && ChestGuiTitle.isOrbRemotePanelApplied(player)) {
                customGlyph = "\uea26";
            } else if (usesStellaRitualPanel() && type == InventoryType.CHEST_6_ROW) {
                customGlyph = ChestGuiTitle.STELLA_RITUAL_GLYPH;
            } else if (statusSheetPanelGlyph() != null && type == InventoryType.CHEST_5_ROW
                    && ChestGuiTitle.isStatusSheetPanelApplied(player)) {
                customGlyph = statusSheetPanelGlyph();
            } else if (usesEquipmentPanel() && type == InventoryType.CHEST_6_ROW
                    && ChestGuiTitle.isEquipmentPanelApplied(player)) {
                customGlyph = ChestGuiTitle.EQUIPMENT_GLYPH;
            } else if (type == InventoryType.CHEST_6_ROW
                    && getTag(SKILL_OR_BESTIARY_GLYPH) != null
                    && ChestGuiTitle.isSkillAndBestiaryPanelsApplied(player)) {
                customGlyph = getTag(SKILL_OR_BESTIARY_GLYPH);
            } else if (type == InventoryType.CHEST_6_ROW
                    && getTag(MENU_LAYOUT_GLYPH) != null
                    && ChestGuiTitle.isMenuLayoutPanelsApplied(player)) {
                customGlyph = getTag(MENU_LAYOUT_GLYPH);
            }
        }
        Component title = themed ? ChestGuiTitle.decorate(type, getTitle(), customGlyph) : getTitle();
        player.sendPacket(new OpenWindowPacket(getWindowId(), type.getWindowType(), title));
        update(player);
    }

    public void button(int slot, ItemStack item, Runnable action) {
        setItemStack(slot, control(item));
        buttons.put(slot, action);
    }

    public void onDrop(int slot, Runnable action) {
        dropButtons.put(slot, action);
    }

    public void buttonClick(int slot, ItemStack item, Consumer<Click> action) {
        setItemStack(slot, control(item));
        clickButtons.put(slot, action);
    }

    /** ダブルクリックを左クリックへ正規化せず、生のクリック種別を受け取る例外ボタン。 */
    public void buttonRawClick(int slot, ItemStack item, Consumer<Click> action) {
        setItemStack(slot, control(item));
        rawClickButtons.put(slot, action);
    }

    /** GUI ではダブルクリックを通常の左クリックとして扱う。 */
    public static Click normalizeClick(Click click) {
        return click instanceof Click.Double doubleClick ? new Click.Left(doubleClick.slot()) : click;
    }

    /** 所持品のクリックを読み取り、バニラの移動は行わない。 */
    public void onPlayerInventoryClick(BiConsumer<Integer, Click> handler) {
        playerInventoryClick = handler;
    }

    /** 操作アイコンに画面の名前と説明だけを表示する。 */
    public static ItemStack control(ItemStack item) {
        if (item.isAir()) return item;
        var name = item.get(DataComponents.CUSTOM_NAME);
        var lore = item.get(DataComponents.LORE);
        if (!TooltipDisplay.EMPTY.equals(item.get(DataComponents.TOOLTIP_DISPLAY, TooltipDisplay.EMPTY))) {
            if (name == null && lore == null) return item;
            var icon = item.builder();
            if (name != null) icon.set(DataComponents.CUSTOM_NAME, noItalic(name));
            if (lore != null) icon.set(DataComponents.LORE, lore.stream().map(ActionMenu::noItalic).toList());
            return icon.build();
        }
        if (name == null) return item;
        var icon = item.builder().set(DataComponents.CUSTOM_NAME, noItalic(name));
        if (lore != null) icon.set(DataComponents.LORE, lore.stream().map(ActionMenu::noItalic).toList());
        String model = item.material().key().asString();
        if (model.endsWith("_smithing_template") || model.endsWith("_banner_pattern")) {
            icon.material(Material.PAPER);
            icon.set(DataComponents.ITEM_MODEL, item.get(DataComponents.ITEM_MODEL, model));
        }
        return ItemAppearance.hideVanillaTooltip(decorativePane(icon.build(), name));
    }

    private static ItemStack decorativePane(ItemStack item, Component name) {
        String role;
        if (item.material() == Material.BLACK_STAINED_GLASS_PANE) role = "frame";
        else if (item.material() == Material.GRAY_STAINED_GLASS_PANE) role = "panel";
        else return item;

        if (item.has(DataComponents.CUSTOM_DATA) || item.has(DataComponents.CUSTOM_MODEL_DATA)
                || item.has(DataComponents.TOOLTIP_STYLE) || !item.get(DataComponents.LORE, List.of()).isEmpty()
                || !PlainTextComponentSerializer.plainText().serialize(name).isBlank()) return item;
        return GuiResourcePackIcons.apply(role, item);
    }

    private static Component noItalic(Component text) {
        return text.decoration(TextDecoration.ITALIC, false);
    }

    /** 同じ型・タイトルを表示したまま、クリック処理と変化した表示枠を更新する。 */
    public boolean refreshFrom(ActionMenu content) {
        if (getInventoryType() != content.getInventoryType() || !getTitle().equals(content.getTitle())
                || usesOrbRemotePanel() != content.usesOrbRemotePanel()
                || usesStellaRitualPanel() != content.usesStellaRitualPanel()
                || !Objects.equals(statusSheetPanelGlyph(), content.statusSheetPanelGlyph())
                || usesEquipmentPanel() != content.usesEquipmentPanel()
                || !Objects.equals(getTag(SKILL_OR_BESTIARY_GLYPH), content.getTag(SKILL_OR_BESTIARY_GLYPH))
                || !Objects.equals(getTag(MENU_LAYOUT_GLYPH), content.getTag(MENU_LAYOUT_GLYPH))) return false;
        if (this == content) return true;
        buttons.clear();
        buttons.putAll(content.buttons);
        dropButtons.clear();
        dropButtons.putAll(content.dropButtons);
        clickButtons.clear();
        clickButtons.putAll(content.clickButtons);
        rawClickButtons.clear();
        rawClickButtons.putAll(content.rawClickButtons);
        playerInventoryClick = content.playerInventoryClick;
        for (int slot = 0; slot < getSize(); slot++) {
            ItemStack item = content.getItemStack(slot);
            if (!item.equals(getItemStack(slot))) setItemStack(slot, item);
        }
        return true;
    }

    public static void click(InventoryPreClickEvent event) {
        if (!(event.getPlayer().getOpenInventory() instanceof ActionMenu menu)) return;
        event.setCancelled(true);
        if (event.getInventory() != menu) {
            if (event.getInventory() == event.getPlayer().getInventory()
                    && event.getSlot() >= 0 && event.getSlot() < 36) {
                var handler = BedrockInventoryBridge.logical(menu).playerInventoryClick;
                if (handler != null) handler.accept(event.getSlot(), normalizeClick(event.getClick()));
            }
            return;
        }
        menu = BedrockInventoryBridge.logical(menu);
        Click rawClick = event.getClick();
        var withRawClick = menu.rawClickButtons.get(event.getSlot());
        if (withRawClick != null && (rawClick instanceof Click.Left || rawClick instanceof Click.Right
                || rawClick instanceof Click.LeftShift || rawClick instanceof Click.RightShift
                || rawClick instanceof Click.Double)) {
            withRawClick.accept(rawClick);
            return;
        }
        Click click = normalizeClick(rawClick);
        var withClick = menu.clickButtons.get(event.getSlot());
        if (withClick != null && (click instanceof Click.Left || click instanceof Click.Right
                || click instanceof Click.LeftShift || click instanceof Click.RightShift)) {
            withClick.accept(click);
            return;
        }
        Runnable action;
        if (click instanceof Click.DropSlot) {
            action = menu.dropButtons.get(event.getSlot());
        } else if (click instanceof Click.Left || click instanceof Click.Right) {
            action = menu.buttons.get(event.getSlot());
        } else return;
        if (action != null) action.run();
    }
}
