package dev.astralrecord.dev2.feature.mob;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import java.io.IOException;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.Instance;

public final class FieldMobFixture {
    private FieldMobFixture() {}

    static JsonObject health(int revision) {
        var health = new JsonObject();
        health.addProperty("lastSeedRunStatus", "SUCCEEDED");
        health.addProperty("lastSucceededAt", "2026-12-05T00:00:00Z");
        health.addProperty("lastSeedRunId", new java.util.UUID(0, revision).toString());
        return health;
    }

    public static CombatMob spawn(Instance instance, Pos position) throws IOException {
        return spawn(instance, position, new JsonObject());
    }

    public static CombatMob spawn(Instance instance, Pos position, JsonObject drops) throws IOException {
        var master = JsonParser.parseString("""
                {"id":"field_mob","category":"ENEMY","entityType":"PIG"}
                """).getAsJsonObject();
        master.add("drops", drops);
        var definition = MobMaster.lowestLevel("field_mob", path -> switch (path) {
            case "master-data/health" -> health(1);
            case "Mob/field_mob" -> master;
            default -> throw new AssertionError(path);
        });
        var mob = new CombatMob(definition, position, ignored -> true, ignored -> CombatDefense.NONE);
        mob.setInstance(instance, position).join();
        return mob;
    }
}
