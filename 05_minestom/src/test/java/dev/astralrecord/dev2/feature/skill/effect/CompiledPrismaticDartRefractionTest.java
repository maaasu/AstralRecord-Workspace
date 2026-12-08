package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.scripting.ActivePrograms;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.WizardPrismaticDartPilot;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.EntitySoundEffectPacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public class CompiledPrismaticDartRefractionTest {
    private static final Pos ORIGIN = new Pos(8.5, 64, 8.5);
    private static final Map<String, Double> PLACER_STATS = Map.of(
            "ATTACK", 10d, "INTELLIGENCE", 20d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);
    private static final Map<String, Double> DART_STATS = Map.of(
            "ATTACK", 20d, "INTELLIGENCE", 20d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);
    private static final String DIRECT = "minecraft:block.amethyst_block.break";
    private static final String REFRACT = "minecraft:block.amethyst_block.chime";

    private record Result(float health, List<Float> hits, List<String> sounds) {}
    private record Scenario(Pos target, boolean placed, boolean own, boolean wall, boolean differentRoom) {
        private Scenario(Pos target, boolean placed, boolean own, boolean wall) {
            this(target, placed, own, wall, false);
        }
    }

    @Test(timeout = 35_000) public void ownPrismReplacesDirectHitButForeignPrismAndCloserContactsDoNot() throws Exception {
        MinecraftServer.init();
        var master = StorageTransportFixture.masterData().refresh();
        var bundled = ScriptBundle.readBundled();
        var entry = bundled.entries().stream().filter(x -> x.id().equals(WizardPrismaticDartPilot.KEY.id()))
                .findFirst().orElseThrow();
        var bundle = new ScriptBundle(bundled.fingerprint(), List.of(entry));
        ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution> dart;
        try (var engine = Engine.create(); var stage = Executors.newSingleThreadExecutor()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            var compiled = stage.submit(() -> new WizardPrismaticDartPilot(engine, limits, ignored -> {}).load(bundle))
                    .get(15, TimeUnit.SECONDS);
            dart = new ActivePrograms.Program<>(master, "fixture-generation", entry.id(), entry.sha256(),
                    invocation -> invocation.executePrismaticDart(compiled));
        }

        // Unaligned targets cannot be hit by the original Dart. Aligned targets must lose only refracted damage.
        var behind = new Pos(8.5, 64, 14);
        var offAxis = new Pos(11.5, 64, 12.5);
        var near = new Pos(8.5, 64, 9.5);
        assertEquals("no prism", new Result(64, List.of(36f), List.of(DIRECT)),
                run(dart, new Scenario(behind, false, true, false)));
        assertEquals("own prism with target off axis", new Result(91, List.of(3f, 3f, 3f), List.of(REFRACT)),
                run(dart, new Scenario(offAxis, true, true, false)));
        assertEquals("own prism with target behind it", new Result(91, List.of(3f, 3f, 3f), List.of(REFRACT)),
                run(dart, new Scenario(behind, true, true, false)));
        assertEquals("own prism but resolved definition has no prism tag", new Result(64, List.of(36f), List.of(DIRECT)),
                run(dart, new Scenario(behind, true, true, false), false));
        assertEquals("a closer enemy stops the Dart", new Result(64, List.of(36f), List.of(DIRECT)),
                run(dart, new Scenario(near, true, true, false)));
        assertEquals("foreign prism", new Result(64, List.of(36f), List.of(DIRECT)),
                run(dart, new Scenario(behind, true, false, false)));
        assertEquals("wall before the prism", new Result(100, List.of(), List.of()),
                run(dart, new Scenario(offAxis, true, true, true)));
        assertEquals("same owner carried to another instance", new Result(64, List.of(36f), List.of(DIRECT)),
                run(dart, new Scenario(behind, true, true, false, true)));
    }

    private static Result run(ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution> dart,
                              Scenario scenario) throws Exception {
        return run(dart,scenario,true);
    }

    private static Result run(ActivePrograms.Program<SkillEffects.ActiveInvocation, SkillEffects.Execution> dart,
                              Scenario scenario, boolean prismTagged) throws Exception {
        var manager = MinecraftServer.getInstanceManager();
        var world = room();
        var prismRoom = scenario.differentRoom() ? room() : world;
        var sounds = new ArrayList<String>();
        var shot = player(prismRoom, sounds);
        var caster = scenario.own() ? shot : player(world, new ArrayList<>());
        var enemy = new LivingEntity(EntityType.ZOMBIE);
        enemy.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        enemy.setHealth(100);
        enemy.setInstance(world, scenario.target()).get(5, TimeUnit.SECONDS);
        var hits = new ArrayList<Float>();
        var resources = new SkillEffects.Resources() {
            @Override public void hit(Player source, LivingEntity target, float applied, double finalDamage,
                                       boolean critical, boolean defeated) {
                assertSame(shot, source);
                assertSame(enemy, target);
                hits.add(applied);
            }
        };
        var effects = new SkillEffects(ignored -> null, entity -> entity == enemy, resources);
        try {
            if (scenario.placed()) {
                var prism = new JsonObject();
                prism.addProperty("placementRange", 3);
                prism.addProperty("durationTicks", 60);
                prism.addProperty("radius", 6);
                prism.addProperty("maxTargets", 1);
                prism.addProperty("projectileCount", 3);
                prism.addProperty("projectileSpeed", 1.5);
                prism.addProperty("damageRatio", .25);
                cast(effects, caster, "wizard_elemental_prism", prism, PLACER_STATS);
            }
            if (prismRoom != world) shot.setInstance(world, ORIGIN).get(5, TimeUnit.SECONDS);
            if (scenario.wall()) world.setBlock(8,65,9,Block.STONE);
            var params = new JsonObject();
            params.addProperty("range", 7);
            params.addProperty("projectileSpeed", 1);
            params.addProperty("damageRatio", 1.5);
            params.addProperty("hitRadius", .3);
            sounds.clear();
            assertTrue(effects.executeActive(shot, dart, params, DART_STATS, Set.of(), ignored -> {},
                    ignored -> {}, () -> true, "", () -> true, false, prismTagged, ignored -> null).accepted());
            for (int i=0; i<30; i++) world.scheduler().processTick();
            return new Result(enemy.getHealth(), List.copyOf(hits), List.copyOf(sounds));
        } finally {
            shot.remove();
            if (caster != shot) caster.remove();
            manager.unregisterInstance(world);
            if (prismRoom != world) manager.unregisterInstance(prismRoom);
        }
    }


    private static InstanceContainer room() throws Exception {
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        for (int x = 7; x <= 13; x++) {
            for (int z = 7; z <= 14; z++) world.setBlock(x, 63, z, Block.STONE);
        }
        return world;
    }

    private static void cast(SkillEffects effects, Player player, String id, JsonObject params,
                             Map<String, Double> stats) {
        assertTrue("Cast rejected: " + id, effects.execute(player, id, params, stats, Set.of(), ignored -> {}, () -> true));
    }

    private static Player player(InstanceContainer world, List<String> sounds) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof SoundEffectPacket sound) sounds.add(sound.soundEvent().key().asString());
                if (packet instanceof EntitySoundEffectPacket sound) sounds.add(sound.soundEvent().key().asString());
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "DartRefraction"));
        connection.setPlayer(player);
        player.setInstance(world, ORIGIN).get(5, TimeUnit.SECONDS);
        return player;
    }
}
