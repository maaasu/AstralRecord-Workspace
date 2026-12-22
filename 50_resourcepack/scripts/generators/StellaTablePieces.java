package dev.astralrecord.server.feature.world.stellaseed;

import com.google.gson.Gson;
import dev.astralrecord.server.feature.world.stellaseed.StellaMapTable.Piece;
import dev.astralrecord.server.feature.world.stellaseed.StellaMapTable.Site;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 統合版パックの制作時だけ、Java版と同じメソッドから測量卓を原寸で取り出す。 */
public final class StellaTablePieces {
    private final Map<String, Map<String, List<Object>>> models = new LinkedHashMap<>();

    private void put(String model, String bone, List<Piece> pieces) {
        if (pieces.isEmpty()) return;
        var cubes = new ArrayList<Object>();
        for (var p : pieces) {
            cubes.add(List.of(p.material().key().value(), p.x(), p.y(), p.z(), p.w(), p.h(), p.d(), p.yaw()));
        }
        models.computeIfAbsent(model, ignored -> new LinkedHashMap<>()).put(bone, cubes);
    }

    private static List<Piece> miniature(StellaSeedArea area, boolean cleared) {
        var parts = new ArrayList<Piece>();
        StellaMapTable.miniature(parts, new Site(0, 0, area, cleared), 1.0);
        return parts;
    }

    private void export(Path output) throws IOException {
        var table = new ArrayList<Piece>();
        StellaMapTable.rim(table);
        put("table", "piece", table);
        put("hub", "piece", miniature(null, true));
        for (var area : StellaSeedArea.values()) {
            var open = miniature(area, false);
            var cleared = miniature(area, true);
            // 共通の造形は1回だけ登録し、クリア状況で変化する部分だけを切り替える。
            var common = new ArrayList<>(open);
            common.retainAll(cleared);
            open.removeAll(common);
            cleared.removeAll(common);
            put(area.id(), "piece", common);
            put(area.id(), "slate", open);
            put(area.id(), "gold", cleared);
        }
        Files.writeString(output, new Gson().toJson(models));
    }

    public static void main(String[] args) throws IOException {
        new StellaTablePieces().export(Path.of(args[0]));
    }
}
