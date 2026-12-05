package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.dev2.feature.party.PartyFeature;
import dev.astralrecord.dev2.feature.pet.PetFeature;
import dev.astralrecord.dev2.feature.quest.gui.QuestMenus;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

final class PlayerMenus {
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final QuestMenus questMenus;
    private final MailActions mail;
    private Consumer<Player> skills = player -> {};
    private Consumer<Player> trashMenu;
    private Consumer<Player> currencyMenu;
    private BiConsumer<Player, String> orbMenu;
    private InventoryMenus inventories;
    private PartyFeature party;
    private GuideActions guide;
    private PetFeature pets;

    PlayerMenus(AstralApi api, PlayerSessions sessions, QuestMenus questMenus, MailActions mail) {
        this.api = api;
        this.sessions = sessions;
        this.questMenus = questMenus;
        this.mail = mail;
    }

    void itemMenus(Consumer<Player> trash, BiConsumer<Player, String> orbs, Consumer<Player> currency) {
        trashMenu = trash;
        orbMenu = orbs;
        currencyMenu = currency;
    }

    void skillMenu(Consumer<Player> skills) { this.skills = skills; }

    void gameMenus(InventoryMenus inventories, PartyFeature party, GuideActions guide, PetFeature pets) {
        this.inventories = inventories;
        this.party = party;
        this.guide = guide;
        this.pets = pets;
    }

    ItemStack equippedPet(Player player) {
        return pets == null ? null : pets.equippedItem(player);
    }

    void mainOpened(Player player) {
        if (guide != null) guide.record(player, "MAIN_MENU_OPENED", null);
    }

    void navigateMenu(Player player, String target) {
        Session session = sessions.get(player);
        if (session == null || session.transferring) return;
        switch (target) {
            case "status" -> {
                var character = session.character;
                if (session.joining || character == null) {
                    player.sendMessage(Component.text(api.message(session.language, "inventory_loading")));
                    return;
                }
                player.closeInventory();
                character.describe(api.messages(), session.language)
                        .forEach(line -> player.sendMessage(Component.text(line)));
            }
            case "main" -> inventories.openMain(player);
            case "equipment" -> inventories.openEquipment(player);
            case "guide" -> guide.open(player);
            case "party" -> party.openBoard(player, () -> inventories.openMain(player));
            case "pet" -> pets.openPet(player);
            case "pet_unequip" -> pets.unequipFromSlot(player);
            case "skill_bind" -> {
                var manager = MinecraftServer.getCommandManager();
                if (manager.getCommand("skill") != null) {
                    manager.execute(player, "skill");
                } else api.messages().sendSystem(player, session.language, "guide_action_unavailable");
            }
            case "settings" -> showLanguageMenu(player);
            case "quest" -> questMenus.openList(player);
            case "mail" -> mail.open(player);
            case "skill" -> skills.accept(player);
            case "trash" -> trashMenu.accept(player);
            case "currency" -> currencyMenu.accept(player);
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

    /** 利用可能なコマンド構文を実行者の表示言語で案内する。 */
    void sendUsage(Player player, String usage) {
        Session session = sessions.get(player);
        if (session == null || session.transferring) return;
        player.sendMessage(Component.text(
                api.messages().format(session.language, "command_usage", "usage", usage)));
    }

    void showLanguageMenu(Player player) {
        Session session = sessions.get(player);
        if (session == null || session.transferring) return;
        ActionMenu menu =
                new ActionMenu(
                        InventoryType.CHEST_1_ROW,
                        Component.text(api.message(session.language, "language_title")));
        for (String option : List.of("ja", "en")) {
            boolean selected = option.equals(session.language);
            ItemStack item =
                    ItemStack.of(selected ? Material.WRITABLE_BOOK : Material.BOOK)
                            .withCustomName(
                                    Component.text(
                                            api.message(session.language, "option_" + option)))
                            .withLore(
                                    Component.text(
                                            api.message(
                                                    session.language,
                                                    selected
                                                            ? "option_current"
                                                            : "option_select")));
            menu.button(
                    option.equals("ja") ? 2 : 6,
                    item,
                    () -> {
                        player.closeInventory();
                        changeLanguage(player, option);
                    });
        }
        BedrockInventoryBridge.openWindow(player, menu);
    }

    void changeLanguage(Player player, String language) {
        Session session = sessions.get(player);
        if (session == null || session.transferring) return;
        if (!sessions.submit(
                session,
                () -> {
                    if (!sessions.isCurrent(player, session)) return;
                    try {
                        var result = api.language(player.getUuid(), language);
                        sessions.onTick(
                                player,
                                session,
                                () -> {
                                    session.language = result.get("language").getAsString();
                                    result.getAsJsonArray("lines")
                                            .forEach(
                                                    line ->
                                                            player.sendMessage(
                                                                    Component.text(
                                                                            line.getAsString())));
                                });
                    } catch (Exception error) {
                        sessions.onTick(
                                player,
                                session,
                                () ->
                                        player.sendMessage(
                                                Component.text(
                                                        api.message(
                                                                session.language,
                                                                "setting_failed"))));
                        System.err.println("言語設定の保存に失敗しました。");
                    }
                }))
            player.sendMessage(Component.text(api.message(session.language, "request_pending")));
    }
}
