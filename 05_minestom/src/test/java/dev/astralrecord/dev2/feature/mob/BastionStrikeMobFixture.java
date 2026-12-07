package dev.astralrecord.dev2.feature.mob;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import java.io.IOException;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.Instance;

public final class BastionStrikeMobFixture {
    private BastionStrikeMobFixture() {}

    public static CombatMob spawn(Instance world, Pos position) throws IOException {
        var master = JsonParser.parseString("""
                {"id":"bastion_fixture","category":"ENEMY","entityType":"ZOMBIE",
                 "baseStats":[{"status":"MAX_HEALTH","value":100},{"status":"MAX_SHIELD","value":100}]}
                """).getAsJsonObject();
        var definition = MobMaster.lowestLevel("bastion_fixture", key -> switch (key) {
            case "master-data/health" -> FieldMobFixture.health(1);
            case "Mob/bastion_fixture" -> master;
            default -> throw new AssertionError(key);
        });
        var mob = new CombatMob(definition, position, ignored -> true, ignored -> CombatDefense.NONE);
        mob.setInstance(world, position).join();
        return mob;
    }
}
