package dev.astralrecord.server.feature.life.gathering;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.Material;

final class GatheringDefinitions {
    private static final LegacyComponentSerializer COLORS =
            LegacyComponentSerializer.builder().character('&').hexColors().build();
    private static final long DAY_TICKS = 24_000;

    enum Category { MINING, HARVESTING }

    record ObjectType(String id, Category category, Component name, Block block, Vec scale, int level, int maxHealth,
                      java.util.Set<String> requiredTools, Sound hit, Sound broken) {
        GatheringMiningState mining() { return new GatheringMiningState(maxHealth, level, requiredTools); }
    }
    record Entry(String id, int weight) {}
    record Window(long start, long end) {
        boolean contains(long worldTime) {
            long time = Math.floorMod(worldTime, DAY_TICKS);
            return start <= end ? time >= start && time <= end : time >= start || time <= end;
        }

        String description() {
            return start == 0 && end == DAY_TICKS - 1 ? "終日" : start + "–" + end + " tick";
        }
    }

    record Spawner(String id, Material material, double radius, long interval, int maxAlive,
                   int maxNearby, int perPlayer, List<Entry> targets, List<Window> times, List<Block> bases) {
        boolean activeAt(long time) {
            return times.stream().anyMatch(window -> window.contains(time));
        }

        String nextTarget() {
            long weight = ThreadLocalRandom.current().nextLong(targets.stream().mapToLong(Entry::weight).sum());
            for (Entry entry : targets) {
                weight -= entry.weight();
                if (weight < 0) return entry.id();
            }
            throw new IllegalStateException("採集スポナーの重みが不正です " + id);
        }
    }

    private GatheringDefinitions() {}

    static Map<String, ObjectType> objects(Map<String, JsonObject> rows) throws IOException {
        Map<String, ObjectType> result = new TreeMap<>();
        for (var entry : rows.entrySet()) {
            String id = entry.getKey();
            try {
                JsonObject row = entry.getValue();
                JsonObject scale = object(row, "displayScale");
                var size = new Vec(positive(scale, "x", 1), positive(scale, "y", 1), positive(scale, "z", 1));
                var name = COLORS.deserialize(string(row, "name", id).replace('§', '&'));
                var required = new java.util.LinkedHashSet<String>();
                for (JsonElement raw : elements(row, "requiredToolTags")) {
                    if (!raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isString())
                        throw new IllegalArgumentException("採集ツールの種別が不正です");
                    String tag = raw.getAsString().strip().toUpperCase(Locale.ROOT);
                    if (!tag.isEmpty()) required.add(tag);
                }
                var sounds = object(row, "sounds");
                String rawCategory = string(row, "category", "").strip().toUpperCase(Locale.ROOT);
                Category category = switch (rawCategory) {
                    case "MINING" -> Category.MINING;
                    case "HARVESTING" -> Category.HARVESTING;
                    default -> required.contains("PICKAXE") ? Category.MINING : Category.HARVESTING;
                };
                result.put(id, new ObjectType(id, category, name, block(string(row, "displayBlock", "stone")), size,
                        integer(row, "level", 1), integer(row, "maxHealth", 1), java.util.Set.copyOf(required),
                        sound(object(sounds, "hit")), sound(object(sounds, "break"))));
            } catch (RuntimeException invalid) {
                throw new IOException("採集定義の形式が不正です " + id, invalid);
            }
        }
        return Collections.unmodifiableMap(result);
    }

    static Map<String, Spawner> spawners(Map<String, JsonObject> rows) throws IOException {
        Map<String, Spawner> result = new TreeMap<>();
        for (var definition : rows.entrySet()) {
            String id = definition.getKey();
            try {
                JsonObject row = definition.getValue();
                JsonObject limits = object(row, "spawnLimit");
                var targets = new ArrayList<Entry>();
                for (JsonElement value : elements(row, "spawnGatherings")) {
                    JsonObject entry = value.getAsJsonObject();
                    String target = referenceId(string(entry, "gatheringId", ""));
                    if (!target.isEmpty()) targets.add(new Entry(target, integer(entry, "weight", 1)));
                }
                var times = new ArrayList<Window>();
                for (JsonElement value : elements(row, "spawnTimes")) {
                    JsonObject window = value.getAsJsonObject();
                    times.add(new Window(dayTime(window, "startTick", 0), dayTime(window, "endTick", DAY_TICKS - 1)));
                }
                if (times.isEmpty()) times.add(new Window(0, DAY_TICKS - 1));
                var bases = new ArrayList<Block>();
                for (JsonElement value : elements(row, "requiredBaseBlocks")) bases.add(block(value.getAsString()));
                String materialKey = string(row, "itemMaterial", "spawner").toLowerCase(Locale.ROOT);
                Material material = Material.fromKey(materialKey);
                if (material == null || material.block() == null || material == Material.AIR)
                    throw new IllegalArgumentException("設置アイテムがブロックではありません " + materialKey);
                result.put(id, new Spawner(id, material, Math.max(1, positive(row, "radiusMeters", 16)),
                        Math.max(1, number(row, "spawnIntervalTicks", 100)), integer(limits, "maxAlivePerSpawner", 8),
                        integer(limits, "maxNearbyGatherings", 18), integer(limits, "spawnPerPlayer", 1),
                        List.copyOf(targets), List.copyOf(times), List.copyOf(bases)));
            } catch (RuntimeException invalid) {
                throw new IOException("採集スポナー定義の形式が不正です " + id, invalid);
            }
        }
        return Collections.unmodifiableMap(result);
    }

    static String referenceId(String value) {
        return value.substring(value.indexOf(':') + 1).strip();
    }

    private static Sound sound(JsonObject row) {
        String key = string(row, "sound", "").strip().toLowerCase(Locale.ROOT);
        if (key.isEmpty()) return null;
        if (!key.contains(":")) key = "minecraft:" + key;
        double volume = positive(row, "volume", 1d);
        double pitch = positive(row, "pitch", 1d);
        return Sound.sound(Key.key(key), Sound.Source.BLOCK, (float) volume, (float) pitch);
    }

    private static Block block(String material) {
        Block block = Block.fromKey(material.toLowerCase(Locale.ROOT));
        if (block == null || block.air()) throw new IllegalArgumentException("ブロックが未定義です " + material);
        return block;
    }

    private static JsonObject object(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.getAsJsonObject(key) : new JsonObject();
    }

    private static Iterable<JsonElement> elements(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.getAsJsonArray(key) : List.of();
    }

    private static String string(JsonObject object, String key, String fallback) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : fallback;
    }

    private static long number(JsonObject object, String key, long fallback) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsLong() : fallback;
    }

    private static long dayTime(JsonObject object, String key, long fallback) {
        return Math.floorMod(number(object, key, fallback), DAY_TICKS);
    }

    private static int integer(JsonObject object, String key, int fallback) {
        return Math.max(1, Math.toIntExact(number(object, key, fallback)));
    }

    private static double positive(JsonObject object, String key, double fallback) {
        double value = object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsDouble() : fallback;
        if (!Double.isFinite(value) || (float) value == Float.POSITIVE_INFINITY)
            throw new IllegalArgumentException("数値が不正です " + key);
        return value > 0 ? value : fallback;
    }
}
