package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.status.CharacterSkillStats;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.BeforeClass;
import org.junit.Test;

public final class CharacterStatusLoaderTest {
    private static final UUID USER = new UUID(0, 1);
    private static final UUID ACCOUNT = new UUID(0, 2);
    private static final UUID HELM = new UUID(0, 3);
    private static final UUID WEAPON = new UUID(0, 4);
    private static final UUID LOADOUT = new UUID(0, 5);
    private static final UUID HOTBAR = new UUID(0, 6);
    private static final UUID SKILL = new UUID(0, 8);
    private static final UUID SIGIL = new UUID(0, 9);
    private static final String HOTBAR_METADATA = "{\"castDisk\":{\"actionSlot\":2}}";

    @BeforeClass public static void registries() { MinecraftServer.init(); }

    @Test public void equipReloadAndRemoveReplaceTheMaximum() throws IOException {
        var masters = masters();
        Player player = player();

        load(masters, false).apply(player, true);
        assertHealth(player, 145d, 145f);

        player.setHealth(110f);
        load(masters, true).apply(player, false);
        assertHealth(player, 150d, 110f);

        player.setHealth(150f);
        load(masters, true).apply(player, false);
        assertHealth(player, 150d, 150f);

        load(masters, false).apply(player, false);
        assertHealth(player, 145d, 145f);
    }

    @Test public void reloadUsesTheActualSelectedSlotAndKeepsTheHeldInstanceRoll() throws IOException {
        var masters = masters();
        Player player = player();
        CharacterState initial = load(masters, true);
        initial.apply(player, true);
        assertHealth(player, 150d, 150f);

        player.setHeldItemSlot((byte) 2);
        initial.health().apply(player, false);
        assertHealth(player, 156d, 150f);
        load(masters, true).apply(player, false);
        assertHealth(player, 156d, 150f);

        player.setHeldItemSlot((byte) 0);
        initial.health().apply(player, false);
        assertHealth(player, 150d, 150f);
    }

    @Test public void capsClassGrowthAtTheCurrentMasterMaximum() throws IOException {
        CharacterState state = load(masters(), false, 31);
        assertEquals(31, state.classLevel());
        assertEquals(324.8d, state.health().maximumHealth(0), 1e-9);
    }

    @Test public void retainsSkillOwnershipAndHeldEquipmentDataAlongsideNormalAttack() throws IOException {
        var masters = masters();
        var state = load(masters, false);
        var learned = state.skills().getFirst();
        assertEquals(SKILL, learned.learnedId());
        assertEquals(3, learned.version());
        assertEquals(new CharacterState.Sigil(SIGIL, "fixture_sigil", "fixture_group", 0), learned.sigils().getFirst());

        var item = state.hotbar().get(3);
        assertEquals(HOTBAR_METADATA, item.metadata());
        assertEquals(WEAPON.toString(), item.instance().get("equipmentInstanceId").getAsString());
        item.instance().addProperty("durabilityValue", 0);
        assertEquals(75, item.instance().get("durabilityValue").getAsInt());
        var player = player();
        state.apply(player, true);
        var projected = player.getInventory().getItemStack(2);
        assertTrue(item.matches(projected));
        assertFalse(item.matches(projected.withAmount(2)));
        assertEquals(WEAPON, state.combat().weapon(2).instanceId());

        var stats = CharacterSkillStats.from(state, 2, masters);
        assertEquals("SWORD", stats.weaponTag());
        assertEquals(37d, stats.values().get("MAX_MANA"), 0d);
        assertEquals(107d, stats.values().get("MAX_ENERGY"), 0d);
        assertEquals(15d, stats.values().get("CAST_TIME_REDUCTION"), 0d);
        assertEquals(5d, stats.values().get("SKILL_DAMAGE_INCREASE"), 0d);
    }

    private static CharacterState load(MasterData.Snapshot masters, boolean helmetEquipped) throws IOException {
        return load(masters, helmetEquipped, 1);
    }

    private static CharacterState load(MasterData.Snapshot masters, boolean helmetEquipped, int classLevel) throws IOException {
        var loader = new CharacterLoader((request, missing) -> switch (request) {
            case String path when path.equals("User/" + USER) -> json("""
                    {"uuid":"%s","accountId":"%s","isDeleted":false}
                    """.formatted(USER, ACCOUNT));
            case String path when path.equals("Account?user_id=" + USER) -> json("""
                    [{"uuid":"%s","userId":"%s","isDeleted":false,"isActive":true,"accountName":"fixture",
                      "mode":0,"slotIndex":0,"level":5,"totalExperience":0,"classId":"adventurer",
                      "classLevel":%d,"classExperience":0,"controlsVersion":0,"selectedHotbarSlot":0,"viewYaw":0,"viewPitch":0}]
                    """.formatted(ACCOUNT, USER, classLevel));
            case String path when path.equals("Inventory?account_id=" + ACCOUNT) -> json("""
                    [{"accountId":"%s","inventoryId":"%s","inventoryProfile":"GAME","inventoryType":"HOTBAR",
                      "isDeleted":false,"isEnabled":true}]
                    """.formatted(ACCOUNT, HOTBAR));
            case String path when path.equals("Inventory/" + HOTBAR + "/entries") -> {
                var rows = json("""
                    [{"inventoryId":"%s","slotIndex":3,"itemId":"fixture_weapon","itemCategory":"EQUIPMENT",
                      "quantity":1,"instanceId":"%s","instanceType":"EQUIPMENT","isDeleted":false}]
                    """.formatted(HOTBAR, WEAPON)).getAsJsonArray();
                rows.get(0).getAsJsonObject().addProperty("metadataJson", HOTBAR_METADATA);
                yield rows;
            }
            case String path when path.equals("equipment/loadouts?account_id=" + ACCOUNT + "&loadout_profile=GAME") -> json("""
                    [{"accountId":"%s","equipmentLoadoutId":"%s","isActive":true,"isDeleted":false,"slots":[
                      {"equipmentLoadoutId":"%s","slotType":"HEAD","slotIndex":0,"equipmentInstanceId":"%s","isDeleted":%b}
                    ]}]
                    """.formatted(ACCOUNT, LOADOUT, LOADOUT, HELM, !helmetEquipped));
            case String path when path.equals("equipment/instances/" + HELM) -> equipment(HELM, "20a00009", 5);
            case String path when path.equals("equipment/instances/" + WEAPON) -> equipment(WEAPON, "fixture_weapon", 6);
            case String path when path.equals("account-skills/" + ACCOUNT) -> json("""
                    [{"accountId":"%s","learnedSkillId":"%s","skillId":"fixture_skill","level":2,"version":3,
                      "sigils":[{"learnedSkillSigilId":"%s","sigilId":"fixture_sigil","equipGroupId":"fixture_group","slotIndex":0}]}]
                    """.formatted(ACCOUNT, SKILL, SIGIL));
            default -> throw new IOException("想定外のキャラクター取得 " + request);
        }, masters);
        return loader.load(USER).state();
    }

    private static JsonElement equipment(UUID instance, String itemId, int hp) {
        var item = json("""
                {"accountId":"%s","equipmentInstanceId":"%s","itemId":"%s","durabilityMax":90,"durabilityValue":75,
                 "statRolls":[{"status":"MAX_HEALTH","min":"%d","max":"%d","sortOrder":1}]}
                """.formatted(ACCOUNT, instance, itemId, hp, hp)).getAsJsonObject();
        if (WEAPON.equals(instance)) item.getAsJsonArray("statRolls").addAll(json("""
                [{"status":"MAX_MANA","min":"20","max":"24"},
                 {"status":"MAX_ENERGY","min":"7","max":"7"},
                 {"status":"CAST_TIME_REDUCTION","min":"10","max":"20"},
                 {"status":"SKILL_DAMAGE_INCREASE","min":"4","max":"6"}]
                """).getAsJsonArray());
        return item;
    }

    private static MasterData.Snapshot masters() throws IOException {
        return new MasterData(request -> switch (request) {
            case "master-data/health" -> json("""
                    {"lastSeedRunId":"00000000-0000-0000-0000-000000000007",
                     "lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-05T00:00:00Z"}
                    """);
            case "master-data/runtime-filebase" -> json("""
                    {"schemaVersion":1,"files":[]}
                    """);
            // v1.0.adventurer.yml の基礎・成長と、v1.20a00009.nox_armor_helmet.yml の集計用定義を固定する。
            case "Class/details?offset=0&limit=100", "Class/details?offset=0&limit=1&generation=fixture" -> page("""
                    {"schemaVersion":1,"id":"adventurer","name":"冒険者","maxLevel":30,"baseStats":[
                       {"status":"MAX_HEALTH","value":105},{"status":"VITALITY","value":5}
                     ],"growthPerLevel":[{"status":"MAX_HEALTH","value":5},{"status":"VITALITY","value":0.6}]}
                    """);
            case "Item/details?offset=0&limit=100&generation=fixture" -> page("""
                    {"schemaVersion":1,"id":"20a00009","name":"ノクスヘルム","icon":"LEATHER_HELMET",
                     "equipment":{"slot":"HEAD","stats":[
                       {"status":"DEFENSE","type":"FLAT","value":{"min":"3","max":"3"}},
                       {"status":"MAX_HEALTH","type":"FLAT","value":{"min":"5","max":"5"}}
                     ]}}
                    """, """
                    {"schemaVersion":1,"id":"fixture_weapon","name":"試験用の武器","icon":"PAPER",
                     "equipment":{"slot":"WEAPON","tag":"SWORD","stats":[]}}
                    """);
            case "Skill/details?offset=0&limit=100&generation=fixture" -> page();
            default -> throw new IOException("想定外のマスター取得 " + request);
        }).refresh();
    }

    private static JsonObject page(String... masters) {
        var page = new JsonObject();
        page.addProperty("generation", "fixture");
        page.addProperty("total", masters.length);
        var wrappers = new JsonArray();
        for (String master : masters) {
            var row = new JsonObject();
            row.add("master", json(master));
            wrappers.add(row);
        }
        page.add("items", wrappers);
        return page;
    }

    private static JsonElement json(String text) {
        return JsonParser.parseString(text);
    }

    private static Player player() {
        return new Player(new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        }, new GameProfile(USER, "fixture")) {
            // 視線移動のためのワールドを用意せず、HPと装備の投影は実際のPlayerで確認する。
            @Override public void setView(float yaw, float pitch) {}
        };
    }

    private static void assertHealth(Player player, double maximum, float current) {
        assertEquals(maximum, player.getAttributeValue(Attribute.MAX_HEALTH), 0d);
        assertEquals(current, player.getHealth(), 0f);
    }
}
