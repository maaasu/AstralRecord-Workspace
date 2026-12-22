package dev.astralrecord.server.shared.gui;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** プレイヤー情報と冒険記録モブ詳細で共用する 5 行タブ切替ステータスシートの定義と書式。 */
public final class StatusSheetKit {
    public static final String TOOLTIP_STYLE = "astralrecord:shared_item";
    public static final Key STATUS_ICONS_FONT = Key.key("astralrecord:status_icons");
    public static final TextColor LABEL_COLOR = TextColor.color(0xc5d0e1);
    public static final TextColor HEADING_GOLD = TextColor.color(0xf2d68a);
    public static final Component DIVIDER = Component.text("────────────", TextColor.color(0x524b5c))
            .decoration(TextDecoration.ITALIC, false);

    // 5行（45スロット）タブ切替シートの共通配置
    public static final int PORTRAIT_SLOT = 0;
    public static final int[] TAB_SLOTS = { 2, 3, 4, 5, 6, 7, 8 };
    public static final int[] WELL_SLOTS = {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25
    };
    public static final int WELL_PAGE_SIZE = WELL_SLOTS.length;
    public static final int WELL_EMPTY_SLOT = 13;
    public static final int WELL_PREV_SLOT = 18;
    public static final int WELL_NEXT_SLOT = 26;
    public static final int FOOTER_BACK_SLOT = 40;

    private static final List<StatusDef> STATUSES = readStatuses();
    private static final Set<String> KNOWN_STATUS_IDS = STATUSES.stream()
            .map(StatusDef::id)
            .collect(Collectors.toUnmodifiableSet());

    private StatusSheetKit() {}

    public enum StatusCategory {
        RESOURCE(0, "status_resource", Material.HEART_OF_THE_SEA, '\ue620', TextColor.color(0xe4bb78), "player_info_resource"),
        PRIMARY(1, "status_primary", Material.BOOK, '\ue621', TextColor.color(0xf2d68a), "player_info_primary"),
        OFFENSE(2, "status_offense", Material.IRON_SWORD, '\ue622', TextColor.color(0xe88b85), "player_info_offense"),
        DEFENSE(3, "status_defense", Material.SHIELD, '\ue623', TextColor.color(0x8eb8dc), "player_info_defense"),
        ELEMENT(4, "status_element", Material.PRISMARINE_CRYSTALS, '\ue624', TextColor.color(0xd0a6e8), "player_info_element"),
        CONDITION(5, "status_condition", Material.FERMENTED_SPIDER_EYE, '\ue625', TextColor.color(0xc096d8), "player_info_condition"),
        UTILITY(6, "status_utility", Material.FEATHER, '\ue626', TextColor.color(0x9bd498), "player_info_utility");

        private final int tabIndex;
        private final String iconRole;
        private final Material material;
        private final char miniGlyph;
        private final TextColor accent;
        private final String labelKey;

        StatusCategory(int tabIndex, String iconRole, Material material, char miniGlyph, TextColor accent, String labelKey) {
            this.tabIndex = tabIndex;
            this.iconRole = iconRole;
            this.material = material;
            this.miniGlyph = miniGlyph;
            this.accent = accent;
            this.labelKey = labelKey;
        }

        public int tabIndex() { return tabIndex; }
        public int tabSlot() { return TAB_SLOTS[tabIndex]; }
        public String iconRole() { return iconRole; }
        public Material material() { return material; }
        public char miniGlyph() { return miniGlyph; }
        public TextColor accent() { return accent; }
        public String labelKey() { return labelKey; }
    }

    public record StatusDef(String id, String label, StatusCategory category, String unit) {
        public String format(double value) {
            return formatNumber(value) + unit;
        }
    }

    private record IconSpec(String role, Material material) {}

    public static List<StatusDef> statuses() {
        return STATUSES;
    }

    public static Set<String> knownStatusIds() {
        return KNOWN_STATUS_IDS;
    }

    public static boolean useMiniGlyphs(Player viewer) {
        return !BedrockInventoryBridge.isBedrock(viewer) && ChestGuiTitle.isStatusSheetPanelApplied(viewer);
    }

    public static Component noItalic(Component component) {
        return component.decoration(TextDecoration.ITALIC, false);
    }

    public static Component categoryHeading(StatusCategory category, Component label, boolean useGlyph) {
        Component text = noItalic(label.color(category.accent()).decorate(TextDecoration.BOLD));
        if (!useGlyph) return text;
        Component glyph = Component.text(String.valueOf(category.miniGlyph()), NamedTextColor.WHITE)
                .font(STATUS_ICONS_FONT)
                .decoration(TextDecoration.BOLD, false)
                .decoration(TextDecoration.ITALIC, false);
        return Component.empty().append(glyph).append(Component.space()).append(text);
    }

    public static Component statRow(String label, String value) {
        return statRow(label, value, null, null);
    }

    public static Component statRow(String label, String value, Double delta, StatusDef def) {
        Component row = noItalic(Component.text(label, LABEL_COLOR))
                .append(Component.text("  " + value, NamedTextColor.WHITE, TextDecoration.BOLD));
        if (delta != null && delta != 0d && Double.isFinite(delta) && def != null) {
            String sign = delta > 0d ? "+" : "";
            row = row.append(Component.text(" (" + sign + def.format(delta) + ")",
                    delta > 0d ? NamedTextColor.GREEN : NamedTextColor.RED)
                    .decoration(TextDecoration.BOLD, false));
        }
        return noItalic(row);
    }

    public static ItemStack styledControl(String role, Material material, Component title, List<Component> lore) {
        ItemStack base = ActionMenu.control(ItemStack.of(material)
                .withCustomName(noItalic(title))
                .withLore(lore.stream().map(StatusSheetKit::noItalic).toList()));
        return GuiResourcePackIcons.apply(role, base).with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE);
    }

    public static ItemStack tabItem(StatusCategory category, Component label, List<Component> lore,
                                    boolean selected, boolean useGlyph) {
        ItemStack item = styledControl(category.iconRole(), category.material(),
                categoryHeading(category, label, useGlyph), lore);
        return selected ? item.with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true) : item;
    }

    public static ItemStack statEntryItem(StatusDef def, List<Component> lore) {
        IconSpec spec = statIcon(def);
        return styledControl(spec.role(), spec.material(),
                Component.text(def.label(), def.category().accent()).decorate(TextDecoration.BOLD), lore);
    }

    public static ItemStack customCard(String role, Material material, Component title, List<Component> lore) {
        return styledControl(role, material, title, lore);
    }

    public static String formatNumber(double value) {
        double normalized = value == 0d ? 0d : value;
        return new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.ROOT)).format(normalized);
    }

    private static IconSpec statIcon(StatusDef def) {
        String id = def.id();
        return switch (def.category()) {
            case RESOURCE -> switch (id) {
                case "MAX_MANA", "MAX_ENERGY" -> new IconSpec("skill", Material.ENCHANTING_TABLE);
                case "MAX_SHIELD" -> new IconSpec("status_defense", Material.SHIELD);
                default -> new IconSpec("status_resource", Material.HEART_OF_THE_SEA);
            };
            case PRIMARY -> switch (id) {
                case "STRENGTH" -> new IconSpec("status_offense", Material.IRON_SWORD);
                case "VITALITY" -> new IconSpec("status_defense", Material.SHIELD);
                case "INTELLIGENCE" -> new IconSpec("skill", Material.ENCHANTING_TABLE);
                case "AGILITY" -> new IconSpec("status_utility", Material.FEATHER);
                default -> new IconSpec("status_primary", Material.BOOK);
            };
            case OFFENSE -> {
                if (id.contains("MAGIC") || id.contains("SKILL")) {
                    yield new IconSpec("skill", Material.ENCHANTING_TABLE);
                }
                if (id.contains("LIFE_STEAL") || id.contains("FIXED_HEALTH")) {
                    yield new IconSpec("status_resource", Material.HEART_OF_THE_SEA);
                }
                yield new IconSpec("status_offense", Material.IRON_SWORD);
            }
            case DEFENSE -> {
                if (id.contains("EVASION")) {
                    yield new IconSpec("status_utility", Material.FEATHER);
                }
                yield new IconSpec("status_defense", Material.SHIELD);
            }
            case ELEMENT -> new IconSpec("status_element", Material.PRISMARINE_CRYSTALS);
            case CONDITION -> new IconSpec("status_condition", Material.FERMENTED_SPIDER_EYE);
            case UTILITY -> {
                if (id.contains("EXPERIENCE") || id.contains("DROP_RATE")) {
                    yield new IconSpec("adventure_reward", Material.GOLD_INGOT);
                }
                if (id.contains("HEALING") || id.contains("REGEN") || id.contains("BUFF_DURATION")) {
                    yield new IconSpec("status_buff", Material.POTION);
                }
                if (id.contains("COOLDOWN") || id.contains("CAST_") || id.contains("MANA_COST")
                        || id.contains("ENERGY_COST") || id.contains("PASSIVE_SKILL")) {
                    yield new IconSpec("skill", Material.ENCHANTING_TABLE);
                }
                if (id.contains("INVENTORY")) {
                    yield new IconSpec("inventory", Material.CHEST);
                }
                if (id.contains("QUEST")) {
                    yield new IconSpec("quest", Material.MAP);
                }
                yield new IconSpec("status_utility", Material.FEATHER);
            }
        };
    }

    private static List<StatusDef> readStatuses() {
        String resource = "/dev/astralrecord/server/shared/item/tooltip-statuses.tsv";
        try (var reader = new BufferedReader(new InputStreamReader(
                Objects.requireNonNull(StatusSheetKit.class.getResourceAsStream(resource), resource),
                StandardCharsets.UTF_8))) {
            return reader.lines()
                    .map(line -> line.split("\t"))
                    .map(row -> new StatusDef(
                            row[0],
                            row[1],
                            StatusCategory.valueOf(row[2]),
                            "-".equals(row[3]) ? "" : row[3]))
                    .toList();
        } catch (IOException error) {
            throw new IllegalStateException(resource, error);
        }
    }
}
