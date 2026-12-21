package dev.astralrecord.server.feature.inventory.item;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.GameCommands;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.feature.inventory.persistence.NexusScriptureGrant;
import dev.astralrecord.server.shared.command.AdminCommandAccess;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.util.Locale;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.Suggestion;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;

/** 管理者向けのネクサスの聖典付与コマンド（ダンジョン起源の補完と任意起源の指定に対応）。 */
public final class NexusScriptureCommand {
    private NexusScriptureCommand() {}

    public static void register(PlayerSessions sessions, InventoryActions inventory, AdminCommandAccess admins,
                                MessageCatalog messages) {
        var command = new Command("nexus");
        command.setCondition(admins.condition(false));
        command.setDefaultExecutor((sender, ctx) -> {
            if (sender instanceof Player player) {
                admins.run(player, session -> messages.sendSystem(player, session.language, "nexus_command_usage"));
            }
        });
        // 空白・制御文字以外の任意起源が Brigadier の word() で赤字になるため StringArray で受ける。
        var origin = ArgumentType.StringArray("origin");
        origin.setSuggestionCallback((sender, ctx, suggestion) -> {
            if (!(sender instanceof Player player) || !admins.maySuggest(player)) return;
            suggestOrigins(suggestion);
        });
        command.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            admins.run(player, session -> {
                if (!GameCommands.hasTokenCount(ctx, 2)) {
                    messages.sendSystem(player, session.language, "nexus_command_usage");
                    return;
                }
                String normalized = NexusScriptureGrant.normalizeOrigin(String.join(" ", ctx.get(origin)));
                if (normalized == null) {
                    messages.sendSystem(player, session.language, "nexus_command_invalid_origin",
                            Component.text(NexusScriptureGrant.MAX_ORIGIN_LENGTH));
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
                        inventory.saveScripture(player, session, account, UUID.randomUUID(), normalized, () -> {
                            if (session.characterGeneration == generation) {
                                String label = NexusScriptureGrant.originName(normalized);
                                String shown = label.equals(normalized) ? normalized : label + " (" + normalized + ")";
                                messages.sendSystem(player, session.language, "nexus_scripture_granted",
                                        Component.text(shown));
                            }
                        });
                    } catch (IOException unavailable) {
                        ServerExceptions.report("NexusScriptureCommand#register", unavailable);
                        sessions.onTick(player, session, () -> {
                            if (session.characterGeneration == generation) {
                                messages.sendSystem(player, session.language, session.inventory.questRewardPending()
                                        ? "nexus_grant_confirming" : "nexus_scripture_grant_failed");
                            }
                        });
                    }
                })) {
                    messages.sendSystem(player, session.language, "request_pending");
                }
            });
        }, origin);
        MinecraftServer.getCommandManager().register(command);
    }

    private static void suggestOrigins(Suggestion suggestion) {
        String input = suggestion.getInput();
        int space = input.indexOf(' ');
        if (space < 0) return;
        String tail = input.substring(space + 1);
        if (tail.endsWith("\0")) tail = tail.substring(0, tail.length() - 1);
        if (tail.stripLeading().contains(" ")) return;
        String prefix = tail.stripLeading().toLowerCase(Locale.ROOT);
        suggestion.setStart(space + 2);
        suggestion.setLength(tail.length());
        for (String candidate : NexusScriptureGrant.DUNGEON_ORIGINS) {
            if (prefix.isEmpty() || candidate.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                suggestion.addEntry(new SuggestionEntry(candidate));
            }
        }
    }
}
