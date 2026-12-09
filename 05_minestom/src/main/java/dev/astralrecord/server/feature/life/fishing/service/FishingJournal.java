package dev.astralrecord.server.feature.life.fishing.service;

import java.io.IOException;

/** 1回の釣果の操作状態を、その応答の照合が終わるまで保持する。 */
public final class FishingJournal implements FishingSettlement.Journal {
    private FishingSettlement.Entry entry;

    @Override public synchronized FishingSettlement.Entry findOrCreate(FishingSettlement.Intent intent) throws IOException {
        if (entry == null) entry = new FishingSettlement.Entry(intent, FishingSettlement.State.NEW, null);
        if (!entry.intent().equals(intent)) throw new IOException("釣果の操作が一致しません");
        return entry;
    }

    @Override public synchronized boolean replace(FishingSettlement.Entry expected, FishingSettlement.Entry next) throws IOException {
        if (!expected.intent().equals(next.intent())) throw new IOException("釣果台帳の操作が一致しません");
        var from = expected.state();
        var to = next.state();
        if (!(from == FishingSettlement.State.NEW
                && (to == FishingSettlement.State.PENDING || to == FishingSettlement.State.DISCARDED))
                && !(from == FishingSettlement.State.PENDING
                && (to == FishingSettlement.State.SAVED || to == FishingSettlement.State.REJECTED)))
            throw new IOException("釣果台帳の状態変更は許可されていません");
        if (!expected.equals(entry)) return false;
        entry = next;
        return true;
    }
}
