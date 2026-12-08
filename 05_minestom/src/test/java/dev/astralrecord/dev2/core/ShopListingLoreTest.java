package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.shop.ShopSettlement.Quote;
import dev.astralrecord.dev2.feature.shop.ShopSettlement.Requirement;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.nio.file.Path;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.Material;
import org.junit.Test;

public class ShopListingLoreTest {
    @Test public void quantityControlsUseFourDistinctPaperIconsAndShowCurrentQuantity() throws Exception {
        MinecraftServer.init();
        var catalog = MessageCatalog.load(Path.of(""), "");
        var materials = List.of(Material.REDSTONE, Material.REDSTONE_TORCH, Material.LIME_DYE, Material.EMERALD);
        var steps = new int[]{-10, -1, 1, 10};
        var plain = PlainTextComponentSerializer.plainText();
        for (int i = 0; i < steps.length; i++) {
            int step = steps[i];
            var icon = ShopCommands.quantityControl(catalog, "ja", 7, step);
            assertEquals(materials.get(i), icon.material());
            assertEquals("数量 " + (step > 0 ? "+" : "") + step,
                    plain.serialize(icon.get(DataComponents.CUSTOM_NAME)));
            assertEquals(List.of("現在の数量: 7"),
                    icon.get(DataComponents.LORE).stream().map(plain::serialize).toList());
        }
    }

    @Test public void saleShowsPaperSectionsAndSeparatesConfiguredPriceFromOwnedMaterials() throws Exception {
        var catalog = MessageCatalog.load(Path.of(""), "");
        var lore = ShopCommands.listingLore(catalog, "ja", false, 4,
                new Quote(4, 250, 5400, List.of(new Requirement("ore", 2, 3)), true, false),
                ignored -> Component.text("鉱石"), ignored -> false);
        var plain = lore.stream().map(PlainTextComponentSerializer.plainText()::serialize).toList();
        assertEquals(List.of("", "◆ 販売情報 ◆", "販売数: ×4", "価格: 250 ゴールド",
                "━━━━━━━━━━━━ 必要素材 ━━━━━━━━━━━━", "• 鉱石×2 （所持: 3）", "", "クリックで購入確認へ"), plain);
        assertTrue(lore.stream().allMatch(line -> line.decoration(TextDecoration.ITALIC) == TextDecoration.State.FALSE));
    }

    @Test public void exchangeWithInvalidRecipeShowsReasonNotThePurchaseAction() throws Exception {
        var catalog = MessageCatalog.load(Path.of(""), "");
        var lore = ShopCommands.listingLore(catalog, "ja", true, 5, null, Component::text, ignored -> false);
        assertEquals(List.of("", "◆ 両替情報 ◆", "受取数: ×5",
                "販売設定に不備があるため購入できません", "管理者へお問い合わせください"),
                lore.stream().map(PlainTextComponentSerializer.plainText()::serialize).toList());
    }

    @Test public void purchaseConfirmationSeparatesMissingMaterialsFromCapacityAndHidesClickOnFailure() throws Exception {
        var catalog = MessageCatalog.load(Path.of(""), "");
        var lore = ShopCommands.confirmationLore(catalog, "ja", false,
                new Quote(4, 250, 300, List.of(new Requirement("ore", 6, 2)), true, false),
                2, Component.text("武器"), ignored -> Component.text("鉱石"), ignored -> false);
        var plain = lore.stream().map(PlainTextComponentSerializer.plainText()::serialize).toList();
        assertEquals("◆ 購入確認 ◆", plain.getFirst());
        assertTrue(plain.contains("購入品: 武器 ×4"));
        assertTrue(plain.contains("購入数量: 2"));
        assertTrue(plain.contains("ゴールド: 必要 250 / 所持 300"));
        assertTrue(plain.contains("• 鉱石×6 （所持: 2）"));
        assertTrue(plain.contains("• 鉱石 ×4"));
        assertEquals("必要な対価が不足しています", plain.getLast());

        var full = ShopCommands.confirmationLore(catalog, "ja", false,
                new Quote(1, 0, 0, List.of(), true, true),
                1, Component.text("武器"), Component::text, ignored -> false);
        assertEquals(PlainTextComponentSerializer.plainText().serialize(catalog.component("ja", "P_5935")),
                PlainTextComponentSerializer.plainText().serialize(full.getLast()));
    }

    @Test public void exchangeConfirmationShowsReceivedAmountAndAction() throws Exception {
        var catalog = MessageCatalog.load(Path.of(""), "");
        var lore = ShopCommands.confirmationLore(catalog, "ja", true,
                new Quote(5, 0, 0, List.of(new Requirement("coin", 3, 5)), true, false),
                1, Component.text("上位通貨"), ignored -> Component.text("通貨"), ignored -> true);
        var plain = lore.stream().map(PlainTextComponentSerializer.plainText()::serialize).toList();
        assertEquals("◆ 両替確認 ◆", plain.getFirst());
        assertTrue(plain.contains("受取通貨: 上位通貨 ×5"));
        assertTrue(plain.contains("両替口数: 1"));
        assertEquals("◆ クリックして両替する ◆", plain.getLast());
    }
}
