package dev.astralrecord.server.infrastructure.perf;

import dev.astralrecord.server.shared.command.AdminCommandAccess;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.ConsoleSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandExecutor;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;

/** 管理者用 {@code /perf status | profile [秒数]}。既存の管理者権限で実行と補完を制御する。 */
public final class PerfCommands {
    static final List<String> ACTIONS = List.of("status", "profile");
    static final List<String> SECONDS_SUGGESTIONS = List.of("30", "60", "120", "300");
    static final int MIN_SECONDS = 10;
    static final int MAX_SECONDS = 300;
    static final int DEFAULT_SECONDS = 60;

    private PerfCommands() {}

    public static void register(PerfService perf, AdminCommandAccess access, MessageCatalog messages) {
        MinecraftServer.getCommandManager().register(build(perf, access, messages));
    }

    static Command build(PerfService perf, AdminCommandAccess access, MessageCatalog messages) {
        var command = new Command("perf");
        command.setCondition(access.condition(true));

        var actionArg = ArgumentType.Word("action");
        actionArg.setSuggestionCallback((sender, context, suggestion) -> {
            if (!canSuggest(sender, access)) return;
            String prefix = trailingTokenPrefix(suggestion.getInput());
            if (suggestion.getInput().endsWith("\0")) suggestion.setLength(0);
            for (String candidate : ACTIONS) {
                if (candidate.startsWith(prefix)) suggestion.addEntry(new SuggestionEntry(candidate));
            }
        });
        var secondsArg = ArgumentType.Word("seconds");
        secondsArg.setSuggestionCallback((sender, context, suggestion) -> {
            if (!canSuggest(sender, access)) return;
            String[] tokens = splitTokens(suggestion.getInput());
            if (tokens.length < 2 || !"profile".equalsIgnoreCase(tokens[1])) return;
            String prefix = trailingTokenPrefix(suggestion.getInput());
            if (suggestion.getInput().endsWith("\0")) suggestion.setLength(0);
            for (String candidate : SECONDS_SUGGESTIONS) {
                if (candidate.startsWith(prefix)) suggestion.addEntry(new SuggestionEntry(candidate));
            }
        });

        CommandExecutor execute = (sender, context) -> {
            String[] parts = context.getInput().strip().split("\\s+");
            String action = parts.length >= 2 ? parts[1].toLowerCase(Locale.ROOT) : "";
            String seconds = parts.length >= 3 ? parts[2] : "";
            boolean tooMany = parts.length > 3;
            if (sender instanceof Player player) {
                access.run(player, session -> handle(perf, new Caller(player, session.language, messages),
                        action, seconds, tooMany));
            } else if (sender instanceof ConsoleSender console) {
                MinecraftServer.getSchedulerManager().scheduleNextTick(
                        () -> handle(perf, new Caller(console, "ja", messages), action, seconds, tooMany));
            }
        };
        command.setDefaultExecutor(execute);
        command.addSyntax(execute, actionArg);
        command.addSyntax(execute, actionArg, secondsArg);
        return command;
    }

    private static void handle(PerfService perf, Caller caller, String action, String secondsRaw, boolean tooMany) {
        if (tooMany) {
            caller.send("perf_usage");
            return;
        }
        switch (action) {
            case "status" -> {
                if (!secondsRaw.isEmpty()) caller.send("perf_usage");
                else status(perf, caller);
            }
            case "profile" -> profile(perf, caller, secondsRaw);
            default -> caller.send("perf_usage");
        }
    }

    private static void status(PerfService perf, Caller caller) {
        var report = perf.lastMinute();
        if (report == null) {
            caller.send("perf_status_empty");
        } else {
            caller.send("perf_status_summary", text(report.windowSec()), number(report.tps()),
                    number(report.msptAvg()), number(report.msptP95()), number(report.msptMax()));
            for (var line : report.sections()) {
                caller.send("perf_status_section", Component.text(line.name()), Component.text(line.kind()),
                        number(line.totalMs()), text(line.calls()), number(line.avgMs()), number(line.maxMs()));
            }
        }
        String active = perf.activeProfileId();
        if (active != null) caller.send("perf_status_profile_active", Component.text(active));
    }

    private static void profile(PerfService perf, Caller caller, String secondsRaw) {
        int seconds = parseSeconds(secondsRaw);
        if (seconds < 0) {
            caller.send("perf_profile_range", text(MIN_SECONDS), text(MAX_SECONDS));
            return;
        }
        if (!perf.profilerAvailable()) {
            caller.send("perf_profile_unavailable");
            return;
        }
        String requestedBy = caller.sender() instanceof Player player ? player.getUsername() : "console";
        String profileId = perf.requestManualProfile(seconds, requestedBy, (id, outcome) ->
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (caller.sender() instanceof Player player && !player.isOnline()) return;
                    if (outcome.file() == null) {
                        caller.send("perf_profile_failed", Component.text(id));
                    } else {
                        caller.send("perf_profile_finished", Component.text(id), text(outcome.samples()),
                                Component.text(outcome.file()));
                    }
                }));
        if (profileId == null) {
            String active = perf.activeProfileId();
            caller.send("perf_profile_busy", Component.text(active == null ? "-" : active));
            return;
        }
        caller.send("perf_profile_started", text(seconds), Component.text(profileId));
    }

    /** 省略時は既定値、範囲外や数値以外は -1。 */
    static int parseSeconds(String raw) {
        if (raw == null || raw.isEmpty()) return DEFAULT_SECONDS;
        try {
            int value = Integer.parseInt(raw);
            return value >= MIN_SECONDS && value <= MAX_SECONDS ? value : -1;
        } catch (NumberFormatException invalid) {
            return -1;
        }
    }

    private static Component text(long value) {
        return Component.text(value);
    }

    private static Component number(double value) {
        return Component.text(String.format(Locale.ROOT, "%.2f", value));
    }

    private static boolean canSuggest(CommandSender sender, AdminCommandAccess access) {
        return sender instanceof ConsoleSender || (sender instanceof Player player && access.maySuggest(player));
    }

    private static String trailingTokenPrefix(String rawInput) {
        if (rawInput == null) return "";
        int lastSpace = rawInput.lastIndexOf(' ');
        String tail = lastSpace >= 0 ? rawInput.substring(lastSpace + 1) : rawInput;
        return tail.replace("\0", "").toLowerCase(Locale.ROOT);
    }

    private static String[] splitTokens(String rawInput) {
        if (rawInput == null || rawInput.isBlank()) return new String[0];
        return rawInput.replace("\0", "").stripLeading().split("\\s+");
    }

    private record Caller(CommandSender sender, String language, MessageCatalog messages) {
        void send(String key, Component... values) {
            if (sender instanceof Player player) messages.sendSystem(player, language, key, values);
            else sender.sendMessage(messages.component(language, key, values));
        }
    }
}
