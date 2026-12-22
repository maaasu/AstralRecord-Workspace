package dev.astralrecord.server.feature.world.stellaseed;

import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import dev.astralrecord.server.core.GameCommands;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.shared.command.AdminCommandAccess;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.ConsoleSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentWord;
import net.minestom.server.command.builder.suggestion.Suggestion;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;

/**
 * ステラシード領域への管理テレポートおよびデータ削除コマンド（/stellaseed, /ss, /ステラシード）。
 * サブコマンドと対象プレイヤー・UUID のタブ補完を提供する。
 */
public final class StellaSeedCommands {
    private static final String USAGE = "/stellaseed return | /stellaseed tp [<player|uuid>] | /stellaseed delete <player|uuid>";

    private record ResolvedOwner(UUID userId, String displayName) {}

    private final StellaSeedWorlds worlds;
    private final StellaSeedPortals portals;
    private final PlayerSessions sessions;
    private final MessageCatalog messages;
    private final AdminCommandAccess access;

    private StellaSeedCommands(
            StellaSeedWorlds worlds, StellaSeedPortals portals, PlayerSessions sessions,
            MessageCatalog messages, AdminCommandAccess access) {
        this.worlds = Objects.requireNonNull(worlds);
        this.portals = Objects.requireNonNull(portals);
        this.sessions = Objects.requireNonNull(sessions);
        this.messages = Objects.requireNonNull(messages);
        this.access = Objects.requireNonNull(access);
    }

    public static void register(
            StellaSeedWorlds worlds, StellaSeedPortals portals, PlayerSessions sessions,
            MessageCatalog messages, AdminCommandAccess access) {
        var commands = new StellaSeedCommands(worlds, portals, sessions, messages, access);
        MinecraftServer.getCommandManager().register(commands.buildCommand());
    }

    private void sendSystem(CommandSender sender, Component body) {
        String language = sender instanceof Player player ? sessions.language(player) : "ja";
        sender.sendMessage(messages.withSystemPrefix(language, body));
    }

    private Command buildCommand() {
        var command = new Command("stellaseed", "ss", "ステラシード");
        // 管理者・ビルダーのほか、ステラシード内にいる通常プレイヤーも /stellaseed return を利用できるようにする。
        command.setCondition((sender, input) ->
                (sender instanceof Player p && worlds.isStellaSeed(p.getInstance()))
                        || access.conditionBuilder(true).canUse(sender, input));
        command.setDefaultExecutor((sender, context) -> sendUsage(sender));

        var tpTarget = targetArgument(false);
        var deleteTarget = targetArgument(true);

        // /stellaseed return（ステラシード内からいつでも拠点へ安全帰還できる非常導線）
        net.minestom.server.command.builder.condition.CommandCondition returnCondition = (sender, input) ->
                (sender instanceof Player p && (input != null || worlds.isStellaSeed(p.getInstance())))
                        || (input != null && sender instanceof ConsoleSender);
        command.addConditionalSyntax(returnCondition, (sender, context) -> {
            if (!GameCommands.hasTokenCount(context, 2)) {
                sendUsage(sender);
                return;
            }
            if (!(sender instanceof Player actor)) {
                sendSystem(sender, Component.text("コンソールからは /stellaseed return を実行できません。", NamedTextColor.RED));
                return;
            }
            if (!worlds.returnPlayerToBase(actor)) {
                sendSystem(actor, Component.text("ステラシード内にいるときのみ使用できます。", NamedTextColor.YELLOW));
            }
        }, Literal("return"));

        // コンソール候補には tp を出さないが、実行時は専用メッセージを返す。
        net.minestom.server.command.builder.condition.CommandCondition tpCondition = (sender, input) ->
                (sender instanceof Player p && (input != null || access.maySuggestBuilder(p)))
                        || (input != null && sender instanceof ConsoleSender);

        // /stellaseed tp（自分のステラシードへ移動）
        command.addConditionalSyntax(tpCondition, (sender, context) -> {
            if (!GameCommands.hasTokenCount(context, 2)) {
                sendUsage(sender);
                return;
            }
            if (!(sender instanceof Player actor)) {
                sendSystem(sender, Component.text("コンソールからは /stellaseed tp を実行できません。", NamedTextColor.RED));
                return;
            }
            access.runBuilder(actor, session -> executeTeleport(actor, "@s"));
        }, Literal("tp"));

        // /stellaseed tp <player|uuid>（@s リテラル分岐で Brigadier 上の赤字を防ぐ）
        command.addConditionalSyntax(tpCondition, (sender, context) -> {
            if (!GameCommands.hasTokenCount(context, 3)) {
                sendUsage(sender);
                return;
            }
            if (!(sender instanceof Player actor)) {
                sendSystem(sender, Component.text("コンソールからは /stellaseed tp を実行できません。", NamedTextColor.RED));
                return;
            }
            access.runBuilder(actor, session -> executeTeleport(actor, "@s"));
        }, Literal("tp"), Literal("@s"));
        command.addConditionalSyntax(tpCondition, (sender, context) -> {
            if (!GameCommands.hasTokenCount(context, 3)) {
                sendUsage(sender);
                return;
            }
            if (!(sender instanceof Player actor)) {
                sendSystem(sender, Component.text("コンソールからは /stellaseed tp を実行できません。", NamedTextColor.RED));
                return;
            }
            String rawTarget = context.get(tpTarget);
            access.runBuilder(actor, session -> executeTeleport(actor, rawTarget));
        }, Literal("tp"), tpTarget);

        // /stellaseed delete <player|uuid>
        command.addConditionalSyntax(access.condition(true), (sender, context) -> {
            if (!GameCommands.hasTokenCount(context, 3)) {
                sendUsage(sender);
                return;
            }
            if (sender instanceof Player actor) {
                access.run(actor, session -> executeDelete(actor, "@s"));
            } else if (sender instanceof ConsoleSender) {
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> executeDelete(sender, "@s"));
            }
        }, Literal("delete"), Literal("@s"));
        command.addConditionalSyntax(access.condition(true), (sender, context) -> {
            if (!GameCommands.hasTokenCount(context, 3)) {
                sendUsage(sender);
                return;
            }
            String rawTarget = context.get(deleteTarget);
            if (sender instanceof Player actor) {
                access.run(actor, session -> executeDelete(actor, rawTarget));
            } else if (sender instanceof ConsoleSender) {
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> executeDelete(sender, rawTarget));
            }
        }, Literal("delete"), deleteTarget);

        return command;
    }

    private void executeTeleport(Player actor, String rawTarget) {
        ResolvedOwner target = resolveOwner(actor, rawTarget);
        if (target == null) {
            sendSystem(actor, Component.text("指定されたプレイヤーまたは UUID が見つかりません: " + rawTarget,
                    NamedTextColor.RED));
            return;
        }
        if (worlds.enterAdmin(actor, target.userId(), target.displayName())) {
            sendSystem(actor, Component.text(target.displayName() + " のステラシードへ移動します。",
                    NamedTextColor.AQUA));
        } else {
            sendSystem(actor, Component.text("現在ステラシードへの移動準備中またはクールダウン中です。少し待ってからもう一度お試しください。",
                    NamedTextColor.YELLOW));
        }
    }

    private void executeDelete(CommandSender sender, String rawTarget) {
        ResolvedOwner target = resolveOwner(sender, rawTarget);
        if (target == null) {
            sendSystem(sender, Component.text("指定されたプレイヤーまたは UUID が見つかりません: " + rawTarget,
                    NamedTextColor.RED));
            return;
        }
        boolean closedGate = portals.closeOwnerGate(target.userId());
        StellaSeedWorlds.DeleteResult result = worlds.deleteWorld(target.userId());
        if (!result.existed() && !closedGate) {
            sendSystem(sender, Component.text(target.displayName() + " のステラシードデータは見つかりませんでした。",
                    NamedTextColor.YELLOW));
            return;
        }
        String evacuatedNote = result.evacuatedPlayers() > 0
                ? "（滞在中の " + result.evacuatedPlayers() + " 名を拠点へ退避）"
                : "";
        sendSystem(sender, Component.text(
                target.displayName() + " のステラシードデータを削除しました" + evacuatedNote + "。",
                NamedTextColor.GREEN));
    }

    private ResolvedOwner resolveOwner(CommandSender sender, String rawTarget) {
        if (rawTarget == null || rawTarget.isBlank()) return null;
        String token = rawTarget.strip();
        if ("@s".equalsIgnoreCase(token)) {
            return sender instanceof Player actor ? new ResolvedOwner(actor.getUuid(), actor.getUsername()) : null;
        }
        Player online = MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(token);
        if (online != null) {
            return new ResolvedOwner(online.getUuid(), online.getUsername());
        }
        List<StellaSeedWorlds.KnownOwner> known = worlds.knownOwners();
        for (StellaSeedWorlds.KnownOwner owner : known) {
            if (owner.name().equalsIgnoreCase(token)) {
                return new ResolvedOwner(owner.userId(), owner.name());
            }
        }
        try {
            UUID parsed = UUID.fromString(token);
            Player byUuid = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(parsed);
            if (byUuid != null) {
                return new ResolvedOwner(byUuid.getUuid(), byUuid.getUsername());
            }
            for (StellaSeedWorlds.KnownOwner owner : known) {
                if (owner.userId().equals(parsed)) {
                    return new ResolvedOwner(owner.userId(), owner.name());
                }
            }
            return new ResolvedOwner(parsed, parsed.toString());
        } catch (IllegalArgumentException notUuid) {
            return null;
        }
    }

    private ArgumentWord targetArgument(boolean deleteSubcommand) {
        ArgumentWord arg = Word("target");
        arg.setSuggestionCallback((sender, context, suggestion) -> {
            if (!canSuggest(sender, deleteSubcommand)) return;
            if (!matchesSubcommand(context.getInput(), deleteSubcommand ? "delete" : "tp")) return;
            suggestTargets(sender, suggestion, deleteSubcommand);
        });
        return arg;
    }

    private boolean canSuggest(CommandSender sender, boolean deleteSubcommand) {
        if (sender instanceof ConsoleSender) return deleteSubcommand;
        if (!(sender instanceof Player player)) return false;
        return deleteSubcommand ? access.maySuggest(player) : access.maySuggestBuilder(player);
    }

    private static boolean matchesSubcommand(String rawInput, String expected) {
        if (rawInput == null) return false;
        String cleaned = rawInput.replace("\0", "").stripLeading();
        if (cleaned.startsWith("/")) cleaned = cleaned.substring(1);
        String[] tokens = cleaned.split("\\s+");
        return tokens.length >= 2 && expected.equalsIgnoreCase(tokens[1]);
    }

    private void suggestTargets(CommandSender sender, Suggestion suggestion, boolean deleteSubcommand) {
        String input = suggestion.getInput();
        boolean trailingEmpty = input.endsWith("\0") || input.endsWith(" ");
        String prefix = trailingEmpty ? "" : input.substring(input.lastIndexOf(' ') + 1).replace("\0", "");
        String lowerPrefix = prefix.toLowerCase(Locale.ROOT);
        if (input.endsWith("\0")) {
            suggestion.setLength(0);
        }

        Set<String> candidates = new LinkedHashSet<>();
        if (sender instanceof Player) {
            candidates.add("@s");
        }
        if (deleteSubcommand) {
            // delete は既存データのある所有者を優先提示し、オンラインプレイヤーも続けて提示する。
            for (StellaSeedWorlds.KnownOwner owner : worlds.knownOwners()) {
                candidates.add(owner.name());
            }
            MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                    .map(Player::getUsername)
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .forEach(candidates::add);
        } else {
            MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                    .map(Player::getUsername)
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .forEach(candidates::add);
            for (StellaSeedWorlds.KnownOwner owner : worlds.knownOwners()) {
                candidates.add(owner.name());
            }
        }

        for (String candidate : candidates) {
            if (candidate.toLowerCase(Locale.ROOT).startsWith(lowerPrefix)) {
                suggestion.addEntry(new SuggestionEntry(candidate));
            }
        }
    }

    private void sendUsage(CommandSender sender) {
        if (sender instanceof Player player && !access.maySuggestBuilder(player)) {
            sendSystem(sender, Component.text("使用方法: /stellaseed return", NamedTextColor.GRAY));
            return;
        }
        sendSystem(sender, Component.text("使用方法: " + USAGE, NamedTextColor.GRAY));
    }
}
