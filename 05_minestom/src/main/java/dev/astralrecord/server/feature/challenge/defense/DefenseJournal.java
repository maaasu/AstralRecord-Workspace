package dev.astralrecord.server.feature.challenge.defense;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static dev.astralrecord.server.feature.challenge.ChallengeMasterValues.*;

public final class DefenseJournal {
    public record Delivery(UUID runId, String action, JsonObject body) {
        public Delivery {
            if (!action.equals("report") && !action.equals("rewards")) throw new IllegalArgumentException("不正な防衛戦操作");
            body = body.deepCopy();
        }
    }

    private final List<Delivery> pending = new ArrayList<>();

    public List<Delivery> batch() {
        return List.copyOf(pending.subList(0, Math.min(16, pending.size())));
    }

    public boolean pendingHeartbeat(UUID runId) {
        return pending.stream().anyMatch(delivery -> delivery.runId().equals(runId)
                && delivery.action().equals("report") && value(delivery.body(), "event") != null
                && "HEARTBEAT".equals(text(delivery.body(), "event")));
    }

    public void add(List<Delivery> deliveries) {
        pending.addAll(deliveries);
    }

    public void acknowledge(List<Delivery> delivered) {
        pending.removeAll(delivered);
    }
}
