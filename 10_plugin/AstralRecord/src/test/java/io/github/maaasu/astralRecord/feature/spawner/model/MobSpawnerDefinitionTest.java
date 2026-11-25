package io.github.maaasu.astralRecord.feature.spawner.model;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MobSpawnerDefinitionTest {

    private static final MobSpawnerEntry DAY = new MobSpawnerEntry("day", null, 1, MobSpawnerTimeOfDay.DAY);
    private static final MobSpawnerEntry NIGHT = new MobSpawnerEntry("night", null, 1, MobSpawnerTimeOfDay.NIGHT);
    private static final MobSpawnerEntry UNRESTRICTED = new MobSpawnerEntry("unrestricted", 1);

    /** 日没・夜明けの tick で抽選対象が切り替わり、時間帯未指定の Mob は両方で候補に残る。 */
    @Test
    void switchesOverworldCandidatesAtDuskAndDawn() {
        var definition = definition(List.of());

        assertEquals(List.of(UNRESTRICTED, DAY), definition.spawnCandidatesAt(0L, true));
        assertEquals(List.of(UNRESTRICTED, DAY), definition.spawnCandidatesAt(11_999L, true));
        assertEquals(List.of(UNRESTRICTED, NIGHT), definition.spawnCandidatesAt(12_000L, true));
        assertEquals(List.of(UNRESTRICTED, NIGHT), definition.spawnCandidatesAt(23_999L, true));
        assertEquals(List.of(UNRESTRICTED, DAY), definition.spawnCandidatesAt(24_000L, true));
        assertEquals(List.of(UNRESTRICTED, DAY, NIGHT), definition.spawnCandidatesAt(12_000L, false));
    }

    /** 共通の時間帯が優先され、日をまたいでも両方の条件を満たす Mob だけが候補になる。 */
    @Test
    void combinesSharedTimeWindowWithOverworldCandidates() {
        var definition = definition(List.of(new MobSpawnerTimeWindow(23_000L, 500L)));

        assertEquals(List.of(UNRESTRICTED, NIGHT), definition.spawnCandidatesAt(23_000L, true));
        assertEquals(List.of(UNRESTRICTED, DAY), definition.spawnCandidatesAt(500L, true));
        assertEquals(List.of(), definition.spawnCandidatesAt(501L, true));
        assertEquals(List.of(), definition.spawnCandidatesAt(501L, false));
    }

    /** サーバーレジストリを必要としない既定素材で、時間帯のテスト用定義を作成します。 */
    private MobSpawnerDefinition definition(List<MobSpawnerTimeWindow> windows) {
        return new MobSpawnerDefinition("spawner", null, 16.0D, Set.of(),
                List.of(UNRESTRICTED, DAY, NIGHT), windows, null, 100L, 100.0D, 8, 0, 18, 1);
    }
}
