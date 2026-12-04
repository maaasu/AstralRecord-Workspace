package dev.astralrecord.dev2.feature.character;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.shared.item.ItemAppearance;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.potion.PotionType;
import net.minestom.server.utils.Either;
import org.junit.BeforeClass;
import org.junit.Test;

public class CharacterItemAppearanceTest {
    @BeforeClass public static void registries() { MinecraftServer.init(); }

    @Test public void actualPotionUsesTheGameLimitInBothInventoryAndHotbar() {
        var potion = ItemAppearance.from(JsonParser.parseString("""
                {"id":"30a00002","icon":"POTION","maxStack":64,"customModelData":231002,
                 "appearance":{"potionType":"HEALING","color":null}}
                """).getAsJsonObject());
        ItemStack bag = potion.stack(10, false);
        ItemStack hotbar = new CharacterState.Item("30a00002", "回復ポーション【小】", 10, potion, null).stack();
        for (var stack : List.of(bag, hotbar)) {
            assertEquals(Material.POTION, stack.material());
            assertEquals(10, stack.amount());
            assertEquals(Integer.valueOf(64), stack.get(DataComponents.MAX_STACK_SIZE));
            assertEquals(PotionType.HEALING, stack.get(DataComponents.POTION_CONTENTS).potion());
            assertEquals(List.of(231002f), stack.get(DataComponents.CUSTOM_MODEL_DATA).floats());
        }
        assertEquals(64, potion.stack(1000, false).amount());
        assertEquals(1, potion.stack(10, true).amount());
    }

    @Test public void materialHeadUsesMasterTextureRatherThanDefaultPlayerSkin() {
        JsonObject master = new JsonObject();
        master.addProperty("icon","PLAYER_HEAD");
        master.addProperty("maxStack",64);
        String texture = "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvY2VlYWQ4MjQwMGMzYTQ1NDFhNDFjMmE5ZjdhYjNiNWIzZGJmZGUyNGY3NjAyYWM0OWM2YWMxMWZkODkzMjc2ZSJ9fX0=";
        master.addProperty("iconTexture",texture);
        var appearance = ItemAppearance.from(master);
        for (ItemStack stack : List.of(appearance.stack(7,false),
                new CharacterState.Item("40a00007","アテナのオーブ",7,appearance,null).stack())) {
            assertEquals(Material.PLAYER_HEAD,stack.material());
            GameProfile profile=(GameProfile)((Either.Left<?,?>)stack.get(DataComponents.PROFILE).profile()).value();
            assertEquals(UUID.nameUUIDFromBytes(texture.getBytes(StandardCharsets.UTF_8)), profile.uuid());
            assertEquals(List.of(new GameProfile.Property("textures",texture,null)),profile.properties());
            assertEquals(7,stack.amount());
        }
        for (String invalid : List.of("invalid-base64",Base64.getEncoder().encodeToString(
                "{\"textures\":{\"SKIN\":{\"url\":\"https://example.com/texture/abc\"}}}".getBytes(StandardCharsets.UTF_8)))) {
            master.addProperty("iconTexture",invalid);
            assertFalse(ItemAppearance.from(master).stack(1,false).has(DataComponents.PROFILE));
        }
    }

}
