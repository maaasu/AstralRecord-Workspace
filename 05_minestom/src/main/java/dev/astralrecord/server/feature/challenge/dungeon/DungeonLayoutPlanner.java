package dev.astralrecord.server.feature.challenge.dungeon;


import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.SplittableRandom;

/**
 * Bukkit API に依存せず、BSP で部屋と接続木を決定する純粋な生成器です。
 * 同じマスタと seed からは常に同じ配置を返します。
 */
public final class DungeonLayoutPlanner {
    private static final int PARTITION_MARGIN = 2;
    private static final int MAX_LAYOUT_ATTEMPTS = 64;
    private static final long ATTEMPT_SALT = 0x9E3779B97F4A7C15L;

    private final Runnable checkPreparing;

    public DungeonLayoutPlanner() {
        this(() -> {});
    }

    public DungeonLayoutPlanner(Runnable checkPreparing) {
        this.checkPreparing = checkPreparing;
    }

    /**
     * BSP 配置を生成します。
     *
     * @param generation ダンジョン定義
     * @param seed 再現用 seed
     * @return 配置計画
     */
    public DungeonLayout plan(DungeonGeneration generation, long seed) {
        int targetRoomCount = chooseInclusive(
                new SplittableRandom(seed ^ 0x6A09E667F3BCC909L),
                generation.roomCount()
        );

        for (int attempt = 0; attempt < MAX_LAYOUT_ATTEMPTS; attempt++) {
            checkPreparing.run();
            SplittableRandom random = new SplittableRandom(seed + ATTEMPT_SALT * attempt);
            DungeonLayout layout = tryPlan(generation, seed, targetRoomCount, random);
            if (layout != null) {
                return layout;
            }
        }
        throw new IllegalArgumentException(
                "BSP could not place " + targetRoomCount + " rooms in "
                        + generation.areaWidth() + "x" + generation.areaDepth()
        );
    }

    private DungeonLayout tryPlan(
            DungeonGeneration generation,
            long seed,
            int targetRoomCount,
            SplittableRandom random
    ) {
        Node root = new Node(new DungeonLayout.Rect(
                0,
                0,
                generation.areaWidth() - 1,
                generation.areaDepth() - 1
        ));
        List<Node> leaves = new ArrayList<>();
        int minimumPartitionSize = generation.roomSize().min() + PARTITION_MARGIN * 2;
        int minimumBossPartitionSize = generation.bossRoomSize().min() + PARTITION_MARGIN * 2;
        if (!splitForBoss(root, generation, minimumPartitionSize, minimumBossPartitionSize, random)) {
            return null;
        }
        leaves.add(root.left);
        leaves.add(root.right);

        while (leaves.size() < targetRoomCount) {
            List<Node> splittable = leaves.stream()
                    .filter(node -> !node.bossReserved)
                    .filter(node -> canSplit(node.bounds, minimumPartitionSize))
                    .sorted(Comparator
                            .comparingInt((Node node) -> node.bounds.width() * node.bounds.depth())
                            .reversed()
                            .thenComparingInt(node -> node.bounds.minX())
                            .thenComparingInt(node -> node.bounds.minZ()))
                    .toList();
            if (splittable.isEmpty()) {
                return null;
            }

            int candidateWindow = Math.min(3, splittable.size());
            Node selected = splittable.get(random.nextInt(candidateWindow));
            if (!split(selected, generation, minimumPartitionSize, random)) {
                return null;
            }
            leaves.remove(selected);
            leaves.add(selected.left);
            leaves.add(selected.right);
        }

        leaves.sort(Comparator
                .comparingInt((Node node) -> node.bounds.minX())
                .thenComparingInt(node -> node.bounds.minZ()));
        List<PlacedRoom> placedRooms = new ArrayList<>(leaves.size());
        for (int id = 0; id < leaves.size(); id++) {
            Node leaf = leaves.get(id);
            DungeonLayout.Rect roomBounds = createRoomBounds(
                    leaf.bounds,
                    leaf.bossReserved ? generation.bossRoomSize() : generation.roomSize(),
                    random
            );
            DungeonRoomShape shape = chooseShape(generation.roomShapes(), random);
            DungeonRoomType type = chooseRoomType(generation.roomTypes(), random);
            leaf.roomId = id;
            placedRooms.add(new PlacedRoom(id, roomBounds, shape, type, leaf.bossReserved));
        }

        List<Edge> edges = new ArrayList<>(leaves.size() - 1);
        collectConnections(root, placedRooms, edges);
        if (edges.size() != leaves.size() - 1) {
            return null;
        }

        int startRoomId = placedRooms.stream()
                .filter(room -> !room.bossReserved())
                .min(Comparator
                        .comparingInt((PlacedRoom room) -> room.bounds.minX())
                        .thenComparingInt(room -> room.bounds.minZ())
                        .thenComparingInt(PlacedRoom::id))
                .orElseThrow()
                .id;

        Map<Integer, Set<Integer>> adjacency = adjacency(placedRooms.size(), edges);
        Traversal traversal = traverse(startRoomId, adjacency);
        int bossRoomId = placedRooms.stream()
                .filter(PlacedRoom::bossReserved)
                .findFirst()
                .orElseThrow()
                .id;

        Map<Integer, DungeonLayout.RoomRole> roles = assignRoles(
                placedRooms,
                startRoomId,
                bossRoomId,
                traversal,
                generation.specialRooms(),
                random
        );
        if (roles == null) {
            return null;
        }
        List<DungeonLayout.Room> rooms = new ArrayList<>(placedRooms.size());
        for (PlacedRoom room : placedRooms) {
            rooms.add(new DungeonLayout.Room(
                    room.id,
                    room.bounds,
                    room.shape,
                    room.type,
                    roles.getOrDefault(room.id, DungeonLayout.RoomRole.NORMAL),
                    traversal.distance.get(room.id)
            ));
        }

        Map<Integer, PlacedRoom> roomById = new HashMap<>();
        for (PlacedRoom room : placedRooms) {
            roomById.put(room.id, room);
        }
        List<Integer> childIds = traversal.parent.keySet().stream().sorted().toList();
        List<DungeonLayout.Connection> connections = new ArrayList<>(childIds.size());
        Set<DungeonLayout.Point> reservedCorridors = new LinkedHashSet<>();
        int connectionId = 0;
        for (int childId : childIds) {
            int parentId = traversal.parent.get(childId);
            PlacedRoom from = roomById.get(parentId);
            PlacedRoom to = roomById.get(childId);
            List<DungeonLayout.Point> centerLine = routeCenterLine(
                    from,
                    to,
                    placedRooms,
                    reservedCorridors,
                    generation,
                    random.nextBoolean()
            );
            if (centerLine == null) {
                return null;
            }
            reservedCorridors.addAll(centerLine);
            connections.add(new DungeonLayout.Connection(
                    connectionId++,
                    parentId,
                    childId,
                    centerLine
            ));
        }

        return new DungeonLayout(
                seed,
                generation.areaWidth(),
                generation.areaDepth(),
                generation.baseY(),
                generation.roomHeight(),
                rooms,
                connections,
                startRoomId,
                bossRoomId
        );
    }

    private boolean canSplit(DungeonLayout.Rect bounds, int minimumPartitionSize) {
        return bounds.width() >= minimumPartitionSize * 2
                || bounds.depth() >= minimumPartitionSize * 2;
    }

    private boolean split(
            Node node,
            DungeonGeneration generation,
            int minimumPartitionSize,
            SplittableRandom random
    ) {
        int width = node.bounds.width();
        int depth = node.bounds.depth();
        boolean canSplitX = width >= minimumPartitionSize * 2;
        boolean canSplitZ = depth >= minimumPartitionSize * 2;
        if (!canSplitX && !canSplitZ) {
            return false;
        }

        boolean splitX;
        if (!canSplitZ) {
            splitX = true;
        } else if (!canSplitX) {
            splitX = false;
        } else if (width > depth * 1.25D) {
            splitX = true;
        } else if (depth > width * 1.25D) {
            splitX = false;
        } else {
            splitX = random.nextBoolean();
        }

        int length = splitX ? width : depth;
        int ratioMin = (int) Math.ceil(length * generation.splitRatioMin());
        int ratioMax = (int) Math.floor(length * generation.splitRatioMax());
        int lower = Math.max(minimumPartitionSize, ratioMin);
        int upper = Math.min(length - minimumPartitionSize, ratioMax);
        if (lower > upper) {
            lower = minimumPartitionSize;
            upper = length - minimumPartitionSize;
        }
        if (lower > upper) {
            return false;
        }
        int firstLength = lower + random.nextInt(upper - lower + 1);

        if (splitX) {
            int leftMaxX = node.bounds.minX() + firstLength - 1;
            node.left = new Node(new DungeonLayout.Rect(
                    node.bounds.minX(), node.bounds.minZ(), leftMaxX, node.bounds.maxZ()));
            node.right = new Node(new DungeonLayout.Rect(
                    leftMaxX + 1, node.bounds.minZ(), node.bounds.maxX(), node.bounds.maxZ()));
        } else {
            int leftMaxZ = node.bounds.minZ() + firstLength - 1;
            node.left = new Node(new DungeonLayout.Rect(
                    node.bounds.minX(), node.bounds.minZ(), node.bounds.maxX(), leftMaxZ));
            node.right = new Node(new DungeonLayout.Rect(
                    node.bounds.minX(), leftMaxZ + 1, node.bounds.maxX(), node.bounds.maxZ()));
        }
        return true;
    }

    /**
     * 最初の BSP 分割で、通常部屋とは別にボス部屋を収容できる葉区画を予約します。
     *
     * @param root 分割前の根区画
     * @param generation 生成設定
     * @param minimumPartitionSize 通常部屋を収容する最小区画長
     * @param minimumBossPartitionSize ボス部屋を収容する最小区画長
     * @param random seed 由来の乱数
     * @return ボス用葉区画を予約できた場合は {@code true}
     */
    private boolean splitForBoss(
            Node root,
            DungeonGeneration generation,
            int minimumPartitionSize,
            int minimumBossPartitionSize,
            SplittableRandom random
    ) {
        int width = root.bounds.width();
        int depth = root.bounds.depth();
        boolean canSplitX = width >= minimumPartitionSize + minimumBossPartitionSize
                && depth >= minimumBossPartitionSize;
        boolean canSplitZ = depth >= minimumPartitionSize + minimumBossPartitionSize
                && width >= minimumBossPartitionSize;
        if (!canSplitX && !canSplitZ) {
            return false;
        }

        boolean splitX;
        if (!canSplitZ) {
            splitX = true;
        } else if (!canSplitX) {
            splitX = false;
        } else if (width > depth * 1.25D) {
            splitX = true;
        } else if (depth > width * 1.25D) {
            splitX = false;
        } else {
            splitX = random.nextBoolean();
        }

        int length = splitX ? width : depth;
        int firstLength = length - minimumBossPartitionSize;

        if (splitX) {
            int leftMaxX = root.bounds.minX() + firstLength - 1;
            root.left = new Node(new DungeonLayout.Rect(
                    root.bounds.minX(), root.bounds.minZ(), leftMaxX, root.bounds.maxZ()));
            root.right = new Node(new DungeonLayout.Rect(
                    leftMaxX + 1, root.bounds.minZ(), root.bounds.maxX(), root.bounds.maxZ()));
        } else {
            int leftMaxZ = root.bounds.minZ() + firstLength - 1;
            root.left = new Node(new DungeonLayout.Rect(
                    root.bounds.minX(), root.bounds.minZ(), root.bounds.maxX(), leftMaxZ));
            root.right = new Node(new DungeonLayout.Rect(
                    root.bounds.minX(), leftMaxZ + 1, root.bounds.maxX(), root.bounds.maxZ()));
        }
        root.right.bossReserved = true;
        return true;
    }

    private DungeonLayout.Rect createRoomBounds(
            DungeonLayout.Rect partition,
            DungeonGeneration.IntRange roomSize,
            SplittableRandom random
    ) {
        int availableWidth = partition.width() - PARTITION_MARGIN * 2;
        int availableDepth = partition.depth() - PARTITION_MARGIN * 2;
        int maxWidth = Math.min(roomSize.max(), availableWidth);
        int maxDepth = Math.min(roomSize.max(), availableDepth);
        if (maxWidth < roomSize.min() || maxDepth < roomSize.min()) {
            throw new IllegalArgumentException("Partition is too small for a room");
        }
        int width = roomSize.min() + random.nextInt(maxWidth - roomSize.min() + 1);
        int depth = roomSize.min() + random.nextInt(maxDepth - roomSize.min() + 1);
        int minX = partition.minX() + PARTITION_MARGIN
                + random.nextInt(availableWidth - width + 1);
        int minZ = partition.minZ() + PARTITION_MARGIN
                + random.nextInt(availableDepth - depth + 1);
        return new DungeonLayout.Rect(minX, minZ, minX + width - 1, minZ + depth - 1);
    }

    private DungeonRoomShape chooseShape(
            List<DungeonGeneration.WeightedShape> shapes,
            SplittableRandom random
    ) {
        int total = shapes.stream().mapToInt(DungeonGeneration.WeightedShape::weight).sum();
        int roll = random.nextInt(total);
        for (DungeonGeneration.WeightedShape shape : shapes) {
            roll -= shape.weight();
            if (roll < 0) {
                return shape.shape();
            }
        }
        return shapes.getLast().shape();
    }

    private DungeonRoomType chooseRoomType(
            List<DungeonGeneration.WeightedRoomType> roomTypes,
            SplittableRandom random
    ) {
        int total = roomTypes.stream().mapToInt(DungeonGeneration.WeightedRoomType::weight).sum();
        int roll = random.nextInt(total);
        for (DungeonGeneration.WeightedRoomType roomType : roomTypes) {
            roll -= roomType.weight();
            if (roll < 0) {
                return roomType.type();
            }
        }
        return roomTypes.getLast().type();
    }

    private List<Integer> collectConnections(
            Node node,
            List<PlacedRoom> rooms,
            List<Edge> edges
    ) {
        if (node.left == null || node.right == null) {
            return List.of(node.roomId);
        }
        List<Integer> leftRooms = collectConnections(node.left, rooms, edges);
        List<Integer> rightRooms = collectConnections(node.right, rooms, edges);
        Edge closest = null;
        int closestDistance = Integer.MAX_VALUE;
        for (int left : leftRooms) {
            for (int right : rightRooms) {
                PlacedRoom first = rooms.get(left);
                PlacedRoom second = rooms.get(right);
                int distance = Math.abs(first.bounds.centerX() - second.bounds.centerX())
                        + Math.abs(first.bounds.centerZ() - second.bounds.centerZ());
                if (distance < closestDistance
                        || (distance == closestDistance && compareEdge(left, right, closest) < 0)) {
                    closestDistance = distance;
                    closest = new Edge(left, right);
                }
            }
        }
        edges.add(closest);
        List<Integer> combined = new ArrayList<>(leftRooms.size() + rightRooms.size());
        combined.addAll(leftRooms);
        combined.addAll(rightRooms);
        return combined;
    }

    private int compareEdge(int first, int second, Edge other) {
        if (other == null) {
            return -1;
        }
        int firstCompare = Integer.compare(first, other.first);
        return firstCompare == 0 ? Integer.compare(second, other.second) : firstCompare;
    }

    private Map<Integer, Set<Integer>> adjacency(int roomCount, List<Edge> edges) {
        Map<Integer, Set<Integer>> result = new LinkedHashMap<>();
        for (int roomId = 0; roomId < roomCount; roomId++) {
            result.put(roomId, new LinkedHashSet<>());
        }
        for (Edge edge : edges) {
            result.get(edge.first).add(edge.second);
            result.get(edge.second).add(edge.first);
        }
        return result;
    }

    private Traversal traverse(
            int startRoomId,
            Map<Integer, Set<Integer>> adjacency
    ) {
        Map<Integer, Integer> parent = new LinkedHashMap<>();
        Map<Integer, Integer> distance = new LinkedHashMap<>();
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        distance.put(startRoomId, 0);
        queue.add(startRoomId);
        while (!queue.isEmpty()) {
            int current = queue.removeFirst();
            for (int next : adjacency.get(current).stream().sorted().toList()) {
                if (distance.containsKey(next)) {
                    continue;
                }
                parent.put(next, current);
                distance.put(next, distance.get(current) + 1);
                queue.addLast(next);
            }
        }
        if (distance.size() != adjacency.size()) {
            throw new IllegalStateException("Generated BSP graph is disconnected");
        }
        return new Traversal(parent, distance);
    }

    private List<DungeonLayout.Point> routeCenterLine(
            PlacedRoom from,
            PlacedRoom to,
            List<PlacedRoom> rooms,
            Set<DungeonLayout.Point> reservedCorridors,
            DungeonGeneration generation,
            boolean xFirst
    ) {
        int roomClearance = generation.corridorWidth() / 2 + 1;
        int corridorClearance = generation.corridorWidth() + 1;
        Set<DungeonLayout.Point> blocked = new HashSet<>();
        for (PlacedRoom room : rooms) {
            if (room.id == from.id || room.id == to.id) {
                continue;
            }
            addInflated(blocked, room.bounds, roomClearance);
        }
        for (DungeonLayout.Point point : reservedCorridors) {
            addInflated(blocked, point, corridorClearance);
        }

        DungeonLayout.Point start = new DungeonLayout.Point(from.bounds.centerX(), from.bounds.centerZ());
        DungeonLayout.Point target = new DungeonLayout.Point(to.bounds.centerX(), to.bounds.centerZ());
        int margin = Math.max(8, corridorClearance + 3);
        int minX = -margin;
        int minZ = -margin;
        int maxX = generation.areaWidth() - 1 + margin;
        int maxZ = generation.areaDepth() - 1 + margin;
        int[][] directions = xFirst
                ? new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}
                : new int[][]{{0, 1}, {0, -1}, {1, 0}, {-1, 0}};

        PriorityQueue<RouteCandidate> open = new PriorityQueue<>(Comparator
                .comparingInt(RouteCandidate::estimatedTotal)
                .thenComparingInt(RouteCandidate::cost)
                .thenComparingLong(RouteCandidate::sequence));
        Map<RouteState, Integer> bestCost = new HashMap<>();
        Map<RouteState, RouteState> parent = new HashMap<>();
        RouteState startState = new RouteState(start.x(), start.z(), -1);
        bestCost.put(startState, 0);
        long sequence = 0L;
        open.add(new RouteCandidate(startState, 0, manhattan(start, target) * 10, sequence++));
        RouteState reached = null;

        while (!open.isEmpty()) {
            checkPreparing.run();
            RouteCandidate current = open.poll();
            if (current.cost != bestCost.getOrDefault(current.state, Integer.MAX_VALUE)) {
                continue;
            }
            if (current.state.x == target.x() && current.state.z == target.z()) {
                reached = current.state;
                break;
            }
            for (int directionIndex = 0; directionIndex < directions.length; directionIndex++) {
                int nextX = current.state.x + directions[directionIndex][0];
                int nextZ = current.state.z + directions[directionIndex][1];
                if (nextX < minX || nextX > maxX || nextZ < minZ || nextZ > maxZ) {
                    continue;
                }
                DungeonLayout.Point nextPoint = new DungeonLayout.Point(nextX, nextZ);
                boolean insideEndpoint = from.bounds.contains(nextX, nextZ) || to.bounds.contains(nextX, nextZ);
                if (!insideEndpoint && blocked.contains(nextPoint)) {
                    continue;
                }
                int turnCost = current.state.direction >= 0
                        && current.state.direction != directionIndex ? 3 : 0;
                int nextCost = current.cost + 10 + turnCost;
                RouteState nextState = new RouteState(nextX, nextZ, directionIndex);
                if (nextCost >= bestCost.getOrDefault(nextState, Integer.MAX_VALUE)) {
                    continue;
                }
                bestCost.put(nextState, nextCost);
                parent.put(nextState, current.state);
                int estimate = nextCost + manhattan(nextPoint, target) * 10;
                open.add(new RouteCandidate(nextState, nextCost, estimate, sequence++));
            }
        }
        if (reached == null) {
            return null;
        }

        ArrayDeque<DungeonLayout.Point> reversed = new ArrayDeque<>();
        RouteState current = reached;
        while (current != null) {
            reversed.addFirst(new DungeonLayout.Point(current.x, current.z));
            current = parent.get(current);
        }
        return List.copyOf(reversed);
    }

    private void addInflated(
            Set<DungeonLayout.Point> blocked,
            DungeonLayout.Rect bounds,
            int clearance
    ) {
        for (int x = bounds.minX() - clearance; x <= bounds.maxX() + clearance; x++) {
            for (int z = bounds.minZ() - clearance; z <= bounds.maxZ() + clearance; z++) {
                blocked.add(new DungeonLayout.Point(x, z));
            }
        }
    }

    private void addInflated(
            Set<DungeonLayout.Point> blocked,
            DungeonLayout.Point center,
            int clearance
    ) {
        for (int x = center.x() - clearance; x <= center.x() + clearance; x++) {
            for (int z = center.z() - clearance; z <= center.z() + clearance; z++) {
                blocked.add(new DungeonLayout.Point(x, z));
            }
        }
    }

    private int manhattan(DungeonLayout.Point first, DungeonLayout.Point second) {
        return Math.abs(first.x() - second.x()) + Math.abs(first.z() - second.z());
    }

    private int chooseInclusive(SplittableRandom random, DungeonGeneration.IntRange range) {
        return range.min() + random.nextInt(range.max() - range.min() + 1);
    }

    private Map<Integer, DungeonLayout.RoomRole> assignRoles(
            List<PlacedRoom> placedRooms,
            int startRoomId,
            int bossRoomId,
            Traversal traversal,
            DungeonGeneration.SpecialRooms special,
            SplittableRandom random
    ) {
        Map<Integer, DungeonLayout.RoomRole> roles = new HashMap<>();
        roles.put(startRoomId, DungeonLayout.RoomRole.START);
        roles.put(bossRoomId, DungeonLayout.RoomRole.BOSS);
        if (special.total() <= 0) {
            return roles;
        }
        Map<Integer, Integer> childCounts = new HashMap<>();
        for (int parentId : traversal.parent.values()) {
            childCounts.merge(parentId, 1, Integer::sum);
        }
        List<PlacedRoom> leafCandidates = new ArrayList<>();
        List<PlacedRoom> internalCandidates = new ArrayList<>();
        for (PlacedRoom room : placedRooms) {
            if (room.id != startRoomId && room.id != bossRoomId) {
                if (childCounts.getOrDefault(room.id, 0) == 0) leafCandidates.add(room);
                else internalCandidates.add(room);
            }
        }
        int lockedCount = special.elite() + special.treasure();
        if (leafCandidates.size() < lockedCount) {
            // 鍵付き部屋をすべて葉ノードに配置できない木はリトライさせ、奥の部屋が塞がる詰まりを防ぐ。
            return null;
        }
        leafCandidates.sort(Comparator
                .comparingInt((PlacedRoom r) -> traversal.distance.getOrDefault(r.id, 0)).reversed()
                .thenComparingInt(PlacedRoom::id));

        int index = 0;
        for (int i = 0; i < special.elite(); i++) {
            roles.put(leafCandidates.get(index++).id, DungeonLayout.RoomRole.ELITE);
        }
        for (int i = 0; i < special.treasure(); i++) {
            roles.put(leafCandidates.get(index++).id, DungeonLayout.RoomRole.TREASURE);
        }
        if (special.rest() > 0) {
            List<PlacedRoom> restPool = new ArrayList<>(internalCandidates);
            restPool.addAll(leafCandidates.subList(index, leafCandidates.size()));
            int maxDist = restPool.stream().mapToInt(r -> traversal.distance.getOrDefault(r.id, 1)).max().orElse(2);
            int targetDist = Math.max(1, maxDist / 2);
            restPool.sort(Comparator
                    .comparingInt((PlacedRoom r) -> Math.abs(traversal.distance.getOrDefault(r.id, 1) - targetDist))
                    .thenComparingInt(r -> r.id));
            for (int i = 0; i < special.rest() && i < restPool.size(); i++) {
                roles.put(restPool.get(i).id, DungeonLayout.RoomRole.REST);
            }
        }
        return roles;
    }

    private static final class Node {
        private final DungeonLayout.Rect bounds;
        private Node left;
        private Node right;
        private boolean bossReserved;
        private int roomId = -1;

        private Node(DungeonLayout.Rect bounds) {
            this.bounds = bounds;
        }
    }

    private record PlacedRoom(
            int id,
            DungeonLayout.Rect bounds,
            DungeonRoomShape shape,
            DungeonRoomType type,
            boolean bossReserved
    ) {
    }

    private record Edge(int first, int second) {
    }

    private record Traversal(
            Map<Integer, Integer> parent,
            Map<Integer, Integer> distance
    ) {
    }

    private record RouteState(int x, int z, int direction) {
    }

    private record RouteCandidate(
            RouteState state,
            int cost,
            int estimatedTotal,
            long sequence
    ) {
    }
}
