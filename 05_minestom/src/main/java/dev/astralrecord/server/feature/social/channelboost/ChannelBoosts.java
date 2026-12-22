package dev.astralrecord.server.feature.social.channelboost;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.infrastructure.api.ApiFailureReporter;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.entity.Player;

/** サーバー全体のブースト状態と発動イベントを取得し、実時間で効果の期限を判定する。 */
public final class ChannelBoosts implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(ChannelBoosts.class.getName());
    private static final ZoneId JAPAN = ZoneId.of("Asia/Tokyo");
    private static final DateTimeFormatter EXPIRATION = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm").withZone(JAPAN);
    private static final Set<String> TICKET_EFFECTS = Set.of(
            "CHANNEL_EXP_BOOST", "CHANNEL_DROP_BOOST", "CHANNEL_SPECIAL_BOOST");

    private final AstralApi api;
    private final String channelId;
    private final Clock clock;
    private final Consumer<List<Activation>> announce;
    private final ScheduledExecutorService poller = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("astral-channel-boosts").daemon(true).factory());
    private final ApiFailureReporter failureLog =
            new ApiFailureReporter(LOG, "チャンネルブーストの更新", "ChannelBoosts#poll");
    private static final int POLL_INTERVAL_SECONDS = 15;
    private static final int IDLE_SKIP_MULTIPLIER = 4;
    private volatile Snapshot state = new Snapshot(-1, Map.of());
    private long deliveredCursor = -1;
    private int idleSkipCount;

    public ChannelBoosts(AstralApi api, String channelId, Consumer<List<Activation>> announce) {
        this(api, channelId, Clock.systemUTC(), announce);
    }

    ChannelBoosts(AstralApi api, String channelId, Clock clock, Consumer<List<Activation>> announce) {
        this.api = api;
        this.channelId = channelId.toLowerCase(Locale.ROOT);
        this.clock = clock;
        this.announce = announce;
    }

    public void start() {
        poller.scheduleWithFixedDelay(ServerExceptions.guarded("ChannelBoosts#poll", this::scheduledPoll),
                0, POLL_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    private void scheduledPoll() {
        if (deliveredCursor >= 0 && isServerEmpty()) {
            if (++idleSkipCount < IDLE_SKIP_MULTIPLIER) return;
        }
        idleSkipCount = 0;
        poll();
    }

    private static boolean isServerEmpty() {
        if (net.minestom.server.MinecraftServer.process() == null) return false;
        var connections = net.minestom.server.MinecraftServer.getConnectionManager();
        return connections != null && connections.getOnlinePlayers().isEmpty();
    }

    @Override
    public void close() {
        poller.shutdownNow();
    }

    public String channelId() { return channelId; }

    public record Rates(double exp, double drop) {
        static final Rates NORMAL = new Rates(1, 1);
    }

    public Rates rates() {
        Channel current = state.channels().get(channelId);
        return current == null ? Rates.NORMAL : current.rates(clock.instant());
    }

    public void show(Player player, String language) {
        MessageCatalog messages = api.messages();
        messages.sendSystem(player, language, "P_7611");
        Snapshot current = state;
        if (current.cursor() < 0) {
            messages.sendSystem(player, language, "channel_boost_loading");
            return;
        }
        var server = current.channels().get(channelId);
        Instant now = clock.instant();
        messages.sendSystem(player, language, "P_7612", Component.text("EXP "
                + describe(messages, language, server == null ? null : server.currentExp(now), now) + " / DROP "
                + describe(messages, language, server == null ? null : server.currentDrop(now), now)));
    }

    private static String describe(MessageCatalog messages, String language, Effect effect, Instant now) {
        return effect == null || !effect.activeAt(now)
                ? messages.text(language, "channel_boost_normal")
                : messages.format(language, "channel_boost_remaining",
                        "factor", decimal(effect.multiplier()), "minutes", effect.remainingMinutes(now));
    }

    private void poll() {
        try {
            Snapshot snapshot = Snapshot.parse(api.channelBoostSnapshot());
            publish(snapshot);
            // 起動前の発動を再通知せず、以降はイベントの最終行まで進める。
            if (deliveredCursor < 0) {
                deliveredCursor = snapshot.cursor();
                failureLog.recordSuccess();
                return;
            }
            if (snapshot.cursor() <= deliveredCursor) {
                failureLog.recordSuccess();
                return;
            }
            JsonObject page = api.channelBoostEvents(deliveredCursor);
            List<Activation> events = activations(page, deliveredCursor);
            if (!events.isEmpty()) {
                var serverEvents = forServer(events, channelId);
                if (!serverEvents.isEmpty()) announce.accept(serverEvents);
                // 対象外の旧履歴も再取得しない。
                deliveredCursor = events.getLast().cursor();
            }
            failureLog.recordSuccess();
        } catch (IOException | RuntimeException unavailable) {
            if (!poller.isShutdown()) {
                failureLog.recordFailure(unavailable);
            }
        }
    }

    static List<Activation> forServer(List<Activation> entries, String serverId) {
        return entries.stream().filter(event -> serverId.equalsIgnoreCase(event.channel())).toList();
    }

    private synchronized void publish(Snapshot snapshot) {
        if (snapshot.cursor() >= state.cursor()) state = snapshot;
    }

    /** 発動したチャンネルの確定値を次の定期取得までの間にも反映する。 */
    public synchronized void applyActivation(JsonObject reply) {
        if (!"COMPLETED".equals(value(reply, "status"))) return;
        Channel changed = Channel.parse(reply.getAsJsonObject("boost"));
        long cursor = reply.get("eventCursor").getAsLong();
        if (!changed.id().equals(channelId) || cursor < state.cursor()) return;
        var channels = new HashMap<>(state.channels());
        channels.put(changed.id(), changed);
        state = new Snapshot(cursor, Map.copyOf(channels));
    }

    public static boolean isTicket(JsonObject item) {
        if (item == null || !item.has("consumable") || !item.get("consumable").isJsonObject()) return false;
        JsonElement effects = item.getAsJsonObject("consumable").get("effects");
        if (effects == null || !effects.isJsonArray()) return false;
        for (JsonElement effect : effects.getAsJsonArray()) {
            if (effect.isJsonObject() && TICKET_EFFECTS.contains(value(effect.getAsJsonObject(), "type"))) return true;
        }
        return false;
    }

    public record Activation(long cursor, String channel, String name, String vipTier, String kind,
                             double multiplier, Instant expires) {
        public Component message(MessageCatalog messages, String language) {
            String label = switch (kind) {
                case "EXP", "DROP" -> kind;
                default -> "EXP・DROP";
            };
            NamedTextColor color = switch (vipTier) {
                case "ASTRALDER" -> NamedTextColor.LIGHT_PURPLE;
                case "DONER" -> NamedTextColor.AQUA;
                default -> NamedTextColor.WHITE;
            };
            return messages.system(language, "P_7610", Component.text(name, color), Component.text("サーバー全体"),
                    Component.text(label), Component.text(decimal(multiplier)),
                    Component.text(EXPIRATION.format(expires)));
        }
    }

    static List<Activation> activations(JsonObject page, long after) {
        var events = new ArrayList<Activation>();
        for (var raw : page.getAsJsonArray("events")) {
            var row = raw.getAsJsonObject();
            long cursor = row.get("eventCursor").getAsLong();
            if (cursor <= after) continue;
            events.add(new Activation(cursor, value(row, "channelId"), value(row, "accountName"),
                    value(row, "vipTier"), value(row, "boostKind"), row.get("multiplier").getAsDouble(),
                    readTime(value(row, "expiresAt"))));
        }
        return events.stream().sorted(Comparator.comparingLong(Activation::cursor)).toList();
    }

    record Effect(double multiplier, Instant expires) {
        boolean activeAt(Instant now) { return Double.isFinite(multiplier) && multiplier > 1 && expires.isAfter(now); }

        long remainingMinutes(Instant now) {
            if (!activeAt(now)) return 0;
            var remaining = Duration.between(now, expires);
            long seconds = remaining.getSeconds();
            return seconds / 60 + (seconds % 60 == 0 && remaining.getNano() == 0 ? 0 : 1);
        }

        static Effect parse(JsonElement raw) {
            if (raw == null || raw.isJsonNull()) return null;
            JsonObject row = raw.getAsJsonObject();
            return new Effect(row.get("multiplier").getAsDouble(), readTime(value(row, "expiresAt")));
        }
    }

    record Channel(String id, Effect exp, Effect drop, List<Effect> expWindows, List<Effect> dropWindows) {
        Rates rates(Instant now) {
            var currentExp = currentExp(now);
            var currentDrop = currentDrop(now);
            return new Rates(currentExp == null ? 1 : currentExp.multiplier(), currentDrop == null ? 1 : currentDrop.multiplier());
        }

        Effect currentExp(Instant now) { return strongest(exp, expWindows, now); }
        Effect currentDrop(Instant now) { return strongest(drop, dropWindows, now); }

        private static Effect strongest(Effect baseline, List<Effect> windows, Instant now) {
            var best = baseline != null && baseline.activeAt(now) ? baseline : null;
            for (int i = 0; i < windows.size(); i++) {
                var next = windows.get(i);
                if (next.activeAt(now) && (best == null || next.multiplier() > best.multiplier()
                        || next.multiplier() == best.multiplier() && next.expires().isAfter(best.expires()))) best = next;
            }
            return best;
        }

        static Channel parse(JsonObject row) {
            String id = value(row, "channelId").toLowerCase(Locale.ROOT);
            return new Channel(id, Effect.parse(row.get("exp")), Effect.parse(row.get("drop")),
                    parseWindows(row.get("expWindows")), parseWindows(row.get("dropWindows")));
        }

        /** API の現サーバー1件＋旧64件を上限とする。古いAPIの単一効果も読める。 */
        private static List<Effect> parseWindows(JsonElement raw) {
            if (raw == null || raw.isJsonNull()) return List.of();
            if (!raw.isJsonArray() || raw.getAsJsonArray().size() > 65)
                throw new IllegalArgumentException("ブースト期間の形式または上限が不正です。");
            var windows = new ArrayList<Effect>();
            for (var entry : raw.getAsJsonArray()) {
                var effect = Effect.parse(entry);
                if (effect == null || !Double.isFinite(effect.multiplier())
                        || effect.multiplier() < 1.1 || effect.multiplier() > 2.0)
                    throw new IllegalArgumentException("ブースト期間の倍率が不正です。");
                windows.add(effect);
            }
            return List.copyOf(windows);
        }
    }

    record Snapshot(long cursor, Map<String, Channel> channels) {
        static Snapshot parse(JsonObject response) {
            var channels = new HashMap<String, Channel>();
            for (var raw : response.getAsJsonArray("channels")) {
                var channel = Channel.parse(raw.getAsJsonObject());
                channels.put(channel.id(), channel);
            }
            return new Snapshot(response.get("eventCursor").getAsLong(), Map.copyOf(channels));
        }
    }

    private static String value(JsonObject model, String key) {
        JsonElement value = model.get(key);
        return value == null || value.isJsonNull() ? "" : value.getAsString();
    }

    private static Instant readTime(String value) {
        try { return Instant.parse(value); }
        catch (DateTimeParseException legacy) { return LocalDateTime.parse(value).toInstant(ZoneOffset.UTC); }
    }

    private static String decimal(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }
}
