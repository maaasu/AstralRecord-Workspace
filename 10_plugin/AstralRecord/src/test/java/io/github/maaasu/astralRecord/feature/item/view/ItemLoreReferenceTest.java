package io.github.maaasu.astralRecord.feature.item.view;

import io.github.maaasu.astralRecord.feature.item.model.ItemModel;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ObjectComponent;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.object.PlayerHeadObjectContents;
import net.kyori.adventure.text.object.SpriteObjectContents;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ItemLoreReferenceTest {
    @Test
    void masterTextKeepsNamesAndDecoratesEachExplicitReference() {
        ItemModel head = mock(ItemModel.class);
        when(head.getName()).thenReturn("オーブ");
        when(head.getIcon()).thenReturn("PLAYER_HEAD");
        String profile = Base64.getEncoder().encodeToString(
            "{\"textures\":{\"SKIN\":{\"url\":\"https://textures.minecraft.net/texture/abc123\"}}}".getBytes(StandardCharsets.UTF_8));
        when(head.getIconTexture()).thenReturn(profile);
        Component source = ItemLoreReference.resolveText(Component.text("オーブと{item:orb}と{item:missing}"),
            id -> id.equals("orb") ? head : null);
        assertEquals("オーブとオーブと未登録のアイテム", PlainTextComponentSerializer.plainText().serialize(source));
        List<Component> prepared = ItemLoreReference.render(List.of(source), id -> id.equals("orb") ? head : null, true, false);
        List<ObjectComponent> icons = descendants(prepared.getFirst()).filter(ObjectComponent.class::isInstance)
            .map(ObjectComponent.class::cast).toList();
        var bedrock = ItemLoreReference.render(List.of(Component.text("{item:orb}")), id -> head, false, false);
        assertEquals("オーブ", PlainTextComponentSerializer.plainText().serialize(bedrock.getFirst()));
        assertFalse(descendants(bedrock.getFirst()).anyMatch(ObjectComponent.class::isInstance));
        assertEquals(1, icons.size());
        var contents = assertInstanceOf(PlayerHeadObjectContents.class, icons.getFirst().contents());
        assertEquals(profile, contents.profileProperties().getFirst().value());
    }

    @Test
    void selectsGuiSpriteRegisteredForTheCustomItemModel() {
        ItemModel sword = mock(ItemModel.class);
        when(sword.getIcon()).thenReturn("WOODEN_SWORD");
        when(sword.getCustomModelData()).thenReturn(21001);
        var rendered = assertInstanceOf(ObjectComponent.class, ItemLoreReference.icon(sword, true));
        var sprite = assertInstanceOf(SpriteObjectContents.class, rendered.contents());
        assertEquals("minecraft:items", sprite.atlas().asString());
        assertEquals("astralrecord:item/custom/nox_sword_gui", sprite.sprite().asString());
    }

    @Test
    void usesTheFangShieldInventorySpriteOrTheCrossVersionVanillaShieldIcon() {
        ItemModel shield = mock(ItemModel.class);
        when(shield.getIcon()).thenReturn("SHIELD");
        when(shield.getCustomModelData()).thenReturn(220035);
        var packed = assertInstanceOf(ObjectComponent.class, ItemLoreReference.icon(shield, true));
        assertEquals("astralrecord:item/custom/fang_shield_gui", ((SpriteObjectContents) packed.contents()).sprite().asString());
        var vanilla = assertInstanceOf(ObjectComponent.class, ItemLoreReference.icon(shield, false));
        var pictogram = (SpriteObjectContents) vanilla.contents();
        assertEquals("minecraft:gui", pictogram.atlas().asString());
        assertEquals("minecraft:container/slot/shield", pictogram.sprite().asString());
    }

    @Test
    void oldPacksOmitChestSpritesWithoutAffectingTheName() {
        ItemModel chest = mock(ItemModel.class);
        when(chest.getIcon()).thenReturn("ENDER_CHEST");
        assertNull(ItemLoreReference.icon(chest, false));
        var icon = assertInstanceOf(TranslatableComponent.class, ItemLoreReference.icon(chest, true));
        assertEquals("astralrecord.item_lore.chest_sprite", icon.key());
        assertEquals("", icon.fallback());
        var argument = assertInstanceOf(ObjectComponent.class, icon.arguments().getFirst().value());
        assertEquals("astralrecord:item/lore/ender_chest", ((SpriteObjectContents) argument.contents()).sprite().asString());
    }

    @Test
    void leavesUnmarkedLoreAndUnresolvedReferencesUntouched() {
        var source = List.of(Component.text("普通の説明"), ItemLoreReference.name("missing", Component.text("素材")));
        assertSame(source, ItemLoreReference.render(source, id -> null, true, true));
    }

    private static Stream<Component> descendants(Component root) {
        return Stream.concat(Stream.of(root), root.children().stream().flatMap(ItemLoreReferenceTest::descendants));
    }
}
