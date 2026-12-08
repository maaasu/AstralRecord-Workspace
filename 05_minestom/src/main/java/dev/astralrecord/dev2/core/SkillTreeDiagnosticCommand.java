package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.feature.skilltree.view.SkillTreeDisplays.Diagnostic;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.entity.Player;

/** 自分への表示だけを診断し、他のキャラクターの進捗は読み出さない。 */
final class SkillTreeDiagnosticCommand {
    private SkillTreeDiagnosticCommand() {}

    static void register(AdminCommandAccess admin, MessageCatalog messages, Function<Player, Diagnostic> diagnose) {
        var command = new Command("testskilltree");
        command.setCondition(admin.condition(false));
        command.setDefaultExecutor((sender, context) -> {
            if (!(sender instanceof Player player)) return;
            admin.run(player, session -> {
                if (!GameCommands.hasTokenCount(context, 1)) {
                    messages.sendSystem(player, session.language, "skilltree_test_usage");
                } else {
                    var value = diagnose == null ? null : diagnose.apply(player);
                    player.sendMessage(describe(messages, session.language, value));
                }
            });
        });
        MinecraftServer.getCommandManager().register(command);
    }

    static Component describe(MessageCatalog messages, String language, Diagnostic value) {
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
