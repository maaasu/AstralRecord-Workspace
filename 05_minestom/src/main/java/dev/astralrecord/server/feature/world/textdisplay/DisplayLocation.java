package dev.astralrecord.server.feature.world.textdisplay;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minestom.server.coordinate.Pos;

/** Paper のワールド名と Dev2 のワールド ID のどちらも、解決時まで原文を保持する。 */
public record DisplayLocation(String world, Pos position) {
    public DisplayLocation {
        if (world == null || world.isBlank() || !Double.isFinite(position.x())
                || !Double.isFinite(position.y()) || !Double.isFinite(position.z())
                || !Float.isFinite(position.yaw()) || !Float.isFinite(position.pitch())) {
            throw new IllegalArgumentException("ワールド名または座標が無効です。");
        }
    }

    public static DisplayLocation read(Map<?, ?> row, boolean requireDirection) {
        String world = requiredString(row, "world");
        return new DisplayLocation(world, new Pos(number(row, "x", true), number(row, "y", true),
                number(row, "z", true), (float) number(row, "yaw", requireDirection),
                (float) number(row, "pitch", requireDirection)));
    }

    public Map<String, Object> toRow() {
        var row = new LinkedHashMap<String, Object>();
        row.put("world", world);
        row.put("x", position.x());
        row.put("y", position.y());
        row.put("z", position.z());
        row.put("yaw", (double) position.yaw());
        row.put("pitch", (double) position.pitch());
        return row;
    }

    static String requiredString(Map<?, ?> row, String field) {
        if (row.get(field) instanceof String text && !text.isBlank()) return text;
        throw new IllegalArgumentException(field + " の文字列が必要です。");
    }

    private static double number(Map<?, ?> row, String field, boolean required) {
        if (!required && !row.containsKey(field)) return 0;
        if (row.get(field) instanceof Number number) return number.doubleValue();
        throw new IllegalArgumentException(field + " の数値が必要です。");
    }
}
