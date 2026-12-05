package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.feature.currency.CurrencyMenus;
import dev.astralrecord.dev2.feature.currency.GoldCurrency;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import net.minestom.server.entity.Player;

final class CurrencyCommands {
    private final EconomySettlement economy;
    private final CurrencyMenus menus;
    private final AstralApi api;

    CurrencyCommands(AstralApi api, EconomySettlement economy) {
        this.api = api;
        this.economy = economy;
        menus = new CurrencyMenus(api.messages());
    }

    void register() {
        GameCommands.registerPlayerCommand("currency", this::open, "c", "gold");
    }

    void open(Player player) {
        list(player, 0);
    }

    private void list(Player player, int page) {
        var previous = BedrockInventoryBridge.page(player.getOpenInventory());
        economy.read(player, view -> {
            if (BedrockInventoryBridge.page(player.getOpenInventory()) != previous) return;
            var menu = menus.list(economy.language(player), view, economy.definitions(player), page,
                    target -> list(player, target), () -> exchange(player), player::closeInventory);
            BedrockInventoryBridge.open(player, menu);
        }, error -> message(player, "inventory_retry"));
    }

    void exchange(Player player) {
        var previous = BedrockInventoryBridge.page(player.getOpenInventory());
        economy.read(player, view -> {
            if (BedrockInventoryBridge.page(player.getOpenInventory()) != previous) return;
            var menu = menus.exchange(economy.language(player), view, economy.definitions(player),
                    (opened, source, up, all) -> economy.local(player, view,
                            (current, id) -> GoldCurrency.exchange(current, source, up, all, id),
                            () -> {
                                message(player, "currency_exchanged");
                                if (BedrockInventoryBridge.page(player.getOpenInventory()) == opened) exchange(player);
                            }, error -> {
                                message(player, "currency_exchange_denied");
                                if (BedrockInventoryBridge.page(player.getOpenInventory()) == opened) exchange(player);
                            }), player::closeInventory);
            BedrockInventoryBridge.open(player, menu);
        }, error -> message(player, "inventory_retry"));
    }

    private void message(Player player, String key) {
        api.messages().sendSystem(player, economy.language(player), key);
    }
}
