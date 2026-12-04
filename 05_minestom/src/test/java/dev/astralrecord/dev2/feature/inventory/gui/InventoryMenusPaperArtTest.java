package dev.astralrecord.dev2.feature.inventory.gui;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.zip.ZipFile;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.PlayerSkin;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.ResolvableProfile;
import net.minestom.server.utils.Either;
import org.junit.Test;

public class InventoryMenusPaperArtTest {
    @org.junit.BeforeClass public static void loadRegistries() { net.minestom.server.MinecraftServer.init(); }

    private static final String GLYPHS = "\uea00\uea15\uea01";

    @Test public void onlyConfirmedJavaPackUsesSixRowPanelAndOriginalTitle() {
        Component title = Component.text("装備", NamedTextColor.RED).append(Component.text("画面", NamedTextColor.GRAY, TextDecoration.BOLD));
        assertSame(title, InventoryMenusPaperArt.title(true, false, title));
        for (boolean equipment : List.of(false,true)) {
            Component result = InventoryMenusPaperArt.title(equipment,true,title);
            assertEquals(GLYPHS+"装備画面", PlainTextComponentSerializer.plainText().serialize(result));
            Component panel = result.children().getFirst();
            assertEquals(Key.key("astralrecord:gui"),panel.font());
            assertEquals(NamedTextColor.WHITE,panel.color());
            assertEquals(TextDecoration.State.FALSE,panel.decoration(TextDecoration.ITALIC));
            Component text = result.children().get(1);
            assertEquals(TextColor.color(0xf7dea0),text.color());
            assertEquals(text.color(),text.children().getFirst().color());
            assertEquals(TextDecoration.State.TRUE,text.children().getFirst().decoration(TextDecoration.BOLD));
        }
    }

    @Test public void itemComponentsAndSignedPlayerSkinSurvive() {
        var model = new CustomModelData(List.of(0f,77f),List.of(true),List.of("other"),List.of(NamedTextColor.RED));
        ItemStack base = ItemStack.of(Material.PLAYER_HEAD,7).with(DataComponents.CUSTOM_NAME,Component.text("上"))
                .with(DataComponents.CUSTOM_MODEL_DATA,model);
        ItemStack applied=InventoryMenusPaperArt.navigation("up",base);
        assertEquals(7,applied.amount());
        assertEquals(base.get(DataComponents.CUSTOM_NAME),applied.get(DataComponents.CUSTOM_NAME));
        var updated=applied.get(DataComponents.CUSTOM_MODEL_DATA);
        assertEquals(List.of(910005f,77f),updated.floats());
        assertEquals(model.flags(),updated.flags()); assertEquals(model.strings(),updated.strings()); assertEquals(model.colors(),updated.colors());
        assertNotNull(applied.get(DataComponents.PROFILE));
        assertNotNull(InventoryMenusPaperArt.navigation("up",InventoryMenusPaperArt.icon("up",base)).get(DataComponents.PROFILE));
        ItemStack gameItem=base.with(DataComponents.CUSTOM_MODEL_DATA,new CustomModelData(List.of(12345f),List.of(),List.of(),List.of()));
        assertSame(gameItem,InventoryMenusPaperArt.icon("up",gameItem));
        assertSame(gameItem,InventoryMenusPaperArt.navigation("up",gameItem));
        UUID uuid=UUID.randomUUID();
        ItemStack actual=InventoryMenusPaperArt.head(uuid,"Owner",new PlayerSkin("texture","signature"),ItemStack.of(Material.PLAYER_HEAD));
        GameProfile profile=(GameProfile)((Either.Left<?,?>)actual.get(DataComponents.PROFILE).profile()).value();
        assertEquals(uuid,profile.uuid()); assertEquals("Owner",profile.name());
        assertEquals(List.of(new GameProfile.Property("textures","texture","signature")),profile.properties());
        assertFalse(actual.has(DataComponents.CUSTOM_MODEL_DATA));
        ResolvableProfile.Partial partial=(ResolvableProfile.Partial)((Either.Right<?,?>)InventoryMenusPaperArt.head(uuid,"Owner",null,
                ItemStack.of(Material.PLAYER_HEAD)).get(DataComponents.PROFILE).profile()).value();
        assertEquals(uuid,partial.uuid()); assertEquals("Owner",partial.name());
        assertEquals(new net.minestom.server.color.Color(48,48,48),
                InventoryMenusPaperArt.placeholder(ItemStack.of(Material.LEATHER_HELMET)).get(DataComponents.DYED_COLOR));
        assertSame(ItemStack.AIR, InventoryMenusPaperArt.icon("close",ItemStack.AIR));
    }

    /** 通常はリポジトリの台帳を検査。配布 ZIP 指定時は26.3で有効なオーバーレイまで検査する。 */
    @Test public void packagedModelsMatchManifestAndDistributedArtwork() throws Exception {
        var rows=new ArrayList<String[]>();
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                InventoryMenusPaperArt.class.getResourceAsStream("inventory-menu-icons.tsv")),StandardCharsets.UTF_8))) {
            reader.lines().forEach(line -> rows.add(line.split("\\t")));
        }
        Map<String,JsonObject> catalog=new HashMap<>();
        Path canonical=Path.of("../50_resourcepack/gui-icons.json");
        if (Files.isRegularFile(canonical)) {
            for (JsonElement row:JsonParser.parseString(Files.readString(canonical)).getAsJsonObject().getAsJsonArray("icons"))
                catalog.put(row.getAsJsonObject().get("id").getAsString(),row.getAsJsonObject());
        }
        for(String[] row:rows) {
            if (!catalog.isEmpty()) {
                JsonObject icon=catalog.get(row[3]); assertNotNull(row[3],icon);
                assertEquals(row[0],icon.get("role").getAsString()); assertEquals(row[1],icon.get("base_item").getAsString());
                assertEquals(Integer.parseInt(row[2]),icon.get("custom_model_data").getAsInt());
            }
            ItemStack stack=InventoryMenusPaperArt.icon(row[0],ItemStack.of(Objects.requireNonNull(Material.fromKey(row[1]))));
            assertEquals(Float.valueOf(row[2]),stack.get(DataComponents.CUSTOM_MODEL_DATA).floats().getFirst());
        }
        String path=System.getProperty("astralrecord.menuPack");
        if(path==null) return;
        try(var zip=new ZipFile(path)) {
            JsonArray overlays=read(zip,"pack.mcmeta").getAsJsonObject("overlays").getAsJsonArray("entries");
            var active=new ArrayList<String>();
            for(JsonElement e:overlays){
                var o=e.getAsJsonObject();
                if(format(o.getAsJsonArray("min_format"))<=9701 && format(o.getAsJsonArray("max_format"))>=9701) active.add(o.get("directory").getAsString());
            }
            JsonArray providers=read(zip,effective(zip,active,"assets/astralrecord/font/gui.json")).getAsJsonArray("providers");
            boolean movement=false,panel=false;
            for(JsonElement provider:providers) {
                JsonObject o=provider.getAsJsonObject();
                if(o.has("advances")) {
                    var a=o.getAsJsonObject("advances");
                    movement=a.get("\uea00").getAsInt()==-8 && a.get("\uea01").getAsInt()==-169;
                }
                if(o.has("file") && o.get("file").getAsString().equals("astralrecord:gui/panel_6.png")){
                    panel=o.get("height").getAsInt()==222 && o.get("ascent").getAsInt()==13 &&
                            o.getAsJsonArray("chars").get(0).getAsString().equals("\uea15");
                }
            }
            assertTrue(movement && panel);
            assertNotNull(zip.getEntry(effective(zip,active,"assets/astralrecord/textures/gui/panel_6.png")));
            for(String[] row:rows) {
                String definition="assets/minecraft/items/"+row[1].substring("minecraft:".length())+".json";
                var dispatch=read(zip,effective(zip,active,definition)).getAsJsonObject("model");
                // 一部のアイテムはワールド用の文字列モデルを優先し、通常の GUI は fallback へ進む。
                while (dispatch.get("type").getAsString().equals("minecraft:select")) dispatch=dispatch.getAsJsonObject("fallback");
                assertEquals("minecraft:custom_model_data",dispatch.get("property").getAsString());
                String found=null;
                for(JsonElement e:dispatch.getAsJsonArray("entries")) {
                    var o=e.getAsJsonObject();
                    if(o.get("threshold").getAsDouble()==Integer.parseInt(row[2])) found=o.getAsJsonObject("model").get("model").getAsString();
                }
                assertEquals(row[3],"astralrecord:item/gui/"+row[3],found);
                var model=read(zip,effective(zip,active,"assets/astralrecord/models/item/gui/"+row[3]+".json"));
                String layer=model.getAsJsonObject("textures").get("layer0").getAsString();
                String png="assets/"+layer.replace(":","/textures/")+".png";
                assertNotNull(row[3],zip.getEntry(effective(zip,active,png)));
            }
        }
    }

    private static int format(JsonArray version){return version.get(0).getAsInt()*100+version.get(1).getAsInt();}
    private static String effective(ZipFile zip,List<String> overlays,String name) {
        for (String dir:overlays.reversed()) if(zip.getEntry(dir+"/"+name)!=null) return dir+"/"+name;
        return name;
    }
    private static JsonObject read(ZipFile zip,String name) throws Exception {
        try(var reader=new InputStreamReader(zip.getInputStream(Objects.requireNonNull(zip.getEntry(name),name)),StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }
    @Test public void everyMainMenuButtonResolvesToItsPaperModelOrCharacterHead() {
        for (var button : InventoryMenusLayout.MAIN) {
            var base=ItemStack.of(button.material());
            if ("status".equals(button.role())) {
                assertEquals(Material.PLAYER_HEAD, base.material());
                continue; // 実際の装飾には参加者個人のプロフィールを使う。
            }
            var model=InventoryMenusPaperArt.icon(button.role(),base).get(DataComponents.CUSTOM_MODEL_DATA);
            assertNotNull("専用モデルが未登録: "+button.role()+"/"+button.material(),model);
            if (button.slot()==41) {
                assertEquals("item_protection",button.role());
                assertEquals(Material.SHIELD,button.material());
                assertEquals(List.of(910167f),model.floats());
            }
        }
    }
}
