package dev.astralrecord.server.core;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.infrastructure.api.ApiConnectionStatus;
import net.minestom.server.entity.Player;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** TAB向け特典の読取専用キャッシュ。読取の予約・結果反映はtickで、RESTは小さい専用キューで実行する。 */
public final class TabAccountBenefits implements AutoCloseable {
    private static final Duration REFRESH_AFTER = Duration.ofMinutes(1);
    private static final Duration RETRY_AFTER = Duration.ofSeconds(15);

    @FunctionalInterface
    public interface Reader { JsonObject load(UUID account) throws IOException; }

    public enum Tier { NONE, DONER, ASTRALDER }

    public record Owner(UUID connection, UUID account, long generation) {
        public Owner {
            Objects.requireNonNull(connection);
            Objects.requireNonNull(account);
        }
    }

    public record Snapshot(Tier confirmedTier, Instant donerExpires, Instant astralderExpires, long priorityUses) {
        public Tier tierAt(Instant now) {
            if (confirmedTier == Tier.ASTRALDER && active(astralderExpires, now)) return Tier.ASTRALDER;
            if (confirmedTier != Tier.NONE && active(donerExpires, now)) return Tier.DONER;
            return Tier.NONE;
        }

        private static boolean active(Instant expires, Instant now) {
            return expires != null && expires.isAfter(now);
        }
    }

    private static final class Entry {
        public final Owner owner;
        public Instant nextRead = Instant.MIN;
        public CompletableFuture<Snapshot> pending;
        public Snapshot confirmed;
        public Entry(Owner owner) { this.owner = owner; }
    }

    private final Reader reader;
    private final Executor executor;
    private final Runnable shutdown;
    private final Map<UUID, Entry> entries = new HashMap<>();
    private boolean closed;

    public TabAccountBenefits(Reader reader) {
        this(reader, new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32),
                Thread.ofPlatform().daemon().name("astral-vip-read-", 0).factory()));
    }

    private TabAccountBenefits(Reader reader, ThreadPoolExecutor executor) {
        this(reader, executor, executor::shutdownNow);
    }

    public TabAccountBenefits(Reader reader, Executor executor) { this(reader, executor, () -> {}); }

    private TabAccountBenefits(Reader reader, Executor executor, Runnable shutdown) {
        this.reader = Objects.requireNonNull(reader);
        this.executor = Objects.requireNonNull(executor);
        this.shutdown = shutdown;
    }

    /** 現アカウントだけ更新を予約する。別アカウントや世代の未確定値は引き継がない。 */
    public synchronized void refresh(Player player, Owner owner, Instant now) {
        if (closed) return;
        var entry = entries.get(owner.connection());
        if (entry == null || !entry.owner.equals(owner)) {
            entry = new Entry(owner);
            entries.put(owner.connection(), entry);
        }
        var pending = entry.pending;
        if (pending != null) {
            if (!pending.isDone()) return;
            var result = pending.getNow(null);
            entry.pending = null;
            if (result != null) entry.confirmed = result;
            entry.nextRead = now.plus(result == null ? RETRY_AFTER : REFRESH_AFTER);
        }
        if (now.isBefore(entry.nextRead)) return;
        var result = new CompletableFuture<Snapshot>();
        try {
            executor.execute(ApiConnectionStatus.forSender(player, () -> {
                try {
                    result.complete(parse(owner.account(), reader.load(owner.account())));
                } catch (IOException | RuntimeException unavailable) {
                    // 読取障害は表示済みの有効期限を伸ばさず、既存値を期限内だけ保持する。
                    ServerExceptions.report("TabAccountBenefits#refresh", unavailable);
                    result.complete(null);
                }
            }));
            entry.pending = result;
        } catch (RejectedExecutionException busy) {
            // 保存レーンと待機列には触れず、空きができてから再試行する。
            entry.nextRead = now.plusSeconds(1);
        }
    }

    /** 読むだけ。HTTP・書込・スケジュール登録を行わない。 */
    public synchronized Tier currentTier(Owner owner, Instant now) {
        var entry = entries.get(owner.connection());
        return entry == null || !entry.owner.equals(owner) || entry.confirmed == null
                ? Tier.NONE : entry.confirmed.tierAt(now);
    }

    public synchronized void retainConnections(Set<UUID> liveConnections) { entries.keySet().retainAll(liveConnections); }

    @Override public synchronized void close() {
        closed = true;
        entries.clear();
        shutdown.run();
    }

    public static Snapshot parse(UUID expectedAccount, JsonObject reply) throws IOException {
        try {
            if (reply == null || !expectedAccount.toString().equalsIgnoreCase(text(reply, "accountId")))
                throw new IllegalArgumentException("unexpected account");
            var tier = Tier.valueOf(text(reply, "vipTier"));
            var expiry = date(reply, "vipExpiresAt");
            var doner = date(reply, "donerExpiresAt");
            var astralder = date(reply, "astralderExpiresAt");
            Instant activeExpiry = switch (tier) {
                case NONE -> null;
                case DONER -> doner;
                case ASTRALDER -> astralder;
            };
            if (!Objects.equals(activeExpiry, expiry) || tier != Tier.NONE && expiry == null)
                throw new IllegalArgumentException("VIP expiry does not match confirmed tier");
            return new Snapshot(tier, doner, astralder, boundedNumber(reply, "instancePriorityUses", Long.MAX_VALUE));
        } catch (RuntimeException malformed) {
            throw new IOException("アカウント特典の応答を確認できません。", malformed);
        }
    }

    private static String text(JsonObject object, String key) {
        if (object.get(key) instanceof JsonPrimitive field && field.isString()) return field.getAsString();
        throw new IllegalArgumentException("invalid account benefit text");
    }

    private static Instant date(JsonObject object, String key) {
        if (object.has(key) && object.get(key).isJsonNull()) return null;
        String value = text(object, key);
        try { return Instant.parse(value); }
        catch (DateTimeParseException ignored) { return LocalDateTime.parse(value).toInstant(ZoneOffset.UTC); }
    }

    private static long boundedNumber(JsonObject object, String key, long maximum) {
        if (!(object.get(key) instanceof JsonPrimitive field) || !field.isNumber()) throw new IllegalArgumentException();
        long value = field.getAsBigDecimal().longValueExact();
        if (value < 0 || value > maximum) throw new IllegalArgumentException();
        return value;
    }

    /** 日次特典の取得を配線する場合の要求。TABの更新とは独立し、API日付・購入残数を正本とする。 */
    public record DailyLogin(Owner owner, UUID operationId) {
        public static DailyLogin prepare(Owner owner) { return new DailyLogin(owner, UUID.randomUUID()); }

        public JsonObject body() {
            var body = new JsonObject();
            body.addProperty("operationId", operationId.toString());
            return body;
        }

        /** 呼び出し側が現在の選択を照合し、同一要求の成功通知を一度に制限する。 */
        public DailyResult confirmedFor(Owner currentOwner, JsonObject reply) throws IOException {
            if (!owner.equals(currentOwner)) return null;
            try {
                if (!operationId.toString().equalsIgnoreCase(text(reply, "operationId"))
                        || !"COMPLETED".equals(text(reply, "status"))) throw new IllegalArgumentException();
                return new DailyResult(parse(owner.account(), reply.getAsJsonObject("benefits")),
                        (int) boundedNumber(reply, "awardedPriorityUses", 1));
            } catch (RuntimeException malformed) {
                throw new IOException("ログイン特典の応答を確認できません。", malformed);
            }
        }
    }

    public record DailyResult(Snapshot benefits, int awardedUses) {}
}
