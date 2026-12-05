package dev.astralrecord.dev2.feature.challenge;

import dev.astralrecord.dev2.feature.mob.DungeonMobProfile;
import static org.junit.Assert.*;
import static dev.astralrecord.dev2.feature.challenge.DungeonMapRoomState.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.*;
import org.junit.Test;

public class DungeonLayoutPlannerTest {
    static JsonObject master() {
        return JsonParser.parseString("""
                {"generation":{"area":{"width":96,"depth":88},"roomCount":{"min":6,"max":8},
                  "roomSize":{"min":9,"max":17},"bossRoomSize":{"min":15,"max":21},
                  "roomTypes":[{"type":"STANDARD","weight":2},{"type":"COLLAPSED","weight":1}]},
                 "encounter":{"normalMobPool":[{"mobId":"mob:low","level":4},{"mobId":"mob:high","level":15}],
                  "firstCombatRoomMaxMobLevel":5,"ensureMobVariety":true,"mobsPerRoom":{"min":2,"max":2},
                  "bossMobId":"mob:boss","bossMobLevel":22}}
                """).getAsJsonObject();
    }

    // 移植元の DungeonLayoutPlanner を実行した結果。通路は端点と全屈曲点で表し、全マスへ展開して比較する。
    @Test public void matchesPaperSeed17() {
        verify(17, """
                0 9,13,20,28 RECTANGLE STANDARD START 0
                1 29,71,44,85 RECTANGLE STANDARD BOSS 3
                2 39,14,53,25 RECTANGLE STANDARD NORMAL 1
                3 40,32,56,42 RECTANGLE STANDARD NORMAL 2
                4 75,3,87,15 RECTANGLE STANDARD NORMAL 5
                5 63,40,74,56 RECTANGLE STANDARD NORMAL 3
                6 84,45,92,54 RECTANGLE STANDARD NORMAL 4
                """, """
                3>1 48,37 48,78 36,78
                0>2 14,20 46,20 46,19
                2>3 46,19 46,37 48,37
                6>4 88,49 88,9 81,9
                3>5 48,37 68,37 68,48
                5>6 68,48 88,48 88,49
                """);
    }

    @Test public void matchesPaperSeed194() {
        verify(194, """
                0 5,12,20,20 CYLINDER COLLAPSED START 0
                1 9,40,21,49 RECTANGLE STANDARD NORMAL 1
                2 13,70,23,79 RECTANGLE STANDARD NORMAL 2
                3 37,5,48,13 RECTANGLE STANDARD NORMAL 1
                4 55,23,66,36 RECTANGLE STANDARD NORMAL 2
                5 52,51,64,61 RECTANGLE STANDARD NORMAL 3
                6 62,72,74,81 CYLINDER COLLAPSED NORMAL 4
                7 79,41,93,55 RECTANGLE STANDARD BOSS 4
                """, """
                0>1 12,16 12,44 15,44
                1>2 15,44 15,74 18,74
                0>3 12,16 42,16 42,9
                3>4 42,9 60,9 60,29
                4>5 60,29 60,56 58,56
                5>6 58,56 58,76 68,76
                5>7 58,56 86,56 86,48
                """);
    }

    @Test public void cancelsDuringFirstRouteSearch() {
        var checks = new java.util.concurrent.atomic.AtomicInteger();
        var planner = new DungeonLayoutPlanner(() -> {
            if (checks.incrementAndGet() == 4) throw new java.util.concurrent.CancellationException();
        });
        assertThrows(java.util.concurrent.CancellationException.class,
                () -> planner.plan(DungeonGeneration.read(master()), 194));
        assertEquals(4, checks.get());
    }

    @Test public void sharedMapSlotSeparatesOpenAndClosedDirections() {
        var layout = new DungeonLayoutPlanner().plan(DungeonGeneration.read(master()), 194);
        var progress = new DungeonProgress(layout);
        // 北東は 0→1、東南は 1→2。共有する東は、いずれかが開通すれば開通表示。
        var slot = new DungeonMapLayoutPlanner.CorridorPlacement(0, 12, 7, Map.of(0, 3, 1, 6));
        assertEquals(new ChallengeRuns.MapCorridor(0, 12, 0, 7),
                ChallengeRuns.MapCorridor.snapshot(slot, layout, progress));
        progress.clear(0);
        assertEquals(new ChallengeRuns.MapCorridor(0, 12, 3, 4),
                ChallengeRuns.MapCorridor.snapshot(slot, layout, progress));
        progress.activate(1);
        progress.clear(1);
        assertEquals(new ChallengeRuns.MapCorridor(0, 12, 7, 0),
                ChallengeRuns.MapCorridor.snapshot(slot, layout, progress));
    }

    @Test public void roomAtAcceptsIndoorJumpsAndRejectsRoofAndSubfloor() {
        var rooms = new DungeonRooms(master(), 194, DungeonMobProfile::standard);
        int id = rooms.layout.startRoomId();
        var feet = rooms.center(id);
        assertEquals(id, rooms.roomAt(feet));
        assertEquals(id, rooms.roomAt(feet.add(0, 1.25, 0)));
        int roof = rooms.layout.baseY() + rooms.layout.roomHeight() - 1;
        assertEquals(id, rooms.roomAt(feet.withY(roof - .01)));
        assertEquals(-1, rooms.roomAt(feet.withY(roof)));
        assertEquals(-1, rooms.roomAt(feet.withY(roof + 1)));
        assertEquals(-1, rooms.roomAt(feet.sub(0, .01, 0)));
        assertEquals(-1, rooms.roomAt(feet.sub(0, 2, 0)));
    }

    private static void verify(long seed, String rooms, String edges) {
        var layout = new DungeonLayoutPlanner().plan(DungeonGeneration.read(master()), seed);
        assertEquals(rooms.lines().toList(), layout.rooms().stream().map(r -> {
            var b = r.bounds();
            return "%d %d,%d,%d,%d %s %s %s %d".formatted(r.id(), b.minX(), b.minZ(), b.maxX(), b.maxZ(),
                    r.shape(), r.type(), r.role(), r.distanceFromStart());
        }).toList());
        assertEquals(DungeonLayout.RoomRole.START, layout.rooms().get(layout.startRoomId()).role());
        assertEquals(DungeonLayout.RoomRole.BOSS, layout.rooms().get(layout.bossRoomId()).role());
        var expected = edges.lines().toList();
        assertEquals(expected.size(), layout.connections().size());
        for (int id = 0; id < expected.size(); id++) {
            var edge = layout.connections().get(id);
            String[] parts = expected.get(id).split(" ");
            assertEquals(id, edge.id());
            assertEquals(parts[0], edge.fromRoomId() + ">" + edge.toRoomId());
            List<DungeonLayout.Point> line = new ArrayList<>();
            for (int i = 1; i < parts.length; i++) {
                String[] pair = parts[i].split(",");
                var end = new DungeonLayout.Point(Integer.parseInt(pair[0]), Integer.parseInt(pair[1]));
                if (line.isEmpty()) line.add(end);
                while (!line.getLast().equals(end)) {
                    var last = line.getLast();
                    line.add(new DungeonLayout.Point(last.x() + Integer.compare(end.x(), last.x()),
                            last.z() + Integer.compare(end.z(), last.z())));
                }
            }
            assertEquals(line, edge.centerLine());
        }
    }

    @Test public void branchesUnlockIndependentlyAndBossWaitsForLastLeaf() {
        var layout = new DungeonLayoutPlanner().plan(DungeonGeneration.read(master()), 194);
        var progress = new DungeonProgress(layout);
        assertEquals(List.of(1, 3), children(progress, 0));
        assertFalse(progress.activate(2));
        assertTrue(progress.activate(1));
        assertTrue(progress.activate(3));
        assertEquals(List.of(4), children(progress, 3));
        assertEquals(LOCKED, progress.state(2));
        for (int room : List.of(4, 5, 6)) {
            assertTrue(progress.activate(room));
            progress.clear(room);
            assertEquals(LOCKED, progress.state(7));
        }
        assertEquals(List.of(2), children(progress, 1));
        assertTrue(progress.activate(2));
        assertEquals(List.of(7), children(progress, 2));
        assertTrue(progress.activate(7));
        assertFalse(progress.activate(7));
        progress.clear(7);
        assertEquals(CLEARED, progress.state(7));
    }

    private static List<Integer> children(DungeonProgress progress, int room) {
        return progress.clear(room).stream().map(DungeonLayout.Connection::toRoomId).toList();
    }

    @Test public void implicitLevelsUseResolvedMobProfilesBeforeFirstRoomDraw() {
        var raw = master();
        for (var value : raw.getAsJsonObject("encounter").getAsJsonArray("normalMobPool"))
            value.getAsJsonObject().remove("level");
        var rooms = new DungeonRooms(raw, 194, (id, level) -> switch (id) {
            case "low" -> new DungeonMobProfile(5, .6, 1.8);
            case "high" -> new DungeonMobProfile(6, 2.0, 2.0);
            default -> DungeonMobProfile.standard(id, level);
        });
        for (int id : List.of(1, 3)) assertTrue(rooms.foes(id).stream().allMatch(mob -> mob.level() == 5));
        assertEquals(List.of(5, 6), rooms.foes(2).stream().map(DungeonRooms.Foe::level).toList());
    }

    @Test public void defaultsMatchPaperAndFirstCombatPoolUsesDistance() {
        var generation = DungeonGeneration.read(new JsonObject());
        assertEquals(128, generation.areaWidth());
        assertEquals(128, generation.areaDepth());
        assertEquals(new DungeonGeneration.IntRange(7, 11), generation.roomCount());
        assertEquals(new DungeonGeneration.IntRange(11, 23), generation.roomSize());
        assertEquals(generation.roomSize(), generation.bossRoomSize());
        var rooms = new DungeonRooms(master(), 194, DungeonMobProfile::standard);
        for (var room : rooms.layout.rooms()) {
            var foes = rooms.foes(room.id());
            switch (room.role()) {
                case START -> assertTrue(foes.isEmpty());
                case BOSS -> {
                    assertEquals(List.of("boss"), foes.stream().map(DungeonRooms.Foe::id).toList());
                    assertTrue(rooms.center(room.id()).samePoint(foes.getFirst().position()));
                }
                case NORMAL -> {
                    assertEquals(room.distanceFromStart() == 1 ? List.of("low", "low") : List.of("low", "high"),
                            foes.stream().map(DungeonRooms.Foe::id).toList());
                    assertFalse(foes.getFirst().position().samePoint(foes.getLast().position()));
                    for (var foe : foes) assertEquals(room.id(), rooms.roomAt(foe.position()));
                }
            }
        }
    }
}
