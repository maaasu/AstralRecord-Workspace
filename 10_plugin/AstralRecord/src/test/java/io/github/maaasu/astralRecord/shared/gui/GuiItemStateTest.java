package io.github.maaasu.astralRecord.shared.gui;

import io.papermc.paper.persistence.PersistentDataContainerView;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.UnsafeValues;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class GuiItemStateTest {
    @Test
    void skillPresentationChoosesBookBarrierOrTheOriginalMaterial() {
        Material original = Material.IRON_AXE;
        assertEquals(Material.BOOK, GuiItemState.skill(false, true, false).material(original));
        assertEquals(Material.BARRIER, GuiItemState.skill(true, false, true).material(original));
        assertEquals(Material.BARRIER, GuiItemState.skill(true, true, false).material(original));
        assertEquals(original, GuiItemState.skill(true, true, true).material(original));
    }

    @Test
    @SuppressWarnings("deprecation")
    void unavailableEquipmentKeepsTheOriginalForCursorMovementDropAndSave() {
        ItemStack original = mock(ItemStack.class);
        ItemStack barrier = mock(ItemStack.class);
        ItemMeta metadata = mock(ItemMeta.class);
        PersistentDataContainer written = mock(PersistentDataContainer.class);
        PersistentDataContainerView read = mock(PersistentDataContainerView.class);
        byte[] originalBytes = {1, 2, 3};
        var storedBytes = new AtomicReference<byte[]>();
        when(original.getType()).thenReturn(Material.IRON_SWORD);
        when(original.serializeAsBytes()).thenReturn(originalBytes);
        when(barrier.getType()).thenReturn(Material.BARRIER);
        when(barrier.getItemMeta()).thenReturn(metadata);
        when(barrier.getPersistentDataContainer()).thenReturn(read);
        when(metadata.getPersistentDataContainer()).thenReturn(written);
        doAnswer(call -> {
            storedBytes.set(call.getArgument(2));
            return null;
        }).when(written).set(any(), eq(PersistentDataType.BYTE_ARRAY), any(byte[].class));
        when(read.get(any(), eq(PersistentDataType.BYTE_ARRAY))).thenAnswer(call -> storedBytes.get());
        UnsafeValues unsafe = mock(UnsafeValues.class);
        when(unsafe.deserializeItem(originalBytes)).thenReturn(original);

        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getUnsafe).thenReturn(unsafe);
            GuiItemState.rememberOriginalEquipment(barrier, original);
            assertArrayEquals(originalBytes, storedBytes.get());
            assertEquals(Material.IRON_SWORD, original.getType());
            assertSame(original, GuiItemState.restoreEquipment(original));
            assertSame(original, GuiItemState.restoreEquipment(barrier));
        }
    }
}
