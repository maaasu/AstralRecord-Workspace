package dev.astralrecord.dev2.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.challenge.ChallengeCatalog;
import dev.astralrecord.dev2.feature.challenge.panel.BossPanel;
import dev.astralrecord.dev2.feature.challenge.panel.DungeonPanel;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** 挑戦マスタと言語ファイルから、挑戦開始パネルに載せる文言を組み立てる。 */
final class ChallengePanelLabels {
    /** ボスの特徴として見せるタグの分類と並び順。地域やボス自体を示すタグは載せない。 */
    private static final List<String> TRAIT_CATEGORIES = List.of("ELEMENT", "COMBAT_ROLE", "CREATURE");
    private static final Set<String> HIDDEN_TAGS = Set.of("boss");
    private static final String HEAD_MODEL_PREFIX = "mob_head_";
    private static final Map<String, TagLabel> TAG_LABELS = loadTagLabels();

    private record TagLabel(int order, String name) {}

    private ChallengePanelLabels() {}

    static DungeonPanel.Labels dungeon(MessageCatalog messages, String language, ChallengeCatalog.Definition definition) {
        return new DungeonPanel.Labels(plain(definition.name()), info(messages, language, definition),
                messages.text(language, "challenge_panel_dungeon_scanning"),
                messages.text(language, "challenge_panel_dungeon_building"),
                messages.text(language, "challenge_panel_dungeon_complete"),
                messages.text(language, "challenge_panel_dungeon_enter"),
                messages.text(language, "challenge_panel_dungeon_rooms"),
                messages.text(language, "challenge_panel_dungeon_boss_found"),
                messages.text(language, "challenge_panel_dungeon_boss_missing"),
                messages.text(language, "challenge_panel_dungeon_banner"));
    }

    static BossPanel.Labels boss(MessageCatalog messages, String language, ChallengeCatalog.Definition definition) {
        JsonObject raw = definition.raw();
        String epithet = plain(string(raw, "title")).replaceAll("^[-―─—\\s]+|[-―─—\\s]+$", "").strip();
        int level = integer(raw, "level");
        var lore = new ArrayList<String>();
        if (raw.get("lore") instanceof JsonArray lines)
            for (JsonElement line : lines)
                if (line.isJsonPrimitive()) {
                    String text = plain(line.getAsString());
                    if (!text.isEmpty()) lore.add(text);
                }
        var traits = new ArrayList<TagLabel>();
        if (raw.get("tags") instanceof JsonArray values)
            for (JsonElement value : values) {
                if (!value.isJsonPrimitive()) continue;
                var label = TAG_LABELS.get(value.getAsString().toLowerCase(Locale.ROOT));
                if (label != null && traits.stream().noneMatch(t -> t.name().equals(label.name()))) traits.add(label);
            }
        // 属性、戦い方、種族の順に並べる。同じ分類の中ではマスタの記載順を保つ。
        traits.sort(java.util.Comparator.comparingInt(TagLabel::order));
        List<String> tags = traits.stream().map(TagLabel::name).toList();
        String model = string(raw, "iconModel");
        String head = model.startsWith(HEAD_MODEL_PREFIX) ? model.substring(HEAD_MODEL_PREFIX.length()) : null;
        int recommended = definition.recommendedLevel();
        int capacity = definition.maximumPlayers();
        return new BossPanel.Labels(plain(definition.name()),
                epithet.isEmpty() ? "" : "― " + epithet + " ―",
                level > 0 ? positional(messages.text(language, "challenge_panel_boss_level"), level) : "",
                lore, tags, head,
                messages.text(language, "challenge_panel_boss_lore_label"),
                messages.text(language, "challenge_panel_boss_preparing"),
                messages.text(language, "challenge_panel_boss_imminent"),
                messages.text(language, "challenge_panel_boss_engage"),
                recommended > 0 ? positional(messages.text(language, "challenge_panel_boss_recommended"), recommended) : "",
                capacity > 0 ? positional(messages.text(language, "challenge_panel_boss_capacity"), capacity) : "",
                messages.text(language, "challenge_panel_boss_banner"));
    }

    /** 推奨レベル・人数・制限時間・復活回数のうち、設定されている項目だけを 1 行に並べる。 */
    private static String info(MessageCatalog messages, String language, ChallengeCatalog.Definition definition) {
        var parts = new ArrayList<String>();
        if (definition.recommendedLevel() > 0)
            parts.add(positional(messages.text(language, "challenge_panel_info_level"), definition.recommendedLevel()));
        int maximum = definition.maximumPlayers();
        int minimum = Math.max(1, Math.min(definition.minimumPlayers(), maximum));
        if (maximum > 0)
            parts.add(minimum == maximum
                    ? positional(messages.text(language, "challenge_panel_info_players_fixed"), maximum)
                    : positional(messages.text(language, "challenge_panel_info_players"), minimum, maximum));
        int limit = definition.timeLimitSeconds();
        if (limit > 0)
            parts.add(positional(messages.text(language, "challenge_panel_info_time"),
                    String.format(Locale.ROOT, "%d:%02d", limit / 60, limit % 60)));
        if (definition.deathLimit() > 0)
            parts.add(positional(messages.text(language, "challenge_panel_info_revives"), definition.deathLimit()));
        return String.join(messages.text(language, "challenge_panel_info_separator"), parts);
    }

    private static String positional(String template, Object... values) {
        String result = template;
        for (int i = 0; i < values.length; i++) result = result.replace("{" + i + "}", String.valueOf(values[i]));
        return result;
    }

    /** マスタの色記号と制御文字を外し、パネルのフォントで描ける素の文字列にする。 */
    static String plain(String text) {
        if (text == null) return "";
        return text.replaceAll("(?i)[&§]x(?:[&§][0-9a-f]){6}|[&§][0-9a-fk-or]", "")
                .replaceAll("[\\p{Cc}\\p{Cf}]", "").strip();
    }

    private static String string(JsonObject raw, String key) {
        var value = raw.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    private static int integer(JsonObject raw, String key) {
        var value = raw.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return 0;
        return value.getAsInt();
    }

    private static Map<String, TagLabel> loadTagLabels() {
        try (var stream = ChallengePanelLabels.class.getResourceAsStream("/dev/astralrecord/dev2/shared/item/v1.tags.yml")) {
            if (stream == null) return Map.of();
            var root = new Yaml(new SafeConstructor(new LoaderOptions())).load(stream);
            if (!(root instanceof Map<?, ?> document) || !(document.get("tags") instanceof List<?> tags)) return Map.of();
            var labels = new HashMap<String, TagLabel>();
            for (Object entry : tags) {
                if (entry instanceof Map<?, ?> row && row.get("category") instanceof String category
                        && TRAIT_CATEGORIES.contains(category)
                        && row.get("id") instanceof String id && row.get("displayName") instanceof String name
                        && !id.isBlank() && !name.isBlank() && !HIDDEN_TAGS.contains(id.toLowerCase(Locale.ROOT)))
                    labels.putIfAbsent(id.toLowerCase(Locale.ROOT), new TagLabel(TRAIT_CATEGORIES.indexOf(category), name));
            }
            return Map.copyOf(labels);
        } catch (IOException | RuntimeException failure) {
            // タグ名が読めなくてもパネルと挑戦の進行は止めず、特徴タグを省いて表示する。
            System.getLogger(ChallengePanelLabels.class.getName()).log(System.Logger.Level.WARNING,
                    "挑戦開始パネルのタグ名を読み込めません", failure);
            return Map.of();
        }
    }
}
