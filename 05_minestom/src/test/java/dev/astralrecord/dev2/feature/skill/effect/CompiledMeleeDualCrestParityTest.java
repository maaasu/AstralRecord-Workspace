package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.MeleeDualCrestPilot;
import dev.astralrecord.dev2.feature.scripting.MeleeDualCrestProgram;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.graalvm.polyglot.Engine;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

public class CompiledMeleeDualCrestParityTest {
    private final AtomicLong clock = new AtomicLong(10);
    private final AtomicBoolean currentGeneration = new AtomicBoolean(true), bound = new AtomicBoolean(true);
    private final Object owner = new Object();
    private final List<UUID> followups = new ArrayList<>();
    private final List<Map<Resource, Double>> costs = new ArrayList<>();
    private double available = 9d, reduction;
    private final SkillEffects effects = new SkillEffects(ignored -> null, enemy -> Boolean.TRUE.equals(enemy.getTag(SkillEffects.HOSTILE)),
            new SkillEffects.Resources() {
                @Override public boolean consume(Player player, Map<Resource, Double> charge) {
                    if (charge.getOrDefault(Resource.ENERGY, 0d) > available) return false;
                    costs.add(charge);
                    available -= charge.getOrDefault(Resource.ENERGY, 0d);
                    return true;
                }

                @Override public void hit(Player source, LivingEntity target, float applied, double finalDamage,
                                          boolean critical, boolean defeated) {
                    followups.add(target.getUuid());
                }
            });
    private Player player;
    private LivingEntity first, second, third;
    private InstanceContainer world;
    private MeleeDualCrestProgram.Published published;
    private SkillDefinition.Resolved rank1;

    @Before public void setup() throws Exception {
        MinecraftServer.init();
        world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket ignored) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        wire.setClientState(ConnectionState.PLAY);
        wire.setServerState(ConnectionState.PLAY);
        player = new Player(wire, new GameProfile(UUID.randomUUID(), "CrestFixture")) {
            @Override public long getAliveTicks() { return clock.get(); }
        };
        var pos = new Pos(5, 64, 5);
        player.setRespawnPoint(pos);
        player.setHealth(20);
        player.setInstance(world, pos).get(5, TimeUnit.SECONDS);
        first = mob(4, 8);
        second = mob(5, 8);
        third = mob(6, 8);
        var revision = UUID.randomUUID();
        var master = new MasterData(path -> JsonParser.parseString(path.equals("master-data/health")
                ? "{\"lastSeedRunId\":\"" + revision + "\",\"lastSeedRunStatus\":\"SUCCEEDED\",\"lastSucceededAt\":\"2026-12-07T00:00:00Z\"}"
                : path.equals("master-data/runtime-filebase") ? "{\"schemaVersion\":1,\"files\":[]}"
                : path.equals("Mob?category=NPC") ? "[]" : "{\"generation\":\"fixture\",\"total\":0,\"items\":[]}")).refresh();
        var bundle = System.getProperty("astral.dualcrest.bundle") == null ? ScriptBundle.readBundled()
                : ScriptBundle.read(Path.of(System.getProperty("astral.dualcrest.bundle")));
        var entry = bundle.entries().stream().filter(e -> e.id().equals(MeleeDualCrestProgram.ID)).findFirst().orElseThrow();
        try (var engine = Engine.create()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(5), Duration.ofSeconds(2), 100_000, 4096, 4096);
            var program = new MeleeDualCrestPilot(engine, limits, ignored -> {}).load(new ScriptBundle(bundle.fingerprint(), List.of(entry)));
            published = new MeleeDualCrestProgram.Published(master, "pathed-content", program);
            var masterRow = JsonParser.parseString("""
                  {"id":"melee_dual_crest","implementationId":"melee_dual_crest","maxLevel":5,
                   "resourceType":"ENERGY","resourceCost":2,"cooldownTicks":80,"passive":{"bindRequired":true},
                   "params":{"hitThreshold":3,"hitIntervalTicks":10,"crestDurationTicks":120,"targetRange":7,"damageRatio":0.35},
                   "levels":[{"level":2,"paramDeltas":{"damageRatio":0.05}},{"level":3,"paramDeltas":{"damageRatio":0.05}},
                             {"level":4,"paramDeltas":{"damageRatio":0.05}},{"level":5,"paramDeltas":{"damageRatio":0.05}}]}
                    """).getAsJsonObject();
            program.validateMaster(masterRow);
            var definition = new SkillDefinition(masterRow);
            rank1 = definition.resolve(new dev.astralrecord.dev2.feature.character.CharacterState.Skill(MeleeDualCrestProgram.ID, 1,
                    UUID.randomUUID(), 1, List.of()), ignored -> null);
            assertEquals(.55, program.resolve(definition.resolve(new dev.astralrecord.dev2.feature.character.CharacterState.Skill(
                    MeleeDualCrestProgram.ID, 5, UUID.randomUUID(), 1, List.of()), ignored -> null)).ratio(), 1e-9);
            masterRow.getAsJsonObject("params").remove("targetRange");
            assertThrows(java.io.IOException.class, () -> program.validateMaster(masterRow));
        }
    }

    @Test public void oneTargetOneTickAndPinnedPlanAfterGenerationChanges() {
        hit(first, 10);
        hit(second, 10); // Same-window hit does not increase marks.
        hit(second, 20);
        hit(third, 30);
        assertTrue(costs.isEmpty());
        currentGeneration.set(false); // Old callback may settle, but old hits cannot start a new series.
        reduction = 50;
        tick(31);
        assertEquals(List.of(Map.of(Resource.ENERGY, 1d)), costs);
        assertEquals(List.of(third.getUuid()), followups);
        assertTrue(first.getHealth() == 20f && second.getHealth() == 20f);
        assertTrue(third.getHealth() < 20f);
        effects.clear(player); // Death/world-style clear retains the same session's internal cooldown.
        currentGeneration.set(true);
        hit(first, 110);
        assertFalse(effects.hasDualCrestMarks(player));
        hit(first, 111);
        assertTrue(effects.hasDualCrestMarks(player));
    }

    @Test public void lostTargetOrInsufficientEnergyKeepTwoMarksAndDistinctTargetCanRetry() {
        hit(first, 10);
        hit(second, 20);
        hit(third, 30);
        // Occlusion appears after admission but before the only scheduled follow-up.
        world.setBlock(5, 65, 6, Block.STONE);
        world.setBlock(6, 65, 6, Block.STONE);
        tick(31);
        assertTrue(costs.isEmpty());
        assertTrue(effects.hasDualCrestMarks(player));
        world.setBlock(5, 65, 6, Block.AIR);
        world.setBlock(6, 65, 6, Block.AIR);
        hit(second, 40);
        available = 1;
        tick(41);
        assertTrue(costs.isEmpty());
        available = 2;
        hit(first, 50);
        tick(51);
        assertEquals(List.of(Map.of(Resource.ENERGY, 2d)), costs);
        assertEquals(List.of(first.getUuid()), followups);
    }

    @Test public void expiryAndUnbindCannotReleaseOldPending() {
        hit(first, 10);
        hit(second, 130); // First mark expired exactly here.
        hit(third, 140);
        tick(141);
        assertTrue(costs.isEmpty());
        hit(first, 150);
        bound.set(false);
        effects.clearDualCrestMarks(player);
        bound.set(true);
        tick(151);
        assertTrue(costs.isEmpty());
        assertFalse(effects.hasDualCrestMarks(player));
    }

    private void hit(LivingEntity target, long now) {
        clock.set(now);
        var policy = new SkillEffects.DualCrestEvents(owner, published, () -> published.program().resolve(rank1),
                currentGeneration::get, bound::get, () -> reduction);
        effects.normalHit(player, target, player.getPosition().add(0, player.getEyeHeight(), 0),
                Map.of("ATTACK", 8d, "ACCURACY", 100d, "CRITICAL_RATE", 0d), "SWORD", true, () -> true,
                () -> true, new SkillEffects.ConditionEvents(null, () -> null, null, null, () -> false, () -> false, null, null, policy), ignored -> null);
    }

    private void tick(long now) {
        clock.set(now);
        world.scheduler().processTick();
    }

    private LivingEntity mob(int x, int z) throws Exception {
        var mob = new LivingEntity(EntityType.ZOMBIE);
        mob.setTag(SkillEffects.HOSTILE, true);
        mob.setHealth(20);
        mob.setInstance(world, new Pos(x, 64, z)).get(5, TimeUnit.SECONDS);
        return mob;
    }
}
