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
    private final Set<Integer> unblessedEliteRooms = new HashSet<>();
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
                unblessedEliteRooms.add(room.id());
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
        if (!unblessedEliteRooms.isEmpty()) {
            return false;
        }
        for (var room : layout.rooms()) {
            if (room.role() == DungeonLayout.RoomRole.ELITE && state(room.id()) != CLEARED) {
                return false;
            }
        }
        return true;
    }

    /** エリート部屋の祝福確定を記録し、これによりボス部屋が開放可能になればその接続を返す。 */
    public List<DungeonLayout.Connection> completeEliteBlessing(int roomId) {
        unblessedEliteRooms.remove(roomId);
        if (!bossUnlockReady()) return List.of();
        int bossId = layout.bossRoomId();
        if (state(bossId) != LOCKED) return List.of();
        var opened = layout.connections().stream()
                .filter(edge -> edge.toRoomId() == bossId && state(edge.fromRoomId()) == CLEARED)
                .toList();
        for (var edge : opened) states[edge.toRoomId()] = AVAILABLE;
        return opened;
    }

    public int pendingBlessingCount() {
        int count = 0;
        for (int roomId : unblessedEliteRooms) {
            if (state(roomId) == CLEARED) count++;
        }
        return count;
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
        unblessedEliteRooms.clear();
        for (int id = 0; id < states.length; id++) {
            if (id != bossId) states[id] = CLEARED;
        }
        cleared = Math.max(0, states.length - 1);
        states[bossId] = AVAILABLE;
        return layout.connections();
    }
}
