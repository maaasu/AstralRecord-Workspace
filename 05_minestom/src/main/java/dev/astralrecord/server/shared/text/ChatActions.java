package dev.astralrecord.server.shared.text;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;

import java.net.URI;
import java.util.Locale;

/** チャット上のクリック操作（コピー・URL・コマンド入力）を一貫したホバー案内付きで付与する補助。 */
public final class ChatActions {
    private static final String COPY_KEY = "chat_click_copy";
    private static final String OPEN_URL_KEY = "chat_click_open_url";
    private static final String SUGGEST_COMMAND_KEY = "chat_click_suggest_command";

    private ChatActions() {}

    /** 指定文字列をそのまま表示しつつ、クリックでクリップボードへコピーできるようにする。 */
    public static Component copyable(String value, MessageCatalog messages, String language) {
        if (value == null) return Component.empty();
        return copyable(Component.text(value), value, messages, language);
    }

    /** 既存の Component にクリックコピーとホバー案内を付与する。 */
    public static Component copyable(Component text, String value, MessageCatalog messages, String language) {
        if (text == null) return Component.empty();
        if (value == null || value.isBlank()) return text;
        return text.clickEvent(ClickEvent.copyToClipboard(value))
                .hoverEvent(hoverLabel(messages, language, COPY_KEY, "クリックでコピー", "Click to copy"));
    }

    /** MessageCatalog を持たない画面向けに、日本語の既定案内でクリックコピーを付与する。 */
    public static Component copyable(Component text, String value) {
        return copyable(text, value, null, "ja");
    }

    /** http / https の URL のみ安全に ClickEvent.openUrl とホバー案内を付与する。 */
    public static Component openUrl(Component text, String url, MessageCatalog messages, String language) {
        if (text == null) return Component.empty();
        if (!isWebUrl(url)) return text;
        return text.clickEvent(ClickEvent.openUrl(url))
                .hoverEvent(hoverLabel(messages, language, OPEN_URL_KEY, "クリックでURLを開く", "Click to open URL"));
    }

    /** MessageCatalog を持たない画面向けに、日本語の既定案内で URL オープンを付与する。 */
    public static Component openUrl(Component text, String url) {
        return openUrl(text, url, null, "ja");
    }

    /** チャット欄へコマンドを補完入力するクリック操作とホバー案内を付与する。 */
    public static Component suggestCommand(Component text, String command, MessageCatalog messages, String language) {
        if (text == null) return Component.empty();
        if (command == null || command.isBlank() || containsControlCharacter(command)) return text;
        return text.clickEvent(ClickEvent.suggestCommand(command))
                .hoverEvent(hoverLabel(messages, language, SUGGEST_COMMAND_KEY,
                        "クリックでコマンドを入力", "Click to insert command"));
    }

    private static HoverEvent<Component> hoverLabel(MessageCatalog messages, String language,
                                                    String key, String jaFallback, String enFallback) {
        String fallback = "en".equals(language) ? enFallback : jaFallback;
        String label = messages == null ? fallback : messages.textOrDefault(language, key, fallback);
        return HoverEvent.showText(Component.text(label, NamedTextColor.GRAY));
    }

    private static boolean isWebUrl(String url) {
        if (url == null || url.isBlank() || containsControlOrWhitespace(url)) return false;
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            if (scheme == null) return false;
            String lower = scheme.toLowerCase(Locale.ROOT);
            if (!"https".equals(lower) && !"http".equals(lower)) return false;
            String host = uri.getHost();
            return host != null && !host.isBlank();
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static boolean containsControlCharacter(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) return true;
        }
        return false;
    }

    private static boolean containsControlOrWhitespace(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (Character.isISOControl(ch) || Character.isWhitespace(ch)) return true;
        }
        return false;
    }
}
