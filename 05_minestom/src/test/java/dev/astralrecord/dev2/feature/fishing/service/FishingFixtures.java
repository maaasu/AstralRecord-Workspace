package dev.astralrecord.dev2.feature.fishing.service;

import com.google.gson.*;
import dev.astralrecord.dev2.feature.fishing.model.FishingMasters.*;
import java.util.*;
import net.minestom.server.entity.EntityType;

public final class FishingFixtures {
    private FishingFixtures() {}
    public static final FishDefinition FISH = new FishDefinition(1,"fixture_fish","試験の魚",EntityType.COD,
            20,.13,.26,.008,45,.16,.32,"fixture_catch",1,null);
    public static Rules rules() { return new Rules(1,"fixture_rules",10,4,6,1200,40,80,.3,.65,14,100,1200,24,8,.15,6); }
    public static FishingCatalog catalog() {
        return new FishingCatalog(List.of(FISH),List.of(rules()),List.of(new Area(1,"fixture_area","試験の水辺", "fixture_world",
                "fixture_rules",true,List.of(new LevelRange(1,2,List.of(new FishChance("fixture_fish",100)))))),
                id -> FishingFixtures.rewardItem(id));
    }
    public static JsonObject rewardItem(String id) {
        var item = new JsonObject();
        item.addProperty("id", id);
        item.addProperty("category", "material");
        item.addProperty("maxStack", 64);
        return item;
    }
    public static FishingSession.Identity identity() { return new FishingSession.Identity(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID()); }
}
