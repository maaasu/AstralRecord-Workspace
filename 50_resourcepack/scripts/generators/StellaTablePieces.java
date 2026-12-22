package dev.astralrecord.server.feature.world.stellaseed;

import com.google.gson.Gson;
import dev.astralrecord.server.feature.world.stellaseed.StellaMapTable.Piece;
import dev.astralrecord.server.feature.world.stellaseed.StellaMapTable.Site;
import dev.astralrecord.server.feature.world.stellaseed.StellaMapViewState.ControlAction;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minestom.server.instance.block.Block;

/** 統合版・Java 版パックの制作時だけ、Java 実装と同じ造形メソッドから全モデルを原寸で取り出す。 */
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

    private void putVariant(String key, List<Piece> open, List<Piece> cleared) {
        var common = new ArrayList<>(open);
        common.retainAll(cleared);
        var slateOnly = new ArrayList<>(open);
        slateOnly.removeAll(common);
        var goldOnly = new ArrayList<>(cleared);
        goldOnly.removeAll(common);
        put(key, "piece", common);
        put(key, "slate", slateOnly);
        put(key, "gold", goldOnly);
    }

    private static List<Piece> miniature(StellaSeedArea area, boolean cleared) {
        var parts = new ArrayList<Piece>();
        StellaMapTable.miniatureAt(parts, new Site(0, 0, area, cleared), 0, 0, 1.0);
        return parts;
    }

    private static List<Piece> miniatureLod(StellaSeedArea area, boolean cleared) {
        var parts = new ArrayList<Piece>();
        StellaMapTable.miniatureLodAt(parts, new Site(0, 0, area, cleared), 0, 0, 1.0);
        return parts;
    }

    private static List<Piece> dotModel(StellaSeedArea area, boolean cleared) {
        Block core = switch (area) {
            case PLAINS -> Block.MOSS_BLOCK;
            case FOREST -> Block.GREEN_CONCRETE;
            case DESERT -> Block.RED_SANDSTONE;
            case SNOW -> Block.SNOW_BLOCK;
            case RUINS -> Block.STONE_BRICKS;
            case CRYSTAL_CAVE -> Block.AMETHYST_BLOCK;
        };
        double rimH = 0.030;
        double coreH = cleared ? 0.062 : 0.048;
        return List.of(
                new Piece(cleared ? Block.GOLD_BLOCK : Block.OXIDIZED_COPPER, 0, StellaMapTable.DECK, 0, 1.0, rimH, 1.0, 0),
                new Piece(core, 0, StellaMapTable.DECK + rimH, 0, 0.72, coreH, 0.72, 0));
    }

    private void export(Path output) throws IOException {
        // 0: 卓, 1: 広場
        var table = new ArrayList<Piece>();
        StellaMapTable.rim(table);
        put("table", "piece", table);
        put("hub", "piece", miniature(null, true));

        // 2..7: 高精細 6 地形
        for (var area : StellaSeedArea.values()) {
            putVariant(area.id(), miniature(area, false), miniature(area, true));
        }

        // 10..15: 簡易 LOD 6 地形
        for (var area : StellaSeedArea.values()) {
            putVariant(area.id() + "_lod", miniatureLod(area, false), miniatureLod(area, true));
        }

        // 16..18: マーカー（Java/Bedrock 共通）
        put("marker_player", "piece", StellaMapTable.markerLocalPieces("marker_player"));
        put("marker_selected", "piece", StellaMapTable.markerLocalPieces("marker_selected"));
        put("marker_frontier", "piece", StellaMapTable.markerLocalPieces("marker_frontier"));

        // 19..24: 広域ドット 6 地形（Bedrock 用）
        for (var area : StellaSeedArea.values()) {
            putVariant("dot_" + area.id(), dotModel(area, false), dotModel(area, true));
        }

        // 25: 集合クラスタ（Bedrock 用）
        putVariant("cluster",
                List.of(
                        new Piece(Block.OXIDIZED_COPPER, 0, StellaMapTable.DECK, 0, 0.90, 0.032, 0.90, 0),
                        new Piece(Block.DARK_PRISMARINE, 0, StellaMapTable.DECK + 0.032, 0, 0.70, 0.095, 0.70, 0)),
                List.of(
                        new Piece(Block.GOLD_BLOCK, 0, StellaMapTable.DECK, 0, 0.90, 0.032, 0.90, 0),
                        new Piece(Block.AMETHYST_BLOCK, 0, StellaMapTable.DECK + 0.032, 0, 0.70, 0.125, 0.70, 0)));

        // 26..33: 外枠の操作部品（8 種）
        for (ControlAction action : ControlAction.values()) {
            put("ctrl_" + action.id(), "piece", StellaMapTable.controlLocalPieces(action));
        }

        Files.writeString(output, new Gson().toJson(models));
    }

    public static void main(String[] args) throws IOException {
        new StellaTablePieces().export(Path.of(args[0]));
    }
}
