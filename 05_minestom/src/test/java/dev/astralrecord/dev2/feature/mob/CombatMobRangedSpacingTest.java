package dev.astralrecord.dev2.feature.mob;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.NormalAttack;
import dev.astralrecord.dev2.feature.combat.CombatLog;
import dev.astralrecord.dev2.feature.skill.effect.SkillConditions;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.Test;

public final class CombatMobRangedSpacingTest {
    @Test public void archerRetreatsAndThenHoldsAtRange() { checkRetreat(NormalAttack.Kind.RANGED); }

    @Test public void mageRetreatsAndThenHoldsAtRange() { checkRetreat(NormalAttack.Kind.MAGIC); }

    @Test public void rangedAndMagicMobsRetreatEvenWhenExactlyOverlappingTarget() {
        for (var kind : List.of(NormalAttack.Kind.RANGED, NormalAttack.Kind.MAGIC)) {
            try (var fixture = new Fixture(kind, 5.5, 2.5, null, 0)) {
                fixture.tick(0, 10);
                var first = fixture.mob.getPosition();
                assertTrue("旧版同様、完全に重なった直後は東へ退避する: " + kind + " at " + first,
                        first.x() - fixture.origin.x() > .1);
                fixture.tick(10, 55);
                var at = fixture.mob.getPosition();
                assertEquals("設定された間合いに達する", 2.5,
                        Math.hypot(at.x() - fixture.origin.x(), at.z() - fixture.origin.z()), .4);
                fixture.tick(55, 95);
                var later = fixture.mob.getPosition();
                assertEquals("横移動後も間合いを保つ", 2.5,
                        Math.hypot(later.x() - fixture.origin.x(), later.z() - fixture.origin.z()), .4);
            }
        }
    }

    @Test public void rangedMobMovesSidewaysWithinItsPreferredRange() {
        try (var fixture = new Fixture(NormalAttack.Kind.RANGED, 7, 4, null, 4)) {
            double maxLateral = 0;
            for (int tick = 0; tick < 55; tick++) {
                fixture.tick(tick, tick + 1);
                maxLateral = Math.max(maxLateral, Math.abs(fixture.mob.getPosition().z() - fixture.origin.z()));
            }
            var pos = fixture.mob.getPosition();
            var target = fixture.target.getPosition();
            assertTrue("旧Paperのように適正射程で横移動する", maxLateral > .12);
            assertEquals("退避や追跡と異なり間合いはほぼ維持する", 4,
                    Math.hypot(pos.x() - target.x(), pos.z() - target.z()), .40);
        }
    }

    @Test public void archerKeepsItsDistanceFromARegisteredCombatPet() {
        try (var fixture = new Fixture(NormalAttack.Kind.RANGED, 5.5, 2.5, null, 8)) {
            var pet = new net.minestom.server.entity.LivingEntity(EntityType.WOLF);
            pet.setInstance(fixture.world, fixture.origin.add(1, 0, 0)).join();
            fixture.world.setTag(CombatMob.PREVIEW_PET_WORLD, true);
            pet.setTag(CombatMob.PREVIEW_PET_TARGET, new CombatMob.PreviewPetTarget() {
                @Override public Player owner() { return fixture.target; }
                @Override public CombatDefense defense() { return CombatDefense.NONE; }
                @Override public void hit(CombatMob source, double damage) { }
            });
            try {
                fixture.mob.setTarget(pet);
                fixture.tick(0, 40);
                org.junit.Assert.assertSame(pet, fixture.mob.getTarget());
                assertEquals("spacing from a combat pet", 2.5,
                        Math.hypot(fixture.mob.getPosition().x() - pet.getPosition().x(),
                                fixture.mob.getPosition().z() - pet.getPosition().z()), .4);
            } finally {
                pet.remove();
            }
        }
    }

    @Test public void lateralMovementDoesNotDriveTheMobOffANarrowWalkway() {
        try (var fixture = new Fixture(NormalAttack.Kind.RANGED, 7, 4, null, 4)) {
            for (int x = 1; x <= 23; x++) {
                for (int z = 5; z <= 11; z++) {
                    if (z != fixture.origin.blockZ()) fixture.world.setBlock(x, 69, z, Block.AIR);
                }
            }
            for (int tick = 0; tick < 150; tick++) {
                fixture.tick(tick, tick + 1);
                assertTrue("横移動で足場から落ちない: " + fixture.mob.getPosition(), fixture.mob.getPosition().y() >= 69.99);
            }
        }
    }

    @Test public void meleeDoesNotRetreatWhenTargetIsClose() {
        try (var fixture = new Fixture(NormalAttack.Kind.MELEE, 1.6, 1)) {
            fixture.tick(0, 40);
            assertEquals(fixture.origin.x(), fixture.mob.getPosition().x(), .01);
        }
    }

    @Test public void attackReachDoesNotBecomeRetreatDistance() {
        try (var fixture = new Fixture(NormalAttack.Kind.RANGED, 5.5, 2.5, null, 2.5)) {
            fixture.tick(0, 40);
            var at = fixture.mob.getPosition();
            assertEquals("攻撃は届くが後退不要", 2.5,
                    Math.hypot(at.x() - fixture.target.getPosition().x(), at.z() - fixture.target.getPosition().z()), .4);
        }
        try (var fixture = new Fixture(NormalAttack.Kind.MAGIC, 5.5, 2.5, null, 1)) {
            fixture.tick(0, 40);
            var at = fixture.mob.getPosition();
            assertEquals("最大射程まで逃げず、設定された間合いを取る", 2.5,
                    Math.hypot(at.x() - fixture.target.getPosition().x(), at.z() - fixture.target.getPosition().z()), .4);
        }
    }

    @Test public void archerWaitsBetweenPreferredAndActivationRanges() {
        // Wall Archer: preferred 10, active bow 14, with no timed normal attack.
        try (var fixture = new Fixture(NormalAttack.Kind.RANGED, 10, 10,
                new MobBowSkill(14, 48, 16, 1, 1.25, .20), 12)) {
            fixture.tick(0, 47);
            assertEquals("詠唱後のクールタイム中も発動範囲内なら詰めない",
                    fixture.origin.x(), fixture.mob.getPosition().x(), .05);
        }
    }

    @Test public void witchChargesBeforeSendingTheProjectileCue() {
        try (var fixture = new Fixture(NormalAttack.Kind.MAGIC, 8, 8, null, 6, new MobHexSkill(14, 48, 20))) {
            fixture.tick(0, 19);
            assertEquals(0, fixture.witchThrows());
            fixture.tick(19, 23);
            assertEquals(1, fixture.witchThrows());
            fixture.tick(23, 44);
            assertEquals(1, fixture.witchThrows());
        }
    }

    @Test public void fieldMobOverheadShowsTheRightCastNameAndClearsOnRelease() {
        for (boolean hex : List.of(false, true)) {
            try (var fixture = hex
                    ? new Fixture(NormalAttack.Kind.MAGIC, 8, 8, null, 6, new MobHexSkill(14, 48, 20))
                    : new Fixture(NormalAttack.Kind.RANGED, 8, 8, new MobBowSkill(14, 48, 20, 1, 1.25, .2), 6)) {
                fixture.tick(0, 10);
                var label = (net.minestom.server.entity.metadata.display.TextDisplayMeta)
                        fixture.mob.getPassengers().iterator().next().getEntityMeta();
                var plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();
                String text = plain.serialize(label.getText());
                assertTrue(text, text.contains("CAST [||||||||||||] " + (hex ? "呪灯弾" : "狙いを定める")));
                fixture.tick(10, 23);
                org.junit.Assert.assertFalse(plain.serialize(label.getText()).contains("CAST"));
            }
        }
    }

    @Test public void witchHexFromNativeCastDealsDamageOnceOrStopsAtWall() {
        for (boolean wall : List.of(false, true)) {
            try (var fixture = new Fixture(NormalAttack.Kind.MAGIC, 8, 8, null, 6, new MobHexSkill(14, 48, 20))) {
                float health = fixture.target.getHealth();
                fixture.tick(0, 23);
                assertEquals(1, fixture.witchThrows());
                if (wall) fixture.world.setBlock(9, 71, 8, Block.STONE);
                fixture.processFlight(18);
                float after = fixture.target.getHealth();
                if (wall) assertEquals(health, after, 0f);
                else assertTrue("呪灯弾の実ダメージ", after < health);
                assertEquals(1, fixture.hexImpacts());
                fixture.processFlight(12);
                assertEquals(after, fixture.target.getHealth(), 0f);
                assertEquals(1, fixture.hexImpacts());
            }
        }
    }

    @Test public void witchHexDoesNotTurnWhenTargetDodgesTheFlightLine() {
        try (var fixture = new Fixture(NormalAttack.Kind.MAGIC, 8, 8, null, 6, new MobHexSkill(14, 48, 20))) {
            float health = fixture.target.getHealth();
            fixture.tick(0, 23);
            assertEquals(1, fixture.witchThrows());
            fixture.target.teleport(fixture.target.getPosition().add(0, 0, 2)).join();
            fixture.processFlight(30);
            assertEquals(health, fixture.target.getHealth(), 0f);
            assertEquals(0, fixture.hexImpacts());
        }
    }

    @Test public void onlyAnActiveCombatPetInterceptsFieldProjectiles() {
        for (boolean hex : List.of(false, true)) {
            for (boolean registered : List.of(false, true)) {
                try (var fixture = hex
                        ? new Fixture(NormalAttack.Kind.MAGIC, 8, 8, null, 6, new MobHexSkill(14, 48, 20))
                        : new Fixture(NormalAttack.Kind.RANGED, 8, 8, new MobBowSkill(14, 48, 20, 1, 1.25, .2), 6)) {
                    float health = fixture.target.getHealth();
                    fixture.tick(0, 23);
                    // 出現で主対象を変更せず、すでに飛んでいる弾の通り道に出る。
                    var pet = new net.minestom.server.entity.LivingEntity(EntityType.WOLF);
                    pet.setInstance(fixture.world, fixture.origin.add(3, .9, 0)).join();
                    var hits = new java.util.concurrent.atomic.AtomicInteger();
                    fixture.world.setTag(CombatMob.PREVIEW_PET_WORLD, true);
                    if (registered) pet.setTag(CombatMob.PREVIEW_PET_TARGET, new CombatMob.PreviewPetTarget() {
                        @Override public Player owner() { return fixture.target; }
                        @Override public CombatDefense defense() { return CombatDefense.NONE; }
                        @Override public void hit(CombatMob source, double damage) {
                            assertTrue(damage > 0);
                            hits.incrementAndGet();
                        }
                    });
                    try {
                        for (int tick = 0; tick < 30; tick++) {
                            fixture.processFlight(1);
                            pet.scheduler().processTick();
                        }
                        assertEquals("飛翔物は有効な戦闘ペットを素通りしない: hex=" + hex,
                                registered ? 1 : 0, hits.get());
                        if (registered) assertEquals(health, fixture.target.getHealth(), 0f);
                        else assertTrue(fixture.target.getHealth() < health);
                    } finally {
                        pet.remove();
                    }
                }
            }
        }
    }

    @Test public void rangedFieldMobsAimAtALiveRegisteredCombatPet() {
        for (String ability : List.of("arrow", "hex", "ember")) {
            boolean hex = ability.equals("hex");
            boolean ember = ability.equals("ember");
            var bow = ability.equals("arrow") ? new MobBowSkill(14, 48, 20, 1, 1.25, .2) : null;
            try (var fixture = new Fixture(bow != null ? NormalAttack.Kind.RANGED : NormalAttack.Kind.MAGIC,
                    8, 8, bow, 8, hex ? new MobHexSkill(14, 48, 20) : null,
                    ember ? java.util.Map.of() : null)) {
                var pet = new net.minestom.server.entity.LivingEntity(EntityType.WOLF);
                pet.setInstance(fixture.world, fixture.origin.add(4, 0, 0)).join();
                var hits = new java.util.concurrent.atomic.AtomicInteger();
                fixture.world.setTag(CombatMob.PREVIEW_PET_WORLD, true);
                pet.setTag(CombatMob.PREVIEW_PET_TARGET, new CombatMob.PreviewPetTarget() {
                    @Override public Player owner() { return fixture.target; }
                    @Override public CombatDefense defense() { return CombatDefense.NONE; }
                    @Override public void hit(CombatMob source, double damage) {
                        assertTrue(damage > 0);
                        hits.incrementAndGet();
                    }
                });
                try {
                    fixture.mob.setTarget(pet);
                    fixture.tick(0, 23);
                    org.junit.Assert.assertSame(pet, fixture.mob.getTarget());
                    long atRelease = bow == null ? fixture.witchThrows() : fixture.arrowShots();
                    assertEquals(ability + " cast", 1L, atRelease);
                    float health = fixture.target.getHealth();
                    for (int tick = 0; tick < 25; tick++) {
                        fixture.processFlight(1);
                        pet.scheduler().processTick();
                    }
                    assertEquals(ability + " hit", 1, hits.get());
                    assertEquals("後ろにいる飼い主には当たらない", health, fixture.target.getHealth(), 0f);
                } finally { pet.remove(); }
            }
        }
    }

    @Test public void rangedChargeIsCancelledIfThePetsOwnerStopsBeingEligible() {
        var bow = new MobBowSkill(14, 48, 20, 1, 1.25, .2);
        try (var fixture = new Fixture(NormalAttack.Kind.RANGED, 8, 8, bow, 8)) {
            var pet = new net.minestom.server.entity.LivingEntity(EntityType.WOLF);
            pet.setInstance(fixture.world, fixture.origin.add(4, 0, 0)).join();
            fixture.world.setTag(CombatMob.PREVIEW_PET_WORLD, true);
            pet.setTag(CombatMob.PREVIEW_PET_TARGET, new CombatMob.PreviewPetTarget() {
                @Override public Player owner() { return fixture.target; }
                @Override public CombatDefense defense() { return CombatDefense.NONE; }
                @Override public void hit(CombatMob source, double damage) { org.junit.Assert.fail("invalid owner"); }
            });
            try {
                fixture.mob.setTarget(pet);
                fixture.tick(0, 10);
                var overhead = (net.minestom.server.entity.metadata.display.TextDisplayMeta)
                        fixture.mob.getPassengers().iterator().next().getEntityMeta();
                var plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();
                assertTrue(plain.serialize(overhead.getText()).contains("狙いを定める"));
                fixture.target.setGameMode(GameMode.SPECTATOR);
                fixture.tick(10, 27);
                org.junit.Assert.assertFalse(plain.serialize(overhead.getText()).contains("CAST"));
                assertEquals(0L, fixture.arrowShots());
            } finally { pet.remove(); }
        }
    }

    @Test public void emberFromMasterCastsOnceAndOnlyAppliesConditionsOnEffectiveImpact() throws Exception {
        for (String mode : List.of("hit", "wall", "blocked", "shield")) {
            try (var fixture = new Fixture(NormalAttack.Kind.MAGIC, 12, 12, null, 6, null, java.util.Map.of())) {
                float health = fixture.target.getHealth();
                fixture.tick(0, 11);
                assertEquals(0, fixture.witchThrows());
                var text = (net.minestom.server.entity.metadata.display.TextDisplayMeta)
                        fixture.mob.getPassengers().iterator().next().getEntityMeta();
                assertTrue(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                        .serialize(text.getText()).contains("灼氷弾"));
                fixture.tick(11, 15);
                assertEquals(1, fixture.witchThrows());
                if ("wall".equals(mode)) fixture.world.setBlock(9, 71, 8, Block.STONE);
                var outcomes = new java.util.concurrent.atomic.AtomicInteger();
                var events = MinecraftServer.getGlobalEventHandler();
                var listener = net.minestom.server.event.EventListener.builder(
                        net.minestom.server.event.entity.EntityDamageEvent.class).handler(event -> {
                    if (event.getEntity() != fixture.target) return;
                    outcomes.incrementAndGet();
                    if ("blocked".equals(mode) || "shield".equals(mode)) {
                        if ("shield".equals(mode)) event.getDamage().setTag(CombatLog.ABSORBED, 4d);
                        event.setCancelled(true);
                    }
                }).build();
                events.addListener(listener);
                try {
                    fixture.processFlight(24);
                    assertEquals(mode, "wall".equals(mode) ? 0 : 1, outcomes.get());
                    assertEquals(mode, "hit".equals(mode) ? 84.25 : health, fixture.target.getHealth(), .01);
                    boolean effective = "hit".equals(mode) || "shield".equals(mode);
                    assertEquals(mode, effective, SkillConditions.has(fixture.target, SkillConditions.Type.FROZEN));
                    assertEquals(mode, effective, SkillConditions.has(fixture.target, SkillConditions.Type.BURNING));
                } finally { events.removeListener(listener); }
            }
        }
    }

    @Test public void emberUsesFireResistanceAndIndependentFrozenResistance() {
        try (var fixture = new Fixture(NormalAttack.Kind.MAGIC, 12, 12, null, 6, null,
                java.util.Map.of("FIRE_RESISTANCE", 75d, "FROZEN_RESISTANCE", 100d))) {
            fixture.tick(0, 15);
            fixture.processFlight(24);
            assertEquals(96.0625, fixture.target.getHealth(), .01);
            org.junit.Assert.assertFalse(SkillConditions.has(fixture.target, SkillConditions.Type.FROZEN));
            assertTrue(SkillConditions.has(fixture.target, SkillConditions.Type.BURNING));
        }
    }

    @Test public void naturalEvasionReportsOnlyMissedMobAttacksAgainstPlayers() {
        try (var fixture = new Fixture(NormalAttack.Kind.MELEE, 1.6, 1)) {
            var reports = new java.util.ArrayList<CombatMob.AttackEvaded>();
            var listener = net.minestom.server.event.EventListener.builder(CombatMob.AttackEvaded.class)
                    .handler(reports::add).build();
            var events = MinecraftServer.getGlobalEventHandler();
            events.addListener(listener);
            try {
                var defense = new CombatDefense(80, 0, 0, 0, 0);
                var log = dev.astralrecord.dev2.feature.combat.CombatLog.UNKNOWN;
                org.junit.Assert.assertFalse(fixture.mob.attackEvaded(fixture.target, defense, 100, 19.99, log));
                assertTrue(fixture.mob.attackEvaded(fixture.mob, defense, 100, 20, log));
                assertTrue(reports.isEmpty());
                assertTrue(fixture.mob.attackEvaded(fixture.target, defense, 100, 20, log));
                assertEquals(List.of(new CombatMob.AttackEvaded(fixture.target, fixture.mob)), reports);
            } finally {
                events.removeListener(listener);
            }
        }
    }

    @Test public void onlyARegisteredPreviewPetParticipatesInFieldAggroSelection() {
        try (var fixture = new Fixture(NormalAttack.Kind.MELEE, 1.6, 4)) {
            var companion = new net.minestom.server.entity.LivingEntity(EntityType.WOLF);
            companion.setInstance(fixture.world, fixture.origin.add(1, 0, 0)).join();
            try {
                fixture.mob.setTarget(null);
                fixture.tick(0, 10);
                org.junit.Assert.assertSame(fixture.target, fixture.mob.getTarget());
                fixture.world.setTag(CombatMob.PREVIEW_PET_WORLD, true);
                companion.setTag(CombatMob.PREVIEW_PET_TARGET, new CombatMob.PreviewPetTarget() {
                    @Override public Player owner() { return fixture.target; }
                    @Override public CombatDefense defense() { return CombatDefense.NONE; }
                    @Override public void hit(CombatMob source, double damage) {}
                });
                fixture.mob.setTarget(null);
                fixture.tick(10, 20);
                org.junit.Assert.assertSame(companion, fixture.mob.getTarget());
                companion.removeTag(CombatMob.PREVIEW_PET_TARGET);
                fixture.tick(20, 30);
                org.junit.Assert.assertSame(fixture.target, fixture.mob.getTarget());
            } finally { companion.remove(); }
        }
    }

    private static void checkRetreat(NormalAttack.Kind kind) {
        try (var fixture = new Fixture(kind, 5.5, 1)) {
            fixture.tick(0, 40);
            var retreat = fixture.mob.getPosition();
            double separation = Math.hypot(fixture.target.getPosition().x() - retreat.x(),
                    fixture.target.getPosition().z() - retreat.z());
            assertTrue("射程内の近すぎる相手から間合いを取る: " + separation, separation >= 5.0);
            assertTrue("射程を超えて後退しない: " + separation, separation <= 5.5);
            fixture.tick(40, 80);
            var at = fixture.mob.getPosition();
            assertEquals("横移動しても間合いを保つ", 5.5,
                    Math.hypot(at.x() - fixture.target.getPosition().x(), at.z() - fixture.target.getPosition().z()), .4);
        }
    }

    private static final class Fixture implements AutoCloseable {
        final Pos origin = new Pos(6.5, 70, 8.5);
        final Instance world;
        final Player target;
        final CombatMob mob;
        final long now = System.currentTimeMillis();
        final java.util.List<SendablePacket> packets = new java.util.ArrayList<>();

        Fixture(NormalAttack.Kind kind, double range, double targetX) {
            this(kind, range, range, null, targetX);
        }

        Fixture(NormalAttack.Kind kind, double range, double preferredRange, MobBowSkill bow, double targetX) {
            this(kind, range, preferredRange, bow, targetX, null);
        }

        Fixture(NormalAttack.Kind kind, double range, double preferredRange, MobBowSkill bow, double targetX,
                MobHexSkill hex) {
            this(kind, range, preferredRange, bow, targetX, hex, null);
        }

        Fixture(NormalAttack.Kind kind, double range, double preferredRange, MobBowSkill bow, double targetX,
                MobHexSkill hex, java.util.Map<String, Double> emberDefense) {
            MinecraftServer.init();
            world = MinecraftServer.getInstanceManager().createInstanceContainer();
            world.loadChunk(origin).join();
            world.loadChunk(origin.add(16, 0, 0)).join();
            for (int x = 1; x <= 23; x++) {
                for (int z = 5; z <= 11; z++) {
                    world.setBlock(x, 69, z, Block.GRASS_BLOCK);
                }
            }
            var connection = new PlayerConnection() {
                @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
                @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
            };
            target = new Player(connection, new GameProfile(UUID.randomUUID(), "fixture"));
            connection.setPlayer(target);
            connection.setClientState(ConnectionState.PLAY);
            connection.setServerState(ConnectionState.PLAY);
            target.setInstance(world, origin.add(targetX, 0, 0)).join();
            target.setGameMode(GameMode.ADVENTURE);
            var definition = new MobMaster.Definition("fixture", 1, EntityType.PIG, Component.text("fixture"), 20,
                    CombatDefense.NONE, new MobMaster.Behavior(14, 18, 18, false, 100),
                    new MobMaster.Offense(kind, hex == null && bow == null ? 0 : 4, 100, 0, 1, range, 0, preferredRange),
                    java.util.Map.of(), "fixture", bow, hex);
            var field = new MobMaster.FieldDefinition(definition, "ENEMY", 0, new JsonObject(),
                    new MobMaster.FieldDrops(List.of(), null, 0, 0), null, false);
            if (emberDefense == null) {
                mob = new CombatMob(field, origin, ignored -> true, ignored -> CombatDefense.NONE);
            } else {
                target.getAttribute(net.minestom.server.entity.attribute.Attribute.MAX_HEALTH).setBaseValue(100);
                target.setHealth(100);
                // Same master shape as the Savanna Witch. Accuracy and proc rates are fixed for reproducible tests.
                var master = com.google.gson.JsonParser.parseString("""
                        {"id":"ember_fixture","category":"ENEMY","entityType":"WITCH",
                         "baseStats":[{"status":"MAGIC_ATTACK","value":20},{"status":"ATTACK","value":0},
                                      {"status":"ACCURACY","value":100},{"status":"CRITICAL_RATE","value":0}],
                         "ai":{"targeting":{"aggroRange":24,"deaggroRange":32,"leashRange":34},
                               "combat":{"style":"MAGIC","preferredRange":12,"skills":[
                         {"id":"mob_savanna_witch_ember_bolt","activationRange":16,"cooldownTicks":48,
                          "castTimeTicks":12,"params":{"frozenChance":100,"burningChance":100}}]}}}
                        """).getAsJsonObject();
                try {
                    var parsed = MobMaster.lowestLevel("ember_fixture", path -> switch (path) {
                        case "master-data/health" -> FieldMobFixture.health(1);
                        case "Mob/ember_fixture" -> master;
                        default -> throw new AssertionError(path);
                    });
                    mob = new CombatMob(parsed, origin, ignored -> true, ignored -> CombatDefense.NONE,
                            ignored -> emberDefense);
                } catch (java.io.IOException invalid) { throw new java.io.UncheckedIOException(invalid); }
            }
            mob.setInstance(world, origin).join();
            mob.setTarget(target);
        }

        long arrowShots() {
            return packets.stream().filter(packet ->
                    packet instanceof net.minestom.server.network.packet.server.play.SoundEffectPacket sound
                    && sound.soundEvent().equals(net.minestom.server.sound.SoundEvent.ENTITY_ARROW_SHOOT)).count();
        }

        long witchThrows() {
            return packets.stream().filter(packet ->
                    packet instanceof net.minestom.server.network.packet.server.play.SoundEffectPacket sound
                    && sound.soundEvent().equals(net.minestom.server.sound.SoundEvent.ENTITY_WITCH_THROW)).count();
        }

        long hexImpacts() {
            return packets.stream().filter(packet ->
                    packet instanceof net.minestom.server.network.packet.server.play.ParticlePacket particle
                    && particle.particle().equals(net.minestom.server.particle.Particle.WITCH)).count();
        }

        void processFlight(int count) {
            for (int tick = 0; tick < count; tick++) {
                world.scheduler().processTick();
                target.scheduler().processTick();
            }
        }

        void tick(int first, int limit) {
            for (int tick = first; tick < limit; tick++) mob.tick(now + tick * 50L);
        }

        @Override
        public void close() {
            SkillConditions.clear(target);
            mob.remove();
            target.remove();
            MinecraftServer.getInstanceManager().unregisterInstance(world);
        }
    }
}
