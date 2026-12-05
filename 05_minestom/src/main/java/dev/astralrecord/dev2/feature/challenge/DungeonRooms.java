package dev.astralrecord.dev2.feature.challenge;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.generator.GenerationUnit;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** seed とマスターから、回廊で接続した部屋と部屋別の遭遇を作る。 */
final class DungeonRooms {
    record Foe(String id, int level, Pos position) {}

    record Room(int x, int z, int radius, boolean round) {}

    private final List<Room> rooms = new ArrayList<>();
    private final List<List<Foe>> encounters = new ArrayList<>();
    private final JsonObject theme;
    private final int y, height, corridor, ceiling;
    private final long seed;

    DungeonRooms(JsonObject raw, long seed) {
        this.seed = seed;
        Random random = new Random(seed);
        JsonObject generation = object(raw, "generation");
        theme = object(raw, "theme");
        JsonObject encounter = object(raw, "encounter");
        y = number(generation, "baseY", 64);
        height = Math.clamp(number(generation, "roomHeight", 8), 4, 32);
        corridor = Math.clamp(number(generation, "corridorWidth", 5) / 2, 1, 4);
        ceiling = Math.clamp(number(generation, "corridorHeight", 5), 3, height);
        int count = Math.clamp(range(generation, "roomCount", random, 5), 2, 64);
        int columns = (int) Math.ceil(Math.sqrt(count));
        int spacing =
                Math.max(
                        12,
                        Math.max(
                                        number(object(generation, "roomSize"), "max", 19),
                                        number(object(generation, "bossRoomSize"), "max", 23))
                                + 8);
        for (int i = 0; i < count; i++) {
            int row = i / columns;
            int col = (row % 2 == 0) ? i % columns : columns - 1 - i % columns;
            boolean boss = i == count - 1;
            JsonObject shape = weighted(generation.getAsJsonArray("roomShapes"), random);
            Room room =
                    new Room(
                            col * spacing,
                            row * spacing,
                            Math.clamp(
                                    range(
                                                    generation,
                                                    boss ? "bossRoomSize" : "roomSize",
                                                    random,
                                                    17)
                                            / 2,
                                    4,
                                    32),
                            shape != null && "CYLINDER".equals(string(shape, "type", "")));
            rooms.add(room);
            List<Foe> foes = new ArrayList<>();
            int n =
                    i == 0
                            ? 0
                            : boss
                                    ? 1
                                    : Math.clamp(range(encounter, "mobsPerRoom", random, 1), 0, 64);
            for (int k = 0; k < n; k++) {
                JsonObject mob =
                        boss
                                ? encounter
                                : weighted(encounter.getAsJsonArray("normalMobPool"), random);
                if (mob == null) continue;
                String id = ChallengeMasterValues.ref(mob.get(boss ? "bossMobId" : "mobId"), "mob");
                int level = number(mob, boss ? "bossMobLevel" : "level", 1);
                if (i == 1 && !boss)
                    level = Math.min(level, number(encounter, "firstCombatRoomMaxMobLevel", level));
                int radius = Math.max(1, room.radius() / 2);
                foes.add(
                        new Foe(
                                id,
                                level,
                                new Pos(
                                        room.x() + 0.5 + random.nextInt(-radius, radius + 1),
                                        y + 1,
                                        room.z() + 0.5 + random.nextInt(-radius, radius + 1))));
            }
            encounters.add(List.copyOf(foes));
        }
    }

    Pos spawn() {
        return new Pos(0.5, y + 1, 2.5);
    }

    Pos reward() {
        Room last = rooms.getLast();
        return new Pos(last.x() + 0.5, y + 1, last.z() + 0.5);
    }

    int count() {
        return rooms.size();
    }

    Pos center(int stage) {
        Room room = rooms.get(stage);
        return new Pos(room.x() + .5, y + 1, room.z() + .5);
    }

    List<Foe> foes(int stage) {
        return encounters.get(stage);
    }

    boolean entered(int stage, Pos pos) {
        Room room = rooms.get(stage);
        return inside(room, pos.blockX(), pos.blockZ()) && Math.abs(pos.y() - y) < height;
    }

    void generate(GenerationUnit unit) {
        int bottom = unit.absoluteStart().blockY(), top = unit.absoluteEnd().blockY();
        if (top <= y || bottom > y + height) return;
        for (int x = unit.absoluteStart().blockX(); x < unit.absoluteEnd().blockX(); x++) {
            for (int z = unit.absoluteStart().blockZ(); z < unit.absoluteEnd().blockZ(); z++) {
                Room room = null;
                for (Room candidate : rooms)
                    if (inside(candidate, x, z)) {
                        room = candidate;
                        break;
                    }
                boolean path = false, edge = false;
                for (int i = 1; i < rooms.size(); i++) {
                    Room a = rooms.get(i - 1), b = rooms.get(i);
                    boolean vertical = a.x() == b.x();
                    int along = vertical ? z : x,
                            across = Math.abs(vertical ? x - a.x() : z - a.z());
                    int first = vertical ? a.z() : a.x(), last = vertical ? b.z() : b.x();
                    if (along >= Math.min(first, last)
                            && along <= Math.max(first, last)
                            && across <= corridor + 1) {
                        path = true;
                        edge = across == corridor + 1;
                        break;
                    }
                }
                if (room == null && !path) continue;
                boolean wall =
                        room == null
                                ? edge
                                : !path
                                        && (!inside(room, x - 1, z)
                                                || !inside(room, x + 1, z)
                                                || !inside(room, x, z - 1)
                                                || !inside(room, x, z + 1));
                int limit = y + (room == null ? ceiling : height);
                for (int h = Math.max(bottom, y); h <= Math.min(top - 1, limit); h++) {
                    String palette =
                            h == y
                                    ? (room == null ? "corridor" : "floor")
                                    : h == limit ? "ceiling" : wall ? "wall" : null;
                    if (palette != null)
                        unit.modifier().setBlock(x, h, z, material(palette, x, h, z));
                    else if (room != null && h == limit - 1 && x == room.x() && z == room.z())
                        unit.modifier()
                                .setBlock(
                                        x,
                                        h,
                                        z,
                                        block(
                                                string(theme, "lightMaterial", "LANTERN"),
                                                Block.LANTERN));
                }
            }
        }
    }

    /** 見た目の格子と、接触判定を確実に遮る奥の面を分ける。 */
    private record GatePlane(int x, int z, int dx, int dz) {
        Pos at(int width, int y, int depth) {
            return new Pos(x + dz * width + dx * depth, y, z + dx * width + dz * depth);
        }
    }

    private GatePlane gatePlane(int stage) {
        Room a = rooms.get(stage), b = rooms.get(stage + 1);
        int dx = Integer.signum(b.x() - a.x()), dz = Integer.signum(b.z() - a.z());
        return new GatePlane(a.x() + dx * (a.radius() + 1), a.z() + dz * (a.radius() + 1), dx, dz);
    }

    void gate(InstanceContainer instance, int stage, boolean open) {
        if (stage + 1 >= rooms.size()) return;
        var plane = gatePlane(stage);
        Block visual = open ? Block.AIR : block(string(theme, "gateMaterial", "IRON_BARS"), Block.IRON_BARS);
        Block collision = open ? Block.AIR : Block.BARRIER;
        for (int w = -corridor; w <= corridor; w++) {
            for (int h = 1; h < ceiling; h++) {
                instance.setBlock(plane.at(w, y + h, 0), visual);
                instance.setBlock(plane.at(w, y + h, 1), collision);
            }
        }
    }

    List<Pos> gateChunks(int stage) {
        if (stage + 1 >= rooms.size()) return List.of();
        var plane = gatePlane(stage);
        // 格子とその奥がチャンク境界をまたぐ場合も、先に両側を読み込む。
        return List.of(plane.at(-corridor, y, 0), plane.at(corridor, y, 0),
                plane.at(-corridor, y, 1), plane.at(corridor, y, 1));
    }

    private Block material(String key, int x, int h, int z) {
        JsonObject row =
                weighted(
                        theme.getAsJsonArray(key),
                        new Random(seed ^ (x * 341873128712L) ^ (z * 132897987541L) ^ h));
        return block(
                row == null ? "STONE_BRICKS" : string(row, "material", "STONE_BRICKS"),
                Block.STONE_BRICKS);
    }

    private static Block block(String name, Block fallback) {
        Block found = Block.fromKey(name.toLowerCase(java.util.Locale.ROOT));
        return found == null ? fallback : found;
    }

    private static boolean inside(Room room, int x, int z) {
        int dx = x - room.x(), dz = z - room.z(), r = room.radius();
        return room.round() ? dx * dx + dz * dz <= r * r : Math.abs(dx) <= r && Math.abs(dz) <= r;
    }

    private static JsonObject weighted(JsonArray list, Random random) {
        if (list == null || list.isEmpty()) return null;
        int total = 0;
        for (var v : list) total += Math.max(0, number(v.getAsJsonObject(), "weight", 1));
        if (total == 0) return null;
        int n = random.nextInt(total);
        for (var v : list)
            if ((n -= Math.max(0, number(v.getAsJsonObject(), "weight", 1))) < 0)
                return v.getAsJsonObject();
        throw new IllegalStateException();
    }

    static JsonObject object(JsonObject root, String key) {
        return root.has(key) && root.get(key).isJsonObject()
                ? root.getAsJsonObject(key)
                : new JsonObject();
    }

    static int number(JsonObject root, String key, int fallback) {
        return ChallengeMasterValues.integer(root, key, fallback);
    }

    static String string(JsonObject root, String key, String fallback) {
        var value = ChallengeMasterValues.value(root, key);
        return value == null ? fallback : value.getAsString();
    }

    private static int range(JsonObject root, String key, Random random, int fallback) {
        JsonObject value = object(root, key);
        int low = number(value, "min", fallback), high = number(value, "max", low);
        return random.nextInt(low, Math.max(low, high) + 1);
    }
}
