package dev.astralrecord.server.feature.life.pet;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.quest.guide.GuideActions;
import dev.astralrecord.server.feature.inventory.ExternalInventoryActions;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.shared.command.AdminCommandAccess;

public final class PetActions {
    public final PetFeature feature;
    private final AstralApi api;
    private final PlayerSessions sessions;
    private final InventoryActions inventories;
    private final GuideActions guide;

    public PetActions(AstralApi api, PlayerSessions sessions, InventoryActions inventories, AdminCommandAccess admin,
               GuideActions guide, Consumer<Player> equipment) {
        this.api = api;
        this.sessions = sessions;
        this.inventories = inventories;
        this.guide = guide;
        feature = new PetFeature(api, this::access, this::mutate, equipment,
                (player, species) -> guide.record(player, "PET_FOLLOW_STARTED", null),
                admin.condition(false), player -> admin.permissionError(player, "P_5061", "P_9619"));
    }

    public void visit(Worlds worlds, Player player, Entity entity) {
        var placement = worlds.npc(entity);
        if (placement == null || !near(player, entity)) return;
        String template = placement.get("template").getAsString();
        if ("pet_center".equals(template)) feature.openFacility(player, template, () -> near(player, entity));
    }

    private static boolean near(Player player, Entity entity) {
        return player.isOnline() && entity.isActive() && entity.getInstance() == player.getInstance()
                && player.getDistanceSquared(entity) <= 36;
    }

    private PetFeature.Access access(Player player) {
        var session = sessions.gameplay(player);
        if (session == null) return null;
        var view = session.inventory.view();
        if (view == null || !view.accountId().equals(session.character.accountId())) return null;
        return new PetFeature.Access(session, view.accountId(), session.language, view);
    }

    private CompletableFuture<JsonObject> mutate(Player player, PetFeature.Mutation operation) {
        var future = inventories.external.submit(player, operation.accountId(), operation.inventoryChange(),
                saved -> prepare(saved, operation));
        if (operation.suffix().endsWith("/hatch")) {
            var session = sessions.get(player);
            future.thenAccept(reply -> {
                var pet = reply.get("instance");
                if (pet instanceof JsonObject individual && individual.has("speciesId"))
                    sessions.onTick(player, session, () -> {
                        if (sessions.gameplay(player) == session && operation.accountId().equals(session.character.accountId()))
                            guide.record(player, "PET_HATCHED", null);
                    });
            });
        }
        return future;
    }

    private ExternalInventoryActions.Request prepare(InventoryStore.View saved, PetFeature.Mutation operation)
            throws IOException {
        var body = operation.body();
        for (var id : operation.requiredBagRows()) {
            var row = saved.row(id);
            if (row == null || !"BAG".equals(row.container()))
                throw new IOException("バッグに操作対象がありません");
        }
        if ("/equipped".equals(operation.suffix()) && saved.equippedPet() != null) {
            var candidate = body.get("petId");
            int destination;
            if (candidate == null || candidate.isJsonNull()) {
                destination = IntStream.rangeClosed(1, saved.unlockedBagSlots())
                        .filter(index -> saved.entryAt(new InventoryStore.Slot("BAG", index)) == null)
                        .findFirst().orElseThrow(() -> new IOException("バッグに空きがありません"));
            } else {
                UUID selected = UUID.fromString(candidate.getAsString());
                destination = operation.requiredBagRows().stream().map(saved::row)
                        .filter(row -> selected.equals(row.instanceId()) && row.slot() != null)
                        .mapToInt(InventoryStore.Entry::slot).findFirst()
                        .orElseThrow(() -> new IOException("交換するペットを確認できません"));
            }
            body.addProperty("returnBagSlotIndex", destination);
        }
        String path = "pet/accounts/" + operation.accountId();
        return new ExternalInventoryActions.Request() {
            @Override public JsonObject submit() throws IOException {
                return api.petRequest(operation.method(), path + operation.suffix(), body);
            }

            @Override public JsonObject findReceipt() throws IOException {
                try {
                    return api.petRequest("GET", path + "/operations/" + operation.operationId(), null);
                } catch (AstralApi.RequestRejected missing) {
                    if (missing.status() != 404) throw missing;
                    return null;
                }
            }
        };
    }
}
