package dev.astralrecord.dev2.feature.skill.effect;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.HealArrowProgram;
import dev.astralrecord.dev2.feature.scripting.HealArrowPilot;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

public class CompiledHealArrowParityTest {
    private static final String NORMAL = """
            {"version":1,"operation":"piercingHealingArrow",
             "healing":{"mode":"flat","parameter":"healAmount","receivedBuffTicks":0},
             "flight":{"gravity":0.14,"ticks":80,"range":48},"area":{"ringInterval":5,"ringPoints":20},
             "launch":{"volume":1,"pitch":0.78},"landing":{"volume":0.8,"pitch":1.35}}
            """;
    private static final String ALPHA = NORMAL.replace("\"mode\":\"flat\"", "\"mode\":\"percentMaxHealth\"")
            .replace("\"healAmount\"", "\"healPercent\"").replace("\"receivedBuffTicks\":0", "\"receivedBuffTicks\":60");

    @Test public void modeMustMatchSkillAndMasterOverridesCompatibilityDefaults() throws Exception {
        assertThrows(IOException.class, () -> HealArrowProgram.parse(HealArrowProgram.NORMAL_ID, ALPHA));
        assertThrows(IOException.class, () -> HealArrowProgram.parse(HealArrowProgram.ALPHA_ID, NORMAL));
        assertThrows(IOException.class, () -> HealArrowProgram.parse(HealArrowProgram.NORMAL_ID,
                NORMAL.replace("\"ringInterval\":5", "\"ringInterval\":0")));
        var normal = HealArrowProgram.parse(HealArrowProgram.NORMAL_ID, NORMAL);
        var alpha = HealArrowProgram.parse(HealArrowProgram.ALPHA_ID, ALPHA);
        var params = JsonParser.parseString("""
                {"healAmount":7,"healPercent":10,"radius":3.25,"areaDurationTicks":12,"damageRatio":0.15,
                 "projectileSpeed":2,"projectileHitRadius":0.3}
                """).getAsJsonObject();
        assertEquals(new HealArrowProgram.Flight(2, .3, .15, .14, 80, 48), normal.resolve(params).flight());
        assertEquals(new HealArrowProgram.Area(3.25, 12, HealArrowProgram.Healing.FLAT, 7, 5, 20), normal.resolve(params).area());
        assertEquals(new HealArrowProgram.Area(3.25, 12, HealArrowProgram.Healing.PERCENT_MAX_HEALTH, 10, 5, 20), alpha.resolve(params).area());
        assertEquals(45, normal.resolve(new JsonObject()).area().amount(), .001);
        assertEquals(3.5, alpha.resolve(new JsonObject()).area().amount(), .001);
        assertEquals(0, normal.resolve(params).receivedBuffTicks());
        assertEquals(60, alpha.resolve(params).receivedBuffTicks());
    }

    @Test(timeout = 30_000) public void comparesBothModesWallPlacementAndSingleHealingPerField() throws Exception {
        for (boolean alpha : List.of(false, true)) {
            var program = loadProgram(alpha);
            for (String scenario : List.of("target", "wall", "blocked", "cancelled")) {
                var observed = run(program, alpha, scenario);
                assertEquals(scenario, run(null, alpha, scenario), observed);
                assertEquals(alpha ? 60 : 0, observed.receivedTicks());
                assertEquals(alpha ? 1 : 0, observed.receivedBonus(), .001);
                assertEquals(new Sound("minecraft:entity.arrow.shoot", 1f, .78f), observed.sounds().getFirst());
                boolean healed = scenario.equals("target") || scenario.equals("wall");
                if (!scenario.equals("cancelled"))
                    assertEquals(new Sound("minecraft:block.beacon.power_select", .8f, 1.35f), observed.sounds().get(1));
                else assertEquals(1, observed.sounds().size());
                assertEquals(healed ? List.of(alpha ? 2f : 7f) : List.of(), observed.applied());
                assertEquals(healed ? alpha ? 7f : 12f : 5f, observed.recipientHealth(), .01f);
                assertEquals(scenario.equals("target") || scenario.equals("blocked") ? 90f : 100f, observed.mobHealth(), .01f);
            }
        }
    }

    @Test public void onlyMatchedViewerLosesTheStandardLandingHeart() throws Exception {
        for (boolean alpha : List.of(false, true)) {
            var program = loadProgram(alpha);
            var standard = run(program, alpha, "target", false);
            var replaced = run(program, alpha, "target", true);
            assertEquals(0, standard.packCalls());
            long oldLandings = standard.sounds().stream()
                    .filter(sound -> sound.id().equals("minecraft:block.beacon.power_select")).count();
            assertTrue(oldLandings > 0);
            assertEquals(oldLandings, replaced.packCalls());
            assertEquals(standard.sourceHearts() - oldLandings, replaced.sourceHearts());
            assertEquals(standard.allyHearts(), replaced.allyHearts());
            assertEquals(standard.applied(), replaced.applied());
            assertEquals(standard.sounds(), replaced.sounds());
            assertEquals(standard.receivedTicks(), replaced.receivedTicks());
        }
    }

    private static long hearts(List<Object> packets) {
        return packets.stream().filter(value -> value instanceof ParticlePacket part
                && part.particle().equals(Particle.HEART)).count();
    }

    private record Sound(String id, float volume, float pitch) {}
    private record Observation(float recipientHealth, float mobHealth, long receivedTicks,
                               double receivedBonus, List<Float> applied, List<Sound> sounds,
                               long sourceHearts, long allyHearts, int packCalls) {}

    private static Observation run(HealArrowProgram program, boolean alpha, String scenario) throws Exception {
        return run(program, alpha, scenario, false);
    }

    private static Observation run(HealArrowProgram program, boolean alpha, String scenario,
                                   boolean renderDedicated) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        var origin = new Pos(8.5, 64, 8.5);
        var mobPos = origin.add(0, 0, 3.5);
        var allyPos = origin.add(1.5, 0, 2.6);
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var packets = new ArrayList<Object>();
        var source = player(origin, packets);
        var allyPackets = new ArrayList<Object>();
        var ally = player(allyPos, allyPackets);
        var target = mob(source, mobPos);
        var active = new AtomicBoolean(true);
        var applied = new ArrayList<Float>();
        var packCalls = new java.util.concurrent.atomic.AtomicInteger();
        try {
            source.setInstance(world, origin).get(5, TimeUnit.SECONDS);
            ally.setInstance(world, allyPos).get(5, TimeUnit.SECONDS);
            target.setInstance(world, mobPos).get(5, TimeUnit.SECONDS);
            ally.setHealth(5f);
            if (scenario.equals("blocked")) ally.setTag(SkillEffects.HEALING_BLOCKED, true);
            if (scenario.equals("wall")) world.setBlock(8, 65, 10, Block.STONE);
            var params = JsonParser.parseString("""
                    {"healAmount":7,"healPercent":10,"radius":3,"areaDurationTicks":12,"damageRatio":0.1}
                    """).getAsJsonObject();
            var resources = new SkillEffects.Resources() {
                @Override public Set<Player> showHealArrowImpact(Player caster, Vec center, String implementationId) {
                    assertSame(source, caster);
                    assertEquals(alpha ? HealArrowProgram.ALPHA_ID : HealArrowProgram.NORMAL_ID, implementationId);
                    if (!renderDedicated) return Set.of();
                    packCalls.incrementAndGet();
                    return Set.of(source);
                }

                @Override public void healed(Player caster, Player target, float amount) {
                    assertSame(source, caster);
                    if (target == ally) applied.add(amount);
                }
            };
            var cast = new SkillEffects.Cast(source, world, origin.asVec(), origin.asVec().add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), params,
                    Map.of("ATTACK", 100d, "DEXTERITY", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d),
                    ignored -> {}, ignored -> {}, active::get, viewer -> viewer == ally ? Map.of() : null,
                    new SkillTargeting(victim -> victim == target), Set.of(), resources,
                    1, new MagicMigrationEffects(), "BOW", () -> true);
            packets.clear();
            allyPackets.clear();
            if (program == null) legacy(cast, alpha);
            else assertTrue(CompiledHealArrowEffect.execute(cast, program).accepted());
            var state = RangedState.current(source);
            long ticks = state == null || state.healReceived == null ? 0 : state.healReceived.expires() - source.getAliveTicks();
            var modified = RangedState.modified(source, Map.of());
            if (scenario.equals("cancelled")) active.set(false);
            for (int frame = 0; frame < 20; frame++) {
                world.scheduler().processTick();
                if (frame == 8 && scenario.equals("blocked")) ally.removeTag(SkillEffects.HEALING_BLOCKED);
            }
            return new Observation(ally.getHealth(), target.currentHealth(), ticks,
                    modified.getOrDefault("HEALING_INCREASE", 0d), List.copyOf(applied),
                    packets.stream().filter(Sound.class::isInstance).map(Sound.class::cast).toList(),
                    hearts(packets), hearts(allyPackets), packCalls.get());
        } finally {
            target.remove();
            ally.remove();
            source.remove();
            manager.unregisterInstance(world);
        }
    }

    private static void legacy(SkillEffects.Cast cast, boolean alpha) {
        if (alpha) RangedState.of(cast).healReceived = RangedState.until(cast, 60, true);
        var shot = new RangedProjectiles.Ballistic(cast.forward().mul(cast.positive("projectileSpeed", 1.25)), 0.14, 80, 48,
                cast.positive("projectileHitRadius", .45), Integer.MAX_VALUE, Particle.HAPPY_VILLAGER, Particle.HEART);
        RangedProjectiles.ballistic(cast, cast.eye(), shot, Double.POSITIVE_INFINITY, (target, impact) -> {
            cast.hit(target, SkillDamage.Attack.RANGED, SkillDamage.Element.NONE, cast.positive("damageRatio", .36));
            legacyArea(cast, impact, alpha);
        }, (impact, visible) -> legacyArea(cast, visible, alpha));
        cast.sound(cast.eye(), "entity.arrow.shoot", 1f, .78f);
    }

    private static void legacyArea(SkillEffects.Cast cast, Vec center, boolean alpha) {
        double radius = cast.positive("radius", 2);
        var healed = new java.util.HashSet<UUID>();
        cast.sound(center, "block.beacon.power_select", .8f, 1.35f);
        SkillVisuals.point(cast.instance(), center, Particle.HEART);
        cast.repeat(cast.positiveInt("areaDurationTicks", 60), tick -> {
            if (tick % 5 == 0) SkillVisuals.ring(cast.instance(), center, radius, 20, Particle.HAPPY_VILLAGER);
            for (var player : cast.instance().getPlayers()) {
                Vec delta = player.getPosition().asVec().sub(center);
                if (!player.isOnline() || player.isDead() || Math.abs(delta.y()) > radius
                        || delta.withY(0).lengthSquared() > radius * radius) continue;
                var stats = player == cast.player() ? cast.stats() : cast.supportTargetStats().apply(player);
                if (stats == null || !healed.add(player.getUuid())) continue;
                double amount = alpha ? player.getAttributeValue(net.minestom.server.entity.attribute.Attribute.MAX_HEALTH)
                        * cast.positive("healPercent", 3.5) / 100d : cast.positive("healAmount", 45);
                if (MagicSkillEffects.heal(cast, player, amount, RangedState.modified(player, stats)))
                    SkillVisuals.point(cast.instance(), player.getPosition().asVec().add(0, 1, 0), Particle.HEART);
            }
        });
    }

    private static CombatMob mob(Player source, Pos position) {
        var spec = JsonParser.parseString("""
                {"id":"target","category":"BOSS","entityType":"ZOMBIE","name":"Target","level":1,
                 "baseStats":[{"status":"MAX_HEALTH","value":100}]}
                """).getAsJsonObject();
        return CombatMob.challenge(spec, 1, position, p -> p == source, ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
    }

    private static Player player(Pos origin, List<Object> packets) {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (packet instanceof ParticlePacket particle) packets.add(particle);
                if (packet instanceof SoundEffectPacket sound)
                    packets.add(new Sound(sound.soundEvent().key().asString(), sound.volume(), sound.pitch()));
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var source = new Player(connection, new GameProfile(UUID.randomUUID(), "HealTester"));
        source.setRespawnPoint(origin);
        connection.setPlayer(source);
        return source;
    }

    private static HealArrowProgram loadProgram(boolean alpha) throws Exception {
        var key = alpha ? HealArrowPilot.ALPHA_KEY : HealArrowPilot.NORMAL_KEY;
        var guest = System.getProperty(alpha ? "astralrecord.healArrowAlphaGuest" : "astralrecord.healArrowGuest");
        if (guest == null) return HealArrowProgram.parse(key.id(), alpha ? ALPHA : NORMAL);
        var source = Files.readString(Path.of(guest));
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(source.getBytes(StandardCharsets.UTF_8)));
        var bundle = new ScriptBundle("heal-arrow-fixture", List.of(
                new ScriptBundle.Entry(ScriptBundle.Kind.SKILL, key.id(), digest, source)));
        var limits = new GraalScriptRuntime.Limits(1, Duration.ofSeconds(8), Duration.ofSeconds(2), 100_000, 4096, 4096);
        try (var engine = Engine.create()) {
            return new HealArrowPilot(key, engine, limits, ignored -> {}).load(bundle);
        }
    }
}
