package io.github.maaasu.astralrecordgeyser;

import java.util.UUID;
import org.geysermc.geyser.api.entity.custom.CustomEntityDefinition;
import org.geysermc.geyser.api.entity.data.GeyserEntityDataTypes;
import org.geysermc.geyser.api.entity.property.type.GeyserIntEntityProperty;
import org.geysermc.geyser.api.entity.type.GeyserEntity;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineEntityPropertiesEvent;
import org.geysermc.geyser.api.util.Identifier;

/** 測量卓の各部品を統合版へ送る。実ブロックと操作判定は Minestom 側で管理する。 */
record StellaMapTableEntity(
        GeyserIntEntityProperty kind,
        GeyserIntEntityProperty cleared,
        GeyserIntEntityProperty compact,
        GeyserIntEntityProperty direction,
        GeyserIntEntityProperty radius,
        GeyserIntEntityProperty scale,
        GeyserIntEntityProperty yaw,
        GeyserIntEntityProperty variant) {
    private static final long MARKER = 0x415354535354424CL;
    private static final int LEGACY_LAST_KIND = 9;
    private static final int LAST_KIND = 33;

    static CustomEntityDefinition definition() {
        return CustomEntityDefinition.of(Identifier.of("astralrecord", "stella_map_table"));
    }

    static StellaMapTableEntity registerProperties(GeyserDefineEntityPropertiesEvent event, Identifier identifier) {
        return new StellaMapTableEntity(
            event.registerIntegerProperty(identifier, Identifier.of("astralrecord", "table_kind"), 0, LAST_KIND, 0),
            event.registerIntegerProperty(identifier, Identifier.of("astralrecord", "table_cleared"), 0, 1, 0),
            event.registerIntegerProperty(identifier, Identifier.of("astralrecord", "table_compact"), 0, 1, 0),
            event.registerIntegerProperty(identifier, Identifier.of("astralrecord", "table_direction"), 0, 3, 0),
            event.registerIntegerProperty(identifier, Identifier.of("astralrecord", "table_radius"), 1, 4, 1),
            event.registerIntegerProperty(identifier, Identifier.of("astralrecord", "table_scale"), 1, 1023, 256),
            event.registerIntegerProperty(identifier, Identifier.of("astralrecord", "table_yaw"), 0, 511, 0),
            event.registerIntegerProperty(identifier, Identifier.of("astralrecord", "table_variant"), 0, 3, 0));
    }

    static boolean isMarker(UUID uuid) {
        return uuid != null && uuid.getMostSignificantBits() == MARKER;
    }

    static Frame decode(UUID uuid, int entityId) {
        if (!isMarker(uuid)) return null;
        long bits = uuid.getLeastSignificantBits();
        if ((int) bits != entityId) return null;
        int kind = (int) (bits >>> 32) & 255;
        boolean v3 = (bits & (1L << 63)) != 0;
        if (v3) {
            if (kind > LAST_KIND) return null;
            int cleared = (int) (bits >>> 40) & 1;
            int secondary = (int) (bits >>> 41) & 1;
            int variant = (int) (bits >>> 42) & 3;
            int scaleQ = (int) (bits >>> 44) & 0x3FF;
            int yawQ = (int) (bits >>> 54) & 0x1FF;
            if (scaleQ <= 0) return null;
            return new Frame(kind, cleared, secondary, 0, 4, scaleQ, yawQ, variant, true);
        }
        // 旧 v1/v2 互換デコード（bit 63 = 0）。
        int compact = (int) (bits >>> 41) & 1;
        int radius = 1 + ((int) (bits >>> 44) & 3);
        if (kind > LEGACY_LAST_KIND || bits >>> 46 != 0 || compact != 0 && radius != 1) return null;
        int legacyScale = kind == 0 ? Math.round(((2 * radius + 1) / 3f) * 256f) : (compact == 1 ? 151 : 246);
        int legacyYaw = ((int) (bits >>> 42) & 3) * 64;
        return new Frame(kind, (int) (bits >>> 40) & 1, compact, (int) (bits >>> 42) & 3, radius,
                legacyScale, legacyYaw, 0, false);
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
            batch.update(scale, frame.scale());
            batch.update(yaw, frame.yaw());
            batch.update(variant, frame.variant());
        }, false);
    }

    record Frame(int kind, int cleared, int compact, int direction, int radius,
                 int scale, int yaw, int variant, boolean v3) {
        Frame(int kind, int cleared, int compact, int direction, int radius) {
            this(kind, cleared, compact, direction, radius, 256, 0, 0, false);
        }

        int requiredPackVersion() {
            if (v3) return 3;
            return radius > 1 ? 2 : 1;
        }
    }
}
