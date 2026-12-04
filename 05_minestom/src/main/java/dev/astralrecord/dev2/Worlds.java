package dev.astralrecord.dev2;

import com.google.gson.JsonElement;
import net.jpountz.lz4.LZ4BlockInputStream;
import net.jpountz.lz4.LZ4Factory;
import net.jpountz.xxhash.XXHashFactory;
import com.google.gson.JsonObject;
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
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.instance.block.Block;
import net.minestom.server.world.DimensionType;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

final class Worlds {
    static final String FIRST_WORLD = "starlit_nox";
    static final java.util.List<String> WORLD_NAMES = java.util.List.of(FIRST_WORLD,"skill_tree","skyhaven_isle");
    private static final Set<String> AREAS = Set.copyOf(WORLD_NAMES);
    private final Map<String, Area> areas = new HashMap<>();
    private final Map<String, Entity> placements = new HashMap<>();
    private final Map<Entity, JsonObject> interactions = new HashMap<>();

    private record Area(InstanceContainer instance, Pos spawn) {}

    Worlds(Path worldsRoot, JsonObject bootstrap) throws IOException {
        for (JsonElement entry : bootstrap.getAsJsonArray("worlds")) {
            JsonObject world = entry.getAsJsonObject();
            String id = world.get("id").getAsString();
            if (!AREAS.contains(id) || areas.containsKey(id)) {
                throw new IllegalArgumentException("未対応または重複したワールド ID: " + id);
            }
            Path folder = worldsRoot.resolve(id);
            if (!Files.isRegularFile(folder.resolve("level.dat"))
                    || !Files.isDirectory(folder.resolve("dimensions/minecraft/overworld/region"))) {
                throw new IllegalStateException("地形が配置されていません: " + folder);
            }
            int converted = AnvilCompatibility.prepare(folder.resolve("dimensions/minecraft/overworld/region"));
            if (converted > 0) System.out.printf("%s: 地形 %d チャンクを zlib に変換しました。%n", id, converted);
            AnvilLoader loader = new AnvilLoader(folder, DimensionType.OVERWORLD.key());
            InstanceContainer instance = MinecraftServer.getInstanceManager().createInstanceContainer(loader);
            Pos spawn = position(world);
            requireTerrain(instance, spawn, id);
            areas.put(id, new Area(instance, spawn));
        }
        if (!areas.keySet().equals(AREAS)) {
            throw new IllegalStateException("起動に必要なワールドの定義が不足しています: " + areas.keySet());
        }
        for (JsonElement entry : bootstrap.getAsJsonArray("npcs")) {
            place(entry.getAsJsonObject());
        }
    }

    boolean contains(String id) {
        return areas.containsKey(id);
    }

    InstanceContainer instance(String id) {
        return area(id).instance();
    }

    Pos spawn(String id) {
        return area(id).spawn();
    }

    CompletableFuture<Void> travel(Player player, String id) {
        Area target = area(id);
        if (target.instance().equals(player.getInstance())) {
            return player.teleport(target.spawn());
        }
        return player.setInstance(target.instance(), target.spawn());
    }

    int npcCount() {
        return placements.size();
    }

    JsonObject npc(Entity entity) {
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

/** Minestom の AnvilLoader で読めるよう、ステージ内のチャンクの圧縮方式だけを変換する。 */
final class AnvilCompatibility {
    private static final int SECTOR = 4096;

    static int prepare(Path directory) throws IOException {
        int converted = 0;
        try (var regions = Files.newDirectoryStream(directory, "r.*.*.mca")) {
            for (Path region : regions) converted += normalize(region);
        }
        return converted;
    }

    private static int normalize(Path path) throws IOException {
        byte[] source = Files.readAllBytes(path);
        if (source.length == 0) return 0; // 未生成領域のプレースホルダー
        if (source.length < 2 * SECTOR) throw new IOException("Anvil ヘッダーが不完全です: " + path);
        ByteBuffer buffer = ByteBuffer.wrap(source);
        Map<Integer, Integer> pending = new java.util.LinkedHashMap<>();
        for (int slot = 0; slot < 1024; slot++) {
            int location = buffer.getInt(slot * 4);
            if (location == 0) continue;
            long offset = (location >>> 8) * (long) SECTOR;
            long capacity = (location & 255) * (long) SECTOR;
            if (offset < SECTOR * 2 || offset + 5 > source.length || capacity == 0)
                throw new IOException("不正な Anvil オフセット: " + path + " #" + slot);
            int start = Math.toIntExact(offset);
            int length = buffer.getInt(start);
            if (length < 1 || length + 4L > capacity || offset + 4 + length > source.length)
                throw new IOException("不正な Anvil ペイロード長: " + path + " #" + slot);
            int flag = Byte.toUnsignedInt(source[start + 4]);
            int codec = flag & 127;
            if (codec < 1 || codec > 4)
                throw new IOException("未対応の Anvil 圧縮 " + codec + ": " + path + " #" + slot);
            if (codec == 4 || (flag & 128) != 0) pending.put(slot, start);
        }
        if (pending.isEmpty()) return 0;

        Path temp = Files.createTempFile(path.getParent(), path.getFileName() + ".", ".tmp");
        try {
            Files.copy(path, temp, StandardCopyOption.REPLACE_EXISTING);
            try (RandomAccessFile result = new RandomAccessFile(temp.toFile(), "rw")) {
                for (var entry : pending.entrySet()) {
                    int slot = entry.getKey();
                    int offset = entry.getValue();
                    int length = buffer.getInt(offset);
                    int flag = Byte.toUnsignedInt(source[offset + 4]);
                    byte[] compressed = (flag & 128) == 0
                            ? Arrays.copyOfRange(source, offset + 5, offset + 4 + length)
                            : Files.readAllBytes(externalChunk(path, slot));
                    byte[] nbt;
                    try (InputStream input = decode(compressed, flag & 127)) {
                        nbt = input.readAllBytes();
                    }
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    try (var compressor = new DeflaterOutputStream(out)) {
                        compressor.write(nbt);
                    }
                    writeAndVerify(result, slot, nbt, out.toByteArray(), path);
                }
                result.getFD().sync();
            }
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
        return pending.size();
    }

    private static InputStream decode(byte[] payload, int codec) throws IOException {
        var in = new ByteArrayInputStream(payload);
        return switch (codec) {
            case 1 -> new GZIPInputStream(in);
            case 2 -> new InflaterInputStream(in);
            case 3 -> in;
            // Pumpkin は空の終端ブロックを省く。途中で切れたブロックとチェックサムは検証する。
            case 4 -> LZ4BlockInputStream.newBuilder()
                    .withStopOnEmptyBlock(false)
                    .withDecompressor(LZ4Factory.safeInstance().safeDecompressor())
                    .withChecksum(XXHashFactory.safeInstance().newStreamingHash32(0x9747b28c).asChecksum())
                    .build(in);
            default -> throw new IOException("未対応の Anvil 圧縮: " + codec);
        };
    }

    private static Path externalChunk(Path region, int slot) {
        String[] coordinates = region.getFileName().toString().split("\\.");
        int x = Integer.parseInt(coordinates[1]) * 32 + slot % 32;
        int z = Integer.parseInt(coordinates[2]) * 32 + slot / 32;
        return region.resolveSibling("c." + x + "." + z + ".mcc");
    }

    private static void writeAndVerify(RandomAccessFile result, int slot, byte[] nbt,
                                       byte[] encoded, Path path) throws IOException {
        int sectors = Math.ceilDiv(encoded.length + 5, SECTOR);
        long next = Math.ceilDiv(result.length(), SECTOR);
        if (sectors > 255 || next > 0x7fffffL)
            throw new IOException("Minestom の Anvil 範囲に収まりません: " + path + " #" + slot);

        // 旧セクターは参照先を切り替えるまで保存する。同じファイル上の他のチャンクもそのまま残る。
        long start = next * SECTOR;
        result.setLength((next + sectors) * SECTOR);
        result.seek(start);
        result.writeInt(encoded.length + 1);
        result.writeByte(2);
        result.write(encoded);
        result.seek(start + 5);
        byte[] persisted = new byte[encoded.length];
        result.readFully(persisted);
        try (InputStream check = decode(persisted, 2)) {
            if (!Arrays.equals(nbt, check.readAllBytes())) {
                throw new IOException("変換前後の地形 NBT が不一致です: " + path + " #" + slot);
            }
        }
        result.seek(slot * 4L);
        result.writeInt(((int) next << 8) | sectors);
    }
}
