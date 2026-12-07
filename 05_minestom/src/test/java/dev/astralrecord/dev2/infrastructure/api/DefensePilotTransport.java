package dev.astralrecord.dev2.infrastructure.api;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** ネットワークに接続せず、実際の SkillActions の習得・プリセット読込を通す。 */
public final class DefensePilotTransport {
    private record Loadout(UUID learned, boolean bound) {}

    private final Map<UUID, Loadout> characters = new ConcurrentHashMap<>();

    public void configure(UUID account, boolean bound) {
        characters.compute(account, (id, previous) -> new Loadout(
                previous == null ? UUID.randomUUID() : previous.learned(), bound));
    }

    public AstralApi connect(Path root) throws IOException {
        var common = new StorageTransportFixture();
        return common.connect(root, request -> {
            var path = request.uri().getPath();
            if (path.startsWith("/api/account-skills/")) {
                var account = UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
                var loadout = characters.get(account);
                if (loadout == null) throw new IOException("Unexpected skill account in fixture");
                var row = new JsonObject();
                row.addProperty("accountId", account.toString());
                row.addProperty("learnedSkillId", loadout.learned().toString());
                row.addProperty("skillId", "paladin_defense_conversion");
                row.addProperty("level", 1);
                var response = new JsonArray();
                response.add(row);
                return new AstralApi.Reply(200, response.toString());
            }
            if (path.equals("/api/skill-bind-presets")) {
                var account = UUID.fromString(request.uri().getQuery().substring("account_id=".length()));
                var loadout = characters.get(account);
                if (loadout == null) throw new IOException("Unexpected preset account in fixture");
                var response = new JsonArray();
                for (int i = 1; i <= 9; i++) {
                    var row = new JsonObject();
                    row.addProperty("accountId", account.toString());
                    row.addProperty("presetIndex", i);
                    row.addProperty("isSelected", i == 1);
                    row.addProperty("isUnlocked", i <= 3);
                    row.addProperty("version", 1);
                    var passive = new JsonArray();
                    if (i == 1 && loadout.bound()) passive.add(loadout.learned().toString());
                    row.add("passiveSkillSlots", passive);
                    response.add(row);
                }
                return new AstralApi.Reply(200, response.toString());
            }
            return common.send(request);
        });
    }
}
