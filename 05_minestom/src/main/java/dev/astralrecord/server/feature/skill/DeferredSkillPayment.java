package dev.astralrecord.server.feature.skill;

import dev.astralrecord.server.feature.skill.SkillDefinition.Resource;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** 付与時の軽減込み費用。時間差の追撃で現在のマスターや装備から再計算しない。 */
public final class DeferredSkillPayment {
    private final Map<Resource, Double> costs;

    private DeferredSkillPayment(Map<Resource, Double> costs) { this.costs = Map.copyOf(costs); }

    public static DeferredSkillPayment capture(SkillDefinition.Resolved source, Map<String, Double> sourceStats) {
        var fixed = SkillCasting.costs(Objects.requireNonNull(source), Map.copyOf(sourceStats));
        if (fixed.values().stream().anyMatch(v -> !Double.isFinite(v) || v < 0))
            throw new IllegalArgumentException("追加発動の資源消費が不正です");
        return new DeferredSkillPayment(fixed);
    }

    public boolean consume(SkillCasting casting, BooleanSupplier ownerCurrent) {
        return consume(ownerCurrent, Objects.requireNonNull(casting)::consume);
    }

    public boolean consume(BooleanSupplier ownerCurrent, Predicate<Map<Resource,Double>> payer) {
        return Objects.requireNonNull(ownerCurrent).getAsBoolean() && Objects.requireNonNull(payer).test(costs);
    }
}
