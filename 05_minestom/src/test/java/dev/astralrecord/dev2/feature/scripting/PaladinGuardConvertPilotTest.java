package dev.astralrecord.dev2.feature.scripting;

import static dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource.GUARD;
import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.graalvm.polyglot.Engine;
import org.junit.Assume;
import org.junit.Test;

public final class PaladinGuardConvertPilotTest {
    private static final String DECLARATION = """
            {"schemaVersion":1,"guardPerLevel":10,"gainPerShare":10,
            "decayDelayTicks":200,"decayIntervalTicks":20,"decayShare":0.1}
            """;
    private static final GraalScriptRuntime.Limits LIMITS = new GraalScriptRuntime.Limits(
            1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 1024, 1024);
    private static final Map<String, Double> STATS = Map.of("MAX_MANA", 100d, "MAX_ENERGY", 100d, "MAX_SHIELD", 20d);

    @Test public void rejectsChangedOrUnexpectedContract() {
        for (var invalid : List.of(
                DECLARATION.replace("\"schemaVersion\":1", "\"schemaVersion\":\"1\""),
                DECLARATION.replace("\"guardPerLevel\":10", "\"guardPerLevel\":10,\"guardPerLevel\":10"),
                DECLARATION.replace("\"decayIntervalTicks\":20,", ""),
                DECLARATION.replace("\"gainPerShare\":10", "\"gainPerShare\":1001"),
                DECLARATION.replace("\"decayDelayTicks\":200", "\"decayDelayTicks\":199.5"),
                DECLARATION.replace("\"decayShare\":0.1", "\"decayShare\":1e100"),
                DECLARATION.replace("\"decayShare\":0.1", "\"decayShare\":[]"),
                DECLARATION.replace("\"decayShare\":0.1", "\"decayShare\":0.1,\"player\":\"x\""),
                DECLARATION + "{}", DECLARATION + " ".repeat(1024))) {
            assertThrows(invalid, IOException.class, () -> GuardConvertProgram.parse(invalid));
        }
    }

    @Test public void appliesOnlyTheBoundApprovedProgramAndDoesNotUseFixedFallback() throws Exception {
        var first = GuardConvertProgram.parse(DECLARATION);
        var refreshed = GuardConvertProgram.parse(DECLARATION.replace("\"guardPerLevel\":10", "\"guardPerLevel\":12")
                .replace("\"gainPerShare\":10", "\"gainPerShare\":8"));
        var cast = new SkillCasting();
        cast.guardLevel(3, first);
        cast.recordGuardDamage(20, 0, 100, first);
        assertEquals(30, ((Number) castField(cast, "maxGuard")).doubleValue(), 0);
        assertEquals(10, guard(cast), 0);
        cast.recordGuardDamage(20, 0, 100, refreshed);
        assertEquals(10, guard(cast), 0);
        cast.guardLevel(3, refreshed);
        assertEquals(36, ((Number) castField(cast, "maxGuard")).doubleValue(), 0);
        assertEquals(10, guard(cast), 0);
        cast.recordGuardDamage(20, 0, 100, first);
        assertEquals(10, guard(cast), 0);
        cast.recordGuardDamage(20, 0, 100, refreshed);
        assertEquals(18, guard(cast), 0);
        cast.guardLevel(3, null);
        cast.recordGuardDamage(20, 0, 100, refreshed);
        assertEquals(0, guard(cast), 0);
        assertEquals(0, ((Number) castField(cast, "maxGuard")).doubleValue(), 0);
    }

    @Test public void rejectsWrongIdentityAndClosesGuestOnInvalidShape() throws Exception {
        var observed = new AtomicReference<GraalScriptRuntime>();
        try (var engine = engine()) {
            var loader = new PaladinGuardConvertPilot(engine, LIMITS, observed::set);
            var wrong = new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, "paladin_defense_conversion", "a".repeat(64), "{}");
            assertThrows(IOException.class, () -> loader.load(new ScriptBundle("b".repeat(64), List.of(wrong))));
            assertNull(observed.get());
            var invalid = bundle("({id:'paladin_guard_convert',compileGuardConvert(){return {schemaVersion:1};}})");
            var capability = ScriptCapabilityCompiler.Capability.inert(
                    PaladinGuardConvertPilot.KEY, GuardConvertProgram.class, loader);
            var compiler = new ScriptCapabilityCompiler(List.of(capability));
            assertThrows(IOException.class, () -> compiler.prepare(invalid, "c".repeat(64)));
            assertNull(observed.get());
            assertThrows(IOException.class, () -> compiler.prepare(invalid, invalid.fingerprint()));
            assertNotNull(observed.get());
            assertTrue(observed.get().termination().toCompletableFuture().isDone());
        }
    }

    @Test public void compilesAndMatchesCurrentJavaWithoutKeepingGuestOrOwnerState() throws Exception {
        var source = bundle("({id:'paladin_guard_convert',compileGuardConvert(){return " + DECLARATION + ";}})");
        exercise(prepareAndClose(source, source.fingerprint()));
    }

    /** 指定した実TSのビルド成果物を使う。通常のMaven実行ではNode.jsを必要としない。 */
    @Test public void compiledTypeScriptDeclarationMatchesCurrentJava() throws Exception {
        String dir = System.getProperty("astralrecord.test.guardConvertArtifact");
        Assume.assumeNotNull(dir);
        String fingerprint = System.getProperty("astralrecord.test.guardConvertFingerprint");
        assertNotNull(fingerprint);
        var source = ScriptBundle.read(Path.of(dir));
        exercise(prepareAndClose(source, fingerprint));
    }

    private static GuardConvertProgram prepareAndClose(ScriptBundle source, String fingerprint) throws Exception {
        var caller = Thread.currentThread();
        var runtime = new AtomicReference<GraalScriptRuntime>();
        var preparedOn = new AtomicReference<Thread>();
        try (var worker = Executors.newSingleThreadExecutor(); var engine = engine()) {
            var loader = new PaladinGuardConvertPilot(engine, LIMITS, allocated -> {
                preparedOn.set(Thread.currentThread());
                runtime.set(allocated);
            });
            var capability = ScriptCapabilityCompiler.Capability.inert(
                    PaladinGuardConvertPilot.KEY, GuardConvertProgram.class, loader);
            var compiler = new ScriptCapabilityCompiler(List.of(capability));
            var generation = worker.submit(() -> compiler.prepare(source, fingerprint)).get(25, TimeUnit.SECONDS);
            assertNotSame(caller, preparedOn.get());
            assertNotNull(runtime.get());
            assertTrue(runtime.get().termination().toCompletableFuture().isDone());
            assertEquals(fingerprint, generation.manifestFingerprint());
            return generation.required(capability);
        }
    }

    private static void exercise(GuardConvertProgram program) throws Exception {
        var owner = new Owner(program);
        owner.level(5);
        owner.advance(1);
        double unblocked = owner.live.shieldDamage(16);
        assertEquals(0, unblocked, 0);
        owner.hit(16, unblocked, 100);
        assertEquals(10, owner.current, 0);
        assertNull(program.gain(10, 50, 0, 0, 100, 1));
        for (int i = 0; i < 4; i++) owner.hit(40, 0, 100);
        assertEquals(50, owner.current, 0);
        owner.advance(179);
        owner.hit(50, 50, 100); // 満タンでも猶予を再開始する。
        owner.advance(199);
        assertEquals(50, owner.current, 0);
        owner.advance(1);
        assertEquals(45, owner.current, 0);
        owner.consume(12);
        owner.level(3); // 減衰中の上限変更は固定減衰額を維持する。
        owner.advance(19);
        assertEquals(30, owner.current, 0);
        owner.advance(1);
        assertEquals(25, owner.current, 0);
        owner.close(); // 現行 interrupt のキャスト終了だけではガードは消えない。
        assertEquals(25, owner.current, 0);
        owner.hit(25, 10, 100);
        assertEquals(30, owner.current, 0);
        owner.advance(200);
        assertEquals(27, owner.current, 0);

        var nextOwner = new Owner(program); // 選択キャラクター変更時は別の SkillCasting。
        nextOwner.level(5);
        nextOwner.advance(500);
        assertEquals(0, nextOwner.current, 0);
        owner.compare();

        owner.level(0); // 最後のバインドを解除し、再バインドで値を復元しない。
        owner.hit(25, 0, 100);
        owner.level(5);
        assertEquals(0, owner.current, 0);
        assertEquals(0, owner.decayAmount, 0);
    }

    private static final class Owner {
        private final GuardConvertProgram program;
        private final SkillCasting live = new SkillCasting();
        private final Player player = fixturePlayer();
        private double current, maximum, decayAmount;
        private long tick, lastGain, lastDecay;

        Owner(GuardConvertProgram program) { this.program = program; }

        void level(int level) throws Exception {
            var plan = program.maximum(level, current);
            live.guardLevel(level, program);
            maximum = plan.maximum();
            current = plan.current();
            if (plan.clearDecayAmount()) decayAmount = 0d;
            compare();
        }

        void advance(int ticks) throws Exception {
            for (int i = 0; i < ticks; i++) {
                live.tick(player, STATS, null);
                var plan = program.decay(current, ++tick, lastGain, lastDecay, decayAmount);
                if (plan != null) {
                    current = plan.current();
                    lastDecay = plan.lastDecayTick();
                    decayAmount = plan.decayAmount();
                }
                compare();
            }
        }

        void hit(double raw, double health, double maxHp) throws Exception {
            var plan = program.gain(current, maximum, raw, health, maxHp, tick);
            live.recordGuardDamage(raw, health, maxHp, program);
            if (plan != null) {
                current = plan.current();
                lastGain = plan.lastGainTick();
                lastDecay = plan.lastDecayTick();
                decayAmount = plan.decayAmount();
            }
            compare();
        }

        void consume(double amount) throws Exception {
            assertTrue(live.consume(Map.of(GUARD, amount)));
            current -= amount;
            compare();
        }

        void close() throws Exception {
            live.close(player);
            compare();
        }

        void compare() throws Exception {
            // 検証専用の読み取り。本体・ゲストにはガード状態の変更権限を追加しない。
            assertEquals("current at " + tick, current, guard(live), 0);
            assertEquals(maximum, ((Number) field("maxGuard")).doubleValue(), 0);
            assertEquals(decayAmount, ((Number) field("guardDecay")).doubleValue(), 0);
            assertEquals(lastGain, ((Number) field("guardGainedAt")).longValue());
            assertEquals(lastDecay, ((Number) field("guardDecayedAt")).longValue());
        }

        private Object field(String name) throws Exception {
            return castField(live, name);
        }
    }

    private static Object castField(SkillCasting cast, String name) throws Exception {
        var field = SkillCasting.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(cast);
    }

    private static double guard(SkillCasting cast) throws Exception {
        var available = SkillCasting.class.getDeclaredMethod("available", dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource.class);
        available.setAccessible(true);
        return (double) available.invoke(cast, GUARD);
    }

    private static Player fixturePlayer() {
        MinecraftServer.init();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(ConnectionState.PLAY);
        connection.setClientState(ConnectionState.PLAY);
        return new Player(connection, new GameProfile(UUID.randomUUID(), "GuardParity"));
    }

    private static Engine engine() {
        return Engine.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build();
    }

    private static ScriptBundle bundle(String source) {
        var digest = ScriptBundle.sha256(source.getBytes(StandardCharsets.UTF_8));
        return new ScriptBundle("b".repeat(64), List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, PaladinGuardConvertPilot.KEY.id(), digest, source)));
    }
}
