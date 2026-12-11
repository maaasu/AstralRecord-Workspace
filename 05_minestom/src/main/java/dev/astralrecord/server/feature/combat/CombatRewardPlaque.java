package dev.astralrecord.server.feature.combat;

import java.util.List;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import org.jetbrains.annotations.Nullable;

/** Java 版の戦闘報酬パックの枠と、同じ位置に重ねる本文。 */
public final class CombatRewardPlaque {
    private static final Key FONT = Key.key("astralrecord", "combat_reward_plaque");
    private static final int MIN_LINES = 5;
    private static final int MAX_LINES = 10;
    private static final int FRAME_TEXTURE_WIDTH = 192;
    private static final int MIN_FRAME_WIDTH = 96;
    private static final int MAX_FRAME_WIDTH = 512;
    private static final int SIDE_PADDING = 14;
    private static final int LINE_WIDTH_MARGIN = 8;
    private static final double SCALE = .68;
    private static final double LINE_HEIGHT = .25;
    private static final double FRAME_DEPTH = -.012;
    private static final Component EMPTY_LINE = Component.text("\uE740").font(FONT);
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    /** 討伐対象モブのレア度に応じた報酬プレートの見た目段階。 */
    public enum Tier {
        /** 最下位: フィールドモブ・ダンジョンモブ */
        COMMON,
        /** 中位: フィールドボス */
        FIELD_BOSS,
        /** 上位: ダンジョンボス */
        DUNGEON_BOSS,
        /** 最上位: ボス */
        BOSS
    }

    private CombatRewardPlaque() {}

    /** ページを切り替えても枠の位置と寸法が変わらないようにする。 */
    public static @Nullable Layout measure(List<Component> pages, boolean rare) {
        return measure(pages, Tier.BOSS, rare);
    }

    /** ページを切り替えても枠の位置と寸法が変わらないようにする。 */
    public static @Nullable Layout measure(List<Component> pages, Tier tier, boolean rare) {
        if (pages.isEmpty()) return null;
        var resolvedTier = tier == null ? Tier.COMMON : tier;
        int lineCount = MIN_LINES;
        int frameWidth = MIN_FRAME_WIDTH;
        for (var page : pages) {
            var metrics = measurePage(page);
            if (metrics.lines() > MAX_LINES || metrics.maxWidth() > MAX_FRAME_WIDTH) return null;
            lineCount = Math.max(lineCount, metrics.lines());
            frameWidth = Math.max(frameWidth, metrics.maxWidth());
        }
        return new Layout(lineCount, frameWidth, resolvedTier, rare);
    }

    private record PageMetrics(int lines, int maxWidth) {}

    private static PageMetrics measurePage(Component page) {
        var state = new WidthAccumulator();
        walk(page, false, state);
        state.finishLine();
        return new PageMetrics(state.lines, state.maxWidth);
    }

    private static void walk(Component component, boolean inheritedBold, WidthAccumulator state) {
        var boldState = component.decoration(TextDecoration.BOLD);
        boolean bold = boldState == TextDecoration.State.NOT_SET
                ? inheritedBold
                : boldState == TextDecoration.State.TRUE;
        String content = component instanceof TextComponent text
                ? text.content()
                : PLAIN.serialize(component.children(List.of()));
        for (int offset = 0; offset < content.length();) {
            int codePoint = content.codePointAt(offset);
            if (codePoint == '\n') {
                state.nextLine();
            } else if (codePoint != '\r') {
                state.add(glyphAdvance(codePoint, bold));
            }
            offset += Character.charCount(codePoint);
        }
        for (var child : component.children()) {
            walk(child, bold, state);
        }
    }

    /** Minecraft 標準フォント（default + Unifont）の実幅に近いピクセル幅を見積もる。 */
    private static int glyphAdvance(int codePoint, boolean bold) {
        int base = switch (codePoint) {
            case ' ' -> 4;
            case 'i', 'l', '!', '.', ',', ':', ';', '\'', '|', '│' -> 3;
            case 'I', 't', '[', ']', '`' -> 4;
            case 'f', 'k', '<', '>', '(', ')', '{', '}', '*', '"' -> 5;
            case '@', '~' -> 7;
            default -> codePoint < 128 ? 6 : 10;
        };
        return bold && codePoint != ' ' ? base + 1 : base;
    }

    private static final class WidthAccumulator {
        int lines = 1;
        int currentWidth = 2 * SIDE_PADDING;
        int maxWidth = 2 * SIDE_PADDING;

        void add(int advance) {
            currentWidth += advance;
        }

        void nextLine() {
            finishLine();
            lines++;
            currentWidth = 2 * SIDE_PADDING;
        }

        void finishLine() {
            if (currentWidth > maxWidth) maxWidth = currentWidth;
        }
    }

    public record Layout(int lineCount, int frameWidth, Tier tier, boolean rare) {
        public void applyBody(TextDisplayMeta meta, Component text) {
            String plain = PLAIN.serialize(text);
            int currentLines = (int) plain.chars().filter(character -> character == '\n').count() + 1;
            var body = Component.text().append(text);
            if (plain.isEmpty() || plain.endsWith("\n")) body.append(EMPTY_LINE);
            for (int line = currentLines; line < lineCount; line++) {
                body.append(Component.newline()).append(EMPTY_LINE);
            }
            applyDisplayStyle(meta, body.build(), frameWidth - 2 * SIDE_PADDING + LINE_WIDTH_MARGIN, true);
            meta.setScale(new Vec(SCALE));
        }

        public Entity createFrame() {
            int base = switch (tier) {
                case COMMON -> 0xe760;
                case FIELD_BOSS -> 0xe770;
                case DUNGEON_BOSS -> 0xe780;
                case BOSS -> rare ? 0xe720 : 0xe710;
            };
            int glyph = base + lineCount - MIN_LINES;
            var frame = new Entity(EntityType.TEXT_DISPLAY);
            frame.setNoGravity(true);
            frame.setHasPhysics(false);
            frame.editEntityMeta(TextDisplayMeta.class, meta -> {
                applyDisplayStyle(meta, Component.text(Character.toString(glyph)).font(FONT),
                        FRAME_TEXTURE_WIDTH + 1, false);
                meta.setScale(new Vec(SCALE * frameWidth / FRAME_TEXTURE_WIDTH, SCALE, SCALE));
                // 1行の枠字形を、複数行ある本文の先頭の行にそろえる。
                meta.setTranslation(new Vec(0, (lineCount - 1) * LINE_HEIGHT * SCALE, FRAME_DEPTH));
            });
            return frame;
        }
    }

    private static void applyDisplayStyle(TextDisplayMeta meta, Component text, int width, boolean shadow) {
        meta.setText(text);
        meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
        meta.setAlignment(TextDisplayMeta.Alignment.CENTER);
        meta.setLineWidth(width);
        meta.setSeeThrough(false);
        meta.setShadow(shadow);
        meta.setUseDefaultBackground(false);
        meta.setBackgroundColor(0);
        meta.setBrightness(15, 15);
    }
}
