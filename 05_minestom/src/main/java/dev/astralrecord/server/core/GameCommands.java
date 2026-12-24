package dev.astralrecord.server.core;

import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenus;
import dev.astralrecord.server.feature.quest.gui.QuestMenus;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandContext;
import net.minestom.server.command.builder.suggestion.Suggestion;
import net.minestom.server.entity.Player;
import dev.astralrecord.server.feature.inventory.TrashActions;

/** プレイヤーコマンドの登録。状態の読み書きは各機能に委譲する。 */
public final class GameCommands {
    private static final String MENU_USAGE = "/menu [status|players|mail|equipment|quest|setting|trash|guide|party|skill]";

    private GameCommands() {}

    public static void menus(InventoryMenus inventories, QuestMenus questMenus, PlayerMenus navigation, TrashActions trash) {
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
        registerSettings(navigation);
    }

    public static void registerSettings(PlayerMenus navigation) {
        var actions = navigation.settings;
        String usage = "/setting [gui|<key> <value>|language <ja|en>]";
        Command settings = new Command("setting", "settings");
        settings.setDefaultExecutor(
                (sender, ctx) -> {
                    if (!(sender instanceof Player player)) { navigation.playerOnly(sender); return; }
                    if (hasTokenCount(ctx, 1)) {
                        actions.list(player);
                    } else {
                        actions.send(player, "P_5064", Component.text(usage));
                    }
                });
        settings.addSyntax(
                (sender, ctx) -> {
                    if (!(sender instanceof Player player)) { navigation.playerOnly(sender); return; }
                    if (hasTokenCount(ctx, 2)) navigation.showSettings(player, false);
                    else actions.send(player, "P_5064", Component.text(usage));
                },
                Literal("gui"));
        for (String language : List.of("ja", "en")) {
            settings.addSyntax(
                    (sender, ctx) -> {
                        if (!(sender instanceof Player player)) { navigation.playerOnly(sender); return; }
                        if (hasTokenCount(ctx, 3)) navigation.changeLanguage(player, language);
                        else actions.send(player, "P_5064", Component.text(usage));
                    },
                    Literal("language"),
                    Literal(language));
        }
        var key = net.minestom.server.command.builder.arguments.ArgumentType.Word("key");
        var value = net.minestom.server.command.builder.arguments.ArgumentType.Word("value");
        key.setSuggestionCallback((sender, ctx, suggestion) -> {
            if (!(sender instanceof Player player)) return;
            var prefix = suggestionPrefix(suggestion);
            for (var setting : PlayerSettingKey.values())
                if (setting != PlayerSettingKey.PERFORMANCE_INFO_DISPLAY && actions.canSuggest(player, setting)) suggest(suggestion, setting.name(), prefix);
        });
        value.setSuggestionCallback((sender, ctx, suggestion) -> {
            if (!(sender instanceof Player player)) return;
            String[] words = suggestion.getInput().stripLeading().split("\\s+", 3);
            var setting = words.length >= 2 ? PlayerSettingKey.find(words[1]) : null;
            var prefix = suggestionPrefix(suggestion);
            if (actions.canSuggest(player, setting))
                setting.choices().forEach(choice -> suggest(suggestion, choice, prefix));
        });
        net.minestom.server.command.builder.CommandExecutor change = (sender, ctx) -> {
            if (!(sender instanceof Player player)) { navigation.playerOnly(sender); return; }
            actions.change(player, ctx.get(key), ctx.get(value));
        };
        settings.addSyntax(change, key, value);
        settings.addSyntax(change, key, value, net.minestom.server.command.builder.arguments.ArgumentType.StringArray("extra"));
        MinecraftServer.getCommandManager().register(settings);
    }

    private static void suggest(Suggestion suggestion, String value, String prefix) {
        String option = value.toLowerCase(Locale.ROOT);
        if (option.startsWith(prefix)) suggestion.addEntry(new SuggestionEntry(option));
    }

    public static void astral(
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
                                .forEach(line -> api.messages().sendSystemBody(p, session.language,
                                        dev.astralrecord.server.shared.text.MessageCatalog.legacy(line)));
                },
                Literal("character"));
        astral.setDefaultExecutor(
                (sender, ctx) -> {
                    if (sender instanceof Player p) profiles.load(p, sessions.get(p), false);
                    else api.messages().sendSystem(sender, "ja", "player_only");
                });
        for (String language : List.of("ja", "en")) {
            astral.addSyntax(
                    (sender, ctx) -> {
                        if (sender instanceof Player p) navigation.changeLanguage(p, language);
                        else api.messages().sendSystem(sender, "ja", "player_only");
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
                            api.messages().sendSystem(sender, "ja", "player_only");
                            return;
                        }
                        Session session = sessions.gameplay(p);
                        if (session == null) return;
                        var account = session.character.accountId();
                        long generation = session.characterGeneration;
                        BooleanSupplier permitted = () -> sessions.gameplay(p) == session
                                && session.characterGeneration == generation && session.character != null
                                && account.equals(session.character.accountId()) && !p.isDead();
                        if (!permitted.getAsBoolean()) return;
                        var travel = p.getInstance() == worlds.instance(world)
                                ? worlds.moveWithinWorldGuarded(p, world, worlds.spawn(world), permitted)
                                : worlds.travelFromSpawn(p, world, permitted);
                        travel.whenComplete((unused, error) -> {
                            if (error != null) {
                                ServerExceptions.reportAsync("GameCommands#astralWorld", error);
                                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                                    if (permitted.getAsBoolean())
                                        api.messages().sendSystem(p, session.language, "world_unavailable");
                                });
                            }
                        });
                    },
                    Literal("world"),
                    Literal(world));
        }
        astral.addSyntax(
                (sender, ctx) -> {
                    Session session = sender instanceof Player p ? sessions.get(p) : null;
                    String language = session == null ? "ja" : session.language;
                    api.messages().sendSystemBody(sender, language,
                            dev.astralrecord.server.shared.text.MessageCatalog.legacy(npcStatus.apply(language)));
                },
                Literal("npcs"));
        MinecraftServer.getCommandManager().register(astral);
    }

    public static void registerPlayerCommand(String name, Consumer<Player> action, String... aliases) {
        Command command = new Command(name, aliases);
        command.setDefaultExecutor(
                (sender, ctx) -> {
                    if (sender instanceof Player player) action.accept(player);
                });
        MinecraftServer.getCommandManager().register(command);
    }

    /** 固定長の構文で、構文解析が読み飛ばした余分な引数も検出する。 */
    public static boolean hasTokenCount(CommandContext context, int count) {
        return context.getInput().strip().split("\\s+").length == count;
    }

    public static String suggestionPrefix(Suggestion suggestion) {
        String input = suggestion.getInput();
        int start = input.lastIndexOf(' ') + 1;
        String prefix = input.substring(start).replace("\0", "");
        suggestion.setStart(start + 1);
        suggestion.setLength(prefix.length());
        return prefix.toLowerCase(Locale.ROOT);
    }
}
