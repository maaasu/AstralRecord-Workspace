package dev.astralrecord.server.feature.player.status.gui;

import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import dev.astralrecord.server.feature.skill.gui.SkillGuiIcons;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.player.status.CharacterSkillStats;
import dev.astralrecord.server.infrastructure.master.MasterData.Snapshot;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.DialogMenus;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.dialog.DialogAfterAction;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** Paper のプレイヤー詳細画面とオンライン一覧。対象の保存データは変更しない。 */
public final class PlayerInfoMenus {
    private static final int HEAD = 4, EQUIPMENT = 22, CLASS = 30, SKILL = 31, BUFF = 32;
    private static final int PAGE_SIZE = 45, PREVIOUS = 45, BACK = 49, NEXT = 53;
    private static final LegacyComponentSerializer COLORS = LegacyComponentSerializer.legacyAmpersand();
    private static final Component SEPARATOR = Component.text("◇════════════════◇", NamedTextColor.DARK_GRAY);
    private static final List<Status> STATUSES = readStatuses();
    private final MessageCatalog messages;
    private final Function<Player, CombatDefense> defense;
    private volatile Predicate<Player> dialogMode = player -> false;

    public record OnlinePlayer(Player player, CharacterState character) {}

    public PlayerInfoMenus(MessageCatalog messages) {
        this(messages, player -> null);
    }

    public PlayerInfoMenus(MessageCatalog messages, Function<Player, CombatDefense> defense) {
        this.messages = messages;
        this.defense = defense;
    }

    public void dialogMode(Predicate<Player> mode) {
        dialogMode = mode == null ? player -> false : mode;
    }

    public void open(Player viewer, CharacterState character, Snapshot masters, String language, Long gold,
                     String world, Material backIcon, Runnable back, Runnable equipment) {
        if (DialogMenus.canUse(viewer) && dialogMode.test(viewer)) {
            openDialogSelf(viewer, character, masters, language, gold, world, backIcon, back, equipment);
            return;
        }
        var profile = new Profile(viewer, language);
        Component characterName = characterName(character);
        ActionMenu menu = profile.menu(profile.text("title", characterName).color(NamedTextColor.GOLD));
        fill(menu, 0);
        var lore = new ArrayList<Component>();
        lore.add(profile.level(character));
        lore.add(profile.text("class", className(character)).color(NamedTextColor.GRAY));
        lore.add(profile.text("account", characterName).color(NamedTextColor.WHITE));
        lore.add(profile.text("mode", profile.text(character.gameplay() ? "mode_player" : "mode_admin"))
                .color(NamedTextColor.GRAY));
        lore.add(profile.text("experience", whole(character.experience())).color(NamedTextColor.YELLOW));
        if (gold != null) {
            lore.add(Component.empty());
            lore.add(profile.text("gold", whole(gold)).color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        }
        if (world != null && !world.isBlank())
            lore.add(profile.text("world", COLORS.deserialize(world.replace('§', '&'))).color(NamedTextColor.GRAY));
        menu.setItemStack(HEAD, InventoryMenusPaperArt.head(viewer, icon(Material.PLAYER_HEAD, characterName, lore)));

        StatusValues values = statusValues(viewer, character, masters);
        Runnable details = () -> open(viewer, character, masters, language, gold, world, backIcon, back, equipment);
        for (Category category : Category.values()) {
            menu.button(category.slot, profile.category(category, entries(category, values), values), () -> {
                StatusValues latest = statusValues(viewer, character, masters);
                profile.openStatus(viewer, category, entries(category, latest), latest, 0, details);
            });
        }

        if (equipment != null) menu.button(EQUIPMENT, InventoryMenusPaperArt.icon("equipment",
                icon(Material.NETHERITE_CHESTPLATE, profile.text("equipment").color(NamedTextColor.GOLD),
                        List.of(profile.text("open_equipment").color(NamedTextColor.YELLOW)))), equipment);
        menu.setItemStack(CLASS, profile.classItem(character, masters));
        menu.button(SKILL, icon(Material.ENCHANTED_BOOK, profile.text("skill").color(NamedTextColor.AQUA)
                        .decorate(TextDecoration.BOLD), List.of(profile.text("skill_open").color(NamedTextColor.YELLOW))),
                () -> profile.openSkills(viewer, character, masters, 0, details));
        menu.setItemStack(BUFF, profile.buffItem(values));
        profile.back(menu, backIcon, profile.destination(backIcon), back);
        BedrockInventoryBridge.open(viewer, menu);
    }

    /** 一覧操作ごとに接続中の候補を取り直し、開いたページ番号を選択処理に渡す。 */
    public void openList(Player viewer, Supplier<List<OnlinePlayer>> players, String language,
                         int page, Runnable back, BiConsumer<UUID, Integer> select) {
        if (DialogMenus.canUse(viewer) && dialogMode.test(viewer)) {
            openDialogList(viewer, players, language, page, back, select);
            return;
        }
        var profile = new Profile(viewer, language);
        List<OnlinePlayer> sorted = players.get().stream()
                .sorted(Comparator.comparing((OnlinePlayer entry) -> entry.character().name(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(entry -> entry.player().getUsername(), String.CASE_INSENSITIVE_ORDER)).toList();
        Page range = Page.of(page, sorted.size());
        Component title = profile.text("list").append(Component.text(" " + (range.index() + 1) + "/" + range.count()));
        ActionMenu menu = profile.menu(title.color(NamedTextColor.AQUA));
        for (int index = range.start(); index < range.end(); index++) {
            var entry = sorted.get(index);
            UUID targetId = entry.player().getUuid();
            var lore = new ArrayList<Component>();
            lore.add(profile.level(entry.character()));
            lore.add(profile.text("class", className(entry.character())).color(NamedTextColor.GRAY));
            if (targetId.equals(viewer.getUuid())) lore.add(profile.text("self").color(NamedTextColor.AQUA));
            lore.add(Component.empty());
            lore.add(profile.text("open").color(NamedTextColor.GREEN));
            ItemStack head = InventoryMenusPaperArt.head(entry.player(),
                    icon(Material.PLAYER_HEAD, characterName(entry.character()), lore));
            menu.button(index - range.start(), head, () -> select.accept(targetId, range.index()));
        }
        profile.paging(menu, range, Material.PLAYER_HEAD, profile.destination(Material.PLAYER_HEAD), back,
                requested -> openList(viewer, players, language, requested, back, select));
        BedrockInventoryBridge.open(viewer, menu);
    }

    /** 他プレイヤーには従来のコマンドで公開していた名前、レベル、クラスだけを表示する。 */
    public void openPublic(Player viewer, OnlinePlayer target, String language,
                           Material backIcon, Runnable back) {
        if (DialogMenus.canUse(viewer) && dialogMode.test(viewer)) {
            openDialogPublic(viewer, target, language, back);
            return;
        }
        var profile = new Profile(viewer, language);
        CharacterState character = target.character();
        Component name = characterName(character);
        ActionMenu menu = profile.menu(profile.text("title", name).color(NamedTextColor.GOLD));
        fill(menu, 0);
        menu.setItemStack(HEAD, InventoryMenusPaperArt.head(target.player(), icon(Material.PLAYER_HEAD, name,
                List.of(profile.level(character), profile.text("class", className(character)).color(NamedTextColor.GRAY),
                        profile.text("class_level", whole(character.classLevel())).color(NamedTextColor.AQUA)))));
        profile.back(menu, backIcon, profile.destination(backIcon), back);
        BedrockInventoryBridge.open(viewer, menu);
    }

    private static List<Status> entries(Category category, StatusValues values) {
        return STATUSES.stream().filter(status -> status.category() == category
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
        for (int slot = start; slot < menu.getSize(); slot++) {
            boolean edge = slot < 9 || slot >= PAGE_SIZE || slot % 9 == 0 || slot % 9 == 8;
            menu.setItemStack(slot, start == 0 && edge ? frame : panel);
        }
    }

    private static ItemStack icon(Material material, Component name, List<Component> lore) {
        return ActionMenu.control(ItemStack.of(material).withCustomName(noItalic(name))
                .withLore(lore.stream().map(PlayerInfoMenus::noItalic).toList()));
    }

    private static Component noItalic(Component component) {
        return component.decoration(TextDecoration.ITALIC, false);
    }

    private static Component characterName(CharacterState character) {
        return Component.text(character.name(), NamedTextColor.GOLD).decorate(TextDecoration.BOLD);
    }

    private static Component className(CharacterState character) {
        return COLORS.deserialize(character.className().replace('§', '&'));
    }

    private static Component whole(long value) {
        return Component.text(String.format(Locale.ROOT, "%,d", value));
    }

    private static String number(double value) {
        return new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.ROOT)).format(value);
    }

    private static List<Status> readStatuses() {
        String resource = "/dev/astralrecord/server/shared/item/tooltip-statuses.tsv";
        try (var reader = new BufferedReader(new InputStreamReader(
                Objects.requireNonNull(PlayerInfoMenus.class.getResourceAsStream(resource), resource), StandardCharsets.UTF_8))) {
            return reader.lines().map(line -> line.split("\t")).map(row -> new Status(
                    row[0], row[1], Category.valueOf(row[2]), "-".equals(row[3]) ? "" : row[3])).toList();
        } catch (IOException error) {
            throw new IllegalStateException(resource, error);
        }
    }

    private record Status(String id, String label, Category category, String unit) {
        String format(double value) {
            return number(value) + unit;
        }
    }

    private record StatusValues(Map<String, Double> before, Map<String, Double> current,
                                Map<String, Double> buffed, double health, double maximumHealth) {}

    private record Page(int index, int count, int start, int end) {
        static Page of(int requested, int size) {
            int count = Math.max(1, Math.ceilDiv(size, PAGE_SIZE));
            int index = Math.clamp(requested, 0, count - 1);
            int start = index * PAGE_SIZE;
            return new Page(index, count, start, Math.min(size, start + PAGE_SIZE));
        }
    }

    private enum Category {
        RESOURCE(10, Material.GOLDEN_APPLE, "◆", NamedTextColor.GOLD),
        PRIMARY(11, Material.DIAMOND, "◇", NamedTextColor.YELLOW),
        OFFENSE(12, Material.NETHERITE_SWORD, "⚔", NamedTextColor.RED),
        DEFENSE(13, Material.SHIELD, "✚", NamedTextColor.BLUE),
        ELEMENT(14, Material.PRISMARINE_CRYSTALS, "✧", NamedTextColor.LIGHT_PURPLE),
        CONDITION(15, Material.FERMENTED_SPIDER_EYE, "☣", NamedTextColor.DARK_PURPLE),
        UTILITY(16, Material.FEATHER, "✦", NamedTextColor.GREEN);

        final int slot;
        final Material material;
        final String glyph;
        final NamedTextColor color;

        Category(int slot, Material material, String glyph, NamedTextColor color) {
            this.slot = slot;
            this.material = material;
            this.glyph = glyph;
            this.color = color;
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

        ActionMenu menu(Component title) {
            return new ActionMenu(InventoryType.CHEST_6_ROW, title);
        }

        Component level(CharacterState character) {
            return text("level", whole(character.level())).color(NamedTextColor.YELLOW);
        }

        Component destination(Material icon) {
            if (icon == Material.NAME_TAG) return text("list");
            if (icon == Material.NETHERITE_CHESTPLATE) return text("equipment");
            return messages.component(language, "gui_main_menu");
        }

        void back(ActionMenu menu, Material material, Component destination, Runnable action) {
            if (action == null) {
                ItemStack close = icon(Material.BARRIER,
                        messages.component(language, "gui_close").color(NamedTextColor.RED).decorate(TextDecoration.BOLD),
                        List.of(messages.component(language, "gui_close_help")));
                menu.button(BACK, InventoryMenusPaperArt.icon("close", close), viewer::closeInventory);
                return;
            }
            ItemStack back = icon(material, messages.component(language, "gui_back_to", destination),
                    List.of(messages.component(language, "gui_back_help")));
            menu.button(BACK, InventoryMenusPaperArt.navigation("back", back), action);
        }

        void paging(ActionMenu menu, Page page, Material backIcon, Component destination, Runnable back, IntConsumer go) {
            fill(menu, PAGE_SIZE);
            back(menu, backIcon, destination, back);
            arrow(menu, PREVIOUS, "previous", page.index() > 0, () -> go.accept(page.index() - 1));
            arrow(menu, NEXT, "next", page.index() + 1 < page.count(), () -> go.accept(page.index() + 1));
        }

        void arrow(ActionMenu menu, int slot, String direction, boolean enabled, Runnable action) {
            ItemStack item = InventoryMenusPaperArt.navigation(enabled ? direction : "disabled",
                    icon(Material.PLAYER_HEAD, text(direction)
                            .color(enabled ? NamedTextColor.WHITE : NamedTextColor.DARK_GRAY), List.of()));
            if (enabled) menu.button(slot, item, action);
            else menu.setItemStack(slot, item);
        }

        Component categoryName(Category category) {
            return text(category.name().toLowerCase(Locale.ROOT));
        }

        ItemStack category(Category category, List<Status> entries, StatusValues values) {
            var lore = new ArrayList<Component>();
            lore.add(SEPARATOR);
            if (category == Category.RESOURCE) lore.add(text("hp", Component.text(number(values.health())),
                    Component.text(number(values.maximumHealth()))).color(NamedTextColor.WHITE));
            if (entries.isEmpty()) lore.add(text("status_none").color(NamedTextColor.GRAY));
            for (Status status : entries) {
                lore.add(Component.text(" ▸ " + status.label(), category.color)
                        .append(Component.text("  " + status.format(values.current().get(status.id())),
                                NamedTextColor.WHITE, TextDecoration.BOLD)));
            }
            lore.add(SEPARATOR);
            Component name = Component.text(category.glyph + " ", category.color)
                    .append(categoryName(category).decorate(TextDecoration.BOLD))
                    .append(Component.text(" " + category.glyph));
            return icon(category.material, name, lore);
        }

        ItemStack classItem(CharacterState character, Snapshot masters) {
            Material material = Material.EXPERIENCE_BOTTLE;
            var definition = masters == null ? null : masters.characterClass(character.classId());
            if (definition != null && definition.has("icon") && definition.get("icon").isJsonPrimitive()) {
                String key = definition.get("icon").getAsString().toLowerCase(Locale.ROOT);
                Material resolved = Material.fromKey(key.contains(":") ? key : "minecraft:" + key);
                if (resolved != null && resolved != Material.AIR) material = resolved;
            }
            var card = icon(material, text("class_detail").color(NamedTextColor.AQUA).decorate(TextDecoration.BOLD), List.of(
                    text("class", className(character).append(Component.space()).append(
                            text("class_level", whole(character.classLevel())).color(NamedTextColor.AQUA))),
                    text("class_experience", whole(character.classExperience())).color(NamedTextColor.YELLOW)));
            if (material != Material.PLAYER_HEAD) return card;
            var profile = ItemAppearance.from(definition).stack(1, false).get(DataComponents.PROFILE);
            return profile == null ? card : card.with(DataComponents.PROFILE, profile);
        }

        ItemStack buffItem(StatusValues values) {
            var lore = new ArrayList<Component>();
            for (Status status : STATUSES) {
                double change = values.buffed().getOrDefault(status.id(), 0d) - values.before().getOrDefault(status.id(), 0d);
                if (change == 0d) continue;
                lore.add(Component.text(status.label() + " ", NamedTextColor.GRAY).append(
                        Component.text((change > 0 ? "+" : "") + status.format(change),
                                change > 0 ? NamedTextColor.GREEN : NamedTextColor.RED)));
            }
            if (lore.isEmpty()) lore.add(text("buff_none").color(NamedTextColor.GRAY));
            return icon(Material.POTION, text("buff").color(NamedTextColor.AQUA), lore);
        }

        void openStatus(Player viewer, Category category, List<Status> entries, StatusValues values,
                        int page, Runnable back) {
            Page range = Page.of(page, entries.size());
            ActionMenu menu = menu(text("status_detail", categoryName(category)).color(NamedTextColor.GOLD));
            for (int index = range.start(); index < range.end(); index++) {
                Status status = entries.get(index);
                var lore = new ArrayList<Component>();
                double current = values.current().get(status.id());
                double before = values.before().getOrDefault(status.id(), 0d);
                lore.add(text("status_current", Component.text(status.format(current))).color(NamedTextColor.WHITE));
                if (current != before) lore.add(text("status_before_effects", Component.text(status.format(before)))
                        .color(NamedTextColor.GRAY));
                menu.setItemStack(index - range.start(), icon(category.material, Component.text(status.label(), category.color), lore));
            }
            if (entries.isEmpty()) empty(menu);
            paging(menu, range, Material.PLAYER_HEAD, text("profile"), back,
                    requested -> openStatus(viewer, category, entries, values, requested, back));
            BedrockInventoryBridge.open(viewer, menu);
        }

        void openSkills(Player viewer, CharacterState character, Snapshot masters, int page, Runnable back) {
            List<CharacterState.Skill> skills = character.skills();
            Page range = Page.of(page, skills.size());
            ActionMenu menu = menu(text("skill").color(NamedTextColor.AQUA));
            for (int index = range.start(); index < range.end(); index++) {
                var skill = skills.get(index);
                var master = masters == null ? null : masters.skill(skill.id());
                var lore = new ArrayList<Component>();
                lore.add(text("class_level", whole(skill.level())).color(NamedTextColor.AQUA));
                if (master == null) {
                    menu.setItemStack(index - range.start(), icon(Material.ENCHANTED_BOOK, Component.text(skill.id()), lore));
                    continue;
                }
                var definition = new SkillDefinition(master);
                if (!definition.description().equals(Component.empty())) lore.add(definition.description());
                ItemStack base = icon(definition.icon(), definition.name(), lore);
                menu.setItemStack(index - range.start(),
                        SkillGuiIcons.skill(skill.id(), base, true, null, !BedrockInventoryBridge.isBedrock(viewer)));
            }
            if (skills.isEmpty()) empty(menu);
            paging(menu, range, Material.PLAYER_HEAD, text("profile"), back,
                    requested -> openSkills(viewer, character, masters, requested, back));
            BedrockInventoryBridge.open(viewer, menu);
        }

        void empty(ActionMenu menu) {
            menu.setItemStack(22, icon(Material.PAPER, text("empty").color(NamedTextColor.GRAY), List.of()));
        }
    }

    // ------------------------------------------------------------------ Dialog UI

    private static final TextColor DIALOG_GOLD = TextColor.color(0xFFE9A0);
    private static final TextColor DIALOG_MUTED = TextColor.color(0xC8BEAA);
    private static final int DIALOG_LIST_PAGE = 10;

    private void openDialogSelf(Player viewer, CharacterState character, Snapshot masters, String language,
                                Long gold, String world, Material backIcon, Runnable back, Runnable equipment) {
        var profile = new Profile(viewer, language);
        Component characterName = characterName(character);
        var summary = Component.text();
        summary.append(characterName)
                .append(Component.text("  ・  ", NamedTextColor.DARK_GRAY))
                .append(profile.level(character))
                .append(Component.newline())
                .append(profile.text("class", className(character)).color(NamedTextColor.GRAY))
                .append(Component.text("  /  ", NamedTextColor.DARK_GRAY))
                .append(profile.text("experience", whole(character.experience())).color(NamedTextColor.YELLOW));
        if (gold != null) {
            summary.append(Component.newline())
                    .append(profile.text("gold", whole(gold)).color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD));
        }
        if (world != null && !world.isBlank()) {
            summary.append(Component.newline())
                    .append(profile.text("world", COLORS.deserialize(world.replace('§', '&'))).color(NamedTextColor.GRAY));
        }

        StatusValues values = statusValues(viewer, character, masters);
        var builder = DialogMenus.builder(profile.text("title", characterName).color(DIALOG_GOLD).decorate(TextDecoration.BOLD))
                .category("player_info")
                .afterAction(DialogAfterAction.NONE)
                .bodyItem(DialogMenus.playerHead(viewer), summary.build());

        // バフ概要を本文に表示
        var buffLine = Component.text();
        boolean hasBuff = false;
        for (Status status : STATUSES) {
            double change = values.buffed().getOrDefault(status.id(), 0d) - values.before().getOrDefault(status.id(), 0d);
            if (change == 0d) continue;
            if (!hasBuff) {
                buffLine.append(Component.text("❖ 適用中のバフ効果", NamedTextColor.AQUA));
                hasBuff = true;
            }
            buffLine.append(Component.newline())
                    .append(Component.text("・" + status.label() + " ", NamedTextColor.GRAY))
                    .append(Component.text((change > 0 ? "+" : "") + status.format(change),
                            change > 0 ? NamedTextColor.GREEN : NamedTextColor.RED));
        }
        if (hasBuff) builder.bodyText(buffLine.build());

        Runnable reopen = () -> openDialogSelf(viewer, character, masters, language, gold, world, backIcon, back, equipment);
        for (Category category : Category.values()) {
            List<Status> list = entries(category, values);
            Component catName = profile.categoryName(category).color(category.color);
            var tip = Component.text().append(catName);
            for (int i = 0; i < Math.min(8, list.size()); i++) {
                Status s = list.get(i);
                tip.append(Component.newline())
                        .append(Component.text(s.label() + ": " + s.format(values.current().get(s.id())), NamedTextColor.WHITE));
            }
            if (list.isEmpty()) tip.append(Component.newline()).append(Component.text("該当項目なし", NamedTextColor.GRAY));
            builder.button(DialogMenus.iconLabel(viewer, "status", catName), tip.build(), 175, () -> {
                GuiSound.SELECT.play(viewer);
                StatusValues latest = statusValues(viewer, character, masters);
                openDialogStatusCategory(viewer, profile, category, entries(category, latest), latest, reopen);
            });
        }

        if (equipment != null) {
            builder.buttonAndClose(
                    DialogMenus.iconLabel(viewer, "equipment",
                            profile.text("equipment").color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD)),
                    profile.text("open_equipment").color(NamedTextColor.YELLOW),
                    175,
                    () -> {
                        GuiSound.SELECT.play(viewer);
                        equipment.run();
                    });
        }

        builder.button(
                DialogMenus.iconLabel(viewer, "skill",
                        profile.text("skill").color(NamedTextColor.AQUA).decorate(TextDecoration.BOLD)),
                profile.text("skill_open").color(NamedTextColor.YELLOW),
                175,
                () -> {
                    GuiSound.SELECT.play(viewer);
                    openDialogSkills(viewer, profile, character, masters, reopen);
                });

        if (back != null) {
            builder.exitAction(
                    DialogMenus.iconLabel(viewer, "back",
                            Component.text("戻る", NamedTextColor.WHITE)),
                    Component.text("前の画面へ戻ります", NamedTextColor.GRAY),
                    DialogMenus.WIDE_BUTTON_WIDTH,
                    () -> {
                        GuiSound.SELECT.play(viewer);
                        back.run();
                    });
        } else {
            builder.exitAndClose(
                    DialogMenus.iconLabel(viewer, "close", Component.text("閉じる", NamedTextColor.RED)),
                    Component.text("画面を閉じます", NamedTextColor.GRAY),
                    DialogMenus.WIDE_BUTTON_WIDTH,
                    () -> GuiSound.CLOSE.play(viewer));
        }
        builder.showMultiAction(viewer, 2);
    }

    private void openDialogStatusCategory(Player viewer, Profile profile, Category category,
                                          List<Status> entries, StatusValues values, Runnable back) {
        var builder = DialogMenus.builder(profile.text("status_detail", profile.categoryName(category))
                .color(DIALOG_GOLD).decorate(TextDecoration.BOLD))
                .category("player_status_detail")
                .afterAction(DialogAfterAction.NONE);
        if (entries.isEmpty()) {
            builder.bodyText(profile.text("empty").color(NamedTextColor.GRAY));
        } else {
            var lines = Component.text();
            for (int i = 0; i < entries.size(); i++) {
                Status s = entries.get(i);
                double current = values.current().get(s.id());
                double before = values.before().getOrDefault(s.id(), 0d);
                if (i > 0) lines.append(Component.newline());
                lines.append(Component.text("・" + s.label() + ": ", category.color))
                        .append(Component.text(s.format(current), NamedTextColor.WHITE, TextDecoration.BOLD));
                if (current != before) {
                    lines.append(Component.text("（補正前 " + s.format(before) + "）", NamedTextColor.GRAY));
                }
            }
            builder.bodyText(lines.build());
        }
        builder.showNotice(viewer,
                DialogMenus.iconLabel(viewer, "back", Component.text("ステータスへ戻る", NamedTextColor.WHITE)),
                Component.text("プロフィール画面へ戻ります", NamedTextColor.GRAY),
                DialogMenus.WIDE_BUTTON_WIDTH,
                () -> {
                    GuiSound.SELECT.play(viewer);
                    back.run();
                }, false);
    }

    private void openDialogSkills(Player viewer, Profile profile, CharacterState character, Snapshot masters, Runnable back) {
        var builder = DialogMenus.builder(profile.text("skill").color(DIALOG_GOLD).decorate(TextDecoration.BOLD))
                .category("player_skills")
                .afterAction(DialogAfterAction.NONE);
        List<CharacterState.Skill> skills = character.skills();
        if (skills.isEmpty()) {
            builder.bodyText(profile.text("empty").color(NamedTextColor.GRAY));
        } else {
            var lines = Component.text();
            for (int i = 0; i < skills.size(); i++) {
                var skill = skills.get(i);
                var master = masters == null ? null : masters.skill(skill.id());
                if (i > 0) lines.append(Component.newline());
                if (master == null) {
                    lines.append(Component.text("・" + skill.id() + " Lv." + skill.level(), NamedTextColor.WHITE));
                } else {
                    var def = new SkillDefinition(master);
                    lines.append(Component.text("・", NamedTextColor.DARK_GRAY))
                            .append(def.name())
                            .append(Component.text(" Lv." + skill.level(), NamedTextColor.AQUA));
                    if (!def.description().equals(Component.empty())) {
                        lines.append(Component.text(" ─ ", NamedTextColor.DARK_GRAY))
                                .append(def.description().colorIfAbsent(NamedTextColor.GRAY));
                    }
                }
            }
            builder.bodyText(lines.build());
        }
        builder.showNotice(viewer,
                DialogMenus.iconLabel(viewer, "back", Component.text("ステータスへ戻る", NamedTextColor.WHITE)),
                Component.text("プロフィール画面へ戻ります", NamedTextColor.GRAY),
                DialogMenus.WIDE_BUTTON_WIDTH,
                () -> {
                    GuiSound.SELECT.play(viewer);
                    back.run();
                }, false);
    }

    private void openDialogList(Player viewer, Supplier<List<OnlinePlayer>> players, String language,
                                int requestedPage, Runnable back, BiConsumer<UUID, Integer> select) {
        var profile = new Profile(viewer, language);
        List<OnlinePlayer> sorted = players.get().stream()
                .sorted(Comparator.comparing((OnlinePlayer entry) -> entry.character().name(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(entry -> entry.player().getUsername(), String.CASE_INSENSITIVE_ORDER)).toList();
        int totalPages = Math.max(1, (sorted.size() - 1) / DIALOG_LIST_PAGE + 1);
        int page = Math.clamp(requestedPage, 0, totalPages - 1);
        int start = page * DIALOG_LIST_PAGE;
        int end = Math.min(sorted.size(), start + DIALOG_LIST_PAGE);

        Component title = profile.text("list").color(DIALOG_GOLD).decorate(TextDecoration.BOLD);
        if (totalPages > 1) title = title.append(Component.text(" " + (page + 1) + "/" + totalPages, NamedTextColor.GRAY));
        var builder = DialogMenus.builder(title)
                .category("players_list")
                .afterAction(DialogAfterAction.NONE)
                .bodyText(Component.text("オンライン中のプレイヤー: " + sorted.size() + " 人", DIALOG_MUTED));

        for (int i = start; i < end; i++) {
            var entry = sorted.get(i);
            UUID targetId = entry.player().getUuid();
            boolean self = targetId.equals(viewer.getUuid());
            Component desc = characterName(entry.character())
                    .append(self ? Component.text("（自分）", NamedTextColor.AQUA) : Component.empty())
                    .append(Component.newline())
                    .append(profile.level(entry.character()))
                    .append(Component.text("  ・  ", NamedTextColor.DARK_GRAY))
                    .append(className(entry.character()));
            if (end - start <= 6) {
                builder.bodyItem(DialogMenus.playerHead(entry.player()), desc);
            }
            builder.button(
                    Component.text(entry.character().name() + (self ? " ★" : ""),
                            self ? NamedTextColor.AQUA : NamedTextColor.WHITE),
                    desc.append(Component.newline()).append(profile.text("open").color(NamedTextColor.GREEN)),
                    175,
                    () -> {
                        GuiSound.SELECT.play(viewer);
                        select.accept(targetId, page);
                    });
        }

        if (totalPages > 1) {
            if (page > 0) {
                builder.button(Component.text("◀ 前のページ", NamedTextColor.WHITE), null, 175, () -> {
                    GuiSound.PAGE.play(viewer);
                    openDialogList(viewer, players, language, page - 1, back, select);
                });
            } else {
                builder.disabledButton(Component.text("◀ 前のページ", NamedTextColor.DARK_GRAY), null, 175);
            }
            if (page + 1 < totalPages) {
                builder.button(Component.text("次のページ ▶", NamedTextColor.WHITE), null, 175, () -> {
                    GuiSound.PAGE.play(viewer);
                    openDialogList(viewer, players, language, page + 1, back, select);
                });
            } else {
                builder.disabledButton(Component.text("次のページ ▶", NamedTextColor.DARK_GRAY), null, 175);
            }
        }

        if (back != null) {
            builder.exitAction(
                    DialogMenus.iconLabel(viewer, "back", Component.text("メインメニューへ戻る", NamedTextColor.WHITE)),
                    Component.text("前の画面へ戻ります", NamedTextColor.GRAY),
                    DialogMenus.WIDE_BUTTON_WIDTH,
                    () -> {
                        GuiSound.SELECT.play(viewer);
                        back.run();
                    });
        } else {
            builder.exitAndClose(
                    DialogMenus.iconLabel(viewer, "close", Component.text("閉じる", NamedTextColor.RED)),
                    Component.text("画面を閉じます", NamedTextColor.GRAY),
                    DialogMenus.WIDE_BUTTON_WIDTH,
                    () -> GuiSound.CLOSE.play(viewer));
        }
        builder.showMultiAction(viewer, 2);
    }

    private void openDialogPublic(Player viewer, OnlinePlayer target, String language, Runnable back) {
        var profile = new Profile(viewer, language);
        CharacterState character = target.character();
        Component name = characterName(character);
        Component info = name
                .append(Component.newline())
                .append(profile.level(character))
                .append(Component.newline())
                .append(profile.text("class", className(character)).color(NamedTextColor.GRAY))
                .append(Component.text("  /  ", NamedTextColor.DARK_GRAY))
                .append(profile.text("class_level", whole(character.classLevel())).color(NamedTextColor.AQUA));
        var builder = DialogMenus.builder(profile.text("title", name).color(DIALOG_GOLD).decorate(TextDecoration.BOLD))
                .category("player_public")
                .afterAction(DialogAfterAction.NONE)
                .bodyItem(DialogMenus.playerHead(target.player()), info);
        if (back != null) {
            builder.showNotice(viewer,
                    DialogMenus.iconLabel(viewer, "back", Component.text("プレイヤー一覧へ戻る", NamedTextColor.WHITE)),
                    Component.text("前の画面へ戻ります", NamedTextColor.GRAY),
                    DialogMenus.WIDE_BUTTON_WIDTH,
                    () -> {
                        GuiSound.SELECT.play(viewer);
                        back.run();
                    }, false);
        } else {
            builder.showNotice(viewer,
                    DialogMenus.iconLabel(viewer, "close", Component.text("閉じる", NamedTextColor.RED)),
                    Component.text("画面を閉じます", NamedTextColor.GRAY),
                    DialogMenus.WIDE_BUTTON_WIDTH,
                    () -> GuiSound.CLOSE.play(viewer), true);
        }
    }
}
