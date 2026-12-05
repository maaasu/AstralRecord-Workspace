package dev.astralrecord.dev2.feature.history;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.challenge.BossChallengeFixture;
import dev.astralrecord.dev2.feature.challenge.ChallengeCatalog;
import dev.astralrecord.dev2.feature.challenge.ChallengeRuns.Run;
import dev.astralrecord.dev2.feature.challenge.ChallengeType;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.status.CharacterHealth;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.entity.Player;
import net.minestom.server.event.entity.EntityDamageEvent;
import org.junit.Test;

import static org.junit.Assert.*;

public class PlayerActivityBossClearsTest {
    private final List<JsonObject> batches = new ArrayList<>();
    private final PlayerActivityEvents events = new PlayerActivityEvents(p -> new CharacterState(p.getUuid(),
            p.getUuid(), "キャラ" + p.getUsername(), 0, 0, 1, 0, "adventurer", "冒険者", 1, 0,
            0, 0, 0, 0, false, Map.of(), List.of(), Map.of(), List.of(), List.of(), new CharacterHealth(30, Map.of())));

    private void start() {
        events.start(new PlayerActivityHistoryService(batch -> { batches.add(batch); return 200; },
                Clock.systemUTC(), Executors.newSingleThreadScheduledExecutor()));
    }

    @Test public void victorySendsOnceWithFinalScaledHpLossAndDeathsForEachAdmittedPlayer() throws Exception {
        try (var f = new BossChallengeFixture(true)) {
            start();
            try {
                events.admitted(f.run.id(), ChallengeType.BOSS, f.run.members());
                events.started(f.run);
                var outsider = f.player("Late");
                outsider.setInstance(f.run.instance(), f.player.getPosition()).join();
                events.bossDeath(f.run, outsider);
                events.admitted(f.run.id(), ChallengeType.BOSS, List.of(outsider));
                f.boss.eventNode().addListener(EntityDamageEvent.class, e -> events.bossDamage(f.run, f.boss, e));
                f.boss.damage(Damage.fromPlayer(outsider, 500));
                var cancelled = Damage.fromPlayer(f.player, 10000);
                var amplified = Damage.fromPlayer(f.player, 1000);
                f.boss.eventNode().addListener(EntityDamageEvent.class, e -> {
                    if (e.getDamage() == cancelled) e.setCancelled(true);
                    if (e.getDamage() == amplified) amplified.setAmount(amplified.getAmount() * 1.35f);
                });
                assertFalse(f.boss.damage(cancelled));
                assertTrue(f.boss.damage(amplified));
                float left = f.boss.currentHealth();
                assertEquals(98150, left, .02); // 途中参加者の500は HP に入るが履歴には数えない。
                assertTrue(f.boss.damage(Damage.fromPlayer(f.ally, 200000)));
                events.bossDeath(f.run, f.player);
                events.bossDeath(f.run, f.player);
                events.cleared(f.run);
                events.cleared(f.run);
                events.closed(f.run.id());
            } finally { events.stop(); }
            assertEquals(1, batches.size());
            var clears = batches.getFirst().getAsJsonArray("bossClears");
            assertEquals(1, clears.size());
            var clear = clears.get(0).getAsJsonObject();
            assertEquals(f.run.id().toString(), clear.get("eventId").getAsString());
            assertEquals(f.boss.mobId(), clear.get("bossId").getAsString());
            assertEquals("時計", clear.get("bossName").getAsString());
            assertFalse(Instant.parse(clear.get("startedAt").getAsString()).isAfter(Instant.parse(clear.get("clearedAt").getAsString())));
            var participants = clear.getAsJsonArray("participants");
            assertEquals(2, participants.size());
            var first = participants.get(0).getAsJsonObject();
            var second = participants.get(1).getAsJsonObject();
            assertEquals(f.player.getUuid().toString(), first.getAsJsonObject("player").get("userUuid").getAsString());
            assertEquals(f.ally.getUuid().toString(), second.getAsJsonObject("player").get("userUuid").getAsString());
            assertEquals(1350, first.get("damageDealt").getAsDouble(), .02);
            assertEquals(98150, second.get("damageDealt").getAsDouble(), .02);
            assertEquals(2, first.get("deathCount").getAsInt());
            assertEquals(0, second.get("deathCount").getAsInt());
        }
    }

    @Test public void skipsUnstartedClosedStoppedAndNonBossAdmissions() throws Exception {
        try (var f = new BossChallengeFixture()) {
            start();
            try {
                events.admitted(f.run.id(), ChallengeType.BOSS, f.run.members());
                events.cleared(f.run);
                events.admitted(f.run.id(), ChallengeType.BOSS, f.run.members());
                events.started(f.run);
                events.closed(f.run.id());
                events.cleared(f.run);
                events.admitted(f.run.id(), ChallengeType.BOSS, f.run.members());
                events.started(f.run);
                events.stop();
                start();
                events.cleared(f.run);
                for (var type : List.of(ChallengeType.DUNGEON, ChallengeType.DEFENSE)) {
                    var other = historyRun(type, f.player);
                    events.admitted(other.id(), type, other.members());
                    events.started(other);
                    events.cleared(other);
                    events.closed(other.id());
                }
            } finally { events.stop(); }
            assertEquals(1, batches.size());
            assertEquals(0, batches.getFirst().getAsJsonArray("bossClears").size());
            assertEquals(1, batches.getFirst().getAsJsonArray("dungeonClears").size());
        }
    }

    // 履歴フックだけを呼ぶため、防衛戦の外部 Anvil ファイルを必要としない開始データを用意する。
    private static Run historyRun(ChallengeType type, Player player) throws ReflectiveOperationException {
        var definition = new ChallengeCatalog.Definition(type, "test", "試験", null, null, null, null,
                1, 4, 900, 1, 5, 1, new JsonObject());
        var constructor = Run.class.getDeclaredConstructor(UUID.class, ChallengeCatalog.Definition.class, Player.class, List.class);
        constructor.setAccessible(true);
        return constructor.newInstance(UUID.randomUUID(), definition, player, List.of(player));
    }
}
