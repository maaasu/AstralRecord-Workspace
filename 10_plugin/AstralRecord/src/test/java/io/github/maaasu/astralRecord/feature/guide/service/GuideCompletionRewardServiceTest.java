package io.github.maaasu.astralRecord.feature.guide.service;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.account.model.AccountModel;
import io.github.maaasu.astralRecord.feature.guide.model.GuideCompletionRewardStatus;
import io.github.maaasu.astralRecord.feature.guide.model.GuideEntry;
import io.github.maaasu.astralRecord.feature.guide.model.GuideRewards;
import io.github.maaasu.astralRecord.feature.guide.repository.GuideCompletionRewardRepository;
import io.github.maaasu.astralRecord.feature.inventory.service.InventorySaveCoordinator;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.user.model.UserModel;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class GuideCompletionRewardServiceTest {
    private static final GuideRewards REWARDS = new GuideRewards(3000,
        List.of(new GuideRewards.Item("40a00011", "orb", 10)));
    private static final GuideEntry FIRST = new GuideEntry(1, GuideEntry.FIRST_CHAPTER_ID,
        "chapter", 1, "Chapter 1", null, null, List.of(), REWARDS);
    private static final GuideEntry SECOND = new GuideEntry(1, GuideEntry.SECOND_CHAPTER_ID,
        "chapter", 2, "Chapter 2", null, null, List.of(), REWARDS);
    private static final GuideEntry WITH_NO_REWARDS = new GuideEntry(1, "no_rewards",
        "chapter", 3, "Chapter 3", null, null, List.of());

    @AfterEach
    void clearPlayers() {
        AstPlayerCache.clear();
    }

    @Test
    void aCompletedChapterIsDeliveredAfterItsProgressIsSaved() {
        Fixture fixture = new Fixture();
        fixture.completed(FIRST);

        fixture.service.deliverPending(fixture.player);
        fixture.verifyNoDelivery();

        fixture.saveSucceeds().runDelivery();
        verify(fixture.repository).claim(fixture.accountId, FIRST.id(), fixture.userId, REWARDS);
        verify(fixture.invalidateMail).accept(fixture.accountId);
    }

    @Test
    void ignoresUnloadedIncompleteAndRewardlessChapters() {
        Fixture fixture = new Fixture();
        fixture.completed(WITH_NO_REWARDS);
        when(fixture.guideService.getAll()).thenReturn(List.of(FIRST, WITH_NO_REWARDS));

        fixture.service.deliverPending(fixture.player);
        when(fixture.guideService.isProgressLoaded(fixture.accountId)).thenReturn(false);
        fixture.service.deliverPending(fixture.player);

        verifyNoInteractions(fixture.coordinator);
        fixture.verifyNoDelivery();
    }

    @Test
    void coalescesRepeatedEventsBeforeAndAfterReceivingTheSameReceipt() {
        Fixture fixture = new Fixture();
        fixture.completed(FIRST);

        fixture.service.deliverPending(fixture.player);
        fixture.service.deliverPending(fixture.player);
        fixture.saveSucceeds();
        fixture.service.deliverPending(fixture.player);
        fixture.runDelivery();
        fixture.service.deliverPending(fixture.player);

        verify(fixture.coordinator).saveForBoundary(fixture.accountId);
        verify(fixture.repository).claim(fixture.accountId, FIRST.id(), fixture.userId, REWARDS);
        verify(fixture.invalidateMail).accept(fixture.accountId);
    }

    @Test
    void aChapterCompletedDuringDeliveryGetsItsOwnSave() {
        Fixture fixture = new Fixture();
        fixture.completed(FIRST);
        fixture.service.deliverPending(fixture.player);

        fixture.completed(FIRST, SECOND);
        fixture.service.deliverPending(fixture.player);
        fixture.saveSucceeds().runDelivery();
        verify(fixture.repository).claim(fixture.accountId, FIRST.id(), fixture.userId, REWARDS);

        fixture.saveSucceeds().runDelivery();
        verify(fixture.repository).claim(fixture.accountId, SECOND.id(), fixture.userId, REWARDS);
        verify(fixture.coordinator, times(2)).saveForBoundary(fixture.accountId);
    }

    @Test
    void failedSaveRetriesBeforeRequestingDelivery() {
        Fixture fixture = new Fixture();
        fixture.completed(FIRST);

        fixture.service.deliverPending(fixture.player);
        fixture.saves.removeFirst().complete(false);
        fixture.verifyNoDelivery();

        fixture.retryTasks.removeFirst().run();
        fixture.saveSucceeds().runDelivery();
        verify(fixture.repository).claim(fixture.accountId, FIRST.id(), fixture.userId, REWARDS);
    }

    @Test
    void failedDeliveryRetriesOnlyUnconfirmedChapters() {
        Fixture fixture = new Fixture();
        fixture.completed(FIRST, SECOND);
        when(fixture.repository.claim(fixture.accountId, FIRST.id(), fixture.userId, REWARDS))
            .thenThrow(new IllegalStateException("request timed out"))
            .thenReturn(fixture.receipt(FIRST));

        fixture.service.deliverPending(fixture.player);
        fixture.saveSucceeds().runDelivery();
        verify(fixture.invalidateMail).accept(fixture.accountId);

        fixture.retryTasks.removeFirst().run();
        fixture.saveSucceeds().runDelivery();
        verify(fixture.repository, times(2)).claim(fixture.accountId, FIRST.id(), fixture.userId, REWARDS);
        verify(fixture.repository).claim(fixture.accountId, SECOND.id(), fixture.userId, REWARDS);
        verify(fixture.invalidateMail, times(2)).accept(fixture.accountId);
        assertTrue(fixture.retryTasks.isEmpty());
    }

    @Test
    void quitCancelsRetryAndNewLoginCanRecoverAnUnconfirmedReward() {
        Fixture fixture = new Fixture();
        fixture.completed(FIRST);
        fixture.service.deliverPending(fixture.player);
        fixture.saves.removeFirst().completeExceptionally(new IllegalStateException("save failed"));

        fixture.service.discardAccountState(fixture.accountId);
        verify(fixture.retryTask).cancel();
        fixture.service.deliverPending(fixture.login());
        fixture.saveSucceeds().runDelivery();
        verify(fixture.repository).claim(fixture.accountId, FIRST.id(), fixture.userId, REWARDS);
    }

    @Test
    void anOldDeliveryCompletionCannotRemoveTheNewSessionsPendingSave() {
        Fixture fixture = new Fixture();
        fixture.completed(FIRST);
        fixture.service.deliverPending(fixture.player);
        fixture.saveSucceeds();

        fixture.service.discardAccountState(fixture.accountId);
        AstPlayer current = fixture.login();
        fixture.service.deliverPending(current);
        fixture.runDelivery();
        fixture.service.deliverPending(current);
        verify(fixture.coordinator, times(2)).saveForBoundary(fixture.accountId);

        fixture.saveSucceeds().runDelivery();
        fixture.service.deliverPending(current);
        verify(fixture.repository, times(2)).claim(fixture.accountId, FIRST.id(), fixture.userId, REWARDS);
        verify(fixture.coordinator, times(2)).saveForBoundary(fixture.accountId);
    }

    private static final class Fixture {
        private final UUID accountId = UUID.randomUUID();
        private final UUID userId = UUID.randomUUID();
        private final UUID playerId = UUID.randomUUID();
        private final GuideService guideService = mock(GuideService.class);
        private final InventorySaveCoordinator coordinator = mock(InventorySaveCoordinator.class);
        private final GuideCompletionRewardRepository repository = mock(GuideCompletionRewardRepository.class);
        private final Deque<CompletableFuture<Boolean>> saves = new ArrayDeque<>();
        private final Deque<Runnable> deliveries = new ArrayDeque<>();
        private final Deque<Runnable> retryTasks = new ArrayDeque<>();
        private final BukkitTask retryTask = mock(BukkitTask.class);
        private final Consumer<UUID> invalidateMail;
        private final GuideCompletionRewardService service;
        private final AstPlayer player = login();

        @SuppressWarnings("unchecked")
        private Fixture() {
            AstralRecord plugin = mock(AstralRecord.class);
            Server server = mock(Server.class);
            BukkitScheduler scheduler = mock(BukkitScheduler.class);
            BukkitTask task = mock(BukkitTask.class);
            invalidateMail = mock(Consumer.class);
            when(plugin.getServer()).thenReturn(server);
            when(server.getScheduler()).thenReturn(scheduler);
            doAnswer(invocation -> {
                invocation.<Runnable>getArgument(1).run();
                return task;
            }).when(scheduler).runTask(eq(plugin), any(Runnable.class));
            doAnswer(invocation -> {
                deliveries.addLast(invocation.getArgument(1));
                return task;
            }).when(scheduler).runTaskAsynchronously(eq(plugin), any(Runnable.class));
            doAnswer(invocation -> {
                retryTasks.addLast(invocation.getArgument(1));
                return retryTask;
            }).when(scheduler).runTaskLater(eq(plugin), any(Runnable.class), anyLong());
            when(coordinator.saveForBoundary(accountId)).thenAnswer(invocation -> {
                var save = new CompletableFuture<Boolean>();
                saves.addLast(save);
                return save;
            });
            service = new GuideCompletionRewardService(plugin, guideService, coordinator, repository, invalidateMail);
        }

        private AstPlayer login() {
            Player bukkitPlayer = mock(Player.class);
            AstPlayer astPlayer = mock(AstPlayer.class);
            AccountModel account = mock(AccountModel.class);
            UserModel user = mock(UserModel.class);
            when(bukkitPlayer.getUniqueId()).thenReturn(playerId);
            when(bukkitPlayer.isOnline()).thenReturn(true);
            when(astPlayer.getBukkit()).thenReturn(bukkitPlayer);
            when(astPlayer.getAccount()).thenReturn(account);
            when(astPlayer.getUser()).thenReturn(user);
            when(account.getUuid()).thenReturn(accountId);
            when(user.getUuid()).thenReturn(userId);
            AstPlayerCache.put(astPlayer);
            return astPlayer;
        }

        private void completed(GuideEntry... guides) {
            when(guideService.isProgressLoaded(accountId)).thenReturn(true);
            when(guideService.getAll()).thenReturn(List.of(guides));
            for (GuideEntry guide : guides) {
                when(guideService.isRewardGuideComplete(accountId, guide)).thenReturn(guide.rewards().configured());
                when(repository.claim(accountId, guide.id(), userId, REWARDS)).thenReturn(receipt(guide));
            }
        }

        private GuideCompletionRewardStatus receipt(GuideEntry guide) {
            return new GuideCompletionRewardStatus(accountId, guide.id(), true, true, true, false, "reward-mail");
        }

        private Fixture saveSucceeds() {
            saves.removeFirst().complete(true);
            return this;
        }

        private void runDelivery() {
            deliveries.removeFirst().run();
        }

        private void verifyNoDelivery() {
            assertTrue(deliveries.isEmpty());
            verifyNoInteractions(repository, invalidateMail);
        }
    }
}
