package dev.astralrecord.dev2.feature.status;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;

public class FishingRodStatsTest {
    private final UUID rod = UUID.randomUUID(), hat = UUID.randomUUID();

    private static JsonObject json(String text) { return JsonParser.parseString(text).getAsJsonObject(); }
    private static JsonObject equipment(String slot, String tag, String stats) {
        return json("""
                {"equipment":{"slot":"%s","tag":"%s","stats":[%s]}}
                """.formatted(slot,tag,stats));
    }
    private static JsonObject item(UUID id, String name, String rolls) {
        return json("""
                {"equipmentInstanceId":"%s","itemId":"%s","statRolls":[%s]}
                """.formatted(id,name,rolls));
    }
    private static String flat(String status, double value) {
        return """
                {"status":"%s","type":"FLAT","value":%s}
                """.formatted(status,value);
    }
    private static String roll(String status, double min, double max) {
        return """
                {"status":"%s","min":"%s","max":"%s","sortOrder":0}
                """.formatted(status,min,max);
    }

    @Test public void usesLevelAndAttackFromRodOnlyButDistanceFromAllGear() {
        var rodDef = equipment("TOOL","FISHING_ROD",
                flat("FISHING_LEVEL",2)+","+flat("CAST_DISTANCE",5)+","+flat("ATTACK",10));
        var hatDef = equipment("HEAD","HAT",flat("CAST_DISTANCE",2)+","+flat("ATTACK",40)+","+flat("FISHING_LEVEL",50));
        var stock = Map.of("rod",rodDef,"hat",hatDef);
        var owned = item(rod,"rod",roll("FISHING_LEVEL",3,4.75)+","+roll("CAST_DISTANCE",5,5)+","+roll("ATTACK",10,14));
        var armor = item(hat,"hat",roll("CAST_DISTANCE",2,2)+","+roll("ATTACK",40,40)+","+roll("FISHING_LEVEL",50,50));
        var combat = CharacterCombat.calculate(0,10,"adventurer",1,Map.of(),List.of(armor),Map.of(1,owned),stock::get);
        var stats = combat.fishingRod(0,rod,() -> .5);
        assertEquals(4,stats.level());
        assertEquals(7,stats.castDistance(),1e-9);
        assertEquals(12,stats.rodAttack(),1e-9);
        assertNull(combat.weapon(0));
        assertNull(combat.fishingRod(0,UUID.randomUUID(),() -> .5));
        assertNull(combat.fishingRod(1,rod,() -> .5));
    }

    @Test public void oldRodOnlyUsesLevelFallbackAndMustHavePositiveCastDistance() {
        var definition = equipment("TOOL","FISHING_ROD",flat("FISHING_LEVEL",2)+","+flat("ATTACK",99)+","+flat("CAST_DISTANCE",5));
        var owned = item(rod,"rod",roll("CAST_DISTANCE",5,5));
        var valid = CharacterCombat.calculate(0,10,"adventurer",1,Map.of(),List.of(),Map.of(1,owned),id -> definition);
        var stats = valid.fishingRod(0,rod,() -> 0);
        assertEquals(2,stats.level());
        assertEquals(10,stats.rodAttack(),1e-9);
        var noDistance = CharacterCombat.calculate(0,10,"adventurer",1,Map.of(),List.of(),
                Map.of(1,item(rod,"rod","")),id -> definition);
        assertNull(noDistance.fishingRod(0,rod,() -> 0));
        owned.addProperty("durabilityMax",100);
        owned.addProperty("durabilityValue",0);
        var broken = CharacterCombat.calculate(0,10,"adventurer",1,Map.of(),List.of(),Map.of(1,owned),id -> definition);
        assertNull(broken.fishingRod(0,rod,() -> 0));
    }
}
