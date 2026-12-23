package dev.astralrecord.server.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.challenge.ChallengeActions;
import dev.astralrecord.server.feature.mob.CombatMobs;
import dev.astralrecord.server.infrastructure.api.ApiConnectionStatus;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.infrastructure.scripting.DynamicContentRuntime;
import dev.astralrecord.server.infrastructure.scripting.ScriptRegistry;
import dev.astralrecord.server.shared.command.AdminCommandAccess;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.resource.ResourcePackStatus;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.ConsoleSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandExecutor;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;

/**
 * 開発環境向けの高高速一括リロードコマンド（/content reload [all|skill|master|pack]・/content status）。
 * TypeScript・関連 YAML マスター（スキル／モブ／ボス／バフ）・Java 版差分オーバーレイパックを一括同期し、
 * オンラインの Java 版プレイヤーへリソースパックを強制配信する。
 */
public final class ContentReloadCommands implements AutoCloseable {
    public enum Scope {
        ALL("all", true, true, true),
        SKILL("skill", true, true, false),
        MASTER("master", false, true, false),
        PACK("pack", false, false, true);

        private final String token;
        private final boolean scripts;
        private final boolean masters;
        private final boolean pack;

        Scope(String token, boolean scripts, boolean masters, boolean pack) {
            this.token = token;
            this.scripts = scripts;
            this.masters = masters;
            this.pack = pack;
        }

        public String token() { return token; }
        public boolean includesScripts() { return scripts; }
        public boolean includesMasters() { return masters; }
        public boolean includesPack() { return pack; }

        public static Optional<Scope> parse(String raw) {
            if (raw == null || raw.isBlank()) return Optional.of(ALL);
            String normalized = raw.strip().toLowerCase(Locale.ROOT);
            for (Scope scope : values()) {
                if (scope.token.equals(normalized)) return Optional.of(scope);
            }
            return Optional.empty();
        }
    }

    static final List<String> ACTIONS = List.of("reload", "status");
    static final List<String> SCOPES = List.of("all", "skill", "master", "pack");
    private static final List<String> COMBAT_SEED_SOURCES = List.of(
            "skill", "mob", "mob_spawner", "dungeon", "buff");
    private static final long SYNC_TIMEOUT_SECONDS = 25L;

    @FunctionalInterface
    public interface SyncRunner {
        SyncOutcome run(Scope scope, Path serverRoot) throws IOException, InterruptedException;
    }

    public record SyncOutcome(boolean executed, long elapsedMs, String detail) {
        public static final SyncOutcome SKIPPED = new SyncOutcome(false, 0L, "local sync script not found");
    }

    private final Path serverRoot;
    private final AstralApi api;
    private final MasterData masters;
    private final CombatMobs mobs;
    private final ChallengeActions challenges;
    private final DynamicContentRuntime dynamicContent;
    private final DynamicResourcePackService dynamicResourcePack;
    private final SyncRunner syncRunner;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "astral-content-reload");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile boolean closed;

    public ContentReloadCommands(
            Path serverRoot,
            AstralApi api,
            MasterData masters,
            CombatMobs mobs,
            ChallengeActions challenges,
            DynamicContentRuntime dynamicContent,
            DynamicResourcePackService dynamicResourcePack) {
        this(serverRoot, api, masters, mobs, challenges, dynamicContent, dynamicResourcePack,
                ContentReloadCommands::runWorkspaceSyncScript);
    }

    ContentReloadCommands(
            Path serverRoot,
            AstralApi api,
            MasterData masters,
            CombatMobs mobs,
            ChallengeActions challenges,
            DynamicContentRuntime dynamicContent,
            DynamicResourcePackService dynamicResourcePack,
            SyncRunner syncRunner) {
        this.serverRoot = Objects.requireNonNull(serverRoot);
        this.api = api;
        this.masters = masters;
        this.mobs = mobs;
        this.challenges = challenges;
        this.dynamicContent = dynamicContent;
        this.dynamicResourcePack = dynamicResourcePack;
        this.syncRunner = Objects.requireNonNull(syncRunner);
    }

    public Command buildCommand(AdminCommandAccess access, MessageCatalog messages) {
        var command = new Command("content");
        command.setCondition(access.condition(true));

        var actionArg = ArgumentType.Word("action");
        actionArg.setSuggestionCallback((sender, context, suggestion) -> {
            if (!canSuggest(sender, access)) return;
            String prefix = trailingTokenPrefix(suggestion.getInput());
            if (suggestion.getInput().endsWith("\0")) suggestion.setLength(0);
            for (String candidate : ACTIONS) {
                if (candidate.startsWith(prefix)) {
                    suggestion.addEntry(new SuggestionEntry(candidate));
                }
            }
        });

        var scopeArg = ArgumentType.Word("scope");
        scopeArg.setSuggestionCallback((sender, context, suggestion) -> {
            if (!canSuggest(sender, access)) return;
            String[] tokens = splitCompletedTokens(suggestion.getInput());
            if (tokens.length < 2 || !"reload".equalsIgnoreCase(tokens[1])) return;
            String prefix = trailingTokenPrefix(suggestion.getInput());
            if (suggestion.getInput().endsWith("\0")) suggestion.setLength(0);
            for (String candidate : SCOPES) {
                if (candidate.startsWith(prefix)) {
                    suggestion.addEntry(new SuggestionEntry(candidate));
                }
            }
        });

        CommandExecutor execute = (sender, context) -> {
            String[] parts = context.getInput().strip().split("\\s+");
            String action = parts.length >= 2 ? parts[1] : "";
            String scope = parts.length >= 3 ? parts[2] : "";
            if (parts.length > 3) {
                dispatchUsage(sender, access, messages);
                return;
            }
            if (sender instanceof Player player) {
                access.run(player, session -> handle(new Caller(player, session.language, messages), action, scope));
            } else if (sender instanceof ConsoleSender console) {
                MinecraftServer.getSchedulerManager().scheduleNextTick(
                        () -> handle(new Caller(console, "ja", messages), action, scope));
            }
        };

        command.setDefaultExecutor(execute);
        command.addSyntax(execute, actionArg);
        command.addSyntax(execute, actionArg, scopeArg);
        return command;
    }

    public void register(AdminCommandAccess access, MessageCatalog messages) {
        MinecraftServer.getCommandManager().register(buildCommand(access, messages));
    }

    private void dispatchUsage(CommandSender sender, AdminCommandAccess access, MessageCatalog messages) {
        if (sender instanceof Player player) {
            access.run(player, session -> new Caller(player, session.language, messages).send("content_reload_usage"));
        } else if (sender instanceof ConsoleSender console) {
            new Caller(console, "ja", messages).send("content_reload_usage");
        }
    }

    private void handle(Caller caller, String action, String scopeRaw) {
        if (closed) return;
        if ("status".equalsIgnoreCase(action)) {
            if (!scopeRaw.isBlank()) {
                caller.send("content_reload_usage");
                return;
            }
            sendStatus(caller);
            return;
        }
        if (!"reload".equalsIgnoreCase(action)) {
            caller.send("content_reload_usage");
            return;
        }
        Optional<Scope> parsedScope = Scope.parse(scopeRaw);
        if (parsedScope.isEmpty()) {
            caller.send("content_reload_usage");
            return;
        }
        Scope scope = parsedScope.get();
        if (!running.compareAndSet(false, true)) {
            caller.send("content_reload_pending");
            return;
        }
        caller.send("content_reload_started", Component.text(scope.token()));
        try {
            worker.execute(ApiConnectionStatus.forSender(caller.sender(), () -> executeReload(caller, scope)));
        } catch (java.util.concurrent.RejectedExecutionException rejected) {
            if (!closed) ServerExceptions.report("ContentReloadCommands#handle", rejected);
            running.set(false);
            caller.send("content_reload_failed", Component.text("リロードワーカーが停止しています"));
        }
    }

    private void executeReload(Caller caller, Scope scope) {
        long startedAt = System.nanoTime();
        List<String> timings = new ArrayList<>();
        try {
            // 1. ローカル開発環境ツール（3 並列ビルド／差分 YAML 同期／差分 RP 生成）
            long syncStart = System.nanoTime();
            SyncOutcome sync = syncRunner.run(scope, serverRoot);
            if (sync.executed()) {
                timings.add(formatTiming("同期", elapsedMs(syncStart)));
            }

            // 2. TS 関連 YAML マスターの高速シード＋並列リロード（スキル・ボス・モブ一括）
            if (scope.includesMasters()) {
                if (api != null) {
                    long seedStart = System.nanoTime();
                    api.seedMasterData(COMBAT_SEED_SOURCES);
                    timings.add(formatTiming("シード", elapsedMs(seedStart)));
                }
                long masterStart = System.nanoTime();
                reloadMastersInParallel();
                timings.add(formatTiming("マスター", elapsedMs(masterStart)));
            }

            // 3. TypeScript ランタイムの即時世代切替
            String scriptSummary = "";
            if (scope.includesScripts() && dynamicContent != null) {
                long tsStart = System.nanoTime();
                var genOpt = dynamicContent.reloadNow();
                timings.add(formatTiming("TS", elapsedMs(tsStart)));
                if (genOpt.isPresent()) {
                    var gen = genOpt.get();
                    scriptSummary = String.format(Locale.ROOT, "skills=%d mobs=%d bosses=%d",
                            gen.ids(ScriptRegistry.Kind.SKILL).size(),
                            gen.ids(ScriptRegistry.Kind.MOB).size(),
                            gen.ids(ScriptRegistry.Kind.BOSS).size());
                }
            }

            // 4. Java 版オンラインプレイヤー全員への差分オーバーレイパック強制配信
            String packSummary = "";
            if (scope.includesPack() && dynamicResourcePack != null) {
                long packStart = System.nanoTime();
                AtomicInteger loaded = new AtomicInteger();
                AtomicInteger failed = new AtomicInteger();
                AtomicInteger targetCount = new AtomicInteger();
                var push = dynamicResourcePack.reloadAndPush(true, true, (target, status) -> {
                    int done = (status == ResourcePackStatus.SUCCESSFULLY_LOADED
                            ? loaded.incrementAndGet()
                            : (!status.intermediate() ? failed.incrementAndGet() : -1));
                    if (done >= 0 && loaded.get() + failed.get() >= targetCount.get() && targetCount.get() > 0) {
                        System.out.printf("[ContentReload] Java パック強制配信結果: 成功=%d 失敗=%d%n",
                                loaded.get(), failed.get());
                    }
                });
                targetCount.set(push.targetJavaPlayers());
                timings.add(formatTiming("RP送信", elapsedMs(packStart)));
                if (push.manifestPresent() && push.overlay() != null) {
                    packSummary = String.format(Locale.ROOT, "rev=%d sha1=%s Java配信=%d名",
                            push.overlay().revision(),
                            push.overlay().sha1().substring(0, 8),
                            push.targetJavaPlayers());
                } else if (push.overlayRejected()) {
                    packSummary = "RPベース不一致(再起動要)";
                } else if (push.manifestPresent()) {
                    packSummary = "RP差分なし";
                } else {
                    packSummary = "RP未配置";
                }
            }

            long totalMs = elapsedMs(startedAt);
            var details = new ArrayList<String>();
            if (!timings.isEmpty()) details.add(String.join(" / ", timings));
            if (!scriptSummary.isEmpty()) details.add(scriptSummary);
            if (!packSummary.isEmpty()) details.add(packSummary);
            String summary = String.join(" | ", details);
            caller.send("content_reload_finished",
                    Component.text(String.format(Locale.ROOT, "%.2f", totalMs / 1000.0)),
                    Component.text(summary));
        } catch (Exception failure) {
            String reason = failure.getMessage() == null || failure.getMessage().isBlank()
                    ? failure.getClass().getSimpleName()
                    : failure.getMessage();
            caller.send("content_reload_failed", Component.text(reason));
            System.err.println("[ContentReload] リロード失敗: " + reason);
        } finally {
            running.set(false);
        }
    }

    private void reloadMastersInParallel() throws IOException {
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            CompletableFuture<Void> masterAndBoss = CompletableFuture.runAsync(() -> {
                try {
                    if (masters != null) masters.refresh();
                    if (challenges != null) challenges.refreshCatalogNow();
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }, pool);
            CompletableFuture<Void> mobReload = (mobs != null && api != null)
                    ? mobs.refreshPlacements(api::worldPlacements).thenAccept(ignored -> {})
                    : CompletableFuture.completedFuture(null);
            CompletableFuture.allOf(masterAndBoss, mobReload).get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("マスター一括再読込が中断されました", interrupted);
        } catch (ExecutionException failed) {
            Throwable cause = failed.getCause();
            if (cause instanceof java.io.UncheckedIOException uio) throw uio.getCause();
            if (cause instanceof IOException io) throw io;
            throw new IOException("マスター一括再読込に失敗しました: " + (cause != null ? cause.getMessage() : ""), cause);
        }
    }

    private void sendStatus(Caller caller) {
        String tsInfo = "inactive";
        var currentGen = dynamicContent != null ? dynamicContent.current() : null;
        if (currentGen != null) {
            tsInfo = String.format(Locale.ROOT, "%s (skills=%d mobs=%d bosses=%d)",
                    currentGen.fingerprint().substring(0, 8),
                    currentGen.ids(ScriptRegistry.Kind.SKILL).size(),
                    currentGen.ids(ScriptRegistry.Kind.MOB).size(),
                    currentGen.ids(ScriptRegistry.Kind.BOSS).size());
        }
        String packInfo = "inactive";
        if (dynamicResourcePack != null) {
            var snap = dynamicResourcePack.snapshot();
            if (snap.overlay() != null) {
                long appliedJava = MinecraftServer.getConnectionManager() == null ? 0L
                        : MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                        .filter(p -> !BedrockInventoryBridge.isBedrock(p) && dynamicResourcePack.hasOverlayApplied(p))
                        .count();
                packInfo = String.format(Locale.ROOT, "rev=%d sha1=%s (適用済Java=%d名)",
                        snap.overlay().revision(), snap.overlay().sha1().substring(0, 8), appliedJava);
            } else {
                packInfo = "ready(未生成)";
            }
        }
        String masterRev = "none";
        if (masters != null) {
            try {
                masterRev = masters.snapshot().revision().substring(0, 8);
            } catch (IllegalStateException notReady) {
                // 初回マスター読込完了前は "loading" と表示する。
                masterRev = "loading";
            }
        }
        caller.send("content_reload_status",
                Component.text(tsInfo), Component.text(packInfo), Component.text(masterRev));
    }

    static Optional<Path> resolveSyncScript(Path serverRoot) {
        List<Path> candidates = new ArrayList<>();
        Path cursor = serverRoot.toAbsolutePath().normalize();
        for (int i = 0; i < 4 && cursor != null; i++) {
            candidates.add(cursor.resolve("60_tool/deploy/dev-content-reload/Invoke-DevContentReload.ps1"));
            cursor = cursor.getParent();
        }
        candidates.add(Path.of("").toAbsolutePath().normalize()
                .resolve("60_tool/deploy/dev-content-reload/Invoke-DevContentReload.ps1"));
        candidates.add(Path.of("C:/AstralRecord-Workspace/60_tool/deploy/dev-content-reload/Invoke-DevContentReload.ps1"));
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return Optional.of(candidate.toAbsolutePath().normalize());
            }
        }
        return Optional.empty();
    }

    private static SyncOutcome runWorkspaceSyncScript(Scope scope, Path serverRoot)
            throws IOException, InterruptedException {
        Optional<Path> scriptOpt = resolveSyncScript(serverRoot);
        if (scriptOpt.isEmpty()) return SyncOutcome.SKIPPED;
        Path script = scriptOpt.get();
        Path workspace = script.getParent().getParent().getParent().getParent();
        Path invokePwsh7 = workspace.resolve("60_tool/invoke-powershell7.ps1");

        List<String> command = new ArrayList<>();
        if (Files.isRegularFile(invokePwsh7)) {
            command.add("powershell.exe");
            command.add("-NoProfile");
            command.add("-ExecutionPolicy");
            command.add("Bypass");
            command.add("-File");
            command.add(invokePwsh7.toString());
            command.add(script.toString());
        } else {
            command.add("pwsh");
            command.add("-NoProfile");
            command.add("-ExecutionPolicy");
            command.add("Bypass");
            command.add("-File");
            command.add(script.toString());
        }
        command.add("-Scope");
        command.add(scope.token());
        command.add("-WorkspaceRoot");
        command.add(workspace.toString());
        command.add("-ServerRoot");
        command.add(serverRoot.toAbsolutePath().normalize().toString());
        command.add("-SkipSeed");
        command.add("-Json");

        long start = System.nanoTime();
        Process process = new ProcessBuilder(command)
                .directory(workspace.toFile())
                .redirectErrorStream(true)
                .start();
        String output = "";
        try {
            CompletableFuture<String> outputFuture = CompletableFuture.supplyAsync(() -> {
                try (var in = process.getInputStream()) {
                    return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                } catch (IOException e) {
                    ServerExceptions.report("ContentReloadCommands#runWorkspaceSyncScript", e);
                    return "";
                }
            }, runnable -> Thread.ofVirtual().name("content-sync-stdout").start(runnable));

            boolean exited = process.waitFor(SYNC_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!exited) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                throw new IOException("開発同期スクリプトがタイムアウトしました (" + SYNC_TIMEOUT_SECONDS + "秒)");
            }
            try {
                output = outputFuture.get(2, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw interrupted;
            } catch (Exception failure) {
                ServerExceptions.report("ContentReloadCommands#runWorkspaceSyncScript", failure);
                output = "";
            }
            long elapsed = elapsedMs(start);
            if (process.exitValue() != 0) {
                String summary = extractSyncError(output);
                throw new IOException("開発同期に失敗しました: " + summary);
            }
            return new SyncOutcome(true, elapsed, output.strip());
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        }
    }

    private static String extractSyncError(String output) {
        if (output == null || output.isBlank()) return "exit code != 0";
        for (String line : output.lines().toList().reversed()) {
            String trimmed = line.strip();
            if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                try {
                    JsonObject obj = JsonParser.parseString(trimmed).getAsJsonObject();
                    if (obj.has("errors") && obj.get("errors").isJsonArray() && !obj.getAsJsonArray("errors").isEmpty()) {
                        return obj.getAsJsonArray("errors").get(0).getAsString();
                    }
                } catch (RuntimeException ignored) {
                    // JSON 以外の出力行は通常のエラー行として扱う。
                }
            }
            if (!trimmed.isEmpty()) return trimmed.length() > 160 ? trimmed.substring(0, 160) : trimmed;
        }
        return "unknown error";
    }

    private static boolean canSuggest(CommandSender sender, AdminCommandAccess access) {
        return sender instanceof ConsoleSender
                || (sender instanceof Player player && access.maySuggest(player));
    }

    private static String trailingTokenPrefix(String rawInput) {
        if (rawInput == null) return "";
        int lastSpace = rawInput.lastIndexOf(' ');
        String tail = lastSpace >= 0 ? rawInput.substring(lastSpace + 1) : rawInput;
        return tail.replace("\0", "").toLowerCase(Locale.ROOT);
    }

    private static String[] splitCompletedTokens(String rawInput) {
        if (rawInput == null || rawInput.isBlank()) return new String[0];
        return rawInput.replace("\0", "").stripLeading().split("\\s+");
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos));
    }

    private static String formatTiming(String label, long ms) {
        return String.format(Locale.ROOT, "%s %.2fs", label, ms / 1000.0);
    }

    @Override
    public void close() {
        closed = true;
        worker.shutdownNow();
    }

    private record Caller(CommandSender sender, String language, MessageCatalog messages) {
        void send(String key, Component... values) {
            if (sender instanceof Player player) {
                messages.sendSystem(player, language, key, values);
            } else {
                sender.sendMessage(messages.component(language, key, values));
            }
        }
    }
}
