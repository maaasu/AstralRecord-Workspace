package dev.astralrecord.dev2.core;

import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.channelboost.ChannelBoosts;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.suggestion.Suggestion;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;

/** 読み込み済みのキャラクター情報と能力値を確認するコマンド。 */
final class CharacterCommands {
    private static final String STATUS_USAGE = "/status [show|detail|refresh]";
    private final PlayerSessions sessions;
    private final AstralApi api;
    private final ChannelBoosts boosts;

    private CharacterCommands(PlayerSessions sessions, AstralApi api, ChannelBoosts boosts) {
        this.sessions = sessions;
        this.api = api;
        this.boosts = boosts;
    }

    /** プレイヤー情報とステータスのコマンドを登録する。 */
    static void register(PlayerSessions sessions, AstralApi api, ChannelBoosts boosts) {
        var commands = new CharacterCommands(sessions, api, boosts);
        var manager = MinecraftServer.getCommandManager();
        manager.register(commands.statusCommand());
        manager.register(commands.playerInfoCommand(false));
        manager.register(commands.playerInfoCommand(true));
    }

    /** 表示、補正の内訳、および最大HPの再反映を登録する。 */
    private Command statusCommand() {
        Command status = new Command("status");
        status.setDefaultExecutor((sender, ctx) -> {
            if (GameCommands.hasTokenCount(ctx, 1)) {
                showStatus(sender, StatusView.SHOW);
            } else {
                sendUsage(sender, STATUS_USAGE);
            }
        });
        for (StatusView view : StatusView.values()) {
            status.addSyntax((sender, ctx) -> {
                if (GameCommands.hasTokenCount(ctx, 2)) showStatus(sender, view);
                else sendUsage(sender, STATUS_USAGE);
            }, Literal(view.name().toLowerCase(Locale.ROOT)));
        }
        return status;
    }

    /** /player info と /pi を同じ情報公開範囲で登録する。 */
    private Command playerInfoCommand(boolean shortcut) {
        Command command = new Command(shortcut ? "pi" : "player");
        String usage = shortcut ? "/pi [<playerName>]" : "/player info [<playerName>]";
        var name = Word("playerName");
        name.setSuggestionCallback((sender, ctx, suggestion) -> suggestPlayers(sender, suggestion));
        command.setDefaultExecutor((sender, ctx) -> {
            if (shortcut && GameCommands.hasTokenCount(ctx, 1)) {
                showPlayerInfo(sender, null);
            } else {
                sendUsage(sender, usage);
            }
        });
        if (shortcut) {
            command.addSyntax((sender, ctx) -> {
                if (GameCommands.hasTokenCount(ctx, 2)) showPlayerInfo(sender, ctx.get(name));
                else sendUsage(sender, usage);
            }, name);
        } else {
            var info = Literal("info");
            command.addSyntax((sender, ctx) -> {
                if (GameCommands.hasTokenCount(ctx, 2)) showPlayerInfo(sender, null);
                else sendUsage(sender, usage);
            }, info);
            command.addSyntax((sender, ctx) -> {
                if (GameCommands.hasTokenCount(ctx, 3)) showPlayerInfo(sender, ctx.get(name));
                else sendUsage(sender, usage);
            }, info, name);
        }
        return command;
    }

    /** 現在値を表示し、refresh の場合は回復を伴わず装備反映後の上限を適用する。 */
    private void showStatus(CommandSender sender, StatusView view) {
        Session session = viewerSession(sender);
        if (session == null) return;
        Player player = (Player) sender;
        CharacterState character = session.character;
        if (character == null) {
            send(player, session.language, "character_not_selected");
            return;
        }
        if (view == StatusView.REFRESH) character.health().apply(player, false);
        send(player, session.language, "command_status_health",
                "current", number(player.getHealth()),
                "maximum", number(player.getAttributeValue(Attribute.MAX_HEALTH)));
        if (view == StatusView.DETAIL) {
            send(player, session.language, "command_status_detail",
                    "vitality", number(character.classBonuses().getOrDefault("VITALITY", 0d)),
                    "bonus", number(character.classBonuses().getOrDefault("MAX_HEALTH", 0d)),
                    "unheld", number(character.health().maximumWithoutMainHand()));
            var rates = boosts.rates();
            send(player, session.language, "channel_boost_status", "exp", number(rates.exp()), "drop", number(rates.drop()));
        }
    }

    /** 本人にはキャラクター概要、他プレイヤーには名前とレベルなどの公開項目を表示する。 */
    private void showPlayerInfo(CommandSender sender, String name) {
        Session session = viewerSession(sender);
        if (session == null) return;
        Player viewer = (Player) sender;
        CharacterState ownCharacter = session.character;
        if (ownCharacter == null) {
            send(viewer, session.language, "character_not_selected");
            return;
        }
        Player target = name == null ? viewer
                : MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(name);
        if (target == viewer) {
            ownCharacter.describe(api.messages(), session.language)
                    .forEach(line -> viewer.sendMessage(Component.text(line)));
            return;
        }
        CharacterState character = target == null ? null : visibleCharacter(target);
        if (character == null) {
            send(viewer, session.language, "command_player_unavailable", "player", name);
            return;
        }
        String className = PlainTextComponentSerializer.plainText().serialize(
                LegacyComponentSerializer.legacyAmpersand().deserialize(character.className()));
        send(viewer, session.language, "character",
                "selected", "", "name", character.name(), "level", character.level(),
                "class", className, "class_level", character.classLevel());
    }

    /** 実行時と同じ条件で、状態を公開できる接続済みのプレイヤー名を補完する。 */
    private void suggestPlayers(CommandSender sender, Suggestion suggestion) {
        if (!(sender instanceof Player viewer) || !viewer.isOnline()) return;
        Session session = sessions.get(viewer);
        if (session == null || session.joining || session.transferring) return;
        String input = suggestion.getInput();
        // Minestom が末尾の空引数に付ける NUL を取り除いてから照合する。
        String partial = input.substring(input.lastIndexOf(' ') + 1).trim();
        suggestion.setLength(partial.length());
        String prefix = partial.toLowerCase(Locale.ROOT);
        MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                .filter(player -> visibleCharacter(player) != null)
                .map(Player::getUsername)
                .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .map(SuggestionEntry::new)
                .forEach(suggestion::addEntry);
    }

    /** オンラインの現行セッションで、参加と転送が完了している場合だけキャラクターを返す。 */
    private CharacterState visibleCharacter(Player player) {
        Session session = sessions.get(player);
        if (session == null || session.joining || session.transferring || !player.isOnline()) {
            return null;
        }
        return session.character;
    }

    /** 実行者が使用できる接続を返し、参加中またはコンソールの場合に案内する。 */
    private Session viewerSession(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            send(sender, "ja", "player_only");
            return null;
        }
        Session session = sessions.get(player);
        if (session == null || session.transferring || !player.isOnline()) return null;
        if (session.joining) {
            send(sender, session.language, "inventory_loading");
            return null;
        }
        return session;
    }

    /** 入力したコマンドの使用方法を案内する。 */
    private void sendUsage(CommandSender sender, String usage) {
        Session session = viewerSession(sender);
        if (session != null) send(sender, session.language, "command_usage", "usage", usage);
    }

    /** 表示言語の辞書で置換したテキストを送る。 */
    private void send(CommandSender sender, String language, String key, Object... values) {
        sender.sendMessage(Component.text(api.messages().format(language, key, values)));
    }

    /** ゲーム内のHPと補正値を小数第1位で表示する。 */
    private static String number(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private enum StatusView {
        SHOW,
        DETAIL,
        REFRESH
    }
}
