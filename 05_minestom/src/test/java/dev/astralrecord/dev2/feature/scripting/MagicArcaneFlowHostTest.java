package dev.astralrecord.dev2.feature.scripting;

import static org.junit.Assert.assertEquals;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.effect.MagicArcaneFlow;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public final class MagicArcaneFlowHostTest {
    private static final String NEXT = "wizard_self_heal";
    private static final String PHYSICAL = "paladin_shield_bash";
    private static final String MAGIC = "adventurer_lightning_bolt";
    private static final String DECLARATION = """
            {"schemaVersion":1,"phase":"beforeMagicCastTiming","history":"lastAcceptedImplementation",
            "condition":"differentImplementation","percentKey":"castTimeReductionPercent",
            "missingOrNonNumeric":"legacyDefault","nonFinite":"noReduction","range":"legacyClamp"}
            """;

    @Test public void managedUnavailableDoesNotCallLegacyAndPreliminaryRouteStaysIntact() throws Exception {
        var owner = player();
        var active = resolved(8.75);
        var program = ArcaneFlowProgram.parse(DECLARATION);
        MagicArcaneFlow.record(owner, PHYSICAL, active);

        assertEquals(8.75, MagicArcaneFlow.castTimeReduction(owner, NEXT, true, active), 0d);
        assertEquals(0, MagicArcaneFlow.managedCastTimeReduction(owner, NEXT, true, active, null), 0d);
        assertEquals(0, MagicArcaneFlow.managedCastTimeReduction(owner, NEXT, true, null, program), 0d);
        assertEquals(0, MagicArcaneFlow.managedCastTimeReduction(owner, NEXT, false, active, program), 0d);
        // A missing program never clears Java-owned history or changes the preliminary route.
        assertEquals(8.75, MagicArcaneFlow.managedCastTimeReduction(owner, NEXT, true, active, program), 0d);
        assertEquals(8.75, MagicArcaneFlow.castTimeReduction(owner, NEXT, true, active), 0d);
    }

    @Test public void oneTimingEvaluationDoesNotRecordOrRetainAnotherCastProgram() throws Exception {
        var owner = player();
        var oldMaster = resolved(5);
        var newMaster = resolved(8.75);
        var oldProgram = ArcaneFlowProgram.parse(DECLARATION);
        var newProgram = ArcaneFlowProgram.parse(DECLARATION);

        assertEquals(0, MagicArcaneFlow.managedCastTimeReduction(owner, NEXT, true, oldMaster, oldProgram), 0d);
        MagicArcaneFlow.record(owner, MAGIC, oldMaster);
        // Pending cast should capture only the already-computed numeric timing.
        double pendingReduction = MagicArcaneFlow.managedCastTimeReduction(owner, NEXT, true, oldMaster, oldProgram);
        assertEquals(5, pendingReduction, 0d);
        assertEquals(8.75, MagicArcaneFlow.managedCastTimeReduction(owner, NEXT, true, newMaster, newProgram), 0d);
        assertEquals(5, pendingReduction, 0d);
        assertEquals(0, MagicArcaneFlow.managedCastTimeReduction(owner, MAGIC, true, newMaster, newProgram), 0d);
        // Only the real accepted-effect callback records NEXT; previews above did not.
        MagicArcaneFlow.record(owner, NEXT, newMaster);
        assertEquals(0, MagicArcaneFlow.managedCastTimeReduction(owner, NEXT, true, newMaster, newProgram), 0d);
        assertEquals(8.75, MagicArcaneFlow.managedCastTimeReduction(owner, MAGIC, true, newMaster, newProgram), 0d);
    }

    @Test public void masterIdentityAndScriptGenerationMustBothMatchEvenAfterScriptOnlyUpdate() throws Exception {
        var owner = player();
        var fixture = StorageTransportFixture.masterData();
        var master = fixture.refresh();
        var otherSnapshot = StorageTransportFixture.masterData().refresh();
        var resolved = resolved(8.75);
        MagicArcaneFlow.record(owner, PHYSICAL, resolved);
        var original = new ArcaneFlowProgram.Published(master, "old", ArcaneFlowProgram.parse(DECLARATION));
        var updated = new ArcaneFlowProgram.Published(master, "new", ArcaneFlowProgram.parse(DECLARATION));

        assertEquals(8.75, MagicArcaneFlow.pinnedCastTimeReduction(owner, NEXT, true, resolved, master, "old", original), 0d);
        assertEquals(0, MagicArcaneFlow.pinnedCastTimeReduction(owner, NEXT, true, resolved, master, "old", updated), 0d);
        assertEquals(0, MagicArcaneFlow.pinnedCastTimeReduction(owner, NEXT, true, resolved, otherSnapshot, "old", original), 0d);
        assertEquals(8.75, MagicArcaneFlow.pinnedCastTimeReduction(owner, NEXT, true, resolved, master, "new", updated), 0d);
    }

    @Test public void hostHistoryRemainsPerPlayerAndExistingClearTransitionsStillWork() throws Exception {
        var owner = player();
        var other = player();
        var active = resolved(10);
        var program = ArcaneFlowProgram.parse(DECLARATION);
        MagicArcaneFlow.record(owner, MAGIC, active);
        MagicArcaneFlow.record(owner, "", active);
        MagicArcaneFlow.record(owner, null, active);
        assertEquals(10, MagicArcaneFlow.managedCastTimeReduction(owner, NEXT, true, active, program), 0d);
        assertEquals(0, MagicArcaneFlow.managedCastTimeReduction(other, NEXT, true, active, program), 0d);

        MagicArcaneFlow.record(owner, MAGIC, null);
        assertEquals(0, MagicArcaneFlow.managedCastTimeReduction(owner, NEXT, true, active, program), 0d);
        MagicArcaneFlow.record(owner, MAGIC, active);
        MagicArcaneFlow.record(other, NEXT, active);
        MagicArcaneFlow.clear(owner);
        assertEquals(0, MagicArcaneFlow.managedCastTimeReduction(owner, NEXT, true, active, program), 0d);
        assertEquals(10, MagicArcaneFlow.managedCastTimeReduction(other, MAGIC, true, active, program), 0d);
    }

    private static Resolved resolved(double percent) {
        var params = new JsonObject();
        params.addProperty("castTimeReductionPercent", percent);
        return new Resolved(params, Map.of(), Set.of(), 0, 0, Map.of());
    }

    private static Player player() {
        MinecraftServer.init();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        return new Player(connection, new GameProfile(UUID.randomUUID(), "ArcaneFixture"));
    }
}
