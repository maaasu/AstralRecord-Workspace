package dev.astralrecord.server.feature.challenge.boss.morgras;


import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Predicate;

/** 一波の予告開始位置から、走行やジャンプを使わず到達できる水平な2×2の島を選びます。 */
public record MorgrasRefugePlan(Set<Cell> tiles, Set<UUID> eligible) {
    public static final int MAX_STEPS = 6;
    private static final int MAX_ISLANDS = 4;
    private static final int MAX_PARTICIPANTS = 6;
    public static final MorgrasRefugePlan EMPTY = new MorgrasRefugePlan(Set.of(), Set.of());

    public record Walker(Cell start, int steps) {}
    public record Cell(int x, int z) {
        public Cell offset(int dx, int dz) { return new Cell(x + dx, z + dz); }
    }

    /** 波の途中で離れた参加者は、同じ予告に戻っても判定に復帰しません。 */
    public MorgrasRefugePlan retainPresent(Set<UUID> present) {
        if (present.containsAll(eligible)) return this;
        Set<UUID> retained = new HashSet<>(eligible);
        retained.retainAll(present);
        return new MorgrasRefugePlan(tiles, Set.copyOf(retained));
    }

    /** 参加者に回避時間を与える表示が実際に届き、現在も島の外にいる場合だけ被弾します。 */
    public boolean hits(UUID player, Cell feet, boolean sawWarning) {
        return sawWarning && eligible.contains(player) && !tiles.contains(feet);
    }

    /** 各参加者から4近傍を最大6歩探索。通行可否は一波に各タイル一度だけ問い合わせます。 */
    public static MorgrasRefugePlan select(Map<UUID, Walker> starts, Predicate<Cell> walkable,
                                    Set<Cell> previous, int wave) {
        Map<Cell, Boolean> floor = new HashMap<>();
        Predicate<Cell> checked = cell -> floor.computeIfAbsent(cell, walkable::test);
        Map<UUID, Map<Cell, Integer>> routes = new HashMap<>();
        Comparator<Cell> order = switch (wave % 3) {
            case 1 -> Comparator.comparingInt(Cell::x).reversed().thenComparingInt(Cell::z);
            case 2 -> Comparator.comparingInt(Cell::z).reversed().thenComparingInt(Cell::x);
            default -> Comparator.comparingInt(Cell::x).thenComparingInt(Cell::z);
        };
        Set<Cell> anchors = new TreeSet<>(order);
        for (UUID id : starts.keySet().stream().sorted().limit(MAX_PARTICIPANTS).toList()) {
            Walker walker = starts.get(id);
            if (!checked.test(walker.start())) continue;
            Map<Cell, Integer> distances = distances(walker, checked);
            routes.put(id, distances);
            for (Cell cell : distances.keySet()) {
                anchors.add(cell);
                anchors.add(cell.offset(-1, 0));
                anchors.add(cell.offset(0, -1));
                anchors.add(cell.offset(-1, -1));
            }
        }

        List<Island> candidates = new ArrayList<>();
        for (Cell anchor : anchors) {
            List<Cell> tiles = List.of(anchor, anchor.offset(1, 0), anchor.offset(0, 1), anchor.offset(1, 1));
            if (!tiles.stream().allMatch(checked)) continue;
            Map<UUID, Integer> steps = new HashMap<>();
            for (var entry : routes.entrySet()) {
                int nearest = MAX_STEPS + 1;
                for (Cell tile : tiles) nearest = Math.min(nearest, entry.getValue().getOrDefault(tile, MAX_STEPS + 1));
                if (nearest <= MAX_STEPS) steps.put(entry.getKey(), nearest);
            }
            int overlap = (int) tiles.stream().filter(previous::contains).count();
            candidates.add(new Island(tiles, steps, overlap));
        }

        Set<Cell> safe = new LinkedHashSet<>();
        Set<UUID> covered = new HashSet<>();
        for (int count = 0; count < MAX_ISLANDS && covered.size() < routes.size(); count++) {
            Island best = null;
            int highest = 0;
            for (Island candidate : candidates) {
                int score = candidate.score(covered);
                if (score > highest) {
                    highest = score;
                    best = candidate;
                }
            }
            if (best == null) break;
            safe.addAll(best.tiles());
            covered.addAll(best.steps().keySet());
        }
        return new MorgrasRefugePlan(Set.copyOf(safe), Set.copyOf(covered));
    }

    private static Map<Cell, Integer> distances(Walker walker, Predicate<Cell> walkable) {
        Map<Cell, Integer> distance = new HashMap<>();
        ArrayDeque<Cell> queue = new ArrayDeque<>();
        queue.add(walker.start());
        distance.put(walker.start(), 0);
        int budget = Math.clamp(walker.steps(), 0, MAX_STEPS);
        while (!queue.isEmpty()) {
            Cell cell = queue.remove();
            int steps = distance.get(cell);
            if (steps == budget) continue;
            for (Cell next : List.of(cell.offset(-1, 0), cell.offset(1, 0), cell.offset(0, -1), cell.offset(0, 1))) {
                if (distance.containsKey(next) || !walkable.test(next)) continue;
                distance.put(next, steps + 1);
                queue.add(next);
            }
        }
        return distance;
    }

    private record Island(List<Cell> tiles, Map<UUID, Integer> steps, int overlap) {
        /** より多くの未対応者を誘導し、同数なら前波と重ならず少し歩く島を優先します。 */
        public int score(Set<UUID> covered) {
            int players = 0;
            int movement = 0;
            for (var route : steps.entrySet()) {
                if (covered.contains(route.getKey())) continue;
                players++;
                movement += Math.min(4, route.getValue());
            }
            // 最大6人・4タイルなので、下位の評価項が上位の優先順を変えることはありません。
            return players * 1000 - overlap * 50 + movement;
        }
    }
}
