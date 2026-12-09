package dev.astralrecord.server.feature.inventory.storage.gui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonParseException;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService.Entry;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService.Kind;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService.View;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.item.Material;

final class StorageMenuLayout {
    static final int SIZE = 54;
    static final int CONTENT = 45;
    static final int PREVIOUS = 45;
    static final int BACK = 49;
    static final int GUIDE = 51;
    static final int NEXT = 53;

    private static final DateTimeFormatter ACQUIRED_LABEL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final List<Choice> CATEGORIES = List.of(
            new Choice("bundle", "バンドル", Material.BUNDLE),
            new Choice("currency", "通貨", Material.GOLD_INGOT),
            new Choice("equipment", "装備", Material.DIAMOND_CHESTPLATE),
            new Choice("pet", "ペット", Material.SADDLE),
            new Choice("pet_egg", "ペットの卵", Material.EGG),
            new Choice("material", "素材", Material.IRON_INGOT),
            new Choice("orb", "オーブ", Material.END_CRYSTAL),
            new Choice("consumable", "消耗品", Material.APPLE),
            new Choice("rune", "ルーン", Material.ENCHANTED_BOOK),
            new Choice("sigil", "シジル", Material.FIREWORK_STAR));
    private static final List<Choice> RARITIES = List.of(
            new Choice("common", "コモン", Material.QUARTZ),
            new Choice("uncommon", "アンコモン", Material.EMERALD),
            new Choice("rare", "レア", Material.DIAMOND),
            new Choice("epic", "エピック", Material.AMETHYST_SHARD),
            new Choice("legendary", "レジェンダリー", Material.GOLD_INGOT),
            new Choice("mythic", "ミシック", Material.NETHER_STAR));
    private static final List<Choice> SORT_KEYS = List.of(
            new Choice("stored", "収納順", Material.CHEST),
            new Choice("acquired", "獲得順", Material.CLOCK),
            new Choice("rarity", "レア度順", Material.NETHER_STAR),
            new Choice("sale", "売値順", Material.GOLD_NUGGET));
    private static final List<Choice> DIRECTIONS = List.of(
            new Choice("asc", "昇順", Material.PLAYER_HEAD),
            new Choice("desc", "降順", Material.PLAYER_HEAD));
    private static final Choice ALL = new Choice(null, "すべて", Material.BARRIER);

    private StorageMenuLayout() {}

    enum Filter {
        CATEGORY(46, "カテゴリ", NamedTextColor.AQUA, Material.HOPPER),
        RARITY(47, "レア度", NamedTextColor.LIGHT_PURPLE, Material.NETHER_STAR),
        SORT(48, "並び替え", NamedTextColor.YELLOW, Material.COMPASS),
        DIRECTION(50, "方向", NamedTextColor.GREEN, Material.PLAYER_HEAD),
        TAG(52, "タグ", NamedTextColor.GREEN, Material.NAME_TAG);

        final int slot;
        final String label;
        final NamedTextColor color;
        final Material icon;

        Filter(int slot, String label, NamedTextColor color, Material icon) {
            this.slot = slot;
            this.label = label;
            this.color = color;
            this.icon = icon;
        }

        List<Choice> choices(List<String> tags) {
            return switch (this) {
                case CATEGORY -> prependAll(CATEGORIES);
                case RARITY -> prependAll(RARITIES);
                case SORT -> SORT_KEYS;
                case DIRECTION -> DIRECTIONS;
                case TAG -> prependAll(tags.stream()
                        .map(StorageMenuLayout::tagChoice)
                        .sorted(Comparator.comparing(Choice::label))
                        .toList());
            };
        }
    }

    record Choice(String id, String label, Material icon) {}

    record Options(String category, String rarity, String tag, String sort, String direction) {
        static final Options DEFAULT = new Options(null, null, null, "stored", "asc");

        String selected(Filter filter) {
            return switch (filter) {
                case CATEGORY -> category;
                case RARITY -> rarity;
                case TAG -> tag;
                case SORT -> sort;
                case DIRECTION -> direction;
            };
        }

        Options select(Filter filter, String value) {
            return switch (filter) {
                case CATEGORY -> new Options(value, rarity, tag, sort, direction);
                case RARITY -> new Options(category, value, tag, sort, direction);
                case TAG -> new Options(category, rarity, value, sort, direction);
                case SORT -> new Options(category, rarity, tag, value, direction);
                case DIRECTION -> new Options(category, rarity, tag, sort, value);
            };
        }
    }

    record Row(Entry entry, JsonObject master, LocalDateTime acquired) {
        String acquiredLabel() {
            return acquired == null ? "不明" : ACQUIRED_LABEL.format(acquired);
        }

        String category() {
            return normalized(text(master, "category", entry.category()));
        }

        String rarity() {
            return normalized(text(master, "rarity", null));
        }

        List<String> tags() {
            return strings(master, "tags");
        }
    }

    record Slice<T>(int index, int total, List<T> items) {}

    static <T> Slice<T> page(List<T> all, int requested) {
        int total = Math.max(1, Math.ceilDiv(all.size(), CONTENT));
        int index = Math.clamp(requested, 0, total - 1);
        int start = index * CONTENT;
        int end = (int) Math.min(all.size(), (long) start + CONTENT);
        return new Slice<>(index, total, all.subList(start, end));
    }

    static List<Row> rows(View view) {
        return view.entries(Kind.STORAGE).stream()
                .map(row -> storedRow(row, view.item(row.itemId())))
                .filter(Objects::nonNull)
                .toList();
    }

    static Row storedRow(Entry row, JsonObject master) {
        if (master == null && row.legacyPet()) {
            boolean pet = "PET".equalsIgnoreCase(row.instanceType());
            master = new JsonObject();
            master.addProperty("name", pet ? "ペット" : "ペットの卵");
            master.addProperty("icon", pet ? "SADDLE" : "EGG");
            master.addProperty("category", pet ? "pet" : "pet_egg");
        }
        return master == null ? null : new Row(row, master, acquired(row));
    }

    static List<Row> visible(List<Row> rows, Options options) {
        Comparator<Row> stored = Comparator.comparingInt(
                row -> row.entry().slot() == null ? Integer.MAX_VALUE : row.entry().slot());
        Comparator<Row> primary = switch (options.sort()) {
            case "acquired" -> Comparator.comparing(Row::acquired, Comparator.nullsLast(Comparator.naturalOrder()));
            case "rarity" -> Comparator.comparingInt(row -> rarityRank(row.rarity()));
            case "sale" -> Comparator.comparingInt(row -> saleValue(row.master()));
            default -> stored;
        };
        if ("desc".equals(options.direction())) primary = primary.reversed();
        return rows.stream()
                .filter(row -> options.category() == null || options.category().equals(row.category()))
                .filter(row -> options.rarity() == null || options.rarity().equals(row.rarity()))
                .filter(row -> options.tag() == null || row.tags().contains(options.tag()))
                .sorted(primary.thenComparing(stored).thenComparing(row -> row.entry().id()))
                .toList();
    }

    static String label(Filter filter, String selected) {
        if (filter == Filter.TAG && selected != null) return tagChoice(selected).label();
        List<Choice> choices = filter.choices(List.of());
        return choices.stream().filter(choice -> Objects.equals(choice.id(), selected))
                .map(Choice::label).findFirst().orElse(selected == null ? ALL.label() : selected);
    }

    static String text(JsonObject data, String key, String fallback) {
        JsonElement value = data == null ? null : data.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : fallback;
    }

    static List<String> strings(JsonObject data, String key) {
        JsonElement value = data == null ? null : data.get(key);
        return value == null || !value.isJsonArray() ? List.of() : value.getAsJsonArray().asList().stream()
                .filter(JsonElement::isJsonPrimitive)
                .map(JsonElement::getAsString)
                .toList();
    }

    private static List<Choice> prependAll(List<Choice> options) {
        var choices = new ArrayList<Choice>(options.size() + 1);
        choices.add(ALL);
        choices.addAll(options);
        return List.copyOf(choices);
    }

    private static Choice tagChoice(String tag) {
        return switch (tag) {
            case "skill_gem" -> new Choice(tag, "スキルジェム", Material.AMETHYST_SHARD);
            case "orb" -> new Choice(tag, "オーブ", Material.END_CRYSTAL);
            case "enchant" -> new Choice(tag, "エンチャント", Material.ENCHANTED_BOOK);
            case "equipment_enhance" -> new Choice(tag, "装備強化", Material.SMITHING_TABLE);
            case "repair" -> new Choice(tag, "修復", Material.ANVIL);
            case "transcendence" -> new Choice(tag, "状態変化", Material.BREWING_STAND);
            case "rune" -> new Choice(tag, "ルーン", Material.PRISMARINE_SHARD);
            case "sigil" -> new Choice(tag, "シジル", Material.FIREWORK_STAR);
            case "pet_revive" -> new Choice(tag, "ペット復活", Material.TOTEM_OF_UNDYING);
            case "nexus_fusion" -> new Choice(tag, "聖典合成", Material.WRITABLE_BOOK);
            default -> new Choice(tag, tag, Material.NAME_TAG);
        };
    }

    private static String normalized(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    private static int rarityRank(String rarity) {
        for (int i = 0; i < RARITIES.size(); i++) {
            if (RARITIES.get(i).id().equals(rarity)) return i + 1;
        }
        return 0;
    }

    private static int saleValue(JsonObject item) {
        JsonElement value = item.get("saleValue");
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
                ? Math.max(0, value.getAsInt()) : 0;
    }

    static LocalDateTime acquired(Entry row) {
        String metadata = row.metadataJson();
        if (metadata != null && !metadata.isBlank()) {
            try {
                if (JsonParser.parseString(metadata) instanceof JsonObject data) {
                    LocalDateTime acquired = time(text(data, "acquiredAt", null));
                    if (acquired != null) return acquired;
                }
            } catch (JsonParseException invalid) {
                // 旧行は入庫元の日時を保持しない場合がある。
            }
        }
        LocalDateTime created = time(row.createdAt());
        return created == null ? time(row.updatedAt()) : created;
    }

    private static LocalDateTime time(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return LocalDateTime.parse(value);
        } catch (DateTimeParseException noLocalTime) {
            try {
                return OffsetDateTime.parse(value).toLocalDateTime();
            } catch (DateTimeParseException invalid) {
                return null;
            }
        }
    }
}
