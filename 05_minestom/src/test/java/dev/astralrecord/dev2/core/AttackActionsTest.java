package dev.astralrecord.dev2.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.CombatDps;
import dev.astralrecord.dev2.feature.hud.StatusHud;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettings;
import dev.astralrecord.dev2.feature.skill.effect.SkillEffects;
import dev.astralrecord.dev2.feature.scripting.BundledAdventurerSkills;
import dev.astralrecord.dev2.feature.status.CharacterCombat;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import dev.astralrecord.dev2.feature.trainingdummy.TrainingDummies;
import dev.astralrecord.dev2.feature.world.Worlds;
import dev.astralrecord.dev2.shared.item.ItemAppearance;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.BinaryTagIO;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.entity.EntityAttackEvent;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.client.ClientPacket;
import net.minestom.server.network.packet.client.play.ClientAttackPacket;
import net.minestom.server.network.packet.client.play.ClientPunchPacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.world.DimensionType;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class AttackActionsTest {
    private static final Pos ORIGIN = new Pos(8.5, 70, 8.5);
    private static final float TARGET_HP = 300f;
    private static final double BASE_ATTACK = 21d;
    private final PlayerSessions sessions = new PlayerSessions();
    private final List<Entity> clicked = new ArrayList<>();
    private final List<Entity> assisted = new ArrayList<>();
    private final List<AppliedHit> hits = new ArrayList<>();
    private final List<InstanceContainer> worlds = new ArrayList<>();
    private InstanceContainer instance;
    private Player player;
    private AttackActions attacks;
    private PlayerSessions.Session session;
    private Entity npc;
    private long tick;
    private long nowMillis;
    private CombatDisplay combatDisplay;
    private Component actionBar = Component.empty();
    private Component casting = Component.empty();
    private Component tracking = Component.empty();

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Before
    public void join() throws Exception {
        MinecraftServer.init();
        instance = createWorld();
        attacks = new AttackActions(sessions, entity -> entity == npc, (ignored, target) -> assisted.add(target),
                MessageCatalog.load(Path.of("."), ""), this::confirmedHit);
        GameEvents.combat(attacks);
        MinecraftServer.getGlobalEventHandler().addListener(EntityAttackEvent.class,
                event -> clicked.add(event.getTarget()));
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) {}
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        player = new Player(connection, new GameProfile(UUID.randomUUID(), "fixture")) {
            @Override public long getAliveTicks() { return tick; }
            @Override public void sendActionBar(Component message) { actionBar = message; }
        };
        connection.setPlayer(player);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        player.setInstance(instance, ORIGIN).join();
        player.setGameMode(GameMode.ADVENTURE);
        session = sessions.begin(player);
        session.joining = false;
    }

    @Test
    public void countsEachConfirmedNormalAndSkillHitOnce() {
        var dps = combatDisplay(ServerResourcePack.Features.NONE);
        equip(weapon("SWORD", "IRON_SWORD"));
        var mob = target(EntityType.ZOMBIE, 2.5);
        var account = session.character.accountId();

        packet(new ClientAttackPacket(mob.getEntityId()));
        playerTick(0);
        mob.scheduler().processTick();
        assertEquals(1, hits.size());
        assertEquals(BASE_ATTACK / 10, dps.averageDps(player.getUuid(), account), 0.001);
        float afterNormal = mob.getHealth();

        var skill = new SkillEffects(ignored -> null, target -> target == mob, new SkillEffects.Resources() {
            @Override public void hit(Player attacker, LivingEntity target, float applied, double finalDamage,
                                      boolean critical, boolean defeated) {
                confirmedHit(attacker, target, applied, finalDamage, critical, defeated);
            }
        });
        var stats = Map.of("ATTACK", 4d, "ACCURACY", 100d, "CRITICAL_RATE", -10d);
        assertTrue(skill.executeActive(player, BundledAdventurerSkills.smash(), new JsonObject(), stats, Set.of(),
                ignored -> {}, ignored -> {}, () -> true, "", () -> true, false, ignored -> null).accepted());
        advanceFlight(mob);
        assertTrue(mob.getHealth() < afterNormal);
        assertEquals(2, hits.size());
        assertEquals((TARGET_HP - mob.getHealth()) / 10, dps.averageDps(player.getUuid(), account), 0.001);
    }

    @Test
    public void shieldOnlyHitDoesNotCountTowardsDps() {
        var dps = combatDisplay(ServerResourcePack.Features.NONE);
        equip(weapon("SWORD", "IRON_SWORD"));
        var mob = shieldedMob(100);

        packet(new ClientAttackPacket(mob.getEntityId()));
        playerTick(0);
        mob.scheduler().processTick();

        assertEquals(TARGET_HP, mob.currentHealth(), 0.001);
        assertEquals(List.of(new AppliedHit(player, mob, (float) BASE_ATTACK, 0d, false, false)), hits);
        assertEquals(0d, dps.averageDps(player.getUuid(), session.character.accountId()), 0.001);
    }

    @Test
    public void normalHitThatBreaksShieldStillLandsWithoutAddingDps() {
        var dps = combatDisplay(ServerResourcePack.Features.NONE);
        equip(weapon("SWORD", "IRON_SWORD"));
        var mob = shieldedMob(10);
        var landed = new ArrayList<Boolean>();
        attacks.prepareSkill((source, attack, slot, eye, active) ->
                new AttackActions.AttackSkill(null, (target, applied) -> landed.add(applied), false, Map.of()));

        packet(new ClientAttackPacket(mob.getEntityId()));
        playerTick(0);
        mob.scheduler().processTick();

        assertEquals(TARGET_HP - 11f, mob.currentHealth(), 0.001);
        assertEquals(List.of(new AppliedHit(player, mob, 21f, 0d, false, false)), hits);
        assertEquals(List.of(true), landed);
        assertEquals(0d, dps.averageDps(player.getUuid(), session.character.accountId()), 0d);
    }

    @Test
    public void skillHitThatBreaksShieldReportsAppliedDamageWithoutAddingDps() {
        var dps = combatDisplay(ServerResourcePack.Features.NONE);
        equip(weapon("SWORD", "IRON_SWORD"));
        var mob = shieldedMob(10);
        var skill = new SkillEffects(ignored -> null, target -> target == mob, new SkillEffects.Resources() {
            @Override public void hit(Player attacker, LivingEntity target, float applied, double finalDamage,
                                      boolean critical, boolean defeated) {
                confirmedHit(attacker, target, applied, finalDamage, critical, defeated);
            }
        });
        var params = new JsonObject();
        params.addProperty("damageRatio", 1d);
        var stats = Map.of("ATTACK", 21d, "STRENGTH", 0d, "ACCURACY", 100d, "CRITICAL_RATE", 0d);

        assertTrue(skill.executeActive(player, BundledAdventurerSkills.smash(), params, stats, Set.of(),
                ignored -> {}, ignored -> {}, () -> true, "", () -> true, false, ignored -> null).accepted());
        advanceFlight(mob);

        assertEquals(TARGET_HP - 11f, mob.currentHealth(), 0.001);
        assertEquals(List.of(new AppliedHit(player, mob, 21f, 0d, false, false)), hits);
        assertEquals(0d, dps.averageDps(player.getUuid(), session.character.accountId()), 0d);
    }

    @Test
    public void hitAtTrainingDummyHealthFloorAddsDpsWithoutDamageNumber() throws Exception {
        Path root = temporary.getRoot().toPath();
        var dummyWorlds = dummyWorlds(root.resolve("worlds"));
        var dummyWorld = dummyWorlds.instance(Worlds.FIRST_WORLD);
        player.setInstance(dummyWorld, ORIGIN).join();
        var dps = combatDisplay(ServerResourcePack.Features.NONE);
        equip(weapon("SWORD", "IRON_SWORD"));
        Path data = Files.createDirectory(root.resolve("data"));
        Files.writeString(data.resolve("training-dummies.yml"), """
                dummies:
                - id: target
                  world: starlit_nox
                  x: 8.5
                  y: 70
                  z: 11
                """);
        var messages = MessageCatalog.load(Path.of("."), "dummy");
        try (var dummies = new TrainingDummies(root, dummyWorlds, messages, ignored -> false, (source, run) -> {})) {
            var dummy = (LivingEntity) dummyWorld.getEntities().stream().filter(dummies::isDummy).findFirst().orElseThrow();
            dummies.hit(dummy, Double.MAX_VALUE);
            assertEquals(1d, dummies.vitals(dummy).current(), 0d);
            var landed = new ArrayList<Boolean>();
            var dummyAttacks = new AttackActions(sessions, ignored -> false, (source, target) -> {},
                    messages, dummies, this::confirmedHit);
            dummyAttacks.prepareSkill((source, attack, slot, eye, active) -> new AttackActions.AttackSkill(null,
                    (target, applied) -> landed.add(applied), false, Map.of("FIXED_HEALTH_DAMAGE", 29d)));

            dummyAttacks.attackEntity(player, dummy);
            dummyAttacks.tick(player);
            dummy.scheduler().processTick();
            player.scheduler().processTick();
            combatDisplay.tick(player);

            assertEquals(1d, dummies.vitals(dummy).current(), 0d);
            assertEquals(List.of(new AppliedHit(player, dummy, 0f, 50d, false, false)), hits);
            assertEquals(List.of(false), landed);
            assertEquals(5d, dps.averageDps(player.getUuid(), session.character.accountId()), 0d);
            assertTrue(plain(actionBar).endsWith("〚DPS 5/s〛"));
            assertFalse(dummyWorld.getEntities().stream().anyMatch(entity -> entity.getEntityType() == EntityType.TEXT_DISPLAY));
        }
    }

    @Test
    public void countsFullFinalDamageForAnOverkill() {
        var dps = combatDisplay(ServerResourcePack.Features.NONE);
        equip(weapon("SWORD", "IRON_SWORD"));
        var mob = target(EntityType.ZOMBIE, 2.5);
        mob.setHealth(10f);
        MinecraftServer.getGlobalEventHandler().addListener(EntityDamageEvent.class, event -> {
            if (event.getEntity() == mob) event.getDamage().setAmount(100f);
        });

        packet(new ClientAttackPacket(mob.getEntityId()));
        playerTick(0);
        mob.scheduler().processTick();

        assertEquals(List.of(new AppliedHit(player, mob, 10f, 100d, false, true)), hits);
        assertEquals(10d, dps.averageDps(player.getUuid(), session.character.accountId()), 0.001);
    }

    @Test
    public void equippedSkillHudKeepsItsReadinessWhileAnInventoryIsOpen() {
        var menu = new net.minestom.server.inventory.Inventory(
                net.minestom.server.inventory.InventoryType.CHEST_1_ROW, Component.text("Menu"));
        assertTrue(SkillActions.canPreviewEquippedSkill(player, false, true));
        assertTrue(player.openInventory(menu));
        assertSame(menu, player.getOpenInventory());
        assertTrue(SkillActions.canPreviewEquippedSkill(player, false, true));
        assertFalse(SkillActions.canPreviewEquippedSkill(player, true, true));
        assertFalse(SkillActions.canPreviewEquippedSkill(player, false, false));
    }

    @Test
    public void drawsDpsAndRefreshesImmediatelyOnSettingsAndCastChanges() throws Exception {
        combatDisplay(new ServerResourcePack.Features(false, false, false, 0, true, false));
        equip(weapon("SWORD", "IRON_SWORD"));
        var settings = new PlayerSettings(player.getUuid(), new JsonArray());
        player.setTag(PlayerSettings.TAG, settings);
        combatDisplay.tick(player);
        assertTrue(plain(actionBar).endsWith("  〚DPS 0/s〛"));

        var mob = target(EntityType.ZOMBIE, 2.5);
        confirmedHit(player, mob, 125.6f, 125.6d, false, false);
        tick = 10;
        combatDisplay.tick(player);
        assertTrue(plain(actionBar).endsWith("  〚DPS 12.6/s〛"));

        settings.edit(Map.of(PlayerSettingKey.COMBAT_DPS_DISPLAY, "OFF"));
        combatDisplay.tick(player);
        assertFalse(plain(actionBar).contains("DPS"));

        settings.edit(Map.of(PlayerSettingKey.COMBAT_DPS_DISPLAY, "ON"));
        casting = Component.text("詠唱中");
        combatDisplay.tick(player);
        assertEquals(casting, actionBar);

        casting = Component.empty();
        session.guiPackReady = true;
        new ServerResourcePack(com.google.gson.JsonParser.parseString("""
                {"url":"https://example.invalid/pack.zip","sha1":"0000000000000000000000000000000000000000","gui_theme":false}
                """).getAsJsonObject()).markApplied(player, true);
        combatDisplay.tick(player);
        assertTrue(plain(actionBar).endsWith("[DPS 12.6/s]"));
        var dps = actionBar.children().getLast();
        assertEquals(NamedTextColor.GRAY, dps.color());
        assertEquals(NamedTextColor.WHITE, dps.children().get(0).color());
        assertEquals(NamedTextColor.GOLD, dps.children().get(1).color());
        assertEquals("astralrecord:gameplay_hud_details", dps.font().asString());

        nowMillis = 10_001;
        tick = 20;
        combatDisplay.tick(player);
        assertTrue(plain(actionBar).endsWith("[DPS 0/s]"));
    }

    @Test
    public void questTrackingDoesNotInheritDpsFontWithProfileHud() throws Exception {
        combatDisplay(new ServerResourcePack.Features(false, false, false, 0, true, false));
        equip(weapon("SWORD", "IRON_SWORD"));
        session.guiPackReady = true;
        new ServerResourcePack(com.google.gson.JsonParser.parseString("""
                {"url":"https://example.invalid/pack.zip","sha1":"0000000000000000000000000000000000000000","gui_theme":false}
                """).getAsJsonObject()).markApplied(player, true);
        var settings = new PlayerSettings(player.getUuid(), new JsonArray());
        settings.edit(Map.of(PlayerSettingKey.COMBAT_DPS_DISPLAY, "ON", PlayerSettingKey.QUEST_HUD_DISPLAY, "ON"));
        player.setTag(PlayerSettings.TAG, settings);
        tracking = Component.text("村長の依頼").append(Component.text(" グラスボアを倒す"));

        combatDisplay.tick(player);

        var fonts = new HashMap<String, Key>();
        collectFonts(actionBar, null, fonts);
        assertEquals(Key.key("astralrecord", "gameplay_hud_details"), fonts.get("DPS "));
        assertTrue(fonts.containsKey("村長の依頼"));
        assertNull(fonts.get("村長の依頼"));
        assertTrue(fonts.containsKey(" グラスボアを倒す"));
        assertNull(fonts.get(" グラスボアを倒す"));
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

        assertEquals(List.of(new AppliedHit(player, mob, 3f, 3d, false, false),
                new AppliedHit(player, mob, 2f, 3d, false, true)), hits);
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

    @Test public void inheritedFireAndIceAddOnlyTheirIncreaseToTheNeutralBowDamage() {
        var bow = weapon("BOW", "BOW");
        var statuses = Map.of("ACCURACY", 100d, "CRITICAL_RATE", 0d, "NONE_DAMAGE_INCREASE", 50d,
                "FIRE_DAMAGE_INCREASE", 40d, "ICE_DAMAGE_INCREASE", 20d);
        var combat = CharacterCombat.calculate(0, 1, "adventurer", 1, statuses, List.of(),
                Map.of(1, bow.instance()), ignored -> bow.master());
        var wielded = combat.weapon(0);
        var resistances = Map.of("NONE_RESISTANCE", 40d, "FIRE_RESISTANCE", 25d, "ICE_RESISTANCE", 50d);
        var elements = Set.of("FIRE", "ICE");
        // 1.5 * 0.6 + 0.4 * 0.75 + 0.2 * 0.5 = 1.3; neutral base is applied only once.
        assertEquals(BASE_ATTACK * 1.3d, wielded.rollDamageWithInheritedElements(1d, 1d, CombatDefense.NONE,
                0d, elements, resistances, Map.of(), () -> .5d).damage(), .001);
        // Non-inherited paths retain their existing element behavior.
        assertEquals(BASE_ATTACK * .825d, wielded.rollDamage(1d, 1d, CombatDefense.NONE,
                0d, elements, resistances, Map.of(), () -> .5d).damage(), .001);
        assertEquals(BASE_ATTACK * .9d, wielded.rollDamageWithInheritedElements(1d, 1d, CombatDefense.NONE,
                0d, elements, resistances, Map.of("FIRE_DAMAGE_INCREASE", -100d, "ICE_DAMAGE_INCREASE", -100d),
                () -> .5d).damage(), .001);
    }

    private void playerTick(long tick) {
        this.tick = tick;
        EventDispatcher.call(new PlayerTickEvent(player));
    }

    private CombatDps combatDisplay(ServerResourcePack.Features features) {
        var dps = new CombatDps(() -> nowMillis);
        var hud = new CombatDisplay.ResourceHud(features, ignored -> Component.empty(), (player, session) -> Component.empty(),
                (player, session, character, details) -> StatusHud.render(new StatusHud.Gauge(20, 20), null, null,
                        null, details, false, player.getAliveTicks()), ignored -> casting);
        combatDisplay = new CombatDisplay(sessions, ignored -> tracking, hud, dps);
        return dps;
    }

    private void confirmedHit(Player attacker, LivingEntity target, float applied, double finalDamage,
                              boolean critical, boolean defeated) {
        hits.add(new AppliedHit(attacker, target, applied, finalDamage, critical, defeated));
        if (combatDisplay != null) combatDisplay.hit(attacker, target, applied, finalDamage, critical);
    }

    private static void collectFonts(Component component, Key inherited, Map<String, Key> fonts) {
        Key effective = component.font() == null ? inherited : component.font();
        if (component instanceof TextComponent text) fonts.put(text.content(), effective);
        for (var child : component.children()) collectFonts(child, effective, fonts);
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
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

    private Worlds dummyWorlds(Path root) throws Exception {
        var bootstrap = new JsonObject();
        var spawns = new JsonArray();
        for (String id : Worlds.availableWorlds(root)) {
            Path folder = Files.createDirectories(root.resolve(id));
            BinaryTagIO.writer().write(CompoundBinaryTag.empty(), folder.resolve("level.dat"), BinaryTagIO.Compression.GZIP);
            var writer = MinecraftServer.getInstanceManager().createInstanceContainer(new AnvilLoader(folder, DimensionType.OVERWORLD.key()));
            try {
                var chunk = writer.loadChunk(ORIGIN).join();
                writer.setBlock(8, 69, 8, Block.STONE);
                writer.saveChunkToStorage(chunk).join();
            } finally {
                writer.unloadChunk(0, 0);
                MinecraftServer.getInstanceManager().unregisterInstance(writer);
            }
            var spawn = new JsonObject();
            spawn.addProperty("id", id);
            spawn.addProperty("x", ORIGIN.x());
            spawn.addProperty("y", ORIGIN.y());
            spawn.addProperty("z", ORIGIN.z());
            spawn.addProperty("yaw", 0);
            spawn.addProperty("pitch", 0);
            spawns.add(spawn);
        }
        bootstrap.add("worlds", spawns);
        bootstrap.add("npcs", new JsonArray());
        var loaded = new Worlds(root, bootstrap);
        loaded.names().forEach(id -> worlds.add(loaded.instance(id)));
        return loaded;
    }

    private CombatMob shieldedMob(int shield) {
        var definition = JsonParser.parseString("""
                {"id":"shielded","category":"BOSS","entityType":"ZOMBIE","name":"Shielded","level":1,
                 "baseStats":[{"status":"MAX_HEALTH","value":300},{"status":"MAX_SHIELD","value":%d}]}
                """.formatted(shield)).getAsJsonObject();
        var at = ORIGIN.add(0, 0, 2.5);
        var mob = CombatMob.challenge(definition, 1, at, attacker -> attacker == player,
                ignored -> CombatDefense.NONE, null, 1, 1, 0, 0);
        mob.setNoGravity(true);
        mob.setInstance(instance, at).join();
        mob.addViewer(player);
        return mob;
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
    private record AppliedHit(Player player, LivingEntity target, float amount, double finalDamage,
                              boolean critical, boolean defeated) {}
}
