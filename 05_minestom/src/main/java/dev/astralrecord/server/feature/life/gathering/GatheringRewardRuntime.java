package dev.astralrecord.server.feature.life.gathering;

import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.challenge.ChallengeLoot;
import dev.astralrecord.server.feature.challenge.DropReservations;
import dev.astralrecord.server.feature.combat.ItemDropAnimation;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.feature.player.FieldAfk;
import dev.astralrecord.server.feature.player.FieldDefeatRewards;
import dev.astralrecord.server.feature.quest.QuestActions;
import dev.astralrecord.server.feature.quest.guide.GuideActions;
import dev.astralrecord.server.feature.quest.service.QuestService.RewardUnavailable;
import dev.astralrecord.server.feature.social.channelboost.ChannelBoosts;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.item.ItemAppearance;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.item.ItemStack;
import net.minestom.server.timer.TaskSchedule;

/** 採集完了時の報酬抽選・所持品/耐久/経験値保存・クエスト/ガイド進捗を接続キュー経由で実行する。 */
public final class GatheringRewardRuntime {
    private static final System.Logger LOG = System.getLogger(GatheringRewardRuntime.class.getName());
    private static final int RETRY_TICKS = 4;

    private final AstralApi api;
    private final MasterData masters;
    private final PlayerSessions sessions;
    private final InventoryActions inventory;
    private final QuestActions quests;
    private final GuideActions guide;
    private final ChannelBoosts boosts;
    private final FieldAfk afk;

    private volatile String lootRevision;
    private volatile ChallengeLoot lootTables;

    public GatheringRewardRuntime(AstralApi api, MasterData masters, PlayerSessions sessions,
                                  InventoryActions inventory, QuestActions quests, GuideActions guide,
                                  ChannelBoosts boosts, FieldAfk afk) {
        this.api = Objects.requireNonNull(api);
        this.masters = Objects.requireNonNull(masters);
        this.sessions = Objects.requireNonNull(sessions);
        this.inventory = Objects.requireNonNull(inventory);
        this.quests = Objects.requireNonNull(quests);
        this.guide = Objects.requireNonNull(guide);
        this.boosts = Objects.requireNonNull(boosts);
        this.afk = Objects.requireNonNull(afk);
    }

    public void complete(Gatherings.HarvestCompletion event) {
        if (event == null || event.contributors().isEmpty()) return;
        var snapshot = masters.snapshot();
        JsonObject raw = snapshot.gathering().get(event.gatheringId());
        if (raw == null) {
            LOG.log(System.Logger.Level.WARNING, "採集報酬のマスター定義が見つかりません　" + event.gatheringId());
            return;
        }
        JsonObject dropsJson = raw.has("drops") && raw.get("drops").isJsonObject()
                ? raw.getAsJsonObject("drops") : new JsonObject();
        GatheringRewardPlan.Drops drops;
        try {
            drops = GatheringRewardPlan.Drops.parse(dropsJson, event.gatheringId());
        } catch (RuntimeException invalid) {
            LOG.log(System.Logger.Level.WARNING, "採集ドロップ定義を解析できません　" + event.gatheringId(), invalid);
            return;
        }
        ChallengeLoot.Table table = null;
        if (drops.tableId() != null) {
            table = resolveTable(snapshot.revision(), drops.tableId());
            if (table == null) {
                LOG.log(System.Logger.Level.WARNING,
                        "採集のルートテーブルが見つかりません　" + event.gatheringId() + " / " + drops.tableId());
                return;
            }
        }
        var rewardedAccounts = new HashSet<UUID>();
        for (var actor : event.contributors()) {
            if (!rewardedAccounts.add(actor.account())) continue;
            Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(actor.player());
            if (player == null) continue;
            Session session = sessions.get(player);
            if (!matches(player, session, actor)) continue;
            var rates = FieldDefeatRewards.rates(player, session.character.combat(), boosts.rates(),
                    ThreadLocalRandom.current());
            double expRate = afk.isAfk(player) ? 0d : rates.expPercent();
            double dropRate = rates.dropPercent().getAsDouble();
            GatheringRewardPlan.Award award;
            try {
                award = GatheringRewardPlan.freeze(event, actor, drops, table, expRate, rates.luck(), dropRate);
            } catch (RuntimeException invalid) {
                LOG.log(System.Logger.Level.WARNING, "採集報酬の抽選に失敗しました　" + event.gatheringId(), invalid);
                continue;
            }
            var reservation = session.dropReservations.reserve(
                    session.inventory.view(), actor.account(), actor.generation(), award.operation(), award.items());
            if (reservation == null) continue;
            if (reservation.bagFull()) inventory.notifyDiscardedDrop(player, session);
            submit(player, session, actor, event, award, reservation);
        }
    }

    private void submit(Player player, Session session, Gatherings.CapturedContributor actor,
                        Gatherings.HarvestCompletion event, GatheringRewardPlan.Award award,
                        DropReservations.Reservation reservation) {
        if (!matches(player, session, actor)) {
            reservation.release().run();
            return;
        }
        if (!sessions.submit(session, () -> {
            if (!matches(player, session, actor)) {
                reservation.release().run();
                return;
            }
            if (session.inventoryOperationPending() || session.inventory.view() == null) {
                retry(player, session, actor, event, award, reservation);
                return;
            }
            try {
                inventory.saveGatheringReward(player, session, actor.account(), award.operation(),
                        award.experience(), reservation, award.money(), award.tool(), award.wearTool(), received -> {
                            if (!matches(player, session, actor)) return;
                            if (!received.isEmpty()) playDropAnimation(player, session, event, received);
                            quests.recordGathering(player, event.nodeId(), event.gatheringId(), event.occurredAt());
                            guide.record(player, "GATHERING_COMPLETED", event.guideTargetId());
                        });
            } catch (RewardUnavailable unavailable) {
                if ("reward_pending".equals(unavailable.getMessage()) && session.inventory.questRewardPending()) {
                    retry(player, session, actor, event, award, reservation);
                    return;
                }
                reservation.release().run();
                LOG.log(System.Logger.Level.WARNING, "採集報酬を反映できません　" + actor.account(), unavailable);
            } catch (IOException | RuntimeException failure) {
                reservation.release().run();
                ServerExceptions.report("GatheringRewardRuntime#submit", failure);
            }
        })) {
            retry(player, session, actor, event, award, reservation);
        }
    }

    private void playDropAnimation(Player recipient, Session session, Gatherings.HarvestCompletion event,
                                   List<ChallengeLoot.Reward> drops) {
        if (event.instance() == null || event.position() == null) return;
        try {
            var definitions = inventory.definitions(session);
            var stacks = new ArrayList<ItemStack>();
            for (var drop : drops) {
                JsonObject master = definitions.item(drop.itemId());
                boolean equipment = master != null && master.get("equipment") instanceof JsonObject;
                var appearance = ItemAppearance.from(master);
                if (equipment) {
                    int count = Math.max(1, drop.amount());
                    for (int i = 0; i < count && stacks.size() < ItemDropAnimation.MAX_ITEMS_PER_DEFEAT; i++) {
                        stacks.add(appearance.stack(1, true));
                    }
                } else {
                    stacks.add(appearance.stack(Math.max(1, drop.amount()), false));
                }
                if (stacks.size() >= ItemDropAnimation.MAX_ITEMS_PER_DEFEAT) break;
            }
            ItemDropAnimation.play(recipient, event.instance(), event.position(), stacks);
        } catch (RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "採集のドロップ演出を表示できません　" + event.gatheringId(), failure);
        }
    }

    private void retry(Player player, Session session, Gatherings.CapturedContributor actor,
                       Gatherings.HarvestCompletion event, GatheringRewardPlan.Award award,
                       DropReservations.Reservation reservation) {
        if (!matches(player, session, actor)) {
            reservation.release().run();
            return;
        }
        MinecraftServer.getSchedulerManager().buildTask(() ->
                submit(player, session, actor, event, award, reservation))
                .delay(TaskSchedule.tick(RETRY_TICKS)).schedule();
    }

    private boolean matches(Player player, Session session, Gatherings.CapturedContributor actor) {
        return player != null && player.isOnline() && sessions.isCurrent(player, session)
                && session.character != null && session.character.gameplay()
                && !session.joining && !session.reloading && !session.transferring
                && actor.account().equals(session.character.accountId())
                && actor.connection().equals(session.connectionIdentity())
                && actor.generation() == session.characterGeneration;
    }

    private ChallengeLoot.Table resolveTable(String revision, String tableId) {
        ChallengeLoot current = lootTables;
        if (current != null && Objects.equals(revision, lootRevision)) {
            return current.table(tableId);
        }
        synchronized (this) {
            if (lootTables == null || !Objects.equals(revision, lootRevision)) {
                try {
                    lootTables = ChallengeLoot.loadFieldTables(api::readMaster);
                    lootRevision = revision;
                } catch (IOException failure) {
                    ServerExceptions.report("GatheringRewardRuntime#resolveTable", failure);
                    return lootTables == null ? null : lootTables.table(tableId);
                }
            }
            return lootTables.table(tableId);
        }
    }
}
