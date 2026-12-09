package dev.astralrecord.server.shared.hud.panel;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.key.Key;

/**
 * パックの生成スクリプトが書き出した、タイトル用パネルの字形・文字フォントの配置情報。
 * 挑戦開始パネル（generate-challenge-panel.py）とキー操作メニュー（generate-menu-panel.py）が同じ形式を使う。
 * 絵柄の字送りは Minecraft の bitmap 定義と同じ整数、文字の字送りは ttf 定義を自動ヒンティングした画素を
 * oversample で割った値で、パネル上の位置を論理px で計算する。
 */
public final class PanelGlyphs {
    record Glyph(char character, int advance) {}

    record Style(Key font, int pixelsPerEm, int weightColumn, Map<Integer, Integer> overrides) {}

    record Space(double step, char positive, char negative) {}

    private static final String ADVANCES = "challenge-panel-advances.txt";
    private static final PanelGlyphs CHALLENGE = load("challenge-panel.json", "挑戦開始パネル");
    private static final PanelGlyphs MENU = load("menu-panel.json", "キー操作メニュー");

    private final String label;
    private final Key artFont;
    private final int oversample;
    private final Map<String, Glyph> glyphs;
    private final Map<String, String> heads;
    private final Map<String, Style> styles;
    private final List<Space> spaces;
    private final Map<Integer, int[]> advances;
    private final JsonObject layout;

    private PanelGlyphs(String label, Key artFont, int oversample, Map<String, Glyph> glyphs, Map<String, String> heads,
                        Map<String, Style> styles, List<Space> spaces, Map<Integer, int[]> advances, JsonObject layout) {
        this.label = label;
        this.artFont = artFont;
        this.oversample = oversample;
        this.glyphs = Map.copyOf(glyphs);
        this.heads = Map.copyOf(heads);
        this.styles = Map.copyOf(styles);
        this.spaces = List.copyOf(spaces);
        this.advances = Map.copyOf(advances);
        this.layout = layout.deepCopy();
    }

    /** @return 挑戦開始パネルの配置情報。JAR に同梱されていない場合は null */
    public static PanelGlyphs challenge() {
        return CHALLENGE;
    }

    /** @return キー操作メニューの配置情報。JAR に同梱されていない場合は null */
    public static PanelGlyphs menu() {
        return MENU;
    }

    Key artFont() {
        return artFont;
    }

    Glyph glyph(String name) {
        var glyph = glyphs.get(name);
        if (glyph == null) throw new IllegalArgumentException(label + "の字形がありません: " + name);
        return glyph;
    }

    /** @return 指定名の字形を持つ場合 true */
    public boolean hasGlyph(String name) {
        return glyphs.containsKey(name);
    }

    /** @return ボスの頭アイコンの字形名。対応する画像がなければ null */
    public String head(String role) {
        return role == null ? null : heads.get(role);
    }

    Style style(String name) {
        var style = styles.get(name);
        if (style == null) throw new IllegalArgumentException(label + "の文字行がありません: " + name);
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

    /** @return 生成スクリプトが書き出した配置の数値（論理px など） */
    public double number(String key) {
        return required(key).getAsDouble();
    }

    /** @return 生成スクリプトが書き出した配置の数値の並び */
    public List<Double> numbers(String key) {
        var values = new ArrayList<Double>();
        for (var element : required(key).getAsJsonArray()) values.add(element.getAsDouble());
        return List.copyOf(values);
    }

    /** @return 生成スクリプトが書き出した名前の並び */
    public List<String> names(String key) {
        var values = new ArrayList<String>();
        for (var element : required(key).getAsJsonArray()) values.add(element.getAsString());
        return List.copyOf(values);
    }

    private JsonElement required(String key) {
        var value = layout.get(key);
        if (value == null) throw new IllegalArgumentException(label + "の配置がありません: " + key);
        return value;
    }

    private static PanelGlyphs load(String metadata, String label) {
        try (var meta = PanelGlyphs.class.getResourceAsStream(metadata);
             var table = PanelGlyphs.class.getResourceAsStream(ADVANCES)) {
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
            List<Space> spaces = new ArrayList<>();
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
            var layout = root.has("layout") ? root.getAsJsonObject("layout") : new JsonObject();
            return new PanelGlyphs(label, Key.key(root.get("artFont").getAsString()), oversample, glyphs, heads,
                    styles, spaces, advances, layout);
        } catch (IOException | RuntimeException invalid) {
            System.getLogger(PanelGlyphs.class.getName()).log(System.Logger.Level.WARNING,
                    label + "の配置情報を読み込めません", invalid);
            return null;
        }
    }
}
