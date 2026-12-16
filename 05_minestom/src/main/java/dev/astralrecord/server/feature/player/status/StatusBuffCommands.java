package dev.astralrecord.server.feature.player.status;

import static net.minestom.server.command.builder.arguments.ArgumentType.StringArray;

import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.shared.command.AdminCommandAccess;
import dev.astralrecord.server.shared.item.ItemTooltip;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandContext;
import net.minestom.server.command.builder.suggestion.Suggestion;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

/** 管理者が検証時に使う一時バフ。キャラクターデータには保存しない。 */
public final class StatusBuffCommands {
    private static final List<String> VALUE_SUGGESTIONS = List.of("10", "50", "100", "500");
    private static final List<String> SECOND_SUGGESTIONS = List.of("10", "30", "60", "300");
    private static final Map<String, String> STATUS_LABELS = ItemTooltip.statusLabels();
    private static final Map<String, String> STATUS_IDS_BY_LABEL = STATUS_LABELS.entrySet().stream()
            .filter(entry -> !entry.getValue().isBlank())
            .collect(Collectors.toUnmodifiableMap(
                    entry -> entry.getValue().toUpperCase(Locale.ROOT),
                    Map.Entry::getKey,
                    (first, second) -> first));
    private static final List<String> STATUS_SUGGESTIONS = STATUS_LABELS.entrySet().stream()
            .flatMap(entry -> entry.getValue().isBlank()
                    ? Stream.of(entry.getKey())
                    : Stream.of(entry.getKey(), entry.getValue()))
            .sorted()
            .distinct()
            .toList();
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
        // Word 引数は ASCII のみ許可するため、日本語ステータス名でもクライアント側で構文エラーにならない StringArray を使う。
        var arguments = StringArray("arguments");
        arguments.setSuggestionCallback((sender, ctx, suggestion) -> {
            if (!(sender instanceof Player player) || !admins.maySuggest(player)) return;
            suggest(suggestion);
        });
        command.setDefaultExecutor((sender, ctx) -> {
            if (sender instanceof Player admin) execute(admin, ctx);
        });
        command.addSyntax((sender, ctx) -> {
            if (sender instanceof Player admin) execute(admin, ctx);
        }, arguments);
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
            String status = resolveStatus(input[1]);
            if (status == null) {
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
        double amount = parsePositiveDouble(value);
        int seconds = parsePositiveInt(duration);
        return Double.isFinite(amount) && seconds > 0 ? new Buff(status, amount, seconds) : null;
    }

    private static double parsePositiveDouble(String value) {
        try {
            double amount = Double.parseDouble(value);
            return Double.isFinite(amount) && amount > 0 ? amount : Double.NaN;
        } catch (NumberFormatException invalid) {
            return Double.NaN;
        }
    }

    private static int parsePositiveInt(String duration) {
        try {
            int seconds = Integer.parseInt(duration);
            return seconds > 0 ? seconds : 0;
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }

    private void suggest(Suggestion suggestion) {
        String raw = suggestion.getInput();
        if (raw.endsWith("\0")) raw = raw.substring(0, raw.length() - 1);
        int firstSpace = raw.indexOf(' ');
        if (firstSpace < 0) return;
        int tokenStart = raw.lastIndexOf(' ') + 1;
        String token = raw.substring(tokenStart);
        String before = raw.substring(firstSpace + 1, tokenStart).strip();
        String[] completed = before.isEmpty() ? new String[0] : before.split("\\s+");
        List<String> candidates = suggestForIndex(completed, token);
        if (candidates.isEmpty()) return;
        suggestion.setStart(tokenStart + 1);
        suggestion.setLength(token.length());
        for (String candidate : candidates) suggestion.addEntry(new SuggestionEntry(candidate));
    }

    private List<String> suggestForIndex(String[] completed, String token) {
        return switch (completed.length) {
            case 0 -> suggestStatuses(token);
            case 1 -> resolveStatus(completed[0]) == null ? List.of() : filterPrefix(VALUE_SUGGESTIONS, token);
            case 2 -> {
                String status = resolveStatus(completed[0]);
                yield status == null || !Double.isFinite(parsePositiveDouble(completed[1]))
                        ? List.of() : filterPrefix(SECOND_SUGGESTIONS, token);
            }
            case 3 -> {
                String status = resolveStatus(completed[0]);
                yield status == null || parse(status, completed[1], completed[2]) == null
                        ? List.of() : suggestOnlinePlayers(token);
            }
            default -> List.of();
        };
    }

    private static List<String> filterPrefix(List<String> candidates, String prefix) {
        if (prefix == null || prefix.isEmpty()) return candidates;
        return candidates.stream().filter(candidate -> candidate.startsWith(prefix)).toList();
    }

    private List<String> suggestOnlinePlayers(String prefix) {
        String lower = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        var matches = new ArrayList<String>();
        sessions.forEach((player, session) -> {
            if (capture(player) == null) return;
            String name = player.getUsername();
            if (name.toLowerCase(Locale.ROOT).startsWith(lower)) matches.add(name);
        });
        matches.sort(String.CASE_INSENSITIVE_ORDER);
        return matches;
    }

    static List<String> suggestStatuses(String partial) {
        String source = partial == null ? "" : partial.strip();
        String normalized = normalize(source);
        String upper = source.toUpperCase(Locale.ROOT);
        var matches = new ArrayList<String>();
        for (String candidate : STATUS_SUGGESTIONS) {
            String prefix = STATUS_LABELS.containsKey(candidate) ? normalized : upper;
            if (candidate.toUpperCase(Locale.ROOT).startsWith(prefix)) matches.add(candidate);
        }
        return matches;
    }

    static String resolveStatus(String token) {
        if (token == null || token.isBlank()) return null;
        String trimmed = token.strip();
        String normalized = normalize(trimmed);
        if (STATUS_LABELS.containsKey(normalized)) return normalized;
        return STATUS_IDS_BY_LABEL.get(trimmed.toUpperCase(Locale.ROOT));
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
