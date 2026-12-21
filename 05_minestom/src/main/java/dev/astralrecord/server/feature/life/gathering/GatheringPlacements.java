package dev.astralrecord.server.feature.life.gathering;

import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;

/** 採集スポナーのゲーム内位置。永続化と競合検出はワールド配置 API が担当する。 */
final class GatheringPlacements {
    record Site(String world, int x, int y, int z) {
        static Site at(String world, Point point) {
            return new Site(world, point.blockX(), point.blockY(), point.blockZ());
        }

        Pos center() {
            return new Pos(x + 0.5, y, z + 0.5);
        }
    }
}
