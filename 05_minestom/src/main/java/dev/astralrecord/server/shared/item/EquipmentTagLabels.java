package dev.astralrecord.server.shared.item;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** 共有タグ定義から装備種別の表示名だけを読み取る。ゲームデータの判定には使わない。 */
final class EquipmentTagLabels {
    private static final Map<String, String> LABELS = load();

    private EquipmentTagLabels() {}

    static String label(String key) {
        return LABELS.getOrDefault(key, "不明な装備種別");
    }

    private static Map<String, String> load() {
        try (var stream = EquipmentTagLabels.class.getResourceAsStream("v1.tags.yml")) {
            if (stream == null) return Map.of();
            var root = new Yaml(new SafeConstructor(new LoaderOptions())).load(stream);
            if (!(root instanceof Map<?, ?> document) || !(document.get("tags") instanceof List<?> tags))
                return Map.of();
            var labels = new HashMap<String, String>();
            for (Object entry : tags) {
                if (entry instanceof Map<?, ?> row && "EQUIPMENT".equals(row.get("category"))
                        && row.get("id") instanceof String id && row.get("displayName") instanceof String name
                        && !id.isBlank() && !name.isBlank())
                    labels.put(id.toUpperCase(Locale.ROOT), name);
            }
            return Map.copyOf(labels);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
