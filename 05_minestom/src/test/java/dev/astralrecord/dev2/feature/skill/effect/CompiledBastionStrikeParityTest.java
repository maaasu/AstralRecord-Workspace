package dev.astralrecord.dev2.feature.skill.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.mob.BastionStrikeMobFixture;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.scripting.BastionStrikePilot;
import dev.astralrecord.dev2.feature.scripting.BastionStrikeProgram;
import dev.astralrecord.dev2.feature.scripting.ScriptBundle;
import dev.astralrecord.dev2.feature.skill.SkillCasting;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resolved;
import dev.astralrecord.dev2.feature.skill.SkillDefinition.Resource;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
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
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.particle.Particle;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

import static org.junit.Assert.*;

public final class CompiledBastionStrikeParityTest {
    private static final String MASTER = """
            {"id":"swordsman_bastion_strike","implementationId":"swordsman_bastion_strike",
             "resourceType":"MANA","resourceCost":0,"cooldownTicks":3000,"maxLevel":5,
             "levels":[{"level":2,"cooldownTicksDelta":-200},{"level":3,"cooldownTicksDelta":-200},
                       {"level":4,"cooldownTicksDelta":-200},{"level":5,"cooldownTicksDelta":-200}],
             "passive":{"bindRequired":true},"params":%s}
            """;
    private static final Pos AT = new Pos(8.5, 64, 5.5);
    private static final Map<String, Double> BASE = Map.of("MAX_MANA", 100d, "MAX_SHIELD", 50d,
            "ACCURACY", 100d, "CRITICAL_RATE", 0d, "ATTACK", 10d, "MELEE_ATTACK", 10d);

    @Test(timeout = 60_000) public void canonicalGraalPlanMatchesPreviousDefenseEffectAndCooldown() throws Exception {
        BastionStrikeProgram program;
        var allocated = new ArrayList<GraalScriptRuntime>();
        try (var engine = Engine.create()) {
            program = new BastionStrikePilot(engine, limits(), allocated::add).load(singleBundled());
            assertEquals(1, allocated.size());
            assertTrue(allocated.getFirst().state().closed());
            assertEquals(1, allocated.getFirst().state().successfulCalls());
        }
        for (String mode : List.of("normal", "lv4Short", "lv5Below", "lv5Threshold", "lv5Custom", "epsilon",
                "zeroShield", "belowShield", "atShield", "environment", "ownerUnavailable", "unbound", "cooldown",
                "shortRange", "wall", "noEnemy", "enemyInvulnerable", "pvpOnly", "consumeDenied", "refund",
                "noConsume", "missing", "malformed", "invalidRatio", "healingBlocked", "shieldOnly", "zeroMaxMana", "once")) {
            var actual = exercise(program, mode);
            assertEquals(mode, exercise(null, mode), actual);
            switch (mode) {
                case "normal", "atShield", "wall" -> {
                    assertTrue(actual.negated());
                    assertEquals(3000L, actual.cooldown());
                    assertEquals(0d, actual.mana(), 1e-8);
                    assertEquals(50d, actual.shield(), 1e-8);
                    assertEquals("primary", actual.hits().getFirst());
                    assertTrue(actual.emberCount() > 0);
                    assertEquals(List.of("minecraft:item.shield.block/0.9/0.85"), actual.sounds());
                }
                case "lv5Threshold" -> {
                    assertTrue(actual.negated());
                    assertEquals(2200L, actual.cooldown());
                }
                case "refund", "invalidRatio" -> {
                    assertFalse(actual.negated());
                    assertEquals(List.of("consume:100.0", "refund:100.0"), actual.resourceOps());
                    assertEquals(100d, actual.mana(), 1e-8);
                    assertEquals(0L, actual.cooldown());
                }
                case "noConsume", "missing", "malformed" -> {
                    assertTrue(actual.negated());
                    assertEquals(100d, actual.mana(), 1e-8);
                }
                case "shieldOnly" -> {
                    assertTrue(actual.negated());
                    assertEquals(0d, actual.mana(), 1e-8);
                    assertEquals(100f, actual.targetHealth(), 1e-8);
                    assertEquals(3000L, actual.cooldown());
                }
                case "once" -> {
                    assertTrue(actual.negated());
                    assertEquals(1, actual.hits().size());
                    assertEquals(List.of("consume:100.0", "shield:15.0"), actual.resourceOps());
                }
                case "healingBlocked" -> {
                    assertTrue(actual.negated());
                    assertEquals(35d, actual.shield(), 1e-8);
                }
                case "lv4Short", "lv5Below", "zeroShield", "belowShield", "environment",
                     "ownerUnavailable", "unbound", "shortRange", "noEnemy", "pvpOnly", "consumeDenied", "zeroMaxMana" ->
                    assertFalse(actual.negated());
                default -> { }
            }
        }
    }

    @Test(timeout = 30_000) public void rejectsInvalidGuestDeclarationsBeforeCombat() throws Exception {
        var seed = singleBundled();
        var entry = seed.entries().getFirst();
        try (var engine = Engine.create()) {
            var loader = new BastionStrikePilot(engine, limits(), ignored -> {});
            for (String malformed : List.of(entry.source().replace("reducedManaFromLevel: 5", "reducedManaFromLevel: 2.5"),
                    entry.source().replace("manaEpsilon: 1e-6", "manaEpsilon: 1"),
                    entry.source().replace("soundPitch: 0.85", "soundPitch: 0.85, undocumented: 1"),
                    entry.source().replace("\"nearestOnAim\"", "\"incomingAttacker\""),
                    entry.source().replace("\"damageRatio\"", "\"wrongMasterKey\""))) {
                assertNotEquals(entry.source(), malformed);
                assertThrows(IOException.class, () -> loader.load(new ScriptBundle(seed.fingerprint(),
                        List.of(new ScriptBundle.Entry(entry.kind(), entry.id(), entry.sha256(), malformed)))));
            }
        }
    }

    private static GraalScriptRuntime.Limits limits() {
        return new GraalScriptRuntime.Limits(1, Duration.ofSeconds(10), Duration.ofSeconds(3), 100_000, 2048, 2048);
    }

    private static ScriptBundle singleBundled() throws IOException {
        var seed = ScriptBundle.readBundled();
        return new ScriptBundle(seed.fingerprint(), seed.entries().stream().filter(e -> e.id().equals(BastionStrikeProgram.ID)).toList());
    }

    private record Observation(boolean negated, long cooldown, double mana, double shield,
                               List<String> resourceOps, List<String> hits, List<String> sounds, long emberCount,
                               float targetHealth) {}

    private static Observation exercise(BastionStrikeProgram program, String mode) throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        var world = manager.createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        var wire = new ArrayList<SendablePacket>();
        var player = player(world, AT, null, 1);
        var viewer = player(world, AT.add(1, 0, 0), wire, 2);
        var aimedPlayer = player(world, AT.add(0, 0, 2), null, 3);
        var primary = mode.equals("shieldOnly") ? BastionStrikeMobFixture.spawn(world, AT.add(0, 0, 3))
                : enemy(world, AT.add(0, 0, 3), 4);
        var attacker = enemy(world, AT.add(0, 0, 5), 5);
        var caster = new SkillCasting();
        var stats = new HashMap<>(BASE);
        if (mode.equals("refund")) stats.put("FINAL_DAMAGE_MULTIPLIER", 0d);
        if (mode.equals("zeroMaxMana")) stats.put("MAX_MANA", 0d);
        caster.tick(player, stats, null);
        caster.shieldDamage(mode.equals("zeroShield") ? 50 : 15);
        double wantedMana = switch (mode) {
            case "lv4Short" -> 99;
            case "lv5Below" -> 79.999;
            case "lv5Threshold" -> 80;
            case "lv5Custom" -> 70;
            case "epsilon" -> 100 - 0.0000008;
            default -> 100;
        };
        if (wantedMana < 100) caster.consume(Map.of(Resource.MANA, 100 - wantedMana));
        var resourceOps = new ArrayList<String>();
        var hits = new ArrayList<String>();
        var resources = new SkillEffects.Resources() {
            @Override public boolean consume(Player source, Map<Resource, Double> costs) {
                assertSame(player, source);
                assertEquals(Set.of(Resource.MANA), costs.keySet());
                resourceOps.add("consume:" + costs.get(Resource.MANA));
                return !mode.equals("consumeDenied") && caster.consume(costs);
            }
            @Override public double recover(Player source, Resource pool, double number) {
                assertSame(player, source);
                assertSame(Resource.MANA, pool);
                resourceOps.add("refund:" + number);
                return caster.recover(pool, number);
            }
            @Override public double currentShield(Player source) {
                assertSame(player, source);
                return caster.currentShield();
            }
            @Override public double recoverShield(Player source, double number) {
                assertSame(player, source);
                resourceOps.add("shield:" + number);
                return mode.equals("healingBlocked") ? 0 : caster.recoverShield(number);
            }
            @Override public void hit(Player source, LivingEntity target, float damage, double finalDamage, boolean critical,
                                      boolean dead) {
                assertSame(player, source);
                hits.add(target == primary ? "primary" : target == attacker ? "attacker" : "other");
            }
        };
        try {
            if (mode.equals("wall")) for (int y = 64; y < 67; y++) world.setBlock(8, y, 7, Block.STONE);
            if (mode.equals("enemyInvulnerable")) primary.setInvulnerable(true);
            Predicate<LivingEntity> allowed = e -> switch (mode) {
                case "pvpOnly" -> e == aimedPlayer;
                case "noEnemy" -> false;
                default -> e == primary || e == attacker;
            };
            var definition = new SkillDefinition(JsonParser.parseString(MASTER.formatted(params(mode))).getAsJsonObject());
            int level = mode.startsWith("lv5") ? 5 : mode.startsWith("lv4") ? 4 : 1;
            var bound = definition.resolve(new CharacterState.Skill(BastionStrikeProgram.ID, level, UUID.randomUUID(), 0,
                    List.of()), ignored -> null);
            if (mode.equals("cooldown")) caster.startCooldown(definition.cooldownId(), 12);
            boolean livingSource = !mode.equals("environment");
            double reducedDamage = switch (mode) {
                case "belowShield" -> 34.99;
                case "atShield" -> 35;
                default -> 60;
            };
            boolean gate = program == null ? livingSource && caster.currentShield() > 0 && reducedDamage >= caster.currentShield()
                    : BastionStrikeProgram.shieldBreaking(livingSource, caster.currentShield(), reducedDamage);
            wire.clear();
            boolean negate = false;
            if (gate && caster.remaining(definition.cooldownId()) == 0 && !mode.equals("unbound")
                    && !mode.equals("ownerUnavailable")) {
                negate = program == null ? legacy(player, bound, level, caster.currentMana(), stats, resources, allowed)
                        : CompiledBastionStrikeEffect.tryNegate(player, program.resolve(bound, level), caster.currentMana(),
                                stats, resources, allowed);
                if (negate) caster.startCooldown(definition.cooldownId(), bound.cooldownTicks());
            }
            if (mode.equals("once")) {
                // 同一キャラクターの次の盾破壊は、保存済みのクールダウンで止める。
                assertTrue(caster.remaining(definition.cooldownId()) > 0);
                assertTrue(BastionStrikeProgram.shieldBreaking(true, caster.currentShield(), 60));
            }
            return new Observation(negate, caster.remaining(definition.cooldownId()), caster.currentMana(),
                    caster.currentShield(), resourceOps, hits, wire.stream().filter(SoundEffectPacket.class::isInstance)
                    .map(SoundEffectPacket.class::cast)
                    .map(sound -> sound.soundEvent().key().asString() + "/" + sound.volume() + "/" + sound.pitch()).toList(),
                    wire.stream().filter(p -> p instanceof ParticlePacket packet && packet.particle() == Particle.SOUL_FIRE_FLAME).count(),
                    primary instanceof CombatMob mob ? mob.currentHealth() : primary.getHealth());
        } finally {
            primary.remove();
            attacker.remove();
            player.remove();
            viewer.remove();
            aimedPlayer.remove();
            manager.unregisterInstance(world);
        }
    }

    private static String params(String mode) {
        String extra = switch (mode) {
            case "shortRange" -> "2,\"damageRatio\":1.875,\"consumeAllCurrentMana\":true,\"levelFiveRequiredManaRatio\":0.8";
            case "lv5Custom" -> "6,\"damageRatio\":1.875,\"consumeAllCurrentMana\":true,\"levelFiveRequiredManaRatio\":0.7";
            case "noConsume" -> "6,\"damageRatio\":1.875,\"consumeAllCurrentMana\":false,\"levelFiveRequiredManaRatio\":0.8";
            case "invalidRatio" -> "6,\"damageRatio\":0,\"consumeAllCurrentMana\":true,\"levelFiveRequiredManaRatio\":0.8";
            default -> "6,\"damageRatio\":1.875,\"consumeAllCurrentMana\":true,\"levelFiveRequiredManaRatio\":0.8";
        };
        if (mode.equals("missing")) return "{}";
        if (mode.equals("malformed")) return "{\"range\":\"bad\",\"damageRatio\":\"bad\",\"consumeAllCurrentMana\":\"true\"}";
        return "{\"range\":" + extra + "}";
    }

    // 移植前の薄いアダプターをテストに固定する。ダメージ・シールドエンジンは本物を共有する。
    private static boolean legacy(Player player, Resolved passive, int learnedLevel, double currentMana,
                                  Map<String, Double> stats, SkillEffects.Resources resources,
                                  Predicate<LivingEntity> hostile) {
        var world = player.getInstance();
        double maxMana = SkillDamage.value(stats, "MAX_MANA", 0);
        if (passive == null || world == null || !player.isOnline() || player.isDead() || maxMana <= 0
                || !Double.isFinite(currentMana)) return false;
        var params = passive.params();
        double threshold = learnedLevel < 5 ? 1 : Math.clamp(number(params, "levelFiveRequiredManaRatio", 0.80), 0, 1);
        if (currentMana + 1.0e-6 < maxMana * threshold) return false;
        double range = number(params, "range", 6);
        double ratio = number(params, "damageRatio", 1.875);
        Vec eye = player.getPosition().asVec().add(0, player.getEyeHeight(), 0);
        Vec direction = player.getPosition().direction().normalize();
        var targeting = new SkillTargeting(hostile);
        var victim = targeting.firstHit(world, eye, direction, range, 0, false);
        if (victim == null) return false;
        var target = victim.entity();
        var consume = params.get("consumeAllCurrentMana");
        double spent = currentMana > 0 && consume instanceof com.google.gson.JsonPrimitive flag && flag.isBoolean()
                && flag.getAsBoolean() ? currentMana : 0;
        if (spent > 0 && !resources.consume(player, Map.of(Resource.MANA, spent))) return false;
        var hit = SkillDamage.hit(targeting, player, target, stats, SkillDamage.Attack.MELEE,
                Map.of(SkillDamage.Element.NONE, ratio), resources.targetStats(target));
        if (!hit.damaged()) {
            if (spent > 0) resources.recover(player, Resource.MANA, spent);
            return false;
        }
        resources.recoverShield(player, Math.max(0, SkillDamage.value(stats, "MAX_SHIELD", 0)
                - resources.currentShield(player)));
        resources.hit(player, target, hit.applied(), hit.finalDamage(), hit.critical(), hit.killed());
        SkillVisuals.line(world, eye, SkillTargeting.center(target), 0.20, Particle.SOUL_FIRE_FLAME);
        SkillVisuals.sound(world, eye, "item.shield.block", 0.9f, 0.85f);
        return true;
    }

    private static double number(JsonObject params, String key, double fallback) {
        var value = params.get(key);
        if (!(value instanceof com.google.gson.JsonPrimitive numeric) || !numeric.isNumber()) return fallback;
        double found = numeric.getAsDouble();
        return Double.isFinite(found) ? found : fallback;
    }

    private static LivingEntity enemy(InstanceContainer world, Pos pos, int slot) throws Exception {
        var target = new LivingEntity(EntityType.ZOMBIE, new UUID(0,slot));
        target.getAttribute(Attribute.MAX_HEALTH).setBaseValue(100);
        target.setHealth(100);
        target.setInstance(world, pos).get(5, TimeUnit.SECONDS);
        return target;
    }

    private static Player player(InstanceContainer world, Pos at, List<SendablePacket> wire, int slot) throws Exception {
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {
                if (wire != null && (packet instanceof SoundEffectPacket || packet instanceof ParticlePacket)) wire.add(packet);
            }
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        var player = new Player(connection, new GameProfile(new UUID(0, slot), "Bastion" + slot));
        connection.setPlayer(player);
        player.setRespawnPoint(at);
        player.setInstance(world, at).get(5, TimeUnit.SECONDS);
        player.setHealth(20);
        return player;
    }
}
