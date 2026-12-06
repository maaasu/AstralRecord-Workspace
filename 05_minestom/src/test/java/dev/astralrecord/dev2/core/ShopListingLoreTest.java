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
import org.junit.Test;

public class ShopListingLoreTest {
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
}
