package io.github.maaasu.astralRecord.feature.player.service;

import io.github.maaasu.astralRecord.feature.account.model.AccountExperienceResult;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.death.PlayerDeathService;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import io.github.maaasu.astralRecord.feature.player.view.LevelUpPresentation;
import io.github.maaasu.astralRecord.feature.playerclass.PlayerClassService;
import io.github.maaasu.astralRecord.feature.playerclass.model.ClassExperienceResult;
import io.github.maaasu.astralRecord.feature.rebirth.service.RebirthService;
import io.github.maaasu.astralRecord.feature.skilltree.service.SkillTreeService;
import io.github.maaasu.astralRecord.feature.status.service.StatusService;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 通常の経験値報酬と、レベル上昇後の戦闘リソース補充・演出を扱います。
 */
public final class LevelUpRewardService {
    private final RebirthService rebirthService;
    private final PlayerClassService playerClassService;
    private final SkillTreeService skillTreeService;
    private final StatusService statusService;
    private final PlayerDeathService deathService;
    private final LevelUpPresentation presentation;

    /**
     * 経験値とレベルアップ処理に使うサービスを設定します。
     *
     * @param rebirthService プレイヤー経験値・転生報酬の反映
     * @param playerClassService クラス経験値の反映
     * @param skillTreeService レベル由来の派生状態の更新
     * @param statusService 戦闘リソースの補充
     * @param deathService 死亡中の補充を抑止する判定
     * @param presentation レベルアップ演出
     */
    public LevelUpRewardService(
        @NotNull RebirthService rebirthService,
        @NotNull PlayerClassService playerClassService,
        @NotNull SkillTreeService skillTreeService,
        @NotNull StatusService statusService,
        @NotNull PlayerDeathService deathService,
        @NotNull LevelUpPresentation presentation
    ) {
        this.rebirthService = rebirthService;
        this.playerClassService = playerClassService;
        this.skillTreeService = skillTreeService;
        this.statusService = statusService;
        this.deathService = deathService;
        this.presentation = presentation;
    }

    /**
     * 討伐・採集で確定した経験値を付与し、昇格があれば既存のチャット通知と演出を実行します。
     * Bukkit メインスレッドから呼び出してください。報酬対象者とAFKの判定は呼出側で済ませます。
     *
     * @param recipient 報酬対象プレイヤー
     * @param experience 付与する経験値（正数）
     * @throws IllegalStateException プレイヤーまたは転生報酬の状態を更新できない場合
     */
    public void grantExperience(@NotNull AstPlayer recipient, int experience) {
        AccountExperienceResult progress = rebirthService.grantExperience(recipient, experience);
        ClassExperienceResult classProgress = playerClassService.grantClassExperience(recipient, experience);
        recipient.setAccount(progress.updatedAccount());
        if (!recipient.getBukkit().isOnline() || (!progress.leveledUp() && !classProgress.getLeveledUp())) {
            return;
        }
        if (progress.leveledUp()) {
            if (rebirthService.isActive(progress.previousAccount())) {
                PlayerMessageService.getInstance().send(recipient, PlayerMsgId.P_7190,
                    progress.updatedAccount().getLevel(), progress.grantedExperience());
            } else {
                PlayerMessageService.getInstance().send(recipient, PlayerMsgId.P_5835,
                    progress.updatedAccount().getLevel(), progress.grantedExperience(), progress.levelUps());
            }
        }
        if (classProgress.getLeveledUp()) {
            PlayerMessageService.getInstance().send(recipient, PlayerMsgId.P_5847,
                classProgress.getUpdatedLevel(), classProgress.getGrantedExperience(), classProgress.getClassPointGains());
        }
        skillTreeService.refreshProgressDerivedState(recipient);
        celebrate(recipient, progress, classProgress);
    }

    /**
     * 派生ステータスの更新後、上がったレベルをまとめて演出し、戦闘リソースを一度補充します。
     * Bukkit メインスレッドから、報酬の確定後に一度呼び出してください。
     *
     * @param recipient 報酬対象プレイヤー
     * @param progress 今回のプレイヤー経験値反映結果
     * @param classProgress 今回のクラス経験値反映結果。クラス経験値を付与しない場合は null
     * @return オンラインの昇格者へレベルアップ演出を実行した場合は true
     */
    public boolean celebrate(
        @NotNull AstPlayer recipient,
        @NotNull AccountExperienceResult progress,
        @Nullable ClassExperienceResult classProgress
    ) {
        int playerLevel = progress.leveledUp() ? progress.updatedAccount().getLevel() : 0;
        int classLevel = classProgress != null && classProgress.getLeveledUp() ? classProgress.getUpdatedLevel() : 0;
        Player player = recipient.getBukkit();
        if ((playerLevel == 0 && classLevel == 0) || !player.isOnline()) {
            return false;
        }
        if (!player.isDead() && !deathService.isDead(player.getUniqueId())) {
            statusService.restoreAfterLevelUp(recipient);
        }
        presentation.play(player, playerLevel, rebirthService.isActive(progress.previousAccount()), classLevel);
        return true;
    }
}
