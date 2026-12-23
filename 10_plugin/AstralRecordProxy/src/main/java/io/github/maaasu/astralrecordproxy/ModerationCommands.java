package io.github.maaasu.astralrecordproxy;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.slf4j.Logger;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Velocity Proxy 上で動作する管理者向けモデレーションコマンド（/kick, /ban, /unban）です。
 * BAN の状態はすべて API 経由で Management DB 正本に永続管理します。
 */
final class ModerationCommands {
    static final UUID CONSOLE_ACTOR_ID = new UUID(0L, 0L);
    static final int MAX_REASON_LENGTH = 500;
    static final long MAX_BAN_DAYS = 36_500L;
    private static final ZoneId JAPAN_ZONE = ZoneId.of("Asia/Tokyo");
    private static final DateTimeFormatter DISPLAY_EXPIRY_FORMAT =
        DateTimeFormatter.ofPattern("yyyy年M月d日 H:mm").withZone(JAPAN_ZONE);
    private static final List<String> DURATION_SUGGESTIONS = List.of("permanent", "1", "7", "30");

    private final ProxyServer proxy;
    private final Logger logger;
    private final Supplier<NetworkSettings> settingsSupplier;
    private final Supplier<NetworkApiClient> apiSupplier;
    private final Supplier<Map<UUID, NetworkApiClient.BanState>> activeBansSupplier;
    private final Consumer<NetworkApiClient.BanState> banStateUpdated;
    private final Clock clock;
    private final Set<UUID> pendingBanTargets = ConcurrentHashMap.newKeySet();

    ModerationCommands(
        ProxyServer proxy,
        Logger logger,
        Supplier<NetworkSettings> settingsSupplier,
        Supplier<NetworkApiClient> apiSupplier,
        Supplier<Map<UUID, NetworkApiClient.BanState>> activeBansSupplier,
        Consumer<NetworkApiClient.BanState> banStateUpdated,
        Clock clock
    ) {
        this.proxy = proxy;
        this.logger = logger;
        this.settingsSupplier = settingsSupplier;
        this.apiSupplier = apiSupplier;
        this.activeBansSupplier = activeBansSupplier;
        this.banStateUpdated = banStateUpdated;
        this.clock = clock;
    }

    SimpleCommand kickCommand() {
        return new KickCommand();
    }

    SimpleCommand banCommand() {
        return new BanCommand();
    }

    SimpleCommand unbanCommand() {
        return new UnbanCommand();
    }

    boolean isAuthorized(CommandSource source) {
        if (!(source instanceof Player player)) {
            return true;
        }
        NetworkSettings settings = settingsSupplier.get();
        return settings != null && settings.isServerAuthority(player.getUniqueId());
    }

    static Component kickDisconnectReason(String reason) {
        Component message = Component.text("サーバーからキックされました。", NamedTextColor.RED);
        if (reason != null && !reason.isBlank()) {
            message = message.append(Component.newline())
                .append(Component.text("理由: " + reason.trim(), NamedTextColor.WHITE));
        }
        return message;
    }

    /**
     * BAN 期間引数を解析する。permanent（無期限）または 1〜36500 の日数（末尾 d 可）を受け付ける。
     */
    static BanDurationSpec parseBanDuration(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty()) return null;
        if ("permanent".equals(trimmed)) {
            return BanDurationSpec.permanentSpec();
        }
        String numeric = trimmed.endsWith("d") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        if (numeric.isEmpty() || !numeric.chars().allMatch(Character::isDigit)) {
            return null;
        }
        try {
            long days = Long.parseLong(numeric);
            if (days < 1L || days > MAX_BAN_DAYS) return null;
            return BanDurationSpec.daysSpec(days);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String joinReason(String[] arguments, int startIndex) {
        if (arguments.length <= startIndex) return null;
        String joined = String.join(" ", Arrays.copyOfRange(arguments, startIndex, arguments.length)).trim();
        return joined.isEmpty() ? null : joined;
    }

    private static UUID parseUuid(String raw) {
        try {
            UUID parsed = UUID.fromString(raw);
            return parsed.toString().equalsIgnoreCase(raw) ? parsed : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static UUID actorUuid(CommandSource source) {
        return source instanceof Player player ? player.getUniqueId() : CONSOLE_ACTOR_ID;
    }

    private static String actorLabel(CommandSource source) {
        return source instanceof Player player ? player.getUsername() + "(" + player.getUniqueId() + ")" : "CONSOLE";
    }

    private List<String> suggestOnlinePlayers(CommandSource source, String prefix) {
        UUID selfId = source instanceof Player player ? player.getUniqueId() : null;
        String lower = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return proxy.getAllPlayers().stream()
            .filter(player -> !player.getUniqueId().equals(selfId))
            .map(Player::getUsername)
            .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(lower))
            .distinct()
            .sorted(String.CASE_INSENSITIVE_ORDER)
            .toList();
    }

    private List<String> suggestBannedPlayers(String prefix) {
        String lower = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return activeBansSupplier.get().values().stream()
            .filter(NetworkApiClient.BanState::active)
            .map(NetworkApiClient.BanState::mcid)
            .filter(mcid -> mcid != null && !mcid.isBlank())
            .filter(mcid -> mcid.toLowerCase(Locale.ROOT).startsWith(lower))
            .distinct()
            .sorted(String.CASE_INSENSITIVE_ORDER)
            .toList();
    }

    private static List<String> suggestDurations(String prefix) {
        String lower = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return DURATION_SUGGESTIONS.stream()
            .filter(option -> option.startsWith(lower))
            .toList();
    }

    private Optional<Player> findOnlinePlayer(String input) {
        UUID uuid = parseUuid(input);
        if (uuid != null) {
            return proxy.getPlayer(uuid);
        }
        return proxy.getAllPlayers().stream()
            .filter(player -> player.getUsername().equalsIgnoreCase(input))
            .findFirst();
    }

    private void sendResolveError(CommandSource source, String actionLabel, Throwable failure) {
        if (NetworkApiClient.isStatus(failure, 409)) {
            source.sendMessage(Component.text(
                "同じ MCID のプレイヤーが複数見つかりました。UUID で指定してください。", NamedTextColor.RED));
            return;
        }
        sendApiError(source, actionLabel, failure);
    }

    private void sendApiError(CommandSource source, String actionLabel, Throwable failure) {
        if (NetworkApiClient.isStatus(failure, 401)) {
            source.sendMessage(Component.text(
                actionLabel + "に失敗しました。BAN 操作用の認証キー（api.moderationKey）が API 設定と一致していません。",
                NamedTextColor.RED));
        } else if (NetworkApiClient.isStatus(failure, 403)) {
            source.sendMessage(Component.text(
                actionLabel + "を実行する権限がありません。", NamedTextColor.RED));
        } else if (NetworkApiClient.isStatus(failure, 404)) {
            source.sendMessage(Component.text(
                "対象のプレイヤーが見つかりません。", NamedTextColor.RED));
        } else if (NetworkApiClient.isStatus(failure, 409)) {
            source.sendMessage(Component.text(
                "他の管理操作と競合しました。もう一度実行してください。", NamedTextColor.RED));
        } else {
            source.sendMessage(Component.text(
                actionLabel + "に失敗しました。時間をおいて再度お試しください。", NamedTextColor.RED));
        }
    }

    record BanDurationSpec(boolean permanent, long days) {
        static BanDurationSpec permanentSpec() {
            return new BanDurationSpec(true, 0L);
        }

        static BanDurationSpec daysSpec(long days) {
            return new BanDurationSpec(false, days);
        }
    }

    private record ResolvedTarget(UUID playerId, String mcid, boolean online) {
    }

    private final class KickCommand implements SimpleCommand {
        @Override
        public boolean hasPermission(Invocation invocation) {
            return isAuthorized(invocation.source());
        }

        @Override
        public List<String> suggest(Invocation invocation) {
            if (!isAuthorized(invocation.source())) return List.of();
            String[] args = invocation.arguments();
            if (args.length == 0) return suggestOnlinePlayers(invocation.source(), "");
            if (args.length == 1) return suggestOnlinePlayers(invocation.source(), args[0]);
            return List.of();
        }

        @Override
        public void execute(Invocation invocation) {
            CommandSource source = invocation.source();
            if (!isAuthorized(source)) {
                source.sendMessage(Component.text("このコマンドを実行する権限がありません。", NamedTextColor.RED));
                return;
            }
            String[] args = invocation.arguments();
            if (args.length == 0 || args[0].isBlank()) {
                source.sendMessage(Component.text("使用方法: /kick <プレイヤー名> [理由]", NamedTextColor.YELLOW));
                return;
            }
            String targetInput = args[0].trim();
            String reason = joinReason(args, 1);
            if (reason != null && reason.length() > MAX_REASON_LENGTH) {
                source.sendMessage(Component.text("理由は " + MAX_REASON_LENGTH + " 文字以内で指定してください。", NamedTextColor.RED));
                return;
            }
            Player target = findOnlinePlayer(targetInput).orElse(null);
            if (target == null) {
                source.sendMessage(Component.text("オンライン中のプレイヤーが見つかりません: " + targetInput, NamedTextColor.RED));
                return;
            }
            if (source instanceof Player actor && actor.getUniqueId().equals(target.getUniqueId())) {
                source.sendMessage(Component.text("自分自身をキックすることはできません。", NamedTextColor.RED));
                return;
            }
            target.disconnect(kickDisconnectReason(reason));
            String suffix = reason == null ? "" : "（理由: " + reason + "）";
            source.sendMessage(Component.text(target.getUsername() + " をキックしました。" + suffix, NamedTextColor.GREEN));
            if (logger != null) {
                logger.info("[Moderation] {} kicked {} ({}) reason={}",
                    actorLabel(source), target.getUsername(), target.getUniqueId(), reason == null ? "-" : reason);
            }
        }
    }

    private final class BanCommand implements SimpleCommand {
        @Override
        public boolean hasPermission(Invocation invocation) {
            return isAuthorized(invocation.source());
        }

        @Override
        public List<String> suggest(Invocation invocation) {
            if (!isAuthorized(invocation.source())) return List.of();
            String[] args = invocation.arguments();
            if (args.length == 0) return suggestOnlinePlayers(invocation.source(), "");
            if (args.length == 1) return suggestOnlinePlayers(invocation.source(), args[0]);
            if (args.length == 2) return suggestDurations(args[1]);
            return List.of();
        }

        @Override
        public void execute(Invocation invocation) {
            CommandSource source = invocation.source();
            if (!isAuthorized(source)) {
                source.sendMessage(Component.text("このコマンドを実行する権限がありません。", NamedTextColor.RED));
                return;
            }
            String[] args = invocation.arguments();
            if (args.length < 2 || args[0].isBlank()) {
                source.sendMessage(Component.text(
                    "使用方法: /ban <プレイヤー名|UUID> <permanent|日数> [理由]", NamedTextColor.YELLOW));
                return;
            }
            String targetInput = args[0].trim();
            BanDurationSpec duration = parseBanDuration(args[1]);
            if (duration == null) {
                source.sendMessage(Component.text(
                    "期間は permanent または 1〜" + MAX_BAN_DAYS + " の日数で指定してください。", NamedTextColor.RED));
                return;
            }
            String reason = joinReason(args, 2);
            if (reason != null && reason.length() > MAX_REASON_LENGTH) {
                source.sendMessage(Component.text("理由は " + MAX_REASON_LENGTH + " 文字以内で指定してください。", NamedTextColor.RED));
                return;
            }
            NetworkApiClient api = apiSupplier.get();
            if (api == null || !api.hasModerationKey()) {
                source.sendMessage(Component.text(
                    "BAN 操作用の認証キー（api.moderationKey）が未設定、または共通 apiKey と同一です。設定を確認してください。",
                    NamedTextColor.RED));
                if (logger != null) {
                    logger.warn("[Moderation] /ban rejected because api.moderationKey is missing or matches apiKey.");
                }
                return;
            }

            try {
                resolveBanTarget(api, targetInput).whenComplete((resolvedOpt, resolveFailure) -> {
                    if (resolveFailure != null) {
                        if (logger != null) logger.warn("[Moderation] Failed to resolve BAN target {}", targetInput, resolveFailure);
                        sendResolveError(source, "BAN 対象の検索", resolveFailure);
                        return;
                    }
                    if (resolvedOpt.isEmpty()) {
                        source.sendMessage(Component.text("対象のプレイヤーが見つかりません: " + targetInput, NamedTextColor.RED));
                        return;
                    }
                    ResolvedTarget target = resolvedOpt.get();
                    if (source instanceof Player actor && actor.getUniqueId().equals(target.playerId())) {
                        source.sendMessage(Component.text("自分自身を BAN することはできません。", NamedTextColor.RED));
                        return;
                    }
                    if (!pendingBanTargets.add(target.playerId())) {
                        source.sendMessage(Component.text("このプレイヤーの BAN 操作を処理中です。完了までお待ちください。", NamedTextColor.RED));
                        return;
                    }
                    try {
                        applyBan(source, api, target, duration, reason);
                    } catch (RuntimeException exception) {
                        pendingBanTargets.remove(target.playerId());
                        if (logger != null) {
                            logger.warn("[Moderation] Unexpected failure starting BAN for {} ({})",
                                target.mcid(), target.playerId(), exception);
                        }
                        source.sendMessage(Component.text(
                            "BAN の登録に失敗しました。時間をおいて再度お試しください。", NamedTextColor.RED));
                    }
                });
            } catch (RuntimeException exception) {
                if (logger != null) logger.warn("[Moderation] Unexpected failure resolving BAN target {}", targetInput, exception);
                source.sendMessage(Component.text(
                    "BAN 対象の検索に失敗しました。時間をおいて再度お試しください。", NamedTextColor.RED));
            }
        }

        private CompletableFuture<Optional<ResolvedTarget>> resolveBanTarget(NetworkApiClient api, String targetInput) {
            Optional<Player> online = findOnlinePlayer(targetInput);
            if (online.isPresent()) {
                Player player = online.get();
                return CompletableFuture.completedFuture(
                    Optional.of(new ResolvedTarget(player.getUniqueId(), player.getUsername(), true)));
            }
            UUID parsedUuid = parseUuid(targetInput);
            if (parsedUuid != null) {
                return api.getBan(parsedUuid)
                    .thenApply(opt -> opt.map(state -> new ResolvedTarget(
                        state.playerId(),
                        state.mcid().isBlank() ? parsedUuid.toString() : state.mcid(),
                        false)));
            }
            return api.resolvePlayerByMcid(targetInput)
                .thenApply(opt -> opt.map(player -> new ResolvedTarget(player.playerId(), player.mcid(), false)));
        }

        private void applyBan(
            CommandSource source,
            NetworkApiClient api,
            ResolvedTarget target,
            BanDurationSpec duration,
            String reason
        ) {
            UUID actorId = actorUuid(source);
            api.getBan(target.playerId()).thenCompose(currentOpt -> {
                if (currentOpt.isEmpty() && !target.online()) {
                    return CompletableFuture.completedFuture(Optional.<NetworkApiClient.BanState>empty());
                }
                int expectedRevision = currentOpt.map(NetworkApiClient.BanState::revision).orElse(0);
                OffsetDateTime nowUtc = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC);
                OffsetDateTime expiresAtUtc = duration.permanent() ? null : nowUtc.plusDays(duration.days());
                return api.updateBan(
                    target.playerId(),
                    actorId,
                    expectedRevision,
                    true,
                    expiresAtUtc,
                    reason,
                    target.online() ? target.mcid() : null
                ).thenApply(Optional::of);
            }).whenComplete((updatedOpt, failure) -> {
                pendingBanTargets.remove(target.playerId());
                if (failure != null) {
                    if (logger != null) {
                        logger.warn("[Moderation] Failed to update BAN for {} ({})",
                            target.mcid(), target.playerId(), failure);
                    }
                    sendApiError(source, "BAN の登録", failure);
                    return;
                }
                if (updatedOpt.isEmpty()) {
                    source.sendMessage(Component.text("対象のプレイヤーが見つかりません: " + target.mcid(), NamedTextColor.RED));
                    return;
                }
                NetworkApiClient.BanState updated = updatedOpt.get();
                banStateUpdated.accept(updated);
                OffsetDateTime now = OffsetDateTime.now(clock);
                proxy.getPlayer(updated.playerId()).ifPresent(player ->
                    player.disconnect(AstralRecordProxyPlugin.banDisconnectReason(
                        updated.indefinite(), updated.expiresAtUtc(), updated.reason(), now)));
                String displayName = updated.mcid().isBlank() ? target.mcid() : updated.mcid();
                String reasonSuffix = updated.reason() == null || updated.reason().isBlank()
                    ? "" : "（理由: " + updated.reason() + "）";
                if (updated.indefinite() || updated.expiresAtUtc() == null) {
                    source.sendMessage(Component.text(
                        displayName + " を無期限 BAN に設定しました。" + reasonSuffix, NamedTextColor.GREEN));
                } else {
                    source.sendMessage(Component.text(
                        displayName + " を " + duration.days() + " 日間の有期限 BAN に設定しました（解除日時: "
                            + DISPLAY_EXPIRY_FORMAT.format(updated.expiresAtUtc()) + "）。" + reasonSuffix,
                        NamedTextColor.GREEN));
                }
                if (logger != null) {
                    logger.info("[Moderation] {} banned {} ({}) indefinite={} expiresAtUtc={} reason={}",
                        actorLabel(source), displayName, updated.playerId(),
                        updated.indefinite(), updated.expiresAtUtc(), updated.reason() == null ? "-" : updated.reason());
                }
            });
        }
    }

    private final class UnbanCommand implements SimpleCommand {
        @Override
        public boolean hasPermission(Invocation invocation) {
            return isAuthorized(invocation.source());
        }

        @Override
        public List<String> suggest(Invocation invocation) {
            if (!isAuthorized(invocation.source())) return List.of();
            String[] args = invocation.arguments();
            if (args.length == 0) return suggestBannedPlayers("");
            if (args.length == 1) return suggestBannedPlayers(args[0]);
            return List.of();
        }

        @Override
        public void execute(Invocation invocation) {
            CommandSource source = invocation.source();
            if (!isAuthorized(source)) {
                source.sendMessage(Component.text("このコマンドを実行する権限がありません。", NamedTextColor.RED));
                return;
            }
            String[] args = invocation.arguments();
            if (args.length != 1 || args[0].isBlank()) {
                source.sendMessage(Component.text("使用方法: /unban <プレイヤー名|UUID>", NamedTextColor.YELLOW));
                return;
            }
            String targetInput = args[0].trim();
            NetworkApiClient api = apiSupplier.get();
            if (api == null || !api.hasModerationKey()) {
                source.sendMessage(Component.text(
                    "BAN 操作用の認証キー（api.moderationKey）が未設定、または共通 apiKey と同一です。設定を確認してください。",
                    NamedTextColor.RED));
                if (logger != null) {
                    logger.warn("[Moderation] /unban rejected because api.moderationKey is missing or matches apiKey.");
                }
                return;
            }

            try {
                resolveUnbanTarget(api, targetInput).whenComplete((resolvedOpt, resolveFailure) -> {
                    if (resolveFailure != null) {
                        if (logger != null) logger.warn("[Moderation] Failed to resolve UNBAN target {}", targetInput, resolveFailure);
                        sendResolveError(source, "BAN 解除対象の検索", resolveFailure);
                        return;
                    }
                    if (resolvedOpt.isEmpty()) {
                        source.sendMessage(Component.text("対象のプレイヤーが見つかりません: " + targetInput, NamedTextColor.RED));
                        return;
                    }
                    ResolvedTarget target = resolvedOpt.get();
                    if (!pendingBanTargets.add(target.playerId())) {
                        source.sendMessage(Component.text("このプレイヤーの BAN 操作を処理中です。完了までお待ちください。", NamedTextColor.RED));
                        return;
                    }
                    try {
                        applyUnban(source, api, target);
                    } catch (RuntimeException exception) {
                        pendingBanTargets.remove(target.playerId());
                        if (logger != null) {
                            logger.warn("[Moderation] Unexpected failure starting UNBAN for {} ({})",
                                target.mcid(), target.playerId(), exception);
                        }
                        source.sendMessage(Component.text(
                            "BAN の解除に失敗しました。時間をおいて再度お試しください。", NamedTextColor.RED));
                    }
                });
            } catch (RuntimeException exception) {
                if (logger != null) logger.warn("[Moderation] Unexpected failure resolving UNBAN target {}", targetInput, exception);
                source.sendMessage(Component.text(
                    "BAN 解除対象の検索に失敗しました。時間をおいて再度お試しください。", NamedTextColor.RED));
            }
        }

        private CompletableFuture<Optional<ResolvedTarget>> resolveUnbanTarget(NetworkApiClient api, String targetInput) {
            UUID parsedUuid = parseUuid(targetInput);
            if (parsedUuid != null) {
                return CompletableFuture.completedFuture(
                    Optional.of(new ResolvedTarget(parsedUuid, parsedUuid.toString(), false)));
            }
            List<NetworkApiClient.BanState> cachedMatches = activeBansSupplier.get().values().stream()
                .filter(ban -> ban.mcid() != null && ban.mcid().equalsIgnoreCase(targetInput))
                .toList();
            if (cachedMatches.size() == 1) {
                NetworkApiClient.BanState ban = cachedMatches.get(0);
                return CompletableFuture.completedFuture(
                    Optional.of(new ResolvedTarget(ban.playerId(), ban.mcid(), false)));
            }
            return api.resolvePlayerByMcid(targetInput)
                .thenApply(opt -> opt.map(player -> new ResolvedTarget(player.playerId(), player.mcid(), false)));
        }

        private void applyUnban(CommandSource source, NetworkApiClient api, ResolvedTarget target) {
            UUID actorId = actorUuid(source);
            api.getBan(target.playerId()).thenCompose(currentOpt -> {
                if (currentOpt.isEmpty()) {
                    return CompletableFuture.completedFuture(UnbanOutcome.missing());
                }
                NetworkApiClient.BanState current = currentOpt.get();
                if (!current.banned()) {
                    String name = current.mcid().isBlank() ? target.mcid() : current.mcid();
                    return CompletableFuture.completedFuture(UnbanOutcome.alreadyClear(name));
                }
                return api.updateBan(target.playerId(), actorId, current.revision(), false, null, null, null)
                    .thenApply(UnbanOutcome::cleared);
            }).whenComplete((outcome, failure) -> {
                pendingBanTargets.remove(target.playerId());
                if (failure != null) {
                    if (logger != null) {
                        logger.warn("[Moderation] Failed to clear BAN for {} ({})",
                            target.mcid(), target.playerId(), failure);
                    }
                    sendApiError(source, "BAN の解除", failure);
                    return;
                }
                if (outcome.notFound) {
                    source.sendMessage(Component.text("対象のプレイヤーが見つかりません: " + target.mcid(), NamedTextColor.RED));
                    return;
                }
                if (outcome.notBanned) {
                    source.sendMessage(Component.text(outcome.displayName + " は現在 BAN されていません。", NamedTextColor.YELLOW));
                    return;
                }
                NetworkApiClient.BanState cleared = outcome.state;
                banStateUpdated.accept(cleared);
                String displayName = cleared.mcid().isBlank() ? target.mcid() : cleared.mcid();
                source.sendMessage(Component.text(displayName + " の BAN を解除しました。", NamedTextColor.GREEN));
                if (logger != null) {
                    logger.info("[Moderation] {} unbanned {} ({})", actorLabel(source), displayName, cleared.playerId());
                }
            });
        }
    }

    private record UnbanOutcome(boolean notFound, boolean notBanned, String displayName, NetworkApiClient.BanState state) {
        static UnbanOutcome missing() {
            return new UnbanOutcome(true, false, "", null);
        }

        static UnbanOutcome alreadyClear(String displayName) {
            return new UnbanOutcome(false, true, displayName, null);
        }

        static UnbanOutcome cleared(NetworkApiClient.BanState state) {
            return new UnbanOutcome(false, false, state.mcid(), state);
        }
    }
}
