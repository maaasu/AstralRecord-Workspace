package dev.astralrecord.server.feature.player.status;

import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.shared.item.ItemTooltip;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandContext;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.shared.command.AdminCommandAccess;

/** 管理者が検証時に使う一時バフ。キャラクターデータには保存しない。 */
public final class StatusBuffCommands {
    private static final double MAX_VALUE = 1000;
    private static final int MAX_SECONDS = 300;
    private static final List<String> STATUSES = ItemTooltip.statusLabels().keySet().stream().sorted().toList();
    private static final String USAGE = "/statusbuff <statusId> <value> <seconds> [player]";
    private final PlayerSessions sessions;
    private final MessageCatalog messages;
    private final AdminCommandAccess admins;

    private record Target(Player player, PlayerSessions.Session session, UUID account, long generation, Instance world) {}
    private record Buff(String status, double value, int seconds) {}

    private StatusBuffCommands(PlayerSessions sessions, MessageCatalog messages, AdminCommandAccess admins) {
        this.sessions = sessions;
        this.messages = messages;
        this.admins = admins;
    }

    public static void register(PlayerSessions sessions, MessageCatalog messages, AdminCommandAccess admins) {
        var handler = new StatusBuffCommands(sessions, messages, admins);
        MinecraftServer.getCommandManager().register(handler.command());
    }

    private Command command() {
        var command = new Command("statusbuff");
        command.setCondition(admins.condition(false));
        var status = Word("status");
        status.setSuggestionCallback((sender, ctx, suggestion) -> {
            if (!(sender instanceof Player player) || !admins.maySuggest(player)) return;
            String input = suggestion.getInput();
            String partial = input.substring(input.lastIndexOf(' ') + 1).replace("\0", "");
            suggestion.setLength(partial.length());
            String prefix = normalize(partial);
            for (String id : STATUSES)
                if (id.startsWith(prefix)) suggestion.addEntry(new SuggestionEntry(id));
        });
        var value = Word("value");
        var seconds = Word("seconds");
        var player = Word("player");
        command.setDefaultExecutor((sender, ctx) -> {
            if (sender instanceof Player admin) execute(admin, ctx);
        });
        command.addSyntax((sender, ctx) -> {
            if (sender instanceof Player admin) execute(admin, ctx);
        }, status, value, seconds);
        command.addSyntax((sender, ctx) -> {
            if (sender instanceof Player admin) execute(admin, ctx);
        }, status, value, seconds, player);
        return command;
    }

    private void execute(Player admin, CommandContext ctx) {
        String[] input = ctx.getInput().strip().split("\\s+");
        String targetName = input.length == 5 ? input[4] : admin.getUsername();
        Target before = input.length == 4 ? capture(admin) : input.length == 5 ? find(targetName) : null;
        admins.run(admin, "command_effect_denied", "command_effect_permission_unavailable", ignored -> {
            if (input.length < 4 || input.length > 5) {
                send(admin, "status_buff_usage", USAGE);
                return;
            }
            String status = normalize(input[1]);
            if (!STATUSES.contains(status)) {
                send(admin, "status_buff_unsupported", input[1]);
                return;
            }
            Buff buff = parse(status, input[2], input[3]);
            if (buff == null) {
                send(admin, "status_buff_invalid");
                return;
            }
            if (!apply(before, buff)) {
                send(admin, "status_buff_target_unavailable", targetName);
                return;
            }
            send(admin, "status_buff_applied", targetName, buff.status(), buff.value(), buff.seconds());
            if (before.player() != admin)
                send(before.player(), "status_buff_received", buff.status(), buff.value(), buff.seconds());
        });
    }

    private Target find(String name) {
        var matches = new ArrayList<Target>();
        sessions.forEach((player, session) -> {
            if (player.getUsername().equalsIgnoreCase(name)) {
                Target target = capture(player);
                if (target != null) matches.add(target);
            }
        });
        return matches.size() == 1 ? matches.getFirst() : null;
    }

    private Target capture(Player player) {
        var session = sessions.gameplay(player);
        var character = session == null ? null : session.character;
        var world = player.getInstance();
        return character == null || world == null || player.isDead() ? null
                : new Target(player, session, character.accountId(), session.characterGeneration, world);
    }

    private boolean apply(Target previous, Buff buff) {
        if (previous == null) return false;
        synchronized (previous.session()) {
            Target current = capture(previous.player());
            if (!previous.equals(current)) return false;
            // 同じ項目を再指定しても重複加算せず、検証バフだけを上書きする。
            return SkillBuffs.apply(previous.player(), "admin/statusbuff/" + buff.status().toLowerCase(Locale.ROOT),
                    buff.seconds() * 20L,
                    List.of(new SkillBuffs.Modifier(buff.status(), SkillBuffs.Operation.FLAT, buff.value())), false);
        }
    }

    private static Buff parse(String status, String value, String duration) {
        try {
            double amount = Double.parseDouble(value);
            int seconds = Integer.parseInt(duration);
            return Double.isFinite(amount) && amount > 0 && amount <= MAX_VALUE && seconds > 0 && seconds <= MAX_SECONDS
                    ? new Buff(status, amount, seconds) : null;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private static String normalize(String status) {
        return status.replace('-', '_').toUpperCase(Locale.ROOT);
    }

    private void send(Player player, String key, Object... arguments) {
        var components = new Component[arguments.length];
        for (int i = 0; i < arguments.length; i++) components[i] = Component.text(String.valueOf(arguments[i]));
        messages.sendSystem(player, sessions.language(player), key, components);
    }
}
