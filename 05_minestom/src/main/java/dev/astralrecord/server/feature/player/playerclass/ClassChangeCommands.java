package dev.astralrecord.server.feature.player.playerclass;

import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.Objects;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.ConsoleSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandContext;
import net.minestom.server.entity.Player;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.shared.command.AdminCommandAccess;

/** 旧版の管理者向け転職。キャラクター未選択・再読込中・別接続への転職は許可しない。 */
public final class ClassChangeCommands {
    private static final String DENIED = "P_5061";
    private static final String UNAVAILABLE = "P_5062";
    private static final String USAGE = "/class [change <classId> [player]|level <classId> <level|+delta|-delta> [player]]";

    private final PlayerSessions sessions;
    private final MessageCatalog messages;
    private final AdminCommandAccess admins;
    private final ClassSelectionActions selection;

    private record Actor(Player player, PlayerSessions.Session session, long generation, UUID lease) {}

    private ClassChangeCommands(PlayerSessions sessions, MessageCatalog messages, AdminCommandAccess admins,
                                ClassSelectionActions selection) {
        this.sessions = sessions;
        this.messages = messages;
        this.admins = admins;
        this.selection = selection;
    }

    public static void register(PlayerSessions sessions, MessageCatalog messages, AdminCommandAccess admins,
                         ClassSelectionActions selection) {
        MinecraftServer.getCommandManager().register(new ClassChangeCommands(sessions, messages, admins, selection).command());
    }

    private Command command() {
        var command = new Command("class");
        command.setCondition(admins.condition(true));
        command.setDefaultExecutor(this::execute);
        var operation = Word("operation");
        operation.setSuggestionCallback((sender, context, suggestion) -> {
            if (sender instanceof Player player && !admins.maySuggest(player)) return;
            String prefix = dev.astralrecord.server.core.GameCommands.suggestionPrefix(suggestion);
            for (String choice : java.util.List.of("change", "level")) {
                if (choice.startsWith(prefix)) {
                    suggestion.addEntry(new net.minestom.server.command.builder.suggestion.SuggestionEntry(choice));
                }
            }
        });
        var classId = Word("classId");
        var target = Word("player");
        var value = Word("value");
        command.addSyntax(this::execute, operation, classId);
        command.addSyntax(this::execute, operation, classId, value);
        command.addSyntax(this::execute, operation, classId, value, target);
        return command;
    }

    private void execute(CommandSender sender, CommandContext context) {
        String[] input = context.getInput().strip().split("\\s+");
        boolean level = input.length > 1 && "level".equalsIgnoreCase(input[1]);
        int targetIndex = level ? 4 : 3;
        String named = input.length == targetIndex + 1 ? input[targetIndex] : null;
        // 権限照会を待つ前に固定し、同名ログインやキャラクター切替に操作先をすり替えない。
        var target = named != null ? exactTarget(named)
                : sender instanceof Player player ? selection.owner(player) : null;
        if (sender instanceof ConsoleSender) {
            authorized(sender, null, input, named, target);
        } else if (sender instanceof Player player) {
            admins.run(player, DENIED, UNAVAILABLE, session ->
                    authorized(sender, new Actor(player, session, session.characterGeneration, session.leaseId), input, named, target));
        }
    }

    private ClassSelectionActions.Owner exactTarget(String name) {
        var matches = new ArrayList<ClassSelectionActions.Owner>(1);
        sessions.forEach((player, session) -> {
            if (!player.getUsername().equalsIgnoreCase(name)) return;
            var owner = selection.owner(player);
            if (owner != null) matches.add(owner);
        });
        return matches.size() == 1 ? matches.getFirst() : null;
    }

    private void authorized(CommandSender sender, Actor actor, String[] input, String named, ClassSelectionActions.Owner target) {
        if (input.length == 1) {
            if (actor == null) send(sender, "P_5305");
            else if (sessions.gameplay(actor.player()) == null) send(sender, "P_5065");
            else selection.open(actor.player(), () -> current(actor) && admins.maySuggest(actor.player()));
            return;
        }
        boolean level = "level".equalsIgnoreCase(input[1]);
        if (level ? input.length != 4 && input.length != 5
                : (input.length != 3 && input.length != 4) || !"change".equalsIgnoreCase(input[1])) {
            send(sender, "class_command_usage", Component.text(USAGE));
            return;
        }
        if (target == null) {
            if (actor == null && named == null) send(sender, "P_5305");
            else send(sender, "P_5814", Component.text(named == null ? actor.player().getUsername() : named));
            return;
        }
        AdministrativeProgress.LevelArgument requested = null;
        if (level) {
            try {
                requested = AdministrativeProgress.parseLevel(input[3]);
            } catch (NumberFormatException invalid) {
                send(sender, "class_command_usage", Component.text(USAGE));
                return;
            }
        }
        selection.changeAsAdmin(target, input[2], requested, messages, () -> current(actor), () -> permissionError(actor), (key, values) -> {
            if (!current(actor)) return;
            // 保存成功時は対象者へ既に通知済み（自己変更では二重送信しない）。
            if (target.player() == sender && ("P_5812".equals(key) || "P_5850".equals(key))) return;
            send(sender, key, values);
        });
    }

    private String permissionError(Actor actor) {
        if (actor == null) return null;
        if (!current(actor)) return DENIED;
        String error = admins.permissionError(actor.player(), DENIED, UNAVAILABLE);
        return current(actor) ? error : DENIED;
    }

    private boolean current(Actor actor) {
        return actor == null || admins.ready(actor.player(), actor.session())
                && actor.generation() == actor.session().characterGeneration
                && Objects.equals(actor.lease(), actor.session().leaseId);
    }

    private void send(CommandSender sender, String key, Component... args) {
        if (sender instanceof Player player) messages.sendSystem(player, sessions.language(player), key, args);
        else sender.sendMessage(messages.system("ja", key, args));
    }
}
