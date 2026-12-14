package dev.astralrecord.builder.world;

import dev.astralrecord.builder.selection.BuildSelectionPayload;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.SharedConstants;
import net.minecraft.WorldVersion;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelResource;

/** チケット用スーパーフラット（Void）ワールドの自動生成・初回貼り付け・スポーン誘導を管理する。 */
public final class TicketWorldManager {
    private static final String IMPORTED_MARKER = ".astral-imported";
    private static final String SPAWNED_MARKER = ".astral-spawned";

    private TicketWorldManager() {}

    public static void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            Path worldDir = server.getWorldPath(LevelResource.ROOT);
            try {
                TicketWorldMeta meta = TicketWorldMeta.load(worldDir);
                if (meta == null) return;
                Path sourceFile = worldDir.resolve("source.schem");
                Path marker = worldDir.resolve(IMPORTED_MARKER);
                if (Files.exists(sourceFile) && !Files.exists(marker)) {
                    byte[] bytes = Files.readAllBytes(sourceFile);
                    LocalSchematicCodec.importIntoLevel(server.overworld(), meta, bytes);
                    Files.writeString(marker, meta.shortId());
                }
            } catch (IOException ex) {
                System.err.println("[AstralBuilder] Failed to import ticket schematic: " + ex.getMessage());
            }
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            Path worldDir = server.getWorldPath(LevelResource.ROOT);
            try {
                TicketWorldMeta meta = TicketWorldMeta.load(worldDir);
                if (meta == null) return;
                ServerPlayer player = handler.player;
                ServerLevel level = server.overworld();
                Path spawnedMarker = worldDir.resolve(SPAWNED_MARKER);
                if (!Files.exists(spawnedMarker)) {
                    double cx = (meta.minX() + meta.maxX()) / 2.0 + 0.5;
                    double cy = meta.maxY() + 2.5;
                    double cz = (meta.minZ() + meta.maxZ()) / 2.0 + 0.5;
                    player.setGameMode(GameType.CREATIVE);
                    player.getAbilities().mayfly = true;
                    player.getAbilities().flying = true;
                    player.onUpdateAbilities();
                    player.teleportTo(level, cx, cy, cz, Set.of(), 0.0f, 35.0f, false);
                    Files.writeString(spawnedMarker, meta.shortId());
                }
                if (ServerPlayNetworking.canSend(player, BuildSelectionPayload.TYPE)) {
                    ServerPlayNetworking.send(player, new BuildSelectionPayload(
                            new BlockPos(meta.minX(), meta.minY(), meta.minZ()),
                            new BlockPos(meta.maxX(), meta.maxY(), meta.maxZ())));
                }
                String title = meta.title() == null ? "（名称未設定）" : meta.title();
                player.sendSystemMessage(Component.literal(
                        "[AstralBuilder] チケット " + meta.shortId() + "「" + title
                                + "」の作業ワールドです。編集が終わったら B キー（または /astralbuild ui / /astralbuild submit）で提出・サーバー帰還できます。"));
            } catch (IOException ex) {
                System.err.println("[AstralBuilder] Failed to initialize ticket world player state: " + ex.getMessage());
            }
        });
    }

    /** Minecraft 26.3 のシングルプレイ一覧にそのまま表示される Void ワールド定義ファイルを作成する。 */
    public static void createVoidWorldFiles(Path worldDir, TicketWorldMeta meta) throws IOException {
        Files.createDirectories(worldDir);
        Files.deleteIfExists(worldDir.resolve(IMPORTED_MARKER));
        Files.deleteIfExists(worldDir.resolve(SPAWNED_MARKER));

        WorldVersion version = SharedConstants.getCurrentVersion();
        int dataVersion = version.dataVersion().version();
        int spawnX = (meta.minX() + meta.maxX()) / 2;
        int spawnY = meta.maxY() + 2;
        int spawnZ = (meta.minZ() + meta.maxZ()) / 2;
        String levelName = "[" + meta.shortId() + "] " + (meta.title() == null || meta.title().isBlank() ? meta.worldId() : meta.title());

        // 1) level.dat
        CompoundTag difficulty = new CompoundTag();
        difficulty.putBoolean("hardcore", false);
        difficulty.putBoolean("locked", false);
        difficulty.putString("difficulty", "peaceful");

        CompoundTag spawn = new CompoundTag();
        spawn.putIntArray("pos", new int[] { spawnX, spawnY, spawnZ });
        spawn.putFloat("pitch", 0.0f);
        spawn.putFloat("yaw", 0.0f);
        spawn.putString("dimension", "minecraft:overworld");

        ListTag serverBrands = new ListTag();
        serverBrands.add(StringTag.valueOf("fabric"));

        ListTag enabledPacks = new ListTag();
        enabledPacks.add(StringTag.valueOf("vanilla"));
        CompoundTag dataPacks = new CompoundTag();
        dataPacks.put("Enabled", enabledPacks);
        dataPacks.put("Disabled", new ListTag());

        ListTag versionHistory = new ListTag();
        versionHistory.add(IntTag.valueOf(dataVersion));

        CompoundTag versionTag = new CompoundTag();
        versionTag.putInt("Id", dataVersion);
        versionTag.putString("Name", version.name());
        versionTag.putString("Series", version.dataVersion().series());
        versionTag.putBoolean("Snapshot", !version.stable());

        CompoundTag data = new CompoundTag();
        data.put("difficulty_settings", difficulty);
        data.putBoolean("allowCommands", true);
        data.putBoolean("WasModded", true);
        data.put("spawn", spawn);
        data.putLong("LastPlayed", System.currentTimeMillis());
        data.putBoolean("initialized", true);
        data.putInt("version", 19133);
        data.put("ServerBrands", serverBrands);
        data.putInt("GameType", GameType.CREATIVE.getId());
        data.put("DataPacks", dataPacks);
        data.putInt("DataVersion", dataVersion);
        data.putString("LevelName", levelName);
        data.putLong("Time", 6000L);
        data.put("version_history", versionHistory);
        data.put("Version", versionTag);

        CompoundTag levelRoot = new CompoundTag();
        levelRoot.put("Data", data);
        NbtIo.writeCompressed(levelRoot, worldDir.resolve("level.dat"));

        // 2) data/minecraft/world_gen_settings.dat（完全ボイドのスーパーフラット）
        Path mcDataDir = worldDir.resolve("data").resolve("minecraft");
        Files.createDirectories(mcDataDir);

        CompoundTag flatSettings = new CompoundTag();
        flatSettings.putBoolean("features", false);
        flatSettings.putBoolean("lakes", false);
        flatSettings.put("layers", new ListTag());
        flatSettings.put("structure_overrides", new ListTag());
        flatSettings.putString("biome", "minecraft:the_void");

        CompoundTag overworldGen = new CompoundTag();
        overworldGen.putString("type", "minecraft:flat");
        overworldGen.put("settings", flatSettings);

        CompoundTag overworldDim = new CompoundTag();
        overworldDim.putString("type", "minecraft:overworld");
        overworldDim.put("generator", overworldGen);

        CompoundTag netherBiome = new CompoundTag();
        netherBiome.putString("type", "minecraft:multi_noise");
        netherBiome.putString("preset", "minecraft:nether");
        CompoundTag netherGen = new CompoundTag();
        netherGen.putString("type", "minecraft:noise");
        netherGen.put("biome_source", netherBiome);
        netherGen.putString("settings", "minecraft:nether");
        CompoundTag netherDim = new CompoundTag();
        netherDim.putString("type", "minecraft:the_nether");
        netherDim.put("generator", netherGen);

        CompoundTag endBiome = new CompoundTag();
        endBiome.putString("type", "minecraft:the_end");
        CompoundTag endGen = new CompoundTag();
        endGen.putString("type", "minecraft:noise");
        endGen.put("biome_source", endBiome);
        endGen.putString("settings", "minecraft:end");
        CompoundTag endDim = new CompoundTag();
        endDim.putString("type", "minecraft:the_end");
        endDim.put("generator", endGen);

        CompoundTag dimensions = new CompoundTag();
        dimensions.put("minecraft:overworld", overworldDim);
        dimensions.put("minecraft:the_nether", netherDim);
        dimensions.put("minecraft:the_end", endDim);

        CompoundTag genData = new CompoundTag();
        genData.putBoolean("generate_structures", false);
        genData.putLong("seed", 0L);
        genData.putBoolean("bonus_chest", false);
        genData.put("dimensions", dimensions);

        CompoundTag genRoot = new CompoundTag();
        genRoot.putInt("DataVersion", dataVersion);
        genRoot.put("data", genData);
        NbtIo.writeCompressed(genRoot, mcDataDir.resolve("world_gen_settings.dat"));
    }
}
