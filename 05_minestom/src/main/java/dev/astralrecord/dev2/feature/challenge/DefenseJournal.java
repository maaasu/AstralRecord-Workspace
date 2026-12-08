package dev.astralrecord.dev2.feature.challenge;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static dev.astralrecord.dev2.feature.challenge.ChallengeMasterValues.*;

final class DefenseJournal {
    record Delivery(UUID runId, String action, JsonObject body) {
        Delivery {
            if (!action.equals("report") && !action.equals("rewards")) throw new IllegalArgumentException("不正な防衛戦操作");
            body = body.deepCopy();
        }
    }

    private final List<Delivery> pending = new ArrayList<>();

    List<Delivery> batch() {
        return List.copyOf(pending.subList(0, Math.min(16, pending.size())));
    }

    boolean pendingHeartbeat(UUID runId) {
        return pending.stream().anyMatch(delivery -> delivery.runId().equals(runId)
                && delivery.action().equals("report") && value(delivery.body(), "event") != null
                && "HEARTBEAT".equals(text(delivery.body(), "event")));
    }

    void add(List<Delivery> deliveries) {
        pending.addAll(deliveries);
    }

    void acknowledge(List<Delivery> delivered) {
        pending.removeAll(delivered);
    }
}
