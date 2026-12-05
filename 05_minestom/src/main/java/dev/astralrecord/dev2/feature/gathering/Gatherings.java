package dev.astralrecord.dev2.feature.gathering;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.gathering.GatheringDefinitions.ObjectType;
import dev.astralrecord.dev2.feature.gathering.GatheringDefinitions.Spawner;
import dev.astralrecord.dev2.feature.gathering.GatheringPlacements.Site;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/** 採集の定義・管理配置と、現在のワールドに表示する採集物を管理する。 */
public final class Gatherings implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(Gatherings.class.getName());
    private static final int MAX_PLAYER_SCALE = 6;
    private static final int SITES_PER_TICK = 16;
    private static final int COLUMNS_PER_CHECK = 6;
    private static final int BLOCKS_PER_COLUMN = 24;
    static final Tag<String> SPAWNER_ITEM = Tag.String("astralrecord.gathering_spawner_id");

    public record Source(Map<String, JsonObject> gatherings, Map<String, JsonObject> spawners) {}
    public record DisplaySite(Instance instance, Pos center, Material material, Component label) {}
    record Counts(int objects, int spawners) {}
    private record Node(Instance instance, Site source, Entity block, Entity name) {
        void remove() {
            block.remove();
            name.remove();
        }
    }

    private final GatheringPlacements files;
    private final Supplier<Source> source;
    private final Function<Instance, String> worldId;
    private final Function<String, Instance> findWorld;
    private final Predicate<Player> admin;
    private final Predicate<Player> adminMode;
    private final Predicate<Player> spawnerViewer;
    private final Function<Player, String> language;
    private final MessageCatalog messages;
    private final Map<Site, Node> nodes = new HashMap<>();
    private final Map<Site, Long> nextCheck = new HashMap<>();
    private Map<String, ObjectType> objects;
    private Map<String, Spawner> spawners;
    private Map<Site, String> placements;
    private List<Site> orderedSites = List.of();
    private int nextSite;
    private long ticks;
    private Task tickTask;
    private Command command;
    private GatheringInputs inputs;
    private volatile boolean closed;

    public Gatherings(Path dataRoot, Supplier<Source> definitions, Function<Instance, String> worldId,
                      Function<String, Instance> findWorld, Predicate<Player> admin, Predicate<Player> adminMode,
                      Predicate<Player> spawnerViewer, Function<Player, String> language,
                      MessageCatalog messages) throws IOException {
        this.files = new GatheringPlacements(dataRoot);
        this.source = definitions;
        this.worldId = worldId;
        this.findWorld = findWorld;
        this.admin = admin;
        this.adminMode = adminMode;
        this.spawnerViewer = spawnerViewer;
        this.language = language;
        this.messages = messages;
        reload(false);
    }

    /** 通常攻撃より先に採集の操作を受け取り、管理コマンドと配置編集の権限を確認する。 */
    public synchronized void register(BiConsumer<Player, Runnable> authorize) {
        if (closed || command != null) throw new IllegalStateException("採集管理の登録状態が不正です");
        command = new GatheringCommands(this, authorize).command();
        MinecraftServer.getCommandManager().register(command);
        inputs = new GatheringInputs(this, authorize);
        inputs.register(MinecraftServer.getGlobalEventHandler());
        tickTask = MinecraftServer.getSchedulerManager().scheduleTask(this::tick,
                TaskSchedule.nextTick(), TaskSchedule.nextTick());
    }

    synchronized Counts reload(boolean spawnersOnly) throws IOException {
        Source definitions = source.get();
        Map<String, ObjectType> nextObjects = spawnersOnly ? objects : GatheringDefinitions.objects(definitions.gatherings());
        Map<String, Spawner> nextSpawners = GatheringDefinitions.spawners(definitions.spawners());
        Map<Site, String> nextPlacements = readPlacements();
        clearNodes();
        objects = nextObjects;
        spawners = nextSpawners;
        installPlacements(nextPlacements);
        nextCheck.clear();
        return new Counts(objects.size(), spawners.size());
    }

    public synchronized List<DisplaySite> displaySites() {
        List<DisplaySite> result = new ArrayList<>();
        for (var placement : placements.entrySet()) {
            Instance instance = findWorld.apply(placement.getKey().world());
            if (instance == null) continue;
            Spawner type = spawners.get(placement.getValue());
            Material material = type == null ? Material.RESPAWN_ANCHOR : type.material();
            var label = messages.component("ja", "P_5729", nameOf(type));
            result.add(new DisplaySite(instance, placement.getKey().center(), material, label));
        }
        return List.copyOf(result);
    }

    synchronized List<String> objectIds() {
        return List.copyOf(objects.keySet());
    }

    synchronized List<String> spawnerIds() {
        return List.copyOf(spawners.keySet());
    }

    synchronized int nodeCount() {
        return nodes.size();
    }

    synchronized int placementCount() {
        return placements.size();
    }

    synchronized UUID spawn(Player player, String id) {
        Instance instance = player.getInstance();
        Site place = site(instance, player.getPosition());
        return place == null ? null : spawn(instance, place, objects.get(id), null);
    }

    synchronized ItemStack spawnerItem(String id) {
        Spawner spawner = spawners.get(id);
        if (spawner == null) return null;
        List<Component> lore = new ArrayList<>();
        lore.add(messages.component("ja", "gathering_tool_material", Component.text(spawner.material().key().value())));
        lore.add(messages.component("ja", "gathering_tool_conditions",
                Component.text(spawner.radius()), Component.text(spawner.interval())));
        lore.add(messages.component("ja", "gathering_tool_times",
                Component.text(String.join("、", spawner.times().stream().map(GatheringDefinitions.Window::description).toList()))));
        lore.add(messages.component("ja", "gathering_tool_ground",
                spawner.bases().isEmpty() ? messages.component("ja", "gathering_unspecified")
                        : Component.text(String.join("、", spawner.bases().stream().map(b -> b.key().value()).toList()))));
        lore.add(messages.component("ja", "gathering_tool_limits", Component.text(spawner.maxAlive()),
                Component.text(spawner.maxNearby()), Component.text(spawner.perPlayer())));
        for (var entry : spawner.targets()) {
            lore.add(messages.component("ja", "gathering_tool_target", objectName(entry.id()),
                    Component.text(entry.weight())));
        }
        return ItemStack.of(spawner.material()).withCustomName(messages.component("ja", "P_5729", nameOf(spawner)))
                .withLore(lore).withTag(SPAWNER_ITEM, id);
    }

    synchronized Component spawnerName(String id) {
        return nameOf(spawners.get(id));
    }

    private Component nameOf(Spawner spawner) {
        if (spawner == null || spawner.targets().isEmpty()) return messages.component("ja", "gathering_no_targets");
        return Component.join(JoinConfiguration.separator(Component.text("、")),
                spawner.targets().stream().map(entry -> objectName(entry.id())).distinct().toList());
    }

    private Component objectName(String id) {
        ObjectType type = objects.get(id);
        return type == null ? messages.component("ja", "gathering_undefined_target") : type.name();
    }

    boolean canAdmin(Player player) {
        return !closed && admin.test(player);
    }

    boolean inAdminMode(Player player) {
        return !closed && adminMode.test(player);
    }

    boolean canManageTools(Player player) {
        return canAdmin(player) && inAdminMode(player);
    }

    boolean canRemoveBySight(Player player) {
        return canManageTools(player) && spawnerViewer.test(player);
    }

    void tell(Player player, String key, Component... values) {
        messages.sendSystem(player, language.apply(player), key, values);
    }

    Site site(Instance instance, Point point) {
        if (instance == null) return null;
        String world = worldId.apply(instance);
        return world == null ? null : Site.at(world, point);
    }

    synchronized Site placementAt(Site position) {
        if (!placements.containsKey(position)) return null;
        return orderedSites.stream().filter(position::equals).findFirst().orElse(null);
    }

    synchronized List<Site> sites(Instance instance) {
        String world = worldId.apply(instance);
        return world == null ? List.of() : orderedSites.stream().filter(site -> world.equals(site.world())).toList();
    }

    synchronized boolean place(String id, Site site) throws IOException {
        if (closed || site == null || !spawners.containsKey(id) || placements.containsKey(site)) return false;
        Map<Site, String> updated = new LinkedHashMap<>(placements);
        updated.put(site, id);
        files.write(updated);
        installPlacements(updated);
        return true;
    }

    synchronized boolean remove(Site site) throws IOException {
        if (closed || orderedSites.stream().noneMatch(current -> current == site)) return false;
        Map<Site, String> updated = new LinkedHashMap<>(placements);
        updated.remove(site);
        files.write(updated);
        installPlacements(updated);
        nextCheck.remove(site);
        nodes.entrySet().removeIf(entry -> {
            if (!site.equals(entry.getValue().source())) return false;
            entry.getValue().remove();
            return true;
        });
        return true;
    }

    private Map<Site, String> readPlacements() throws IOException {
        Map<Site, String> normalized = new LinkedHashMap<>();
        for (var entry : files.read().entrySet()) {
            Site site = entry.getKey();
            Instance instance = findWorld.apply(site.world());
            String name = instance == null ? null : worldId.apply(instance);
            Site location = name == null ? site : new Site(name, site.x(), site.y(), site.z());
            if (normalized.putIfAbsent(location, entry.getValue()) != null)
                throw new IOException("採集スポナーの配置座標が重複しています " + location);
        }
        return normalized;
    }

    private void installPlacements(Map<Site, String> locations) {
        placements = locations;
        orderedSites = List.copyOf(locations.keySet());
        nextSite = 0;
    }

    synchronized void tick() {
        if (closed) return;
        ticks++;
        int remaining = Math.min(SITES_PER_TICK, orderedSites.size());
        while (remaining-- > 0) {
            Site site = orderedSites.get(nextSite++);
            if (nextSite == orderedSites.size()) nextSite = 0;
            Spawner spawner = spawners.get(placements.get(site));
            if (spawner == null || spawner.targets().isEmpty() || ticks < nextCheck.getOrDefault(site, 0L)) continue;
            nextCheck.put(site, saturatedAdd(ticks, spawner.interval()));
            if (spawnAtSite(site, spawner)) return;
        }
    }

    private boolean spawnAtSite(Site site, Spawner spawner) {
        Instance instance = findWorld.apply(site.world());
        if (instance == null || !spawner.activeAt(instance.getTime())) return false;
        Pos origin = site.center();
        double radiusSquared = spawner.radius() * spawner.radius();
        long players = instance.getPlayers().stream()
                .filter(player -> player.getGameMode() != GameMode.SPECTATOR)
                .filter(player -> player.getPosition().distanceSquared(origin) <= radiusSquared)
                .limit(MAX_PLAYER_SCALE).count();
        if (players == 0) return false;
        long desired = Math.min(spawner.maxAlive(), players * spawner.perPlayer());
        int alive = 0;
        int nearby = 0;
        for (var entry : nodes.entrySet()) {
            if (entry.getValue().instance() != instance) continue;
            if (site.equals(entry.getValue().source())) alive++;
            if (entry.getKey().center().distanceSquared(origin) <= radiusSquared) nearby++;
        }
        if (alive >= desired || nearby >= spawner.maxNearby()) return false;
        ObjectType type = objects.get(spawner.nextTarget());
        if (type == null) return false;
        Site candidate = findGround(instance, site, spawner, radiusSquared);
        return candidate != null && spawn(instance, candidate, type, site) != null;
    }

    /** 1 回の判定で探す列数・高さを制限し、読込済みのチャンクにだけ配置する。 */
    private Site findGround(Instance instance, Site origin, Spawner spawner, double radiusSquared) {
        var random = ThreadLocalRandom.current();
        var dimension = instance.getCachedDimensionType();
        for (int attempt = 0; attempt < COLUMNS_PER_CHECK; attempt++) {
            int x = origin.x() + (int) Math.round(random.nextDouble(-spawner.radius(), spawner.radius()));
            int z = origin.z() + (int) Math.round(random.nextDouble(-spawner.radius(), spawner.radius()));
            double dx = (double) x - origin.x();
            double dz = (double) z - origin.z();
            double horizontalSquared = dx * dx + dz * dz;
            if (horizontalSquared > radiusSquared) continue;
            int vertical = (int) Math.floor(Math.sqrt(radiusSquared - horizontalSquared));
            var chunk = instance.getChunkAt(x, z);
            if (chunk == null) continue;
            int bottom = (int) Math.max(dimension.minY() + 1, (long) origin.y() - vertical);
            int top = (int) Math.min(dimension.maxY() - 1, (long) origin.y() + vertical);
            if (top - bottom >= BLOCKS_PER_COLUMN) {
                top = random.nextInt(bottom + BLOCKS_PER_COLUMN - 1, top + 1);
                bottom = top - BLOCKS_PER_COLUMN + 1;
            }
            chunk.lockReadLock();
            try {
                if (!chunk.isLoaded()) continue;
                for (int y = top; y >= bottom; y--) {
                    Block floor = chunk.getBlock(x, y - 1, z);
                    if (!floor.solid() || (!spawner.bases().isEmpty()
                            && spawner.bases().stream().noneMatch(base -> base.key().equals(floor.key())))) continue;
                    Block space = chunk.getBlock(x, y, z);
                    if (space.solid() || space.liquid()) continue;
                    var site = new Site(origin.world(), x, y, z);
                    if (!nodes.containsKey(site) && !placements.containsKey(site)) return site;
                    break;
                }
            } finally {
                chunk.unlockReadLock();
            }
        }
        return null;
    }

    private UUID spawn(Instance instance, Site site, ObjectType type, Site origin) {
        if (closed || type == null || nodes.containsKey(site) || !instance.isChunkLoaded(site.center())) return null;
        var dimension = instance.getCachedDimensionType();
        if (site.y() < dimension.minY() || site.y() >= dimension.maxY()) return null;
        var block = new Entity(EntityType.BLOCK_DISPLAY);
        var text = new Entity(EntityType.TEXT_DISPLAY);
        block.setNoGravity(true);
        block.setHasPhysics(false);
        text.setNoGravity(true);
        text.setHasPhysics(false);
        var scale = type.scale();
        block.editEntityMeta(BlockDisplayMeta.class, meta -> {
            meta.setBlockState(type.block());
            meta.setScale(scale);
            meta.setTranslation(new Vec(-scale.x() / 2, 0, -scale.z() / 2));
        });
        text.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(type.name().colorIfAbsent(NamedTextColor.WHITE));
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setShadow(true);
            meta.setScale(new Vec(0.65, 0.65, 0.65));
        });
        Node node = new Node(instance, origin, block, text);
        nodes.put(site, node);
        try {
            var blockReady = block.setInstance(instance, site.center());
            var nameReady = text.setInstance(instance, site.center().add(0, scale.y() + 0.25, 0));
            CompletableFuture.allOf(blockReady, nameReady).whenComplete((ignored, failure) -> {
                synchronized (this) {
                    if (failure != null || nodes.get(site) != node) {
                        nodes.remove(site, node);
                        node.remove();
                    }
                    if (failure != null) LOG.log(System.Logger.Level.WARNING, "採集物を配置できませんでした " + site, failure);
                }
            });
        } catch (RuntimeException failure) {
            nodes.remove(site, node);
            node.remove();
            LOG.log(System.Logger.Level.WARNING, "採集物を配置できませんでした " + site, failure);
            return null;
        }
        return nodes.get(site) == node ? block.getUuid() : null;
    }

    private static long saturatedAdd(long now, long interval) {
        return now + Math.min(Long.MAX_VALUE - now, interval);
    }

    private void clearNodes() {
        List<Node> removed = List.copyOf(nodes.values());
        nodes.clear();
        removed.forEach(Node::remove);
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        if (tickTask != null) tickTask.cancel();
        if (inputs != null) inputs.close();
        if (command != null) MinecraftServer.getCommandManager().unregister(command);
        clearNodes();
    }
}
