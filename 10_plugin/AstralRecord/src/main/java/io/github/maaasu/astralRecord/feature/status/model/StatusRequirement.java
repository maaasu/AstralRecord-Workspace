package io.github.maaasu.astralRecord.feature.status.model;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.function.ToDoubleFunction;

/** 基本能力値と必要な下限値の組み合わせです。 */
public record StatusRequirement(StatusType status, double value) {
    /** 基本能力値と有限の正数だけを受け付けます。 */
    public StatusRequirement {
        if (status == null || status.getCategory() != StatusType.Category.PRIMARY
            || !Double.isFinite(value) || value <= 0.0D) {
            throw new IllegalArgumentException("requiredStatuses requires a PRIMARY status and a positive finite value");
        }
    }

    /**
     * マスターの能力値条件を検証し、定義順の不変リストを返します。
     * @param raw 未指定なら null。指定時は status と value を持つオブジェクトの配列
     * @return 検証済みの条件
     * @throws IllegalArgumentException 型、能力値、下限値、重複に違反した場合
     */
    public static List<StatusRequirement> parse(@Nullable JsonElement raw) {
        if (raw == null) return List.of();
        if (!raw.isJsonArray()) {
            throw new IllegalArgumentException("requiredStatuses must be an array");
        }
        List<StatusRequirement> requirements = new ArrayList<>();
        var seen = EnumSet.noneOf(StatusType.class);
        for (JsonElement entry : raw.getAsJsonArray()) {
            if (!(entry instanceof JsonObject object)
                || !(object.get("status") instanceof JsonPrimitive id) || !id.isString()
                || !(object.get("value") instanceof JsonPrimitive value) || !value.isNumber()) {
                throw new IllegalArgumentException("requiredStatuses entries must have a string status and numeric value");
            }
            var requirement = new StatusRequirement(StatusType.fromId(id.getAsString()), value.getAsDouble());
            if (!seen.add(requirement.status())) {
                throw new IllegalArgumentException("Duplicate requiredStatuses status: " + id.getAsString());
            }
            requirements.add(requirement);
        }
        return List.copyOf(requirements);
    }

    /**
     * 最初に不足している条件とその現在値を返します。
     * @param requirements 定義順の条件
     * @param current 能力値種別に対応する現在値
     * @return 最初の不足。すべて満たす場合は null
     */
    public static @Nullable Shortfall firstShortfall(
        List<StatusRequirement> requirements, ToDoubleFunction<StatusType> current
    ) {
        for (StatusRequirement requirement : requirements) {
            double actual = current.applyAsDouble(requirement.status());
            if (!(actual >= requirement.value())) return new Shortfall(requirement, actual);
        }
        return null;
    }

    /** 表示用に小数末尾のゼロを省いた能力値を返します。 */
    public static String format(double value) {
        return Double.isFinite(value) ? BigDecimal.valueOf(value).stripTrailingZeros().toPlainString() : Double.toString(value);
    }

    /** 不足した条件と、その判定に使った現在値です。 */
    public record Shortfall(StatusRequirement requirement, double current) {}
}
