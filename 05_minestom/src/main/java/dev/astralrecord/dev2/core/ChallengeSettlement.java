package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.core.ChallengeJournal.Event;
import dev.astralrecord.dev2.core.ChallengeJournal.Stage;
import dev.astralrecord.dev2.feature.quest.service.QuestService.RewardUnavailable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

final class ChallengeSettlement {
    enum Outcome { SETTLED, ITEMS_WAITING, WAITING }

    interface Rewards {
        /** 経験値・ゴールド・討伐記録・ドロップを元の操作IDでまとめて保存する。 */
        void full(Event event) throws IOException;

        /** ドロップを除いた進行分を専用の操作IDで保存する。 */
        void progress(Event part) throws IOException;

        /** ドロップだけを専用の操作IDで保存する。 */
        void items(Event part) throws IOException;
    }

    private ChallengeSettlement() {}

    static UUID progressOperation(Event event) {
        return UUID.nameUUIDFromBytes(("astralrecord:challenge:v1:progress:" + event.operation()).getBytes(StandardCharsets.UTF_8));
    }

    static UUID itemsOperation(Event event) {
        return UUID.nameUUIDFromBytes(("astralrecord:challenge:v1:items:" + event.operation()).getBytes(StandardCharsets.UTF_8));
    }

    static Event progressPart(Event event) {
        return new Event(progressOperation(event), event.owner(), event.account(), event.createdAt(), event.subject(),
                event.category(), event.experience(), List.of(), event.gold());
    }

    static Event itemsPart(Event event) {
        return new Event(itemsOperation(event), event.owner(), event.account(), event.createdAt(), event.subject(),
                event.category(), 0, event.drops(), 0);
    }

    static Outcome settle(ChallengeJournal journal, Event event, Rewards rewards) throws IOException {
        if (event.stage() == Stage.FULL) {
            try {
                rewards.full(event);
            } catch (RewardUnavailable unavailable) {
                if (!"reward_no_space".equals(unavailable.getMessage())) throw unavailable;
                if (event.drops().isEmpty()) return Outcome.WAITING;
                // 進行分の保存後に中断しても、一括保存へ戻らないよう先に分割を記録する。
                return settleSplit(journal, journal.advance(event, Stage.SPLIT), rewards);
            }
            journal.acknowledge(event);
            return Outcome.SETTLED;
        }
        return settleSplit(journal, event, rewards);
    }

    private static Outcome settleSplit(ChallengeJournal journal, Event event, Rewards rewards) throws IOException {
        if (event.stage() == Stage.SPLIT) {
            try {
                rewards.progress(progressPart(event));
            } catch (RewardUnavailable unavailable) {
                if (!"reward_no_space".equals(unavailable.getMessage())) throw unavailable;
                return Outcome.WAITING;
            }
            event = journal.advance(event, Stage.ITEMS);
        }
        // 受領済みでファイルが消えていた場合、advance は渡された段階を返す。
        if (event.stage() != Stage.ITEMS) return Outcome.SETTLED;
        try {
            rewards.items(itemsPart(event));
        } catch (RewardUnavailable unavailable) {
            if (!"reward_no_space".equals(unavailable.getMessage())) throw unavailable;
            return Outcome.ITEMS_WAITING;
        }
        journal.acknowledge(event);
        return Outcome.SETTLED;
    }
}
