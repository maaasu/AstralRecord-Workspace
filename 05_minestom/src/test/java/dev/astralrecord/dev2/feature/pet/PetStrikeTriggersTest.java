package dev.astralrecord.dev2.feature.pet;

import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.Test;

import static dev.astralrecord.dev2.feature.pet.PetStrikeTriggers.Trigger.OWNER_DODGE;
import static dev.astralrecord.dev2.feature.pet.PetStrikeTriggers.Trigger.OWNER_HIT;
import static org.junit.Assert.*;

public final class PetStrikeTriggersTest {
    @Test
    public void followUpRequiresThreeHitsAndResetsOnFailedRoll() {
        var definitions = PetStrikeTriggers.parseSkills(JsonParser.parseString("""
                [{"id":"fang","trigger":"OWNER_HIT","effect":"FOLLOW_UP","value":0.75,"chance":0.5,
                  "cooldownSeconds":3,"hitCount":2,"attackCount":3}]
                """));
        var state = new PetStrikeTriggers.State();
        var applied = new ArrayList<Integer>();
        for (int i = 0; i < 6; i++) {
            int event = i;
            state.attack(OWNER_HIT, definitions, List.of("fang"), event,
                    () -> event == 2 ? 0.75 : 0.25, s -> { applied.add(event); return true; });
        }
        assertEquals(List.of(5), applied);
        assertEquals(2, definitions.get("fang").hitCount());
    }

    @Test
    public void counterOnlyCountsDodgeAndCooldownStartsOnlyAfterApplication() {
        var definitions = PetStrikeTriggers.parseSkills(JsonParser.parseString("""
                [{"id":"claw","trigger":"OWNER_DODGE","effect":"COUNTER","value":0.9,"cooldownSeconds":2}]
                """));
        var state = new PetStrikeTriggers.State();
        var attempts = new ArrayList<Long>();
        state.attack(OWNER_HIT, definitions, List.of("claw"), 1, () -> 0, s -> { fail("wrong trigger"); return false; });
        for (long now : new long[]{10, 20, 2019, 2020}) {
            state.attack(OWNER_DODGE, definitions, List.of("claw"), now, () -> 0, s -> {
                attempts.add(now);
                return now != 10;
            });
        }
        assertEquals(List.of(10L, 20L, 2020L), attempts);
    }

    @Test
    public void apiShapesKeepOnlyValidDefinitionsAndLearnedAdultIds() {
        var master = PetData.Master.parse(JsonParser.parseString("""
                {"species":[{"id":"wolf","entityType":"wolf","skills":[
                  {"id":"fang","trigger":"OWNER_HIT","effect":"FOLLOW_UP","value":0.65},
                  {"id":"speed","trigger":"PERIODIC","effect":"ATTACK_SPEED","value":1},
                  {"id":"broken","trigger":"OWNER_DODGE","effect":"COUNTER","value":1,"chance":1e999},
                  {"id":"fraction","trigger":"OWNER_DODGE","effect":"COUNTER","value":1,"hitCount":1.5}
                ]}]}
                """).getAsJsonObject());
        assertEquals(List.of("fang"), List.copyOf(master.species().get("wolf").strikes().keySet()));
        var owner = UUID.randomUUID();
        var adult = UUID.randomUUID();
        var egg = UUID.randomUUID();
        var account = PetData.Account.parse(master, owner, JsonParser.parseString("""
                {"accountId":"%s","instances":[
                  {"accountId":"%s","instanceId":"%s","details":{"skills":[{"id":"fang"},{"id":"fang"},{"id":1}]}},
                  {"accountId":"%s","instanceId":"%s","isEgg":true,"details":{"skills":[{"id":"fang"}]}}
                ]}
                """.formatted(owner, owner, adult, owner, egg)).getAsJsonObject());
        assertEquals(List.of("fang"), account.pets().get(adult).learnedSkills());
        assertTrue(account.pets().get(egg).learnedSkills().isEmpty());
    }
}
