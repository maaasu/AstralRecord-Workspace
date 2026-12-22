package io.github.maaasu.astralrecordgeyser;

import java.util.UUID;
import org.geysermc.geyser.api.entity.custom.CustomEntityDefinition;
import org.geysermc.geyser.api.entity.data.GeyserEntityDataTypes;
import org.geysermc.geyser.api.entity.property.type.GeyserIntEntityProperty;
import org.geysermc.geyser.api.entity.type.GeyserEntity;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineEntityPropertiesEvent;
import org.geysermc.geyser.api.util.Identifier;

/** 測量卓の各部品を統合版へ送る。実ブロックと操作判定はMinestom側で管理する。 */
record StellaMapTableEntity(GeyserIntEntityProperty kind, GeyserIntEntityProperty cleared,
                            GeyserIntEntityProperty compact, GeyserIntEntityProperty direction,
                            GeyserIntEntityProperty radius) {
    private static final long MARKER = 0x415354535354424CL;
    private static final int LAST_KIND = 9; // 卓、広場、6地形、金線、銅線の順
    static CustomEntityDefinition definition() {
        return CustomEntityDefinition.of(Identifier.of("astralrecord", "stella_map_table"));
    }

    static StellaMapTableEntity registerProperties(GeyserDefineEntityPropertiesEvent event, Identifier identifier) {
        return new StellaMapTableEntity(
            event.registerIntegerProperty(identifier, Identifier.of("astralrecord", "table_kind"), 0, LAST_KIND, 0),
            event.registerIntegerProperty(identifier, Identifier.of("astralrecord", "table_cleared"), 0, 1, 0),
            event.registerIntegerProperty(identifier, Identifier.of("astralrecord", "table_compact"), 0, 1, 0),
            event.registerIntegerProperty(identifier, Identifier.of("astralrecord", "table_direction"), 0, 3, 0),
            event.registerIntegerProperty(identifier, Identifier.of("astralrecord", "table_radius"), 1, 4, 1));
    }

    static boolean isMarker(UUID uuid) {
        return uuid != null && uuid.getMostSignificantBits() == MARKER;
    }

    static Frame decode(UUID uuid, int entityId) {
        if (!isMarker(uuid)) return null;
        long bits = uuid.getLeastSignificantBits();
        int kind = (int) (bits >>> 32) & 255;
        // 旧サーバーの5×5は盤を広げず模型を縮小する。拡張半径との併用は無効。
        int compact = (int) (bits >>> 41) & 1;
        int radius = 1 + ((int) (bits >>> 44) & 3);
        if ((int) bits != entityId || kind > LAST_KIND || bits >>> 46 != 0 || compact != 0 && radius != 1) return null;
        return new Frame(kind, (int) (bits >>> 40) & 1, compact, (int) (bits >>> 42) & 3, radius);
    }

    void initialize(GeyserEntity entity, Frame frame) {
        entity.override(GeyserEntityDataTypes.SCALE, 1f);
        entity.override(GeyserEntityDataTypes.WIDTH, 0f);
        entity.override(GeyserEntityDataTypes.HEIGHT, 0f);
        entity.override(GeyserEntityDataTypes.VERTICAL_OFFSET, 0f);
        entity.updatePropertiesBatched(batch -> {
            batch.update(kind, frame.kind());
            batch.update(cleared, frame.cleared());
            batch.update(compact, frame.compact());
            batch.update(direction, frame.direction());
            batch.update(radius, frame.radius());
        }, false);
    }

    record Frame(int kind, int cleared, int compact, int direction, int radius) {}
}
