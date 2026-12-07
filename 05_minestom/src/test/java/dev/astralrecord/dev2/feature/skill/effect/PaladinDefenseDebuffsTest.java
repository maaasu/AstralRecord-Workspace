package dev.astralrecord.dev2.feature.skill.effect;

import static dev.astralrecord.dev2.feature.skill.effect.PaladinDefenseDebuffs.Source.HOLY_SMASH;
import static dev.astralrecord.dev2.feature.skill.effect.PaladinDefenseDebuffs.Source.SHIELD_IMPACT;
import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import java.net.InetSocketAddress;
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
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.instance.RemoveEntityFromInstanceEvent;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public final class PaladinDefenseDebuffsTest {
    private static final Pos ORIGIN = new Pos(8.5, 64, 8.5);
    private static final Map<String, Double> STATS = Map.of("ATTACK", 40d, "STRENGTH", 0d,
            "CRITICAL_RATE", 0d, "ACCURACY", 100d);
    private static final double EXACT = 1e-12;

    @Test(timeout = 20_000) public void twoSourcesMultiplyAndDeadlineRemovesOnlyItsOwnStillCurrentSlot() throws Exception {
        MinecraftServer.init();
        try (var a = new Arena()) {
            var cast = a.cast(a.first, a.from, () -> true);
            assertTrue(apply(cast, a.target, HOLY_SMASH, 30, 6));
            assertFactor(.7, a);
            a.tickTo(2);
            assertTrue(apply(cast, a.target, SHIELD_IMPACT, 40, 12));
            assertFactor(.42, a);
            double damage = SkillDamage.calculate(STATS, Map.of("DEFENSE", 40d), SkillDamage.Attack.MELEE,
                    SkillDamage.Element.NONE, 1d, PaladinDefenseDebuffs.multiplier(a.target), () -> 99).amount();
            assertEquals(31.165500, damage, 1e-6);
            a.tickTo(4);
            var secondCaster = a.cast(a.second, a.from, () -> true);
            assertTrue(apply(secondCaster, a.target, SHIELD_IMPACT, 45, 14));
            assertFactor(.385, a); // one shared skill source, not one stack per Paladin
            a.tickTo(6);
            assertFactor(.55, a);
            a.tickTo(14);
            assertFactor(.55, a); // old Shield timer may not clear the refreshed slot
            a.tickTo(18);
            assertFactor(1, a);
        }
        try (var a = new Arena()) {
            var cast = a.cast(a.first, a.from, () -> true);
            assertTrue(apply(cast, a.target, SHIELD_IMPACT, 40, 12));
            a.tickTo(2);
            assertTrue(apply(cast, a.target, HOLY_SMASH, 30, 3));
            assertFactor(.42, a);
            a.tickTo(5);
            assertFactor(.6, a); // short late Holy no longer cancels the long Shield
            a.tickTo(12);
            assertFactor(1, a);
        }
    }

    @Test(timeout = 20_000) public void missedOrStaleCastCannotRefreshAndZeroShieldLeavesOtherSource() throws Exception {
        MinecraftServer.init();
        try (var a = new Arena()) {
            var valid = new AtomicBoolean(true);
            var cast = a.cast(a.first, a.from, valid::get);
            assertFalse(PaladinDefenseDebuffs.apply(cast, a.target, PaladinDefenseDebuffs.capture(a.target, a.from),
                    SkillDamage.Hit.MISSED, HOLY_SMASH, 30, 6));
            assertFactor(1, a);
            assertTrue(apply(cast, a.target, HOLY_SMASH, 30, 6));
            assertTrue(apply(cast, a.target, SHIELD_IMPACT, 0, 12)); // non-evaded zero-damage result allowed
            assertFalse(apply(cast, a.target, SHIELD_IMPACT, Double.NaN, 12));
            assertFalse(apply(cast, a.target, SHIELD_IMPACT, 90, 0));
            assertFactor(.7, a);
            valid.set(false);
            assertFalse(apply(cast, a.target, HOLY_SMASH, 95, 100));
            assertFactor(.7, a);
            a.tickTo(6);
            assertFactor(1, a);
        }
    }

    @Test(timeout = 20_000) public void casterTransferCannotRefreshButExistingTargetEffectRetainsItsOwnExpiry() throws Exception {
        MinecraftServer.init();
        try (var a = new Arena()) {
            var original = a.cast(a.first, a.from, () -> true);
            assertTrue(apply(original, a.target, HOLY_SMASH, 30, 6));
            a.first.setInstance(a.to, ORIGIN).get(5, TimeUnit.SECONDS);
            assertFalse(apply(original, a.target, HOLY_SMASH, 90, 90));
            assertFalse(apply(a.cast(a.first, a.to, () -> true), a.target, SHIELD_IMPACT, 95, 100));
            assertFactor(.7, a);
            a.tickTo(6);
            assertFactor(1, a);
        }
    }

    @Test(timeout = 20_000) public void aTargetChangingWorldDoesNotCarryOrResurrectAnOldVisitAndOldTimerIsHarmless() throws Exception {
        MinecraftServer.init();
        try (var a = new Arena()) {
            var original = a.cast(a.first, a.from, () -> true);
            assertTrue(apply(original, a.target, HOLY_SMASH, 30, 5));
            var staleVisit = PaladinDefenseDebuffs.capture(a.target, a.from);
            var raced = new AtomicBoolean();
            a.events.addListener(RemoveEntityFromInstanceEvent.class, event -> {
                if (event.getEntity() != a.target || event.getInstance() != a.from) return;
                assertSame(a.from, a.target.getInstance()); // native instance ref changes after this event
                assertFalse(PaladinDefenseDebuffs.apply(original, a.target, staleVisit, SkillDamage.Hit.BLOCKED,
                        HOLY_SMASH, 95, 100));
                raced.set(true);
            });
            a.tickTo(1);
            a.transferTarget(a.to);
            assertFactor(1, a);
            assertFalse(apply(original, a.target, SHIELD_IMPACT, 40, 14));
            a.transferTarget(a.from);
            assertTrue(raced.get());
            assertFalse(PaladinDefenseDebuffs.apply(original, a.target, staleVisit, SkillDamage.Hit.BLOCKED,
                    HOLY_SMASH, 95, 100));
            assertFactor(1, a); // same Entity/Instance object, different visit
            a.transferTarget(a.to);
            a.second.setInstance(a.to, ORIGIN).get(5, TimeUnit.SECONDS);
            var newVisit = a.cast(a.second, a.to, () -> true);
            assertTrue(apply(newVisit, a.target, HOLY_SMASH, 45, 8));
            a.tickTo(5);
            assertFactor(.55, a);
            a.tickTo(9);
            assertFactor(1, a);
        }
    }

    private static boolean apply(SkillEffects.Cast cast, LivingEntity target, PaladinDefenseDebuffs.Source source,
                                 double percent, int duration) {
        return PaladinDefenseDebuffs.apply(cast, target, PaladinDefenseDebuffs.capture(target, cast.instance()),
                SkillDamage.Hit.BLOCKED, source, percent, duration);
    }

    private static void assertFactor(double expected, Arena arena) {
        assertEquals("at tick " + arena.tick, expected, PaladinDefenseDebuffs.multiplier(arena.target), EXACT);
    }

    private static final class Arena implements AutoCloseable {
        final InstanceContainer from = room();
        final InstanceContainer to = room();
        final Player first = join(from);
        final Player second = join(from);
        final LivingEntity target = new LivingEntity(EntityType.ZOMBIE);
        final SkillTargeting targeting = new SkillTargeting(entity -> entity == target);
        final EventNode<net.minestom.server.event.Event> events = EventNode.all("paladin-defense-debuffs-test");
        int tick;

        Arena() throws Exception {
            PaladinDefenseDebuffs.install(events);
            MinecraftServer.getGlobalEventHandler().addChild(events);
            transferTarget(from);
        }

        void transferTarget(InstanceContainer world) throws Exception {
            target.setInstance(world, ORIGIN.add(0, 0, 2)).get(5, TimeUnit.SECONDS);
        }

        SkillEffects.Cast cast(Player player, InstanceContainer world, java.util.function.BooleanSupplier valid) {
            var start = player.getPosition().asVec();
            return new SkillEffects.Cast(player, world, start, start.add(0, 1.62, 0),
                    new Vec(0, 0, 1), new Vec(1, 0, 0), new JsonObject(), STATS, ignored -> {}, ignored -> {},
                    valid, ignored -> STATS, targeting, Set.of(), SkillEffects.Resources.NONE, 1,
                    new MagicMigrationEffects(), "", () -> true);
        }

        void tickTo(int end) {
            while (tick < end) {
                from.scheduler().processTick();
                to.scheduler().processTick();
                tick++;
            }
        }

        @Override public void close() {
            target.remove();
            MinecraftServer.getGlobalEventHandler().removeChild(events);
            first.remove();
            second.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(to);
            MinecraftServer.getInstanceManager().unregisterInstance(from);
        }
    }

    private static InstanceContainer room() throws Exception {
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        world.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
        world.enableAutoChunkLoad(false);
        return world;
    }

    private static Player join(InstanceContainer world) throws Exception {
        var wire = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public InetSocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        wire.setClientState(ConnectionState.PLAY);
        wire.setServerState(ConnectionState.PLAY);
        var player = new Player(wire, new GameProfile(UUID.randomUUID(), "DefenseLedger"));
        wire.setPlayer(player);
        player.setInstance(world, ORIGIN).get(5, TimeUnit.SECONDS);
        return player;
    }
}
