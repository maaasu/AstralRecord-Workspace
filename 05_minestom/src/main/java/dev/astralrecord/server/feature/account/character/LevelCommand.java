package dev.astralrecord.server.feature.account.character;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.player.playerclass.AdministrativeProgress;
import dev.astralrecord.server.feature.player.playerclass.AdministrativeProgress.LevelArgument;
import dev.astralrecord.server.feature.player.playerclass.AdministrativeProgress.Plan;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.util.UUID;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.ConsoleSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import dev.astralrecord.server.core.GameCommands;
import dev.astralrecord.server.core.PlayerProfiles;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.shared.command.AdminCommandAccess;
import dev.astralrecord.server.shared.gui.GuiSound;

/** Paper の /level と /exp。対象が現在選択しているキャラクターの進行だけを書き換える。 */
public final class LevelCommand {
    private enum Operation {
        LEVEL("level", "level_command_usage", "level_command_unknown"),
        EXPERIENCE("exp", "exp_command_usage", "exp_command_unknown");

        public final String name, usage, unknown;
        Operation(String name, String usage, String unknown) {
            this.name = name;
            this.usage = usage;
            this.unknown = unknown;
        }
    }

    private final Operation operation;
    private final PlayerSessions sessions;
    private final InventoryActions inventory;
    private final BiConsumer<Player, PlayerSessions.Session> refresh;
    private final AdminCommandAccess admins;
    private final AstralApi api;
    private final MessageCatalog messages;

    private record Target(Player player, PlayerSessions.Session session, UUID account, UUID lease, long generation) {}
    private record Issuer(CommandSender sender, PlayerSessions.Session session, long generation, Instance instance) {}

    private LevelCommand(Operation operation, PlayerSessions sessions, InventoryActions inventory, AdminCommandAccess admins, AstralApi api,
                 MessageCatalog messages, BiConsumer<Player, PlayerSessions.Session> refresh) {
        this.operation = operation;
        this.sessions = sessions;
        this.inventory = inventory;
        this.refresh = refresh;
        this.admins = admins;
        this.api = api;
        this.messages = messages;
    }

    public static void register(PlayerSessions sessions, InventoryActions inventory, PlayerProfiles profiles,
                         AdminCommandAccess admins, AstralApi api) throws IOException {
        var messages = api.messages().withPackagedJapaneseFallback();
        for (var type : Operation.values()) {
            var handler = new LevelCommand(type, sessions, inventory, admins, api, messages,
                    (player, session) -> profiles.load(player, session, false));
            MinecraftServer.getCommandManager().register(handler.command());
        }
    }

    public Command command() {
        var command = new Command(operation.name);
        command.setCondition(admins.condition(true));
        var value = ArgumentType.Word(operation == Operation.LEVEL ? "level" : "value");
        var player = ArgumentType.Word("player");
        value.setSuggestionCallback((sender, ctx, suggestion) -> {
            if (sender instanceof Player admin && !admins.maySuggest(admin)) return;
            String prefix = GameCommands.suggestionPrefix(suggestion);
            var examples = operation == Operation.LEVEL ? List.of("1", "10", "100", "+1", "-1")
                    : List.of("100", "1000", "10000");
            examples.stream().filter(input -> input.startsWith(prefix))
                    .forEach(input -> suggestion.addEntry(new SuggestionEntry(input)));
        });
        player.setSuggestionCallback((sender, ctx, suggestion) -> {
            if (sender instanceof Player admin && !admins.maySuggest(admin)) return;
            String prefix = GameCommands.suggestionPrefix(suggestion);
            MinecraftServer.getConnectionManager().getOnlinePlayers().stream().map(Player::getUsername)
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .sorted(String.CASE_INSENSITIVE_ORDER).forEach(name -> suggestion.addEntry(new SuggestionEntry(name)));
        });
        command.setDefaultExecutor((sender, ctx) -> authorize(sender, null, null, false));
        command.addSyntax((sender, ctx) -> authorize(sender, ctx.get(value), null, GameCommands.hasTokenCount(ctx, 2)), value);
        command.addSyntax((sender, ctx) -> authorize(sender, ctx.get(value), ctx.get(player), GameCommands.hasTokenCount(ctx, 3)), value, player);
        return command;
    }

    private void authorize(CommandSender sender, String value, String name, boolean syntax) {
        if (sender instanceof Player admin) {
            // 権限確認中に相手がキャラクターを変更しても、変更後のキャラクターへ適用しない。
            var target = syntax ? capture(name == null ? admin : find(name)) : null;
            admins.run(admin, "P_5061", "command_effect_permission_unavailable", session ->
                    start(new Issuer(admin, session, session.characterGeneration, admin.getInstance()), target, value, name, syntax));
        } else if (sender instanceof ConsoleSender) {
            // コンソールのコマンドもプレイヤー状態を読む処理は tick に寄せる。
            MinecraftServer.getSchedulerManager().scheduleNextTick(() ->
                    start(new Issuer(sender, null, 0, null), name == null ? null : capture(find(name)), value, name, syntax));
        }
    }

    private void start(Issuer issuer, Target target, String value, String name, boolean syntax) {
        if (!issuerCurrent(issuer)) return;
        if (!syntax) {
            send(issuer.sender(), operation.usage);
            return;
        }
        LevelArgument argument;
        try {
            argument = operation == Operation.EXPERIENCE
                    ? new LevelArgument(AdministrativeProgress.parseExperience(value), false)
                    : AdministrativeProgress.parseLevel(value);
        } catch (NumberFormatException invalid) {
            send(issuer.sender(), operation.usage);
            return;
        }
        if (name == null && !(issuer.sender() instanceof Player)) {
            send(issuer.sender(), "P_5305");
            return;
        }
        if (target == null) {
            send(issuer.sender(), "P_5814", name == null ? ((Player) issuer.sender()).getUsername() : name);
            return;
        }
        var player = target.player();
        var session = target.session();
        synchronized (session) {
            if (!targetCurrent(target) || !inventory.canWriteInventory(player, session, target.account())) {
                send(issuer.sender(), "P_5814", player.getUsername());
                return;
            }
            if (session.inventoryOperationPending() || session.uncertainInventory || session.inventory.questRewardPending()) {
                send(issuer.sender(), "request_pending");
                return;
            }
            session.economyBusy = true;
            if (sessions.submit(session, () -> request(issuer, target, argument, UUID.randomUUID()))) return;
            session.economyBusy = false;
        }
        send(issuer.sender(), "request_pending");
    }

    private void request(Issuer issuer, Target target, LevelArgument argument, UUID operation) {
        Plan confirmed = null;
        boolean attempted = false;
        String error = "P_5853";
        try {
            BooleanSupplier current = () -> issuerCurrent(issuer) && targetCurrent(target);
            if (!current.getAsBoolean()) return;
            inventory.flushLocal(target.session());
            if (!current.getAsBoolean()) return;
            var persisted = api.inventoryAccount(target.player().getUuid(), target.account());
            var plan = this.operation == Operation.EXPERIENCE
                    ? AdministrativeProgress.experience(target.account(), persisted, Math.toIntExact(argument.value()))
                    : AdministrativeProgress.level(target.account(), persisted, argument);
            if (!current.getAsBoolean()) return;
            if (issuer.sender() instanceof Player admin) {
                String permission = admins.permissionError(admin, "P_5061", "command_effect_permission_unavailable");
                if (permission != null) {
                    error = permission;
                    return;
                }
            }
            attempted = true;
            if (this.operation == Operation.EXPERIENCE) {
                inventory.saveAdministrativeExperience(target.player(), target.session(), target.lease(), operation, plan,
                        current, () -> {
                            if (!targetCurrent(target)) return;
                            send(target.player(), "P_7191", argument.value(), target.player().getUsername());
                            if (issuer.sender() != target.player() && issuerCurrent(issuer))
                                send(issuer.sender(), "P_7191", argument.value(), target.player().getUsername());
                            if (!target.session().economyBusy) refresh.accept(target.player(), target.session());
                        });
            } else {
                api.saveAdministrativeProgress(target.player().getUuid(), target.account(), operation, target.lease(),
                        plan.snapshot(), current);
            }
            confirmed = plan;
        } catch (dev.astralrecord.server.feature.quest.service.QuestService.RewardUnavailable unavailable) {
            attempted = false;
            error = "reward_no_space".equals(unavailable.getMessage()) ? "exp_command_no_space" : "request_pending";
        } catch (ArithmeticException overflow) {
            error = this.operation.usage;
        } catch (AstralApi.SnapshotConflict | AstralApi.RequestRejected rejected) {
            attempted = false;
        } catch (IOException | RuntimeException failure) {
            ServerExceptions.report("LevelCommand#request", failure);
            if (attempted && (this.operation == Operation.LEVEL || target.session().inventory.rewardPending(operation)))
                error = this.operation.unknown;
        } finally {
            var receipt = confirmed;
            var feedback = error;
            var refreshRequested = attempted;
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> finish(issuer, target, receipt, feedback, refreshRequested));
        }
    }

    private void finish(Issuer issuer, Target target, Plan confirmed, String error, boolean refreshRequested) {
        synchronized (target.session()) {
            target.session().economyBusy = false;
            // 旧キャラクターを宛先とする表示・プロフィール再読込を次の世代に適用しない。
            if (!targetCurrent(target)) {
                if (issuerCurrent(issuer)) send(issuer.sender(), "P_5814", target.player().getUsername());
                return;
            }
            if (confirmed != null && operation == Operation.LEVEL) {
                if (issuerCurrent(issuer) && issuer.sender() != target.player())
                    send(issuer.sender(), "P_5852", confirmed.previousLevel(), confirmed.level(), AdministrativeProgress.MAX_LEVEL);
                send(target.player(), "P_5852", confirmed.previousLevel(), confirmed.level(), AdministrativeProgress.MAX_LEVEL);
            } else if (confirmed == null && issuerCurrent(issuer)) {
                if ("exp_command_no_space".equals(error) && issuer.sender() instanceof Player player) GuiSound.DENY.play(player);
                send(issuer.sender(), error);
            }
            if (refreshRequested && (operation == Operation.LEVEL || confirmed != null)) refresh.accept(target.player(), target.session());
        }
    }

    private boolean issuerCurrent(Issuer issuer) {
        if (!(issuer.sender() instanceof Player admin)) return issuer.sender() instanceof ConsoleSender;
        return admins.ready(admin, issuer.session()) && issuer.session().characterGeneration == issuer.generation()
                && admin.getInstance() == issuer.instance();
    }

    private boolean targetCurrent(Target target) {
        var session = sessions.gameplay(target.player());
        if (session != target.session() || session.characterGeneration != target.generation()
                || !target.lease().equals(session.leaseId)) return false;
        var current = session.character;
        return current != null && target.account().equals(current.accountId());
    }

    private Target capture(Player player) {
        var session = player == null ? null : sessions.gameplay(player);
        if (session == null) return null;
        synchronized (session) {
            var character = session.character;
            var lease = session.leaseId;
            if (character == null || lease == null) return null;
            return new Target(player, session, character.accountId(), lease, session.characterGeneration);
        }
    }

    private Player find(String name) {
        for (var player : MinecraftServer.getConnectionManager().getOnlinePlayers())
            if (name.equalsIgnoreCase(player.getUsername())) return player;
        return null;
    }

    private void send(CommandSender sender, String key, Object... args) {
        var values = new Component[args.length];
        for (int i = 0; i < args.length; i++) values[i] = Component.text(String.valueOf(args[i]));
        var language = sender instanceof Player player ? sessions.language(player) : "ja";
        sender.sendMessage(messages.system(language, key, values));
    }
}
