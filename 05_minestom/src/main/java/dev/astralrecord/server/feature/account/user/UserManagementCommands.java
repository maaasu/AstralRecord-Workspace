package dev.astralrecord.server.feature.account.user;

import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.api.UserManagementApi;
import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.ConsoleSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandContext;
import net.minestom.server.command.builder.arguments.ArgumentLiteral;
import net.minestom.server.command.builder.arguments.ArgumentWord;
import net.minestom.server.command.builder.exception.ArgumentSyntaxException;
import net.minestom.server.command.builder.suggestion.Suggestion;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import dev.astralrecord.server.core.GameCommands;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.shared.command.AdminCommandAccess;

/** ユーザー権限の管理コマンドを、接続の処理キューへ渡す。 */
public final class UserManagementCommands {
    private static final System.Logger LOG = System.getLogger(UserManagementCommands.class.getName());
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final UserAccess access;
    private final AdminCommandAccess admin;
    private final Set<UUID> changingPermissions = ConcurrentHashMap.newKeySet();

    private record Caller(CommandSender sender, Session session) {
        public UUID actor() {
            return sender instanceof Player player ? player.getUuid() : UserManagementApi.SYSTEM_USER;
        }

        public String language() {
            return session == null ? "ja" : session.language;
        }
    }

    @FunctionalInterface
    private interface Operation {
        void execute(Caller caller) throws IOException;
    }

    private UserManagementCommands(AstralApi api, PlayerSessions sessions, UserAccess access, AdminCommandAccess admin) {
        this.api = api;
        this.sessions = sessions;
        this.access = access;
        this.admin = admin;
    }

    public static void register(AstralApi api, PlayerSessions sessions, UserAccess access, AdminCommandAccess admin) {
        var commands = new UserManagementCommands(api, sessions, access, admin);
        MinecraftServer.getCommandManager().register(commands.permissionCommand("user", true),
                commands.permissionCommand("uperm", false));
    }

    private Command permissionCommand(String name, boolean nested) {
        var command = new Command(name);
        configureVisibility(command, true);
        var level = choices("permission_level", true, "PLAYER", "ADMIN", "0", "99");
        var target = playerArgument(true);
        String usage = nested ? "user_permission_usage" : "user_uperm_usage";
        command.setDefaultExecutor((sender, context) -> authorize(sender, true, caller -> send(caller, usage)));
        if (nested) {
            var action = keyword("permission");
            command.addSyntax((sender, context) -> setPermission(sender, context, 3, usage, context.get(level), null),
                    action, level);
            command.addSyntax((sender, context) -> setPermission(sender, context, 4, usage, context.get(level),
                    context.get(target)), action, level, target);
        } else {
            command.addSyntax((sender, context) -> setPermission(sender, context, 2, usage, context.get(level), null),
                    level);
            command.addSyntax((sender, context) -> setPermission(sender, context, 3, usage, context.get(level),
                    context.get(target)), level, target);
        }
        return command;
    }

    private void setPermission(CommandSender sender, CommandContext context, int count, String usage,
                               String value, String nameOrId) {
        authorize(sender, true, caller -> {
            if (!GameCommands.hasTokenCount(context, count)) {
                send(caller, usage);
                return;
            }
            Integer permission = UserAccess.parsePermission(value);
            if (permission == null) {
                send(caller, "P_5301");
                return;
            }
            if (nameOrId == null && caller.session() == null) {
                send(caller, "P_5305");
                return;
            }
            UUID target = nameOrId == null ? caller.actor() : targetUuid(nameOrId);
            if (target == null) {
                send(caller, "P_5300", nameOrId);
                return;
            }
            if (!changingPermissions.add(target)) {
                send(caller, "P_5306");
                return;
            }
            try {
                var updated = access.setPermission(target, permission, caller.actor());
                if (updated == null) {
                    send(caller, "P_5300", nameOrId == null ? caller.actor() : nameOrId);
                    return;
                }
                send(caller, "P_5304", updated.mcid(), updated.permission());
            } finally {
                refreshCommands(target);
                changingPermissions.remove(target);
            }
        });
    }

    private void authorize(CommandSender sender, boolean permissionCommand, Operation operation) {
        Session session = sender instanceof Player player ? sessions.get(player) : null;
        Caller caller = new Caller(sender, session);
        if (sender instanceof ConsoleSender) {
            Thread.startVirtualThread(() -> executeAuthorized(caller, permissionCommand, operation));
        } else if (sender instanceof Player player
                && (!ready(caller) || !sessions.submit(session,
                        () -> executeAuthorized(caller, permissionCommand, operation)))) {
            api.messages().sendSystem(player, caller.language(), "request_pending");
        }
    }

    private void executeAuthorized(Caller caller, boolean permissionCommand, Operation operation) {
        if (!ready(caller)) return;
        try {
            if (caller.sender() instanceof Player player) {
                String error = admin.permissionError(player, permissionCommand, "P_5061", "P_5062");
                if (error != null) {
                    send(caller, error);
                    return;
                }
            }
            if (ready(caller)) operation.execute(caller);
        } catch (IOException failure) {
            LOG.log(System.Logger.Level.WARNING, "ユーザー管理コマンドに失敗しました。", failure);
            send(caller, "P_5062");
        }
    }

    private boolean ready(Caller caller) {
        if (caller.sender() instanceof ConsoleSender) return true;
        return caller.sender() instanceof Player player && sessions.isCurrent(player, caller.session())
                && player.isOnline() && !caller.session().joining && !caller.session().transferring;
    }

    private void configureVisibility(Command command, boolean permissionCommand) {
        // 宣言パケットの候補にだけ保存済み権限を使い、実行時は毎回APIを確認する。
        command.setCondition(admin.condition(true, permissionCommand));
    }

    private boolean visible(CommandSender sender, boolean permissionCommand) {
        if (sender instanceof ConsoleSender) return true;
        if (!(sender instanceof Player player)) return false;
        return admin.maySuggest(player, permissionCommand);
    }

    private static ArgumentLiteral keyword(String value) {
        return new ArgumentLiteral(value) {
            @Override
            public String parse(CommandSender sender, String input) throws ArgumentSyntaxException {
                return super.parse(sender, input.toLowerCase(Locale.ROOT));
            }
        };
    }

    private ArgumentWord choices(String argument, boolean permissionCommand, String... values) {
        var word = Word(argument);
        word.setSuggestionCallback((sender, context, suggestion) -> {
            if (visible(sender, permissionCommand)) addSuggestions(suggestion, Arrays.stream(values));
        });
        return word;
    }

    private ArgumentWord playerArgument(boolean permissionCommand) {
        var word = Word("player");
        word.setSuggestionCallback((sender, context, suggestion) -> {
            if (!visible(sender, permissionCommand)) return;
            Stream<String> online = MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                    .filter(Player::isOnline).map(Player::getUsername);
            addSuggestions(suggestion, online);
        });
        return word;
    }

    private static void addSuggestions(Suggestion suggestion, Stream<String> candidates) {
        String prefix = prefix(suggestion);
        if (suggestion.getInput().endsWith("\0")) suggestion.setLength(0);
        candidates.filter(value -> value.toLowerCase(Locale.ROOT).startsWith(prefix))
                .distinct().sorted(String.CASE_INSENSITIVE_ORDER).limit(50)
                .forEach(value -> suggestion.addEntry(new SuggestionEntry(value)));
    }

    private static String prefix(Suggestion suggestion) {
        String input = suggestion.getInput();
        return input.substring(input.lastIndexOf(' ') + 1).replace("\0", "").toLowerCase(Locale.ROOT);
    }

    private static UUID targetUuid(String value) {
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(value);
        if (player != null && player.isOnline()) return player.getUuid();
        try {
            UUID id = UUID.fromString(value);
            return id.toString().equalsIgnoreCase(value) ? id : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private void refreshCommands(UUID target) {
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(target);
        if (player == null) return;
        Session session = sessions.get(player);
        if (session == null) return;
        String error = admin.permissionError(player, "P_5061", "P_5062");
        if ("P_5062".equals(error)) {
            LOG.log(System.Logger.Level.WARNING, "コマンド補完の権限を再確認できませんでした。");
        }
    }

    private void send(Caller caller, String key, Object... values) {
        var components = Arrays.stream(values).map(value -> Component.text(String.valueOf(value)))
                .toArray(Component[]::new);
        Component message = api.messages().withSystemPrefix(caller.language(),
                access.gameMessage(caller.language(), key, components));
        if (caller.sender() instanceof Player player) {
            sessions.onTick(player, caller.session(), () -> {
                if (ready(caller)) player.sendMessage(message);
            });
        } else {
            caller.sender().sendMessage(message);
        }
    }
}
