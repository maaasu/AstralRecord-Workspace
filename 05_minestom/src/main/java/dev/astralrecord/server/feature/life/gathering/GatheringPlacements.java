package dev.astralrecord.server.feature.life.gathering;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** Paper の gathering_spawners.yml と同じワールド名・ブロック座標を保存する。 */
final class GatheringPlacements {
    record Site(String world, int x, int y, int z) {
        static Site at(String world, Point point) {
            return new Site(world, point.blockX(), point.blockY(), point.blockZ());
        }

        Pos center() {
            return new Pos(x + 0.5, y, z + 0.5);
        }
    }

    private final Path file;

    GatheringPlacements(Path directory) {
        file = directory.resolve("gathering_spawners.yml");
    }

    Map<Site, String> read() throws IOException {
        if (Files.notExists(file)) return new LinkedHashMap<>();
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        try (var reader = Files.newBufferedReader(file)) {
            Object loaded = new Yaml(new SafeConstructor(options)).load(reader);
            if (!(loaded instanceof Map<?, ?> root) || !(root.get("spawners") instanceof List<?> rows))
                throw new IllegalArgumentException("spawners 配列がありません");
            Map<Site, String> result = new LinkedHashMap<>();
            for (Object entry : rows) {
                if (!(entry instanceof Map<?, ?> row)) throw new IllegalArgumentException("配置行が不正です");
                var site = new Site(requiredText(row.get("world")), coordinate(row.get("x")),
                        coordinate(row.get("y")), coordinate(row.get("z")));
                if (result.putIfAbsent(site, requiredText(row.get("id"))) != null)
                    throw new IllegalArgumentException("同じ座標に採集スポナーが重複しています " + site);
            }
            return result;
        } catch (RuntimeException invalid) {
            throw new IOException("採集スポナー配置の形式が不正です " + file, invalid);
        }
    }

    void write(Map<Site, String> placements) throws IOException {
        List<Map<String, Object>> rows = new ArrayList<>();
        placements.forEach((site, id) -> {
            var row = new LinkedHashMap<String, Object>();
            row.put("id", id);
            row.put("world", site.world());
            row.put("x", site.x());
            row.put("y", site.y());
            row.put("z", site.z());
            rows.add(row);
        });
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), "gathering-spawners-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temporary)) {
                new Yaml(options).dump(Map.of("spawners", rows), writer);
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static String requiredText(Object value) {
        if (!(value instanceof String text) || text.isBlank())
            throw new IllegalArgumentException("ID またはワールド名が空です");
        return text;
    }

    private static int coordinate(Object value) {
        if (value == null) throw new IllegalArgumentException("配置座標がありません");
        return new BigDecimal(value.toString()).intValueExact();
    }
}
