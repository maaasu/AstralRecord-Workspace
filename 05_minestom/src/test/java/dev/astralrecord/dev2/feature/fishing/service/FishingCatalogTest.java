package dev.astralrecord.dev2.feature.fishing.service;

import static org.junit.Assert.*;
import com.google.gson.*;
import dev.astralrecord.dev2.feature.fishing.model.FishingMasters.*;
import java.io.IOException;
import java.util.*;
import org.junit.Test;

public final class FishingCatalogTest {
    @Test public void lowerHighestBandAndPercentBoundariesArePreserved() {
        var catalog=FishingFixtures.catalog(); assertNull(catalog.find("fixture_world",0));
        assertNull(catalog.find("other_world",1));
        var definition=catalog.find("world:fixture_world",999);
        assertEquals(1,definition.range().minLevel()); assertSame(FishingFixtures.FISH,definition.draw(0));
        assertSame(FishingFixtures.FISH,definition.draw(99.999));
        assertThrows(IllegalArgumentException.class,()->definition.draw(Double.NaN));
    }
    @Test public void invalidRangesRatesAndDuplicateWorldsFail() {
        assertThrows(IllegalArgumentException.class,()->new LevelRange(1,1,List.of(new FishChance("f",99))));
        var range=new LevelRange(1,1,List.of(new FishChance("fixture_fish",100)));
        assertThrows(IllegalArgumentException.class,()->new Area(1,"a","a","w","fixture_rules",true,List.of(range,range)));
        assertThrows(IllegalArgumentException.class,()->new FishingCatalog(List.of(FishingFixtures.FISH),List.of(FishingFixtures.rules()),
                List.of(new Area(1,"a","a","w","fixture_rules",true,List.of(range)),
                        new Area(1,"b","b","w","fixture_rules",true,List.of(range))),id->new JsonObject()));
    }
    @Test public void missingItemAndUnconnectedLootFailClosed() {
        assertThrows(IllegalArgumentException.class,()->new FishingCatalog(List.of(FishingFixtures.FISH),List.of(),List.of(),id->null));
        var f=FishingFixtures.FISH;
        var loot=new FishDefinition(1,f.id(),f.name(),f.entityType(),f.maxHealth(),f.swimSpeed(),f.fleeSpeed(),f.pullPerTick(),
                f.biteChancePercent(),f.landFleeSpeed(),f.hopSpeed(),f.caughtItemId(),1,"future_loot");
        assertThrows(IllegalArgumentException.class,()->new FishingCatalog(List.of(loot),List.of(),List.of(),
                id->FishingFixtures.rewardItem(id)));
    }
    @Test public void invalidRewardIsRejectedBeforeItCanBeCaught() {
        for (String category : List.of("orb", "currency", " CuRrEnCy ", "equipment", "pet", "pet_egg", "")) {
            assertThrows(IllegalArgumentException.class, () -> new FishingCatalog(
                    List.of(FishingFixtures.FISH), List.of(), List.of(), id -> {
                        var item = FishingFixtures.rewardItem(id);
                        item.addProperty("category", category);
                        return item;
                    }));
        }
        assertThrows(IllegalArgumentException.class, () -> new FishingCatalog(
                List.of(FishingFixtures.FISH), List.of(), List.of(), id -> FishingFixtures.rewardItem("wrong")));
        for (Object invalid : List.of(0, 1.25, "64")) {
            assertThrows(IllegalArgumentException.class, () -> new FishingCatalog(
                    List.of(FishingFixtures.FISH), List.of(), List.of(), id -> {
                        var item = FishingFixtures.rewardItem(id);
                        if (invalid instanceof Number number) item.addProperty("maxStack", number);
                        else item.addProperty("maxStack", invalid.toString());
                        return item;
                    }));
        }
    }

    @Test public void loadUsesExactPaperEndpointsAndRejectsMalformedArray() throws Exception {
        var paths=new ArrayList<String>();
        var c=FishingCatalog.load(path->{ paths.add(path);return new JsonArray(); },id->null);
        assertEquals(List.of("fishing/fish","fishing/rules","fishing/areas"),paths); assertEquals(0,c.size());
        assertThrows(IOException.class,()->FishingCatalog.load(path->new JsonObject(),id->null));
    }
}
