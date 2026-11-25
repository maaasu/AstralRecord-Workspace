package io.github.maaasu.astralRecord.feature.dungeon.view;

import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonLayout;
import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonRoomShape;
import io.github.maaasu.astralRecord.shared.challenge.ChallengeStartCountdown;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Java 版のタイトルに出す、配置確定後のダンジョン生成カットインです。 */
public final class DungeonGenerationCutin {
    /** 入口から完成図までのフレーム数です。読み込み開始の導入を含みません。 */
    public static final int FRAME_COUNT = 12;

    private static final Key FONT = Key.key("astralrecord", "dungeon_generation");
    // generate-dungeon-generation.py の盤面、字送り、アトラスの並びと一致させます。
    private static final int LAST_CONSTRUCTION_FRAME = FRAME_COUNT - 3;
    private static final int COMPLETE_MAP_SECONDS = 3;
    private static final int BOARD_WIDTH = 72;
    private static final int BOARD_ADVANCE = BOARD_WIDTH + 1;
    private static final int COLUMNS = 15;
    private static final int ROWS = 8;
    private static final int TILE_STEP = 4;
    private static final int TILE_LEFT = 5;
    private static final int TILE_ADVANCE = 8;
    private static final int SPACE_CENTER = 0xE100;
    private static final int BOARD_BASE = 0xE200;
    private static final int TILE_BASE = 0xE300;
    private static final int TILES_PER_ROW = 38;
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

    private static final Component INTRO = new GlyphLine(0).finish();

    private final List<Component> frames;

    private DungeonGenerationCutin(List<Component> frames) {
        this.frames = List.copyOf(frames);
    }

    /**
     * 実際の部屋と通路から全フレームを組み立てます。ワールドやプレイヤーにはアクセスしません。
     *
     * @param layout 生成処理に使用する配置
     * @return 参加者間で共有できるカットイン
     */
    public static @NotNull DungeonGenerationCutin create(@NotNull DungeonLayout layout) {
        Projection projection = Projection.fit(layout);
        Map<Integer, Cell> roomCells = placeRooms(layout, projection);
        Map<Integer, Integer> arrivalTimes = new HashMap<>();
        Map<Integer, Integer> depths = new HashMap<>();
        for (DungeonLayout.Room room : layout.rooms()) {
            depths.put(room.id(), room.distanceFromStart());
        }

        // 子の深さ順なら、接続の並び順に関係なく同じ分岐元から同時に伸びます。
        List<DungeonLayout.Connection> connections = layout.connections().stream()
                .sorted(Comparator.comparingInt(connection -> depths.getOrDefault(connection.toRoomId(), 0)))
                .toList();
        List<TimedStep> steps = new ArrayList<>();
        for (DungeonLayout.Connection connection : connections) {
            Cell from = roomCells.get(connection.fromRoomId());
            Cell to = roomCells.get(connection.toRoomId());
            if (from == null || to == null) {
                continue;
            }

            List<Cell> path = new ArrayList<>();
            path.add(from);
            for (DungeonLayout.Point point : connection.centerLine()) {
                appendPath(path, projection.project(point.x(), point.z()));
            }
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
        for (DungeonLayout.Room room : layout.rooms()) {
            Cell cell = roomCells.get(room.id());
            if (cell != null) {
                int time = arrivalTimes.getOrDefault(room.id(), 0);
                rooms.add(new TimedRoom(cell, room, time));
                finish = Math.max(finish, time);
            }
        }

        List<Component> frames = new ArrayList<>(FRAME_COUNT);
        for (int index = 0; index < FRAME_COUNT; index++) {
            int time = Math.min(index, LAST_CONSTRUCTION_FRAME) * finish / LAST_CONSTRUCTION_FRAME;
            int previous = index == 0 ? -1 : Math.min(index - 1, LAST_CONSTRUCTION_FRAME) * finish / LAST_CONSTRUCTION_FRAME;
            frames.add(render(index, time, previous, finish, steps, rooms));
        }
        return new DungeonGenerationCutin(frames);
    }

    /** @return 配置が確定する前に表示できる読み込み導入のタイトル */
    public static @NotNull Component intro() {
        return INTRO;
    }

    /**
     * @param index 0 から始まる進行フレーム番号
     * @return 表示するタイトル。最後のフレームは完成図です。
     * @throws IndexOutOfBoundsException フレーム番号が範囲外の場合
     */
    public @NotNull Component frame(int index) {
        return frames.get(index);
    }

    /**
     * 10～4秒は構築中の図を返し、3～1秒は最後の部屋と通路まで完成した同じ図を返します。
     * @param remainingSeconds カウントダウンの残秒
     * @return 生成済みの共有フレーム。開始演出または範囲外は {@code null}
     */
    public @Nullable Component countdownFrame(int remainingSeconds) {
        int frame = countdownFrameIndex(remainingSeconds);
        return frame < 0 ? null : frames.get(frame);
    }

    /**
     * @param remainingSeconds カウントダウンの残秒
     * @return 共有フレーム番号。開始演出または範囲外は -1
     */
    private static int countdownFrameIndex(int remainingSeconds) {
        int seconds = ChallengeStartCountdown.DEFAULT_SECONDS;
        if (remainingSeconds < 1 || remainingSeconds > seconds) {
            return -1;
        }
        if (remainingSeconds <= COMPLETE_MAP_SECONDS) {
            return FRAME_COUNT - 1;
        }
        // 構築の最終段階は3秒まで残し、4秒から完成図へ切り替わるときに部屋と通路を確定させます。
        return (seconds - remainingSeconds) * (LAST_CONSTRUCTION_FRAME - 1) / (seconds - COMPLETE_MAP_SECONDS - 1);
    }

    /** 投影座標が重なった部屋を近い空きマスへ置き、入口とボス部屋の位置を優先します。 */
    private static Map<Integer, Cell> placeRooms(DungeonLayout layout, Projection projection) {
        Map<Integer, Cell> cells = new HashMap<>();
        Set<Cell> occupied = new HashSet<>();
        List<DungeonLayout.Room> rooms = layout.rooms().stream()
                .sorted(Comparator.comparingInt(room -> room.role() == DungeonLayout.RoomRole.NORMAL ? 1 : 0))
                .toList();
        for (DungeonLayout.Room room : rooms) {
            Cell projected = projection.project(room.bounds().centerX(), room.bounds().centerZ());
            Cell cell = nearestFree(projected, occupied);
            if (cell != null) {
                occupied.add(cell);
                cells.put(room.id(), cell);
            }
        }
        return cells;
    }

    /** 投影位置に最も近い未使用マスを返します。 */
    private static Cell nearestFree(Cell projected, Set<Cell> occupied) {
        if (!occupied.contains(projected)) {
            return projected;
        }
        Cell closest = null;
        int minDistance = Integer.MAX_VALUE;
        for (int z = 0; z < ROWS; z++) {
            for (int x = 0; x < COLUMNS; x++) {
                int dx = projected.x - x;
                int dz = projected.z - z;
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

    /** 潰れた連続座標を省き、離れた座標の間も直交するマスでつなぎます。 */
    private static void appendPath(List<Cell> path, Cell target) {
        Cell current = path.getLast();
        int x = current.x;
        int z = current.z;
        while (x != target.x) {
            x += Integer.compare(target.x, x);
            path.add(new Cell(x, z));
        }
        while (z != target.z) {
            z += Integer.compare(target.z, z);
            path.add(new Cell(x, z));
        }
    }

    /** 出現済みの通路と部屋を描き、現在のフレームで伸びた部分を発光させます。 */
    private static Component render(int index, int time, int previous, int finish,
                                    List<TimedStep> steps, List<TimedRoom> rooms) {
        int[][] directions = new int[ROWS][COLUMNS];
        boolean[][] lit = new boolean[ROWS][COLUMNS];
        boolean settled = index == FRAME_COUNT - 1;
        for (TimedStep step : steps) {
            if (step.time <= time) {
                int forward = direction(step.from, step.to);
                int backward = direction(step.to, step.from);
                directions[step.from.z][step.from.x] |= forward;
                directions[step.to.z][step.to.x] |= backward;
                if (!settled && step.time > previous) {
                    lit[step.from.z][step.from.x] = true;
                    lit[step.to.z][step.to.x] = true;
                }
            }
        }

        GlyphLine line = new GlyphLine(index + 1);
        for (int z = 0; z < ROWS; z++) {
            for (int x = 0; x < COLUMNS; x++) {
                int mask = directions[z][x];
                if (mask != 0) {
                    line.tile(x, z, mask - 1 + (lit[z][x] ? ROUTE_ACTIVE_OFFSET : 0));
                }
            }
        }
        for (TimedRoom room : rooms) {
            int roomFrame = Math.ceilDiv(room.time * LAST_CONSTRUCTION_FRAME, finish);
            int age = index - roomFrame;
            if (age >= 0) {
                line.tile(room.cell.x, room.cell.z, roomTile(room.room, age, settled));
            }
        }
        return line.finish();
    }

    /** 通路マスの隣接方向をアトラスのビットに変換します。 */
    private static int direction(Cell from, Cell to) {
        if (from.x != to.x) {
            return from.x < to.x ? EAST : WEST;
        }
        return from.z < to.z ? SOUTH : NORTH;
    }

    /** 部屋の役割、形状、積み上がり段階に応じた字形を選びます。 */
    private static int roomTile(DungeonLayout.Room room, int age, boolean settled) {
        if (!settled && age == 0 && room.role() != DungeonLayout.RoomRole.START) {
            return ROOM_FOOTING;
        }
        boolean rising = !settled && age < 2;
        return switch (room.role()) {
            case START -> rising ? ENTRANCE_RISING : ENTRANCE;
            case NORMAL -> rising ? ROOM_RISING
                    : room.shape() == DungeonRoomShape.CYLINDER ? ROUND_ROOM : RECTANGULAR_ROOM;
            case BOSS -> rising ? BOSS_RISING : BOSS_ROOM;
        };
    }

    private record Cell(int x, int z) {
    }

    private record TimedStep(Cell from, Cell to, int time) {
    }

    private record TimedRoom(Cell cell, DungeonLayout.Room room, int time) {
    }

    private record Projection(double midX, double midZ, double scaleX, double scaleZ) {

        /** 部屋の中心と通路全体を囲み、細長い形でも短軸がある程度読める縮尺を求めます。 */
        private static Projection fit(DungeonLayout layout) {
            if (layout.rooms().isEmpty()) {
                return new Projection(0, 0, 1, 1);
            }
            DungeonLayout.Rect first = layout.rooms().getFirst().bounds();
            int minX = first.centerX();
            int maxX = minX;
            int minZ = first.centerZ();
            int maxZ = minZ;
            for (DungeonLayout.Room room : layout.rooms()) {
                minX = Math.min(minX, room.bounds().centerX());
                maxX = Math.max(maxX, room.bounds().centerX());
                minZ = Math.min(minZ, room.bounds().centerZ());
                maxZ = Math.max(maxZ, room.bounds().centerZ());
            }
            for (DungeonLayout.Connection connection : layout.connections()) {
                for (DungeonLayout.Point point : connection.centerLine()) {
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

        /** ワールドの X/Z 座標を盤面内のマスへ丸めます。 */
        private Cell project(int x, int z) {
            int column = Math.clamp((int) Math.round((x - midX) * scaleX + (COLUMNS - 1) / 2.0), 0, COLUMNS - 1);
            int row = Math.clamp((int) Math.round((z - midZ) * scaleZ + (ROWS - 1) / 2.0), 0, ROWS - 1);
            return new Cell(column, row);
        }
    }

    private static final class GlyphLine {
        private final StringBuilder content = new StringBuilder();
        private int cursor = BOARD_ADVANCE;

        private GlyphLine(int board) {
            content.append((char) (BOARD_BASE + board));
        }

        /** 負の字送りで盤面上を移動し、指定マスに字形を重ねます。 */
        private void tile(int x, int z, int tile) {
            moveTo(TILE_LEFT + x * TILE_STEP);
            content.append((char) (TILE_BASE + z * TILES_PER_ROW + tile));
            cursor += TILE_ADVANCE;
        }

        /** 描画に使う文字列の幅を盤面に合わせ、タイトルの中央寄せを固定します。 */
        private Component finish() {
            moveTo(BOARD_WIDTH);
            return Component.text(content.toString()).font(FONT).color(NamedTextColor.WHITE).shadowColor(ShadowColor.none());
        }

        /** 現在位置から目的位置までを、表示されない字送りに変換します。 */
        private void moveTo(int x) {
            if (x != cursor) {
                content.append((char) (SPACE_CENTER + x - cursor));
                cursor = x;
            }
        }
    }
}