package io.github.maaasu.astralRecord.feature.mail.service;

import io.github.maaasu.astralRecord.feature.account.model.AccountModel;
import io.github.maaasu.astralRecord.feature.inventory.service.InventoryService;
import io.github.maaasu.astralRecord.feature.inventory.state.InventoryPersistence;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.mail.repository.MailRepository;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MailUnreadReminderTaskTest {
    @Test
    void sendsCachedPositiveCountWithoutFetchingAgain() {
        var context = new TestContext();
        when(context.repository.countUnread(context.accountId)).thenReturn(3);
        context.mailService.countUnread(context.accountId);

        context.withSession(context::runReminder);

        verify(context.messages).sendClickable(context.player, PlayerMsgId.P_5626, "/menu mail", 3);
        verify(context.repository).countUnread(context.accountId);
        verify(context.scheduler, never()).runTaskAsynchronously(eq(context.plugin), any(Runnable.class));
    }

    @Test
    void skipsCachedZeroCountWithoutFetchingAgain() {
        var context = new TestContext();
        context.mailService.countUnread(context.accountId);

        context.withSession(context::runReminder);

        verifyNoInteractions(context.messages);
        verify(context.repository).countUnread(context.accountId);
        verify(context.scheduler, never()).runTaskAsynchronously(eq(context.plugin), any(Runnable.class));
    }

    @Test
    void fetchesUnknownCountInBackgroundAndSendsOnMainThreadCallback() {
        var context = new TestContext();
        when(context.repository.countUnread(context.accountId)).thenReturn(1);

        context.withSession(() -> {
            context.runReminder();
            verifyNoInteractions(context.repository, context.messages);

            context.runBackgroundFetch();
            verify(context.repository).countUnread(context.accountId);
            verifyNoInteractions(context.messages);

            context.runMainThreadCallback();
            verify(context.messages).sendClickable(context.player, PlayerMsgId.P_5626, "/menu mail", 1);
        });
    }

    @Test
    void skipsFailedCountFetch() {
        var context = new TestContext();
        when(context.repository.countUnread(context.accountId)).thenThrow(IllegalStateException.class);

        context.withSession(() -> {
            context.runReminder();
            context.runBackgroundFetch();
            context.runMainThreadCallback();
        });

        verifyNoInteractions(context.messages);
    }

    @Test
    void skipsFetchResultAfterDisconnect() {
        var context = new TestContext();
        when(context.repository.countUnread(context.accountId)).thenReturn(2);

        context.withSession(() -> {
            context.runReminder();
            context.runBackgroundFetch();
            when(context.player.isOnline()).thenReturn(false);
            context.runMainThreadCallback();
        });

        verifyNoInteractions(context.messages);
    }

    @Test
    void skipsFetchResultAfterAccountChanges() {
        var context = new TestContext();
        when(context.repository.countUnread(context.accountId)).thenReturn(2);

        context.withSession(() -> {
            context.runReminder();
            context.runBackgroundFetch();
            when(context.account.getUuid()).thenReturn(UUID.randomUUID());
            context.runMainThreadCallback();
        });

        verifyNoInteractions(context.messages);
    }

    @Test
    void skipsFetchResultAfterTaskStops() {
        var context = new TestContext();
        when(context.repository.countUnread(context.accountId)).thenReturn(2);

        context.withSession(() -> {
            context.runReminder();
            context.runBackgroundFetch();
            context.task.stop();
            context.runMainThreadCallback();
        });

        verify(context.timer).cancel();
        verifyNoInteractions(context.messages);
    }

    private static final class TestContext {
        private final UUID accountId = UUID.randomUUID();
        private final Plugin plugin = mock(Plugin.class);
        private final BukkitScheduler scheduler = mock(BukkitScheduler.class);
        private final BukkitTask timer = mock(BukkitTask.class);
        private final MailRepository repository = mock(MailRepository.class);
        private final PlayerMessageService messages = mock(PlayerMessageService.class);
        private final AstPlayer astPlayer = mock(AstPlayer.class);
        private final Player player = mock(Player.class);
        private final AccountModel account = mock(AccountModel.class);
        private final MailService mailService;
        private final MailUnreadReminderTask task;

        private TestContext() {
            Server server = mock(Server.class);
            when(plugin.getServer()).thenReturn(server);
            when(plugin.isEnabled()).thenReturn(true);
            when(server.getScheduler()).thenReturn(scheduler);
            when(scheduler.runTaskTimer(eq(plugin), any(Runnable.class), eq(3_600L), eq(12_000L))).thenReturn(timer);
            when(astPlayer.getBukkit()).thenReturn(player);
            when(astPlayer.getAccount()).thenReturn(account);
            when(player.isOnline()).thenReturn(true);
            when(account.getUuid()).thenReturn(accountId);
            InventoryService inventoryService = mock(InventoryService.class);
            InventoryPersistence persistence = mock(InventoryPersistence.class);
            when(inventoryService.getPersistence()).thenReturn(persistence);
            mailService = new MailService(plugin, repository, mock(ItemService.class), inventoryService);
            task = new MailUnreadReminderTask(messages, mailService);
            task.start(plugin, MailUnreadReminderTask.DEFAULT_INTERVAL_TICKS);
        }

        private void withSession(Runnable action) {
            try (MockedStatic<AstPlayerCache> cache = mockStatic(AstPlayerCache.class)) {
                cache.when(AstPlayerCache::getAll).thenReturn(List.of(astPlayer));
                cache.when(() -> AstPlayerCache.get(player)).thenReturn(astPlayer);
                action.run();
            }
        }

        private void runReminder() {
            var reminder = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTaskTimer(eq(plugin), reminder.capture(), eq(3_600L), eq(12_000L));
            reminder.getValue().run();
        }

        private void runBackgroundFetch() {
            var fetch = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTaskAsynchronously(eq(plugin), fetch.capture());
            fetch.getValue().run();
        }

        private void runMainThreadCallback() {
            var callback = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTask(eq(plugin), callback.capture());
            callback.getValue().run();
        }
    }
}
