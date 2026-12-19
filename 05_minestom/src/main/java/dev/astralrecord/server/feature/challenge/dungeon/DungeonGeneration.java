package dev.astralrecord.server.feature.challenge.dungeon;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;

import static dev.astralrecord.server.feature.challenge.ChallengeMasterValues.*;

public record DungeonGeneration(int areaWidth, int areaDepth, int baseY, IntRange roomCount,
        IntRange roomSize, IntRange bossRoomSize, int roomHeight, int corridorWidth, int corridorHeight,
        double splitRatioMin, double splitRatioMax, List<WeightedShape> roomShapes, List<WeightedRoomType> roomTypes,
        SpecialRooms specialRooms) {

    public DungeonGeneration(int areaWidth, int areaDepth, int baseY, IntRange roomCount,
            IntRange roomSize, IntRange bossRoomSize, int roomHeight, int corridorWidth, int corridorHeight,
            double splitRatioMin, double splitRatioMax, List<WeightedShape> roomShapes, List<WeightedRoomType> roomTypes) {
        this(areaWidth, areaDepth, baseY, roomCount, roomSize, bossRoomSize, roomHeight, corridorWidth,
                corridorHeight, splitRatioMin, splitRatioMax, roomShapes, roomTypes, SpecialRooms.NONE);
    }

    public DungeonGeneration {
        if (areaWidth < 32 || areaWidth > 256 || areaDepth < 32 || areaDepth > 256)
            throw new IllegalArgumentException("generation.area は各辺 32..256 です");
        roomCount.require(3, 64, "roomCount");
        roomSize.require(7, 64, "roomSize");
        bossRoomSize.require(roomSize.min(), 64, "bossRoomSize");
        if (roomHeight < 5 || roomHeight > 32 || baseY < -60 || baseY > 316 - roomHeight
                || corridorHeight < 2 || corridorHeight > roomHeight - 2)
            throw new IllegalArgumentException("部屋または通路の高さが不正です");
        if (corridorWidth < 1 || corridorWidth > 7 || corridorWidth % 2 == 0)
            throw new IllegalArgumentException("corridorWidth は 1..7 の奇数です");
        if (splitRatioMin < .25 || splitRatioMax > .5 || splitRatioMin > splitRatioMax)
            throw new IllegalArgumentException("splitRatio は 0.25..0.50 です");
        if (roomShapes.isEmpty() || roomTypes.isEmpty())
            throw new IllegalArgumentException("部屋形状・種別の抽選候補がありません");
        if (specialRooms == null) specialRooms = SpecialRooms.NONE;
        int minNormal = (specialRooms.treasure() > 0 || specialRooms.elite() > 0) ? 1 : 0;
        if (roomCount.min() < 2 + specialRooms.total() + minNormal) {
            throw new IllegalArgumentException("generation.roomCount.min は特別部屋・入口・ボス部屋および必要な通常部屋の合計以上が必要です");
        }
        roomShapes = List.copyOf(roomShapes);
        roomTypes = List.copyOf(roomTypes);
    }

    public record SpecialRooms(int treasure, int rest, int elite) {
        public static final SpecialRooms NONE = new SpecialRooms(0, 0, 0);

        public SpecialRooms {
            if (treasure < 0 || rest < 0 || elite < 0)
                throw new IllegalArgumentException("specialRooms の数は0以上が必要です");
        }

        public int total() { return treasure + rest + elite; }

        public static SpecialRooms read(JsonObject g) {
            var s = object(g, "specialRooms");
            return new SpecialRooms(integer(s, "treasure", 0), integer(s, "rest", 0), integer(s, "elite", 0));
        }
    }

    public record IntRange(int min, int max) {
        public IntRange {
            if (min < 0 || max < min) throw new IllegalArgumentException("範囲が不正です");
        }
        public void require(int low, int high, String key) {
            if (min < low || max > high) throw new IllegalArgumentException(key + " の範囲が不正です");
        }
        public static IntRange read(JsonObject root, String key, int min, int max) {
            var range = object(root, key);
            return new IntRange(integer(range, "min", min), integer(range, "max", max));
        }
    }
    public record WeightedShape(DungeonRoomShape shape, int weight) {}
    public record WeightedRoomType(DungeonRoomType type, int weight) {}

    public static DungeonGeneration read(JsonObject raw) {
        var g = object(raw, "generation");
        var area = object(g, "area");
        var ratio = object(g, "splitRatio");
        var size = IntRange.read(g, "roomSize", 11, 23);
        List<WeightedShape> shapes = new ArrayList<>();
        if (value(g, "roomShapes") == null) {
            shapes.add(new WeightedShape(DungeonRoomShape.RECTANGLE, 3));
            shapes.add(new WeightedShape(DungeonRoomShape.CYLINDER, 1));
        } else for (var entry : array(g, "roomShapes")) {
            var row = entry.getAsJsonObject();
            shapes.add(new WeightedShape(DungeonRoomShape.from(text(row, "type")), weight(row)));
        }
        List<WeightedRoomType> types = new ArrayList<>();
        if (value(g, "roomTypes") == null) types.add(new WeightedRoomType(DungeonRoomType.STANDARD, 1));
        else for (var entry : array(g, "roomTypes")) {
            var row = entry.getAsJsonObject();
            types.add(new WeightedRoomType(DungeonRoomType.from(text(row, "type")), weight(row)));
        }
        return new DungeonGeneration(integer(area, "width", 128), integer(area, "depth", 128),
                integer(g, "baseY", 64), IntRange.read(g, "roomCount", 7, 11), size,
                IntRange.read(g, "bossRoomSize", size.min(), size.max()), integer(g, "roomHeight", 8),
                integer(g, "corridorWidth", 3), integer(g, "corridorHeight", 4),
                number(ratio, "min", .35), number(ratio, "max", .50), shapes, types, SpecialRooms.read(g));
    }

    public static int weight(JsonObject row) {
        int weight = integer(row, "weight", 1);
        if (weight < 1) throw new IllegalArgumentException("weight は正の整数が必要です");
        return weight;
    }
}
