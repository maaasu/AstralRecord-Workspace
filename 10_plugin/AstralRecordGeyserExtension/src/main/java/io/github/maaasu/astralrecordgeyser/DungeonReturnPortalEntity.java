package io.github.maaasu.astralrecordgeyser;

import java.util.UUID;
import org.geysermc.geyser.api.entity.custom.CustomEntityDefinition;
import org.geysermc.geyser.api.entity.data.GeyserEntityDataTypes;
import org.geysermc.geyser.api.entity.property.type.GeyserIntEntityProperty;
import org.geysermc.geyser.api.entity.type.GeyserEntity;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineEntityPropertiesEvent;
import org.geysermc.geyser.api.util.Identifier;

/** ダンジョンクリア時の帰還ポータルモデルと向きを統合版へ送ります。 */
record DungeonReturnPortalEntity(GeyserIntEntityProperty yawTenths) {
    // Minestom と共有する ASTDRPTL マーカー。下位64ビットはエンティティID32・予約8・角度16・予約8。
    private static final long MARKER = 0x415354445250544CL;
    private static final int MAX_YAW_TENTHS = 3599;

    static CustomEntityDefinition definition() {
        return CustomEntityDefinition.of(Identifier.of("astralrecord", "dungeon_return_portal"));
    }

    static DungeonReturnPortalEntity registerProperties(GeyserDefineEntityPropertiesEvent event, Identifier identifier) {
        return new DungeonReturnPortalEntity(
            event.registerIntegerProperty(identifier, Identifier.of("astralrecord", "portal_yaw_tenths"),
                0, MAX_YAW_TENTHS, 0));
    }

    static boolean isMarker(UUID uuid) {
        return uuid != null && uuid.getMostSignificantBits() == MARKER;
    }

    static Frame decode(UUID uuid, int entityId) {
        if (!isMarker(uuid)) {
            return null;
        }
        long payload = uuid.getLeastSignificantBits();
        int reservedLow = (int) (payload >>> 32) & 0xff;
        int modelYawTenths = (int) (payload >>> 40) & 0xffff;
        if ((int) payload != entityId || reservedLow != 0 || modelYawTenths > MAX_YAW_TENTHS
            || (payload >>> 56) != 0) {
            return null;
        }
        return new Frame(modelYawTenths);
    }

    void initialize(GeyserEntity entity, Frame frame) {
        entity.override(GeyserEntityDataTypes.SCALE, 1f);
        entity.override(GeyserEntityDataTypes.WIDTH, 0f);
        entity.override(GeyserEntityDataTypes.HEIGHT, 0f);
        entity.override(GeyserEntityDataTypes.VERTICAL_OFFSET, 0f);
        entity.updatePropertiesBatched(batch -> batch.update(yawTenths, frame.yawTenths()), false);
    }

    record Frame(int yawTenths) {}
}
