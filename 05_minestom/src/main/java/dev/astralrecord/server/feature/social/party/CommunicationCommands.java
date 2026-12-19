package dev.astralrecord.server.feature.social.party;

import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.StringArray;
import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.api.AstralApi.WebLoginChallenge;
import dev.astralrecord.server.shared.text.ChatActions;
import java.io.Console;
import java.io.IOException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.ConsoleSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentWord;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import dev.astralrecord.server.core.GameCommands;
import dev.astralrecord.server.core.PlayerSessions;

/** 接続プレイヤーの本人確認、個別メッセージ、Web ログインを提供する。 */
public final class CommunicationCommands {
    private static final Pattern CONTROL_CHARACTERS = Pattern.compile("\\p{Cc}");
    private static final DateTimeFormatter WEB_EXPIRATION =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z", Locale.JAPAN)
                    .withZone(ZoneId.of("Asia/Tokyo"));

    @FunctionalInterface
    public interface WhisperObserver {
        void onWhisper(Player sender, Player recipient, String message);
    }

    private final PlayerSessions sessions;
    private final AstralApi api;
    private final WhisperObserver whisperObserver;
    private final Set<UUID> webLoginPending = ConcurrentHashMap.newKeySet();

    private CommunicationCommands(PlayerSessions sessions, AstralApi api, WhisperObserver whisperObserver) {
        this.sessions = sessions;
        this.api = api;
        this.whisperObserver = whisperObserver;
    }

    /**
     * プレイヤーまたはサーバーコンソールに対応する通信コマンドを登録する。
     *
     * @param sessions 現在の接続セッション
     * @param api 辞書およびログインコードの API
     */
    public static void register(PlayerSessions sessions, AstralApi api) {
        register(sessions, api, null);
    }

    public static void register(PlayerSessions sessions, AstralApi api, WhisperObserver whisperObserver) {
        var commands = new CommunicationCommands(sessions, api, whisperObserver);
        MinecraftServer.getCommandManager().register(
                commands.uuidCommand(), commands.messageCommand(), commands.webCommand());
    }

    private Command uuidCommand() {
        Command command = new Command("uuid");
        command.setDefaultExecutor((sender, context) -> {
            if (!GameCommands.hasTokenCount(context, 1)) {
                send(sender, "command_uuid_usage");
            } else if (sender instanceof Player player) {
                showUuid(player, player);
            } else {
                send(sender, "command_target_required");
            }
        });
        var target = onlinePlayerArgument(false);
        command.addSyntax((sender, context) -> {
            if (!GameCommands.hasTokenCount(context, 2)) {
                send(sender, "command_uuid_usage");
                return;
            }
            String name = context.get(target);
            Player player = onlinePlayer(name);
            if (player == null) send(sender, "command_player_not_found", "player", name);
            else showUuid(sender, player);
        }, target);
        return command;
    }

    private void showUuid(CommandSender sender, Player target) {
        String uuid = target.getUuid().toString();
        String language = language(sender);
        Object uuidValue = sender instanceof Player
                ? ChatActions.copyable(uuid, api.messages(), language)
                : uuid;
        sender.sendMessage(api.messages().systemColored(language, "command_uuid_line",
                "player", target.getUsername(), "uuid", uuidValue));
    }

    private Command messageCommand() {
        Command command = new Command("message", "msg", "tell", "w", "whisper");
        command.setCondition((sender, input) -> sender instanceof Player);
        command.setDefaultExecutor((sender, context) -> send(sender, "command_message_usage"));
        var target = onlinePlayerArgument(true);
        var body = StringArray("message");
        command.addSyntax((sender, context) -> {
            if (sender instanceof Player player) {
                deliverMessage(player, context.get(target), String.join(" ", context.get(body)));
            }
        }, target, body);
        return command;
    }

    /**
     * 単一行のメッセージを同じサーバーの送信者と受信者だけに配信する。
     *
     * @param sender 送信した接続プレイヤー
     * @param targetName 受信者の登録名
     * @param input メッセージ本文
     */
    private void deliverMessage(Player sender, String targetName, String input) {
        if (!hasReadyConnection(sender)) {
            send(sender, "request_pending");
            return;
        }
        String text = CONTROL_CHARACTERS.matcher(input).replaceAll(" ").strip();
        if (text.isEmpty()) {
            send(sender, "command_message_usage");
            return;
        }
        if (sender.getUsername().equalsIgnoreCase(targetName)) {
            send(sender, "command_message_self");
            return;
        }
        Player target = onlinePlayer(targetName);
        if (target == null || !hasReadyConnection(target)) {
            send(sender, "command_player_not_found", "player", targetName);
            return;
        }
        if (sender.getUuid().equals(target.getUuid())) {
            send(sender, "command_message_self");
            return;
        }
        send(sender, "command_message_sent", "sender", sender.getUsername(),
                "recipient", target.getUsername(), "message", text);
        send(target, "command_message_received", "sender", sender.getUsername(),
                "recipient", target.getUsername(), "message", text);
        if (whisperObserver != null) whisperObserver.onWhisper(sender, target, text);
    }

    private Command webCommand() {
        Command command = new Command("web");
        command.setCondition((sender, input) -> sender instanceof Player || sender instanceof ConsoleSender);
        command.setDefaultExecutor((sender, context) -> send(sender, "web_login_usage"));
        var login = Literal("login");
        command.addSyntax((sender, context) -> {
            if (!GameCommands.hasTokenCount(context, 2)) send(sender, "web_login_usage");
            else if (sender instanceof Player player) issueForPlayer(player);
            else send(sender, "command_target_required");
        }, login);
        var mcid = Word("mcid");
        command.addSyntax((sender, context) -> {
            if (!GameCommands.hasTokenCount(context, 3)) send(sender, "web_login_usage");
            else if (sender instanceof ConsoleSender console) issueForConsole(console, context.get(mcid));
            else send(sender, "web_login_console_only");
        }, login, mcid);
        return command;
    }

    /** 本人の接続識別子でコードを発行し、同じ接続にだけ表示する。 */
    private void issueForPlayer(Player player) {
        Session session = sessions.get(player);
        if (!hasWebLoginConnection(player, session)) {
            send(player, "request_pending");
            return;
        }
        if (!webLoginPending.add(player.getUuid())) {
            send(player, "web_login_pending");
            return;
        }
        boolean accepted = sessions.submit(session, () -> {
            WebLoginChallenge challenge = null;
            try {
                if (hasWebLoginConnection(player, session)) {
                    challenge = api.issueWebLoginChallenge(player.getUuid(), player.getUsername());
                }
            } catch (IOException unavailable) {
                // 発行失敗の原因のみ記録し、コードは失敗時に存在しない。本人へ失敗を案内する。
                ServerExceptions.report("CommunicationCommands#issueForPlayer", unavailable);
            } finally {
                var result = challenge;
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> finishWebLogin(player, session, result));
            }
        });
        if (!accepted) webLoginPending.remove(player.getUuid());
        send(player, accepted ? "web_login_pending" : "request_pending");
    }

    private boolean hasWebLoginConnection(Player player, Session session) {
        return sessions.isCurrent(player, session) && player.isOnline()
                && !session.joining && !session.transferring;
    }

    private void finishWebLogin(Player player, Session session, WebLoginChallenge challenge) {
        try {
            if (!hasWebLoginConnection(player, session)) return;
            if (challenge == null) send(player, "web_login_failed");
            else player.sendMessage(renderChallengeComponent(session.language, challenge));
        } finally {
            // 再接続も含め、先行応答の処理が終わるまで同じユーザーの再発行を待つ。
            webLoginPending.remove(player.getUuid());
        }
    }

    /** コード発行の結果をログに書き出さず、実行者の対話端末に表示する。 */
    private void issueForConsole(ConsoleSender sender, String mcid) {
        Console terminal = System.console();
        if (terminal == null || !terminal.isTerminal()) {
            send(sender, "web_login_console_unavailable");
            return;
        }
        send(sender, "web_login_pending");
        Thread.startVirtualThread(() -> {
            try {
                WebLoginChallenge challenge = api.issueWebLoginChallengeForMcid(mcid);
                if (challenge == null) {
                    send(sender, "web_login_unknown");
                } else {
                    terminal.writer().printf("%s%n", renderChallenge("ja", challenge));
                    terminal.flush();
                }
            } catch (IOException unavailable) {
                ServerExceptions.report("CommunicationCommands#issueForConsole", unavailable);
                send(sender, "web_login_failed");
            }
        });
    }

    private String renderChallenge(String language, WebLoginChallenge challenge) {
        return api.messages().format(language, "web_login_challenge", "code", challenge.code(),
                "expires", WEB_EXPIRATION.format(challenge.expiresAt()), "url", challenge.url());
    }

    private Component renderChallengeComponent(String language, WebLoginChallenge challenge) {
        String code = challenge.code();
        String url = challenge.url();
        Component copyableCode = ChatActions.copyable(
                Component.text(code, NamedTextColor.YELLOW, TextDecoration.UNDERLINED),
                code, api.messages(), language);
        Component clickableUrl = ChatActions.openUrl(
                Component.text(url, NamedTextColor.AQUA, TextDecoration.UNDERLINED),
                url, api.messages(), language);
        return api.messages().formatComponent(language, "web_login_challenge",
                "code", copyableCode,
                "expires", WEB_EXPIRATION.format(challenge.expiresAt()),
                "url", clickableUrl);
    }

    private static Player onlinePlayer(String name) {
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(name);
        return player != null && player.isOnline() ? player : null;
    }

    /** @return 接続中で、参加準備とロビー転送の途中でない場合は true */
    private boolean hasReadyConnection(Player player) {
        Session session = sessions.get(player);
        return player.isOnline() && session != null && !session.joining && !session.transferring;
    }

    /** 空白の直後と入力途中で、現在接続中の正式なプレイヤー名を補完する。 */
    private ArgumentWord onlinePlayerArgument(boolean forMessage) {
        var argument = Word("player");
        argument.setSuggestionCallback((sender, context, suggestion) -> {
            Player viewer = sender instanceof Player player ? player : null;
            if (forMessage && (viewer == null || !hasReadyConnection(viewer))) return;
            String input = suggestion.getInput();
            int start = input.lastIndexOf(' ') + 1;
            // Minestom は空欄の補完要求の末尾に NUL を加えて解析する。
            String prefix = input.substring(start).replace("\0", "").toLowerCase(Locale.ROOT);
            if (input.endsWith("\0")) suggestion.setLength(0);
            MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                    .filter(Player::isOnline)
                    .filter(player -> !forMessage
                            || !player.getUuid().equals(viewer.getUuid()) && hasReadyConnection(player))
                    .map(Player::getUsername)
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .distinct()
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .forEach(name -> suggestion.addEntry(new SuggestionEntry(name)));
        });
        return argument;
    }

    private String language(CommandSender sender) {
        Session session = sender instanceof Player player ? sessions.get(player) : null;
        return session == null ? "ja" : session.language;
    }

    private void send(CommandSender sender, String key, Object... values) {
        String language = language(sender);
        Component message = api.messages().coloredComponent(language, key, values);
        NamedTextColor fallbackColor = switch (key) {
            case "command_player_not_found", "command_target_required" -> NamedTextColor.RED;
            case "request_pending" -> NamedTextColor.YELLOW;
            default -> null;
        };
        Component line = fallbackColor != null ? message.colorIfAbsent(fallbackColor) : message;
        if (!"command_message_sent".equals(key) && !"command_message_received".equals(key)) {
            line = api.messages().withSystemPrefix(language, line);
        }
        sender.sendMessage(line);
    }
}
