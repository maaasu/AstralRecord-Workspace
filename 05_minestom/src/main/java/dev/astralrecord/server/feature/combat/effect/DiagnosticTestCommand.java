package dev.astralrecord.server.feature.combat.effect;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.inventory.persistence.NexusScriptureGrant.Origin;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.avatar.MannequinMeta;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.ResolvableProfile;
import java.time.Duration;
import dev.astralrecord.server.core.GameCommands;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.shared.command.AdminCommandAccess;

/** Paper の管理者用スキン表示・聖典付与テスト。 */
public final class DiagnosticTestCommand {
    private static final String TEST_SKIN_TEXTURE = "ewogICJ0aW1lc3RhbXAiIDogMTc4NTU4MTYyODk0NSwKICAicHJvZmlsZUlkIiA6ICJjOWZkZjFiMThhZGI0MGE3OTQwMzMyMTg3NThhZDJkMCIsCiAgInByb2ZpbGVOYW1lIiA6ICJfc3BhY2VfODAiLAogICJzaWduYXR1cmVSZXF1aXJlZCIgOiB0cnVlLAogICJ0ZXh0dXJlcyIgOiB7CiAgICAiU0tJTiIgOiB7CiAgICAgICJ1cmwiIDogImh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvZjc3YmYzYTlkM2I0N2YxY2JmMGEyZjE5NmQ4ZTgxNzMzZDlhNzVmZDdiYzNhZDdkYzNkNzVmMzhiYWU0YjdlYiIKICAgIH0KICB9Cn0=";
    private static final String TEST_SKIN_SIGNATURE = "Y5ny2c6z54Etng/c7IXLqxdnyJxpNE9Irj2o7rFMm8hbyJUYf4qlwNfW7MIlJq6fJ+MPoES2ftA+ahSrissBz0g1qvjsbeq/Q7sBYqrS2bWOtM54hGvs+SztB96IarEUfnrDDF8LzxR0ITK6fkN04LSngC+0Y1SXmIeoXXqCMupWDV51VFbXWNnzeg3RqswDFOMiQpDwOBSmgxGFUWBb8o9bK1nEqhhVXjF6c4UnE3aUKP1LhEtiikAHoitfZnueyhhmGgFkVsnqmGLFGYrY3VHxJ0T7wuPy7EDBezOLRWZVgmJNNfsOmYEEBe8kzbjTmXzBHrqevvhXzT9GJw7raLkBOSvTNbo4RtsioXJiqYNY18n15tEBUFGMHMqM1h3dzWIFAbZ0nrSx1o7+WvAQ5jp2jcwLYZSJo0VNKf5hBSKghjAi2XtnIv2h+cNk28xjDf1tW8sYAV0+ytbf/rxqhAw/c0gvZnql/nLENVwccDeazIjVx1PwkYjseJzejmEEwgQ9R3kbJpWhL98/jkuI7nN0QYHHZsIGplW93MuhXIYqCM5VZtz09E1pwhYSNYSKxhb15JYpQEtaYYpcJrdgr3mVr1FzPl26u4Si1pkMEA4KC6xK8pV9Sf5Rdp9gYFrNPeL6n+ggVCBtYVPCdhvCdPITJGRe93S3233tRfk6ZiE=";

    private DiagnosticTestCommand() {}

    public static void register(PlayerSessions sessions, InventoryActions inventory, AdminCommandAccess admins,
                         MessageCatalog messages) {
        var command = new Command("test");
        command.setCondition(admins.condition(false));
        command.setDefaultExecutor((sender, ctx) -> {
            if (sender instanceof Player player) admins.run(player, session -> {
                if (GameCommands.hasTokenCount(ctx, 1)) showSkin(player, session, sessions, messages);
                else messages.sendSystem(player, session.language, "test_command_usage");
            });
        });
        var action = ArgumentType.Word("action");
        var value = ArgumentType.Word("origin");
        command.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            admins.run(player, session -> {
                boolean a = "a".equalsIgnoreCase(ctx.get(value));
                if (!GameCommands.hasTokenCount(ctx, 3) || !"nexus".equalsIgnoreCase(ctx.get(action))
                        || !a && !"b".equalsIgnoreCase(ctx.get(value))) {
                    messages.sendSystem(player, session.language, "test_command_usage");
                    return;
                }
                if (sessions.gameplay(player) != session) {
                    messages.sendSystem(player, session.language, "P_5065");
                    return;
                }
                var account = session.character.accountId();
                long generation = session.characterGeneration;
                if (!sessions.submit(session, () -> {
                    if (!sessions.isCurrent(player, session) || session.characterGeneration != generation) return;
                    try {
                        inventory.saveScripture(player, session, account, UUID.randomUUID(),
                                a ? Origin.TEST_A : Origin.TEST_B, () -> {
                                    if (session.characterGeneration == generation)
                                        messages.sendSystem(player, session.language, "P_5056", Component.text(a ? "A" : "B"));
                                });
                    } catch (IOException unavailable) {
                        ServerExceptions.report("DiagnosticTestCommand#register", unavailable);
                        sessions.onTick(player, session, () -> {
                            if (session.characterGeneration == generation)
                                messages.sendSystem(player, session.language, session.inventory.questRewardPending()
                                        ? "test_grant_confirming" : "P_5057");
                        });
                    }
                })) messages.sendSystem(player, session.language, "request_pending");
            });
        }, action, value);
        MinecraftServer.getCommandManager().register(command);
    }

    private static void showSkin(Player player, PlayerSessions.Session session, PlayerSessions sessions,
                                 MessageCatalog messages) {
        var world = player.getInstance();
        var position = player.getPosition();
        var actor = new Entity(EntityType.MANNEQUIN);
        var meta = (MannequinMeta) actor.getEntityMeta();
        meta.setImmovable(true);
        meta.setDescription(null);
        meta.setProfile(new ResolvableProfile(new GameProfile(actor.getUuid(), "AstralTest",
                List.of(new GameProfile.Property("textures", TEST_SKIN_TEXTURE, TEST_SKIN_SIGNATURE)))));
        actor.setNoGravity(true);
        actor.setHasPhysics(false);
        actor.updateViewableRule(viewer -> viewer == player);
        long generation = session.characterGeneration;
        actor.setInstance(world, position.add(position.direction().mul(2)).add(0, 0.2, 0)).whenComplete((ok, failure) -> {
            if (failure != null) ServerExceptions.report("DiagnosticTestCommand#showSkin", failure);
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                if (!sessions.isCurrent(player, session) || player.getInstance() != world
                        || session.characterGeneration != generation) {
                    actor.remove();
                    return;
                }
                if (failure != null) {
                    actor.remove();
                    messages.sendSystem(player, session.language, "test_skin_failed");
                    return;
                }
                messages.sendSystem(player, session.language, "P_5051");
                actor.scheduleRemove(Duration.ofSeconds(10));
            });
        });
    }
}
