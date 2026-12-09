package dev.astralrecord.server.feature.combat;

import java.util.List;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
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
    private static final int MAX_FRAME_WIDTH = 512;
    private static final int SIDE_PADDING = 16;
    private static final double SCALE = .68;
    private static final double LINE_HEIGHT = .25;
    private static final double FRAME_DEPTH = -.012;
    private static final Component EMPTY_LINE = Component.text("\uE740").font(FONT);
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private CombatRewardPlaque() {}

    /** ページを切り替えても枠の位置と寸法が変わらないようにする。 */
    public static @Nullable Layout measure(List<Component> pages, boolean rare) {
        if (pages.isEmpty()) return null;
        int lineCount = MIN_LINES;
        int frameWidth = FRAME_TEXTURE_WIDTH;
        for (var page : pages) {
            var lines = PLAIN.serialize(page).split("\n", -1);
            if (lines.length > MAX_LINES) return null;
            lineCount = Math.max(lineCount, lines.length);
            for (var line : lines) {
                // 標準フォントの全角や太字に余裕を取り、クライアント側の折り返しを避ける。
                int width = 2 * SIDE_PADDING;
                for (int offset = 0; offset < line.length();) {
                    int codePoint = line.codePointAt(offset);
                    width += codePoint == ' ' ? 5 : codePoint < 128 ? 8 : 12;
                    if (width > MAX_FRAME_WIDTH) return null;
                    offset += Character.charCount(codePoint);
                }
                frameWidth = Math.max(frameWidth, width);
            }
        }
        return new Layout(lineCount, frameWidth, rare);
    }

    public record Layout(int lineCount, int frameWidth, boolean rare) {
        public void applyBody(TextDisplayMeta meta, Component text) {
            String plain = PLAIN.serialize(text);
            int currentLines = (int) plain.chars().filter(character -> character == '\n').count() + 1;
            var body = Component.text().append(text);
            if (plain.isEmpty() || plain.endsWith("\n")) body.append(EMPTY_LINE);
            for (int line = currentLines; line < lineCount; line++) {
                body.append(Component.newline()).append(EMPTY_LINE);
            }
            applyDisplayStyle(meta, body.build(), frameWidth - 2 * SIDE_PADDING, true);
            meta.setScale(new Vec(SCALE));
        }

        public Entity createFrame() {
            int glyph = (rare ? 0xe720 : 0xe710) + lineCount - MIN_LINES;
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
