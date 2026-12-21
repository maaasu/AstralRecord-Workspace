package dev.astralrecord.server.feature.account.user;

import dev.astralrecord.server.infrastructure.api.ApiConnectionStatus;
import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.infrastructure.api.AccountManagementApi;
import dev.astralrecord.server.infrastructure.api.AccountManagementApi.Account;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.ConsoleSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerGameModeRequestEvent;
import dev.astralrecord.server.core.GameCommands;
import dev.astralrecord.server.core.PlayerProfiles;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.shared.command.AdminCommandAccess;

/** チャットとクライアントのゲームモード変更要求を同じ経路で扱います。 */
public final class GameModeCommands {
    private static final String USAGE = "/gamemode <survival|creative|adventure|spectator> [player]";
    private static final String[] MODES = Arrays.stream(GameMode.values())
            .map(GameModeCommands::modeName).toArray(String[]::new);

    private record Target(Player player, Session session, Account account, long generation) {}

    private static final class Denied extends IOException {
        private Denied(String key) {
            super(key);
        }
    }

    private final AstralApi api;
    private final AccountManagementApi accounts;
    private final PlayerSessions sessions;
    private final PlayerProfiles profiles;
    private final AdminCommandAccess admin;

    private GameModeCommands(AstralApi api, AccountManagementApi accounts, PlayerSessions sessions,
                             PlayerProfiles profiles, AdminCommandAccess admin) {
        this.api = api;
        this.accounts = accounts;
        this.sessions = sessions;
        this.profiles = profiles;
        this.admin = admin;
    }

    public static Command register(AstralApi api, AccountManagementApi accounts, PlayerSessions sessions,
                            PlayerProfiles profiles, AdminCommandAccess admin) {
        var commands = new GameModeCommands(api, accounts, sessions, profiles, admin);
        var command = new Command("gamemode");
        command.setCondition(admin.conditionBuilder(true));
        command.setDefaultExecutor((sender, context) -> commands.authorizedUsage(sender));
        var mode = Word("gamemode").from(MODES);
        mode.setSuggestionCallback((sender, context, suggestion) -> {
            if (!commands.maySuggest(sender)) return;
            String prefix = GameCommands.suggestionPrefix(suggestion);
            Arrays.stream(MODES).filter(value -> value.startsWith(prefix))
                    .forEach(value -> suggestion.addEntry(new SuggestionEntry(value)));
        });
        var target = Word("player");
        target.setSuggestionCallback((sender, context, suggestion) -> {
            if (!(sender instanceof ConsoleSender || sender instanceof Player player && admin.maySuggest(player))) return;
            String prefix = GameCommands.suggestionPrefix(suggestion);
            if (sender instanceof Player && "@s".startsWith(prefix)) suggestion.addEntry(new SuggestionEntry("@s"));
            MinecraftServer.getConnectionManager().getOnlinePlayers().stream().map(Player::getUsername)
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix)).sorted()
                    .forEach(name -> suggestion.addEntry(new SuggestionEntry(name)));
        });
        command.addSyntax((sender, context) -> {
            if (GameCommands.hasTokenCount(context, 2)) commands.request(sender, mode(context.get(mode)), null);
            else commands.authorizedUsage(sender);
        }, mode);
        command.addSyntax((sender, context) -> {
            if (GameCommands.hasTokenCount(context, 3)) commands.request(sender, mode(context.get(mode)), "@s");
            else commands.authorizedUsage(sender);
        }, mode, Literal("@s"));
        command.addSyntax((sender, context) -> {
            if (GameCommands.hasTokenCount(context, 3)) commands.request(sender, mode(context.get(mode)), context.get(target));
            else commands.authorizedUsage(sender);
        }, mode, target);
        MinecraftServer.getCommandManager().register(command);
        MinecraftServer.getGlobalEventHandler().addListener(PlayerGameModeRequestEvent.class,
                event -> commands.request(event.getPlayer(), event.getRequestedGameMode(), null));
        return command;
    }

    private boolean maySuggest(CommandSender sender) {
        return sender instanceof ConsoleSender || sender instanceof Player player && admin.maySuggestBuilder(player);
    }

    private void request(CommandSender sender, GameMode mode, String name) {
        Player self = sender instanceof Player player ? player : null;
        Player selected = name == null || "@s".equals(name) ? self
                : MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(name);
        Target target = capture(selected);
        if (self != null) {
            boolean selfOnly = name == null || "@s".equals(name) || selected == self;
            if (selfOnly) {
                admin.runBuilder(self, session -> execute(sender, session, mode, name, selected, target));
            } else {
                admin.run(self, session -> execute(sender, session, mode, name, selected, target));
            }
        } else if (sender instanceof ConsoleSender) {
            MinecraftServer.getSchedulerManager().scheduleNextTick(
                    () -> execute(sender, null, mode, name, selected, target));
        }
    }

    private Target capture(Player target) {
        if (target == null) return null;
        Session session = sessions.get(target);
        if (session == null || session.joining || session.reloading || session.transferring) return null;
        long generation = session.characterGeneration;
        CharacterState state = session.character;
        if (state == null) return null;
        return new Target(target, session, new Account(state.accountId(), target.getUuid(), state.name(),
                state.slotIndex(), state.mode(), true), generation);
    }

    private void execute(CommandSender sender, Session actorSession, GameMode mode, String name,
                         Player selected, Target target) {
        if (selected == null) {
            if (name == null || "@s".equals(name)) usage(sender);
            else sender.sendMessage(api.messages().systemColored(language(sender),
                    "command_player_not_found", "player", name));
            return;
        }
        if (target == null || !matches(target, target.generation(), target.account().mode())
                || target.session().reloading) {
            send(sender, "request_pending");
            return;
        }
        Integer accountMode = accountMode(mode, target.account().mode());
        if (accountMode == null) {
            send(sender, "game_mode_admin_character_required");
            return;
        }
        boolean persist = accountMode != target.account().mode();
        boolean checkTarget = mode != GameMode.ADVENTURE && sender != target.player();
        if (!persist && !checkTarget) {
            apply(sender, target.player(), mode);
            return;
        }
        Thread.startVirtualThread(ApiConnectionStatus.forSender(sender,
                () -> change(sender, actorSession, target, mode, accountMode, persist, checkTarget)));
    }

    private void change(CommandSender sender, Session actorSession, Target target, GameMode mode,
                        int accountMode, boolean persist, boolean checkTarget) {
        try {
            long generation = target.generation();
            if (persist) {
                long transitionGeneration = generation + 1;
                profiles.changeAccounts(Set.of(target.player().getUuid()), () -> {
                    verify(sender, actorSession, target, transitionGeneration, checkTarget);
                    UUID actor = sender instanceof Player player ? player.getUuid() : AccountManagementApi.SYSTEM_USER;
                    return accounts.mode(target.account(), accountMode, actor);
                });
                generation = transitionGeneration;
            } else {
                verify(sender, actorSession, target, generation, true);
            }
            long expectedGeneration = generation;
            sessions.onTick(target.player(), target.session(), () -> {
                if (matches(target, expectedGeneration, accountMode) && !target.session().reloading) {
                    apply(sender, target.player(), mode);
                }
            });
        } catch (Denied denied) {
            sendOnTick(sender, actorSession, denied.getMessage());
        } catch (PlayerProfiles.ChangeBusy pending) {
            sendOnTick(sender, actorSession, "request_pending");
        } catch (IOException | RuntimeException failed) {
            sendOnTick(sender, actorSession, "game_mode_change_failed");
            System.err.println("ゲームモードの変更結果を確認できません　" + failed.getClass().getSimpleName());
        }
    }

    private void verify(CommandSender sender, Session actorSession, Target target, long generation,
                        boolean checkTarget) throws IOException {
        if (checkTarget) checkPermission(target.player(), true, "game_mode_target_admin_required");
        if (sender instanceof Player player) {
            if (!player.isOnline() || !sessions.isCurrent(player, actorSession) || actorSession.transferring) {
                throw new PlayerProfiles.ChangeBusy();
            }
            checkPermission(player, player == target.player(), "world_admin_denied");
            if (!sessions.isCurrent(player, actorSession) || actorSession.transferring) {
                throw new PlayerProfiles.ChangeBusy();
            }
        }
        if (!matches(target, generation, target.account().mode())) throw new PlayerProfiles.ChangeBusy();
    }

    private void checkPermission(Player player, boolean builderAllowed, String denied) throws Denied {
        String error = builderAllowed
                ? admin.permissionErrorBuilder(player, denied, "world_admin_permission_unavailable")
                : admin.permissionError(player, denied, "world_admin_permission_unavailable");
        if (error != null) throw new Denied(error);
    }

    private boolean matches(Target target, long generation, int mode) {
        Session session = target.session();
        CharacterState character = session.character;
        return target.player().isOnline() && sessions.isCurrent(target.player(), session) && !session.joining
                && !session.transferring && session.characterGeneration == generation && character != null
                && character.accountId().equals(target.account().id()) && character.mode() == mode;
    }

    private static Integer accountMode(GameMode mode, int currentAccountMode) {
        return switch (mode) {
            case ADVENTURE -> AccountManagementApi.PLAYER_MODE;
            case CREATIVE -> AccountManagementApi.ADMIN_MODE;
            case SURVIVAL, SPECTATOR -> currentAccountMode == AccountManagementApi.ADMIN_MODE
                    ? AccountManagementApi.ADMIN_MODE : null;
        };
    }

    private void apply(CommandSender sender, Player target, GameMode mode) {
        if (sender instanceof Player actor) {
            boolean permitted = actor == target ? admin.maySuggestBuilder(actor) : admin.maySuggest(actor);
            if (!permitted) {
                send(sender, "world_admin_denied");
                return;
            }
        }
        if (mode != GameMode.ADVENTURE && !admin.maySuggestBuilder(target)) {
            send(sender, "game_mode_target_admin_required");
            return;
        }
        if (target.getGameMode() != mode) target.setGameMode(mode);
        if (target.getGameMode() == mode) {
            send(sender, "game_mode_changed", Component.text(target.getUsername()), Component.text(modeName(mode)));
        } else {
            send(sender, "game_mode_change_failed");
        }
    }

    private void sendOnTick(CommandSender sender, Session actorSession, String key) {
        if (sender instanceof Player player) sessions.onTick(player, actorSession, () -> send(sender, key));
        else MinecraftServer.getSchedulerManager().scheduleNextTick(() -> send(sender, key));
    }

    private void usage(CommandSender sender) {
        sender.sendMessage(api.messages().systemColored(language(sender), "command_usage", "usage", USAGE));
    }

    private void authorizedUsage(CommandSender sender) {
        if (sender instanceof Player player) admin.runBuilder(player, session -> usage(player));
        else if (sender instanceof ConsoleSender) usage(sender);
    }

    private void send(CommandSender sender, String key, Component... values) {
        if (sender instanceof Player player && !player.isOnline()) return;
        sender.sendMessage(api.messages().system(language(sender), key, values));
    }

    private String language(CommandSender sender) {
        return sender instanceof Player player ? sessions.language(player) : "ja";
    }

    private static GameMode mode(String value) {
        return GameMode.valueOf(value.toUpperCase(Locale.ROOT));
    }

    private static String modeName(GameMode mode) {
        return mode.name().toLowerCase(Locale.ROOT);
    }
}
