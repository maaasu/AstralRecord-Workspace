package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.core.HunterSpellStepBinding.Dodge;
import dev.astralrecord.dev2.core.HunterSpellStepBinding.Owner;
import dev.astralrecord.dev2.feature.scripting.HunterSpellStepPilot;
import dev.astralrecord.dev2.feature.scripting.HunterSpellStepProgram;
import dev.astralrecord.dev2.feature.scripting.HunterSpellStepPublication;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.infrastructure.api.StorageTransportFixture;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.sound.SoundEvent;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public class HunterSpellStepBindingStagingTest {
    private static final Pos ORIGIN = new Pos(8, 64, 8);
    private static final String DECLARATION = """
            ({id:"hunter_spell_step", compileHunterSpellStep() { return {
                schemaVersion:1, arm:"acceptedRangedCast", windowParam:"windowTicks", deadline:"exclusive",
                consume:"afterSuccessfulGroundSpend"
            }; }})
            """;

    @Test(timeout = 30_000) public void pinnedAdmissionCannotRearmOrCrossAnOwnerOrPublicationBoundary() throws Exception {
        var program = load();
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = room();
        var other = room();
        var player = joined(world);
        var replacement = joined(world);
        var accepting = Thread.currentThread();
        var binding = new HunterSpellStepBinding(() -> Thread.currentThread() == accepting, 20);
        var sourceAlive = new AtomicBoolean(true);
        var runtime = new Object();
        var actor = new Owner(player, world, runtime, 10, 1);
        var master = StorageTransportFixture.masterData().refresh();
        var anotherMaster = StorageTransportFixture.masterData().refresh();
        var old = new HunterSpellStepPublication(master, "one", program);
        var newGeneration = new HunterSpellStepPublication(master, "two", program);
        var sameTextNewIdentity = new HunterSpellStepPublication(master, "two", program);
        var newMaster = new HunterSpellStepPublication(anotherMaster, "two", program);
        var params = new JsonObject();
        params.addProperty("windowTicks", 7);
        var paid = new ArrayList<Double>();
        try {
            assertTrue(old.matches(master, "one"));
            assertFalse(newMaster.matches(master, "two"));
            var late = binding.admit(actor, old, sourceAlive::get);
            // Cast valid under own old publication, but it completes after publication changed.
            binding.accept(late, actor, newGeneration, params, true, true, 10);
            assertEquals(Dodge.STANDARD, dodge(binding, actor, newGeneration, true, 10, true, paid));

            var fresh = binding.admit(actor, newGeneration, sourceAlive::get);
            binding.accept(fresh, actor, newGeneration, params, true, true, 11);
            binding.accept(late, actor, newGeneration, params, true, true, 12);
            assertEquals(Dodge.FREE, dodge(binding, actor, newGeneration, true, 12, true, paid));
            assertEquals(Dodge.STANDARD, dodge(binding, actor, newGeneration, true, 12, true, paid));
            binding.accept(fresh, actor, newGeneration, params, true, true, 13);
            assertEquals(Dodge.STANDARD, dodge(binding, actor, sameTextNewIdentity, true, 13, true, paid));
            assertEquals(Dodge.STANDARD, dodge(binding, actor, newGeneration, true, 13, true, paid));
            binding.accept(fresh, actor, newMaster, params, true, true, 14);
            assertEquals(Dodge.STANDARD, dodge(binding, actor, newMaster, true, 14, true, paid));

            for (Owner different : List.of(new Owner(player, world, runtime, 11, 1),
                    new Owner(player, world, runtime, 10, 2),
                    new Owner(player, world, new Object(), 10, 1),
                    new Owner(replacement, world, runtime, 10, 1))) {
                binding.accept(fresh, different, newGeneration, params, true, true, 20);
                assertEquals(Dodge.STANDARD, dodge(binding, different, newGeneration, true, 20, true, paid));
            }
            binding.accept(fresh, actor, newGeneration, params, true, true, 21);
            player.setInstance(other, ORIGIN).get(5, TimeUnit.SECONDS);
            var moved = new Owner(player, other, runtime, 10, 1);
            binding.accept(fresh, moved, newGeneration, params, true, true, 22);
            assertEquals(Dodge.STANDARD, dodge(binding, moved, newGeneration, true, 22, true, paid));
            assertEquals(Dodge.STANDARD, dodge(binding, moved, null, true, 22, true, paid));

            var wrongThread = new AtomicReference<Throwable>();
            var thread = Thread.ofPlatform().start(() -> {
                try { binding.clear(); } catch (Throwable error) { wrongThread.set(error); }
            });
            thread.join(3000);
            assertFalse(thread.isAlive());
            assertTrue(wrongThread.get() instanceof IllegalStateException);
            assertEquals(1L, paid.stream().filter(cost -> cost == 0d).count());
        } finally {
            player.remove();
            replacement.remove();
            manager.unregisterInstance(world);
            manager.unregisterInstance(other);
        }
    }

    @Test(timeout = 30_000) public void successfulLocalSpendIsTheOnlyConsumerAndKeepsExistingRebindAndExpirySemantics() throws Exception {
        var program = load();
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = room();
        var player = joined(world);
        var actor = new Owner(player, world, new Object(), 1, 0);
        var binding = new HunterSpellStepBinding(() -> true, 20);
        var publication = new HunterSpellStepPublication(StorageTransportFixture.masterData().refresh(), "fixture", program);
        var source = new AtomicBoolean(true);
        var admitted = binding.admit(actor, publication, source::get);
        var params = new JsonObject();
        params.addProperty("windowTicks", 7);
        var paid = new ArrayList<Double>();
        try {
            binding.accept(admitted, actor, publication, params, true, false, 100);
            assertEquals(Dodge.STANDARD, dodge(binding, actor, publication, true, 100, true, paid));
            binding.accept(admitted, actor, publication, params, false, true, 100);
            assertEquals(Dodge.STANDARD, dodge(binding, actor, publication, true, 100, true, paid));
            binding.accept(admitted, actor, publication, params, true, true, 100);
            assertEquals(Dodge.DENIED, dodge(binding, actor, publication, true, 105, false, paid));
            assertEquals(Dodge.STANDARD, dodge(binding, actor, publication, false, 105, true, paid));
            source.set(false);
            assertEquals(Dodge.STANDARD, dodge(binding, actor, publication, true, 105, true, paid));
            source.set(true);
            assertEquals(Dodge.FREE, dodge(binding, actor, publication, true, 106, true, paid));
            assertEquals(Dodge.STANDARD, dodge(binding, actor, publication, true, 106, true, paid));

            binding.accept(admitted, actor, publication, params, true, true, 109);
            assertEquals(Dodge.STANDARD, dodge(binding, actor, publication, true, 116, true, paid));
            binding.accept(admitted, actor, publication, params, true, true, 116);
            binding.clear();
            assertEquals(Dodge.STANDARD, dodge(binding, actor, publication, true, 116, true, paid));
            assertEquals(List.of(15d, 15d, 0d, 15d, 15d, 0d, 15d, 15d, 15d), paid);
        } finally {
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    @Test(timeout = 30_000) public void productionGroundSpendChargesOnceAndPlaysTheExistingCueOnlyForAFreeDodge() throws Exception {
        var program = load();
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = room();
        var sounds = new ArrayList<SoundEffectPacket>();
        var player = joined(world, sounds);
        var casting = new SkillCasting();
        var movement = new SkillFootwork();
        var owner = new Owner(player, world, new Object(), 1, 0);
        var binding = new HunterSpellStepBinding(() -> Thread.holdsLock(casting), 20);
        var publication = new HunterSpellStepPublication(StorageTransportFixture.masterData().refresh(), "seed", program);
        var params = new JsonObject();
        params.addProperty("windowTicks", 7);
        var completed = new AtomicInteger();
        try {
            casting.tick(player, Map.of("MAX_ENERGY", 40d), null);
            synchronized (casting) {
                var captured = binding.admit(owner, publication, () -> true);
                binding.accept(captured, owner, publication, params, true, true, 100);
                assertTrue(movement.spend(100, casting, 0)); // neither resources nor passive grant consumed by denial
                attempt(player, owner, publication, binding, casting, movement, completed, 101);
                assertEquals(0, completed.get());
                assertEquals(40, casting.vitals().energy(), 0);
                movement.refillCharges(0);
                attempt(player, owner, publication, binding, casting, movement, completed, 102);
                assertEquals(1, completed.get());
                assertEquals(0, movement.chargeView(102).current());
                assertEquals(40, casting.vitals().energy(), 0);
                movement.refillCharges(0);
                attempt(player, owner, publication, binding, casting, movement, completed, 103);
                assertEquals(2, completed.get());
                assertEquals(25, casting.vitals().energy(), 0);
                assertEquals(1L, sounds.stream()
                        .filter(sound -> sound.soundEvent().key().equals(SoundEvent.BLOCK_BEACON_POWER_SELECT.key())).count());
            }
        } finally {
            player.remove();
            manager.unregisterInstance(world);
        }
    }

    private static void attempt(Player player, Owner owner, HunterSpellStepPublication publication,
                                HunterSpellStepBinding binding, SkillCasting casting, SkillFootwork movement,
                                AtomicInteger completed, long now) {
        GroundDodge.execute(player, ORIGIN.asVec(),
                () -> binding.groundDodge(owner, publication, true, now, 15d,
                        energy -> movement.spend(now, casting, energy)), completed::incrementAndGet);
    }

    private static Dodge dodge(HunterSpellStepBinding binding, Owner actor, HunterSpellStepPublication publication,
                               boolean bound, long now, boolean funds, List<Double> paid) {
        return binding.groundDodge(actor, publication, bound, now, 15d, cost -> {
            paid.add(cost);
            return funds;
        });
    }

    private static InstanceContainer room() throws Exception {
        var instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        instance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        instance.enableAutoChunkLoad(false);
        return instance;
    }

    private static Player joined(InstanceContainer world) throws Exception {
        return joined(world, new ArrayList<>());
    }

    private static Player joined(InstanceContainer world, List<SoundEffectPacket> sounds) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof SoundEffectPacket sound) sounds.add(sound);
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(UUID.randomUUID(), "SpellStepStaging"));
        connection.setPlayer(player);
        player.setRespawnPoint(ORIGIN);
        player.setInstance(world, ORIGIN).get(5, TimeUnit.SECONDS);
        return player;
    }

    private static HunterSpellStepProgram load() throws Exception {
        var artifact = System.getenv("ASTRALRECORD_HUNTER_SPELL_STEP_JS");
        var js = artifact == null ? DECLARATION : Files.readString(Path.of(artifact));
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(js.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("fixture", List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, "hunter_spell_step", digest, js)));
        var worker = new AtomicReference<GraalScriptRuntime>();
        try (var engine = Engine.newBuilder().option("engine.WarnInterpreterOnly", "false").build()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            var program = new HunterSpellStepPilot(engine, limits, worker::set).load(bundle);
            assertTrue(worker.get().termination().toCompletableFuture().isDone());
            return program;
        }
    }
}
