package dev.astralrecord.dev2.feature.builder;

import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.GameMode;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockHandler;
import net.minestom.server.instance.block.BlockTags;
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
        Utility.registerPlacementRules(TorchPlacementRule::new,
                Block.TORCH, Block.SOUL_TORCH, Block.REDSTONE_TORCH, Block.COPPER_TORCH);
        Utility.registerPlacementRules(WallTorchPlacementRule::new,
                Block.WALL_TORCH, Block.SOUL_WALL_TORCH, Block.REDSTONE_WALL_TORCH, Block.COPPER_WALL_TORCH);

        // Anvil から再読込した建具でも、設置時に付けたハンドラーを復元する。
        var blocks = MinecraftServer.getBlockManager();
        blocks.registerHandler(DoorBlockHandler.INSTANCE.getKey(), () -> DoorBlockHandler.INSTANCE);
        blocks.registerHandler(TrapdoorBlockHandler.INSTANCE.getKey(), () -> TrapdoorBlockHandler.INSTANCE);
        blocks.registerHandler(FenceGateBlockHandler.INSTANCE.getKey(), () -> FenceGateBlockHandler.INSTANCE);

        // マップや schematic の建具には設置時のハンドラーが無い。既存の操作を処理した後で補う。
        var events = EventNode.all("builder-existing-fixtures").setPriority(Integer.MAX_VALUE);
        events.addListener(PlayerBlockInteractEvent.class, BuilderPlacement::interactWithExistingFixture);
        MinecraftServer.getGlobalEventHandler().addChild(events);
    }

    private static void interactWithExistingFixture(PlayerBlockInteractEvent event) {
        Block block = event.getBlock();
        if (event.isCancelled() || event.isBlockingItemUse() || block.handler() != null
                || event.getPlayer().getGameMode() != GameMode.CREATIVE) return;

        var registry = event.getInstance().registries().blocks();
        var key = block.registryKey();
        BlockHandler handler;
        if (BlockTags.DOORS.contains(registry, key)) handler = DoorBlockHandler.INSTANCE;
        else if (BlockTags.TRAPDOORS.contains(registry, key)) handler = TrapdoorBlockHandler.INSTANCE;
        else if (BlockTags.FENCE_GATES.contains(registry, key)) handler = FenceGateBlockHandler.INSTANCE;
        else return;

        var interaction = new BlockHandler.Interaction(block, event.getInstance(), event.getBlockFace(),
                event.getBlockPosition(), event.getCursorPosition(), event.getPlayer(), event.getHand());
        event.setBlockingItemUse(!handler.onInteract(interaction));
    }
}
