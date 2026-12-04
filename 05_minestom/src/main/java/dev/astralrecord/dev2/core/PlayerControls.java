package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.feature.character.CharacterState;
import java.io.IOException;
import java.util.UUID;

/** 接続の直列キューが所有する、Paperと共通の選択スロット・視線の保存状態。 */
final class PlayerControls {
    record Values(int slot, float yaw, float pitch) {
        Values {
            if (slot < 0 || slot > 8 || !Float.isFinite(yaw) || !Float.isFinite(pitch) || Math.abs(pitch) > 90) {
                throw new IllegalArgumentException("操作状態の値が不正です");
            }
            yaw %= 360;
            if (yaw >= 180) yaw -= 360;
            if (yaw < -180) yaw += 360;
            if (yaw == 0) yaw = 0;
            if (pitch == 0) pitch = 0;
        }
    }

    interface Writer { int save(UUID operation, int version, Values values) throws IOException; }
    private record Pending(UUID operation, Values values) {}

    private final UUID account;
    private int version;
    private Values saved;
    private Pending pending;

    PlayerControls(CharacterState state) {
        this(state.accountId(), state.controlsVersion(), new Values(state.selectedHotbarSlot(), state.yaw(), state.pitch()));
    }

    PlayerControls(UUID account, int version, Values saved) {
        this.account = account;
        this.version = version;
        this.saved = saved;
    }

    UUID account() { return account; }

    void flush(Values latest, Writer writer) throws IOException {
        while (pending != null || !saved.equals(latest)) {
            if (pending == null) pending = new Pending(UUID.randomUUID(), latest);
            int next = writer.save(pending.operation(), version, pending.values());
            if (next != version + 1) throw new IOException("操作状態の保存結果の版が一致しません");
            saved = pending.values();
            version = next;
            pending = null;
        }
    }
}
