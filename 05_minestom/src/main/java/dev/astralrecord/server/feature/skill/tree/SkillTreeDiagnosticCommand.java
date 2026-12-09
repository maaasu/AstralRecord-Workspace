package dev.astralrecord.server.feature.skill.tree;

import dev.astralrecord.server.feature.skill.tree.view.SkillTreeDisplays.Diagnostic;
import dev.astralrecord.server.shared.text.MessageCatalog;
import dev.astralrecord.server.feature.world.Worlds;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.ConsoleSender;
import net.minestom.server.command.builder.CommandExecutor;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.EntityType;
import static net.minestom.server.command.builder.arguments.ArgumentType.Word;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.entity.Player;
import dev.astralrecord.server.core.GameCommands;
import dev.astralrecord.server.shared.command.AdminCommandAccess;

/** ワールドの実体とプレイヤー別描画を区別して集計する。 */
public final class SkillTreeDiagnosticCommand {
    private SkillTreeDiagnosticCommand() {}

    public static void register(AdminCommandAccess admin, MessageCatalog messages, Worlds worlds, Function<Player, Diagnostic> diagnose) {
        var command = new Command("testskilltree");
        command.setCondition(admin.condition(true));
        var world = Word("world");
        world.setSuggestionCallback((sender, ctx, suggestion) -> {
            String prefix = GameCommands.suggestionPrefix(suggestion);
            worlds.names().stream().filter(name -> name.startsWith(prefix))
                    .forEach(name -> suggestion.addEntry(new SuggestionEntry(name)));
        });
        CommandExecutor inspect = (sender, ctx) -> {
            String hint = ctx.has(world) ? ctx.get(world) : null;
            boolean valid = GameCommands.hasTokenCount(ctx, hint == null ? 1 : 2);
            if (sender instanceof Player player) {
                admin.run(player, session -> {
                    if (valid) inspect(sender, session.language, hint, worlds, messages, diagnose);
                    else messages.sendSystem(player, session.language, "skilltree_test_usage");
                });
            } else if (sender instanceof ConsoleSender) {
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (valid) inspect(sender, "ja", hint, worlds, messages, diagnose);
                    else sender.sendMessage(messages.system("ja", "skilltree_test_usage"));
                });
            }
        };
        command.setDefaultExecutor(inspect);
        command.addSyntax(inspect, world);
        MinecraftServer.getCommandManager().register(command);
    }

    private static void inspect(CommandSender sender, String language, String hint, Worlds worlds,
                                MessageCatalog messages, Function<Player, Diagnostic> diagnose) {
        if (hint == null && sender instanceof Player player) {
            player.sendMessage(describe(messages, language, diagnose == null ? null : diagnose.apply(player)));
        }
        String name = hint == null ? "skill_tree" : hint;
        var instance = worlds.findInstance(name);
        if (instance == null) {
            sender.sendMessage(messages.system(language, "skilltree_test_unknown_world", Component.text(name)));
            return;
        }
        int items = 0, texts = 0, blocks = 0;
        var entities = instance.getEntities();
        for (var entity : entities) {
            var type = entity.getEntityType();
            if (type == EntityType.ITEM_DISPLAY) items++;
            else if (type == EntityType.TEXT_DISPLAY) texts++;
            else if (type == EntityType.BLOCK_DISPLAY) blocks++;
        }
        sender.sendMessage(messages.system(language, "skilltree_test_world",
                Component.text(worlds.worldName(name)), Component.text(entities.size()), Component.text(items + texts + blocks),
                Component.text(items), Component.text(texts), Component.text(blocks)));
        int nodes = 0, labels = 0, edges = 0, beams = 0;
        if (diagnose != null) for (var player : instance.getPlayers()) {
            var view = diagnose.apply(player);
            nodes += view.nodes();
            labels += view.labels();
            edges += view.javaDisplays();
            beams += view.beacons();
        }
        sender.sendMessage(messages.system(language, "skilltree_test_world_views", Component.text(nodes),
                Component.text(labels), Component.text(edges), Component.text(beams)));
    }

    public static Component describe(MessageCatalog messages, String language, Diagnostic value) {
        if (value == null) return messages.system(language, "skilltree_test_disabled");
        return switch (value.state()) {
            case OUTSIDE -> messages.system(language, "skilltree_test_outside");
            case WAITING -> messages.system(language, "skilltree_test_waiting");
            case READY -> value.bedrock()
                    ? messages.system(language, "skilltree_test_bedrock", Component.text(value.nodes()),
                            Component.text(value.labels()), Component.text(value.candidateEdges()), Component.text(value.beacons()))
                    : messages.system(language, "skilltree_test_java", Component.text(value.nodes()),
                            Component.text(value.labels()), Component.text(value.javaDisplays()),
                            Component.text(value.candidateEdges()), Component.text(value.beacons()));
        };
    }
}
