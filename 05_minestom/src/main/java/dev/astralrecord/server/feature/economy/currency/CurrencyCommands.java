package dev.astralrecord.server.feature.economy.currency;

import dev.astralrecord.server.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiQuantityMode;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.text.Component;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.tag.Tag;
import dev.astralrecord.server.core.GameCommands;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.TrashActions;

public final class CurrencyCommands {
    private record Page(View view, Runnable refresh) {}

    private static final Tag<Page> PAGE = Tag.Transient("astralrecord.currency_menu");
    private static final Tag<GuiQuantityMode> QTY_MODE = Tag.Transient("astralrecord.currency_qty_mode");
    private static final Tag<CurrencyMenus.ExchangeMode> EXCHANGE_MODE =
            Tag.Transient("astralrecord.currency_exchange_mode");
    private final EconomySettlement economy;
    private final CurrencyMenus menus;
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final InventoryMenus inventories;

    public CurrencyCommands(AstralApi api, EconomySettlement economy, PlayerSessions sessions, InventoryMenus inventories) {
        this.api = api;
        this.economy = economy;
        this.sessions = sessions;
        this.inventories = inventories;
        menus = new CurrencyMenus(api.messages());
    }

    public void register() {
        GameCommands.registerPlayerCommand("currency", this::open, "c", "gold");
    }

    public void open(Player player) {
        open(player, null);
    }

    public void open(Player player, Runnable back) {
        list(player, 0, back, true);
    }

    public List<Component> summary(InventoryMenus.Data data) {
        return menus.summary(data.language(), data.view(), data.masters());
    }

    private void list(Player player, int page, Runnable back, boolean initial) {
        var pageRequest = BedrockInventoryBridge.watchPageRequest(player);
        economy.read(player, view -> {
            if (!pageRequest.getAsBoolean()) return;
            var session = sessions.get(player);
            var menu = menus.list(economy.language(player), view, economy.definitions(player), page,
                    session != null && session.guiPackReady, BedrockInventoryBridge.isBedrock(player), back != null,
                    quantityMode(player),
                    () -> {
                        player.setTag(QTY_MODE, quantityMode(player).next());
                        GuiSound.TOGGLE.play(player);
                        list(player, page, back, false);
                    },
                    target -> {
                        GuiSound.PAGE.play(player);
                        list(player, target, back, false);
                    },
                    () -> {
                        GuiSound.SELECT.play(player);
                        exchange(player);
                    },
                    back == null
                            ? () -> {
                                GuiSound.CLOSE.play(player);
                                player.closeInventory();
                            }
                            : () -> {
                                GuiSound.SELECT.play(player);
                                back.run();
                            });
            menu.setTag(PAGE, new Page(view, () -> list(player, page, back, false)));
            if (BedrockInventoryBridge.open(player, menu) != null && initial) GuiSound.OPEN.play(player);
        }, error -> {
            if (pageRequest.getAsBoolean()) {
                if (initial) GuiSound.DENY.play(player);
                message(player, "inventory_retry");
            }
        });
    }

    public boolean click(InventoryPreClickEvent event) {
        Player player = event.getPlayer();
        if (event.isCancelled() || event.getInventory() != player.getInventory()) return false;
        var currentPage = BedrockInventoryBridge.page(player.getOpenInventory());
        if (currentPage == null) {
            var click = event.getClick();
            if (TrashActions.amount(click, 1, 1) == 0 || sessions.gameplay(player) == null
                    || !player.getInventory().getCursorItem().isAir()
                    || !isCurrency(inventories.storageSource(player, event.getSlot()))) return false;
            event.setCancelled(true);
            open(player, () -> inventories.openMain(player));
            return true;
        }
        if (!(currentPage instanceof ActionMenu menu)) return false;
        Page page = menu.getTag(PAGE);
        if (page == null) return false;
        event.setCancelled(true);
        if (!player.getInventory().getCursorItem().isAir()) return true;
        var entry = inventories.storageSource(player, event.getSlot());
        if (!isCurrency(entry)) return true;
        var shown = player.getInventory().getItemStack(event.getSlot());
        GuiQuantityMode mode = quantityMode(player);
        long amount = mode.resolve(event.getClick(), shown.amount(), shown.maxStackSize());
        if (amount == 0) return true;
        boolean all = event.getClick() instanceof Click.RightShift
                || event.getClick() instanceof Click.Left && mode == GuiQuantityMode.ALL;
        economy.local(player, page.view(), (current, operation) -> GoldCurrency.deposit(current, entry.id(), amount, all, operation),
                () -> {
                    GuiSound.SUCCESS.play(player);
                    refresh(player, menu, page);
                },
                error -> {
                    GuiSound.DENY.play(player);
                    message(player, "currency_deposit_denied");
                    refresh(player, menu, page);
                });
        return true;
    }

    private static boolean isCurrency(Entry entry) {
        return entry != null && "currency".equalsIgnoreCase(entry.category()) && entry.instanceId() == null;
    }

    private void refresh(Player player, ActionMenu menu, Page page) {
        if (BedrockInventoryBridge.page(player.getOpenInventory()) == menu) page.refresh().run();
    }

    public void exchange(Player player) {
        exchange(player, true, () -> true);
    }

    public void exchangeFromNpc(Player player, BooleanSupplier reachable) {
        exchange(player, true, reachable);
    }

    private static GuiQuantityMode quantityMode(Player player) {
        GuiQuantityMode mode = player.getTag(QTY_MODE);
        return mode == null ? GuiQuantityMode.ONE : mode;
    }

    private static CurrencyMenus.ExchangeMode exchangeMode(Player player) {
        CurrencyMenus.ExchangeMode mode = player.getTag(EXCHANGE_MODE);
        return mode == null ? CurrencyMenus.ExchangeMode.UP_ONE : mode;
    }

    private void exchange(Player player, boolean initial, BooleanSupplier reachable) {
        if (!reachable.getAsBoolean()) return;
        var pageRequest = BedrockInventoryBridge.watchPageRequest(player);
        economy.read(player, view -> {
            if (!pageRequest.getAsBoolean() || !reachable.getAsBoolean()) return;
            var menu = menus.exchange(economy.language(player), view, economy.definitions(player),
                    exchangeMode(player),
                    () -> {
                        player.setTag(EXCHANGE_MODE, exchangeMode(player).next());
                        GuiSound.TOGGLE.play(player);
                        exchange(player, false, reachable);
                    },
                    (opened, source, up, all) -> economy.local(player, view,
                            (current, id) -> GoldCurrency.exchange(current, source, up, all, id),
                            () -> {
                                message(player, "currency_exchanged");
                                GuiSound.SUCCESS.play(player);
                                if (BedrockInventoryBridge.page(player.getOpenInventory()) == opened) exchange(player, false, () -> true);
                            }, error -> {
                                message(player, "currency_exchange_denied");
                                GuiSound.DENY.play(player);
                                if (BedrockInventoryBridge.page(player.getOpenInventory()) == opened) exchange(player, false, () -> true);
                            }), () -> {
                        GuiSound.CLOSE.play(player);
                        player.closeInventory();
                    });
            if (BedrockInventoryBridge.open(player, menu) != null && initial) GuiSound.OPEN.play(player);
        }, error -> {
            if (!pageRequest.getAsBoolean() || !reachable.getAsBoolean()) return;
            message(player, "inventory_retry");
            if (initial) GuiSound.DENY.play(player);
        });
    }

    private void message(Player player, String key) {
        api.messages().sendSystem(player, economy.language(player), key);
    }
}
