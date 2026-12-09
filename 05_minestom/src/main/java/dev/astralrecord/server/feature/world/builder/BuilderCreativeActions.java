package dev.astralrecord.server.feature.world.builder;

import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.event.EventListener;
import net.minestom.server.event.player.PlayerPickBlockEvent;
import net.minestom.server.inventory.PlayerInventory;
import net.minestom.server.item.ItemStack;

public final class BuilderCreativeActions {
    private static final int HOTBAR_SIZE = 9;
    private static final int MAIN_INVENTORY_SIZE = 36;
    private static final int SAVE_PERIOD_SECONDS = 5;

    private BuilderCreativeActions() {}

    public static void register() {
        var events = MinecraftServer.getGlobalEventHandler();
        var pick = EventListener.of(PlayerPickBlockEvent.class, BuilderCreativeActions::pick);
        events.addListener(pick);
        var worker = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("dev2-builder-save").factory());
        worker.scheduleWithFixedDelay(() -> forEachWorld(BuilderWorld::flush),
                SAVE_PERIOD_SECONDS, SAVE_PERIOD_SECONDS, TimeUnit.SECONDS);
        MinecraftServer.getSchedulerManager().buildShutdownTask(() -> {
            events.removeListener(pick);
            worker.shutdown();
            forEachWorld(BuilderWorld::closeEdits);
        });
    }

    private static void forEachWorld(Consumer<BuilderWorld> action) {
        for (var instance : MinecraftServer.getInstanceManager().getInstances()) {
            if (instance instanceof BuilderWorld world) action.accept(world);
        }
    }

    static void pick(PlayerPickBlockEvent event) {
        var player = event.getPlayer();
        if (!(event.getInstance() instanceof BuilderWorld world) || player.getInstance() != world
                || !world.canBuild(player) || player.getOpenInventory() != null) return;
        var material = event.getBlock().material();
        if (material == null || event.getBlock().air()) return;
        ItemStack sample = ItemStack.of(material);
        PlayerInventory inventory = player.getInventory();
        int selected = player.getHeldSlot();
        int existing = find(inventory, sample, 0, HOTBAR_SIZE);
        if (existing >= 0) {
            player.setHeldItemSlot((byte) existing);
            return;
        }
        int empty = inventory.getItemStack(selected).isAir() ? selected : find(inventory, ItemStack.AIR, 0, HOTBAR_SIZE);
        int source = find(inventory, sample, HOTBAR_SIZE, MAIN_INVENTORY_SIZE);
        if (empty >= 0) {
            inventory.setItemStack(empty, source >= 0 ? inventory.getItemStack(source) : sample);
            if (source >= 0) inventory.setItemStack(source, ItemStack.AIR);
            player.setHeldItemSlot((byte) empty);
            return;
        }
        // ホットバーに空きがなければ、現在の品をメインインベントリへ移す。
        int destination = source >= 0 ? source : find(inventory, ItemStack.AIR, HOTBAR_SIZE, MAIN_INVENTORY_SIZE);
        if (destination >= 0) {
            var picked = source >= 0 ? inventory.getItemStack(source) : sample;
            inventory.setItemStack(destination, inventory.getItemStack(selected));
            inventory.setItemStack(selected, picked);
        }
    }

    private static int find(PlayerInventory inventory, ItemStack target, int first, int end) {
        for (int slot = first; slot < end; slot++) {
            if (target.isSimilar(inventory.getItemStack(slot))) return slot;
        }
        return -1;
    }
}
