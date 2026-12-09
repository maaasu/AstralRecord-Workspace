package dev.astralrecord.server.feature.skill.gui;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import dev.astralrecord.server.feature.skill.SkillLoadout;
import dev.astralrecord.server.feature.skill.SkillLoadout.Slot;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.gui.ChestGuiTitle;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.item.ItemLoreReference;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** プリセット、スキル個体とシジルに対する操作を、確定した保存状態から描画する。 */
public final class SkillMenus {
    public enum Kind { LEARN, LEVEL_UP, FORGET, ATTACH, DETACH }

    public record Mutation(Kind kind, String skillId, UUID learnedId, UUID orbEntry, UUID sigil) {
        Mutation(Kind kind, String skillId, UUID learnedId) { this(kind, skillId, learnedId, null, null); }
    }

    private static final int PAGE_SIZE = 45;
    private static final LegacyComponentSerializer COLORS = LegacyComponentSerializer.builder().character('&').hexColors().build();
    private final Player player;
    private final SkillLoadout loadout;
    private final MasterData.Snapshot masters;
    private final Set<String> allowed;
    private final Function<SkillDefinition, Component> useDenial;
    private final Consumer<SkillLoadout> edit;
    private final Consumer<Mutation> mutate;
    private final Consumer<Consumer<List<InventoryStore.Entry>>> materials;
    private final Runnable back;
    private int activeOffset;
    private int passiveOffset;
    private int libraryPage;
    private final boolean themedItems;
    private final boolean spriteIcons;
    private final SkillGuiIcons.Tooltip skillTooltips;
    private final boolean bedrock;
    private final MessageCatalog messages;
    private final String language;

    public SkillMenus(Player player, SkillLoadout loadout, MasterData.Snapshot masters, Set<String> allowed,
                      Function<SkillDefinition, Component> useDenial,
                      Consumer<SkillLoadout> edit, Consumer<Mutation> mutate,
                      Consumer<Consumer<List<InventoryStore.Entry>>> materials, Runnable back,
                      boolean themedItems, boolean spriteIcons, SkillGuiIcons.Tooltip skillTooltips,
                      MessageCatalog messages, String language) {
        this.player = player;
        this.loadout = loadout;
        this.masters = masters;
        this.allowed = Set.copyOf(allowed);
        this.useDenial = useDenial;
        this.edit = edit;
        this.mutate = mutate;
        this.materials = materials;
        this.back = back;
        this.bedrock = BedrockInventoryBridge.isBedrock(player);
        this.themedItems = themedItems && !bedrock;
        this.spriteIcons = spriteIcons;
        this.skillTooltips = skillTooltips;
        this.messages = messages;
        this.language = language;
    }

    public void open() {
        var previous = BedrockInventoryBridge.page(player.getOpenInventory());
        open(loadout.selectedPresetIndex());
        if (SkillInventoryOverlay.active(player) && BedrockInventoryBridge.page(player.getOpenInventory()) != previous)
            GuiSound.OPEN.play(player);
    }

    private void open(int index) {
        var menu = menu("スキルマネージャー");
        var preset = loadout.presets().get(index - 1);
        var bottom = new ArrayList<>(java.util.Collections.nCopies(36,
                ActionMenu.control(styled("panel", Material.GRAY_STAINED_GLASS_PANE, " "))));
        var controls = new java.util.HashMap<Integer, Runnable>();
        for (var option : loadout.presets()) {
            boolean selected = option.index() == loadout.selectedPresetIndex();
            var entry = button(option.unlocked() ? selected ? Material.LIME_DYE : Material.LIGHT_BLUE_DYE : Material.GRAY_DYE,
                    "プリセット " + option.index()).withAmount(option.index())
                    .withCustomName(Component.text("プリセット " + option.index(),
                            selected ? NamedTextColor.GREEN : NamedTextColor.AQUA))
                    .withLore(Component.text(option.unlocked() ? "解放済み" : "未解放",
                            option.unlocked() ? NamedTextColor.GREEN : NamedTextColor.RED));
            if (selected) entry = entry.with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            overlayButton(bottom, controls, option.index() - 1, entry, () -> open(option.index()));
        }
        overlayBind(bottom, controls, 9, preset, Slot.LEFT_CLICK, 0, "左クリック", preset.leftClick(), true);
        overlayButton(bottom, controls, 17, normalAttack(Material.STICK, true)
                        .withLore(Component.text("クリックで左クリック枠の設定を開きます", NamedTextColor.GRAY)),
                () -> picker(preset, Slot.LEFT_CLICK, 0, "左クリック", 0));
        scroll(bottom, controls, 18, 26, "パッシブ", passiveOffset, SkillLoadout.PASSIVE_SLOTS, delta -> {
            passiveOffset += delta;
            open(index);
        });
        scroll(bottom, controls, 27, 35, "アクション", activeOffset, SkillLoadout.ACTIVE_SLOTS, delta -> {
            activeOffset += delta;
            open(index);
        });
        for (int offset = 0; offset < 7; offset++) {
            int passive = passiveOffset + offset;
            if (passive < SkillLoadout.PASSIVE_SLOTS) overlayBind(bottom, controls, 19 + offset, preset, Slot.PASSIVE,
                    passive, "パッシブ " + (passive + 1), preset.passive().get(passive), passive < loadout.usablePassiveSlots(player));
            int active = activeOffset + offset;
            if (active < SkillLoadout.ACTIVE_SLOTS) overlayBind(bottom, controls, 28 + offset, preset, Slot.ACTIVE,
                    active, (active < SkillLoadout.RING_SLOTS ? "リング " : "アクティブ ") + (active + 1),
                    preset.active().get(active), active < loadout.activeSlotCount());
        }
        menu.onPlayerInventoryClick((slot, click) -> {
            if (!(click instanceof net.minestom.server.inventory.click.Click.Left)
                    && !(click instanceof net.minestom.server.inventory.click.Click.Right)) return;
            if (!player.getInventory().getCursorItem().isAir()) return;
            var action = controls.get(slot);
            if (action != null) {
                GuiSound.SELECT.play(player);
                action.run();
            }
        });
        showLibrary(menu, index);
        if (preset.unlocked() && index != loadout.selectedPresetIndex()) {
            menu.button(50, button(Material.LIME_DYE, "このプリセットを使用"), () -> edit.accept(loadout.select(index)));
        }
        if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu existing
                && SkillInventoryOverlay.active(player) && existing.refreshFrom(menu)) {
            BedrockInventoryBridge.refresh(player, existing);
            SkillInventoryOverlay.show(player, existing, bottom);
        } else if (BedrockInventoryBridge.open(player, menu) != null) {
            SkillInventoryOverlay.show(player, menu, bottom);
        }
    }

    private static void overlayButton(List<ItemStack> bottom, java.util.Map<Integer, Runnable> controls, int cell,
                                      ItemStack icon, Runnable action) {
        bottom.set(cell, ActionMenu.control(icon));
        if (action != null) controls.put(cell, action);
    }

    private static void scroll(List<ItemStack> bottom, java.util.Map<Integer, Runnable> controls,
                               int previous, int next, String label, int offset, int total, IntConsumer move) {
        boolean left = offset > 0;
        boolean right = offset + 7 < total;
        overlayButton(bottom, controls, previous, paging(label + "を左へ", "クリックで1枠移動", false, left),
                left ? () -> move.accept(-1) : null);
        overlayButton(bottom, controls, next, paging(label + "を右へ", "クリックで1枠移動", true, right),
                right ? () -> move.accept(1) : null);
    }

    private void overlayBind(List<ItemStack> bottom, java.util.Map<Integer, Runnable> controls, int cell,
                             SkillLoadout.Preset preset, Slot category, int slot, String label, String binding,
                             boolean unlocked) {
        boolean enabled = unlocked && preset.unlocked();
        var item = bindingSlotIcon(bindingIcon(binding, enabled), label, enabled);
        if (binding == null && category != Slot.LEFT_CLICK) item = item.withAmount(slot + 1);
        overlayButton(bottom, controls, cell, item, preset.unlocked() && unlocked
                ? () -> picker(preset, category, slot, label, 0) : null);
    }

    static ItemStack bindingSlotIcon(ItemStack skill, String label, boolean unlocked) {
        var lore = new ArrayList<>(skill.get(DataComponents.LORE, List.of()));
        if (!lore.isEmpty()) lore.add(Component.empty());
        lore.add(Component.text(unlocked ? "クリックで割り当て" : "枠を解放するまで設定できません", NamedTextColor.GRAY));
        var name = Component.text(label + "：", unlocked ? NamedTextColor.WHITE : NamedTextColor.DARK_GRAY)
                .append(skill.get(DataComponents.CUSTOM_NAME, Component.text("未設定")));
        return ItemAppearance.hideVanillaTooltip(skill.withCustomName(SkillGuiIcons.noItalic(name))
                .withLore(lore.stream().map(SkillGuiIcons::noItalic).toList()));
    }

    private ItemStack bindingIcon(String binding, boolean enabled) {
        if (binding == null) return button(enabled ? Material.LIGHT_GRAY_STAINED_GLASS_PANE : Material.IRON_BARS, "未設定");
        if (binding.equals(SkillLoadout.NORMAL_ATTACK))
            return normalAttack(enabled ? Material.STICK : Material.IRON_BARS, enabled);
        var learned = loadout.learned(binding);
        if (learned == null) return SkillGuiIcons.skill(binding, button(Material.BOOK, "未習得スキル"), false, null, false);
        var icon = skillIcon(learned.id(), learned);
        return enabled || icon.material() == Material.BARRIER ? icon : button(Material.IRON_BARS, "設定を保持中")
                .withCustomName(icon.get(DataComponents.CUSTOM_NAME)).withLore(icon.get(DataComponents.LORE, List.of()));
    }

    private void picker(SkillLoadout.Preset preset, Slot category, int slot, String title, int page) {
        var menu = menu(title + "の割り当て");
        var entries = loadout.skills().stream().filter(skill -> skill.learnedId() != null && allowed.contains(skill.id()))
                .filter(skill -> {
                    var definition = definition(skill.id());
                    return definition != null && (category == Slot.PASSIVE ? definition.passive() && definition.bindRequired()
                            : !definition.passive());
                }).sorted(Comparator.comparing(CharacterState.Skill::id).thenComparing(CharacterState.Skill::level)).toList();
        var selection = pickerPage(entries, category, preset.passive(), slot, page);
        for (int i = 0; i < selection.visible().size(); i++) {
            var skill = selection.visible().get(i);
            menu.button(i, skillIcon(skill.id(), skill),
                    () -> {
                        int usable = loadout.usablePassiveSlots(player);
                        if (category == Slot.PASSIVE && slot >= usable) open(preset.index());
                        else edit.accept(loadout.bind(preset.index(), category, slot, skill.learnedId().toString(), usable));
                    });
        }
        if (selection.total() == 0)
            menu.setItemStack(22, button(Material.PAPER, "割り当て可能なスキルがありません"));
        pages(menu, selection.index(), selection.total(), next -> picker(preset, category, slot, title, next),
                backIcon(Material.ENCHANTING_TABLE, "スキルマネージャー"), () -> open(preset.index()));
        menu.button(47, button(Material.BARRIER, "割り当てを解除"),
                () -> edit.accept(loadout.bind(preset.index(), category, slot, null)));
        if (category != Slot.PASSIVE) menu.button(51, normalAttack(Material.STICK, true),
                () -> edit.accept(loadout.bind(preset.index(), category, slot, SkillLoadout.NORMAL_ATTACK)));
        show(menu);
    }

    record PickerPage(int index, int total, List<CharacterState.Skill> visible) {}

    static PickerPage pickerPage(List<CharacterState.Skill> entries, Slot category, List<String> bound,
                                 int slot, int page) {
        if (category == Slot.PASSIVE) {
            String current = bound.get(slot);
            entries = entries.stream().filter(skill -> {
                String id = skill.learnedId().toString();
                return id.equals(current) || !bound.contains(id);
            }).toList();
        }
        int index = Math.clamp(page, 0, Math.max(0, Math.ceilDiv(entries.size(), PAGE_SIZE) - 1));
        int start = index * PAGE_SIZE;
        return new PickerPage(index, entries.size(), List.copyOf(entries.subList(start,
                Math.min(entries.size(), start + PAGE_SIZE))));
    }

    private record Listing(String id, CharacterState.Skill skill) {}

    private void showLibrary(ActionMenu menu, int preset) {
        var items = new ArrayList<Listing>();
        var owned = new java.util.HashSet<String>();
        for (var skill : loadout.skills()) {
            items.add(new Listing(skill.id(), skill));
            owned.add(skill.id());
        }
        allowed.stream().filter(id -> !owned.contains(id) && masters.skill(id) != null)
                .forEach(id -> items.add(new Listing(id, null)));
        items.sort(Comparator.comparing(Listing::id).thenComparingInt(item -> item.skill() == null ? 0 : item.skill().level()));
        int page = Math.clamp(libraryPage, 0, Math.max(0, Math.ceilDiv(items.size(), PAGE_SIZE) - 1));
        for (int i = page * PAGE_SIZE; i < Math.min(items.size(), (page + 1) * PAGE_SIZE); i++) {
            Listing row = items.get(i);
            menu.button(i % PAGE_SIZE, skillIcon(row.id(), row.skill()),
                    () -> details(row, () -> open(preset)));
        }
        pages(menu, page, items.size(), next -> { libraryPage = next; open(preset); },
                backIcon(Material.PLAYER_HEAD, "メニュー"), back);
    }

    private void details(Listing row, Runnable back) {
        var menu = menu("スキルの詳細");
        var skill = row.skill();
        var definition = definition(row.id());
        menu.setItemStack(13, skillIcon(row.id(), skill));
        menu.button(49, backIcon(Material.ENCHANTING_TABLE, "スキルマネージャー"), back);
        Runnable details = () -> details(row, back);
        if (definition != null && skill == null && allowed.contains(row.id())) {
            menu.button(11, ingredientButton(Material.LIME_DYE, "習得する", definition, false),
                    () -> confirm("このスキルを習得しますか", definition, new Mutation(Kind.LEARN, row.id(), null), details));
        } else if (definition != null && skill != null && skill.learnedId() != null) {
            if (skill.level() < definition.maxLevel()) menu.button(11, ingredientButton(Material.ENCHANTED_BOOK, "レベルアップ", definition, true),
                    () -> confirm("このスキルを強化しますか", definition, new Mutation(Kind.LEVEL_UP, row.id(), skill.learnedId()), details));
            if (definition.sigilSlots(skill.level()) > 0 || !skill.sigils().isEmpty()) {
                menu.button(15, button(Material.LINGERING_POTION, "シジル"),
                        () -> materials.accept(entries -> sigils(row, definition, entries, 0, details)));
            }
            menu.button(17, button(Material.GOLD_INGOT, "忘却する"),
                    () -> confirm("このスキルを忘却しますか", definition, new Mutation(Kind.FORGET, row.id(), skill.learnedId()), details));
        }
        show(menu);
    }

    private void sigils(Listing row, SkillDefinition definition, List<InventoryStore.Entry> entries, int page, Runnable back) {
        var menu = menu("シジルの装着・取り外し");
        Runnable again = () -> sigils(row, definition, entries, page, back);
        var skill = row.skill();
        var attached = skill.sigils();
        var attach = orb(entries, "SIGIL_ATTACH");
        var detach = orb(entries, "SIGIL_DETACH");
        for (int i = 0; i < Math.min(attached.size(), 9); i++) {
            var sigil = attached.get(i);
            var item = withHint(itemIcon(sigil.id()), detach == null ? "取り外し用オーブが必要です" : "クリックで取り外し");
            if (detach == null) menu.setItemStack(i, item);
            else menu.button(i, item, () -> confirm("このシジルを取り外しますか", definition,
                    new Mutation(Kind.DETACH, row.id(), skill.learnedId(), detach.id(), sigil.learnedSigilId()), again));
        }
        var idSet = definition.allowedSigils();
        var available = entries.stream().filter(entry -> idSet.contains(entry.itemId())).toList();
        int pageSize = 36;
        for (int i = page * pageSize; i < Math.min(available.size(), (page + 1) * pageSize); i++) {
            var sigil = available.get(i);
            var item = itemIcon(sigil.itemId());
            boolean equippedGroup = attached.stream().anyMatch(existing -> existing.equipGroupId().equalsIgnoreCase(sigilGroup(sigil.itemId())));
            boolean usable = attach != null && !equippedGroup && attached.size() < definition.sigilSlots(skill.level());
            int cell = 9 + i % pageSize;
            if (usable) menu.button(cell, item, () -> confirm("このシジルを装着しますか", definition,
                    new Mutation(Kind.ATTACH, row.id(), skill.learnedId(), attach.id(), sigil.id()), again));
            else menu.setItemStack(cell, withHint(item, attach == null ? "装着用オーブが必要です" : "装着できません"));
        }
        pages(menu, page, (int) Math.ceil(available.size() / (double) pageSize) * PAGE_SIZE,
                next -> sigils(row, definition, entries, next, back), backIcon(Material.BOOK, "スキルの詳細"), back);
        show(menu);
    }

    private InventoryStore.Entry orb(List<InventoryStore.Entry> entries, String effect) {
        for (var entry : entries) {
            var item = masters.item(entry.itemId());
            if (item != null && item.get("orb") instanceof JsonObject orb && orb.get("effect") instanceof JsonObject row
                    && row.has("type") && effect.equalsIgnoreCase(row.get("type").getAsString())) return entry;
        }
        return null;
    }

    private String sigilGroup(String itemId) {
        var item = masters.item(itemId);
        return item != null && item.get("sigil") instanceof JsonObject sigil && sigil.has("equipGroupId")
                ? sigil.get("equipGroupId").getAsString() : "";
    }

    private void confirm(String title, SkillDefinition definition, Mutation mutation, Runnable back) {
        var menu = menu(title);
        var confirm = switch (mutation.kind()) {
            case LEARN -> ingredientButton(Material.LIME_STAINED_GLASS_PANE, "習得する", definition, false);
            case LEVEL_UP -> ingredientButton(Material.LIME_STAINED_GLASS_PANE, "レベルアップ", definition, true);
            case FORGET -> button(Material.LIME_STAINED_GLASS_PANE, "忘却する").withLore(Component.text("割り当て済みの枠から発動できなくなります"));
            case ATTACH -> button(Material.LIME_STAINED_GLASS_PANE, "装着する").withLore(Component.text("装着用オーブとシジルを消費します"));
            case DETACH -> button(Material.LIME_STAINED_GLASS_PANE, "取り外す").withLore(Component.text("取り外し用オーブを消費します"));
        };
        menu.setItemStack(13, skillIcon(definition.id(),
                mutation.learnedId() == null ? null : loadout.learned(mutation.learnedId().toString())));
        menu.button(20, InventoryMenusPaperArt.icon("confirm", confirm),
                () -> { GuiSound.CONFIRM.play(player); mutate.accept(mutation); });
        menu.button(24, styled("cancel", Material.RED_STAINED_GLASS_PANE, "キャンセル"), back);
        show(menu);
    }

    private ItemStack ingredientButton(Material icon, String label, SkillDefinition definition, boolean levelUp) {
        var lore = new ArrayList<Component>();
        for (var material : definition.ingredients(levelUp)) {
            var master = masters.item(material.id());
            var field = master == null ? null : master.get("name");
            var name = field != null && field.isJsonPrimitive() && field.getAsJsonPrimitive().isString()
                    && !field.getAsString().isBlank()
                    ? COLORS.deserialize(field.getAsString().replace('§', '&'))
                    : messages.component(language, "P_5748");
            lore.add(ItemLoreReference.name(master, name, themedItems, bedrock)
                    .append(Component.text(" ×" + material.amount(), NamedTextColor.YELLOW)));
        }
        return SkillGuiIcons.tooltip(button(icon, label).withLore(lore), definition.id(), skillTooltips);
    }

    private SkillDefinition definition(String id) {
        var row = masters.skill(id);
        return row == null ? null : new SkillDefinition(row);
    }

    private ItemStack skillIcon(String id, CharacterState.Skill learned) {
        var row = masters.skill(id);
        if (row == null) return SkillGuiIcons.skill(id, button(Material.BARRIER, "未登録のスキル"),
                learned != null, Component.text("スキルの情報を確認できません"), spriteIcons);
        var definition = new SkillDefinition(row);
        var name = definition.name();
        if (learned != null) name = name.append(Component.text(" Lv." + learned.level(), NamedTextColor.GOLD));
        var lore = new ArrayList<Component>();
        lore.add(definition.description());
        lore.addAll(SkillPerformanceLore.rows(definition, learned, masters::item));
        var item = ItemAppearance.from(row).stack(1, true).withCustomName(name).withLore(lore);
        return SkillGuiIcons.tooltip(SkillGuiIcons.skill(id, item, learned != null, useDenial.apply(definition), spriteIcons),
                id, skillTooltips);
    }

    private ItemStack normalAttack(Material material, boolean enabled) {
        return SkillGuiIcons.tooltip(SkillGuiIcons.normalAttack(material, enabled && spriteIcons),
                SkillLoadout.NORMAL_ATTACK, enabled ? skillTooltips : SkillGuiIcons.Tooltip.NONE);
    }

    private ItemStack itemIcon(String id) {
        var row = masters.item(id);
        if (row == null || !(row.get("name") instanceof JsonPrimitive name)
                || !name.isString() || name.getAsString().isBlank()) {
            return ItemStack.of(Material.PAPER).withCustomName(messages.component(language, "P_5748"));
        }
        return ItemAppearance.displayStack(row, id, name.getAsString(), 1, false,
                themedItems, bedrock, null, masters::item, masters::characterClass);
    }

    private static ItemStack withHint(ItemStack item, String hint) {
        var lore = new ArrayList<>(item.get(DataComponents.LORE, List.of()));
        lore.add(Component.text(hint, NamedTextColor.GRAY));
        return item.withLore(lore);
    }

    private void pages(ActionMenu menu, int page, int count, IntConsumer move, ItemStack returnIcon, Runnable back) {
        int total = Math.max(1, Math.ceilDiv(count, PAGE_SIZE));
        page(menu, 45, page - 1, total, false, move);
        menu.button(49, returnIcon, back);
        page(menu, 53, page + 1, total, true, move);
    }

    private void page(ActionMenu menu, int slot, int index, int total, boolean next, IntConsumer move) {
        String label = next ? "次のページ" : "前のページ";
        boolean enabled = index >= 0 && index < total;
        var icon = paging(label + " " + (index + 1) + " / " + total, "クリック: " + label, next, enabled);
        if (enabled) menu.button(slot, icon, () -> { GuiSound.PAGE.play(player); move.accept(index); });
        else menu.setItemStack(slot, icon);
    }

    private static ItemStack paging(String label, String hint, boolean next, boolean enabled) {
        var name = enabled ? Component.text(label, NamedTextColor.AQUA)
                : Component.text("これ以上操作できません", NamedTextColor.DARK_GRAY, TextDecoration.BOLD);
        var lore = enabled ? Component.text(hint, NamedTextColor.YELLOW)
                : Component.text("移動できるページがありません", NamedTextColor.DARK_GRAY);
        return ActionMenu.control(InventoryMenusPaperArt.navigation(enabled ? next ? "next" : "previous" : "disabled",
                ItemStack.of(Material.PLAYER_HEAD).withCustomName(name).withLore(lore)));
    }

    private static ItemStack backIcon(Material icon, String destination) {
        return InventoryMenusPaperArt.navigation("back", ItemStack.of(icon)
                .withCustomName(Component.text(destination + "画面へ戻る", NamedTextColor.WHITE, TextDecoration.BOLD))
                .withLore(Component.text("クリックして戻ります", NamedTextColor.GRAY)));
    }

    private static ItemStack styled(String role, Material material, String label) {
        return InventoryMenusPaperArt.icon(role, button(material, label));
    }

    private ActionMenu menu(String title) {
        return new ActionMenu(InventoryType.CHEST_6_ROW, ChestGuiTitle.plain(Component.text(title)));
    }

    private static ItemStack button(Material material, String label) {
        return ItemStack.of(material).withCustomName(Component.text(label));
    }

    private void show(ActionMenu menu) { BedrockInventoryBridge.open(player, menu); }
}
