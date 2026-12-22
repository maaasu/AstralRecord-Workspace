package dev.astralrecord.server.feature.world;

import dev.astralrecord.server.ServerExceptions;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.ListBinaryTag;
import net.kyori.adventure.nbt.StringBinaryTag;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.adventure.serializer.nbt.NbtComponentSerializer;
import net.minestom.server.codec.Result;
import net.minestom.server.codec.Transcoder;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.GameMode;
import net.minestom.server.event.player.PlayerBlockPlaceEvent;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockEntityType;
import net.minestom.server.instance.block.BlockHandler;
import net.minestom.server.instance.block.BlockManager;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.component.BannerPatterns;
import net.minestom.server.item.component.PotDecorations;
import net.minestom.server.item.component.TypedCustomData;
import net.minestom.server.network.player.ResolvableProfile;
import net.minestom.server.tag.Tag;

/**
 * ブロックエンティティのクライアント同期タグ定義と、アイテム設置時の NBT 引き継ぎを扱う。
 */
public final class BlockEntitySupport {
    private static final Set<String> RESERVED_BLOCK_ENTITY_KEYS = Set.of("id", "x", "y", "z");
    private static final String DEFAULT_SHERD_ID = "minecraft:brick";

    private static final Map<BlockEntityType, Collection<Tag<?>>> CLIENT_TAGS = buildClientTags();
    private static final Map<BlockEntityType, BlockHandler> HANDLERS = buildHandlers();

    private BlockEntitySupport() {}

    /**
     * Anvil の保存・読込とクライアント向け NBT 送信に使う {@link BlockHandler} を全種別登録する。
     */
    public static void registerHandlers(BlockManager blocks) {
        for (var type : BlockEntityType.values()) {
            BlockHandler handler = HANDLERS.get(type);
            blocks.registerHandler(type.key(), () -> handler);
        }
    }

    /**
     * プレイヤーがブロックを設置したとき、アイテム側のプロフィール・模様・ブロックエンティティデータを引き継ぐ。
     */
    public static void registerPlacement() {
        MinecraftServer.getGlobalEventHandler().addListener(PlayerBlockPlaceEvent.class, event -> {
            if (event.isCancelled()) return;
            if (event.getPlayer().getGameMode() != GameMode.CREATIVE) return;
            Block placed = event.getBlock();
            if (placed.blockEntityType() == null) return;
            ItemStack item = event.getPlayer().getItemInHand(event.getHand());
            if (item.isAir()) return;
            Block updated = applyItemComponents(placed, item);
            if (updated != placed) {
                event.setBlock(updated);
            }
        });
    }

    /**
     * 指定したブロックにアイテム側の表示・構成用データコンポーネントを NBT とハンドラへ反映する。
     */
    public static Block applyItemComponents(Block placed, ItemStack item) {
        BlockEntityType type = placed.blockEntityType();
        if (type == null || item == null || item.isAir()) return placed;

        CompoundBinaryTag existing = placed.nbt();
        CompoundBinaryTag.Builder builder = CompoundBinaryTag.builder();
        if (existing != null && !existing.isEmpty()) {
            builder.put(existing);
        }
        boolean modified = false;

        // ブロック保護・建築ワンドと整合するクリエイティブ設置時のみ引き継ぐ（クライアント送信は CLIENT_TAGS で制限）。
        TypedCustomData<BlockEntityType> customData = item.get(DataComponents.BLOCK_ENTITY_DATA);
        if (customData != null && customData.type() == type && customData.nbt() != null && !customData.nbt().isEmpty()) {
            for (String key : customData.nbt().keySet()) {
                if (RESERVED_BLOCK_ENTITY_KEYS.contains(key)) continue;
                BinaryTag value = customData.nbt().get(key);
                if (value != null) {
                    builder.put(key, value);
                    modified = true;
                }
            }
        }

        if (type == BlockEntityType.SKULL) {
            ResolvableProfile profile = item.get(DataComponents.PROFILE);
            if (profile != null && !profile.equals(ResolvableProfile.EMPTY)) {
                BinaryTag encoded = encode(ResolvableProfile.CODEC.encode(Transcoder.NBT, profile),
                        "BlockEntitySupport#applyItemComponents:profile");
                if (encoded != null) {
                    builder.put("profile", encoded);
                    modified = true;
                }
            }
            Component customName = item.get(DataComponents.CUSTOM_NAME);
            if (customName != null) {
                builder.put("custom_name", NbtComponentSerializer.nbt().serialize(customName));
                modified = true;
            }
            String noteBlockSound = item.get(DataComponents.NOTE_BLOCK_SOUND);
            if (noteBlockSound != null && !noteBlockSound.isBlank()) {
                builder.putString("note_block_sound", noteBlockSound);
                modified = true;
            }
        } else if (type == BlockEntityType.BANNER) {
            BannerPatterns patterns = item.get(DataComponents.BANNER_PATTERNS);
            if (patterns != null && !patterns.layers().isEmpty()) {
                BinaryTag encoded = encode(BannerPatterns.CODEC.encode(Transcoder.NBT, patterns),
                        "BlockEntitySupport#applyItemComponents:banner_patterns");
                if (encoded != null) {
                    builder.put("patterns", encoded);
                    modified = true;
                }
            }
            Component customName = item.get(DataComponents.CUSTOM_NAME);
            if (customName != null) {
                builder.put("custom_name", NbtComponentSerializer.nbt().serialize(customName));
                modified = true;
            }
        } else if (type == BlockEntityType.DECORATED_POT) {
            PotDecorations decorations = item.get(DataComponents.POT_DECORATIONS);
            if (decorations != null && !decorations.equals(PotDecorations.EMPTY)) {
                builder.put("sherds", toSherdsList(decorations));
                modified = true;
            }
        }

        if (!modified) return placed;
        BlockHandler handler = HANDLERS.get(type);
        Block withHandler = placed.handler() != null || handler == null ? placed : placed.withHandler(handler);
        return withHandler.withNbt(builder.build());
    }

    /**
     * 指定種別に対応する登録済み {@link BlockHandler} を返す。
     */
    public static BlockHandler handler(BlockEntityType type) {
        return type == null ? null : HANDLERS.get(type);
    }

    /**
     * 指定種別がクライアントへ送信するブロックエンティティ NBT タグ一覧を返す。
     */
    public static Collection<Tag<?>> clientTags(BlockEntityType type) {
        return CLIENT_TAGS.getOrDefault(type, List.of());
    }

    private static ListBinaryTag toSherdsList(PotDecorations decorations) {
        List<BinaryTag> sherds = new ArrayList<>(4);
        sherds.add(StringBinaryTag.stringBinaryTag(itemKeyOrBrick(decorations.back())));
        sherds.add(StringBinaryTag.stringBinaryTag(itemKeyOrBrick(decorations.left())));
        sherds.add(StringBinaryTag.stringBinaryTag(itemKeyOrBrick(decorations.right())));
        sherds.add(StringBinaryTag.stringBinaryTag(itemKeyOrBrick(decorations.front())));
        return ListBinaryTag.listBinaryTag(sherds.getFirst().type(), sherds);
    }

    private static String itemKeyOrBrick(ItemStack item) {
        return item == null || item.isAir() ? DEFAULT_SHERD_ID : item.material().key().asString();
    }

    private static BinaryTag encode(Result<BinaryTag> result, String context) {
        if (result instanceof Result.Ok<BinaryTag> ok) {
            return ok.value();
        }
        String message = result instanceof Result.Error<BinaryTag> error ? error.message() : "unknown codec error";
        ServerExceptions.report(context, new IllegalStateException("ブロックエンティティ NBT の変換に失敗しました: " + message));
        return null;
    }

    private static Map<BlockEntityType, BlockHandler> buildHandlers() {
        Map<BlockEntityType, BlockHandler> handlers = new HashMap<>();
        for (var type : BlockEntityType.values()) {
            Collection<Tag<?>> tags = CLIENT_TAGS.getOrDefault(type, List.of());
            Key key = type.key();
            handlers.put(type, new StaticBlockEntityHandler(key, tags));
        }
        return Map.copyOf(handlers);
    }

    private static Map<BlockEntityType, Collection<Tag<?>>> buildClientTags() {
        Map<BlockEntityType, Collection<Tag<?>>> map = new HashMap<>();
        // カスタムヘッド・装飾・看板など、クライアントの描画に必要な NBT キーだけを送信対象にする。
        map.put(BlockEntityType.SKULL, tags("profile", "custom_name", "note_block_sound"));
        map.put(BlockEntityType.SIGN, tags("front_text", "back_text", "is_waxed"));
        map.put(BlockEntityType.HANGING_SIGN, tags("front_text", "back_text", "is_waxed"));
        map.put(BlockEntityType.BANNER, tags("patterns", "custom_name"));
        map.put(BlockEntityType.DECORATED_POT, tags("sherds"));
        map.put(BlockEntityType.CAMPFIRE, tags("Items", "CookingTimes", "CookingTotalTimes"));
        map.put(BlockEntityType.SHELF, tags("Items", "align_items_to_bottom"));
        map.put(BlockEntityType.BRUSHABLE_BLOCK, tags("item"));
        map.put(BlockEntityType.MOB_SPAWNER, tags("SpawnData"));
        map.put(BlockEntityType.TRIAL_SPAWNER, tags("spawn_data", "normal_config", "ominous_config"));
        map.put(BlockEntityType.VAULT, tags("shared_data"));
        map.put(BlockEntityType.CONDUIT, tags("Target"));
        map.put(BlockEntityType.BEACON, tags("primary_effect", "secondary_effect", "levels", "custom_name"));
        map.put(BlockEntityType.END_GATEWAY, tags("Age", "ExactTeleport", "exit_portal"));
        map.put(BlockEntityType.PISTON, tags("blockState", "facing", "progress", "extending", "source"));
        return Map.copyOf(map);
    }

    private static List<Tag<?>> tags(String... names) {
        List<Tag<?>> list = new ArrayList<>(names.length);
        for (String name : names) {
            list.add(Tag.NBT(name));
        }
        return List.copyOf(list);
    }

    private record StaticBlockEntityHandler(Key key, Collection<Tag<?>> tags) implements BlockHandler {
        @Override
        public Collection<Tag<?>> getBlockEntityTags() {
            return tags;
        }

        @Override
        public Key getKey() {
            return key;
        }
    }
}
