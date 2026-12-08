package dev.astralrecord.dev2.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.DefensePrograms;
import dev.astralrecord.dev2.feature.scripting.PaladinDefensePilot;
import dev.astralrecord.dev2.feature.scripting.PassiveDefenseProgram;
import dev.astralrecord.dev2.feature.scripting.PhantomArcherWraithStepPilot;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.WraithStepProgram;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillLoadout;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.api.SelfHealPilotTransport;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.lang.reflect.Constructor;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.graalvm.polyglot.Engine;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class WraithStepBindingReloadTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test(timeout = 15000) public void confirmedTreeDenialCannotReviveSameSlotAndPendingIsNotAnUnbind() throws Exception {
        MinecraftServer.init();
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        wire.setClientState(ConnectionState.PLAY);
        wire.setServerState(ConnectionState.PLAY);
        var player = new Player(wire, new GameProfile(UUID.randomUUID(), "WraithBinding"));
        wire.setPlayer(player);
        player.setInstance(world, new Pos(8, 64, 8)).get(5, TimeUnit.SECONDS);
        var sessions = new PlayerSessions();
        var session = sessions.begin(player);
        UUID account = UUID.randomUUID();
        session.character = character(player, account, 25, "tree_only");
        session.joining = false;
        try (Engine engine = Engine.create()) {
            UUID revision = UUID.randomUUID();
            var masters = new MasterData(path -> master(path, revision));
            var master = masters.refresh();
            var bundled = ScriptBundle.readBundled();
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(5), Duration.ofSeconds(2), 100_000, 4096, 4096);
            var key = PaladinDefensePilot.KEY;
            var defenseEntry = bundled.entries().stream().filter(e -> e.id().equals(key.id())).findFirst().orElseThrow();
            var defense = new PaladinDefensePilot(engine, limits).load(new ScriptBundle(bundled.fingerprint(), List.of(defenseEntry)));
            var defenseSnapshot = new DefensePrograms.Snapshot(master, Map.of(key.id(), new PassiveDefenseProgram.Published<>(
                    new ScriptRegistry.Prepared<>("defense", new ScriptRegistry.Master<>(master.revision(), master, Set.of(key)),
                            Map.of(key, defenseEntry.sha256()), defense))));
            var wraithEntry = bundled.entries().stream().filter(e -> e.id().equals(WraithStepProgram.ID)).findFirst().orElseThrow();
            var wraith = new PhantomArcherWraithStepPilot(engine, limits, ignored -> {}).load(
                    new ScriptBundle(bundled.fingerprint(), List.of(wraithEntry)));
            var published = new WraithStepProgram.Published(master, "fixture", wraith);
            var api = SelfHealPilotTransport.connect(temporary.newFolder().toPath(), account);
            var attacks = new AttackActions(sessions, ignored -> false, (p, t) -> {}, api.messages());
            var skills = new SkillActions(api, masters, sessions, null, false, false, attacks, ignored -> false,
                    () -> defenseSnapshot, new ActivePrograms<>(Set.of(), ignored -> null), ignored -> null);

            // Drive the same on-tick snapshot application used after API load, without timing an HTTP fixture.
            var runtimeType = Class.forName(SkillActions.class.getName() + "$Runtime");
            var runtimeConstructor = runtimeType.getDeclaredConstructor(PlayerSessions.Session.class, UUID.class, SkillCasting.class);
            runtimeConstructor.setAccessible(true);
            Object runtime = runtimeConstructor.newInstance(session, account, new SkillCasting());
            var apply = SkillActions.class.getDeclaredMethod("applyConfirmedSkillState", Player.class, runtimeType,
                    SkillLoadout.class, Set.class);
            apply.setAccessible(true);
            var effectsField = SkillActions.class.getDeclaredField("effects");
            effectsField.setAccessible(true);
            var effects = (SkillEffects) effectsField.get(skills);
            var loadout = loadout(account);
            Set<String> unlocked = Set.of(WraithStepProgram.ID);

            apply.invoke(skills, player, runtime, loadout, unlocked);
            arm(effects, player, published, master.skill(WraithStepProgram.ID).getAsJsonObject("params"));
            assertTrue(effects.hasWraithStepReservation(player));

            var inventory = emptyInventory(player, account);
            session.inventory.initialize(inventory);
            session.inventory.stageSkill(inventory, new AstralApi.SkillWrite(inventory, new JsonObject(), loadout), UUID.randomUUID());
            assertTrue(session.inventory.skillPending());
            apply.invoke(skills, player, runtime, loadout, unlocked);
            assertTrue("pending storage alone did not deactivate a passive", effects.hasWraithStepReservation(player));
            apply.invoke(skills, player, runtime, loadout, null);
            assertTrue("temporary tree retrieval failure is not revocation", effects.hasWraithStepReservation(player));
            apply.invoke(skills, player, runtime, loadout, Set.<String>of());
            assertFalse("confirmed loss of the tree node revokes while slot stays identical", effects.hasWraithStepReservation(player));
            apply.invoke(skills, player, runtime, loadout, unlocked);
            assertFalse("re-enabling the exact same learned ID must not recreate the old grant", effects.hasWraithStepReservation(player));

            arm(effects, player, published, master.skill(WraithStepProgram.ID).getAsJsonObject("params"));
            session.character = character(player, account, 1, "tree_only");
            apply.invoke(skills, player, runtime, loadout, unlocked);
            assertFalse("level eligibility is rechecked after the committed update", effects.hasWraithStepReservation(player));

            session.character = character(player, account, 25, "class_grant");
            apply.invoke(skills, player, runtime, loadout, Set.<String>of());
            arm(effects, player, published, master.skill(WraithStepProgram.ID).getAsJsonObject("params"));
            apply.invoke(skills, player, runtime, loadout, Set.<String>of());
            assertTrue("class permission remains an alternative to tree permission", effects.hasWraithStepReservation(player));
            session.character = character(player, account, 25, "tree_only");
            apply.invoke(skills, player, runtime, loadout, Set.<String>of());
            assertFalse("class change without alternate permission revokes the reservation", effects.hasWraithStepReservation(player));
            session.inventory.initialize(inventory);
        } finally {
            sessions.shutdown(p -> CompletableFuture.completedFuture(null));
            player.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }

    private static CharacterState character(Player player, UUID account, int level, String classId) {
        return new CharacterState(player.getUuid(), account, "fixture", 0, 0, level, 0, classId, "Fixture", 1,
                0, 0, 0, 0, 0, false, Map.of(), List.of(), Map.of(), List.of(), List.of(), new CharacterHealth(20, Map.of()));
    }

    private static void arm(SkillEffects effects, Player player, WraithStepProgram.Published rule, JsonObject params) {
        var events = new SkillEffects.ConditionEvents(null, () -> null,
                new SkillEffects.WraithStepEvents(() -> rule.resolve(params), () -> true));
        assertTrue(effects.executeResult(player, WraithStepProgram.RETREAT, new JsonObject(), Map.of(), Set.of(),
                ignored -> {}, ignored -> {}, () -> true, "BOW", () -> true, true, null, events, ignored -> null).accepted());
        assertTrue(effects.hasWraithStepReservation(player));
    }

    private static SkillLoadout loadout(UUID account) {
        var learned = new CharacterState.Skill(WraithStepProgram.ID, 1, UUID.randomUUID(), 1, List.of());
        var presets = new ArrayList<SkillLoadout.Preset>();
        for (int i = 1; i <= SkillLoadout.PRESET_COUNT; i++)
            presets.add(new SkillLoadout.Preset(i, List.of(), null,
                    i == 1 ? List.of(learned.learnedId().toString()) : List.of(), i == 1, 1));
        return new SkillLoadout(account, List.of(learned), presets, 1, 1, SkillLoadout.RING_SLOTS, 1);
    }

    private static InventoryStore.View emptyInventory(Player player, UUID account) throws Exception {
        Constructor<InventoryStore.View> constructor = InventoryStore.View.class.getDeclaredConstructor(
                UUID.class, UUID.class, int.class, int.class, String.class, Function.class, Map.class, Map.class,
                Map.class, int.class);
        constructor.setAccessible(true);
        return constructor.newInstance(player.getUuid(), account, 25, 1, "tree_only",
                (Function<String, JsonObject>) ignored -> null, Map.of(), Map.of(), Map.of(), 16);
    }

    private static com.google.gson.JsonElement master(String path, UUID revision) {
        if (path.equals("master-data/health")) return JsonParser.parseString("""
                {"lastSeedRunId":"%s","lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-07T00:00:00Z"}
                """.formatted(revision));
        if (path.startsWith("Class/details?")) return JsonParser.parseString("""
                {"generation":"fixture","total":2,"items":[{"master":{"schemaVersion":1,"id":"tree_only"}},
                   {"master":{"schemaVersion":1,"id":"class_grant","usableSkills":["phantom_archer_wraith_step"]}}]}
                """);
        if (path.startsWith("Skill/details?")) return JsonParser.parseString("""
                {"generation":"fixture","total":1,"items":[{"master":{"schemaVersion":1,"id":"phantom_archer_wraith_step",
                   "implementationId":"phantom_archer_wraith_step","requiredLevel":10,"passive":{"bindRequired":true},
                   "params":{"readyDurationTicks":120,"phantomDamageRatio":0.6}}}]}
                """);
        if (path.equals("master-data/runtime-filebase")) return JsonParser.parseString("{\"schemaVersion\":1,\"files\":[]}");
        if (path.equals("Mob?category=NPC")) return JsonParser.parseString("[]");
        if (path.startsWith("Item/details?")) return JsonParser.parseString("{\"generation\":\"fixture\",\"total\":0,\"items\":[]}");
        throw new AssertionError(path);
    }
}
