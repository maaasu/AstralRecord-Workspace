package dev.astralrecord.server.feature.account.user;

import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.StringArray;

import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.command.AdminCommandAccess;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.ConsoleSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandExecutor;
import net.minestom.server.entity.Player;

/** 旧コマンドの入力に Web の管理先を案内する。権限の書き換えや対象者の検索は行わない。 */
public final class UserManagementCommands {
    private UserManagementCommands() {}

    public static void register(AstralApi api, PlayerSessions sessions, UserAccess access, AdminCommandAccess admin) {
        String key = "dev".equalsIgnoreCase(api.serverId()) || "Dev2".equals(api.serverId())
                ? "user_permission_web_dev" : "user_permission_web";
        CommandExecutor guide = (sender, context) -> {
            if (sender instanceof ConsoleSender) sender.sendMessage(api.messages().system("ja", key));
            else if (sender instanceof Player player) admin.run(player, session ->
                    api.messages().sendSystem(player, session.language, key));
        };
        var user = new Command("user");
        user.setCondition(admin.condition(true));
        user.setDefaultExecutor(guide);
        user.addSyntax(guide, Literal("permission"));
        user.addSyntax(guide, Literal("permission"), StringArray("legacy"));
        var shortName = new Command("uperm");
        shortName.setCondition(admin.condition(true));
        shortName.setDefaultExecutor(guide);
        shortName.addSyntax(guide, StringArray("legacy"));
        MinecraftServer.getCommandManager().register(user, shortName);
    }
}
