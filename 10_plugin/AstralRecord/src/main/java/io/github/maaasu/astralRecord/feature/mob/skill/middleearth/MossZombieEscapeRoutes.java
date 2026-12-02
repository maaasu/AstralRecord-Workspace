package io.github.maaasu.astralRecord.feature.mob.skill.middleearth;

import io.github.maaasu.astralRecord.feature.combat.service.DamageService;
import io.github.maaasu.astralRecord.feature.condition.service.ConditionService;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.bukkit.block.data.type.Slab;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** 一回のAI判断で各技が共有する、参加者と床のスナップショット。地形不明の経路は使いません。 */
final class MossZombieEscapeRoutes {
    private static final double STEP = 0.5D;
    private static final int REACTION_TICKS = 6;
    private static final int MAX_COLUMNS = 384;
    private static final int[] DX = {1, -1, 0, 0};
    private static final int[] DZ = {0, 0, 1, -1};
    private final World world;
    private final Predicate<Location> room;
    private final Map<Cell, Boolean> columns = new HashMap<>();
    private final BoundingBox bossBody;
    private final List<Player> players;
    private final ConditionService conditions;
    private final DamageService damage;

    MossZombieEscapeRoutes(Location boss, BoundingBox bossBody, double targetDistance, Predicate<Location> room,
                           DamageService damage, ConditionService conditions) {
        world = boss.getWorld();
        this.room = room;
        this.conditions = conditions;
        this.damage = damage;
        this.bossBody = bossBody;
        // 長い直線と、技設定で遠くなる場合も含めて標的足元の胞子を覆う。
        players = damage.mobCombatTargets(boss, Math.max(17.0D, targetDistance + 3.0D), 3.0D).stream()
                .filter(Player.class::isInstance).map(Player.class::cast)
                .filter(p -> p.getGameMode() != GameMode.CREATIVE && p.getGameMode() != GameMode.SPECTATOR)
                .filter(p -> room.test(p.getLocation())).toList();
    }

    boolean allCanEscape(Location center, long warningTicks, Predicate<Location> danger) {
        if (!room.test(center)) return false;
        for (Player player : players) {
            Location feet = player.getLocation();
            if (!danger.test(feet) || Math.abs(feet.getY() - center.getY()) > MossZombieSkillSupport.VERTICAL_REACH
                    || !MossZombieSkillSupport.hasClearPath(center, player)) continue;
            if (!conditions.canMove(damage.resolveEntity(player))) return false;
            Location ground = MossZombieSkillSupport.groundBelow(feet);
            // 自動で上がれる半段まで。細い階段の縁や跳躍を必要とする高低差は退路に数えない。
            if (ground == null || Math.abs(ground.getY() * 2 - Math.rint(ground.getY() * 2)) > 0.02D) return false;
            var stepHeight = player.getAttribute(Attribute.STEP_HEIGHT);
            boolean halfSteps = stepHeight != null && stepHeight.getValue() >= 0.5D;
            var attribute = player.getAttribute(Attribute.MOVEMENT_SPEED);
            double speed = attribute == null ? 0.0D : Math.clamp(attribute.getValue() / 0.1D, 0.0D, 1.0D);
            double budget = Math.max(0, warningTicks - REACTION_TICKS) * 0.16D * speed;
            int y = (int) Math.floor(ground.getY() + 0.01D);
            if (!halfSteps && ground.getY() - y > 0.01D) return false;
            int headroom = Math.max(2, (int) Math.ceil(player.getHeight()));
            BoundingBox obstacle = bossBody.getMaxY() > y && bossBody.getMinY() < y + player.getHeight()
                    ? bossBody : null;
            if (!canEscape(ground, player.getWidth() * 0.5D, budget, danger,
                    (x, z) -> walkable(x, y, z, headroom, halfSteps), obstacle)) return false;
        }
        return true;
    }

    /** 半ブロック刻みの四近傍。深さは実際に歩いた道のりで、角を斜めにすり抜けません。 */
    static boolean canEscape(Location start, double halfWidth, double budget, Predicate<Location> danger,
                             Floor floor, @Nullable BoundingBox obstacle) {
        int steps = (int) Math.floor(budget / STEP);
        if (steps < 1) return false;
        int side = steps * 2 + 1;
        boolean[] visited = new boolean[side * side];
        int[] queue = new int[visited.length];
        int begin = 0, end = 1;
        queue[0] = steps * side + steps;
        visited[queue[0]] = true;
        for (int depth = 1; depth <= steps && begin < end; depth++) {
            int limit = end;
            while (begin < limit) {
                int at = queue[begin++];
                int col = at % side, row = at / side;
                double x = start.getX() + (col - steps) * STEP;
                double z = start.getZ() + (row - steps) * STEP;
                for (int dir = 0; dir < DX.length; dir++) {
                    int nextCol = col + DX[dir], nextRow = row + DZ[dir];
                    int next = nextRow * side + nextCol;
                    if (visited[next]) continue;
                    double nextX = x + DX[dir] * STEP, nextZ = z + DZ[dir] * STEP;
                    if (!clearStep(floor, halfWidth, x, z, nextX, nextZ)) continue;
                    double penetration = penetration(obstacle, halfWidth, nextX, nextZ);
                    // 開始時からめり込んでいる場合は離れる向きだけ通す。胴体を抜けて裏へ出る道は使わない。
                    if (penetration > 0 && penetration >= penetration(obstacle, halfWidth, x, z)) continue;
                    visited[next] = true;
                    Location point = new Location(start.getWorld(), nextX, start.getY(), nextZ);
                    if (penetration <= 0 && safelyOutside(danger, point)) return true;
                    queue[end++] = next;
                }
            }
        }
        return false;
    }

    private static double penetration(@Nullable BoundingBox obstacle, double width, double x, double z) {
        if (obstacle == null) return 0;
        return Math.min(Math.min(x - obstacle.getMinX(), obstacle.getMaxX() - x),
                Math.min(z - obstacle.getMinZ(), obstacle.getMaxZ() - z)) + width;
    }

    /** 輪郭ぎりぎりの一点を安全地帯とみなさず、立ち位置に少し余裕を残します。 */
    private static boolean safelyOutside(Predicate<Location> danger, Location point) {
        if (danger.test(point)) return false;
        for (int dir = 0; dir < DX.length; dir++) {
            if (danger.test(point.clone().add(DX[dir] * 0.18D, 0, DZ[dir] * 0.18D))) return false;
        }
        return true;
    }

    /** 体幅を含む移動区間の全列を確認します。壁に接しているだけの列は含みません。 */
    private static boolean clearStep(Floor floor, double w, double x, double z, double nx, double nz) {
        double width = Math.max(0.0D, w - 0.00001D);
        int minX = (int) Math.floor(Math.min(x, nx) - width), maxX = (int) Math.floor(Math.max(x, nx) + width);
        int minZ = (int) Math.floor(Math.min(z, nz) - width), maxZ = (int) Math.floor(Math.max(z, nz) + width);
        for (int cx = minX; cx <= maxX; cx++) {
            for (int cz = minZ; cz <= maxZ; cz++) if (!floor.at(cx, cz)) return false;
        }
        return true;
    }

    private boolean walkable(int x, int y, int z, int headroom, boolean halfSteps) {
        Cell cell = new Cell(x, y, z, headroom, halfSteps);
        Boolean cached = columns.get(cell);
        if (cached != null) return cached;
        if (columns.size() >= MAX_COLUMNS) return false;
        boolean safe = hasFloor(cell);
        columns.put(cell, safe);
        return safe;
    }

    private boolean hasFloor(Cell cell) {
        int x = cell.x, y = cell.y, z = cell.z;
        int clearance = cell.headroom + (cell.halfSteps ? 1 : 0);
        if (y <= world.getMinHeight() || y + clearance > world.getMaxHeight()
                || !world.isChunkLoaded(x >> 4, z >> 4) || !room.test(new Location(world, x + 0.5D, y, z + 0.5D)))
            return false;
        return walkableColumn(world, x, y, z, cell.halfSteps, clearance);
    }

    /** 通れる床は基準高または上半段の水平面だけ。段の境目でも体全体に頭上余裕を確保します。 */
    static boolean walkableColumn(World world, int x, int y, int z, boolean halfSteps, int clearance) {
        Block feet = world.getBlockAt(x, y, z);
        if (unsafe(feet)) return false;
        if (feet.isPassable()) {
            Block support = world.getBlockAt(x, y - 1, z);
            if (unsafe(support) || support.isPassable()
                    || !support.getBlockData().isFaceSturdy(BlockFace.UP, BlockSupport.FULL)
                    || Math.abs(support.getBoundingBox().getMaxY() - y) > 0.01D) return false;
        } else if (!halfSteps || !(feet.getBlockData() instanceof Slab slab)
                || slab.getType() != Slab.Type.BOTTOM || slab.isWaterlogged()) {
            return false;
        }
        for (int i = 1; i < clearance; i++) {
            Block space = world.getBlockAt(x, y + i, z);
            if (!space.isPassable() || unsafe(space)) return false;
        }
        return true;
    }

    private static boolean unsafe(Block block) {
        return block.isLiquid() || switch (block.getType()) {
            case MAGMA_BLOCK, CAMPFIRE, SOUL_CAMPFIRE, FIRE, SOUL_FIRE, CACTUS, SWEET_BERRY_BUSH,
                    POWDER_SNOW, COBWEB, SOUL_SAND, HONEY_BLOCK, WITHER_ROSE -> true;
            default -> false;
        };
    }

    @FunctionalInterface
    interface Floor { boolean at(int x, int z); }
    /** 予兆の内外の半径・退路・着弾に同じ寸法を渡します。地鳴りでは内側の半径を0にします。 */
    record Ring(double inner, double outer) {
        boolean contains(Location center, Location point) {
            double squared = MossZombieSkillSupport.horizontalSquared(center, point);
            return squared >= inner * inner && squared <= outer * outer;
        }
    }
    private record Cell(int x, int y, int z, int headroom, boolean halfSteps) {}
}
