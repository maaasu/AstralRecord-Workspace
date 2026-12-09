package dev.astralrecord.server.feature.quest.guide;

import dev.astralrecord.server.feature.quest.guide.GuideService.Chapter;
import dev.astralrecord.server.infrastructure.master.MasterData;
import java.io.IOException;
import java.util.List;

/** 定期通知用のガイド定義を、取得時に公開されていたマスターと組にして保持する。 */
public final class GuideReminderDefinitions {
    private static final System.Logger LOG = System.getLogger(GuideReminderDefinitions.class.getName());

    record Loaded(String revision, String generation, List<Chapter> chapters) {
        boolean matches(MasterData.Snapshot master) {
            return revision.equals(master.revision()) && generation.equals(master.generation());
        }
    }

    private final MasterData masters;
    private final GuideService.Requests requests;
    private volatile Loaded loaded;

    public GuideReminderDefinitions(MasterData masters, GuideService.Requests requests) {
        this.masters = masters;
        this.requests = requests;
    }

    /** 起動時とマスター確認後に、更新ワーカー上で未取得の公開版を読み込む。 */
    public void refresh() {
        var master = masters.snapshot();
        var previous = loaded;
        if (previous != null && previous.matches(master)) return;
        try {
            var chapters = GuideService.loadDefinitions(requests);
            if (masters.matchesLatestSeed(master)) loaded = new Loaded(master.revision(), master.generation(), chapters);
        } catch (IOException | RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "定期ガイド通知の定義を確認できませんでした。マスター版 "
                    + master.revision(), failure);
        }
    }

    Loaded current() {
        var definitions = loaded;
        return definitions != null && definitions.matches(masters.snapshot()) ? definitions : null;
    }
}
