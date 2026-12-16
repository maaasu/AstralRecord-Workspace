package dev.astralrecord.server.feature.economy.mail;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** キャラクター宛メールの取得と、添付なしの既読更新を担当する。通信は呼び出し元のワーカーで実行する。 */
public final class MailService {
    @FunctionalInterface
    public interface Request {
        JsonElement request(String method, String relativePath, JsonObject body) throws IOException;
    }

    enum Filter {
        ALL("all"), UNREAD("unread"), READ("read");

        final String key;

        Filter(String key) {
            this.key = key;
        }

        Filter next() {
            return switch (this) {
                case ALL -> UNREAD;
                case UNREAD -> READ;
                case READ -> ALL;
            };
        }
    }

    record Reward(String id, int amount) {}

    public record ClaimReward(String itemId, String category, int amount, UUID instanceId) {}

    public record Entry(String id, String icon, String iconTexture, String title, String body,
                        String publishFrom, String publishTo, boolean read, boolean hasRewards,
                        boolean canClaimCurrency, boolean currencyClaimed, boolean receiveOnRead,
                        List<Reward> rewards, Optional<List<ClaimReward>> claimRewards) {
        public Entry {
            rewards = List.copyOf(rewards);
            claimRewards = claimRewards.map(List::copyOf);
        }

        Entry withRead() {
            return new Entry(id, icon, iconTexture, title, body, publishFrom, publishTo,
                    true, hasRewards, false, currencyClaimed, receiveOnRead, rewards, claimRewards);
        }

        boolean protectedAttachment() {
            // 通貨受取済みの応答は rewards から通貨を省くが、API は元の添付で PUT の可否を判定する。
            return hasRewards || canClaimCurrency || currencyClaimed;
        }
    }

    record Inbox(UUID accountId, Filter filter, List<Entry> entries) {
        Inbox {
            entries = List.copyOf(entries);
        }
    }

    record Visible(UUID accountId, Entry entry) {}

    record Detail(Entry entry, boolean readFailed) {}

    private final Request request;

    public MailService(Request request) {
        this.request = request;
    }

    Inbox load(UUID accountId, Filter filter) throws IOException {
        JsonElement raw = request.request("GET", "mail?account_id=" + accountId + "&filter=" + filter.key, null);
        if (raw == null || !raw.isJsonArray()) throw new IOException("メール一覧の応答形式が不正です");
        var entries = new ArrayList<Entry>();
        var seen = new HashSet<String>();
        for (var value : raw.getAsJsonArray()) {
            JsonObject row = object(value);
            if (bool(row, "isDeleted")) continue;
            Entry entry = parse(row);
            if (!seen.add(entry.id())) throw new IOException("メール一覧のIDが重複しています");
            entries.add(entry);
        }
        return new Inbox(accountId, filter, entries);
    }

    Visible findVisible(Inbox inbox, Entry displayed, UUID accountId, BooleanSupplier current)
            throws IOException {
        if (!inbox.accountId().equals(accountId) || !current.getAsBoolean() || !inbox.entries().contains(displayed)) {
            return null;
        }
        // 本文と既読対象には、現在もこのキャラクターの一覧で取得できる行だけを使う。
        Entry fresh = load(accountId, Filter.ALL).entries().stream()
                .filter(entry -> entry.id().equals(displayed.id()))
                .findFirst().orElse(null);
        return fresh != null && current.getAsBoolean() ? new Visible(accountId, fresh) : null;
    }

    Detail markVisibleRead(Visible mail, UUID updatedBy, BooleanSupplier current) {
        if (!current.getAsBoolean()) return null;
        Entry displayed = mail.entry();
        if (displayed.read() || displayed.protectedAttachment()) return new Detail(displayed, false);
        try {
            Entry saved = markRead(displayed, mail.accountId(), updatedBy);
            return saved == null ? null : new Detail(saved, false);
        } catch (IOException unavailable) {
            ServerExceptions.report("MailService#markVisibleRead", unavailable);
            return new Detail(displayed, true);
        }
    }

    private Entry markRead(Entry fresh, UUID accountId, UUID updatedBy) throws IOException {
        String id = fresh.id();
        JsonObject body = new JsonObject();
        body.addProperty("accountId", accountId.toString());
        body.addProperty("updatedBy", updatedBy.toString());
        String segment = URLEncoder.encode(id, StandardCharsets.UTF_8).replace("+", "%20");
        JsonObject saved = object(request.request("PUT", "mail/" + segment + "/read", body));
        if (!id.equals(string(saved, "id"))) throw new IOException("既読応答のメールIDが一致しません");
        if (bool(saved, "isDeleted")) return null;
        if (!bool(saved, "isRead")) throw new IOException("メールの既読を確認できません");
        // 応答では既読だけを確認し、本文にはキャラクターの一覧で再照合した行を使う。
        return fresh.withRead();
    }

    private static Entry parse(JsonObject row) throws IOException {
        JsonElement rewards = row.get("rewards");
        if (rewards == null || !rewards.isJsonArray()) throw new IOException("メールの添付情報が不正です");
        String id = string(row, "id");
        if (id.isBlank() || ".".equals(id) || "..".equals(id)) throw new IOException("メールIDが不正です");
        return new Entry(id, string(row, "icon"), optionalString(row, "iconTexture"), string(row, "title"),
                string(row, "body"), optionalString(row, "publishFrom"), optionalString(row, "publishTo"),
                bool(row, "isRead"), !rewards.getAsJsonArray().isEmpty(), bool(row, "canClaimCurrency"),
                bool(row, "currencyClaimed"), optionalBool(row, "receiveOnRead", true),
                displayRewards(rewards), claimRewards(rewards));
    }

    private static Optional<List<ClaimReward>> claimRewards(JsonElement rewards) {
        List<ClaimReward> result = new ArrayList<>();
        try {
            for (var element : rewards.getAsJsonArray()) {
                var reward = object(element);
                String itemId = string(reward, "itemId");
                var amount = reward.get("amount");
                if (itemId.isBlank() || amount == null || !amount.isJsonPrimitive()
                        || !amount.getAsJsonPrimitive().isNumber()) return Optional.empty();
                String instance = optionalString(reward, "instanceId");
                UUID instanceId = instance == null ? null : UUID.fromString(instance);
                if (instanceId != null && !instanceId.toString().equalsIgnoreCase(instance)) return Optional.empty();
                result.add(new ClaimReward(itemId, string(reward, "category"),
                        amount.getAsBigDecimal().intValueExact(), instanceId));
            }
            return Optional.of(result);
        } catch (IOException | IllegalArgumentException | ArithmeticException invalid) {
            // 添付形式が未対応または不正な場合は受取不可として扱い、一覧・本文の表示を継続する。
            return Optional.empty();
        }
    }

    private static List<Reward> displayRewards(JsonElement rewards) {
        List<Reward> result = new ArrayList<>();
        for (var element : rewards.getAsJsonArray()) {
            if (!(element instanceof JsonObject reward)) continue;
            try {
                var amount = reward.get("amount");
                if (amount == null || !amount.isJsonPrimitive() || !amount.getAsJsonPrimitive().isNumber()) continue;
                String id = string(reward, "itemId");
                if (!id.isBlank() && amount.getAsInt() > 0) result.add(new Reward(id, amount.getAsInt()));
            } catch (IOException | NumberFormatException invalid) {
                // 一覧と本文は保持し、表示できない添付は不明な報酬として扱う。
            }
        }
        return result;
    }

    private static JsonObject object(JsonElement value) throws IOException {
        if (value instanceof JsonObject row) return row;
        throw new IOException("メールの応答形式が不正です");
    }

    private static String optionalString(JsonObject row, String field) throws IOException {
        JsonElement value = row.get(field);
        return value == null || value.isJsonNull() ? null : string(row, field);
    }

    private static String string(JsonObject row, String field) throws IOException {
        JsonElement value = row.get(field);
        if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            return value.getAsString();
        }
        throw new IOException("メールの応答項目が不正です: " + field);
    }

    /** Paper と同じく、欠けた値と null は既定値として扱う。 */
    private static boolean optionalBool(JsonObject row, String field, boolean fallback) throws IOException {
        JsonElement value = row.get(field);
        return value == null || value.isJsonNull() ? fallback : bool(row, field);
    }

    private static boolean bool(JsonObject row, String field) throws IOException {
        JsonElement value = row.get(field);
        if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()) {
            return value.getAsBoolean();
        }
        throw new IOException("メールの応答項目が不正です: " + field);
    }
}
