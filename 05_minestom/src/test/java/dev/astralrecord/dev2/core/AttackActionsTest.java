package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.status.CharacterCombat;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import dev.astralrecord.dev2.shared.item.ItemAppearance;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.entity.EntityAttackEvent;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockFace;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.client.ClientPacket;
import net.minestom.server.network.packet.client.play.ClientAttackPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;
import net.minestom.server.network.packet.client.play.ClientPunchPacket;
import net.minestom.server.network.packet.client.play.ClientUseItemPacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.AcknowledgeBlockChangePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public final class AttackActionsTest {
    private static final Pos ORIGIN = new Pos(8.5, 70, 8.5);
    private static final float TARGET_HP = 300f;
    private static final double BASE_ATTACK = 21d;
    private final PlayerSessions sessions = new PlayerSessions();
    private final List<SendablePacket> packets = new ArrayList<>();
    private final List<Entity> clicked = new ArrayList<>();
    private final List<Entity> assisted = new ArrayList<>();
    private final List<AppliedHit> hits = new ArrayList<>();
    private final List<InstanceContainer> worlds = new ArrayList<>();
    private InstanceContainer instance;
    private Player player;
    private PlayerSessions.Session session;
    private Entity npc;
    private long tick;

    @Before
    public void join() throws Exception {
        MinecraftServer.init();
        instance = createWorld();
        GameEvents.combat(new AttackActions(sessions, entity -> entity == npc, (ignored, target) -> assisted.add(target),
                MessageCatalog.load(Path.of("."), ""),
                (attacker, target, amount, critical, defeated) -> hits.add(new AppliedHit(attacker, target, amount, critical, defeated))));
        MinecraftServer.getGlobalEventHandler().addListener(EntityAttackEvent.class,
                event -> clicked.add(event.getTarget()));
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        player = new Player(connection, new GameProfile(UUID.randomUUID(), "fixture")) {
            @Override public long getAliveTicks() { return tick; }
        };
        connection.setPlayer(player);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        player.setInstance(instance, ORIGIN).join();
        player.setGameMode(GameMode.ADVENTURE);
        session = sessions.begin(player);
        session.joining = false;
    }

    @After
    public void leave() {
        if (player != null) {
            player.remove();
            sessions.remove(player);
        }
        worlds.forEach(MinecraftServer.getInstanceManager()::unregisterInstance);
        sessions.shutdown(ignored -> CompletableFuture.completedFuture(null));
    }

    @Test
    public void mergesPunchDiggingAndEntityAttackAndSharesCooldownAfterSwitching() {
        equip(weapon("SWORD", "IRON_SWORD"), weapon("HAMMER", "MACE"));
        var mob = target(EntityType.ZOMBIE, 2.5);
        var block = ORIGIN.add(0, -1, 1);
        instance.setBlock(block, Block.STONE);

        packet(new ClientPunchPacket());
        packet(new ClientPlayerActionPacket(ClientPlayerActionPacket.Status.STARTED_DIGGING, block, BlockFace.TOP, 42));
        packet(new ClientAttackPacket(mob.getEntityId()));
        playerTick(0);
        mob.scheduler().processTick();
        assertSame(Block.STONE, instance.getBlock(block));
        assertTrue(packets.contains(new AcknowledgeBlockChangePacket(42)));
        assertEquals(TARGET_HP - BASE_ATTACK, mob.getHealth(), 0.001);

        player.setHeldItemSlot((byte) 1);
        packet(new ClientAttackPacket(mob.getEntityId()));
        playerTick(1);
        mob.scheduler().processTick();
        assertEquals(TARGET_HP - BASE_ATTACK, mob.getHealth(), 0.001);

        playerTick(10);
        packet(new ClientAttackPacket(mob.getEntityId()));
        playerTick(10);
        mob.scheduler().processTick();
        assertEquals(TARGET_HP - BASE_ATTACK * 2.9, mob.getHealth(), 0.001);
    }

    @Test
    public void stopsDelayedHitsWhileTheCharacterReloads() {
        equip(weapon("SWORD", "IRON_SWORD"));
        var mob = target(EntityType.ZOMBIE, 2.5);

        packet(new ClientAttackPacket(mob.getEntityId()));
        playerTick(0);
        session.reloading = true;
        playerTick(1);
        mob.scheduler().processTick();
        assertEquals(TARGET_HP, mob.getHealth(), 0.001);

        session.reloading = false;
        packet(new ClientAttackPacket(mob.getEntityId()));
        playerTick(2);
        mob.scheduler().processTick();
        assertEquals(TARGET_HP, mob.getHealth(), 0.001);

        tick = 20;
        packet(new ClientAttackPacket(mob.getEntityId()));
        playerTick(20);
        mob.scheduler().processTick();
        assertEquals(TARGET_HP - BASE_ATTACK, mob.getHealth(), 0.001);
    }

    @Test
    public void preservesNpcInteractionAndRejectsUnprojectedEquipment() {
        equip(weapon("SWORD", "IRON_SWORD"));
        npc = target(EntityType.VILLAGER, 1d);
        var mob = target(EntityType.ZOMBIE, 2.5);

        packet(new ClientPunchPacket());
        packet(new ClientAttackPacket(npc.getEntityId()));
        playerTick(0);
        mob.scheduler().processTick();
        assertEquals(List.of(npc), clicked);
        assertTrue(assisted.isEmpty());
        assertEquals(TARGET_HP, mob.getHealth(), 0.001);

        player.getInventory().setItemStack(0, ItemStack.of(Material.IRON_SWORD));
        tick = 3;
        packet(new ClientAttackPacket(mob.getEntityId()));
        packet(new ClientPunchPacket());
        playerTick(3);
        playerTick(4);
        mob.scheduler().processTick();
        assertEquals(TARGET_HP, mob.getHealth(), 0.001);
    }

    @Test
    public void preservesNpcPriorityWhenTheAttackRayPassesBesideTheHitbox() {
        equip(weapon("SWORD", "IRON_SWORD"));
        npc = target(EntityType.VILLAGER, ORIGIN.add(.85, 0, 2));
        var mob = target(EntityType.ZOMBIE, 2.5);

        packet(new ClientPunchPacket());
        playerTick(0);
        mob.scheduler().processTick();
        assertEquals(List.of(npc), assisted);
        assertEquals(TARGET_HP, mob.getHealth(), 0.001);
    }

    @Test
    public void rejectsBrokenWeaponsAndWeaponsAboveTheCharacterLevel() {
        var broken = weapon("SWORD", "IRON_SWORD");
        broken.instance().addProperty("durabilityValue", 0);
        var restricted = weapon("HAMMER", "MACE");
        restricted.master().getAsJsonObject("equipment").addProperty("requiredLevel", 5);
        equip(broken, restricted);
        var mob = target(EntityType.ZOMBIE, 2.5);

        packet(new ClientAttackPacket(mob.getEntityId()));
        playerTick(0);
        player.setHeldItemSlot((byte) 1);
        tick = 30;
        packet(new ClientAttackPacket(mob.getEntityId()));
        playerTick(30);
        mob.scheduler().processTick();
        assertEquals(TARGET_HP, mob.getHealth(), 0.001);
    }

    @Test
    public void usesTheAimFromTheAttackPacketBeforeTheNextRotation() {
        equip(weapon("SWORD", "IRON_SWORD"));
        var mob = target(EntityType.ZOMBIE, 2.5);

        packet(new ClientAttackPacket(mob.getEntityId()));
        player.setView(180, 0);
        playerTick(0);
        mob.scheduler().processTick();
        assertEquals(TARGET_HP - BASE_ATTACK, mob.getHealth(), 0.001);
    }

    @Test
    public void keepsAirAttacksOnTicksAdjacentToAnItemUse() {
        equip(weapon("SWORD", "IRON_SWORD"));
        var mob = target(EntityType.ZOMBIE, 2.5);

        packet(new ClientUseItemPacket(PlayerHand.MAIN, 0, 0, 0));
        playerTick(0);
        tick = 1;
        packet(new ClientPunchPacket());
        playerTick(1);
        playerTick(2);
        mob.scheduler().processTick();
        assertEquals(TARGET_HP - BASE_ATTACK, mob.getHealth(), 0.001);

        tick = 20;
        packet(new ClientPunchPacket());
        playerTick(20);
        tick = 21;
        packet(new ClientUseItemPacket(PlayerHand.MAIN, 1, 0, 0));
        playerTick(21);
        mob.scheduler().processTick();
        assertEquals(TARGET_HP - 2 * BASE_ATTACK, mob.getHealth(), 0.001);
    }

    @Test
    public void acceptsAnAirAttackAsTheCooldownEndsAfterARejectedEntityAttack() {
        equip(weapon("SWORD", "IRON_SWORD"));
        var mob = target(EntityType.ZOMBIE, 2.5);

        packet(new ClientAttackPacket(mob.getEntityId()));
        playerTick(0);
        mob.scheduler().processTick();

        tick = 9;
        packet(new ClientAttackPacket(mob.getEntityId()));
        playerTick(9);
        tick = 10;
        packet(new ClientPunchPacket());
        playerTick(10);
        mob.scheduler().processTick();
        assertEquals(TARGET_HP - 2 * BASE_ATTACK, mob.getHealth(), 0.001);
    }

    @Test
    public void invalidatesPreparedHitsButPreservesCooldownWhenLeavingAnInstance() {
        equip(weapon("SWORD", "IRON_SWORD"));
        var mob = target(EntityType.ZOMBIE, 2.5);

        packet(new ClientAttackPacket(mob.getEntityId()));
        playerTick(0);
        instance = createWorld();
        player.setInstance(instance, ORIGIN).join();
        mob.scheduler().processTick();
        assertEquals(TARGET_HP, mob.getHealth(), 0.001);

        var nextMob = target(EntityType.ZOMBIE, 2.5);
        tick = 1;
        packet(new ClientAttackPacket(nextMob.getEntityId()));
        playerTick(1);
        nextMob.scheduler().processTick();
        assertEquals(TARGET_HP, nextMob.getHealth(), 0.001);

        tick = 10;
        packet(new ClientAttackPacket(nextMob.getEntityId()));
        playerTick(10);
        nextMob.scheduler().processTick();
        assertEquals(TARGET_HP - BASE_ATTACK, nextMob.getHealth(), 0.001);
    }

    @Test
    public void resolvesAirAttackAndCancelsRemainingSpearHitsOnDeparture() {
        equip(weapon("SPEAR", "TRIDENT"));
        var mob = target(EntityType.ZOMBIE, 4d);

        packet(new ClientPunchPacket());
        mob.scheduler().processTick();
        assertEquals(TARGET_HP, mob.getHealth(), 0.001);
        playerTick(0);
        mob.scheduler().processTick();
        assertEquals(TARGET_HP - BASE_ATTACK * .43, mob.getHealth(), 0.001);

        sessions.remove(player);
        advanceFlight(mob);
        assertEquals(TARGET_HP - BASE_ATTACK * .43, mob.getHealth(), 0.001);
    }

    @Test
    public void shortbowStopsAtBlockAndThenHitsWhenThePathIsClear() {
        equip(weapon("SHORTBOW", "BOW"));
        var mob = target(EntityType.ZOMBIE, 5d);
        var wall = new Pos(8, 71, 11);
        instance.setBlock(wall, Block.STONE);
        packet(new ClientPunchPacket());
        playerTick(0);
        playerTick(1);
        advanceFlight(mob);
        assertEquals(TARGET_HP, mob.getHealth(), 0.001);

        instance.setBlock(wall, Block.AIR);
        tick = 20;
        packet(new ClientPunchPacket());
        playerTick(20);
        playerTick(21);
        advanceFlight(mob);
        assertEquals(TARGET_HP - BASE_ATTACK * .7, mob.getHealth(), 0.001);
    }

    @Test
    public void reportsActualDamageAfterListenersAndCountsSpearDefeatOnce() {
        equip(weapon("SPEAR", "TRIDENT"));
        var mob = target(EntityType.ZOMBIE, 4d);
        mob.setHealth(5f);
        MinecraftServer.getGlobalEventHandler().addListener(EntityDamageEvent.class, event -> {
            if (event.getEntity() == mob) event.getDamage().setAmount(3f);
        });

        packet(new ClientPunchPacket());
        playerTick(0);
        advanceFlight(mob);

        assertEquals(List.of(new AppliedHit(player, mob, 3f, false, false), new AppliedHit(player, mob, 2f, false, true)), hits);
    }

    @Test
    public void cancelledDamageNeverReportsAHitOrDefeat() {
        equip(weapon("SWORD", "IRON_SWORD"));
        var mob = target(EntityType.ZOMBIE, 2.5d);
        MinecraftServer.getGlobalEventHandler().addListener(EntityDamageEvent.class, event -> {
            if (event.getEntity() == mob) event.setCancelled(true);
        });

        packet(new ClientPunchPacket());
        playerTick(0);
        mob.scheduler().processTick();

        assertEquals(TARGET_HP, mob.getHealth(), 0.001);
        assertTrue(hits.isEmpty());
    }

    @Test
    public void evasionTypedDefensePenetrationAndCriticalApplyToWeaponDamage() {
        var sword = weapon("SWORD", "IRON_SWORD");
        var target = new CombatDefense(20d, 0d, 42d, 999d, 999d);
        var accurate = Map.of("ACCURACY", 5d, "CRITICAL_RATE", 100d, "MELEE_DEFENSE_PENETRATION_RATE", 50d);
        var combat = CharacterCombat.calculate(0, 1, "adventurer", 1, accurate, List.of(),
                Map.of(1, sword.instance()), ignored -> sword.master());

        var rolled = combat.weapon(0).rollDamage(1d, 1d, target, () -> .5d);
        assertTrue(rolled.critical());
        assertEquals(BASE_ATTACK * 1.5d * .5d, rolled.damage(), 0.001);
        assertEquals(0d, combat.weapon(0).rollDamage(1d, 1d, target, () -> .8d).damage(), 0d);
        assertEquals(new CombatDefense(3.5d, 10d, 0d, 0d, 8d), combat.defense(0));
    }

    private void playerTick(long tick) {
        this.tick = tick;
        EventDispatcher.call(new PlayerTickEvent(player));
    }

    private void packet(ClientPacket packet) {
        MinecraftServer.getPacketListenerManager().processClientPacket(packet, player.getPlayerConnection());
    }

    private InstanceContainer createWorld() {
        var world = MinecraftServer.getInstanceManager().createInstanceContainer();
        worlds.add(world);
        world.loadChunk(ORIGIN).join();
        return world;
    }

    private LivingEntity target(EntityType type, double distance) {
        return target(type, ORIGIN.add(0, 0, distance));
    }

    private LivingEntity target(EntityType type, Pos position) {
        var mob = new LivingEntity(type);
        mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(TARGET_HP);
        mob.setHealth(TARGET_HP);
        mob.setNoGravity(true);
        mob.setInstance(instance, position).join();
        mob.addViewer(player);
        return mob;
    }

    private void advanceFlight(LivingEntity target) {
        for (int i = 0; i < 12; i++) {
            instance.scheduler().processTick();
            target.scheduler().processTick();
        }
    }

    private void equip(WeaponFixture... weapons) {
        var bar = new HashMap<Integer, CharacterState.Item>();
        var equipped = new HashMap<Integer, JsonObject>();
        var masters = new HashMap<String, JsonObject>();
        for (int i = 0; i < weapons.length; i++) {
            WeaponFixture weapon = weapons[i];
            bar.put(i + 1, weapon.item());
            equipped.put(i + 1, weapon.instance());
            masters.put(weapon.item().id(), weapon.master());
        }
        var stats = Map.of("ACCURACY", 10d, "CRITICAL_RATE", -10d);
        var combat = CharacterCombat.calculate(0, 1, "adventurer", 1, stats, List.of(), equipped, masters::get);
        session.character = new CharacterState(player.getUuid(), UUID.randomUUID(), "fixture", 1, 0, 1, 0,
                "adventurer", "fixture", 1, 0, 0, 0, 0, 0, false, stats, List.of(), bar, List.of(), List.of(),
                new CharacterHealth(30d, Map.of()), combat);
        session.character.apply(player, true);
    }

    private static WeaponFixture weapon(String tag, String icon) {
        UUID id = UUID.randomUUID();
        var master = JsonParser.parseString("""
                {"icon":"%s","equipment":{"slot":"WEAPON","tag":"%s","stats":[{"status":"ATTACK","value":12}]}}
                """.formatted(icon, tag)).getAsJsonObject();
        var instance = JsonParser.parseString("""
                {"equipmentInstanceId":"%s","itemId":"%s","durabilityMax":100,"durabilityValue":100,
                 "statRolls":[{"status":"ATTACK","min":12,"max":12,"sortOrder":0}]}
                """.formatted(id, tag)).getAsJsonObject();
        return new WeaponFixture(new CharacterState.Item(tag, tag, 1, ItemAppearance.from(master), id), master, instance);
    }

    private record WeaponFixture(CharacterState.Item item, JsonObject master, JsonObject instance) {}
    private record AppliedHit(Player player, LivingEntity target, float amount, boolean critical, boolean defeated) {}
}
