package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.scripting.FireballProgram;
import dev.astralrecord.dev2.feature.scripting.MageFireballPilot;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.EntitySoundEffectPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public final class CompiledFireballFirePrismOptInTest {
    private static final Pos ORIGIN = new Pos(8.5, 64, 8.5);
    private static final Pos CENTER = new Pos(8.5, 64, 14);
    private static final Pos OFF_AXIS = new Pos(11.5, 64, 12.5);
    private static final Pos NEAR = new Pos(8.5, 64, 9.5);
    private static final String LAUNCH = "minecraft:entity.blaze.shoot";
    private static final String EXPLODE = "minecraft:entity.generic.explode";
    private static final String PRISM = "minecraft:block.amethyst_block.chime";
    private static final Map<String, Double> FIREBALL = Map.of(
            "ATTACK", 20d, "INTELLIGENCE", 20d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);
    private static final Map<String, Double> PLACEMENT = Map.of(
            "ATTACK", 10d, "INTELLIGENCE", 20d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);
    private static final Map<String, Double> RESISTANCE = Map.of("FIRE_RESISTANCE", 50d);
    private enum Prism { NONE, OWN, FOREIGN, EXPIRED }
    private enum Route { CLEAR, BLOCKED, SHORT, OWNER_CHANGED, INSTANCE_CHANGED, OWNER_CHANGED_AFTER_REFRACTION }
    private record Observation(float hp, List<Float> hits, List<String> cues, long explosionParticles) {}

    @Test(timeout = 35_000) public void fireballDirectOrOwnFireRefractionNeverBothAndOnlyWhenOptedIn() throws Exception {
        MinecraftServer.init();
        var program = compiled();
        var direct = new Observation(82, List.of(18f), List.of(LAUNCH, EXPLODE), 1);
        var refract = new Observation(95.5f, List.of(1.5f, 1.5f, 1.5f), List.of(LAUNCH, PRISM), 0);
        assertEquals("no prism", direct, run(program, CENTER, true, Prism.NONE, Route.CLEAR));
        assertEquals("own prism, same line enemy", refract, run(program, CENTER, true, Prism.OWN, Route.CLEAR));
        assertEquals("own prism, off-axis enemy", refract, run(program, OFF_AXIS, true, Prism.OWN, Route.CLEAR));
        assertEquals("foreign prism", direct, run(program, CENTER, true, Prism.FOREIGN, Route.CLEAR));
        assertEquals("same prism when master had no tag", direct, run(program, CENTER, false, Prism.OWN, Route.CLEAR));
        assertEquals("closer enemy outranks prism", direct, run(program, NEAR, true, Prism.OWN, Route.CLEAR));
        assertEquals("expired prism", direct, run(program, CENTER, true, Prism.EXPIRED, Route.CLEAR));
    }

    @Test(timeout = 35_000) public void physicalWallWinsAndRangeOrInvalidatedCastDoesNotDetonate() throws Exception {
        MinecraftServer.init();
        var program = compiled();
        var none = new Observation(100, List.of(), List.of(LAUNCH), 0);
        assertEquals("wall before prism", new Observation(100, List.of(), List.of(LAUNCH, EXPLODE), 1),
                run(program, CENTER, true, Prism.OWN, Route.BLOCKED));
        assertEquals("short range, before prism or enemy", none,
                run(program, CENTER, true, Prism.OWN, Route.SHORT));
        assertEquals("owner epoch invalidation before contact", none,
                run(program, CENTER, true, Prism.OWN, Route.OWNER_CHANGED));
        assertEquals("instance transfer before contact", none,
                run(program, CENTER, true, Prism.OWN, Route.INSTANCE_CHANGED));
        assertEquals("refraction admitted but owner invalidated before follow-up", new Observation(100,
                List.of(), List.of(LAUNCH, PRISM), 0),
                run(program, CENTER, true, Prism.OWN, Route.OWNER_CHANGED_AFTER_REFRACTION));
    }

    private static Observation run(FireballProgram program, Pos targetPos, boolean tagged, Prism prism, Route route)
            throws Exception {
        var manager = MinecraftServer.getInstanceManager();
        var world = room();
        var other = route == Route.INSTANCE_CHANGED ? room() : null;
        var sounds = new ArrayList<String>();
        var particles = new ArrayList<Particle>();
        var shooter = join(world, sounds, particles);
        var prismOwner = prism == Prism.FOREIGN ? join(world, new ArrayList<>(), new ArrayList<>()) : shooter;
        var enemy = new LivingEntity(EntityType.ZOMBIE);
        var hits = new ArrayList<Float>();
        var active = new AtomicBoolean(true);
        var magic = new MagicMigrationEffects();
        var targeting = new SkillTargeting(e -> e == enemy);
        var resources = new SkillEffects.Resources() {
            @Override public Map<String, Double> targetStats(LivingEntity ignored) { return RESISTANCE; }
            @Override public void hit(Player owner, LivingEntity target, float applied, double computed,
                                      boolean critical, boolean killed) {
                assertSame(shooter, owner);
                assertSame(enemy, target);
                assertFalse(critical || killed);
                hits.add(applied);
            }
        };
        try {
            enemy.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
            enemy.setHealth(100);
            enemy.setInstance(world, targetPos).get(5, TimeUnit.SECONDS);
            if (prism != Prism.NONE) {
                var params = new JsonObject();
                params.addProperty("placementRange", 3);
                params.addProperty("durationTicks", prism == Prism.EXPIRED ? 1 : 60);
                params.addProperty("radius", 6);
                params.addProperty("maxTargets", 1);
                params.addProperty("projectileCount", 3);
                params.addProperty("projectileSpeed", 1.5d);
                params.addProperty("damageRatio", .25d);
                assertTrue(magic.execute("wizard_elemental_prism",
                        cast(prismOwner, world, params, PLACEMENT, active, targeting, resources, magic)).accepted());
            }
            if (prism == Prism.EXPIRED)
                for (int i = 0; i < 4; i++) world.scheduler().processTick();
            if (route == Route.BLOCKED)
                for (int y = 64; y <= 66; y++) world.setBlock(8, y, 9, Block.STONE);
            var params = new JsonObject();
            params.addProperty("range", route == Route.SHORT ? .4 : 7);
            params.addProperty("projectileSpeed", 1);
            params.addProperty("damageRatio", 1.5);
            params.addProperty("projectileHitRadius", .3);
            params.addProperty("radius", 2);
            sounds.clear();
            particles.clear();
            assertTrue(CompiledFireballEffect.execute(
                    cast(shooter, world, params, FIREBALL, active, targeting, resources, magic), program, tagged).accepted());
            if (route == Route.OWNER_CHANGED) active.set(false);
            if (other != null) shooter.setInstance(other, ORIGIN).get(5, TimeUnit.SECONDS);
            for (int i = 0; i < 32; i++) {
                world.scheduler().processTick();
                if (route == Route.OWNER_CHANGED_AFTER_REFRACTION && sounds.contains(PRISM)) active.set(false);
            }
            var cues = sounds.stream().filter(s -> Set.of(LAUNCH, EXPLODE, PRISM).contains(s)).toList();
            return new Observation(enemy.getHealth(), List.copyOf(hits), cues,
                    particles.stream().filter(p -> p == Particle.EXPLOSION).count());
        } finally {
            active.set(false);
            world.scheduler().processTick();
            enemy.remove();
            shooter.remove();
            if (prismOwner != shooter) prismOwner.remove();
            manager.unregisterInstance(world);
            if (other != null) manager.unregisterInstance(other);
        }
    }

    private static SkillEffects.Cast cast(Player who, InstanceContainer world, JsonObject params,
            Map<String, Double> stats, AtomicBoolean active, SkillTargeting target,
            SkillEffects.Resources resources, MagicMigrationEffects magic) {
        return new SkillEffects.Cast(who, world, ORIGIN.asVec(), ORIGIN.asVec().add(0, 1.62, 0),
                new Vec(0, 0, 1), new Vec(1, 0, 0), params, stats, ignored -> {}, ignored -> {},
                active::get, ignored -> Map.of(), target, Set.of(), resources, 1, magic, "", () -> true);
    }

    private static FireballProgram compiled() throws Exception {
        var seed = ScriptBundle.readBundled();
        var asset = seed.entries().stream().filter(e -> e.id().equals(MageFireballPilot.KEY.id())).findFirst().orElseThrow();
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new MageFireballPilot(engine, limits, ignored -> {}).load(new ScriptBundle(seed.fingerprint(), List.of(asset)));
        }
    }

    private static InstanceContainer room() throws Exception {
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        for (int x = 7; x <= 13; x++)
            for (int z = 7; z <= 14; z++) world.setBlock(x, 63, z, Block.STONE);
        return world;
    }

    private static Player join(InstanceContainer world, List<String> sounds, List<Particle> particles) throws Exception {
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof SoundEffectPacket sound) sounds.add(sound.soundEvent().key().asString());
                if (packet instanceof EntitySoundEffectPacket sound) sounds.add(sound.soundEvent().key().asString());
                if (packet instanceof ParticlePacket effect) particles.add(effect.particle());
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        wire.setClientState(ConnectionState.PLAY);
        wire.setServerState(ConnectionState.PLAY);
        var player = new Player(wire, new GameProfile(UUID.randomUUID(), "FireballPrism"));
        wire.setPlayer(player);
        player.setInstance(world, ORIGIN).get(5, TimeUnit.SECONDS);
        return player;
    }
}
