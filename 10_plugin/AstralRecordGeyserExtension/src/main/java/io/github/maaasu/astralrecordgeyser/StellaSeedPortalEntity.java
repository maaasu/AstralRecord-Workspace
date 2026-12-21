package io.github.maaasu.astralrecordgeyser;

import java.util.UUID;
import org.geysermc.geyser.api.entity.custom.CustomEntityDefinition;
import org.geysermc.geyser.api.entity.data.GeyserEntityDataTypes;
import org.geysermc.geyser.api.entity.property.type.GeyserIntEntityProperty;
import org.geysermc.geyser.api.entity.type.GeyserEntity;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineEntityPropertiesEvent;
import org.geysermc.geyser.api.util.Identifier;

/** ステラシード・ゲートモデルと向き・開閉スケールを統合版へ送ります。 */
record StellaSeedPortalEntity(GeyserIntEntityProperty yawTenths) {
    // Minestom と共有する ASTSSPTL マーカー。下位64ビットはエンティティID32・初期スケール%8(0=100%)・角度16・予約8。
    private static final long MARKER = 0x415354535350544CL;
    // スケール更新用 ASTSSPUL マーカー。下位64ビットは対象エンティティID32・スケール%8(1..200)・予約24。
    private static final long UPDATE_MARKER = 0x415354535350554CL;
    private static final int MAX_YAW_TENTHS = 3599;
    private static final int MAX_SCALE_PERCENT = 200;

    static CustomEntityDefinition definition() {
        return CustomEntityDefinition.of(Identifier.of("astralrecord", "stella_seed_portal"));
    }

    static StellaSeedPortalEntity registerProperties(GeyserDefineEntityPropertiesEvent event, Identifier identifier) {
        return new StellaSeedPortalEntity(
            event.registerIntegerProperty(identifier, Identifier.of("astralrecord", "portal_yaw_tenths"),
                0, MAX_YAW_TENTHS, 0));
    }

    static boolean isMarker(UUID uuid) {
        return uuid != null && uuid.getMostSignificantBits() == MARKER;
    }

    static boolean isUpdate(UUID uuid) {
        return uuid != null && uuid.getMostSignificantBits() == UPDATE_MARKER;
    }

    static Frame decode(UUID uuid, int entityId) {
        if (!isMarker(uuid)) {
            return null;
        }
        long payload = uuid.getLeastSignificantBits();
        int scalePercent = (int) (payload >>> 32) & 0xff;
        int modelYawTenths = (int) (payload >>> 40) & 0xffff;
        if ((int) payload != entityId || scalePercent > MAX_SCALE_PERCENT || modelYawTenths > MAX_YAW_TENTHS
            || (payload >>> 56) != 0) {
            return null;
        }
        float scale = scalePercent == 0 ? 1f : scalePercent / 100f;
        return new Frame(modelYawTenths, scale);
    }

    static ScaleUpdate decodeUpdate(UUID uuid) {
        if (!isUpdate(uuid)) {
            return null;
        }
        long payload = uuid.getLeastSignificantBits();
        int scalePercent = (int) (payload >>> 32) & 0xff;
        if (scalePercent < 1 || scalePercent > MAX_SCALE_PERCENT || (payload >>> 40) != 0) {
            return null;
        }
        return new ScaleUpdate((int) payload, scalePercent / 100f);
    }

    void initialize(GeyserEntity entity, Frame frame) {
        entity.override(GeyserEntityDataTypes.SCALE, frame.scale());
        entity.override(GeyserEntityDataTypes.WIDTH, 0f);
        entity.override(GeyserEntityDataTypes.HEIGHT, 0f);
        entity.override(GeyserEntityDataTypes.VERTICAL_OFFSET, 0f);
        entity.updatePropertiesBatched(batch -> batch.update(yawTenths, frame.yawTenths()), false);
    }

    void applyScale(GeyserEntity entity, float scale) {
        if (!Float.valueOf(scale).equals(entity.override(GeyserEntityDataTypes.SCALE))) {
            entity.override(GeyserEntityDataTypes.SCALE, scale);
        }
    }

    record Frame(int yawTenths, float scale) {}

    record ScaleUpdate(int targetEntityId, float scale) {}
}
