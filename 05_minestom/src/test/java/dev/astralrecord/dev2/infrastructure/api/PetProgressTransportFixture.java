package dev.astralrecord.dev2.infrastructure.api;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.Assert;

/** Test-only transport: an acknowledged or lost write never creates duplicate versions. */
public final class PetProgressTransportFixture {
    private final StorageTransportFixture storage = new StorageTransportFixture();
    private final UUID pet = UUID.randomUUID();
    private final Map<UUID, JsonObject> saved = new HashMap<>();
    private long version = 17;
    private double hp = 1d;
    private boolean dead;
    private int writes;
    private boolean loseReply = true;
    private long expectedExperience;
    private long grantedExperience;

    public AstralApi connect(Path root) throws IOException { return storage.connect(root, this::send); }
    public UUID owner() { return storage.accountId(); }
    public UUID pet() { return pet; }
    public String accountPath() { return "pet/accounts/" + owner(); }
    public String progressPath() { return accountPath() + "/" + pet + "/progress"; }
    public int writes() { return writes; }
    public void expectExperience(long amount) { expectedExperience = amount; }
    public long grantedExperience() { return grantedExperience; }

    private AstralApi.Reply send(java.net.http.HttpRequest request) throws IOException, InterruptedException {
        String path = request.uri().getPath();
        String account = "/api/" + accountPath();
        if (path.equals(account) && "GET".equals(request.method())) {
            return new AstralApi.Reply(200, """
                    {"accountId":"%s","equippedPetId":"%s","instances":[%s]}
                    """.formatted(owner(), pet(), reply().getAsJsonObject("instance")));
        }
        if (path.equals("/api/" + progressPath()) && "POST".equals(request.method())) {
            var body = CharacterRuntimeFixtureTest.body(request);
            var id = UUID.fromString(body.get("operationId").getAsString());
            Assert.assertEquals(owner().toString(), body.get("updatedBy").getAsString());
            Assert.assertEquals(expectedExperience, body.get("experience").getAsLong());
            var existing = saved.get(id);
            if (existing != null) return new AstralApi.Reply(200, existing.toString());
            if (body.get("expectedVersion").getAsLong() != version || dead)
                return new AstralApi.Reply(409, "{\"failure\":\"version_or_state_conflict\"}");
            hp = body.get("healthRatio").getAsDouble();
            dead = body.get("isDead").getAsBoolean();
            ++version;
            ++writes;
            grantedExperience += body.get("experience").getAsLong();
            var accepted = reply();
            saved.put(id, accepted);
            if (loseReply) {
                loseReply = false;
                throw new IOException("connection lost after the test fixture saved progress");
            }
            return new AstralApi.Reply(200, accepted.toString());
        }
        if (path.startsWith(account + "/operations/") && "GET".equals(request.method())) {
            var key = UUID.fromString(path.substring((account + "/operations/").length()));
            var receipt = saved.get(key);
            return new AstralApi.Reply(receipt == null ? 404 : 200, receipt == null ? "{}" : receipt.toString());
        }
        return storage.send(request);
    }

    private JsonObject reply() {
        return JsonParser.parseString("""
                {"equippedPetId":"%s","instance":{"instanceId":"%s","accountId":"%s","version":%d,
                 "speciesId":"wolf","itemId":"80a00001","isEgg":false,
                 "details":{"healthRatio":%s,"isDead":%s}}}
                """.formatted(pet(), pet(), owner(), version, hp, dead)).getAsJsonObject();
    }
}
