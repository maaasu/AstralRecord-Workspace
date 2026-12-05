package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.assertEquals;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** ペットの原子作成と、独立する所持品スナップショット API を模擬する。 */
public final class PetGrantTransportFixture {
    public static final String PET = StorageTransportFixture.PET;
    public static final String EGG = StorageTransportFixture.PET_EGG;
    private static final String SPECIES = "test-species";

    private final StorageTransportFixture inventories = new StorageTransportFixture();
    private final Map<UUID, JsonObject> receipts = new HashMap<>();
    private final List<JsonObject> posts = new ArrayList<>();
    private final List<UUID> probes = new ArrayList<>();
    private Failure nextFailure = Failure.NONE;

    public enum Failure { NONE, BEFORE_COMMIT, AFTER_COMMIT, WRONG_ENTRY }

    public AstralApi connect(Path root) throws IOException {
        return inventories.connect(root, this::send);
    }

    public StorageTransportFixture inventories() {
        return inventories;
    }

    public void switchCharacter() {
        inventories.switchCharacter();
    }

    public void setBagSlotCapacity(int capacity) {
        inventories.setBagSlotCapacity(capacity);
    }

    public synchronized void failNextPost(Failure failure) {
        nextFailure = failure;
    }

    public synchronized List<JsonObject> posts() {
        return List.copyOf(posts);
    }

    public synchronized List<UUID> probes() {
        return List.copyOf(probes);
    }

    public synchronized int createdPets() {
        return receipts.size();
    }

    private AstralApi.Reply send(HttpRequest request) throws IOException, InterruptedException {
        String path = request.uri().getPath();
        if (path.equals("/api/pet/master")) {
            assertEquals("GET", request.method());
            return new AstralApi.Reply(200, """
                    {"species":[{"id":"%s","eggItemId":"item:%s","petItemId":"%s"}]}
                    """.formatted(SPECIES, EGG, PET));
        }
        String account = "/api/pet/accounts/" + inventories.accountId();
        if (path.startsWith(account + "/operations/")) {
            assertEquals("GET", request.method());
            return receipt(UUID.fromString(path.substring((account + "/operations/").length())));
        }
        boolean egg = path.equals(account + "/eggs");
        if (egg || path.equals(account + "/admin-grants")) {
            assertEquals("POST", request.method());
            return create(CharacterRuntimeFixtureTest.body(request), egg);
        }
        return inventories.send(request);
    }

    private synchronized AstralApi.Reply create(JsonObject body, boolean egg) throws IOException {
        assertEquals(SPECIES, body.get("speciesId").getAsString());
        assertEquals(inventories.accountId().toString(), body.get("updatedBy").getAsString());
        UUID operation = UUID.fromString(body.get("operationId").getAsString());
        var first = posts.stream().filter(post -> post.get("operationId").equals(body.get("operationId")))
                .findFirst().orElse(null);
        if (first != null) assertEquals(first, body);
        posts.add(body.deepCopy());

        Failure failure = nextFailure;
        nextFailure = Failure.NONE;
        if (failure == Failure.BEFORE_COMMIT) throw new IOException("作成前に通信断");
        var saved = receipts.get(operation);
        if (saved == null) {
            UUID instance = UUID.randomUUID();
            UUID row = inventories.addBagPet(instance, egg);
            saved = new JsonObject();
            var pet = new JsonObject();
            pet.addProperty("instanceId", instance.toString());
            pet.addProperty("accountId", inventories.accountId().toString());
            pet.addProperty("speciesId", SPECIES);
            pet.addProperty("itemId", egg ? EGG : PET);
            pet.addProperty("isEgg", egg);
            var inventory = new JsonObject();
            inventory.addProperty("accountId", inventories.accountId().toString());
            var covered = new JsonArray();
            covered.add(row.toString());
            inventory.add("coveredEntryIds", covered);
            var entry = new JsonObject();
            entry.addProperty("inventoryEntryId", row.toString());
            entry.addProperty("instanceId", instance.toString());
            entry.addProperty("instanceType", egg ? "PET_EGG" : "PET");
            entry.addProperty("itemCategory", egg ? "pet_egg" : "pet");
            entry.addProperty("itemId", egg ? EGG : PET);
            entry.addProperty("quantity", 1);
            var entries = new JsonArray();
            entries.add(entry);
            inventory.add("entries", entries);
            saved.add("instance", pet);
            saved.add("inventorySnapshot", inventory);
            receipts.put(operation, saved);
        }
        if (failure == Failure.AFTER_COMMIT) throw new IOException("作成後に応答喪失");
        if (failure == Failure.WRONG_ENTRY) {
            var wrong = saved.deepCopy();
            wrong.getAsJsonObject("inventorySnapshot").getAsJsonArray("entries").get(0).getAsJsonObject()
                    .addProperty("quantity", 2);
            return new AstralApi.Reply(200, wrong.toString());
        }
        return new AstralApi.Reply(200, saved.toString());
    }

    private synchronized AstralApi.Reply receipt(UUID operation) {
        probes.add(operation);
        var saved = receipts.get(operation);
        if (saved == null) return new AstralApi.Reply(404, "");
        return new AstralApi.Reply(200, saved.toString());
    }
}
