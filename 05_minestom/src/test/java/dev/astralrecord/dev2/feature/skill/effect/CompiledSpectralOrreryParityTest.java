package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.scripting.SpectralOrreryProgram;
import dev.astralrecord.dev2.feature.scripting.WizardSpectralOrreryPilot;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.graalvm.polyglot.Engine;
import org.junit.Test;
import static org.junit.Assert.*;

public class CompiledSpectralOrreryParityTest {
    private static final Pos AT = new Pos(8,64,8);
    private static final SkillDamage.Element FIRE = SkillDamage.Element.FIRE;
    private static final SkillDamage.Element ICE = SkillDamage.Element.ICE;
    private static final SkillDamage.Element LIGHTNING = SkillDamage.Element.LIGHTNING;
    private static final List<SkillDamage.Element> ELEMENTS = List.of(FIRE, ICE, LIGHTNING);
    private static final Map<SkillDamage.Element,Double> FULL = Map.of(FIRE,1d,ICE,1d,LIGHTNING,1d);

    @Test public void guestMatchesAllLegacyElementTransitions() throws Exception {
        var program = program(.4);
        for (int before = 0; before < 7; before++) for (int incoming = 0; incoming < 8; incoming++) {
            var current = unpack(before);
            var added = EnumSet.noneOf(SkillDamage.Element.class);
            for (var element : unpack(incoming)) if (current.add(element)) added.add(element);
            boolean release = !added.isEmpty() && current.size() == 3;
            if (release) current.clear();
            var t = program.transition(before, incoming);
            assertEquals(current, unpack(t.retained()));
            assertEquals(added, unpack(t.added()));
            assertEquals(release, t.reserve());
        }
    }

    @Test public void paysOnlyOnNextTickAfterOriginatingCastAndNeverSelfRecurses() throws Exception {
        try (var s = new Scenario(program(.4))) {
            var hp = s.target.getHealth();
            s.mana.set(20);
            s.hit(Map.of(FIRE,1d,ICE,1d,LIGHTNING,0d));
            s.hit(Map.of(FIRE,1d));
            s.tick();
            assertEquals(0,s.attempts.get());
            s.hit(Map.of(LIGHTNING,1d));
            s.hit(FULL);
            assertEquals(hp, s.target.getHealth(), 0);
            s.mana.addAndGet(-10);
            s.tick();
            assertEquals(0,s.paid.get());
            assertEquals(1,s.attempts.get());
            assertEquals(10,s.mana.get());
            s.mana.set(100);
            s.hit(Map.of(FIRE,1d));
            s.tick();
            assertEquals(1,s.attempts.get());
            s.hit(Map.of(ICE,1d,LIGHTNING,1d));
            s.tick();
            assertEquals(1,s.paid.get());
            assertTrue(s.target.getHealth() < hp);
            s.tick();
            s.tick();
            assertEquals(1,s.paid.get()); // Even cooldown=0 cannot recur.
        }
    }

    @Test public void absentProgramOrLostTargetsOrPermissionDoNotSpend() throws Exception {
        try (var s = new Scenario(null)) {
            s.hit(FULL);
            s.tick();
            assertEquals(0,s.attempts.get());
        }
        try (var s = new Scenario(program(.4))) {
            s.hit(FULL);
            s.targetable.set(false);
            s.tick();
            s.targetable.set(true);
            s.hit(FULL);
            s.bound.set(false);
            s.tick();
            s.bound.set(true);
            s.hit(FULL);
            s.currentMaster.set(false);
            s.tick();
            assertEquals(0,s.attempts.get());
        }
    }

    @Test public void pendingACompletesButLateAInputsDoNotEvictBChainOrReserveA() throws Exception {
        var a = program(.4);
        var b = program(.65);
        double aOnlyHp;
        try (var s = new Scenario(a)) {
            s.hit(FULL);
            s.tick();
            aOnlyHp = s.target.getHealth();
            assertEquals(1,s.paid.get());
        }
        try (var s = new Scenario(a)) {
            s.hit(FULL);
            s.generation.set("B");
            var castB = s.cast(b,"B");
            s.tick();
            assertEquals(1,s.paid.get());
            assertEquals(aOnlyHp,s.target.getHealth(),0);
            s.hit(castB,Map.of(FIRE,1d));
            s.hit(FULL);
            s.tick();
            assertEquals(1,s.paid.get());
            s.hit(castB,Map.of(ICE,1d,LIGHTNING,1d));
            s.tick();
            assertEquals(2,s.paid.get());
            assertTrue(s.target.getHealth() < aOnlyHp);
        }
    }

    @Test public void sameApprovedManifestAcrossMasterUpdatesDoesNotReusePartialChain() throws Exception {
        var program = program(.4);
        try (var s = new Scenario(program)) {
            var before = new String("same-manifest");
            var after = new String("same-manifest");
            s.generation.set(before);
            s.hit(s.cast(program,before),Map.of(FIRE,1d,ICE,1d));
            s.generation.set(after);
            var newCast = s.cast(program,after);
            s.hit(newCast,Map.of(LIGHTNING,1d));
            s.tick();
            assertEquals(0,s.paid.get());
            s.hit(newCast,Map.of(FIRE,1d,ICE,1d));
            s.tick();
            assertEquals(1,s.paid.get());
        }
    }

    @Test public void confirmedUnbindDiscardsPartialAndPendingWithoutCorruptingAReplacement() throws Exception {
        try (var s = new Scenario(program(.4))) {
            s.hit(Map.of(FIRE,1d));
            assertTrue(SkillEffects.orreryInProgress(s.owner));
            SkillEffects.revokeOrreryChain(s.owner);
            s.hit(Map.of(ICE,1d,LIGHTNING,1d));
            s.tick();
            assertEquals(0,s.paid.get()); // Rebinding does not restore the old FIRE.
            s.hit(Map.of(FIRE,1d));
            SkillEffects.revokeOrreryChain(s.owner);
            s.tick();
            assertEquals(0,s.paid.get()); // Already reserved attack must not revive.
            s.hit(FULL);
            SkillEffects.revokeOrreryChain(s.owner);
            s.mana.set(60);
            s.hit(FULL); // New reservation before stale callback executes this same tick.
            s.tick();
            assertEquals(1,s.paid.get());
            assertEquals(48,s.mana.get());
        }
    }

    private static EnumSet<SkillDamage.Element> unpack(int n) {
        var result = EnumSet.noneOf(SkillDamage.Element.class);
        for (int i=0;i<ELEMENTS.size();i++) if ((n & 1 << i) != 0) result.add(ELEMENTS.get(i));
        return result;
    }

    private static SpectralOrreryProgram program(double ratio) throws Exception {
        var guest = System.getProperty("astralrecord.orreryGuest");
        var source = guest == null ? ScriptBundle.readBundled().entries().stream()
                .filter(entry -> SpectralOrreryProgram.ID.equals(entry.id())).findFirst().orElseThrow().source()
                : Files.readString(Path.of(guest));
        if (ratio != .4) {
            var changed = source.replace("fallback: 0.4","fallback: " + ratio);
            assertNotEquals(source,changed);
            source = changed;
        }
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("spectral-orrery-test",List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL,SpectralOrreryProgram.ID,digest,source)));
        var limits = new GraalScriptRuntime.Limits(1,Duration.ofSeconds(8),Duration.ofSeconds(2),100_000,4096,4096);
        try (var engine = Engine.create()) {
            return new WizardSpectralOrreryPilot(engine,limits,ignored -> {}).load(bundle);
        }
    }

    private static final class Scenario implements AutoCloseable {
        final AtomicInteger mana = new AtomicInteger(100), attempts = new AtomicInteger(), paid = new AtomicInteger();
        final AtomicBoolean targetable = new AtomicBoolean(true), bound = new AtomicBoolean(true), currentMaster = new AtomicBoolean(true);
        final AtomicLong clock = new AtomicLong();
        final AtomicReference<Object> generation = new AtomicReference<>("A");
        final net.minestom.server.instance.InstanceManager manager;
        final net.minestom.server.instance.InstanceContainer world;
        final Player owner;
        final CombatMob target;
        final SkillEffects.Cast cast;
        final MagicMigrationEffects magic = new MagicMigrationEffects();
        final SkillDefinition.Resolved passive = new SkillDefinition.Resolved(new JsonObject(),Map.of(),Set.of(),
                0,0,Map.of(SkillDefinition.Resource.MANA,12d));
        final SkillEffects.Resources resources = new SkillEffects.Resources() {
            @Override public boolean consume(Player player,Map<SkillDefinition.Resource,Double> costs) {
                attempts.incrementAndGet();
                int cost = costs.get(SkillDefinition.Resource.MANA).intValue();
                if (mana.get() < cost) return false;
                mana.addAndGet(-cost);
                paid.incrementAndGet();
                return true;
            }
        };

        Scenario(SpectralOrreryProgram program) {
            MinecraftServer.init();
            manager = MinecraftServer.getInstanceManager();
            world = manager.createInstanceContainer();
            world.loadChunk(0,0).join();
            var connection = new PlayerConnection() {
                @Override public void sendPacket(SendablePacket packet) {}
                @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
            };
            connection.setClientState(ConnectionState.PLAY);
            connection.setServerState(ConnectionState.PLAY);
            owner = new Player(connection,new GameProfile(UUID.randomUUID(),"Orrery")) {
                @Override public long getAliveTicks() { return clock.get(); }
            };
            connection.setPlayer(owner);
            owner.setInstance(world,AT).join();
            var definition = JsonParser.parseString("""
                    {"id":"target","category":"BOSS","entityType":"ZOMBIE","name":"Target","level":1,
                     "baseStats":[{"status":"MAX_HEALTH","value":100}]}
                    """).getAsJsonObject();
            var place = AT.add(0,0,2);
            target = CombatMob.challenge(definition,1,place,player -> player == owner,
                    ignored -> CombatDefense.NONE,null,1,1,0,0);
            target.setInstance(world,place).join();
            cast = cast(program,"A");
        }
        SkillEffects.Cast cast(SpectralOrreryProgram program,Object token) {
            return new SkillEffects.Cast(owner,world,AT.asVec(),AT.asVec().add(0,1.6,0),
                    new Vec(0,0,1),new Vec(1,0,0),new JsonObject(),
                    Map.of("MAGIC_ATTACK",20d,"ACCURACY",100d,"CRITICAL_RATE",0d,"SUPER_CRITICAL_RATE",0d),
                    ignored -> {},ignored -> {},() -> true,ignored -> null,
                    new SkillTargeting(entity -> entity == target && targetable.get()),Set.of(),resources,1,magic,
                    "WAND",() -> true,id -> bound.get() && id.equals(SpectralOrreryProgram.ID) ? passive : null,
                    null,new SkillEffects.ConditionEvents(null,() -> null,program,token,currentMaster::get,
                            () -> currentMaster.get() && token == generation.get()));
        }
        void hit(Map<SkillDamage.Element,Double> attributes) { hit(cast,attributes); }
        void hit(SkillEffects.Cast source,Map<SkillDamage.Element,Double> attributes) {
            magic.onMagicHit(source,target,attributes,source::consume);
        }
        void tick() { clock.incrementAndGet(); world.scheduler().processTick(); }
        @Override public void close() { target.remove(); owner.remove(); manager.unregisterInstance(world); }
    }
}
