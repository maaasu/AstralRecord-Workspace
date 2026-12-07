package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.skilltree.view.SkillTreeViewEvaluation;
import dev.astralrecord.dev2.feature.skilltree.view.SkillTreeRelockInteraction;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import dev.astralrecord.dev2.feature.currency.GoldCurrency;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStoreFixtures;
import dev.astralrecord.dev2.feature.inventory.persistence.SkillTreeRelockSettlement;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class SkillTreeUnlockFlowTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private final UUID player = UUID.randomUUID(), account = UUID.randomUUID();
    private final CharacterRuntimeFixtureTest.Server authority = new CharacterRuntimeFixtureTest.Server();
    private final JsonObject saved = new JsonObject();
    private final UUID wallet = UUID.randomUUID(), walletRow = UUID.randomUUID();
    private JsonObject receipt;
    private boolean receiptVisible;
    private int posts, progressReads, pendingProgressFailures;
    private int progressFailureStatus = 503;

    @Test public void firstRootSpendsOnceDespiteALostReplyAndModifiersReadBackAfterwards() throws Exception {
        var root = folder.getRoot().toPath();
        var config = Files.createDirectories(root.resolve("config"));
        Files.createDirectories(config.resolve("lang"));
        Files.writeString(config.resolve("lang/ja.json"), "{}");
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"http://127.0.0.1/api","placement_base":"http://127.0.0.1/api","api_key":"fixture"}
                """);
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/pack.zip","sha1":"0000000000000000000000000000000000000000","force":false}
                """);
        CharacterRuntimeFixtureTest.writeConfig(config, """
                {"rootNodeId":"1","relockGoldCost":123,"nodes":[{"nodeId":"1","name":"Start","icon":"BOOK","pointType":"PASSIVE_POINT",
                  "pointCost":1,"unlockCondition":{},"effects":[],"statusChoice":{"modifierType":"FLAT","value":2,
                  "options":[{"status":"strength"},{"status":"vitality"}]}}],
                 "positions":[{"nodeId":"1","world":"skill_tree","x":0,"y":64,"z":0}],
                 "edges":[],"classes":{"adventurer":{}}}
                """);
        // 現行DEV-01と同じ、初期ポイントが省略された設定で動かす。
        saved.addProperty("accountId", account.toString());
        saved.addProperty("isSaved", false);
        saved.addProperty("version", 0);
        saved.add("unlockedNodes", new JsonArray());
        var character = new CharacterState(player, account, "Fixture", 0, 0,
                1, 0, "adventurer", "Adventurer", 1, 0, 0, 0, 0, 0, false,
                Map.of(), List.of(), Map.of(), List.of(), List.of(), new CharacterHealth(30d, Map.of()));
        var api = new AstralApi(root, this::respond);
        api.startCharacterRuntime();
        try {
            var lease = api.openCharacterRuntime(player, account);
            var offer = api.readSkillTreeOffer(character, lease, "1").orElseThrow();
            assertEquals(0, offer.version());
            assertEquals(SkillTreeViewEvaluation.RelockCheck.LOCKED_ALREADY,
                    api.readSkillTreeRelockCheck(character,lease,"1").orElseThrow());
            assertTrue(api.readSkillTreeRelockCheck(character,UUID.randomUUID(),"1").isEmpty());
            assertEquals(AstralApi.SkillTreeUnlockResult.REJECTED,
                    api.commitSkillTreeSelection(character, lease, offer, null, "invalid"));
            assertEquals(0, posts);
            assertEquals(AstralApi.SkillTreeUnlockResult.SETTLING,
                    api.commitSkillTreeSelection(character, lease, offer, null, "strength"));
            assertEquals(AstralApi.SkillTreeUnlockResult.SETTLING,
                    api.commitSkillTreeSelection(character, lease, offer, null, "vitality"));
            assertTrue(api.readSkillTreeModifiers(character, lease).orElseThrow().isEmpty());
            assertEquals(AstralApi.SkillTreeUnlockResult.SETTLING, api.recheckSkillTreeSelection(account));
            var afterRestart = new AstralApi(root, this::respond);
            assertEquals(AstralApi.SkillTreeUnlockResult.SETTLING, afterRestart.recheckSkillTreeSelection(account));
            assertEquals(1, posts);
            receiptVisible = true;
            assertEquals(AstralApi.SkillTreeUnlockResult.APPLIED, api.recheckSkillTreeSelection(account));

            int beforeProgress = progressReads;
            assertTrue(api.readSkillTreeModifiers(character, UUID.randomUUID()).isEmpty());
            assertEquals(beforeProgress, progressReads);
            pendingProgressFailures = 1;
            assertEquals(2d, api.readSkillTreeModifiers(character, lease).orElseThrow().get("STRENGTH").flat(), 0);
            assertEquals(beforeProgress + 2, progressReads);
            pendingProgressFailures = 3;
            var repeated = assertThrows(IOException.class, () -> api.readSkillTreeModifiers(character, lease));
            assertTrue(repeated.getMessage().contains("HTTP 503"));
            assertEquals(beforeProgress + 4, progressReads);
            assertEquals(1, pendingProgressFailures);
            progressFailureStatus = 403;
            assertThrows(IOException.class, () -> api.readSkillTreeModifiers(character, lease));
            assertEquals(beforeProgress + 5, progressReads);
            assertEquals(1, posts);

            var unchanged = saved.deepCopy();
            int beforeRelockRead = progressReads;
            progressFailureStatus = 503;
            pendingProgressFailures = 1;
            assertEquals(SkillTreeViewEvaluation.RelockCheck.ALLOWED,
                    api.readSkillTreeRelockCheck(character,lease,"1").orElseThrow());
            assertEquals(beforeRelockRead + 2, progressReads);
            assertTrue(api.prepareSkillTreeRelock(character,UUID.randomUUID(),"1").isEmpty());
            var draft = api.prepareSkillTreeRelock(character,lease,"1").orElseThrow();
            pendingProgressFailures = 1;
            var readOnly = api.readSkillTreeRelockPreview(character,lease,"1").orElseThrow();
            assertEquals(beforeRelockRead + 5, progressReads);
            assertEquals(draft.draft(),readOnly);
            assertTrue(api.readSkillTreeRelockPreview(character,UUID.randomUUID(),"1").isEmpty());
            progressFailureStatus = 403;
            pendingProgressFailures = 2;
            assertThrows(IOException.class, () -> api.readSkillTreeRelockCheck(character,lease,"1"));
            assertEquals(beforeRelockRead + 6, progressReads);
            assertEquals(1, pendingProgressFailures);
            pendingProgressFailures = 0;
            assertEquals(1, posts);
            assertEquals(unchanged, saved);
            assertEquals(123,draft.draft().goldCost());
            assertEquals(1,draft.draft().expectedVersion());
            assertEquals(account,draft.draft().account());
            assertEquals(0,draft.draft().remaining().size());
            assertEquals(unchanged,saved);
            assertEquals(AstralApi.SkillTreeUnlockResult.REJECTED, api.recheckSkillTreeSelection(account));
            assertEquals(1, posts);
            var goldRow = new InventoryStore.Entry(walletRow,"CURRENCY",1,"99a00001","currency",null,null,250,
                    null,"row-version");
            var loaded = InventoryStoreFixtures.mainHandMenus(player,account,false).withContainers(Map.of(
                    "CURRENCY",new InventoryStore.Container(wallet,"CURRENCY",36,null,"wallet-version",List.of(goldRow))));
            MinecraftServer.init();
            var viewer = new Player(new PlayerConnection() {
                @Override public void sendPacket(SendablePacket packet) {}
                @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
            }, new GameProfile(player, "RelockFixture"));
            var choices = new java.util.ArrayList<SkillTreeRelockInteraction.Confirmed>();
            var control = SkillTreeRelockInteraction.open(viewer, readOnly, Component.text("Start"),
                    () -> api.hasCharacterRuntime(player, account, lease), choices::add);
            assertNotNull(control);
            assertEquals("解除に必要なゴールド: 123", PlainTextComponentSerializer.plainText().serialize(
                    control.getItemStack(11).get(DataComponents.LORE).getFirst()));
            var confirmClick = new InventoryPreClickEvent(control, viewer, new Click.Left(11));
            ActionMenu.click(confirmClick);
            ActionMenu.click(confirmClick);
            assertEquals(List.of(new SkillTreeRelockInteraction.Confirmed(readOnly,false)), choices);
            assertEquals(1,posts);
            assertEquals(250,GoldCurrency.balance(loaded));
            var plan = SkillTreeRelockSettlement.prepare(loaded,choices.getFirst().draft(),draft.authority(),
                    UUID.randomUUID(),2);
            var expected = SkillTreeRelockReceipt.from(plan);
            assertThrows(HttpTimeoutException.class,() -> api.submitSkillTreeRelock(draft,plan));
            var reopened = new SkillTreeRelockJournal(root);
            assertEquals(expected,reopened.read(account).orElseThrow());
            assertEquals(AstralApi.SkillTreeUnlockResult.SETTLING,api.recheckSkillTreeSelection(account));
            assertThrows(IOException.class,() -> api.submitSkillTreeRelock(draft,plan));
            assertEquals(2,posts);
            assertEquals(250,GoldCurrency.balance(loaded));
            assertTrue(api.findSkillTreeRelockResult(plan).isEmpty());
            assertTrue(api.recheckRecordedSkillTreeRelock(account).isEmpty());
            receiptVisible = true;
            var newServer = new AstralApi(root,this::respond);
            assertEquals(expected,newServer.recheckRecordedSkillTreeRelock(account).orElseThrow());
            var actual = newServer.findInventorySnapshot(account,plan.operation());
            assertTrue(reopened.read(account).orElseThrow().matches(actual));
            var partial = actual.deepCopy();
            partial.remove("inventories");
            assertFalse(reopened.read(account).orElseThrow().matches(partial));
            var confirmed = newServer.findSkillTreeRelockResult(plan).orElseThrow();
            reopened.clear(expected);
            assertTrue(reopened.read(account).isEmpty());
            assertEquals(127,GoldCurrency.balance(confirmed));
            assertEquals(2,posts);
            assertEquals(2,saved.get("version").getAsInt());
            assertTrue(saved.getAsJsonArray("unlockedNodes").isEmpty());
        } finally {
            api.stopCharacterRuntime();
        }
    }

    private AstralApi.Reply respond(HttpRequest req) throws IOException {
        String path = req.uri().getPath();
        if (path.equals("/api/account-skilltree/" + account)) return new AstralApi.Reply(200, saved.toString());
        if (path.endsWith("/login-patch")) {
            var request = CharacterRuntimeFixtureTest.body(req);
            assertFalse(request.get("apply").getAsBoolean());
            return new AstralApi.Reply(200, """
                    {"status":"CURRENT","stateVersion":%d,"definitionGenerationId":"%s"}
                    """.formatted(saved.get("version").getAsInt(), request.get("definitionGenerationId").getAsString()));
        }
        var internal = authority.handle(req);
        if (internal != null) return internal;
        if (path.equals("/api/User/" + player)) return new AstralApi.Reply(200, """
                {"uuid":"%s","accountId":"%s","isDeleted":false}
                """.formatted(player, account));
        if (path.equals("/api/Account")) {
            progressReads++;
            if (pendingProgressFailures > 0) {
                pendingProgressFailures--;
                return new AstralApi.Reply(progressFailureStatus, "{}");
            }
            return new AstralApi.Reply(200, """
                [{"uuid":"%s","userId":"%s","mode":0,"isActive":false,"isDeleted":false,"slotIndex":0,
                  "classId":"adventurer","level":1,"classLevel":1,"highestLevel":1,
                  "classProgresses":[{"classId":"adventurer","level":1}]}]
                """.formatted(account, player));
        }
        if (path.equals("/api/player-state/snapshots") && req.method().equals("POST")) {
            posts++;
            var data = CharacterRuntimeFixtureTest.body(req);
            var section = data.getAsJsonObject("skillTree");
            if (section.get("expectedVersion").getAsInt() == 1) {
                assertEquals(2,section.get("targetVersion").getAsInt());
                assertEquals(2,section.get("clientRevision").getAsInt());
                assertTrue(section.getAsJsonArray("unlockedNodes").isEmpty());
                var changed = data.getAsJsonArray("inventories");
                assertEquals(1,changed.size());
                var currency = changed.get(0).getAsJsonObject();
                assertEquals(wallet.toString(),currency.get("inventoryId").getAsString());
                var row = currency.getAsJsonArray("entries").get(0).getAsJsonObject();
                assertEquals(walletRow.toString(),row.get("inventoryEntryId").getAsString());
                assertEquals(127,row.get("quantity").getAsLong());
                saved.addProperty("version",2);
                saved.add("unlockedNodes",new JsonArray());
                receipt = JsonParser.parseString("""
                        {"snapshotId":"%s","accountId":"%s",
                         "inventories":[{"inventoryId":"%s","updatedAt":"wallet-2"}],
                         "entries":[{"inventoryEntryId":"%s","isDeleted":false,"updatedAt":"row-2"}],
                         "skillTree":{"version":2,"clientRevision":2}}
                        """.formatted(data.get("snapshotId").getAsString(),account,wallet,walletRow)).getAsJsonObject();
                receiptVisible = false;
                throw new HttpTimeoutException("fixture: relock committed but response was lost");
            }
            assertEquals(0, section.get("expectedVersion").getAsInt());
            assertEquals(1, section.get("targetVersion").getAsInt());
            assertEquals("strength", section.getAsJsonArray("unlockedNodes").get(0).getAsJsonObject()
                    .get("selectedStatus").getAsString());
            saved.addProperty("isSaved", true);
            saved.addProperty("version", 1);
            saved.add("definitionGenerationId", section.get("definitionGenerationId"));
            saved.add("unlockedNodes", section.get("unlockedNodes"));
            receipt = new JsonObject();
            receipt.add("snapshotId", data.get("snapshotId"));
            receipt.add("accountId", data.get("accountId"));
            receipt.add("skillTree", JsonParser.parseString("{\"version\":1,\"clientRevision\":1,\"operation\":null}"));
            throw new HttpTimeoutException("fixture: lost successful response");
        }
        if (path.startsWith("/api/player-state/snapshots/") && req.method().equals("GET")) {
            assertTrue(path.endsWith(receipt.get("snapshotId").getAsString()));
            return receiptVisible ? new AstralApi.Reply(200, "{\"status\":\"COMPLETED\",\"ack\":" + receipt + "}")
                    : new AstralApi.Reply(404, "");
        }
        throw new AssertionError(path);
    }
}
