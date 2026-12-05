package dev.astralrecord.dev2.feature.status;

import static org.junit.Assert.assertEquals;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;

public final class CharacterHealthTest {
    private static final Map<String, Double> ADVENTURER = Map.of("MAX_HEALTH", 105d, "VITALITY", 5d);
    private static final double DELTA = 1e-9;

    @Test public void optionalEnhancementScalesOnlyTheRolledValue() {
        // モス・メイル プレート 20a00463 のHPに関わる定義と強化1・2段階。
        var mossMail = json("""
                {"equipment":{"slot":"CHEST","requiredLevel":5,"stats":[
                    {"status":"DEFENSE","type":"FLAT","value":{"min":"11","max":"11"}},
                    {"status":"MAX_HEALTH","type":"FLAT","value":{"min":"15","max":"15"},
                     "random":{"offsetMin":0,"offsetMax":0,"step":1,"zeroChance":0.85}}
                ],"enhance":{"levels":[
                    {"level":1,"statIncrease":[{"status":"MAX_HEALTH","type":"SCALAR","value":"1.10"}]},
                    {"level":2,"statIncrease":[{"status":"MAX_HEALTH","type":"SCALAR","value":"0.10"}]},
                    {"level":3,"statIncrease":[{"status":"MAX_HEALTH","type":"SCALAR","value":"0.10"}]}
                ]}}}
                """);
        var gear = instance(1, "20a00463", """
                "enhanceLevel":2,"durabilityMax":120,"durabilityValue":115,
                "statRolls":[{"status":"MAX_HEALTH","min":"15","max":"15","sortOrder":1}],
                "enchants":[{"status":"MAX_HEALTH","type":"FLAT","value":4}]
                """);
        var masters = Map.of("20a00463", mossMail);
        var unenchanted = gear.deepCopy();
        unenchanted.remove("enchants");
        assertEquals(163d, calculate(List.of(unenchanted), Map.of(), masters).maximumHealth(0), DELTA);
        unenchanted.addProperty("enhanceLevel", 1);
        assertEquals(161.5d, calculate(List.of(unenchanted), Map.of(), masters).maximumHealth(0), DELTA);
        assertEquals(167d, calculate(List.of(gear), Map.of(), masters).maximumHealth(0), DELTA);

        var missingRoll = gear.deepCopy();
        missingRoll.remove("statRolls");
        assertEquals(149d, calculate(List.of(missingRoll), Map.of(), masters).maximumHealth(0), DELTA);

        var broken = gear.deepCopy();
        broken.addProperty("durabilityValue", 0);
        assertEquals(145d, calculate(List.of(broken), Map.of(), masters).maximumHealth(0), DELTA);
    }

    @Test public void combinesRangesAndUsesTheLastMultiplierWithinEachPiece() {
        var master = json("""
                {"equipment":{"slot":"HEAD","stats":[
                    {"status":"MAX_HEALTH","type":"FLAT","value":1},
                    {"status":"MAX_HEALTH","type":"SCALAR","value":1}
                ],"enhance":{"levels":[{"level":1,"statIncrease":[
                    {"status":"MAX_HEALTH","type":"SCALAR","value":2},
                    {"status":"VITALITY","type":"FLAT","value":"1~2"}
                ]}]}}}
                """);
        var rune = json("""
                {"rune":{"stats":[
                    {"status":"MAX_HEALTH","type":"SCALAR","value":"-3~2"},
                    {"status":"VITALITY","type":"FLAT","value":"0.5~1.5"}
                ]}}
                """);
        var gear = instance(1, "hat", """
                "enhanceLevel":1,
                "statRolls":[
                    {"status":"MAX_HEALTH","min":"-6~2","max":"2","sortOrder":99},
                    {"status":"MAX_HEALTH","min":"55","max":"55","sortOrder":1},
                    {"status":"VITALITY","min":"1","max":"3"}
                ],
                "enchants":[
                    {"status":"MAX_HEALTH","type":"FLAT","value":1},
                    {"status":"MAX_HEALTH","type":"SCALAR","value":6},
                    {"status":"VITALITY","type":"FLAT","value":2}
                ],
                "runes":[{"itemId":"rune"}]
                """);
        var scalarOnly = instance(2, "hat", """
                "statRolls":[{"status":"MAX_HEALTH","min":"8","max":"8","sortOrder":1}]
                """);
        var masters = Map.of("hat", master, "rune", rune);

        // HPは [-5,3] と [-3,2] の積 [-10,15] の平均。VITの平均6.5は2倍。
        assertEquals(160.5d, calculate(List.of(gear, scalarOnly), Map.of(), masters).maximumHealth(0), DELTA);
        gear.remove("runes");
        assertEquals(150d, calculate(List.of(gear, scalarOnly), Map.of(), masters).maximumHealth(0), DELTA);
    }

    @Test public void includesLoadoutAndOnlyTheActuallySelectedMainHand() {
        var accessory = flat(1, "watch", "MAX_HEALTH", 60);
        var subweapon = flat(2, "shield", "MAX_HEALTH", 7);
        var twoHanded = flat(3, "greatsword", "MAX_HEALTH", 11);
        var oneHanded = flat(4, "sword", "MAX_HEALTH", 6);
        var masters = Map.of(
                "watch", json("""
                        {"equipment":{"slot":"ACCESSORY","requiredLevel":50}}
                        """),
                "shield", json("""
                        {"equipment":{"slot":"SUBWEAPON"}}
                        """),
                "greatsword", json("""
                        {"equipment":{"slot":"WEAPON","handType":"TWO"}}
                        """),
                "sword", json("""
                        {"equipment":{"slot":"WEAPON","handType":"ONE"}}
                        """));
        var bar = Map.of(1, twoHanded, 2, oneHanded, 3, accessory, 10, subweapon);
        var health = calculate(List.of(accessory, subweapon, subweapon.deepCopy()), bar, masters);
        assertEquals(216d, health.maximumHealth(0), DELTA);
        assertEquals(218d, health.maximumHealth(1), DELTA);
        assertEquals(212d, health.maximumHealth(2), DELTA);
        assertEquals(212d, health.maximumHealth(8), DELTA);
        assertEquals(145d, calculate(List.of(), Map.of(10, subweapon), masters).maximumHealth(0), DELTA);
    }

    @Test public void checksRequirementsBeforeAddingAnyEquipment() {
        var booster = flat(1, "booster", "VITALITY", 10);
        var gated = flat(2, "gated", "MAX_HEALTH", 20);
        var maps = Map.of(
                "booster", json("""
                        {"equipment":{"slot":"ACCESSORY"}}
                        """),
                "gated", json("""
                        {"equipment":{"slot":"HEAD","requiredLevel":5,
                         "requiredClasses":[{"classId":"ADVENTURER","level":3},"swordsman"],
                         "requiredStatuses":[{"status":"VITALITY","value":11}]}}
                        """));
        assertEquals(165d, calculate(List.of(booster, gated), Map.of(), maps).maximumHealth(0), DELTA);
        var classBonuses = Map.of("MAX_HEALTH", 105d, "VITALITY", 6d);
        assertEquals(187d, CharacterHealth.calculate(0, 5, "adventurer", 3, classBonuses,
                List.of(booster, gated), Map.of(), maps::get).maximumHealth(0), DELTA);
        assertEquals(147d, CharacterHealth.calculate(0, 4, "adventurer", 3, classBonuses,
                List.of(gated), Map.of(), maps::get).maximumHealth(0), DELTA);
        assertEquals(147d, CharacterHealth.calculate(0, 5, "adventurer", 2, classBonuses,
                List.of(gated), Map.of(), maps::get).maximumHealth(0), DELTA);
        assertEquals(167d, CharacterHealth.calculate(2, 5, "adventurer", 3, classBonuses,
                List.of(gated), Map.of(), maps::get).maximumHealth(0), DELTA);
    }

    @Test public void countsOnlyUsableUniquePiecesAndRecalculatesWhenMainHandChanges() {
        var helmet = instance(1, "set_hat", "\"enhanceLevel\":0");
        var chest = instance(2, "set_chest", "\"enhanceLevel\":0");
        var legs = instance(3, "set_legs", "\"enhanceLevel\":0");
        var boots = instance(4, "set_boots", "\"durabilityMax\":5,\"durabilityValue\":0");
        var shield = instance(5, "set_shield", "\"enhanceLevel\":0");
        var twoHand = instance(6, "greatsword", "\"enhanceLevel\":0");
        var gated = instance(7, "locked_piece", "\"enhanceLevel\":0");
        Map<String, JsonObject> items = Map.of(
                "set_hat", setPiece("HEAD"),
                "set_chest", setPiece("CHEST"),
                "set_legs", setPiece("LEGS"),
                "set_boots", setPiece("FEET"),
                "set_shield", setPiece("SUBWEAPON"),
                "locked_piece", json("""
                        {"equipment":{"slot":"ACCESSORY","setId":"debug_armor_set","requiredLevel":51}}
                        """),
                "greatsword", json("""
                        {"equipment":{"slot":"WEAPON","handType":"TWO"}}
                        """));
        // 2点と4点の効果は累積。耐久切れ、必要Lv未達、同じ個体のミラーは数えない。
        var definition = json("""
                {"pieces":[{"count":2,"stats":[{"status":"VITALITY","type":"SCALAR","value":"0.1"}]},
                           {"count":4,"stats":[{"status":"MAX_HEALTH","type":"FLAT","value":"20"}]},
                           {"count":5,"stats":[{"status":"MAX_HEALTH","type":"FLAT","value":"99"}]}]}
                """);
        var state = CharacterHealth.calculate(0, 50, "adventurer", 3, ADVENTURER,
                List.of(helmet, helmet.deepCopy(), chest, legs, boots, shield, gated),
                Map.of(1, twoHand, 10, shield), items::get, ignored -> definition);
        assertEquals(167d, state.maximumHealth(1), DELTA);
        assertEquals(147d, state.maximumHealth(0), DELTA);
        assertEquals(145d, CharacterHealth.calculate(0, 50, "adventurer", 3, ADVENTURER,
                List.of(helmet), Map.of(), items::get, ignored -> definition).maximumHealth(0), DELTA);
    }

    private static JsonObject setPiece(String slot) {
        return json("""
                {"equipment":{"slot":"%s","setId":"debug_armor_set"}}
                """.formatted(slot));
    }

    private static CharacterHealth calculate(List<JsonObject> loadout, Map<Integer, JsonObject> hotbar,
                                             Map<String, JsonObject> items) {
        return CharacterHealth.calculate(0, 50, "adventurer", 3, ADVENTURER, loadout, hotbar, items::get);
    }

    private static JsonObject flat(int id, String itemId, String status, int value) {
        return instance(id, itemId, """
                "statRolls":[{"status":"%s","min":"%d","max":"%d"}]
                """.formatted(status, value, value));
    }

    private static JsonObject instance(int id, String itemId, String fields) {
        return json("""
                {"equipmentInstanceId":"%s","itemId":"%s",%s}
                """.formatted(new UUID(0, id), itemId, fields));
    }

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }
}
