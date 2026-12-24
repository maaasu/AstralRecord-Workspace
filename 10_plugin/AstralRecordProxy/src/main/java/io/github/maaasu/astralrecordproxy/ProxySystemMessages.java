package io.github.maaasu.astralrecordproxy;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * Proxy のシステムチャット通知を共通の接頭辞（&amp;8[&amp;6AstralRecord&amp;8]&amp;r）と役割色で統一送信する。
 * プレイヤーチャット・Discord中継・DM・管理者監視ログ・切断画面は対象外とする。
 */
final class ProxySystemMessages {
    private static final Component PREFIX = Component.text("[", NamedTextColor.DARK_GRAY)
        .append(Component.text("AstralRecord", NamedTextColor.GOLD))
        .append(Component.text("]", NamedTextColor.DARK_GRAY));

    private ProxySystemMessages() { }

    static Component format(Component body) {
        return Component.empty().append(PREFIX).append(Component.space()).append(body);
    }

    static Component format(String text, NamedTextColor color) {
        return format(Component.text(text, color));
    }

    static Component success(String text) {
        return format(text, NamedTextColor.GREEN);
    }

    static Component warn(String text) {
        return format(text, NamedTextColor.YELLOW);
    }

    static Component error(String text) {
        return format(text, NamedTextColor.RED);
    }

    static Component info(String text) {
        return format(text, NamedTextColor.GRAY);
    }

    static Component usage(String commandSyntax) {
        return warn("使い方: " + commandSyntax);
    }

    static void send(Audience recipient, Component body) {
        if (recipient == null) return;
        recipient.sendMessage(format(body));
    }

    static void sendAll(Iterable<? extends Audience> recipients, Component body) {
        if (recipients == null) return;
        Component formatted = format(body);
        for (Audience recipient : recipients) {
            if (recipient != null) recipient.sendMessage(formatted);
        }
    }

    static void sendSuccess(Audience recipient, String text) {
        if (recipient == null) return;
        recipient.sendMessage(success(text));
    }

    static void sendWarn(Audience recipient, String text) {
        if (recipient == null) return;
        recipient.sendMessage(warn(text));
    }

    static void sendError(Audience recipient, String text) {
        if (recipient == null) return;
        recipient.sendMessage(error(text));
    }

    static void sendInfo(Audience recipient, String text) {
        if (recipient == null) return;
        recipient.sendMessage(info(text));
    }

    static void sendUsage(Audience recipient, String commandSyntax) {
        if (recipient == null) return;
        recipient.sendMessage(usage(commandSyntax));
    }
}
