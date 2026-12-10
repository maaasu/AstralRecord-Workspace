package dev.astralrecord.server.feature.skill.gui;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import dev.astralrecord.server.feature.skill.SkillLoadout;
import dev.astralrecord.server.feature.skill.SkillLoadout.Slot;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.ChestGuiTitle;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.item.ItemLoreReference;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** プリセット、スキル個体とシジルに対する操作を、確定した保存状態から描画する。 */
public final class SkillMenus {
    public enum Kind { LEARN, LEVEL_UP, FORGET, ATTACH, DETACH }

    public record Mutation(Kind kind, String skillId, UUID learnedId, UUID orbEntry, UUID sigil) {
        Mutation(Kind kind, String skillId, UUID learnedId) { this(kind, skillId, learnedId, null, null); }
    }

    /** 保存・再描画をまたいでページ位置とスクロール位置を維持する。 */
    public static final class ViewState {
        int activeOffset;
        int passiveOffset;
        int libraryPage;
    }

    private record SelectedSlot(Slot category, int slot, String label) {}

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
    private final ViewState viewState;
    private final Map<String, Long> ownedItems;
    private final boolean themedItems;
    private final boolean spriteIcons;
    private final SkillGuiIcons.Tooltip skillTooltips;
    private final boolean bedrock;
    private final MessageCatalog messages;
    private final String language;
    private SelectedSlot selectedSlot;

    public SkillMenus(Player player, SkillLoadout loadout, MasterData.Snapshot masters, Set<String> allowed,
                      Function<SkillDefinition, Component> useDenial,
                      Consumer<SkillLoadout> edit, Consumer<Mutation> mutate,
                      Consumer<Consumer<List<InventoryStore.Entry>>> materials, Runnable back,
                      boolean themedItems, boolean spriteIcons, SkillGuiIcons.Tooltip skillTooltips,
                      MessageCatalog messages, String language) {
        this(player, loadout, masters, allowed, useDenial, edit, mutate, materials, back,
                new ViewState(), Map.of(), themedItems, spriteIcons, skillTooltips, messages, language);
    }

    public SkillMenus(Player player, SkillLoadout loadout, MasterData.Snapshot masters, Set<String> allowed,
                      Function<SkillDefinition, Component> useDenial,
                      Consumer<SkillLoadout> edit, Consumer<Mutation> mutate,
                      Consumer<Consumer<List<InventoryStore.Entry>>> materials, Runnable back,
                      ViewState viewState, Map<String, Long> ownedItems,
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
        this.viewState = viewState == null ? new ViewState() : viewState;
        this.ownedItems = ownedItems == null ? Map.of() : ownedItems;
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
        int clamped = Math.clamp(index - 1, 0, Math.max(0, loadout.presets().size() - 1));
        var preset = loadout.presets().get(clamped);
        var items = buildLibraryListings(preset);
        int totalPages = Math.max(1, Math.ceilDiv(items.size(), PAGE_SIZE));
        int page = Math.clamp(viewState.libraryPage, 0, totalPages - 1);
        viewState.libraryPage = page;

        String titleText = totalPages > 1
                ? "スキルマネージャー " + (page + 1) + "/" + totalPages
                : "スキルマネージャー";
        var menu = menu(InventoryType.CHEST_6_ROW, titleText);
        fill(menu);

        var bottom = new ArrayList<>(java.util.Collections.nCopies(36, fillerPane()));
        var controls = new HashMap<Integer, Runnable>();

        for (var option : loadout.presets()) {
            boolean selected = option.index() == loadout.selectedPresetIndex();
            var entry = button(option.unlocked() ? (selected ? Material.LIME_DYE : Material.LIGHT_BLUE_DYE) : Material.GRAY_DYE,
                    "プリセット " + option.index())
                    .withAmount(option.index())
                    .withCustomName(Component.text("プリセット " + option.index(),
                            !option.unlocked() ? NamedTextColor.GRAY : selected ? NamedTextColor.GREEN : NamedTextColor.AQUA))
                    .withLore(List.of(
                            Component.text(!option.unlocked() ? "未解放" : selected ? "使用中" : "解放済み",
                                    !option.unlocked() ? NamedTextColor.RED : selected ? NamedTextColor.GREEN : NamedTextColor.AQUA),
                            Component.text(option.unlocked()
                                    ? (selected ? "現在選択中のプリセットです" : "クリックでこのプリセットに切り替え")
                                    : "解放条件を満たすと使用できます", NamedTextColor.GRAY)));
            if (selected) entry = entry.with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            overlayButton(bottom, controls, option.index() - 1, entry, () -> {
                if (!option.unlocked()) {
                    GuiSound.DENY.play(player);
                    return;
                }
                if (option.index() == loadout.selectedPresetIndex()) {
                    GuiSound.SELECT.play(player);
                    return;
                }
                selectedSlot = null;
                GuiSound.TOGGLE.play(player);
                edit.accept(loadout.select(option.index()));
            });
        }

        overlayBind(bottom, controls, 9, preset, Slot.LEFT_CLICK, 0, "左クリック", preset.leftClick(), true);

        // スロット17: 武器通常攻撃の割り当て（旧Paper版と同等の挙動、未解放プリセットでのクラッシュを防止）
        String normalHint = selectedSlot != null && selectedSlot.category() != Slot.PASSIVE
                ? "クリックで「" + selectedSlot.label() + "」に武器通常攻撃を設定"
                : "クリックで左クリック枠に武器通常攻撃を設定";
        overlayButton(bottom, controls, 17, normalAttack(Material.STICK, true)
                        .withLore(Component.text(normalHint, NamedTextColor.GRAY)),
                () -> {
                    if (!preset.unlocked()) {
                        GuiSound.DENY.play(player);
                        return;
                    }
                    Slot targetCat = selectedSlot != null && selectedSlot.category() != Slot.PASSIVE
                            ? selectedSlot.category() : Slot.LEFT_CLICK;
                    int targetIdx = selectedSlot != null && selectedSlot.category() != Slot.PASSIVE
                            ? selectedSlot.slot() : 0;
                    String current = targetCat == Slot.LEFT_CLICK ? preset.leftClick() : preset.active().get(targetIdx);
                    if (SkillLoadout.NORMAL_ATTACK.equals(current)) {
                        selectedSlot = null;
                        GuiSound.SELECT.play(player);
                        open(index);
                        return;
                    }
                    selectedSlot = null;
                    GuiSound.TOGGLE.play(player);
                    edit.accept(loadout.bind(preset.index(), targetCat, targetIdx, SkillLoadout.NORMAL_ATTACK));
                });

        scroll(bottom, controls, 18, 26, "パッシブスロット", viewState.passiveOffset, SkillLoadout.PASSIVE_SLOTS, delta -> {
            viewState.passiveOffset = Math.clamp(viewState.passiveOffset + delta, 0, SkillLoadout.PASSIVE_SLOTS - 7);
            GuiSound.PAGE.play(player);
            open(index);
        });
        scroll(bottom, controls, 27, 35, "アクションスロット", viewState.activeOffset, SkillLoadout.ACTIVE_SLOTS, delta -> {
            viewState.activeOffset = Math.clamp(viewState.activeOffset + delta, 0, SkillLoadout.ACTIVE_SLOTS - 7);
            GuiSound.PAGE.play(player);
            open(index);
        });

        for (int offset = 0; offset < 7; offset++) {
            int passive = viewState.passiveOffset + offset;
            if (passive < SkillLoadout.PASSIVE_SLOTS) {
                overlayBind(bottom, controls, 19 + offset, preset, Slot.PASSIVE, passive,
                        "パッシブスロット " + (passive + 1), preset.passive().get(passive),
                        passive < loadout.usablePassiveSlots(player));
            }
            int active = viewState.activeOffset + offset;
            if (active < SkillLoadout.ACTIVE_SLOTS) {
                overlayBind(bottom, controls, 28 + offset, preset, Slot.ACTIVE, active,
                        "アクションスロット " + (active + 1), preset.active().get(active),
                        active < loadout.activeSlotCount());
            }
        }

        menu.onPlayerInventoryClick((slot, click) -> {
            if (!(click instanceof Click.Left)) {
                GuiSound.DENY.play(player);
                return;
            }
            if (!player.getInventory().getCursorItem().isAir()) return;
            var action = controls.get(slot);
            if (action != null) action.run();
            else GuiSound.DENY.play(player);
        });

        renderLibrary(menu, preset, items, page);

        if (selectedSlot != null) {
            menu.button(47, ActionMenu.control(styled("cancel", Material.BARRIER, "割り当て選択を解除")
                    .withCustomName(Component.text("割り当て選択を解除", NamedTextColor.RED, TextDecoration.BOLD))
                    .withLore(Component.text("選択中: " + selectedSlot.label(), NamedTextColor.YELLOW),
                            Component.text("クリックで通常表示に戻ります", NamedTextColor.GRAY))),
                    () -> {
                        selectedSlot = null;
                        GuiSound.SELECT.play(player);
                        open(index);
                    });
        }

        // スロット50: 性能内訳（旧Paper版と同等）
        menu.button(50, ActionMenu.control(InventoryMenusPaperArt.icon("guide",
                button(Material.KNOWLEDGE_BOOK, "性能内訳")
                        .withCustomName(Component.text("性能内訳", NamedTextColor.AQUA, TextDecoration.BOLD))
                        .withLore(Component.text("習得済みスキルと通常攻撃の性能を確認します", NamedTextColor.GRAY)))),
                () -> {
                    selectedSlot = null;
                    GuiSound.SELECT.play(player);
                    performanceList(0, () -> open(index));
                });

        if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu existing
                && SkillInventoryOverlay.active(player) && existing.refreshFrom(menu)) {
            BedrockInventoryBridge.refresh(player, existing);
            SkillInventoryOverlay.show(player, existing, bottom);
        } else if (BedrockInventoryBridge.open(player, menu) != null) {
            SkillInventoryOverlay.show(player, menu, bottom);
        }
    }

    private static void overlayButton(List<ItemStack> bottom, Map<Integer, Runnable> controls, int cell,
                                      ItemStack icon, Runnable action) {
        bottom.set(cell, ActionMenu.control(icon));
        if (action != null) controls.put(cell, action);
    }

    private void scroll(List<ItemStack> bottom, Map<Integer, Runnable> controls,
                        int previous, int next, String label, int offset, int total, IntConsumer move) {
        boolean left = offset > 0;
        boolean right = offset + 7 < total;
        overlayButton(bottom, controls, previous, paging(label + "を左へ", "クリックで1枠移動", false, left),
                left ? () -> move.accept(-1) : () -> GuiSound.DENY.play(player));
        overlayButton(bottom, controls, next, paging(label + "を右へ", "クリックで1枠移動", true, right),
                right ? () -> move.accept(1) : () -> GuiSound.DENY.play(player));
    }

    private void overlayBind(List<ItemStack> bottom, Map<Integer, Runnable> controls, int cell,
                             SkillLoadout.Preset preset, Slot category, int slot, String label, String binding,
                             boolean unlocked) {
        boolean enabled = unlocked && preset.unlocked();
        boolean isSelected = selectedSlot != null && selectedSlot.category() == category && selectedSlot.slot() == slot;
        var item = bindingSlotIcon(bindingIcon(binding, enabled), label, category, slot, binding != null, enabled, isSelected);
        if (binding == null && category != Slot.LEFT_CLICK) item = item.withAmount(slot + 1);
        if (isSelected) item = item.with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);

        Runnable action;
        if (binding != null && preset.unlocked()) {
            // 割り当て済みの枠（上限超過枠を含む）はクリックで即時解除できる
            action = () -> {
                selectedSlot = null;
                GuiSound.TOGGLE.play(player);
                edit.accept(loadout.bind(preset.index(), category, slot, null));
            };
        } else if (enabled) {
            // 空き枠はクリックで選択モードに入り、上段スキルクリックで直接割り当て
            action = () -> {
                if (isSelected) {
                    selectedSlot = null;
                    GuiSound.SELECT.play(player);
                } else {
                    selectedSlot = new SelectedSlot(category, slot, label);
                    viewState.libraryPage = 0;
                    GuiSound.TOGGLE.play(player);
                }
                open(preset.index());
            };
        } else {
            action = () -> GuiSound.DENY.play(player);
        }
        overlayButton(bottom, controls, cell, item, action);
    }

    static ItemStack bindingSlotIcon(ItemStack skill, String label, Slot category, int slot,
                                     boolean hasBinding, boolean unlocked, boolean selected) {
        var lore = new ArrayList<>(skill.get(DataComponents.LORE, List.of()));
        if (category == Slot.ACTIVE) {
            boolean inRing = slot < SkillLoadout.RING_SLOTS;
            lore.add(Component.text("アクションリング: " + (inRing ? "表示" : "非表示"),
                    inRing ? NamedTextColor.AQUA : NamedTextColor.DARK_GRAY));
        }
        if (!lore.isEmpty()) lore.add(Component.empty());
        if (selected) {
            lore.add(Component.text("選択中：上段のスキルをクリックして割り当て", NamedTextColor.GREEN));
            lore.add(Component.text("もう一度クリックで選択解除", NamedTextColor.GRAY));
        } else if (hasBinding) {
            lore.add(Component.text(unlocked ? "クリックで割り当てを解除" : "枠の上限超過中：クリックで割り当てを解除",
                    unlocked ? NamedTextColor.YELLOW : NamedTextColor.RED));
        } else {
            lore.add(Component.text(unlocked ? "クリックでこの枠を選択して割り当て" : "枠を解放するまで設定できません",
                    unlocked ? NamedTextColor.GRAY : NamedTextColor.DARK_GRAY));
        }
        Component prefix = Component.text(label + "：",
                selected ? NamedTextColor.GREEN : unlocked ? NamedTextColor.WHITE : NamedTextColor.DARK_GRAY);
        ItemStack renamed = SkillGuiIcons.prependSlotLabel(skill, prefix);
        return ItemAppearance.hideVanillaTooltip(renamed.withLore(lore.stream().map(SkillGuiIcons::noItalic).toList()));
    }

    private ItemStack bindingIcon(String binding, boolean enabled) {
        if (binding == null) return button(enabled ? Material.LIGHT_GRAY_STAINED_GLASS_PANE : Material.IRON_BARS, "未設定");
        if (binding.equals(SkillLoadout.NORMAL_ATTACK))
            return normalAttack(enabled ? Material.STICK : Material.IRON_BARS, enabled);
        var learned = loadout.learned(binding);
        if (learned == null) return SkillGuiIcons.skill(binding, button(Material.BOOK, "未習得スキル"), false, null, false);
        var icon = skillIcon(learned.id(), learned, true);
        if (enabled || icon.material() == Material.BARRIER) return icon;
        ItemStack locked = button(Material.IRON_BARS, "設定を保持中")
                .withCustomName(icon.get(DataComponents.CUSTOM_NAME))
                .withLore(icon.get(DataComponents.LORE, List.of()));
        return SkillGuiIcons.copyTooltipStyle(icon, locked);
    }

    private record Listing(String id, CharacterState.Skill skill) {}

    private List<Listing> buildLibraryListings(SkillLoadout.Preset preset) {
        if (selectedSlot != null) {
            Slot cat = selectedSlot.category();
            int targetSlot = selectedSlot.slot();
            String current = cat == Slot.PASSIVE ? preset.passive().get(targetSlot) : null;
            return loadout.skills().stream()
                    .filter(skill -> skill.learnedId() != null)
                    .filter(skill -> {
                        var def = definition(skill.id());
                        if (def == null) return false;
                        if (cat == Slot.PASSIVE) {
                            if (!def.passive() || !def.bindRequired()) return false;
                            String lid = skill.learnedId().toString();
                            return lid.equals(current) || !preset.passive().contains(lid);
                        }
                        return !def.passive();
                    })
                    .sorted(Comparator.comparing((CharacterState.Skill s) -> allowed.contains(s.id()) ? 0 : 1)
                            .thenComparing(s -> sortName(s.id()), String.CASE_INSENSITIVE_ORDER)
                            .thenComparingInt(CharacterState.Skill::level))
                    .map(skill -> new Listing(skill.id(), skill))
                    .toList();
        }
        var items = new ArrayList<Listing>();
        var owned = new HashSet<String>();
        for (var skill : loadout.skills()) {
            items.add(new Listing(skill.id(), skill));
            owned.add(skill.id());
        }
        allowed.stream().filter(id -> !owned.contains(id) && masters.skill(id) != null)
                .forEach(id -> items.add(new Listing(id, null)));
        items.sort(Comparator.comparingInt(this::listingBucket)
                .thenComparing(item -> sortName(item.id()), String.CASE_INSENSITIVE_ORDER)
                .thenComparingInt(item -> item.skill() == null ? 0 : item.skill().level()));
        return items;
    }

    private int listingBucket(Listing item) {
        if (item.skill() != null) return allowed.contains(item.id()) ? 0 : 1;
        return 2;
    }

    private String sortName(String id) {
        var def = definition(id);
        return def == null ? id : def.plainName();
    }

    private void renderLibrary(ActionMenu menu, SkillLoadout.Preset preset, List<Listing> items, int page) {
        int start = page * PAGE_SIZE;
        int end = Math.min(items.size(), start + PAGE_SIZE);
        for (int i = start; i < end; i++) {
            Listing row = items.get(i);
            if (selectedSlot != null) {
                var target = selectedSlot;
                ItemStack icon = withHint(skillIcon(row.id(), row.skill(), false),
                        "クリックで「" + target.label() + "」に割り当て", NamedTextColor.GREEN);
                menu.button(i - start, icon, () -> {
                    if (!preset.unlocked() || row.skill() == null || row.skill().learnedId() == null) {
                        GuiSound.DENY.play(player);
                        return;
                    }
                    String bindingId = row.skill().learnedId().toString();
                    int usable = loadout.usablePassiveSlots(player);
                    if (target.category() == Slot.PASSIVE && target.slot() >= usable) {
                        selectedSlot = null;
                        GuiSound.DENY.play(player);
                        open(preset.index());
                        return;
                    }
                    var proposal = loadout.bind(preset.index(), target.category(), target.slot(), bindingId, usable);
                    selectedSlot = null;
                    if (proposal == loadout) {
                        GuiSound.SELECT.play(player);
                        open(preset.index());
                        return;
                    }
                    GuiSound.TOGGLE.play(player);
                    edit.accept(proposal);
                });
            } else {
                ItemStack icon = withHint(skillIcon(row.id(), row.skill(), false),
                        row.skill() == null ? "クリックで詳細・習得を確認" : "クリックで詳細・強化・管理を開く", NamedTextColor.YELLOW);
                menu.button(i - start, icon, () -> {
                    GuiSound.SELECT.play(player);
                    details(row, () -> open(preset.index()));
                });
            }
        }
        if (items.isEmpty()) {
            menu.setItemStack(22, ActionMenu.control(button(Material.PAPER,
                    selectedSlot != null ? "この枠に割り当て可能なスキルがありません" : "表示できるスキルがありません")
                    .withCustomName(Component.text(
                            selectedSlot != null ? "この枠に割り当て可能なスキルがありません" : "表示できるスキルがありません",
                            NamedTextColor.GRAY))));
        }
        pages(menu, page, items.size(), next -> {
            viewState.libraryPage = next;
            open(preset.index());
        }, backIcon(Material.PLAYER_HEAD, "メニュー"), () -> {
            GuiSound.SELECT.play(player);
            back.run();
        });
    }

    private void details(Listing row, Runnable back) {
        var menu = menu(InventoryType.CHEST_3_ROW, "スキルの詳細");
        fill(menu);
        var skill = row.skill();
        var definition = definition(row.id());
        menu.setItemStack(13, skillIcon(row.id(), skill, false));
        menu.button(22, backIcon(Material.ENCHANTING_TABLE, "スキルマネージャー"), () -> {
            GuiSound.SELECT.play(player);
            back.run();
        });
        Runnable reopen = () -> details(row, back);
        if (definition != null && skill == null && allowed.contains(row.id())) {
            menu.button(11, ingredientButton(Material.LIME_DYE, "習得する", definition, null, false),
                    () -> {
                        GuiSound.SELECT.play(player);
                        confirm("このスキルを習得しますか", definition, new Mutation(Kind.LEARN, row.id(), null), reopen);
                    });
        } else if (definition != null && skill != null && skill.learnedId() != null) {
            if (skill.level() < definition.maxLevel()) {
                menu.button(11, ingredientButton(Material.ENCHANTED_BOOK, "レベルアップ", definition, skill, true),
                        () -> {
                            GuiSound.SELECT.play(player);
                            confirm("このスキルを強化しますか", definition,
                                    new Mutation(Kind.LEVEL_UP, row.id(), skill.learnedId()), reopen);
                        });
            } else {
                menu.setItemStack(11, ActionMenu.control(button(Material.NETHER_STAR, "最大レベル到達")
                        .withCustomName(Component.text("最大レベル到達", NamedTextColor.GOLD, TextDecoration.BOLD))
                        .withLore(Component.text("これ以上レベルアップできません", NamedTextColor.GRAY))));
            }
            int sigilMax = definition.sigilSlots(skill.level());
            if (sigilMax > 0 || !skill.sigils().isEmpty()) {
                var sigilLore = new ArrayList<Component>();
                sigilLore.add(Component.text("装着枠: " + skill.sigils().size() + " / " + sigilMax, NamedTextColor.AQUA));
                nextSigilUnlock(definition, skill.level()).ifPresent(next ->
                        sigilLore.add(Component.text("次の枠解放: Lv." + next.level() + "（計 " + next.slots() + " 枠）", NamedTextColor.GRAY)));
                sigilLore.add(Component.text("クリックでシジルの装着・取り外しを開きます", NamedTextColor.YELLOW));
                menu.button(15, ActionMenu.control(button(Material.LINGERING_POTION, "シジル管理")
                        .withCustomName(Component.text("シジル管理", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD))
                        .withLore(sigilLore)),
                        () -> {
                            GuiSound.SELECT.play(player);
                            materials.accept(entries -> sigils(row, definition, entries, 0, reopen));
                        });
            }
            menu.button(17, ActionMenu.control(button(Material.GOLD_INGOT, "忘却する")
                    .withCustomName(Component.text("忘却する", NamedTextColor.RED, TextDecoration.BOLD))
                    .withLore(Component.text("このスキルを未習得状態に戻します", NamedTextColor.GRAY),
                            Component.text("※使用した素材・装着中シジルは返却されません", NamedTextColor.RED))),
                    () -> {
                        GuiSound.SELECT.play(player);
                        confirm("このスキルを忘却しますか", definition,
                                new Mutation(Kind.FORGET, row.id(), skill.learnedId()), reopen);
                    });
        }
        show(menu);
    }

    private void sigils(Listing row, SkillDefinition definition, List<InventoryStore.Entry> entries, int page, Runnable back) {
        var menu = menu(InventoryType.CHEST_6_ROW, "シジルの装着・取り外し");
        fill(menu);
        Runnable refresh = () -> materials.accept(fresh -> sigils(row, definition, fresh, page, back));
        var skill = row.skill();
        var attached = skill.sigils();
        int maxSlots = definition.sigilSlots(skill.level());
        var attach = orb(entries, "SIGIL_ATTACH");
        var detach = orb(entries, "SIGIL_DETACH");

        for (int i = 0; i < 9; i++) {
            if (i < attached.size()) {
                var sigil = attached.get(i);
                var item = withHint(itemIcon(sigil.id()),
                        detach == null ? "取り外し用オーブが必要です" : "クリックで取り外し",
                        detach == null ? NamedTextColor.RED : NamedTextColor.YELLOW);
                if (detach == null) menu.setItemStack(i, ActionMenu.control(item));
                else menu.button(i, item, () -> {
                    GuiSound.SELECT.play(player);
                    confirm("このシジルを取り外しますか", definition,
                            new Mutation(Kind.DETACH, row.id(), skill.learnedId(), detach.id(), sigil.learnedSigilId()), refresh);
                });
            } else if (i < maxSlots) {
                menu.setItemStack(i, ActionMenu.control(button(Material.LIGHT_GRAY_STAINED_GLASS_PANE, "空きシジル枠")
                        .withCustomName(Component.text("空きシジル枠 " + (i + 1), NamedTextColor.AQUA))
                        .withLore(Component.text("下段のシジルをクリックして装着できます", NamedTextColor.GRAY))));
            }
        }

        var idSet = definition.allowedSigils();
        var available = entries.stream().filter(entry -> idSet.contains(entry.itemId())).toList();
        int pageSize = 36;
        int totalPages = Math.max(1, Math.ceilDiv(available.size(), pageSize));
        int shownPage = Math.clamp(page, 0, totalPages - 1);
        for (int i = shownPage * pageSize; i < Math.min(available.size(), (shownPage + 1) * pageSize); i++) {
            var sigil = available.get(i);
            var item = itemIcon(sigil.itemId());
            String group = sigilGroup(sigil.itemId());
            boolean equippedGroup = !group.isEmpty() && attached.stream()
                    .anyMatch(existing -> existing.equipGroupId().equalsIgnoreCase(group));
            boolean full = attached.size() >= maxSlots;
            int cell = 9 + (i % pageSize);
            if (attach == null) {
                menu.setItemStack(cell, ActionMenu.control(withHint(item, "装着用オーブが必要です", NamedTextColor.RED)));
            } else if (full) {
                menu.setItemStack(cell, ActionMenu.control(withHint(item, "シジル枠が満杯です（" + attached.size() + "/" + maxSlots + "）", NamedTextColor.RED)));
            } else if (equippedGroup) {
                menu.setItemStack(cell, ActionMenu.control(withHint(item, "同じグループのシジルが装着済みです", NamedTextColor.RED)));
            } else {
                menu.button(cell, withHint(item, "クリックで装着（装着用オーブを消費）", NamedTextColor.GREEN), () -> {
                    GuiSound.SELECT.play(player);
                    confirm("このシジルを装着しますか", definition,
                            new Mutation(Kind.ATTACH, row.id(), skill.learnedId(), attach.id(), sigil.id()), refresh);
                });
            }
        }

        menu.setItemStack(47, ActionMenu.control(button(Material.BOOK, "シジル枠情報")
                .withCustomName(Component.text("装着枠: " + attached.size() + " / " + maxSlots, NamedTextColor.AQUA))
                .withLore(Component.text("装着用オーブ: " + (attach != null ? "所持" : "未所持"),
                                attach != null ? NamedTextColor.GREEN : NamedTextColor.RED),
                        Component.text("取り外し用オーブ: " + (detach != null ? "所持" : "未所持"),
                                detach != null ? NamedTextColor.GREEN : NamedTextColor.RED))));

        pages(menu, shownPage, totalPages * PAGE_SIZE,
                next -> sigils(row, definition, entries, next, back),
                backIcon(Material.BOOK, "スキルの詳細"), () -> {
                    GuiSound.SELECT.play(player);
                    back.run();
                });
        show(menu);
    }

    private void performanceList(int page, Runnable back) {
        var learned = loadout.skills().stream()
                .filter(s -> masters.skill(s.id()) != null)
                .sorted(Comparator.comparing((CharacterState.Skill s) -> sortName(s.id()), String.CASE_INSENSITIVE_ORDER)
                        .thenComparingInt(CharacterState.Skill::level))
                .toList();
        int totalPages = Math.max(1, Math.ceilDiv(learned.size(), PAGE_SIZE));
        int shown = Math.clamp(page, 0, totalPages - 1);
        var menu = menu(InventoryType.CHEST_6_ROW, totalPages > 1 ? "性能内訳 " + (shown + 1) + "/" + totalPages : "性能内訳");
        fill(menu);
        for (int i = shown * PAGE_SIZE; i < Math.min(learned.size(), (shown + 1) * PAGE_SIZE); i++) {
            var skill = learned.get(i);
            var def = definition(skill.id());
            if (def == null) continue;
            ItemStack card = withHint(skillIcon(skill.id(), skill, false), "クリックで性能内訳を確認", NamedTextColor.AQUA);
            menu.button(i - shown * PAGE_SIZE, card, () -> {
                GuiSound.SELECT.play(player);
                performanceDetail(def, skill, () -> performanceList(shown, back));
            });
        }
        if (learned.isEmpty()) {
            menu.setItemStack(22, ActionMenu.control(button(Material.PAPER, "習得済みのスキルがありません")
                    .withCustomName(Component.text("習得済みのスキルがありません", NamedTextColor.GRAY))));
        }
        menu.setItemStack(51, ActionMenu.control(normalAttack(Material.STICK, true)
                .withLore(Component.text("装備中メイン武器の通常攻撃を行います", NamedTextColor.GRAY),
                        Component.text("アクションスロットまたは左クリック枠に設定できます", NamedTextColor.GRAY))));
        pages(menu, shown, learned.size(), next -> performanceList(next, back),
                backIcon(Material.ENCHANTING_TABLE, "スキルマネージャー"), () -> {
                    GuiSound.SELECT.play(player);
                    back.run();
                });
        show(menu);
    }

    private void performanceDetail(SkillDefinition definition, CharacterState.Skill learned, Runnable back) {
        var menu = menu(InventoryType.CHEST_3_ROW, "性能内訳：" + definition.plainName());
        fill(menu);
        var metricLore = new ArrayList<>(SkillPerformanceLore.rows(definition, learned, masters::item));
        var diffLore = SkillPerformanceLore.levelUpDiff(definition, learned, masters::item);
        if (!diffLore.isEmpty()) {
            metricLore.add(Component.empty());
            metricLore.add(Component.text("次レベルの変化", NamedTextColor.AQUA));
            metricLore.addAll(diffLore);
        }
        if (metricLore.isEmpty()) metricLore.add(Component.text("パッシブ／発動コストなし", NamedTextColor.GRAY));
        menu.setItemStack(11, ActionMenu.control(button(Material.COMPARATOR, "発動性能")
                .withCustomName(Component.text("発動性能", NamedTextColor.GOLD, TextDecoration.BOLD))
                .withLore(metricLore)));

        menu.setItemStack(13, skillIcon(definition.id(), learned, false));

        var condLore = new ArrayList<Component>();
        condLore.add(Component.text("種別: " + kindLabel(definition.kind()), NamedTextColor.WHITE));
        condLore.add(Component.text("必要レベル: Lv." + definition.requiredLevel(), NamedTextColor.YELLOW));
        if (!definition.requiredClasses().isEmpty()) {
            for (var req : definition.requiredClasses()) {
                String className = resolveClassName(req.classId());
                condLore.add(Component.text("必要職業: " + className + " Lv." + req.level(), NamedTextColor.AQUA));
            }
        }
        if (!definition.requiredStatuses().isEmpty()) {
            for (var req : definition.requiredStatuses()) {
                String statusName = dev.astralrecord.server.shared.item.ItemTooltip.statusLabel(req.status());
                String valueText = dev.astralrecord.server.shared.item.ItemTooltip.formatStatusValue(req.status(), req.value());
                condLore.add(Component.text("必要能力値: " + statusName + " " + valueText, NamedTextColor.LIGHT_PURPLE));
            }
        }
        int slots = definition.sigilSlots(learned.level());
        condLore.add(Component.text("シジル枠: " + learned.sigils().size() + " / " + slots, NamedTextColor.GREEN));
        menu.setItemStack(15, ActionMenu.control(button(Material.PAPER, "発動条件・枠")
                .withCustomName(Component.text("発動条件・枠", NamedTextColor.AQUA, TextDecoration.BOLD))
                .withLore(condLore)));

        menu.button(22, backIcon(Material.KNOWLEDGE_BOOK, "性能内訳一覧"), () -> {
            GuiSound.SELECT.play(player);
            back.run();
        });
        show(menu);
    }

    private void confirm(String title, SkillDefinition definition, Mutation mutation, Runnable back) {
        var menu = menu(InventoryType.CHEST_3_ROW, title);
        fill(menu);
        var learned = mutation.learnedId() == null ? null : loadout.learned(mutation.learnedId().toString());
        var confirmItem = switch (mutation.kind()) {
            case LEARN -> ingredientButton(Material.LIME_STAINED_GLASS_PANE, "習得を確定", definition, null, false);
            case LEVEL_UP -> ingredientButton(Material.LIME_STAINED_GLASS_PANE, "レベルアップを確定", definition, learned, true);
            case FORGET -> ActionMenu.control(button(Material.LIME_STAINED_GLASS_PANE, "忘却を確定")
                    .withCustomName(Component.text("忘却を確定", NamedTextColor.RED, TextDecoration.BOLD))
                    .withLore(Component.text("割り当て済みの枠から発動できなくなります", NamedTextColor.GRAY),
                            Component.text("※消費済み素材と装着中シジルは戻りません", NamedTextColor.RED)));
            case ATTACH -> ActionMenu.control(button(Material.LIME_STAINED_GLASS_PANE, "装着を確定")
                    .withCustomName(Component.text("装着を確定", NamedTextColor.GREEN, TextDecoration.BOLD))
                    .withLore(Component.text("装着用オーブとシジルを消費します", NamedTextColor.GRAY)));
            case DETACH -> ActionMenu.control(button(Material.LIME_STAINED_GLASS_PANE, "取り外しを確定")
                    .withCustomName(Component.text("取り外しを確定", NamedTextColor.YELLOW, TextDecoration.BOLD))
                    .withLore(Component.text("取り外し用オーブを消費します", NamedTextColor.GRAY)));
        };
        menu.setItemStack(13, skillIcon(definition.id(), learned, false));
        menu.button(11, InventoryMenusPaperArt.icon("confirm", confirmItem), () -> {
            GuiSound.CONFIRM.play(player);
            mutate.accept(mutation);
        });
        menu.button(15, styled("cancel", Material.RED_STAINED_GLASS_PANE, "キャンセル"), () -> {
            GuiSound.SELECT.play(player);
            back.run();
        });
        show(menu);
    }

    private ItemStack ingredientButton(Material icon, String label, SkillDefinition definition,
                                       CharacterState.Skill learned, boolean levelUp) {
        var lore = new ArrayList<Component>();
        if (levelUp && learned != null) {
            var diff = SkillPerformanceLore.levelUpDiff(definition, learned, masters::item);
            if (!diff.isEmpty()) {
                lore.addAll(diff);
                lore.add(Component.empty());
            }
        }
        var ingredients = definition.aggregatedIngredients(levelUp);
        if (!ingredients.isEmpty()) {
            lore.add(Component.text("必要素材", NamedTextColor.GOLD));
            for (var material : ingredients) {
                var master = masters.item(material.id());
                var field = master == null ? null : master.get("name");
                var name = field != null && field.isJsonPrimitive() && field.getAsJsonPrimitive().isString()
                        && !field.getAsString().isBlank()
                        ? COLORS.deserialize(field.getAsString().replace('§', '&'))
                        : messages.component(language, "P_5748");
                long have = ownedItems.getOrDefault(material.id(), 0L);
                boolean enough = have >= material.amount();
                lore.add(ItemLoreReference.name(master, name, themedItems, bedrock)
                        .append(Component.text(" ×" + material.amount(), NamedTextColor.YELLOW))
                        .append(Component.text("（所持 " + have + "）", enough ? NamedTextColor.GREEN : NamedTextColor.RED)));
            }
        }
        return ActionMenu.control(button(icon, label)
                .withCustomName(Component.text(label, NamedTextColor.GREEN, TextDecoration.BOLD))
                .withLore(lore));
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

    private java.util.Optional<SkillDefinition.SigilSlotUnlock> nextSigilUnlock(SkillDefinition definition, int level) {
        return definition.sigilSlotUnlockLevels().stream().filter(u -> u.level() > level).findFirst();
    }

    private String resolveClassName(String classId) {
        var cls = masters.characterClass(classId);
        if (cls != null && cls.get("name") instanceof JsonPrimitive name && name.isString() && !name.getAsString().isBlank()) {
            return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                    .serialize(COLORS.deserialize(name.getAsString().replace('§', '&')));
        }
        return classId;
    }

    private SkillDefinition definition(String id) {
        var row = masters.skill(id);
        return row == null ? null : new SkillDefinition(row);
    }

    private ItemStack skillIcon(String id, CharacterState.Skill learned, boolean compact) {
        var row = masters.skill(id);
        if (row == null) return SkillGuiIcons.skill(id, button(Material.BARRIER, "未登録のスキル"),
                learned != null, Component.text("スキルの情報を確認できません"), spriteIcons);
        var definition = new SkillDefinition(row);
        int displayLevel = learned == null ? 1 : learned.level();
        Component name = definition.name();
        if (learned != null) {
            boolean max = learned.level() >= definition.maxLevel();
            name = name.append(Component.text(" Lv." + learned.level() + "/" + definition.maxLevel(),
                    max ? NamedTextColor.GOLD : NamedTextColor.YELLOW));
            if (max) name = name.append(Component.text(" 最大", NamedTextColor.AQUA, TextDecoration.BOLD));
        } else {
            name = name.append(Component.text(" 未習得", NamedTextColor.GRAY));
        }

        var lore = new ArrayList<Component>();
        lore.add(Component.text(kindLabel(definition.kind()),
                definition.passive() ? NamedTextColor.AQUA : NamedTextColor.GOLD));
        if (!compact && !definition.tags().isEmpty()) {
            lore.add(Component.text("タグ: " + String.join(" / ", definition.tags()), NamedTextColor.DARK_GRAY));
        }

        var resolved = SkillPerformanceLore.resolve(definition, learned, masters::item);
        Component desc = resolved != null ? definition.description(resolved, displayLevel) : definition.description();
        if (!desc.equals(Component.empty())) lore.add(desc.colorIfAbsent(NamedTextColor.GRAY));
        if (!compact && resolved != null) {
            lore.addAll(definition.lore(resolved, displayLevel));
            lore.addAll(definition.conditionalLore(resolved, displayLevel, allowed));
        }

        var perf = SkillPerformanceLore.rows(definition, learned, masters::item);
        if (!perf.isEmpty()) {
            lore.add(Component.empty());
            lore.addAll(perf);
        }

        if (!compact && learned != null && learned.learnedId() != null) {
            var bound = boundSlotLabels(learned.learnedId().toString());
            if (!bound.isEmpty()) {
                lore.add(Component.empty());
                lore.add(Component.text("設定先: " + String.join(", ", bound), NamedTextColor.GREEN));
            }
            int sigilMax = definition.sigilSlots(learned.level());
            if (sigilMax > 0 || !learned.sigils().isEmpty()) {
                lore.add(Component.text("シジル枠: " + learned.sigils().size() + " / " + sigilMax, NamedTextColor.LIGHT_PURPLE));
            }
        }

        var item = ItemAppearance.from(row).stack(1, true).withCustomName(name).withLore(lore);
        return SkillGuiIcons.tooltip(
                SkillGuiIcons.skill(id, item, learned != null, useDenial.apply(definition), spriteIcons),
                id, skillTooltips);
    }

    private List<String> boundSlotLabels(String learnedId) {
        var labels = new ArrayList<String>();
        var preset = loadout.selectedPreset();
        if (learnedId.equals(preset.leftClick())) labels.add("左クリック");
        for (int i = 0; i < preset.active().size(); i++) {
            if (learnedId.equals(preset.active().get(i))) labels.add("アクション" + (i + 1));
        }
        for (int i = 0; i < preset.passive().size(); i++) {
            if (learnedId.equals(preset.passive().get(i))) labels.add("パッシブ" + (i + 1));
        }
        return labels;
    }

    private static String kindLabel(SkillDefinition.Kind kind) {
        return switch (kind) {
            case ACTIVE -> "アクティブスキル";
            case PASSIVE -> "パッシブスキル（要セット）";
            case PASSIVE_NO_BIND -> "パッシブスキル（常時発動）";
        };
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

    private static ItemStack withHint(ItemStack item, String hint, NamedTextColor color) {
        var lore = new ArrayList<>(item.get(DataComponents.LORE, List.of()));
        if (!lore.isEmpty()) lore.add(Component.empty());
        lore.add(Component.text(hint, color).decoration(TextDecoration.ITALIC, false));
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
        else menu.button(slot, icon, () -> GuiSound.DENY.play(player));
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

    private static ItemStack fillerPane() {
        return ActionMenu.control(styled("panel", Material.BLACK_STAINED_GLASS_PANE, " "));
    }

    private static void fill(ActionMenu menu) {
        ItemStack pane = fillerPane();
        for (int slot = 0; slot < menu.getSize(); slot++) {
            menu.setItemStack(slot, pane);
        }
    }

    private ActionMenu menu(InventoryType type, String title) {
        return new ActionMenu(type, ChestGuiTitle.plain(Component.text(title)));
    }

    private static ItemStack button(Material material, String label) {
        return ItemStack.of(material).withCustomName(Component.text(label));
    }

    private void show(ActionMenu menu) { BedrockInventoryBridge.open(player, menu); }
}
