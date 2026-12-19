package dev.astralrecord.server.feature.challenge.dungeon;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static dev.astralrecord.server.feature.challenge.dungeon.DungeonMapRoomState.*;

/** 挑戦インスタンスごとの部屋状態と、制圧の結果開ける接続。 */
public final class DungeonProgress {
    private final DungeonLayout layout;
    private final DungeonMapRoomState[] states;
    private final Set<Integer> keyLockedRooms = new HashSet<>();
    private final boolean hasEliteRooms;
    private volatile int cleared;

    public DungeonProgress(DungeonLayout layout) {
        this.layout = layout;
        states = new DungeonMapRoomState[layout.rooms().size()];
        Arrays.fill(states, LOCKED);
        states[layout.startRoomId()] = AVAILABLE;
        boolean elites = false;
        for (var room : layout.rooms()) {
            if (room.role() == DungeonLayout.RoomRole.TREASURE || room.role() == DungeonLayout.RoomRole.ELITE) {
                keyLockedRooms.add(room.id());
            }
            if (room.role() == DungeonLayout.RoomRole.ELITE) {
                elites = true;
            }
        }
        this.hasEliteRooms = elites;
    }

    public DungeonMapRoomState state(int id) {
        return id < 0 || id >= states.length ? LOCKED : states[id];
    }

    public int clearedCount() { return cleared; }

    public boolean isKeyLocked(int roomId) {
        return keyLockedRooms.contains(roomId);
    }

    public boolean unlockKey(int roomId) {
        return keyLockedRooms.remove(roomId);
    }

    public boolean canEnter(int roomId) {
        return state(roomId) == AVAILABLE && !isKeyLocked(roomId);
    }

    public boolean activate(int id) {
        if (state(id) != AVAILABLE || isKeyLocked(id) || id == layout.startRoomId()) return false;
        states[id] = ACTIVE;
        return true;
    }

    public boolean bossUnlockReady() {
        if (!hasEliteRooms) {
            return cleared >= states.length - 1;
        }
        for (var room : layout.rooms()) {
            if (room.role() == DungeonLayout.RoomRole.ELITE && state(room.id()) != CLEARED) {
                return false;
            }
        }
        return true;
    }

    public List<DungeonLayout.Connection> clear(int id) {
        if (state(id) != ACTIVE && !(id == layout.startRoomId() && state(id) == AVAILABLE))
            throw new IllegalStateException("部屋を制圧できない状態です: " + id);
        states[id] = CLEARED;
        cleared++;
        boolean bossReady = bossUnlockReady();
        var opened = layout.connections().stream().filter(edge -> state(edge.toRoomId()) == LOCKED)
                .filter(edge -> edge.toRoomId() == layout.bossRoomId()
                        ? (state(edge.fromRoomId()) == CLEARED && bossReady)
                        : edge.fromRoomId() == id)
                .toList();
        for (var edge : opened) states[edge.toRoomId()] = AVAILABLE;
        return opened;
    }

    /** 管理者スキップ用: ボス部屋以外をすべて制圧済みにし、ボス部屋を開放する。 */
    public List<DungeonLayout.Connection> skipToBoss() {
        int bossId = layout.bossRoomId();
        DungeonMapRoomState bossState = state(bossId);
        if (bossState == ACTIVE || bossState == CLEARED) return List.of();
        keyLockedRooms.clear();
        for (int id = 0; id < states.length; id++) {
            if (id != bossId) states[id] = CLEARED;
        }
        cleared = Math.max(0, states.length - 1);
        states[bossId] = AVAILABLE;
        return layout.connections();
    }
}
