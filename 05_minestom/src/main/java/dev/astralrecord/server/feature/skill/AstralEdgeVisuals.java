package dev.astralrecord.server.feature.skill;

import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/**
 * アストラルエッジ専用の Java 版 3D モデル演出（ItemDisplay 補間）＋コアーシェーダー VFX（TextDisplay）。
 * 統合版閲覧者へは一切送信しない（統合版は共通仕様どおり最小限のパーティクルで描画する）。
 */
public final class AstralEdgeVisuals {
    private static final Key VFX_FONT = Key.key("astralrecord:skill_vfx");
    private static final String GLYPH_RING = "\uE600";
    private static final String GLYPH_FLARE = "\uE601";

    private static final ItemStack MODEL_SLASH = modelItem("astralrecord:skill_astral_edge_slash");
    private static final ItemStack MODEL_SLASH_TRAIL = modelItem("astralrecord:skill_astral_edge_slash_trail");
    private static final ItemStack MODEL_THRUST = modelItem("astralrecord:skill_astral_edge_thrust");
    private static final ItemStack MODEL_IMPACT = modelItem("astralrecord:skill_astral_edge_impact");

    private static final int MAX_ACTIVE = 96;
    private static final int MAX_VIEWERS = 32;
    private static final double RANGE_SQUARED = 32.0 * 32.0;

    private final Predicate<Player> javaReady;
    private final List<Track> active = new ArrayList<>();
    private long tick;

    public AstralEdgeVisuals(Predicate<Player> javaReady) {
        this.javaReady = javaReady;
    }

    /** 1段目・扇形の星光斬撃ブレード（主刃＋残光副刃＋足元シェーダー衝撃波リング）を Java 閲覧者へ表示する。 */
    public synchronized Set<Player> showSweep(Player source, Vec eye, Vec forward, double reach) {
        var world = source.getInstance();
        if (world == null || active.size() >= MAX_ACTIVE) return Set.of();
        var origin = new Pos(eye.x(), eye.y(), eye.z()).withDirection(forward);
        var viewers = eligibleViewers(source, world, origin);
        if (viewers.isEmpty()) return Set.of();

        // 主斬撃ブレード: 右振りかぶり(+38°)から左振り抜き(-42°)へクライアント補間で斬り裂く
        float[] startRot = qMul(qAxisZ(16.0), qAxisY(38.0));
        float[] endRot = qMul(qAxisZ(16.0), qAxisY(-42.0));
        float[] fadeRot = qMul(qAxisZ(16.0), qAxisY(-56.0));
        Vec startScale = new Vec(reach * 0.88, reach * 0.50, reach * 0.88);
        Vec midScale = new Vec(reach * 1.05, reach * 0.42, reach * 1.05);
        Vec endScale = new Vec(reach * 1.14, 0.04, reach * 1.14);
        spawnItemTrack(world, origin, viewers, MODEL_SLASH, startScale, startRot, 8, (entity, age) -> {
            if (age == 1) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(4);
                    meta.setLeftRotation(endRot);
                    meta.setScale(midScale);
                });
                return true;
            }
            if (age == 5) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(3);
                    meta.setLeftRotation(fadeRot);
                    meta.setScale(endScale);
                });
                return true;
            }
            return false;
        });

        // 副残光ブレード: 逆斜めロール(-11°)でわずかに広く薄く追従する二層目の星光軌跡
        float[] trailStartRot = qMul(qAxisZ(-11.0), qAxisY(44.0));
        float[] trailEndRot = qMul(qAxisZ(-11.0), qAxisY(-48.0));
        Vec trailStartScale = new Vec(reach * 0.94, reach * 0.34, reach * 0.94);
        Vec trailEndScale = new Vec(reach * 1.16, 0.03, reach * 1.16);
        spawnItemTrack(world, origin, viewers, MODEL_SLASH_TRAIL, trailStartScale, trailStartRot, 9, (entity, age) -> {
            if (age == 2) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(6);
                    meta.setLeftRotation(trailEndRot);
                    meta.setScale(trailEndScale);
                });
                return true;
            }
            return false;
        });

        // ワールド空間シェーダー VFX: 発動者前方の水平星光波紋リング（頂点うねり＋オーロラ発光）
        var ringPos = new Pos(eye.x() + forward.x() * (reach * 0.35), eye.y() - 0.55,
                eye.z() + forward.z() * (reach * 0.35), origin.yaw(), 90.0f);
        spawnShaderVfx(world, ringPos, viewers, GLYPH_RING, 0, 1.35, reach * 1.05, 8, BillboardConstraints.FIXED);

        return Set.copyOf(viewers);
    }

    /** 薙ぎ払い命中時の 3D 星芒スパーク＋シェーダー星光フレア。 */
    public synchronized Set<Player> showHit(Player source, Vec center) {
        var world = source.getInstance();
        if (world == null || active.size() >= MAX_ACTIVE) return Set.of();
        var origin = new Pos(center.x(), center.y(), center.z());
        var viewers = eligibleViewers(source, world, origin);
        if (viewers.isEmpty()) return Set.of();

        spawnItemTrack(world, origin, viewers, MODEL_IMPACT, new Vec(0.55), qAxisY(0.0), 6, (entity, age) -> {
            if (age == 1) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(3);
                    meta.setLeftRotation(qMul(qAxisZ(35.0), qAxisY(70.0)));
                    meta.setScale(new Vec(1.45));
                });
                return true;
            }
            if (age == 4) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(2);
                    meta.setLeftRotation(qMul(qAxisZ(65.0), qAxisY(120.0)));
                    meta.setScale(new Vec(0.15));
                });
                return true;
            }
            return false;
        });

        spawnShaderVfx(world, origin, viewers, GLYPH_FLARE, 1, 0.9, 1.8, 6, BillboardConstraints.CENTER);
        return Set.copyOf(viewers);
    }

    /** 2段目・目線から対象中心までを貫く 3D 星光ランス＋着弾 3D 星芒＆シェーダー衝撃波。 */
    public synchronized Set<Player> showThrust(Player source, Vec eye, Vec impact) {
        var world = source.getInstance();
        if (world == null || active.size() >= MAX_ACTIVE) return Set.of();
        Vec delta = impact.sub(eye);
        double distance = delta.length();
        if (distance < 0.05) return Set.of();
        Vec dir = delta.div(distance);
        var startPos = new Pos(eye.x(), eye.y(), eye.z()).withDirection(dir);
        var impactPos = new Pos(impact.x(), impact.y(), impact.z()).withDirection(dir);
        var viewers = eligibleViewers(source, world, impactPos);
        if (viewers.isEmpty()) return Set.of();

        // 3D 星光ランス: 2点間を貫通伸長→高速ロールしながら細く収束
        spawnItemTrack(world, startPos, viewers, MODEL_THRUST, new Vec(0.32, 0.32, distance * 0.35),
                qAxisZ(0.0), 7, (entity, age) -> {
            if (age == 1) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(2);
                    meta.setLeftRotation(qAxisZ(45.0));
                    meta.setScale(new Vec(0.62, 0.62, distance));
                });
                return true;
            }
            if (age == 3) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(4);
                    meta.setLeftRotation(qAxisZ(135.0));
                    meta.setScale(new Vec(0.08, 0.08, distance * 1.03));
                });
                return true;
            }
            return false;
        });

        // 着弾点の 3D 星芒スパーク（薙ぎ払いより一回り大きく鋭く炸裂）
        spawnItemTrack(world, impactPos, viewers, MODEL_IMPACT, new Vec(0.65), qAxisZ(15.0), 7, (entity, age) -> {
            if (age == 1) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(3);
                    meta.setLeftRotation(qMul(qAxisX(40.0), qAxisY(85.0)));
                    meta.setScale(new Vec(1.95));
                });
                return true;
            }
            if (age == 4) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(3);
                    meta.setLeftRotation(qMul(qAxisX(80.0), qAxisY(150.0)));
                    meta.setScale(new Vec(0.12));
                });
                return true;
            }
            return false;
        });

        // 着弾点のシェーダー衝撃波（突き刺し進行軸に直交する波紋リング）
        spawnShaderVfx(world, impactPos, viewers, GLYPH_RING, 2, 0.85, 2.4, 7, BillboardConstraints.FIXED);
        return Set.copyOf(viewers);
    }

    public synchronized void tick() {
        tick++;
        active.removeIf(track -> {
            int age = (int) (tick - track.started());
            var entity = track.entity();
            int id = entity.getEntityId();
            if (age >= track.duration()) {
                track.viewers().forEach(viewer -> destroy(viewer, id));
                return true;
            }
            boolean changed = track.updater().update(entity, age);
            var metadata = changed ? entity.getMetadataPacket() : null;
            track.viewers().removeIf(viewer -> {
                if (eligible(viewer, track.world(), track.position())) {
                    try {
                        if (metadata != null) viewer.sendPacket(metadata);
                        return false;
                    } catch (RuntimeException failed) {
                        // 切断済み・送信失敗の閲覧者だけを外す。
                    }
                }
                destroy(viewer, id);
                return true;
            });
            return track.viewers().isEmpty();
        });
    }

    private void spawnItemTrack(Instance world, Pos position, List<Player> viewers, ItemStack item,
                                Vec scale, float[] rotation, int duration, Updater updater) {
        if (active.size() >= MAX_ACTIVE) return;
        var entity = new Entity(EntityType.ITEM_DISPLAY);
        entity.setNoGravity(true);
        entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setItemStack(item);
            meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
            meta.setBrightness(15, 15);
            meta.setShadowRadius(0f);
            meta.setShadowStrength(0f);
            meta.setScale(scale);
            meta.setLeftRotation(rotation);
            meta.setTransformationInterpolationDuration(0);
        });
        sendSpawn(entity, world, position, viewers, duration, updater);
    }

    private void spawnShaderVfx(Instance world, Pos position, List<Player> viewers, String glyph, int kind,
                                double startWidth, double endWidth, int duration, BillboardConstraints billboard) {
        if (active.size() >= MAX_ACTIVE) return;
        var entity = new Entity(EntityType.TEXT_DISPLAY);
        entity.setNoGravity(true);
        entity.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setTranslation(new Vec(0, -startWidth / 2.0, 0));
            meta.setScale(new Vec(startWidth / 0.4));
            meta.setBillboardRenderConstraints(billboard);
            meta.setBrightness(15, 15);
            meta.setUseDefaultBackground(false);
            meta.setBackgroundColor(0);
            meta.setText(shaderGlyph(glyph, kind, 0));
        });
        sendSpawn(entity, world, position, viewers, duration, (display, age) -> {
            double progress = Math.min(1.0, age / (double) Math.max(1, duration - 1));
            int phase = Math.min(15, Math.max(1, (int) Math.round(progress * 15.0)));
            double width = startWidth + (endWidth - startWidth) * progress;
            display.editEntityMeta(TextDisplayMeta.class, meta -> {
                meta.setTransformationInterpolationStartDelta(0);
                meta.setTransformationInterpolationDuration(1);
                meta.setTranslation(new Vec(0, -width / 2.0, 0));
                meta.setScale(new Vec(width / 0.4));
                meta.setText(shaderGlyph(glyph, kind, phase));
            });
            return true;
        });
    }

    private void sendSpawn(Entity entity, Instance world, Pos position, List<Player> viewers,
                           int duration, Updater updater) {
        var spawn = new SpawnEntityPacket(entity.getEntityId(), UUID.randomUUID(), entity.getEntityType(),
                position, position.yaw(), 0, Vec.ZERO);
        var metadata = entity.getMetadataPacket();
        var shown = new ArrayList<Player>(viewers.size());
        for (Player viewer : viewers) {
            try {
                viewer.sendPacket(spawn);
                viewer.sendPacket(metadata);
                shown.add(viewer);
            } catch (RuntimeException failed) {
                destroy(viewer, entity.getEntityId());
            }
        }
        if (!shown.isEmpty()) {
            active.add(new Track(entity, world, position, shown, tick, duration, updater));
        }
    }

    private List<Player> eligibleViewers(Player source, Instance world, Pos position) {
        var candidates = new ArrayList<Player>();
        if (eligible(source, world, position)) candidates.add(source);
        for (Player viewer : world.getPlayers()) {
            if (candidates.size() >= MAX_VIEWERS) break;
            if (viewer != source && eligible(viewer, world, position)) candidates.add(viewer);
        }
        return candidates;
    }

    private boolean eligible(Player viewer, Instance world, Pos point) {
        return !BedrockInventoryBridge.isBedrock(viewer)
                && playing(viewer)
                && viewer.getInstance() == world
                && viewer.getPosition().distanceSquared(point) <= RANGE_SQUARED
                && !"OFF".equals(PlayerSettings.value(viewer, PlayerSettingKey.PARTICLE_DENSITY))
                && javaReady.test(viewer);
    }

    private static boolean playing(Player viewer) {
        return viewer.isOnline() && viewer.getPlayerConnection().getServerState() == ConnectionState.PLAY;
    }

    private static void destroy(Player viewer, int id) {
        if (!playing(viewer)) return;
        try { viewer.sendPacket(new DestroyEntitiesPacket(id)); }
        catch (RuntimeException failed) { /* 接続終了時の自動撤去に任せる。 */ }
    }

    private static Component shaderGlyph(String glyph, int kind, int phase) {
        int blue = Math.max(1, Math.min(63, ((kind & 3) << 4) | (phase & 15)));
        return Component.text(glyph).font(VFX_FONT).color(TextColor.color(254, 252, blue));
    }

    private static ItemStack modelItem(String modelId) {
        return ItemStack.builder(Material.PAPER).set(DataComponents.ITEM_MODEL, modelId).build();
    }

    private static float[] qAxisX(double degrees) {
        double half = Math.toRadians(degrees) * 0.5;
        return new float[]{(float) Math.sin(half), 0f, 0f, (float) Math.cos(half)};
    }

    private static float[] qAxisY(double degrees) {
        double half = Math.toRadians(degrees) * 0.5;
        return new float[]{0f, (float) Math.sin(half), 0f, (float) Math.cos(half)};
    }

    private static float[] qAxisZ(double degrees) {
        double half = Math.toRadians(degrees) * 0.5;
        return new float[]{0f, 0f, (float) Math.sin(half), (float) Math.cos(half)};
    }

    private static float[] qMul(float[] a, float[] b) {
        return new float[]{
                a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1],
                a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0],
                a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3],
                a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2]
        };
    }

    @FunctionalInterface
    private interface Updater {
        boolean update(Entity entity, int age);
    }

    private record Track(Entity entity, Instance world, Pos position, List<Player> viewers,
                         long started, int duration, Updater updater) {}
}
