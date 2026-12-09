package dev.astralrecord.server.feature.world.builder;

import java.util.Locale;
import java.util.Objects;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.GameMode;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.event.player.PlayerHandAnimationEvent;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockFace;
import net.minestom.server.instance.block.BlockHandler;
import net.minestom.server.instance.block.BlockManager;
import net.minestom.server.instance.block.BlockTags;
import net.minestom.server.instance.block.rule.BlockPlacementRule;
import net.minestom.server.item.component.SwingAnimation;
import net.minestom.server.network.packet.server.play.SwingAnimationPacket;
import rocks.minestom.placement.AxisPlacementRule;
import rocks.minestom.placement.CarpetPlacementRule;
import rocks.minestom.placement.CrossConnectingPlacementRule;
import rocks.minestom.placement.DoorBlockHandler;
import rocks.minestom.placement.DoorPlacementRule;
import rocks.minestom.placement.FenceGateBlockHandler;
import rocks.minestom.placement.FenceGatePlacementRule;
import rocks.minestom.placement.FencePlacementRule;
import rocks.minestom.placement.LanternPlacementRule;
import rocks.minestom.placement.RailPlacementRule;
import rocks.minestom.placement.ShelfPlacementRule;
import rocks.minestom.placement.SlabPlacementRule;
import rocks.minestom.placement.StairPlacementRule;
import rocks.minestom.placement.TorchPlacementRule;
import rocks.minestom.placement.TrapdoorBlockHandler;
import rocks.minestom.placement.TrapdoorPlacementRule;
import rocks.minestom.placement.Utility;
import rocks.minestom.placement.WallMountedPlacementRule;
import rocks.minestom.placement.WallPlacementRule;
import rocks.minestom.placement.WallTorchPlacementRule;
import rocks.minestom.placement.WaterloggedAxisPlacementRule;

public final class BuilderPlacement {
    private BuilderPlacement() {}

    public static void register() {
        // 建築用の設置規則を追加する。ベッドのリスポーン変更や設備の操作は既存のゲーム処理に任せる。
        Utility.registerPlacementRules(StairPlacementRule::new, BlockTags.STAIRS.key());
        Utility.registerPlacementRules(SlabPlacementRule::new, BlockTags.SLABS.key());
        Utility.registerPlacementRules(AxisPlacementRule::new, BlockTags.LOGS.key());
        Utility.registerPlacementRules(AxisPlacementRule::new,
                Block.HAY_BLOCK, Block.DEEPSLATE, Block.INFESTED_DEEPSLATE, Block.MUDDY_MANGROVE_ROOTS,
                Block.BAMBOO_BLOCK, Block.STRIPPED_BAMBOO_BLOCK, Block.BASALT, Block.POLISHED_BASALT,
                Block.QUARTZ_PILLAR, Block.PURPUR_PILLAR, Block.BONE_BLOCK,
                Block.OCHRE_FROGLIGHT, Block.VERDANT_FROGLIGHT, Block.PEARLESCENT_FROGLIGHT);
        Utility.registerPlacementRules(WaterloggedAxisPlacementRule::new, BlockTags.CHAINS.key());
        Utility.registerPlacementRules(FencePlacementRule::new, BlockTags.FENCES.key());
        Utility.registerPlacementRules(FenceGatePlacementRule::new, BlockTags.FENCE_GATES.key());
        Utility.registerPlacementRules(WallPlacementRule::new, BlockTags.WALLS.key());
        Utility.registerPlacementRules(DoorPlacementRule::new, BlockTags.DOORS.key());
        Utility.registerPlacementRules(TrapdoorPlacementRule::new, BlockTags.TRAPDOORS.key());
        Utility.registerPlacementRules(RailPlacementRule::new, BlockTags.RAILS.key());
        Utility.registerPlacementRules(ShelfPlacementRule::new, BlockTags.WOODEN_SHELVES.key());
        Utility.registerPlacementRules(CrossConnectingPlacementRule::new, BlockTags.BARS.key());
        var glassPanes = MinecraftServer.getRegistries().blocks().values().stream()
                .filter(block -> block == Block.GLASS_PANE || block.key().value().endsWith("_stained_glass_pane"))
                .toArray(Block[]::new);
        Utility.registerPlacementRules(CrossConnectingPlacementRule::new, glassPanes);
        Utility.registerPlacementRules(CarpetPlacementRule::new, BlockTags.WOOL_CARPETS.key());
        Utility.registerPlacementRules(CarpetPlacementRule::new, Block.MOSS_CARPET);
        Utility.registerPlacementRules(block -> new WallMountedPlacementRule(block, true, false, null), Block.LADDER);
        Utility.registerPlacementRules(LanternPlacementRule::new, BlockTags.LANTERNS.key());

        var blocks = MinecraftServer.getBlockManager();
        registerTorch(blocks, Block.TORCH, Block.WALL_TORCH);
        registerTorch(blocks, Block.SOUL_TORCH, Block.SOUL_WALL_TORCH);
        registerTorch(blocks, Block.REDSTONE_TORCH, Block.REDSTONE_WALL_TORCH);
        registerTorch(blocks, Block.COPPER_TORCH, Block.COPPER_WALL_TORCH);

        // Anvil から再読込した建具でも、設置時に付けたハンドラーを復元する。
        blocks.registerHandler(DoorBlockHandler.INSTANCE.getKey(), () -> DoorBlockHandler.INSTANCE);
        blocks.registerHandler(TrapdoorBlockHandler.INSTANCE.getKey(), () -> TrapdoorBlockHandler.INSTANCE);
        blocks.registerHandler(FenceGateBlockHandler.INSTANCE.getKey(), () -> FenceGateBlockHandler.INSTANCE);

        // 他の機能の保護判定を先に通し、建具の開閉とその保存を扱う。
        var events = EventNode.all("builder-fixtures").setPriority(Integer.MAX_VALUE);
        events.addListener(PlayerBlockInteractEvent.class, BuilderPlacement::interactWithFixture);
        MinecraftServer.getGlobalEventHandler().addChild(events);
    }

    private static void registerTorch(BlockManager blocks, Block standing, Block wall) {
        var standingRule = new TorchPlacementRule(standing);
        var wallRule = new WallTorchPlacementRule(wall);
        blocks.registerBlockPlacementRule(wallRule);
        // アイテムからは立ち松明が選ばれる。側面をクリックしたときは壁松明へ変換する。
        blocks.registerBlockPlacementRule(new BlockPlacementRule(standing) {
            @Override
            public Block blockPlace(PlacementState state) {
                var face = Objects.requireNonNullElse(state.blockFace(), BlockFace.TOP);
                Block placed = switch (face) {
                    case TOP -> standingRule.blockPlace(state);
                    case BOTTOM -> null;
                    default -> {
                        var facingWall = wall.withProperty("facing", face.name().toLowerCase(Locale.ROOT));
                        var supported = wallRule.blockUpdate(new UpdateState(state.instance(), state.placePosition(),
                                facingWall, face.getOppositeFace()));
                        yield supported.air() ? null : supported;
                    }
                };
                // Minestom は null なら空気を書き込むので、不正な置き方では設置先を保つ。
                return placed == null ? state.instance().getBlock(state.placePosition()) : placed;
            }

            @Override
            public Block blockUpdate(UpdateState state) {
                return standingRule.blockUpdate(state);
            }
        });
    }

    private static void interactWithFixture(PlayerBlockInteractEvent event) {
        var player = event.getPlayer();
        if (event.isCancelled() || event.isBlockingItemUse() || player.getGameMode() != GameMode.CREATIVE) return;

        var block = event.getBlock();
        var registered = block.handler();
        var world = event.getInstance() instanceof BuilderWorld builderWorld ? builderWorld : null;
        if (registered != null && (world == null || !isFixtureHandler(registered))) return;
        var handler = registered == null ? existingFixtureHandler(event, block) : registered;
        if (handler == null) return;

        var interaction = new BlockHandler.Interaction(block, event.getInstance(), event.getBlockFace(),
                event.getBlockPosition(), event.getCursorPosition(), player, event.getHand());
        if (world == null) {
            event.setBlockingItemUse(!handler.onInteract(interaction));
            return;
        }

        // エンジン側で同じハンドラーを呼ばせず、シフト中のアイテム使用はハンドラーの判断に任せる。
        if (registered != null) event.setCancelled(true);
        boolean useItem = world.trackCreativeInteraction(player, () -> handler.onInteract(interaction));
        event.setBlockingItemUse(!useItem);
        if (registered != null && !useItem) swingForViewers(event);
    }

    private static boolean isFixtureHandler(BlockHandler handler) {
        return handler == DoorBlockHandler.INSTANCE || handler == TrapdoorBlockHandler.INSTANCE
                || handler == FenceGateBlockHandler.INSTANCE;
    }

    private static BlockHandler existingFixtureHandler(PlayerBlockInteractEvent event, Block block) {
        var registry = event.getInstance().registries().blocks();
        var key = block.registryKey();
        if (BlockTags.DOORS.contains(registry, key)) return DoorBlockHandler.INSTANCE;
        if (BlockTags.TRAPDOORS.contains(registry, key)) return TrapdoorBlockHandler.INSTANCE;
        if (BlockTags.FENCE_GATES.contains(registry, key)) return FenceGateBlockHandler.INSTANCE;
        return null;
    }

    private static void swingForViewers(PlayerBlockInteractEvent event) {
        var player = event.getPlayer();
        var hand = event.getHand();
        // 登録済みハンドラーを横取りした場合も、通常のインタラクトと同じ通知を送る。
        var animation = player.getItemInHand(hand).get(DataComponents.INTERACT_ANIMATION, SwingAnimation.DEFAULT);
        EventDispatcher.callCancellable(new PlayerHandAnimationEvent(player, hand),
                () -> player.sendPacketToViewers(new SwingAnimationPacket(player.getEntityId(), hand, animation)));
    }
}
