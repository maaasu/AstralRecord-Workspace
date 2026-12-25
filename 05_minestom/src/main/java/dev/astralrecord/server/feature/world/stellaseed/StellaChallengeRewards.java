package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.economy.currency.EconomySettlement;
import dev.astralrecord.server.feature.inventory.persistence.InventoryItemGrant;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.timer.TaskSchedule;

/**
 * ステラシード挑戦クリア時の「ステラの種」融合・成長判定、ボスドロップ抽選、
 * およびバッグ付与（リトライ付き）を担う精算補助クラス。
 */
final class StellaChallengeRewards {
    private record PendingStellaReward(StellaItemData.Instance item, Component notice) {}

    private StellaChallengeRewards() {}

    static void resolveClearRewards(
            UUID ownerUserId,
            int tier,
            StellaItemData.RunLoadout loadout,
            List<Player> players,
            PlayerSessions sessions,
            EconomySettlement activeSettlement,
            BooleanSupplier isClosed,
            BiConsumer<Player, Component> sendSystem) {
        if (activeSettlement == null) return;
        Player owner = null;
        for (Player p : players) {
            PlayerSessions.Session s = sessions.gameplay(p);
            if (s != null && ownerUserId.equals(s.userId)) {
                owner = p;
                break;
            }
        }
        if (owner == null || !owner.isOnline()) return;

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        List<PendingStellaReward> pending = new ArrayList<>();
        List<Component> immediateNotices = new ArrayList<>();

        if (loadout != null && !loadout.seeds().isEmpty()) {
            StellaItemData.FusionOutcome outcome = StellaItemData.resolveFusion(loadout.seeds(), rng);
            if (outcome.succeeded() && outcome.produced() != null) {
                StellaItemData.Instance produced = outcome.produced();
                Component msg = produced.kind() == StellaItemData.Kind.FRUITED_DISC
                        ? Component.text(
                                "ステラの種が最大成長に到達し、「結実の観測盤」へ変化しました！（成功率 " + outcome.ratePct() + "%）",
                                NamedTextColor.GOLD)
                        : Component.text(
                                "種の融合・成長に成功！ステラの種 [成長度 " + produced.growthLevel() + "] を獲得しました（成功率 "
                                        + outcome.ratePct() + "%）。",
                                NamedTextColor.GREEN);
                pending.add(new PendingStellaReward(produced, msg));
            } else {
                immediateNotices.add(Component.text(
                        "種の融合・成長に失敗しました（成功率 " + outcome.ratePct() + "%）。セットしていた種はすべて消滅しました。",
                        NamedTextColor.RED));
            }
        }

        // ボス討伐レアドロップ枠（ドロップ獲得型）
        if (rng.nextInt(100) < 45) {
            int baseGrowth = Math.max(1, Math.min(3, (tier + 1) / 2));
            StellaItemData.Instance droppedSeed = StellaItemData.rollSeedFromDrop(baseGrowth, rng);
            pending.add(new PendingStellaReward(droppedSeed, Component.text(
                    "ボスドロップ: ステラの種 [成長度 " + droppedSeed.growthLevel() + "]（ドロップ獲得型）を入手しました。",
                    NamedTextColor.AQUA)));
        }
        if (rng.nextInt(100) < 20) {
            StellaItemData.Instance droppedDisc = StellaItemData.rollDiscFromDrop(rng);
            pending.add(new PendingStellaReward(droppedDisc, Component.text(
                    "ボスレアドロップ: 効果付きの観測盤を入手しました！", NamedTextColor.GOLD)));
        }

        Player recipient = owner;
        for (Component msg : immediateNotices) {
            sendSystem.accept(recipient, msg);
        }
        if (pending.isEmpty()) return;

        grantClearRewardsWithRetry(activeSettlement, recipient, pending, 3, isClosed, sendSystem);
    }

    private static void grantClearRewardsWithRetry(
            EconomySettlement activeSettlement,
            Player recipient,
            List<PendingStellaReward> pending,
            int attemptsLeft,
            BooleanSupplier isClosed,
            BiConsumer<Player, Component> sendSystem) {
        if (isClosed.getAsBoolean() || !recipient.isOnline()) return;
        Runnable retryOrFail = () -> {
            if (attemptsLeft > 1 && !isClosed.getAsBoolean() && recipient.isOnline()) {
                MinecraftServer.getSchedulerManager()
                        .buildTask(() -> grantClearRewardsWithRetry(
                                activeSettlement, recipient, pending, attemptsLeft - 1, isClosed, sendSystem))
                        .delay(TaskSchedule.tick(20))
                        .schedule();
            } else if (recipient.isOnline()) {
                sendSystem.accept(recipient, Component.text(
                        "クリア報酬の付与に失敗しました。所持品の処理が混み合っていました。", NamedTextColor.RED));
            }
        };
        activeSettlement.read(recipient,
                view -> {
                    AtomicInteger grantedCount = new AtomicInteger();
                    try {
                        activeSettlement.mutateLocal(recipient, view, (working, op) -> {
                            InventoryStore.View next = working;
                            int granted = 0;
                            for (PendingStellaReward reward : pending) {
                                if (InventoryItemGrant.freeBagSlots(next) <= 0) break;
                                next = InventoryItemGrant.grantStellaItem(
                                        next, reward.item().instanceId(), reward.item().kind().itemId,
                                        reward.item().toDetailsJson(), reward.item().toSnapshotPayload(), op);
                                granted++;
                            }
                            grantedCount.set(granted);
                            return next;
                        });
                    } catch (IOException | RuntimeException failure) {
                        ServerExceptions.report("StellaSeedChallenges#grantRewards:" + recipient.getUuid(), failure);
                        retryOrFail.run();
                        return;
                    }
                    int granted = grantedCount.get();
                    for (int i = 0; i < granted; i++) {
                        sendSystem.accept(recipient, pending.get(i).notice());
                    }
                    int skipped = pending.size() - granted;
                    if (skipped > 0) {
                        sendSystem.accept(recipient, Component.text(
                                "バッグに空きがないため、クリア報酬 " + skipped + " 個を受け取れませんでした。",
                                NamedTextColor.RED));
                    }
                },
                failure -> {
                    ServerExceptions.report("StellaSeedChallenges#readForRewards:" + recipient.getUuid(), failure);
                    retryOrFail.run();
                });
    }
}
