package dev.astralrecord.server.feature.world;

import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.RelativeVec2;
import static net.minestom.server.command.builder.arguments.ArgumentType.RelativeVec3;
import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.GameCommands;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.command.AdminCommandAccess;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.Locale;
import java.util.OptionalDouble;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.ConsoleSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentWord;
import net.minestom.server.command.builder.suggestion.Suggestion;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

/** オンラインプレイヤーや指定座標へのテレポートを行う管理コマンド。 */
public final class TeleportCommands {
    private static final String USAGE =
            "/tp <player> | /tp <target> <destination> | /tp [target] <x> <y> <z> [<yaw> <pitch>]";

    private final Worlds worlds;
    private final PlayerSessions sessions;
    private final AdminCommandAccess access;
    private final MessageCatalog messages;

    private TeleportCommands(Worlds worlds, AstralApi api, PlayerSessions sessions, AdminCommandAccess access) {
        this.worlds = worlds;
        this.sessions = sessions;
        this.access = access;
        this.messages = api.messages();
    }

    public static void register(Worlds worlds, AstralApi api, PlayerSessions sessions, AdminCommandAccess access) {
        var commands = new TeleportCommands(worlds, api, sessions, access);
        MinecraftServer.getCommandManager().register(commands.tpCommand());
    }

    private Command tpCommand() {
        var command = new Command("tp", "teleport");
        command.setCondition(access.conditionBuilder(true));
        command.setDefaultExecutor((sender, context) -> sendUsage(sender));

        var firstTarget = playerArgument("target", false);
        var destination = playerArgument("destination", true);
        var selfTarget = Literal("@s");
        var selfDestination = Literal("@s");
        var posSelf = RelativeVec3("pos");
        var rotSelf = RelativeVec2("rotation");
        var posOther = RelativeVec3("pos");
        var rotOther = RelativeVec2("rotation");

        // /tp <player>
        command.addSyntax((sender, context) -> {
            if (!GameCommands.hasTokenCount(context, 2)) {
                sendUsage(sender);
                return;
            }
            if (!(sender instanceof Player actor)) {
                send(sender, "command_tp_console_target_required");
                return;
            }
            String destName = context.get(firstTarget);
            access.runBuilder(actor, session -> teleportToPlayer(actor, actor, destName));
        }, firstTarget);

        // /tp <target> <destination>（@s リテラル分岐で Brigadier 上の赤字を防ぐ）
        command.addSyntax((sender, context) -> executePlayerToPlayer(sender, context, "@s", "@s"),
                selfTarget, selfDestination);
        command.addSyntax((sender, context) -> executePlayerToPlayer(sender, context, "@s", context.get(destination)),
                selfTarget, destination);
        command.addSyntax((sender, context) -> executePlayerToPlayer(sender, context, context.get(firstTarget), "@s"),
                firstTarget, selfDestination);
        command.addSyntax((sender, context) -> executePlayerToPlayer(sender, context, context.get(firstTarget), context.get(destination)),
                firstTarget, destination);

        // /tp <x> <y> <z>
        command.addSyntax((sender, context) -> executeCoordsSelf(sender, context, false),
                posSelf);

        // /tp <target> <x> <y> <z>（@s リテラル分岐 + RelativeVec3 で @s と ~ を赤字にしない）
        command.addSyntax((sender, context) -> executeCoordsOther(sender, context, "@s", false),
                selfTarget, posOther);
        command.addSyntax((sender, context) -> executeCoordsOther(sender, context, context.get(firstTarget), false),
                firstTarget, posOther);

        // /tp <x> <y> <z> <yaw> <pitch>
        command.addSyntax((sender, context) -> executeCoordsSelf(sender, context, true),
                posSelf, rotSelf);

        // /tp <target> <x> <y> <z> <yaw> <pitch>
        command.addSyntax((sender, context) -> executeCoordsOther(sender, context, "@s", true),
                selfTarget, posOther, rotOther);
        command.addSyntax((sender, context) -> executeCoordsOther(sender, context, context.get(firstTarget), true),
                firstTarget, posOther, rotOther);

        return command;
    }

    private void executePlayerToPlayer(CommandSender sender, net.minestom.server.command.builder.CommandContext context,
                                       String targetName, String destName) {
        if (!GameCommands.hasTokenCount(context, 3)) {
            sendUsage(sender);
            return;
        }
        runForTarget(sender, targetName, () -> {
            Player target = resolvePlayer(sender, targetName);
            if (target != null) teleportToPlayer(sender, target, destName);
        });
    }

    private void executeCoordsSelf(CommandSender sender, net.minestom.server.command.builder.CommandContext context,
                                   boolean withRotation) {
        int expected = withRotation ? 6 : 4;
        if (!GameCommands.hasTokenCount(context, expected)) {
            sendUsage(sender);
            return;
        }
        if (!(sender instanceof Player actor)) {
            send(sender, "command_tp_console_target_required");
            return;
        }
        String[] tokens = context.getInput().strip().split("\\s+");
        String x = tokens[1];
        String y = tokens[2];
        String z = tokens[3];
        String yaw = withRotation ? tokens[4] : null;
        String pitch = withRotation ? tokens[5] : null;
        access.runBuilder(actor, session -> teleportToCoords(actor, actor, x, y, z, yaw, pitch));
    }

    private void executeCoordsOther(CommandSender sender, net.minestom.server.command.builder.CommandContext context,
                                    String targetName, boolean withRotation) {
        int expected = withRotation ? 7 : 5;
        if (!GameCommands.hasTokenCount(context, expected)) {
            sendUsage(sender);
            return;
        }
        String[] tokens = context.getInput().strip().split("\\s+");
        String x = tokens[2];
        String y = tokens[3];
        String z = tokens[4];
        String yaw = withRotation ? tokens[5] : null;
        String pitch = withRotation ? tokens[6] : null;
        runForTarget(sender, targetName, () -> {
            Player target = resolvePlayer(sender, targetName);
            if (target != null) teleportToCoords(sender, target, x, y, z, yaw, pitch);
        });
    }

    private void runForTarget(CommandSender sender, String targetName, Runnable action) {
        if (sender instanceof Player actor) {
            boolean selfOnly = "@s".equalsIgnoreCase(targetName) || actor.getUsername().equalsIgnoreCase(targetName);
            if (selfOnly) {
                access.runBuilder(actor, session -> action.run());
            } else {
                access.run(actor, session -> action.run());
            }
        } else if (sender instanceof ConsoleSender) {
            MinecraftServer.getSchedulerManager().scheduleNextTick(action);
        }
    }

    private Player resolvePlayer(CommandSender sender, String token) {
        Player candidate = "@s".equalsIgnoreCase(token)
                ? (sender instanceof Player p ? p : null)
                : MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(token);
        if (candidate == null || !candidate.isOnline()) {
            send(sender, "command_player_not_found", "player", token);
            return null;
        }
        if (!isReady(candidate)) {
            send(sender, "request_pending");
            return null;
        }
        return candidate;
    }

    private void teleportToPlayer(CommandSender sender, Player mover, String destName) {
        Player destination = resolvePlayer(sender, destName);
        if (destination == null) return;
        Instance destInstance = destination.getInstance();
        if (destInstance == null) {
            send(sender, "command_tp_failed");
            return;
        }
        Pos destPos = destination.getPosition();
        performTeleport(mover, destInstance, destPos).whenComplete((unused, error) -> {
            if (error != null) {
                reportFailure("TeleportCommands#teleportToPlayer", error);
            }
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                if (sender instanceof Player actor && !actor.isOnline()) return;
                if (error != null || mover.getInstance() != destInstance) {
                    send(sender, "command_tp_failed");
                    return;
                }
                if (sender == mover) {
                    send(sender, "command_tp_self_to_player", "player", destination.getUsername());
                } else {
                    send(sender, "command_tp_other_to_player",
                            "target", mover.getUsername(),
                            "destination", destination.getUsername());
                    if (mover.isOnline()) {
                        send(mover, "command_tp_moved_by_admin",
                                "actor", senderName(sender),
                                "destination", destination.getUsername());
                    }
                }
            });
        });
    }

    private void teleportToCoords(CommandSender sender, Player mover,
                                  String rawX, String rawY, String rawZ,
                                  String rawYaw, String rawPitch) {
        Instance instance = mover.getInstance();
        if (instance == null) {
            send(sender, "command_tp_failed");
            return;
        }
        Pos current = mover.getPosition();
        OptionalDouble x = parseCoordinate(rawX, current.x());
        OptionalDouble y = parseCoordinate(rawY, current.y());
        OptionalDouble z = parseCoordinate(rawZ, current.z());
        if (x.isEmpty() || y.isEmpty() || z.isEmpty()) {
            send(sender, "command_tp_invalid_coords");
            return;
        }
        float yaw = current.yaw();
        float pitch = current.pitch();
        if (rawYaw != null && rawPitch != null) {
            OptionalDouble parsedYaw = parseCoordinate(rawYaw, current.yaw());
            OptionalDouble parsedPitch = parseCoordinate(rawPitch, current.pitch());
            if (parsedYaw.isEmpty() || parsedPitch.isEmpty()) {
                send(sender, "command_tp_invalid_coords");
                return;
            }
            yaw = (float) parsedYaw.getAsDouble();
            pitch = (float) parsedPitch.getAsDouble();
        }
        Pos targetPos = new Pos(x.getAsDouble(), y.getAsDouble(), z.getAsDouble(), yaw, pitch);
        performTeleport(mover, instance, targetPos).whenComplete((unused, error) -> {
            if (error != null) {
                reportFailure("TeleportCommands#teleportToCoords", error);
            }
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                if (sender instanceof Player actor && !actor.isOnline()) return;
                if (error != null) {
                    send(sender, "command_tp_failed");
                    return;
                }
                String sx = formatCoord(targetPos.x());
                String sy = formatCoord(targetPos.y());
                String sz = formatCoord(targetPos.z());
                if (sender == mover) {
                    send(sender, "command_tp_self_coords", "x", sx, "y", sy, "z", sz);
                } else {
                    send(sender, "command_tp_other_coords",
                            "target", mover.getUsername(), "x", sx, "y", sy, "z", sz);
                    if (mover.isOnline()) {
                        send(mover, "command_tp_moved_coords_by_admin",
                                "actor", senderName(sender), "x", sx, "y", sy, "z", sz);
                    }
                }
            });
        });
    }

    private CompletableFuture<Void> performTeleport(Player mover, Instance destination, Pos pos) {
        if (mover.getInstance() == destination) {
            return mover.teleport(pos);
        }
        String worldId = worlds.id(destination);
        if (worldId != null) {
            return worlds.travelAdmin(mover, worldId, pos, () -> isReady(mover));
        }
        return destination.loadChunk(pos).thenCompose(chunk -> {
            CompletableFuture<Void> moved = new CompletableFuture<>();
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                if (!isReady(mover)) {
                    moved.completeExceptionally(new CancellationException("プレイヤーが移動可能な状態ではありません"));
                    return;
                }
                mover.setInstance(destination, pos).whenComplete((ignored, error) -> {
                    if (error != null) moved.completeExceptionally(error);
                    else moved.complete(null);
                });
            });
            return moved;
        });
    }

    private ArgumentWord playerArgument(String name, boolean hasTargetArg) {
        var argument = Word(name);
        argument.setSuggestionCallback((sender, context, suggestion) -> {
            String[] tokens = completedTokens(suggestion);
            boolean requireAdmin = hasTargetArg && (tokens.length < 1 || !isSelfToken(sender, tokens[0]));
            if (!canSuggest(sender, requireAdmin)) return;
            if (hasTargetArg && (tokens.length < 1 || findOnlineOrSelf(sender, tokens[0]) == null)) {
                return;
            }
            String prefix = GameCommands.suggestionPrefix(suggestion);
            if (!prefix.isEmpty() && looksLikeCoordinate(prefix)) return;
            if (sender instanceof Player && "@s".startsWith(prefix)) {
                suggestion.addEntry(new SuggestionEntry("@s"));
            }
            MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                    .filter(Player::isOnline)
                    .filter(this::isReady)
                    .map(Player::getUsername)
                    .filter(playerName -> playerName.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .distinct()
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .forEach(playerName -> suggestion.addEntry(new SuggestionEntry(playerName)));
        });
        return argument;
    }

    private static boolean isSelfToken(CommandSender sender, String token) {
        return sender instanceof Player player
                && ("@s".equalsIgnoreCase(token) || player.getUsername().equalsIgnoreCase(token));
    }

    private boolean canSuggest(CommandSender sender, boolean requireAdmin) {
        if (sender instanceof ConsoleSender) return true;
        if (!(sender instanceof Player player)) return false;
        return requireAdmin ? access.maySuggest(player) : access.maySuggestBuilder(player);
    }

    private Player findOnlineOrSelf(CommandSender sender, String token) {
        if ("@s".equalsIgnoreCase(token)) return sender instanceof Player p && isReady(p) ? p : null;
        Player p = MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(token);
        return p != null && isReady(p) ? p : null;
    }

    private static String[] completedTokens(Suggestion suggestion) {
        String raw = suggestion.getInput().replace("\0", "");
        int firstSpace = raw.indexOf(' ');
        if (firstSpace < 0) return new String[0];
        String argsPart = raw.substring(firstSpace + 1).stripLeading();
        if (argsPart.isEmpty()) return new String[0];
        int lastSpace = argsPart.lastIndexOf(' ');
        if (lastSpace < 0) return new String[0];
        return argsPart.substring(0, lastSpace).strip().split("\\s+");
    }

    private static boolean looksLikeCoordinate(String token) {
        if (token.startsWith("~")) {
            if (token.length() == 1) return true;
            return parseFiniteDouble(token.substring(1)).isPresent();
        }
        return parseFiniteDouble(token).isPresent();
    }

    private static OptionalDouble parseCoordinate(String token, double base) {
        if (token == null || token.isEmpty()) return OptionalDouble.empty();
        if (token.startsWith("~")) {
            if (token.length() == 1) return OptionalDouble.of(base);
            OptionalDouble offset = parseFiniteDouble(token.substring(1));
            return offset.isPresent() ? OptionalDouble.of(base + offset.getAsDouble()) : OptionalDouble.empty();
        }
        return parseFiniteDouble(token);
    }

    private static OptionalDouble parseFiniteDouble(String value) {
        try {
            double parsed = Double.parseDouble(value);
            return Double.isFinite(parsed) ? OptionalDouble.of(parsed) : OptionalDouble.empty();
        } catch (NumberFormatException ignored) {
            return OptionalDouble.empty();
        }
    }

    private static String formatCoord(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private boolean isReady(Player player) {
        Session session = sessions.get(player);
        return player.isOnline() && session != null && sessions.isCurrent(player, session)
                && !session.joining && !session.transferring && !session.reloading;
    }

    private static void reportFailure(String source, Throwable error) {
        Throwable cause = error instanceof CompletionException ce && ce.getCause() != null ? ce.getCause() : error;
        if (!(cause instanceof CancellationException)) {
            ServerExceptions.report(source, cause);
        }
    }

    private static String senderName(CommandSender sender) {
        return sender instanceof Player p ? p.getUsername() : "Console";
    }

    private String language(CommandSender sender) {
        Session session = sender instanceof Player player ? sessions.get(player) : null;
        return session == null ? "ja" : session.language;
    }

    private void sendUsage(CommandSender sender) {
        String language = language(sender);
        Component text = messages.withSystemPrefix(language,
                messages.coloredComponent(language, "command_usage", "usage", USAGE)
                        .colorIfAbsent(NamedTextColor.YELLOW));
        sender.sendMessage(text);
    }

    private void send(CommandSender sender, String key, Object... values) {
        String language = language(sender);
        Component message = messages.coloredComponent(language, key, values);
        NamedTextColor fallbackColor = switch (key) {
            case "command_player_not_found" -> NamedTextColor.RED;
            case "request_pending" -> NamedTextColor.YELLOW;
            default -> null;
        };
        sender.sendMessage(messages.withSystemPrefix(language,
                fallbackColor != null ? message.colorIfAbsent(fallbackColor) : message));
    }
}
