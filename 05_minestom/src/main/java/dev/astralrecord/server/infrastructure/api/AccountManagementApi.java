package dev.astralrecord.server.infrastructure.api;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** ユーザーの選択状態と、管理操作の保存契約を共有 API に結び付けます。 */
public final class AccountManagementApi {
    public static final UUID SYSTEM_USER = new UUID(0, 0);
    public static final int PLAYER_MODE = 0;
    public static final int ADMIN_MODE = 2;

    public record User(UUID id, String mcid, UUID selectedAccount) {}
    public record Account(UUID id, UUID owner, String name, int slot, int mode, boolean active) {}
    public record Deletion(int slot, UUID selectedAccount, boolean createdReplacement) {}

    private final AstralApi api;

    public AccountManagementApi(AstralApi api) {
        this.api = api;
    }

    /** 初回参加、または選択先が失われたユーザーの選択を確定します。 */
    public void ensureSelected(UUID userId, String mcid) throws IOException {
        var user = user(userId);
        if (user == null) throw new IOException("キャラクターの所有者が見つかりません");
        var current = accounts(userId);
        if (current.stream().anyMatch(account -> account.id().equals(user.selectedAccount()))) return;
        var candidate = current.stream()
                .min(Comparator.comparing((Account account) -> !account.active()).thenComparingInt(Account::slot))
                .orElse(null);
        if (candidate == null) {
            try {
                candidate = create(userId, mcid, 0, SYSTEM_USER);
            } catch (IOException failure) {
                // 同時初期化や応答が途切れた場合は、固定スロットの作成結果を確認します。
                candidate = accounts(userId).stream().filter(account -> account.slot() == 0).findFirst().orElse(null);
                if (candidate == null) throw failure;
            }
        }
        select(candidate, SYSTEM_USER);
    }

    public User user(UUID id) throws IOException {
        User user = parseUser(request("GET", "User/" + id, null, true));
        if (user != null && !id.equals(user.id())) throw new IOException("ユーザーの UUID が一致しません");
        return user;
    }

    public User userByName(String mcid) throws IOException {
        if (mcid.isBlank() || mcid.equals(".") || mcid.equals("..")) return null;
        User user = parseUser(request("GET", "User/mcid/" + encode(mcid), null, true));
        if (user != null && !mcid.equalsIgnoreCase(user.mcid())) throw new IOException("ユーザーの名前が一致しません");
        return user;
    }

    public List<Account> accounts(UUID userId) throws IOException {
        try {
            var accounts = new ArrayList<Account>();
            for (var value : request("GET", "Account?user_id=" + userId, null, false).getAsJsonArray()) {
                var account = parseAccount(value);
                if (account != null) accounts.add(requireAccount(account, null, userId));
            }
            return List.copyOf(accounts);
        } catch (RuntimeException malformed) {
            throw new IOException("キャラクター一覧の形式が不正です", malformed);
        }
    }

    public Account account(UUID id) throws IOException {
        return requireAccount(parseAccount(request("GET", "Account/" + id, null, true)), id, null);
    }

    public Account selected(User user) throws IOException {
        var accounts = accounts(user.id());
        var selected = accounts.stream().filter(account -> account.id().equals(user.selectedAccount())).findFirst();
        return selected.orElseGet(() -> accounts.stream().filter(Account::active)
                .min(Comparator.comparingInt(Account::slot)).orElse(null));
    }

    /** 名前または UUID による全体検索、省略時の MCID からの選択中照会に対応します。 */
    public Account resolve(String selector, String owner) throws IOException {
        String query = selector == null ? "user_mcid=" + encode(owner) : "selector=" + encode(selector)
                + (owner == null ? "" : "&user_mcid=" + encode(owner));
        return parseAccount(request("GET", "Account/resolve?" + query, null, true));
    }

    public Account create(UUID userId, String name, Integer slot, UUID actor) throws IOException {
        var body = actor("createdBy", actor);
        body.addProperty("userId", userId.toString());
        body.addProperty("accountName", name);
        body.addProperty("mode", PLAYER_MODE);
        if (slot != null) body.addProperty("slotIndex", slot);
        var account = requireAccount(parseAccount(request("POST", "Account", body, false)), null, userId);
        if (account == null || account.mode() != PLAYER_MODE || slot != null && account.slot() != slot) {
            throw new IOException("キャラクター作成結果が一致しません");
        }
        return account;
    }

    public Account select(Account account, UUID actor) throws IOException {
        var body = actor("updatedBy", actor);
        body.addProperty("isActive", true);
        var saved = update(account, body);
        if (!saved.active()) throw new IOException("キャラクターの選択結果が一致しません");
        return saved;
    }

    public Account rename(Account account, String name, UUID actor) throws IOException {
        var body = actor("updatedBy", actor);
        body.addProperty("accountName", name);
        var saved = update(account, body);
        if (!saved.name().equals(name) && !saved.name().equals("." + name)) {
            throw new IOException("キャラクターの名前変更結果が一致しません");
        }
        return saved;
    }

    public Account mode(Account account, int mode, UUID actor) throws IOException {
        var body = actor("updatedBy", actor);
        body.addProperty("mode", mode);
        var saved = update(account, body);
        if (saved.mode() != mode) throw new IOException("キャラクターモードの更新結果が一致しません");
        return saved;
    }

    public Deletion delete(Account account, UUID actor) throws IOException {
        var result = request("DELETE", "Account/" + account.id(), actor("deletedBy", actor), false);
        try {
            var object = result.getAsJsonObject();
            if (!account.owner().equals(uuid(object, "userId")) || !account.id().equals(uuid(object, "deletedAccountId"))
                    || object.get("deletedSlotIndex").getAsInt() != account.slot()) {
                throw new IOException("キャラクター削除結果が一致しません");
            }
            return new Deletion(account.slot(), uuid(object, "selectedAccountId"), object.get("createdReplacement").getAsBoolean());
        } catch (RuntimeException malformed) {
            throw new IOException("キャラクター削除結果の形式が不正です", malformed);
        }
    }

    public Account clone(Account source, UUID owner, int slot, UUID expected, UUID actor) throws IOException {
        var body = actor("createdBy", actor);
        body.addProperty("targetUserId", owner.toString());
        body.addProperty("targetSlotIndex", slot);
        body.addProperty("overwrite", expected != null);
        if (expected != null) body.addProperty("expectedTargetAccountId", expected.toString());
        var result = request("POST", "Account/" + source.id() + "/clone", body, false);
        try {
            var object = result.getAsJsonObject();
            var account = requireAccount(parseAccount(object.get("account")), null, owner);
            if (account == null || account.slot() != slot || account.id().equals(source.id())
                    || account.id().equals(expected)
                    || !Objects.equals(expected, optionalUuid(object, "replacedAccountId"))) {
                throw new IOException("キャラクター複製結果が一致しません");
            }
            return account;
        } catch (RuntimeException malformed) {
            throw new IOException("キャラクター複製結果の形式が不正です", malformed);
        }
    }

    private Account update(Account account, JsonObject body) throws IOException {
        var saved = requireAccount(parseAccount(request("PUT", "Account/" + account.id(), body, false)),
                account.id(), account.owner());
        if (saved == null || saved.slot() != account.slot()) throw new IOException("キャラクターの更新結果が一致しません");
        return saved;
    }

    private JsonElement request(String method, String path, JsonObject body, boolean allowMissing) throws IOException {
        return api.managementRequest(method, path, body, allowMissing, Map.of());
    }

    private static User parseUser(JsonElement result) throws IOException {
        if (result == null) return null;
        try {
            var object = result.getAsJsonObject();
            if (object.get("isDeleted").getAsBoolean()) return null;
            return new User(uuid(object, "uuid"), object.get("mcid").getAsString(), optionalUuid(object, "accountId"));
        } catch (RuntimeException malformed) {
            throw new IOException("ユーザー情報の形式が不正です", malformed);
        }
    }

    private static Account parseAccount(JsonElement result) throws IOException {
        if (result == null) return null;
        try {
            var object = result.getAsJsonObject();
            if (object.get("isDeleted").getAsBoolean()) return null;
            int slot = integer(object, "slotIndex");
            int mode = integer(object, "mode");
            if (slot < 0 || slot > 99 || mode != PLAYER_MODE && mode != ADMIN_MODE) {
                throw new IOException("キャラクターのスロットまたはモードが不正です");
            }
            return new Account(uuid(object, "uuid"), uuid(object, "userId"), object.get("accountName").getAsString(),
                    slot, mode, object.get("isActive").getAsBoolean());
        } catch (RuntimeException malformed) {
            throw new IOException("キャラクター情報の形式が不正です", malformed);
        }
    }

    private static Account requireAccount(Account account, UUID id, UUID owner) throws IOException {
        if (account != null && (id != null && !id.equals(account.id()) || owner != null && !owner.equals(account.owner()))) {
            throw new IOException("キャラクターの ID または所有者が一致しません");
        }
        return account;
    }

    private static UUID uuid(JsonObject object, String key) {
        return UUID.fromString(object.get(key).getAsString());
    }

    private static int integer(JsonObject object, String key) {
        var value = object.getAsJsonPrimitive(key);
        if (!value.isNumber()) throw new NumberFormatException(key);
        return Integer.parseInt(value.getAsString());
    }

    private static UUID optionalUuid(JsonObject object, String key) {
        var value = object.get(key);
        return value == null || value.isJsonNull() ? null : UUID.fromString(value.getAsString());
    }

    private static JsonObject actor(String property, UUID actor) {
        var result = new JsonObject();
        result.addProperty(property, actor.toString());
        return result;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
