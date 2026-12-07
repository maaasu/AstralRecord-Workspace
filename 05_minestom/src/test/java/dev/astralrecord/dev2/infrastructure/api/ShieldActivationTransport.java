package dev.astralrecord.dev2.infrastructure.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

/** 習得済みだが装着していない盾起動と、装着済みのシールドリチャージを再現する。 */
public final class ShieldActivationTransport {
    private ShieldActivationTransport() {}

    public static AstralApi connect(Path root, Map<UUID, Boolean> learnedShield) throws IOException {
        var common = new StorageTransportFixture();
        UUID recharge = UUID.randomUUID();
        return common.connect(root, request -> {
            var path = request.uri().getPath();
            if (path.startsWith("/api/account-skills/")) {
                var account = UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
                var response = new JsonArray();
                response.add(row(account, recharge, "administrator_shield_recharge"));
                if (learnedShield.getOrDefault(account, false))
                    response.add(row(account, UUID.randomUUID(), "swordsman_shield_activate"));
                return new AstralApi.Reply(200, response.toString());
            }
            if (path.equals("/api/skill-bind-presets")) {
                var account = UUID.fromString(request.uri().getQuery().substring("account_id=".length()));
                var response = new JsonArray();
                for (int i = 1; i <= 9; i++) {
                    var row = new JsonObject();
                    row.addProperty("accountId", account.toString());
                    row.addProperty("presetIndex", i);
                    row.addProperty("isSelected", i == 1);
                    row.addProperty("isUnlocked", i <= 3);
                    row.addProperty("version", 1);
                    var passive = new JsonArray();
                    if (i == 1) passive.add(recharge.toString());
                    row.add("passiveSkillSlots", passive);
                    response.add(row);
                }
                return new AstralApi.Reply(200, response.toString());
            }
            return common.send(request);
        });
    }

    private static JsonObject row(UUID account, UUID learned, String skill) {
        var row = new JsonObject();
        row.addProperty("accountId", account.toString());
        row.addProperty("learnedSkillId", learned.toString());
        row.addProperty("skillId", skill);
        row.addProperty("level", 1);
        return row;
    }
}
