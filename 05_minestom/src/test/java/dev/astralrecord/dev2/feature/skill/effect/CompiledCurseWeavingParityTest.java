package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.CurseWeavingProgram;
import dev.astralrecord.dev2.feature.scripting.PhantomArcherCurseWeavingPilot;
import dev.astralrecord.dev2.feature.scripting.PhantomMarkArrowProgram;
import dev.astralrecord.dev2.feature.scripting.PhantomMarkArrowProgramTest;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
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

public class CompiledCurseWeavingParityTest {
    private static final Pos AT = new Pos(8,64,8,0,0);
    private record Result(double lostHealth,int marksAfter) {}

    @Test public void actualSoulPierceUsesTargetMarksAndRestButEclipseNeverReceivesCurse() throws Exception {
        var program = program(false);
        var base = fire(program,null,.25,0,false,true,true,true);
        var noMarks = fire(program,program,.25,0,false,true,true,true);
        assertEquals(base,noMarks);
        double one = fire(program,program,.25,1,false,true,true,true).lostHealth();
        double unbound = fire(program,program,.25,1,false,false,true,true).lostHealth();
        assertTrue(one > unbound);
        var three = fire(program,program,.25,3,false,true,true,true);
        assertTrue(three.lostHealth() > one);
        assertEquals(0,three.marksAfter());
        assertTrue(fire(program,program,.43,3,false,true,true,true).lostHealth() > three.lostHealth());
        var eclipse = fire(program,program,.43,3,true,true,true,true);
        assertEquals(eclipse,fire(program,null,.25,3,true,true,true,true));
        assertEquals(0,eclipse.marksAfter());
    }

    @Test public void approvedFlightUsesCapturedGenerationButNotRemovedMasterBindingOrWeapon() throws Exception {
        var a = program(false);
        var b = program(true);
        var unbound = fire(a,a,.25,2,false,false,true,true);
        var aStillCurrent = fire(a,a,.25,2,false,true,true,true);
        assertTrue(aStillCurrent.lostHealth() > unbound.lostHealth());
        assertEquals(aStillCurrent,fire(a,b,.25,2,false,true,true,true));
        assertEquals(unbound,fire(b,b,.25,2,false,true,true,true));
        assertEquals(unbound,fire(a,b,.25,2,false,true,false,true));
        assertEquals(unbound,fire(null,a,.25,2,false,true,true,true));
        var unequipped = fire(a,a,.25,2,false,true,true,false);
        assertEquals(0,unequipped.lostHealth(),0);
        assertEquals(2,unequipped.marksAfter());
    }

    private static Result fire(CurseWeavingProgram captured, CurseWeavingProgram newPublication,
                               double markBonus, int marks, boolean eclipse,
                               boolean boundAtImpact, boolean masterCurrentAtImpact, boolean heldAtImpact) throws java.io.IOException {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0,0).join();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1",0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var owner = new Player(connection,new GameProfile(UUID.randomUUID(),"Curse"));
        connection.setPlayer(owner);
        owner.setInstance(world,AT).join();
        var master = JsonParser.parseString("""
                {"id":"target","category":"BOSS","entityType":"ZOMBIE","name":"Target","level":1,
                 "baseStats":[{"status":"MAX_HEALTH","value":100}]}
                """).getAsJsonObject();
        var target = CombatMob.challenge(master,1,AT.add(0,0,4),player -> player == owner,
                ignored -> CombatDefense.NONE,null,1,1,0,0);
        target.setInstance(world,AT.add(0,0,4)).join();
        var bound = new AtomicBoolean(true);
        var masterCurrent = new AtomicBoolean(true);
        var held = new AtomicBoolean(true);
        var latest = new AtomicReference<>(captured);
        var pinned = latest.get();
        var curseParams = new JsonObject();
        curseParams.addProperty("markBonusRatio",markBonus);
        var skill = PhantomMarkArrowProgramTest.fixtureParams(PhantomMarkArrowProgram.SOUL);
        skill.addProperty("chargeTicks",2);
        var conditionEvents = new SkillEffects.ConditionEvents(null,() -> null,null,new SkillEffects.CurseWeavingEvents(
                () -> bound.get() && masterCurrent.get() && pinned != null ? pinned.resolve(curseParams) : null));
        var cast = new SkillEffects.Cast(owner,world,AT.asVec(),AT.asVec().add(0,1.2,0),
                new Vec(0,0,1),new Vec(1,0,0),skill,Map.of("ATTACK",8d,"ACCURACY",100d,"CRITICAL_RATE",0d,"SUPER_CRITICAL_RATE",0d),
                ignored -> {},ignored -> {},() -> true,ignored -> null,new SkillTargeting(entity -> entity == target),
                Set.of(),SkillEffects.Resources.NONE,1,new MagicMigrationEffects(),"SHORTBOW",held::get,id -> null,
                null,conditionEvents);
        var markState = RangedState.of(cast);
        for (int i = 0; i < marks; i++) markState.mark(cast,target);
        double before = target.getHealth();
        try {
            if (eclipse) assertTrue(PhantomArcherMigrationEffects.eclipseShot(cast));
            else assertTrue(CompiledPhantomMarkArrowEffect.start(cast,
                    PhantomMarkArrowProgramTest.fixture(PhantomMarkArrowProgram.SOUL).resolve(skill)));
            latest.set(newPublication);
            bound.set(boundAtImpact);
            masterCurrent.set(masterCurrentAtImpact);
            held.set(heldAtImpact);
            for (int i = 0; i < 16; i++) world.scheduler().processTick();
            return new Result(before-target.getHealth(),markState.marks(cast,target));
        } finally {
            target.remove(); owner.remove(); manager.unregisterInstance(world);
        }
    }

    private static CurseWeavingProgram program(boolean disable) throws Exception {
        var property = System.getProperty("astralrecord.curseWeavingGuest");
        var source = property == null ? ScriptBundle.readBundled().entries().stream()
                .filter(entry -> CurseWeavingProgram.ID.equals(entry.id())).findFirst().orElseThrow().source()
                : Files.readString(Path.of(property));
        if (disable) {
            var changed = source.replace("index > maxSharedMarks + 1","index > 99");
            assertNotEquals(source,changed);
            source = changed;
        }
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("curse-weaving-host-test",List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL,CurseWeavingProgram.ID,digest,source)));
        var limits = new GraalScriptRuntime.Limits(1,Duration.ofSeconds(8),Duration.ofSeconds(2),100_000,4096,4096);
        try (var engine = Engine.create()) {
            return new PhantomArcherCurseWeavingPilot(engine,limits,ignored -> {}).load(bundle);
        }
    }
}
