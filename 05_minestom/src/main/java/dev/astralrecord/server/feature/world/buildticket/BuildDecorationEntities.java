package dev.astralrecord.server.feature.world.buildticket;

import dev.astralrecord.server.ServerExceptions;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.BinaryTagIO;
import net.kyori.adventure.nbt.BinaryTagTypes;
import net.kyori.adventure.nbt.ByteBinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.DoubleBinaryTag;
import net.kyori.adventure.nbt.FloatBinaryTag;
import net.kyori.adventure.nbt.IntArrayBinaryTag;
import net.kyori.adventure.nbt.IntBinaryTag;
import net.kyori.adventure.nbt.ListBinaryTag;
import net.kyori.adventure.nbt.NumberBinaryTag;
import net.kyori.adventure.nbt.StringBinaryTag;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.adventure.serializer.nbt.NbtComponentSerializer;
import net.minestom.server.color.DyeColor;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.metadata.EntityMeta;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.entity.metadata.other.ArmorStandMeta;
import net.minestom.server.entity.metadata.other.CushionMeta;
import net.minestom.server.entity.metadata.other.HangingMeta;
import net.minestom.server.entity.metadata.other.ItemFrameMeta;
import net.minestom.server.entity.metadata.other.PaintingMeta;
import net.minestom.server.entity.metadata.other.PaintingVariant;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.registry.RegistryKey;
import net.minestom.server.tag.Tag;
import net.minestom.server.utils.Direction;
import net.minestom.server.utils.Rotation;

/**
 * 建築チケット・テンポラリワールドで扱う装飾エンティティ（クッション・防具立て・額縁・絵画・ディスプレイ）の
 * NBT シリアライズ、Minestom EntityMeta 復元、およびワールドフォルダ内永続化を担う。
 */
public final class BuildDecorationEntities {
    private static final System.Logger LOGGER = System.getLogger(BuildDecorationEntities.class.getName());
    public static final String FILE_NAME = "astral-build-entities.nbt";
    private static final long MAX_FILE_NBT_BYTES = 32L * 1024 * 1024;
    static final Tag<Byte> BUILD_DECOR_TAG = Tag.Byte("astral_build_decor");
    static final Tag<BinaryTag> BUILD_DECOR_NBT_TAG = Tag.NBT("astral_build_decor_nbt");
    static final Tag<BinaryTag> BUILD_DECOR_EXACT_POS_TAG = Tag.NBT("astral_build_decor_exact_pos");
    private static final ConcurrentHashMap<Path, Object> FILE_LOCKS = new ConcurrentHashMap<>();

    /** 建築チケット・永続化の対象とする装飾エンティティ種別。 */
    public static final Set<String> ALLOWED_DECORATION_ENTITIES = Set.of(
            "minecraft:cushion",
            "minecraft:item_frame",
            "minecraft:glow_item_frame",
            "minecraft:painting",
            "minecraft:armor_stand",
            "minecraft:block_display",
            "minecraft:item_display",
            "minecraft:text_display"
    );

    /** 通常ワールドで未タグでも安全にバニラ建築装飾として扱える種別（サーバー管理の演出用 Display/ArmorStand 誤削除防止）。 */
    private static final Set<String> UNTAGGED_SAFE_DECORATIONS = Set.of(
            "minecraft:cushion",
            "minecraft:item_frame",
            "minecraft:glow_item_frame",
            "minecraft:painting"
    );

    private static final Set<String> TRANSIENT_NBT_KEYS = Set.of(
            "UUID", "UUIDMost", "UUIDLeast", "Pos", "Motion", "OnGround", "FallDistance", "PortalCooldown", "Dimension"
    );

    private BuildDecorationEntities() {}

    public static boolean isManagedBuildDecoration(Entity entity, boolean isTemporaryWorld) {
        if (entity == null) return false;
        String id = entity.getEntityType().name();
        if (!ALLOWED_DECORATION_ENTITIES.contains(id)) return false;
        if (isTemporaryWorld) return true;
        return entity.hasTag(BUILD_DECOR_TAG) || UNTAGGED_SAFE_DECORATIONS.contains(id);
    }

    /** Entity を Sponge Schematic v3 の Entities 要素（origin 相対座標＋フル Data NBT）へ変換する。 */
    public static CompoundBinaryTag toSchematicEntityTag(Entity entity, int originX, int originY, int originZ) {
        Pos pos = resolveExactPos(entity);
        String id = entity.getEntityType().name();
        CompoundBinaryTag stored = entity.getTag(BUILD_DECOR_NBT_TAG) instanceof CompoundBinaryTag tag
                ? tag
                : CompoundBinaryTag.empty();
        CompoundBinaryTag enriched = enrichNbtFromEntity(entity, stored, pos);
        CompoundBinaryTag relativeData = relativizeDataNbt(enriched, id, pos, originX, originY, originZ);

        return CompoundBinaryTag.builder()
                .putString("Id", id)
                .put("Pos", ListBinaryTag.listBinaryTag(BinaryTagTypes.DOUBLE, List.of(
                        DoubleBinaryTag.doubleBinaryTag(pos.x() - originX),
                        DoubleBinaryTag.doubleBinaryTag(pos.y() - originY),
                        DoubleBinaryTag.doubleBinaryTag(pos.z() - originZ))))
                .put("Rotation", ListBinaryTag.listBinaryTag(BinaryTagTypes.FLOAT, List.of(
                        FloatBinaryTag.floatBinaryTag(pos.yaw()),
                        FloatBinaryTag.floatBinaryTag(pos.pitch()))))
                .put("Data", relativeData)
                .build();
    }

    /** Sponge Schematic v3 の Entities 要素から Minestom 装飾エンティティを復元・スポーンする。 */
    public static Entity spawnFromSchematicEntityTag(
            Instance instance, CompoundBinaryTag eTag, int originX, int originY, int originZ) {
        String id = eTag.getString("Id");
        if (id.isEmpty()) {
            CompoundBinaryTag dataFallback = eTag.get("Data") instanceof CompoundBinaryTag d ? d : CompoundBinaryTag.empty();
            id = dataFallback.getString("id");
        }
        if (!ALLOWED_DECORATION_ENTITIES.contains(id)) return null;
        EntityType type = EntityType.fromKey(id);
        if (type == null) return null;

        ListBinaryTag posTag = eTag.getList("Pos", BinaryTagTypes.DOUBLE);
        if (posTag.size() != 3) return null;
        double ex = originX + posTag.getDouble(0);
        double ey = originY + posTag.getDouble(1);
        double ez = originZ + posTag.getDouble(2);

        CompoundBinaryTag rawData = eTag.get("Data") instanceof CompoundBinaryTag d ? d : CompoundBinaryTag.empty();
        float yaw = 0f;
        float pitch = 0f;
        ListBinaryTag rotTag = eTag.getList("Rotation", BinaryTagTypes.FLOAT);
        if (rotTag.size() != 2) {
            rotTag = rawData.getList("Rotation", BinaryTagTypes.FLOAT);
        }
        if (rotTag.size() == 2) {
            yaw = rotTag.getFloat(0);
            pitch = rotTag.getFloat(1);
        }

        CompoundBinaryTag absoluteData = absolutizeDataNbt(rawData, id, ex, ey, ez, yaw, pitch, originX, originY, originZ);
        Entity entity = type == EntityType.ARMOR_STAND ? new LivingEntity(type) : new Entity(type);
        entity.setTag(BUILD_DECOR_TAG, (byte) 1);
        entity.setTag(BUILD_DECOR_NBT_TAG, absoluteData);
        entity.setTag(BUILD_DECOR_EXACT_POS_TAG, ListBinaryTag.listBinaryTag(BinaryTagTypes.DOUBLE, List.of(
                DoubleBinaryTag.doubleBinaryTag(ex),
                DoubleBinaryTag.doubleBinaryTag(ey),
                DoubleBinaryTag.doubleBinaryTag(ez))));
        entity.setNoGravity(true);
        entity.setHasPhysics(false);
        applyDataToEntity(entity, absoluteData);

        // バニラ絵画の SpawnEntityPacket はアンカー block_pos を基準にするため、複数ブロック絵画の 1 ブロックズレを防ぐ
        Pos spawnPos = resolveMinestomSpawnPos(type, absoluteData, ex, ey, ez, yaw, pitch);
        ServerExceptions.observe("BuildDecorationEntities#spawnFromSchematicEntityTag",
                entity.setInstance(instance, spawnPos));
        return entity;
    }

    /** tick スレッド上でワールド内の装飾エンティティ NBT スナップショットを収集する（未反映スポーン分も含める）。 */
    public static List<BinaryTag> collectWorldDecorations(
            Instance instance, boolean isTemporaryWorld, List<Entity> additionalEntities) {
        List<BinaryTag> entries = new ArrayList<>();
        if (instance == null) return entries;
        Map<Entity, Boolean> seen = new IdentityHashMap<>();
        for (Entity entity : instance.getEntities()) {
            if (entity.isRemoved() || !isManagedBuildDecoration(entity, isTemporaryWorld)) continue;
            seen.put(entity, Boolean.TRUE);
            entries.add(toSchematicEntityTag(entity, 0, 0, 0));
        }
        if (additionalEntities != null) {
            for (Entity entity : additionalEntities) {
                if (entity == null || entity.isRemoved() || seen.containsKey(entity)) continue;
                if (!isManagedBuildDecoration(entity, isTemporaryWorld)) continue;
                seen.put(entity, Boolean.TRUE);
                entries.add(toSchematicEntityTag(entity, 0, 0, 0));
            }
        }
        return entries;
    }

    /** tick スレッドから呼び出し、スナップショット収集のみ同期で行いディスク書き出しは仮想スレッドへ逃がす。 */
    public static void saveWorldDecorationsAsync(
            Path worldFolder, Instance instance, boolean isTemporaryWorld, List<Entity> additionalEntities) {
        if (worldFolder == null || instance == null) return;
        List<BinaryTag> snapshot = collectWorldDecorations(instance, isTemporaryWorld, additionalEntities);
        Thread.startVirtualThread(() -> {
            try {
                writeDecorationsFile(worldFolder, snapshot);
            } catch (IOException ex) {
                ServerExceptions.report("BuildDecorationEntities#saveWorldDecorationsAsync:" + worldFolder, ex);
            }
        });
    }

    /** 収集済みの装飾スナップショットをワールドフォルダ直下の専用 NBT ファイルへ原子的に書き出す。 */
    public static void writeDecorationsFile(Path worldFolder, List<BinaryTag> entries) throws IOException {
        if (worldFolder == null) return;
        Path normalized = worldFolder.toAbsolutePath().normalize();
        Object lock = FILE_LOCKS.computeIfAbsent(normalized, ignored -> new Object());
        synchronized (lock) {
            Path target = normalized.resolve(FILE_NAME);
            if (entries == null || entries.isEmpty()) {
                Files.deleteIfExists(target);
                return;
            }
            Files.createDirectories(normalized);
            CompoundBinaryTag root = CompoundBinaryTag.builder()
                    .putInt("Version", 1)
                    .putInt("DataVersion", SpongeSchematicCodec.DATA_VERSION_26_3)
                    .put("Entities", ListBinaryTag.listBinaryTag(BinaryTagTypes.COMPOUND, entries))
                    .build();
            Path tmp = Files.createTempFile(normalized, FILE_NAME + ".", ".tmp");
            try {
                BinaryTagIO.writer().write(root, tmp, BinaryTagIO.Compression.GZIP);
                moveReplacing(tmp, target);
            } finally {
                Files.deleteIfExists(tmp);
            }
        }
    }

    /** ワールドフォルダに保存された建築装飾エンティティ NBT を読み込み復元する。 */
    public static int loadWorldDecorations(Path worldFolder, Instance instance) {
        if (worldFolder == null || instance == null) return 0;
        Path file = worldFolder.resolve(FILE_NAME);
        if (!Files.isRegularFile(file)) return 0;
        try {
            CompoundBinaryTag root = BinaryTagIO.reader(MAX_FILE_NBT_BYTES).read(file, BinaryTagIO.Compression.GZIP);
            ListBinaryTag list = root.getList("Entities", BinaryTagTypes.COMPOUND);
            int restored = 0;
            for (int i = 0; i < list.size(); i++) {
                Entity spawned = spawnFromSchematicEntityTag(instance, list.getCompound(i), 0, 0, 0);
                if (spawned != null) restored++;
            }
            return restored;
        } catch (IOException | RuntimeException ex) {
            ServerExceptions.report("BuildDecorationEntities#loadWorldDecorations:" + file, ex);
            return 0;
        }
    }

    private static void moveReplacing(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static Pos resolveExactPos(Entity entity) {
        Pos current = entity.getPosition();
        if (entity.getTag(BUILD_DECOR_EXACT_POS_TAG) instanceof ListBinaryTag list && list.size() == 3) {
            return new Pos(list.getDouble(0), list.getDouble(1), list.getDouble(2), current.yaw(), current.pitch());
        }
        return current;
    }

    private static Pos resolveMinestomSpawnPos(
            EntityType type, CompoundBinaryTag absoluteData,
            double ex, double ey, double ez, float yaw, float pitch) {
        if (type == EntityType.PAINTING) {
            if (absoluteData.get("block_pos") instanceof IntArrayBinaryTag arr && arr.value().length == 3) {
                int[] v = arr.value();
                return new Pos(v[0], v[1], v[2], yaw, pitch);
            }
            if (absoluteData.get("TileX") instanceof NumberBinaryTag tx
                    && absoluteData.get("TileY") instanceof NumberBinaryTag ty
                    && absoluteData.get("TileZ") instanceof NumberBinaryTag tz) {
                return new Pos(tx.intValue(), ty.intValue(), tz.intValue(), yaw, pitch);
            }
        }
        return new Pos(ex, ey, ez, yaw, pitch);
    }

    private static CompoundBinaryTag enrichNbtFromEntity(Entity entity, CompoundBinaryTag base, Pos pos) {
        CompoundBinaryTag.Builder builder = CompoundBinaryTag.builder();
        for (String key : base.keySet()) {
            if (TRANSIENT_NBT_KEYS.contains(key)) continue;
            BinaryTag value = base.get(key);
            if (value != null) builder.put(key, value);
        }
        builder.putString("id", entity.getEntityType().name());
        builder.put("Rotation", ListBinaryTag.listBinaryTag(BinaryTagTypes.FLOAT, List.of(
                FloatBinaryTag.floatBinaryTag(pos.yaw()),
                FloatBinaryTag.floatBinaryTag(pos.pitch()))));

        EntityMeta meta = entity.getEntityMeta();
        if (meta instanceof CushionMeta cushion && !base.keySet().contains("color")) {
            DyeColor color = cushion.getColor();
            if (color != null) {
                builder.putString("color", color.name().toLowerCase(Locale.ROOT));
            }
        } else if (meta instanceof ItemFrameMeta frame) {
            if (!base.keySet().contains("Item") && !frame.getItem().isAir()) {
                builder.put("Item", frame.getItem().toItemNBT());
            }
            if (!base.keySet().contains("ItemRotation")) {
                builder.putByte("ItemRotation", (byte) frame.getRotation().ordinal());
            }
            if (!base.keySet().contains("Facing") && !base.keySet().contains("facing") && frame.getDirection() != null) {
                builder.putByte("Facing", (byte) directionToFacingByte(frame.getDirection()));
            }
        } else if (meta instanceof PaintingMeta painting) {
            if (!base.keySet().contains("facing") && !base.keySet().contains("Facing") && painting.getDirection() != null) {
                builder.putByte("facing", (byte) directionToHorizontalByte(painting.getDirection()));
            }
        } else if (meta instanceof ArmorStandMeta stand) {
            if (!base.keySet().contains("Small") && stand.isSmall()) builder.putByte("Small", (byte) 1);
            if (!base.keySet().contains("ShowArms") && stand.isHasArms()) builder.putByte("ShowArms", (byte) 1);
            if (!base.keySet().contains("NoBasePlate") && stand.isHasNoBasePlate()) builder.putByte("NoBasePlate", (byte) 1);
            if (!base.keySet().contains("Marker") && stand.isMarker()) builder.putByte("Marker", (byte) 1);
        }
        return builder.build();
    }

    private static CompoundBinaryTag relativizeDataNbt(
            CompoundBinaryTag data, String entityId, Pos worldPos, int originX, int originY, int originZ) {
        CompoundBinaryTag.Builder builder = CompoundBinaryTag.builder();
        boolean hasBlockPos = false;
        for (String key : data.keySet()) {
            if (TRANSIENT_NBT_KEYS.contains(key)) continue;
            BinaryTag val = data.get(key);
            if (val == null) continue;
            if ("block_pos".equals(key) && val instanceof IntArrayBinaryTag arr && arr.value().length == 3) {
                int[] v = arr.value();
                builder.put("block_pos", IntArrayBinaryTag.intArrayBinaryTag(v[0] - originX, v[1] - originY, v[2] - originZ));
                hasBlockPos = true;
            } else if ("TileX".equals(key) && val instanceof NumberBinaryTag n) {
                builder.putInt("TileX", n.intValue() - originX);
                hasBlockPos = true;
            } else if ("TileY".equals(key) && val instanceof NumberBinaryTag n) {
                builder.putInt("TileY", n.intValue() - originY);
            } else if ("TileZ".equals(key) && val instanceof NumberBinaryTag n) {
                builder.putInt("TileZ", n.intValue() - originZ);
            } else {
                builder.put(key, val);
            }
        }
        if (!hasBlockPos && isBlockAttachedEntity(entityId)) {
            int bx = (int) Math.floor(worldPos.x()) - originX;
            int by = (int) Math.floor(worldPos.y()) - originY;
            int bz = (int) Math.floor(worldPos.z()) - originZ;
            builder.put("block_pos", IntArrayBinaryTag.intArrayBinaryTag(bx, by, bz));
        }
        return builder.build();
    }

    private static CompoundBinaryTag absolutizeDataNbt(
            CompoundBinaryTag data, String entityId,
            double worldX, double worldY, double worldZ, float yaw, float pitch,
            int originX, int originY, int originZ) {
        CompoundBinaryTag.Builder builder = CompoundBinaryTag.builder();
        boolean hasBlockPos = false;
        for (String key : data.keySet()) {
            if (TRANSIENT_NBT_KEYS.contains(key)) continue;
            BinaryTag val = data.get(key);
            if (val == null) continue;
            if ("block_pos".equals(key) && val instanceof IntArrayBinaryTag arr && arr.value().length == 3) {
                int[] v = arr.value();
                builder.put("block_pos", IntArrayBinaryTag.intArrayBinaryTag(v[0] + originX, v[1] + originY, v[2] + originZ));
                hasBlockPos = true;
            } else if ("TileX".equals(key) && val instanceof NumberBinaryTag n) {
                builder.putInt("TileX", n.intValue() + originX);
                hasBlockPos = true;
            } else if ("TileY".equals(key) && val instanceof NumberBinaryTag n) {
                builder.putInt("TileY", n.intValue() + originY);
            } else if ("TileZ".equals(key) && val instanceof NumberBinaryTag n) {
                builder.putInt("TileZ", n.intValue() + originZ);
            } else {
                builder.put(key, val);
            }
        }
        if (!hasBlockPos && isBlockAttachedEntity(entityId)) {
            builder.put("block_pos", IntArrayBinaryTag.intArrayBinaryTag(
                    (int) Math.floor(worldX), (int) Math.floor(worldY), (int) Math.floor(worldZ)));
        }
        builder.putString("id", entityId);
        builder.put("Rotation", ListBinaryTag.listBinaryTag(BinaryTagTypes.FLOAT, List.of(
                FloatBinaryTag.floatBinaryTag(yaw), FloatBinaryTag.floatBinaryTag(pitch))));
        return builder.build();
    }

    private static boolean isBlockAttachedEntity(String id) {
        return "minecraft:cushion".equals(id)
                || "minecraft:item_frame".equals(id)
                || "minecraft:glow_item_frame".equals(id)
                || "minecraft:painting".equals(id);
    }

    private static void applyDataToEntity(Entity entity, CompoundBinaryTag data) {
        if (data == null || data.keySet().isEmpty()) return;
        EntityMeta meta = entity.getEntityMeta();
        meta.setNotifyAboutChanges(false);
        try {
            if (getBool(data, "Invisible")) meta.setInvisible(true);
            if (getBool(data, "Silent")) meta.setSilent(true);
            if (getBool(data, "Glowing")) meta.setHasGlowingEffect(true);
            if (getBool(data, "CustomNameVisible")) meta.setCustomNameVisible(true);
            Component customName = readComponent(data.get("CustomName"));
            if (customName != null) meta.setCustomName(customName);

            if (meta instanceof CushionMeta cushion) {
                applyCushion(cushion, data);
            } else if (meta instanceof ArmorStandMeta stand) {
                applyArmorStand(entity, stand, data);
            } else if (meta instanceof ItemFrameMeta frame) {
                applyItemFrame(frame, data);
            } else if (meta instanceof PaintingMeta painting) {
                applyPainting(painting, data);
            } else if (meta instanceof AbstractDisplayMeta display) {
                applyDisplay(display, data);
            }
        } catch (RuntimeException ex) {
            LOGGER.log(System.Logger.Level.WARNING,
                    "装飾エンティティ (" + entity.getEntityType().name() + ") の NBT 適用中に一部項目をスキップしました: " + ex.getMessage());
        } finally {
            meta.setNotifyAboutChanges(true);
        }
    }

    private static void applyCushion(CushionMeta cushion, CompoundBinaryTag data) {
        BinaryTag colorTag = data.get("color");
        if (colorTag == null) colorTag = data.get("Color");
        DyeColor parsed = parseDyeColor(colorTag);
        if (parsed != null) {
            cushion.setColor(parsed);
        }
    }

    private static void applyArmorStand(Entity entity, ArmorStandMeta stand, CompoundBinaryTag data) {
        if (getBool(data, "Small")) stand.setSmall(true);
        if (getBool(data, "ShowArms")) stand.setHasArms(true);
        if (getBool(data, "NoBasePlate")) stand.setHasNoBasePlate(true);
        if (getBool(data, "Marker")) stand.setMarker(true);

        if (data.get("Pose") instanceof CompoundBinaryTag pose) {
            Vec head = readVec3(pose.get("Head"));
            if (head != null) stand.setHeadRotation(head);
            Vec body = readVec3(pose.get("Body"));
            if (body != null) stand.setBodyRotation(body);
            Vec leftArm = readVec3(pose.get("LeftArm"));
            if (leftArm != null) stand.setLeftArmRotation(leftArm);
            Vec rightArm = readVec3(pose.get("RightArm"));
            if (rightArm != null) stand.setRightArmRotation(rightArm);
            Vec leftLeg = readVec3(pose.get("LeftLeg"));
            if (leftLeg != null) stand.setLeftLegRotation(leftLeg);
            Vec rightLeg = readVec3(pose.get("RightLeg"));
            if (rightLeg != null) stand.setRightLegRotation(rightLeg);
        }

        if (entity instanceof LivingEntity living) {
            // MC 1.21.5+ / 26.x の equipment コンパウンド形式
            if (data.get("equipment") instanceof CompoundBinaryTag eq) {
                setEquipmentFromTag(living, EquipmentSlot.HELMET, eq.get("head"));
                setEquipmentFromTag(living, EquipmentSlot.CHESTPLATE, eq.get("chest"));
                setEquipmentFromTag(living, EquipmentSlot.LEGGINGS, eq.get("legs"));
                setEquipmentFromTag(living, EquipmentSlot.BOOTS, eq.get("feet"));
                setEquipmentFromTag(living, EquipmentSlot.MAIN_HAND, eq.get("mainhand"));
                setEquipmentFromTag(living, EquipmentSlot.OFF_HAND, eq.get("offhand"));
            }
            // 旧 ArmorItems / HandItems 形式へのフォールバック
            if (data.get("ArmorItems") instanceof ListBinaryTag armor && armor.size() >= 4) {
                setEquipmentFromTag(living, EquipmentSlot.BOOTS, armor.get(0));
                setEquipmentFromTag(living, EquipmentSlot.LEGGINGS, armor.get(1));
                setEquipmentFromTag(living, EquipmentSlot.CHESTPLATE, armor.get(2));
                setEquipmentFromTag(living, EquipmentSlot.HELMET, armor.get(3));
            }
            if (data.get("HandItems") instanceof ListBinaryTag hands && !hands.isEmpty()) {
                setEquipmentFromTag(living, EquipmentSlot.MAIN_HAND, hands.get(0));
                if (hands.size() >= 2) {
                    setEquipmentFromTag(living, EquipmentSlot.OFF_HAND, hands.get(1));
                }
            }
        }
    }

    private static void setEquipmentFromTag(LivingEntity living, EquipmentSlot slot, BinaryTag tag) {
        ItemStack stack = readItemStack(tag);
        if (stack != null && !stack.isAir()) {
            living.setEquipment(slot, stack);
        }
    }

    private static void applyItemFrame(ItemFrameMeta frame, CompoundBinaryTag data) {
        BinaryTag facingTag = data.get("Facing");
        if (facingTag == null) facingTag = data.get("facing");
        Direction dir = parseFacingDirection(facingTag, false);
        if (dir != null) {
            ((HangingMeta) frame).setDirection(dir);
        }
        ItemStack item = readItemStack(data.get("Item"));
        if (item != null && !item.isAir()) {
            frame.setItem(item);
        }
        if (data.get("ItemRotation") instanceof NumberBinaryTag rot) {
            Rotation[] values = Rotation.values();
            frame.setRotation(values[Math.floorMod(rot.intValue(), values.length)]);
        }
    }

    private static void applyPainting(PaintingMeta painting, CompoundBinaryTag data) {
        BinaryTag facingTag = data.get("facing");
        if (facingTag == null) facingTag = data.get("Facing");
        Direction dir = parseFacingDirection(facingTag, true);
        if (dir != null) {
            ((HangingMeta) painting).setDirection(dir);
        }
        String variantStr = data.getString("variant");
        if (!variantStr.isEmpty()) {
            try {
                Key key = Key.key(variantStr);
                RegistryKey<PaintingVariant> regKey = MinecraftServer.getPaintingVariantRegistry().getKey(key);
                if (regKey != null) {
                    painting.setVariant(regKey);
                }
            } catch (RuntimeException ignored) {
                // 不正なバリアントキーは既定値のまま維持
            }
        }
    }

    private static void applyDisplay(AbstractDisplayMeta display, CompoundBinaryTag data) {
        if (data.get("transformation") instanceof CompoundBinaryTag tr) {
            Vec translation = readVec3(tr.get("translation"));
            if (translation != null) display.setTranslation(translation);
            Vec scale = readVec3(tr.get("scale"));
            if (scale != null) display.setScale(scale);
            float[] leftRot = readFloat4(tr.get("left_rotation"));
            if (leftRot != null) display.setLeftRotation(leftRot);
            float[] rightRot = readFloat4(tr.get("right_rotation"));
            if (rightRot != null) display.setRightRotation(rightRot);
        }
        String billboard = data.getString("billboard");
        if (!billboard.isEmpty()) {
            try {
                display.setBillboardRenderConstraints(
                        AbstractDisplayMeta.BillboardConstraints.valueOf(billboard.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ignored) {}
        }
        if (data.get("brightness") instanceof CompoundBinaryTag br) {
            int blockLight = br.getInt("block", 0);
            int skyLight = br.getInt("sky", 0);
            display.setBrightness(blockLight, skyLight);
        }
        if (data.get("view_range") instanceof NumberBinaryTag n) display.setViewRange(n.floatValue());
        if (data.get("shadow_radius") instanceof NumberBinaryTag n) display.setShadowRadius(n.floatValue());
        if (data.get("shadow_strength") instanceof NumberBinaryTag n) display.setShadowStrength(n.floatValue());
        if (data.get("width") instanceof NumberBinaryTag n) display.setWidth(n.floatValue());
        if (data.get("height") instanceof NumberBinaryTag n) display.setHeight(n.floatValue());
        if (data.get("glow_color_override") instanceof NumberBinaryTag n) display.setGlowColorOverride(n.intValue());

        if (display instanceof BlockDisplayMeta blockDisplay && data.get("block_state") instanceof CompoundBinaryTag bs) {
            Block block = parseBlockStateCompound(bs);
            if (block != null) blockDisplay.setBlockState(block);
        } else if (display instanceof ItemDisplayMeta itemDisplay) {
            ItemStack item = readItemStack(data.get("item"));
            if (item != null && !item.isAir()) itemDisplay.setItemStack(item);
            String ctx = data.getString("item_display");
            if (!ctx.isEmpty()) {
                try {
                    itemDisplay.setDisplayContext(
                            ItemDisplayMeta.DisplayContext.valueOf(ctx.toUpperCase(Locale.ROOT)));
                } catch (IllegalArgumentException ignored) {}
            }
        } else if (display instanceof TextDisplayMeta textDisplay) {
            Component text = readComponent(data.get("text"));
            if (text != null) textDisplay.setText(text);
            if (data.get("line_width") instanceof NumberBinaryTag n) textDisplay.setLineWidth(n.intValue());
            if (data.get("background") instanceof NumberBinaryTag n) textDisplay.setBackgroundColor(n.intValue());
            if (data.get("text_opacity") instanceof NumberBinaryTag n) textDisplay.setTextOpacity(n.byteValue());
            if (getBool(data, "shadow")) textDisplay.setShadow(true);
            if (getBool(data, "see_through")) textDisplay.setSeeThrough(true);
            if (getBool(data, "default_background")) textDisplay.setUseDefaultBackground(true);
            String align = data.getString("alignment");
            if (!align.isEmpty()) {
                try {
                    textDisplay.setAlignment(TextDisplayMeta.Alignment.valueOf(align.toUpperCase(Locale.ROOT)));
                } catch (IllegalArgumentException ignored) {}
            }
        }
    }

    private static Block parseBlockStateCompound(CompoundBinaryTag bs) {
        String name = bs.getString("Name");
        if (name.isEmpty()) return null;
        Block block = Block.fromKey(name);
        if (block == null) return null;
        if (bs.get("Properties") instanceof CompoundBinaryTag propsTag && !propsTag.keySet().isEmpty()) {
            Map<String, String> props = new HashMap<>();
            for (String key : propsTag.keySet()) {
                props.put(key, propsTag.getString(key));
            }
            try {
                return block.withProperties(props);
            } catch (IllegalArgumentException ignored) {
                return block;
            }
        }
        return block;
    }

    private static ItemStack readItemStack(BinaryTag tag) {
        if (!(tag instanceof CompoundBinaryTag compound) || compound.keySet().isEmpty()) return null;
        if (compound.getString("id").isEmpty()) return null;
        try {
            return ItemStack.fromItemNBT(compound);
        } catch (RuntimeException ex) {
            LOGGER.log(System.Logger.Level.WARNING,
                    "装飾エンティティのアイテム NBT 復元に失敗しました (id=" + compound.getString("id") + "): " + ex.getMessage());
            return null;
        }
    }

    private static Component readComponent(BinaryTag tag) {
        if (tag == null) return null;
        try {
            if (tag instanceof StringBinaryTag s) {
                String raw = s.value();
                if (raw.isEmpty()) return null;
                if (raw.startsWith("{") || raw.startsWith("[") || raw.startsWith("\"")) {
                    try {
                        return GsonComponentSerializer.gson().deserialize(raw);
                    } catch (RuntimeException ignored) {
                        return Component.text(raw);
                    }
                }
                return Component.text(raw);
            }
            return NbtComponentSerializer.nbt().deserialize(tag);
        } catch (RuntimeException ex) {
            LOGGER.log(System.Logger.Level.WARNING, "装飾エンティティのテキスト NBT 復元に失敗しました: " + ex.getMessage());
            return null;
        }
    }

    private static DyeColor parseDyeColor(BinaryTag tag) {
        if (tag == null) return null;
        if (tag instanceof StringBinaryTag s) {
            String name = s.value().trim();
            if (name.startsWith("minecraft:")) name = name.substring("minecraft:".length());
            try {
                return DyeColor.valueOf(name.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        if (tag instanceof NumberBinaryTag n) {
            DyeColor[] values = DyeColor.values();
            int idx = n.intValue();
            if (idx >= 0 && idx < values.length) return values[idx];
        }
        return null;
    }

    private static Direction parseFacingDirection(BinaryTag tag, boolean horizontalOnly) {
        if (tag == null) return null;
        if (tag instanceof StringBinaryTag s) {
            try {
                return Direction.valueOf(s.value().trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        if (tag instanceof NumberBinaryTag n) {
            int v = n.intValue();
            if (horizontalOnly) {
                return switch (Math.floorMod(v, 4)) {
                    case 0 -> Direction.SOUTH;
                    case 1 -> Direction.WEST;
                    case 2 -> Direction.NORTH;
                    default -> Direction.EAST;
                };
            }
            return switch (v) {
                case 0 -> Direction.DOWN;
                case 1 -> Direction.UP;
                case 2 -> Direction.NORTH;
                case 3 -> Direction.SOUTH;
                case 4 -> Direction.WEST;
                case 5 -> Direction.EAST;
                default -> Direction.SOUTH;
            };
        }
        return null;
    }

    private static int directionToFacingByte(Direction dir) {
        return switch (dir) {
            case DOWN -> 0;
            case UP -> 1;
            case NORTH -> 2;
            case SOUTH -> 3;
            case WEST -> 4;
            case EAST -> 5;
        };
    }

    private static int directionToHorizontalByte(Direction dir) {
        return switch (dir) {
            case SOUTH -> 0;
            case WEST -> 1;
            case NORTH -> 2;
            case EAST -> 3;
            default -> 0;
        };
    }

    private static Vec readVec3(BinaryTag tag) {
        if (!(tag instanceof ListBinaryTag list) || list.size() < 3) return null;
        if (list.get(0) instanceof NumberBinaryTag x
                && list.get(1) instanceof NumberBinaryTag y
                && list.get(2) instanceof NumberBinaryTag z) {
            return new Vec(x.doubleValue(), y.doubleValue(), z.doubleValue());
        }
        return null;
    }

    private static float[] readFloat4(BinaryTag tag) {
        if (!(tag instanceof ListBinaryTag list) || list.size() < 4) return null;
        if (list.get(0) instanceof NumberBinaryTag x
                && list.get(1) instanceof NumberBinaryTag y
                && list.get(2) instanceof NumberBinaryTag z
                && list.get(3) instanceof NumberBinaryTag w) {
            return new float[] {x.floatValue(), y.floatValue(), z.floatValue(), w.floatValue()};
        }
        return null;
    }

    private static boolean getBool(CompoundBinaryTag compound, String key) {
        BinaryTag tag = compound.get(key);
        if (tag instanceof ByteBinaryTag b) return b.value() != 0;
        if (tag instanceof IntBinaryTag i) return i.value() != 0;
        if (tag instanceof NumberBinaryTag n) return n.intValue() != 0;
        return false;
    }
}
