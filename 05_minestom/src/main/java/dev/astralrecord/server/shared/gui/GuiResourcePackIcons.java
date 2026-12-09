package dev.astralrecord.server.shared.gui;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;

/** リソースパックと共通の台帳から、操作アイコンのモデルを選ぶ。 */
public final class GuiResourcePackIcons {
    private static final Map<IconKey, Integer> MODELS = loadModels();
    private static final Set<Float> GUI_IDS = MODELS.values().stream().map(Integer::floatValue)
            .collect(Collectors.toUnmodifiableSet());

    private GuiResourcePackIcons() {}

    /** 役割と素材の組み合わせが台帳にあればモデルIDを返す。 */
    public static Integer modelId(String role, Material material) {
        return MODELS.get(new IconKey(role, material.key().asString()));
    }

    /** 操作用アイコンへモデルを適用する。既存のマスター外観とモデルデータの追加要素を保持する。 */
    public static ItemStack apply(String role, ItemStack base) {
        Integer model = modelId(role, base.material());
        if (model == null || !base.material().key().asString().equals(
                base.get(DataComponents.ITEM_MODEL, base.material().key().asString()))) return base;
        CustomModelData current = base.get(DataComponents.CUSTOM_MODEL_DATA);
        List<Float> values = current == null ? List.of() : current.floats();
        if (!values.isEmpty() && values.getFirst() != 0.0f && !GUI_IDS.contains(values.getFirst())) return base;
        var floats = new ArrayList<>(values);
        if (floats.isEmpty()) floats.add(model.floatValue());
        else floats.set(0, model.floatValue());
        return base.with(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(floats,
                current == null ? List.of() : current.flags(), current == null ? List.of() : current.strings(),
                current == null ? List.of() : current.colors()));
    }

    private static Map<IconKey, Integer> loadModels() {
        try (var stream = GuiResourcePackIcons.class.getResourceAsStream("gui-icons.json")) {
            if (stream == null) throw new IllegalStateException("JAR に GUI アイコン台帳がありません。");
            var root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            if (root.get("format_version").getAsInt() != 1)
                throw new IllegalStateException("GUI アイコン台帳の形式に対応していません。");

            Map<IconKey, Integer> result = new HashMap<>();
            Set<Integer> modelIds = new HashSet<>();
            for (JsonElement element : root.getAsJsonArray("icons")) {
                var icon = element.getAsJsonObject();
                String role = icon.get("role").getAsString();
                String material = icon.get("base_item").getAsString();
                int modelId = icon.get("custom_model_data").getAsInt();
                if (role.isBlank() || Material.fromKey(material) == null
                        || modelId < 1 || modelId > 16777215 || !modelIds.add(modelId)
                        || result.putIfAbsent(new IconKey(role, material), modelId) != null) {
                    throw new IllegalStateException("GUI アイコンの定義が不正または重複しています: " + icon);
                }
            }
            return Map.copyOf(result);
        } catch (IOException error) {
            throw new IllegalStateException("GUI アイコン台帳を読み込めません。", error);
        }
    }

    private record IconKey(String role, String material) {}
}
