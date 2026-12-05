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

    record Departure(UUID operation, int version, Values values, Values latest) {}

    Departure departure(Values latest) {
        if (pending == null && !saved.equals(latest)) pending = new Pending(UUID.randomUUID(), latest);
        return pending == null ? null : new Departure(pending.operation(), version, pending.values(), latest);
    }

    static PlayerControls restoreDeparture(UUID account, Departure state) throws IOException {
        if (state.operation() == null || state.values() == null || state.latest() == null || state.version() < 0)
            throw new IOException("操作状態の保留記録が不正です");
        var controls = new PlayerControls(account, state.version(), state.values());
        controls.pending = new Pending(state.operation(), state.values());
        return controls;
    }

    void flush(Values latest, Writer writer) throws IOException {
        Departure sent;
        while ((sent = departure(latest)) != null)
            acknowledge(sent, writer.save(sent.operation(), sent.version(), sent.values()));
    }

    void acknowledge(Departure sent, int next) throws IOException {
        if (pending == null || !pending.operation().equals(sent.operation()) || next != version + 1)
            throw new IOException("操作状態の保存結果の版が一致しません");
        saved = pending.values();
        version = next;
        pending = null;
    }
}
