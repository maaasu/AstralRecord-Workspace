package dev.astralrecord.server.feature.account.user;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

/** Paper の設定キーを引き継ぎ、ローカル許可リストを原子的に保存する。 */
final class UserAccessSettings {
    private record Whitelist(boolean enabled, Set<UUID> users) {}

    private final Path file;
    private final Map<String, Object> original;
    private final boolean managed;
    private final Set<UUID> debugUsers;
    private final String moderationKey;
    private volatile Whitelist whitelist;

    UserAccessSettings(Path serverRoot) throws IOException {
        file = serverRoot.resolve("config/user-management.yml");
        original = read(file);
        var plugin = section(original, "plugin");
        var network = section(original, "network");
        var api = section(original, "api");
        managed = flag(network, "enabled", true);
        debugUsers = uuids(plugin, "debugUsers");
        moderationKey = string(api, "networkModerationKey");
        whitelist = new Whitelist(flag(plugin, "whitelistEnabled", false), uuids(plugin, "whitelistUsers"));
    }

    boolean managed() {
        return managed;
    }

    String moderationKey() {
        return moderationKey;
    }

    boolean isDebugUser(UUID id) {
        return debugUsers.contains(id);
    }

    boolean allowsLocally(UUID id) {
        Whitelist current = whitelist;
        return !current.enabled() || current.users().contains(id) || isDebugUser(id);
    }

    synchronized boolean setEnabled(Boolean enabled) throws IOException {
        Whitelist current = whitelist;
        boolean next = enabled == null ? !current.enabled() : enabled;
        if (next != current.enabled()) persist(new Whitelist(next, current.users()));
        return next;
    }

    synchronized void setUser(UUID id, boolean add) throws IOException {
        Whitelist current = whitelist;
        var users = new HashSet<>(current.users());
        boolean changed = add ? users.add(id) : users.remove(id);
        if (changed) persist(new Whitelist(current.enabled(), Set.copyOf(users)));
    }

    private void persist(Whitelist updated) throws IOException {
        if (managed) throw new IOException("中央管理中のホワイトリストは変更できません。");
        var copy = new LinkedHashMap<>(original);
        var plugin = section(copy, "plugin");
        plugin.put("whitelistEnabled", updated.enabled());
        plugin.put("whitelistUsers", updated.users().stream().map(UUID::toString).sorted().toList());
        copy.put("plugin", plugin);
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), "user-management-", ".tmp");
        try {
            var options = new DumperOptions();
            options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
            try (var writer = Files.newBufferedWriter(temp)) {
                new Yaml(options).dump(copy, writer);
            }
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            whitelist = updated;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static Map<String, Object> read(Path path) throws IOException {
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(0);
        try (var reader = Files.newBufferedReader(path)) {
            Object document = new Yaml(new SafeConstructor(options)).load(reader);
            return document == null ? new LinkedHashMap<>() : mapping(document, path.getFileName().toString());
        } catch (NoSuchFileException absent) {
            return new LinkedHashMap<>();
        } catch (YAMLException invalid) {
            throw new IOException("user-management.yml の YAML 形式が不正です。");
        }
    }

    private static Map<String, Object> section(Map<String, Object> map, String name) throws IOException {
        return map.containsKey(name) ? mapping(map.get(name), name) : new LinkedHashMap<>();
    }

    private static Map<String, Object> mapping(Object value, String name) throws IOException {
        if (!(value instanceof Map<?, ?> map)) throw invalidSetting(name);
        var result = new LinkedHashMap<String, Object>();
        for (var entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String key)) throw invalidSetting(name);
            result.put(key, entry.getValue());
        }
        return result;
    }

    private static boolean flag(Map<String, Object> map, String name, boolean defaultValue) throws IOException {
        if (!map.containsKey(name)) return defaultValue;
        if (map.get(name) instanceof Boolean value) return value;
        throw invalidSetting(name);
    }

    private static String string(Map<String, Object> map, String name) throws IOException {
        if (!map.containsKey(name)) return "";
        if (map.get(name) instanceof String value) return value;
        throw invalidSetting(name);
    }

    private static Set<UUID> uuids(Map<String, Object> map, String name) throws IOException {
        if (!map.containsKey(name)) return Set.of();
        if (!(map.get(name) instanceof List<?> values)) throw invalidSetting(name);
        var result = new ArrayList<UUID>();
        for (Object value : values) {
            if (!(value instanceof String text)) throw invalidSetting(name);
            try {
                UUID uuid = UUID.fromString(text);
                if (!uuid.toString().equalsIgnoreCase(text)) throw invalidSetting(name);
                result.add(uuid);
            } catch (IllegalArgumentException invalid) {
                throw invalidSetting(name);
            }
        }
        return Set.copyOf(result);
    }

    private static IOException invalidSetting(String key) {
        return new IOException("user-management.yml の " + key + " を確認してください。");
    }
}
