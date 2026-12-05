package dev.astralrecord.dev2.feature.quest.service;

import org.junit.Test;

public final class GameplayTest {
    @Test public void defeatProgressAndPaidReport() throws Exception {
        QuestServiceFixture.defeatProgressAndPaidReport();
    }

    @Test public void delayedDefeatOnlyCountsForOriginalAcceptances() throws Exception {
        QuestServiceFixture.delayedDefeatOnlyCountsForOriginalAcceptances();
    }

    @Test public void questPersistenceAndProgress() throws Exception {
        QuestServiceFixture.main(new String[0]);
    }
}
