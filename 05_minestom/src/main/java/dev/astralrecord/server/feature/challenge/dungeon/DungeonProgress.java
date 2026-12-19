package dev.astralrecord.server.feature.challenge.dungeon;

import java.util.Arrays;
import java.util.List;

import static dev.astralrecord.server.feature.challenge.dungeon.DungeonMapRoomState.*;

/** 挑戦インスタンスごとの部屋状態と、制圧の結果開ける接続。 */
public final class DungeonProgress {
    private final DungeonLayout layout;
    private final DungeonMapRoomState[] states;
    private volatile int cleared;

    public DungeonProgress(DungeonLayout layout) {
        this.layout = layout;
        states = new DungeonMapRoomState[layout.rooms().size()];
        Arrays.fill(states, LOCKED);
        states[layout.startRoomId()] = AVAILABLE;
    }

    public DungeonMapRoomState state(int id) {
        return id < 0 || id >= states.length ? LOCKED : states[id];
    }

    public int clearedCount() { return cleared; }

    public boolean activate(int id) {
        if (state(id) != AVAILABLE || id == layout.startRoomId()) return false;
        states[id] = ACTIVE;
        return true;
    }

    public List<DungeonLayout.Connection> clear(int id) {
        if (state(id) != ACTIVE && !(id == layout.startRoomId() && state(id) == AVAILABLE))
            throw new IllegalStateException("部屋を制圧できない状態です: " + id);
        states[id] = CLEARED;
        cleared++;
        var opened = layout.connections().stream().filter(edge -> state(edge.toRoomId()) == LOCKED)
                .filter(edge -> edge.toRoomId() == layout.bossRoomId()
                        ? cleared == states.length - 1 : edge.fromRoomId() == id)
                .toList();
        for (var edge : opened) states[edge.toRoomId()] = AVAILABLE;
        return opened;
    }

    /** 管理者スキップ用: ボス部屋以外をすべて制圧済みにし、ボス部屋を開放する。 */
    public List<DungeonLayout.Connection> skipToBoss() {
        int bossId = layout.bossRoomId();
        DungeonMapRoomState bossState = state(bossId);
        if (bossState == ACTIVE || bossState == CLEARED) return List.of();
        for (int id = 0; id < states.length; id++) {
            if (id != bossId) states[id] = CLEARED;
        }
        cleared = Math.max(0, states.length - 1);
        states[bossId] = AVAILABLE;
        return layout.connections();
    }
}
