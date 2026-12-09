package dev.astralrecord.server.feature.combat.dummy;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minestom.server.coordinate.Pos;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** Paper 版の training-dummies.yml を読み書きする。 */
final class TrainingDummyStore {
    static final double MAX_HEALTH = Integer.MAX_VALUE;
    record Definition(String id, String world, Pos position, double defense, double magicDefense,
                      boolean shield, double shieldMax, long recoveryTicks) {
        Definition {
            defense = Math.max(0d, defense);
            magicDefense = Math.max(0d, magicDefense);
            shieldMax = Math.max(0d, shieldMax);
            recoveryTicks = Math.max(20L, recoveryTicks);
        }
    }

    private final Path file;

    TrainingDummyStore(Path file) {
        this.file = file;
    }

    Map<String, Definition> load() throws IOException {
        if (Files.notExists(file)) return Map.of();
        try (var reader = Files.newBufferedReader(file)) {
            var options = new LoaderOptions();
            options.setAllowDuplicateKeys(false);
            Object root = new Yaml(new SafeConstructor(options)).load(reader);
            if (root == null) return Map.of();
            if (!(root instanceof Map<?, ?> yaml)
                    || yaml.containsKey("version") && numeric(yaml, "version", 1d) != 1d
                    || !(yaml.get("dummies") instanceof List<?> entries)) {
                throw new IOException("training-dummies.yml の定義形式が不正です");
            }
            Map<String, Definition> definitions = new LinkedHashMap<>();
            for (Object entry : entries) {
                if (!(entry instanceof Map<?, ?> row)) continue;
                String name = text(row, "id");
                String world = text(row, "world");
                // Paper の読込と同様に、識別できない行は読み飛ばす。
                if (name.isEmpty() || world.isEmpty()) continue;
                String id = normalize(name);
                var position = new Pos(numeric(row, "x", 0d), numeric(row, "y", 0d),
                        numeric(row, "z", 0d), (float) numeric(row, "yaw", 0d), 0);
                if (!validId(id) || !Float.isFinite(position.yaw())) throw new IOException("カカシ配置の ID または角度が不正です");
                var definition = new Definition(id, world, position, numeric(row, "defense", 0d),
                        numeric(row, "magicDefense", 0d), Boolean.TRUE.equals(row.get("shieldEnabled")),
                        numeric(row, "shieldMax", 10d), (long) numeric(row, "recoveryIntervalTicks", 40d));
                if (definitions.putIfAbsent(id, definition) != null) {
                    throw new IOException("カカシ配置の ID が重複しています " + id);
                }
            }
            return Collections.unmodifiableMap(definitions);
        } catch (RuntimeException invalid) {
            throw new IOException("training-dummies.yml を読み込めません", invalid);
        }
    }

    void save(Iterable<Definition> definitions) throws IOException {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Definition definition : definitions) {
            Pos pos = definition.position();
            var row = new LinkedHashMap<String, Object>();
            row.put("id", definition.id());
            row.put("world", definition.world());
            row.put("x", pos.x());
            row.put("y", pos.y());
            row.put("z", pos.z());
            row.put("yaw", pos.yaw());
            row.put("maxHealth", MAX_HEALTH);
            row.put("defense", definition.defense());
            row.put("magicDefense", definition.magicDefense());
            row.put("shieldEnabled", definition.shield());
            row.put("shieldMax", definition.shieldMax());
            row.put("recoveryIntervalTicks", definition.recoveryTicks());
            rows.add(row);
        }

        var root = new LinkedHashMap<String, Object>();
        root.put("version", 1);
        root.put("dummies", rows);
        var options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), "training-dummies-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temporary)) {
                new Yaml(options).dump(root, writer);
            }
            try {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static String normalize(String id) {
        return id.strip().toLowerCase(Locale.ROOT);
    }

    static boolean validId(String id) {
        return !id.isEmpty() && id.codePoints().noneMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c));
    }

    private static String text(Map<?, ?> row, String key) {
        Object value = row.get(key);
        return value == null ? "" : value.toString().strip();
    }

    private static double numeric(Map<?, ?> row, String key, double fallback) throws IOException {
        Object value = row.get(key);
        if (value == null) return fallback;
        if (value instanceof Number number && Double.isFinite(number.doubleValue())) return number.doubleValue();
        throw new IOException("カカシ配置の " + key + " が数値ではありません");
    }
}
