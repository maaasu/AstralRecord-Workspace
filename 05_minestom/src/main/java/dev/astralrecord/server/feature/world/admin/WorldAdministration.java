package dev.astralrecord.server.feature.world.admin;

import com.google.gson.JsonArray;
import dev.astralrecord.server.feature.world.Worlds;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.Instance;

/** 管理コマンドが参照するワールドマスター、スポーン、共通の昼夜サイクルを扱う。 */
public final class WorldAdministration {
    private final Worlds worlds;
    private final Runnable refreshWorldDisplays;
    public static final int COMMON_CLOCK_PERIOD = 20;
    private volatile Map<String, WorldDefinition> catalog;
    private Long commonTime;

    public WorldAdministration(Worlds worlds, JsonArray initial, Runnable refreshWorldDisplays) {
        this.worlds = worlds;
        this.refreshWorldDisplays = java.util.Objects.requireNonNull(refreshWorldDisplays);
        catalog = WorldDefinition.catalog(initial);
        applyClocks();
    }

    public record Reload(Map<String, WorldDefinition> catalog, Map<String, Pos> spawns, JsonArray definitions) {}

    public Map<String, WorldDefinition> catalog() {
        return catalog;
    }

    public List<String> loadedNames() {
        return worlds.names();
    }

    public String commandId(String name) {
        String id = name.toLowerCase(Locale.ROOT);
        if (id.startsWith("[temp]")) {
            String temporary = id.substring("[temp]".length());
            if (worlds.contains(temporary) && !catalog.containsKey(temporary)) return temporary;
        }
        String mounted = worlds.resolve(id);
        return mounted == null ? id : mounted;
    }

    /** ワールドを先に検証し、失敗時は現行マスターとスポーンの更新を行わない。 */
    public Reload prepare(JsonArray definitions) {
        var next = WorldDefinition.catalog(definitions);
        var spawns = new LinkedHashMap<String, Pos>();
        for (String id : loadedNames()) {
            WorldDefinition definition = next.get(id);
            if (definition == null) {
                if (!catalog.containsKey(id)) continue; // 挑戦の受付から追加されたワールドは既存のスポーンを使用する。
                throw new IllegalArgumentException("ロード済みワールドの定義がありません: " + id);
            }
            Pos spawn = definition.spawn();
            var instance = worlds.instance(id);
            var dimension = instance.getCachedDimensionType();
            if (spawn.y() < dimension.minY() || spawn.y() >= dimension.minY() + dimension.height()) {
                throw new IllegalArgumentException("スポーン地点の高さが範囲外です: " + id);
            }
            var chunk = instance.loadChunk(spawn).copy().orTimeout(15, TimeUnit.SECONDS).join();
            chunk.lockReadLock();
            try {
                if (!chunk.isLoaded() || chunk.getSections().stream().allMatch(section -> section.blockPalette().isEmpty())) {
                    throw new IllegalArgumentException("スポーン地点の地形がありません: " + id);
                }
            } finally {
                chunk.unlockReadLock();
            }
            spawns.put(id, spawn);
        }
        return new Reload(next, Map.copyOf(spawns), definitions);
    }

    /** 検証済みの読み込み結果をサーバー tick で反映する。 */
    public void apply(Reload next) {
        worlds.replaceDefinitions(next.spawns(), next.definitions());
        catalog = next.catalog();
        applyClocks();
        refreshWorldDisplays.run();
    }

    public boolean usesCommonClock(String id) {
        WorldDefinition definition = catalog.get(id);
        return definition != null && definition.daylightCycleEnabled() && hasClock(worlds.instance(id));
    }

    public boolean hasClock(String id) {
        return hasClock(worlds.instance(id));
    }

    public void setTime(String id, int ticks) {
        var instance = worlds.instance(id);
        boolean shared = usesCommonClock(id);
        long time = shared && commonTime != null ? commonTime : instance.getTime();
        time += Math.floorMod(ticks - Math.floorMod(time, WorldTimeArgument.TICKS_PER_DAY),
                WorldTimeArgument.TICKS_PER_DAY);
        if (shared) {
            commonTime = time;
            for (String member : loadedNames()) {
                if (usesCommonClock(member)) setTime(worlds.instance(member), time);
            }
        } else {
            setTime(instance, time);
        }
    }

    /** サーバーtickで共通時計を進め、固定時刻のワールドは変更しない。 */
    public void tickCommonClock() {
        if (commonTime == null) return;
        commonTime += COMMON_CLOCK_PERIOD;
        for (String id : loadedNames()) {
            if (!usesCommonClock(id)) continue;
            var instance = worlds.instance(id);
            if (instance.getTime() != commonTime) setTime(instance, commonTime);
        }
    }

    private void applyClocks() {
        var advancing = loadedNames().stream().filter(this::usesCommonClock).toList();
        if (commonTime == null && !advancing.isEmpty())
            commonTime = worlds.instance(advancing.getFirst()).getTime();
        for (String id : loadedNames()) {
            if (!catalog.containsKey(id)) continue;
            var instance = worlds.instance(id);
            if (!hasClock(instance)) continue;
            var clock = instance.defaultClock();
            if (advancing.contains(id)) {
                clock.resume();
                setTime(instance, commonTime);
            } else {
                clock.pause();
                instance.refreshTime();
            }
        }
    }

    private static boolean hasClock(Instance instance) {
        return !instance.getCachedDimensionType().hasFixedTime() && instance.defaultClock() != null;
    }

    private static void setTime(Instance instance, long time) {
        instance.setTime(time);
        instance.refreshTime();
    }
}
