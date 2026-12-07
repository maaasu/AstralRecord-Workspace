package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import dev.astralrecord.dev2.feature.skill.SkillCasting;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.scripting.ManaVeilProgram;
import dev.astralrecord.dev2.feature.scripting.WizardManaVeilPilot;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.net.InetSocketAddress;
import java.math.BigDecimal;
import java.math.RoundingMode;
import net.minestom.server.particle.Particle;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public class CompiledManaVeilEffectTest {
    private static final String ID = "wizard_mana_veil";
    private static final String DECLARATION = """
        {version:1,operation:'replacePositiveCasterBuff',
         parameters:{duration:{key:'durationTicks',fallback:100},
         incoming:{key:'incomingMultiplier',fallback:0.8},outgoing:{key:'outgoingMultiplier',fallback:0.8},
         recovery:{key:'manaRegenBonus',fallback:40}},modifiers:'incomingPercentHalfUp8OutgoingFinalScalarManaRegenFlat',
         visual:{interval:5,points:30,rodEvery:3,baseHeight:0.32,height:1.5,baseRadius:0.75,bulge:0.24,anglePerFrame:0.35,
         sound:'block.amethyst_block.resonate',volume:0.65,pitch:1.5}}
        """;
    private static final Map<String, Double> BASE = Map.of(
            "MAX_MANA", 100d, "MAX_SHIELD", 30d, "FINAL_DAMAGE_MULTIPLIER", 100d, "MP_REGEN", 0d);

    @Test(timeout = 35_000) public void exactGuestMatchesLegacyBuffReplacementAndEveryVisualPacket() throws Exception {
        var path = System.getProperty("astralrecord.manaVeilGuest");
        var plan = compile(path == null ? bundle(ScriptBundle.readBundled().entries().stream()
                .filter(entry -> ID.equals(entry.id())).findFirst().orElseThrow().source())
                : bundle(Files.readString(Path.of(path))));
        for (String mode : List.of("natural", "blocked", "replacement", "removed", "otherWorld", "ownerChanged")) {
            var old = run(null, mode);
            var current = run(plan, mode);
            assertEquals(mode, old, current);
            assertEquals(31, current.frames().getFirst().size());
            assertEquals(20, current.applied().get("DAMAGE_REDUCTION_RATE"), 0);
            assertEquals(80, current.applied().get("FINAL_DAMAGE_MULTIPLIER"), 0);
            assertEquals(40, current.applied().get("MP_REGEN"), 0);
            assertEquals(17, current.shield(), 0);
            assertEquals(mode.equals("ownerChanged") ? current.applied() : BASE, current.expired());
            assertEquals(mode.equals("natural") ? 58 : mode.equals("replacement") ? 60 : 50, current.manaAt20(), 0);
        }
    }

    @Test(timeout = 35_000) public void declinesWrongModifierPolicyAndRetainsDecimalRounding() throws Exception {
        for (String text : List.of(DECLARATION.replace("replacePositiveCasterBuff", "replaceTargetBuff"),
                DECLARATION.replace("HalfUp8", "HalfUp2"), DECLARATION.replace("points:30", "points:1"),
                DECLARATION.replace("interval:5", "interval:1"), DECLARATION.replace("fallback:100", "fallback:2.5"))) {
            assertThrows(ExecutionException.class, () -> compile(bundle(guest(text))));
        }
        var typed = compile(bundle(guest(DECLARATION)));
        var rule = typed.resolve(JsonParser.parseString("""
                {"durationTicks":1.5,"incomingMultiplier":0.81234567895,"outgoingMultiplier":1.1,"manaRegenBonus":-1}
                """).getAsJsonObject());
        assertEquals(new ManaVeilProgram.Resolved(100, 18.76543211, 0, 40), rule);
    }

    private record Sound(String key, float pitch) {}
    private record Outcome(Map<String, Double> applied, Map<String, Double> expired,
                           double manaAt20, double shield, List<List<Object>> frames) {}

    private static Outcome run(ManaVeilProgram program, String mode) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var other = manager.createInstanceContainer();
        var origin = new Pos(8, 64, 8);
        var wire = new ArrayList<Object>();
        var players = new ArrayList<Player>();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        other.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        other.enableAutoChunkLoad(false);
        try {
            var owner = join(world, origin, 1, null, players);
            var observer = join(world, origin.add(2, 0, 0), 2, wire, players);
            var casting = new SkillCasting();
            casting.tick(owner, BASE, null);
            assertTrue(casting.consume(Map.of(dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource.MANA, 50d)));
            casting.shieldDamage(13);
            var active = new AtomicBoolean(true);
            wire.clear();
            assertTrue(cast(program, owner, active, 40, mode.equals("ownerChanged") ? 100 : 22));
            assertEquals(50, casting.currentMana(), 0);
            assertEquals(BASE, SkillBuffs.values(observer, BASE));
            var applied = SkillBuffs.values(owner, BASE);
            var frames = new ArrayList<List<Object>>();
            for (int i = 1; i <= 26; i++) {
                if (i == 6 && mode.equals("replacement")) assertTrue(cast(program, owner, active, 50, 17));
                if (i == 8 && mode.equals("removed")) assertTrue(SkillBuffs.remove(owner, ID));
                if (i == 8 && mode.equals("ownerChanged")) active.set(false);
                if (i == 8 && mode.equals("otherWorld")) owner.setInstance(other, origin).get(5, TimeUnit.SECONDS);
                if (i == 8 && mode.equals("blocked")) owner.setTag(SkillEffects.HEALING_BLOCKED, true);
                if (i == 12 && mode.equals("ownerChanged")) owner.setTag(SkillEffects.HEALING_BLOCKED, true);
                frames.add(List.copyOf(wire));
                wire.clear();
                world.scheduler().processTick();
                owner.scheduler().processTick();
                casting.tick(owner, SkillBuffs.values(owner, BASE), null);
            }
            return new Outcome(applied, SkillBuffs.values(owner, BASE), casting.currentMana(), casting.currentShield(), frames);
        } finally {
            players.forEach(Player::remove);
            manager.unregisterInstance(world);
            manager.unregisterInstance(other);
        }
    }

    private static boolean cast(ManaVeilProgram p, Player player, AtomicBoolean active, int mana, int ticks) {
        var params = JsonParser.parseString("{\"durationTicks\":" + ticks + ",\"manaRegenBonus\":" + mana + "}").getAsJsonObject();
        var feet = player.getPosition().asVec();
        var cast = new SkillEffects.Cast(player, player.getInstance(), feet, feet.add(0, player.getEyeHeight(), 0),
                new Vec(0, 0, 1), new Vec(1, 0, 0), params, BASE, ignored -> {}, ignored -> {}, active::get,
                ignored -> Map.of(), new SkillTargeting(ignored -> false), Set.of(), SkillEffects.Resources.NONE,
                1, new MagicMigrationEffects(), "", () -> true);
        return p == null ? legacyManaVeil(cast) : CompiledManaVeilEffect.execute(cast, p).accepted();
    }

    private static boolean legacyManaVeil(SkillEffects.Cast cast) {
        int duration = cast.positiveInt("durationTicks", 100);
        double incoming = Math.min(1, cast.positive("incomingMultiplier", 0.8));
        double outgoing = Math.min(1, cast.positive("outgoingMultiplier", 0.8));
        double regeneration = cast.positive("manaRegenBonus", 40);
        double reduction = BigDecimal.ONE.subtract(BigDecimal.valueOf(incoming)).movePointRight(2)
                .setScale(8, RoundingMode.HALF_UP).doubleValue();
        var modifiers = List.of(
                new SkillBuffs.Modifier("DAMAGE_REDUCTION_RATE", SkillBuffs.Operation.FLAT, reduction),
                new SkillBuffs.Modifier("FINAL_DAMAGE_MULTIPLIER", SkillBuffs.Operation.FINAL_SCALAR, outgoing - 1),
                new SkillBuffs.Modifier("MP_REGEN", SkillBuffs.Operation.FLAT, regeneration));
        if (!cast.buff(cast.player(), ID, duration, modifiers, false)) return false;
        draw(cast, 0);
        cast.sound(cast.feet(), "block.amethyst_block.resonate", 0.65f, 1.5f);
        if (duration > 5) cast.later(4, () -> cast.repeat((duration - 1) / 5, 5, frame -> {
            if (SkillBuffs.has(cast.player(), ID)) draw(cast, frame + 1);
        }));
        return true;
    }

    private static void draw(SkillEffects.Cast cast, int frame) {
        Vec center = cast.player().getPosition().asVec().add(0, 0.32, 0);
        for (int index = 0; index < 30; index++) {
            double progress = index / 29.0;
            double angle = Math.PI * 2 * progress + frame * 0.35;
            double radius = 0.75 + Math.sin(progress * Math.PI) * 0.24;
            SkillVisuals.point(cast.instance(), center.add(Math.cos(angle) * radius, progress * 1.5,
                    Math.sin(angle) * radius), index % 3 == 0 ? Particle.END_ROD : Particle.ENCHANT);
        }
    }

    private static Player join(InstanceContainer world, Pos position, long id, List<Object> wire, List<Player> players) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (wire == null) return;
                if (packet instanceof ParticlePacket particle) wire.add(particle);
                if (packet instanceof SoundEffectPacket sound) wire.add(new Sound(sound.soundEvent().key().asString(), sound.pitch()));
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(new UUID(0, id), "Veil" + id));
        connection.setPlayer(player);
        players.add(player);
        player.setInstance(world, position).get(5, TimeUnit.SECONDS);
        player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        player.setHealth(20);
        return player;
    }

    private static ManaVeilProgram compile(ScriptBundle bundle) throws Exception {
        try (var engine = Engine.create(); var stage = Executors.newSingleThreadExecutor()) {
            var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
            return stage.submit(() -> new WizardManaVeilPilot(engine, limits, ignored -> {}).load(bundle)).get(15, TimeUnit.SECONDS);
        }
    }

    private static String guest(String declaration) {
        return "({id:'wizard_mana_veil',compileManaVeil(){return " + declaration + ";}})";
    }

    private static ScriptBundle bundle(String source) {
        return new ScriptBundle("fixture", List.of(new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, "wizard_mana_veil",
                "a".repeat(64), source)));
    }
}
