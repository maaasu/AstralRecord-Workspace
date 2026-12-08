package dev.astralrecord.dev2.feature.challenge.panel;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.key.Key;

/**
 * generate-challenge-panel.py が書き出した字形・文字フォントの配置情報。
 * 絵柄の字送りは Minecraft の bitmap 定義と同じ整数、文字の字送りは ttf 定義を自動ヒンティングした画素を
 * oversample で割った値で、パネル上の位置を論理px で計算する。
 */
public final class ChallengePanelGlyphs {
    record Glyph(char character, int advance) {}

    record Style(Key font, int pixelsPerEm, int weightColumn, Map<Integer, Integer> overrides) {}

    record Space(double step, char positive, char negative) {}

    private static final ChallengePanelGlyphs LOADED = load();

    private final Key artFont;
    private final int oversample;
    private final Map<String, Glyph> glyphs;
    private final Map<String, String> heads;
    private final Map<String, Style> styles;
    private final List<Space> spaces;
    private final Map<Integer, int[]> advances;

    private ChallengePanelGlyphs(Key artFont, int oversample, Map<String, Glyph> glyphs, Map<String, String> heads,
                                 Map<String, Style> styles, List<Space> spaces, Map<Integer, int[]> advances) {
        this.artFont = artFont;
        this.oversample = oversample;
        this.glyphs = Map.copyOf(glyphs);
        this.heads = Map.copyOf(heads);
        this.styles = Map.copyOf(styles);
        this.spaces = List.copyOf(spaces);
        this.advances = Map.copyOf(advances);
    }

    /** @return 配置情報を読み込めた場合の共有インスタンス。JAR に同梱されていない場合は null */
    public static ChallengePanelGlyphs loaded() {
        return LOADED;
    }

    Key artFont() {
        return artFont;
    }

    Glyph glyph(String name) {
        var glyph = glyphs.get(name);
        if (glyph == null) throw new IllegalArgumentException("挑戦パネルの字形がありません: " + name);
        return glyph;
    }

    /** @return ボスの頭アイコンの字形名。対応する画像がなければ null */
    String head(String role) {
        return role == null ? null : heads.get(role);
    }

    Style style(String name) {
        var style = styles.get(name);
        if (style == null) throw new IllegalArgumentException("挑戦パネルの文字行がありません: " + name);
        return style;
    }

    List<Space> spaces() {
        return spaces;
    }

    boolean covers(int codePoint) {
        return advances.containsKey(codePoint);
    }

    /** @return 指定行で 1 文字を描いたときの字送り（論理px） */
    double advance(Style style, int codePoint) {
        Integer hinted = style.overrides().get(codePoint);
        if (hinted != null) return hinted / (double) oversample;
        int[] row = advances.get(codePoint);
        if (row == null) return 0;
        long pixels = Math.round(row[style.weightColumn()] * (double) style.pixelsPerEm() / 1000.0);
        return pixels / (double) oversample;
    }

    private static ChallengePanelGlyphs load() {
        try (var meta = ChallengePanelGlyphs.class.getResourceAsStream("challenge-panel.json");
             var table = ChallengePanelGlyphs.class.getResourceAsStream("challenge-panel-advances.txt")) {
            if (meta == null || table == null) return null;
            JsonObject root = JsonParser.parseReader(new InputStreamReader(meta, StandardCharsets.UTF_8)).getAsJsonObject();
            if (root.get("version").getAsInt() != 1) return null;
            int oversample = root.get("oversample").getAsInt();
            Map<String, Glyph> glyphs = new HashMap<>();
            for (var entry : root.getAsJsonObject("glyphs").entrySet()) {
                var glyph = entry.getValue().getAsJsonObject();
                glyphs.put(entry.getKey(), new Glyph((char) glyph.get("char").getAsInt(), glyph.get("advance").getAsInt()));
            }
            Map<String, String> heads = new HashMap<>();
            for (var entry : root.getAsJsonObject("heads").entrySet()) heads.put(entry.getKey(), entry.getValue().getAsString());
            List<Space> spaces = new java.util.ArrayList<>();
            for (var element : root.getAsJsonArray("spaces")) {
                var space = element.getAsJsonObject();
                spaces.add(new Space(space.get("step").getAsDouble(), (char) space.get("positive").getAsInt(),
                        (char) space.get("negative").getAsInt()));
            }
            spaces.sort((a, b) -> Double.compare(b.step(), a.step()));
            List<Integer> weights = List.of(500, 700, 800);
            Map<String, Style> styles = new HashMap<>();
            for (var entry : root.getAsJsonObject("styles").entrySet()) {
                var style = entry.getValue().getAsJsonObject();
                Map<Integer, Integer> overrides = new HashMap<>();
                for (var override : style.getAsJsonObject("advanceOverrides").entrySet())
                    overrides.put(Integer.parseInt(override.getKey(), 16), override.getValue().getAsInt());
                int column = weights.indexOf(style.get("weight").getAsInt());
                if (column < 0) return null;
                styles.put(entry.getKey(), new Style(Key.key(style.get("font").getAsString()),
                        (int) Math.round(style.get("size").getAsDouble() * oversample), column, Map.copyOf(overrides)));
            }
            Map<Integer, int[]> advances = new HashMap<>();
            var reader = new BufferedReader(new InputStreamReader(table, StandardCharsets.US_ASCII));
            String line;
            while ((line = reader.readLine()) != null) {
                String[] fields = line.split(" ");
                if (fields.length != 4) return null;
                advances.put(Integer.parseInt(fields[0], 16), new int[] {
                        Integer.parseInt(fields[1]), Integer.parseInt(fields[2]), Integer.parseInt(fields[3])});
            }
            return new ChallengePanelGlyphs(Key.key(root.get("artFont").getAsString()), oversample, glyphs, heads,
                    styles, spaces, advances);
        } catch (IOException | RuntimeException invalid) {
            System.getLogger(ChallengePanelGlyphs.class.getName()).log(System.Logger.Level.WARNING,
                    "挑戦パネルの配置情報を読み込めません", invalid);
            return null;
        }
    }
}
