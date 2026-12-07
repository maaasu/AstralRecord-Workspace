package dev.astralrecord.dev2.core;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.ShieldActivationProgram;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.AdministratorShieldRechargePilot;
import dev.astralrecord.dev2.feature.scripting.DefensePilotDeployment.CastRules;
import dev.astralrecord.dev2.feature.scripting.ShieldRechargeProgram;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects;
import dev.astralrecord.dev2.feature.scripting.DefensePrograms;
import dev.astralrecord.dev2.feature.scripting.PaladinDefensePilot;
import dev.astralrecord.dev2.feature.scripting.PassiveDefenseProgram;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.ShieldActivationLoader;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.feature.skill.effect.SkillBuffs;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import dev.astralrecord.dev2.infrastructure.api.ShieldActivationTransport;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.graalvm.polyglot.Engine;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class SkillShieldActivationIntegrationTest {
    private static final String SHIELD = "swordsman_shield_activate";
    private static final String RECHARGE = "administrator_shield_recharge";
    private static final String DEFENSE = "paladin_defense_conversion";
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test(timeout = 40_000) public void actualThreePathsUseThePinnedPlanWithoutChangingRefillAndDamage()
            throws Exception {
        MinecraftServer.init();
        var revision = new AtomicReference<>(UUID.randomUUID());
        var implementation = new AtomicReference<>(SHIELD);
        var masters = masters(revision, implementation);
        var original = masters.refresh();
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var sessions = new PlayerSessions();
        var main = join(world, sessions, "Shield", "swordman", 25, 15);
        var unlearned = join(world, sessions, "Unlearned", "swordman", 25, 15);
        var below = join(world, sessions, "BelowLevel", "swordman", 3, 15);
        var status = join(world, sessions, "BelowStatus", "swordman", 25, 0);
        var forbidden = join(world, sessions, "ForbiddenClass", "mage", 25, 15);
        var targets = List.of(main, unlearned, below, status, forbidden);
        try {
            var api = ShieldActivationTransport.connect(temp.newFolder().toPath(), Map.of(
                    main.character().accountId(), true, below.character().accountId(), true,
                    status.character().accountId(), true, forbidden.character().accountId(), true));
            var attacks = new AttackActions(sessions, ignored -> false, (p, target) -> {}, api.messages());
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(10), Duration.ofSeconds(3), 100_000, 1024, 2048);
            DefensePrograms.Snapshot defense;
            ShieldActivationProgram.Published plan;
            ShieldRechargeProgram recharge;
            try (var engine = Engine.create("js")) {
                var key = PaladinDefensePilot.KEY;
                var defenseBundle = ScriptBundle.readBundled();
                var entry = defenseBundle.entries().stream().filter(e -> e.id().equals(DEFENSE)).findFirst().orElseThrow();
                var prepared = new PaladinDefensePilot(engine, limits).load(new ScriptBundle(defenseBundle.fingerprint(), List.of(entry)));
                var master = new ScriptRegistry.Master<>(original.revision(), original, Set.of(key));
                defense = new DefensePrograms.Snapshot(original, Map.of(DEFENSE,
                        new PassiveDefenseProgram.Published<>(new ScriptRegistry.Prepared<>("defense", master,
                                Map.of(key, entry.sha256()), prepared))));
                String fixture;
                try (var resource = getClass().getResourceAsStream(
                        "/dev/astralrecord/dev2/feature/scripting/shield-activation-fixture.esbuild.js")) {
                    assertNotNull(resource);
                    fixture = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
                }
                plan = new ShieldActivationProgram.Published(original,
                        new ShieldActivationLoader(engine, limits).load(new ScriptBundle("shield", List.of(
                                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, SHIELD, "fixture", fixture)))));
                recharge = new AdministratorShieldRechargePilot(engine, limits, ignored -> {}).load(
                        new ScriptBundle("recharge", List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, RECHARGE,
                                "fixture", """
                                ({id:'administrator_shield_recharge',compileShieldRecharge(){return {
                                  version:1,behavior:'increaseMaxShieldAndConfigureIncrementalRecharge',
                                  maximumBonusParameter:'maxShield',delaySecondsParameter:'rechargeDelaySeconds',
                                  percentPerSecondParameter:'rechargePercentPerSecond'
                                };}})
                                """))));
            }
            var publication = new AtomicReference<>(plan);
            var afterLookup = new AtomicReference<Runnable>();
            var lookups = new AtomicInteger();
            var requested = new AtomicReference<MasterData.Snapshot>();
            var skills = new SkillActions(api, masters, sessions, null, false, false, attacks, ignored -> false,
                    () -> defense, new ActivePrograms<>(Set.of(), ignored -> null), master -> {
                        requested.set(master);
                        lookups.incrementAndGet();
                        var step = afterLookup.getAndSet(null);
                        if (step != null) step.run();
                        return publication.get();
                    }, master -> {
                        String generation = "recharge-fixture";
                        var active = new ActivePrograms.Snapshot<SkillEffects.ActiveInvocation, SkillEffects.Execution>(
                                master, generation, Set.of(), Map.of(), Map.of());
                        return new CastRules(active, null, null, null, null, null, null, null, null, null, null, null, null,
                                new ShieldRechargeProgram.Published(master, generation, recharge));
                    });
            for (var target : targets) {
                skills.reload(target.player(), target.session(), target.character());
                sessions.finish(target.session(), () -> {}).get(5, TimeUnit.SECONDS);
            }
            MinecraftServer.getSchedulerManager().processTick();
            var casting = casting(skills, main.player());

            buff(main.player(), 7d);
            skills.refillAfterLevelUp(main.player());
            assertEquals(60d, casting.currentShield(), 0d); // base 40 + buff 7 + recharge 13
            assertEquals(1, lookups.get());
            for (var target : targets.subList(1, targets.size())) {
                skills.refillAfterLevelUp(target.player());
                assertEquals(0d, casting(skills, target.player()).currentShield(), 0d);
            }
            assertEquals(1, lookups.get()); // No plan can grant a skill the host rejected.

            casting.grantTemporaryShield(7d, 400);
            buff(main.player(), 3d);
            tick(skills);
            assertEquals(63d, casting.currentShield(), 0d); // cap 56 + unaffected temporary shield 7
            assertEquals(2, lookups.get());
            casting.shieldDamage(4d);
            assertEquals(59d, casting.currentShield(), 0d);
            assertTrue(casting.consume(Map.of(Resource.MANA, 5d)));
            skills.refillAfterFieldDeath(main.player());
            assertEquals(43d, casting.currentShield(), 0d); // no recharge bonus, temporary shield cleared by existing code
            assertEquals(15d, casting.vitals().mana(), 0d);
            assertEquals(3, lookups.get());
            assertSame(original, requested.get());

            // A stale pair must not restore normal shield using the Java implementation.
            revision.set(UUID.randomUUID());
            var refreshed = masters.refresh();
            assertNotSame(original, refreshed);
            main.player().setHealth(2f);
            skills.refillAfterLevelUp(main.player());
            assertEquals(0d, casting.currentShield(), 0d);
            assertEquals(main.player().getAttributeValue(Attribute.MAX_HEALTH), main.player().getHealth(), 0d);
            assertSame(refreshed, requested.get());

            publication.set(new ShieldActivationProgram.Published(refreshed, plan.program()));
            skills.refillAfterLevelUp(main.player());
            assertEquals(56d, casting.currentShield(), 0d);
            publication.set(null);
            tick(skills);
            assertEquals(0d, casting.currentShield(), 0d);
            skills.refillAfterFieldDeath(main.player());
            assertEquals(0d, casting.currentShield(), 0d);

            // Same-account/new-character generation: do not settle anything after resolving an old operation.
            publication.set(new ShieldActivationProgram.Published(refreshed, plan.program()));
            main.player().setHealth(2f);
            afterLookup.set(() -> main.session().characterGeneration++);
            skills.refillAfterLevelUp(main.player());
            assertEquals(2d, main.player().getHealth(), 0d);
            assertEquals(0d, casting.currentShield(), 0d);

            skills.refillAfterLevelUp(main.player());
            casting.grantTemporaryShield(7d, 400);
            assertEquals(63d, casting.currentShield(), 0d);
            buff(main.player(), 1d);
            afterLookup.set(() -> main.session().characterGeneration++);
            tick(skills);
            assertEquals(63d, casting.currentShield(), 0d); // No stale cap was applied to the next generation.
            assertTrue(casting.consume(Map.of(Resource.MANA, 5d)));
            afterLookup.set(() -> main.session().characterGeneration++);
            skills.refillAfterFieldDeath(main.player());
            assertEquals(63d, casting.currentShield(), 0d); // Existing temporary shield was not cleared.
            assertEquals(10d, casting.vitals().mana(), 0d);
            skills.refillAfterFieldDeath(main.player());
            assertEquals(41d, casting.currentShield(), 0d);

            implementation.set("other_shield_implementation");
            revision.set(UUID.randomUUID());
            var unsupported = masters.refresh();
            publication.set(new ShieldActivationProgram.Published(unsupported, plan.program()));
            int requestsBefore = lookups.get();
            skills.refillAfterLevelUp(main.player());
            assertEquals(0d, casting.currentShield(), 0d);
            assertEquals(requestsBefore, lookups.get());
        } finally {
            for (var target : targets) SkillBuffs.clear(target.player());
            sessions.shutdown(p -> CompletableFuture.completedFuture(null));
            for (var target : targets) target.player().remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }

    @Test(timeout = 40_000) public void ordinaryMobDamageAppliesReductionBeforeShieldWithoutReducingPrecalculatedDamageAgain()
            throws Exception {
        MinecraftServer.updateProcess();
        var masters = masters(new AtomicReference<>(UUID.randomUUID()), new AtomicReference<>(SHIELD));
        var master = masters.refresh();
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var sessions = new PlayerSessions();
        var target = join(world, sessions, "Veil", "mage", 25, 0);
        var player = target.player();
        var origin = new Pos(8, 64, 8);
        var mob = CombatMob.challenge(JsonParser.parseString("""
                {"id":"veil_fixture","name":"Veil fixture","category":"ENEMY","entityType":"ZOMBIE",
                 "baseStats":[{"status":"MAX_HEALTH","value":20},{"status":"ATTACK","value":10},
                              {"status":"ACCURACY","value":100},{"status":"CRITICAL_RATE","value":0}],
                 "ai":{"combat":{"normalAttack":{"range":3,"intervalTicks":20}}}}
                """).getAsJsonObject(), 1, origin, ignored -> true, ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
        mob.setInstance(world, origin).get(5, TimeUnit.SECONDS);
        try {
            var api = ShieldActivationTransport.connect(temp.newFolder().toPath(), Map.of(target.character().accountId(), true));
            var attacks = new AttackActions(sessions, ignored -> false, (p, hit) -> {}, api.messages());
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(10), Duration.ofSeconds(3), 100_000, 1024, 2048);
            DefensePrograms.Snapshot defense;
            try (var engine = Engine.create("js")) {
                var key = PaladinDefensePilot.KEY;
                var bundle = ScriptBundle.readBundled();
                var entry = bundle.entries().stream().filter(e -> e.id().equals(DEFENSE)).findFirst().orElseThrow();
                var prepared = new PaladinDefensePilot(engine, limits).load(new ScriptBundle(bundle.fingerprint(), List.of(entry)));
                defense = new DefensePrograms.Snapshot(master, Map.of(DEFENSE, new PassiveDefenseProgram.Published<>(
                        new ScriptRegistry.Prepared<>("defense", new ScriptRegistry.Master<>(master.revision(), master, Set.of(key)),
                                Map.of(key, entry.sha256()), prepared))));
            }
            var skills = new SkillActions(api, masters, sessions, null, false, false, attacks, ignored -> false,
                    () -> defense, new ActivePrograms<>(Set.of(), ignored -> null), ignored -> null);
            skills.reload(player, target.session(), target.character());
            sessions.finish(target.session(), () -> {}).get(5, TimeUnit.SECONDS);
            MinecraftServer.getSchedulerManager().processTick();
            skills.register();
            var casting = casting(skills, player);
            player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
            player.setHealth(100f);
            ordinaryHit(mob, player);
            assertEquals(90f, player.getHealth(), .0001f);

            assertTrue(SkillBuffs.apply(player, "wizard_mana_veil", 100,
                    List.of(new SkillBuffs.Modifier("DAMAGE_REDUCTION_RATE", SkillBuffs.Operation.FLAT, 20d)), false));
            player.setHealth(100f);
            ordinaryHit(mob, player);
            assertEquals(92f, player.getHealth(), .0001f);

            player.setHealth(100f);
            casting.grantTemporaryShield(6d, 100);
            ordinaryHit(mob, player);
            assertEquals(98f, player.getHealth(), .0001f);
            assertEquals(0d, casting.currentShield(), .0001d);

            player.setHealth(100f);
            casting.grantTemporaryShield(9d, 100);
            ordinaryHit(mob, player);
            assertEquals(100f, player.getHealth(), .0001f);
            assertEquals(1d, casting.currentShield(), .0001d);

            casting.shieldDamage(casting.currentShield());
            player.setHealth(100f);
            player.damage(Damage.fromEntity(mob, 8f)); // Damage producer has already applied the 20% reduction.
            assertEquals(92f, player.getHealth(), .0001f);
        } finally {
            SkillBuffs.clear(player);
            sessions.shutdown(p -> CompletableFuture.completedFuture(null));
            player.remove();
            mob.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }

    private static void ordinaryHit(CombatMob mob, Player player) throws Exception {
        // Deterministic tap into the ordinary Mob damage producer, shared by melee and field arrows.
        var definitionField = CombatMob.class.getDeclaredField("definition");
        definitionField.setAccessible(true);
        var definition = definitionField.get(mob);
        var offenseAccessor = definition.getClass().getDeclaredMethod("offense");
        offenseAccessor.setAccessible(true);
        var offense = offenseAccessor.invoke(definition);
        var apply = CombatMob.class.getDeclaredMethod("applyAttack", LivingEntity.class, offense.getClass(), double.class);
        apply.setAccessible(true);
        apply.invoke(mob, player, offense, 1d);
    }

    private static void buff(Player player, double amount) {
        SkillBuffs.clear(player);
        assertTrue(SkillBuffs.apply(player, "fixture-shield", 200,
                List.of(new SkillBuffs.Modifier("MAX_SHIELD", SkillBuffs.Operation.FLAT, amount)), false));
    }

    private static void tick(SkillActions actions) throws Exception {
        var tick = SkillActions.class.getDeclaredMethod("tick");
        tick.setAccessible(true);
        tick.invoke(actions);
    }

    private static SkillCasting casting(SkillActions actions, Player player) throws Exception {
        var field = SkillActions.class.getDeclaredField("players");
        field.setAccessible(true);
        var runtime = ((Map<?, ?>) field.get(actions)).get(player);
        var casting = runtime.getClass().getDeclaredField("casting");
        casting.setAccessible(true);
        return (SkillCasting) casting.get(runtime);
    }

    private static MasterData masters(AtomicReference<UUID> revision, AtomicReference<String> implementation) {
        return new MasterData(path -> {
            if (path.equals("master-data/health")) return JsonParser.parseString("""
                    {"lastSeedRunId":"%s","lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-12-07T00:00:00Z"}
                    """.formatted(revision.get()));
            if (path.startsWith("Class/details?")) return JsonParser.parseString("""
                    {"generation":"fixture","total":2,"items":[{"master":{"schemaVersion":1,"id":"swordman",
                    "usableSkills":["swordsman_shield_activate","administrator_shield_recharge"]}},
                    {"master":{"schemaVersion":1,"id":"mage","usableSkills":[]}}]}
                    """);
            if (path.startsWith("Skill/details?")) return JsonParser.parseString("""
                    {"generation":"fixture","total":2,"items":[{"master":{"schemaVersion":1,"id":"swordsman_shield_activate",
                    "implementationId":"%s","requiredLevel":10,"requiredStatuses":[{"status":"STRENGTH","value":10}],
                    "passive":{"bindRequired":false}}},
                    {"master":{"schemaVersion":1,"id":"administrator_shield_recharge",
                    "implementationId":"administrator_shield_recharge","passive":{"bindRequired":true},
                    "params":{"maxShield":13,"rechargeDelaySeconds":8,"rechargePercentPerSecond":2}}}]}
                    """.formatted(implementation.get()));
            if (path.startsWith("Item/details?")) return JsonParser.parseString("""
                    {"generation":"fixture","total":0,"items":[]}
                    """);
            if (path.equals("Mob?category=NPC")) return JsonParser.parseString("[]");
            if (path.equals("master-data/runtime-filebase"))
                return JsonParser.parseString("{\"schemaVersion\":1,\"files\":[]}");
            throw new AssertionError(path);
        });
    }

    private static Target join(InstanceContainer world, PlayerSessions sessions, String name, String classId,
                               int level, double strength)
            throws Exception {
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        wire.setClientState(ConnectionState.PLAY);
        wire.setServerState(ConnectionState.PLAY);
        var player = new Player(wire, new GameProfile(UUID.randomUUID(), name));
        wire.setPlayer(player);
        player.setInstance(world, new Pos(8, 64, 8)).get(5, TimeUnit.SECONDS);
        var session = sessions.begin(player);
        session.character = new CharacterState(player.getUuid(), UUID.randomUUID(), name, 0, 0, level, 0,
                classId, "fixture", 1, 0, 0, 0, 0, 0, false,
                Map.of("MAX_SHIELD", 40d, "STRENGTH", strength), List.of(), Map.of(), List.of(), List.of(),
                new CharacterHealth(30, Map.of()));
        session.joining = false;
        return new Target(player, session);
    }

    private record Target(Player player, PlayerSessions.Session session) {
        CharacterState character() { return session.character; }
    }
}
