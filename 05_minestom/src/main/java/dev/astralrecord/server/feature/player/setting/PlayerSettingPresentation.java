package dev.astralrecord.server.feature.player.setting;

import static dev.astralrecord.server.feature.player.setting.PlayerSettingKey.*;

import dev.astralrecord.server.shared.item.ItemTooltip;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.regex.Pattern;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.item.ItemStack;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.EntityEquipmentPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SetPlayerInventorySlotPacket;
import net.minestom.server.network.packet.server.play.SetCursorItemPacket;
import net.minestom.server.network.packet.server.play.SetSlotPacket;
import net.minestom.server.network.packet.server.play.WindowItemsPacket;

public final class PlayerSettingPresentation {
    private static final Pattern BEDROCK_ARMOR = Pattern.compile(
            "(?:(?:leather|chainmail|iron|golden|diamond|netherite|copper)_(?:helmet|chestplate|leggings|boots)|turtle_helmet)");

    private PlayerSettingPresentation() {}

    public static ServerPacket render(Player player, ServerPacket packet) {
        boolean hideArmor = !PlayerSettings.enabled(player, ARMOR_DISPLAY);
        boolean ranges = PlayerSettings.enabled(player, RANDOM_STATUS_RANGE_DISPLAY);
        return hideArmor || ranges ? render(packet, hideArmor, ranges, BedrockInventoryBridge.isBedrock(player)) : packet;
    }

    private static ServerPacket render(ServerPacket packet, boolean hideArmor, boolean ranges, boolean bedrock) {
        if (packet instanceof EntityEquipmentPacket equipment) {
            var items = new EnumMap<EquipmentSlot, ItemStack>(EquipmentSlot.class);
            for (var entry : equipment.equipments().entrySet()) {
                items.put(entry.getKey(), present(entry.getValue(), hideArmor, ranges, bedrock));
            }
            if (!items.equals(equipment.equipments())) return new EntityEquipmentPacket(equipment.entityId(), items);
        } else if (packet instanceof WindowItemsPacket window) {
            var items = window.items().stream().map(item -> present(item, hideArmor, ranges, bedrock)).toList();
            var cursor = present(window.carriedItem(), hideArmor, ranges, bedrock);
            if (!items.equals(window.items()) || cursor != window.carriedItem())
                return new WindowItemsPacket(window.windowId(), window.stateId(), items, cursor);
        } else if (packet instanceof SetCursorItemPacket cursor) {
            var item = present(cursor.itemStack(), hideArmor, ranges, bedrock);
            if (item != cursor.itemStack()) return new SetCursorItemPacket(item);
        } else if (packet instanceof SetSlotPacket slot) {
            var item = present(slot.itemStack(), hideArmor, ranges, bedrock);
            if (item != slot.itemStack()) return new SetSlotPacket(slot.windowId(), slot.stateId(), slot.slot(), item);
        } else if (packet instanceof SetPlayerInventorySlotPacket slot) {
            var item = present(slot.itemStack(), hideArmor, ranges, bedrock);
            if (item != slot.itemStack()) return new SetPlayerInventorySlotPacket(slot.slot(), item);
        }
        return packet;
    }

    private static ItemStack present(ItemStack item, boolean hideArmor, boolean ranges, boolean bedrock) {
        var worn = item.get(DataComponents.EQUIPPABLE);
        if (hideArmor && worn != null && worn.slot().isArmor()) {
            var model = item.get(DataComponents.CUSTOM_MODEL_DATA);
            if (bedrock && model != null && !model.floats().isEmpty() && BEDROCK_ARMOR.matcher(item.material().key().value()).matches()) {
                var flags = new ArrayList<>(model.flags());
                if (flags.isEmpty()) flags.add(true);
                else flags.set(0, true);
                item = item.withCustomModelData(model.floats(), flags, model.strings(), model.colors());
            }
            item = item.without(DataComponents.EQUIPPABLE);
        }
        return ranges ? ItemTooltip.showRandomRanges(item) : item;
    }

    public static void refreshEquipment(Player viewer) {
        viewer.getInventory().update(viewer);
        if (viewer.getInstance() == null) return;
        for (var entity : viewer.getInstance().getEntities()) {
            if (entity instanceof LivingEntity living
                    && (entity == viewer || entity.getViewers().contains(viewer))) {
                var armor = new EnumMap<EquipmentSlot, ItemStack>(EquipmentSlot.class);
                for (var slot : EquipmentSlot.values()) armor.put(slot, living.getEquipment(slot));
                viewer.sendPacket(new EntityEquipmentPacket(entity.getEntityId(), armor));
            }
        }
    }

    public static double particleDensity(Player player) {
        return switch (PlayerSettings.value(player, PARTICLE_DENSITY)) {
            case "OFF" -> 0;
            case "VERY_LOW" -> .25;
            case "LOW" -> .5;
            case "HIGH" -> 1.5;
            case "VERY_HIGH" -> 2;
            default -> 1;
        };
    }

    public static ParticlePacket particles(Player player, ParticlePacket packet) {
        double scale = particleDensity(player);
        if (scale == 1) return packet;
        if (scale == 0) return null;
        double scaled = Math.max(1, packet.particleCount()) * scale;
        int count = (int) scaled;
        if (ThreadLocalRandom.current().nextDouble() < scaled - count) count++;
        if (count == 0) return null;
        if (packet.particleCount() == 0) return packet;
        return particleCount(packet, count);
    }

    public static ParticlePacket particleCap(ParticlePacket packet, int maximum) {
        return packet.particleCount() <= maximum ? packet : particleCount(packet, maximum);
    }

    private static ParticlePacket particleCount(ParticlePacket packet, int count) {
        return new ParticlePacket(packet.particle(), packet.overrideLimiter(), packet.longDistance(),
                packet.x(), packet.y(), packet.z(), packet.offsetX(), packet.offsetY(), packet.offsetZ(),
                packet.maxSpeedX(), packet.maxSpeedY(), packet.maxSpeedZ(), count, packet.randomization());
    }
}
