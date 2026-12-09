package dev.astralrecord.server.feature.world.builder;

import fr.maw.async.AsyncEditSession;
import fr.maw.operation.ReplaceOperation;
import fr.maw.operation.SetOperation;
import fr.maw.selection.CuboidSelection;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.Material;

/** 建築操作の対象を確定し、同じ地形であることを確認してからチャンク単位で反映する。 */
public final class BuilderEdits {
    private static final System.Logger LOG = System.getLogger(BuilderEdits.class.getName());
    private static final int MAX_CHUNKS = 256;
    private static final int WORLD_LIMIT = 29_999_984;
    private static final List<String> CARDINAL = List.of("north", "east", "south", "west");

    public enum Operation {
        SET(Material.BRICKS), REPLACE(Material.COPPER_BLOCK), WALLS(Material.STONE_BRICKS), FACES(Material.GLASS),
        DELETE(Material.BARRIER), COPY(Material.PAPER), PASTE(Material.SLIME_BLOCK), ROTATE_RIGHT(Material.COMPASS),
        ROTATE_LEFT(Material.COMPASS), FLIP_EAST(Material.IRON_TRAPDOOR), FLIP_UP(Material.OAK_TRAPDOOR),
        UNDO(Material.CLOCK), REDO(Material.RECOVERY_COMPASS), STACK(Material.BOOKSHELF), MOVE(Material.PISTON),
        SPHERE(Material.SNOW_BLOCK), HOLLOW_SPHERE(Material.WHITE_STAINED_GLASS),
        CYLINDER(Material.QUARTZ_PILLAR), HOLLOW_CYLINDER(Material.CHISELED_QUARTZ_BLOCK), SMOOTH(Material.GRASS_BLOCK);

        public final Material icon;

        Operation(Material icon) { this.icon = icon; }

        public String key() { return "builder_" + name().toLowerCase(Locale.ROOT); }

        public boolean usesSelection() {
            return switch (this) {
                case SET, REPLACE, WALLS, FACES, DELETE, COPY, STACK, MOVE, SMOOTH -> true;
                default -> false;
            };
        }

        public boolean usesClipboard() {
            return switch (this) {
                case PASTE, ROTATE_RIGHT, ROTATE_LEFT, FLIP_EAST, FLIP_UP -> true;
                default -> false;
            };
        }

        public boolean usesOrigin() {
            return switch (this) {
                case COPY, PASTE, SPHERE, HOLLOW_SPHERE, CYLINDER, HOLLOW_CYLINDER -> true;
                default -> false;
            };
        }
    }

    public enum Direction {
        NORTH(0, 0, -1), EAST(1, 0, 0), SOUTH(0, 0, 1), WEST(-1, 0, 0), UP(0, 1, 0), DOWN(0, -1, 0);
        final Cell step;

        Direction(int x, int y, int z) { step = new Cell(x, y, z); }

        public String key() { return "builder_" + name().toLowerCase(Locale.ROOT); }
    }

    public record Cell(int x, int y, int z) {
        public static Cell at(Point p) { return new Cell(p.blockX(), p.blockY(), p.blockZ()); }

        Vec vector() { return new Vec(x, y, z); }

        public Cell add(Cell p) { return new Cell(x + p.x, y + p.y, z + p.z); }

        Cell subtract(Cell p) { return new Cell(x - p.x, y - p.y, z - p.z); }

        Cell multiply(int n) { return new Cell(x * n, y * n, z * n); }

        @Override public String toString() { return x + ", " + y + ", " + z; }
    }

    public record Region(Cell min, Cell max) {
        public static Region between(Cell a, Cell b) {
            return new Region(new Cell(Math.min(a.x, b.x), Math.min(a.y, b.y), Math.min(a.z, b.z)),
                    new Cell(Math.max(a.x, b.x), Math.max(a.y, b.y), Math.max(a.z, b.z)));
        }

        long width() { return (long) max.x - min.x + 1; }
        long height() { return (long) max.y - min.y + 1; }
        long depth() { return (long) max.z - min.z + 1; }

        public long volume() {
            try {
                return Math.multiplyExact(Math.multiplyExact(width(), height()), depth());
            } catch (ArithmeticException overflow) {
                return Long.MAX_VALUE;
            }
        }

        boolean wall(Cell p) { return p.x == min.x || p.x == max.x || p.z == min.z || p.z == max.z; }

        boolean face(Cell p) { return wall(p) || p.y == min.y || p.y == max.y; }

        public Region moved(Direction direction, int distance) {
            Cell offset = direction.step.multiply(distance);
            return new Region(min.add(offset), max.add(offset));
        }

        public Region resize(Direction direction, int amount) {
            Cell low = min, high = max;
            if (direction.step.x < 0 || direction.step.y < 0 || direction.step.z < 0) {
                low = low.add(direction.step.multiply(amount));
            } else {
                high = high.add(direction.step.multiply(amount));
            }
            return low.x > high.x || low.y > high.y || low.z > high.z ? this : new Region(low, high);
        }

        void forEach(java.util.function.Consumer<Cell> visit) {
            for (int y = min.y; y <= max.y; y++) {
                for (int z = min.z; z <= max.z; z++) {
                    for (int x = min.x; x <= max.x; x++) visit.accept(new Cell(x, y, z));
                }
            }
        }
    }

    public record Placed(Cell offset, Block block) {}

    public record Clipboard(List<Placed> cells) {
        public Clipboard { cells = List.copyOf(cells); }
    }

    public record Options(Block material, Block replaceFrom, int radius, int height, int amount,
                          Direction direction, boolean ignoreAir) {}

    public record Change(Cell cell, Block before, Block after) {
        Change reverse() { return new Change(cell, after, before); }
    }

    public record Edit(InstanceContainer world, List<Change> changes) {
        public Edit { changes = List.copyOf(changes); }
    }

    public record Request(InstanceContainer world, Operation operation, Region selection, Cell origin,
                          Clipboard clipboard, Options options, Edit previous) {
        public long estimate() {
            long side = 2L * options.radius + 1;
            return switch (operation) {
                case UNDO, REDO -> previous.changes.size();
                case SPHERE, HOLLOW_SPHERE -> side * side * side;
                case CYLINDER, HOLLOW_CYLINDER -> side * side * options.height;
                case STACK -> multiplied(selection.volume(), options.amount + 1L);
                case MOVE -> multiplied(selection.volume(), 2L);
                default -> operation.usesSelection() ? selection.volume() : clipboard.cells.size();
            };
        }
    }

    public record Result(Clipboard clipboard, Edit edit, int blocks, boolean saved) {}

    private BuilderEdits() {}

    public static Result execute(Request request, int limit, BooleanSupplier canWrite) {
        if (request.estimate() > limit) throw new IllegalArgumentException("builder_limit");
        var board = new Board(request.world, canWrite);
        if (request.selection != null && request.operation.usesSelection()) {
            board.checkBounds(request.selection.min);
            board.checkBounds(request.selection.max);
        }
        return switch (request.operation) {
            case COPY -> copy(board, request.selection, request.origin);
            case ROTATE_RIGHT, ROTATE_LEFT, FLIP_EAST, FLIP_UP -> transform(request.clipboard, request.operation);
            case UNDO, REDO -> history(board, request);
            case SET, REPLACE -> calculateWithMaw(board, request, limit);
            default -> change(board, request);
        };
    }

    private static Result calculateWithMaw(Board board, Request request, int limit) {
        var region = request.selection;
        var selection = new CuboidSelection(region.min.vector(), region.max.vector());
        // Read the same snapshot as the other builder operations. Dev2 owns writes, history and persistence.
        Block.Getter blocks = (x, y, z, condition) -> board.read(new Cell(x, y, z));
        var plan = new AsyncEditSession(blocks, limit);
        var material = request.options.material;
        if (request.operation == Operation.REPLACE) {
            int sourceId = request.options.replaceFrom.id();
            ReplaceOperation.execute(plan, selection, (x, y, z, current) -> current.id() == sourceId,
                    (x, y, z, current) -> material);
        } else {
            SetOperation.execute(plan, selection, (x, y, z, current) -> material);
        }
        var changes = plan.createChangeSet().getChanges().stream()
                .map(change -> new Change(new Cell(change.x(), change.y(), change.z()),
                        change.previousBlock(), change.newBlock()))
                .toList();
        return new Result(null, new Edit(request.world, changes), changes.size(), board.apply(changes));
    }

    private static Result copy(Board board, Region selection, Cell origin) {
        var cells = new ArrayList<Placed>((int) selection.volume());
        selection.forEach(p -> cells.add(new Placed(p.subtract(origin), Block.fromStateId(board.read(p).stateId()))));
        return new Result(new Clipboard(cells), null, cells.size(), true);
    }

    private static Result transform(Clipboard clipboard, Operation operation) {
        var cells = new ArrayList<Placed>(clipboard.cells.size());
        for (Placed placed : clipboard.cells) {
            Cell p = placed.offset;
            Cell transformed = switch (operation) {
                case ROTATE_RIGHT -> new Cell(-p.z, p.y, p.x);
                case ROTATE_LEFT -> new Cell(p.z, p.y, -p.x);
                case FLIP_EAST -> new Cell(-p.x, p.y, p.z);
                case FLIP_UP -> new Cell(p.x, -p.y, p.z);
                default -> throw new IllegalArgumentException("builder_failed");
            };
            cells.add(new Placed(transformed, transformBlock(placed.block, operation)));
        }
        return new Result(new Clipboard(cells), null, cells.size(), true);
    }

    private static Block transformBlock(Block block, Operation operation) {
        var properties = new HashMap<>(block.properties());
        for (String direction : CARDINAL) properties.remove(direction);
        for (var property : block.properties().entrySet()) {
            String name = property.getKey();
            String value = property.getValue();
            if (CARDINAL.contains(name)) name = transformDirection(name, operation);
            if (CARDINAL.contains(value) || value.equals("up") || value.equals("down")) {
                value = transformDirection(value, operation);
            } else if (name.equals("axis") && !value.equals("y")
                    && (operation == Operation.ROTATE_RIGHT || operation == Operation.ROTATE_LEFT)) {
                value = value.equals("x") ? "z" : "x";
            } else if ((name.equals("half") || name.equals("type")) && operation == Operation.FLIP_UP) {
                value = switch (value) {
                    case "top" -> "bottom";
                    case "bottom" -> "top";
                    case "upper" -> "lower";
                    case "lower" -> "upper";
                    default -> value;
                };
            } else if (name.equals("rotation")) {
                int old = Integer.parseInt(value);
                value = Integer.toString(Math.floorMod(switch (operation) {
                    case ROTATE_RIGHT -> old + 4;
                    case ROTATE_LEFT -> old - 4;
                    case FLIP_EAST -> -old;
                    default -> old;
                }, 16));
            } else if (operation == Operation.FLIP_EAST && (name.equals("shape") || name.equals("hinge"))) {
                if (value.endsWith("left")) value = value.substring(0, value.length() - 4) + "right";
                else if (value.endsWith("right")) value = value.substring(0, value.length() - 5) + "left";
            }
            properties.put(name, value);
        }
        try {
            var transformed = block.withProperties(properties);
            return transformed == null ? block : transformed;
        } catch (IllegalArgumentException noState) {
            return block;
        }
    }

    private static String transformDirection(String direction, Operation operation) {
        int index = CARDINAL.indexOf(direction);
        return switch (operation) {
            case ROTATE_RIGHT -> index < 0 ? direction : CARDINAL.get((index + 1) % 4);
            case ROTATE_LEFT -> index < 0 ? direction : CARDINAL.get((index + 3) % 4);
            case FLIP_EAST -> index % 2 == 1 ? CARDINAL.get((index + 2) % 4) : direction;
            case FLIP_UP -> direction.equals("up") ? "down" : direction.equals("down") ? "up" : direction;
            default -> direction;
        };
    }

    private static Result history(Board board, Request request) {
        if (request.previous.world != request.world) throw new IllegalArgumentException("builder_stale");
        var changes = request.operation == Operation.UNDO
                ? request.previous.changes.stream().map(Change::reverse).toList() : request.previous.changes;
        return new Result(null, request.previous, changes.size(), board.apply(changes));
    }

    private static Result change(Board board, Request request) {
        var choices = new LinkedHashMap<Cell, Block>();
        var selection = request.selection;
        var options = request.options;
        switch (request.operation) {
            case WALLS -> selection.forEach(p -> {
                if (selection.wall(p)) choices.put(p, options.material);
            });
            case FACES -> selection.forEach(p -> {
                if (selection.face(p)) choices.put(p, options.material);
            });
            case DELETE -> selection.forEach(p -> choices.put(p, Block.AIR));
            case PASTE -> request.clipboard.cells.forEach(placed -> {
                if (!options.ignoreAir || !placed.block.air()) {
                    choices.put(request.origin.add(placed.offset), placed.block);
                }
            });
            case STACK, MOVE -> repeat(board, request, choices);
            case SPHERE, HOLLOW_SPHERE, CYLINDER, HOLLOW_CYLINDER -> shape(request, choices);
            case SMOOTH -> smooth(board, selection, choices);
            default -> throw new IllegalArgumentException("builder_failed");
        }
        List<Change> changes = new ArrayList<>(choices.size());
        choices.forEach((cell, block) -> {
            Block old = board.read(cell);
            if (!old.equals(block)) changes.add(new Change(cell, old, block));
        });
        var edit = new Edit(request.world, changes);
        return new Result(null, edit, changes.size(), board.apply(changes));
    }

    private static void repeat(Board board, Request request, Map<Cell, Block> choices) {
        Region selection = request.selection;
        Options options = request.options;
        boolean move = request.operation == Operation.MOVE;
        Cell step = options.direction.step;
        int stride = move ? options.amount : (int) (Math.abs(step.x) * selection.width()
                + Math.abs(step.y) * selection.height() + Math.abs(step.z) * selection.depth());
        var copied = new ArrayList<Placed>();
        selection.forEach(p -> {
            Block block = board.read(p);
            if (options.ignoreAir && block.air()) return;
            copied.add(new Placed(p, move ? block : Block.fromStateId(block.stateId())));
            if (move) choices.put(p, Block.AIR);
        });
        int repetitions = move ? 1 : options.amount;
        for (int times = 1; times <= repetitions; times++) {
            Cell offset = step.multiply(stride * times);
            copied.forEach(p -> choices.put(p.offset.add(offset), p.block));
        }
    }

    private static void shape(Request request, Map<Cell, Block> choices) {
        var operation = request.operation;
        var options = request.options;
        boolean spherical = operation == Operation.SPHERE || operation == Operation.HOLLOW_SPHERE;
        boolean hollow = operation == Operation.HOLLOW_SPHERE || operation == Operation.HOLLOW_CYLINDER;
        int radius = options.radius;
        double outer = Math.pow(radius + 0.5, 2);
        double inner = Math.pow(radius - 0.5, 2);
        for (int y = spherical ? -radius : 0; y <= (spherical ? radius : options.height - 1); y++) {
            for (int z = -radius; z <= radius; z++) {
                for (int x = -radius; x <= radius; x++) {
                    int distance = x * x + z * z + (spherical ? y * y : 0);
                    if (distance <= outer && (!hollow || distance >= inner)) {
                        choices.put(request.origin.add(new Cell(x, y, z)), options.material);
                    }
                }
            }
        }
    }

    private static void smooth(Board board, Region region, Map<Cell, Block> choices) {
        var heights = new HashMap<Cell, Integer>();
        for (int z = region.min.z; z <= region.max.z; z++) {
            for (int x = region.min.x; x <= region.max.x; x++) {
                for (int y = region.max.y; y >= region.min.y; y--) {
                    if (board.read(new Cell(x, y, z)).solid()) {
                        heights.put(new Cell(x, 0, z), y);
                        break;
                    }
                }
            }
        }
        heights.forEach((column, top) -> {
            int sum = 0, count = 0;
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    Integer height = heights.get(column.add(new Cell(dx, 0, dz)));
                    if (height != null) {
                        sum += height;
                        count++;
                    }
                }
            }
            int target = Math.round((float) sum / count);
            Block surface = Block.fromStateId(board.read(new Cell(column.x, top, column.z)).stateId());
            for (int y = Math.min(top, target) + 1; y <= Math.max(top, target); y++) {
                choices.put(new Cell(column.x, y, column.z), target < top ? Block.AIR : surface);
            }
        });
    }

    private static long multiplied(long left, long right) {
        return left > Long.MAX_VALUE / right ? Long.MAX_VALUE : left * right;
    }

    private static final class Board {
        private final InstanceContainer world;
        private final BooleanSupplier canWrite;
        private final Map<Long, Chunk> chunks = new HashMap<>();
        private final Map<Cell, Block> seen = new HashMap<>();

        Board(InstanceContainer world, BooleanSupplier canWrite) {
            this.world = world;
            this.canWrite = canWrite;
        }

        void checkBounds(Cell p) {
            var dimension = world.getCachedDimensionType();
            if (Math.abs((long) p.x) > WORLD_LIMIT || Math.abs((long) p.z) > WORLD_LIMIT
                    || !world.getWorldBorder().inBounds(new Vec(p.x, p.y, p.z))
                    || p.y < dimension.minY() || p.y >= dimension.minY() + dimension.height()) {
                throw new IllegalArgumentException("builder_bounds");
            }
        }

        Chunk chunk(Cell p) {
            checkBounds(p);
            int x = p.x >> 4, z = p.z >> 4;
            long key = ((long) x << 32) | Integer.toUnsignedLong(z);
            return chunks.computeIfAbsent(key, k -> {
                if (chunks.size() >= MAX_CHUNKS) throw new IllegalArgumentException("builder_chunks");
                Chunk value = world.getChunk(x, z);
                if (value == null || !value.isLoaded() || value.isReadOnly()) {
                    throw new IllegalArgumentException("builder_chunks");
                }
                return value;
            });
        }

        Block read(Cell cell) {
            return seen.computeIfAbsent(cell, p -> {
                Chunk chunk = chunk(p);
                chunk.lockReadLock();
                try {
                    requireLoaded(chunk);
                    return chunk.getBlock(p.x & 15, p.y, p.z & 15);
                } finally {
                    chunk.unlockReadLock();
                }
            });
        }

        boolean apply(List<Change> changes) {
            if (changes.isEmpty()) return true;
            var touched = new LinkedHashMap<Chunk, List<Change>>();
            changes.forEach(change -> touched.computeIfAbsent(chunk(change.cell), ignored -> new ArrayList<>()).add(change));
            // Match InstanceContainer's lock order if a block handler changes a neighboring block.
            synchronized (world) {
                writeChanges(changes);
                world.refreshLastBlockChangeTime();
            }
            touched.keySet().forEach(Chunk::sendChunk);
            try {
                persist(touched);
                return true;
            } catch (RuntimeException first) {
                try {
                    persist(touched);
                    return true;
                } catch (RuntimeException failure) {
                    LOG.log(System.Logger.Level.WARNING, "建築を地形ファイルに保存できませんでした。", failure);
                    return false;
                }
            }
        }

        private void writeChanges(List<Change> changes) {
            var ordered = chunks.values().stream()
                    .sorted(Comparator.comparingInt(Chunk::getChunkX).thenComparingInt(Chunk::getChunkZ)).toList();
            ordered.forEach(Chunk::lockWriteLock);
            int applied = 0;
            try {
                ordered.forEach(Board::requireLoaded);
                seen.forEach((cell, before) -> requireUnchanged(cell, before));
                for (Change change : changes) requireUnchanged(change.cell, change.before);
                if (!canWrite.getAsBoolean()) throw new IllegalArgumentException("builder_stale");
                for (Change change : changes) {
                    write(change.cell, change.after);
                    applied++;
                }
            } catch (RuntimeException failure) {
                for (int i = applied - 1; i >= 0; i--) {
                    Change change = changes.get(i);
                    try {
                        write(change.cell, change.before);
                    } catch (RuntimeException restore) {
                        failure.addSuppressed(restore);
                    }
                }
                throw failure;
            } finally {
                ordered.reversed().forEach(Chunk::unlockWriteLock);
            }
        }

        private void requireUnchanged(Cell p, Block expected) {
            if (!expected.equals(chunk(p).getBlock(p.x & 15, p.y, p.z & 15))) {
                throw new IllegalArgumentException("builder_stale");
            }
        }

        private void write(Cell p, Block block) {
            chunk(p).setBlock(p.x & 15, p.y, p.z & 15, block);
        }

        private static void requireLoaded(Chunk chunk) {
            if (!chunk.isLoaded() || chunk.isReadOnly()) throw new IllegalArgumentException("builder_chunks");
        }

        private void persist(Map<Chunk, List<Change>> touched) {
            var saves = new ArrayList<CompletableFuture<Void>>();
            for (Chunk chunk : touched.keySet()) saves.add(world.saveChunkToStorage(chunk));
            CompletableFuture.allOf(saves.toArray(CompletableFuture[]::new)).join();
            // AnvilLoader は書込例外を記録したあと正常に戻ることがあるため、地形ファイルの内容を照合する。
            for (var entry : touched.entrySet()) {
                Chunk chunk = entry.getKey();
                Chunk saved = world.getChunkLoader().loadChunk(world, chunk.getChunkX(), chunk.getChunkZ());
                if (saved == null) throw new IllegalStateException("保存したチャンクを読み戻せません");
                saved.lockReadLock();
                try {
                    for (Change change : entry.getValue()) {
                        Cell cell = change.cell;
                        Block observed = saved.getBlock(cell.x & 15, cell.y, cell.z & 15);
                        if (observed.stateId() != change.after.stateId()
                                || !observed.nbtOrEmpty().equals(change.after.nbtOrEmpty())) {
                            throw new IllegalStateException("保存したブロックが一致しません " + cell);
                        }
                    }
                } finally {
                    saved.unlockReadLock();
                }
            }
        }
    }
}
