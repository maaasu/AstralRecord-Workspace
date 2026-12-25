package dev.astralrecord.server.shared.item;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.feature.inventory.item.PotionRecovery;
import dev.astralrecord.server.feature.inventory.persistence.NexusScriptureGrant;
import dev.astralrecord.server.shared.gui.GuiResourcePackIcons;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** Paper の共通アイテムツールチップを、表示用のスタックへ組み立てる。 */
public final class ItemTooltip {
    private static final String ROLL_RANGE = "astralrecord:roll_range:";

    public static ItemStack showRandomRanges(ItemStack item) {
        List<Component> original = item.get(DataComponents.LORE, List.of());
        if (original.stream().noneMatch(line -> line.insertion() != null && line.insertion().startsWith(ROLL_RANGE)))
            return item;
        var lore = new ArrayList<Component>();
        for (var line : original) {
            String marker = line.insertion();
            if (marker != null && marker.startsWith(ROLL_RANGE)) {
                lore.add(line.insertion(null));
                lore.add(text("&7   └" + marker.substring(ROLL_RANGE.length())));
            } else lore.add(line);
        }
        return item.withLore(lore);
    }
    private static final String STYLE = "astralrecord:shared_item";
    private static final Key FONT = Key.key("astralrecord:tooltip_icons");
    private static final LegacyComponentSerializer COLORS =
            LegacyComponentSerializer.builder().character('&').hexColors().build();
    private static final String LABEL = "&#C5D0E1";
    private static final Component DIVIDER = text("&8◈───────────◈");
    private static final JsonArray EMPTY = new JsonArray();
    private static final Map<String, Status> STATUSES =
            resource("tooltip-statuses.tsv", row -> new Status(row[1], row[2], "%".equals(row[3])));
    private static final Map<String, String> SLOT_NAMES = Map.of(
            "WEAPON", "武器", "SUBWEAPON", "補助装備", "OFF_HAND", "補助装備",
            "HEAD", "頭", "CHEST", "胴", "LEGS", "脚", "FEET", "足",
            "ACCESSORY", "アクセサリ", "SKILLBOOK", "スキルブック", "TOOL", "道具");
    private static final Map<String, String> ACCESSORY_NAMES = Map.of(
            "AMULET", "アミュレット", "TALISMAN", "タリスマン", "CHARM", "チャーム",
            "CORE", "コア", "RELIC", "レリック");

    private ItemTooltip() {}

    /** 共有ステータス定義からプレイヤー向けの日本語表示名を返す。 */
    public static String statusLabel(String statusId) {
        if (statusId == null || statusId.isBlank()) return "";
        Status entry = STATUSES.get(statusId.trim().toUpperCase(Locale.ROOT));
        return entry != null && !entry.label().isBlank() ? entry.label() : statusId;
    }

    /** 共有ステータス定義の単位（% など）に合わせて数値を整形する。 */
    public static String formatStatusValue(String statusId, double value) {
        Status entry = statusId == null ? null : STATUSES.get(statusId.trim().toUpperCase(Locale.ROOT));
        String number = java.math.BigDecimal.valueOf(value).setScale(2, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString();
        return entry != null && entry.percent() ? number + "%" : number;
    }

    static ItemStack decorate(ItemStack item, JsonObject master, String id, String name,
                              boolean javaPack, boolean bedrock, JsonObject instance,
                              Function<String, JsonObject> itemMaster) {
        return decorate(item, master, id, name, javaPack, bedrock, instance, itemMaster, null);
    }

    static ItemStack decorate(ItemStack item, JsonObject master, String id, String name,
                              boolean javaPack, boolean bedrock, JsonObject instance,
                              Function<String, JsonObject> itemMaster, Function<String, JsonObject> classMaster) {
        return decorate(item, master, id, name, javaPack, bedrock, instance, itemMaster, classMaster, false);
    }

    static ItemStack decorate(ItemStack item, JsonObject master, String id, String name,
                              boolean javaPack, boolean bedrock, JsonObject instance,
                              Function<String, JsonObject> itemMaster, Function<String, JsonObject> classMaster,
                              boolean shopPreview) {
        JsonObject gear = object(master, "equipment");
        String resolvedName = displayName(gear, id, name, instance);
        if (master == null) return item.withCustomName(ItemAppearance.enhancedTitle(text(resolvedName), instance));
        Category category = Category.from(value(master, "category"));
        Rarity rarity = Rarity.from(value(master, "rarity"));
        Component title = text(rarity.color() + resolvedName);
        if (javaPack || bedrock) {
            var glyph = Component.text(category.glyph(gear), NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false);
            if (javaPack) glyph = glyph.font(FONT);
            title = Component.empty().append(glyph).append(Component.space()).append(title);
        } else {
            title = text(rarity.color() + "◆ " + resolvedName);
        }
        var lore = new ArrayList<Component>();
        lore.add(text(rarity.stars() + "  " + rarity.labelColor() + rarity.label()
                + "&8 │ " + LABEL + category.label + "&8 | " + Objects.toString(id, "")));
        lore.add(DIVIDER);
        for (JsonElement line : array(master, "lore")) {
            if (!(line.isJsonPrimitive() && line.getAsJsonPrimitive().isString())) continue;
            String description = line.getAsString().replace('§', '&');
            if (description.startsWith("&7")) description = description.substring(2);
            lore.add(ItemLoreReference.resolveText(text("&#E8E3D6" + description), itemMaster, javaPack, bedrock));
        }
        if (gear != null) appendEquipment(lore, gear, instance, itemMaster, classMaster, shopPreview);
        JsonObject rune = object(master, "rune");
        if (rune != null) appendRune(lore, rune);
        if (category == Category.CONSUMABLE) appendRecoveryPotion(lore, master);
        JsonObject sigil = object(master, "sigil");
        if (sigil != null) appendSigil(lore, sigil);
        boolean unsellable = Boolean.parseBoolean(value(master, "unSellable"));
        if (category != Category.CURRENCY && !unsellable && !value(master, "saleValue").isBlank())
            lore.add(row("売値", "&e" + value(master, "saleValue") + "&6 ゴールド"));
        if (Boolean.parseBoolean(value(master, "unTradeable"))) lore.add(text("&c✖ 取引不可"));
        if (category != Category.CURRENCY && unsellable) lore.add(text("&c✖ 売却不可"));
        if (instance != null && instance.has("isProtected") && !instance.get("isProtected").isJsonNull()
                && instance.get("isProtected").getAsBoolean()) {
            lore.add(text("&6保護中（売却・破棄・取引不可）"));
        }
        item = ItemAppearance.durabilityVisual(item.withCustomName(ItemAppearance.enhancedTitle(title, instance)).withLore(lore), instance);
        return javaPack ? item.with(DataComponents.TOOLTIP_STYLE, STYLE) : item.without(DataComponents.TOOLTIP_STYLE);
    }

    static String plainName(JsonObject master, String id, String name, JsonObject instance) {
        return PlainTextComponentSerializer.plainText().serialize(text(displayName(object(master, "equipment"),
                id, name, instance))).strip();
    }

    static String classDisplayName(String id, Function<String, JsonObject> classMaster) {
        if (classMaster == null) return id;
        String label = value(classMaster.apply(id), "name");
        String plain = PlainTextComponentSerializer.plainText().serialize(text(label)).strip();
        return plain.isBlank() || plain.equalsIgnoreCase(id.strip()) ? "未登録のクラス" : label;
    }

    private static String displayName(JsonObject gear, String id, String name, JsonObject instance) {
        String resolvedName = name == null || name.isBlank() ? Objects.toString(id, "") : name;
        int rank = integer(instance, "transcendenceRank");
        if (rank <= 0) return resolvedName;
        for (JsonElement element : array(gear, "transcendence")) {
            if (!(element instanceof JsonObject stage) || integer(stage, "rank") != rank) continue;
            String alternative = value(object(stage, "overrides"), "name");
            return alternative.isBlank() ? resolvedName : alternative;
        }
        return resolvedName;
    }

    private static void appendRecoveryPotion(List<Component> lore, JsonObject master) {
        PotionRecovery use;
        try {
            use = PotionRecovery.from(master);
        } catch (IOException unsupported) {
            // チャンネルブースト等は別経路。通常回復の使用条件として誤表示しない。
            return;
        }
        lore.add(Component.empty());
        lore.add(text("&a ▸ 効果"));
        for (var effect : use.effects()) {
            double amount = effect.percent() ? effect.value() * 100d : effect.value();
            String shown = decimal(BigDecimal.valueOf(amount));
            lore.add(text("&8   ▹ &a" + effect.pool().label() + "&8 : &f" + shown
                    + (effect.percent() ? "%" : "") + "回復"));
        }
        lore.add(text("&b❖ 使用情報"));
        lore.add(text("&7 ▸ 待機時間: &f" + seconds(use.waitTicks())));
        lore.add(text("&7 ▸ クールタイム: &f" + seconds(use.cooldownTicks())));
        lore.add(text("&7 ▸ 消費数: &f" + use.consumeAmount()));
        lore.add(Component.empty());
    }

    private static String seconds(long ticks) {
        return decimal(BigDecimal.valueOf(ticks).divide(BigDecimal.valueOf(20))) + "秒";
    }

    private static String decimal(BigDecimal value) {
        return value.setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    private static void appendRune(List<Component> lore, JsonObject rune) {
        lore.add(Component.empty());
        lore.add(text("&a❖ ルーン効果"));
        var slots = runeLabels(rune, "targetSlots", key -> key.equals("ANY") ? "全スロット"
                : SLOT_NAMES.getOrDefault(key, "不明な装備枠"));
        lore.add(text("&7 ▸ 対象スロット: &f" + (slots.isEmpty() ? "不明な装備枠"
                : slots.contains("全スロット") ? "全スロット" : String.join(" / ", slots))));
        var tags = runeLabels(rune, "targetTags", EquipmentTagLabels::label);
        if (!tags.isEmpty()) lore.add(text("&7 ▸ 対象種別: &f" + String.join(" / ", tags)));
        int enhancement = integer(rune, "requiredEnhanceLevel");
        if (enhancement > 0) lore.add(text("&7 ▸ 必要強化: &e+" + enhancement));
        var stats = new ArrayList<Component>();
        for (var entry : array(rune, "stats")) {
            if (!(entry instanceof JsonObject definition)) continue;
            var range = object(definition, "value");
            var code = upper(definition, "status");
            var type = upper(definition, "type");
            String min = range != null ? value(range, "min") : value(definition, "value");
            String max = range != null ? value(range, "max") : "";
            var shown = stat(code, type, min, max);
            if (shown != null) stats.add(shown);
        }
        if (!stats.isEmpty()) {
            lore.add(Component.empty());
            lore.add(text("&e ▸ ステータス補正"));
            lore.addAll(stats);
        }
        lore.add(Component.empty());
    }

    private static List<String> runeLabels(JsonObject rune, String field, Function<String, String> label) {
        return array(rune, field).asList().stream().filter(JsonElement::isJsonPrimitive)
                .filter(e -> e.getAsJsonPrimitive().isString()).map(JsonElement::getAsString)
                .map(s -> label.apply(s.strip().toUpperCase(Locale.ROOT))).distinct().toList();
    }

    private static void appendSigil(List<Component> lore, JsonObject sigil) {
        lore.add(Component.empty());
        int tier = sigil.get("tier") instanceof JsonPrimitive p && p.isNumber() ? Math.max(1, p.getAsInt()) : 1;
        lore.add(text(tier > 1 ? "&d❖ シジル効果 &7(Tier " + tier + ")" : "&d❖ シジル効果"));
        String scope = value(sigil, "targetScope").strip().toUpperCase(Locale.ROOT);
        if ("ALL".equals(scope)) {
            lore.add(text("&7 ▸ 適用対象&8 : &f全スキル"));
        } else if ("TAG".equals(scope)) {
            var tags = array(sigil, "requiredTags").asList().stream()
                    .map(ItemTooltip::sigilReference)
                    .filter(s -> !s.isEmpty())
                    .toList();
            if (!tags.isEmpty()) lore.add(text("&7 ▸ 適用タグ&8 : &f" + String.join(" / ", tags)));
        } else if ("SKILL".equals(scope)) {
            var skills = array(sigil, "targetSkillIds").asList().stream()
                    .map(ItemTooltip::sigilReference)
                    .filter(s -> !s.isEmpty())
                    .toList();
            if (!skills.isEmpty()) lore.add(text("&7 ▸ 対象スキル&8 : &f" + String.join(", ", skills)));
        }
        int before = lore.size();
        for (var entry : array(sigil, "modifiers")) {
            if (!(entry instanceof JsonObject modifier) || !(modifier.get("value") instanceof JsonPrimitive amount)
                    || !amount.isNumber()) continue;
            String key = value(modifier, "status").strip();
            if (key.isEmpty()) continue;
            var status = status(key);
            BigDecimal number;
            try {
                number = amount.getAsBigDecimal();
            } catch (NumberFormatException invalid) {
                continue;
            }
            lore.add(text("&7 ▸ &b" + status.label() + "&8 : &f"
                    + (number.signum() > 0 ? "+" : "") + number.setScale(2, RoundingMode.DOWN)
                            .stripTrailingZeros().toPlainString() + (status.percent() ? "%" : "")));
        }
        if (!array(sigil, "behaviors").isEmpty()) {
            lore.add(text("&7 ▸ &d固有挙動効果あり&7（詳細は説明欄を確認）"));
        } else if (lore.size() == before) {
            lore.add(text("&7 ▸ 固有効果は説明欄を確認"));
        }
        lore.add(text("&dスキルマネージャーで装着 &8(取り外し不可)"));
        lore.add(Component.empty());
    }

    private static String sigilReference(JsonElement element) {
        if (element instanceof JsonObject ref) element = ref.get("ref");
        if (!(element instanceof JsonPrimitive primitive) || !primitive.isString()) return "";
        String s = primitive.getAsString().strip();
        int colon = s.indexOf(':');
        return colon >= 0 ? s.substring(colon + 1).strip() : s;
    }

    private static void appendEquipment(List<Component> lore, JsonObject gear, JsonObject instance,
                                        Function<String, JsonObject> itemMaster,
                                        Function<String, JsonObject> classMaster, boolean shopPreview) {
        JsonArray stats = array(gear, "stats");
        List<Component> performance = new ArrayList<>();
        if (instance == null) {
            for (JsonElement element : stats) {
                if (!(element instanceof JsonObject definition)) continue;
                JsonObject range = object(definition, "value");
                Component line = shopPreview ? shopStat(definition) : stat(value(definition, "status"),
                        value(definition, "type"), value(range, "min"), value(range, "max"));
                if (line != null) performance.add(line);
            }
        } else {
            appendInstanceStats(performance, gear, instance);
        }
        if (!performance.isEmpty()) {
            section(lore, "&6❖ 性能");
            lore.addAll(performance);
        }
        section(lore, "&b❖ 装備情報");
        String slot = upper(gear, "slot");
        if (!slot.isEmpty()) lore.add(row("スロット", "&f" + SLOT_NAMES.getOrDefault(slot, "不明")));
        if (instance != null) {
            var origins = nexusOrigins(instance);
            if (!origins.isEmpty()) {
                lore.add(row("起源", "&f" + String.join("、", origins.stream().map(NexusScriptureGrant::originName).toList())));
                lore.add(row("登録枠", "&f" + array(instance, "nexusRegisteredBooks").size() + "/" + origins.size()));
            }
        }
        String accessory = ACCESSORY_NAMES.get(upper(gear, "tag"));
        if ("ACCESSORY".equals(slot) && accessory != null) lore.add(row("アクセサリ枠", "&f" + accessory));
        if ("WEAPON".equals(slot) || "TOOL".equals(slot))
            lore.add(row("ハンド", "&f" + ("TWO".equals(upper(gear, "handType")) ? "両手" : "片手")));
        int required = integer(gear, "requiredLevel");
        if (required > 0) lore.add(row("必要Lv", "&e" + required));
        List<String> classes = new ArrayList<>();
        for (JsonElement element : array(gear, "requiredClasses")) {
            if (element instanceof JsonObject condition) {
                String id = value(condition, "classId");
                if (!id.isBlank()) classes.add(classDisplayName(id, classMaster)
                        + (classMaster == null ? " Lv." : "&7 Lv.&e") + Math.max(1, integer(condition, "level")));
            } else if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
                classes.add(classDisplayName(element.getAsString(), classMaster));
            }
        }
        if (!classes.isEmpty()) lore.add(row("必要クラス", "&f" +
                String.join(classMaster == null ? " / " : "&f, ", classes)));
        JsonArray requiredStatuses = array(gear, "requiredStatuses");
        for (JsonElement element : requiredStatuses) {
            if (!(element instanceof JsonObject status)) continue;
            lore.add(row("必要能力値", "&f" + status(value(status, "status")).label() + " " + value(status, "value")));
        }
        int maximum = instance == null ? integer(object(gear, "durability"), "max") : integer(instance, "durabilityMax");
        if (maximum > 0) {
            int remaining = instance == null ? maximum : integer(instance, "durabilityValue");
            double ratio = Math.clamp((double) remaining / maximum, 0d, 1d);
            int bars = (int) Math.round(20 * ratio);
            String barColor = ratio >= .75 ? "&2" : ratio >= .5 ? "&a" : ratio >= .25 ? "&e" : "&c";
            lore.add(row("耐久値", barColor + "|".repeat(bars) + "&7" + "|".repeat(20 - bars)
                    + "&f  " + remaining + "/" + maximum));
        }
        JsonObject enhance = object(gear, "enhance");
        if (instance != null && enhance != null) {
            int level = integer(instance, "enhanceLevel");
            int maxLevel = effectiveTranscendenceMax(gear, instance, "enhance", "maxLevel", "overridesEnhanceMaxLevel");
            lore.add(row("強化", (level > 0 ? "&e+" + level : "&f未強化")
                    + "&8 (MAX +" + maxLevel + ")"));
        }
        if (instance != null) appendSockets(lore, gear, instance, itemMaster);
    }

    private static int effectiveTranscendenceMax(JsonObject gear, JsonObject instance,
                                                 String section, String field, String flatOverride) {
        int max = integer(object(gear, section), field);
        int rank = integer(instance, "transcendenceRank");
        var stages = array(gear, "transcendence").asList().stream()
                .filter(JsonElement::isJsonObject).map(JsonElement::getAsJsonObject)
                .sorted(Comparator.comparingInt(stage -> integer(stage, "rank")))
                .toList();
        for (JsonObject stage : stages) {
            if (integer(stage, "rank") > rank) break;
            JsonObject overrides = object(object(stage, "overrides"), section);
            if (overrides != null && overrides.get(field) instanceof JsonPrimitive p && p.isNumber()) {
                max = p.getAsInt();
            } else if (stage.get(flatOverride) instanceof JsonPrimitive p && p.isNumber()) {
                max = p.getAsInt();
            }
        }
        return Math.max(0, max);
    }

    private static void appendSockets(List<Component> lore, JsonObject gear, JsonObject instance,
                                      Function<String, JsonObject> itemMaster) {
        var enchantments = sockets(instance, "enchants");
        var definition = object(gear, "enchant");
        if (definition != null || !enchantments.isEmpty()) {
            int capacity = effectiveTranscendenceMax(gear, instance, "enchant", "maxSlots", "overridesEnchantMaxSlots");
            lore.add(Component.empty());
            lore.add(text("&bエンチャント  &f" + enchantments.size() + "&7/" + capacity));
            if (enchantments.isEmpty()) lore.add(text("&8   ─ &7未付与"));
            for (JsonObject enchant : enchantments) {
                Status status = status(value(enchant, "status"));
                boolean scalar = "SCALAR".equals(upper(enchant, "type"));
                String label = scalar ? "最終" + status.label() + "乗数" : status.label();
                if (label.isBlank() || !(enchant.get("value") instanceof JsonPrimitive amount) || !amount.isNumber())
                    continue;
                String formatted = statBound(amount.getAsBigDecimal(), scalar, scalar || status.percent());
                String locked = Boolean.parseBoolean(value(enchant, "isLocked")) ? " &f[固定]" : "";
                lore.add(text("&8 [" + (integer(enchant, "slotIndex") + 1) + "] "
                        + status.color() + label + "&8 : " + formatted + locked));
            }
        }

        var runes = sockets(instance, "runes");
        int runeCapacity = integer(instance, "runeMaxSlots");
        if (runeCapacity > 0 || !runes.isEmpty()) {
            lore.add(Component.empty());
            lore.add(text("&a◆ ルーンスロット  &f" + runes.size() + "&7/" + runeCapacity));
            for (JsonObject rune : runes) {
                String id = value(rune, "itemId");
                String name = id.isBlank() ? "" : value(itemMaster.apply(id), "name");
                if (name.isBlank()) name = id.isBlank() ? "不明なルーン" : id;
                lore.add(text("&8 [" + (integer(rune, "slotIndex") + 1) + "] &a● &f" + name));
            }
            int empty = runeCapacity - runes.size();
            if (empty > 0) lore.add(text("&8 ○ &7空きスロット" + (empty == 1 ? "" : " ×" + empty)));
        }

        var origins = nexusOrigins(instance);
        if (!origins.isEmpty()) {
            var registered = array(instance, "nexusRegisteredBooks");
            lore.add(Component.empty());
            lore.add(text("&6❖ 登録スキルブック  &f" + registered.size() + "&7/" + origins.size()));
            for (JsonElement element : registered) {
                if (!(element instanceof JsonObject book)) continue;
                String bookId = value(book, "itemId");
                String bookName = bookId.isBlank() ? "" : value(itemMaster.apply(bookId), "name");
                if (bookName.isBlank()) bookName = bookId.isBlank() ? "不明なスキルブック" : bookId;
                lore.add(text("&8 ▸ &f" + bookName));
            }
            int empty = origins.size() - registered.size();
            if (empty > 0) lore.add(text("&8 ○ &7空き登録枠" + (empty == 1 ? "" : " ×" + empty)));
        }
    }

    private static List<String> nexusOrigins(JsonObject instance) {
        var origins = new ArrayList<String>();
        for (JsonElement element : array(instance, "nexusOrigins")) {
            if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
                String id = element.getAsString().strip();
                if (!id.isEmpty()) origins.add(id);
            }
        }
        return origins;
    }

    private static List<JsonObject> sockets(JsonObject instance, String key) {
        return array(instance, key).asList().stream().filter(JsonElement::isJsonObject).map(JsonElement::getAsJsonObject)
                .sorted(Comparator.comparingInt(slot -> integer(slot, "slotIndex"))).toList();
    }

    private static String randomRange(JsonObject definition) {
        var bounds = object(definition, "value");
        String min = value(bounds, "min"), max = value(bounds, "max");
        String scalar = value(definition, "value");
        if (!scalar.isBlank()) {
            String[] ends = scalar.split("\\s*[~～]\\s*", 2);
            min = ends[0];
            max = ends[ends.length - 1];
        }
        if (min.isBlank()) min = value(definition, "min");
        if (max.isBlank()) max = value(definition, "max");
        var random = object(definition, "random");
        if (random != null) {
            try {
                BigDecimal base = new BigDecimal(min);
                String range = base.add(new BigDecimal(value(random, "offsetMin"))).stripTrailingZeros().toPlainString()
                        + "～" + base.add(new BigDecimal(value(random, "offsetMax"))).stripTrailingZeros().toPlainString();
                String chance = value(random, "zeroChance");
                if (chance.isBlank() || new BigDecimal(chance).signum() == 0) return range;
                return "0 (" + new BigDecimal(chance).movePointRight(2).stripTrailingZeros().toPlainString() + "%) / " + range;
            } catch (NumberFormatException invalid) { return ""; }
        }
        if (!(min.contains("~") || min.contains("～") || max.contains("~") || max.contains("～"))) return "";
        return min.replace('~', '-').replace('～', '-') + "～" + max.replace('~', '-').replace('～', '-');
    }

    private static String normalizeStatus(String raw) {
        return raw.strip().replace(' ', '_').replace('-', '_').toUpperCase(Locale.ROOT);
    }

    private record StatKey(String status, boolean scalar) {}

    private record StatRange(BigDecimal min, BigDecimal max) {
        static final StatRange ZERO = new StatRange(BigDecimal.ZERO, BigDecimal.ZERO);
        static final StatRange ONE = new StatRange(BigDecimal.ONE, BigDecimal.ONE);

        StatRange add(StatRange other) {
            return new StatRange(min.add(other.min), max.add(other.max));
        }

        StatRange subtract(StatRange other) {
            return new StatRange(min.subtract(other.min), max.subtract(other.max));
        }

        StatRange multiply(StatRange other) {
            BigDecimal a = min.multiply(other.min), b = min.multiply(other.max);
            BigDecimal c = max.multiply(other.min), d = max.multiply(other.max);
            return new StatRange(a.min(b).min(c.min(d)), a.max(b).max(c.max(d)));
        }

        StatRange ordered() {
            return new StatRange(min.min(max), min.max(max));
        }

        boolean isZero() {
            return min.signum() == 0 && max.signum() == 0;
        }
    }

    /** 装備個体の抽選値に現在の強化上昇分を反映して性能行を組み立てる。 */
    private static void appendInstanceStats(List<Component> performance, JsonObject gear, JsonObject instance) {
        JsonArray stats = array(gear, "stats");
        int level = integer(instance, "enhanceLevel");
        int maxLevel = effectiveTranscendenceMax(gear, instance, "enhance", "maxLevel", "overridesEnhanceMaxLevel");
        var enhancements = enhanceStats(gear, level);
        var optionalMultipliers = takeOptionalMultipliers(stats, enhancements);
        Map<Integer, Map<StatKey, StatRange>> futureChanges = null;
        var baseKeys = new java.util.HashSet<StatKey>();

        for (JsonElement element : array(instance, "statRolls")) {
            if (!(element instanceof JsonObject roll)) continue;
            String rawStatus = value(roll, "status");
            if (rawStatus.isBlank()) continue;
            int order = integer(roll, "sortOrder");
            JsonObject definition = findStatDefinition(stats, rawStatus, order);
            boolean scalar = "SCALAR".equals(upper(definition, "type"));
            String normalized = normalizeStatus(rawStatus);
            StatKey key = new StatKey(normalized, scalar);

            StatRange base = parseRollBounds(value(roll, "min"), value(roll, "max"));
            if (base == null) continue;
            baseKeys.add(key);
            base = base.ordered();
            StatRange bonus = enhancements.getOrDefault(key, StatRange.ZERO);
            boolean optionalFlat = isOptionalFlat(definition);
            StatRange multiplier = optionalFlat ? optionalMultipliers.get(normalized) : null;
            StatRange current = base.add(bonus);
            StatRange displayBonus = bonus;
            if (multiplier != null) {
                current = base.multiply(multiplier).add(bonus);
                displayBonus = bonus.add(base.multiply(multiplier.subtract(StatRange.ONE)));
            }
            if (current.isZero()) {
                if (futureChanges == null) futureChanges = futureEnhanceChanges(gear, level, maxLevel);
                if (!hasNonZeroChange(futureChanges, key)) continue;
            }
            Component line = statLine(normalized, scalar, current, displayBonus, false);
            String range = order >= 0 && order < stats.size() && stats.get(order) instanceof JsonObject exact
                    && rawStatus.equalsIgnoreCase(value(exact, "status")) ? randomRange(exact) : "";
            performance.add(range.isEmpty() ? line : line.insertion(ROLL_RANGE + range));
        }

        // 基礎ロールにない補正方式を含め、強化のみで付く性能も表示する。
        for (var entry : enhancements.entrySet()) {
            StatKey key = entry.getKey();
            if (baseKeys.contains(key)) continue;
            StatRange bonus = entry.getValue();
            if (bonus.isZero()) {
                if (futureChanges == null) futureChanges = futureEnhanceChanges(gear, level, maxLevel);
                if (!hasNonZeroChange(futureChanges, key)) continue;
            }
            performance.add(statLine(key.status(), key.scalar(), bonus, StatRange.ZERO, true));
        }
    }

    @FunctionalInterface
    private interface EnhanceIncreaseConsumer {
        void accept(int step, StatKey key, StatRange amount);
    }

    private static void forEachEnhanceIncrease(JsonObject gear, int minExclusive, int maxInclusive,
                                               EnhanceIncreaseConsumer consumer) {
        if (minExclusive >= maxInclusive) return;
        for (JsonElement element : array(object(gear, "enhance"), "levels")) {
            if (!(element instanceof JsonObject entry)) continue;
            int step = parseEnhanceLevel(entry);
            if (step <= minExclusive || step > maxInclusive) continue;
            for (JsonElement incElement : array(entry, "statIncrease")) {
                if (!(incElement instanceof JsonObject inc)) continue;
                String rawStatus = value(inc, "status");
                if (rawStatus.isBlank()) continue;
                StatRange amount = parseEnhanceValue(inc);
                if (amount == null) continue;
                consumer.accept(step, new StatKey(normalizeStatus(rawStatus), "SCALAR".equals(upper(inc, "type"))), amount);
            }
        }
    }

    private static int parseEnhanceLevel(JsonObject entry) {
        String raw = value(entry, "level").strip();
        if (raw.isEmpty()) return 0;
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }

    private static Map<StatKey, StatRange> enhanceStats(JsonObject gear, int enhanceLevel) {
        var result = new java.util.LinkedHashMap<StatKey, StatRange>();
        forEachEnhanceIncrease(gear, 0, enhanceLevel, (step, key, amount) -> result.merge(key, amount, StatRange::add));
        return result;
    }

    private static Map<String, StatRange> takeOptionalMultipliers(JsonArray definitions,
                                                                   Map<StatKey, StatRange> enhancements) {
        var multipliers = new HashMap<String, StatRange>();
        for (JsonElement element : definitions) {
            if (!(element instanceof JsonObject definition) || !isOptionalFlat(definition)) continue;
            String normalized = normalizeStatus(value(definition, "status"));
            StatRange removed = enhancements.remove(new StatKey(normalized, true));
            if (removed != null) multipliers.put(normalized, removed);
        }
        return multipliers;
    }

    private static Map<Integer, Map<StatKey, StatRange>> futureEnhanceChanges(JsonObject gear,
                                                                              int currentLevel, int maxLevel) {
        var changesByLevel = new HashMap<Integer, Map<StatKey, StatRange>>();
        forEachEnhanceIncrease(gear, Math.max(0, currentLevel), maxLevel,
                (step, key, amount) -> changesByLevel.computeIfAbsent(step, ignored -> new HashMap<>())
                        .merge(key, amount, StatRange::add));
        return changesByLevel;
    }

    private static boolean hasNonZeroChange(Map<Integer, Map<StatKey, StatRange>> changesByLevel, StatKey key) {
        for (var perLevel : changesByLevel.values()) {
            StatRange change = perLevel.get(key);
            if (change != null && !change.isZero()) return true;
        }
        return false;
    }

    private static JsonObject findStatDefinition(JsonArray stats, String status, int order) {
        if (order >= 0 && order < stats.size() && stats.get(order) instanceof JsonObject definition
                && status.strip().equalsIgnoreCase(value(definition, "status").strip())) return definition;
        for (JsonElement element : stats) {
            if (element instanceof JsonObject definition
                    && status.strip().equalsIgnoreCase(value(definition, "status").strip())) return definition;
        }
        return null;
    }

    private static boolean isOptionalFlat(JsonObject definition) {
        if (definition == null || "SCALAR".equals(upper(definition, "type"))) return false;
        var random = object(definition, "random");
        if (random == null) return false;
        try {
            return decimal(random, "zeroChance", BigDecimal.ZERO).signum() > 0;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    private static StatRange parseRollBounds(String min, String max) {
        if (min.isBlank()) return null;
        try {
            BigDecimal low = new BigDecimal(min.split("[~～]", 2)[0].strip());
            BigDecimal high = max.isBlank() ? low : new BigDecimal(max.split("[~～]", 2)[0].strip());
            return new StatRange(low, high);
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private static StatRange parseEnhanceValue(JsonObject inc) {
        JsonObject rangeObj = object(inc, "value");
        if (rangeObj != null) {
            StatRange parsed = parseRollBounds(value(rangeObj, "min"), value(rangeObj, "max"));
            return parsed == null ? null : parsed.ordered();
        }
        String raw = value(inc, "value");
        if (raw.isBlank()) return null;
        try {
            String[] ends = raw.split("\\s*[~～]\\s*", 2);
            BigDecimal low = new BigDecimal(ends[0].strip());
            BigDecimal high = ends.length == 2 ? new BigDecimal(ends[1].strip()) : low;
            return new StatRange(low, high).ordered();
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private static Component statLine(String normalizedStatus, boolean scalar, StatRange current,
                                      StatRange displayBonus, boolean enhanceOnly) {
        Status status = status(normalizedStatus);
        String label = scalar ? "最終" + status.label() + "乗数" : status.label();
        boolean percent = scalar || status.percent();
        String valueText = formatRange(current, scalar, percent);
        String suffix = "";
        if (enhanceOnly) {
            suffix = " &e[強化]";
        } else if (!displayBonus.isZero()) {
            suffix = " &e[" + formatEnhanceDelta(displayBonus, scalar, percent) + "&e]";
        }
        return row(status.color() + label, valueText + suffix);
    }

    private static String formatRange(StatRange range, boolean scalar, boolean percent) {
        String text = statBound(range.min(), scalar, percent);
        if (range.min().compareTo(range.max()) != 0) text += "&8～" + statBound(range.max(), scalar, percent);
        return text;
    }

    private static String formatEnhanceDelta(StatRange delta, boolean scalar, boolean percent) {
        String text = statDeltaBound(delta.min(), scalar, percent);
        if (delta.min().compareTo(delta.max()) != 0) text += "&8～" + statDeltaBound(delta.max(), scalar, percent);
        return text;
    }

    private static String statDeltaBound(BigDecimal value, boolean scalar, boolean percent) {
        BigDecimal shown = scalar ? value.movePointRight(2) : value;
        BigDecimal rounded = shown.setScale(2, RoundingMode.DOWN);
        String number = (rounded.signum() == 0 ? shown : rounded).stripTrailingZeros().toPlainString();
        return (value.signum() < 0 ? "" : "+") + number + (percent ? "%" : "");
    }

    private record Bounds(BigDecimal min, BigDecimal max) {
        static Bounds of(BigDecimal a, BigDecimal b) { return new Bounds(a.min(b), a.max(b)); }
        boolean fixed() { return min.compareTo(max) == 0; }
        boolean includesZero() { return min.signum() <= 0 && max.signum() >= 0; }
    }

    /** 販売前の抽選範囲。保存済み個体の値や価格・確率の書式とは混ぜない。 */
    private static Component shopStat(JsonObject definition) {
        String code = value(definition, "status");
        if (code.isBlank()) return null;
        var values = object(definition, "value");
        String rawMin = value(values, "min"), rawMax = value(values, "max");
        if (rawMin.isBlank()) return null;
        if (rawMax.isBlank()) rawMax = rawMin;
        boolean scalar = "SCALAR".equals(upper(definition, "type"));
        Status status = status(code);
        String label = status.color() + (scalar ? "最終" + status.label() + "乗数" : status.label());
        boolean percentage = scalar || status.percent();
        try {
            var offsets = object(definition, "random");
            if (offsets != null) {
                if (decimal(offsets, "zeroChance", BigDecimal.ZERO).signum() > 0) return null;
                var offsetMin = decimal(offsets, "offsetMin", BigDecimal.ZERO);
                var offsetMax = decimal(offsets, "offsetMax", BigDecimal.ZERO);
                var step = decimal(offsets, "step", BigDecimal.ZERO);
                if (step.signum() <= 0 || offsetMin.compareTo(offsetMax) > 0) return null;
                var base = legacyBounds(rawMin).min();
                var bounds = Bounds.of(base.add(offsetMin), base.add(offsetMax));
                if (bounds.includesZero() && bounds.min().remainder(step).signum() == 0) return null;
                String shown = shopRange(bounds, scalar, percentage, true);
                return row(label, bounds.fixed() ? shown : "&7ランダム（" + shown + "&7）");
            }
            var low = legacyBounds(rawMin);
            var high = legacyBounds(rawMax);
            if (low.fixed() && high.fixed()) {
                if (low.min().signum() == 0 && high.max().signum() == 0) return null;
                return row(label, shopRange(Bounds.of(low.min(), high.max()), scalar, percentage, false));
            }
            if (low.includesZero() && high.includesZero()) return null;
            return row(label, "&7ランダム（下限 " + shopRange(low, scalar, percentage, true)
                    + "&7 / 上限 " + shopRange(high, scalar, percentage, true) + "&7）");
        } catch (ArithmeticException | NumberFormatException invalid) {
            return null;
        }
    }

    private static Bounds legacyBounds(String raw) {
        String[] fields = raw.split("[~～]", -1);
        BigDecimal low = new BigDecimal(fields[0].strip());
        if (fields.length == 1) return new Bounds(low, low);
        if (fields.length != 2) throw new NumberFormatException(raw);
        var range = Bounds.of(low, new BigDecimal(fields[1].strip()));
        return new Bounds(range.min().setScale(4, RoundingMode.HALF_UP),
                range.min().add(range.max().subtract(range.min()).multiply(BigDecimal.valueOf(Math.nextDown(1d))))
                        .setScale(4, RoundingMode.HALF_UP));
    }

    private static BigDecimal decimal(JsonObject row, String key, BigDecimal fallback) {
        String field = value(row, key);
        return field.isBlank() ? fallback : new BigDecimal(field);
    }

    private static String shopRange(Bounds range, boolean scalar, boolean percent, boolean exact) {
        String lower = statBound(range.min(), scalar, percent, exact);
        return range.fixed() ? lower : lower + "&8～" + statBound(range.max(), scalar, percent, exact);
    }

    private static Component stat(String code, String type, String min, String max) {
        if (code.isBlank() || min.isBlank()) return null;
        try {
            BigDecimal low = new BigDecimal(min);
            BigDecimal high = max.isBlank() ? low : new BigDecimal(max);
            if (low.signum() == 0 && high.signum() == 0) return null;
            Status status = status(code);
            boolean scalar = "SCALAR".equalsIgnoreCase(type);
            String label = scalar ? "最終" + status.label() + "乗数" : status.label();
            boolean percent = scalar || status.percent();
            String range = statBound(low, scalar, percent);
            if (low.compareTo(high) != 0) range += "&8～" + statBound(high, scalar, percent);
            return row(status.color() + label, range);
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private static String statBound(BigDecimal value, boolean scalar, boolean percent) {
        return statBound(value, scalar, percent, false);
    }

    private static String statBound(BigDecimal value, boolean scalar, boolean percent, boolean exact) {
        BigDecimal shown = scalar ? value.movePointRight(2) : value;
        BigDecimal rounded = shown.setScale(2, RoundingMode.DOWN);
        String number = (exact || rounded.signum() == 0 ? shown : rounded).stripTrailingZeros().toPlainString();
        return "&f&l" + (scalar ? "×" : value.signum() < 0 ? "" : "+") + number + (percent ? "%" : "");
    }

    /** アイテムとスキルツリーで同じステータス名・単位を使う。 */
    public static Component skillTreeEffect(String code, double amount, boolean scalar, boolean active) {
        var known = STATUSES.get(code.toUpperCase(Locale.ROOT));
        if (known == null || !Double.isFinite(amount) || amount == 0) return Component.empty();
        BigDecimal display = BigDecimal.valueOf(amount);
        if (scalar) display = display.movePointRight(2);
        var rounded = display.setScale(2, RoundingMode.DOWN);
        String number = (rounded.signum() == 0 ? display : rounded).stripTrailingZeros().toPlainString();
        return Component.text("- " + known.label() + " ", active ? NamedTextColor.WHITE : NamedTextColor.GRAY)
                .append(Component.text((amount > 0 ? "+" : "") + number + (scalar || known.percent() ? "%" : ""),
                        active ? NamedTextColor.GREEN : NamedTextColor.GRAY));
    }

    /** スキルツリーのステータス絞り込みでもツールチップと同じ識別子・表示名を使う。 */
    public static Map<String, String> statusLabels() {
        return STATUSES.entrySet().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                Map.Entry::getKey, entry -> entry.getValue().label()));
    }

    private static Status status(String code) {
        return STATUSES.getOrDefault(code.toUpperCase(Locale.ROOT), new Status(code, "", false));
    }

    static ItemStack unavailable(ItemStack display, JsonObject master, Component reason, boolean broken) {
        String role = equipmentRole(object(master, "equipment"), display.material());
        String prefix = broken ? "equipment_broken_" : "equipment_unavailable_";
        var lore = new ArrayList<Component>();
        lore.add(reason.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        lore.addAll(display.get(DataComponents.LORE, List.of()));
        ItemStack icon = ItemStack.of(Material.BARRIER).withLore(lore).withGlowing(false);
        Component title = display.get(DataComponents.CUSTOM_NAME);
        if (title != null) icon = icon.withCustomName(title);
        String style = display.get(DataComponents.TOOLTIP_STYLE);
        if (style != null) icon = icon.with(DataComponents.TOOLTIP_STYLE, style);
        var tooltip = display.get(DataComponents.TOOLTIP_DISPLAY);
        if (tooltip != null) icon = icon.with(DataComponents.TOOLTIP_DISPLAY, tooltip);
        return GuiResourcePackIcons.apply(prefix + role, icon);
    }

    private static String equipmentRole(JsonObject gear, Material material) {
        String slot = upper(gear, "slot");
        return switch (slot) {
            case "HEAD" -> "helmet";
            case "CHEST" -> "chestplate";
            case "LEGS" -> "leggings";
            case "FEET" -> "boots";
            case "SUBWEAPON", "OFF_HAND" -> "offhand";
            case "SKILLBOOK" -> "skillbook";
            default -> {
                String tag = upper(gear, "tag").toLowerCase(Locale.ROOT);
                if (GuiResourcePackIcons.modelId("equipment_unavailable_" + tag, Material.BARRIER) != null) yield tag;
                if (List.of("cartograph", "hookshot", "skill_cast_disk", "dodge_cast_disk", "main_menu").contains(tag))
                    yield "special_tool";
                yield materialRole(material, "TOOL".equals(slot) ? "special_tool" : "generic");
            }
        };
    }

    private static String materialRole(Material material, String fallback) {
        String value = material.key().value();
        return switch (value) {
            case "bow", "fishing_rod" -> value;
            case "trident" -> "spear";
            case "mace" -> "hammer";
            case "blaze_rod" -> "wand";
            case "end_rod" -> "staff";
            case "shield" -> "offhand";
            case "book", "writable_book", "written_book", "enchanted_book" -> "skillbook";
            case "crossbow", "compass", "recovery_compass", "map", "filled_map" -> "special_tool";
            default -> {
                int separator = value.lastIndexOf('_');
                String role = separator >= 0 ? value.substring(separator + 1) : value;
                yield GuiResourcePackIcons.modelId("equipment_unavailable_" + role, Material.BARRIER) != null ? role : fallback;
            }
        };
    }

    private static void section(List<Component> lore, String heading) {
        if (!DIVIDER.equals(lore.getLast())) lore.add(DIVIDER);
        lore.add(text(heading));
    }

    private static Component row(String label, String value) {
        return text(LABEL + " ▸ " + label + LABEL + ": " + value);
    }

    static Component text(String line) {
        return COLORS.deserialize(line.replace('§', '&')).decoration(TextDecoration.ITALIC, false);
    }

    private static JsonObject object(JsonObject value, String key) {
        return value != null && value.get(key) instanceof JsonObject result ? result : null;
    }

    private static JsonArray array(JsonObject value, String key) {
        return value != null && value.get(key) instanceof JsonArray result ? result : EMPTY;
    }

    private static String value(JsonObject object, String key) {
        return object != null && object.get(key) instanceof JsonPrimitive primitive
                ? primitive.getAsString() : "";
    }

    private static String upper(JsonObject object, String key) {
        return value(object, key).strip().toUpperCase(Locale.ROOT);
    }

    private static int integer(JsonObject object, String key) {
        return object != null && object.get(key) instanceof JsonPrimitive primitive
                && primitive.isNumber() ? primitive.getAsInt() : 0;
    }

    private static <T> Map<String, T> resource(String name, Function<String[], T> value) {
        Map<String, T> values = new HashMap<>();
        try (var reader = new BufferedReader(new InputStreamReader(
                Objects.requireNonNull(ItemTooltip.class.getResourceAsStream(name), name), StandardCharsets.UTF_8))) {
            for (String line : reader.lines().toList()) {
                String[] columns = line.split("\t", -1);
                if (values.putIfAbsent(columns[0], value.apply(columns)) != null)
                    throw new IllegalStateException("ツールチップの定義が重複しています " + columns[0]);
            }
        } catch (IOException failure) {
            throw new IllegalStateException(name, failure);
        }
        return Map.copyOf(values);
    }

    private record Status(String label, String category, boolean percent) {
        String color() {
            return switch (category) {
                case "RESOURCE" -> "&6";
                case "PRIMARY" -> "&a";
                case "OFFENSE" -> "&c";
                case "DEFENSE" -> "&9";
                case "ELEMENT" -> "&d";
                case "CONDITION" -> "&5";
                case "UTILITY" -> "&e";
                default -> "&b";
            };
        }
    }

    private enum Category {
        EQUIPMENT("装備", '\uE607'), CONSUMABLE("消耗品", '\uE60A'), RUNE("ルーン", '\uE60B'),
        BUNDLE("バンドル", '\uE60C'), MATERIAL("素材", '\uE60D'), ORB("オーブ", '\uE60E'),
        CURRENCY("通貨", '\uE60F'), PET("ペット", '\uE610'), PET_EGG("ペットの卵", '\uE610'),
        SIGIL("シジル", '\uE611'), UNKNOWN("不明", '\uE600');

        final String label;
        final char glyph;

        Category(String label, char glyph) { this.label = label; this.glyph = glyph; }

        static Category from(String value) {
            try { return valueOf(value.toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException unknown) { return UNKNOWN; }
        }

        String glyph(JsonObject gear) {
            if (this != EQUIPMENT) return String.valueOf(glyph);
            return String.valueOf(switch (upper(gear, "slot")) {
                case "TOOL" -> '\uE608';
                case "ACCESSORY" -> '\uE609';
                default -> switch (upper(gear, "tag")) {
                    case "SWORD" -> '\uE601';
                    case "HAMMER" -> '\uE602';
                    case "SPEAR" -> '\uE603';
                    case "BOW", "SHORTBOW", "LONGBOW" -> '\uE604';
                    case "WAND" -> '\uE605';
                    case "STAFF" -> '\uE606';
                    default -> glyph;
                };
            });
        }
    }

    private enum Rarity {
        COMMON("コモン", "&f", 1), UNCOMMON("アンコモン", "&a", 2), RARE("レア", "&b", 3),
        EPIC("エピック", "&d", 4), LEGENDARY("レジェンダリー", "&6", 5), MYTHIC("ミシック", "&c", 5),
        UNKNOWN("不明", "&7", 0);

        private final String label;
        private final String color;
        private final int stars;

        Rarity(String label, String color, int stars) {
            this.label = label;
            this.color = color;
            this.stars = stars;
        }

        static Rarity from(String value) {
            try { return valueOf(value.toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException unknown) { return UNKNOWN; }
        }

        String label() { return label; }
        String color() { return color; }
        String labelColor() { return this == COMMON ? "&7" : color; }
        String stars() {
            if (this == UNKNOWN) return "&7─";
            if (this == MYTHIC) return color + "★★★★★";
            return labelColor() + "★".repeat(stars) + "&8" + "☆".repeat(5 - stars);
        }
    }
}
