package dev.astralrecord.server.feature.world.stellaseed;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * ステラシードのエリアに付与できる将来の特殊効果・希少イベントの共通メタデータ。
 * 立体地図・手持ち地図・専用 GUI・HUD がこの 1 か所の定義を参照することで、
 * 今後コンテンツを追加する際も地図システム全体の改修を不要にする。
 */
final class StellaSectorMeta {
    private StellaSectorMeta() {}

    /**
     * 1 つの特殊効果・イベント表示要素。
     * badgeRgb は手持ち地図や広域表示の強調色、iconRole は GUI 等のアイコン役割識別子。
     */
    record Modifier(String id, String label, NamedTextColor color, int badgeRgb, String iconRole) {
        Modifier {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("modifier id is blank");
            if (label == null || label.isBlank()) throw new IllegalArgumentException("modifier label is blank");
            if (color == null) color = NamedTextColor.GOLD;
        }
    }

    /** 基本エリア特徴と追加モディファイアの文言を統合して返す。 */
    static List<Component> features(StellaSeedArea area, List<Modifier> modifiers) {
        if (area == null) {
            if (modifiers == null || modifiers.isEmpty()) return List.of();
            var out = new ArrayList<Component>(modifiers.size());
            for (Modifier mod : modifiers) out.add(Component.text(mod.label(), mod.color()));
            return List.copyOf(out);
        }
        var base = area.features();
        if (modifiers == null || modifiers.isEmpty()) return base;
        var out = new ArrayList<Component>(base.size() + modifiers.size());
        out.addAll(base);
        for (Modifier mod : modifiers) {
            out.add(Component.text(mod.label(), mod.color()));
        }
        return List.copyOf(out);
    }

    static boolean hasModifier(List<Modifier> modifiers) {
        return modifiers != null && !modifiers.isEmpty();
    }

    /** 代表強調色。モディファイアがあれば先頭の色、無ければ 0。 */
    static int badgeRgb(List<Modifier> modifiers) {
        return modifiers == null || modifiers.isEmpty() ? 0 : modifiers.getFirst().badgeRgb();
    }

    /** 立体地図・手持ち地図・GUI に渡す短い要約（未設定時は空文字）。 */
    static String summary(List<Modifier> modifiers) {
        if (modifiers == null || modifiers.isEmpty()) return "";
        if (modifiers.size() == 1) return modifiers.getFirst().label();
        return modifiers.getFirst().label() + " 他" + (modifiers.size() - 1) + "件";
    }
}
