package dev.astralrecord.server.feature.account.user;

import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.api.UserManagementApi;
import dev.astralrecord.server.infrastructure.api.UserManagementApi.Admission;
import dev.astralrecord.server.infrastructure.api.UserManagementApi.User;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Path;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;

/** 接続可否、ユーザー登録、運営権限と参加制御の変更を扱う。 */
public final class UserAccess {
    private static final int ADMIN_LEVEL = 99;
    private static final Role UNAUTHORIZED = new Role(false, false);
    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");
    private final UserManagementApi users;
    private final UserAccessSettings settings;
    private final MessageCatalog messages;
    private final Clock clock;
    // 接続時と実行時に確認した権限を、通信を待たないコマンド補完にだけ使う。
    private final ConcurrentHashMap<UUID, RoleState> suggestionRoles = new ConcurrentHashMap<>();

    private record Role(boolean admin, boolean debug) {}
    private static final class RoleState {
        volatile Role visible = UNAUTHORIZED;
    }

    public record BanWindow(long days, Instant expiry) {
        public static BanWindow indefinite() {
            return new BanWindow(0, null);
        }
    }

    public UserAccess(Path root, AstralApi api) throws IOException {
        this(root, new UserManagementApi(api), Clock.systemDefaultZone());
    }

    UserAccess(Path root, UserManagementApi users, Clock clock) throws IOException {
        this.users = users;
        this.clock = clock;
        settings = new UserAccessSettings(root);
        messages = MessageCatalog.load(root, "user-management", "P_5307", "P_5313", "P_7112",
                "user_access_channel", "user_access_vip", "user_access_editing");
    }

    /** サーバーtick外で判定し、許可した接続の登録名・最終参加日時・IPだけを書き込む。 */
    public Component admit(UUID userId, String mcid, InetAddress ip) throws IOException {
        RoleState state = roleState(userId);
        synchronized (state) {
            if (suggestionRoles.get(userId) != state) return unavailable();
            boolean admitted = false;
            try {
                Component denied = admit(userId, mcid, ip, state);
                admitted = denied == null;
                return denied;
            } finally {
                if (!admitted) suggestionRoles.remove(userId, state);
            }
        }
    }

    private Component admit(UUID userId, String mcid, InetAddress ip, RoleState state) throws IOException {
        Role role;
        boolean registered;
        if (settings.managed()) {
            Admission admission = users.admission(userId);
            String denial = denial(admission);
            if (denial != null) return gameMessage("ja", denial);
            registered = admission.registered();
            role = networkRole(admission);
        } else {
            if (!settings.allowsLocally(userId)) return gameMessage("ja", "P_7112");
            User user = users.findUser(userId);
            if (user != null && user.bannedAt(LocalDateTime.now(clock))) return banDisconnect();
            registered = user != null;
            role = UNAUTHORIZED;
        }

        String globalIp = ip == null ? "" : ip.getHostAddress();
        LocalDateTime now = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
        User updated;
        if (registered) {
            updated = users.recordJoin(userId, mcid, globalIp, now);
        } else {
            try {
                updated = users.register(userId, mcid, globalIp, now);
            } catch (AstralApi.SnapshotConflict alreadyRegistered) {
                // 初参加が並行した場合、既存行へ参加情報だけを書き込む。
                updated = users.recordJoin(userId, mcid, globalIp, now);
            }
        }
        if (updated == null || !updated.mcid().equals(mcid)) return unavailable();
        if (!settings.managed()) {
            if (updated.bannedAt(LocalDateTime.now(clock))) return banDisconnect();
            if (!settings.allowsLocally(userId)) return gameMessage("ja", "P_7112");
            role = localRole(updated);
        }
        publishRole(userId, state, role);
        return null;
    }

    private static String denial(Admission admission) {
        if (!admission.settingsInitialized() || !admission.channelKnown()) return "user_access_channel";
        if (admission.admitted()) return null;
        String reason = admission.denyReason();
        if (reason == null) return "P_5313";
        return switch (reason) {
            case "banned" -> "P_5307";
            case "not_whitelisted" -> "P_7112";
            case "vip_required" -> "user_access_vip";
            case "player_editing" -> "user_access_editing";
            default -> "P_5313";
        };
    }

    /** 管理権限の最新値をサーバーtick外で確認する。 */
    public boolean isAdministrator(UUID userId) throws IOException {
        return refreshRole(userId).admin();
    }

    public boolean canChangePermission(UUID userId) throws IOException {
        Role role = refreshRole(userId);
        return role.admin() || role.debug();
    }

    private Role refreshRole(UUID userId) throws IOException {
        RoleState state = roleState(userId);
        synchronized (state) {
            if (suggestionRoles.get(userId) != state) return UNAUTHORIZED;
            Role role;
            try {
                if (settings.managed()) {
                    Admission admission = users.admission(userId);
                    role = denial(admission) == null && admission.registered() ? networkRole(admission) : UNAUTHORIZED;
                } else {
                    User user = users.findUser(userId);
                    role = user == null || user.bannedAt(LocalDateTime.now(clock)) || !settings.allowsLocally(userId)
                            ? UNAUTHORIZED : localRole(user);
                }
            } catch (IOException | RuntimeException failure) {
                publishRole(userId, state, UNAUTHORIZED);
                throw failure;
            }
            return publishRole(userId, state, role) ? role : UNAUTHORIZED;
        }
    }

    private RoleState roleState(UUID userId) {
        return suggestionRoles.computeIfAbsent(userId, id -> new RoleState());
    }

    private boolean publishRole(UUID userId, RoleState state, Role role) {
        // 権限変更や再接続で破棄された照会結果は、別の接続の権限に反映しない。
        return suggestionRoles.computeIfPresent(userId, (id, current) -> {
            if (current == state) current.visible = role;
            return current;
        }) == state;
    }

    private static Role networkRole(Admission admission) {
        return new Role(admission.permission() >= ADMIN_LEVEL, admission.debugUser());
    }

    private Role localRole(User user) {
        boolean debug = settings.isDebugUser(user.uuid());
        try {
            return new Role(user.permission() >= ADMIN_LEVEL || users.isNetworkAuthority(user.uuid()), debug);
        } catch (IOException unavailable) {
            return new Role(false, debug);
        }
    }

    public boolean maySuggest(UUID userId, boolean permissionCommand) {
        RoleState current = suggestionRoles.get(userId);
        if (current == null) return false;
        Role role = current.visible;
        return role.admin() || permissionCommand && role.debug();
    }

    public void forget(UUID userId) {
        suggestionRoles.remove(userId);
    }

    public User findByMcid(String mcid) throws IOException {
        return users.findByMcid(mcid);
    }

    public List<String> suggestMcids(String prefix) throws IOException {
        return users.suggestMcids(prefix);
    }

    public User setPermission(UUID id, int permission, UUID actor) throws IOException {
        try {
            return users.setPermission(id, permission, actor);
        } finally {
            forget(id);
        }
    }

    public static Integer parsePermission(String permission) {
        if ("PLAYER".equalsIgnoreCase(permission)) return 0;
        if ("ADMIN".equalsIgnoreCase(permission)) return ADMIN_LEVEL;
        try {
            int value = Integer.parseInt(permission);
            return value == 0 || value == ADMIN_LEVEL ? value : null;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    public BanWindow temporaryBan(String days) {
        try {
            long count = Long.parseLong(days);
            if (count <= 0) return null;
            Instant expiry = clock.instant().truncatedTo(ChronoUnit.SECONDS).plus(count, ChronoUnit.DAYS);
            // 既存 API の DateTime と DateTimeOffset が表現できる期限を使う。
            if (LocalDateTime.ofInstant(expiry, clock.getZone()).getYear() > 9999
                    || LocalDateTime.ofInstant(expiry, java.time.ZoneOffset.UTC).getYear() > 9999) return null;
            return new BanWindow(count, expiry);
        } catch (ArithmeticException | DateTimeException | NumberFormatException invalid) {
            return null;
        }
    }

    public boolean ban(UUID id, BanWindow period, UUID actor) throws IOException {
        try {
            return settings.managed()
                    ? users.setNetworkBan(id, period.expiry(), actor, settings.moderationKey()) != null
                    : users.setLegacyBan(id, period.expiry() == null ? null
                            : LocalDateTime.ofInstant(period.expiry(), clock.getZone()), actor) != null;
        } finally {
            forget(id);
        }
    }

    public String displayExpiry(BanWindow period) {
        return DISPLAY_TIME.format(LocalDateTime.ofInstant(period.expiry(), clock.getZone()));
    }

    public boolean managed() {
        return settings.managed();
    }

    public boolean allowsLocally(UUID id) {
        return settings.managed() || settings.allowsLocally(id);
    }

    public boolean setWhitelistEnabled(Boolean enabled) throws IOException {
        return settings.setEnabled(enabled);
    }

    public void setWhitelistUser(UUID id, boolean add) throws IOException {
        settings.setUser(id, add);
    }

    public Component unavailable() {
        return gameMessage("ja", "P_5313");
    }

    public Component banDisconnect() {
        return gameMessage("ja", "P_5307");
    }

    public Component maintenanceDisconnect() {
        return gameMessage("ja", "P_7113");
    }

    public Component gameMessage(String language, String key, Component... values) {
        return messages.component(language, key, values);
    }
}
