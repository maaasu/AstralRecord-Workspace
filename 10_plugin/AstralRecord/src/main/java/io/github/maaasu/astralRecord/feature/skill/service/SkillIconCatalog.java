package io.github.maaasu.astralRecord.feature.skill.service;

import com.google.gson.JsonParser;
import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.skill.model.SkillDefinition;
import io.github.maaasu.astralRecord.feature.status.model.StatusRequirement;
import io.github.maaasu.astralRecord.shared.gui.GuiItemState;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import io.github.maaasu.astralRecord.feature.skill.gui.SkillLore;
import io.github.maaasu.astralRecord.infrastructure.util.CustomModelDataComponentUtil;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.HexFormat;
import java.util.Map;

/** アクションリングとアイテム表示で、パックと同じスキルアイコンを使います。 */
public final class SkillIconCatalog {
    public static final Material ITEM_MATERIAL = Material.PAPER;
    private static final int MODEL_DATA_BASE = 920000;
    private static final int TOOLTIP_GLYPH_BASE = 0xe800;
    private static final String RESOURCE = "/action-ring-icons.json";
    private static final SkillIconCatalog INSTANCE = load();

    private final Map<String, Integer> icons;
    private final String revision;
    private final String hudRevision;
    private final String bedrockHudRevision;

    private SkillIconCatalog(Map<String, Integer> icons, String revision, String hudRevision, String bedrockHudRevision) {
        this.icons = icons;
        this.revision = revision;
        this.hudRevision = hudRevision;
        this.bedrockHudRevision = bedrockHudRevision;
    }

    static int sprite(@Nullable String skillId) {
        return skillId == null ? 0 : INSTANCE.icons.getOrDefault(skillId, 0);
    }

    /**
     * スキルのアイテム表示に使うリソースパックのモデル番号を取得します。
     *
     * @param skillId スキル定義ID、または通常攻撃などの予約ID
     * @return 台帳未登録の場合は null
     */
    public static @Nullable Integer modelData(@Nullable String skillId) {
        int sprite = sprite(skillId);
        return sprite == 0 ? null : MODEL_DATA_BASE + sprite;
    }

    /** 公開パックのツールチップ用フォントや字形表に登録されたコードポイントです。 */
    public static @Nullable String tooltipGlyph(@Nullable String skillId) {
        int sprite = sprite(skillId);
        return sprite == 0 ? null : Character.toString(TOOLTIP_GLYPH_BASE + sprite);
    }

    /**
     * スキルを表す表示アイテムに、リングと共通の絵柄を適用します。
     *
     * @param fallback 表示用アイテム。名前・説明・識別用のPDCなどを引き継ぎます
     * @param skillId スキル定義ID、または通常攻撃などの予約ID
     * @return モデル適用済みのコピー。台帳未登録の場合は元のアイテム
     */
    public static @NotNull ItemStack apply(@NotNull ItemStack fallback, @Nullable String skillId) {
        Integer modelData = modelData(skillId);
        if (modelData == null) {
            return skillId == null ? fallback : SkillLore.style(fallback, skillId);
        }
        ItemStack icon = fallback.withType(ITEM_MATERIAL);
        ItemMeta meta = icon.getItemMeta();
        // 鍛冶型などの表示用 ITEM_MODEL を残すと、紙のモデル番号の振り分けが使われません。
        meta.setItemModel(ITEM_MATERIAL.getKey());
        CustomModelDataComponentUtil.writeFromInt(meta, modelData);
        icon.setItemMeta(meta);
        return SkillLore.style(icon, skillId);
    }

    /**
     * 対象者の習得・使用許可と恒常的な発動条件を、スキルカードの表示へ変換します。
     * @param skill 定義を解決できなければ null
     * @param owner プレイヤー状態が分かればその対象者
     * @param learned 習得済みか
     * @param permitted 現在使用許可があるか
     * @return 素材、使用できない理由、必要能力値の説明
     */
    public static @NotNull Presentation presentation(@Nullable SkillDefinition skill, @Nullable AstPlayer owner,
                                                      boolean learned, boolean permitted) {
        List<Component> requirements = new ArrayList<>();
        boolean levelMet = skill == null || owner == null || owner.getAccount().getLevel() >= skill.getRequiredLevel();
        boolean statusesMet = true;
        if (skill != null && !skill.getRequiredStatuses().isEmpty()) {
            var plugin = AstralRecord.getInstance();
            var statusService = plugin == null ? null : plugin.getStatusService();
            var current = owner == null ? null
                : statusService == null ? owner.getStatusSnapshot() : statusService.getStatus(owner);
            for (StatusRequirement requirement : skill.getRequiredStatuses()) {
                String text = requirement.status().getDisplayName() + " " + StatusRequirement.format(requirement.value());
                boolean met = true;
                if (current != null) {
                    double actual = current.getMaxValue(requirement.status());
                    met = actual >= requirement.value();
                    text += "（現在 " + StatusRequirement.format(actual) + "）";
                }
                if (!met) statusesMet = false;
                requirements.add(SkillLore.row("必要能力値", Component.text(text,
                    met ? NamedTextColor.WHITE : NamedTextColor.RED)));
            }
        }

        GuiItemState state = GuiItemState.skill(learned, permitted, levelMet && statusesMet);
        Component reason = state != GuiItemState.UNAVAILABLE ? null
            : Component.text(!permitted ? "使用許可がありません"
                : !levelMet ? "必要レベルが不足しています" : "必要能力値が不足しています", NamedTextColor.RED);
        return new Presentation(state, reason, List.copyOf(requirements));
    }

    /**
     * 対象者の状態を反映したスキルアイコンを生成します。
     * @param fallback 名前や操作用 PDC を持つ表示元
     * @param skillId スキル ID。絵柄未登録の場合は元の素材を利用
     * @param presentation 対象者の表示状態と条件
     * @return 状態を反映したアイコン
     */
    public static @NotNull ItemStack apply(@NotNull ItemStack fallback, @Nullable String skillId,
                                           @NotNull Presentation presentation) {
        if (!presentation.requirements().isEmpty()) {
            ItemMeta meta = fallback.getItemMeta();
            List<Component> lore = meta.lore() == null ? new ArrayList<>() : new ArrayList<>(meta.lore());
            lore.addAll(presentation.requirements());
            meta.lore(SkillLore.finish(lore));
            fallback.setItemMeta(meta);
        }
        return presentation.state() == GuiItemState.AVAILABLE ? apply(fallback, skillId)
            : SkillLore.style(presentation.state().render(fallback, presentation.reason()), skillId);
    }

    /** スキルカードに付与する状態、理由、能力値の表示行です。 */
    public record Presentation(GuiItemState state, @Nullable Component reason, List<Component> requirements) {}

    static String revision() {
        return INSTANCE.revision;
    }

    /** @return Java 版の固定 HUD 字形とスプライト台帳を合わせた互換性識別子 */
    public static String hudRevision() {
        return INSTANCE.hudRevision;
    }

    /** @return 統合版の固定 HUD データ形式とスプライト台帳を合わせた互換性識別子 */
    public static String bedrockHudRevision() {
        return INSTANCE.bedrockHudRevision;
    }

    private static SkillIconCatalog load() {
        try (var stream = SkillIconCatalog.class.getResourceAsStream(RESOURCE)) {
            if (stream == null) {
                throw new IOException("Missing action ring sprite catalog");
            }
            String json = new String(stream.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
            Map<String, Integer> icons = new HashMap<>();
            JsonParser.parseString(json).getAsJsonObject().entrySet().forEach(entry ->
                icons.put(entry.getKey(), entry.getValue().getAsInt())
            );
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String revision = HexFormat.of().formatHex(digest.digest(json.getBytes(StandardCharsets.UTF_8)));
            String hudRevision = HexFormat.of().formatHex(digest.digest(("action-ring-hud-v2\n" + json)
                .getBytes(StandardCharsets.UTF_8)));
            String bedrockHudRevision = HexFormat.of().formatHex(digest.digest(("action-ring-hud-bedrock-v3\n" + json)
                .getBytes(StandardCharsets.UTF_8)));
            return new SkillIconCatalog(Map.copyOf(icons), revision, hudRevision, bedrockHudRevision);
        } catch (IOException | NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Cannot read action ring sprite catalog", exception);
        }
    }
}
