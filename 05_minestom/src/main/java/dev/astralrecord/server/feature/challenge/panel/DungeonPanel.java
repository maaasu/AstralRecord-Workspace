package dev.astralrecord.server.feature.challenge.panel;

import dev.astralrecord.server.feature.challenge.dungeon.DungeonLayout;
import dev.astralrecord.server.feature.challenge.dungeon.DungeonRoomShape;
import dev.astralrecord.server.shared.hud.panel.PanelCanvas;
import dev.astralrecord.server.shared.hud.panel.PanelGlyphs;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.kyori.adventure.text.Component;

/**
 * ダンジョン挑戦のカウントダウンで出す「遺跡図面」パネル。
 * 実際の部屋と通路を 15×8 マスに縮約し、0.25 秒ごとの 40 段で入口から通路と部屋が現れる。
 * 生成図の時間割は旧 Paper 版 DungeonGenerationCutin と同じ計算で、最終段を 27 に細かくしている。
 */
public final class DungeonPanel {
    /** 表示する文言。言語ごとに用意する。 */
    public record Labels(String name, String info, String scanning, String building, String complete, String enter,
                         String roomsTemplate, String bossFound, String bossMissing, String banner) {}

    public static final int UPDATES = 40;
    public static final int START_BRIGHT = 40;
    public static final int START_DIM = 41;

    private static final double PANEL_WIDTH = 104;
    private static final double CENTER = PANEL_WIDTH / 2;
    private static final double COLUMN_CENTER = 89.5;
    private static final int COLUMNS = 15;
    private static final int ROWS = 8;
    private static final double CELL = 4.5;
    private static final double MAP_LEFT = 3 + (70 - COLUMNS * CELL) / 2;
    private static final int LAST_CONSTRUCTION = 27;
    private static final int ROUTE_ACTIVE_OFFSET = 15;
    private static final int ROOM_FOOTING = 30;
    private static final int ENTRANCE_RISING = 31;
    private static final int ENTRANCE = 32;
    private static final int ROOM_RISING = 33;
    private static final int RECTANGULAR_ROOM = 34;
    private static final int ROUND_ROOM = 35;
    private static final int BOSS_RISING = 36;
    private static final int BOSS_ROOM = 37;
    private static final int NORTH = 1;
    private static final int EAST = 2;
    private static final int SOUTH = 4;
    private static final int WEST = 8;
    private static final int TEAL = 0x71E1DA;
    private static final int GOLD = 0xF3C970;

    private final PanelGlyphs glyphs;
    private final Labels labels;
    private final List<TimedStep> steps;
    private final List<TimedRoom> rooms;
    private final int finish;

    private DungeonPanel(PanelGlyphs glyphs, Labels labels, List<TimedStep> steps, List<TimedRoom> rooms,
                         int finish) {
        this.glyphs = glyphs;
        this.labels = labels;
        this.steps = List.copyOf(steps);
        this.rooms = List.copyOf(rooms);
        this.finish = finish;
    }

    /** 確定済みの配置から時間割を作る。ワールドやプレイヤーにはアクセスしない。 */
    public static DungeonPanel create(PanelGlyphs glyphs, DungeonLayout layout, Labels labels) {
        Projection projection = Projection.fit(layout);
        Map<Integer, Cell> roomCells = placeRooms(layout, projection);
        Map<Integer, Integer> arrivalTimes = new HashMap<>();
        Map<Integer, Integer> depths = new HashMap<>();
        for (var room : layout.rooms()) depths.put(room.id(), room.distanceFromStart());
        // 子の深さ順なら、接続の並び順に関係なく同じ分岐元から同時に伸びる。
        var connections = layout.connections().stream()
                .sorted(Comparator.comparingInt(connection -> depths.getOrDefault(connection.toRoomId(), 0)))
                .toList();
        List<TimedStep> steps = new ArrayList<>();
        for (var connection : connections) {
            Cell from = roomCells.get(connection.fromRoomId());
            Cell to = roomCells.get(connection.toRoomId());
            if (from == null || to == null) continue;
            List<Cell> path = new ArrayList<>();
            path.add(from);
            for (var point : connection.centerLine()) appendPath(path, projection.project(point.x(), point.z()));
            appendPath(path, to);
            int departure = arrivalTimes.getOrDefault(connection.fromRoomId(), 0) + 2;
            int length = path.size() - 1;
            int duration = Math.clamp(length, 3, 10);
            for (int index = 1; index <= length; index++) {
                int time = departure + Math.ceilDiv(index * duration, length);
                steps.add(new TimedStep(path.get(index - 1), path.get(index), time));
            }
            arrivalTimes.merge(connection.toRoomId(), departure + duration, Math::min);
        }
        List<TimedRoom> rooms = new ArrayList<>();
        int finish = 1;
        for (var room : layout.rooms()) {
            Cell cell = roomCells.get(room.id());
            if (cell == null) continue;
            int time = arrivalTimes.getOrDefault(room.id(), 0);
            rooms.add(new TimedRoom(cell, room.role(), room.shape(), time));
            finish = Math.max(finish, time);
        }
        return new DungeonPanel(glyphs, labels, steps, rooms, finish);
    }

    /**
     * @param update 0〜39 はカウントダウン（0.25 秒ごと）、40 は開始の瞬間、41 は開始後の表示
     * @return タイトルに送る 1 行
     */
    public Component frame(int update) {
        var canvas = new PanelCanvas(glyphs);
        for (int piece = 0; piece < 8; piece++) canvas.art("panel.dungeon." + piece, (piece % 4) * 26);
        if (update >= START_BRIGHT) {
            var state = state(LAST_CONSTRUCTION + 2, true, false);
            tiles(canvas, state);
            canvas.art("banner.dungeon.0", 10);
            canvas.art("banner.dungeon.1", 38);
            canvas.text("d_banner", labels.banner(), 38, PanelCanvas.Align.CENTER,
                    update == START_BRIGHT ? 0xFFFFFF : 0xFFE1A6, .6);
            canvas.art("medal.dungeon.0", 77.5);
            header(canvas, labels.enter(), 0x96F0C8);
            rows(canvas, state.total(), state.total(), true);
            for (int i = 0; i < 10; i++) canvas.art("seg.go", 3.3 + i * 9.75);
            return canvas.finish(PANEL_WIDTH);
        }
        double remaining = 10 - update * .25;
        int seconds = (int) Math.ceil(remaining);
        boolean settled = update > LAST_CONSTRUCTION;
        boolean flash = update == LAST_CONSTRUCTION + 1;
        var state = state(Math.min(update, LAST_CONSTRUCTION + 1), settled, flash);
        if (!settled) {
            double x = 3.5 + 66.0 * update / LAST_CONSTRUCTION;
            canvas.art("sweep.top", x).art("sweep.bottom", x);
        }
        if (settled && state.boss() != null) {
            var boss = state.boss();
            canvas.art("bossglow." + boss.z() + ((update / 2) % 2 == 0 ? ".strong" : ".soft"),
                    MAP_LEFT + boss.x() * CELL + CELL / 2 - 5.5);
        }
        tiles(canvas, state);
        canvas.art("medal.dungeon." + seconds, 77.5);
        if (update < 2) header(canvas, labels.scanning(), 0x9FB7B4);
        else if (!settled) header(canvas, labels.building(), TEAL);
        else header(canvas, labels.complete(), GOLD);
        rows(canvas, state.built(), state.total(), state.boss() != null);
        int progress = settled ? 10 : (state.built() * 10 + state.total() - 1) / Math.max(1, state.total());
        for (int i = 0; i < progress; i++)
            canvas.art(settled ? "seg.done" : i == progress - 1 ? "seg.now" : "seg.built", 3.3 + i * 9.75);
        return canvas.finish(PANEL_WIDTH);
    }

    private void header(PanelCanvas canvas, String status, int statusColor) {
        String name = canvas.fit("d_name", labels.name(), 80, .2);
        double width = canvas.text("d_name", name, CENTER, PanelCanvas.Align.CENTER, TEAL, .2);
        canvas.art("orn.dungeon.l", CENTER - width / 2 - 10);
        canvas.art("orn.dungeon.r", CENTER + width / 2 + 2);
        canvas.text("d_info", canvas.fit("d_info", labels.info(), 96, 0), CENTER, PanelCanvas.Align.CENTER, 0xC9B8A6, 0);
        canvas.text("d_status", canvas.fit("d_status", status, 24, 0), COLUMN_CENTER, PanelCanvas.Align.CENTER,
                statusColor, 0);
    }

    private void rows(PanelCanvas canvas, int built, int total, boolean bossFound) {
        String rooms = labels.roomsTemplate().replace("{0}", Integer.toString(built)).replace("{1}", Integer.toString(total));
        canvas.text("d_row1", canvas.fit("d_row1", rooms, 24, 0), COLUMN_CENTER, PanelCanvas.Align.CENTER, 0xE8DDD0, 0);
        canvas.text("d_row2", canvas.fit("d_row2", bossFound ? labels.bossFound() : labels.bossMissing(), 24, 0),
                COLUMN_CENTER, PanelCanvas.Align.CENTER, bossFound ? GOLD : 0x968C84, 0);
    }

    private static void tiles(PanelCanvas canvas, MapState state) {
        for (var tile : state.tiles())
            canvas.art("tile." + tile.z() + "." + tile.code(), 3 + tile.x() * CELL);
    }

    private MapState state(int index, boolean settled, boolean flash) {
        int time = Math.min(index, LAST_CONSTRUCTION) * finish / LAST_CONSTRUCTION;
        int previous = index == 0 ? -1 : Math.min(index - 1, LAST_CONSTRUCTION) * finish / LAST_CONSTRUCTION;
        int[][] directions = new int[ROWS][COLUMNS];
        boolean[][] lit = new boolean[ROWS][COLUMNS];
        for (var step : steps) {
            if (step.time() > time) continue;
            directions[step.from().z()][step.from().x()] |= direction(step.from(), step.to());
            directions[step.to().z()][step.to().x()] |= direction(step.to(), step.from());
            if ((!settled && step.time() > previous) || flash) {
                lit[step.from().z()][step.from().x()] = true;
                lit[step.to().z()][step.to().x()] = true;
            }
        }
        List<Tile> routes = new ArrayList<>();
        for (int z = 0; z < ROWS; z++)
            for (int x = 0; x < COLUMNS; x++)
                if (directions[z][x] != 0)
                    routes.add(new Tile(x, z, directions[z][x] - 1 + (lit[z][x] ? ROUTE_ACTIVE_OFFSET : 0), false));
        int built = 0;
        Cell boss = null;
        for (var room : rooms) {
            int age = index - Math.ceilDiv(room.time() * LAST_CONSTRUCTION, finish);
            if (age < 0) continue;
            built++;
            routes.add(new Tile(room.cell().x(), room.cell().z(), roomTile(room, age, settled), true));
            if (room.role() == DungeonLayout.RoomRole.BOSS) boss = room.cell();
        }
        // 奥の行から描き、同じ行では通路の上に部屋を重ねる。
        routes.sort(Comparator.comparingInt(Tile::z).thenComparing(Tile::room));
        return new MapState(routes, built, rooms.size(), boss);
    }

    private static int roomTile(TimedRoom room, int age, boolean settled) {
        if (!settled && age == 0 && room.role() != DungeonLayout.RoomRole.START) return ROOM_FOOTING;
        boolean rising = !settled && age < 2;
        return switch (room.role()) {
            case START -> rising ? ENTRANCE_RISING : ENTRANCE;
            case NORMAL, TREASURE, REST, ELITE -> rising ? ROOM_RISING : room.shape() == DungeonRoomShape.CYLINDER ? ROUND_ROOM : RECTANGULAR_ROOM;
            case BOSS -> rising ? BOSS_RISING : BOSS_ROOM;
        };
    }

    private static int direction(Cell from, Cell to) {
        if (from.x() != to.x()) return from.x() < to.x() ? EAST : WEST;
        return from.z() < to.z() ? SOUTH : NORTH;
    }

    /** 投影座標が重なった部屋を近い空きマスへ置き、入口とボス部屋の位置を優先する。 */
    private static Map<Integer, Cell> placeRooms(DungeonLayout layout, Projection projection) {
        Map<Integer, Cell> cells = new HashMap<>();
        Set<Cell> occupied = new HashSet<>();
        var ordered = layout.rooms().stream()
                .sorted(Comparator.comparingInt(room -> room.role() == DungeonLayout.RoomRole.NORMAL ? 1 : 0))
                .toList();
        for (var room : ordered) {
            Cell cell = nearestFree(projection.project(room.bounds().centerX(), room.bounds().centerZ()), occupied);
            if (cell == null) continue;
            occupied.add(cell);
            cells.put(room.id(), cell);
        }
        return cells;
    }

    private static Cell nearestFree(Cell projected, Set<Cell> occupied) {
        if (!occupied.contains(projected)) return projected;
        Cell closest = null;
        int minDistance = Integer.MAX_VALUE;
        for (int z = 0; z < ROWS; z++) {
            for (int x = 0; x < COLUMNS; x++) {
                int dx = projected.x() - x;
                int dz = projected.z() - z;
                int distance = dx * dx + dz * dz;
                Cell candidate = new Cell(x, z);
                if (distance < minDistance && !occupied.contains(candidate)) {
                    minDistance = distance;
                    closest = candidate;
                }
            }
        }
        return closest;
    }

    /** 潰れた連続座標を省き、離れた座標の間も直交するマスでつなぐ。 */
    private static void appendPath(List<Cell> path, Cell target) {
        Cell current = path.getLast();
        int x = current.x();
        int z = current.z();
        while (x != target.x()) {
            x += Integer.compare(target.x(), x);
            path.add(new Cell(x, z));
        }
        while (z != target.z()) {
            z += Integer.compare(target.z(), z);
            path.add(new Cell(x, z));
        }
    }

    private record Cell(int x, int z) {}

    private record TimedStep(Cell from, Cell to, int time) {}

    private record TimedRoom(Cell cell, DungeonLayout.RoomRole role, DungeonRoomShape shape, int time) {}

    private record Tile(int x, int z, int code, boolean room) {}

    private record MapState(List<Tile> tiles, int built, int total, Cell boss) {}

    private record Projection(double midX, double midZ, double scaleX, double scaleZ) {
        /** 部屋の中心と通路全体を囲み、細長い形でも短軸がある程度読める縮尺を求める。 */
        public static Projection fit(DungeonLayout layout) {
            if (layout.rooms().isEmpty()) return new Projection(0, 0, 1, 1);
            var first = layout.rooms().getFirst().bounds();
            int minX = first.centerX();
            int maxX = minX;
            int minZ = first.centerZ();
            int maxZ = minZ;
            for (var room : layout.rooms()) {
                minX = Math.min(minX, room.bounds().centerX());
                maxX = Math.max(maxX, room.bounds().centerX());
                minZ = Math.min(minZ, room.bounds().centerZ());
                maxZ = Math.max(maxZ, room.bounds().centerZ());
            }
            for (var connection : layout.connections()) {
                for (var point : connection.centerLine()) {
                    minX = Math.min(minX, point.x());
                    maxX = Math.max(maxX, point.x());
                    minZ = Math.min(minZ, point.z());
                    maxZ = Math.max(maxZ, point.z());
                }
            }
            double fitX = (COLUMNS - 1) / Math.max(1, (double) maxX - minX);
            double fitZ = (ROWS - 1) / Math.max(1, (double) maxZ - minZ);
            double scale = Math.min(fitX, fitZ);
            return new Projection((minX + (double) maxX) / 2, (minZ + (double) maxZ) / 2,
                    Math.min(fitX, scale * 2), Math.min(fitZ, scale * 2));
        }

        public Cell project(int x, int z) {
            int column = Math.clamp((int) Math.round((x - midX) * scaleX + (COLUMNS - 1) / 2.0), 0, COLUMNS - 1);
            int row = Math.clamp((int) Math.round((z - midZ) * scaleZ + (ROWS - 1) / 2.0), 0, ROWS - 1);
            return new Cell(column, row);
        }
    }
}
