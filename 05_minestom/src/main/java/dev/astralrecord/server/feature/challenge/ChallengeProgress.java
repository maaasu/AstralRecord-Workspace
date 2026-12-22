package dev.astralrecord.server.feature.challenge;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.challenge.ChallengeLoot.Reward;
import dev.astralrecord.server.feature.quest.service.QuestService.RewardUnavailable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;
import net.minestom.server.entity.Player;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.feature.challenge.boss.morgras.MorgrasScriptureDrop;

/** 討伐・踏破の抽選結果を参加中の接続キューから同じ操作IDで保存する。 */
public final class ChallengeProgress {
    public record Event(UUID operation, UUID owner, UUID account, String subject, String category,
                 long experience, List<Reward> drops, long gold, boolean recordAdventure) {
        public Event(UUID operation, UUID owner, UUID account, String subject, String category,
                     long experience, List<Reward> drops, long gold) {
            this(operation, owner, account, subject, category, experience, drops, gold, true);
        }
        public Event { drops = List.copyOf(drops); }
        public Event received(List<Reward> awarded) {
            return new Event(operation, owner, account, subject, category, experience, awarded, gold, recordAdventure);
        }
    }

    private static final Gson GSON = new Gson();
    private static final System.Logger LOG = System.getLogger(ChallengeProgress.class.getName());
    private final PlayerSessions sessions;
    private final InventoryActions inventory;

    public ChallengeProgress(PlayerSessions sessions, InventoryActions inventory) {
        this.sessions = sessions;
        this.inventory = inventory;
    }

    public void recordDefeat(Player player, UUID spawnId, String mobId, String category, long exp,
                      List<Reward> drops, long gold, Consumer<Event> presentation, boolean scripture) {
        if (category == null) return;
        String normalized = category.strip().toUpperCase(Locale.ROOT);
        if (!normalized.equals("ENEMY") && !normalized.equals("BOSS")) return;
        if (scripture && !MorgrasScriptureDrop.isEligibleDefeat(mobId, normalized)) return;
        record(player, spawnId, mobId, normalized, Math.max(0, exp), drops, Math.max(0, gold), presentation, scripture, true);
    }

    public void recordDefeat(Player player, UUID spawnId, String mobId, String category, long exp,
                      List<Reward> drops, long gold, Consumer<Event> presentation) {
        recordDefeat(player, spawnId, mobId, category, exp, drops, gold, presentation, false);
    }

    /** ステラシード等、冒険記録の討伐数に含めずに経験値・専用報酬のみを保存する。 */
    public void recordUnrecordedDefeat(Player player, UUID spawnId, String mobId, String category, long exp,
                                       List<Reward> drops, long gold, Consumer<Event> presentation) {
        if (category == null) return;
        String normalized = category.strip().toUpperCase(Locale.ROOT);
        if (!normalized.equals("ENEMY") && !normalized.equals("BOSS")) return;
        long safeExp = Math.max(0, exp);
        long safeGold = Math.max(0, gold);
        if (safeExp == 0 && safeGold == 0 && drops.isEmpty()) return;
        record(player, spawnId, mobId, normalized, safeExp, drops, safeGold, presentation, false, false);
    }

    public void recordDungeonClear(Player player, UUID runId, String dungeonId) {
        record(player, runId, dungeonId, null, 0, List.of(), 0, null, false, true);
    }

    private void record(Player player, UUID eventId, String subject, String category, long experience,
                        List<Reward> drops, long gold, Consumer<Event> presentation, boolean scripture,
                        boolean recordAdventure) {
        if (eventId == null || subject == null || subject.isBlank() || subject.length() > 100) return;
        var session = sessions.get(player);
        var character = session == null ? null : session.character;
        if (character == null) return;
        UUID account = character.accountId();
        long generation = session.characterGeneration;
        String kind = category == null ? "dungeon" : "mob";
        UUID operation = id("astralrecord:challenge:v1:" + account + ":" + kind + ":" + eventId);
        var event = new Event(operation, player.getUuid(), account, subject.strip(), category,
                experience, drops, gold, recordAdventure);
        // 討伐後にバッグを整理しても、当時入らなかった分は復活させない。
        var reservation = session.dropReservations.reserve(session.inventory.view(), account, generation, operation, drops);
        if (reservation == null) return;
        if (reservation.bagFull()) inventory.notifyDiscardedDrop(player, session);
        submit(player, session, account, generation, operation, reservation.release(), () ->
                inventory.saveAdventureReward(player, session, account, operation, adventure(event),
                        category, experience, reservation, gold, received -> {
                            if (presentation != null && current(player, session, account, generation))
                                presentation.accept(event.received(received));
                        }));
        if (scripture) {
            UUID scriptureId = MorgrasScriptureDrop.operation(operation);
            submit(player, session, account, generation, scriptureId, () -> {},
                    () -> inventory.saveMorgrasScripture(player, session, account, scriptureId));
        }
    }

    @FunctionalInterface
    private interface Save { void apply() throws IOException; }

    private void submit(Player player, Session session, UUID account, long generation, UUID operation,
                        Runnable release, Save save) {
        if (!current(player, session, account, generation)) {
            release.run();
            return;
        }
        if (!sessions.submit(session, () -> {
            if (!current(player, session, account, generation)) {
                release.run();
                return;
            }
            if (session.inventoryOperationPending() || session.inventory.view() == null) {
                retry(player, session, account, generation, operation, release, save);
                return;
            }
            try {
                save.apply();
            } catch (RewardUnavailable unavailable) {
                if ("reward_pending".equals(unavailable.getMessage()) && session.inventory.questRewardPending()) {
                    retry(player, session, account, generation, operation, release, save);
                    return;
                }
                LOG.log(System.Logger.Level.WARNING, "討伐報酬を反映できません　" + account, unavailable);
            } catch (IOException | RuntimeException unavailable) {
                LOG.log(System.Logger.Level.WARNING, "討伐報酬の保存を確認できません　" + account, unavailable);
            }
            if (!session.inventory.rewardPending(operation)) release.run();
        })) retry(player, session, account, generation, operation, release, save);
    }

    private void retry(Player player, Session session, UUID account, long generation, UUID operation,
                       Runnable release, Save save) {
        player.scheduler().buildTask(() -> submit(player, session, account, generation, operation, release, save))
                .delay(TaskSchedule.tick(5)).schedule();
    }

    private boolean current(Player player, Session session, UUID account, long generation) {
        var character = session.character;
        return sessions.isCurrent(player, session) && player.isOnline() && !session.joining
                && !session.reloading && !session.transferring && session.characterGeneration == generation
                && character != null && character.gameplay() && account.equals(character.accountId());
    }

    private static UUID id(String source) {
        return UUID.nameUUIDFromBytes(source.getBytes(StandardCharsets.UTF_8));
    }

    public static JsonObject adventure(Event event) {
        // 受領の照合には、抽選時に固定した報酬と経験値も含める。
        String kind = event.category() == null ? "dungeon" : "mob";
        var fingerprint = new JsonObject();
        fingerprint.addProperty("operation", event.operation().toString());
        fingerprint.addProperty("subject", event.subject());
        fingerprint.addProperty("category", event.category());
        fingerprint.addProperty("experience", event.experience());
        fingerprint.add("drops", GSON.toJsonTree(event.drops()));
        fingerprint.addProperty("gold", event.gold());
        if (!event.recordAdventure()) fingerprint.addProperty("recordAdventure", false);
        var adventures = new JsonObject();
        adventures.addProperty("accountId", event.account().toString());
        adventures.addProperty("clientRevision", id(fingerprint.toString()).getMostSignificantBits() & Long.MAX_VALUE);
        JsonArray mobs = new JsonArray();
        JsonArray dungeons = new JsonArray();
        if (event.recordAdventure()) {
            var delta = new JsonObject();
            delta.addProperty("delta", 1);
            if (kind.equals("dungeon")) {
                delta.addProperty("dungeonId", event.subject());
                dungeons.add(delta);
            } else {
                delta.addProperty("mobId", event.subject());
                delta.addProperty("mobCategory", event.category());
                mobs.add(delta);
            }
        }
        adventures.add("mobDefeatDeltas", mobs);
        adventures.add("dungeonClearDeltas", dungeons);
        return adventures;
    }
}
