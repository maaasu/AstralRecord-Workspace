package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.scripting.PhantomArcherSpectralAttunementPilot;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.SpectralAttunementProgram;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import com.google.gson.JsonObject;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.particle.Particle;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public class CompiledSpectralAttunementParityTest {
    @Test public void generatedGuestMatchesLegacyPredicateAndPaperResonance() throws Exception {
        var program = bundledProgram();
        for (int bits = 0; bits < 16; bits++) {
            assertEquals(bits == 15, program.marks((bits & 1) != 0, (bits & 2) != 0,
                    (bits & 4) != 0, (bits & 8) != 0));
        }
        for (int stacks : List.of(0, 1, 2, 3, 4)) {
            var points = new ArrayList<Vec>();
            var particles = new ArrayList<Particle>();
            CompiledSpectralAttunementEffect.resonance(Vec.ZERO, stacks, (p, material) -> {
                points.add(p);
                particles.add(material);
            });
            assertEquals(44 * Math.min(stacks, 3), points.size());
            if (stacks == 0) continue;
            assertEquals(new Vec(.48, .15, 0), points.getFirst());
            assertEquals(net.kyori.adventure.text.format.TextColor.color(172, 95, 245),
                    ((Particle.Dust) particles.getFirst()).color());
            assertEquals(net.kyori.adventure.text.format.TextColor.color(74, 235, 224),
                    ((Particle.Dust) particles.get(32)).color());
        }
    }

    @Test public void sharedMarksStackCapAndRefreshWithoutFiringOnMissOrInvalidOwner() throws Exception {
        var plan = bundledProgram();
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var tick = new AtomicLong();
        var held = new AtomicBoolean(true);
        var bound = new AtomicBoolean(true);
        var active = new AtomicBoolean(true);
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var owner = new Player(connection, new GameProfile(UUID.randomUUID(), "Attunement")) {
            @Override public long getAliveTicks() { return tick.get(); }
        };
        connection.setPlayer(owner);
        var target = new LivingEntity(EntityType.ZOMBIE);
        var anchor = new Pos(7, 64, 7);
        var cues = new ArrayList<Vec>();
        var boundPassive = new dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved(
                new JsonObject(), Map.of(), Set.of(), 0, 0, Map.of());
        try {
            world.loadChunk(0, 0).join();
            owner.setInstance(world, anchor).join();
            target.setInstance(world, anchor.add(0, 0, 2)).join();
            var resources = new SkillEffects.Resources() {
                @Override public void showSpectralAttunementImpact(Player sender, Vec center) { cues.add(center); }
            };
            var cast = new SkillEffects.Cast(owner, world, anchor.asVec(), anchor.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), new JsonObject(), Map.of(), ignored -> {}, ignored -> {},
                    active::get, ignored -> Map.of(), new SkillTargeting(mob -> mob == target), Set.of(),
                    resources, 1, new MagicMigrationEffects(), "SHORTBOW", held::get,
                    id -> bound.get() && SpectralAttunementProgram.ID.equals(id) ? boundPassive : null);
            var state = RangedState.of(cast);
            var sameMaster = new AtomicBoolean(true);
            var published = new java.util.concurrent.atomic.AtomicReference<>(plan);
            var launched = RangedNormalBow.prepareCompiled(cast, null, false);
            launched.spectralAttunement(published.get(), sameMaster::get);
            launched.hit(target, false);
            var noApprovedPlan = RangedNormalBow.prepareCompiled(cast, null, false);
            noApprovedPlan.hit(target, true);
            assertEquals(0, state.marks(cast, target)); // No migration fallback.
            state.mark(cast, target); // Same mark pool as the dedicated Phantom Archer shots.
            published.set(bundledProgram()); // Script-only generation changes; source master does not.
            assertNotSame(plan, published.get());
            for (int i = 0; i < 4; i++) {
                tick.incrementAndGet();
                launched.hit(target, true);
                assertEquals(Math.min(i + 2, 3), state.marks(cast, target));
            }
            assertEquals(4, cues.size());
            assertEquals(anchor.add(0, .9, 2).asVec(), cues.getFirst());
            tick.set(123);
            assertEquals(3, state.marks(cast, target));
            held.set(false);
            launched.hit(target, true);
            held.set(true);
            bound.set(false);
            launched.hit(target, true);
            bound.set(true);
            active.set(false);
            launched.hit(target, true);
            active.set(true);
            sameMaster.set(false);
            launched.hit(target, true);
            tick.incrementAndGet();
            assertEquals(0, state.marks(cast, target));
            assertEquals(4, cues.size());
        } finally {
            target.remove();
            owner.remove();
            manager.unregisterInstance(world);
        }
    }

    private static SpectralAttunementProgram bundledProgram() throws Exception {
        var guest = System.getProperty("astralrecord.spectralAttunementGuest");
        var source = guest == null ? ScriptBundle.readBundled().entries().stream()
                .filter(entry -> entry.id().equals(SpectralAttunementProgram.ID)).findFirst().orElseThrow().source()
                : Files.readString(Path.of(guest));
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("spectral-attunement-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, SpectralAttunementProgram.ID, digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new PhantomArcherSpectralAttunementPilot(engine, limits, ignored -> {}).load(bundle);
        }
    }
}
