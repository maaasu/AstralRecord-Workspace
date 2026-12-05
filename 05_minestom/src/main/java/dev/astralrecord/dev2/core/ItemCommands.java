package dev.astralrecord.dev2.core;

import static net.minestom.server.command.builder.arguments.ArgumentType.StringArray;

import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryItemGrant;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.item.AdminItemCatalog;
import dev.astralrecord.dev2.feature.item.ItemAdminMenu;
import dev.astralrecord.dev2.feature.item.ItemEnhancement;
import dev.astralrecord.dev2.feature.user.UserAccess;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.io.IOException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.ConsoleSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.suggestion.Suggestion;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;

/** 管理者のアイテム取得・強化を、対象キャラクターの所持品操作へ接続する。 */
final class ItemCommands {
    private static final String ITEM_USAGE = "/item load <アイテムID> または /item get <アイテムIDまたは名前> [数量] [プレイヤー名]";
    private static final String ENHANCE_USAGE = "/enhance <装備名> <強化値|+増分|-減分> [プレイヤー名]";
    private static final List<String> QUANTITIES = List.of("1", "8", "16", "32", "64");

    private record Target(Player player, Session session, UUID account) {}
    private record Targets(Target self, Target named, String tail) {
        boolean online(String name) {
            return named != null && tail.equals(name);
        }
    }

    private final PlayerSessions sessions;
    private final AstralApi api;
    private final MasterData masters;
    private final InventoryActions inventory;
    private final ItemPetGrants pets;
    private final PlayerProfiles profiles;
    private final UserAccess access;
    private final ScheduledExecutorService masterUpdates;
    private final Map<MasterData.Snapshot, AdminItemCatalog> catalogs = new WeakHashMap<>();

    private ItemCommands(PlayerSessions sessions, AstralApi api, MasterData masters,
                         InventoryActions inventory, ItemPetGrants pets, PlayerProfiles profiles,
                         UserAccess access, ScheduledExecutorService masterUpdates) {
        this.sessions = sessions;
        this.api = api;
        this.masters = masters;
        this.inventory = inventory;
        this.pets = pets;
        this.profiles = profiles;
        this.access = access;
        this.masterUpdates = masterUpdates;
    }

    static void register(PlayerSessions sessions, AstralApi api, MasterData masters, InventoryActions inventory,
                         ItemPetGrants pets, PlayerProfiles profiles, UserAccess access,
                         ScheduledExecutorService masterUpdates) {
        var items = new ItemCommands(sessions, api, masters, inventory, pets, profiles, access, masterUpdates);
        var manager = MinecraftServer.getCommandManager();
        manager.register(items.itemCommand());
        manager.register(items.enhanceCommand());
    }

    private Command itemCommand() {
        Command command = new Command("item");
        var arguments = StringArray("arguments");
        command.setCondition(this::canUseCommand);
        command.setDefaultExecutor((sender, ctx) -> {
            Targets targets = targets(sender, new String[0]);
            authorize(sender, () -> openMenu(sender, targets));
        });
        command.addSyntax((sender, ctx) -> {
            String[] words = ItemCommandInput.words(String.join(" ", ctx.get(arguments)));
            Targets targets = targets(sender, words);
            authorize(sender, () -> item(sender, targets, words));
        }, arguments);
        arguments.setSuggestionCallback((sender, ctx, suggestion) -> {
            if (canSuggest(sender)) suggest(suggestion, this::itemSuggestions);
        });
        return command;
    }

    private Command enhanceCommand() {
        Command command = new Command("enhance");
        var arguments = StringArray("arguments");
        command.setCondition(this::canUseCommand);
        command.setDefaultExecutor((sender, ctx) -> authorize(sender, () -> usage(sender, ENHANCE_USAGE)));
        command.addSyntax((sender, ctx) -> {
            String[] words = ItemCommandInput.words(String.join(" ", ctx.get(arguments)));
            Targets targets = targets(sender, words);
            authorize(sender, () -> enhance(sender, targets, words));
        }, arguments);
        arguments.setSuggestionCallback((sender, ctx, suggestion) -> {
            if (canSuggest(sender)) suggest(suggestion, input -> enhanceSuggestions(sender, input));
        });
        return command;
    }

    private void item(CommandSender sender, Targets targets, String[] words) {
        if (words.length == 0) {
            openMenu(sender, targets);
            return;
        }
        switch (words[0].toLowerCase(Locale.ROOT)) {
            case "load" -> {
                if (words.length == 2) load(sender, words[1]);
                else usage(sender, ITEM_USAGE);
            }
            case "get" -> {
                var catalog = catalog(masters.snapshot());
                var input = ItemCommandInput.grant(Arrays.copyOfRange(words, 1, words.length),
                        value -> catalog.find(value) != null, targets::online);
                if (input == null) {
                    usage(sender, ITEM_USAGE);
                    return;
                }
                Target target = target(sender, targets, input.player());
                if (target == null) return;
                var item = catalog.find(input.item());
                if (item == null) send(sender, "P_5213", Component.text(input.item()));
                else grantCurrentItem(sender, target, item, input.amount(), () -> true);
            }
            default -> usage(sender, ITEM_USAGE);
        }
    }

    private void openMenu(CommandSender sender, Targets targets) {
        if (!(sender instanceof Player player)) {
            send(sender, "player_only");
            return;
        }
        Target target = target(sender, targets, null);
        if (target == null) return;
        ItemAdminMenu.open(player, api.messages(), target.session().language,
                catalog(masters.snapshot()).entries(), (item, amount) -> {
                    var page = BedrockInventoryBridge.page(player.getOpenInventory());
                    BooleanSupplier stillViewing = () -> page == BedrockInventoryBridge.page(player.getOpenInventory());
                    authorize(player, () -> {
                        if (stillViewing.getAsBoolean() && ready(target)) {
                            var current = catalog(masters.snapshot()).byId(item.id());
                            if (current == null) send(sender, "P_5213", Component.text(item.id()));
                            else grantCurrentItem(sender, target, current, amount, stillViewing);
                        }
                    });
                });
    }

    private void load(CommandSender sender, String id) {
        Session session = session(sender);
        try {
            masterUpdates.execute(() -> {
                try {
                    masters.refreshIfChanged();
                    var entry = catalog(masters.snapshot()).byId(id);
                    respond(sender, session, () -> {
                        if (entry == null) send(sender, "P_5201", Component.text(id));
                        else send(sender, "P_5209", Component.text(entry.categoryLabel()),
                                Component.text(entry.id()), Component.text(entry.name()));
                    });
                } catch (IOException | RuntimeException unavailable) {
                    respond(sender, session, () -> send(sender, "item_master_load_failed"));
                }
            });
        } catch (RejectedExecutionException stopped) {
            send(sender, "item_master_load_failed");
        }
    }

    private void grantCurrentItem(CommandSender sender, Target target, AdminItemCatalog.Entry item, int amount,
                                  BooleanSupplier accepting) {
        if (AdminItemCatalog.isBuiltInCurrency(item.id()) || item.model().equals(definitions(target).item(item.id()))) {
            grant(sender, target, item, amount);
            return;
        }
        // 接続時の世代が古いときは、所持品とマスターを揃えてから付与する。
        var origin = session(sender);
        var account = origin == null ? null : account(origin);
        profiles.reloadInventoryDefinitions(target.player(), target.session(), () -> {
            if (session(sender) != origin || origin != null && !Objects.equals(account, account(origin))
                    || !accepting.getAsBoolean()) return;
            if (!ready(target) || !item.model().equals(definitions(target).item(item.id()))) {
                send(sender, "item_master_reload_retry");
                return;
            }
            authorize(sender, () -> {
                if (ready(target) && accepting.getAsBoolean()
                        && item.model().equals(definitions(target).item(item.id())))
                    grant(sender, target, item, amount);
            });
        });
    }

    private void grant(CommandSender sender, Target target, AdminItemCatalog.Entry item, int amount) {
        var view = target.session().inventory.view();
        if (view == null || !target.account().equals(view.accountId())) {
            send(sender, "inventory_loading");
            return;
        }
        if ("pet".equals(item.category()) || "pet_egg".equals(item.category())) {
            Session origin = session(sender);
            pets.grant(target.player(), target.session(), target.account(), item, amount, (granted, error) -> {
                if (granted > 0) {
                    Component[] details = { Component.text(item.name()), Component.text(granted) };
                    send(target.player(), "P_5240", details);
                    if (sender != target.player() && session(sender) == origin) send(sender, "P_5240", details);
                }
                if (error != null && session(sender) == origin) send(sender, error);
            });
            return;
        }
        try {
            var changed = InventoryItemGrant.grant(view, item.model(), amount);
            if (changed.amount() == 0) {
                send(sender, "P_5241");
                return;
            }
            inventory.mutateLocal(target.player(), view, current -> changed.view());
            inventory.requestSave(target.player());
            notifyParties(sender, target, "P_5240", Component.text(item.name()), Component.text(changed.amount()));
        } catch (IOException unavailable) {
            send(sender, "inventory_retry");
        }
    }

    private void enhance(CommandSender sender, Targets targets, String[] words) {
        var input = ItemCommandInput.enhance(words, targets::online);
        if (input == null) {
            usage(sender, ENHANCE_USAGE);
            return;
        }
        Target target = target(sender, targets, input.player());
        if (target == null) return;
        var view = target.session().inventory.view();
        if (view == null || !target.account().equals(view.accountId())) {
            send(sender, "inventory_loading");
            return;
        }
        try {
            var candidate = ItemEnhancement.find(enhanceChoices(target, view), input.selection());
            var changed = ItemEnhancement.apply(view, definitions(target), candidate, input.level());
            if (changed == null) {
                send(sender, "P_5231");
                return;
            }
            inventory.mutateLocal(target.player(), view, current -> changed.view());
            if (changed.view() != view) inventory.requestSave(target.player());
            notifyParties(sender, target, "P_5230", Component.text(changed.name()), Component.text(changed.previousLevel()),
                    Component.text(changed.level()), Component.text(changed.maxLevel()));
        } catch (IOException unavailable) {
            send(sender, "P_5232");
        }
    }

    private List<String> itemSuggestions(String input) {
        int boundary = input.indexOf(' ');
        if (boundary < 0) return ItemCommandInput.complete(Stream.of("load", "get"), input);
        String action = input.substring(0, boundary).toLowerCase(Locale.ROOT);
        String arguments = input.substring(boundary + 1).stripLeading();
        var catalog = catalog(masters.snapshot());
        List<String> choices = switch (action) {
            case "load" -> ItemCommandInput.complete(catalog.entries().stream().map(AdminItemCatalog.Entry::id), arguments);
            case "get" -> grantSuggestions(catalog, arguments);
            default -> List.of();
        };
        return choices.stream().map(choice -> action + " " + choice).toList();
    }

    private List<String> grantSuggestions(AdminItemCatalog catalog, String arguments) {
        var tail = ItemCommandInput.Tail.of(arguments);
        if (catalog.find(tail.before()) != null)
            return tail.complete(Stream.concat(QUANTITIES.stream(), onlineTargets().map(target -> target.player().getUsername())));
        var amount = ItemCommandInput.Tail.of(tail.before());
        if (ItemCommandInput.positive(amount.partial()) > 0 && catalog.find(amount.before()) != null)
            return tail.complete(onlineTargets().map(target -> target.player().getUsername()));
        return ItemCommandInput.complete(catalog.entries().stream()
                .flatMap(entry -> Stream.of(entry.id(), entry.taggedName(), entry.name())), arguments);
    }

    private List<String> enhanceSuggestions(CommandSender sender, String input) {
        var tail = ItemCommandInput.Tail.of(input);
        Target self = sender instanceof Player player ? capture(player) : null;
        var selected = ItemCommandInput.enhance(ItemCommandInput.words(tail.before()), ignored -> false);
        if (selected != null && selected.player() == null) {
            return tail.complete(onlineTargets()
                    .filter(target -> ItemEnhancement.find(enhanceChoices(target), selected.selection()) != null)
                    .map(target -> target.player().getUsername()));
        }
        var choices = enhanceChoices(self);
        var entry = ItemEnhancement.find(choices, tail.before());
        if (entry != null)
            return tail.complete(Stream.of("0", "1", Integer.toString(entry.maxLevel()), "+1", "-1"));
        return ItemCommandInput.complete(choices.stream().map(ItemEnhancement.Candidate::selection), input);
    }

    private List<ItemEnhancement.Candidate> enhanceChoices(Target target) {
        return ready(target) ? enhanceChoices(target, target.session().inventory.view()) : List.of();
    }

    private List<ItemEnhancement.Candidate> enhanceChoices(Target target, InventoryStore.View view) {
        if (view == null || !target.account().equals(view.accountId())) return List.of();
        var visible = new HashMap<Integer, InventoryStore.Entry>();
        for (var item : inventory.menus.visibleBagItems(target.player()))
            visible.put(item.entry().slot(), item.entry());
        return ItemEnhancement.candidates(view, definitions(target)).stream().filter(candidate -> {
            var displayed = visible.get(candidate.slot());
            return displayed != null && candidate.instanceId().equals(displayed.instanceId())
                    && candidate.itemId().equals(displayed.itemId());
        }).toList();
    }

    private static void suggest(Suggestion suggestion, Function<String, List<String>> choices) {
        String input = suggestion.getInput();
        int start = input.indexOf(' ') + 1;
        if (start == 0) return;
        String partial = input.substring(start);
        if (partial.endsWith("\0")) partial = partial.substring(0, partial.length() - 1);
        suggestion.setStart(start + 1);
        suggestion.setLength(partial.length());
        choices.apply(partial.stripLeading()).stream().map(SuggestionEntry::new).forEach(suggestion::addEntry);
    }

    private boolean canUseCommand(CommandSender sender, String input) {
        return sender instanceof ConsoleSender
                || sender instanceof Player player && (input != null || access.maySuggest(player.getUuid(), false));
    }

    /** 表示用キャッシュだけを補完に使い、実行するたびに権限を照会する。 */
    private boolean canSuggest(CommandSender sender) {
        var session = session(sender);
        return sender instanceof ConsoleSender
                || sender instanceof Player player && session != null && !session.joining && !session.transferring
                        && access.maySuggest(player.getUuid(), false);
    }

    private void authorize(CommandSender sender, Runnable action) {
        if (sender instanceof ConsoleSender) {
            action.run();
            return;
        }
        if (!(sender instanceof Player player)) return;
        var session = sessions.get(player);
        if (session == null || session.joining || session.transferring) {
            send(sender, "inventory_loading");
            return;
        }
        var account = account(session);
        if (!checkPermission(player, session, denied -> {
            if (session.transferring || !Objects.equals(account, account(session))) return;
            if (denied == null) action.run();
            else send(sender, denied);
        })) send(sender, "request_pending");
    }

    private boolean checkPermission(Player player, Session session, Consumer<String> callback) {
        return sessions.submit(session, () -> {
            if (!sessions.isCurrent(player, session) || session.transferring) return;
            boolean visible = access.maySuggest(player.getUuid(), false);
            String denied = permissionError(player.getUuid());
            sessions.onTick(player, session, () -> {
                if (visible != access.maySuggest(player.getUuid(), false)) player.refreshCommands();
                callback.accept(denied);
            });
        });
    }

    private String permissionError(UUID player) {
        try {
            return access.isAdministrator(player) ? null : "item_command_denied";
        } catch (IOException | RuntimeException unavailable) {
            return "item_command_permission_unavailable";
        }
    }

    private Targets targets(CommandSender sender, String[] words) {
        String tail = words.length == 0 ? null : words[words.length - 1];
        Player named = tail == null ? null : MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(tail);
        return new Targets(sender instanceof Player player ? capture(player) : null, capture(named), tail);
    }

    private Target capture(Player player) {
        if (player == null || !player.isOnline()) return null;
        var session = sessions.get(player);
        return session == null ? null : new Target(player, session, account(session));
    }

    private static UUID account(Session session) {
        var character = session.character;
        return character == null ? null : character.accountId();
    }

    private boolean ready(Target target) {
        if (target == null || !target.player().isOnline() || !sessions.isCurrent(target.player(), target.session()))
            return false;
        var session = target.session();
        var character = session.character;
        return character != null && character.gameplay() && character.accountId().equals(target.account())
                && !session.joining && !session.reloading && !session.transferring;
    }

    private Target target(CommandSender sender, Targets targets, String name) {
        Target target = name == null ? targets.self() : targets.named();
        if (ready(target)) return target;
        if (name != null) send(sender, "P_5814", Component.text(name));
        else send(sender, sender instanceof ConsoleSender ? "P_5305" : "inventory_loading");
        return null;
    }

    private Stream<Target> onlineTargets() {
        return MinecraftServer.getConnectionManager().getOnlinePlayers().stream().map(this::capture).filter(this::ready)
                .sorted(Comparator.comparing(target -> target.player().getUsername(), String.CASE_INSENSITIVE_ORDER));
    }

    private MasterData.Snapshot definitions(Target target) {
        return target == null || target.account() == null ? masters.snapshot() : inventory.definitions(target.session());
    }

    private synchronized AdminItemCatalog catalog(MasterData.Snapshot snapshot) {
        return catalogs.computeIfAbsent(snapshot, AdminItemCatalog::new);
    }

    private Session session(CommandSender sender) {
        return sender instanceof Player player ? sessions.get(player) : null;
    }

    private void respond(CommandSender sender, Session session, Runnable response) {
        if (sender instanceof Player player) sessions.onTick(player, session, response);
        else response.run();
    }

    private void notifyParties(CommandSender sender, Target target, String key, Component... args) {
        send(sender, key, args);
        if (sender != target.player()) send(target.player(), key, args);
    }

    private void usage(CommandSender sender, String value) {
        send(sender, "item_command_usage", Component.text(value));
    }

    private void send(CommandSender sender, String key, Component... args) {
        var session = session(sender);
        if (sender instanceof Player player)
            api.messages().sendSystem(player, session == null ? "ja" : session.language, key, args);
        else sender.sendMessage(api.messages().component("ja", key, args));
    }
}
