package dev.astralrecord.dev2.feature.mob;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import java.io.IOException;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.Instance;

public final class FieldMobFixture {
    private FieldMobFixture() {}

    public static CombatMob spawn(Instance instance, Pos position) throws IOException {
        var definition = MobMaster.lowestLevel("field_mob", path -> switch (path) {
            case "Loot/pool", "Loot/table" -> new JsonArray();
            case "Mob/field_mob" -> JsonParser.parseString("""
                    {"id":"field_mob","category":"ENEMY","entityType":"PIG"}
                    """);
            default -> throw new AssertionError(path);
        });
        var mob = new CombatMob(definition, position, ignored -> true, ignored -> CombatDefense.NONE);
        mob.setInstance(instance, position).join();
        return mob;
    }
}
