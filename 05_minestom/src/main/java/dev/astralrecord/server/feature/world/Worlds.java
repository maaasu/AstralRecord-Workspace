package dev.astralrecord.server.feature.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.world.buildticket.BuildDecorationEntities;
import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.MobMeta;
import net.minestom.server.entity.metadata.avatar.MannequinMeta;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.instance.block.Block;
import net.minestom.server.world.DimensionType;

public final class Worlds {
    public static final String FIRST_WORLD = "starlit_nox";
    private static final List<String> CORE_WORLDS = List.of(FIRST_WORLD, "skill_tree", "skyhaven_isle");
    private static final List<String> PLAYER_TRAVEL_WORLDS =
            List.of(FIRST_WORLD, "skill_tree", "skyhaven_isle", "arneria_island", "eriva_supercontinent");
    private static final String PAPER_WORLDS_PREFIX = "plugins/AstralRecord/worlds/";
    private static final String OVERWORLD_REGIONS = "dimensions/minecraft/overworld/region";
    private static final PerfSection PERF_NPC_LOOK = Perf.section("world.npc_look");
    private static final int NPC_LOOK_INTERVAL = 10;
    private int npcLookPhase;
    private final Path worldsRoot;
    private final Set<String> unavailableStartupWorlds;
    private final Object entranceLoads = new Object();
    private final WorldTransfer worldTransfer = new WorldTransfer(
            task -> MinecraftServer.getSchedulerManager().scheduleNextTick(task), TimeUnit.SECONDS.toNanos(15));
    private volatile WorldLayout layout;
    private final List<Runnable> layoutListeners = new CopyOnWriteArrayList<>();
    private volatile BiPredicate<Player, String> travelGuard = (player, world) -> true;
    private volatile NpcLayout npcs = new NpcLayout(-1L, Map.of(), Map.of(), Map.of());

    /** 動的インスタンス（ステラシード等）に配置した通常NPCのハンドル。 */
    public record DynamicNpc(String id, UUID token) {}

    private record Area(InstanceContainer instance, Pos spawn, Path folder) {}

    /** チャンク管理等で参照する通常ワールドとスポーン座標の組。 */
    public record ManagedWorld(InstanceContainer instance, Pos spawn) {}

    public List<ManagedWorld> managedWorlds() {
        var areas = layout.areas().values();
        var result = new ArrayList<ManagedWorld>(areas.size());
        for (Area area : areas) {
            result.add(new ManagedWorld(area.instance(), area.spawn()));
        }
        return result;
    }

    private static final class MissingTerrainException extends IllegalStateException {
        MissingTerrainException(String message) { super(message); }
    }

    private record TemplateWorldMeta(String alias, String type, String displayName, boolean daylightCycle) {}

    private record WorldLayout(Map<String, Area> areas, Map<String, String> aliases,
                               Map<String, String> types, Map<String, String> paperNames,
                               Map<String, String> displayNames, Set<String> particleSpawns, Set<String> daylightWorlds,
                               List<SpawnWorldNavigation.Destination> destinations, Set<String> temporaryIds,
                               Map<String, TemplateWorldMeta> templateWorlds) {
        String resolve(String reference) {
            if (reference == null) return null;
            String normalized = normalize(reference).toLowerCase(Locale.ROOT);
            return areas.containsKey(normalized) ? normalized : aliases.get(normalized);
        }
    }

    private record Npc(JsonObject data, Entity entity, Entity hitbox, List<Entity> presentation) {
        boolean active() {
            if (!visible(entity) || (hitbox != null && !visible(hitbox))) return false;
            for (int i = 0; i < presentation.size(); i++) {
                if (!visible(presentation.get(i))) return false;
            }
            return true;
        }

        private static boolean visible(Entity entity) {
            return entity.isActive() && !entity.isRemoved();
        }

        void remove() {
            entity.remove();
            if (hitbox != null) hitbox.remove();
            presentation.forEach(Entity::remove);
        }
    }

    private record NpcLayout(long revision, Map<String, Npc> placements, Map<UUID, Npc> dynamicPlacements,
                             Map<Entity, JsonObject> interactions, List<Npc> lookTargets) {
        NpcLayout(long revision, Map<String, Npc> placements, Map<UUID, Npc> dynamicPlacements,
                  Map<Entity, JsonObject> interactions) {
            this(revision, placements, dynamicPlacements, interactions,
                    java.util.stream.Stream.concat(placements.values().stream(), dynamicPlacements.values().stream())
                            .filter(npc -> npc.entity() instanceof LivingEntity
                                    && NpcLook.stationary(npc.data().get("idle_behavior")))
                            .toList());
        }
    }

    public static List<String> availableWorlds(Path worldsRoot) {
        return PLAYER_TRAVEL_WORLDS.stream()
                .filter(id -> CORE_WORLDS.contains(id) || hasTerrain(worldsRoot.resolve(id))).toList();
    }

    public enum MissingWorldReason { MASTER, TERRAIN }
    public record MissingTravelWorld(String id, MissingWorldReason reason) {}
    public record StartupTerrain(List<String> worldIds, List<MissingTravelWorld> missingTravelWorlds) {
        public StartupTerrain {
            worldIds = List.copyOf(worldIds);
            missingTravelWorlds = List.copyOf(missingTravelWorlds);
        }
    }

    public static StartupTerrain inspectStartupTerrain(Path worldsRoot, JsonArray definitions) {
        var folders = worldFolders(worldsRoot,definitions);
        var defined = new java.util.HashSet<String>();
        for (var raw : definitions) {
            if (raw instanceof JsonObject row && row.get("id") instanceof com.google.gson.JsonPrimitive id && id.isString())
                defined.add(id.getAsString());
        }
        var missing = PLAYER_TRAVEL_WORLDS.stream()
                .filter(id -> !CORE_WORLDS.contains(id) && !folders.containsKey(id))
                .map(id -> new MissingTravelWorld(id,defined.contains(id) ? MissingWorldReason.TERRAIN : MissingWorldReason.MASTER))
                .toList();
        return new StartupTerrain(List.copyOf(folders.keySet()),missing);
    }

    public static List<String> availableWorlds(Path worldsRoot, JsonArray definitions) {
        return inspectStartupTerrain(worldsRoot,definitions).worldIds();
    }

    private static Map<String, Path> worldFolders(Path worldsRoot, JsonArray definitions) {
        var folders = new LinkedHashMap<String, Path>();
        CORE_WORLDS.forEach(id -> folders.put(id, worldsRoot.resolve(id)));
        for (JsonElement entry : definitions) {
            JsonObject definition = entry.getAsJsonObject();
            String id = definition.get("id").getAsString();
            if (!id.matches("[a-z0-9][a-z0-9_-]{0,63}")) continue;
            // 会場テンプレートは平置きの場合も各挑戦の専用コピーだけで使う。
            if (instanceBossTemplate(definition)) continue;
            Path categorized = categorizedFolder(worldsRoot, definition.get("baseWorldPath"));
            if (categorized != null && hasTerrain(categorized)) {
                folders.put(id, categorized);
            } else {
                Path flat = worldsRoot.resolve(id);
                if (hasTerrain(flat)) folders.put(id, flat);
            }
        }
        var idsByFolder = new HashMap<Path, String>();
        folders.forEach((id, folder) -> {
            String previous = idsByFolder.putIfAbsent(folder, id);
            if (previous != null) {
                throw new IllegalArgumentException("地形フォルダが重複しています: " + previous + ", " + id + " (" + folder + ")");
            }
        });
        return folders;
    }

    private static boolean instanceBossTemplate(JsonObject definition) {
        var enabled = definition.get("instanceEnabled");
        if (!(enabled instanceof com.google.gson.JsonPrimitive flag) || !flag.isBoolean() || !flag.getAsBoolean())
            return false;
        var type = definition.get("worldType");
        if (type instanceof com.google.gson.JsonPrimitive value && value.isString()
                && "BOSS_FIELD".equalsIgnoreCase(value.getAsString())) return true;
        var source = definition.get("baseWorldPath");
        return source instanceof com.google.gson.JsonPrimitive value && value.isString()
                && normalize(value.getAsString()).toLowerCase(Locale.ROOT).startsWith(
                        PAPER_WORLDS_PREFIX.toLowerCase(Locale.ROOT) + "boss_field/");
    }

    private static Path categorizedFolder(Path worldsRoot, JsonElement baseWorldPath) {
        if (baseWorldPath == null || baseWorldPath.isJsonNull()) return null;
        String path = normalize(baseWorldPath.getAsString());
        if (!path.regionMatches(true, 0, PAPER_WORLDS_PREFIX, 0, PAPER_WORLDS_PREFIX.length())) return null;
        String relative = path.substring(PAPER_WORLDS_PREFIX.length());
        if (!relative.matches("[a-zA-Z0-9_-]+(?:/[a-zA-Z0-9_-]+)+")) return null;
        if (relative.toLowerCase(Locale.ROOT).startsWith("boss_field/")) return null;
        return worldsRoot.resolve(relative);
    }

    /** 旧形式の起動データに含まれるワールド名から定義を復元します。 */
    public Worlds(Path worldsRoot, JsonObject bootstrap) throws IOException {
        this(worldsRoot, bootstrap, definitionsFromBootstrap(bootstrap.getAsJsonArray("worlds")));
    }

    /** 必須ワールドと、地形が配置済みの追加ワールドをマスターから読み込みます。 */
    public Worlds(Path worldsRoot, JsonObject bootstrap, JsonArray definitions) throws IOException {
        this.worldsRoot = worldsRoot;
        var folders = worldFolders(worldsRoot, definitions);
        Map<String, Pos> spawns = new LinkedHashMap<>();
        for (JsonElement entry : bootstrap.getAsJsonArray("worlds")) {
            JsonObject world = entry.getAsJsonObject();
            String id = world.get("id").getAsString();
            if (!folders.containsKey(id) || spawns.containsKey(id)) {
                throw new IllegalArgumentException("未対応または重複したワールド ID: " + id);
            }
            spawns.put(id, position(world));
        }
        if (!spawns.keySet().equals(folders.keySet())) {
            var missing = new LinkedHashSet<>(folders.keySet());
            missing.removeAll(spawns.keySet());
            throw new IllegalStateException("起動に必要なワールドの定義が不足しています: " + missing);
        }
        Map<String, Area> loaded = new HashMap<>();
        Set<String> unavailable = new LinkedHashSet<>();
        try {
            for (var entry : spawns.entrySet()) {
                String id = entry.getKey();
                try {
                    loaded.put(id, loadArea(folders.get(id), id, entry.getValue()));
                } catch (IOException | MissingTerrainException terrainFailure) {
                    if (CORE_WORLDS.contains(id)) throw terrainFailure;
                    unavailable.add(id);
                    System.getLogger(Worlds.class.getName()).log(System.Logger.Level.WARNING,
                            "追加ワールド " + id + " の地形を読み込めません。移動を無効にします。",
                            terrainFailure);
                }
            }
            unavailableStartupWorlds = Set.copyOf(unavailable);
            layout = worldLayout(loaded, definitions);
            JsonArray initialNpcs = prepareInitialNpcs(bootstrap.getAsJsonArray("npcs"));
            JsonObject snapshot = bootstrap.getAsJsonObject("placementSnapshot");
            if (snapshot == null) replaceNpcs(initialNpcs);
            else replaceNpcs(snapshot.get("revision").getAsLong(), initialNpcs);
        } catch (IOException | RuntimeException startupFailure) {
            for (var area : loaded.values()) {
                MinecraftServer.getInstanceManager().unregisterInstance(area.instance());
            }
            throw startupFailure;
        }
    }

    private static JsonArray definitionsFromBootstrap(JsonArray worlds) {
        var definitions = new JsonArray();
        for (JsonElement entry : worlds) {
            var world = entry.getAsJsonObject();
            String id = world.get("id").getAsString();
            var definition = new JsonObject();
            definition.addProperty("id", id);
            var legacyName = world.get("world_name");
            definition.addProperty("baseWorldPath", legacyName == null || legacyName.isJsonNull()
                    ? id : legacyName.getAsString());
            definition.addProperty("worldType", FIRST_WORLD.equals(id) ? "BASE"
                    : CORE_WORLDS.contains(id) ? "HUB" : "OVERWORLD");
            definitions.add(definition);
        }
        return definitions;
    }

    private WorldLayout worldLayout(Map<String, Area> loaded, JsonArray definitions) {
        return worldLayout(loaded, definitions, Set.of(), Map.of(), Set.of(), Map.of());
    }

    private WorldLayout worldLayout(
            Map<String, Area> loaded, JsonArray definitions,
            Set<String> temporaryIds, Map<String, String> temporaryDisplayNames, Set<String> temporaryDaylightWorlds,
            Map<String, TemplateWorldMeta> templateWorlds) {
        Map<String, String> loadedAliases = new HashMap<>();
        Map<String, String> loadedTypes = new HashMap<>();
        Map<String, String> loadedPaperNames = new HashMap<>();
        Map<String, String> loadedDisplayNames = new HashMap<>();
        Set<String> particleSpawns = new LinkedHashSet<>();
        Set<String> daylightWorlds = new LinkedHashSet<>();
        for (JsonElement entry : definitions) {
            JsonObject world = entry.getAsJsonObject();
            String id = world.get("id").getAsString();
            if (unavailableStartupWorlds.contains(id) && !loaded.containsKey(id)) continue;
            String paperName = normalize(world.get("baseWorldPath").getAsString());
            String path = paperName.toLowerCase(Locale.ROOT);
            String folder = path.substring(path.lastIndexOf('/') + 1);
            String mounted = loaded.containsKey(id) ? id : folder;
            if (!loaded.containsKey(mounted)) continue;
            loadedAliases.put(id, mounted);
            if (!path.isEmpty()) {
                loadedAliases.put(path, mounted);
                loadedAliases.putIfAbsent(folder, mounted);
                loadedPaperNames.put(mounted, paperName);
            }
            loadedTypes.put(mounted, world.get("worldType").getAsString());
            var show = world.get("showSpawnParticle");
            if (show != null && show.isJsonPrimitive() && show.getAsJsonPrimitive().isBoolean() && show.getAsBoolean())
                particleSpawns.add(mounted);
            var cycle = world.get("daylightCycleEnabled");
            if (cycle != null && cycle.isJsonPrimitive() && cycle.getAsJsonPrimitive().isBoolean() && cycle.getAsBoolean())
                daylightWorlds.add(mounted);
            JsonElement name = world.get("displayName");
            if (name != null && name.isJsonPrimitive() && !name.getAsString().isBlank())
                loadedDisplayNames.put(mounted, name.getAsString());
        }
        Set<String> preservedTempIds = new LinkedHashSet<>();
        for (String tempId : temporaryIds) {
            if (!loaded.containsKey(tempId)) continue;
            preservedTempIds.add(tempId);
            loadedTypes.put(tempId, "TEMP");
            String tempName = temporaryDisplayNames.get(tempId);
            if (tempName != null && !tempName.isBlank()) {
                loadedDisplayNames.put(tempId, tempName);
            }
            if (temporaryDaylightWorlds.contains(tempId)) {
                daylightWorlds.add(tempId);
            }
        }
        Map<String, TemplateWorldMeta> preservedTemplates = new LinkedHashMap<>();
        for (var entry : templateWorlds.entrySet()) {
            String templateId = entry.getKey();
            TemplateWorldMeta meta = entry.getValue();
            if (!loaded.containsKey(templateId)) continue;
            preservedTemplates.put(templateId, meta);
            if (meta.alias() != null && !meta.alias().isBlank()) {
                loadedAliases.put(normalize(meta.alias()).toLowerCase(Locale.ROOT), templateId);
            }
            if (meta.type() != null && !meta.type().isBlank()) {
                loadedTypes.put(templateId, meta.type());
            }
            if (meta.displayName() != null && !meta.displayName().isBlank()) {
                loadedDisplayNames.put(templateId, meta.displayName());
            }
            if (meta.daylightCycle()) {
                daylightWorlds.add(templateId);
            }
        }
        return new WorldLayout(Map.copyOf(loaded), Map.copyOf(loadedAliases),
                Map.copyOf(loadedTypes), Map.copyOf(loadedPaperNames), Map.copyOf(loadedDisplayNames),
                Set.copyOf(particleSpawns), Set.copyOf(daylightWorlds), SpawnWorldNavigation.destinations(definitions),
                Set.copyOf(preservedTempIds), Map.copyOf(preservedTemplates));
    }

    private static Area loadArea(Path folder, String id, Pos spawn) throws IOException {
        Path region = regions(folder);
        if (!Files.isRegularFile(folder.resolve("level.dat")) || !Files.isDirectory(region)) {
            throw new IOException("地形が配置されていません: " + folder);
        }
        int converted = AnvilCompatibility.prepare(region);
        if (converted > 0) System.out.printf("%s: 地形 %d チャンクを zlib に変換しました。%n", id, converted);
        var manager = MinecraftServer.getInstanceManager();
        AnvilLoader loader = anvilLoader(folder);
        InstanceContainer instance = manager.createInstanceContainer(loader);
        try {
            requireTerrain(instance.loadChunk(spawn).join(), spawn, id);
            BuildDecorationEntities.loadWorldDecorations(folder, instance);
            return new Area(instance, spawn, folder);
        } catch (RuntimeException failure) {
            MinecraftServer.getInstanceManager().unregisterInstance(instance);
            throw failure;
        }
    }

    private static boolean hasTerrain(Path folder) {
        return Files.isRegularFile(folder.resolve("level.dat")) && Files.isDirectory(regions(folder));
    }

    private static Path regions(Path folder) {
        Path dimensions = folder.resolve(OVERWORLD_REGIONS);
        return Files.isDirectory(dimensions) ? dimensions : folder.resolve("region");
    }

    @SuppressWarnings("removal") // 旧 Paper の region が直下にある形式にも固定版のローダーで対応する。
    public static AnvilLoader anvilLoader(Path folder) {
        return regions(folder).equals(folder.resolve("region"))
                ? new AnvilLoader(folder) : new AnvilLoader(folder, DimensionType.OVERWORLD.key());
    }

    /** 地形を読み込めるスレッドから、配置済みの挑戦受付ワールドを準備する。 */
    public void prepareChallengeEntrance(String id, Pos position) throws IOException {
        synchronized (entranceLoads) {
            if (contains(id)) return;
            if (!id.matches("[a-zA-Z0-9_-]+")) throw new IOException("受付ワールドIDが不正です");
            Path folder = worldsRoot.resolve(id);
            if (Files.notExists(folder, LinkOption.NOFOLLOW_LINKS)) return;
            Area prepared = loadArea(folder, id, position);
            synchronized (this) {
                var current = layout;
                var updated = new HashMap<>(current.areas());
                updated.put(id.toLowerCase(Locale.ROOT), prepared);
                layout = new WorldLayout(Map.copyOf(updated), current.aliases(), current.types(), current.paperNames(),
                        current.displayNames(), current.particleSpawns(), current.daylightWorlds(), current.destinations(),
                        current.temporaryIds(), current.templateWorlds());
            }
        }
    }

    public Path worldsRoot() {
        return worldsRoot;
    }

    public Path folder(String reference) {
        WorldLayout current = layout;
        String mounted = current.resolve(reference);
        Area found = mounted == null ? null : current.areas().get(mounted);
        return found == null ? null : found.folder();
    }

    public boolean isTemporaryWorld(String reference) {
        WorldLayout current = layout;
        String mounted = current.resolve(reference);
        return mounted != null && current.temporaryIds().contains(mounted);
    }

    public boolean isTemporaryWorld(Instance instance) {
        String resolved = id(instance);
        return resolved != null && layout.temporaryIds().contains(resolved);
    }

    /** Dev 環境のテンポラリワールドを動的登録する。 */
    public synchronized void registerTemporaryWorld(
            String id, Path folder, InstanceContainer instance, Pos spawn, String displayName, boolean daylightCycle) {
        String key = id.toLowerCase(Locale.ROOT);
        WorldLayout current = layout;
        if (current.areas().containsKey(key)) {
            throw new IllegalStateException("ワールド ID がすでに登録されています: " + key);
        }
        var areas = new HashMap<>(current.areas());
        areas.put(key, new Area(instance, spawn, folder));
        var types = new HashMap<>(current.types());
        types.put(key, "TEMP");
        var displayNames = new HashMap<>(current.displayNames());
        displayNames.put(key, displayName == null || displayName.isBlank() ? key : displayName);
        var daylight = new LinkedHashSet<>(current.daylightWorlds());
        if (daylightCycle) daylight.add(key);
        var tempIds = new LinkedHashSet<>(current.temporaryIds());
        tempIds.add(key);
        layout = new WorldLayout(Map.copyOf(areas), current.aliases(), Map.copyOf(types), current.paperNames(),
                Map.copyOf(displayNames), current.particleSpawns(), Set.copyOf(daylight), current.destinations(),
                Set.copyOf(tempIds), current.templateWorlds());
    }

    /** 常設テンプレートワールド（ステラシード等）を動的登録し、/world での移動・再読込保持に対応する。 */
    public synchronized void registerTemplateWorld(
            String id, String alias, Path folder, InstanceContainer instance, Pos spawn,
            String displayName, String type, boolean daylightCycle) {
        String key = id.toLowerCase(Locale.ROOT);
        WorldLayout current = layout;
        if (current.areas().containsKey(key)) {
            throw new IllegalStateException("ワールド ID がすでに登録されています: " + key);
        }
        String normalizedAlias = alias == null || alias.isBlank() ? null : normalize(alias).toLowerCase(Locale.ROOT);
        String resolvedName = displayName == null || displayName.isBlank() ? key : displayName;
        String resolvedType = type == null || type.isBlank() ? "STELLA_SEED" : type;
        var areas = new HashMap<>(current.areas());
        areas.put(key, new Area(instance, spawn, folder));
        var aliases = new HashMap<>(current.aliases());
        if (normalizedAlias != null) aliases.put(normalizedAlias, key);
        var types = new HashMap<>(current.types());
        types.put(key, resolvedType);
        var displayNames = new HashMap<>(current.displayNames());
        displayNames.put(key, resolvedName);
        var daylight = new LinkedHashSet<>(current.daylightWorlds());
        if (daylightCycle) daylight.add(key);
        var templates = new LinkedHashMap<>(current.templateWorlds());
        templates.put(key, new TemplateWorldMeta(normalizedAlias, resolvedType, resolvedName, daylightCycle));
        layout = new WorldLayout(Map.copyOf(areas), Map.copyOf(aliases), Map.copyOf(types), current.paperNames(),
                Map.copyOf(displayNames), current.particleSpawns(), Set.copyOf(daylight), current.destinations(),
                current.temporaryIds(), Map.copyOf(templates));
    }

    /** Dev 環境のテンポラリワールドを登録解除し、解放対象の InstanceContainer を返す。 */
    public synchronized InstanceContainer unregisterTemporaryWorld(String id) {
        String key = id == null ? null : id.toLowerCase(Locale.ROOT);
        WorldLayout current = layout;
        if (key == null || !current.temporaryIds().contains(key)) return null;
        Area removed = current.areas().get(key);
        if (removed == null) return null;
        var areas = new HashMap<>(current.areas());
        areas.remove(key);
        var types = new HashMap<>(current.types());
        types.remove(key);
        var displayNames = new HashMap<>(current.displayNames());
        displayNames.remove(key);
        var daylight = new LinkedHashSet<>(current.daylightWorlds());
        daylight.remove(key);
        var tempIds = new LinkedHashSet<>(current.temporaryIds());
        tempIds.remove(key);
        layout = new WorldLayout(Map.copyOf(areas), current.aliases(), Map.copyOf(types), current.paperNames(),
                Map.copyOf(displayNames), current.particleSpawns(), Set.copyOf(daylight), current.destinations(),
                Set.copyOf(tempIds), current.templateWorlds());
        return removed.instance();
    }

    public boolean isBaseOrHub(Instance instance) {
        return CORE_WORLDS.stream().anyMatch(id -> area(id).instance() == instance);
    }

    public boolean contains(String id) {
        return resolve(id) != null;
    }

    public List<String> names() {
        return layout.areas().keySet().stream().sorted().toList();
    }

    public List<String> playerTravelWorlds() {
        return PLAYER_TRAVEL_WORLDS.stream().filter(this::contains).toList();
    }

    public String id(Instance instance) {
        for (var entry : layout.areas().entrySet()) {
            if (entry.getValue().instance() == instance) return entry.getKey();
        }
        return null;
    }

    public String worldId(Instance instance) {
        return id(instance);
    }

    public boolean isSkillTree(Instance instance) {
        return instance != null && "skill_tree".equals(id(instance));
    }

    /** 現在の ID と旧プラグインのワールドパスのどちらでも照合します。 */
    public String resolve(String reference) {
        return layout.resolve(reference);
    }

    public String worldIdForName(String worldName) {
        return resolve(worldName);
    }

    public InstanceContainer findInstance(String worldName) {
        var current = layout;
        String id = current.resolve(worldName);
        return id == null ? null : current.areas().get(id).instance();
    }

    public Pos findSpawn(String worldName) {
        var current = layout;
        String id = current.resolve(worldName);
        Area found = id == null ? null : current.areas().get(id);
        return found == null ? null : found.spawn();
    }

    public boolean isBase(String reference) {
        WorldLayout current = layout;
        String mounted = current.resolve(reference);
        return mounted != null && "BASE".equalsIgnoreCase(current.types().get(mounted));
    }

    /** ワールド ID または旧名からワールド種別（BASE / HUB / OVERWORLD 等）を返します。未登録なら null。 */
    public String worldType(String reference) {
        WorldLayout current = layout;
        String mounted = current.resolve(reference);
        return mounted == null ? null : current.types().get(mounted);
    }

    /** マウントされている拠点ワールド（BASE）の代表 ID を返します。 */
    public String firstBase() {
        if (isBase(FIRST_WORLD)) return FIRST_WORLD;
        WorldLayout current = layout;
        return current.areas().keySet().stream()
                .filter(id -> "BASE".equalsIgnoreCase(current.types().get(id)))
                .sorted()
                .findFirst()
                .orElse(null);
    }

    /** 現在マウントされている拠点ワールド（BASE）のインスタンスとワールド ID の対応を返します。 */
    public Map<InstanceContainer, String> baseInstances() {
        WorldLayout current = layout;
        Map<InstanceContainer, String> bases = new LinkedHashMap<>();
        for (var entry : current.areas().entrySet()) {
            String id = entry.getKey();
            if ("BASE".equalsIgnoreCase(current.types().get(id))) {
                bases.put(entry.getValue().instance(), id);
            }
        }
        return Map.copyOf(bases);
    }

    /** ワールド定義の再読込（replaceDefinitions）後に呼ばれる通知リスナーを登録します。 */
    public void onLayoutChanged(Runnable listener) {
        layoutListeners.add(Objects.requireNonNull(listener));
    }

    /** 登録済みのレイアウト変更通知リスナーを解除します。 */
    public void removeLayoutListener(Runnable listener) {
        layoutListeners.remove(listener);
    }

    /** 旧 Paper でも同じワールドを引き直せる名前を返します。 */
    public String paperWorldName(String reference) {
        WorldLayout current = layout;
        String mounted = current.resolve(reference);
        return mounted == null ? null : current.paperNames().getOrDefault(mounted, mounted);
    }

    public String worldName(String worldId) {
        return paperWorldName(worldId);
    }

    /** 正本の地名と、固定時刻のワールドを除いた時計を取得する。 */
    public record HudLocation(String world, String defaultArea, Long time) {}

    public HudLocation hudLocation(Instance instance) {
        if (instance == null) return null;
        var current = layout;
        for (var entry : current.areas().entrySet()) {
            if (entry.getValue().instance() != instance) continue;
            var id = entry.getKey();
            var name = current.displayNames().getOrDefault(id, current.paperNames().getOrDefault(id, id));
            var type = current.types().getOrDefault(id, "");
            String area = switch (type.toUpperCase(Locale.ROOT)) {
                case "BASE" -> "拠点";
                case "HUB" -> "ハブ";
                case "OVERWORLD" -> "オーバーワールド";
                case "DUNGEON" -> "ダンジョン";
                case "BOSS_FIELD" -> "ボスフィールド";
                case "STELLA_SEED" -> "ステラシード";
                case "TEMP" -> "一時ワールド";
                default -> name;
            };
            Long time = current.daylightWorlds().contains(id) && instance.defaultClock() != null
                    && !instance.getCachedDimensionType().hasFixedTime() ? instance.getTime() : null;
            return new HudLocation(name, area, time);
        }
        return null;
    }

    public String displayName(String worldId) {
        WorldLayout current = layout;
        String mounted = current.resolve(worldId);
        return mounted == null ? null : current.displayNames().get(mounted);
    }

    public boolean isFixedPlacementWorld(String id) {
        WorldLayout current = layout;
        String type = current.types().get(id);
        return type != null && !"TEMP".equalsIgnoreCase(type) && !"STELLA_SEED".equalsIgnoreCase(type);
    }

    public void setTravelGuard(BiPredicate<Player, String> guard) {
        travelGuard = Objects.requireNonNull(guard);
    }

    private static String normalize(String reference) {
        String normalized = reference.strip().replace('\\', '/').replaceAll("/{2,}", "/");
        if (normalized.startsWith("./")) normalized = normalized.substring(2);
        return normalized.endsWith("/") ? normalized.substring(0, normalized.length() - 1) : normalized;
    }

    public InstanceContainer instance(String id) {
        return area(id).instance();
    }

    public Pos spawn(String id) {
        return area(id).spawn();
    }

    public List<SpawnWorldNavigation.Destination> overworldDestinations() {
        return layout.destinations();
    }

    public boolean isOverworld(String id) {
        var current = layout;
        var mounted = current.resolve(id);
        return mounted != null && "OVERWORLD".equalsIgnoreCase(current.types().get(mounted));
    }

    public boolean isDungeon(Instance instance) {
        if (instance == null) return false;
        var current = layout;
        for (var entry : current.areas().entrySet()) {
            if (entry.getValue().instance() == instance)
                return "DUNGEON".equalsIgnoreCase(current.types().get(entry.getKey()));
        }
        return false;
    }

    /** 初期スポーン地点でスニークにより拠点ワールドへ戻れるワールドかを返します。 */
    public boolean canSneakReturnToBase(String id) {
        if (id == null) return false;
        var current = layout;
        String mounted = current.resolve(id);
        if (mounted == null || current.resolve(FIRST_WORLD) == null) return false;
        String type = current.types().get(mounted);
        return !"BASE".equalsIgnoreCase(type) && "OVERWORLD".equalsIgnoreCase(type);
    }

    /** 解除されたワールドや別インスタンスにはスポーン演出を送らない。 */
    public Pos particleSpawn(Instance instance) {
        var current = layout;
        for (String id : current.particleSpawns()) {
            var candidate = current.areas().get(id);
            if (candidate.instance() == instance) return candidate.spawn();
        }
        return null;
    }

    /** 初期スポーン地点にパーティクル表示があり、拠点ワールド以外でスニーク帰還できるワールド一覧を返します。 */
    public Map<String, ManagedWorld> sneakReturnParticleSpawns() {
        var current = layout;
        if (current.resolve(FIRST_WORLD) == null) return Map.of();
        Map<String, ManagedWorld> targets = new LinkedHashMap<>();
        for (String id : current.particleSpawns()) {
            String type = current.types().get(id);
            if ("BASE".equalsIgnoreCase(type) || !"OVERWORLD".equalsIgnoreCase(type)) continue;
            Area area = current.areas().get(id);
            if (area != null) {
                targets.put(id, new ManagedWorld(area.instance(), area.spawn()));
            }
        }
        return Map.copyOf(targets);
    }

    public CompletableFuture<Void> travel(Player player, String id) {
        return travelToDefaultSpawn(player, id, false);
    }

    public CompletableFuture<Void> travelToDefaultSpawn(Player player, String id, boolean preserveView) {
        var target = area(id);
        Pos requested = preserveView ? target.spawn().withView(player.getPosition()) : target.spawn();
        return travel(player, id, requested);
    }

    public CompletableFuture<Void> travel(Player player, String id, Pos position) {
        Area target = area(id);
        if (target.instance() == player.getInstance()) {
            worldTransfer.cancel(player);
            return player.teleport(position);
        }
        if (!travelGuard.test(player, resolve(id))) {
            return CompletableFuture.failedFuture(new IllegalStateException("ワールドの移動条件を満たしていません"));
        }
        return worldTransfer.move(player, target.instance(), position, target.spawn());
    }

    /** 管理テレポート用。通常移動制限（travelGuard）をバイパスし、準備完了後にも許可条件を再検査する。 */
    public CompletableFuture<Void> travelAdmin(Player player, String id, Pos position,
                                               java.util.function.BooleanSupplier permitted) {
        Area target = area(id);
        if (target.instance() == player.getInstance()) {
            worldTransfer.cancel(player);
            return player.teleport(position);
        }
        java.util.function.BooleanSupplier guard = () -> {
            var current = layout;
            var resolved = current.resolve(id);
            return resolved != null && current.areas().get(resolved) == target && permitted.getAsBoolean();
        };
        if (!guard.getAsBoolean()) {
            return CompletableFuture.failedFuture(new IllegalStateException("テレポート条件を満たしていません"));
        }
        return worldTransfer.move(player, target.instance(), position, target.spawn(), guard);
    }

    /** 一般プレイヤーのスポーン入口用。ロード待ち後に同じ認可条件を検査します。 */
    public CompletableFuture<Void> travelFromSpawn(Player player, String destination,
                                                   java.util.function.BooleanSupplier permitted) {
        return travelGuarded(player, destination, null, permitted);
    }

    /** 移動先の準備が済んだ時点で、キャラや訪問の所有者をもう一度確認する。 */
    public CompletableFuture<Void> travelGuarded(Player player, String destination, Pos position,
                                                  java.util.function.BooleanSupplier permitted) {
        Area target = area(destination);
        if (target.instance() == player.getInstance())
            return CompletableFuture.failedFuture(new IllegalStateException("移動先と現在位置が同じワールドです"));
        java.util.function.BooleanSupplier guard = () -> {
            var current = layout;
            var resolved = current.resolve(destination);
            return resolved != null && current.areas().get(resolved) == target
                    && permitted.getAsBoolean() && travelGuard.test(player, resolved);
        };
        if (!guard.getAsBoolean())
            return CompletableFuture.failedFuture(new IllegalStateException("ワールドの移動条件を満たしていません"));
        return worldTransfer.move(player, target.instance(), position == null ? target.spawn() : position, target.spawn(), guard);
    }

    /** 一時インスタンスはワールド ID を持たないため、入場権限と破棄状態を呼び出し側で再検証する。 */
    public CompletableFuture<Void> moveToInstanceGuarded(Player player, InstanceContainer destination,
                                                           Pos position, Pos respawn,
                                                           java.util.function.BooleanSupplier permitted) {
        return worldTransfer.move(player, destination, position, respawn, permitted);
    }

    /** 同じワールドのテレポーター向け。許可条件を移動直前に確認し、死亡時の復帰先は変更しない。 */
    public CompletableFuture<Void> moveWithinWorldGuarded(Player player, String world, Pos position,
                                                           java.util.function.BooleanSupplier permitted) {
        Area target = area(world);
        java.util.function.BooleanSupplier guard = () -> {
            var current = layout;
            var resolved = current.resolve(world);
            return resolved != null && current.areas().get(resolved) == target
                    && player.getInstance() == target.instance() && permitted.getAsBoolean();
        };
        if (!guard.getAsBoolean())
            return CompletableFuture.failedFuture(new IllegalStateException("ワールドの移動条件を満たしていません"));
        return worldTransfer.move(player, target.instance(), position, null, guard);
    }

    /** 再接続時だけ、同じキャラクターの通常死亡地点へ復帰する。ロード後に世界と状態を再検査する。 */
    public CompletableFuture<Void> restoreFieldDeathLocation(Player player, UUID world, Pos at,
                                                              java.util.function.BooleanSupplier permitted) {
        var destination = layout.areas().entrySet().stream()
                .filter(row -> row.getValue().instance().getUuid().equals(world)).findFirst().orElse(null);
        if (destination == null || !permitted.getAsBoolean())
            return CompletableFuture.failedFuture(new IllegalStateException("死亡地点を復元できません"));
        var target = destination.getValue();
        String id = destination.getKey();
        return worldTransfer.move(player, target.instance(), at, target.spawn(),
                () -> layout.areas().get(id) == target && permitted.getAsBoolean()
                        && travelGuard.test(player, id));
    }

    /** 検査済みのスポーン地点と対応する世界名・種別をまとめて公開します。 */
    public void replaceDefinitions(Map<String, Pos> spawns, JsonArray definitions) {
        synchronized (this) {
            WorldLayout current = layout;
            Map<String, Area> updated = new HashMap<>(current.areas());
            spawns.forEach((id, position) -> {
                Area previous = area(id);
                updated.put(resolve(id), new Area(previous.instance(), position, previous.folder()));
            });
            Map<String, String> tempDisplayNames = new HashMap<>();
            Set<String> tempDaylight = new LinkedHashSet<>();
            for (String tempId : current.temporaryIds()) {
                String dn = current.displayNames().get(tempId);
                if (dn != null) tempDisplayNames.put(tempId, dn);
                if (current.daylightWorlds().contains(tempId)) tempDaylight.add(tempId);
            }
            layout = worldLayout(updated, definitions, current.temporaryIds(), tempDisplayNames, tempDaylight,
                    current.templateWorlds());
        }
        for (Runnable listener : layoutListeners) {
            try {
                listener.run();
            } catch (RuntimeException failure) {
                ServerExceptions.report("Worlds#replaceDefinitions", failure);
            }
        }
    }

    /** 待機中の生きたNPCにだけ、同一インスタンスの最寄りプレイヤーを追わせる。 */
    public void registerNpcLook(Predicate<Player> gameplay) {
        var scheduler = MinecraftServer.getSchedulerManager();
        scheduler.buildTask(PERF_NPC_LOOK.wrap(() -> {
            if (MinecraftServer.getConnectionManager().getOnlinePlayers().isEmpty()) return;
            var targets = npcs.lookTargets();
            int phase = npcLookPhase;
            npcLookPhase = (phase + 1) % NPC_LOOK_INTERVAL;
            for (int i = phase; i < targets.size(); i += NPC_LOOK_INTERVAL) {
                var npc = targets.get(i);
                var living = (LivingEntity) npc.entity();
                if (!npc.active() || living.getViewers().isEmpty()) continue;
                living.scheduleNextTick(entity -> {
                    if (npc.active() && !living.getViewers().isEmpty()
                            && npcs.interactions().get(entity) == npc.data()) {
                        PERF_NPC_LOOK.run(() -> NpcLook.update(living, gameplay));
                    }
                });
            }
        })).repeat(net.minestom.server.timer.TaskSchedule.nextTick()).schedule();
    }

    public int npcCount() {
        return (int) npcs.placements().values().stream().filter(Npc::active).count();
    }

    public int npcPlacementCount() {
        return npcs.placements().size();
    }

    /** 同じインスタンスのNPCだけが、座標や発光による案内対象になる。 */
    public Entity locateNpc(Player player, String id) {
        Instance here = player.getInstance();
        if (here == null || id == null || id.isBlank()) return null;
        return java.util.stream.Stream.concat(npcs.placements().values().stream(), npcs.dynamicPlacements().values().stream())
                .filter(npc -> npc.entity().getInstance() == here && npc.active() && guideMatches(npc, id))
                .min(java.util.Comparator.comparingDouble((Npc npc) -> npc.entity().getDistanceSquared(player))
                        .thenComparing(npc -> guideValue(npc.data(), "id")))
                .map(Npc::entity).orElse(null);
    }

    public record GuideNpcWorld(String npcName, String worldName) {}

    /** 登録済みの固定ワールドの案内のみ。チャンクを読み込んだりNPCを生成したりしない。 */
    public GuideNpcWorld locateNpcWorld(Instance origin, String id) {
        if (id == null || id.isBlank()) return null;
        WorldLayout current = layout;
        return npcs.placements().values().stream()
                .filter(npc -> guideMatches(npc, id))
                .sorted(java.util.Comparator.comparing(npc -> guideValue(npc.data(), "id")))
                .map(npc -> {
                    String reference = guideValue(npc.data(), "world_id");
                    String worldId = current.resolve(reference);
                    if (worldId == null || current.areas().get(worldId).instance() == origin) return null;
                    String type = current.types().get(worldId);
                    if (type == null || "TEMP".equalsIgnoreCase(type) || "STELLA_SEED".equalsIgnoreCase(type)) return null;
                    String name = guidePlainName(current.displayNames().get(worldId));
                    if (name.isBlank() || name.equalsIgnoreCase(worldId) || name.equalsIgnoreCase(reference)) return null;
                    return new GuideNpcWorld(guideValue(npc.data(), "name"), name);
                })
                .filter(Objects::nonNull).findFirst().orElse(null);
    }

    private static boolean guideMatches(Npc placement, String id) {
        return id.equalsIgnoreCase(guideValue(placement.data(), "template"))
                || id.equalsIgnoreCase(guideValue(placement.data(), "id"));
    }

    private static String guideValue(JsonObject placement, String field) {
        JsonElement value = placement.get(field);
        return value == null || !value.isJsonPrimitive() ? "" : value.getAsString();
    }

    private static String guidePlainName(String value) {
        if (value == null) return "";
        var styled = LegacyComponentSerializer.legacyAmpersand().deserialize(value.replace('§', '&'));
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(styled).strip();
    }

    public JsonObject npc(Entity entity) {
        return npcs.interactions().get(entity);
    }

    public List<String> npcSelectors() {
        var selectors = new TreeSet<String>();
        for (Npc placement : npcs.placements().values()) {
            if (!placement.active()) continue;
            var definition = placement.data();
            selectors.addAll(NpcManagement.selectors(definition.get("template").getAsString(),
                    definition.get("name").getAsString()));
            selectors.add(placement.entity().getUuid().toString());
        }
        return List.copyOf(selectors);
    }

    /** 保存済みの配置は残し、実体と現在の入力先だけを撤去します。 */
    public synchronized int removeNpcEntities(String selector) {
        var previous = npcs;
        var targets = new HashMap<>(previous.interactions());
        int removed = 0;
        for (var row : previous.placements().entrySet()) {
            var placement = row.getValue();
            if (!placement.active()) continue;
            var definition = placement.data();
            if (row.getKey().equalsIgnoreCase(selector)
                    || placement.entity().getUuid().toString().equalsIgnoreCase(selector)
                    || NpcManagement.matches(selector, definition.get("template").getAsString(),
                            definition.get("name").getAsString())) {
                targets.remove(placement.entity());
                if (placement.hitbox() != null) targets.remove(placement.hitbox());
                placement.remove();
                removed++;
            }
        }
        if (removed > 0) npcs = new NpcLayout(previous.revision(), previous.placements(), previous.dynamicPlacements(),
                Map.copyOf(targets));
        return removed;
    }

    private Area area(String id) {
        WorldLayout current = layout;
        String mounted = current.resolve(id);
        if (mounted == null) throw new IllegalArgumentException("未対応のワールドです: " + id);
        return current.areas().get(mounted);
    }

    private static Pos position(JsonObject json) {
        return new Pos(json.get("x").getAsDouble(), json.get("y").getAsDouble(),
                json.get("z").getAsDouble(), json.get("yaw").getAsFloat(), json.get("pitch").getAsFloat());
    }

    private static void requireTerrain(Chunk chunk, Pos position, String id) {
        if (chunk == null) throw new MissingTerrainException("配置先の地形を読み込めません: " + id + " " + position);
        chunk.lockReadLock();
        try {
            if (!chunk.isLoaded() || chunk.getSections().stream().allMatch(section -> section.blockPalette().isEmpty())) {
                throw new MissingTerrainException("配置先の地形チャンクが空です: " + id + " " + position);
            }
        } finally {
            chunk.unlockReadLock();
        }
    }

    /** 起動時のみ追加ワールドの空チャンクにある配置を外す。稼働中の更新は全件検証する。 */
    private JsonArray prepareInitialNpcs(JsonArray definitions) {
        var prepared = new JsonArray();
        var seen = new java.util.HashSet<String>();
        for (JsonElement entry : definitions) {
            var data = entry.getAsJsonObject();
            String world = resolve(data.get("world_id").getAsString());
            if (world == null) continue;
            String id = data.get("id").getAsString();
            if (!seen.add(id)) throw new IllegalArgumentException("NPC 配置 ID が重複しています: " + id);
            try {
                prepareNpc(world, position(data), data.get("entity_type").getAsString());
                prepared.add(entry);
            } catch (MissingTerrainException failure) {
                if (CORE_WORLDS.contains(world)) throw failure;
                System.getLogger(Worlds.class.getName()).log(System.Logger.Level.WARNING,
                        "追加ワールド " + world + " の NPC " + id + " を配置できません。起動時に見送ります。",
                        failure);
            }
        }
        return prepared;
    }

    /** 公開処理の前に、追加・再生成される NPC の地形を読み込みます。 */
    public void prepareNpcs(JsonArray definitions) {
        var previous = npcs.placements();
        for (JsonElement entry : definitions) {
            JsonObject data = entry.getAsJsonObject();
            String world = data.get("world_id").getAsString();
            if (!contains(world)) continue;
            String id = data.get("id").getAsString();
            if (unchanged(previous.get(id), data)) continue;
            prepareNpc(world, position(data), data.get("entity_type").getAsString());
        }
    }

    public void loadNpcTerrain(JsonArray definitions) {
        prepareNpcs(definitions);
    }

    void prepareNpc(String worldId, Pos position, String entityType) {
        var instance = instance(worldId);
        String type = npcType(entityType);
        if (!blockNpc(type) && npcEntityType(type) == null) {
            throw new IllegalArgumentException("NPC の種別が未定義です: " + type);
        }
        requireTerrain(instance.loadChunk(position).join(), position, worldId);
    }

    /** 新しい配置をすべて生成してから、その API 版と入力先を同時に公開します。 */
    public synchronized void replaceNpcs(long revision, JsonArray definitions) {
        if (revision < 0 || revision < npcs.revision()) {
            throw new IllegalArgumentException("NPC 配置の revision が現在より古いです: " + revision);
        }
        replaceNpcs(definitions, revision);
    }

    /** 版を持たない旧形式の入口で対象を更新します。 */
    public synchronized void replaceNpcs(JsonArray definitions) {
        replaceNpcs(definitions, npcs.revision());
    }

    private void replaceNpcs(JsonArray definitions, long revision) {
        NpcLayout previous = npcs;
        Map<String, Npc> mounted = new HashMap<>();
        Map<Entity, JsonObject> interactions = new HashMap<>();
        var created = new ArrayList<Npc>();
        try {
            for (JsonElement entry : definitions) {
                JsonObject data = entry.getAsJsonObject();
                if (!contains(data.get("world_id").getAsString())) continue;
                String id = data.get("id").getAsString();
                if (mounted.containsKey(id)) throw new IllegalArgumentException("NPC 配置 ID が重複しています: " + id);
                Npc old = previous.placements().get(id);
                Npc npc;
                if (unchanged(old, data)) {
                    npc = old;
                } else {
                    npc = place(data, id, old != null && Npc.visible(old.entity()));
                    created.add(npc);
                }
                mounted.put(id, npc);
                interactions.put(npc.entity(), npc.data());
                if (npc.hitbox() != null) interactions.put(npc.hitbox(), npc.data());
            }
        } catch (RuntimeException failure) {
            created.forEach(Npc::remove);
            throw failure;
        }
        for (Npc dynamic : previous.dynamicPlacements().values()) {
            interactions.put(dynamic.entity(), dynamic.data());
            if (dynamic.hitbox() != null) interactions.put(dynamic.hitbox(), dynamic.data());
        }
        npcs = new NpcLayout(revision, Map.copyOf(mounted), previous.dynamicPlacements(), Map.copyOf(interactions));
        previous.placements().forEach((id, npc) -> {
            if (mounted.get(id) != npc) npc.remove();
        });
    }

    /**
     * マスターデータ（Mob/<template>）から通常ワールドと同一構造・注視（NpcLook）・会話・ショップ連携を持つ NPC を
     * 動的インスタンス（ステラシード等）へ配置する。tick スレッドから呼び出すこと。
     */
    public synchronized DynamicNpc spawnMasterNpc(Instance instance, Pos pos, String id, JsonObject master) {
        Objects.requireNonNull(instance, "instance");
        Objects.requireNonNull(pos, "pos");
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(master, "master");
        JsonObject placement = placementFromMaster(id, master, pos);
        NpcLayout previous = npcs;
        UUID token = UUID.randomUUID();
        Npc created = placeOnInstance(instance, pos, placement, id, false);
        var nextDynamic = new HashMap<>(previous.dynamicPlacements());
        nextDynamic.put(token, created);
        var nextInteractions = new HashMap<>(previous.interactions());
        nextInteractions.put(created.entity(), created.data());
        if (created.hitbox() != null) nextInteractions.put(created.hitbox(), created.data());
        npcs = new NpcLayout(previous.revision(), previous.placements(), Map.copyOf(nextDynamic),
                Map.copyOf(nextInteractions));
        return new DynamicNpc(id, token);
    }

    /** spawnMasterNpc で配置した動的インスタンス NPC を注視・入力先から外し、実体撤去を安全に行う。 */
    public void despawnMasterNpc(DynamicNpc handle) {
        if (handle == null) return;
        Npc existing;
        synchronized (this) {
            NpcLayout previous = npcs;
            existing = previous.dynamicPlacements().get(handle.token());
            if (existing == null) return;
            var nextDynamic = new HashMap<>(previous.dynamicPlacements());
            nextDynamic.remove(handle.token());
            var nextInteractions = new HashMap<>(previous.interactions());
            nextInteractions.remove(existing.entity());
            if (existing.hitbox() != null) nextInteractions.remove(existing.hitbox());
            npcs = new NpcLayout(previous.revision(), previous.placements(), Map.copyOf(nextDynamic),
                    Map.copyOf(nextInteractions));
        }
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            try {
                existing.remove();
            } catch (RuntimeException failure) {
                ServerExceptions.report("Worlds#despawnMasterNpc:" + handle.id(), failure);
            }
        });
    }

    private static JsonObject placementFromMaster(String id, JsonObject master, Pos pos) {
        String template = guideValue(master, "id");
        String name = guideValue(master, "name");
        String entityType = guideValue(master, "entityType");
        if (template.isBlank() || name.isBlank() || entityType.isBlank()) {
            throw new IllegalArgumentException("NPC マスターの必須項目が不足しています: " + id);
        }
        JsonObject npc = new JsonObject();
        npc.addProperty("id", id);
        npc.addProperty("template", template);
        npc.addProperty("name", name);
        npc.addProperty("entity_type", entityType);
        if (master.get("skin") instanceof JsonObject skin) npc.add("skin", skin.deepCopy());
        if (master.get("interactions") instanceof JsonObject actions) npc.add("interactions", actions.deepCopy());
        if (master.get("ai") instanceof JsonObject ai && ai.get("idle") instanceof JsonObject idle) {
            var behavior = idle.get("behavior");
            if (behavior != null && behavior.isJsonPrimitive()) npc.add("idle_behavior", behavior.deepCopy());
            if (behavior instanceof com.google.gson.JsonPrimitive idleKind && idleKind.isString()
                    && "WANDER".equalsIgnoreCase(idleKind.getAsString())) {
                if (idle.get("wanderRadius") instanceof com.google.gson.JsonPrimitive radius && radius.isNumber())
                    npc.add("idle_wander_radius", radius.deepCopy());
                if (idle.get("speed") instanceof com.google.gson.JsonPrimitive speed && speed.isNumber())
                    npc.add("idle_wander_speed", speed.deepCopy());
            }
        }
        npc.addProperty("x", pos.x());
        npc.addProperty("y", pos.y());
        npc.addProperty("z", pos.z());
        npc.addProperty("yaw", pos.yaw());
        npc.addProperty("pitch", pos.pitch());
        return npc;
    }

    private static boolean unchanged(Npc current, JsonObject data) {
        return current != null && current.active() && current.data().equals(data);
    }

    private static String npcType(String type) {
        String normalized = type.toLowerCase(Locale.ROOT);
        return normalized.startsWith("minecraft:") ? normalized.substring("minecraft:".length()) : normalized;
    }

    private static boolean blockNpc(String type) {
        return type.equals("chest") || type.equals("blast_furnace");
    }

    private static EntityType npcEntityType(String type) {
        return type.equals("player") ? EntityType.MANNEQUIN : EntityType.fromKey("minecraft:" + type);
    }

    private Npc place(JsonObject npc, String id, boolean replacing) {
        InstanceContainer instance = instance(npc.get("world_id").getAsString());
        return placeOnInstance(instance, position(npc), npc, id, replacing);
    }

    private Npc placeOnInstance(Instance instance, Pos pos, JsonObject npc, String id, boolean replacing) {
        requireTerrain(instance.getChunkAt(pos), pos, id);
        String type = npcType(npc.get("entity_type").getAsString());
        UUID uuid = replacing ? UUID.randomUUID()
                : UUID.nameUUIDFromBytes(("astralrecord:npc:" + id).getBytes(StandardCharsets.UTF_8));
        Entity entity;
        Entity hitbox = null;
        List<Entity> presentation = List.of();
        if (blockNpc(type)) {
            pos = pos.withView(pos.yaw(), 0);
            boolean chest = type.equals("chest");
            var marker = NpcBlockModel.marker(chest);
            if (chest) {
                entity = blockNpcItemDisplay(true, uuid);
                presentation = List.of(marker);
            } else {
                // 古いGeyser拡張も、溶鉱炉のfallbackにはBlockDisplayを要求する。
                entity = blockNpcItemDisplay(false, uuid);
                entity.updateViewableRule(viewer -> !BedrockInventoryBridge.isBedrock(viewer));
                presentation = List.of(NpcBlockModel.furnaceFallback(), marker);
            }
            hitbox = npcHitbox(1f, 1f);
        } else {
            EntityType kind = npcEntityType(type);
            if (kind == null) throw new IllegalArgumentException("NPC の種別が未定義です: " + type + " (" + id + ")");
            var wander = WanderingNpc.Settings.read(npc);
            LivingEntity living = wander == null ? new LivingEntity(kind, uuid)
                    : new WanderingNpc(kind, uuid, pos, wander);
            living.setInvulnerable(true);
            if (living.getEntityMeta() instanceof MobMeta mob) mob.setNoAi(true);
            if (living.getEntityMeta() instanceof MannequinMeta mannequin) {
                mannequin.setImmovable(wander == null);
                mannequin.setDescription(null);
                NpcSkin.profile(uuid, npc.get("skin")).ifPresent(mannequin::setProfile);
            }
            // 旧Paperの非ブロックNPCも表示用の実体とは別にクリック先を持つ。
            var bounds = living.getBoundingBox();
            var extent = bounds.relativeEnd().sub(bounds.relativeStart());
            boolean avatar = kind == EntityType.MANNEQUIN;
            hitbox = npcHitbox(avatar ? .6f : (float) Math.max(.1, Math.max(extent.x(), extent.z())),
                    avatar ? 1.8f : (float) Math.max(.1, extent.y()));
            entity = living;
        }
        String name = npc.get("name").getAsString().replace('§', '&');
        var label = placementLabel(LegacyComponentSerializer.legacyAmpersand().deserialize(name));
        final double labelHeight = blockNpc(type) ? 1.1 : type.equals("player") ? 2
                : Math.max(.5, entity.getBoundingBox().relativeEnd().y() + .2);
        var assembled = new java.util.ArrayList<>(presentation);
        assembled.add(label);
        presentation = List.copyOf(assembled);
        boolean wandering = entity instanceof WanderingNpc;
        entity.setHasPhysics(wandering);
        entity.setNoGravity(!wandering);
        entity.setSilent(true);
        try {
            mount(entity, instance, pos, id);
            if (hitbox != null) mount(hitbox, instance, pos, id);
            for (var visual : presentation) mount(visual, instance,
                    visual == label ? pos.add(0, labelHeight, 0) : pos, id);
            if (entity instanceof WanderingNpc moving) {
                var attached = new ArrayList<>(presentation);
                if (hitbox != null) attached.add(hitbox);
                moving.followWith(attached);
            }
            return new Npc(npc.deepCopy(), entity, hitbox, presentation);
        } catch (RuntimeException failure) {
            entity.remove();
            if (hitbox != null) hitbox.remove();
            presentation.forEach(Entity::remove);
            throw failure;
        }
    }

    /** ネイティブ名札でなく、壁で隠れるテキストとして同じ表示名を描画する。 */
    private static Entity placementLabel(net.kyori.adventure.text.Component name) {
        var entity = new Entity(EntityType.TEXT_DISPLAY);
        entity.setNoGravity(true);
        entity.setHasPhysics(false);
        entity.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(name);
            meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.CENTER);
            meta.setLineWidth(240);
            // プロトコルのviewRangeは64ブロック単位。
            meta.setViewRange(1f);
            meta.setShadow(true);
            meta.setUseDefaultBackground(false);
            meta.setBackgroundColor(0);
            meta.setSeeThrough(false);
        });
        return entity;
    }

    private static Entity npcHitbox(float width, float height) {
        var hitbox = new Entity(EntityType.INTERACTION);
        hitbox.setBoundingBox(width, height, width);
        var meta = (InteractionMeta) hitbox.getEntityMeta();
        meta.setWidth(width);
        meta.setHeight(height);
        meta.setResponse(true);
        hitbox.setHasPhysics(false);
        hitbox.setNoGravity(true);
        return hitbox;
    }

    private static Entity blockNpcItemDisplay(boolean chest, UUID uuid) {
        // Paperの倉庫と溶鉱炉はどちらも足元を中心にしたItemDisplay。
        var entity = chest ? new NpcBlockModel.WireEntity(EntityType.ITEM_DISPLAY, uuid, 2, false)
                : new Entity(EntityType.ITEM_DISPLAY, uuid);
        var meta = (AbstractDisplayMeta) entity.getEntityMeta();
        meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.FIXED);
        meta.setViewRange(64);
        meta.setWidth(1);
        meta.setHeight(1);
        meta.setBrightness(15, 15);
        meta.setPosRotInterpolationDuration(1);
        meta.setScale(new Vec(.75));
        var item = (ItemDisplayMeta) meta;
        item.setTranslation(new Vec(0, .375, 0));
        item.setDisplayContext(ItemDisplayMeta.DisplayContext.NONE);
        item.setItemStack(ItemStack.of(chest ? Material.CHEST : Material.BLAST_FURNACE).withCustomModelData(
                List.of(), List.of(), List.of("astralrecord:world/" + (chest ? "storage" : "blast_furnace")), List.of()));
        return entity;
    }

    private static void mount(Entity entity, Instance instance, Pos position, String id) {
        Chunk chunk = instance.getChunkAt(position);
        if (chunk == null || !chunk.isLoaded()) {
            throw new IllegalStateException("NPC の配置先チャンクを読み込めません: " + id);
        }
        var mounted = entity.setInstance(instance, position);
        if (mounted == null) throw new IllegalStateException("NPC の配置が取り消されました: " + id);
        if (!mounted.isDone()) {
            mounted.cancel(false);
            throw new IllegalStateException("NPC の配置先チャンクが解放されました: " + id);
        }
        mounted.join();
        if (entity.getInstance() != instance || !entity.isActive()) {
            throw new IllegalStateException("NPC を配置できません: " + id);
        }
    }
}
