package dev.astralrecord.server.feature.life.fishing.service;

import java.util.Map;
import java.util.UUID;

/** 対応する操作の保存を確認した後にだけ通知する釣果。 */
public record FishingReceipt(UUID operation, Map<String, Long> accepted, Map<String, Long> discarded,
                             int remainingBagSlots, boolean consumedBagSlot) {
    public FishingReceipt {
        accepted = Map.copyOf(accepted);
        discarded = Map.copyOf(discarded);
    }
}
