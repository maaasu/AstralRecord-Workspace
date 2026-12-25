package dev.astralrecord.server.shared.text;

import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.entity.Player;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Dev の日本語辞書と、キー単位で日本語にフォールバックする任意の英語辞書。 */
public final class MessageCatalog {
    public static final String SYSTEM_PREFIX_KEY = "P_5940";
    private static final String SYSTEM_PREFIX_FALLBACK = "&8[&6AstralRecord&8]&r";
    private static final Pattern NAMED = Pattern.compile("\\{([a-zA-Z_][a-zA-Z0-9_]*)}");
    private static final Pattern POSITIONAL = Pattern.compile("\\{([0-9]+)}");
    private static final LegacyComponentSerializer COLORS =
            LegacyComponentSerializer.builder().character('&').hexColors().build();
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    private final Map<String, String> japanese;
    private final Map<String, String> english;
    private final MessageCatalog shared;

    private MessageCatalog(Map<String, String> japanese, Map<String, String> english, MessageCatalog shared) {
        this.japanese = japanese;
        this.english = english;
        this.shared = shared;
    }

    /** 指定のサーバールートから config/lang/ja.json と任意の config/lang/en.json を読む。 */
    public static MessageCatalog load(Path serverRoot) throws IOException {
        Path dir = serverRoot.resolve("config/lang");
        Path primary = dir.resolve("ja.json");
        Path secondary = dir.resolve("en.json");
        Map<String, String> japanese = read(primary);
        Map<String, String> english = Files.notExists(secondary) ? Map.of() : read(secondary);
        return new MessageCatalog(japanese, english, null);
    }

    /** 日本語辞書に指定の必須キーがすべて含まれることを検証し、自身を返す。 */
    public MessageCatalog requireKeys(String... requiredKeys) throws IOException {
        for (String key : requiredKeys) {
            if (!japanese.containsKey(key)) throw new IOException("ja.json に必須キーがありません: " + key);
        }
        return this;
    }

    /** 旧版辞書で不足するキーだけ、ビルド時の標準辞書を参照する。 opt-in の画面に限定する。 */
    public MessageCatalog withPackagedJapaneseFallback() throws IOException {
        try (var stream = MessageCatalog.class.getResourceAsStream("ja.json")) {
            if (stream == null) throw new IOException("同梱の日本語辞書が見つかりません");
            var bundled = new MessageCatalog(read(new InputStreamReader(stream, StandardCharsets.UTF_8)), Map.of(), null);
            return withFallback(bundled);
        }
    }

    private MessageCatalog withFallback(MessageCatalog fallback) {
        return new MessageCatalog(japanese, english, shared == null ? fallback : shared.withFallback(fallback));
    }

    private static Map<String, String> read(Path file) throws IOException {
        try {
            return read(Files.newBufferedReader(file));
        } catch (IllegalStateException | IOException ex) {
            throw new IOException("言語辞書 " + file.getFileName() + " を読み込めません: " + ex.getMessage(), ex);
        }
    }

    private static Map<String, String> read(Reader source) throws IOException {
        Map<String, String> values = new LinkedHashMap<>();
        try (JsonReader reader = new JsonReader(source)) {
            reader.setStrictness(Strictness.STRICT);
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                if (reader.peek() != JsonToken.STRING) throw new IOException("キー " + key + " の値は文字列で指定してください");
                if (values.putIfAbsent(key, reader.nextString()) != null) throw new IOException("キーが重複しています: " + key);
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException("辞書の後ろに余分なデータがあります");
        }
        return Collections.unmodifiableMap(values);
    }

    public String text(String language, String key) {
        String value = findText(language, key);
        if (value == null) throw new IllegalArgumentException("日本語メッセージがありません　" + key);
        return value;
    }

    /** 辞書にキーがない場合でも例外を出さず既定文言へフォールバックする。 */
    public String textOrDefault(String language, String key, String fallback) {
        String value = findText(language, key);
        return value != null ? value : fallback;
    }

    private String findText(String language, String key) {
        String value = "en".equals(language) ? english.get(key) : null;
        if (value == null) value = japanese.get(key);
        if (value == null && shared != null) return shared.findText(language, key);
        return value;
    }

    public boolean englishAvailable() { return !english.isEmpty(); }

    /** サーバー共通のレガシー色コード（&amp; / § / hex）パーサー。null や空文字は空 Component を返す。 */
    public static Component legacy(String text) {
        if (text == null || text.isEmpty()) return Component.empty();
        return COLORS.deserialize(text.replace('§', '&'));
    }

    /** レガシー色コード文字列（&amp; / § / hex）から装飾を除いたプレーン文字列を返す。null は空文字を返す。 */
    public static String plainText(String text) {
        if (text == null || text.isEmpty()) return "";
        return PLAIN.serialize(legacy(text));
    }

    /** Component から装飾を除いたプレーン文字列を返す。null は空文字を返す。 */
    public static String plainText(Component component) {
        if (component == null) return "";
        return PLAIN.serialize(component);
    }

    public Component component(String language, String key, Component... values) {
        return insert(legacy(text(language, key)), values);
    }

    /** 辞書インスタンス未接続時のフォールバック用に既定の接頭辞を付与する。 */
    public static Component withDefaultSystemPrefix(Component body) {
        return Component.empty().append(legacy(SYSTEM_PREFIX_FALLBACK)).append(Component.space()).append(body);
    }

    /** システムチャットの共通接頭辞タグ（P_5940）を返す。未定義時も同じ既定タグへフォールバックする。 */
    public Component systemPrefix(String language) {
        String raw = findText(language, SYSTEM_PREFIX_KEY);
        return legacy(raw != null ? raw : SYSTEM_PREFIX_FALLBACK);
    }

    public Component withSystemPrefix(String language, Component body) {
        return Component.empty().append(systemPrefix(language)).append(Component.space()).append(body);
    }

    public Component system(String language, String key, Component... values) {
        return withSystemPrefix(language, component(language, key, values));
    }

    /** 辞書キーが存在しない場合でも共通接頭辞付きでフォールバック文言を組み立てる。 */
    public Component systemOrDefault(String language, String key, String fallback, Component... values) {
        String raw = findText(language, key);
        return withSystemPrefix(language, insert(legacy(raw != null ? raw : fallback), values));
    }

    private static boolean canSend(Audience recipient) {
        return recipient != null && (!(recipient instanceof Player player) || player.isOnline());
    }

    /** システムチャットの共通送信入口。オンライン判定と共通接頭辞付与を一元化する。 */
    public void sendSystemBody(Audience recipient, String language, Component body) {
        if (!canSend(recipient)) return;
        recipient.sendMessage(withSystemPrefix(language, body));
    }

    public void sendSystem(Audience recipient, String language, String key, Component... values) {
        if (!canSend(recipient)) return;
        recipient.sendMessage(system(language, key, values));
    }

    public void sendSystemOrDefault(Audience recipient, String language, String key, String fallback, Component... values) {
        if (!canSend(recipient)) return;
        recipient.sendMessage(systemOrDefault(language, key, fallback, values));
    }

    public Component systemColored(String language, String key, Map<String, ?> values) {
        return withSystemPrefix(language, coloredComponent(language, key, values));
    }

    public Component systemColored(String language, String key, Object... pairs) {
        return withSystemPrefix(language, coloredComponent(language, key, pairs));
    }

    public void sendSystemColored(Audience recipient, String language, String key, Object... pairs) {
        if (!canSend(recipient)) return;
        recipient.sendMessage(systemColored(language, key, pairs));
    }

    /** 引数に含まれる波括弧、バックスラッシュ、ドル記号はそのまま表示する。 */
    public String format(String language, String key, Map<String, ?> values) {
        String template = text(language, key);
        if (values.isEmpty()) return template;
        return NAMED.matcher(template).replaceAll(match -> Matcher.quoteReplacement(
                values.containsKey(match.group(1)) ? String.valueOf(values.get(match.group(1))) : match.group()));
    }

    public String format(String language, String key, Object... pairs) {
        if (pairs.length == 0) return text(language, key);
        if ((pairs.length & 1) != 0) throw new IllegalArgumentException("置換引数はキーと値の組で指定してください: " + key);
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) values.putIfAbsent(String.valueOf(pairs[i]), pairs[i + 1]);
        return format(language, key, values);
    }

    /** 名前付きプレースホルダを 1 パスで Component へ埋め込む（色コードは解釈しないプレーン文言向け）。値が Component ならそのまま使用する。 */
    public Component formatComponent(String language, String key, Map<String, ?> values) {
        Component template = Component.text(text(language, key));
        if (values.isEmpty()) return template;
        return template.replaceText(builder -> builder.match(NAMED).replacement((match, placeholder) -> {
            String name = match.group(1);
            if (!values.containsKey(name)) return placeholder;
            Object value = values.get(name);
            return value instanceof Component component ? component : Component.text(String.valueOf(value));
        }));
    }

    public Component formatComponent(String language, String key, Object... pairs) {
        if (pairs.length == 0) return Component.text(text(language, key));
        if ((pairs.length & 1) != 0) throw new IllegalArgumentException("置換引数はキーと値の組で指定してください: " + key);
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) values.putIfAbsent(String.valueOf(pairs[i]), pairs[i + 1]);
        return formatComponent(language, key, values);
    }

    /**
     * テンプレートの色コード（&amp;）だけを解釈した上で、名前付きプレースホルダを 1 パスで埋め込む。
     * 引数の文字列に含まれる色コードは解釈しないため、プレイヤー入力の埋め込みに安全に使える。
     */
    public Component coloredComponent(String language, String key, Map<String, ?> values) {
        Component template = legacy(text(language, key));
        if (values.isEmpty()) return template;
        return template.replaceText(builder -> builder.match(NAMED).replacement((match, placeholder) -> {
            String name = match.group(1);
            if (!values.containsKey(name)) return placeholder;
            Object value = values.get(name);
            return value instanceof Component component ? component : Component.text(String.valueOf(value));
        }));
    }

    public Component coloredComponent(String language, String key, Object... pairs) {
        if (pairs.length == 0) return legacy(text(language, key));
        if ((pairs.length & 1) != 0) throw new IllegalArgumentException("置換引数はキーと値の組で指定してください: " + key);
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) values.putIfAbsent(String.valueOf(pairs[i]), pairs[i + 1]);
        return coloredComponent(language, key, values);
    }

    /** 画面側で装飾したテンプレートに Component を埋め込み、引数の内容やスタイルを再解釈しない。 */
    public static Component insert(Component template, Component... values) {
        if (values.length == 0) return template;
        return template.replaceText(builder -> builder.match(POSITIONAL).replacement((match, placeholder) -> {
            try {
                int index = Integer.parseInt(match.group(1));
                return index < values.length ? values[index] : placeholder;
            } catch (NumberFormatException tooLarge) {
                return placeholder;
            }
        }));
    }

    /** API 起動応答向けのコピー。返却値を編集しても辞書自体には影響しない。 */
    public JsonObject japaneseMessages() {
        JsonObject result = new JsonObject();
        japanese.forEach(result::addProperty);
        return result;
    }
}
