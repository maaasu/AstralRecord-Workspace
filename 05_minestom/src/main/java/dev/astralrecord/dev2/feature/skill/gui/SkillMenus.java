package dev.astralrecord.dev2.feature.skill.gui;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.skill.SkillLoadout;
import dev.astralrecord.dev2.feature.skill.SkillLoadout.Slot;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.dev2.shared.gui.GuiSound;
import dev.astralrecord.dev2.shared.gui.ChestGuiTitle;
import dev.astralrecord.dev2.shared.item.ItemAppearance;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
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
    private final Player player;
    private final SkillLoadout loadout;
    private final MasterData.Snapshot masters;
    private final Set<String> allowed;
    private final Consumer<SkillLoadout> edit;
    private final Consumer<Mutation> mutate;
    private final Consumer<Consumer<List<InventoryStore.Entry>>> materials;
    private final Runnable back;
    private int activeOffset;
    private int passiveOffset;
    private int libraryPage;
    private final boolean themed;

    public SkillMenus(Player player, SkillLoadout loadout, MasterData.Snapshot masters, Set<String> allowed,
                      Consumer<SkillLoadout> edit, Consumer<Mutation> mutate,
                      Consumer<Consumer<List<InventoryStore.Entry>>> materials, Runnable back) {
        this(player, loadout, masters, allowed, edit, mutate, materials, back, false);
    }

    public SkillMenus(Player player, SkillLoadout loadout, MasterData.Snapshot masters, Set<String> allowed,
                      Consumer<SkillLoadout> edit, Consumer<Mutation> mutate,
                      Consumer<Consumer<List<InventoryStore.Entry>>> materials, Runnable back, boolean themed) {
        this.player = player;
        this.loadout = loadout;
        this.masters = masters;
        this.allowed = Set.copyOf(allowed);
        this.edit = edit;
        this.mutate = mutate;
        this.materials = materials;
        this.back = back;
        this.themed = themed && !BedrockInventoryBridge.isBedrock(player);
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
                ActionMenu.control(button(Material.GRAY_STAINED_GLASS_PANE, " "))));
        var controls = new java.util.HashMap<Integer, Runnable>();
        for (var option : loadout.presets()) {
            boolean selected = option.index() == loadout.selectedPresetIndex();
            var entry = button(option.unlocked() ? selected ? Material.WRITABLE_BOOK : Material.BOOK : Material.GRAY_DYE,
                    "プリセット " + option.index()).withLore(Component.text(
                            option.unlocked() ? selected ? "使用中" : "クリックで編集" : "未解放"));
            overlayButton(bottom, controls, option.index() - 1, entry, () -> open(option.index()));
        }
        overlayBind(bottom, controls, 9, preset, Slot.LEFT_CLICK, 0, "左クリック", preset.leftClick(), true);
        overlayButton(bottom, controls, 17, button(Material.IRON_SWORD, "通常攻撃"),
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
                    passive, "パッシブ " + (passive + 1), preset.passive().get(passive), passive < loadout.passiveSlotCount());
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
        overlayButton(bottom, controls, previous,
                button(left ? Material.ARROW : Material.GRAY_DYE, label + "を左へ"), left ? () -> move.accept(-1) : null);
        overlayButton(bottom, controls, next,
                button(right ? Material.ARROW : Material.GRAY_DYE, label + "を右へ"), right ? () -> move.accept(1) : null);
    }

    private void overlayBind(List<ItemStack> bottom, java.util.Map<Integer, Runnable> controls, int cell,
                             SkillLoadout.Preset preset, Slot category, int slot, String label, String binding,
                             boolean unlocked) {
        var item = bindingSlotIcon(bindingIcon(binding), label, unlocked && preset.unlocked());
        overlayButton(bottom, controls, cell, item, preset.unlocked() && unlocked
                ? () -> picker(preset, category, slot, label, 0) : null);
    }

    static ItemStack bindingSlotIcon(ItemStack skill, String label, boolean unlocked) {
        var lore = new ArrayList<>(skill.get(DataComponents.LORE, List.of()));
        if (!lore.isEmpty()) lore.add(Component.empty());
        lore.add(Component.text(label, NamedTextColor.AQUA));
        lore.add(Component.text(unlocked ? "クリックで割り当て" : "未解放", NamedTextColor.GRAY));
        return skill.withLore(lore);
    }

    private ItemStack bindingIcon(String binding) {
        if (binding == null) return button(Material.GRAY_STAINED_GLASS_PANE, "未設定");
        if (binding.equals(SkillLoadout.NORMAL_ATTACK)) return button(Material.IRON_SWORD, "通常攻撃");
        var learned = loadout.learned(binding);
        return learned == null ? button(Material.BARRIER, "未習得のスキル") : skillIcon(learned.id(), learned);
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
                    () -> edit.accept(loadout.bind(preset.index(), category, slot, skill.learnedId().toString())));
        }
        if (selection.total() == 0)
            menu.setItemStack(22, button(Material.PAPER, "割り当て可能なスキルがありません"));
        pages(menu, selection.index(), selection.total(), next -> picker(preset, category, slot, title, next),
                () -> open(preset.index()));
        menu.button(47, button(Material.BARRIER, "割り当てを解除"),
                () -> edit.accept(loadout.bind(preset.index(), category, slot, null)));
        if (category != Slot.PASSIVE) menu.button(51, button(Material.IRON_SWORD, "通常攻撃"),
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
        pages(menu, page, items.size(), next -> { libraryPage = next; open(preset); }, back);
    }

    private void details(Listing row, Runnable back) {
        var menu = menu("スキルの詳細");
        var skill = row.skill();
        var definition = definition(row.id());
        menu.setItemStack(13, skillIcon(row.id(), skill));
        menu.button(49, button(Material.ARROW, "戻る"), back);
        Runnable details = () -> details(row, back);
        if (definition != null && skill == null && allowed.contains(row.id())) {
            menu.button(11, ingredientButton(Material.LIME_DYE, "習得する", definition, false),
                    () -> confirm("このスキルを習得しますか", definition, new Mutation(Kind.LEARN, row.id(), null), details));
        } else if (definition != null && skill != null && skill.learnedId() != null) {
            if (skill.level() < definition.maxLevel()) menu.button(11, ingredientButton(Material.EXPERIENCE_BOTTLE, "強化する", definition, true),
                    () -> confirm("このスキルを強化しますか", definition, new Mutation(Kind.LEVEL_UP, row.id(), skill.learnedId()), details));
            if (definition.sigilSlots(skill.level()) > 0 || !skill.sigils().isEmpty()) {
                menu.button(15, button(Material.LINGERING_POTION, "シジル"),
                        () -> materials.accept(entries -> sigils(row, definition, entries, 0, details)));
            }
            menu.button(17, button(Material.BARRIER, "忘却する"),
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
                next -> sigils(row, definition, entries, next, back), back);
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
            case LEARN -> ingredientButton(Material.LIME_DYE, "習得する", definition, false);
            case LEVEL_UP -> ingredientButton(Material.LIME_DYE, "強化する", definition, true);
            case FORGET -> button(Material.RED_DYE, "忘却する").withLore(Component.text("割り当て済みの枠から発動できなくなります"));
            case ATTACH -> button(Material.LIME_DYE, "装着する").withLore(Component.text("装着用オーブとシジルを消費します"));
            case DETACH -> button(Material.LIME_DYE, "取り外す").withLore(Component.text("取り外し用オーブを消費します"));
        };
        menu.setItemStack(13, skillIcon(definition.id(), null));
        menu.button(20, confirm, () -> { GuiSound.CONFIRM.play(player); mutate.accept(mutation); });
        menu.button(24, button(Material.BARRIER, "キャンセル"), back);
        show(menu);
    }

    private ItemStack ingredientButton(Material icon, String label, SkillDefinition definition, boolean levelUp) {
        var lore = new ArrayList<Component>();
        for (var material : definition.ingredients(levelUp)) {
            var item = itemIcon(material.id());
            var name = item.get(net.minestom.server.component.DataComponents.CUSTOM_NAME);
            lore.add((name == null ? Component.text(material.id()) : name).append(Component.text(" ×" + material.amount())));
        }
        return button(icon, label).withLore(lore);
    }

    private SkillDefinition definition(String id) {
        var row = masters.skill(id);
        return row == null ? null : new SkillDefinition(row);
    }

    private ItemStack skillIcon(String id, CharacterState.Skill learned) {
        int level = learned == null ? 0 : learned.level();
        var row = masters.skill(id);
        if (row == null) return button(Material.BARRIER, id);
        var definition = new SkillDefinition(row);
        var item = ItemAppearance.from(row).stack(1, true).withCustomName(definition.name());
        var lore = new ArrayList<Component>();
        lore.add(Component.text(level == 0 ? "未習得" : "Lv." + level, NamedTextColor.AQUA));
        lore.add(definition.description());
        lore.addAll(SkillPerformanceLore.rows(definition, learned, masters::item));
        if (!allowed.contains(id)) lore.add(Component.text("現在の職業・スキルツリー・装備では使用できません", NamedTextColor.RED));
        return item.withLore(lore);
    }

    private ItemStack itemIcon(String id) {
        var row = masters.item(id);
        if (row == null || !row.has("name")) return button(Material.PAPER, id);
        return ItemAppearance.displayStack(row, id, row.get("name").getAsString(), 1, false,
                themed, BedrockInventoryBridge.isBedrock(player), null, masters::item, masters::characterClass);
    }

    private static ItemStack withHint(ItemStack item, String hint) {
        var lore = new ArrayList<>(item.get(DataComponents.LORE, List.of()));
        lore.add(Component.text(hint, NamedTextColor.GRAY));
        return item.withLore(lore);
    }

    private void pages(ActionMenu menu, int page, int count, IntConsumer move, Runnable back) {
        if (page > 0) menu.button(45, button(Material.ARROW, "前のページ"), () -> { GuiSound.PAGE.play(player); move.accept(page - 1); });
        menu.button(49, button(Material.ARROW, "戻る"), back);
        if ((page + 1) * PAGE_SIZE < count) menu.button(53, button(Material.ARROW, "次のページ"), () -> { GuiSound.PAGE.play(player); move.accept(page + 1); });
    }

    private ActionMenu menu(String title) {
        return new ActionMenu(InventoryType.CHEST_6_ROW, ChestGuiTitle.plain(Component.text(title)));
    }

    private static ItemStack button(Material material, String label) {
        return ItemStack.of(material).withCustomName(Component.text(label));
    }

    private void show(ActionMenu menu) { BedrockInventoryBridge.open(player, menu); }
}
