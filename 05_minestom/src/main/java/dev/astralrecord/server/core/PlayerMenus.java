package dev.astralrecord.server.core;

import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.economy.currency.GoldCurrency;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.server.feature.inventory.gui.ItemProtectionMenus;
import dev.astralrecord.server.feature.quest.record.AdventureRecordMenus;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.social.party.PartyFeature;
import dev.astralrecord.server.feature.life.pet.PetFeature;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.quest.gui.QuestMenus;
import dev.astralrecord.server.feature.player.status.gui.PlayerInfoMenus;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.DialogMenus;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import dev.astralrecord.server.feature.quest.guide.GuideActions;
import dev.astralrecord.server.feature.economy.mail.MailActions;
import dev.astralrecord.server.feature.player.setting.PlayerSettingActions;
import dev.astralrecord.server.feature.player.setting.PlayerSettingMenu;

public final class PlayerMenus {
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final QuestMenus questMenus;
    private final MailActions mail;
    private PlayerInfoMenus playerInfo;
    private MasterData masters;
    private Worlds worlds;
    private Consumer<Player> skills = player -> {};
    private Consumer<Player> returnToBase;
    private Consumer<Player> trashMenu;
    private BiConsumer<Player, Runnable> currencyMenu;
    private BiConsumer<Player, String> orbMenu;
    private InventoryMenus inventories;
    private PartyFeature party;
    private GuideActions guide;
    private PetFeature pets;
    public PlayerSettingActions settings;
    public DialogMainMenus dialogMenus;
    public ItemProtectionMenus itemProtection;
    public AdventureRecordMenus adventureRecord;

    public PlayerMenus(AstralApi api, PlayerSessions sessions, QuestMenus questMenus, MailActions mail) {
        this.api = api;
        this.sessions = sessions;
        this.questMenus = questMenus;
        this.mail = mail;
    }

    public void itemMenus(Consumer<Player> trash, BiConsumer<Player, String> orbs, BiConsumer<Player, Runnable> currency) {
        trashMenu = trash;
        orbMenu = orbs;
        currencyMenu = currency;
    }

    public void skillMenu(Consumer<Player> skills) { this.skills = skills; }

    public void returnToBase(Consumer<Player> returnToBase) { this.returnToBase = returnToBase; }

    public void playerInfo(MasterData masters, Worlds worlds, Function<Player, CombatDefense> defense) {
        this.masters = masters;
        this.worlds = worlds;
        playerInfo = new PlayerInfoMenus(api.messages(), defense);
    }

    public void gameMenus(InventoryMenus inventories, PartyFeature party, GuideActions guide, PetFeature pets) {
        this.inventories = inventories;
        this.party = party;
        this.guide = guide;
        this.pets = pets;
    }

    public ItemStack equippedPet(Player player) {
        return pets == null ? null : pets.equippedItem(player);
    }

    public void mainOpened(Player player) {
        GuiSound.OPEN.play(player);
        if (guide != null) guide.record(player, "MAIN_MENU_OPENED", null);
    }

    public void navigateMenu(Player player, String target) {
        Session session = sessions.get(player);
        if (session == null || session.transferring) return;
        if (inventories != null && !"main".equals(target) && inventories.returnToCurrent(player) != null)
            GuiSound.SELECT.play(player);
        switch (target) {
            case "status" -> showPlayerInfo(player, player, Material.PLAYER_HEAD, () -> inventories.openMain(player));
            case "status_equipment" -> showPlayerInfo(player, player, Material.NETHERITE_CHESTPLATE,
                    () -> inventories.openEquipment(player));
            case "players" -> showPlayers(player, 0);
            case "main" -> inventories.openMain(player);
            case "equipment" -> inventories.openEquipment(player);
            case "guide" -> guide.open(player);
            case "party" -> party.open(player, () -> inventories.openMain(player));
            case "pet" -> pets.openPet(player);
            case "pet_unequip" -> pets.unequipFromSlot(player);
            case "skill_bind" -> {
                var manager = MinecraftServer.getCommandManager();
                if (manager.getCommand("skill") != null) {
                    manager.execute(player, "skill");
                } else api.messages().sendSystem(player, session.language, "guide_action_unavailable");
            }
            case "settings" -> showSettings(player, false, true);
            case "quest" -> {
                Runnable back = returnToPrevious(player, session);
                questMenus.openList(player, back == null ? () -> inventories.openMain(player) : back);
            }
            case "mail" -> mail.open(player, () -> inventories.openMain(player));
            case "skill" -> skills.accept(player);
            case "trash" -> trashMenu.accept(player);
            case "currency" -> currencyMenu.accept(player, () -> inventories.openMain(player));
            case "item_protection" -> {
                if (itemProtection != null) itemProtection.open(player, () -> inventories.openMain(player));
                else api.messages().sendSystem(player, session.language, "not_implemented");
            }
            case "adventure" -> {
                if (adventureRecord != null) adventureRecord.open(player, () -> inventories.openMain(player));
                else api.messages().sendSystem(player, session.language, "not_implemented");
            }
            case "warp" -> {
                if (returnToBase != null) returnToBase.accept(player);
                else api.messages().sendSystem(player, session.language, "not_implemented");
            }
            case "orb_list" -> orbMenu.accept(player, null);
            default -> {
                if (target.startsWith("orb:")) {
                    orbMenu.accept(player, target.substring("orb:".length()));
                } else if (target.startsWith("pet_equip:")) {
                    pets.equipFromBag(player, UUID.fromString(target.substring("pet_equip:".length())));
                } else throw new IllegalArgumentException("不明なメニュー遷移: " + target);
            }
        }
    }

    public void showPlayerInfo(Player viewer, Player target, Material backIcon, Runnable back) {
        Session session = sessions.get(viewer);
        if (session == null || session.transferring || session.reloading) return;
        if (session.joining || session.character == null) {
            api.messages().sendSystem(viewer, session.language, "inventory_loading");
            return;
        }
        if (target != viewer) {
            var entry = onlinePlayer(target);
            if (entry != null) playerInfo.openPublic(viewer, entry, session.language, backIcon, back);
            return;
        }
        var character = session.character;
        var view = session.inventory.view();
        Long gold = view != null && view.accountId().equals(character.accountId()) ? GoldCurrency.balance(view) : null;
        String world = worlds.worldId(viewer.getInstance());
        var definitions = session.inventoryDefinitions == null ? masters.snapshot() : session.inventoryDefinitions;
        playerInfo.open(viewer, character, definitions, session.language, gold,
                worlds.displayName(world), backIcon, back,
                () -> inventories.openEquipment(viewer));
    }

    private void showPlayers(Player viewer, int page) {
        Session session = sessions.get(viewer);
        if (session == null || session.joining || session.reloading || session.transferring || session.character == null)
            return;
        var connections = MinecraftServer.getConnectionManager();
        playerInfo.openList(viewer,
                () -> connections.getOnlinePlayers().stream().map(this::onlinePlayer).filter(Objects::nonNull).toList(),
                session.language, page, () -> inventories.openMain(viewer), (target, current) -> {
                    var player = connections.getOnlinePlayerByUuid(target);
                    if (onlinePlayer(player) == null) showPlayers(viewer, current);
                    else showPlayerInfo(viewer, player, Material.NAME_TAG, () -> showPlayers(viewer, current));
                });
    }

    private PlayerInfoMenus.OnlinePlayer onlinePlayer(Player player) {
        if (player == null || !player.isOnline()) return null;
        Session session = sessions.get(player);
        if (session == null || session.joining || session.reloading || session.transferring || session.character == null)
            return null;
        return new PlayerInfoMenus.OnlinePlayer(player, session.character);
    }

    public void playerOnly(net.minestom.server.command.CommandSender sender) {
        sender.sendMessage(api.messages().system("ja", "P_5060"));
    }

    /** 利用可能なコマンド構文を実行者の表示言語で案内する。 */
    public void sendUsage(Player player, String usage) {
        Session session = sessions.get(player);
        if (session == null || session.transferring) return;
        api.messages().sendSystemColored(player, session.language, "command_usage", "usage", usage);
    }

    public void showLanguageMenu(Player player) {
        Session session = sessions.get(player);
        if (session == null || session.transferring) return;
        Runnable back = returnToPrevious(player, session);
        ActionMenu menu =
                new ActionMenu(
                        InventoryType.CHEST_1_ROW,
                        Component.text(api.message(session.language, "language_title")));
        var panel = InventoryMenusPaperArt.icon("panel", ActionMenu.control(
                ItemStack.of(Material.GRAY_STAINED_GLASS_PANE).withCustomName(Component.space())));
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);
        var messages = api.messages();
        String language = session.language;
        for (String option : List.of("ja", "en")) {
            boolean unavailable = option.equals("en") && !api.englishAvailable();
            boolean selected = !unavailable && option.equals(language);
            var lore = new ArrayList<Component>();
            lore.add(messages.component(language, unavailable ? "option_unavailable"
                    : selected ? "option_current" : "option_select").decoration(TextDecoration.ITALIC, false));
            if ("en".equals(option)) {
                if (!unavailable) {
                    lore.add(messages.component(language, "language_en_notice_1").decoration(TextDecoration.ITALIC, false));
                }
                lore.add(messages.component(language, "language_en_notice_2").decoration(TextDecoration.ITALIC, false));
            }
            ItemStack item =
                    ItemStack.of(unavailable ? Material.BARRIER : selected ? Material.WRITABLE_BOOK : Material.BOOK)
                            .withCustomName(
                                    Component.text(
                                            api.message(language, unavailable ? "option_en_unavailable" : "option_" + option)))
                            .withLore(lore);
            menu.button(
                    option.equals("ja") ? 2 : 6,
                    item,
                    () -> changeLanguage(player, option, () -> {}, player::closeInventory));
        }
        ItemStack exit = back == null
                ? InventoryMenusPaperArt.icon("close", ItemStack.of(Material.BARRIER)
                        .withCustomName(messages.component(language, "gui_close").color(NamedTextColor.RED))
                        .withLore(messages.component(language, "gui_close_help")))
                : InventoryMenusPaperArt.navigation("back", ItemStack.of(Material.PLAYER_HEAD)
                        .withCustomName(messages.component(language, "language_back"))
                        .withLore(messages.component(language, "gui_back_help")));
        menu.button(4, exit, back == null ? () -> {
            GuiSound.CLOSE.play(player);
            player.closeInventory();
        } : () -> {
            GuiSound.SELECT.play(player);
            back.run();
        });
        if (BedrockInventoryBridge.open(player, menu) != null) GuiSound.OPEN.play(player);
    }

    private Runnable returnToPrevious(Player player, Session session) {
        if (!(BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu previous)) return null;
        Runnable redraw = inventories == null ? null : inventories.returnToCurrent(player);
        // 倉庫などの訪問単位で終了する画面は、元のボタンを再利用せず閉じる。
        if (redraw == null && BedrockInventoryBridge.ownsReplaceLifecycle(previous)) return null;
        long generation = session.characterGeneration;
        var account = session.character == null ? null : session.character.accountId();
        return () -> {
            if (!sessions.isCurrent(player, session) || session.transferring) return;
            var currentAccount = session.character == null ? null : session.character.accountId();
            if (session.reloading || session.characterGeneration != generation || !Objects.equals(account, currentAccount)) {
                player.closeInventory();
                return;
            }
            if (redraw == null) BedrockInventoryBridge.open(player, previous);
            else redraw.run();
        };
    }

    public void showSettings(Player player, boolean hud) {
        showSettings(player, hud, player.getOpenInventory() != null || DialogMenus.isOpen(player));
    }

    public void showSettings(Player player, boolean hud, boolean backToMenu) {
        var session = sessions.get(player);
        if (session == null || session.transferring) return;
        if (!PlayerSettingMenu.isOpen(player) && dialogMenus != null && dialogMenus.openSettings(player, hud, backToMenu)) return;
        var previous = BedrockInventoryBridge.page(player.getOpenInventory());
        if (PlayerSettingMenu.isOpen(player)) {
            openSettingsPage(player, session, hud, PlayerSettingMenu.returnAction(player));
            return;
        }
        Runnable back = null;
        if (backToMenu) {
            Runnable redraw = inventories == null ? null : inventories.returnToCurrent(player);
            if (redraw != null) back = redraw;
            else if (previous instanceof ActionMenu menu && !BedrockInventoryBridge.ownsReplaceLifecycle(menu))
                back = () -> BedrockInventoryBridge.open(player, menu);
            else if (inventories != null) back = () -> inventories.openMain(player);
        }
        if (back == null) {
            openSettingsPage(player, session, hud, null);
            return;
        }
        var returnTo = back;
        var account = session.character == null ? null : session.character.accountId();
        openSettingsPage(player, session, hud, () -> {
            var current = session.character == null ? null : session.character.accountId();
            if (sessions.isCurrent(player, session) && !session.joining && !session.reloading
                    && !session.transferring && Objects.equals(account, current)) returnTo.run();
            else player.closeInventory();
        });
    }

    public void openSettingsPage(Player player, Session session, boolean hud, Runnable returnAction) {
        if (!sessions.isCurrent(player, session) || session.transferring) return;
        new PlayerSettingMenu(player, session, settings, this, hud, returnAction).open();
    }

    public void changeLanguage(Player player, String language) {
        changeLanguage(player, language, () -> {}, null);
    }

    public void changeLanguage(Player player, String language, Runnable changed) {
        changeLanguage(player, language, changed, null);
    }

    private void changeLanguage(Player player, String language, Runnable changed, Runnable after) {
        Session session = sessions.get(player);
        if (session == null) return;
        var window = player.getOpenInventory();
        var from = BedrockInventoryBridge.page(window);
        synchronized (session) {
            if (session.transferring || !sessions.isCurrent(player, session)) return;
            if ("en".equals(language) && !api.englishAvailable()) {
                GuiSound.DENY.play(player);
                api.messages().sendSystem(player, session.language, "language_en_unavailable");
                return;
            }
            GuiSound.TOGGLE.play(player);
            Runnable failed = () -> sessions.onTick(player, session, () ->
                    api.messages().sendSystem(player, session.language, "setting_failed"));
            session.language = language;
            if (session.settings == null) {
                session.pendingLanguage = language;
            } else {
                session.settings.edit(Map.of(PlayerSettingKey.LANGUAGE, language));
                session.pendingLanguage = null;
                sessions.scheduleSettingsSave(session, api, () -> {
                    if (session.character != null) failed.run();
                });
            }
        }
        changed.run();
        api.messages().sendSystem(player, language, "language_" + language);
        var current = player.getOpenInventory();
        if (after != null && current == window && BedrockInventoryBridge.page(current) == from) after.run();
    }
}
