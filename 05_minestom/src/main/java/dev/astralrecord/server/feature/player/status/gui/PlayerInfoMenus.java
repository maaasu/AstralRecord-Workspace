package dev.astralrecord.server.feature.player.status.gui;

import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.player.status.CharacterSkillStats;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.gui.SkillGuiIcons;
import dev.astralrecord.server.infrastructure.master.MasterData.Snapshot;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.ChestGuiTitle;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.gui.StatusSheetKit;
import dev.astralrecord.server.shared.gui.StatusSheetKit.StatusCategory;
import dev.astralrecord.server.shared.gui.StatusSheetKit.StatusDef;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.tag.Tag;

/** プレイヤー詳細画面（5 行タブ切替シート）とオンライン一覧。対象の保存データは変更しない。 */
public final class PlayerInfoMenus {
    private static final int FOOTER_EQUIPMENT = 36, FOOTER_CLASS = 37, FOOTER_SKILL = 43, FOOTER_BUFF = 44;
    private static final int PUBLIC_HEAD = 4;
    private static final int LIST_PAGE_SIZE = 45, LIST_PREVIOUS = 45, LIST_BACK = 49, LIST_NEXT = 53;
    private static final Tag<Boolean> OWN_MENU = Tag.Transient("astralrecord.player_info_menu");
    private static final LegacyComponentSerializer COLORS = LegacyComponentSerializer.legacyAmpersand();
    private final MessageCatalog messages;
    private final Function<Player, CombatDefense> defense;

    public record OnlinePlayer(Player player, CharacterState character) {}

    public PlayerInfoMenus(MessageCatalog messages) {
        this(messages, player -> null);
    }

    public PlayerInfoMenus(MessageCatalog messages, Function<Player, CombatDefense> defense) {
        this.messages = messages;
        this.defense = defense;
    }

    public void open(Player viewer, CharacterState character, Snapshot masters, String language, Long gold,
                     String world, Material backIcon, Runnable back, Runnable equipment) {
        open(viewer, character, masters, language, gold, world, backIcon, back, equipment, StatusCategory.RESOURCE, 0);
    }

    private void open(Player viewer, CharacterState character, Snapshot masters, String language, Long gold,
                      String world, Material backIcon, Runnable back, Runnable equipment,
                      StatusCategory activeTab, int statPage) {
        var profile = new Profile(viewer, language);
        boolean useGlyph = StatusSheetKit.useMiniGlyphs(viewer);
        Component characterName = characterName(character);
        Component title = ChestGuiTitle.plain(profile.text("title", characterName)
                .append(Component.text(" - ", NamedTextColor.DARK_GRAY))
                .append(profile.categoryName(activeTab)));
        ActionMenu menu = profile.menu(InventoryType.CHEST_5_ROW, title);
        menu.useStatusSheetPanel(false, activeTab.tabIndex());
        fill(menu, 0);

        // 左上（スロット 0）: プレイヤープロフィール頭
        var headLore = new ArrayList<Component>();
        headLore.add(StatusSheetKit.DIVIDER);
        headLore.add(profile.level(character));
        headLore.add(profile.text("class", className(character)).color(StatusSheetKit.LABEL_COLOR));
        headLore.add(profile.text("account", characterName).color(NamedTextColor.WHITE));
        headLore.add(profile.text("mode", profile.text(character.gameplay() ? "mode_player" : "mode_admin"))
                .color(NamedTextColor.GRAY));
        headLore.add(profile.text("experience", whole(character.experience())).color(NamedTextColor.YELLOW));
        if (gold != null) {
            headLore.add(Component.empty());
            headLore.add(profile.text("gold", whole(gold)).color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        }
        if (world != null && !world.isBlank()) {
            headLore.add(profile.text("world", COLORS.deserialize(world.replace('§', '&'))).color(NamedTextColor.GRAY));
        }
        menu.setItemStack(StatusSheetKit.PORTRAIT_SLOT, InventoryMenusPaperArt.head(viewer,
                icon(Material.PLAYER_HEAD, characterName, headLore)).with(DataComponents.TOOLTIP_STYLE, StatusSheetKit.TOOLTIP_STYLE));

        StatusValues values = statusValues(viewer, character, masters);

        // 上段（スロット 2..8）: 7 カテゴリタブ（左クリックで中央 14 枠を即時切替）
        for (StatusCategory category : StatusCategory.values()) {
            boolean selected = category == activeTab;
            ItemStack tab = profile.categoryTab(category, entries(category, values), values, selected, useGlyph);
            menu.button(category.tabSlot(), tab, () -> {
                if (selected) {
                    GuiSound.SELECT.play(viewer);
                    return;
                }
                GuiSound.SELECT.play(viewer);
                open(viewer, character, masters, language, gold, world, backIcon, back, equipment, category, 0);
            });
        }

        // 中央ウェル（14 枠）: 選択中カテゴリの各ステータスを展開表示
        List<ItemStack> cards = profile.statCards(activeTab, entries(activeTab, values), values);
        Page wellPage = Page.of(statPage, cards.size(), StatusSheetKit.WELL_PAGE_SIZE);
        if (cards.isEmpty()) {
            menu.setItemStack(StatusSheetKit.WELL_EMPTY_SLOT, StatusSheetKit.customCard("unset", Material.GRAY_DYE,
                    profile.text("status_none").color(NamedTextColor.GRAY), List.of()));
        } else {
            for (int index = wellPage.start(); index < wellPage.end(); index++) {
                menu.setItemStack(StatusSheetKit.WELL_SLOTS[index - wellPage.start()], cards.get(index));
            }
        }
        profile.wellArrow(menu, StatusSheetKit.WELL_PREV_SLOT, "previous", wellPage.index() > 0,
                wellPage.index(), wellPage.count(),
                () -> open(viewer, character, masters, language, gold, world, backIcon, back, equipment,
                        activeTab, wellPage.index() - 1));
        profile.wellArrow(menu, StatusSheetKit.WELL_NEXT_SLOT, "next", wellPage.index() + 1 < wellPage.count(),
                wellPage.index() + 2, wellPage.count(),
                () -> open(viewer, character, masters, language, gold, world, backIcon, back, equipment,
                        activeTab, wellPage.index() + 1));

        // 最下段（5 行目）: 装備・クラス・戻る・スキル・バフ
        Runnable returnHere = () -> open(viewer, character, masters, language, gold, world, backIcon, back, equipment,
                activeTab, wellPage.index());
        if (equipment != null) {
            menu.button(FOOTER_EQUIPMENT, InventoryMenusPaperArt.icon("equipment",
                    icon(Material.NETHERITE_CHESTPLATE,
                            profile.text("equipment").color(StatusSheetKit.HEADING_GOLD).decorate(TextDecoration.BOLD),
                            List.of(StatusSheetKit.DIVIDER, profile.text("open_equipment").color(NamedTextColor.YELLOW))))
                    .with(DataComponents.TOOLTIP_STYLE, StatusSheetKit.TOOLTIP_STYLE), () -> {
                GuiSound.SELECT.play(viewer);
                equipment.run();
            });
        }
        menu.setItemStack(FOOTER_CLASS, profile.classItem(character, masters));
        profile.back(menu, StatusSheetKit.FOOTER_BACK_SLOT, backIcon, profile.destination(backIcon), back);
        menu.button(FOOTER_SKILL, InventoryMenusPaperArt.icon("skill",
                icon(Material.ENCHANTING_TABLE,
                        profile.text("skill").color(NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                        List.of(StatusSheetKit.DIVIDER, profile.text("skill_open").color(NamedTextColor.YELLOW))))
                .with(DataComponents.TOOLTIP_STYLE, StatusSheetKit.TOOLTIP_STYLE), () -> {
            GuiSound.SELECT.play(viewer);
            profile.openSkills(viewer, character, masters, 0, returnHere);
        });
        menu.setItemStack(FOOTER_BUFF, profile.buffItem(values));
        profile.show(menu);
    }

    /** 一覧操作ごとに接続中の候補を取り直し、開いたページ番号を選択処理に渡す。 */
    public void openList(Player viewer, Supplier<List<OnlinePlayer>> players, String language,
                         int page, Runnable back, BiConsumer<UUID, Integer> select) {
        var profile = new Profile(viewer, language);
        List<OnlinePlayer> sorted = players.get().stream()
                .sorted(Comparator.comparing((OnlinePlayer entry) -> entry.character().name(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(entry -> entry.player().getUsername(), String.CASE_INSENSITIVE_ORDER)).toList();
        Page range = Page.of(page, sorted.size(), LIST_PAGE_SIZE);
        Component title = profile.text("list").append(Component.text(" " + (range.index() + 1) + "/" + range.count()));
        ActionMenu menu = profile.menu(InventoryType.CHEST_6_ROW, ChestGuiTitle.plain(title.color(NamedTextColor.AQUA)));
        for (int index = range.start(); index < range.end(); index++) {
            var entry = sorted.get(index);
            UUID targetId = entry.player().getUuid();
            var lore = new ArrayList<Component>();
            lore.add(StatusSheetKit.DIVIDER);
            lore.add(profile.level(entry.character()));
            lore.add(profile.text("class", className(entry.character())).color(StatusSheetKit.LABEL_COLOR));
            if (targetId.equals(viewer.getUuid())) lore.add(profile.text("self").color(NamedTextColor.AQUA));
            lore.add(Component.empty());
            lore.add(profile.text("open").color(NamedTextColor.GREEN));
            ItemStack head = InventoryMenusPaperArt.head(entry.player(),
                    icon(Material.PLAYER_HEAD, characterName(entry.character()), lore))
                    .with(DataComponents.TOOLTIP_STYLE, StatusSheetKit.TOOLTIP_STYLE);
            menu.button(index - range.start(), head, () -> {
                GuiSound.SELECT.play(viewer);
                select.accept(targetId, range.index());
            });
        }
        profile.paging(menu, range, Material.PLAYER_HEAD, profile.destination(Material.PLAYER_HEAD), back,
                requested -> openList(viewer, players, language, requested, back, select));
        profile.show(menu);
    }

    /** 他プレイヤーには従来のコマンドで公開していた名前、レベル、クラスだけを表示する。 */
    public void openPublic(Player viewer, OnlinePlayer target, String language,
                           Material backIcon, Runnable back) {
        var profile = new Profile(viewer, language);
        CharacterState character = target.character();
        Component name = characterName(character);
        ActionMenu menu = profile.menu(InventoryType.CHEST_6_ROW,
                ChestGuiTitle.plain(profile.text("title", name).color(NamedTextColor.GOLD)));
        fill(menu, 0);
        menu.setItemStack(PUBLIC_HEAD, InventoryMenusPaperArt.head(target.player(), icon(Material.PLAYER_HEAD, name,
                List.of(StatusSheetKit.DIVIDER,
                        profile.level(character),
                        profile.text("class", className(character)).color(StatusSheetKit.LABEL_COLOR),
                        profile.text("class_level", whole(character.classLevel())).color(NamedTextColor.AQUA))))
                .with(DataComponents.TOOLTIP_STYLE, StatusSheetKit.TOOLTIP_STYLE));
        profile.back(menu, LIST_BACK, backIcon, profile.destination(backIcon), back);
        profile.show(menu);
    }

    private static List<StatusDef> entries(StatusCategory category, StatusValues values) {
        return StatusSheetKit.statuses().stream().filter(status -> status.category() == category
                && values.current().getOrDefault(status.id(), 0d) != 0d).toList();
    }

    private StatusValues statusValues(Player player, CharacterState character, Snapshot masters) {
        int heldSlot = player.getHeldSlot();
        var base = new HashMap<>(masters == null ? character.classBonuses()
                : CharacterSkillStats.from(character, heldSlot, masters).values());
        double maximumHealth = player.getAttributeValue(Attribute.MAX_HEALTH);
        base.put("MAX_HEALTH", player.getAttribute(Attribute.MAX_HEALTH).getBaseValue());
        base.put("QUEST_LIMIT", (double) character.questLimit());
        var weapon = character.combat().weapon(heldSlot);
        if (weapon != null) base.putAll(weapon.normalAttackValues());
        putDefense(base, character.combat().defense(heldSlot));
        var current = new HashMap<>(SkillEffects.modifiers(player, base));
        var actualDefense = defense.apply(player);
        if (actualDefense != null) putDefense(current, actualDefense);
        current.put("MAX_HEALTH", maximumHealth);
        return new StatusValues(base, current, SkillBuffs.values(player, base), player.getHealth(), maximumHealth);
    }

    private static void putDefense(Map<String, Double> values, CombatDefense defense) {
        values.put("DEFENSE", defense.general());
        values.put("MELEE_DEFENSE", defense.melee());
        values.put("RANGED_DEFENSE", defense.ranged());
        values.put("MAGIC_DEFENSE", defense.magic());
        values.put("EVASION", defense.evasion());
    }

    private static void fill(ActionMenu menu, int start) {
        ItemStack frame = InventoryMenusPaperArt.icon("frame", icon(Material.BLACK_STAINED_GLASS_PANE, Component.space(), List.of()));
        ItemStack panel = InventoryMenusPaperArt.icon("panel", icon(Material.GRAY_STAINED_GLASS_PANE, Component.space(), List.of()));
        int lastRowStart = menu.getSize() - 9;
        for (int slot = start; slot < menu.getSize(); slot++) {
            boolean edge = slot < 9 || slot >= lastRowStart || slot % 9 == 0 || slot % 9 == 8;
            menu.setItemStack(slot, start == 0 && edge ? frame : panel);
        }
    }

    private static ItemStack icon(Material material, Component name, List<Component> lore) {
        return ActionMenu.control(ItemStack.of(material).withCustomName(StatusSheetKit.noItalic(name))
                .withLore(lore.stream().map(StatusSheetKit::noItalic).toList()));
    }

    private static Component characterName(CharacterState character) {
        return Component.text(character.name(), StatusSheetKit.HEADING_GOLD).decorate(TextDecoration.BOLD);
    }

    private static Component className(CharacterState character) {
        return COLORS.deserialize(character.className().replace('§', '&'));
    }

    private static Component whole(long value) {
        return Component.text(String.format(Locale.ROOT, "%,d", value));
    }

    private record StatusValues(Map<String, Double> before, Map<String, Double> current,
                                Map<String, Double> buffed, double health, double maximumHealth) {}

    private record Page(int index, int count, int start, int end) {
        static Page of(int requested, int size, int pageSize) {
            int count = Math.max(1, Math.ceilDiv(size, pageSize));
            int index = Math.clamp(requested, 0, count - 1);
            int start = index * pageSize;
            return new Page(index, count, start, Math.min(size, start + pageSize));
        }
    }

    private final class Profile {
        private final Player viewer;
        private final String language;

        private Profile(Player viewer, String language) {
            this.viewer = viewer;
            this.language = language;
        }

        Component text(String key, Component... values) {
            return messages.component(language, "player_info_" + key, values);
        }

        ActionMenu menu(InventoryType type, Component title) {
            var menu = new ActionMenu(type, title);
            menu.setTag(OWN_MENU, true);
            return menu;
        }

        void show(ActionMenu menu) {
            var open = BedrockInventoryBridge.page(viewer.getOpenInventory());
            boolean fresh = !(open instanceof ActionMenu existing && Boolean.TRUE.equals(existing.getTag(OWN_MENU)));
            if (open instanceof ActionMenu existing && existing.refreshFrom(menu)) {
                BedrockInventoryBridge.refresh(viewer, existing);
                return;
            }
            if (BedrockInventoryBridge.open(viewer, menu) != null && fresh) GuiSound.OPEN.play(viewer);
        }

        Component level(CharacterState character) {
            return text("level", whole(character.level())).color(NamedTextColor.YELLOW);
        }

        Component destination(Material icon) {
            if (icon == Material.NAME_TAG) return text("list");
            if (icon == Material.NETHERITE_CHESTPLATE) return text("equipment");
            return messages.component(language, "gui_main_menu");
        }

        void back(ActionMenu menu, int slot, Material material, Component destination, Runnable action) {
            if (action == null) {
                ItemStack close = icon(Material.BARRIER,
                        messages.component(language, "gui_close").color(NamedTextColor.RED).decorate(TextDecoration.BOLD),
                        List.of(messages.component(language, "gui_close_help")));
                menu.button(slot, InventoryMenusPaperArt.icon("close", close), () -> {
                    GuiSound.CLOSE.play(viewer);
                    viewer.closeInventory();
                });
                return;
            }
            ItemStack back = icon(material, messages.component(language, "gui_back_to", destination),
                    List.of(messages.component(language, "gui_back_help")));
            menu.button(slot, InventoryMenusPaperArt.navigation("back", back), () -> {
                GuiSound.SELECT.play(viewer);
                action.run();
            });
        }

        void paging(ActionMenu menu, Page page, Material backIcon, Component destination, Runnable back, IntConsumer go) {
            fill(menu, LIST_PAGE_SIZE);
            back(menu, LIST_BACK, backIcon, destination, back);
            arrow(menu, LIST_PREVIOUS, "previous", page.index() > 0, () -> go.accept(page.index() - 1));
            arrow(menu, LIST_NEXT, "next", page.index() + 1 < page.count(), () -> go.accept(page.index() + 1));
        }

        void arrow(ActionMenu menu, int slot, String direction, boolean enabled, Runnable action) {
            ItemStack item = InventoryMenusPaperArt.navigation(enabled ? direction : "disabled",
                    icon(Material.PLAYER_HEAD, text(direction)
                            .color(enabled ? NamedTextColor.WHITE : NamedTextColor.DARK_GRAY), List.of()));
            if (enabled) menu.button(slot, item, () -> {
                GuiSound.PAGE.play(viewer);
                action.run();
            });
            else menu.setItemStack(slot, item);
        }

        void wellArrow(ActionMenu menu, int slot, String direction, boolean enabled, int targetPage, int totalPages,
                       Runnable action) {
            List<Component> lore = totalPages > 1
                    ? List.of(text("stat_page", Component.text(enabled ? targetPage : Math.clamp(targetPage, 1, totalPages)),
                            Component.text(totalPages)).color(NamedTextColor.GRAY))
                    : List.of();
            ItemStack item = InventoryMenusPaperArt.navigation(enabled ? direction : "disabled",
                    icon(Material.PLAYER_HEAD, text(direction)
                            .color(enabled ? NamedTextColor.WHITE : NamedTextColor.DARK_GRAY), lore));
            if (enabled) {
                menu.button(slot, item, () -> {
                    GuiSound.PAGE.play(viewer);
                    action.run();
                });
            } else {
                menu.button(slot, item, () -> GuiSound.DENY.play(viewer));
            }
        }

        Component categoryName(StatusCategory category) {
            return messages.component(language, category.labelKey());
        }

        ItemStack categoryTab(StatusCategory category, List<StatusDef> entries, StatusValues values,
                              boolean selected, boolean useGlyph) {
            var lore = new ArrayList<Component>();
            lore.add(StatusSheetKit.DIVIDER);
            if (category == StatusCategory.RESOURCE) {
                lore.add(StatusSheetKit.statRow("HP", StatusSheetKit.formatNumber(values.health())
                        + " / " + StatusSheetKit.formatNumber(values.maximumHealth())));
            }
            if (entries.isEmpty()) {
                lore.add(text("status_none").color(NamedTextColor.GRAY));
            } else {
                for (StatusDef status : entries) {
                    double current = values.current().get(status.id());
                    double before = values.before().getOrDefault(status.id(), 0d);
                    double delta = current - before;
                    lore.add(StatusSheetKit.statRow(status.label(), status.format(current),
                            delta != 0d ? delta : null, status));
                }
            }
            lore.add(Component.empty());
            lore.add(text(selected ? "tab_selected" : "tab_click")
                    .color(selected ? NamedTextColor.GREEN : StatusSheetKit.HEADING_GOLD));
            return StatusSheetKit.tabItem(category, categoryName(category), lore, selected, useGlyph);
        }

        List<ItemStack> statCards(StatusCategory category, List<StatusDef> entries, StatusValues values) {
            var cards = new ArrayList<ItemStack>();
            if (category == StatusCategory.RESOURCE) {
                String hpText = StatusSheetKit.formatNumber(values.health())
                        + " / " + StatusSheetKit.formatNumber(values.maximumHealth());
                cards.add(StatusSheetKit.customCard("status_resource", Material.HEART_OF_THE_SEA,
                        Component.text("HP", category.accent()).decorate(TextDecoration.BOLD),
                        List.of(StatusSheetKit.DIVIDER,
                                text("status_current", Component.text(hpText).color(NamedTextColor.WHITE)
                                        .decorate(TextDecoration.BOLD)).color(StatusSheetKit.LABEL_COLOR))));
            }
            for (StatusDef status : entries) {
                double current = values.current().get(status.id());
                double before = values.before().getOrDefault(status.id(), 0d);
                double delta = current - before;
                var lore = new ArrayList<Component>();
                lore.add(StatusSheetKit.DIVIDER);
                Component currentValue = Component.text(status.format(current), NamedTextColor.WHITE, TextDecoration.BOLD);
                if (delta != 0d) {
                    String sign = delta > 0d ? "+" : "";
                    currentValue = currentValue.append(Component.text(" (" + sign + status.format(delta) + ")",
                            delta > 0d ? NamedTextColor.GREEN : NamedTextColor.RED).decoration(TextDecoration.BOLD, false));
                }
                lore.add(text("status_current", currentValue).color(StatusSheetKit.LABEL_COLOR));
                if (delta != 0d) {
                    lore.add(text("status_before_effects", Component.text(status.format(before), NamedTextColor.GRAY))
                            .color(NamedTextColor.GRAY));
                }
                cards.add(StatusSheetKit.statEntryItem(status, lore));
            }
            return cards;
        }

        ItemStack classItem(CharacterState character, Snapshot masters) {
            Material material = Material.EXPERIENCE_BOTTLE;
            boolean customMasterIcon = false;
            var definition = masters == null ? null : masters.characterClass(character.classId());
            if (definition != null && definition.has("icon") && definition.get("icon").isJsonPrimitive()) {
                String key = definition.get("icon").getAsString().toLowerCase(Locale.ROOT);
                Material resolved = Material.fromKey(key.contains(":") ? key : "minecraft:" + key);
                if (resolved != null && resolved != Material.AIR) {
                    material = resolved;
                    customMasterIcon = true;
                }
            }
            List<Component> lore = List.of(
                    StatusSheetKit.DIVIDER,
                    text("class", className(character).append(Component.space()).append(
                            text("class_level", whole(character.classLevel())).color(NamedTextColor.AQUA)))
                            .color(StatusSheetKit.LABEL_COLOR),
                    text("class_experience", whole(character.classExperience())).color(NamedTextColor.YELLOW));
            var title = text("class_detail").color(StatusSheetKit.HEADING_GOLD).decorate(TextDecoration.BOLD);
            var card = icon(material, title, lore).with(DataComponents.TOOLTIP_STYLE, StatusSheetKit.TOOLTIP_STYLE);
            if (!customMasterIcon) {
                return InventoryMenusPaperArt.icon("status_class", card);
            }
            if (material != Material.PLAYER_HEAD) return card;
            var profile = ItemAppearance.from(definition).stack(1, false).get(DataComponents.PROFILE);
            return profile == null ? card : card.with(DataComponents.PROFILE, profile);
        }

        ItemStack buffItem(StatusValues values) {
            var lore = new ArrayList<Component>();
            lore.add(StatusSheetKit.DIVIDER);
            for (StatusDef status : StatusSheetKit.statuses()) {
                double change = values.buffed().getOrDefault(status.id(), 0d) - values.before().getOrDefault(status.id(), 0d);
                if (change == 0d) continue;
                lore.add(Component.text(status.label() + "  ", StatusSheetKit.LABEL_COLOR).append(
                        Component.text((change > 0 ? "+" : "") + status.format(change),
                                change > 0 ? NamedTextColor.GREEN : NamedTextColor.RED, TextDecoration.BOLD)));
            }
            if (lore.size() == 1) lore.add(text("buff_none").color(NamedTextColor.GRAY));
            return StatusSheetKit.customCard("status_buff", Material.POTION,
                    text("buff").color(NamedTextColor.AQUA).decorate(TextDecoration.BOLD), lore);
        }

        void openSkills(Player viewer, CharacterState character, Snapshot masters, int page, Runnable back) {
            List<CharacterState.Skill> skills = character.skills();
            Page range = Page.of(page, skills.size(), LIST_PAGE_SIZE);
            ActionMenu menu = menu(InventoryType.CHEST_6_ROW, ChestGuiTitle.plain(text("skill").color(NamedTextColor.AQUA)));
            for (int index = range.start(); index < range.end(); index++) {
                var skill = skills.get(index);
                var master = masters == null ? null : masters.skill(skill.id());
                var lore = new ArrayList<Component>();
                lore.add(StatusSheetKit.DIVIDER);
                lore.add(text("class_level", whole(skill.level())).color(NamedTextColor.AQUA));
                if (master == null) {
                    menu.setItemStack(index - range.start(), icon(Material.ENCHANTED_BOOK, Component.text(skill.id()), lore)
                            .with(DataComponents.TOOLTIP_STYLE, StatusSheetKit.TOOLTIP_STYLE));
                    continue;
                }
                var definition = new SkillDefinition(master);
                if (!definition.description().equals(Component.empty())) lore.add(definition.description());
                ItemStack base = icon(definition.icon(), definition.name(), lore)
                        .with(DataComponents.TOOLTIP_STYLE, StatusSheetKit.TOOLTIP_STYLE);
                menu.setItemStack(index - range.start(),
                        SkillGuiIcons.skill(skill.id(), base, true, null, !BedrockInventoryBridge.isBedrock(viewer)));
            }
            if (skills.isEmpty()) empty(menu);
            paging(menu, range, Material.PLAYER_HEAD, text("profile"), back,
                    requested -> openSkills(viewer, character, masters, requested, back));
            show(menu);
        }

        void empty(ActionMenu menu) {
            menu.setItemStack(22, StatusSheetKit.customCard("unset", Material.GRAY_DYE,
                    text("empty").color(NamedTextColor.GRAY), List.of()));
        }
    }
}
