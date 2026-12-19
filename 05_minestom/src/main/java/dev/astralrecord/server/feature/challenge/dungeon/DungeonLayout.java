package dev.astralrecord.server.feature.challenge.dungeon;


import java.util.List;

/** seed から決定した、ブロックを持たない純粋なダンジョン配置計画です。 */
public record DungeonLayout(
        long seed,
        int areaWidth,
        int areaDepth,
        int baseY,
        int roomHeight,
        List<Room> rooms,
        List<Connection> connections,
        int startRoomId,
        int bossRoomId
) {
    public DungeonLayout {
        rooms = List.copyOf(rooms);
        connections = List.copyOf(connections);
    }

    /** 部屋の進行上の役割です。 */
    public enum RoomRole {
        START,
        NORMAL,
        TREASURE,
        REST,
        ELITE,
        BOSS
    }

    /** X/Z 平面上の両端を含む矩形です。 */
    public record Rect(int minX, int minZ, int maxX, int maxZ) {
        public int width() {
            return maxX - minX + 1;
        }

        public int depth() {
            return maxZ - minZ + 1;
        }

        public int centerX() {
            return (minX + maxX) / 2;
        }

        public int centerZ() {
            return (minZ + maxZ) / 2;
        }

        public boolean contains(int x, int z) {
            return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
        }

        public boolean intersects(Rect other) {
            return minX <= other.maxX && maxX >= other.minX
                    && minZ <= other.maxZ && maxZ >= other.minZ;
        }
    }

    /** 生成済み部屋です。 */
    public record Room(
            int id,
            Rect bounds,
            DungeonRoomShape shape,
            DungeonRoomType type,
            RoomRole role,
            int distanceFromStart
    ) {
        public boolean interior(int x, int z) {
            return contains(x, z) && contains(x - 1, z) && contains(x + 1, z)
                    && contains(x, z - 1) && contains(x, z + 1);
        }

        public boolean contains(int x, int z) {
            if (!bounds.contains(x, z)) {
                return false;
            }
            if (shape == DungeonRoomShape.RECTANGLE) {
                return true;
            }
            double radiusX = Math.max(1.0D, (bounds.width() - 1) / 2.0D);
            double radiusZ = Math.max(1.0D, (bounds.depth() - 1) / 2.0D);
            double normalizedX = (x - (bounds.minX() + bounds.maxX()) / 2.0D) / radiusX;
            double normalizedZ = (z - (bounds.minZ() + bounds.maxZ()) / 2.0D) / radiusZ;
            return normalizedX * normalizedX + normalizedZ * normalizedZ <= 1.0D;
        }
    }

    /** 直交通路の中心線上の座標です。 */
    public record Point(int x, int z) {
    }

    /** 親部屋から子部屋へ向かう進行方向付き接続です。 */
    public record Connection(
            int id,
            int fromRoomId,
            int toRoomId,
            List<Point> centerLine
    ) {
        public Connection {
            centerLine = List.copyOf(centerLine);
        }
    }
}
