package dev.astralrecord.server.feature.account;

import dev.astralrecord.server.infrastructure.api.ApiConnectionStatus;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.feature.inventory.persistence.ProgressionInventory;
import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import dev.astralrecord.server.core.PlayerProfiles.AccountChange;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.infrastructure.api.AccountManagementApi;
import dev.astralrecord.server.infrastructure.api.AccountManagementApi.Account;
import dev.astralrecord.server.infrastructure.api.AccountManagementApi.User;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.text.ChatActions;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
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
import net.minestom.server.command.builder.arguments.Argument;
import net.minestom.server.command.builder.arguments.ArgumentWord;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import dev.astralrecord.server.core.GameCommands;
import dev.astralrecord.server.core.PlayerProfiles;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.shared.command.AdminCommandAccess;

/** 登録済みユーザーのキャラクター管理を、管理権限と接続状態を照合して実行します。 */
public final class AccountManagementCommands {
    private static final Pattern SLOT = Pattern.compile("[0-9]{1,2}");
    private static final Pattern JAVA_NAME = Pattern.compile("[A-Za-z0-9_]{3,50}");
    private static final Pattern BEDROCK_NAME = Pattern.compile("[A-Za-z_]{3,49}");
    private static final Pattern CLONE_PROMPT_FIELD = Pattern.compile("\\{(player|slot|name)}");
    private static final long CONFIRM_WINDOW = Duration.ofMinutes(2).toNanos();

    @FunctionalInterface
    private interface Operation {
        void run(Actor actor, String[] arguments) throws IOException;
    }

    private record Actor(CommandSender sender, Session session) {
        public UUID id() {
            return sender instanceof Player player ? player.getUuid() : AccountManagementApi.SYSTEM_USER;
        }
    }

    private record ClonePlan(Account source, User target, int slot, Account existing) {}
    private record Confirmation(ClonePlan plan, String token, long createdAt) {
        public boolean expired(long now) { return now - createdAt >= CONFIRM_WINDOW; }
    }

    private static final class CommandFailure extends IOException {
        public final String key;
        public final Object[] values;

        public CommandFailure(String key, Object... values) {
            this.key = key;
            this.values = values;
        }
    }

    private final MessageCatalog messages;
    private final AccountManagementApi accounts;
    private final PlayerSessions sessions;
    private final PlayerProfiles profiles;
    private final AdminCommandAccess admin;
    private final AstralApi api;
    private final MasterData masters;
    private final Set<CommandSender> busyActors = ConcurrentHashMap.newKeySet();
    private final Set<UUID> busyUsers = new HashSet<>();
    private final ConcurrentHashMap<CommandSender, Confirmation> confirmations = new ConcurrentHashMap<>();

    private AccountManagementCommands(MessageCatalog messages, AccountManagementApi accounts,
            PlayerSessions sessions, PlayerProfiles profiles, AdminCommandAccess admin, AstralApi api, MasterData masters) {
        this.messages = messages;
        this.accounts = accounts;
        this.sessions = sessions;
        this.profiles = profiles;
        this.admin = admin;
        this.api = api;
        this.masters = masters;
    }

    public static Command register(Path root, AccountManagementApi accounts,
            PlayerSessions sessions, PlayerProfiles profiles, AdminCommandAccess admin, AstralApi api, MasterData masters) throws IOException {
        var commands = new AccountManagementCommands(
                MessageCatalog.load(root), accounts, sessions, profiles, admin, api, masters);
        var account = commands.accountCommand();
        MinecraftServer.getCommandManager().register(account, commands.modeAlias());
        MinecraftServer.getGlobalEventHandler().addListener(PlayerDisconnectEvent.class,
                event -> commands.confirmations.remove(event.getPlayer()));
        return account;
    }

    private Command accountCommand() {
        var command = managementCommand("account", "account_usage");
        syntax(command, "create", this::create);
        syntax(command, "create", this::create, "player");
        syntax(command, "rename", this::rename, "name");
        syntax(command, "mode", this::mode, "mode_value");
        syntax(command, "mode", this::mode, "mode_value", "player_or_uuid");
        syntax(command, "delete", this::delete, "account_uuid");
        syntax(command, "delete", this::delete, "player", "slot_or_name");
        syntax(command, "switch", this::switchAccount, "slot_or_name");
        syntax(command, "switch", this::switchAccount, "player", "slot_or_name");
        syntax(command, "uuid", this::showUuid);
        syntax(command, "uuid", this::showUuid, "selector");
        syntax(command, "uuid", this::showUuid, "player", "slot_or_name");
        syntax(command, "clone", this::requestClone, "source", "target_player");
        syntax(command, "clone", this::requestClone, "source", "target_or_source_slot", "slot_or_target");
        syntax(command, "clone", this::requestClone, "source_player", "source_slot_or_name", "target_player", "slot");
        syntax(command, "confirm", this::confirm, "token");
        addSyntax(command, "progression", this::captureProgression);
        addSyntax(command, "progression", this::captureProgression, "preset_id");
        addSyntax(command, "progression", this::captureProgression, "preset_id", "player_or_level");
        addSyntax(command, "progression", this::captureProgression, "preset_id", "player_or_level", "level_or_player");
        return command;
    }

    private Command modeAlias() {
        var command = managementCommand("am", "account_mode_usage");
        syntax(command, null, this::mode, "mode_value");
        syntax(command, null, this::mode, "mode_value", "player_or_uuid");
        return command;
    }

    private Command managementCommand(String name, String usage) {
        var command = new Command(name);
        command.setCondition(admin.condition(true));
        command.setDefaultExecutor((sender, context) -> dispatch(sender, (actor, ignored) -> send(actor, usage),
                new String[0]));
        return command;
    }

    private void syntax(Command command, String subcommand, Operation operation, String... fields) {
        addSyntax(command, subcommand, (sender, values) -> dispatch(sender, operation, values), fields);
    }

    private void addSyntax(Command command, String subcommand, java.util.function.BiConsumer<CommandSender, String[]> executor,
                           String... fields) {
        int offset = subcommand == null ? 0 : 1;
        var arguments = new Argument<?>[offset + fields.length];
        if (subcommand != null) arguments[0] = Literal(subcommand);
        var words = new ArgumentWord[fields.length];
        for (int index = 0; index < fields.length; index++) {
            words[index] = word(fields[index]);
            arguments[index + offset] = words[index];
        }
        command.addSyntax((sender, context) -> {
            if (!GameCommands.hasTokenCount(context, arguments.length + 1)) {
                dispatch(sender, (actor, ignored) -> send(actor,
                        subcommand == null ? "account_mode_usage" : "account_usage"), new String[0]);
                return;
            }
            var values = new String[words.length];
            for (int index = 0; index < words.length; index++) values[index] = context.get(words[index]);
            executor.accept(sender, values);
        }, arguments);
    }

    private ArgumentWord word(String name) {
        var argument = Word(name);
        if (name.equals("preset_id") || name.equals("player_or_level") || name.equals("level_or_player")) {
            argument.setSuggestionCallback((sender, context, suggestion) -> {
                if (!(sender instanceof Player player) || !admin.maySuggest(player)) return;
                var presets = masters.snapshot().progressionPresets();
                var choices = new java.util.TreeSet<String>();
                var parts = context.getInput().stripLeading().split("\\s+");
                if (name.equals("preset_id")) choices.addAll(presets.keySet());
                else if (parts.length >= 3) {
                    var preset = presets.get(parts[2].toLowerCase(Locale.ROOT));
                    boolean hasEarlier = name.equals("level_or_player") && parts.length > 3;
                    if ((!hasEarlier || !ProgressionCommandArguments.isLevelArgument(parts[3])) && preset != null)
                        preset.levels().forEach(row -> choices.add(Integer.toString(row.level())));
                    if (!hasEarlier || ProgressionCommandArguments.isLevelArgument(parts[3]))
                        MinecraftServer.getConnectionManager().getOnlinePlayers().forEach(p -> choices.add(p.getUsername()));
                }
                String input = suggestion.getInput();
                String prefix = input.substring(input.lastIndexOf(' ') + 1).replace("\0", "").toLowerCase(Locale.ROOT);
                if (input.endsWith("\0")) suggestion.setLength(0);
                choices.stream().filter(value -> value.toLowerCase(Locale.ROOT).startsWith(prefix))
                        .forEach(value -> suggestion.addEntry(new SuggestionEntry(value)));
            });
        } else if (name.equals("mode_value") || name.contains("player") || name.equals("slot_or_target")) {
            argument.setSuggestionCallback((sender, context, suggestion) -> {
                if (sender instanceof Player player && !admin.maySuggest(player)) return;
                String input = suggestion.getInput();
                String prefix = input.substring(input.lastIndexOf(' ') + 1).replace("\0", "").toLowerCase(Locale.ROOT);
                if (input.endsWith("\0")) suggestion.setLength(0);
                var choices = name.equals("mode_value") ? List.of("PLAYER", "ADMIN", "0", "2")
                        : MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                                .filter(Player::isOnline).map(Player::getUsername).sorted(String.CASE_INSENSITIVE_ORDER).toList();
                choices.stream().filter(choice -> choice.toLowerCase(Locale.ROOT).startsWith(prefix))
                        .forEach(choice -> suggestion.addEntry(new SuggestionEntry(choice)));
            });
        }
        return argument;
    }

    private void dispatch(CommandSender sender, Operation operation, String[] arguments) {
        Actor actor = new Actor(sender, sender instanceof Player player ? sessions.get(player) : null);
        if (!busyActors.add(sender)) {
            send(actor, "request_pending");
            return;
        }
        Thread.startVirtualThread(ApiConnectionStatus.forSender(sender, () -> {
            try {
                checkAdmin(actor);
                operation.run(actor, arguments);
            } catch (CommandFailure failure) {
                send(actor, failure.key, failure.values);
            } catch (PlayerProfiles.ChangeBusy pending) {
                send(actor, "request_pending");
            } catch (PlayerProfiles.ChangeCursor carried) {
                send(actor, "account_cursor");
            } catch (PlayerProfiles.ChangeReloadFailed failed) {
                send(actor, "account_reload_failed");
            } catch (IOException | RuntimeException failed) {
                send(actor, "account_failed");
                System.err.println("キャラクター管理処理の結果を確認できません　" + failed.getClass().getSimpleName());
            } finally {
                busyActors.remove(sender);
            }
        }));
    }

    private void checkAdmin(Actor actor) throws IOException {
        if (actor.sender() instanceof ConsoleSender) return;
        if (!(actor.sender() instanceof Player player) || !current(actor, player) || actor.session().joining
                || actor.session().transferring || actor.session().character == null) {
            throw new CommandFailure("request_pending");
        }
        String error = admin.permissionError(player, "account_permission", "account_failed");
        if (error != null) throw new CommandFailure(error);
    }

    private boolean current(Actor actor, Player player) {
        return player.isOnline() && sessions.isCurrent(player, actor.session());
    }

    private void create(Actor actor, String[] arguments) throws IOException {
        User owner = user(targetName(actor, arguments, 0));
        Account account = withUsers(Set.of(owner.id()), () -> {
            checkAdmin(actor);
            return accounts.create(owner.id(), owner.mcid(), null, actor.id());
        });
        send(actor, "account_created", "player", owner.mcid(), "slot", account.slot(), "name", account.name());
        notifyOther(actor, owner.id(), "account_created_target", "slot", account.slot(), "name", account.name());
    }

    private record Selection(Player player, Session session, UUID account, UUID lease, long generation) {}

    private Selection capture(Player player) {
        if (player == null) return null;
        var session = sessions.get(player);
        if (session == null) return null;
        synchronized (session) {
            var character = session.character;
            if (!player.isOnline() || session.joining || session.transferring || session.reloading || character == null) return null;
            return new Selection(player, session, character.accountId(), session.leaseId, session.characterGeneration);
        }
    }

    private boolean current(Selection captured, boolean frozen) {
        if (captured == null) return false;
        var session = captured.session();
        return captured.player().isOnline() && sessions.isCurrent(captured.player(), session)
                && !session.joining && !session.transferring && session.reloading == frozen
                && session.characterGeneration == captured.generation() + (frozen ? 1 : 0)
                && session.character != null && captured.account().equals(session.character.accountId())
                && Objects.equals(session.leaseId, captured.lease());
    }

    private void captureProgression(CommandSender sender, String[] args) {
        var parsed = ProgressionCommandArguments.parse(args);
        var issuer = capture(sender instanceof Player player ? player : null);
        var target = parsed == null || parsed.playerName() == null ? issuer : capture(onlinePlayer(parsed.playerName()));
        dispatch(sender, (actor, ignored) -> progression(actor, parsed, issuer, target), args);
    }

    private void progression(Actor actor, ProgressionCommandArguments parsed, Selection issuer, Selection targetSelection) throws IOException {
        if (!(actor.sender() instanceof Player sender)) throw new CommandFailure("account_player_only");
        if (parsed == null) throw new CommandFailure("account_progression_usage");
        if (targetSelection == null && parsed.playerName() != null) throw new CommandFailure("account_user_not_found", "player", parsed.playerName());
        if (!current(issuer, false) || !current(targetSelection, false) || targetSelection.lease() == null)
            throw new CommandFailure("account_progression_unavailable");
        var definitions = masters.snapshot();
        var preset = definitions.progressionPresets().get(parsed.presetId().toLowerCase(Locale.ROOT));
        if (preset == null) throw new CommandFailure("account_progression_unknown", "id", parsed.presetId());
        Player target = targetSelection.player();
        var session = targetSelection.session();
        var account = targetSelection.account();
        int level = parsed.level() == null ? preset.defaultLevel() : parsed.level();
        withUsers(Set.of(target.getUuid()), () -> profiles.changeLiveCharacter(target, () -> {
            checkAdmin(actor);
            java.util.function.BooleanSupplier valid = () -> current(issuer, sender == target)
                    && current(targetSelection, true) && !target.isDead() && definitions == masters.snapshot();
            if (!valid.getAsBoolean()) throw new CommandFailure("account_progression_unavailable");
            try {
                api.applyProgressionPreset(session.character, targetSelection.lease(), definitions, preset, level, valid);
            } catch (ProgressionInventory.BagFull full) {
                throw new CommandFailure("account_progression_full");
            } catch (IllegalArgumentException invalid) {
                throw new CommandFailure("account_progression_invalid", "id", preset.id());
            }
            return null;
        }));
        sessions.onTick(target, session, () -> {
            var current = session.character;
            if (current != null && current.accountId().equals(account) && !target.isDead())
                current.health().apply(target, true);
        });
        Object[] values = {"player", target.getUsername(), "preset", preset.name(), "level", level, "classLevel", preset.atLevel(level).classLevel()};
        send(actor, "account_progression_applied", values);
        notifyOther(actor, target.getUuid(), "account_progression_applied", values);
    }

    private void rename(Actor actor, String[] arguments) throws IOException {
        if (!(actor.sender() instanceof Player player)) throw new CommandFailure("account_player_only");
        Account target = currentAccount(player);
        boolean bedrock = BedrockInventoryBridge.isBedrock(player);
        String name = arguments[0];
        if (!(bedrock ? BEDROCK_NAME : JAVA_NAME).matcher(name).matches()) {
            throw new CommandFailure(bedrock ? "account_bedrock_name" : "account_java_name");
        }
        Account changed = change(actor, Set.of(target.owner()), () -> accounts.rename(target, name, actor.id()));
        send(actor, "account_renamed", "name", changed.name());
    }

    public static Integer parseMode(String value) {
        if (value.equalsIgnoreCase("PLAYER")) return AccountManagementApi.PLAYER_MODE;
        if (value.equalsIgnoreCase("ADMIN")) return AccountManagementApi.ADMIN_MODE;
        try {
            int number = Integer.parseInt(value);
            return number == AccountManagementApi.PLAYER_MODE || number == AccountManagementApi.ADMIN_MODE ? number : null;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private void mode(Actor actor, String[] arguments) throws IOException {
        Integer mode = parseMode(arguments[0]);
        if (mode == null) throw new CommandFailure("account_mode_invalid");
        Account target;
        if (arguments.length == 1) {
            if (!(actor.sender() instanceof Player player)) throw new CommandFailure("account_target_required");
            target = currentAccount(player);
        } else {
            String selector = arguments[1];
            Player online = onlinePlayer(selector);
            if (online != null) target = currentAccount(online);
            else {
                UUID id = parseUuid(selector);
                target = id == null ? null : accounts.account(id);
                if (target == null && id != null) {
                    User owner = accounts.user(id);
                    if (owner != null) target = accounts.selected(owner);
                }
            }
            target = found(target, selector);
        }
        Account selected = target;
        Account changed = change(actor, Set.of(target.owner()), () -> accounts.mode(selected, mode, actor.id()));
        send(actor, "account_mode_changed", "name", changed.name(), "mode",
                mode == AccountManagementApi.ADMIN_MODE ? "サーバー管理者" : "プレイヤー");
    }

    private void switchAccount(Actor actor, String[] arguments) throws IOException {
        String ownerName = arguments.length == 1 ? targetName(actor, arguments, 1) : arguments[0];
        String selector = arguments[arguments.length - 1];
        User owner = user(ownerName);
        Account target = ownedAccount(owner.id(), selector);
        Account selected = change(actor, Set.of(owner.id()), () -> {
            var current = accounts.user(owner.id());
            if (current == null) throw new CommandFailure("account_user_not_found", "player", ownerName);
            var latest = found(accounts.account(target.id()), selector);
            if (!latest.owner().equals(owner.id())) throw new CommandFailure("account_not_found", "target", selector);
            return latest.id().equals(current.selectedAccount()) && latest.active()
                    ? latest : accounts.select(latest, actor.id());
        });
        send(actor, "account_switched", "player", owner.mcid(), "slot", selected.slot(), "name", selected.name());
        notifyOther(actor, owner.id(), "account_switched_target", "slot", selected.slot(), "name", selected.name());
    }

    private void delete(Actor actor, String[] arguments) throws IOException {
        Account target;
        if (arguments.length == 1) {
            UUID id = parseUuid(arguments[0]);
            target = found(id == null ? null : accounts.account(id), arguments[0]);
        } else {
            target = ownedAccount(user(arguments[0]).id(), arguments[1]);
        }
        var result = change(actor, Set.of(target.owner()), () -> accounts.delete(target, actor.id()));
        send(actor, "account_deleted", "slot", result.slot(), "name", target.name());
        notifyOther(actor, target.owner(), "account_deleted_target", "slot", result.slot());
    }

    private void showUuid(Actor actor, String[] arguments) throws IOException {
        Account account;
        if (arguments.length == 0) {
            if (!(actor.sender() instanceof Player player)) throw new CommandFailure("account_target_required");
            account = currentAccount(player);
        } else if (arguments.length == 2 || isSlot(arguments[0])) {
            String ownerName = arguments.length == 1 ? targetName(actor, arguments, 1) : arguments[0];
            UUID owner = user(ownerName).id();
            String selector = arguments[arguments.length - 1];
            UUID id = parseUuid(selector);
            if (id == null) account = ownedAccount(owner, selector);
            else {
                account = found(accounts.account(id), selector);
                if (!account.owner().equals(owner)) throw new CommandFailure("account_not_found", "target", selector);
            }
        } else {
            String selector = arguments[0];
            account = accounts.resolve(selector, null);
            if (account == null) account = accounts.resolve(null, selector);
            account = found(account, selector);
        }
        String uuid = account.id().toString();
        String language = language(actor);
        Object uuidValue = actor.sender() instanceof Player
                ? ChatActions.copyable(uuid, messages, language)
                : uuid;
        deliver(actor, messages.systemColored(language, "account_uuid",
                "name", account.name(), "slot", account.slot(), "uuid", uuidValue));
    }

    private void requestClone(Actor actor, String[] arguments) throws IOException {
        confirmations.remove(actor.sender());
        confirmations.entrySet().removeIf(entry -> entry.getValue().expired(System.nanoTime()));
        ClonePlan plan = resolveClone(actor, arguments);
        if (plan == null) throw new CommandFailure("account_clone_not_found");
        if (plan.slot() < 0) throw new CommandFailure("account_no_slot");
        if (plan.existing() == null) {
            applyClone(actor, plan);
            return;
        }
        if (plan.source().id().equals(plan.existing().id())) throw new CommandFailure("account_clone_in_place");
        String token = UUID.randomUUID().toString();
        confirmations.put(actor.sender(), new Confirmation(plan, token, System.nanoTime()));
        String language = language(actor);
        String command = "/account confirm " + token;
        Component commandValue = actor.sender() instanceof Player
                ? ChatActions.suggestCommand(
                        Component.text(command, NamedTextColor.YELLOW, TextDecoration.UNDERLINED),
                        command, messages, language)
                : Component.text(command);
        Component prompt = messages.withSystemPrefix(language,
                messages.coloredComponent(language, "account_confirm_prompt")
                        .replaceText(builder -> builder.matchLiteral("/account confirm {token}").replacement(commandValue))
                        .replaceText(builder -> builder.match(CLONE_PROMPT_FIELD).replacement((match, placeholder) -> switch (match.group(1)) {
                            case "player" -> Component.text(plan.target().mcid());
                            case "slot" -> Component.text(plan.slot());
                            case "name" -> Component.text(plan.existing().name());
                            default -> placeholder;
                        })));
        deliver(actor, prompt);
    }

    private ClonePlan resolveClone(Actor actor, String[] arguments) throws IOException {
        boolean explicit = arguments.length == 4 || arguments.length == 3 && !isSlot(arguments[2])
                && !(parseUuid(arguments[0]) != null && arguments[2].matches("-?[0-9]+"));
        String slot = arguments.length == (explicit ? 4 : 3) ? arguments[arguments.length - 1] : null;
        if (slot != null && !isSlot(slot)) throw new CommandFailure("account_slot_invalid");
        String selector = arguments[explicit ? 1 : 0];
        String scoped = explicit ? arguments[0] : isSlot(selector) ? targetName(actor, arguments, arguments.length) : null;
        var source = accounts.resolve(selector, scoped);
        var target = findUser(arguments[explicit ? 2 : 1]);
        if (!explicit && slot != null && (source == null || target == null)) {
            // 3語で末尾が数字の登録名の場合は、所有者付きの構文も照合する。
            source = accounts.resolve(arguments[1], arguments[0]);
            target = findUser(arguments[2]);
            slot = null;
        }
        if (source == null || target == null) return null;
        List<Account> targetAccounts = accounts.accounts(target.id());
        int index = slot == null ? firstAvailableSlot(targetAccounts) : Integer.parseInt(slot);
        return new ClonePlan(source, target, index, accountInSlot(targetAccounts, index));
    }

    private void confirm(Actor actor, String[] arguments) throws IOException {
        var confirmation = confirmations.get(actor.sender());
        if (confirmation == null || confirmation.expired(System.nanoTime())
                || !confirmation.token().equals(arguments[0]) || !confirmations.remove(actor.sender(), confirmation)) {
            throw new CommandFailure("account_confirm_invalid");
        }
        applyClone(actor, confirmation.plan());
    }

    private void applyClone(Actor actor, ClonePlan plan) throws IOException {
        var owners = new HashSet<UUID>();
        owners.add(plan.source().owner());
        owners.add(plan.target().id());
        UUID expected = plan.existing() == null ? null : plan.existing().id();
        Account cloned;
        try {
            cloned = change(actor, owners, () -> {
                var current = accountInSlot(accounts.accounts(plan.target().id()), plan.slot());
                if (!Objects.equals(expected, current == null ? null : current.id())) {
                    throw new CommandFailure("account_clone_changed");
                }
                return accounts.clone(plan.source(), plan.target().id(), plan.slot(), expected, actor.id());
            });
        } catch (CommandFailure | PlayerProfiles.ChangeBusy | PlayerProfiles.ChangeCursor
                 | PlayerProfiles.ChangeReloadFailed failure) {
            throw failure;
        } catch (IOException failure) {
            throw new CommandFailure("account_clone_failed");
        }
        String uuid = cloned.id().toString();
        String language = language(actor);
        Object uuidValue = actor.sender() instanceof Player
                ? ChatActions.copyable(uuid, messages, language)
                : uuid;
        deliver(actor, messages.systemColored(language, "account_cloned",
                "source", plan.source().name(), "player", plan.target().mcid(),
                "slot", cloned.slot(), "name", cloned.name(), "uuid", uuidValue));
    }

    private <T> T change(Actor actor, Set<UUID> owners, AccountChange<T> operation) throws IOException {
        return withUsers(owners, () -> profiles.changeAccounts(owners, () -> {
            checkAdmin(actor);
            return operation.run();
        }));
    }

    private <T> T withUsers(Set<UUID> users, AccountChange<T> operation) throws IOException {
        synchronized (busyUsers) {
            if (!Collections.disjoint(busyUsers, users)) throw new PlayerProfiles.ChangeBusy();
            busyUsers.addAll(users);
        }
        try {
            return operation.run();
        } finally {
            synchronized (busyUsers) {
                busyUsers.removeAll(users);
            }
        }
    }

    private String targetName(Actor actor, String[] arguments, int index) throws CommandFailure {
        if (index < arguments.length) return arguments[index];
        if (actor.sender() instanceof Player player) return player.getUsername();
        throw new CommandFailure("account_target_required");
    }

    private User user(String name) throws IOException {
        User user = findUser(name);
        if (user == null) throw new CommandFailure("account_user_not_found", "player", name);
        return user;
    }

    private User findUser(String name) throws IOException {
        var online = onlinePlayer(name);
        return online == null ? accounts.userByName(name) : accounts.user(online.getUuid());
    }

    private Account currentAccount(Player player) throws IOException {
        Session session = sessions.get(player);
        var character = session == null ? null : session.character;
        if (character == null || session.joining || session.transferring || session.reloading) {
            throw new PlayerProfiles.ChangeBusy();
        }
        return new Account(character.accountId(), player.getUuid(), character.name(), character.slotIndex(),
                character.mode(), true);
    }

    private Account ownedAccount(UUID owner, String selector) throws IOException {
        var list = accounts.accounts(owner);
        Account account = isSlot(selector) ? accountInSlot(list, Integer.parseInt(selector))
                : list.stream().filter(candidate -> candidate.name().equalsIgnoreCase(selector)).findFirst().orElse(null);
        return found(account, selector);
    }

    private static Account accountInSlot(List<Account> accounts, int slot) {
        return accounts.stream().filter(account -> account.slot() == slot).findFirst().orElse(null);
    }

    public static int firstAvailableSlot(List<Account> accounts) {
        var occupied = new boolean[100];
        for (var account : accounts) occupied[account.slot()] = true;
        for (int slot = 0; slot < occupied.length; slot++) if (!occupied[slot]) return slot;
        return -1;
    }

    private static boolean isSlot(String value) {
        return SLOT.matcher(value).matches();
    }

    private static UUID parseUuid(String value) {
        try {
            UUID id = UUID.fromString(value);
            return id.toString().equalsIgnoreCase(value) ? id : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static Account found(Account account, String selector) throws CommandFailure {
        if (account == null) throw new CommandFailure("account_not_found", "target", selector);
        return account;
    }

    private static Player onlinePlayer(String name) {
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(name);
        return player != null && player.isOnline() && player.getUsername().equalsIgnoreCase(name) ? player : null;
    }

    private void notifyOther(Actor actor, UUID playerId, String key, Object... values) {
        var target = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(playerId);
        if (target != null && target != actor.sender()) send(new Actor(target, sessions.get(target)), key, values);
    }

    private void send(Actor actor, String key, Object... values) {
        deliver(actor, message(actor, key, values));
    }

    private Component message(Actor actor, String key, Object... values) {
        return messages.systemColored(language(actor), key, values);
    }

    private static String language(Actor actor) {
        return actor.session() == null ? "ja" : actor.session().language;
    }

    private void deliver(Actor actor, Component line) {
        if (actor.sender() instanceof Player player) {
            if (actor.session() != null) sessions.onTick(player, actor.session(), () -> player.sendMessage(line));
        } else {
            actor.sender().sendMessage(line);
        }
    }
}
