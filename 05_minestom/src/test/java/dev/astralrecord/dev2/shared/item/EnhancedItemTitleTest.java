package dev.astralrecord.dev2.shared.item;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import com.google.gson.JsonObject;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import org.junit.Test;

public class EnhancedItemTitleTest {
    @Test public void purchasedOrUnenhancedItemsDoNotShowASuffix() {
        var name = Component.text("簡素な武器");
        var unenhanced = new JsonObject();
        unenhanced.addProperty("enhanceLevel", 0);
        assertSame(name, ItemAppearance.enhancedTitle(name, null));
        assertSame(name, ItemAppearance.enhancedTitle(name, unenhanced));
    }

    @Test public void sameSuffixIsUsedForHeldItemsAndJavaOrBedrockTooltips() {
        var master = new JsonObject();
        master.addProperty("category", "EQUIPMENT");
        master.add("equipment", new JsonObject());
        var instance = new JsonObject();
        instance.addProperty("enhanceLevel", 1);
        var name = "簡素な武器";
        var plain = PlainTextComponentSerializer.plainText();
        assertEquals(name + " [ + 1 ]", plain.serialize(ItemAppearance.enhancedTitle(Component.text(name), instance)));
        for (boolean bedrock : new boolean[]{false, true}) {
            var item = ItemTooltip.decorate(ItemStack.of(Material.IRON_SWORD), master, "20a00001",
                    name, !bedrock, bedrock, instance, ignored -> null);
            String text = plain.serialize(item.get(DataComponents.CUSTOM_NAME));
            assertEquals(name + " [ + 1 ]", text.substring(text.indexOf(name)));
        }
    }
}
