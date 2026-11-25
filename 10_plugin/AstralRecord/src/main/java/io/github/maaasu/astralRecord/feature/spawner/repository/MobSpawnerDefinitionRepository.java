package io.github.maaasu.astralRecord.feature.spawner.repository;

import io.github.maaasu.astralRecord.feature.spawner.model.MobSpawnerDefinition;
import io.github.maaasu.astralRecord.feature.spawner.model.MobSpawnerEntry;
import io.github.maaasu.astralRecord.feature.spawner.model.MobSpawnerTimeOfDay;
import io.github.maaasu.astralRecord.feature.spawner.model.MobSpawnerTimeWindow;
import io.github.maaasu.astralRecord.infrastructure.api.RuntimeFilebaseRepository;
import io.github.maaasu.astralRecord.infrastructure.api.RuntimeFilebaseSnapshot;
import io.github.maaasu.astralRecord.infrastructure.api.LocalMasterOverlay;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import io.github.maaasu.astralRecord.infrastructure.util.MaterialNameResolver;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * filebase の Mob スポナー定義を読み込むリポジトリです。
 */
public class MobSpawnerDefinitionRepository {

    private static final String RELATIVE_PATH = "41.features.mob.spawner";
    private final LocalMasterOverlay localOverlay;

    public MobSpawnerDefinitionRepository() { this(null); }

    public MobSpawnerDefinitionRepository(@Nullable LocalMasterOverlay localOverlay) {
        this.localOverlay = localOverlay;
    }

    /**
     * すべてのスポナー定義を読み込みます。
     *
     * @return 読み込めたスポナー定義一覧
     */
    @NotNull
    public List<MobSpawnerDefinition> findAll() {
        List<MobSpawnerDefinition> result = new ArrayList<>();
        for (RuntimeFilebaseSnapshot.Entry entry : RuntimeFilebaseRepository.getInstance()
                .currentSnapshot().files(RELATIVE_PATH)) {
            if (!entry.name().endsWith(".yml") || entry.name().endsWith("定義.yml")
                    || !isDirectChild(entry.path())) {
                continue;
            }
            MobSpawnerDefinition definition = parse(entry.yaml(), entry.path());
            if (definition != null) {
                result.add(definition);
            }
        }
        if (localOverlay == null || localOverlay.currentSnapshot().spawners().isEmpty()) return result;
        Map<String, MobSpawnerDefinition> localDefinitions = new LinkedHashMap<>();
        for (var local : localOverlay.currentSnapshot().spawners().entrySet()) {
            var source = local.getValue();
            MobSpawnerDefinition definition = parse(
                    LocalMasterOverlay.parseYaml(source.content(), source.path()), source.path());
            if (definition == null || !local.getKey().equals(definition.id())) {
                throw new IllegalStateException("Invalid local mob spawner: " + source.path());
            }
            localDefinitions.put(local.getKey(), definition);
        }
        return LocalMasterOverlay.mergeById(result, localDefinitions, MobSpawnerDefinition::id);
    }

    /**
     * 対象マスタディレクトリ直下のファイルか確認します。
     *
     * @param path filebase からの相対パス
     * @return 対象ディレクトリ直下なら真
     */
    private boolean isDirectChild(@NotNull String path) {
        return path.substring(RELATIVE_PATH.length() + 1).indexOf('/') < 0;
    }

    /**
     * YAML からスポナー定義を構築します。地域は任意項目として読み込みます。
     *
     * @param yaml 読み込み対象 YAML
     * @param path 読み込み元の相対パス
     * @return スポナー定義。ID、接地条件、または Mob の昼夜条件が不正な場合は {@code null}
     */
    @Nullable
    private MobSpawnerDefinition parse(@NotNull YamlConfiguration yaml, @NotNull String path) {
        String id = yaml.getString("id");
        if (id == null || id.isBlank()) {
            return null;
        }

        Set<Material> groundMaterials = parseGroundMaterials(yaml.get("spawnGroundMaterials"));
        if (groundMaterials == null) {
            Logger.log(LogId.W_5709, path, id);
            return null;
        }

        List<MobSpawnerEntry> spawnMobs = parseSpawnMobs(yaml);
        if (spawnMobs == null) {
            Logger.log(LogId.W_5710, path, id);
            return null;
        }

        return new MobSpawnerDefinition(
                id,
                yaml.getString("region"),
                yaml.getDouble("radiusMeters", 16.0D),
                groundMaterials,
                spawnMobs,
                parseTimeWindows(yaml),
                resolveMaterial(yaml.getString("itemMaterial")),
                yaml.getLong("spawnIntervalTicks", 100L),
                yaml.getDouble("spawnChancePercent", 100.0D),
                yaml.getInt("spawnLimit.maxAlivePerSpawner", 8),
                yaml.getInt("spawnLimit.maxAlivePerMob", 0),
                yaml.getInt("spawnLimit.maxNearbyMobs", 18),
                yaml.getInt("spawnLimit.spawnPerPlayer", 1)
        );
    }

    /** 未指定は制限なし。不正な指定があれば定義の読み込みを見送ります。 */
    @Nullable
    private Set<Material> parseGroundMaterials(@Nullable Object raw) {
        if (raw == null) {
            return Set.of();
        }
        if (!(raw instanceof List<?> values)) {
            return null;
        }
        Set<Material> materials = EnumSet.noneOf(Material.class);
        for (Object value : values) {
            if (!(value instanceof String name)) {
                return null;
            }
            Material material = MaterialNameResolver.match(name);
            if (material == null || !material.isSolid() || Tag.LEAVES.isTagged(material)) {
                return null;
            }
            materials.add(material);
        }
        return materials;
    }

    /**
     * 出現対象を読み込みます。昼夜条件は省略可能で、指定時は列挙値と完全に一致する必要があります。
     *
     * @param yaml 読み込み対象 YAML
     * @return 出現対象一覧。昼夜条件の型または値が不正な場合は {@code null}
     */
    @Nullable
    private List<MobSpawnerEntry> parseSpawnMobs(@NotNull YamlConfiguration yaml) {
        List<MobSpawnerEntry> entries = new ArrayList<>();
        for (var map : yaml.getMapList("spawnMobs")) {
            Object rawMob = map.get("mobId");
            if (rawMob == null) {
                continue;
            }
            String mobId = stripPrefix(rawMob.toString());
            if (mobId.isBlank()) {
                continue;
            }
            int weight = parseInt(map.get("weight"), 1);
            Integer level = parseNullableInt(map.get("level"));
            MobSpawnerTimeOfDay timeOfDay = null;
            if (map.containsKey("timeOfDay")) {
                if (!(map.get("timeOfDay") instanceof String name)) {
                    return null;
                }
                try {
                    timeOfDay = MobSpawnerTimeOfDay.valueOf(name);
                } catch (IllegalArgumentException ignored) {
                    return null;
                }
            }
            entries.add(new MobSpawnerEntry(mobId, level, weight, timeOfDay));
        }
        return entries;
    }

    @NotNull
    private List<MobSpawnerTimeWindow> parseTimeWindows(@NotNull YamlConfiguration yaml) {
        List<MobSpawnerTimeWindow> windows = new ArrayList<>();
        for (var map : yaml.getMapList("spawnTimes")) {
            long start = parseLong(map.get("startTick"), 0L);
            long end = parseLong(map.get("endTick"), 23999L);
            windows.add(new MobSpawnerTimeWindow(start, end));
        }
        return windows;
    }

    @NotNull
    private Material resolveMaterial(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return Material.SPAWNER;
        }
        try {
            Material material = Material.valueOf(raw.trim().toUpperCase(Locale.ROOT));
            return material.isBlock() ? material : Material.SPAWNER;
        } catch (IllegalArgumentException ignored) {
            return Material.SPAWNER;
        }
    }

    @NotNull
    private String stripPrefix(@NotNull String raw) {
        int index = raw.indexOf(':');
        return index < 0 ? raw.trim() : raw.substring(index + 1).trim();
    }

    private int parseInt(@Nullable Object raw, int fallback) {
        if (raw instanceof Number number) {
            return number.intValue();
        }
        try {
            return raw == null ? fallback : Integer.parseInt(raw.toString());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    @Nullable
    private Integer parseNullableInt(@Nullable Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(raw.toString());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private long parseLong(@Nullable Object raw, long fallback) {
        if (raw instanceof Number number) {
            return number.longValue();
        }
        try {
            return raw == null ? fallback : Long.parseLong(raw.toString());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
