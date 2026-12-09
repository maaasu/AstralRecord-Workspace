package dev.astralrecord.server.feature.challenge.defense;

import com.google.gson.JsonObject;
import net.minestom.server.coordinate.Pos;

import java.util.ArrayList;
import java.util.List;

import static dev.astralrecord.server.feature.challenge.ChallengeMasterValues.*;

public record DefenseSettings(String world, Pos entry, Pos core, List<Pos> spawns, double health, double defense,
                       int baseCount, int interval, int maxWave, int maxTick, int maxAlive,
                       double spawnScale, double healthScale, double damageScale,
                       double lateHealthScale, double lateDamageScale, int reconnectGrace,
                       int rewardInterval, int minimumActiveSeconds, int firstRewardLevel, int reviveProtection, int retaliationSeconds, double retaliationRange) {
    public static DefenseSettings read(JsonObject config) {
        String world = ref(config.get("worldName"), "world");
        Pos entry = position(config, "entry");
        Pos core = position(config, "core");
        List<Pos> spawns = new ArrayList<>();
        for (var point : array(config, "spawnPoints")) {
            var pos = point.getAsJsonObject();
            spawns.add(new Pos(number(pos, "x"), number(pos, "y"), number(pos, "z")));
        }
        if (spawns.isEmpty()) throw new IllegalArgumentException("防衛戦の出現地点が未設定です");
        int firstRewardLevel = Integer.MAX_VALUE;
        for (var entryTier : array(config, "rewardTiers")) {
            var tier = entryTier.getAsJsonObject();
            firstRewardLevel = Math.min(firstRewardLevel, integerAtLeast(tier, "requiredDefenseLevel", 1));
            integerAtLeast(tier, "orbQuantity", 1);
            ref(tier.get("orbItemId"), "item");
        }
        if (firstRewardLevel == Integer.MAX_VALUE) throw new IllegalArgumentException("防衛戦の報酬が未設定です");
        double health = number(config, "coreMaxHealth");
        if (health <= 0) throw new IllegalArgumentException("防衛核の最大HPが不正です");
        return new DefenseSettings(world, entry, core, List.copyOf(spawns), health, nonnegative(config, "coreDefense"),
                integerAtLeast(config, "baseSpawnCount", 1), integerAtLeast(config, "spawnIntervalSeconds", 1),
                integerAtLeast(config, "maxSpawnsPerWave", 1), integerAtLeast(config, "maxSpawnsPerTick", 1),
                integerAtLeast(config, "maxAliveEnemies", 1), nonnegative(config, "playerSpawnCoefficient"),
                nonnegative(config, "playerHealthCoefficient"), nonnegative(config, "playerDamageCoefficient"),
                nonnegative(config, "postMaxLevelHealthCoefficient"), nonnegative(config, "postMaxLevelDamageCoefficient"),
                integerAtLeast(config, "reconnectGraceSeconds", 0), integerAtLeast(config, "rewardEveryLevels", 1),
                integerAtLeast(config, "minimumActiveSeconds", 0), firstRewardLevel,
                integerAtLeast(config, "reviveProtectionSeconds", 0), integerAtLeast(config, "retaliationSeconds", 0),
                nonnegative(config, "retaliationRange"));
    }

    public static int level(long elapsedSeconds) {
        return (int) Math.min(Integer.MAX_VALUE, 1 + Math.max(0, elapsedSeconds) / 30);
    }

    public int waveSize(int count, int alive) {
        double desired = baseCount * (1 + extra(count) * spawnScale);
        return Math.max(0, Math.min(maxWave, Math.min(maxAlive - alive, (int) Math.ceil(desired))));
    }

    public double multiplier(int count, int waveLevel, int maxMobLevel, double playerScale, double lateScale) {
        double scale = (1 + extra(count) * playerScale) * (1 + Math.max(0, waveLevel - maxMobLevel) * lateScale);
        if (!Double.isFinite(scale)) throw new IllegalArgumentException("防衛戦の能力倍率が範囲外です");
        return scale;
    }

    private static int extra(int count) {
        return Math.max(0, count - 10);
    }

    private static Pos position(JsonObject config, String prefix) {
        return new Pos(number(config, prefix + "X"), number(config, prefix + "Y"), number(config, prefix + "Z"));
    }

    private static int integerAtLeast(JsonObject config, String name, int minimum) {
        int result = integer(config, name, -1);
        if (result < minimum) throw new IllegalArgumentException("防衛戦の設定値が範囲外です: " + name);
        return result;
    }

    private static double nonnegative(JsonObject config, String name) {
        double result = number(config, name);
        if (result < 0) throw new IllegalArgumentException("防衛戦の設定値が範囲外です: " + name);
        return result;
    }
}
