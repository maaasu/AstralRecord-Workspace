package dev.astralrecord.server.feature.challenge.boss.morgras;

import java.util.function.Predicate;
import net.minestom.server.coordinate.Vec;

/** Small four-neighbour escape search, independent of the server's block and collision adapter. */
public final class MorgrasEscapeSearch {
    private static final double STEP = .5;
    private static final int[] DX = {-1, 1, 0, 0};
    private static final int[] DZ = {0, 0, -1, 1};

    @FunctionalInterface public interface Floor { boolean walkable(int x, int z); }
    public record Obstacle(double minX, double maxX, double minZ, double maxZ) {
        public double penetration(double width, double x, double z) {
            return Math.min(Math.min(x - minX, maxX - x), Math.min(z - minZ, maxZ - z)) + width;
        }
    }

    public static boolean canEscape(Vec start, double halfWidth, double budget, Predicate<Vec> danger,
                             Floor floor, Obstacle boss) {
        if (!Double.isFinite(budget) || !Double.isFinite(halfWidth) || halfWidth < 0) return false;
        // Paper's longest local warning needs less than this bounded search radius.
        int steps = (int)Math.min(32, Math.floor(budget / STEP));
        if (steps < 1) return false;
        int side = steps * 2 + 1;
        boolean[] visited = new boolean[side * side];
        int[] queue = new int[visited.length];
        int read = 0, end = 1;
        queue[0] = steps * side + steps;
        visited[queue[0]] = true;
        for (int depth = 1; depth <= steps && read < end; depth++) {
            int limit = end;
            while (read < limit) {
                int cell = queue[read++], col = cell % side, row = cell / side;
                double x = start.x() + (col - steps) * STEP, z = start.z() + (row - steps) * STEP;
                for (int dir = 0; dir < DX.length; dir++) {
                    int nc = col + DX[dir], nr = row + DZ[dir];
                    if (nc < 0 || nr < 0 || nc >= side || nr >= side) continue;
                    int next = nr * side + nc;
                    if (visited[next]) continue;
                    double nx = x + DX[dir] * STEP, nz = z + DZ[dir] * STEP;
                    if (!clearStep(floor, halfWidth, x, z, nx, nz)) continue;
                    double penetration = boss == null ? 0 : boss.penetration(halfWidth, nx, nz);
                    if (penetration > 0 && penetration >= boss.penetration(halfWidth, x, z)) continue;
                    visited[next] = true;
                    var at = new Vec(nx, start.y(), nz);
                    if (penetration <= 0 && outside(danger, at)) return true;
                    queue[end++] = next;
                }
            }
        }
        return false;
    }

    private static boolean outside(Predicate<Vec> danger, Vec at) {
        if (danger.test(at)) return false;
        for (int i = 0; i < DX.length; i++) {
            if (danger.test(at.add(DX[i] * .18, 0, DZ[i] * .18))) return false;
        }
        return true;
    }

    private static boolean clearStep(Floor floor, double halfWidth, double x, double z, double nx, double nz) {
        double width = Math.max(0, halfWidth - .00001);
        int minX = (int)Math.floor(Math.min(x, nx) - width), maxX = (int)Math.floor(Math.max(x, nx) + width);
        int minZ = (int)Math.floor(Math.min(z, nz) - width), maxZ = (int)Math.floor(Math.max(z, nz) + width);
        for (int cx = minX; cx <= maxX; cx++) for (int cz = minZ; cz <= maxZ; cz++)
            if (!floor.walkable(cx, cz)) return false;
        return true;
    }
}
