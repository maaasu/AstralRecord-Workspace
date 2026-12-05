package dev.astralrecord.dev2.feature.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.MobMeta;
import net.minestom.server.entity.metadata.avatar.MannequinMeta;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.instance.block.Block;
import net.minestom.server.world.DimensionType;

public final class Worlds {
    public static final String FIRST_WORLD = "starlit_nox";
    private static final List<String> CHALLENGE_WORLDS = List.of("arneria_island", "eriva_supercontinent");
    private static final String OVERWORLD_REGIONS = "dimensions/minecraft/overworld/region";
    private static final List<String> CORE_WORLDS = List.of(FIRST_WORLD, "skill_tree", "skyhaven_isle");
    private final Map<String, Area> areas = Collections.synchronizedMap(new LinkedHashMap<>());
    private final Path worldsRoot;
    private final Map<String, NpcPlacement> placements = new LinkedHashMap<>();
    private volatile Map<Entity, JsonObject> interactions = Map.of();

    private record Area(InstanceContainer instance, Pos spawn, String worldName) {}
    private record NpcPlacement(JsonObject definition, Entity entity, Entity hitbox) {
        boolean active() {
            return entity.isActive() && !entity.isRemoved()
                    && (hitbox == null || hitbox.isActive() && !hitbox.isRemoved());
        }

        void remove() {
            entity.remove();
            if (hitbox != null) hitbox.remove();
        }
    }

    public static List<String> availableWorlds(Path worldsRoot) {
        var names = new ArrayList<>(CORE_WORLDS);
        CHALLENGE_WORLDS.stream().filter(id -> hasTerrain(worldsRoot.resolve(id))).forEach(names::add);
        return List.copyOf(names);
    }

    public Worlds(Path worldsRoot, JsonObject bootstrap) throws IOException {
        this.worldsRoot = worldsRoot;
        Set<String> expected = Set.copyOf(availableWorlds(worldsRoot));
        for (JsonElement entry : bootstrap.getAsJsonArray("worlds")) {
            JsonObject world = entry.getAsJsonObject();
            String id = world.get("id").getAsString();
            if (!expected.contains(id) || areas.containsKey(id)) {
                throw new IllegalArgumentException("未対応または重複したワールド ID: " + id);
            }
            String worldName = world.has("world_name") ? normalizeWorldName(world.get("world_name").getAsString()) : id;
            areas.put(id, loadArea(id, position(world), worldName));
        }
        if (!areas.keySet().equals(expected)) {
            throw new IllegalStateException("起動に必要なワールドの定義が不足しています: " + areas.keySet());
        }
        var npcs = bootstrap.getAsJsonArray("npcs");
        prepareNpcs(npcs);
        replaceNpcs(npcs);
    }

    public List<String> names() {
        synchronized (areas) {
            return List.copyOf(areas.keySet());
        }
    }

    /** Dev2 に配置済みの受付ワールドを追加する。地形の準備はマスター取得スレッドから行う。 */
    public void prepareChallengeEntrance(String id, Pos position) throws IOException {
        if (contains(id)) return;
        if (!id.matches("[a-zA-Z0-9_-]+")) throw new IOException("受付ワールドIDが不正です");
        areas.put(id, loadArea(id, position, id));
    }

    private static boolean hasTerrain(Path folder) {
        return Files.isRegularFile(folder.resolve("level.dat"))
                && Files.isDirectory(folder.resolve(OVERWORLD_REGIONS));
    }

    private Area loadArea(String id, Pos position, String worldName) throws IOException {
        Path folder = worldsRoot.resolve(id);
        if (!hasTerrain(folder)) throw new IOException("地形が配置されていません　" + folder);
        int converted = AnvilCompatibility.prepare(folder.resolve(OVERWORLD_REGIONS));
        if (converted > 0) System.out.printf("%s の地形 %d チャンクを zlib に変換しました。%n", id, converted);
        var loader = new AnvilLoader(folder, DimensionType.OVERWORLD.key());
        var manager = MinecraftServer.getInstanceManager();
        var instance = manager.createInstanceContainer(loader);
        try {
            requireTerrain(instance, position, id);
            return new Area(instance, position, worldName);
        } catch (RuntimeException invalid) {
            manager.unregisterInstance(instance);
            throw invalid;
        }
    }

    public boolean isBaseOrHub(Instance instance) {
        return CORE_WORLDS.stream().anyMatch(id -> area(id).instance() == instance);
    }

    public boolean contains(String id) {
        return areas.containsKey(id);
    }

    public InstanceContainer instance(String id) {
        return area(id).instance();
    }

    public Pos spawn(String id) {
        return area(id).spawn();
    }

    public String worldId(Instance instance) {
        synchronized (areas) {
            return areas.entrySet().stream().filter(area -> area.getValue().instance() == instance)
                    .map(Map.Entry::getKey).findFirst().orElse(null);
        }
    }

    public String worldIdForName(String worldName) {
        if (worldName == null) return null;
        String normalized = normalizeWorldName(worldName);
        if (areas.containsKey(normalized)) return normalized;
        synchronized (areas) {
            return areas.entrySet().stream().filter(area -> area.getValue().worldName().equals(normalized))
                    .map(Map.Entry::getKey).findFirst().orElse(null);
        }
    }

    public InstanceContainer findInstance(String worldName) {
        String id = worldIdForName(worldName);
        return id == null ? null : instance(id);
    }

    private static String normalizeWorldName(String worldName) {
        return worldName.strip().replace('\\', '/').replaceAll("/{2,}", "/")
                .replaceFirst("^\\./", "").replaceFirst("/+$", "");
    }

    public String worldName(String worldId) {
        return area(worldId).worldName();
    }

    public CompletableFuture<Void> travel(Player player, String id) {
        Area target = area(id);
        if (target.instance().equals(player.getInstance())) {
            return player.teleport(target.spawn());
        }
        return player.setInstance(target.instance(), target.spawn()).thenRun(() -> {
            if (player.getInstance() == target.instance()) player.setRespawnPoint(target.spawn());
        });
    }

    public synchronized int npcCount() {
        return (int) placements.values().stream().filter(NpcPlacement::active).count();
    }

    public synchronized int npcPlacementCount() {
        return placements.size();
    }

    /** ガイドの指定と一致する表示用NPCを、現在のワールドから優先して探す。 */
    public Entity locateNpc(Player player, String id) {
        return interactions.entrySet().stream()
                .filter(entry -> !entry.getKey().getEntityType().equals(EntityType.INTERACTION))
                .filter(entry -> entry.getKey().isActive())
                .filter(entry -> id.equals(entry.getValue().get("template").getAsString())
                        || id.equals(entry.getValue().get("id").getAsString()))
                .map(Map.Entry::getKey)
                .min(java.util.Comparator.comparingDouble(npc -> npc.getInstance() == player.getInstance()
                        ? npc.getDistanceSquared(player) : Double.POSITIVE_INFINITY))
                .orElse(null);
    }

    public JsonObject npc(Entity entity) {
        return interactions.get(entity);
    }

    public synchronized List<String> npcSelectors() {
        var selectors = new TreeSet<String>();
        for (NpcPlacement placement : placements.values()) {
            if (!placement.active()) continue;
            var definition = placement.definition();
            selectors.addAll(NpcManagement.selectors(definition.get("template").getAsString(),
                    definition.get("name").getAsString()));
            selectors.add(placement.entity().getUuid().toString());
        }
        return List.copyOf(selectors);
    }

    /** 配置データを保持しながら、/mob delete の対象となった実体だけを撤去する。 */
    public synchronized int removeNpcEntities(String selector) {
        int count = 0;
        for (var row : placements.entrySet()) {
            NpcPlacement placement = row.getValue();
            if (!placement.active()) continue;
            var definition = placement.definition();
            if (row.getKey().equalsIgnoreCase(selector) || placement.entity().getUuid().toString().equalsIgnoreCase(selector)
                    || NpcManagement.matches(selector, definition.get("template").getAsString(),
                    definition.get("name").getAsString())) {
                placement.remove();
                count++;
            }
        }
        if (count > 0) publishNpcTargets();
        return count;
    }

    /** Chunkのロードをtick外で済ませてから、ゲーム内の配置を更新する。 */
    void prepareNpcs(JsonArray definitions) {
        List<JsonObject> changed = new ArrayList<>();
        synchronized (this) {
            for (JsonElement entry : definitions) {
                var row = entry.getAsJsonObject();
                var existing = placements.get(row.get("id").getAsString());
                if (existing == null || !existing.active() || !existing.definition().equals(row)) changed.add(row);
            }
        }
        for (var row : changed) {
            prepareNpc(row.get("world_id").getAsString(), position(row), row.get("entity_type").getAsString());
        }
    }

    void prepareNpc(String worldId, Pos pos, String entityType) {
        InstanceContainer instance = instance(worldId);
        String type = npcType(entityType);
        boolean display = blockNpc(type);
        if (!display && npcEntityType(type) == null) {
            throw new IllegalArgumentException("NPC の種別が未定義です: " + type);
        }
        requireTerrain(instance, pos, worldId);
        if (display) instance.loadChunk(pos.add(0.5, 0, 0.5)).join();
    }

    /** 変更分の生成に失敗した場合は、既存の配置と入力先を維持する。 */
    synchronized void replaceNpcs(JsonArray definitions) {
        Map<String, NpcPlacement> next = new LinkedHashMap<>();
        List<NpcPlacement> created = new ArrayList<>();
        try {
            for (JsonElement entry : definitions) {
                var row = entry.getAsJsonObject();
                String id = row.get("id").getAsString();
                if (next.containsKey(id)) throw new IllegalArgumentException("NPC 配置 ID が重複しています: " + id);
                NpcPlacement existing = placements.get(id);
                if (existing != null && existing.active() && existing.definition().equals(row)) {
                    next.put(id, existing);
                    continue;
                }
                NpcPlacement replacement = spawnNpc(row, existing != null && existing.active());
                created.add(replacement);
                next.put(id, replacement);
            }
        } catch (RuntimeException failure) {
            created.forEach(NpcPlacement::remove);
            throw failure;
        }
        placements.forEach((id, placement) -> {
            if (next.get(id) != placement) placement.remove();
        });
        placements.clear();
        placements.putAll(next);
        publishNpcTargets();
    }

    private void publishNpcTargets() {
        Map<Entity, JsonObject> targets = new HashMap<>();
        for (NpcPlacement placement : placements.values()) {
            if (!placement.active()) continue;
            targets.put(placement.entity(), placement.definition());
            if (placement.hitbox() != null) targets.put(placement.hitbox(), placement.definition());
        }
        interactions = Map.copyOf(targets);
    }

    private Area area(String id) {
        Area area = areas.get(id);
        if (area == null) throw new IllegalArgumentException("未対応のワールドです: " + id);
        return area;
    }

    private static Pos position(JsonObject json) {
        return new Pos(json.get("x").getAsDouble(), json.get("y").getAsDouble(),
                json.get("z").getAsDouble(), json.get("yaw").getAsFloat(), json.get("pitch").getAsFloat());
    }

    private static void requireTerrain(InstanceContainer instance, Pos position, String id) {
        Chunk chunk = instance.loadChunk(position).join();
        if (chunk.getSections().stream().allMatch(section -> section.blockPalette().isEmpty())) {
            throw new IllegalStateException("配置先の地形チャンクが空です: " + id + " " + position);
        }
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

    private NpcPlacement spawnNpc(JsonObject npc, boolean replacingActive) {
        String id = npc.get("id").getAsString();
        InstanceContainer instance = instance(npc.get("world_id").getAsString());
        Pos pos = position(npc);
        String type = npcType(npc.get("entity_type").getAsString());
        UUID uuid = replacingActive ? UUID.randomUUID()
                : UUID.nameUUIDFromBytes(("astralrecord:npc:" + id).getBytes(StandardCharsets.UTF_8));
        Entity entity;
        Entity hitbox = null;
        if (blockNpc(type)) {
            entity = new Entity(EntityType.BLOCK_DISPLAY, uuid);
            ((BlockDisplayMeta) entity.getEntityMeta()).setBlockState(
                    type.equals("chest") ? Block.CHEST : Block.BLAST_FURNACE);
            hitbox = new Entity(EntityType.INTERACTION);
            InteractionMeta meta = (InteractionMeta) hitbox.getEntityMeta();
            meta.setWidth(1);
            meta.setHeight(1);
            hitbox.setHasPhysics(false);
            hitbox.setNoGravity(true);
        } else {
            EntityType kind = npcEntityType(type);
            if (kind == null) throw new IllegalArgumentException("NPC の種別が未定義です: " + type + " (" + id + ")");
            LivingEntity living = new LivingEntity(kind, uuid);
            living.setInvulnerable(true);
            if (living.getEntityMeta() instanceof MobMeta mob) mob.setNoAi(true);
            if (living.getEntityMeta() instanceof MannequinMeta mannequin) {
                mannequin.setImmovable(true);
                mannequin.setDescription(null);
            }
            entity = living;
        }
        String name = npc.get("name").getAsString().replace('§', '&');
        entity.set(DataComponents.CUSTOM_NAME, LegacyComponentSerializer.legacyAmpersand().deserialize(name));
        entity.setCustomNameVisible(true);
        entity.setHasPhysics(false);
        entity.setNoGravity(true);
        entity.setSilent(true);
        var placement = new NpcPlacement(npc, entity, hitbox);
        try {
            attachNpcEntity(entity, instance, pos, id);
            if (hitbox != null) attachNpcEntity(hitbox, instance, pos.add(0.5, 0, 0.5), id);
            return placement;
        } catch (RuntimeException failure) {
            placement.remove();
            throw failure;
        }
    }

    private static void attachNpcEntity(Entity entity, InstanceContainer instance, Pos pos, String id) {
        Chunk chunk = instance.getChunkAt(pos);
        if (chunk == null || !chunk.isLoaded()) throw new IllegalStateException("NPC の配置先を読み込めません: " + id);
        entity.setInstance(instance, pos).join();
        if (entity.getInstance() != instance || !entity.isActive()) throw new IllegalStateException("NPC を配置できません: " + id);
    }
}
