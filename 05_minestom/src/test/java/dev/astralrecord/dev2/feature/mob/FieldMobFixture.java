package dev.astralrecord.dev2.feature.mob;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.NormalAttack;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.minestom.server.entity.EntityType;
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

    public static CombatMob witchForMitigationTest(Pos spawn) {
        var definition = new MobMaster.Definition("fixture", 1, EntityType.WITCH, Component.text("witch"), 20,
                CombatDefense.NONE, new MobMaster.Behavior(10, 15, 15, false, 100),
                new MobMaster.Offense(NormalAttack.Kind.MAGIC, 20, 100, 0, 1, 8, 0),
                Map.of("MAGIC_ATTACK", 100d, "INTELLIGENCE", 0d, "ATTACK", 0d,
                        "ACCURACY", 100d, "CRITICAL_RATE", 0d), "witch");
        var field = new MobMaster.FieldDefinition(definition, "ENEMY", 0, new JsonObject(),
                new MobMaster.FieldDrops(List.of(), null, 0, 0), null, false);
        return new CombatMob(field, spawn, ignored -> true, ignored -> CombatDefense.NONE);
    }
}
