package io.github.maaasu.astralRecord.feature.player.service;

import io.github.maaasu.astralRecord.feature.account.model.AccountExperienceResult;
import io.github.maaasu.astralRecord.feature.account.model.AccountModel;
import io.github.maaasu.astralRecord.feature.player.death.PlayerDeathService;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.view.LevelUpPresentation;
import io.github.maaasu.astralRecord.feature.playerclass.PlayerClassService;
import io.github.maaasu.astralRecord.feature.playerclass.model.ClassExperienceResult;
import io.github.maaasu.astralRecord.feature.rebirth.service.RebirthService;
import io.github.maaasu.astralRecord.feature.skilltree.service.SkillTreeService;
import io.github.maaasu.astralRecord.feature.status.service.StatusService;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class LevelUpRewardServiceTest {
    private final RebirthService rebirthService = mock(RebirthService.class);
    private final StatusService statusService = mock(StatusService.class);
    private final PlayerDeathService deathService = mock(PlayerDeathService.class);
    private final LevelUpPresentation presentation = mock(LevelUpPresentation.class);
    private final LevelUpRewardService service = new LevelUpRewardService(
        rebirthService, mock(PlayerClassService.class), mock(SkillTreeService.class),
        statusService, deathService, presentation
    );
    private final Player player = mock(Player.class);
    private final AstPlayer recipient = mock(AstPlayer.class);
    private final AccountModel previous = mock(AccountModel.class);
    private final AccountModel updated = mock(AccountModel.class);
    private final UUID playerId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(recipient.getBukkit()).thenReturn(player);
        when(player.isOnline()).thenReturn(true);
        when(player.getUniqueId()).thenReturn(playerId);
    }

    /** 転生完了と複数段階の同時昇格は、付与前の転生状態で一度だけ処理する。 */
    @Test
    void simultaneousLevelsAtRebirthCompletionRefillOnlyOnce() {
        when(updated.getLevel()).thenReturn(10);
        when(rebirthService.isActive(previous)).thenReturn(true);

        assertTrue(service.celebrate(recipient, new AccountExperienceResult(previous, updated, 500, 3, 5),
            new ClassExperienceResult(2, 4, 500, 2)));

        verify(statusService).restoreAfterLevelUp(recipient);
        verify(presentation).play(player, 10, true, 4);
    }

    /** クラスだけの昇格も補充し、プレイヤーレベルの昇格は報告しない。 */
    @Test
    void classOnlyLevelRefills() {
        service.celebrate(recipient, new AccountExperienceResult(previous, previous, 100, 0, 0),
            new ClassExperienceResult(2, 3, 100, 1));

        verify(statusService).restoreAfterLevelUp(recipient);
        verify(presentation).play(player, 0, false, 3);
    }

    /** レベルを上げずにEXPを得た場合は補充も演出要求も行わない。 */
    @Test
    void experienceWithoutLevelChangeDoesNotRefill() {
        assertFalse(service.celebrate(recipient, new AccountExperienceResult(previous, previous, 30, 0, 0),
            new ClassExperienceResult(2, 2, 30, 0)));

        verifyNoInteractions(statusService, presentation);
    }

    /** RPG内部の死亡状態でもクエスト等の昇格結果を受け取れるが、HP等の状態は変化させない。 */
    @Test
    void deadPlayerIsNotRefilled() {
        when(updated.getLevel()).thenReturn(11);
        when(deathService.isDead(playerId)).thenReturn(true);

        service.celebrate(recipient, new AccountExperienceResult(previous, updated, 100, 1, 0), null);

        verifyNoInteractions(statusService);
        verify(presentation).play(player, 11, false, 0);
    }
}
