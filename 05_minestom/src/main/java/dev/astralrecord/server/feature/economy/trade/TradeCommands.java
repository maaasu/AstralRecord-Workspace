package dev.astralrecord.server.feature.economy.trade;

import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.economy.currency.GoldCurrency;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.feature.economy.trade.TradeMenus.GoldInput;
import dev.astralrecord.server.feature.economy.trade.TradeService.Item;
import dev.astralrecord.server.feature.economy.trade.TradeService.Offer;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiQuantityMode;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.item.ItemAppearance;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import net.minestom.server.event.instance.RemoveEntityFromInstanceEvent;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.tag.Tag;
import dev.astralrecord.server.core.GameCommands;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.economy.currency.EconomySettlement;
import dev.astralrecord.server.feature.inventory.TrashActions;

/** 受取側の承認を必要としない、従来の一方向送信コマンド。 */
public final class TradeCommands {
    private static final Tag<Draft> DRAFT = Tag.Transient("astralrecord.send_draft");
    private final AstralApi api;
    private final EconomySettlement settlement;
    private final PlayerSessions sessions;
    private final InventoryMenus inventory;
    private final Worlds worlds;
    private final TradeService trade;
    private final TradeMenus menus;

    private record Participant(Player player, Session session, UUID account, Instance world, String name) {}

    private static final class Draft {
        public final Participant sender, target;
        public final Map<UUID, Item> items = new LinkedHashMap<>();
        public long gold;
        public int goldMultiplier = 1;
        public GuiQuantityMode quantityMode = GuiQuantityMode.ONE;
        public GoldInput edit;
        public ActionMenu menu;
        public boolean sending;

        public Draft(Participant sender, Participant target) {
            this.sender = sender;
            this.target = target;
        }
    }

    public TradeCommands(AstralApi api, EconomySettlement settlement, PlayerSessions sessions,
                  InventoryMenus inventory, Worlds worlds) {
        this.api = api;
        this.settlement = settlement;
        this.sessions = sessions;
        this.inventory = inventory;
        this.worlds = worlds;
        trade = new TradeService(api);
        menus = new TradeMenus(api.messages());
    }

    public void register() {
        var command = new Command("send");
        command.setDefaultExecutor((sender, context) -> {
            if (sender instanceof Player player) message(player, "trade_usage");
            else sender.sendMessage(api.messages().system("ja", "player_only"));
        });
        var playerName = Word("player");
        playerName.setSuggestionCallback((sender, context, suggestion) -> {
            if (!(sender instanceof Player player)) return;
            Participant source = participant(player);
            if (source == null || !allowedWorld(worlds, source.world())) return;
            String input = suggestion.getInput();
            String prefix = input.substring(input.lastIndexOf(' ') + 1).replace("\0", "").toLowerCase(Locale.ROOT);
            if (input.endsWith("\0")) suggestion.setLength(0);
            MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                    .map(this::participant)
                    .filter(target -> differentPlayers(source, target) && allowedWorld(worlds, target.world()))
                    .map(target -> target.player().getUsername())
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .distinct().sorted(String.CASE_INSENSITIVE_ORDER)
                    .forEach(name -> suggestion.addEntry(new SuggestionEntry(name)));
        });
        command.addSyntax((sender, context) -> {
            if (sender instanceof Player player) {
                if (!GameCommands.hasTokenCount(context, 2)) {
                    message(player, "trade_usage");
                    return;
                }
                var target = MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(context.get(playerName));
                open(player, target);
            } else sender.sendMessage(api.messages().system("ja", "player_only"));
        }, playerName);
        MinecraftServer.getCommandManager().register(command);
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerDisconnectEvent.class, event -> leave(event.getPlayer()));
        events.addListener(RemoveEntityFromInstanceEvent.class, event -> {
            if (event.getEntity() instanceof Player player) leave(player);
        });
    }

    public void open(Player sender, Player target) {
        Participant source = participant(sender);
        Participant destination = target == null ? null : participant(target);
        if (source == null || !differentPlayers(source, destination)) {
            message(sender, "P_6203");
            return;
        }
        if (!allowedWorld(worlds, source.world()) || !allowedWorld(worlds, destination.world())) {
            message(sender, "P_6210");
            return;
        }
        var existing = sender.getOpenInventory();
        var draft = new Draft(source, destination);
        settlement.read(sender, view -> {
            if (sender.getOpenInventory() != existing) return;
            if (!current(draft) || !draft.sender.account().equals(view.accountId())) {
                message(sender, "P_6203");
                return;
            }
            show(draft, view);
            if (draft(sender) == draft) GuiSound.OPEN.play(sender);
        }, error -> {
            if (sender.getOpenInventory() == existing) message(sender, "P_6209");
        });
    }

    public boolean click(InventoryPreClickEvent event) {
        Draft draft = draft(event.getPlayer());
        if (draft == null) return false;
        event.setCancelled(true);
        if (draft.sending) return true;
        Player player = draft.sender.player();
        View view = draft.sender.session().inventory.view();
        if (!current(draft) || view == null || !draft.sender.account().equals(view.accountId())) {
            message(player, "P_6203");
            close(draft);
            return true;
        }
        Click click = event.getClick();
        int slot = event.getSlot();
        if (slot < 0 || TrashActions.amount(click, 1, 1) == 0
                || !player.getInventory().getCursorItem().isAir()) return true;
        if (event.getInventory() == player.getInventory()) {
            if (draft.edit == null && slot < 36) addItem(draft, view, slot, click);
        } else if (event.getInventory() == player.getOpenInventory()) {
            if (draft.edit == null) offerClick(draft, view, slot, click);
            else goldClick(draft, view, slot, click);
        }
        return true;
    }

    private void offerClick(Draft draft, View view, int slot, Click click) {
        Player player = draft.sender.player();
        if (slot < draft.items.size()) {
            Item item = List.copyOf(draft.items.values()).get(slot);
            long remaining = item.quantity()
                    - draft.quantityMode.resolve(click, item.quantity(), stackLimit(draft, item.entry()));
            if (remaining == 0) draft.items.remove(item.entry().id());
            else draft.items.put(item.entry().id(), new Item(item.entry(), remaining));
            GuiSound.SELECT.play(player);
            show(draft, view);
        } else if (slot == TradeMenus.MODE) {
            draft.quantityMode = draft.quantityMode.next();
            GuiSound.TOGGLE.play(player);
            show(draft, view);
        } else if (slot == TradeMenus.GOLD) {
            long maximum = GoldCurrency.balance(view);
            draft.edit = new GoldInput(Math.min(draft.gold, maximum), maximum, 1);
            GuiSound.SELECT.play(player);
            show(draft, view);
        } else if (slot == TradeMenus.SEND) {
            send(draft, view);
        } else if (slot == TradeMenus.BACK || slot == TradeMenus.CLOSE) {
            GuiSound.CLOSE.play(player);
            close(draft);
        }
    }

    private void goldClick(Draft draft, View view, int slot, Click click) {
        Player player = draft.sender.player();
        if (slot == TradeMenus.CONFIRM_GOLD || slot == TradeMenus.BACK_GOLD) {
            if (slot == TradeMenus.CONFIRM_GOLD) {
                draft.gold = draft.edit.amount();
                GuiSound.CONFIRM.play(player);
            } else {
                GuiSound.CANCEL.play(player);
            }
            draft.edit = null;
        } else if (slot == TradeMenus.MULT_GOLD) {
            draft.goldMultiplier = switch (draft.goldMultiplier) {
                case 1 -> 5;
                case 5 -> 10;
                default -> 1;
            };
            GuiSound.TOGGLE.play(player);
        } else {
            GoldInput updated = draft.edit.adjust(slot, click, draft.goldMultiplier);
            if (updated.equals(draft.edit)) {
                if (slot >= TradeMenus.CLEAR && slot <= TradeMenus.MAX && slot != TradeMenus.AMOUNT) {
                    GuiSound.DENY.play(player);
                }
                return;
            }
            if (updated.step() != draft.edit.step()) GuiSound.TOGGLE.play(player);
            else if (slot == TradeMenus.CLEAR) GuiSound.CANCEL.play(player);
            else GuiSound.SELECT.play(player);
            draft.edit = updated;
        }
        show(draft, view);
    }

    private void addItem(Draft draft, View view, int slot, Click click) {
        Entry shown = inventory.storageSource(draft.sender.player(), slot);
        if (shown == null) return;
        Entry row = view.row(shown.id());
        if (!shown.equals(row)) return;
        var denial = TradeService.itemDenial(view, row, settlement.definitions(draft.sender.player()));
        if (denial != null) {
            GuiSound.DENY.play(draft.sender.player());
            message(draft.sender.player(), denial.key());
            return;
        }
        Item previous = draft.items.get(row.id());
        int maximumStack = stackLimit(draft, row);
        long occupied = draft.items.values().stream().filter(item -> !item.entry().id().equals(row.id()))
                .mapToLong(item -> Math.ceilDiv(item.quantity(), stackLimit(draft, item.entry()))).sum();
        long selected = previous == null ? 0 : previous.quantity();
        long available = (row.instanceId() == null ? row.quantity() : 1) - selected;
        long free = Math.max(0, TradeMenus.OFFER_SLOTS - occupied) * maximumStack - selected;
        long extra = Math.min(free, draft.quantityMode.resolve(click, available, maximumStack));
        if (extra <= 0) {
            GuiSound.DENY.play(draft.sender.player());
            return;
        }
        draft.items.put(row.id(), new Item(row, selected + extra));
        GuiSound.SELECT.play(draft.sender.player());
        show(draft, view);
    }

    private int stackLimit(Draft draft, Entry entry) {
        var definitions = settlement.definitions(draft.sender.player());
        var item = entry.itemId() == null ? null : definitions.item(entry.itemId());
        return ItemAppearance.from(item).stack(1, entry.instanceId() != null).maxStackSize();
    }

    private void send(Draft draft, View view) {
        if (draft.gold == 0 && draft.items.isEmpty()) {
            GuiSound.DENY.play(draft.sender.player());
            message(draft.sender.player(), "P_6202");
            return;
        }
        draft.sending = true;
        GuiSound.CONFIRM.play(draft.sender.player());
        show(draft, view);
        var offer = new Offer(List.copyOf(draft.items.values()), draft.gold);
        var definitions = settlement.definitions(draft.sender.player());
        var started = new AtomicBoolean();
        settlement.bilateral(draft.sender.player(), view, draft.target.player(), null,
                (source, target, operation) -> {
                    if (!draft.sender.account().equals(source.accountId()) || !draft.target.account().equals(target.accountId()))
                        throw new TradeService.Refused("P_6203");
                    // 開始後は通信途中での離脱でも、同じ要求の確定結果を回復する。
                    if (!started.get() && !current(draft)) throw new TradeService.Refused("P_6203");
                    started.set(true);
                    var confirmed = trade.send(source, target, operation, offer, definitions);
                    sessions.activity.traded(operation, draft.sender.player(), draft.sender.account(), draft.sender.name(),
                            draft.target.player(), draft.target.account(), draft.target.name(), confirmed, definitions);
                    return confirmed;
                },
                result -> {
                    close(draft);
                    notifyDelivery(draft, result, definitions);
                },
                error -> {
                    if (sameCharacter(draft.sender)) {
                        GuiSound.DENY.play(draft.sender.player());
                        message(draft.sender.player(), TradeService.failureKey(error));
                    }
                    draft.sending = false;
                    if (!current(draft) || error instanceof AstralApi.CommerceUncertain) close(draft);
                    else if (draft(draft.sender.player()) == draft) {
                        var latest = draft.sender.session().inventory.view();
                        if (latest == null) close(draft);
                        else show(draft, latest);
                    }
                });
    }

    private void notifyDelivery(Draft draft, Offer result, MasterData.Snapshot definitions) {
        if (sameCharacter(draft.sender)) {
            message(draft.sender.player(), "P_6207", TradeMenus.number(result.gold()), Component.text(draft.target.name()));
            completionSound(draft.sender.player());
        }
        if (!sameCharacter(draft.target)) return;
        message(draft.target.player(), "P_6201", Component.text(draft.sender.name()), TradeMenus.number(result.gold()));
        completionSound(draft.target.player());
        for (Item item : result.items()) {
            var definition = definitions.item(item.entry().itemId());
            message(draft.target.player(), "P_6211", menus.itemName(definition, settlement.language(draft.target.player())),
                    TradeMenus.number(item.quantity()));
        }
    }

    private void show(Draft draft, View view) {
        Player player = draft.sender.player();
        String language = settlement.language(player);
        var menu = draft.edit == null
                ? menus.offer(view, settlement.definitions(player), language, draft.target.name(),
                    draft.items.values(), draft.gold, draft.sending, draft.sender.session().guiPackReady,
                    BedrockInventoryBridge.isBedrock(player), draft.quantityMode)
                : menus.gold(language, draft.edit, draft.goldMultiplier);
        if (draft(player) == draft && draft.menu.refreshFrom(menu)) {
            var display = (ActionMenu) player.getOpenInventory();
            if (display != draft.menu) {
                for (int slot = 0; slot < menu.getSize(); slot++) {
                    var item = menu.getItemStack(slot);
                    if (!item.equals(display.getItemStack(slot))) display.setItemStack(slot, item);
                }
            }
            return;
        }
        menu.setTag(DRAFT, draft);
        draft.menu = menu;
        BedrockInventoryBridge.open(player, menu);
    }

    private Participant participant(Player player) {
        Session session = sessions.get(player);
        var character = session == null ? null : session.character;
        if (!player.isOnline() || character == null || !character.gameplay() || session.joining
                || session.transferring || session.reloading) return null;
        return new Participant(player, session, character.accountId(), player.getInstance(), character.name());
    }

    private static boolean differentPlayers(Participant source, Participant target) {
        return target != null && !source.player().getUuid().equals(target.player().getUuid())
                && !source.account().equals(target.account());
    }

    private boolean current(Draft draft) {
        return present(draft.sender) && present(draft.target);
    }

    private boolean present(Participant participant) {
        Session session = participant.session();
        return sameCharacter(participant) && !session.joining && !session.transferring && !session.reloading
                && participant.player().getInstance() == participant.world();
    }

    public static boolean allowedWorld(Worlds worlds, Instance instance) {
        String id = worlds.id(instance);
        return id != null && ("skill_tree".equals(id) || worlds.isBase(id));
    }

    private boolean sameCharacter(Participant participant) {
        Session session = participant.session();
        Player player = participant.player();
        var character = session.character;
        return player.isOnline() && sessions.isCurrent(player, session) && character != null && character.gameplay()
                && participant.account().equals(character.accountId());
    }

    public static boolean isTrading(Player target) {
        if (draft(target) != null) return true;
        return MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                .map(TradeCommands::draft).anyMatch(draft -> draft != null && draft.target.player() == target);
    }

    private static Draft draft(Player player) {
        var page = BedrockInventoryBridge.page(player.getOpenInventory());
        Draft draft = page instanceof ActionMenu menu ? menu.getTag(DRAFT) : null;
        return draft != null && draft.sender.player() == player && page == draft.menu ? draft : null;
    }

    private static void close(Draft draft) {
        if (draft(draft.sender.player()) == draft) draft.sender.player().closeInventory();
    }

    private void leave(Player player) {
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> sessions.forEach((sender, session) -> {
            Draft draft = draft(sender);
            if (draft != null && !draft.sending && (draft.sender.player() == player || draft.target.player() == player)
                    && !current(draft)) {
                message(sender, "P_6203");
                close(draft);
            }
        }));
    }

    private static void completionSound(Player player) {
        GuiSound.PURCHASE.play(player);
    }

    private void message(Player player, String key, Component... components) {
        api.messages().sendSystem(player, settlement.language(player), key, components);
    }
}
