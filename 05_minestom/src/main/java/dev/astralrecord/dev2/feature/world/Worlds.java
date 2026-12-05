package dev.astralrecord.dev2.feature.world;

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
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.MinecraftServer;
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
    private final Map<String, Entity> placements = new HashMap<>();
    private final Map<Entity, JsonObject> interactions = new HashMap<>();

    private record Area(InstanceContainer instance, Pos spawn) {}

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
            areas.put(id, loadArea(id, position(world)));
        }
        if (!areas.keySet().equals(expected)) {
            throw new IllegalStateException("起動に必要なワールドの定義が不足しています: " + areas.keySet());
        }
        for (JsonElement entry : bootstrap.getAsJsonArray("npcs")) {
            place(entry.getAsJsonObject());
        }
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
        areas.put(id, loadArea(id, position));
    }

    private static boolean hasTerrain(Path folder) {
        return Files.isRegularFile(folder.resolve("level.dat"))
                && Files.isDirectory(folder.resolve(OVERWORLD_REGIONS));
    }

    private Area loadArea(String id, Pos position) throws IOException {
        Path folder = worldsRoot.resolve(id);
        if (!hasTerrain(folder)) throw new IOException("地形が配置されていません　" + folder);
        int converted = AnvilCompatibility.prepare(folder.resolve(OVERWORLD_REGIONS));
        if (converted > 0) System.out.printf("%s の地形 %d チャンクを zlib に変換しました。%n", id, converted);
        var loader = new AnvilLoader(folder, DimensionType.OVERWORLD.key());
        var manager = MinecraftServer.getInstanceManager();
        var instance = manager.createInstanceContainer(loader);
        try {
            requireTerrain(instance, position, id);
            return new Area(instance, position);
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

    public CompletableFuture<Void> travel(Player player, String id) {
        Area target = area(id);
        if (target.instance().equals(player.getInstance())) {
            return player.teleport(target.spawn());
        }
        return player.setInstance(target.instance(), target.spawn()).thenRun(() -> {
            if (player.getInstance() == target.instance()) player.setRespawnPoint(target.spawn());
        });
    }

    public int npcCount() {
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

    private void place(JsonObject npc) {
        String id = npc.get("id").getAsString();
        if (placements.containsKey(id)) throw new IllegalArgumentException("NPC 配置 ID が重複しています: " + id);
        InstanceContainer instance = instance(npc.get("world_id").getAsString());
        Pos pos = position(npc);
        requireTerrain(instance, pos, id);
        String type = npc.get("entity_type").getAsString().toLowerCase(Locale.ROOT);
        if (type.startsWith("minecraft:")) type = type.substring("minecraft:".length());
        UUID uuid = UUID.nameUUIDFromBytes(("astralrecord:npc:" + id).getBytes(StandardCharsets.UTF_8));
        Entity entity;
        if (type.equals("chest") || type.equals("blast_furnace")) {
            entity = new Entity(EntityType.BLOCK_DISPLAY, uuid);
            ((BlockDisplayMeta) entity.getEntityMeta()).setBlockState(
                    type.equals("chest") ? Block.CHEST : Block.BLAST_FURNACE);
            Entity hitbox = new Entity(EntityType.INTERACTION);
            InteractionMeta meta = (InteractionMeta) hitbox.getEntityMeta();
            meta.setWidth(1);
            meta.setHeight(1);
            hitbox.setHasPhysics(false);
            hitbox.setNoGravity(true);
            hitbox.setInstance(instance, pos.add(0.5, 0, 0.5)).join();
            interactions.put(hitbox, npc);
        } else {
            EntityType kind = type.equals("player") ? EntityType.MANNEQUIN : EntityType.fromKey("minecraft:" + type);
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
        entity.setCustomName(LegacyComponentSerializer.legacyAmpersand().deserialize(name));
        entity.setCustomNameVisible(true);
        entity.setHasPhysics(false);
        entity.setNoGravity(true);
        entity.setSilent(true);
        entity.setInstance(instance, pos).join();
        if (entity.getInstance() != instance || !entity.isActive()) {
            throw new IllegalStateException("NPC を配置できません: " + id);
        }
        placements.put(id, entity);
        interactions.put(entity, npc);
    }
}
