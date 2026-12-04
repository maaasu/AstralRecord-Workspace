package dev.astralrecord.dev2.core;

import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;

import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.dev2.feature.quest.gui.QuestMenus;
import dev.astralrecord.dev2.feature.world.Worlds;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.entity.Player;

/** プレイヤーコマンドの登録。状態の読み書きは各機能に委譲する。 */
final class GameCommands {
    private GameCommands() {}

    static void menus(InventoryMenus inventories, QuestMenus questMenus, PlayerMenus navigation) {
        Command menu = new Command("menu");
        menu.setDefaultExecutor(
                (sender, ctx) -> {
                    if (sender instanceof Player player) inventories.openMain(player);
                });
        menu.addSyntax(
                (sender, ctx) -> {
                    if (sender instanceof Player player) navigation.navigateMenu(player, "mail");
                },
                Literal("mail"));
        MinecraftServer.getCommandManager().register(menu);
        registerPlayerCommand("inventory", inventories::refreshInventory);
        registerPlayerCommand("equipment", inventories::openEquipment);
        Command quest = new Command("quest");
        quest.setDefaultExecutor(
                (sender, ctx) -> {
                    if (sender instanceof Player p) questMenus.openList(p);
                });
        MinecraftServer.getCommandManager().register(quest);
        Command settings = new Command("setting", "settings");
        settings.setDefaultExecutor(
                (sender, ctx) -> {
                    if (sender instanceof Player p) navigation.showLanguageMenu(p);
                });
        settings.addSyntax(
                (sender, ctx) -> {
                    if (sender instanceof Player p) navigation.showLanguageMenu(p);
                },
                Literal("gui"));
        MinecraftServer.getCommandManager().register(settings);
    }

    static void astral(
            PlayerSessions sessions,
            PlayerMenus navigation,
            PlayerProfiles profiles,
            Worlds worlds,
            AstralApi api,
            Function<String, String> npcStatus) {
        Command astral = new Command("astral");
        astral.addSyntax(
                (sender, ctx) -> {
                    if (!(sender instanceof Player p)) return;
                    Session session = sessions.get(p);
                    if (session == null) return;
                    CharacterState character = session.character;
                    if (character == null) profiles.load(p, session, false);
                    else
                        character
                                .describe(api.messages(), session.language)
                                .forEach(line -> p.sendMessage(Component.text(line)));
                },
                Literal("character"));
        astral.setDefaultExecutor(
                (sender, ctx) -> {
                    if (sender instanceof Player p) profiles.load(p, sessions.get(p), false);
                    else sender.sendMessage(Component.text(api.message("ja", "player_only")));
                });
        for (String language : List.of("ja", "en")) {
            astral.addSyntax(
                    (sender, ctx) -> {
                        if (sender instanceof Player p) navigation.changeLanguage(p, language);
                        else sender.sendMessage(Component.text(api.message("ja", "player_only")));
                    },
                    Literal("language"),
                    Literal(language));
        }
        astral.addSyntax(
                (sender, ctx) -> {
                    if (sender instanceof Player p) navigation.showLanguageMenu(p);
                },
                Literal("language"));
        for (String world : Worlds.WORLD_NAMES) {
            astral.addSyntax(
                    (sender, ctx) -> {
                        if (!(sender instanceof Player p)) {
                            sender.sendMessage(Component.text(api.message("ja", "player_only")));
                            return;
                        }
                        Session session = sessions.get(p);
                        if (session == null) return;
                        worlds.travel(p, world)
                                .exceptionally(
                                        error -> {
                                            MinecraftServer.getSchedulerManager()
                                                    .scheduleNextTick(
                                                            () -> {
                                                                if (p.isOnline())
                                                                    p.sendMessage(
                                                                            Component.text(
                                                                                    api.message(
                                                                                            session.language,
                                                                                            "world_unavailable")));
                                                            });
                                            return null;
                                        });
                    },
                    Literal("world"),
                    Literal(world));
        }
        astral.addSyntax(
                (sender, ctx) -> {
                    Session session = sender instanceof Player p ? sessions.get(p) : null;
                    sender.sendMessage(
                            Component.text(
                                    npcStatus.apply(session == null ? "ja" : session.language)));
                },
                Literal("npcs"));
        MinecraftServer.getCommandManager().register(astral);
    }

    static void registerPlayerCommand(String name, Consumer<Player> action) {
        Command command = new Command(name);
        command.setDefaultExecutor(
                (sender, ctx) -> {
                    if (sender instanceof Player player) action.accept(player);
                });
        MinecraftServer.getCommandManager().register(command);
    }
}
