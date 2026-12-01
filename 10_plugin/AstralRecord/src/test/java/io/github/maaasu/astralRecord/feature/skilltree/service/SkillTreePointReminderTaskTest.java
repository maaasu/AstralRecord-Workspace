package io.github.maaasu.astralRecord.feature.skilltree.service;

import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.service.PlayerMessageService;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SkillTreePointReminderTaskTest {
    private final PlayerMessageService messages = mock(PlayerMessageService.class);
    private final SkillTreeService skillTree = mock(SkillTreeService.class);
    private final SkillTreePointReminderTask task = new SkillTreePointReminderTask(messages, skillTree);
    private final AstPlayer astPlayer = mock(AstPlayer.class);
    private final Player player = mock(Player.class);
    private final World world = mock(World.class);

    @BeforeEach
    void setUp() {
        when(astPlayer.getBukkit()).thenReturn(player);
        when(player.isOnline()).thenReturn(true);
        when(player.getWorld()).thenReturn(world);
        when(skillTree.canTeleportFrom(world)).thenReturn(true);
        when(skillTree.isStateReady(astPlayer)).thenReturn(true);
        when(skillTree.currentClassPointLabel(astPlayer)).thenReturn("CP[戦士]");
    }

    @Test
    void sendsSkillTreeCommandWhenPassivePointsRemain() {
        when(skillTree.availablePassivePoints(astPlayer)).thenReturn(1);

        task.sendReminder(astPlayer);

        verify(messages).sendClickable(player, PlayerMsgId.P_5692, "/skilltree", 1, "CP[戦士]", 0);
    }

    @Test
    void sendsSkillTreeCommandWhenCurrentClassPointsRemain() {
        when(skillTree.availableClassPoints(astPlayer)).thenReturn(1);

        task.sendReminder(astPlayer);

        verify(messages).sendClickable(player, PlayerMsgId.P_5692, "/skilltree", 0, "CP[戦士]", 1);
    }

    @Test
    void ignoresPointsFromAClassThatIsNotSelected() {
        when(skillTree.availableClassPoints(astPlayer, "other")).thenReturn(2);

        task.sendReminder(astPlayer);

        verifyNoInteractions(messages);
    }

    @Test
    void skipsPlayersOutsideBaseEvenWhenPointsRemain() {
        when(skillTree.canTeleportFrom(world)).thenReturn(false);
        when(skillTree.availablePassivePoints(astPlayer)).thenReturn(1);

        task.sendReminder(astPlayer);

        verifyNoInteractions(messages);
    }

    @Test
    void skipsPlayersAlreadyInTheSkillTreeWorld() {
        when(skillTree.isSkillTreeWorld(world)).thenReturn(true);
        when(skillTree.availablePassivePoints(astPlayer)).thenReturn(1);

        task.sendReminder(astPlayer);

        verifyNoInteractions(messages);
    }

    @Test
    void neverReadsPointsBeforeStateIsReady() {
        when(skillTree.isStateReady(astPlayer)).thenReturn(false);

        task.sendReminder(astPlayer);

        verify(skillTree, never()).availablePassivePoints(astPlayer);
        verify(skillTree, never()).availableClassPoints(astPlayer);
        verifyNoInteractions(messages);
    }

    @Test
    void skipsOfflinePlayers() {
        when(player.isOnline()).thenReturn(false);
        when(skillTree.availablePassivePoints(astPlayer)).thenReturn(1);

        task.sendReminder(astPlayer);

        verifyNoInteractions(messages);
    }

    @Test
    void skipsAdminModeWhereNormalAllocationIsUnavailable() {
        when(skillTree.isAdminMode(astPlayer)).thenReturn(true);
        when(skillTree.availablePassivePoints(astPlayer)).thenReturn(1);

        task.sendReminder(astPlayer);

        verifyNoInteractions(messages);
    }
}
