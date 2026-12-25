package dev.astralrecord.server.core;

import dev.astralrecord.server.ServerExceptions;
import com.google.gson.JsonObject;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.server.feature.inventory.item.ItemAdminMenu;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.social.party.PartyFeature;
import dev.astralrecord.server.feature.player.DoubleJump;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.account.user.UserAccess;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.feature.world.buildticket.BuilderSessionState;
import dev.astralrecord.server.infrastructure.api.AccountManagementApi;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.DisplayedItems;
import dev.astralrecord.server.shared.gui.PlayerInventoryOverlay;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.entity.EntityAttackEvent;
import net.minestom.server.event.entity.EntityTeleportEvent;
import net.minestom.server.event.instance.RemoveEntityFromInstanceEvent;
import net.minestom.server.event.inventory.InventoryCloseEvent;
import net.minestom.server.event.inventory.InventoryOpenEvent;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.event.player.AsyncPlayerConfigurationEvent;
import net.minestom.server.event.player.PlayerChangeHeldSlotEvent;
import net.minestom.server.event.player.PlayerChatEvent;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerEntityInteractEvent;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.event.player.PlayerResourcePackStatusEvent;
import net.minestom.server.event.player.PlayerRespawnEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.event.player.PlayerUseItemOnBlockEvent;
import net.minestom.server.event.server.ServerListPingEvent;
import net.minestom.server.inventory.PlayerInventory;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.ping.Status;
import dev.astralrecord.server.feature.social.channelboost.ChannelBoostActions;
import dev.astralrecord.server.feature.combat.AttackActions;
import dev.astralrecord.server.feature.combat.CombatDisplay;
import dev.astralrecord.server.feature.economy.currency.CurrencyCommands;
import dev.astralrecord.server.feature.life.fishing.FishingPacketGate;
import dev.astralrecord.server.feature.quest.guide.GuideActions;
import dev.astralrecord.server.feature.economy.market.MarketCommands;
import dev.astralrecord.server.feature.life.pet.PetActions;
import dev.astralrecord.server.feature.player.FieldAfk;
import dev.astralrecord.server.feature.player.setting.PlayerSettingActions;
import dev.astralrecord.server.feature.quest.QuestActions;
import dev.astralrecord.server.feature.economy.sell.SellCommands;
import dev.astralrecord.server.feature.economy.shop.ShopCommands;
import dev.astralrecord.server.feature.skill.SkillActions;
import dev.astralrecord.server.feature.inventory.storage.StorageActions;
import dev.astralrecord.server.shared.command.AdminCommandAccess;

/** Minestomイベントを対応するゲーム機能に配線する。 */
public final class GameEvents {
    private static final PerfSection PERF_ATTACK_TICK = Perf.section("combat.attack");
    private static final PerfSection PERF_COMBAT_DISPLAY = Perf.section("hud.combat_display");

    private GameEvents() {}

    public static void inventory(PlayerSessions sessions, InventoryMenus inventories, StorageActions storage) {
        inventory(sessions, inventories, storage, ignored -> false, ignored -> {}, ignored -> false, ignored -> false);
    }

    public static void inventory(PlayerSessions sessions, InventoryMenus inventories, StorageActions storage,
                          Predicate<InventoryPreClickEvent> clickTrash,
                          Consumer<InventoryCloseEvent> closeTrash,
                          Predicate<InventoryPreClickEvent> clickOrb,
                          Predicate<InventoryPreClickEvent> clickEconomy) {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(InventoryCloseEvent.class, e -> PlayerInventoryOverlay.closed(e.getPlayer(), e.getInventory()));
        events.addListener(InventoryCloseEvent.class, BedrockInventoryBridge::inventoryClosed);
        events.addListener(InventoryCloseEvent.class, storage.menus::close);
        events.addListener(InventoryCloseEvent.class, closeTrash);
        events.addListener(
                PlayerUseItemEvent.class,
                event -> {
                    if (inventories.useMainMenuTool(
                            event.getPlayer(), event.getHand() == PlayerHand.OFF))
                        event.setCancelled(true);
                });
        events.addListener(
                InventoryPreClickEvent.class,
                event -> {
                    if (event.isCancelled()) return;
                    Player player = event.getPlayer();
                    boolean personal = event.getInventory() == player.getInventory();
                    if (personal && PlayerInventoryOverlay.replacesBag(player)) {
                        ActionMenu.click(event);
                        return;
                    }
                    Session session = personal ? sessions.get(player) : null;
                    boolean ready = session != null && session.character != null
                            && !session.joining && !session.reloading && !session.transferring;
                    var click = event.getClick();
                    boolean ordinary = click instanceof Click.Left || click instanceof Click.Right;
                    boolean bagScrollClick = ordinary || click instanceof Click.LeftShift
                            || click instanceof Click.RightShift || click instanceof Click.Double;
                    if (ready && bagScrollClick && inventories.scrollBag(player, event.getSlot())) {
                        event.setCancelled(true);
                        return;
                    }
                    if (personal && PlayerInventoryOverlay.projectsBag(player)) {
                        ActionMenu.click(event);
                        return;
                    }
                    if (clickEconomy.test(event) || clickTrash.test(event) || storage.menus.click(event)
                            || clickOrb.test(event)) return;
                    if (ItemAdminMenu.click(event)) return;
                    ActionMenu.click(event);
                    if (ready && ordinary) {
                        event.setCancelled(true);
                        inventories.clickNative(player, event.getSlot());
                    }
                });
        DisplayedItems.register(
                events,
                player -> {
                    Session session = sessions.get(player);
                    return session != null && session.character != null;
                });
    }

    public static void channelBoosts(ChannelBoostActions channel, InventoryMenus inventories) {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerUseItemEvent.class, event -> {
            if (!event.isCancelled() && channel.useHeld(event.getPlayer(), event.getHand()))
                event.setCancelled(true);
        });
        events.addListener(PlayerUseItemOnBlockEvent.class, event ->
                channel.useHeld(event.getPlayer(), event.getHand()));
        events.addListener(InventoryPreClickEvent.class, event -> {
            Player player = event.getPlayer();
            if (!event.isCancelled() && player.getOpenInventory() == null
                    && event.getInventory() instanceof PlayerInventory && event.getClick() instanceof Click.Right
                    && channel.use(player, inventories.storageSource(player, event.getSlot())))
                event.setCancelled(true);
        });
    }

    public static void parties(PartyFeature party) {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerChatEvent.class, party::chat);
        events.addListener(InventoryOpenEvent.class, event -> party.clearPendingChatInput(event.getPlayer()));
        events.addListener(PlayerDisconnectEvent.class, event -> party.disconnect(event.getPlayer()));
    }

    public static void guides(GuideActions guide) {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerTickEvent.class, event -> {
            Player player = event.getPlayer();
            if (player.getAliveTicks() % 5 == 0) guide.observeEquipment(player);
        });
        events.addListener(PlayerDisconnectEvent.class, event -> guide.finish(event.getPlayer()));
        events.addListener(RemoveEntityFromInstanceEvent.class, event -> {
            if (event.getEntity() instanceof Player player) guide.clearHighlight(player);
        });
    }

    public static void pets(PetActions pets, Worlds worlds) {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerEntityInteractEvent.class, event -> {
            if (event.getHand() == PlayerHand.MAIN)
                pets.visit(worlds, event.getPlayer(), event.getTarget());
        });
        events.addListener(PlayerDisconnectEvent.class, event -> pets.feature.remove(event.getPlayer()));
    }

    public static void skillForget(Worlds worlds, MasterData masters, SkillActions skills, InventoryActions inventories) {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerEntityInteractEvent.class, event -> {
            if (event.getHand() == PlayerHand.MAIN)
                visitSkillForget(worlds, masters, skills, inventories, event.getPlayer(), event.getTarget(), "rightClick");
        });
        events.addListener(EntityAttackEvent.class, event -> {
            if (event.getEntity() instanceof Player player)
                visitSkillForget(worlds, masters, skills, inventories, player, event.getTarget(), "leftClick");
        });
    }

    public static void visitSkillForget(Worlds worlds, MasterData masters, SkillActions skills, InventoryActions inventories,
                                        Player player, Entity target, String click) {
        var npc = worlds.npc(target);
        if (npc == null || !npc.has("template") || !economyNpcInRange(player, target)) return;
        if (!masters.snapshot().skillForgetForNpc(npc.get("template").getAsString(), click)) return;
        skills.openForgetFromNpc(player, inventories,
                () -> economyNpcInRange(player, target) && worlds.npc(target) == npc);
    }

    public static void economy(Worlds worlds, MasterData masters, CurrencyCommands currency,
                        SellCommands sell, ShopCommands shops, MarketCommands market) {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerEntityInteractEvent.class, event -> {
            if (event.getHand() == PlayerHand.MAIN)
                visitEconomy(worlds, masters, currency, sell, shops, market,
                        event.getPlayer(), event.getTarget(), "rightClick");
        });
        events.addListener(EntityAttackEvent.class, event -> {
            if (event.getEntity() instanceof Player player)
                visitEconomy(worlds, masters, currency, sell, shops, market, player, event.getTarget(), "leftClick");
        });
    }

    public static void visitEconomy(Worlds worlds, MasterData masters, CurrencyCommands currency,
                             SellCommands sell, ShopCommands shops, MarketCommands market,
                             Player player, Entity target, String click) {
        var npc = worlds.npc(target);
        if (npc == null || !npc.has("template") || !economyNpcInRange(player, target)) return;
        var action = masters.snapshot().economyForNpc(npc.get("template").getAsString(), click);
        if (action == null) return;
        java.util.function.BooleanSupplier reachable = () -> economyNpcInRange(player, target)
                && worlds.npc(target) == npc;
        switch (action.type()) {
            case SELL -> sell.openFromNpc(player, reachable);
            case SHOP -> shops.openFromNpc(player, action.shopId(), reachable);
            case MARKET -> market.openFromNpc(player);
        }
    }

    public static boolean economyNpcInRange(Player player, Entity target) {
        return player.isOnline() && target.isActive() && !target.isRemoved()
                && player.getInstance() != null && player.getInstance() == target.getInstance()
                && player.getDistanceSquared(target) <= 36.0;
    }

    public static void storage(StorageActions storage, Function<Entity, JsonObject> npcLookup) {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerEntityInteractEvent.class, event -> {
            if (event.getHand() == PlayerHand.MAIN && isStorageNpc(npcLookup.apply(event.getTarget())))
                storage.visitNpc(event.getPlayer(), event.getTarget());
        });
        events.addListener(EntityAttackEvent.class, event -> {
            if (event.getEntity() instanceof Player player)
                hintStorage(storage, npcLookup, player, event.getTarget());
        });
    }

    public static void hintStorage(StorageActions storage, Function<Entity, JsonObject> npcLookup, Player player, Entity target) {
        if (isStorageNpc(npcLookup.apply(target))) storage.hintNpc(player, target);
    }

    private static boolean isStorageNpc(JsonObject npc) {
        var template = npc == null ? null : npc.get("template");
        return template != null && template.isJsonPrimitive() && "storage".equals(template.getAsString());
    }

    public static void quests(QuestActions quests, Worlds worlds) {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(
                PlayerEntityInteractEvent.class,
                event -> {
                    if (event.getHand() == PlayerHand.MAIN)
                        quests.visitBoard(
                                worlds, event.getPlayer(), event.getTarget(), "rightClick");
                });
        events.addListener(
                EntityAttackEvent.class,
                event -> {
                    if (event.getEntity() instanceof Player p)
                        quests.visitBoard(worlds, p, event.getTarget(), "leftClick");
                });
    }

    public static void combat(AttackActions attacks) {
        combat(attacks, null);
    }

    public static void combat(AttackActions attacks, FishingPacketGate fishing) {
        combatListeners(attacks, () -> fishing, fishing != null);
    }

    public static void combatDynamic(AttackActions attacks, java.util.function.Supplier<FishingPacketGate> fishing) {
        combatListeners(attacks, fishing, true);
    }

    private static void combatListeners(AttackActions attacks, java.util.function.Supplier<FishingPacketGate> fishing,
                                        boolean manageFishing) {
        var events = MinecraftServer.getGlobalEventHandler();
        if (manageFishing) {
            events.addListener(PlayerPacketEvent.class, event -> {
                var gate = fishing.get();
                if (gate == null || !gate.intercept(event)) attacks.packet(event);
            });
            events.addListener(PlayerDisconnectEvent.class, event -> resetFishing(fishing.get(), event.getPlayer()));
            events.addListener(PlayerDeathEvent.class, event -> resetFishing(fishing.get(), event.getPlayer()));
            events.addListener(RemoveEntityFromInstanceEvent.class, event -> {
                if (event.getEntity() instanceof Player player) resetFishing(fishing.get(), player);
            });
        } else events.addListener(PlayerPacketEvent.class, attacks::packet);
        events.addListener(EntityAttackEvent.class, event -> {
            if (event.getEntity() instanceof Player player) attacks.attackEntity(player, event.getTarget());
        });
        events.addListener(PlayerTickEvent.class, event -> PERF_ATTACK_TICK.run(() -> attacks.tick(event.getPlayer())));
        events.addListener(PlayerDeathEvent.class, event -> attacks.reset(event.getPlayer()));
        events.addListener(RemoveEntityFromInstanceEvent.class, event -> {
            if (event.getEntity() instanceof Player player) attacks.leaveInstance(player);
        });
    }

    private static void resetFishing(FishingPacketGate gate, Player player) {
        if (gate != null) gate.reset(player);
    }

    public static void combatDisplay(CombatDisplay display) {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerTickEvent.class, event -> PERF_COMBAT_DISPLAY.run(() -> display.tick(event.getPlayer())));
        events.addListener(PlayerDeathEvent.class, event -> display.reset(event.getPlayer()));
        events.addListener(PlayerDisconnectEvent.class, event -> display.reset(event.getPlayer()));
        events.addListener(RemoveEntityFromInstanceEvent.class, event -> {
            if (event.getEntity() instanceof Player player) display.leaveInstance(player);
        });
    }

    public static void fieldCombat(FieldAfk afk) {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerSpawnEvent.class, event -> afk.spawn(event.getPlayer(), event.isFirstSpawn()));
        events.addListener(PlayerDisconnectEvent.class, event -> afk.disconnect(event.getPlayer()));
        events.addListener(PlayerMoveEvent.class, event -> {
            if (!event.isCancelled()) afk.move(event.getPlayer(), event.getNewPosition(), false);
        });
        events.addListener(EntityTeleportEvent.class, event -> {
            if (event.getEntity() instanceof Player player) afk.move(player, event.getNewPosition(), true);
        });
        CombatMob.registerThreatCleanup(events);
    }

    public static void doubleJump(PlayerSessions sessions, SkillActions skills) {
        var jump = new DoubleJump(player -> sessions.gameplay(player) != null,
                player -> skills.isCasting(player) || SkillConditions.movementBlocked(player));
        jump.register(MinecraftServer.getGlobalEventHandler());
    }

    public static void worlds(Worlds worlds, UserAccess access, AccountManagementApi accounts,
                       PlayerSessions sessions, AstralApi api) {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(
                ServerListPingEvent.class,
                event ->
                        event.setStatus(
                                Status.builder()
                                        .description(
                                                Component.text(api.characterRuntimeReady()
                                                        ? "AstralRecord dev | Minestom 26.3"
                                                        : "AstralRecord dev | 参加受付準備中"))
                                        .playerInfo(
                                                new Status.PlayerInfo(
                                                        MinecraftServer.getConnectionManager()
                                                                .getOnlinePlayers()
                                                                .size(),
                                                        6,
                                                        List.of()))
                                        .build()));
        events.addListener(
                AsyncPlayerConfigurationEvent.class,
                event -> {
                    Player player = event.getPlayer();
                    if (event.isFirstConfig() && !api.connection().checkAdmission(
                            () -> admit(player, access, accounts, sessions, api))) return;
                    event.setSpawningInstance(worlds.instance(Worlds.FIRST_WORLD));
                    player.setRespawnPoint(worlds.spawn(Worlds.FIRST_WORLD));
                    player.setGameMode(GameMode.ADVENTURE);
                });
    }

    private static boolean admit(Player player, UserAccess access, AccountManagementApi accounts,
                                 PlayerSessions sessions, AstralApi api) {
        if (!api.characterRuntimeReady()) {
            player.kick(admissionFailure(api, access));
            System.err.println("[参加拒否] 共有APIの保存セッションが有効でないため " + player.getUsername() + " の参加を断りました。");
            return false;
        }
        var remote = player.getPlayerConnection().getRemoteAddress();
        var ip = remote instanceof InetSocketAddress peer ? peer.getAddress() : null;
        try {
            Component rejection = access.admit(player.getUuid(), player.getUsername(), ip);
            if (rejection != null) {
                player.kick(rejection);
                return false;
            }
            sessions.awaitPriorDeparture(player.getUuid());
            if (!player.isOnline()) return false;
            accounts.ensureSelected(player.getUuid(), player.getUsername());
            return player.isOnline();
        } catch (IOException | CompletionException unavailable) {
            ServerExceptions.report("GameEvents#admit(" + player.getUsername() + ")", unavailable);
            System.err.println("参加に必要な登録情報を確認できませんでした。");
            player.kick(admissionFailure(api, access));
            return false;
        }
    }

    private static Component admissionFailure(AstralApi api, UserAccess access) {
        return api.connection().unavailable() ? api.messages().component("ja", "api_connection_failed")
                : access.unavailable();
    }

    public static void connections(
            PlayerSessions sessions,
            PlayerProfiles profiles,
            LobbyTransfers transfers,
            ServerResourcePack packs,
            AdminCommandAccess admin,
            UserAccess access,
            Worlds worlds) {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(
                PlayerMoveEvent.class,
                event -> {
                    Session session = sessions.get(event.getPlayer());
                    if (session != null && (session.joining || session.reloading || session.transferring))
                        event.setCancelled(true);
                });
        events.addListener(
                PlayerSpawnEvent.class,
                event -> {
                    Player player = event.getPlayer();
                    if (!event.isFirstSpawn()) {
                        Session current = sessions.get(player);
                        if (current != null) current.diagnosticWorldChanges++;
                        // ワールド移動の RespawnPacket でクライアントの暗視効果が消えるため再同期する。
                        PlayerSettingActions.syncNightVision(player);
                        return;
                    }
                    Session session = sessions.begin(player);
                    if (session == null) {
                        profiles.kickDuringShutdown(player);
                        return;
                    }
                    profiles.begin(player, session);
                    packs.offer(player, session);
                    profiles.load(player, session, true);
                    admin.syncClient(player, session);
                });
        events.addListener(
                PlayerRespawnEvent.class,
                // リスポーン時も RespawnPacket でクライアント側の効果が消えるため再同期する。
                event -> PlayerSettingActions.syncNightVision(event.getPlayer()));
        events.addListener(
                PlayerDisconnectEvent.class,
                event -> {
                    BuilderSessionState.captureOnDisconnect(event.getPlayer(), worlds, admin);
                    access.forget(event.getPlayer().getUuid());
                    transfers.endSession(event.getPlayer());
                });
        heldSlots(sessions);
        transfers.watchSelectedSlot();
    }

    public static void heldSlots(PlayerSessions sessions) {
        MinecraftServer.getGlobalEventHandler()
                .addListener(
                        PlayerChangeHeldSlotEvent.class,
                        event -> {
                            Player player = event.getPlayer();
                            Session session = sessions.get(player);
                            if (session == null || session.joining || session.transferring) return;
                            if (session.reloading) {
                                event.setCancelled(true);
                                return;
                            }
                            var character = session.character;
                            if (character == null) return;

                            // 持ち替えの可否と行き先はイベント通知後に確定する。
                            sessions.onTick(
                                    player,
                                    session,
                                    () -> {
                                        var current = session.character;
                                        if (event.isCancelled()
                                                || event.getOldSlot() == event.getNewSlot()
                                                || player.getHeldSlot() != event.getNewSlot()
                                                || session.joining
                                                || session.reloading
                                                || session.transferring
                                                || current == null
                                                || !current.accountId().equals(character.accountId())) return;
                                        current.health().apply(player, false);
                                    });
                        });
    }

    public static void resourcePacks(
            PlayerSessions sessions,
            InventoryMenus inventories,
            ServerResourcePack packs,
            AstralApi api) {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(
                AsyncPlayerConfigurationEvent.class,
                event -> {
                    if (event.isFirstConfig()) packs.configure(event.getPlayer(), api);
                });
        events.addListener(PlayerDisconnectEvent.class, event -> packs.disconnected(event.getPlayer()));
        events.addListener(
                PlayerResourcePackStatusEvent.class,
                event -> packs.handle(event, sessions, inventories, api));
    }
}
