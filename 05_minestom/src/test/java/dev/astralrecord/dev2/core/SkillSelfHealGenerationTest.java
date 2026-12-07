package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.ArcaneFlowProgram;
import dev.astralrecord.dev2.feature.scripting.DefensePilotDeployment.CastRules;
import dev.astralrecord.dev2.feature.scripting.MageArcaneFlowPilot;
import dev.astralrecord.dev2.feature.scripting.DefensePrograms;
import dev.astralrecord.dev2.feature.scripting.PaladinDefensePilot;
import dev.astralrecord.dev2.feature.scripting.PassiveDefenseProgram;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.SelfHealProgram;
import dev.astralrecord.dev2.feature.scripting.WizardSelfHealPilot;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.skill.effect.MagicArcaneFlow;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.ActiveInvocation;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects.Execution;
import dev.astralrecord.dev2.feature.skill.input.ActionRing;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import dev.astralrecord.dev2.infrastructure.api.SelfHealPilotTransport;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.item.ItemAppearance;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.graalvm.polyglot.Engine;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class SkillSelfHealGenerationTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test(timeout = 35_000) public void actualDiskCastUsesOldPairedMasterAndPlanAcrossRefreshThenNewPair() throws Exception {
        verifyPairing("fixture_new_active_impl", false);
    }

    @Test(timeout = 35_000) public void managedImplementationCannotUseExistingJavaFallbackWhenMissing() throws Exception {
        assertTrue(new SkillEffects().supports("archmage_aegis_circle"));
        verifyPairing("archmage_aegis_circle", false);
    }

    @Test(timeout = 35_000) public void markedHealAuraWithoutPinnedProgramCannotUseManaOrStartCooldown() throws Exception {
        assertFalse(new SkillEffects().supports("mage_heal_aura"));
        verifyPairing("mage_heal_aura", false);
    }

    @Test(timeout = 35_000) public void markedPrismaticDartWithoutPinnedProgramCannotUseManaOrStartCooldown() throws Exception {
        assertFalse(new SkillEffects().supports("wizard_prismatic_dart"));
        verifyPairing("wizard_prismatic_dart", false);
    }

    @Test(timeout = 35_000) public void bothManagedProjectilesWithoutPinnedProgramCannotSpendOrStartCooldown() throws Exception {
        for (String id : List.of("mage_fireball", "wizard_mana_siphon")) {
            assertFalse(new SkillEffects().supports(id));
            verifyPairing(id, false);
        }
    }

    @Test(timeout = 35_000) public void allNewManagedAttacksRejectUnavailableProgramBeforeCosts() throws Exception {
        for (String id : List.of("mage_frost_ball", "paladin_holy_smash", "wizard_arcane_lance")) {
            assertFalse(new SkillEffects().supports(id));
            verifyPairing(id, false);
        }
    }

    @Test(timeout = 35_000) public void newActiveProgramsRejectUnavailableBeforeCosts() throws Exception {
        for (String id : List.of("hunter_build_up", "wizard_arcane_overload", "wizard_mana_veil",
                "adventurer_mana_burst", "swordsman_flame_rush")) {
            assertFalse(new SkillEffects().supports(id));
            verifyPairing(id, false);
        }
        // These skills require their own typed plan; a heal stand-in must not be accepted.
        for (String id : List.of("hunter_crash_arrow", "wizard_rime_nova", "sharpshooter_piercing_line", "adventurer_lightning_bolt", "hunter_fade_shot", "wizard_storm_chain", "swordsman_challenging_roar", "adventurer_quick_shot", "adventurer_smash", "adventurer_astral_edge", "adventurer_blast_arrow", "hunter_arrow_rain", "paladin_holy_smite", "archer_heal_arrow_alpha", "hunter_heal_arrow", "swordmaster_serene_mend", "swordmaster_thunder_line", "swordmaster_crimson_drive", "swordmaster_frost_bloom", "swordmaster_flame_lotus", "swordmaster_trinity_edge", "swordmaster_overdrive", "swordmaster_revenge_accel", "swordmaster_riposte", "swordsman_exept_stamp", "swordsman_shield_drain", "swordmaster_gale_reaper", "swordmaster_heartseeker", "swordmaster_crescent_duet", "swordmaster_mirage_retreat", "swordmaster_blade_tempest", "swordmaster_star_cleave", "swordmaster_vortex_edge", "mage_frost_blizzard", "paladin_shield_impact", "sharpshooter_ricochet_arrow")) {
            assertFalse(new SkillEffects().supports(id));
            verifyPairing(id, false, true);
        }
    }

    @Test(timeout = 35_000) public void sameMasterHotSwapCannotMixActiveAndArcaneAndQueuedCastKeepsOldTiming()
            throws Exception {
        verifyPairing("fixture_new_active_impl", true);
    }

    private void verifyPairing(String implementationId, boolean arcane) throws Exception {
        verifyPairing(implementationId, arcane, false);
    }

    private void verifyPairing(String implementationId, boolean arcane, boolean missingOnly) throws Exception {
        MinecraftServer.init();
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket ignored) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        wire.setClientState(ConnectionState.PLAY);
        wire.setServerState(ConnectionState.PLAY);
        var player = new Player(wire, new GameProfile(UUID.randomUUID(), "HealFixture"));
        wire.setPlayer(player);
        player.setInstance(world, new Pos(8, 64, 8)).get(5, TimeUnit.SECONDS);
        var sessions = new PlayerSessions();
        var session = sessions.begin(player);
        var itemId = UUID.randomUUID();
        var entry = new JsonObject();
        entry.addProperty("equipmentInstanceId", itemId.toString());
        entry.addProperty("itemId", "fixture_wand");
        entry.addProperty("durabilityMax", 100);
        entry.addProperty("durabilityValue", 100);
        var weapon = new CharacterState.Item("fixture_wand", "Fixture", 1, ItemAppearance.from(wand()), itemId, entry, null);
        var account = UUID.randomUUID();
        session.character = new CharacterState(player.getUuid(), account, "fixture", 0, 0, 25, 0,
                "wizard", "Fixture", 1, 0, 0, 0, 0, 0, false, arcane ? Map.of("HP_REGEN", -2d) : Map.of(), List.of(), Map.of(1, weapon),
                List.of(), List.of(), new CharacterHealth(20, Map.of()));
        session.character.apply(player, true);
        session.joining = false;

        try (var engine = Engine.create(); var stage = Executors.newSingleThreadExecutor()) {
            var revision = new AtomicReference<>(new Revision(UUID.randomUUID(), arcane ? 80 : 25));
            var masters = new MasterData(path -> masterReply(path, revision.get(), implementationId, arcane));
            var original = masters.refresh();
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(5), Duration.ofSeconds(2), 100_000, 4096, 4096);
            var defense = new PaladinDefensePilot(engine, limits);
            var dkey = PaladinDefensePilot.KEY;
            var passiveScript = bundle(dkey, """
                    ({id:'paladin_defense_conversion',compileDefense(){return {schemaVersion:1,
                    phase:'incomingDefenseBeforeModifiers',sourceStat:'ATTACK',targetStat:'DEFENSE',
                    operation:'add_nonnegative_scaled',multiplier:0.2};}})
                    """);
            var dplan = stage.submit(() -> defense.load(passiveScript)).get(10, TimeUnit.SECONDS);
            var dprepared = new ScriptRegistry.Prepared<>("defense-fixture",
                    new ScriptRegistry.Master<>(original.revision(), original, Set.of(dkey)),
                    Map.of(dkey, passiveScript.entries().getFirst().sha256()), dplan);
            var pinnedDefense = new DefensePrograms.Snapshot(original,
                    Map.of(dkey.id(), new PassiveDefenseProgram.Published<>(dprepared)));
            var heal = new WizardSelfHealPilot(engine, limits, ignored -> {});
            var first = stage.submit(() -> heal.load(healBundle(100))).get(10, TimeUnit.SECONDS);
            var second = stage.submit(() -> heal.load(healBundle(40))).get(10, TimeUnit.SECONDS);
            var published = new AtomicReference<ActivePrograms.Snapshot<ActiveInvocation, Execution>>();
            var calls = new ArrayList<MasterData.Snapshot>();
            var api = SelfHealPilotTransport.connect(temp.newFolder().toPath(), account, arcane);
            var attacks = new AttackActions(sessions, ignored -> false, (p, target) -> {}, api.messages());
            if (arcane) {
                verifyArcaneCapture(player, api, attacks, masters, sessions, session, pinnedDefense, original,
                        implementationId, engine, stage, limits, first, second);
                return;
            }
            var skills = new SkillActions(api, masters, sessions, null, false, false, attacks, ignored -> false,
                    () -> pinnedDefense, new ActivePrograms<>(Set.of(implementationId), master -> {
                        calls.add(master);
                        return published.get();
                    }), ignored -> null);
            skills.reload(player, session, session.character);
            sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
            MinecraftServer.getSchedulerManager().processTick();
            var results = new ArrayList<SkillCasting.Result>();
            player.setHealth(5);
            var tick = SkillActions.class.getDeclaredMethod("tick");
            tick.setAccessible(true);
            tick.invoke(skills);
            var preview = SkillActions.class.getDeclaredMethod("ringContext", Player.class);
            preview.setAccessible(true);
            assertFalse(((ActionRing.Context) preview.invoke(skills, player)).slots().getFirst().available());
            assertFalse(skills.castFromDisk(player, 0, 0, () -> true, results::add));
            assertFalse(skills.isCasting(player));
            assertTrue(results.isEmpty());
            if (missingOnly) return;
            double maximum = player.getAttributeValue(Attribute.MAX_HEALTH);

            published.set(pair(original, implementationId, "first", first));
            assertTrue(((ActionRing.Context) preview.invoke(skills, player)).slots().getFirst().available());
            assertTrue(skills.castFromDisk(player, 0, 0, () -> true, results::add));
            assertTrue(skills.isCasting(player));
            revision.set(new Revision(UUID.randomUUID(), 80));
            var refreshed = masters.refresh();
            assertNotSame(original, refreshed);
            published.set(pair(refreshed, implementationId, "next", second));
            for (int i = 0; i < 3; i++) tick.invoke(skills);
            assertEquals(5, player.getHealth(), 0d);
            tick.invoke(skills);
            assertEquals(List.of(SkillCasting.Result.ACCEPTED), results);
            assertEquals(5 + maximum * .25, player.getHealth(), .0001);

            player.setHealth(5);
            assertTrue(skills.castFromDisk(player, 0, 0, () -> true, results::add));
            for (int i = 0; i < 4; i++) tick.invoke(skills);
            assertEquals(List.of(SkillCasting.Result.ACCEPTED, SkillCasting.Result.ACCEPTED), results);
            assertEquals(5 + maximum * .40, player.getHealth(), .0001);
            assertEquals(List.of(original, original, original, original, refreshed), calls);
        } finally {
            sessions.shutdown(p -> CompletableFuture.completedFuture(null));
            player.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }

    private static void verifyArcaneCapture(Player player, dev.astralrecord.dev2.infrastructure.api.AstralApi api,
            AttackActions attacks, MasterData masters, PlayerSessions sessions, PlayerSessions.Session session,
            DefensePrograms.Snapshot defense, MasterData.Snapshot exactMaster, String implementationId,
            Engine engine, java.util.concurrent.ExecutorService stage, GraalScriptRuntime.Limits limits,
            SelfHealProgram first, SelfHealProgram second) throws Exception {
        var loader = new MageArcaneFlowPilot(engine, limits, ignored -> {});
        var source = bundle(MageArcaneFlowPilot.KEY, """
                ({id:'mage_arcane_flow',compileArcaneFlow(){return {schemaVersion:1,phase:'beforeMagicCastTiming',
                  history:'lastAcceptedImplementation',condition:'differentImplementation',percentKey:'castTimeReductionPercent',
                  missingOrNonNumeric:'legacyDefault',nonFinite:'noReduction',range:'legacyClamp'};}})
                """);
        var before = new ArcaneFlowProgram.Published(exactMaster, "before", stage.submit(() -> loader.load(source)).get(10, TimeUnit.SECONDS));
        var after = new ArcaneFlowProgram.Published(exactMaster, "after", stage.submit(() -> loader.load(source)).get(10, TimeUnit.SECONDS));
        var firstActive = pair(exactMaster, implementationId, "before", first);
        var secondActive = pair(exactMaster, implementationId, "after", second);
        assertThrows(IllegalArgumentException.class, () -> new CastRules(firstActive, after));
        var firstRules = new CastRules(firstActive, before);
        var secondRules = new CastRules(secondActive, after);
        var published = new AtomicReference<>(firstRules);
        var swap = new AtomicBoolean(true);
        var readGenerations = new ArrayList<String>();
        var programs = new ActivePrograms<ActiveInvocation, Execution>(Set.of(implementationId),
                ignored -> { throw new AssertionError("Effect looked up outside the atomic cast generation"); });
        var skills = new SkillActions(api, masters, sessions, null, false, false, attacks, ignored -> false,
                () -> defense, programs, ignored -> null, master -> {
                    assertSame(exactMaster, master);
                    var taken = swap.getAndSet(false) ? published.getAndSet(secondRules) : published.get();
                    readGenerations.add(taken.active().generation());
                    return taken;
                });
        skills.reload(player, session, session.character);
        sessions.finish(session, () -> {}).get(5, TimeUnit.SECONDS);
        MinecraftServer.getSchedulerManager().processTick();
        var tick = SkillActions.class.getDeclaredMethod("tick");
        tick.setAccessible(true);
        tick.invoke(skills);
        var remembered = new SkillDefinition.Resolved(new JsonObject(), Map.of(), Set.of(), 0, 0, Map.of());
        MagicArcaneFlow.record(player, "a_different_physical_skill", remembered);
        double maximum = player.getAttributeValue(Attribute.MAX_HEALTH);
        var results = new ArrayList<SkillCasting.Result>();
        player.setHealth(0.5f);
        assertTrue(skills.castFromDisk(player, 0, 0, () -> true, results::add));
        for (int i = 0; i < 17; i++) tick.invoke(skills);
        assertTrue(results.isEmpty());
        tick.invoke(skills); // 20 ticks → 18 with 10% Arcane Flow; uses the old active rule despite the swap.
        assertEquals(List.of(SkillCasting.Result.ACCEPTED), results);
        assertEquals(0.5 + maximum * .8, player.getHealth(), .0001);

        player.setHealth(0.5f);
        assertTrue(skills.castFromDisk(player, 0, 0, () -> true, results::add));
        for (int i = 0; i < 19; i++) tick.invoke(skills);
        assertEquals(1, results.size()); // Same implementation gets no reduction; history recorded only on acceptance.
        tick.invoke(skills);
        assertEquals(List.of(SkillCasting.Result.ACCEPTED, SkillCasting.Result.ACCEPTED), results);
        assertEquals(0.5 + maximum * .4, player.getHealth(), .0001);

        published.set(new CastRules(secondActive, null));
        MagicArcaneFlow.record(player, "a_different_physical_skill", remembered);
        player.setHealth(0.5f);
        assertTrue(skills.castFromDisk(player, 0, 0, () -> true, results::add));
        for (int i = 0; i < 19; i++) tick.invoke(skills);
        assertEquals(2, results.size()); // Missing managed timing must not call the old Java rule.
        tick.invoke(skills);
        assertEquals(3, results.size());
        assertEquals(List.of("before", "after", "after"), readGenerations);
    }

    private static ActivePrograms.Snapshot<ActiveInvocation, Execution> pair(MasterData.Snapshot master,
            String implementationId, String generation, SelfHealProgram plan) {
        String digest = "a".repeat(64);
        var program = new ActivePrograms.Program<ActiveInvocation, Execution>(master, generation, implementationId,
                digest, invocation -> invocation.executeSelfHeal(plan));
        return new ActivePrograms.Snapshot<>(master, generation, Set.of(implementationId),
                Map.of(implementationId, digest), Map.of(implementationId, program));
    }
    private record Revision(UUID id, int percent) {}

    private static JsonObject wand() {
        return JsonParser.parseString("""
                {"schemaVersion":1,"id":"fixture_wand","icon":"minecraft:stick","equipment":{"slot":"WEAPON","tag":"WAND"}}
                """).getAsJsonObject();
    }

    private static com.google.gson.JsonElement masterReply(String path, Revision revision, String implementationId, boolean arcane) {
        if (path.equals("master-data/health")) return JsonParser.parseString("""
                {"lastSeedRunId":"%s","lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-07T00:00:00Z"}
                """.formatted(revision.id()));
        if (path.startsWith("Class/details?")) return JsonParser.parseString("""
                {"generation":"fixture","total":1,"items":[{"master":{"schemaVersion":1,"id":"wizard","usableSkills":["wizard_self_heal"%s]}}]}
                """.formatted(arcane ? ",\"mage_arcane_flow\"" : ""));
        if (path.startsWith("Skill/details?")) {
            var active = """
                    {"master":{"schemaVersion":1,"id":"wizard_self_heal",
                    "implementationId":"%s","castTimeTicks":%d,"tags":["magic"],"params":{"healPercent":%d}}}
                    """.formatted(implementationId, arcane ? 20 : 4, revision.percent());
            var timing = """
                    {"master":{"schemaVersion":1,"id":"mage_arcane_flow","implementationId":"mage_arcane_flow",
                    "passive":{"bindRequired":true},"params":{"castTimeReductionPercent":10}}}
                    """;
            return JsonParser.parseString("""
                    {"generation":"fixture","total":%d,"items":[%s]}
                    """.formatted(arcane ? 2 : 1, arcane ? active + "," + timing : active));
        }
        if (path.startsWith("Item/details?")) return JsonParser.parseString("""
                {"generation":"fixture","total":1,"items":[{"master":%s}]}
                """.formatted(wand()));
        if (path.equals("Mob?category=NPC")) return JsonParser.parseString("[]");
        if (path.equals("master-data/runtime-filebase")) return JsonParser.parseString("{\"schemaVersion\":1,\"files\":[]}");
        throw new AssertionError(path);
    }

    private static ScriptBundle healBundle(int cap) {
        return bundle(WizardSelfHealPilot.KEY, """
                ({id:'wizard_self_heal',compileSelfHeal(){return {schemaVersion:1,phase:'selfHealBeforeSettlement',
                    target:'self',percentKey:'healPercent',fallbackPercent:25,capPercent:%d,initialRingParticle:'end_rod',
                    initialRingRadius:0.8,initialRingPoints:28,initialPointParticle:'heart',initialPointHeight:1,
                    recoveredLineParticle:'end_rod',recoveredLineHeight:1.8,recoveredLineStep:0.35,
                    recoveredSound:'block.beacon.activate',recoveredSoundVolume:0.4,recoveredSoundPitch:1.45};}})
                """.formatted(cap));
    }

    private static ScriptBundle bundle(ScriptRegistry.Key key, String source) {
        String version = UUID.nameUUIDFromBytes(source.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        return new ScriptBundle(version, List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, key.id(), version, source)));
    }
}
