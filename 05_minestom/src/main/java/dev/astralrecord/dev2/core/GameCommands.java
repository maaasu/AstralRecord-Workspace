package dev.astralrecord.dev2.core;

import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;

import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.dev2.feature.quest.gui.QuestMenus;
import dev.astralrecord.dev2.feature.world.Worlds;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandContext;
import net.minestom.server.command.builder.suggestion.Suggestion;
import net.minestom.server.entity.Player;

/** プレイヤーコマンドの登録。状態の読み書きは各機能に委譲する。 */
final class GameCommands {
    private static final String MENU_USAGE = "/menu [status|players|mail|equipment|quest|setting|trash|guide|party|skill]";

    private GameCommands() {}

    static void menus(InventoryMenus inventories, QuestMenus questMenus, PlayerMenus navigation, TrashActions trash) {
        Command menu = new Command("menu");
        menu.setDefaultExecutor(
                (sender, ctx) -> {
                    if (!(sender instanceof Player player)) return;
                    if (hasTokenCount(ctx, 1)) {
                        inventories.openMain(player);
                    } else {
                        navigation.sendUsage(player, MENU_USAGE);
                    }
                });
        for (String section : List.of("status", "players", "mail", "equipment", "quest", "setting", "trash", "guide", "party", "skill")) {
            menu.addSyntax(
                    (sender, ctx) -> {
                        if (!(sender instanceof Player player)) return;
                        if (!hasTokenCount(ctx, 2)) {
                            navigation.sendUsage(player, MENU_USAGE);
                        } else if (section.equals("equipment")) {
                            inventories.openEquipment(player);
                        } else {
                            navigation.navigateMenu(player, section.equals("setting") ? "settings" : section);
                        }
                    },
                    Literal(section));
        }
        MinecraftServer.getCommandManager().register(menu);
        registerPlayerCommand("inventory", player -> {
            if (!trash.isOpen(player)) inventories.refreshInventory(player);
        });
        registerPlayerCommand("equipment", inventories::openEquipment);
        Command quest = new Command("quest");
        quest.setDefaultExecutor(
                (sender, ctx) -> {
                    if (sender instanceof Player p) questMenus.openList(p);
                });
        MinecraftServer.getCommandManager().register(quest);
        Command skill = new Command("skill");
        skill.setDefaultExecutor((sender, ctx) -> {
            if (sender instanceof Player player) navigation.navigateMenu(player, "skill");
        });
        skill.addSyntax((sender, ctx) -> {
            if (sender instanceof Player player) navigation.navigateMenu(player, "skill");
        }, Literal("gui"));
        MinecraftServer.getCommandManager().register(skill);
        Command settings = new Command("setting", "settings");
        settings.setDefaultExecutor(
                (sender, ctx) -> {
                    if (!(sender instanceof Player player)) return;
                    if (hasTokenCount(ctx, 1)) {
                        navigation.showLanguageMenu(player);
                    } else {
                        navigation.sendUsage(player, "/" + ctx.getCommandName() + " [gui|language <ja|en>]");
                    }
                });
        settings.addSyntax(
                (sender, ctx) -> {
                    if (!(sender instanceof Player player)) return;
                    if (hasTokenCount(ctx, 2)) navigation.showLanguageMenu(player);
                    else navigation.sendUsage(player, "/setting [gui|language <ja|en>]");
                },
                Literal("gui"));
        for (String language : List.of("ja", "en")) {
            settings.addSyntax(
                    (sender, ctx) -> {
                        if (!(sender instanceof Player player)) return;
                        if (hasTokenCount(ctx, 3)) navigation.changeLanguage(player, language);
                        else navigation.sendUsage(player, "/setting [gui|language <ja|en>]");
                    },
                    Literal("language"),
                    Literal(language));
        }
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
        for (String world : worlds.playerTravelWorlds()) {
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

    static void registerPlayerCommand(String name, Consumer<Player> action, String... aliases) {
        Command command = new Command(name, aliases);
        command.setDefaultExecutor(
                (sender, ctx) -> {
                    if (sender instanceof Player player) action.accept(player);
                });
        MinecraftServer.getCommandManager().register(command);
    }

    /** 固定長の構文で、構文解析が読み飛ばした余分な引数も検出する。 */
    static boolean hasTokenCount(CommandContext context, int count) {
        return context.getInput().strip().split("\\s+").length == count;
    }

    static String suggestionPrefix(Suggestion suggestion) {
        String input = suggestion.getInput();
        int start = input.lastIndexOf(' ') + 1;
        String prefix = input.substring(start).replace("\0", "");
        suggestion.setStart(start + 1);
        suggestion.setLength(prefix.length());
        return prefix.toLowerCase(Locale.ROOT);
    }
}
