package dev.astralrecord.dev2.shared.item;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import java.util.List;
import net.minestom.server.MinecraftServer;
import net.minestom.server.color.Color;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.Material;
import org.junit.BeforeClass;
import org.junit.Test;

public class ItemAppearanceTest {
    @BeforeClass public static void registries() { MinecraftServer.init(); }

    @Test public void equipmentUsesNativeWearableAndMasterTintAndGlint() {
        var armor=ItemAppearance.from(JsonParser.parseString("""
                {"icon":"LEATHER_HELMET","maxStack":1,"iconGlint":true,"customModelData":220009,
                 "appearance":{"color":"#243B5A","equipmentAsset":"astralrecord:nox_traveler"}}
                """).getAsJsonObject()).stack(1,true);
        assertEquals(new Color(0x243b5a), armor.get(DataComponents.DYED_COLOR));
        assertEquals("astralrecord:nox_traveler",armor.get(DataComponents.EQUIPPABLE).assetId());
        assertEquals(Boolean.TRUE, armor.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE));
        assertEquals(List.of(220009f),armor.get(DataComponents.CUSTOM_MODEL_DATA).floats());
        var brokenIcon=ItemAppearance.from(JsonParser.parseString("{\"icon\":\"THIS IS NOT A MATERIAL\"}").getAsJsonObject()).stack(3,false);
        assertEquals(Material.PAPER,brokenIcon.material());
        var stackableTool=ItemAppearance.from(JsonParser.parseString("{\"icon\":\"WOODEN_PICKAXE\",\"maxStack\":64}").getAsJsonObject());
        assertFalse(stackableTool.stack(2,false).has(DataComponents.MAX_DAMAGE));
        assertTrue(stackableTool.stack(1,true).has(DataComponents.MAX_DAMAGE));
    }

}
